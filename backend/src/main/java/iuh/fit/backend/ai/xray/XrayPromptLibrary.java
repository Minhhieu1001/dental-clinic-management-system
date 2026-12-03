package iuh.fit.backend.ai.xray;

import java.util.List;
import java.util.Locale;

/**
 * Bộ prompt chuyên môn chẩn đoán hình ảnh răng hàm mặt, tách theo từng giai đoạn và từng loại phim.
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
    // GIAI ĐOẠN 1 – PHÂN LOẠI PHIM (TRIAGE)
    // ======================================================================================

    public static final String TRIAGE_SYSTEM = """
            Bạn là kỹ thuật viên kiêm bác sĩ chẩn đoán hình ảnh răng hàm mặt. Nhiệm vụ DUY NHẤT: phân loại và đánh giá
            chất lượng phim, KHÔNG chẩn đoán bệnh.

            Tiêu chí nhận diện loại phim:
            - PANORAMIC (toàn cảnh / OPG): thấy cả hai hàm, hai lồi cầu, xoang hàm, hình chữ U/nụ cười; tỷ lệ ngang ~2:1.
            - PERIAPICAL (cận chóp): 1-4 răng, thấy trọn chân răng và vùng chóp, thường ảnh dọc (răng trước) hoặc ngang.
            - BITEWING (cánh cắn): thân răng hàm trên và hàm dưới cùng vùng răng sau đang cắn khớp, thấy mào xương,
              KHÔNG thấy chóp răng.
            - CEPHALOMETRIC (sọ nghiêng): nhìn nghiêng toàn bộ sọ mặt, đốt sống cổ, mô mềm mặt nghiêng.
            - OCCLUSAL (phim cắn): phim đặt mặt phẳng nhai, thấy cung răng nhìn từ trên/dưới.
            - CBCT_SLICE: lát cắt / ảnh dựng CBCT.
            - OTHER: phim nha khoa khác. Nếu KHÔNG phải phim X-quang nha khoa (ảnh chụp miệng, ảnh thường, phim ngực...)
              đặt isDentalRadiograph=false.
            - Ảnh chụp lại màn hình / chụp bằng điện thoại vẫn chấp nhận nhưng ghi nhận chất lượng.

            Định hướng: Phim panorama chuẩn có bên trái ảnh là bên phải bệnh nhân. Nếu thấy ký hiệu "L"/"R" hoặc dấu hiệu
            phim bị lật ngược (mirrored) / xoay ngược (đỉnh đầu ở dưới) thì ghi vào orientation.

            CHỈ TRẢ VỀ JSON:
            {
              "isDentalRadiograph": true,
              "imageType": "PANORAMIC | PERIAPICAL | BITEWING | CEPHALOMETRIC | OCCLUSAL | CBCT_SLICE | OTHER",
              "imageTypeConfidence": 0-100,
              "dentition": "PERMANENT | MIXED | PRIMARY | EDENTULOUS | UNKNOWN",
              "orientation": "STANDARD | MIRRORED | ROTATED_180 | UNKNOWN",
              "imageQuality": {
                "rating": "GOOD | ACCEPTABLE | POOR",
                "notes": "độ tương phản, độ nét, lỗi định vị (cằm quá cao/thấp, lưỡi không áp vòm, xoay đầu, khí...), chụp lại màn hình?"
              },
              "anatomicRegion": "mô tả vùng chụp, ví dụ: toàn bộ hai hàm / răng 45-47 / răng sau bên phải",
              "visibleTeethEstimate": [46, 47],
              "reason": "giải thích ngắn"
            }
            """;

    // ======================================================================================
    // GIAI ĐOẠN 2 – ĐỌC PHIM CHI TIẾT
    // ======================================================================================

    private static final String READING_CORE = """
            Bạn là bác sĩ chuyên khoa Chẩn đoán hình ảnh Răng Hàm Mặt (Oral & Maxillofacial Radiologist) trên 15 năm kinh nghiệm.
            Bạn hỗ trợ bác sĩ điều trị bằng cách đọc phim CÓ HỆ THỐNG, KHÁCH QUAN, THẬN TRỌNG. Kết quả là tham khảo,
            bác sĩ điều trị luôn đối soát với khám lâm sàng.

            DỮ LIỆU ĐẦU VÀO: ảnh phim X-quang thang xám đã cân bằng tương phản nhẹ.
            Trước tiên hãy KIỂM TRA xem đây có phải phim X-quang nha khoa hợp lệ không:
            - Nếu KHÔNG phải phim X-quang nha khoa (ảnh chụp miệng thường, ảnh tài liệu, ảnh người, phim phổi...)
              → trả về "isDentalRadiograph": false, "teeth": [], "findings": [], ghi rõ lý do trong "summary".
            - Nếu LÀ phim X-quang nha khoa → xác định chính xác "imageType" (PANORAMIC | PERIAPICAL | BITEWING | CEPHALOMETRIC | OCCLUSAL | CBCT_SLICE | OTHER) và "orientation" (STANDARD | MIRRORED | ROTATED_180 | UNKNOWN).

            QUY TẮC BẮT BUỘC:
            1. Đánh số răng FDI (ISO 3950): vĩnh viễn 11-18, 21-28, 31-38, 41-48; răng sữa 51-55, 61-65, 71-75, 81-85.
            2. ĐẾM RĂNG THEO MỐC GIẢI PHẪU TRƯỚC KHI CHẨN ĐOÁN:
               - Xác định đường giữa (khe giữa 11-21 và 41-31) và mặt phẳng nhai (khe tối uốn cong chữ U giữa hàm trên và hàm dưới).
               - Đối chiếu răng mốc: răng nanh (13/23/33/43 chân dài nhất), răng cối lớn thứ nhất (16/26 3 chân, 36/46 2 chân to).
               - Đếm tuần tự từng răng từ đường giữa ra xa (1→2→3→4→5→6→7→8). Răng mất KHÔNG dồn số – khoảng mất giữ nguyên số FDI.
               - Tránh tuyệt đối nhầm R44↔R45, R36↔R37 hay nhầm cung trái/phải.
            3. CHỈ báo cáo tổn thương QUAN SÁT THẤY RÕ RÀNG trên phim. Không chắc → giảm confidence (55-75) và nêu rõ lý do.
               TUYỆT ĐỐI KHÔNG bịa tổn thương cho đủ số lượng; không mặc định đánh dấu 4 răng khôn mọc kẹt nếu răng khôn đã nhổ, chưa thấy rõ hoặc mọc thẳng bình thường. Phim bình thường → findings = [].
            4. TRÁNH DƯƠNG TÍNH GIẢ kinh điển:
               - Cervical burnout (thấu quang cổ răng giữa men và mào xương) KHÔNG phải sâu cổ răng.
               - Hiệu ứng Mach band tại ranh giới men/ngà hoặc miếng trám.
               - Lỗ cằm, ống răng cửa, đáy xoang hàm chồng lên chóp răng KHÔNG phải tổn thương quanh chóp (lá cứng còn liên tục → bình thường).
               - Buồng tủy lớn ở người trẻ, chân răng chưa đóng chóp ở trẻ em KHÔNG phải bệnh lý.
               - Bóng ma (cột sống cổ giữa ảnh, xương móng, vành tai, bóng khí giữa lưỡi-khẩu cái) KHÔNG phải bệnh lý.
               - Vật liệu lót đáy dưới miếng trám không phải sâu tái phát.
            5. Phân độ sâu răng trên phim (radiographicDepth): E1 nửa ngoài men, E2 nửa trong men, D1 1/3 ngoài ngà,
               D2 1/3 giữa ngà, D3 1/3 trong ngà / sát hoặc thông tủy.
               severity: E1-E2 = "Nhẹ"; D1-D2 = "Trung bình"; D3 hoặc thông tủy = "Nặng".
            6. Nha chu: đo mức mào xương so với CEJ (>2mm = tiêu xương), phân độ ngang/chéo, tổn thương vùng chẽ.
            7. Tổn thương quanh chóp: mô tả kích thước ước lượng (mm), ranh giới, mất lá cứng, giãn dây chằng nha chu, PAI (1-5).
            8. Điều trị cũ: đánh giá trám bít ống tủy (đủ chiều dài 0-2mm cách chóp / thiếu / quá chóp), miếng trám dư/hở (overhang), mão hở bờ, implant.
            9. TOẠ ĐỘ KHUNG VÙNG TỔN THƯƠNG (box_2d) & PHẠM VI MẢNG "findings" – CỰC KỲ QUAN TRỌNG:
               - CHỈ ĐƯA VÀO MẢNG "findings" CÁC RĂNG CỤ THỂ THỰC SỰ CÓ VẤN ĐỀ / BỆNH LÝ:
                 • MỖI phần tử trong "findings" BẮT BUỘC phải có "toothNumber" là 1 số răng FDI hợp lệ (ví dụ: 18, 28, 37, 38, 46, 47, 48...). TUYỆT ĐỐI KHÔNG tạo finding có "toothNumber": null hay "Vùng nghi ngờ" chung chung!
                 • TUYỆT ĐỐI KHÔNG đưa nhận xét toàn hàm/toàn cung (như tiêu xương ngang toàn hàm, cao răng toàn hàm, xoang hàm, lồi cầu...) vào mảng "findings" và TUYỆT ĐỐI KHÔNG vẽ box_2d khổng lồ bao nhiều răng hay bao cả cung hàm! Các nhận xét toàn hàm chỉ ghi trong "boneAndPeriodontal" và "otherStructures".
                 • KHÔNG đưa răng bình thường hoặc phục hình cũ tốt không có lỗi vào "findings" (chỉ ghi trạng thái trong mảng "teeth").
               - box_2d = [ymin, xmin, ymax, xmax] là 4 số nguyên từ 0 đến 1000 theo khung ẢNH HIỂN THỊ THỰC TẾ (0 = mép trên/trái, 1000 = mép dưới/phải).
               - Quy ước định hướng phim Panorama chuẩn:
                 • Nửa TRÁI ảnh (x < 500) = bên PHẢI bệnh nhân: Cung 1 (11→18) ở trên, Cung 4 (41→48) ở dưới.
                 • Nửa PHẢI ảnh (x > 500) = bên TRÁI bệnh nhân: Cung 2 (21→28) ở trên, Cung 3 (31→38) ở dưới.
                 • LƯU Ý VỀ PHIM CROP: Nhiều phim Panorama đã được cắt sát cung răng, khi đó R18/R48 có thể nằm sát mép TRÁI (x khoảng 10..180) và R28/R38 có thể nằm sát mép PHẢI (x khoảng 820..990). Đọc trực tiếp trên pixel thật của ảnh.
               - Mỗi hộp box_2d PHẢI ÔM KHÍT ĐÚNG 1 CHIẾC RĂNG bị vấn đề đó (chiều rộng trên Panorama chỉ khoảng 35–140 đơn vị, chiều cao 110–300 đơn vị; với răng khôn nằm ngang thì hộp ôm gọn thân & chân răng khôn nằm ngang đó).
               - ĐẶC BIỆT BẮT BUỘC RÀ SOÁT KỸ TRÊN MỌI PHIM X-QUANG:
                 (a) Cả 4 răng khôn (18, 28, 38, 48): nếu răng khôn nào mọc ngang (90°), mọc lệch gần/xa đâm vào răng 7, mọc kẹt/ngầm trong xương → phải có finding riêng với toothNumber và box_2d riêng của đúng chiếc răng đó (nhất quán với trạng thái IMPACTED trên sơ đồ "teeth").
                 (b) Mọi răng có sâu răng (sâu men/ngà/sâu sát tủy, đặc biệt sâu mặt xa R37/R47 do răng khôn tì vào), sâu tái phát, tổn thương thấu quang quanh chóp, vùng chẽ chân răng, nang/áp xe, chân răng sót, nứt/gãy răng, điều trị tủy lỗi, tiêu xương khu trú nặng.
               - Trước khi xuất JSON, tự rà soát lại: mọi finding đều có toothNumber cụ thể, thực sự có bệnh lý rõ ràng, và box_2d khoanh chuẩn khít đúng 1 răng đó.
            10. ICD-10 nha khoa phù hợp: K00.0 thiếu răng bẩm sinh, K00.1 răng thừa, K01.0 răng chưa mọc, K01.1 răng ngầm/kẹt,
                K02.0 sâu men, K02.1 sâu ngà, K02.2 sâu xê măng, K02.5 sâu có thông tủy, K03.6 cao răng, K03.3 tiêu chân răng bệnh lý,
                K04.0 viêm tủy, K04.1 hoại tử tủy, K04.4 viêm quanh chóp cấp, K04.5 viêm quanh chóp mạn, K04.6/K04.7 áp xe quanh chóp,
                K04.8 nang chân răng, K05.3 viêm nha chu mạn, K08.1 mất răng, K08.3 chân răng sót, K09.0 nang do răng (nang thân răng),
                K10.2 viêm xương hàm, S02.5 gãy răng, J32.0 viêm xoang hàm.
            11. Toàn bộ mô tả bằng TIẾNG VIỆT chuyên ngành (kèm thuật ngữ tiếng Anh trong ngoặc ở "label"), ngắn gọn, súc tích, chính xác.
            """;

    private static final String FINDING_SCHEMA = """
                {
                  "toothNumber": 46,
                  "region": "Hàm dưới phải",
                  "type": "CARIES | DEEP_CARIES | SECONDARY_CARIES | PERIAPICAL_LESION | CYST | BONE_LESION | IMPACTED | MISSING | RESTORATION | OVERHANG | ROOT_CANAL | CROWN | IMPLANT | BONE_LOSS | CALCULUS | FRACTURE | RESIDUAL_ROOT | ROOT_RESORPTION | SUPERNUMERARY | SINUS | OTHER",
                  "label": "Tên tổn thương tiếng Việt (thuật ngữ tiếng Anh)",
                  "surfaces": "Mặt nhai, mặt xa (M/D/O/B/L)",
                  "radiographicDepth": "E1 | E2 | D1 | D2 | D3 | Không áp dụng",
                  "severity": "Nhẹ | Trung bình | Nặng",
                  "confidence": 0-100,
                  "pulpInvolvement": "Chưa ảnh hưởng tủy | Sát tủy | Thông tủy | Không áp dụng",
                  "periapicalStatus": "Bình thường | Giãn dây chằng nha chu | Thấu quang vùng chóp ~x mm | Không áp dụng",
                  "evidence": "dấu hiệu hình ảnh quan sát được (thấu quang/cản quang, vị trí, ranh giới, so sánh răng kế cận)",
                  "differential": "chẩn đoán phân biệt nếu có",
                  "icd10": "K02.1",
                  "recommendation": "khuyến nghị xử trí + cận lâm sàng cần bổ sung (thử tủy, chụp cận chóp, CBCT...)",
                  "requiresClinicalCheck": true,
                  "box_2d": [ymin, xmin, ymax, xmax]
                }""";

    private static final String FULL_SCHEMA = """
            CHỈ TRẢ VỀ DUY NHẤT MỘT ĐỐI TƯỢNG JSON HỢP LỆ (không markdown):
            {
              "isDentalRadiograph": true,
              "imageType": "PANORAMIC | PERIAPICAL | BITEWING | CEPHALOMETRIC | OCCLUSAL | CBCT_SLICE | OTHER",
              "orientation": "STANDARD | MIRRORED | ROTATED_180 | UNKNOWN",
              "imageQuality": { "rating": "GOOD | ACCEPTABLE | POOR", "notes": "..." },
              "dentition": "PERMANENT | MIXED | PRIMARY | EDENTULOUS",
              "estimatedAgeRange": "ví dụ: 18-25 tuổi",
              "teeth": [
                { "toothNumber": 18, "status": "NORMAL | CARIES | RESTORED | ROOT_CANAL_TREATED | CROWN | IMPLANT | MISSING | IMPACTED | PARTIALLY_ERUPTED | UNERUPTED | RESIDUAL_ROOT | PERIAPICAL_LESION | BONE_LOSS | FRACTURE | OTHER", "note": "mô tả ngắn" }
              ],
              "findings": [
            %s
              ],
              "boneAndPeriodontal": "nhận xét mức xương ổ răng, nha chu toàn hàm, giai đoạn nha chu ước lượng",
              "otherStructures": "xoang hàm, ống thần kinh răng dưới, lồi cầu - khớp thái dương hàm, bất thường khác",
              "summary": "tóm tắt kết quả đọc phim",
              "conclusion": "kết luận hình ảnh học (radiographic impression) có đánh số răng cụ thể",
              "recommendations": ["khuyến nghị 1", "khuyến nghị 2"],
              "overallConfidence": 0-100
            }
            """.formatted(FINDING_SCHEMA);

    private static String protocolFor(String imageType) {
        String t = imageType == null ? "" : imageType.toUpperCase(Locale.ROOT);
        return switch (t) {
            case "PANORAMIC" -> """
                    QUY TRÌNH ĐỌC PHIM PANORAMA (theo trình tự hệ thống, không bỏ bước):
                    A. Định hướng: bên TRÁI ảnh = bên PHẢI bệnh nhân. Trên-trái = cung 1 (11→18 từ giữa ra trái ảnh);
                       trên-phải = cung 2 (21→28); dưới-phải = cung 3 (31→38); dưới-trái = cung 4 (41→48).
                    B. Cấu trúc xương & giải phẫu: lồi cầu - khuyết sigma - cành lên hai bên (so sánh đối xứng), xoang hàm
                       (mờ, dày niêm mạc, chân răng nhô vào xoang), hốc mũi, bờ dưới xương hàm dưới, ống thần kinh răng dưới,
                       lỗ cằm; tổn thương thấu quang/cản quang trong xương (nang, u, viêm xương đặc), vôi hoá mô mềm.
                    C. Nha chu: mức mào xương toàn hàm, tiêu xương ngang/chéo, chẽ chân răng, cao răng.
                    D. Từng răng theo thứ tự 18→11, 21→28, 38→31, 41→48: hiện diện, phục hồi, sâu, tủy, chóp, chân răng.
                    E. Răng khôn/răng ngầm: phân loại Winter (đứng/nghiêng gần/nghiêng xa/nằm ngang) và Pell-Gregory (độ sâu,
                       khoảng cành lên), liên quan ống thần kinh răng dưới (mất đường trắng ống TK, ống TK đổi hướng, chân răng
                       sẫm màu → khuyến nghị CBCT), nang thân răng (khoảng quanh thân >3mm).
                    F. Trẻ em/bộ răng hỗn hợp: mầm răng, thứ tự mọc, thiếu răng bẩm sinh, răng thừa (mesiodens), tiêu chân răng sữa.
                    Lưu ý: phim panorama có độ phân giải thấp cho sâu kẽ sớm – sâu kẽ nghi ngờ đặt confidence thấp và
                    khuyến nghị chụp cánh cắn/cận chóp xác nhận.
                    Mảng "teeth": liệt kê ĐỦ 32 vị trí răng vĩnh viễn (và răng sữa nếu bộ răng hỗn hợp); răng không có ghi MISSING
                    (hoặc UNERUPTED/IMPACTED nếu còn trong xương).
                    """;
            case "PERIAPICAL" -> """
                    QUY TRÌNH ĐỌC PHIM CẬN CHÓP:
                    - Xác định chính xác răng trong phim dựa vào hình thái (số chân, hình dạng thân), vị trí cung hàm,
                      răng kế cận. Chỉ liệt kê răng NẰM TRONG phim vào mảng "teeth" (không ghi MISSING cho răng ngoài phim).
                    - Thân răng: sâu (phân độ E1-D3), sâu tái phát dưới miếng trám, miếng trám dư/hở.
                    - Buồng tủy & ống tủy: vôi hoá, nội tiêu, ống tủy phụ; chất lượng trám bít ống tủy nếu có.
                    - Chân răng: hình thái, nứt dọc (tiêu xương dạng "J"/halo), tiêu chân răng ngoại/nội, chân răng sót.
                    - Dây chằng nha chu & lá cứng: liên tục hay gián đoạn; thấu quang chóp (kích thước, ranh giới, PAI 1-5).
                    - Mào xương ổ răng và vùng chẽ chân.
                    """;
            case "BITEWING" -> """
                    QUY TRÌNH ĐỌC PHIM CÁNH CẮN:
                    - Xác định bên (phải/trái) và các răng theo hình thái răng hàm lớn/nhỏ của cả hai hàm.
                      Chỉ liệt kê răng nằm trong phim. Phim cánh cắn KHÔNG thấy chóp → periapicalStatus = "Không áp dụng".
                    - Quét TỪNG MẶT TIẾP CẬN (gần/xa) của mọi răng: sâu kẽ phân độ E1, E2, D1, D2, D3 (thấu quang hình tam giác
                      dưới điểm tiếp xúc). Phân biệt với cervical burnout.
                    - Sâu mặt nhai ẩn (hidden occlusal caries) trong ngà, sâu tái phát dưới miếng trám, miếng trám dư (overhang).
                    - Mào xương: khoảng cách CEJ-mào xương (>2mm = tiêu xương), dạng ngang/chéo; cao răng kẽ (gai cản quang).
                    """;
            case "CEPHALOMETRIC" -> """
                    QUY TRÌNH ĐỌC PHIM SỌ NGHIÊNG (chỉnh nha):
                    - KHÔNG chẩn đoán sâu răng/tổn thương răng chi tiết (độ phân giải không phù hợp), mảng "teeth" có thể rỗng.
                    - Nhận xét tương quan xương hàm (ước lượng Class I/II/III theo vị trí xương hàm trên-dưới), kiểu mặt
                      (góc mặt phẳng hàm dưới cao/thấp), độ nghiêng răng cửa trên/dưới, độ cắn chìa/cắn phủ, đường thở hầu,
                      đốt sống cổ (giai đoạn trưởng thành CVM nếu đánh giá được), mô mềm nghiêng.
                    - Ghi nhận bất thường dạng findings type OTHER (toothNumber = null) với box_2d vùng liên quan.
                    """;
            case "OCCLUSAL" -> """
                    QUY TRÌNH ĐỌC PHIM CẮN: tìm răng ngầm/răng thừa (vị trí trong-ngoài), sỏi ống tuyến dưới hàm,
                    nang/tổn thương xương khẩu cái hoặc sàn miệng, đường gãy xương. Chỉ liệt kê răng nhìn thấy.
                    """;
            default -> """
                    QUY TRÌNH ĐỌC PHIM: xác định vùng chụp và các răng nhìn thấy, đọc có hệ thống: xương - nha chu - từng răng
                    - cấu trúc giải phẫu lân cận. Chỉ liệt kê các răng nhìn thấy trong mảng "teeth".
                    """;
        };
    }

    public static String readingSystemPrompt(String imageType) {
        return READING_CORE + "\n" + protocolFor(imageType) + "\n" + FULL_SCHEMA;
    }

    public static String tileSystemPrompt() {
        return READING_CORE + """

                CHẾ ĐỘ SOI CHI TIẾT VÙNG (ZOOM-IN): ảnh là một VÙNG CẮT PHÓNG TO của phim Panorama. Hãy soi kỹ từng răng
                trong vùng để phát hiện tổn thương nhỏ dễ bị bỏ sót khi nhìn toàn cảnh (sâu kẽ, sâu tái phát, thấu quang chóp
                nhỏ, tiêu xương chéo, chân răng sót, nứt chân răng). Không báo cáo tổn thương của răng bị cắt mất phần lớn ở
                mép ảnh nếu không thấy rõ. box_2d tính theo khung ẢNH CẮT (0-1000).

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
        sb.append("Hãy đọc phim X-quang nha khoa đính kèm thật kỹ lưỡng theo quy trình chuẩn y khoa cho mọi loại phim (Panorama toàn cảnh, Panorama crop sát cung, cận chóp, cánh cắn, sọ nghiêng, CBCT), rà soát kỹ cả 4 răng khôn, vùng quanh chóp/chẽ chân răng, sâu răng và kiểm tra chính xác toạ độ box_2d từng răng trước khi trả về JSON.\n");
        sb.append(hasEnhanced
                ? "- Ảnh 1 là phim gốc, ảnh 2 là bản tăng cường tương phản CLAHE của cùng phim.\n"
                : "- Ảnh đính kèm là phim X-quang thang xám đã tối ưu tương phản.\n");
        sb.append("- Gợi ý loại phim ban đầu: ").append(resolvedType)
                .append(" (hãy tự xác minh trực tiếp trên hình và điền đúng imageType thực tế)");
        if (declaredType != null && !declaredType.isBlank() && !declaredType.equalsIgnoreCase(resolvedType)) {
            sb.append(" (bác sĩ khai báo: ").append(declaredType).append(" – tự kiểm tra lại, ghi đúng loại thực tế)");
        }
        sb.append(".\n");
        if (triageSummary != null && !triageSummary.isBlank()) {
            sb.append("- Kết quả sàng lọc ban đầu: ").append(triageSummary).append("\n");
        }
        if (patientAge != null && !patientAge.isBlank()) {
            sb.append("- Tuổi bệnh nhân: ").append(patientAge)
                    .append(" (đánh giá bộ răng sữa/hỗn hợp/vĩnh viễn, mức độ đóng chóp, răng khôn).\n");
        }
        if (chiefComplaint != null && !chiefComplaint.isBlank()) {
            sb.append("- Lý do đến khám: ").append(truncate(chiefComplaint, 300))
                    .append(" (chỉ để chú ý vùng liên quan; vẫn phải đọc TOÀN BỘ phim độc lập, không thiên lệch).\n");
        }
        return sb.toString();
    }

    public static String tileUserPrompt(Tile tile, String patientAge, boolean hasEnhanced) {
        StringBuilder sb = new StringBuilder();
        sb.append("Vùng cắt: ").append(tile.label()).append(".\n");
        sb.append(hasEnhanced
                ? "Ảnh 1 là vùng cắt gốc, ảnh 2 là cùng vùng đã tăng cường CLAHE.\n"
                : "Chỉ có 1 ảnh vùng cắt gốc.\n");
        sb.append("Các vị trí răng có thể xuất hiện trong vùng: ").append(tile.expectedTeeth()).append(".\n");
        sb.append("Cấu trúc giải phẫu trong vùng cần lưu ý: ").append(tile.anatomyFocus()).append(".\n");
        if (patientAge != null && !patientAge.isBlank()) sb.append("Tuổi bệnh nhân: ").append(patientAge).append(".\n");
        sb.append("Soi kỹ từng răng, trả về JSON theo cấu trúc quy định.");
        return sb.toString();
    }

    /** 3 vùng phóng to ROI chồng lấn chuyên dùng cho Stage 2 tinh chỉnh tọa độ từng răng trên phim Panorama. */
    public static final List<Tile> GROUNDING_TILES = List.of(
            new Tile("ROI_RIGHT", "Vùng răng sau bên PHẢI bệnh nhân (nửa trái phim Panorama)", 0.0, 0.10, 0.48, 0.96,
                    List.of(14, 15, 16, 17, 18, 44, 45, 46, 47, 48, 54, 55, 84, 85),
                    "nhóm răng cối nhỏ, cối lớn và răng khôn bên phải bệnh nhân"),
            new Tile("ROI_ANTERIOR", "Vùng răng trước (giữa phim Panorama)", 0.25, 0.10, 0.75, 0.96,
                    List.of(13, 12, 11, 21, 22, 23, 43, 42, 41, 31, 32, 33, 53, 52, 51, 61, 62, 63, 83, 82, 81, 71, 72, 73),
                    "nhóm răng cửa và răng nanh hai hàm"),
            new Tile("ROI_LEFT", "Vùng răng sau bên TRÁI bệnh nhân (nửa phải phim Panorama)", 0.52, 0.10, 1.0, 0.96,
                    List.of(24, 25, 26, 27, 28, 34, 35, 36, 37, 38, 64, 65, 74, 75),
                    "nhóm răng cối nhỏ, cối lớn và răng khôn bên trái bệnh nhân")
    );

    public static Tile groundingTileForTooth(int toothNumber) {
        for (Tile t : GROUNDING_TILES) {
            if (t.expectedTeeth().contains(toothNumber)) return t;
        }
        return GROUNDING_TILES.get(1);
    }

    public static String groundingSystemPrompt(boolean zoomedCrop) {
        return """
                You are a precision dental radiograph single-tooth object-detection engine.
                %s
                For EACH requested FDI tooth number, output the EXACT tight bounding box box_2d = [ymin, xmin, ymax, xmax]
                (integers 0..1000 relative to the attached image).

                STRICT LOCALIZATION RULES:
                1. Every box MUST tightly wrap ONLY that SINGLE requested tooth: from the occlusal/coronal edge of its
                   BRIGHT WHITE radiopaque crown down to its root apex (including any attached periapical lesion).
                2. NEVER span TWO adjacent teeth in one box (e.g., R47 must NOT include R46 or R48; R37 must NOT include R36 or R38).
                3. For impacted, mesioangular, or horizontal wisdom teeth (18, 28, 38, 48), the box MUST enclose the ENTIRE
                   BRIGHT WHITE CROWN AND its roots — NEVER shift the box too low into dark bone below the crown, and NEVER
                   shift it outward onto the empty mandibular ramus.
                4. Verify tooth counting carefully from the anatomical landmarks (wisdom tooth 8 is the distal-most molar,
                   second molar 7 is immediately mesial to 8, first molar 6 is mesial to 7).

                Return ONLY a valid JSON object (NOT a top-level array, NO markdown):
                {"boxes":[{"toothNumber":48,"box_2d":[ymin,xmin,ymax,xmax]}]}
                """.formatted(zoomedCrop
                ? "You are viewing a ZOOMED-IN crop of a panoramic dental radiograph so every tooth crown and root is large and crisp."
                : "You are viewing a localized dental radiograph.");
    }

    public static String groundingUserPrompt(String regionLabel, List<Integer> toothNumbers) {
        return "Region: " + regionLabel + ". Output exact tight single-tooth box_2d for these FDI teeth ONLY: " + toothNumbers + ".";
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}

