package com.zainai.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zainai.config.ZainConfig;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous REST client for Gemini Text, Vision (reference building images),
 * and Video-Frame Tutorial analysis using java.net.http.HttpClient.
 * Never blocks Minecraft's main thread.
 */
public final class GeminiTextVisionClient {
    private static final String INTERACTIONS_ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/interactions";

    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(12))
        .build();

    public record AiReply(boolean ok, String text, String error) {}

    public CompletableFuture<AiReply> chatAsync(String systemInstruction, String userMessage) {
        String key = GeminiApiKeyProvider.resolveKey();
        if (key == null || key.isBlank()) {
            return CompletableFuture.completedFuture(new AiReply(false, "", "No GEMINI_API_KEY configured"));
        }

        String model = ZainConfig.COMMON.textVisionModel.get();
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("system_instruction", systemInstruction);
        body.addProperty("input", userMessage);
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
        String model = ZainConfig.COMMON.textVisionModel.get();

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
            Analyze the provided Minecraft building reference image(s) or video tutorial frames.
            Produce a compact, buildable block-by-block JSON plan matching Minecraft 1.20.1 block IDs.
            Return ONLY valid JSON matching:
            {"name":"string","explanation":"string","steps":[{"dx":0,"dy":0,"dz":0,"block":"minecraft:oak_planks","layer":"foundation|walls|door|window|roof|decor","note":"string","clear":false}]}
            Keep extent within 0..10 on X/Z and 0..10 on Y (max 250 steps). Never include tnt, lava, fire, or bedrock.
            User request: %s
            """.formatted(userPrompt == null ? "Build this design in Survival." : userPrompt));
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

    private CompletableFuture<AiReply> sendAsync(String apiKey, String jsonBody) {
        HttpRequest req = HttpRequest.newBuilder()
            .uri(URI.create(INTERACTIONS_ENDPOINT))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json")
            .header("x-goog-api-key", apiKey)
            .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
            .build();

        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString())
            .thenApply(this::parseInteractionResponse)
            .exceptionally(ex -> new AiReply(false, "", ex.getMessage()));
    }

    private AiReply parseInteractionResponse(HttpResponse<String> response) {
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return new AiReply(false, "", "HTTP " + response.statusCode() + ": " + truncate(response.body(), 200));
        }
        try {
            JsonObject root = JsonParser.parseString(response.body()).getAsJsonObject();
            if (root.has("output_text") && !root.get("output_text").isJsonNull()) {
                return new AiReply(true, root.get("output_text").getAsString(), "");
            }
            if (root.has("steps")) {
                StringBuilder sb = new StringBuilder();
                for (var el : root.getAsJsonArray("steps")) {
                    JsonObject step = el.getAsJsonObject();
                    if ("model_output".equals(step.has("type") ? step.get("type").getAsString() : "")
                        && step.has("content")) {
                        for (var c : step.getAsJsonArray("content")) {
                            JsonObject co = c.getAsJsonObject();
                            if ("text".equals(co.has("type") ? co.get("type").getAsString() : "")
                                && co.has("text")) {
                                sb.append(co.get("text").getAsString());
                            }
                        }
                    }
                }
                if (!sb.isEmpty()) return new AiReply(true, sb.toString(), "");
            }
            if (root.has("outputs") && root.get("outputs").isJsonArray()) {
                StringBuilder sb = new StringBuilder();
                for (var el : root.getAsJsonArray("outputs")) {
                    JsonObject out = el.getAsJsonObject();
                    if (out.has("text") && !out.get("text").isJsonNull()) {
                        sb.append(out.get("text").getAsString());
                    } else if (out.has("content") && out.get("content").isJsonArray()) {
                        for (var c : out.getAsJsonArray("content")) {
                            JsonObject co = c.getAsJsonObject();
                            if (co.has("text") && !co.get("text").isJsonNull()) {
                                sb.append(co.get("text").getAsString());
                            }
                        }
                    }
                }
                if (!sb.isEmpty()) return new AiReply(true, sb.toString(), "");
            }
            return new AiReply(false, "", "Empty response from Gemini API");
        } catch (Exception e) {
            return new AiReply(false, "", e.getMessage());
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    public record MediaFrame(String mimeType, String base64Data) {}
}
