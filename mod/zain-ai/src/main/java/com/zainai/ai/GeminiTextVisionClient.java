package com.zainai.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zainai.config.ZainConfig;

import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous REST client for Gemini Text, Vision (reference building images),
 * and Video-Frame Tutorial analysis using java.net.http.HttpClient.
 * Never blocks Minecraft's main thread.
 */
public final class GeminiTextVisionClient {
    private static final String DEFAULT_MODEL = "gemini-2.5-flash";
    private static final String INTERACTIONS_ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/interactions";

    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(12))
        .build();

    public record AiReply(boolean ok, String text, String error) {}

    private static String resolveModel() {
        try {
            String m = ZainConfig.COMMON.textVisionModel.get();
            return (m == null || m.isBlank()) ? DEFAULT_MODEL : m.trim();
        } catch (IllegalStateException ignored) {
            return DEFAULT_MODEL;
        }
    }

    public CompletableFuture<AiReply> chatAsync(String systemInstruction, String userMessage) {
        String key = GeminiApiKeyProvider.resolveKey();
        if (key == null || key.isBlank()) {
            return CompletableFuture.completedFuture(new AiReply(false, "", "No GEMINI_API_KEY configured"));
        }

        String model = resolveModel();
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("system_instruction", systemInstruction == null ? "" : systemInstruction);
        body.addProperty("input", userMessage == null ? "" : userMessage);
        body.addProperty("store", false);

        return sendAsync(key, body.toString());
    }

    /**
     * Analyzes one building reference image OR multiple selected video tutorial frames
     * and returns a strict JSON block-by-block BuildPlan blueprint.
     */
    public CompletableFuture<AiReply> analyzeBuildMediaAsync(
        String userPrompt,
        List<MediaFrame> frames
    ) {
        String key = GeminiApiKeyProvider.resolveKey();
        if (key == null || key.isBlank()) {
            return CompletableFuture.completedFuture(new AiReply(false, "", "No GEMINI_API_KEY configured"));
        }
        String model = resolveModel();

        JsonArray inputParts = new JsonArray();
        for (MediaFrame frame : frames) {
            JsonObject img = new JsonObject();
            img.addProperty("type", "image");
            img.addProperty("mime_type", frame.mimeType());
            img.addProperty("data", frame.base64Data());
            inputParts.add(img);
        }

        JsonObject textPart = new JsonObject();
        textPart.addProperty("type", "text");
        textPart.addProperty("text", """
            Analyze the provided Minecraft building reference image(s) or video tutorial frames carefully.
            Identify the building dimensions, block palette, roof style, openings, and interior details.
            Produce a compact, grounded, buildable block-by-block JSON plan matching Minecraft 1.20.1 block IDs.
            Return ONLY valid JSON matching:
            {"name":"string","explanation":"string (honestly note any hidden/inferred sides)","steps":[{"dx":0,"dy":0,"dz":0,"block":"minecraft:oak_planks","layer":"foundation|floor|walls|door|window|roof|interior|decor|lighting","note":"string","clear":false}]}
            Keep extent within 0..12 on X/Z and 0..10 on Y (max 320 steps). Never include tnt, lava, fire, or bedrock.
            User request: %s
            """.formatted(userPrompt == null || userPrompt.isBlank() ? "Build this design in Survival." : userPrompt));
        inputParts.add(textPart);

        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.add("input", inputParts);
        body.addProperty("store", false);

        JsonObject responseFormat = new JsonObject();
        responseFormat.addProperty("type", "text");
        responseFormat.addProperty("mime_type", "application/json");
        body.add("response_format", responseFormat);

        return sendAsync(key, body.toString());
    }

    /**
     * Converts REAL fetched video tutorial captions/transcript + metadata into a structured BuildPlan JSON.
     * Refuses to fabricate steps if no real transcript or detailed description was fetched.
     */
    public CompletableFuture<AiReply> analyzeVideoTutorialAsync(
        com.zainai.building.VideoTutorialFetcher.VideoTutorialData tutorial,
        String extraPrompt
    ) {
        if (tutorial == null || !tutorial.ok()) {
            return CompletableFuture.completedFuture(new AiReply(false, "",
                tutorial != null ? tutorial.honestyNote() : "No tutorial data available."));
        }
        if (!tutorial.hasRealTranscript() && tutorial.description().length() < 40) {
            return CompletableFuture.completedFuture(new AiReply(false, "",
                tutorial.honestyNote()));
        }
        String key = GeminiApiKeyProvider.resolveKey();
        if (key == null || key.isBlank()) {
            return CompletableFuture.completedFuture(new AiReply(false, "", "No GEMINI_API_KEY configured"));
        }
        String model = resolveModel();
        String prompt = """
            You are converting a public Minecraft build tutorial's TEXT transcript/metadata into a grounded Minecraft 1.20.1 block-by-block BuildPlan JSON.
            Honesty rule: Do NOT claim you watched the video frames. Explicitly mention in "explanation" what came from the transcript vs inferred geometry.
            Title: %s
            Description: %s
            Transcript: %s
            Extra user instructions: %s
            Return ONLY valid JSON matching:
            {"name":"string","explanation":"string","steps":[{"dx":0,"dy":0,"dz":0,"block":"minecraft:oak_planks","layer":"foundation|floor|walls|door|window|roof|interior|decor|lighting","note":"string","clear":false}]}
            Keep extent within 0..12 on X/Z and 0..10 on Y (max 320 steps). Never include tnt, lava, fire, or bedrock.
            """.formatted(
                tutorial.title(),
                truncate(tutorial.description(), 800),
                truncate(tutorial.transcript(), 6000),
                extraPrompt == null ? "" : extraPrompt
            );

        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("input", prompt);
        body.addProperty("store", false);

        JsonObject responseFormat = new JsonObject();
        responseFormat.addProperty("type", "text");
        responseFormat.addProperty("mime_type", "application/json");
        body.add("response_format", responseFormat);

        return sendAsync(key, body.toString());
    }

    private CompletableFuture<AiReply> sendAsync(String apiKey, String jsonBody) {
        HttpRequest req;
        try {
            req = HttpRequest.newBuilder()
                .uri(URI.create(INTERACTIONS_ENDPOINT))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();
        } catch (Exception e) {
            return CompletableFuture.completedFuture(new AiReply(false, "", redactKey(e.getMessage(), apiKey)));
        }

        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString())
            .thenApply(resp -> parseInteractionResponse(resp, apiKey))
            .exceptionally(ex -> {
                Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                if (cause instanceof HttpTimeoutException) {
                    return new AiReply(false, "", "Request timed out — Gemini took too long to respond.");
                }
                if (cause instanceof UnknownHostException || cause instanceof ConnectException) {
                    return new AiReply(false, "", "Network disconnected — cannot reach Gemini API.");
                }
                String msg = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
                return new AiReply(false, "", redactKey(msg, apiKey));
            });
    }

    private AiReply parseInteractionResponse(HttpResponse<String> response, String apiKey) {
        int code = response.statusCode();
        if (code < 200 || code >= 300) {
            if (code == 400 || code == 401 || code == 403) {
                return new AiReply(false, "", "Invalid or unauthorized Gemini API key (HTTP " + code + "). Check Z -> Key tab.");
            }
            if (code == 429) {
                return new AiReply(false, "", "Gemini rate limit reached (HTTP 429). Please wait a moment and try again.");
            }
            if (code == 500 || code == 502 || code == 503 || code == 504) {
                return new AiReply(false, "", "Gemini service temporarily unavailable (HTTP " + code + ").");
            }
            return new AiReply(false, "", "HTTP " + code + ": " + redactKey(truncate(response.body(), 160), apiKey));
        }
        try {
            String rawBody = response.body();
            if (rawBody == null || rawBody.isBlank()) {
                return new AiReply(false, "", "Empty response from Gemini API");
            }
            JsonElement parsed = JsonParser.parseString(rawBody);
            if (!parsed.isJsonObject()) {
                return new AiReply(false, "", "Unexpected non-object response from Gemini API");
            }
            JsonObject root = parsed.getAsJsonObject();
            String outputText = safeString(root, "output_text");
            if (!outputText.isEmpty()) {
                return new AiReply(true, outputText, "");
            }
            if (root.has("steps") && root.get("steps").isJsonArray()) {
                StringBuilder sb = new StringBuilder();
                for (JsonElement el : root.getAsJsonArray("steps")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject step = el.getAsJsonObject();
                    if ("model_output".equals(safeString(step, "type"))
                        && step.has("content") && step.get("content").isJsonArray()) {
                        for (JsonElement c : step.getAsJsonArray("content")) {
                            if (!c.isJsonObject()) continue;
                            JsonObject co = c.getAsJsonObject();
                            if ("text".equals(safeString(co, "type"))) {
                                sb.append(safeString(co, "text"));
                            }
                        }
                    }
                }
                if (!sb.isEmpty()) return new AiReply(true, sb.toString(), "");
            }
            if (root.has("outputs") && root.get("outputs").isJsonArray()) {
                StringBuilder sb = new StringBuilder();
                for (JsonElement el : root.getAsJsonArray("outputs")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject out = el.getAsJsonObject();
                    String t = safeString(out, "text");
                    if (!t.isEmpty()) {
                        sb.append(t);
                    } else if (out.has("content") && out.get("content").isJsonArray()) {
                        for (JsonElement c : out.getAsJsonArray("content")) {
                            if (!c.isJsonObject()) continue;
                            JsonObject co = c.getAsJsonObject();
                            sb.append(safeString(co, "text"));
                        }
                    }
                }
                if (!sb.isEmpty()) return new AiReply(true, sb.toString(), "");
            }
            return new AiReply(false, "", "Empty response from Gemini API");
        } catch (Exception e) {
            return new AiReply(false, "", redactKey(e.getMessage(), apiKey));
        }
    }

    private static String safeString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key)) return "";
        JsonElement el = obj.get(key);
        return (el != null && el.isJsonPrimitive()) ? el.getAsString() : "";
    }

    private static String redactKey(String text, String apiKey) {
        if (text == null || text.isBlank()) return "Unknown Gemini API error";
        String out = text;
        if (apiKey != null && !apiKey.isBlank()) {
            out = out.replace(apiKey, "[REDACTED]");
        }
        return out.replaceAll("AIza[0-9A-Za-z_\\-]{20,}", "[REDACTED]");
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    public record MediaFrame(String mimeType, String base64Data) {}
}
