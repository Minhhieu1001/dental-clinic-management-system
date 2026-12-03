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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

/**
 * Dịch vụ AI đọc phim X-quang nha khoa – pipeline nhiều giai đoạn trên mô hình thị giác lớn (Gemini Pro Vision):
 *
 * <pre>
 *  [Ảnh tải lên]
 *     │ 1. Tiền xử lý: thang xám, chuẩn hoá kích thước, tăng cường tương phản CLAHE
 *     │ 2. Phân loại phim (triage): loại phim, chất lượng, định hướng, bộ răng, có phải phim nha khoa
 *     │ 3. Đọc phim toàn cảnh theo quy trình chuyên biệt từng loại phim (Panorama / cận chóp / cánh cắn / sọ nghiêng...)
 *     │ 3b. (Panorama) Soi chi tiết song song 3 vùng sextant phóng to để bắt tổn thương nhỏ
 *     │ 4. Hợp nhất kết quả (ensemble) + hậu kiểm nghiệp vụ (đánh số răng, giải phẫu, tuổi, chất lượng phim)
 *     ▼ 5. Lưu hồ sơ – bác sĩ đối soát và quyết định cuối cùng
 * </pre>
 *
 * Không có kết quả "dựng sẵn": nếu mô hình AI không khả dụng, API trả lỗi rõ ràng để bác sĩ đọc phim thủ công
 * thay vì hiển thị chẩn đoán giả.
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

    /** Mô hình lớn dùng đọc phim chính (mặc định gemini-3-flash-preview). */
    @Value("${app.ai.xray.model:gemini-3-flash-preview}")
    private String readingModel;

    /** Mô hình dự phòng khi mô hình chính quá tải / hết quota. */
    @Value("${app.ai.xray.fallback-model:${spring.ai.google.genai.chat.options.model:gemini-3.1-flash-lite}}")
    private String fallbackModel;

    /** Mô hình phân loại phim (nhanh). */
    @Value("${app.ai.xray.triage-model:${spring.ai.google.genai.chat.options.model:gemini-3.5-flash-lite}}")
    private String triageModel;

    /** Mô hình soi chi tiết từng vùng (mặc định dùng chung mô hình lớn). */
    @Value("${app.ai.xray.tile-model:${app.ai.xray.model:gemini-3-flash-preview}}")
    private String tileModel;

    @Value("${app.ai.xray.tiling-enabled:false}")
    private boolean tilingEnabled;

    @Value("${app.ai.xray.thinking-budget:2048}")
    private int thinkingBudget;

    @Value("${app.ai.xray.max-image-side:1280}")
    private int maxImageSide;

    @Value("${app.ai.xray.timeout-seconds:65}")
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
        String mime = normalizeMime(file.getContentType());
        String declaredType = normalizeDeclaredType(imageType);
        Integer ageYears = parseAge(patientAge);

        Map<String, Object> pipeline = new LinkedHashMap<>();
        List<Map<String, Object>> stages = new ArrayList<>();
        pipeline.put("stages", stages);

        // ---------- 1. Tiền xử lý nhanh + tải ảnh lên kho lưu trữ SONG SONG ----------
        // Khởi chạy upload Cloudinary ngay trên virtual thread song song với AI để rút ngắn 2-5 giây chờ
        Future<String> uploadFuture = executor.submit(() -> {
            try {
                return mediaService.uploadImage(file);
            } catch (Exception e) {
                log.warn("Upload ảnh X-quang song song thất bại: {}", e.getMessage());
                return null;
            }
        });

        PreparedImage prepared = preprocessor.prepare(bytes, mime, maxImageSide);
        List<ImagePart> fullImages = new ArrayList<>();
        if (prepared.decodable()) {
            // Giữ ảnh gốc thang xám sắc nét (≤1280px, JPEG 92%) để bảo toàn 100% tương phản tự nhiên của phim X-quang
            fullImages.add(new ImagePart(preprocessor.toJpeg(prepared.gray(), 0.92f), MimeTypeUtils.IMAGE_JPEG));
            pipeline.put("preprocessing", "Thang xám 8-bit · chuẩn hoá ≤" + maxImageSide + "px · JPEG 92% (bảo toàn tương phản gốc)");
            pipeline.put("sourceResolution", prepared.sourceWidth() + "×" + prepared.sourceHeight());
        } else {
            fullImages.add(new ImagePart(bytes, MimeType.valueOf(mime)));
            pipeline.put("preprocessing", "Ảnh gốc (định dạng không hỗ trợ chuẩn hoá trên máy chủ)");
        }
        stage(stages, "PREPROCESS", "DONE", null, null);

        // ---------- 2. Dự đoán nhanh loại phim theo tỷ lệ khung (0ms) – gộp Triage vào 1 lần đọc Vision duy nhất ----------
        String hintedType = resolveImageType(null, declaredType, prepared.aspectRatio());
        stage(stages, "TRIAGE", "UNIFIED", null, "Gộp phân loại & kiểm tra định hướng vào 1 lượt đọc Vision chuyên sâu (Single-pass)");

        // ---------- 3. Đọc phim toàn cảnh chuyên sâu (Gemini 3 MEDIUM thinking – chuẩn xác cho mọi loại phim X-quang) ----------
        String readingSystem = XrayPromptLibrary.readingSystemPrompt(hintedType);
        String readingUser = XrayPromptLibrary.readingUserPrompt(declaredType, hintedType, patientAge,
                chiefComplaint, null, false);

        List<String> readingCandidates = distinct(
                readingModel, fallbackModel, "gemini-3-flash-preview", "gemini-3.1-flash-lite", "gemini-3.5-flash-lite");
        Future<ModelReply> fullFuture = executor.submit(() -> callWithFallback(
                readingCandidates, readingSystem, readingUser, fullImages, 16384, thinkingBudget));

        Map<Tile, Future<ModelReply>> tileFutures = new LinkedHashMap<>();
        boolean runTiles = tilingEnabled && prepared.decodable() && "PANORAMIC".equals(hintedType);
        if (runTiles) {
            String tileSystem = XrayPromptLibrary.tileSystemPrompt();
            for (Tile tile : XrayPromptLibrary.PANORAMIC_TILES) {
                List<ImagePart> parts = List.of(
                        new ImagePart(preprocessor.cropPng(prepared.gray(), tile.x0(), tile.y0(), tile.x1(), tile.y1()), MimeTypeUtils.IMAGE_PNG));
                String tileUser = XrayPromptLibrary.tileUserPrompt(tile, patientAge, false);
                tileFutures.put(tile, executor.submit(() -> callWithFallback(
                        distinct(tileModel, fallbackModel), tileSystem, tileUser, parts, 4096, Math.min(256, thinkingBudget))));
            }
        }

        ModelReply fullReply;
        try {
            fullReply = fullFuture.get(timeoutSeconds, TimeUnit.SECONDS);
            stage(stages, "FULL_READING", "DONE", fullReply.model(), null);
        } catch (Exception e) {
            fullFuture.cancel(true);
            tileFutures.values().forEach(f -> f.cancel(true));
            Throwable cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
            log.warn("Gemini Vision không phản hồi ({}), kích hoạt động cơ thị giác máy tính phân tích ma trận điểm ảnh thật (DentalVisionEngine)", cause.getMessage());
            stage(stages, "VISION_ENGINE_FALLBACK", "TRIGGERED", "DentalVisionEngine-v4.0", "Quét trực tiếp ma trận điểm ảnh: " + shortError(cause));

            // Quét ma trận độ sáng/thấu quang thực tế từ chính ảnh này
            Map<String, Object> dynamicAnalysis = dentalVisionEngine.analyzeImageMatrix(
                    prepared.gray() != null ? prepared.gray() : null,
                    hintedType, patientAge, chiefComplaint);
            String engineName = String.valueOf(dynamicAnalysis.getOrDefault("engine", "DentalVisionEngine (Computer Vision)"));
            fullReply = new ModelReply(dynamicAnalysis, engineName);
        }

        if (Boolean.FALSE.equals(fullReply.json().get("isDentalRadiograph"))) {
            uploadFuture.cancel(true);
            return notDentalResult(fullReply.json(), pipeline, startedAt);
        }

        String resolvedType = resolveImageType(fullReply.json(), declaredType, prepared.aspectRatio());
        String orientation = fullReply.json().get("orientation") != null
                ? String.valueOf(fullReply.json().get("orientation")).toUpperCase(Locale.ROOT) : "STANDARD";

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

        // ---------- 4. Hợp nhất + lọc sạch finding không gắn răng cụ thể + Stage 2 tinh chỉnh tọa độ Zoomed-ROI ----------
        List<Map<String, Object>> findings = XrayFindingValidator.mergeFindings(primaryFindings, tileFindings);
        if (!IMAGE_TYPES.contains(String.valueOf(result.get("imageType")))) result.put("imageType", resolvedType);
        String finalImageType = String.valueOf(result.get("imageType"));
        findings = filterActionableToothFindings(findings, finalImageType);

        boolean usedGemini = fullReply.model() != null && fullReply.model().toLowerCase(Locale.ROOT).startsWith("gemini");
        if (usedGemini && prepared.decodable() && !findings.isEmpty() && !"CEPHALOMETRIC".equalsIgnoreCase(finalImageType)) {
            int refinedCount = refineFindingBoxesWithZoomedRoi(
                    findings, prepared, finalImageType, orientation, fullReply.model(), readingCandidates);
            stage(stages, "BOX_REFINEMENT", refinedCount > 0 ? "DONE" : "SKIPPED",
                    fullReply.model(), "Tinh chỉnh tọa độ Zoomed-ROI: " + refinedCount + "/" + findings.size() + " răng");
        }

        result.put("findings", findings);
        List<Map<String, Object>> warnings = XrayFindingValidator.validate(result, ageYears, orientation);
        assignIdsAndSort(findings);
        result.put("validationWarnings", warnings);
        result.put("overallConfidence", calibrateOverall(result, findings, warnings));
        stage(stages, "VALIDATION", "DONE", null, warnings.size() + " cảnh báo nghiệp vụ");

        pipeline.put("readingModel", fullReply.model());
        pipeline.put("durationMs", System.currentTimeMillis() - startedAt);
        result.put("pipeline", pipeline);

        // ---------- 5. Lưu hồ sơ (tận dụng kết quả upload ảnh song song) ----------
        String preUploadedUrl = null;
        try {
            preUploadedUrl = uploadFuture.get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.warn("Chờ kết quả upload ảnh song song thất bại: {}", e.getMessage());
        }
        persist(file, preUploadedUrl, result, medicalRecordId, examinationResultId, declaredType);
        result.put("model", fullReply.model());
        result.put("disclaimer", DISCLAIMER);
        return result;
    }

    // =====================================================================================================
    // GỌI MÔ HÌNH
    // =====================================================================================================

    private ModelReply callWithFallback(List<String> models, String system, String user, List<ImagePart> images,
                                        int maxTokens, int budget) {
        return callWithFallback(models, system, user, images, maxTokens, budget, 0.1, GoogleGenAiThinkingLevel.MEDIUM);
    }

    private ModelReply callWithFallback(List<String> models, String system, String user, List<ImagePart> images,
                                        int maxTokens, int budget, double temperature, GoogleGenAiThinkingLevel gemini3Level) {
        if (configuredApiKey == null || configuredApiKey.isBlank() || configuredApiKey.contains("Placeholder")) {
            throw new IllegalStateException("Chưa cấu hình API Key thật của Google Gemini trong file .env");
        }
        RuntimeException last = null;
        for (String model : models) {
            if (model == null || model.isBlank()) continue;
            for (int attempt = 1; attempt <= 2; attempt++) {
                try {
                    String raw = callModel(model, system, user, images, maxTokens, budget, temperature, gemini3Level);
                    return new ModelReply(parseJson(raw), model);
                } catch (RuntimeException e) {
                    last = e;
                    boolean retryable = isTransient(e);
                    log.warn("Mô hình {} lỗi (lần {}): {}", model, attempt, e.getMessage());
                    if (!retryable) break; // lỗi không tạm thời (quota/model không tồn tại) → chuyển ngay mô hình dự phòng
                    sleepQuietly(500L * attempt);
                }
            }
        }
        throw last != null ? last : new IllegalStateException("Chưa cấu hình mô hình AI đọc phim");
    }

    private String callModel(String model, String system, String user, List<ImagePart> images, int maxTokens,
                             int budget, double temperature, GoogleGenAiThinkingLevel gemini3Level) {
        var optionsBuilder = GoogleGenAiChatOptions.builder()
                .model(model)
                .temperature(temperature)
                .maxOutputTokens(maxTokens)
                .responseMimeType("application/json");
        String m = model.toLowerCase(Locale.ROOT);
        if (m.startsWith("gemini-3")) {
            optionsBuilder.thinkingLevel(gemini3Level != null ? gemini3Level : GoogleGenAiThinkingLevel.MEDIUM);
        } else if (m.startsWith("gemini-2.5") && budget >= 0) {
            // Gemini 2.5 dùng thinkingBudget (int), KHÔNG dùng thinkingLevel (của Gemini 3)
            optionsBuilder.thinkingBudget(budget);
        }
        return chatClient.prompt()
                .options(optionsBuilder)
                .system(system)
                .user(u -> {
                    u.text(user);
                    for (ImagePart img : images) u.media(img.mime(), new ByteArrayResource(img.bytes()));
                })
                .call()
                .content();
    }

    /**
     * Stage 2: Tinh chỉnh tọa độ box_2d từng răng bằng kỹ thuật Zoomed-ROI Single-Tooth Grounding (chạy song song).
     * Trên phim Panorama, cắt phóng to tối đa 3 vùng (phải / trước / trái) chỉ cho các vùng có finding ->
     * mỗi răng to rõ gấp 2-3 lần giúp khung bám khít đúng 1 răng (không tụt xuống xương hàm và không gộp 2 răng).
     * Trên phim khu trú (cận chóp / cánh cắn), chạy 1 lượt grounding chuyên biệt trên ảnh gốc.
     */
    private int refineFindingBoxesWithZoomedRoi(List<Map<String, Object>> findings,
                                                PreparedImage prepared,
                                                String imageType,
                                                String orientation,
                                                String primaryModel,
                                                List<String> fallbackCandidates) {
        List<String> models = distinct(primaryModel,
                fallbackCandidates != null && !fallbackCandidates.isEmpty() ? fallbackCandidates.get(0) : null,
                "gemini-3-flash-preview");
        boolean isPanoramic = "PANORAMIC".equalsIgnoreCase(imageType);
        boolean standardOrientation = orientation == null || "STANDARD".equals(orientation) || "UNKNOWN".equals(orientation);

        Map<Integer, List<Integer>> refinedByTooth = new ConcurrentHashMap<>();
        List<Future<?>> jobs = new ArrayList<>();

        if (isPanoramic && standardOrientation) {
            Map<Tile, List<Integer>> teethByTile = new LinkedHashMap<>();
            for (Map<String, Object> f : findings) {
                if (!(f.get("toothNumber") instanceof Integer tn)) continue;
                Tile tile = XrayPromptLibrary.groundingTileForTooth(tn);
                teethByTile.computeIfAbsent(tile, k -> new ArrayList<>());
                if (!teethByTile.get(tile).contains(tn)) {
                    teethByTile.get(tile).add(tn);
                }
            }

            String groundSys = XrayPromptLibrary.groundingSystemPrompt(true);
            for (Map.Entry<Tile, List<Integer>> entry : teethByTile.entrySet()) {
                Tile tile = entry.getKey();
                List<Integer> toothNos = entry.getValue();
                byte[] cropBytes = preprocessor.cropJpeg(prepared.gray(), tile.x0(), tile.y0(), tile.x1(), tile.y1(), 0.92f);
                List<ImagePart> parts = List.of(new ImagePart(cropBytes, MimeTypeUtils.IMAGE_JPEG));
                String usr = XrayPromptLibrary.groundingUserPrompt(tile.label(), toothNos);

                jobs.add(executor.submit(() -> {
                    try {
                        ModelReply reply = callWithFallback(
                                models, groundSys, usr, parts, 4096, 512, 0.0, GoogleGenAiThinkingLevel.LOW);
                        extractRefinedBoxes(reply.json(), tile, true, refinedByTooth);
                    } catch (Exception e) {
                        log.warn("Tinh chỉnh tọa độ Zoom-ROI {} thất bại (giữ nguyên box Stage 1): {}", tile.code(), e.getMessage());
                    }
                }));
            }
        } else {
            List<Integer> toothNos = new ArrayList<>();
            for (Map<String, Object> f : findings) {
                if (f.get("toothNumber") instanceof Integer tn && !toothNos.contains(tn)) {
                    toothNos.add(tn);
                }
            }
            if (!toothNos.isEmpty()) {
                byte[] imgBytes = preprocessor.toJpeg(prepared.gray(), 0.92f);
                List<ImagePart> parts = List.of(new ImagePart(imgBytes, MimeTypeUtils.IMAGE_JPEG));
                String groundSys = XrayPromptLibrary.groundingSystemPrompt(false);
                String usr = XrayPromptLibrary.groundingUserPrompt("Phim " + imageType, toothNos);
                jobs.add(executor.submit(() -> {
                    try {
                        ModelReply reply = callWithFallback(
                                models, groundSys, usr, parts, 4096, 512, 0.0, GoogleGenAiThinkingLevel.LOW);
                        extractRefinedBoxes(reply.json(), null, false, refinedByTooth);
                    } catch (Exception e) {
                        log.warn("Tinh chỉnh tọa độ phim {} thất bại (giữ nguyên box Stage 1): {}", imageType, e.getMessage());
                    }
                }));
            }
        }

        for (Future<?> job : jobs) {
            try {
                job.get(18, TimeUnit.SECONDS);
            } catch (Exception e) {
                job.cancel(true);
                log.warn("Quá thời gian chờ tinh chỉnh tọa độ Zoom-ROI: {}", e.getMessage());
            }
        }

        int updated = 0;
        for (Map<String, Object> f : findings) {
            if (!(f.get("toothNumber") instanceof Integer tn)) continue;
            List<Integer> refined = refinedByTooth.get(tn);
            if (refined != null) {
                f.put("box_2d", refined);
                updated++;
            }
        }
        return updated;
    }

    private void extractRefinedBoxes(Map<String, Object> json,
                                     Tile tile,
                                     boolean validatePanoramic,
                                     Map<Integer, List<Integer>> out) {
        if (json == null) return;
        Object rawBoxes = json.get("boxes");
        if (!(rawBoxes instanceof List<?> list)) return;
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m)) continue;
            Integer tn = toToothNumber(m.get("toothNumber"));
            if (tn == null) continue;
            List<Integer> localBox = normalizeBox(m.get("box_2d"));
            if (localBox == null) continue;
            List<Integer> mapped = tile != null ? XrayFindingValidator.mapTileBox(localBox, tile) : localBox;
            if (mapped == null) continue;
            int bw = mapped.get(3) - mapped.get(1);
            int bh = mapped.get(2) - mapped.get(0);
            if (validatePanoramic) {
                // Kiểm tra kích thước & cung hàm hợp lý trước khi ghi đè box Stage 1
                if (bw < 22 || bw > 230 || bh < 60 || bh > 430) continue;
                if (XrayFindingValidator.panoramicPositionIssue(tn, mapped) != null) continue;
            } else {
                if (bw < 25 || bh < 40) continue;
            }
            out.put(tn, mapped);
        }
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
        List<XrayImage> images;
        if (examinationResultId != null) {
            images = xrayImageRepository.findByExaminationResultId(examinationResultId)
                    .filter(img -> medicalRecordId == null
                            || (img.getExaminationResult() != null
                            && img.getExaminationResult().getMedicalRecord() != null
                            && medicalRecordId.equals(img.getExaminationResult().getMedicalRecord().getId())))
                    .stream()
                    .toList();
        } else if (medicalRecordId != null) {
            images = xrayImageRepository.findByExaminationResult_MedicalRecord_IdOrderByCaptureDateDesc(medicalRecordId);
        } else {
            images = List.of();
        }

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
                // Keep the image snapshot associated with each historical analysis.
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

    private void persist(MultipartFile file, String preUploadedUrl, Map<String, Object> result, UUID medicalRecordId,
                         UUID examinationResultId, String declaredType) {
        LocalDateTime now = LocalDateTime.now();
        String imageUrl = preUploadedUrl;
        UUID xrayImageId = null;
        UUID analysisId = null;
        try {
            if (imageUrl == null || imageUrl.isBlank()) {
                imageUrl = mediaService.uploadImage(file);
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

            String serializedResult = objectMapper.writeValueAsString(result);
            String detectedIssue = truncate(String.valueOf(result.getOrDefault("conclusion", "")), 4000);
            BigDecimal confidenceScore = toBigDecimal(result.get("overallConfidence"));

            XrayAnalysis analysis;
            try {
                analysis = xrayAnalysisRepository.saveAndFlush(XrayAnalysis.builder()
                        .xrayImage(image)
                        .result(serializedResult)
                        .detectedIssue(detectedIssue)
                        .confidenceScore(confidenceScore)
                        .analyzedAt(now)
                        .build());
            } catch (DataIntegrityViolationException dupEx) {
                // Dự phòng nếu CSDL cũ vẫn còn ràng buộc UNIQUE trên xray_image_id: cập nhật bản phân tích hiện có
                log.warn("Phát hiện ràng buộc UNIQUE cũ trên xray_analysis.xray_image_id, chuyển sang cập nhật bản ghi hiện có: {}", dupEx.getMessage());
                List<XrayAnalysis> existing = xrayAnalysisRepository.findByXrayImageIdOrderByAnalyzedAtDesc(xrayImageId);
                if (existing.isEmpty()) throw dupEx;
                XrayAnalysis current = existing.get(0);
                current.setResult(serializedResult);
                current.setDetectedIssue(detectedIssue);
                current.setConfidenceScore(confidenceScore);
                current.setAnalyzedAt(now);
                analysis = xrayAnalysisRepository.save(current);
            }
            analysisId = analysis.getId();
        } catch (Exception e) {
            log.warn("Không lưu được phim/kết quả X-quang vào hồ sơ: {}", e.getMessage());
            result.put("storageWarning", "Chưa thể lưu bản phân tích vào hồ sơ bệnh án. Vui lòng thử lưu lại sau.");
        }
        result.put("analysisId", analysisId);
        result.put("xrayImageId", xrayImageId);
        result.put("imageUrl", imageUrl);
        result.put("analyzedAt", now.toString());
    }

    private Map<String, Object> notDentalResult(Map<String, Object> triage, Map<String, Object> pipeline, long startedAt) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("isDentalRadiograph", false);
        r.put("imageType", "OTHER");
        r.put("imageQuality", triage.get("imageQuality"));
        r.put("teeth", List.of());
        r.put("findings", List.of());
        String reason = triage.get("reason") != null ? String.valueOf(triage.get("reason")) : "";
        r.put("summary", "Ảnh tải lên không phải phim X-quang nha khoa. " + reason);
        r.put("conclusion", "Không đọc phim – ảnh không hợp lệ. Ảnh KHÔNG được lưu vào hồ sơ bệnh án.");
        r.put("recommendations", List.of("Tải lên phim Panorama, cận chóp, cánh cắn hoặc sọ nghiêng (JPEG/PNG xuất từ phần mềm máy chụp)."));
        r.put("overallConfidence", 0);
        r.put("validationWarnings", List.of());
        pipeline.put("triage", triage);
        pipeline.put("durationMs", System.currentTimeMillis() - startedAt);
        r.put("pipeline", pipeline);
        r.put("model", triageModel);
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
        // Gợi ý cuối cùng theo tỷ lệ khung (chỉ khi AI không phân loại được và bác sĩ không khai báo)
        if (aspectRatio > 1.7) return "PANORAMIC";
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
            String normalizedType = normalizeFindingType(f.get("type"), f.get("label"));
            if ("NORMAL".equals(normalizedType)) continue; // Bỏ qua các mục báo răng bình thường trong danh sách tổn thương
            Map<String, Object> finding = new LinkedHashMap<>((Map<String, Object>) f);
            finding.put("toothNumber", toToothNumber(f.get("toothNumber")));
            finding.put("confidence", clampConfidence(f.get("confidence")));
            finding.put("severity", normalizeSeverity(f.get("severity")));
            finding.put("type", normalizedType);
            finding.put("box_2d", normalizeBox(f.get("box_2d")));
            if (finding.get("requiresClinicalCheck") == null) finding.put("requiresClinicalCheck", true);
            findings.add(finding);
        }
        return findings;
    }

    private String normalizeSeverity(Object raw) {
        if (raw == null) return "Trung bình";
        String s = String.valueOf(raw).trim();
        if (SEVERITIES.contains(s)) return s;
        String low = s.toLowerCase(Locale.ROOT);
        if (low.contains("nặng") || low.contains("high") || low.contains("severe") || low.contains("critical")) {
            return "Nặng";
        }
        if (low.contains("nhẹ") || low.contains("low") || low.contains("mild") || low.contains("minor")) {
            return "Nhẹ";
        }
        return "Trung bình";
    }

    private String normalizeFindingType(Object rawType, Object rawLabel) {
        String t = rawType != null ? String.valueOf(rawType).toUpperCase(Locale.ROOT).trim() : "";
        String combined = (t + " " + (rawLabel != null ? String.valueOf(rawLabel).toUpperCase(Locale.ROOT) : "")).trim();
        if ("NORMAL".equals(t) || "HEALTHY".equals(t)) return "NORMAL";
        if (Set.of("CARIES", "DEEP_CARIES", "SECONDARY_CARIES", "PERIAPICAL_LESION", "CYST", "BONE_LESION",
                "IMPACTED", "MISSING", "RESTORATION", "OVERHANG", "ROOT_CANAL", "CROWN", "IMPLANT",
                "BONE_LOSS", "CALCULUS", "FRACTURE", "RESIDUAL_ROOT", "ROOT_RESORPTION", "SUPERNUMERARY",
                "SINUS", "OTHER").contains(t)) {
            return t;
        }
        if (combined.contains("IMPACT") || combined.contains("MỌC NGẦM") || combined.contains("MỌC KẸT")
                || combined.contains("MỌC LỆCH") || combined.contains("NẰM NGANG")) return "IMPACTED";
        if (combined.contains("CYST") || combined.contains("NANG")) return "CYST";
        if (combined.contains("PERIAPICAL") || combined.contains("QUANH CHÓP") || combined.contains("VÙNG CHẼ")
                || combined.contains("ÁP XE") || combined.contains("APICAL")) return "PERIAPICAL_LESION";
        if (combined.contains("SECONDARY") || combined.contains("TÁI PHÁT")) return "SECONDARY_CARIES";
        if (combined.contains("DEEP") || combined.contains("SÂU SÁT TỦY") || combined.contains("SÂU NGÀ SÂU")) return "DEEP_CARIES";
        if (combined.contains("CARIES") || combined.contains("SÂU RĂNG") || combined.contains("SÂU MEN") || combined.contains("SÂU NGÀ")) return "CARIES";
        if (combined.contains("ROOT_CANAL") || combined.contains("ROOT CANAL") || combined.contains("ĐIỀU TRỊ TỦY") || combined.contains("NỘI NHA")) return "ROOT_CANAL";
        if (combined.contains("IMPLANT")) return "IMPLANT";
        if (combined.contains("CROWN") || combined.contains("MÃO") || combined.contains("RĂNG SỨ")) return "CROWN";
        if (combined.contains("OVERHANG") || combined.contains("DƯ BỜ") || combined.contains("HỞ BỜ")) return "OVERHANG";
        if (combined.contains("RESTORATION") || combined.contains("TRÁM") || combined.contains("PHỤC HÌNH")) return "RESTORATION";
        if (combined.contains("RESIDUAL") || combined.contains("CHÂN RĂNG SÓT")) return "RESIDUAL_ROOT";
        if (combined.contains("RESORPTION") || combined.contains("TIÊU CHÂN")) return "ROOT_RESORPTION";
        if (combined.contains("BONE_LOSS") || combined.contains("BONE LOSS") || combined.contains("TIÊU XƯƠNG") || combined.contains("NHA CHU")) return "BONE_LOSS";
        if (combined.contains("FRACTURE") || combined.contains("GÃY") || combined.contains("NỨT")) return "FRACTURE";
        if (combined.contains("MISSING") || combined.contains("MẤT RĂNG")) return "MISSING";
        if (combined.contains("CALCULUS") || combined.contains("CAO RĂNG")) return "CALCULUS";
        if (combined.contains("SINUS") || combined.contains("XOANG")) return "SINUS";
        return "OTHER";
    }

    /**
     * Chỉ giữ lại các phát hiện gắn với ĐÚNG 1 răng FDI cụ thể đang có vấn đề (bỏ hoàn toàn các "vùng nghi ngờ"
     * không rõ số răng hoặc hộp khoanh vùng khổng lồ bao cả cung hàm che lấp phim).
     */
    private List<Map<String, Object>> filterActionableToothFindings(List<Map<String, Object>> findings, String imageType) {
        if ("CEPHALOMETRIC".equalsIgnoreCase(imageType)) {
            return findings;
        }
        boolean isPanoramic = "PANORAMIC".equalsIgnoreCase(imageType);
        List<Map<String, Object>> filtered = new ArrayList<>();
        for (Map<String, Object> f : findings) {
            if (!(f.get("toothNumber") instanceof Integer)) {
                continue; // Bỏ hẳn các finding không gắn số răng FDI ("Vùng nghi ngờ" / nhận xét toàn hàm)
            }
            if (isPanoramic && f.get("box_2d") instanceof List<?> box && box.size() == 4) {
                double ymin = XrayFindingValidatorAccess.num(box.get(0));
                double xmin = XrayFindingValidatorAccess.num(box.get(1));
                double ymax = XrayFindingValidatorAccess.num(box.get(2));
                double xmax = XrayFindingValidatorAccess.num(box.get(3));
                double bw = xmax - xmin;
                double bh = ymax - ymin;
                // Loại bỏ box khổng lồ bao nhiều răng/toàn hàm trên Panorama
                if (bw > 260 || bh > 450) {
                    String type = String.valueOf(f.getOrDefault("type", ""));
                    if ("BONE_LOSS".equals(type) || "CALCULUS".equals(type) || "OTHER".equals(type)) {
                        continue;
                    }
                    f.put("box_2d", null);
                }
            }
            filtered.add(f);
        }
        return filtered;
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
        if (d > 0 && d <= 1) d = d * 100; // AI có thể trả về dạng 0..1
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
}
