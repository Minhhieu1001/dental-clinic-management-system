package iuh.fit.backend.ai.xray;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class XrayVisionPipelineTest {

    @Test
    void preprocessorProducesCompactJpegPreservingAspectRatio() throws Exception {
        Path sample = Path.of("uploads/sample-panoramic-xray.jpg");
        assertTrue(Files.exists(sample), "sample-panoramic-xray.jpg should exist in backend/uploads/");
        byte[] raw = Files.readAllBytes(sample);

        XrayImagePreprocessor preprocessor = new XrayImagePreprocessor();
        XrayImagePreprocessor.PreparedImage prepared = preprocessor.prepare(raw, "image/jpeg", 1024);

        assertTrue(prepared.decodable());
        assertNotNull(prepared.balanced());
        assertTrue(prepared.balanced().getWidth() <= 1024);
        assertTrue(prepared.balanced().getHeight() <= 1024);

        byte[] png = preprocessor.toPng(prepared.balanced());
        byte[] jpeg = preprocessor.toJpeg(prepared.balanced(), 0.88f);
        assertTrue(jpeg.length < png.length / 2,
                "JPEG payload (" + jpeg.length + ") should be significantly smaller than PNG (" + png.length + ")");
    }

    @Test
    @SuppressWarnings("unchecked")
    void dentalVisionEngineDetectsAnatomicallyValidPanoramicBoxesWithoutFalsePositiveFlood() throws Exception {
        Path sample = Path.of("uploads/sample-panoramic-xray.jpg");
        byte[] raw = Files.readAllBytes(sample);

        XrayImagePreprocessor preprocessor = new XrayImagePreprocessor();
        XrayImagePreprocessor.PreparedImage prepared = preprocessor.prepare(raw, "image/jpeg", 1024);

        DentalVisionEngine engine = new DentalVisionEngine();
        Map<String, Object> result = engine.analyzeImageMatrix(prepared.gray(), "PANORAMIC", "25", null);

        List<Map<String, Object>> teeth = (List<Map<String, Object>>) result.get("teeth");
        List<Map<String, Object>> findings = (List<Map<String, Object>>) result.get("findings");

        assertEquals(32, teeth.size(), "Panoramic should map all 32 FDI teeth");
        assertTrue(findings.size() <= 5, "CV fallback should not flood with >5 findings, got: " + findings.size());

        List<Map<String, Object>> warnings = XrayFindingValidator.validate(result, 25, "STANDARD");
        long posMismatches = warnings.stream()
                .filter(w -> "TOOTH_NUMBER_POSITION_MISMATCH".equals(w.get("code")))
                .count();
        assertEquals(0, posMismatches, "All CV fallback boxes must match their FDI quadrant/jaw: " + warnings);

        for (Map<String, Object> f : findings) {
            int tooth = (Integer) f.get("toothNumber");
            List<Integer> box = (List<Integer>) f.get("box_2d");
            assertNotNull(box);
            double cy = (box.get(0) + box.get(2)) / 2000.0;
            double cx = (box.get(1) + box.get(3)) / 2000.0;
            int q = tooth / 10;
            if (q == 1 || q == 2) {
                assertTrue(cy < 0.60, "Upper tooth " + tooth + " cy=" + cy + " should be in upper arch");
            } else {
                assertTrue(cy > 0.50, "Lower tooth " + tooth + " cy=" + cy + " should be in lower arch");
            }
            if (q == 1 || q == 4) {
                assertTrue(cx < 0.52 && cx > 0.10, "Right tooth " + tooth + " cx=" + cx + " should be on left half inside arch");
            } else {
                assertTrue(cx > 0.48 && cx < 0.90, "Left tooth " + tooth + " cx=" + cx + " should be on right half inside arch");
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void validatorAutoFillsNormalTeethAndCatchesMisplacedBoxes() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("imageType", "PANORAMIC");
        result.put("dentition", "PERMANENT");
        result.put("teeth", new ArrayList<>(List.of(
                new LinkedHashMap<>(Map.of("toothNumber", 46, "status", "CARIES", "note", "Sâu mặt nhai"))
        )));
        Map<String, Object> badFinding = new LinkedHashMap<>();
        badFinding.put("toothNumber", 46);
        badFinding.put("type", "CARIES");
        badFinding.put("confidence", 90.0);
        // Placed wrongly in upper left (cy=0.25, cx=0.75)
        badFinding.put("box_2d", List.of(150, 700, 350, 800));
        result.put("findings", new ArrayList<>(List.of(badFinding)));

        List<Map<String, Object>> warnings = XrayFindingValidator.validate(result, 28, "STANDARD");
        List<Map<String, Object>> teeth = (List<Map<String, Object>>) result.get("teeth");

        assertEquals(32, teeth.size(), "Validator should auto-fill remaining 31 NORMAL teeth for PANORAMIC");
        assertTrue(warnings.stream().anyMatch(w -> "TOOTH_NUMBER_POSITION_MISMATCH".equals(w.get("code"))),
                "Validator should flag misplaced box on wrong jaw/side");
    }
}
