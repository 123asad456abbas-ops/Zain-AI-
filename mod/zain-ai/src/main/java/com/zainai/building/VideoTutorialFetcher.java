package com.zainai.building;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Safely fetches public video tutorial metadata and public YouTube captions/transcripts
 * off the Minecraft main thread.
 *
 * Security & honesty rules:
 * - Only accepts public http:// or https:// URLs (rejects localhost, private RFC1918, loopback, link-local IPs).
 * - Bounded timeouts and response size caps.
 * - Explicitly reports what could NOT be accessed (never claims to have watched video frames).
 */
public final class VideoTutorialFetcher {
    private static final int MAX_HTML_BYTES = 1_500_000;
    private static final int MAX_TRANSCRIPT_CHARS = 8_000;

    private static final Pattern TITLE_PATTERN = Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern OG_DESC_PATTERN = Pattern.compile("<meta[^>]+property=[\"']og:description[\"'][^>]+content=[\"']([^\"']*)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern CAPTION_URL_PATTERN = Pattern.compile("\"captionTracks\"\\s*:\\s*\\[\\s*\\{[^}]*\"baseUrl\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern XML_TEXT_PATTERN = Pattern.compile("<text[^>]*>(.*?)</text>", Pattern.DOTALL);
    private static final Pattern YT_WATCH_PATTERN = Pattern.compile("[?&]v=([a-zA-Z0-9_-]{11})");
    private static final Pattern YT_SHORT_PATTERN = Pattern.compile("(?:youtu\\.be/|/shorts/|/embed/)([a-zA-Z0-9_-]{11})");

    private static final HttpClient HTTP = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();

    public record VideoTutorialData(
        boolean ok,
        String url,
        String title,
        String description,
        String transcript,
        boolean hasRealTranscript,
        String honestyNote
    ) {}

    private VideoTutorialFetcher() {}

    public static boolean isHttpUrl(String raw) {
        if (raw == null) return false;
        String s = raw.trim().toLowerCase(Locale.ROOT);
        return s.startsWith("http://") || s.startsWith("https://");
    }

    public static VideoTutorialData fetch(String rawUrl) {
        if (!isHttpUrl(rawUrl)) {
            return new VideoTutorialData(false, "", "", "", "", false,
                "Invalid URL — only public http:// or https:// links are allowed.");
        }
        String trimmed = rawUrl.trim();
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (Exception e) {
            return new VideoTutorialData(false, trimmed, "", "", "", false,
                "Malformed URL: " + e.getMessage());
        }

        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            return new VideoTutorialData(false, trimmed, "", "", "", false,
                "Blocked non-HTTP(S) URL scheme.");
        }

        if (!isSafePublicHost(uri.getHost())) {
            return new VideoTutorialData(false, trimmed, "", "", "", false,
                "Blocked local/private network host for safety.");
        }

        try {
            String html = fetchBoundedText(uri, MAX_HTML_BYTES);
            if (html == null || html.isBlank()) {
                return new VideoTutorialData(false, trimmed, "", "", "", false,
                    "Could not download public page content (timeout, private video, or blocked request).");
            }

            String title = extractGroup(TITLE_PATTERN, html);
            String desc = extractGroup(OG_DESC_PATTERN, html);
            String transcript = "";
            boolean hasRealTranscript = false;
            String honestyNote;

            String ytId = extractYouTubeId(trimmed);
            if (ytId != null) {
                String captionUrl = extractCaptionBaseUrl(html);
                if (captionUrl != null && isHttpUrl(captionUrl)) {
                    URI capUri = URI.create(captionUrl);
                    if (isSafePublicHost(capUri.getHost())) {
                        String xml = fetchBoundedText(capUri, 512_000);
                        transcript = parseTimedTextXml(xml);
                        hasRealTranscript = transcript.length() >= 40;
                    }
                }
                if (hasRealTranscript) {
                    honestyNote = "Fetched public YouTube title + captions transcript (video frames were NOT watched directly).";
                } else {
                    honestyNote = "Fetched YouTube title/description only — no public captions/transcript or video frames could be accessed. Upload screenshots or video frames for exact block-by-block building.";
                }
            } else {
                honestyNote = "Fetched public page title/description only — direct video frame playback is not available for web URLs. Upload screenshots or a local video file for accurate structure reading.";
            }

            return new VideoTutorialData(
                true,
                trimmed,
                cleanEntities(title),
                cleanEntities(desc),
                transcript,
                hasRealTranscript,
                honestyNote
            );
        } catch (Exception e) {
            return new VideoTutorialData(false, trimmed, "", "", "", false,
                "Unable to fetch URL (" + e.getMessage() + "). Video may be private, region-locked, or unreachable.");
        }
    }

    private static boolean isSafePublicHost(String host) {
        if (host == null || host.isBlank()) return false;
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.equals("localhost") || h.endsWith(".local") || h.endsWith(".internal")) return false;
        try {
            InetAddress[] addrs = InetAddress.getAllByName(h);
            for (InetAddress addr : addrs) {
                if (addr.isAnyLocalAddress()
                    || addr.isLoopbackAddress()
                    || addr.isLinkLocalAddress()
                    || addr.isSiteLocalAddress()
                    || addr.isMulticastAddress()) {
                    return false;
                }
            }
            return addrs.length > 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static String fetchBoundedText(URI uri, int maxBytes) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
            .uri(uri)
            .timeout(Duration.ofSeconds(10))
            .header("User-Agent", "ZainAI-MinecraftMod/1.0")
            .GET()
            .build();
        HttpResponse<InputStream> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            resp.body().close();
            return "";
        }
        try (InputStream in = resp.body(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int total = 0;
            int read;
            while ((read = in.read(buf)) != -1 && total < maxBytes) {
                int take = Math.min(read, maxBytes - total);
                out.write(buf, 0, take);
                total += take;
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    private static String extractYouTubeId(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.contains("youtube.com") && !lower.contains("youtu.be")) return null;
        Matcher m1 = YT_WATCH_PATTERN.matcher(url);
        if (m1.find()) return m1.group(1);
        Matcher m2 = YT_SHORT_PATTERN.matcher(url);
        if (m2.find()) return m2.group(1);
        return null;
    }

    private static String extractCaptionBaseUrl(String html) {
        Matcher m = CAPTION_URL_PATTERN.matcher(html);
        if (!m.find()) return null;
        return m.group(1)
            .replace("\\u0026", "&")
            .replace("\\/", "/");
    }

    private static String parseTimedTextXml(String xml) {
        if (xml == null || xml.isBlank()) return "";
        StringBuilder sb = new StringBuilder();
        Matcher m = XML_TEXT_PATTERN.matcher(xml);
        while (m.find() && sb.length() < MAX_TRANSCRIPT_CHARS) {
            String piece = cleanEntities(m.group(1)).trim();
            if (!piece.isEmpty()) {
                if (!sb.isEmpty()) sb.append(' ');
                sb.append(piece);
            }
        }
        return sb.toString();
    }

    private static String extractGroup(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1).trim() : "";
    }

    private static String cleanEntities(String s) {
        if (s == null) return "";
        return s.replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replaceAll("\\s+", " ")
            .trim();
    }
}
