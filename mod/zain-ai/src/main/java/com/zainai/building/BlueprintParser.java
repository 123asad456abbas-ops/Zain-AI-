package com.zainai.building;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Strictly validates Gemini JSON building blueprints against Minecraft's Forge block registry.
 * Blocks hazardous entries (TNT, lava, fire, bedrock, command blocks) and caps plan sizes for low-end PCs.
 */
public final class BlueprintParser {
    private static final int MAX_STEPS = 400;
    private static final int MAX_EXTENT = 16;

    private static final Set<String> FORBIDDEN_BLOCKS = Set.of(
        "minecraft:tnt",
        "minecraft:lava",
        "minecraft:fire",
        "minecraft:soul_fire",
        "minecraft:bedrock",
        "minecraft:command_block",
        "minecraft:chain_command_block",
        "minecraft:repeating_command_block",
        "minecraft:barrier",
        "minecraft:structure_void"
    );

    private BlueprintParser() {}

    public static BuildPlan parseFromJson(String rawJson, BlockPos origin, int permissionThreshold) {
        if (rawJson == null || rawJson.isBlank()) return null;
        String cleaned = stripCodeFences(rawJson.trim());
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(cleaned);
            if (!parsed.isJsonObject()) return null;
            root = parsed.getAsJsonObject();
        } catch (Exception e) {
            return null;
        }

        String name = getString(root, "name", "Planned Build");
        String explanation = getString(root, "explanation", "");
        JsonArray arr = (root.has("steps") && root.get("steps").isJsonArray())
            ? root.getAsJsonArray("steps") : new JsonArray();

        List<BuildStep> steps = new ArrayList<>();
        for (JsonElement el : arr) {
            if (steps.size() >= MAX_STEPS) break;
            if (!el.isJsonObject()) continue;
            JsonObject obj = el.getAsJsonObject();
            int dx = clamp(getInt(obj, "dx", 0), -MAX_EXTENT, MAX_EXTENT);
            int dy = clamp(getInt(obj, "dy", 0), 0, MAX_EXTENT);
            int dz = clamp(getInt(obj, "dz", 0), -MAX_EXTENT, MAX_EXTENT);
            String blockId = sanitizeBlockId(getString(obj, "block", "minecraft:oak_planks"));
            if (blockId == null) continue;
            String note = getString(obj, "note", "");
            boolean clear = getBoolean(obj, "clear", false);
            String layer = getString(obj, "layer", dy == 0 ? "foundation" : "structure");
            steps.add(new BuildStep(dx, dy, dz, blockId, note, clear, layer));
        }

        // Build in architectural stage order: terrain -> foundation -> floor -> walls -> openings -> roof -> decor -> lighting
        steps.sort(Comparator
            .comparingInt((BuildStep s) -> BuildPlan.stageOrder(s.getLayer()))
            .thenComparingInt(BuildStep::getDy)
            .thenComparingInt(BuildStep::getDx)
            .thenComparingInt(BuildStep::getDz));

        if (steps.isEmpty()) return null;

        boolean needsApproval = steps.size() > permissionThreshold
            || steps.stream().anyMatch(BuildStep::isRequiresClearing);

        return new BuildPlan(name, explanation, origin, steps, !needsApproval, true);
    }

    public static String stripProperties(String blockSpec) {
        if (blockSpec == null) return "minecraft:oak_planks";
        String trimmed = blockSpec.trim().toLowerCase();
        int bracket = trimmed.indexOf('[');
        String base = bracket >= 0 ? trimmed.substring(0, bracket) : trimmed;
        return base.contains(":") ? base : "minecraft:" + base;
    }

    public static Block resolveBlock(String blockId) {
        if (blockId == null) return Blocks.OAK_PLANKS;
        String base = stripProperties(blockId);
        ResourceLocation rl = ResourceLocation.tryParse(base);
        if (rl == null) return Blocks.OAK_PLANKS;
        Block b = ForgeRegistries.BLOCKS.getValue(rl);
        return (b == null || b == Blocks.AIR && !"minecraft:air".equals(rl.toString())) ? Blocks.OAK_PLANKS : b;
    }

    public static net.minecraft.world.level.block.state.BlockState resolveState(String blockSpec) {
        Block block = resolveBlock(blockSpec);
        net.minecraft.world.level.block.state.BlockState state = block.defaultBlockState();
        if (blockSpec == null) return state;
        int start = blockSpec.indexOf('[');
        int end = blockSpec.indexOf(']');
        if (start < 0 || end <= start) return state;

        String rawProps = blockSpec.substring(start + 1, end);
        for (String pair : rawProps.split(",")) {
            String[] kv = pair.split("=", 2);
            if (kv.length != 2) continue;
            String key = kv[0].trim().toLowerCase();
            String value = kv[1].trim().toLowerCase();
            net.minecraft.world.level.block.state.properties.Property<?> prop = state.getBlock().getStateDefinition().getProperty(key);
            if (prop != null) {
                state = applyProperty(state, prop, value);
            }
        }
        return state;
    }

    private static <T extends Comparable<T>> net.minecraft.world.level.block.state.BlockState applyProperty(
        net.minecraft.world.level.block.state.BlockState state,
        net.minecraft.world.level.block.state.properties.Property<T> prop,
        String rawValue
    ) {
        java.util.Optional<T> parsed = prop.getValue(rawValue);
        return parsed.map(v -> state.setValue(prop, v)).orElse(state);
    }

    private static String sanitizeBlockId(String raw) {
        String normalized = raw == null ? "minecraft:oak_planks" : raw.trim().toLowerCase();
        String base = stripProperties(normalized);
        if (FORBIDDEN_BLOCKS.contains(base)) return null;
        ResourceLocation rl = ResourceLocation.tryParse(base);
        if (rl == null || !ForgeRegistries.BLOCKS.containsKey(rl)) {
            if (base.contains("glass")) return "minecraft:glass_pane";
            if (base.contains("stone")) return "minecraft:cobblestone";
            if (base.contains("log") || base.contains("pillar")) return "minecraft:oak_log";
            if (base.contains("roof") || base.contains("stair")) return "minecraft:oak_planks";
            return "minecraft:oak_planks";
        }
        int bracket = normalized.indexOf('[');
        return bracket >= 0 ? rl + normalized.substring(bracket) : rl.toString();
    }

    private static String stripCodeFences(String text) {
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            if (firstNewline >= 0) text = text.substring(firstNewline + 1);
            if (text.endsWith("```")) text = text.substring(0, text.length() - 3);
        }
        return text.trim();
    }

    private static int getInt(JsonObject obj, String key, int def) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) return def;
        try {
            return obj.get(key).getAsInt();
        } catch (Exception ignored) {
            return def;
        }
    }

    private static boolean getBoolean(JsonObject obj, String key, boolean def) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) return def;
        try {
            return obj.get(key).getAsBoolean();
        } catch (Exception ignored) {
            return def;
        }
    }

    private static String getString(JsonObject obj, String key, String def) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) return def;
        try {
            return obj.get(key).getAsString();
        } catch (Exception ignored) {
            return def;
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
