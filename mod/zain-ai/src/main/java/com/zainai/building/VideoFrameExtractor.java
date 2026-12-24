package com.zainai.building;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Extracts representative JPEG frames from direct tutorial video files (.mp4/.mov/.mkv/.webm)
 * using locally installed ffmpeg so Gemini can inspect block-by-block building tutorials directly.
 * Degrades cleanly with a helpful message when ffmpeg is not available on PATH.
 */
public final class VideoFrameExtractor {
    private static final List<String> VIDEO_EXTENSIONS = List.of(".mp4", ".mov", ".mkv", ".webm", ".avi");

    private VideoFrameExtractor() {}

    public record ExtractionResult(boolean ok, List<Path> frames, String message, Path tempDir) {
        public void cleanup() {
            deleteTempDirectory(tempDir);
        }
    }

    private static volatile Boolean cachedFfmpegAvailable = null;
    private static volatile boolean ffmpegCheckStarted = false;

    public static boolean isFfmpegAvailable() {
        if (cachedFfmpegAvailable != null) return cachedFfmpegAvailable;
        if (!ffmpegCheckStarted) {
            ffmpegCheckStarted = true;
            Thread probe = new Thread(() -> {
                try {
                    Process p = new ProcessBuilder("ffmpeg", "-version")
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start();
                    boolean ok = p.waitFor(4, TimeUnit.SECONDS);
                    if (!ok) {
                        p.destroyForcibly();
                        cachedFfmpegAvailable = false;
                    } else {
                        cachedFfmpegAvailable = p.exitValue() == 0;
                    }
                } catch (Exception ignored) {
                    cachedFfmpegAvailable = false;
                }
            }, "ZainAI-FfmpegProbe");
            probe.setDaemon(true);
            probe.start();
        }
        return true; // Assume available until background probe reports missing
    }

    public static void deleteTempDirectory(Path tempDir) {
        if (tempDir == null || !Files.exists(tempDir)) return;
        try (Stream<Path> walk = Files.walk(tempDir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    public static boolean isVideoFile(Path path) {
        if (path == null) return false;
        String lower = path.getFileName().toString().toLowerCase(Locale.ROOT);
        for (String ext : VIDEO_EXTENSIONS) {
            if (lower.endsWith(ext)) return true;
        }
        return false;
    }

    public static ExtractionResult extractKeyFrames(Path videoFile, int maxFrames) {
        if (videoFile == null || !Files.isRegularFile(videoFile)) {
            return new ExtractionResult(false, List.of(), "Video file not found: " + videoFile, null);
        }

        int limit = Math.max(1, Math.min(8, maxFrames));
        Path tempDir;
        try {
            tempDir = Files.createTempDirectory("zainai-frames-");
        } catch (IOException e) {
            return new ExtractionResult(false, List.of(), "Could not create temp directory: " + e.getMessage(), null);
        }

        String outputPattern = tempDir.resolve("frame_%02d.jpg").toString();
        ProcessBuilder pb = new ProcessBuilder(
            "ffmpeg",
            "-y",
            "-i", videoFile.toAbsolutePath().toString(),
            "-vf", "fps=1/2,scale='min(768,iw)':-2",
            "-frames:v", Integer.toString(limit),
            "-q:v", "4",
            outputPattern
        );
        pb.redirectErrorStream(true);
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);

        Process proc = null;
        try {
            proc = pb.start();
            boolean finished = proc.waitFor(25, TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                deleteTempDirectory(tempDir);
                return new ExtractionResult(false, List.of(), "ffmpeg timed out while reading video.", null);
            }
            if (proc.exitValue() != 0) {
                deleteTempDirectory(tempDir);
                return new ExtractionResult(false, List.of(),
                    "ffmpeg exited with code " + proc.exitValue() + ". Try selecting PNG/JPG frames instead.", null);
            }

            List<Path> extracted = new ArrayList<>();
            try (Stream<Path> files = Files.list(tempDir)) {
                files.filter(p -> p.getFileName().toString().endsWith(".jpg"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .forEach(extracted::add);
            }
            if (extracted.isEmpty()) {
                deleteTempDirectory(tempDir);
                return new ExtractionResult(false, List.of(), "No frames could be extracted from video.", null);
            }
            return new ExtractionResult(true, extracted, "Extracted " + extracted.size() + " key frames.", tempDir);
        } catch (IOException e) {
            cachedFfmpegAvailable = false;
            deleteTempDirectory(tempDir);
            return new ExtractionResult(false, List.of(),
                "ffmpeg not found on PATH. Install ffmpeg for direct MP4 analysis or pick PNG/JPG frames.", null);
        } catch (InterruptedException e) {
            if (proc != null) {
                proc.destroyForcibly();
            }
            Thread.currentThread().interrupt();
            deleteTempDirectory(tempDir);
            return new ExtractionResult(false, List.of(), "Video frame extraction interrupted.", null);
        }
    }
}
