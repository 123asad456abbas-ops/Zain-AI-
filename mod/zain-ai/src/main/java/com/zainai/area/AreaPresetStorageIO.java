package com.zainai.area;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zainai.data.ZainSavedData;
import net.minecraft.core.BlockPos;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/**
 * Exports and imports SavedAreaPreset records as human-readable JSON under config/zainai-area-presets.json.
 * Uses Forge-bundled Gson (no extra Gradle dependencies).
 */
public final class AreaPresetStorageIO {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final String FILE_NAME = "zainai-area-presets.json";

    public record IoResult(boolean ok, int count, String message) {}

    private AreaPresetStorageIO() {}

    public static Path getFilePath() {
        return FMLPaths.CONFIGDIR.get().resolve(FILE_NAME);
    }

    public static IoResult exportPresets(ZainSavedData data) {
        if (data == null) return new IoResult(false, 0, "Saved data unavailable.");
        List<SavedAreaPreset> presets = data.getAreaPresets();
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        root.addProperty("exportedAtMs", System.currentTimeMillis());
        JsonArray arr = new JsonArray();
        for (SavedAreaPreset p : presets) {
            JsonObject o = new JsonObject();
            o.addProperty("id", p.getId());
            o.addProperty("name", p.getName());
            o.addProperty("worldId", p.getWorldId());
            o.addProperty("dimensionId", p.getDimensionId());
            o.addProperty("p1x", p.getPos1().getX());
            o.addProperty("p1y", p.getPos1().getY());
            o.addProperty("p1z", p.getPos1().getZ());
            o.addProperty("p2x", p.getPos2().getX());
            o.addProperty("p2y", p.getPos2().getY());
            o.addProperty("p2z", p.getPos2().getZ());
            if (p.getOwnerUuid() != null) o.addProperty("ownerUuid", p.getOwnerUuid().toString());
            o.addProperty("ownerName", p.getOwnerName());
            o.addProperty("createdMs", p.getCreatedTimeMs());
            o.addProperty("updatedMs", p.getUpdatedTimeMs());
            o.addProperty("protected", p.isProtected());
            o.addProperty("category", p.getCategory());
            o.addProperty("colorHex", p.getColorHex());
            JsonArray hist = new JsonArray();
            for (String h : p.getTaskHistory()) hist.add(h);
            o.add("taskHistory", hist);
            arr.add(o);
        }
        root.add("presets", arr);
        Path target = getFilePath();
        try {
            Files.createDirectories(target.getParent());
            Files.writeString(target, GSON.toJson(root), StandardCharsets.UTF_8);
            return new IoResult(true, presets.size(), "Exported " + presets.size() + " saved areas to " + FILE_NAME);
        } catch (IOException ex) {
            return new IoResult(false, 0, "Failed to export saved areas: " + ex.getMessage());
        }
    }

    public static IoResult importPresets(ZainSavedData data) {
        if (data == null) return new IoResult(false, 0, "Saved data unavailable.");
        Path target = getFilePath();
        if (!Files.exists(target)) {
            return new IoResult(false, 0, "No export file found at config/" + FILE_NAME);
        }
        try {
            String raw = Files.readString(target, StandardCharsets.UTF_8);
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) return new IoResult(false, 0, "Invalid JSON format in " + FILE_NAME);
            JsonObject root = parsed.getAsJsonObject();
            if (!root.has("presets") || !root.get("presets").isJsonArray()) {
                return new IoResult(false, 0, "Missing 'presets' array in " + FILE_NAME);
            }
            int imported = 0;
            int skipped = 0;
            for (JsonElement el : root.getAsJsonArray("presets")) {
                if (!el.isJsonObject()) { skipped++; continue; }
                try {
                    JsonObject o = el.getAsJsonObject();
                    String name = o.has("name") ? o.get("name").getAsString() : "";
                    if (name.isBlank()) { skipped++; continue; }
                    // Avoid silently overwriting an existing preset with the same name
                    if (data.findAreaPresetExact(name) != null) { skipped++; continue; }
                    String id = o.has("id") ? o.get("id").getAsString() : UUID.randomUUID().toString();
                    String worldId = o.has("worldId") ? o.get("worldId").getAsString() : "world";
                    String dim = o.has("dimensionId") ? o.get("dimensionId").getAsString() : "minecraft:overworld";
                    BlockPos p1 = new BlockPos(o.get("p1x").getAsInt(), o.get("p1y").getAsInt(), o.get("p1z").getAsInt());
                    BlockPos p2 = new BlockPos(o.get("p2x").getAsInt(), o.get("p2y").getAsInt(), o.get("p2z").getAsInt());
                    UUID ownerUuid = null;
                    if (o.has("ownerUuid") && !o.get("ownerUuid").getAsString().isBlank()) {
                        try { ownerUuid = UUID.fromString(o.get("ownerUuid").getAsString()); } catch (IllegalArgumentException ignored) {}
                    }
                    String ownerName = o.has("ownerName") ? o.get("ownerName").getAsString() : "Owner";
                    long created = o.has("createdMs") ? o.get("createdMs").getAsLong() : System.currentTimeMillis();
                    long updated = o.has("updatedMs") ? o.get("updatedMs").getAsLong() : created;
                    boolean prot = o.has("protected") && o.get("protected").getAsBoolean();
                    SavedAreaPreset preset = new SavedAreaPreset(id, name, worldId, dim, p1, p2, ownerUuid, ownerName, created, updated, prot);
                    if (o.has("category")) preset.setCategory(o.get("category").getAsString());
                    if (o.has("colorHex")) preset.setColorHex(o.get("colorHex").getAsInt());
                    if (o.has("taskHistory") && o.get("taskHistory").isJsonArray()) {
                        JsonArray hist = o.getAsJsonArray("taskHistory");
                        for (int i = hist.size() - 1; i >= 0; i--) {
                            preset.recordTask(hist.get(i).getAsString());
                        }
                    }
                    data.putAreaPreset(preset);
                    imported++;
                } catch (RuntimeException ignored) {
                    skipped++;
                }
            }
            return new IoResult(true, imported, "Imported " + imported + " saved areas" + (skipped > 0 ? " (skipped " + skipped + " duplicate/invalid)" : "") + ".");
        } catch (IOException | RuntimeException ex) {
            return new IoResult(false, 0, "Failed to import saved areas: " + ex.getMessage());
        }
    }
}
