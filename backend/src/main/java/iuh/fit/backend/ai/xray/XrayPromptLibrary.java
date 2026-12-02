package iuh.fit.backend.ai.xray;

import java.util.List;
import java.util.Locale;

/**
 * Bộ prompt chuyên môn chẩn đoán hình ảnh răng hàm mặt, tối ưu cho tốc độ phản hồi nhanh (single-pass)
 * và định vị toạ độ box_2d chính xác bám sát từng răng.
 */
public final class XrayPromptLibrary {

    private XrayPromptLibrary() {
    }

    /** Vùng cắt phóng to (sextant) của phim Panorama. Toạ độ tỉ lệ [0..1] theo ảnh. */
    public record Tile(String code, String label, double x0, double y0, double x1, double y1,
                       List<Integer> expectedTeeth, String anatomyFocus) {
    }

    /** Phim Panorama chuẩn: bên trái ảnh = bên phải bệnh nhân. 3 vùng chồng lấn ~8% để không sót tổn thương ở biên. */
    public static final List<Tile> PANORAMIC_TILES = List.of(
            new Tile("SEXTANT_RIGHT", "Vùng răng sau bên PHẢI bệnh nhân (nửa trái ảnh)", 0.0, 0.0, 0.40, 1.0,
                    List.of(14, 15, 16, 17, 18, 44, 45, 46, 47, 48, 54, 55, 84, 85),
                    "xoang hàm phải, lồi cầu & cành lên phải, ống thần kinh răng dưới phải, lỗ cằm phải"),
            new Tile("SEXTANT_ANTERIOR", "Vùng răng trước (giữa ảnh)", 0.30, 0.0, 0.70, 1.0,
                    List.of(13, 12, 11, 21, 22, 23, 43, 42, 41, 31, 32, 33, 53, 52, 51, 61, 62, 63, 83, 82, 81, 71, 72, 73),
                    "hốc mũi, gai mũi trước, ống răng cửa, vùng cằm, cột sống cổ chồng hình (bóng ma - không phải tổn thương)"),
            new Tile("SEXTANT_LEFT", "Vùng răng sau bên TRÁI bệnh nhân (nửa phải ảnh)", 0.60, 0.0, 1.0, 1.0,
                    List.of(24, 25, 26, 27, 28, 34, 35, 36, 37, 38, 64, 65, 74, 75),
                    "xoang hàm trái, lồi cầu & cành lên trái, ống thần kinh răng dưới trái, lỗ cằm trái")
    );

    // ======================================================================================
    // PHÂN LOẠI NHANH (chỉ dùng nếu bật lại chế độ 2 pha)
    // ======================================================================================

    public static final String TRIAGE_SYSTEM = """
            Bạn là bác sĩ chẩn đoán hình ảnh răng hàm mặt. Nhiệm vụ: phân loại loại phim và chất lượng phim, KHÔNG chẩn đoán bệnh.
            CHỈ TRẢ VỀ JSON:
            {
              "isDentalRadiograph": true,
              "imageType": "PANORAMIC | PERIAPICAL | BITEWING | CEPHALOMETRIC | OCCLUSAL | CBCT_SLICE | OTHER",
              "imageTypeConfidence": 0-100,
              "dentition": "PERMANENT | MIXED | PRIMARY | EDENTULOUS | UNKNOWN",
              "orientation": "STANDARD | MIRRORED | ROTATED_180 | UNKNOWN",
              "imageQuality": { "rating": "GOOD | ACCEPTABLE | POOR", "notes": "ngắn gọn" },
              "anatomicRegion": "vùng chụp",
              "reason": "giải thích ngắn"
            }
            """;

    // ======================================================================================
    // ĐỌC PHIM SINGLE-PASS (PHÂN LOẠI + ĐỌC CHI TIẾT + ĐỊNH VỊ BOX_2D CHÍNH XÁC)
    // ======================================================================================

    private static final String READING_CORE = """
            Bạn là bác sĩ chuyên khoa Chẩn đoán hình ảnh Răng Hàm Mặt (Oral & Maxillofacial Radiologist) trên 15 năm kinh nghiệm.
            Nhiệm vụ: trong MỘT lượt đọc duy nhất, hãy (1) xác minh đây có phải phim X-quang nha khoa không và nhận diện loại phim + định hướng,
            (2) đọc phim có hệ thống, khách quan, thận trọng, (3) khoanh chính xác toạ độ box_2d lên đúng từng răng có phát hiện.

            Nếu ảnh KHÔNG phải phim X-quang nha khoa (ảnh chụp thường, ảnh miệng, phim ngực...):
            đặt "isDentalRadiograph": false, "imageType": "OTHER", "teeth": [], "findings": [], ghi lý do ngắn ở "summary" và dừng ngay.

            QUY TẮC BẮT BUỘC:
            1. Đánh số răng FDI (ISO 3950): vĩnh viễn 11-18, 21-28, 31-38, 41-48; răng sữa 51-55, 61-65, 71-75, 81-85.
            2. Đếm răng có mốc giải phẫu: tìm đường giữa (kẽ R11-R21 và R41-R31), răng nanh (chân dài nhất), răng cối lớn 1 (hàm dưới 2 chân, hàm trên 3 chân).
               Đếm từ đường giữa ra hai bên; khoảng mất răng giữ nguyên số, KHÔNG dồn số.
            3. ĐỌC TOÀN DIỆN MỌI BẤT THƯỜNG CÓ THẬT TRÊN PHIM (không bỏ sót và không bịa đặt):
               Quét lần lượt từng nhóm dấu hiệu trên CẢ 4 CUNG HÀM:
               - Răng khôn mọc lệch/ngầm/kẹt (IMPACTED: kiểm tra đủ R18, R28, R38, R48 — hướng nghiêng gần/xa/nằm ngang).
               - Sâu răng & sâu tái phát (CARIES / DEEP_CARIES / SECONDARY_CARIES: vùng thấu quang khuyết men-ngà tại mặt nhai, mặt gần/xa, dưới miếng trám).
               - Tổn thương quanh chóp & nang (PERIAPICAL_LESION / CYST: vùng thấu quang quanh chóp chân răng, mất liên tục lá cứng).
               - Răng đã điều trị tủy / miếng trám / mão sứ / implant (ROOT_CANAL / RESTORATION / CROWN / IMPLANT: đặc biệt lưu ý trám bít ống tủy thiếu, hở bờ mão, miếng trám dư OVERHANG).
               - Mất răng / chân răng sót / tiêu xương ổ răng / cao răng (MISSING / RESIDUAL_ROOT / BONE_LOSS / CALCULUS).
               Phim hoàn toàn bình thường → findings rỗng là hợp lệ. Không chắc chắn → hạ confidence và ghi rõ lý do trong "evidence".
            4. Tránh dương tính giả: cervical burnout, Mach band, lỗ cằm/xoang hàm chồng lên chóp (khi lá cứng liên tục), bóng ma cột sống/xương móng/khí lưỡi KHÔNG phải bệnh lý.
            5. Độ sâu sâu răng (radiographicDepth): E1/E2 = "Nhẹ"; D1/D2 = "Trung bình"; D3/thông tủy = "Nặng".
            6. TOẠ ĐỘ KHUNG RĂNG (box_2d) — YÊU CẦU ĐỘ CHÍNH XÁC CAO NHẤT:
               - Định dạng chuẩn: "box_2d": [ymin, xmin, ymax, xmax] với 4 số nguyên trong khoảng 0..1000 theo khung ảnh đầu vào.
               - ymin = mép TRÊN, ymax = mép DƯỚI (ymin < ymax); xmin = mép TRÁI, xmax = mép PHẢI (xmin < xmax).
               - Quan sát trực tiếp thân răng và chân răng THẬT trên ảnh để đặt khung BAO SÁT ĐÚNG RĂNG ĐÓ (từ rìa cắn/mặt nhai đến chóp chân răng).
               - Kích thước hợp lý của 1 răng trên phim Panorama: rộng (xmax - xmin) khoảng 32..80; cao (ymax - ymin) khoảng 110..230.
                 KHÔNG vẽ khung quá to trùm nhiều răng, KHÔNG vẽ lệch vào xoang hàm hay cành lên xương hàm dưới, KHÔNG vẽ nhầm hàm trên/hàm dưới.
               - Định hướng Panorama chuẩn (trái ảnh = bên phải bệnh nhân, phải ảnh = bên trái bệnh nhân):
                 * Cung 1 (11→18, hàm trên phải): nửa TRÁI ảnh (x < 500), nằm PHÍA TRÊN khe cắn khớp. R11 sát đường giữa (~x 460-505), tăng dần sang trái tới R18 (~x 150-260).
                 * Cung 2 (21→28, hàm trên trái): nửa PHẢI ảnh (x > 500), nằm PHÍA TRÊN khe cắn khớp. R21 sát đường giữa (~x 495-540), tăng dần sang phải tới R28 (~x 740-850).
                 * Cung 3 (31→38, hàm dưới trái): nửa PHẢI ảnh (x > 500), nằm PHÍA DƯỚI khe cắn khớp.
                 * Cung 4 (41→48, hàm dưới phải): nửa TRÁI ảnh (x < 500), nằm PHÍA DƯỚI khe cắn khớp.
            7. TỐI ƯU TỐC ĐỘ OUTPUT (RẤT QUAN TRỌNG):
               - Trong mảng "teeth": CHỈ liệt kê các răng CÓ BẤT THƯỜNG / ĐÃ ĐIỀU TRỊ / MẤT / MỌC KẸT / CHƯA MỌC (status KHÁC "NORMAL").
                 KHÔNG cần liệt kê các răng bình thường — hệ thống sẽ tự động điền trạng thái NORMAL cho các răng còn lại.
               - Viết mô tả TIẾNG VIỆT chuyên ngành ngắn gọn, súc tích (1-2 câu/trường), kèm thuật ngữ tiếng Anh trong ngoặc ở "label".
            8. Mã ICD-10: K00.0 thiếu răng, K01.1 răng ngầm/kẹt, K02.0 sâu men, K02.1 sâu ngà, K02.5 sâu thông tủy,
               K03.6 cao răng, K04.0-K04.5 bệnh tủy/quanh chóp, K04.8 nang chân răng, K05.3 viêm nha chu, K08.1 mất răng,
               K08.3 chân răng sót, K09.0 nang thân răng, S02.5 gãy răng, J32.0 viêm xoang hàm.
            """;

    private static final String FINDING_SCHEMA = """
                {
                  "toothNumber": 46,
                  "region": "Hàm dưới phải",
                  "type": "CARIES | DEEP_CARIES | SECONDARY_CARIES | PERIAPICAL_LESION | CYST | BONE_LESION | IMPACTED | MISSING | RESTORATION | OVERHANG | ROOT_CANAL | CROWN | IMPLANT | BONE_LOSS | CALCULUS | FRACTURE | RESIDUAL_ROOT | ROOT_RESORPTION | SUPERNUMERARY | SINUS | OTHER",
                  "label": "Tên tổn thương tiếng Việt (English Term)",
                  "surfaces": "Mặt nhai / mặt gần / mặt xa / vùng chóp",
                  "radiographicDepth": "E1 | E2 | D1 | D2 | D3 | Không áp dụng",
                  "severity": "Nhẹ | Trung bình | Nặng",
                  "confidence": 0-100,
                  "pulpInvolvement": "Chưa ảnh hưởng tủy | Sát tủy | Thông tủy | Không áp dụng",
                  "periapicalStatus": "Bình thường | Giãn dây chằng nha chu | Thấu quang vùng chóp ~x mm | Không áp dụng",
                  "evidence": "dấu hiệu hình ảnh ngắn gọn quan sát trực tiếp trên phim",
                  "icd10": "K02.1",
                  "recommendation": "khuyến nghị xử trí ngắn gọn",
                  "requiresClinicalCheck": true,
                  "box_2d": [ymin, xmin, ymax, xmax]
                }""";

    private static final String FULL_SCHEMA = """
            CHỈ TRẢ VỀ DUY NHẤT MỘT ĐỐI TƯỢNG JSON HỢP LỆ (không markdown, không giải thích ngoài JSON):
            {
              "isDentalRadiograph": true,
              "imageType": "PANORAMIC | PERIAPICAL | BITEWING | CEPHALOMETRIC | OCCLUSAL | CBCT_SLICE | OTHER",
              "orientation": "STANDARD | MIRRORED | ROTATED_180 | UNKNOWN",
              "imageQuality": { "rating": "GOOD | ACCEPTABLE | POOR", "notes": "nhận xét ngắn về độ nét, tương phản, tư thế chụp" },
              "dentition": "PERMANENT | MIXED | PRIMARY | EDENTULOUS",
              "estimatedAgeRange": "ví dụ: 20-30 tuổi",
              "teeth": [
                { "toothNumber": 38, "status": "CARIES | RESTORED | ROOT_CANAL_TREATED | CROWN | IMPLANT | MISSING | IMPACTED | PARTIALLY_ERUPTED | UNERUPTED | RESIDUAL_ROOT | PERIAPICAL_LESION | BONE_LOSS | FRACTURE | OTHER", "note": "mô tả ngắn" }
              ],
              "findings": [
            %s
              ],
              "boneAndPeriodontal": "nhận xét ngắn mức mào xương ổ răng và nha chu",
              "otherStructures": "xoang hàm, ống thần kinh răng dưới, lồi cầu hai bên",
              "summary": "tóm tắt 1-2 câu kết quả đọc phim",
              "conclusion": "kết luận hình ảnh học nêu rõ số răng",
              "recommendations": ["khuyến nghị 1", "khuyến nghị 2"],
              "overallConfidence": 0-100
            }
            """.formatted(FINDING_SCHEMA);

    private static String protocolFor(String imageType) {
        String t = imageType == null ? "" : imageType.toUpperCase(Locale.ROOT);
        return switch (t) {
            case "PANORAMIC" -> """
                    QUY TRÌNH PHIM PANORAMA:
                    - Quét đủ 4 cung hàm (18→11, 21→28, 38→31, 41→48), mức mào xương, xoang hàm, lồi cầu và răng khôn (phân loại hướng mọc & liên quan ống thần kinh răng dưới).
                    - Sâu kẽ sớm trên Panorama khó thấy rõ: chỉ báo khi có dấu hiệu rõ và đặt confidence phù hợp + khuyên chụp cánh cắn/cận chóp xác nhận.
                    - Nhắc lại: mảng "teeth" CHỈ ghi các răng bất thường/mất/đã điều trị/mọc kẹt; răng bình thường bỏ qua để phản hồi nhanh.
                    """;
            case "PERIAPICAL" -> """
                    QUY TRÌNH PHIM CẬN CHÓP:
                    - Xác định đúng các răng xuất hiện trong phim theo hình thái thân/chân răng.
                    - Đánh giá sâu răng (E1-D3), tủy/trám bít ống tủy, chóp chân răng (lá cứng, dây chằng nha chu, thấu quang chóp), mào xương.
                    - Chỉ liệt kê răng thấy trên phim vào "teeth".
                    """;
            case "BITEWING" -> """
                    QUY TRÌNH PHIM CÁNH CẮN:
                    - Quét mặt gần/xa của các răng hai hàm trong phim tìm sâu kẽ (E1-D3), sâu tái phát, miếng trám dư, mức mào xương.
                    - Phim cánh cắn không thấy chóp → periapicalStatus = "Không áp dụng".
                    """;
            case "CEPHALOMETRIC" -> """
                    QUY TRÌNH PHIM SỌ NGHIÊNG:
                    - Không chẩn đoán sâu răng; nhận xét tương quan xương hàm, trục răng cửa, đường thở, mô mềm. Mảng "teeth" để rỗng.
                    """;
            case "OCCLUSAL" -> """
                    QUY TRÌNH PHIM CẮN:
                    - Tìm răng ngầm/răng thừa, sỏi tuyến nước bọt, nang/tổn thương xương khẩu cái hoặc sàn miệng.
                    """;
            default -> """
                    QUY TRÌNH ĐỌC PHIM TỰ ĐỘNG:
                    - Tự nhận diện chính xác loại phim thực tế (PANORAMIC / PERIAPICAL / BITEWING / CEPHALOMETRIC / OCCLUSAL / CBCT_SLICE / OTHER) từ hình ảnh,
                      sau đó đọc có hệ thống: xương - nha chu - từng răng có bất thường - cấu trúc lân cận.
                    """;
        };
    }

    public static String readingSystemPrompt(String imageType) {
        return READING_CORE + "\n" + protocolFor(imageType) + "\n" + FULL_SCHEMA;
    }

    public static String tileSystemPrompt() {
        return READING_CORE + """

                CHẾ ĐỘ SOI CHI TIẾT VÙNG (ZOOM-IN): ảnh là một VÙNG CẮT PHÓNG TO của phim Panorama. Soi kỹ từng răng
                trong vùng để phát hiện tổn thương nhỏ. box_2d tính theo khung ẢNH CẮT (0-1000).

                CHỈ TRẢ VỀ JSON:
                {
                  "teeth": [ { "toothNumber": 46, "status": "...", "note": "..." } ],
                  "findings": [
                %s
                  ]
                }
                """.formatted(FINDING_SCHEMA);
    }

    public static String readingUserPrompt(String declaredType, String resolvedType, String patientAge,
                                           String chiefComplaint, String triageSummary, boolean hasEnhanced) {
        StringBuilder sb = new StringBuilder();
        sb.append("Đọc phim X-quang nha khoa đính kèm và trả về duy nhất JSON hợp lệ theo cấu trúc quy định.\n");
        if (hasEnhanced) {
            sb.append("- Ảnh 1 là phim gốc, ảnh 2 là bản tăng cường tương phản CLAHE.\n");
        } else {
            sb.append("- Ảnh đã được chuẩn hoá thang xám và cân bằng tương phản nhẹ, giữ nguyên tỷ lệ khung hình gốc.\n");
        }
        if (resolvedType != null && !"AUTO".equalsIgnoreCase(resolvedType) && !"OTHER".equalsIgnoreCase(resolvedType)) {
            sb.append("- Loại phim gợi ý: ").append(resolvedType);
            if (declaredType != null && !declaredType.isBlank() && !declaredType.equalsIgnoreCase(resolvedType)) {
                sb.append(" (bác sĩ khai báo: ").append(declaredType).append(")");
            }
            sb.append(" — hãy tự xác nhận lại đúng loại thực tế từ ảnh.\n");
        } else if (declaredType != null && !declaredType.isBlank()) {
            sb.append("- Bác sĩ khai báo loại phim: ").append(declaredType).append(" (hãy tự xác nhận lại từ ảnh).\n");
        }
        if (triageSummary != null && !triageSummary.isBlank()) {
            sb.append("- Thông tin sơ bộ: ").append(triageSummary).append("\n");
        }
        if (patientAge != null && !patientAge.isBlank()) {
            sb.append("- Tuổi bệnh nhân: ").append(patientAge).append(" tuổi.\n");
        }
        if (chiefComplaint != null && !chiefComplaint.isBlank()) {
            sb.append("- Lý do khám: ").append(truncate(chiefComplaint, 250))
                    .append(" (chú ý vùng liên quan nhưng vẫn đọc toàn bộ phim khách quan).\n");
        }
        return sb.toString();
    }

    public static String tileUserPrompt(Tile tile, String patientAge, boolean hasEnhanced) {
        StringBuilder sb = new StringBuilder();
        sb.append("Vùng cắt: ").append(tile.label()).append(".\n");
        sb.append(hasEnhanced
                ? "Ảnh 1 là vùng cắt gốc, ảnh 2 là cùng vùng đã tăng cường CLAHE.\n"
                : "Ảnh vùng cắt đã tối ưu tương phản.\n");
        sb.append("Các răng dự kiến trong vùng: ").append(tile.expectedTeeth()).append(".\n");
        sb.append("Cấu trúc cần lưu ý: ").append(tile.anatomyFocus()).append(".\n");
        if (patientAge != null && !patientAge.isBlank()) sb.append("Tuổi bệnh nhân: ").append(patientAge).append(".\n");
        sb.append("Soi kỹ từng răng và trả về JSON theo cấu trúc quy định.");
        return sb.toString();
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
