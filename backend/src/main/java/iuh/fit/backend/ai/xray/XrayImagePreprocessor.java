package iuh.fit.backend.ai.xray;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Iterator;

/**
 * Tiền xử lý phim X-quang trước khi đưa vào mô hình thị giác:
 * <ul>
 *   <li>Tự động chuẩn hoá hướng xoay EXIF (với ảnh JPEG chụp từ điện thoại/máy ảnh) để toạ độ box_2d khớp 100% với trình duyệt.</li>
 *   <li>Chuyển về thang xám 8-bit và chuẩn hoá cạnh dài (mặc định ≤1024px) nhằm giảm token ảnh và tăng tốc độ phản hồi trên deploy.</li>
 *   <li>Tạo ảnh tăng cường CLAHE hoà trộn cân bằng (65% gốc + 35% CLAHE) giúp vừa giữ mật độ quang học tự nhiên vừa làm rõ tổn thương nhỏ chỉ trong 1 ảnh gửi AI.</li>
 *   <li>Mã hoá JPEG chất lượng cao (88%) giảm 8-12 lần dung lượng tải lên API so với PNG.</li>
 * </ul>
 * Mọi biến đổi đều giữ nguyên tỷ lệ khung hình nên toạ độ chuẩn hoá 0-1000 luôn khớp với ảnh gốc hiển thị trên UI.
 */
@Slf4j
@Component
public class XrayImagePreprocessor {

    /** Ảnh đã chuẩn bị. {@code gray} = null nếu Java không giải mã được (ví dụ WEBP) – khi đó gửi ảnh gốc. */
    public record PreparedImage(byte[] originalBytes, String originalMime,
                                BufferedImage gray, BufferedImage enhanced, BufferedImage balanced,
                                int sourceWidth, int sourceHeight) {
        public boolean decodable() {
            return gray != null;
        }

        public double aspectRatio() {
            return sourceHeight > 0 ? (double) sourceWidth / sourceHeight : 0;
        }
    }

    public PreparedImage prepare(byte[] bytes, String mime, int maxSide) {
        BufferedImage src = null;
        try {
            src = ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (Exception e) {
            log.debug("Không giải mã được ảnh bằng ImageIO: {}", e.getMessage());
        }
        if (src == null) {
            return new PreparedImage(bytes, mime, null, null, null, 0, 0);
        }
        // Chuẩn hoá hướng EXIF của JPEG để toạ độ pixel trùng khớp với cách trình duyệt hiển thị <img>
        int orientation = readJpegExifOrientation(bytes);
        if (orientation > 1) {
            src = applyExifOrientation(src, orientation);
        }
        BufferedImage gray = toGray(src, maxSide);
        BufferedImage enhanced = clahe(gray, 8, 8, 2.0);
        BufferedImage balanced = blend(gray, enhanced, 0.35);
        return new PreparedImage(bytes, mime, gray, enhanced, balanced, src.getWidth(), src.getHeight());
    }

    /** Cắt vùng theo toạ độ tỉ lệ [0..1] và mã hoá JPEG. */
    public byte[] cropJpeg(BufferedImage img, double x0, double y0, double x1, double y1, float quality) {
        BufferedImage copy = cropCopy(img, x0, y0, x1, y1);
        return toJpeg(copy, quality);
    }

    /** Cắt vùng theo toạ độ tỉ lệ [0..1] và mã hoá PNG. */
    public byte[] cropPng(BufferedImage img, double x0, double y0, double x1, double y1) {
        return toPng(cropCopy(img, x0, y0, x1, y1));
    }

    private BufferedImage cropCopy(BufferedImage img, double x0, double y0, double x1, double y1) {
        int w = img.getWidth();
        int h = img.getHeight();
        int px0 = clamp((int) Math.floor(x0 * w), 0, w - 1);
        int py0 = clamp((int) Math.floor(y0 * h), 0, h - 1);
        int px1 = clamp((int) Math.ceil(x1 * w), px0 + 1, w);
        int py1 = clamp((int) Math.ceil(y1 * h), py0 + 1, h);
        BufferedImage sub = img.getSubimage(px0, py0, px1 - px0, py1 - py0);
        BufferedImage copy = new BufferedImage(sub.getWidth(), sub.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = copy.createGraphics();
        g.drawImage(sub, 0, 0, null);
        g.dispose();
        return copy;
    }

    public byte[] toJpeg(BufferedImage img, float quality) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
            if (!writers.hasNext()) {
                return toPng(img);
            }
            ImageWriter writer = writers.next();
            try (MemoryCacheImageOutputStream ios = new MemoryCacheImageOutputStream(out)) {
                writer.setOutput(ios);
                ImageWriteParam param = writer.getDefaultWriteParam();
                if (param.canWriteCompressed()) {
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionQuality(Math.max(0.5f, Math.min(0.98f, quality)));
                }
                writer.write(null, new IIOImage(img, null, null), param);
            } finally {
                writer.dispose();
            }
            return out.toByteArray();
        } catch (Exception e) {
            log.debug("Mã hoá JPEG thất bại, fallback PNG: {}", e.getMessage());
            return toPng(img);
        }
    }

    public byte[] toPng(BufferedImage img) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Không mã hoá được ảnh PNG", e);
        }
    }

    // ============================================================================================

    private BufferedImage toGray(BufferedImage src, int maxSide) {
        int w = src.getWidth();
        int h = src.getHeight();
        double scale = Math.min(1.0, (double) maxSide / Math.max(w, h));
        int nw = Math.max(1, (int) Math.round(w * scale));
        int nh = Math.max(1, (int) Math.round(h * scale));
        BufferedImage gray = new BufferedImage(nw, nh, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = gray.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, nw, nh, null);
        g.dispose();
        return gray;
    }

    /** Hoà trộn ảnh gốc và ảnh CLAHE theo trọng số claheWeight (0..1) để cân bằng mật độ tự nhiên & độ rõ tổn thương. */
    private BufferedImage blend(BufferedImage base, BufferedImage enhanced, double claheWeight) {
        int w = base.getWidth();
        int h = base.getHeight();
        if (enhanced == null || enhanced.getWidth() != w || enhanced.getHeight() != h) {
            return base;
        }
        byte[] a = new byte[w * h];
        byte[] b = new byte[w * h];
        base.getRaster().getDataElements(0, 0, w, h, a);
        enhanced.getRaster().getDataElements(0, 0, w, h, b);
        byte[] out = new byte[w * h];
        double w1 = 1.0 - claheWeight;
        for (int i = 0; i < out.length; i++) {
            int v = (int) Math.round((a[i] & 0xFF) * w1 + (b[i] & 0xFF) * claheWeight);
            out[i] = (byte) clamp(v, 0, 255);
        }
        BufferedImage res = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        res.getRaster().setDataElements(0, 0, w, h, out);
        return res;
    }

    /**
     * CLAHE đơn giản: chia ảnh thành lưới tiles, cân bằng histogram có giới hạn clip trên từng tile,
     * nội suy song tuyến giữa các tile để tránh hiệu ứng khối.
     */
    private BufferedImage clahe(BufferedImage gray, int tilesX, int tilesY, double clipLimit) {
        int w = gray.getWidth();
        int h = gray.getHeight();
        if (w < tilesX * 8 || h < tilesY * 8) return gray;

        byte[] px = new byte[w * h];
        gray.getRaster().getDataElements(0, 0, w, h, px);

        int tileW = (int) Math.ceil((double) w / tilesX);
        int tileH = (int) Math.ceil((double) h / tilesY);
        int[][][] lut = new int[tilesY][tilesX][256];

        for (int ty = 0; ty < tilesY; ty++) {
            for (int tx = 0; tx < tilesX; tx++) {
                int x0 = tx * tileW, y0 = ty * tileH;
                int x1 = Math.min(x0 + tileW, w), y1 = Math.min(y0 + tileH, h);
                int[] hist = new int[256];
                int count = 0;
                for (int y = y0; y < y1; y++) {
                    int row = y * w;
                    for (int x = x0; x < x1; x++) {
                        hist[px[row + x] & 0xFF]++;
                        count++;
                    }
                }
                if (count == 0) {
                    for (int i = 0; i < 256; i++) lut[ty][tx][i] = i;
                    continue;
                }
                int limit = Math.max(1, (int) (clipLimit * count / 256.0));
                int excess = 0;
                for (int i = 0; i < 256; i++) {
                    if (hist[i] > limit) {
                        excess += hist[i] - limit;
                        hist[i] = limit;
                    }
                }
                int add = excess / 256;
                int rem = excess % 256;
                for (int i = 0; i < 256; i++) hist[i] += add + (i < rem ? 1 : 0);
                long cdf = 0;
                for (int i = 0; i < 256; i++) {
                    cdf += hist[i];
                    lut[ty][tx][i] = (int) Math.min(255, Math.round(cdf * 255.0 / count));
                }
            }
        }

        byte[] outPx = new byte[w * h];
        for (int y = 0; y < h; y++) {
            double gy = (y + 0.5) / tileH - 0.5;
            int ty0 = clamp((int) Math.floor(gy), 0, tilesY - 1);
            int ty1 = clamp(ty0 + 1, 0, tilesY - 1);
            double fy = clamp01(gy - ty0);
            int row = y * w;
            for (int x = 0; x < w; x++) {
                double gx = (x + 0.5) / tileW - 0.5;
                int tx0 = clamp((int) Math.floor(gx), 0, tilesX - 1);
                int tx1 = clamp(tx0 + 1, 0, tilesX - 1);
                double fx = clamp01(gx - tx0);
                int v = px[row + x] & 0xFF;
                double top = lut[ty0][tx0][v] * (1 - fx) + lut[ty0][tx1][v] * fx;
                double bottom = lut[ty1][tx0][v] * (1 - fx) + lut[ty1][tx1][v] * fx;
                outPx[row + x] = (byte) clamp((int) Math.round(top * (1 - fy) + bottom * fy), 0, 255);
            }
        }
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        out.getRaster().setDataElements(0, 0, w, h, outPx);
        return out;
    }

    /** Đọc thẻ EXIF Orientation (0x0112) của file JPEG nếu có; trả về 1 nếu không có hoặc không phải JPEG. */
    private int readJpegExifOrientation(byte[] data) {
        if (data == null || data.length < 14 || (data[0] & 0xFF) != 0xFF || (data[1] & 0xFF) != 0xD8) {
            return 1;
        }
        int offset = 2;
        while (offset + 4 < data.length) {
            if ((data[offset] & 0xFF) != 0xFF) break;
            int marker = data[offset + 1] & 0xFF;
            offset += 2;
            if (marker == 0xD9 || marker == 0xDA) break;
            int length = ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
            if (length < 2 || offset + length > data.length) break;
            if (marker == 0xE1 && length >= 14
                    && data[offset + 2] == 'E' && data[offset + 3] == 'x'
                    && data[offset + 4] == 'i' && data[offset + 5] == 'f') {
                int tiffStart = offset + 8;
                boolean littleEndian = data[tiffStart] == 'I' && data[tiffStart + 1] == 'I';
                int ifdOffset = readInt32(data, tiffStart + 4, littleEndian);
                int pos = tiffStart + ifdOffset;
                if (pos + 2 > data.length) return 1;
                int entries = readInt16(data, pos, littleEndian);
                pos += 2;
                for (int i = 0; i < entries && pos + 12 <= data.length; i++, pos += 12) {
                    int tag = readInt16(data, pos, littleEndian);
                    if (tag == 0x0112) {
                        int val = readInt16(data, pos + 8, littleEndian);
                        return (val >= 1 && val <= 8) ? val : 1;
                    }
                }
                return 1;
            }
            offset += length;
        }
        return 1;
    }

    private BufferedImage applyExifOrientation(BufferedImage src, int orientation) {
        int w = src.getWidth();
        int h = src.getHeight();
        int newW = (orientation >= 5 && orientation <= 8) ? h : w;
        int newH = (orientation >= 5 && orientation <= 8) ? w : h;
        AffineTransform tx = new AffineTransform();
        switch (orientation) {
            case 2 -> { tx.scale(-1, 1); tx.translate(-w, 0); }
            case 3 -> { tx.translate(w, h); tx.rotate(Math.PI); }
            case 4 -> { tx.scale(1, -1); tx.translate(0, -h); }
            case 5 -> { tx.rotate(Math.PI / 2); tx.scale(1, -1); }
            case 6 -> { tx.translate(h, 0); tx.rotate(Math.PI / 2); }
            case 7 -> { tx.scale(-1, 1); tx.translate(-h, 0); tx.rotate(Math.PI / 2); }
            case 8 -> { tx.translate(0, w); tx.rotate(-Math.PI / 2); }
            default -> { return src; }
        }
        BufferedImage dst = new BufferedImage(newW, newH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, tx, null);
        g.dispose();
        return dst;
    }

    private static int readInt16(byte[] d, int i, boolean le) {
        return le ? ((d[i] & 0xFF) | ((d[i + 1] & 0xFF) << 8))
                : (((d[i] & 0xFF) << 8) | (d[i + 1] & 0xFF));
    }

    private static int readInt32(byte[] d, int i, boolean le) {
        return le ? ((d[i] & 0xFF) | ((d[i + 1] & 0xFF) << 8) | ((d[i + 2] & 0xFF) << 16) | ((d[i + 3] & 0xFF) << 24))
                : (((d[i] & 0xFF) << 24) | ((d[i + 1] & 0xFF) << 16) | ((d[i + 2] & 0xFF) << 8) | (d[i + 3] & 0xFF));
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double clamp01(double v) {
        return Math.max(0, Math.min(1, v));
    }
}
