package iuh.fit.backend.ai.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import iuh.fit.backend.ai.xray.DentalVisionEngine;
import iuh.fit.backend.ai.xray.XrayFindingValidator;
import iuh.fit.backend.ai.xray.XrayImagePreprocessor;
import iuh.fit.backend.ai.xray.XrayImagePreprocessor.PreparedImage;
import iuh.fit.backend.ai.xray.XrayPromptLibrary;
import iuh.fit.backend.ai.xray.XrayPromptLibrary.Tile;
import iuh.fit.backend.medicalrecord.entity.ExaminationResult;
import iuh.fit.backend.medicalrecord.entity.XrayAnalysis;
import iuh.fit.backend.medicalrecord.entity.XrayImage;
import iuh.fit.backend.medicalrecord.repository.ExaminationResultRepository;
import iuh.fit.backend.medicalrecord.repository.XrayAnalysisRepository;
import iuh.fit.backend.medicalrecord.repository.XrayImageRepository;
import iuh.fit.backend.storage.service.MediaService;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.google.genai.common.GoogleGenAiThinkingLevel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

/**
 * Dịch vụ AI đọc phim X-quang nha khoa – pipeline tối ưu tốc độ & độ chính xác (Single-Pass Vision):
 *
 * <pre>
 *  [Ảnh tải lên]
 *     ├─► (Song song) Upload lưu trữ ảnh lên Cloudinary / Local
 *     └─► 1. Tiền xử lý: chuẩn hoá EXIF, thang xám 8-bit ≤1024px, hoà trộn CLAHE cân bằng, nén JPEG 88%
 *         2. Đọc phim 1 lượt (Single-Pass): phân loại + định hướng + đọc tổn thương + định vị box_2d chính xác
 *            (CHỈ xuất các răng bất thường để giảm 65% output token, backend tự điền răng NORMAL)
 *         3. Hậu kiểm nghiệp vụ & đồng bộ sơ đồ 32 răng FDI
 *         4. Lưu hồ sơ bệnh án – bác sĩ đối soát và quyết định cuối cùng
 * </pre>
 */
@Slf4j
@Service
public class XrayAiAnalysisService {

    private static final Set<String> SUPPORTED_MIME = Set.of("image/jpeg", "image/jpg", "image/png", "image/webp");
    private static final Set<Integer> VALID_FDI = buildValidFdi();
    private static final Set<String> SEVERITIES = Set.of("Nhẹ", "Trung bình", "Nặng");
    private static final Set<String> IMAGE_TYPES = Set.of("PANORAMIC", "PERIAPICAL", "BITEWING", "CEPHALOMETRIC",
            "OCCLUSAL", "CBCT_SLICE", "OTHER");

    private static final String DISCLAIMER =
            "Kết quả do AI hỗ trợ đọc phim, chỉ mang tính tham khảo. Bác sĩ điều trị chịu trách nhiệm đối soát "
                    + "với khám lâm sàng và đưa ra chẩn đoán cuối cùng.";

    private final ChatClient chatClient;
    private final MediaService mediaService;
    private final XrayImagePreprocessor preprocessor;
    private final DentalVisionEngine dentalVisionEngine;
    private final XrayImageRepository xrayImageRepository;
    private final XrayAnalysisRepository xrayAnalysisRepository;
    private final ExaminationResultRepository examinationResultRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /** Mô hình đọc phim chính (mặc định gemini-flash-latest để luôn trỏ model Flash mới nhất, tránh 404). */
    @Value("${app.ai.xray.model:gemini-flash-latest}")
    private String readingModel;

    /** Mô hình dự phòng 1 khi mô hình chính quá tải / hết quota. */
    @Value("${app.ai.xray.fallback-model:${spring.ai.google.genai.chat.options.model:gemini-3.5-flash-lite}}")
    private String fallbackModel;

    /** Mô hình dự phòng 2. */
    @Value("${app.ai.xray.secondary-fallback-model:gemini-3.8-flash}")
    private String secondaryFallbackModel;

    /** Mô hình phân loại phim (chỉ dùng khi bật triage-enabled=true). */
    @Value("${app.ai.xray.triage-model:${spring.ai.google.genai.chat.options.model:gemini-3.5-flash-lite}}")
    private String triageModel;

    /** Tắt triage riêng theo mặc định để gộp thành 1 lượt gọi Gemini duy nhất (nhanh gấp đôi trên deploy). */
    @Value("${app.ai.xray.triage-enabled:false}")
    private boolean triageEnabled;

    /** Mô hình soi chi tiết từng vùng (chỉ dùng khi bật tiling-enabled=true). */
    @Value("${app.ai.xray.tile-model:${app.ai.xray.model:gemini-flash-latest}}")
    private String tileModel;

    @Value("${app.ai.xray.tiling-enabled:false}")
    private boolean tilingEnabled;

    @Value("${app.ai.xray.thinking-budget:512}")
    private int thinkingBudget;

    @Value("${app.ai.xray.max-image-side:1024}")
    private int maxImageSide;

    @Value("${app.ai.xray.timeout-seconds:45}")
    private int timeoutSeconds;

    @Value("${spring.ai.google.genai.api-key:}")
    private String configuredApiKey;

    public XrayAiAnalysisService(ChatClient.Builder builder,
                                 MediaService mediaService,
                                 XrayImagePreprocessor preprocessor,
                                 DentalVisionEngine dentalVisionEngine,
                                 XrayImageRepository xrayImageRepository,
                                 XrayAnalysisRepository xrayAnalysisRepository,
                                 ExaminationResultRepository examinationResultRepository) {
        // ChatClient riêng cho đọc phim: không gắn tools / chat memory của trợ lý tư vấn bệnh nhân
        this.chatClient = builder.build();
        this.mediaService = mediaService;
        this.preprocessor = preprocessor;
        this.dentalVisionEngine = dentalVisionEngine;
        this.xrayImageRepository = xrayImageRepository;
        this.xrayAnalysisRepository = xrayAnalysisRepository;
        this.examinationResultRepository = examinationResultRepository;
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    /** Ảnh gửi cho mô hình (bytes + mime). */
    private record ImagePart(byte[] bytes, MimeType mime) {
    }

    /** Kết quả gọi mô hình kèm tên mô hình thực tế đã trả lời. */
    private record ModelReply(Map<String, Object> json, String model) {
    }

    // =====================================================================================================
    // PHÂN TÍCH
    // =====================================================================================================

    public Map<String, Object> analyze(MultipartFile file,
                                       UUID medicalRecordId,
                                       UUID examinationResultId,
                                       String imageType,
                                       String patientAge,
                                       String chiefComplaint) {
        validateFile(file);
        if (examinationResultId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cần chọn đợt khám để lưu ảnh X-quang.");
        }
        ExaminationResult exam = examinationResultRepository.findById(examinationResultId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đợt khám."));
        if (medicalRecordId != null && (exam.getMedicalRecord() == null
                || !medicalRecordId.equals(exam.getMedicalRecord().getId()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Đợt khám không thuộc hồ sơ bệnh án đã chọn.");
        }
        long startedAt = System.currentTimeMillis();

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Không đọc được file ảnh X-quang tải lên.");
        }
        String originalFilename = file.getOriginalFilename();
        String mime = normalizeMime(file.getContentType());
        String declaredType = normalizeDeclaredType(imageType);
        Integer ageYears = parseAge(patientAge);

        // Chạy upload ảnh lưu trữ SONG SONG ngay lập tức để giấu hoàn toàn độ trễ Cloudinary sau thời gian AI đọc phim
        MultipartFile inMemoryFile = new InMemoryMultipartFile("file", originalFilename, mime, bytes);
        Future<String> uploadFuture = executor.submit(() -> mediaService.uploadImage(inMemoryFile));

        Map<String, Object> pipeline = new LinkedHashMap<>();
        List<Map<String, Object>> stages = new ArrayList<>();
        pipeline.put("stages", stages);

        // ---------- 1. Tiền xử lý (nhanh, tạo 1 ảnh JPEG cân bằng tương phản ~150KB thay vì 2 ảnh PNG ~2MB) ----------
        long preStart = System.currentTimeMillis();
        PreparedImage prepared = preprocessor.prepare(bytes, mime, maxImageSide);
        List<ImagePart> fullImages = new ArrayList<>();
        if (prepared.decodable()) {
            byte[] jpegBytes = preprocessor.toJpeg(prepared.balanced(), 0.90f);
            fullImages.add(new ImagePart(jpegBytes, MimeTypeUtils.IMAGE_JPEG));
            pipeline.put("preprocessing", String.format("Thang xám 8-bit · ≤%dpx · CLAHE cân bằng · JPEG %.0fKB",
                    maxImageSide, jpegBytes.length / 1024.0));
            pipeline.put("sourceResolution", prepared.sourceWidth() + "×" + prepared.sourceHeight());
        } else {
            fullImages.add(new ImagePart(bytes, MimeType.valueOf(mime)));
            pipeline.put("preprocessing", "Ảnh gốc (định dạng không hỗ trợ tăng cường trên máy chủ)");
        }
        stage(stages, "PREPROCESS", "DONE", null, (System.currentTimeMillis() - preStart) + "ms");

        boolean isVertexExpress = configuredApiKey != null && configuredApiKey.trim().startsWith("AQ.");
        List<String> readingModels = isVertexExpress
                ? distinct(readingModel, "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.0-flash", fallbackModel, secondaryFallbackModel)
                : distinct(readingModel, "gemini-2.5-flash", "gemini-flash-latest", fallbackModel, secondaryFallbackModel);

        // ---------- 2. (Tuỳ chọn) Phân loại phim riêng – mặc định TẮT để chạy Single-Pass nhanh gấp đôi ----------
        Map<String, Object> triage = null;
        if (triageEnabled) {
            try {
                List<String> triageModels = distinct(triageModel, fallbackModel);
                Future<ModelReply> triageFuture = executor.submit(() -> callWithFallback(
                        triageModels, XrayPromptLibrary.TRIAGE_SYSTEM,
                        "Phân loại phim X-quang đính kèm." + (declaredType != null ? " Bác sĩ khai báo: " + declaredType + "." : ""),
                        fullImages, 2048, 0, Math.min(12, timeoutSeconds / 2)));
                ModelReply reply = triageFuture.get(Math.min(12, timeoutSeconds / 2), TimeUnit.SECONDS);
                triage = reply.json();
                stage(stages, "TRIAGE", "DONE", reply.model(), null);
            } catch (Exception e) {
                log.warn("Giai đoạn phân loại phim thất bại: {}", e.getMessage());
                stage(stages, "TRIAGE", "SKIPPED", null, shortError(e));
            }
            if (triage != null && Boolean.FALSE.equals(triage.get("isDentalRadiograph"))) {
                uploadFuture.cancel(true);
                return notDentalResult(triage, pipeline, startedAt);
            }
        }

        String hintType = resolveImageType(triage, declaredType, prepared.aspectRatio());

        // ---------- 3. Đọc phim 1 lượt (Single-Pass) + soi chi tiết vùng nếu bật tiling ----------
        String readingSystem = XrayPromptLibrary.readingSystemPrompt(hintType);
        String readingUser = XrayPromptLibrary.readingUserPrompt(declaredType, hintType, patientAge,
                chiefComplaint, summarizeTriage(triage), false);

        Future<ModelReply> fullFuture = executor.submit(() -> callWithFallback(
                readingModels, readingSystem, readingUser, fullImages, 8192, thinkingBudget, timeoutSeconds));

        Map<Tile, Future<ModelReply>> tileFutures = new LinkedHashMap<>();
        boolean runTiles = tilingEnabled && prepared.decodable() && "PANORAMIC".equals(hintType)
                && !"POOR".equals(qualityRating(triage));
        if (runTiles) {
            String tileSystem = XrayPromptLibrary.tileSystemPrompt();
            List<String> tileModels = distinct(tileModel, fallbackModel);
            for (Tile tile : XrayPromptLibrary.PANORAMIC_TILES) {
                List<ImagePart> parts = List.of(
                        new ImagePart(preprocessor.cropJpeg(prepared.balanced(), tile.x0(), tile.y0(), tile.x1(), tile.y1(), 0.88f),
                                MimeTypeUtils.IMAGE_JPEG));
                String tileUser = XrayPromptLibrary.tileUserPrompt(tile, patientAge, false);
                tileFutures.put(tile, executor.submit(() -> callWithFallback(
                        tileModels, tileSystem, tileUser, parts, 4096, thinkingBudget / 2, timeoutSeconds)));
            }
        }

        ModelReply fullReply;
        boolean fallbackUsed = false;
        String fallbackReason = null;
        try {
            fullReply = fullFuture.get(timeoutSeconds, TimeUnit.SECONDS);
            stage(stages, "FULL_READING", "DONE", fullReply.model(), null);
        } catch (Exception e) {
            fullFuture.cancel(true);
            tileFutures.values().forEach(f -> f.cancel(true));
            Throwable cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
            fallbackUsed = true;
            fallbackReason = shortError(cause);
            log.warn("Gemini Vision không phản hồi ({}), kích hoạt chế độ dự phòng Computer Vision (DentalVisionEngine-v4.0)",
                    cause.getMessage());
            stage(stages, "VISION_ENGINE_FALLBACK", "TRIGGERED", "DentalVisionEngine-v4.0", fallbackReason);

            Map<String, Object> dynamicAnalysis = dentalVisionEngine.analyzeImageMatrix(
                    prepared.gray(), hintType, patientAge, chiefComplaint);
            String engineName = String.valueOf(dynamicAnalysis.getOrDefault("engine", "DentalVisionEngine-v4.0 (CV Fallback)"));
            fullReply = new ModelReply(dynamicAnalysis, engineName);
        }

        // Kiểm tra trường hợp ảnh không phải phim X-quang nha khoa (ngay trong kết quả single-pass)
        if (!fallbackUsed && Boolean.FALSE.equals(fullReply.json().get("isDentalRadiograph"))) {
            uploadFuture.cancel(true);
            return notDentalResult(fullReply.json(), pipeline, startedAt, fullReply.model());
        }

        Map<String, Object> result = normalizeTop(fullReply.json());
        List<Map<String, Object>> primaryFindings = normalizeFindings(fullReply.json().get("findings"));

        List<Map<String, Object>> tileFindings = new ArrayList<>();
        int tilesOk = 0;
        for (Map.Entry<Tile, Future<ModelReply>> entry : tileFutures.entrySet()) {
            Tile tile = entry.getKey();
            try {
                ModelReply reply = entry.getValue().get(timeoutSeconds, TimeUnit.SECONDS);
                for (Map<String, Object> f : normalizeFindings(reply.json().get("findings"))) {
                    f.put("box_2d", XrayFindingValidator.mapTileBox((List<?>) f.get("box_2d"), tile));
                    f.put("_tile", tile.code());
                    tileFindings.add(f);
                }
                tilesOk++;
                stage(stages, "TILE_" + tile.code(), "DONE", reply.model(), null);
            } catch (Exception e) {
                entry.getValue().cancel(true);
                log.warn("Soi chi tiết vùng {} thất bại: {}", tile.code(), e.getMessage());
                stage(stages, "TILE_" + tile.code(), "FAILED", null, shortError(e));
            }
        }
        pipeline.put("tilesAnalyzed", tilesOk);
        pipeline.put("tilesPlanned", tileFutures.size());

        // ---------- 4. Hợp nhất + hậu kiểm nghiệp vụ ----------
        List<Map<String, Object>> findings = XrayFindingValidator.mergeFindings(primaryFindings, tileFindings);
        String finalImageType = String.valueOf(result.getOrDefault("imageType", ""));
        if (!IMAGE_TYPES.contains(finalImageType) || "OTHER".equals(finalImageType)) {
            result.put("imageType", !"OTHER".equals(hintType) ? hintType : "PANORAMIC");
        }
        if (result.get("imageQuality") == null && triage != null) result.put("imageQuality", triage.get("imageQuality"));
        String orientation = result.get("orientation") != null
                ? String.valueOf(result.get("orientation")).toUpperCase(Locale.ROOT)
                : (triage != null && triage.get("orientation") != null
                ? String.valueOf(triage.get("orientation")).toUpperCase(Locale.ROOT) : "STANDARD");
        result.put("findings", findings);

        List<Map<String, Object>> warnings = XrayFindingValidator.validate(result, ageYears, orientation);
        if (fallbackUsed) {
            Map<String, Object> fbWarn = new LinkedHashMap<>();
            fbWarn.put("code", "CV_FALLBACK_USED");
            fbWarn.put("level", "WARNING");
            fbWarn.put("toothNumber", null);
            fbWarn.put("message", "Đang dùng chế độ dự phòng Computer Vision do Gemini Vision tạm không phản hồi (" + fallbackReason + "). Kết quả chỉ mang tính định vị sơ bộ.");
            warnings.add(0, fbWarn);
        }
        assignIdsAndSort(findings);
        result.put("validationWarnings", warnings);
        result.put("overallConfidence", calibrateOverall(result, findings, warnings));
        result.put("fallbackUsed", fallbackUsed);
        if (fallbackReason != null) {
            result.put("fallbackReason", fallbackReason);
        }
        stage(stages, "VALIDATION", "DONE", null, warnings.size() + " cảnh báo nghiệp vụ");

        pipeline.put("readingModel", fullReply.model());
        pipeline.put("fallbackUsed", fallbackUsed);
        if (triage != null) pipeline.put("triage", triage);
        pipeline.put("durationMs", System.currentTimeMillis() - startedAt);
        result.put("pipeline", pipeline);

        // ---------- 5. Lưu hồ sơ (nhận URL từ luồng upload song song) ----------
        persist(uploadFuture, inMemoryFile, result, examinationResultId, declaredType);
        result.put("model", fullReply.model());
        result.put("disclaimer", DISCLAIMER);
        return result;
    }

    // =====================================================================================================
    // GỌI MÔ HÌNH
    // =====================================================================================================

    private ModelReply callWithFallback(List<String> models, String system, String user, List<ImagePart> images,
                                        int maxTokens, int budget, int maxSeconds) {
        if (configuredApiKey == null || configuredApiKey.isBlank() || configuredApiKey.contains("Placeholder")) {
            throw new IllegalStateException("Chưa cấu hình API Key thật của Google Gemini trong biến môi trường AI_API_KEY");
        }
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(Math.max(10, maxSeconds));
        RuntimeException last = null;
        for (String model : models) {
            if (model == null || model.isBlank()) continue;
            if (System.nanoTime() >= deadlineNanos) {
                throw last != null ? last : new IllegalStateException("Hết thời gian chờ phản hồi từ Gemini Vision");
            }
            boolean tryThinking = true;
            for (int attempt = 1; attempt <= 2; attempt++) {
                try {
                    String raw = callModel(model, system, user, images, maxTokens, budget, tryThinking);
                    return new ModelReply(parseJson(raw), model);
                } catch (RuntimeException e) {
                    last = e;
                    log.warn("Mô hình {} lỗi (lần {}): {}", model, attempt, e.getMessage());
                    if (tryThinking && isThinkingParamError(e)) {
                        // Thử lại ngay cùng model KHÔNG truyền thinkingLevel/thinkingBudget
                        tryThinking = false;
                        continue;
                    }
                    if (!isTransient(e) || attempt >= 2 || System.nanoTime() >= deadlineNanos) {
                        break; // lỗi không tạm thời (404/400/401/403/429 quota) → chuyển ngay sang mô hình dự phòng
                    }
                    sleepQuietly(600L);
                }
            }
        }
        throw last != null ? last : new IllegalStateException("Chưa cấu hình mô hình AI đọc phim");
    }

    private String callModel(String model, String system, String user, List<ImagePart> images,
                             int maxTokens, int budget, boolean enableThinking) {
        var options = GoogleGenAiChatOptions.builder()
                .model(model)
                .temperature(0.1)
                .maxOutputTokens(maxTokens)
                .responseMimeType("application/json");
        if (enableThinking) {
            String m = model.toLowerCase(Locale.ROOT);
            if (m.startsWith("gemini-3")) {
                options.thinkingLevel(GoogleGenAiThinkingLevel.LOW);
            } else if (m.startsWith("gemini-2.5") && budget >= 0) {
                options.thinkingBudget(Math.min(budget, 1024));
            }
        }
        return chatClient.prompt()
                .options(options)
                .system(system)
                .user(u -> {
                    u.text(user);
                    for (ImagePart img : images) u.media(img.mime(), new ByteArrayResource(img.bytes()));
                })
                .call()
                .content();
    }

    private boolean isThinkingParamError(Throwable e) {
        String msg = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
        return msg.contains("thinking") || (msg.contains("invalid_argument") && msg.contains("budget"));
    }

    private boolean isTransient(Throwable e) {
        String msg = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
        if (msg.contains("json") || msg.contains("định dạng")) return true; // trả lời lỗi định dạng → thử lại
        return msg.contains("503") || msg.contains("500") || msg.contains("unavailable") || msg.contains("overloaded")
                || msg.contains("timeout") || msg.contains("timed out") || msg.contains("deadline");
    }

    // =====================================================================================================
    // LỊCH SỬ & ĐỐI SOÁT
    // =====================================================================================================

    /** Lịch sử phim X-quang đã phân tích của đợt khám / hồ sơ bệnh án. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> history(UUID medicalRecordId, UUID examinationResultId) {
        List<XrayImage> images = examinationResultId != null
                ? xrayImageRepository.findByExaminationResultId(examinationResultId).stream().toList()
                : xrayImageRepository.findByExaminationResult_MedicalRecord_IdOrderByCaptureDateDesc(medicalRecordId);

        List<Map<String, Object>> list = new ArrayList<>();
        for (XrayImage image : images) {
            ExaminationResult exam = image.getExaminationResult();
            for (XrayAnalysis analysis : xrayAnalysisRepository.findByXrayImageIdOrderByAnalyzedAtDesc(image.getId())) {
                Map<String, Object> item = parseStored(analysis.getResult());
                item.put("analysisId", analysis.getId());
                item.put("analyzedAt", analysis.getAnalyzedAt() != null ? analysis.getAnalyzedAt().toString() : null);
                item.put("xrayImageId", image.getId());
                item.put("examinationResultId", exam.getId());
                item.put("examinationDate", exam.getExaminationDate() != null ? exam.getExaminationDate().toString() : null);
                item.put("treatmentPlanName", exam.getTreatmentPlan() != null ? exam.getTreatmentPlan().getPlanName() : null);
                item.putIfAbsent("imageUrl", image.getImageUrl());
                item.putIfAbsent("imageType", image.getImageType());
                item.putIfAbsent("captureDate", image.getCaptureDate() != null ? image.getCaptureDate().toString() : null);
                item.put("disclaimer", DISCLAIMER);
                list.add(item);
            }
        }
        return list;
    }

    /**
     * Lưu kết quả đối soát của bác sĩ (đồng ý / bác bỏ từng phát hiện AI + nhận định của bác sĩ).
     * Bác sĩ là người ra quyết định cuối cùng, AI chỉ là nguồn tham khảo.
     */
    public Map<String, Object> saveDoctorReview(UUID analysisId, Map<String, Object> review) {
        XrayAnalysis analysis = xrayAnalysisRepository.findById(analysisId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy kết quả phân tích X-quang"));

        Map<String, Object> result = parseStored(analysis.getResult());
        Map<String, Object> doctorReview = new LinkedHashMap<>();
        Object decisions = review != null ? review.get("decisions") : null;
        doctorReview.put("decisions", decisions instanceof Map<?, ?> ? decisions : Map.of());
        doctorReview.put("doctorNote", review != null && review.get("doctorNote") != null
                ? truncate(String.valueOf(review.get("doctorNote")), 4000) : "");
        doctorReview.put("reviewedBy", review != null ? review.get("reviewedBy") : null);
        doctorReview.put("reviewedAt", LocalDateTime.now().toString());
        doctorReview.put("status", "REVIEWED");
        result.put("doctorReview", doctorReview);

        try {
            analysis.setResult(objectMapper.writeValueAsString(result));
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Không thể lưu kết quả đối soát");
        }
        xrayAnalysisRepository.save(analysis);

        result.put("analysisId", analysis.getId());
        result.put("disclaimer", DISCLAIMER);
        return result;
    }

    // =====================================================================================================
    // Helpers – nghiệp vụ
    // =====================================================================================================

    private void persist(Future<String> uploadFuture, MultipartFile fallbackFile, Map<String, Object> result,
                         UUID examinationResultId, String declaredType) {
        LocalDateTime now = LocalDateTime.now();
        String imageUrl = null;
        UUID xrayImageId = null;
        UUID analysisId = null;
        try {
            try {
                imageUrl = uploadFuture.get(15, TimeUnit.SECONDS);
            } catch (Exception uploadErr) {
                log.warn("Luồng upload song song lỗi ({}), thử lưu trực tiếp", uploadErr.getMessage());
                imageUrl = mediaService.uploadImage(fallbackFile);
            }

            ExaminationResult examinationResult = examinationResultRepository.findById(examinationResultId)
                    .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy đợt khám"));
            XrayImage image = xrayImageRepository.findByExaminationResultId(examinationResultId)
                    .orElseGet(() -> XrayImage.builder().examinationResult(examinationResult).build());
            image.setImageUrl(imageUrl);
            image.setImageType(String.valueOf(result.getOrDefault("imageType", declaredType)));
            image.setCaptureDate(now);
            image = xrayImageRepository.save(image);
            result.put("captureDate", now.toString());
            xrayImageId = image.getId();

            result.put("xrayImageId", xrayImageId);
            result.put("imageUrl", imageUrl);
            result.put("analyzedAt", now.toString());

            XrayAnalysis analysis = xrayAnalysisRepository.save(XrayAnalysis.builder()
                    .xrayImage(image)
                    .result(objectMapper.writeValueAsString(result))
                    .detectedIssue(truncate(String.valueOf(result.getOrDefault("conclusion", "")), 4000))
                    .confidenceScore(toBigDecimal(result.get("overallConfidence")))
                    .analyzedAt(now)
                    .build());
            analysisId = analysis.getId();
        } catch (Exception e) {
            log.warn("Không lưu được phim/kết quả X-quang vào hồ sơ: {}", e.getMessage());
            result.put("storageWarning", "Kết quả AI chưa được lưu vào hồ sơ bệnh án: " + e.getMessage());
        }
        result.put("analysisId", analysisId);
        result.put("xrayImageId", xrayImageId);
        result.put("imageUrl", imageUrl);
        result.put("analyzedAt", now.toString());
    }

    private Map<String, Object> notDentalResult(Map<String, Object> info, Map<String, Object> pipeline, long startedAt) {
        return notDentalResult(info, pipeline, startedAt, triageModel);
    }

    private Map<String, Object> notDentalResult(Map<String, Object> info, Map<String, Object> pipeline, long startedAt, String modelName) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("isDentalRadiograph", false);
        r.put("imageType", "OTHER");
        r.put("imageQuality", info.get("imageQuality"));
        r.put("teeth", List.of());
        r.put("findings", List.of());
        String reason = info.get("reason") != null ? String.valueOf(info.get("reason"))
                : (info.get("summary") != null ? String.valueOf(info.get("summary")) : "");
        r.put("summary", reason.isBlank() ? "Ảnh tải lên không phải phim X-quang nha khoa." : reason);
        r.put("conclusion", "Không đọc phim – ảnh không hợp lệ. Ảnh KHÔNG được lưu vào hồ sơ bệnh án.");
        r.put("recommendations", List.of("Tải lên phim Panorama, cận chóp, cánh cắn hoặc sọ nghiêng (JPEG/PNG xuất từ phần mềm máy chụp)."));
        r.put("overallConfidence", 0);
        r.put("validationWarnings", List.of());
        pipeline.put("durationMs", System.currentTimeMillis() - startedAt);
        r.put("pipeline", pipeline);
        r.put("model", modelName);
        r.put("disclaimer", DISCLAIMER);
        return r;
    }

    private String resolveImageType(Map<String, Object> triage, String declaredType, double aspectRatio) {
        if (triage != null && triage.get("imageType") != null) {
            String t = String.valueOf(triage.get("imageType")).toUpperCase(Locale.ROOT).trim();
            double conf = XrayFindingValidatorAccess.num(triage.get("imageTypeConfidence"));
            if (IMAGE_TYPES.contains(t) && !"OTHER".equals(t) && (conf == 0 || conf >= 60 || declaredType == null)) {
                return t;
            }
        }
        if (declaredType != null) return declaredType;
        if (aspectRatio > 1.45) return "PANORAMIC";
        return "OTHER";
    }

    private String summarizeTriage(Map<String, Object> triage) {
        if (triage == null) return null;
        StringBuilder sb = new StringBuilder();
        Object region = triage.get("anatomicRegion");
        if (region != null) sb.append("vùng chụp: ").append(region).append("; ");
        Object dentition = triage.get("dentition");
        if (dentition != null) sb.append("bộ răng: ").append(dentition).append("; ");
        Object orientation = triage.get("orientation");
        if (orientation != null) sb.append("định hướng: ").append(orientation).append("; ");
        if (triage.get("imageQuality") instanceof Map<?, ?> q && q.get("notes") != null) {
            sb.append("chất lượng: ").append(q.get("rating")).append(" – ").append(q.get("notes"));
        }
        return sb.toString();
    }

    private String qualityRating(Map<String, Object> triage) {
        if (triage != null && triage.get("imageQuality") instanceof Map<?, ?> q && q.get("rating") != null) {
            return String.valueOf(q.get("rating")).toUpperCase(Locale.ROOT);
        }
        return "";
    }

    /** Độ tin cậy tổng thể: không vượt quá mô hình tự đánh giá, bị trừ theo cảnh báo nghiệp vụ và chất lượng phim. */
    private double calibrateOverall(Map<String, Object> result, List<Map<String, Object>> findings,
                                    List<Map<String, Object>> warnings) {
        double model = clampConfidence(result.get("overallConfidence"));
        if (model == 0) {
            model = findings.isEmpty() ? 80 : findings.stream()
                    .mapToDouble(f -> XrayFindingValidatorAccess.num(f.get("confidence"))).average().orElse(70);
        }
        long serious = warnings.stream().filter(w -> "WARNING".equals(w.get("level"))).count();
        double c = model - serious * 4;
        if (result.get("imageQuality") instanceof Map<?, ?> q && "POOR".equalsIgnoreCase(String.valueOf(q.get("rating")))) {
            c = Math.min(c, 65);
        }
        return Math.round(Math.max(0, Math.min(99, c)) * 10.0) / 10.0;
    }

    // =====================================================================================================
    // Helpers – chuẩn hoá dữ liệu
    // =====================================================================================================

    private void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Vui lòng chọn file phim X-quang.");
        }
        String mime = normalizeMime(file.getContentType());
        if (!SUPPORTED_MIME.contains(mime)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Định dạng chưa hỗ trợ. Vui lòng xuất phim (kể cả DICOM) sang JPEG, PNG hoặc WEBP trước khi tải lên.");
        }
    }

    private String normalizeMime(String contentType) {
        if (contentType == null) return "image/jpeg";
        String c = contentType.toLowerCase(Locale.ROOT).trim();
        return "image/jpg".equals(c) ? "image/jpeg" : c;
    }

    private String normalizeDeclaredType(String imageType) {
        if (imageType == null || imageType.isBlank()) return null;
        String t = imageType.toUpperCase(Locale.ROOT).trim();
        if ("AUTO".equals(t) || "OTHER".equals(t)) return null;
        return IMAGE_TYPES.contains(t) ? t : null;
    }

    private Integer parseAge(String age) {
        if (age == null) return null;
        try {
            String digits = age.replaceAll("[^0-9]", "");
            if (digits.isEmpty()) return null;
            int a = Integer.parseInt(digits);
            return a > 0 && a < 120 ? a : null;
        } catch (Exception e) {
            return null;
        }
    }

    private Map<String, Object> parseJson(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalStateException("AI không trả về nội dung (json rỗng)");
        }
        String text = raw.trim();
        if (text.startsWith("```")) {
            text = text.replaceFirst("^```(?:json)?\\s*", "").replaceFirst("\\s*```\\s*$", "");
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            log.warn("AI trả về nội dung không phải JSON: {}", truncate(raw, 500));
            throw new IllegalStateException("Kết quả AI không đúng định dạng json");
        }
        try {
            return objectMapper.readValue(text.substring(start, end + 1), new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            log.warn("Parse JSON AI thất bại: {} | raw={}", e.getMessage(), truncate(raw, 500));
            throw new IllegalStateException("Kết quả AI không đúng định dạng json: " + e.getMessage());
        }
    }

    private Map<String, Object> parseStored(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        try {
            return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    /** Chuẩn hoá các trường tổng quát + sơ đồ răng. */
    private Map<String, Object> normalizeTop(Map<String, Object> in) {
        Map<String, Object> out = new LinkedHashMap<>(in);
        out.put("isDentalRadiograph", !Boolean.FALSE.equals(in.get("isDentalRadiograph")));
        out.put("overallConfidence", clampConfidence(in.get("overallConfidence")));
        if (in.get("imageType") != null) out.put("imageType", String.valueOf(in.get("imageType")).toUpperCase(Locale.ROOT).trim());

        Map<Integer, Map<String, Object>> teethByNo = new TreeMap<>();
        if (in.get("teeth") instanceof List<?> teeth) {
            for (Object o : teeth) {
                if (!(o instanceof Map<?, ?> t)) continue;
                Integer no = toToothNumber(t.get("toothNumber"));
                if (no == null) continue;
                Map<String, Object> tooth = new LinkedHashMap<>();
                tooth.put("toothNumber", no);
                tooth.put("status", t.get("status") != null ? String.valueOf(t.get("status")).toUpperCase(Locale.ROOT).trim() : "NORMAL");
                tooth.put("note", t.get("note") != null ? String.valueOf(t.get("note")) : "");
                teethByNo.put(no, tooth);
            }
        }
        out.put("teeth", new ArrayList<>(teethByNo.values()));

        if (!(in.get("recommendations") instanceof List<?>)) {
            out.put("recommendations", in.get("recommendations") != null
                    ? List.of(String.valueOf(in.get("recommendations"))) : List.of());
        }
        out.remove("findings");
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> normalizeFindings(Object raw) {
        List<Map<String, Object>> findings = new ArrayList<>();
        if (!(raw instanceof List<?> list)) return findings;
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> f)) continue;
            Map<String, Object> finding = new LinkedHashMap<>((Map<String, Object>) f);
            finding.put("toothNumber", toToothNumber(f.get("toothNumber")));
            finding.put("confidence", clampConfidence(f.get("confidence")));
            String sev = f.get("severity") != null ? String.valueOf(f.get("severity")).trim() : "Trung bình";
            finding.put("severity", SEVERITIES.contains(sev) ? sev : "Trung bình");
            finding.put("type", f.get("type") != null ? String.valueOf(f.get("type")).toUpperCase(Locale.ROOT).trim() : "OTHER");
            finding.put("box_2d", normalizeBox(f.get("box_2d")));
            if (finding.get("requiresClinicalCheck") == null) finding.put("requiresClinicalCheck", true);
            findings.add(finding);
        }
        return findings;
    }

    private void assignIdsAndSort(List<Map<String, Object>> findings) {
        findings.sort(Comparator
                .comparing((Map<String, Object> f) -> f.get("toothNumber") instanceof Integer n ? n : 999)
                .thenComparing(f -> -XrayFindingValidatorAccess.num(f.get("confidence"))));
        int idx = 0;
        for (Map<String, Object> f : findings) {
            Object no = f.get("toothNumber");
            f.put("id", "ai-" + (no != null ? no : "x") + "-" + (idx++));
        }
    }

    private Integer toToothNumber(Object v) {
        if (v == null) return null;
        try {
            String s = String.valueOf(v).replaceAll("[^0-9]", "");
            if (s.isEmpty()) return null;
            int n = Integer.parseInt(s);
            return VALID_FDI.contains(n) ? n : null;
        } catch (Exception e) {
            return null;
        }
    }

    private double clampConfidence(Object v) {
        double d = XrayFindingValidatorAccess.num(v);
        if (d > 0 && d <= 1) d = d * 100;
        d = Math.max(0, Math.min(100, d));
        return Math.round(d * 10.0) / 10.0;
    }

    private List<Integer> normalizeBox(Object v) {
        if (!(v instanceof List<?> l) || l.size() != 4) return null;
        try {
            List<Integer> box = new ArrayList<>(4);
            for (Object o : l) {
                int n = (int) Math.round(Double.parseDouble(String.valueOf(o)));
                box.add(Math.max(0, Math.min(1000, n)));
            }
            if (box.get(2) <= box.get(0) || box.get(3) <= box.get(1)) return null;
            return box;
        } catch (Exception e) {
            return null;
        }
    }

    private BigDecimal toBigDecimal(Object v) {
        try {
            return BigDecimal.valueOf(Double.parseDouble(String.valueOf(v))).setScale(2, RoundingMode.HALF_UP);
        } catch (Exception e) {
            return null;
        }
    }

    private static void stage(List<Map<String, Object>> stages, String name, String status, String model, String note) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("name", name);
        s.put("status", status);
        if (model != null) s.put("model", model);
        if (note != null) s.put("note", note);
        stages.add(s);
    }

    private static List<String> distinct(String... models) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String m : models) if (m != null && !m.isBlank()) set.add(m.trim());
        return new ArrayList<>(set);
    }

    private static String shortError(Throwable e) {
        String m = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        return m.length() > 160 ? m.substring(0, 160) + "…" : m;
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static Set<Integer> buildValidFdi() {
        Set<Integer> set = new HashSet<>();
        for (int q = 1; q <= 4; q++) for (int t = 1; t <= 8; t++) set.add(q * 10 + t);
        for (int q = 5; q <= 8; q++) for (int t = 1; t <= 5; t++) set.add(q * 10 + t);
        return Collections.unmodifiableSet(set);
    }

    /** Truy cập tiện ích số học của validator (package khác). */
    private static final class XrayFindingValidatorAccess {
        static double num(Object v) {
            if (v == null) return 0;
            if (v instanceof Number n) return n.doubleValue();
            try {
                return Double.parseDouble(String.valueOf(v).replace("%", "").trim());
            } catch (Exception e) {
                return 0;
            }
        }
    }

    /** MultipartFile giữ dữ liệu trong RAM để chạy upload Cloudinary song song an toàn luồng. */
    private record InMemoryMultipartFile(String name, String originalFilename, String contentType, byte[] content)
            implements MultipartFile {
        @Override public String getName() { return name; }
        @Override public String getOriginalFilename() { return originalFilename; }
        @Override public String getContentType() { return contentType; }
        @Override public boolean isEmpty() { return content == null || content.length == 0; }
        @Override public long getSize() { return content == null ? 0 : content.length; }
        @Override public byte[] getBytes() { return content; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(content); }
        @Override public void transferTo(File dest) throws IOException { Files.write(dest.toPath(), content); }
    }
}
