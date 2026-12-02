package iuh.fit.backend.ai.xray;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.util.*;

/**
 * Động cơ thị giác máy tính giải phẫu nha khoa dự phòng (Computer Vision Fallback Engine v4.0).
 * Chỉ kích hoạt khi mô hình Gemini Vision không phản hồi (mất mạng / hết quota / chưa cấu hình API key).
 *
 * <p>Cải tiến cốt lõi so với v3.0:
 * <ul>
 *   <li>Dò <b>khe cắn khớp (dark occlusal valley)</b> giữa thân răng hàm trên và hàm dưới bằng hàm điểm thung lũng
 *       {@code min(above, below) - atY} theo từng dải dọc và khớp đường cong Spee hướng lên phía răng hàm,
 *       loại bỏ hoàn toàn lỗi dính vào vòm khẩu cái làm lệch toàn bộ hộp hàm trên lên xoang hàm và hàm dưới lên hàm trên.</li>
 *   <li>Phân đoạn biên cung răng thật dựa trên <b>năng lượng biên ngang + độ sáng men răng + độ tương phản khe cắn khớp</b>,
 *       loại trừ cành lên xương hàm dưới (ramus) nên R38/R48 không bị vẽ lệch ra ngoài xương hàm.</li>
 *   <li>Tinh chỉnh tâm X của từng răng bám sát khối men răng sáng nhất, và phát hiện tổn thương dựa trên
 *       vùng lõi thân răng so với nền cung hàm để tránh dương tính giả hàng loạt.</li>
 * </ul>
 */
@Slf4j
@Component
public class DentalVisionEngine {

    private static final double[] TOOTH_RELATIVE_X = {0.055, 0.145, 0.245, 0.355, 0.470, 0.610, 0.765, 0.915};
    private static final double[] TOOTH_HALF_W_REL = {0.044, 0.044, 0.048, 0.052, 0.054, 0.070, 0.070, 0.066};

    public Map<String, Object> analyzeImageMatrix(BufferedImage image, String imageType, String patientAge, String chiefComplaint) {
        Map<String, Object> result = new LinkedHashMap<>();
        int w = image != null ? image.getWidth() : 1024;
        int h = image != null ? image.getHeight() : 540;
        double aspectRatio = (double) w / Math.max(1, h);

        String resolvedType = imageType;
        if (resolvedType == null || resolvedType.isBlank() || "AUTO".equalsIgnoreCase(resolvedType) || "OTHER".equalsIgnoreCase(resolvedType)) {
            if (aspectRatio > 1.35) {
                resolvedType = "PANORAMIC";
            } else if (aspectRatio < 0.95) {
                resolvedType = "PERIAPICAL";
            } else {
                resolvedType = "BITEWING";
            }
        }
        result.put("isDentalRadiograph", true);
        result.put("imageType", resolvedType);
        result.put("orientation", "STANDARD");

        Map<String, Object> quality = new LinkedHashMap<>();
        quality.put("rating", "ACCEPTABLE");
        quality.put("notes", String.format(
                "Phim X-quang %d × %d px (tỷ lệ %.2f:1) — đọc bằng chế độ dự phòng Computer Vision do Gemini Vision tạm thời không phản hồi.",
                w, h, aspectRatio));
        result.put("imageQuality", quality);
        result.put("dentition", "PERMANENT");
        result.put("estimatedAgeRange", (patientAge != null && !patientAge.isBlank()) ? patientAge + " tuổi" : "Người trưởng thành");

        int[][] pixels = getLuminanceMatrix(image, w, h);

        if ("PANORAMIC".equalsIgnoreCase(resolvedType)) {
            analyzePanoramicMatrix(pixels, w, h, result);
        } else if ("PERIAPICAL".equalsIgnoreCase(resolvedType)) {
            analyzePeriapicalMatrix(pixels, w, h, result, aspectRatio);
        } else {
            analyzeBitewingMatrix(pixels, w, h, result);
        }

        result.put("engine", "DentalVisionEngine-v4.0 (CV Fallback)");
        return result;
    }

    private int[][] getLuminanceMatrix(BufferedImage image, int w, int h) {
        int[][] pixels = new int[h][w];
        if (image == null) return pixels;
        Raster raster = image.getRaster();
        boolean isGray = image.getType() == BufferedImage.TYPE_BYTE_GRAY || raster.getNumBands() == 1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (isGray) {
                    pixels[y][x] = raster.getSample(x, y, 0);
                } else {
                    int rgb = image.getRGB(x, y);
                    int r = (rgb >> 16) & 0xFF;
                    int g = (rgb >> 8) & 0xFF;
                    int b = rgb & 0xFF;
                    pixels[y][x] = (int) (0.299 * r + 0.587 * g + 0.114 * b);
                }
            }
        }
        return pixels;
    }

    /**
     * Phân đoạn giải phẫu phim Panorama bằng khe cắn khớp (occlusal valley) & đường cong Spee thực.
     */
    private void analyzePanoramicMatrix(int[][] pixels, int w, int h, Map<String, Object> result) {
        // 1. Dò tung độ khe cắn khớp trung tâm (dark valley nằm GIỮA thân răng hàm trên và hàm dưới)
        int centerOcclusalY = findOcclusalValleyY(pixels, w, h, (int) (w * 0.34), (int) (w * 0.66), (int) (h * 0.44), (int) (h * 0.66), h * 0.56);

        // 2. Đo khe cắn khớp ở hai bên vùng răng hàm để ước lượng độ cong nụ cười (Curve of Spee, cong LÊN ở hai bên)
        int leftMolarY = findOcclusalValleyY(pixels, w, h, (int) (w * 0.20), (int) (w * 0.36),
                Math.max((int) (h * 0.36), centerOcclusalY - (int) (h * 0.12)),
                Math.min((int) (h * 0.68), centerOcclusalY + (int) (h * 0.03)),
                centerOcclusalY - h * 0.045);
        int rightMolarY = findOcclusalValleyY(pixels, w, h, (int) (w * 0.64), (int) (w * 0.80),
                Math.max((int) (h * 0.36), centerOcclusalY - (int) (h * 0.12)),
                Math.min((int) (h * 0.68), centerOcclusalY + (int) (h * 0.03)),
                centerOcclusalY - h * 0.045);

        double avgSideLift = ((centerOcclusalY - leftMolarY) + (centerOcclusalY - rightMolarY)) / 2.0;
        double curveLift = Math.max(h * 0.025, Math.min(h * 0.095, avgSideLift * 1.15));

        // 3. Tính tín hiệu hoạt động răng (men sáng + biên dọc thân răng + khe cắn) để loại trừ cành lên xương hàm (ramus)
        double[] toothSignal = computeToothColumnSignal(pixels, w, h, centerOcclusalY, curveLift);

        int archLeft = detectArchEdge(toothSignal, w, true);
        int archRight = detectArchEdge(toothSignal, w, false);

        // 4. Tìm đường giữa giải phẫu (midline) quanh trung điểm cung răng dựa vào khe kẽ R11-R21 & đối xứng trái-phải
        int midlineX = findAnatomicalMidline(pixels, w, h, archLeft, archRight, centerOcclusalY);

        int leftSpan = Math.max((int) (w * 0.22), midlineX - archLeft);
        int rightSpan = Math.max((int) (w * 0.22), archRight - midlineX);

        // 5. Định vị khung 32 răng FDI + tinh chỉnh tâm X bám khối men răng thực
        record ToothSlot(int toothNo, int q, int t, boolean isUpper, boolean isPatientRight,
                         int xmin, int ymin, int xmax, int ymax,
                         double coreMean, double crownP90, double localDrop, double boneRatio) {
        }

        List<ToothSlot> slots = new ArrayList<>(32);
        List<Double> upperMeans = new ArrayList<>();
        List<Double> lowerMeans = new ArrayList<>();

        for (int q = 1; q <= 4; q++) {
            boolean isUpper = (q == 1 || q == 2);
            boolean isPatientRight = (q == 1 || q == 4);
            int span = isPatientRight ? leftSpan : rightSpan;

            for (int t = 1; t <= 8; t++) {
                int toothNo = q * 10 + t;
                double rel = TOOTH_RELATIVE_X[t - 1];
                int baseCenterX = isPatientRight
                        ? (int) Math.round(midlineX - rel * span)
                        : (int) Math.round(midlineX + rel * span);
                baseCenterX = clamp(baseCenterX, (int) (w * 0.11), (int) (w * 0.89));

                double normDist = Math.min(1.15, Math.abs(baseCenterX - midlineX) / (double) Math.max(1, span));
                double occlusalAtX = centerOcclusalY - curveLift * normDist * normDist;

                int halfW = Math.max(10, (int) Math.round(span * TOOTH_HALF_W_REL[t - 1]));
                int toothH = (int) Math.round(h * (t <= 3 ? 0.195 : (t <= 5 ? 0.185 : 0.170)));

                int ymin, ymax;
                if (isUpper) {
                    ymax = clamp((int) Math.round(occlusalAtX + h * 0.012), 10, h - 1);
                    ymin = clamp(ymax - toothH, 0, ymax - 12);
                } else {
                    ymin = clamp((int) Math.round(occlusalAtX - h * 0.012), 0, h - 12);
                    ymax = clamp(ymin + toothH, ymin + 12, h - 1);
                }

                // Tinh chỉnh ngang ±1.2% chiều rộng ảnh để khung bám đúng khối men răng sáng nhất
                int refinedCenterX = refineToothCenterX(pixels, w, h, baseCenterX, ymin, ymax, isUpper, Math.max(4, (int) (w * 0.012)));
                int xmin = clamp(refinedCenterX - halfW, 0, w - 8);
                int xmax = clamp(refinedCenterX + halfW, xmin + 8, w - 1);

                // Đo thống kê CHỈ TRONG LÕI THÂN RĂNG (loại trừ viền kẽ răng tối bên ngoài)
                int crownY0 = isUpper ? ymin + (int) ((ymax - ymin) * 0.42) : ymin + (int) ((ymax - ymin) * 0.10);
                int crownY1 = isUpper ? ymin + (int) ((ymax - ymin) * 0.90) : ymin + (int) ((ymax - ymin) * 0.58);
                int coreX0 = xmin + Math.max(2, (int) ((xmax - xmin) * 0.22));
                int coreX1 = xmax - Math.max(2, (int) ((xmax - xmin) * 0.22));

                double coreMean = submatrixMean(pixels, coreX0, crownY0, coreX1, crownY1);
                double crownP90 = submatrixPercentile(pixels, coreX0, crownY0, coreX1, crownY1, 0.90);
                double localDrop = detectFocalCrownRadiolucency(pixels, coreX0, crownY0, coreX1, crownY1);

                // So sánh mật độ răng với vùng xương xung quanh để phân biệt răng thật và khoảng mất răng
                int bgY0 = isUpper ? Math.max(0, ymin - (int) (h * 0.06)) : Math.min(h - 4, ymax);
                int bgY1 = isUpper ? Math.max(bgY0 + 2, ymin) : Math.min(h - 1, ymax + (int) (h * 0.06));
                double bgMean = submatrixMean(pixels, coreX0, bgY0, coreX1, bgY1);
                double boneRatio = bgMean > 10 ? coreMean / bgMean : 1.0;

                slots.add(new ToothSlot(toothNo, q, t, isUpper, isPatientRight, xmin, ymin, xmax, ymax,
                        coreMean, crownP90, localDrop, boneRatio));
                if (t <= 7) {
                    if (isUpper) upperMeans.add(coreMean);
                    else lowerMeans.add(coreMean);
                }
            }
        }

        double upperMedian = median(upperMeans);
        double lowerMedian = median(lowerMeans);

        List<Map<String, Object>> teeth = new ArrayList<>(32);
        List<Map<String, Object>> candidateFindings = new ArrayList<>();

        for (ToothSlot s : slots) {
            double archMed = s.isUpper() ? upperMedian : lowerMedian;
            int boxYmin = clamp((int) Math.round((double) s.ymin() / h * 1000.0), 0, 1000);
            int boxXmin = clamp((int) Math.round((double) s.xmin() / w * 1000.0), 0, 1000);
            int boxYmax = clamp((int) Math.round((double) s.ymax() / h * 1000.0), 0, 1000);
            int boxXmax = clamp((int) Math.round((double) s.xmax() / w * 1000.0), 0, 1000);
            List<Integer> box = List.of(boxYmin, boxXmin, boxYmax, boxXmax);

            String regionName = (s.isUpper() ? "Hàm trên " : "Hàm dưới ") + (s.isPatientRight() ? "phải" : "trái");
            String status = "NORMAL";
            String note = "Thân và chân răng bình thường";

            if (s.t() == 8) {
                // Răng khôn: chỉ báo IMPACTED khi có khối thân răng rõ rệt (sáng hơn hẳn xương nền)
                if (s.coreMean() < Math.max(55, archMed * 0.62)) {
                    status = "MISSING";
                    note = "Không ghi nhận mầm/thân răng khôn rõ ràng";
                } else if (s.crownP90() > Math.max(155, archMed + 18) && s.boneRatio() > 1.18) {
                    status = "IMPACTED";
                    note = "Nghi ngờ răng khôn mọc kẹt / lệch trục";
                    double conf = round1(Math.min(76.0, 62.0 + (s.boneRatio() - 1.15) * 35.0));
                    candidateFindings.add(createFinding(
                            s.toothNo(), regionName, "IMPACTED",
                            String.format("Nghi ngờ răng khôn %d mọc kẹt / lệch trục (Suspected Impacted Third Molar)", s.toothNo()),
                            "Vùng góc hàm / mặt xa R" + (s.q() * 10 + 7), "Trung bình", conf,
                            "Không áp dụng", "Cần đối chiếu liên quan ống thần kinh răng dưới",
                            String.format("Ghi nhận khối cản quang thân răng khôn %d tại vùng góc hàm (chế độ CV dự phòng — cần bác sĩ xác nhận trục mọc).", s.toothNo()),
                            "K01.1",
                            "Khám lâm sàng và cân nhắc đọc lại bằng Gemini Vision hoặc chụp CBCT đánh giá trước nhổ.",
                            box));
                } else {
                    note = "Răng khôn hiện diện, cần đối soát trực tiếp trên phim";
                }
            } else if (s.coreMean() < Math.max(48, archMed * 0.52)) {
                status = "MISSING";
                note = "Vùng khuyết thân răng nghi mất răng";
            } else if (s.crownP90() > Math.max(235, archMed + 72)) {
                status = "CROWN";
                note = "Vùng cản quang cao nghi phục hình / miếng trám lớn";
            } else if (s.localDrop() >= 44.0 && s.coreMean() >= archMed * 0.72 && s.t() >= 4 && s.t() <= 7) {
                status = "CARIES";
                note = "Nghi ngờ vùng giảm đậm độ thân răng";
                double conf = round1(Math.min(75.0, 58.0 + (s.localDrop() - 44.0) * 0.45));
                candidateFindings.add(createFinding(
                        s.toothNo(), regionName, "CARIES",
                        String.format("Nghi ngờ thấu quang thân răng %d (Suspected Caries)", s.toothNo()),
                        "Thân răng (cần đối soát mặt nhai/kẽ)", "Trung bình", conf,
                        "Cần khám lâm sàng đánh giá", "Cần đối soát trực tiếp trên phim",
                        String.format("Vùng giảm đậm độ cục bộ trong lõi thân răng %d (chênh %.0f mức xám so với men lân cận; chế độ CV dự phòng).", s.toothNo(), s.localDrop()),
                        "K02.1",
                        "Đối soát trực tiếp trên phim và khám lâm sàng / chụp cánh cắn xác nhận trước điều trị.",
                        box));
            }

            teeth.add(Map.of("toothNumber", s.toothNo(), "status", status, "note", note));
        }

        // Giới hạn tối đa 5 phát hiện nổi bật nhất trong chế độ dự phòng CV để tránh nhiễu hàng loạt
        candidateFindings.sort(Comparator.comparingDouble((Map<String, Object> f) -> -((Number) f.get("confidence")).doubleValue()));
        List<Map<String, Object>> findings = candidateFindings.size() > 5
                ? new ArrayList<>(candidateFindings.subList(0, 5))
                : candidateFindings;

        // Đồng bộ lại trạng thái răng nếu phát hiện bị cắt khỏi top 5
        Set<Integer> keptTeeth = new HashSet<>();
        for (Map<String, Object> f : findings) {
            keptTeeth.add((Integer) f.get("toothNumber"));
        }
        List<Map<String, Object>> syncedTeeth = new ArrayList<>(teeth.size());
        for (Map<String, Object> t : teeth) {
            Integer no = (Integer) t.get("toothNumber");
            String st = String.valueOf(t.get("status"));
            if (("CARIES".equals(st) || "IMPACTED".equals(st)) && !keptTeeth.contains(no)) {
                syncedTeeth.add(Map.of("toothNumber", no, "status", "NORMAL", "note", "Thân và chân răng bình thường"));
            } else {
                syncedTeeth.add(t);
            }
        }

        result.put("teeth", syncedTeeth);
        result.put("findings", findings);
        result.put("overallConfidence", findings.isEmpty() ? 65.0 : 68.0);
        result.put("boneAndPeriodontal", "Chế độ dự phòng Computer Vision: bác sĩ vui lòng đánh giá trực tiếp mức mào xương ổ răng trên phim.");
        result.put("otherStructures", "Cần bác sĩ kiểm tra trực tiếp xoang hàm, ống thần kinh răng dưới và lồi cầu hai bên.");
        result.put("summary", String.format(
                "Phân tích dự phòng (CV v4.0 — Gemini Vision tạm không khả dụng): Định vị 32 răng theo khe cắn khớp thật, ghi nhận %d vùng nghi ngờ cần bác sĩ đối soát.",
                findings.size()));
        result.put("conclusion", String.format(
                "Kết quả dự phòng Computer Vision: %d vị trí nghi ngờ cần kiểm tra. Nhấn 'Phân tích lại' khi Gemini Vision sẵn sàng để có chẩn đoán sâu hơn.",
                findings.size()));
        result.put("recommendations", List.of(
                "1. Kiểm tra lại kết nối / API Key Gemini để sử dụng mô hình thị giác AI đầy đủ.",
                "2. Đối soát trực tiếp các vị trí được khoanh vùng với khám lâm sàng."
        ));
    }

    /**
     * Tìm tung độ khe cắn khớp (dark valley nằm GIỮA dải thân răng hàm trên và hàm dưới).
     * Điểm thung lũng = min(độ sáng phía trên, độ sáng phía dưới) - độ sáng tại y.
     */
    private int findOcclusalValleyY(int[][] pixels, int w, int h, int x0, int x1, int yStart, int yEnd, double priorY) {
        int safeX0 = clamp(x0, 0, w - 1);
        int safeX1 = clamp(x1, safeX0 + 1, w);
        double[] rowMean = new double[h];
        for (int y = 0; y < h; y++) {
            long sum = 0;
            for (int x = safeX0; x < safeX1; x++) sum += pixels[y][x];
            rowMean[y] = (double) sum / (safeX1 - safeX0);
        }
        int smoothR = Math.max(2, h / 90);
        double[] smooth = smooth1D(rowMean, smoothR);

        int bandNear = Math.max(3, (int) (h * 0.025));
        int bandFar = Math.max(bandNear + 4, (int) (h * 0.125));
        int bestY = clamp((int) Math.round(priorY), yStart, yEnd);
        double bestScore = -1e9;

        for (int y = Math.max(bandFar, yStart); y <= Math.min(h - 1 - bandFar, yEnd); y++) {
            double above = avgRange(smooth, y - bandFar, y - bandNear);
            double below = avgRange(smooth, y + bandNear, y + bandFar);
            double atY = avgRange(smooth, y - Math.max(1, h / 120), y + Math.max(1, h / 120));
            double priorPenalty = 30.0 * Math.pow((y - priorY) / Math.max(1.0, h * 0.14), 2);
            double score = Math.min(above, below) - atY - priorPenalty;
            if (score > bestScore) {
                bestScore = score;
                bestY = y;
            }
        }
        return bestY;
    }

    /**
     * Tính tín hiệu "có răng" theo từng cột X để phân biệt cung răng thật với cành lên xương hàm dưới (ramus).
     */
    private double[] computeToothColumnSignal(int[][] pixels, int w, int h, int centerOcclusalY, double curveLift) {
        double[] raw = new double[w];
        double halfW = w * 0.36;
        double midX = w * 0.5;
        int bandH = Math.max(10, (int) (h * 0.14));

        for (int x = 2; x < w - 2; x++) {
            double nd = Math.min(1.15, Math.abs(x - midX) / Math.max(1.0, halfW));
            int oy = clamp((int) Math.round(centerOcclusalY - curveLift * nd * nd), bandH, h - 1 - bandH);
            int y0 = oy - bandH;
            int y1 = oy + bandH;

            long gradSum = 0;
            int maxBright = 0;
            long upperSum = 0, lowerSum = 0, gapSum = 0;
            int uCnt = 0, lCnt = 0, gCnt = 0;
            int gapHalf = Math.max(2, (int) (h * 0.02));

            for (int y = y0; y <= y1; y++) {
                int v = pixels[y][x];
                if (v > maxBright) maxBright = v;
                gradSum += Math.abs(pixels[y][x + 2] - pixels[y][x - 2]);
                if (y < oy - gapHalf) {
                    upperSum += v;
                    uCnt++;
                } else if (y > oy + gapHalf) {
                    lowerSum += v;
                    lCnt++;
                } else {
                    gapSum += v;
                    gCnt++;
                }
            }
            double meanGrad = (double) gradSum / (y1 - y0 + 1);
            double upperM = uCnt > 0 ? (double) upperSum / uCnt : 0;
            double lowerM = lCnt > 0 ? (double) lowerSum / lCnt : 0;
            double gapM = gCnt > 0 ? (double) gapSum / gCnt : 0;
            double valley = Math.max(0.0, Math.min(upperM, lowerM) - gapM);

            // Kết hợp độ sáng men răng + năng lượng biên dọc thân răng + độ tương phản khe cắn
            raw[x] = 0.45 * (maxBright / 255.0) + 0.35 * Math.min(1.0, meanGrad / 22.0) + 0.20 * Math.min(1.0, valley / 45.0);
        }
        return smooth1D(raw, Math.max(4, w / 64));
    }

    private int detectArchEdge(double[] signal, int w, boolean leftSide) {
        double maxSig = 0.01;
        for (int x = (int) (w * 0.22); x <= (int) (w * 0.78); x++) {
            if (signal[x] > maxSig) maxSig = signal[x];
        }
        double thresh = maxSig * 0.55;
        int minLeft = (int) (w * 0.13);
        int maxLeft = (int) (w * 0.24);
        int minRight = (int) (w * 0.76);
        int maxRight = (int) (w * 0.87);

        if (leftSide) {
            for (int x = minLeft; x <= maxLeft; x++) {
                if (signal[x] >= thresh && signal[Math.min(w - 1, x + (int) (w * 0.02))] >= thresh) {
                    return x;
                }
            }
            return (int) (w * 0.165);
        } else {
            for (int x = maxRight; x >= minRight; x--) {
                if (signal[x] >= thresh && signal[Math.max(0, x - (int) (w * 0.02))] >= thresh) {
                    return x;
                }
            }
            return (int) (w * 0.835);
        }
    }

    private int findAnatomicalMidline(int[][] pixels, int w, int h, int archLeft, int archRight, int occlusalY) {
        int archMid = (archLeft + archRight) / 2;
        int searchRadius = Math.max(6, (int) ((archRight - archLeft) * 0.06));
        int y0 = clamp(occlusalY - (int) (h * 0.15), 0, h - 1);
        int y1 = clamp(occlusalY + (int) (h * 0.15), y0 + 1, h - 1);

        int bestX = archMid;
        double bestScore = Double.MAX_VALUE;
        for (int x = Math.max(2, archMid - searchRadius); x <= Math.min(w - 3, archMid + searchRadius); x++) {
            // Khe kẽ giữa R11-R21 tối hơn so với thân men răng hai bên
            double centerMean = 0;
            for (int y = y0; y <= y1; y++) centerMean += pixels[y][x];
            centerMean /= (y1 - y0 + 1);
            double distPenalty = Math.abs(x - archMid) * 0.35;
            double score = centerMean + distPenalty;
            if (score < bestScore) {
                bestScore = score;
                bestX = x;
            }
        }
        return bestX;
    }

    private int refineToothCenterX(int[][] pixels, int w, int h, int baseX, int ymin, int ymax, boolean isUpper, int maxShift) {
        int y0 = isUpper ? ymin + (int) ((ymax - ymin) * 0.45) : ymin + (int) ((ymax - ymin) * 0.12);
        int y1 = isUpper ? ymin + (int) ((ymax - ymin) * 0.88) : ymin + (int) ((ymax - ymin) * 0.55);
        y0 = clamp(y0, 0, h - 1);
        y1 = clamp(y1, y0 + 1, h);

        int bestX = baseX;
        double bestScore = -1e9;
        int halfWin = Math.max(3, maxShift / 2);
        for (int cx = Math.max(halfWin, baseX - maxShift); cx <= Math.min(w - 1 - halfWin, baseX + maxShift); cx++) {
            double mean = submatrixMean(pixels, cx - halfWin, y0, cx + halfWin + 1, y1);
            double score = mean - Math.abs(cx - baseX) * 0.6;
            if (score > bestScore) {
                bestScore = score;
                bestX = cx;
            }
        }
        return bestX;
    }

    /**
     * Phát hiện điểm giảm đậm độ cục bộ (nghi sâu răng) bên trong lõi thân răng:
     * chỉ tính trên vùng trung bình 3×3 nội bộ để chống nhiễu pixel và loại trừ viền tối bên ngoài răng.
     */
    private double detectFocalCrownRadiolucency(int[][] pixels, int x0, int y0, int x1, int y1) {
        if (x1 - x0 < 7 || y1 - y0 < 7) return 0;
        double p85 = submatrixPercentile(pixels, x0, y0, x1, y1, 0.85);
        double minPatch = 255.0;
        for (int y = y0 + 2; y < y1 - 2; y++) {
            for (int x = x0 + 2; x < x1 - 2; x++) {
                double patch = (pixels[y - 1][x - 1] + pixels[y - 1][x] + pixels[y - 1][x + 1]
                        + pixels[y][x - 1] + pixels[y][x] + pixels[y][x + 1]
                        + pixels[y + 1][x - 1] + pixels[y + 1][x] + pixels[y + 1][x + 1]) / 9.0;
                if (patch < minPatch) minPatch = patch;
            }
        }
        return Math.max(0.0, p85 - minPatch);
    }

    private void analyzePeriapicalMatrix(int[][] pixels, int w, int h, Map<String, Object> result, double aspectRatio) {
        result.put("teeth", List.of());
        result.put("findings", List.of());
        result.put("overallConfidence", 55.0);
        result.put("boneAndPeriodontal", "Chế độ dự phòng Computer Vision không tự suy đoán số răng cố định cho phim cận chóp — bác sĩ vui lòng đối soát trực tiếp trên phim.");
        result.put("otherStructures", "Cần kết nối Gemini Vision để đọc chi tiết vùng chóp và mô quanh răng.");
        result.put("summary", "Phim cận chóp (chế độ dự phòng CV): Không tự bịa chẩn đoán khi mô hình Gemini Vision tạm thời không phản hồi.");
        result.put("conclusion", "Chưa có kết luận tự động cho phim cận chóp do Gemini Vision đang ngoại tuyến. Vui lòng nhấn 'Phân tích lại' hoặc đọc phim trực tiếp.");
        result.put("recommendations", List.of("1. Kiểm tra API Key / kết nối Gemini Vision và nhấn 'Phân tích lại'.", "2. Bác sĩ đánh giá trực tiếp vùng chóp và thân răng trên trình xem X-quang."));
    }

    private void analyzeBitewingMatrix(int[][] pixels, int w, int h, Map<String, Object> result) {
        result.put("teeth", List.of());
        result.put("findings", List.of());
        result.put("overallConfidence", 55.0);
        result.put("boneAndPeriodontal", "Chế độ dự phòng Computer Vision không tự suy đoán sâu kẽ cho phim cánh cắn — bác sĩ vui lòng đọc trực tiếp trên phim.");
        result.put("otherStructures", "Cần kết nối Gemini Vision để đánh giá sâu kẽ men-ngà và mào xương ổ răng.");
        result.put("summary", "Phim cánh cắn (chế độ dự phòng CV): Không tạo tổn thương giả khi mô hình Gemini Vision tạm thời không phản hồi.");
        result.put("conclusion", "Chưa có kết luận tự động cho phim cánh cắn do Gemini Vision đang ngoại tuyến. Vui lòng nhấn 'Phân tích lại' hoặc đọc phim trực tiếp.");
        result.put("recommendations", List.of("1. Kiểm tra API Key / kết nối Gemini Vision và nhấn 'Phân tích lại'.", "2. Kiểm tra trực tiếp các mặt tiếp cận trên phim cánh cắn."));
    }

    private Map<String, Object> createFinding(int toothNo, String region, String type, String label,
                                              String surfaces, String severity, double confidence,
                                              String pulp, String periapical, String evidence,
                                              String icd10, String recommendation, List<Integer> box) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("id", "ai-" + toothNo + "-" + Math.abs(System.nanoTime() % 10000));
        f.put("toothNumber", toothNo);
        f.put("region", region);
        f.put("type", type);
        f.put("label", label);
        f.put("surfaces", surfaces);
        f.put("severity", severity);
        f.put("confidence", confidence);
        f.put("pulpInvolvement", pulp);
        f.put("periapicalStatus", periapical);
        f.put("evidence", evidence);
        f.put("icd10", icd10);
        f.put("recommendation", recommendation);
        f.put("requiresClinicalCheck", true);
        f.put("box_2d", box);
        return f;
    }

    private static double[] smooth1D(double[] arr, int radius) {
        int n = arr.length;
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            int lo = Math.max(0, i - radius);
            int hi = Math.min(n - 1, i + radius);
            double sum = 0;
            for (int j = lo; j <= hi; j++) sum += arr[j];
            out[i] = sum / (hi - lo + 1);
        }
        return out;
    }

    private static double avgRange(double[] arr, int from, int to) {
        int lo = Math.max(0, from);
        int hi = Math.min(arr.length - 1, to);
        if (hi < lo) return 0;
        double sum = 0;
        for (int i = lo; i <= hi; i++) sum += arr[i];
        return sum / (hi - lo + 1);
    }

    private static double submatrixMean(int[][] pixels, int x0, int y0, int x1, int y1) {
        int h = pixels.length;
        int w = h > 0 ? pixels[0].length : 0;
        int ax0 = clamp(x0, 0, w);
        int ax1 = clamp(x1, ax0, w);
        int ay0 = clamp(y0, 0, h);
        int ay1 = clamp(y1, ay0, h);
        long sum = 0;
        int count = 0;
        for (int y = ay0; y < ay1; y++) {
            for (int x = ax0; x < ax1; x++) {
                sum += pixels[y][x];
                count++;
            }
        }
        return count > 0 ? (double) sum / count : 0;
    }

    private static double submatrixPercentile(int[][] pixels, int x0, int y0, int x1, int y1, double p) {
        int h = pixels.length;
        int w = h > 0 ? pixels[0].length : 0;
        int ax0 = clamp(x0, 0, w);
        int ax1 = clamp(x1, ax0, w);
        int ay0 = clamp(y0, 0, h);
        int ay1 = clamp(y1, ay0, h);
        int[] hist = new int[256];
        int total = 0;
        for (int y = ay0; y < ay1; y++) {
            for (int x = ax0; x < ax1; x++) {
                hist[clamp(pixels[y][x], 0, 255)]++;
                total++;
            }
        }
        if (total == 0) return 0;
        int target = (int) Math.ceil(total * p);
        int acc = 0;
        for (int i = 0; i < 256; i++) {
            acc += hist[i];
            if (acc >= target) return i;
        }
        return 255;
    }

    private static double median(List<Double> vals) {
        if (vals.isEmpty()) return 128.0;
        List<Double> sorted = new ArrayList<>(vals);
        Collections.sort(sorted);
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double round1(double d) {
        return Math.round(d * 10.0) / 10.0;
    }
}
