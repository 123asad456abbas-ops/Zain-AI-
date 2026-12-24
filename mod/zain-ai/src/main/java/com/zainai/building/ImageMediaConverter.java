package com.zainai.building;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

/**
 * Loads, validates, resizes, and normalizes building reference images across expanded formats:
 * PNG, JPG/JPEG, WEBP, GIF (first readable frame), BMP, and TIFF/TIF.
 * Converts decoded images to lightweight PNG/JPEG bytes (max 1024px side) for Gemini Vision.
 */
public final class ImageMediaConverter {
    private static final int MAX_SIDE = 1024;
    private static final int MAX_BYTES = 3_500_000;
    private static final Set<String> SUPPORTED_EXTS = Set.of(
        ".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".tiff", ".tif"
    );

    public record NormalizedImage(boolean ok, String mimeType, byte[] bytes, String note) {}

    private ImageMediaConverter() {}

    public static boolean isSupportedImageFile(Path path) {
        if (path == null) return false;
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        for (String ext : SUPPORTED_EXTS) {
            if (name.endsWith(ext)) return true;
        }
        return false;
    }

    public static NormalizedImage loadAndNormalize(Path path) {
        if (path == null || !Files.isRegularFile(path)) {
            return new NormalizedImage(false, "", new byte[0], "Image file not found.");
        }
        String lower = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!isSupportedImageFile(path)) {
            return new NormalizedImage(false, "", new byte[0], "Unsupported image format: " + path.getFileName());
        }

        try {
            BufferedImage img = readFirstFrame(path);
            if (img == null) {
                // Fallback for WEBP when the local JVM lacks a WebP ImageIO plugin
                if (lower.endsWith(".webp")) {
                    byte[] raw = Files.readAllBytes(path);
                    if (raw.length > 0 && raw.length <= MAX_BYTES) {
                        return new NormalizedImage(true, "image/webp", raw, "Sent raw WEBP (no local ImageIO WebP decoder installed).");
                    }
                    return new NormalizedImage(false, "", new byte[0], "WEBP image exceeds size limit and cannot be resized without a WebP plugin.");
                }
                return new NormalizedImage(false, "", new byte[0], "Could not decode image: " + path.getFileName());
            }

            BufferedImage scaled = scaleDownIfNeeded(img, MAX_SIDE);
            boolean hasAlpha = scaled.getColorModel().hasAlpha();

            // Prefer PNG for small/transparent builds, JPEG for larger opaque screenshots
            if (hasAlpha) {
                byte[] png = encode(scaled, "png");
                if (png != null && png.length <= MAX_BYTES) {
                    return new NormalizedImage(true, "image/png", png, "Normalized to PNG (" + scaled.getWidth() + "x" + scaled.getHeight() + ")");
                }
            }

            // Convert to opaque RGB before JPEG encoding
            BufferedImage rgb = new BufferedImage(scaled.getWidth(), scaled.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = rgb.createGraphics();
            g.drawImage(scaled, 0, 0, java.awt.Color.WHITE, null);
            g.dispose();

            byte[] jpg = encode(rgb, "jpg");
            if (jpg != null && jpg.length <= MAX_BYTES) {
                return new NormalizedImage(true, "image/jpeg", jpg, "Normalized to JPEG (" + scaled.getWidth() + "x" + scaled.getHeight() + ")");
            }
            byte[] pngFallback = encode(scaled, "png");
            if (pngFallback != null && pngFallback.length <= MAX_BYTES) {
                return new NormalizedImage(true, "image/png", pngFallback, "Normalized to PNG (" + scaled.getWidth() + "x" + scaled.getHeight() + ")");
            }
            return new NormalizedImage(false, "", new byte[0], "Normalized image still exceeds 3.5MB limit.");
        } catch (Exception e) {
            return new NormalizedImage(false, "", new byte[0], "Error decoding image: " + e.getMessage());
        }
    }

    private static BufferedImage readFirstFrame(Path path) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(path.toFile())) {
            if (iis == null) return ImageIO.read(path.toFile());
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) return ImageIO.read(path.toFile());
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis, true, true);
                return reader.read(0); // Reads first frame cleanly for GIF/TIFF as well
            } finally {
                reader.dispose();
            }
        } catch (Exception e) {
            try {
                return ImageIO.read(path.toFile());
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    private static BufferedImage scaleDownIfNeeded(BufferedImage src, int maxSide) {
        int w = src.getWidth();
        int h = src.getHeight();
        int longest = Math.max(w, h);
        if (longest <= maxSide) return src;
        double scale = (double) maxSide / longest;
        int nw = Math.max(1, (int) Math.round(w * scale));
        int nh = Math.max(1, (int) Math.round(h * scale));
        int type = src.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage dst = new BufferedImage(nw, nh, type);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, nw, nh, null);
        g.dispose();
        return dst;
    }

    private static byte[] encode(BufferedImage img, String format) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            boolean written = ImageIO.write(img, format, out);
            return written ? out.toByteArray() : null;
        } catch (Exception e) {
            return null;
        }
    }
}
