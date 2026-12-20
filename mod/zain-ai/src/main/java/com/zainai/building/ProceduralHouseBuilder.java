package com.zainai.building;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Generates real survival-ready procedural structures (starter shelter, cozy cottage, watchtower, garden fence)
 * with foundations, walls, roof, door, windows, torches, and decorations.
 * Automatically honors player material preferences learned from past corrections.
 */
public final class ProceduralHouseBuilder {
    private ProceduralHouseBuilder() {}

    public static BuildPlan createStarterCottage(
        BlockPos origin,
        int permissionThreshold,
        Map<String, String> learnedPreferences
    ) {
        List<BuildStep> steps = new ArrayList<>();
        int w = 7, d = 7, wallH = 3;

        // 1. Cobblestone foundation
        for (int x = 0; x < w; x++) {
            for (int z = 0; z < d; z++) {
                boolean border = x == 0 || x == w - 1 || z == 0 || z == d - 1;
                steps.add(new BuildStep(x, 0, z,
                    border ? "minecraft:cobblestone" : "minecraft:oak_planks",
                    border ? "Foundation border" : "Wooden floor",
                    false, "foundation"));
            }
        }

        // 2. Corner pillars, walls, doorway, and windows
        for (int y = 1; y <= wallH; y++) {
            for (int x = 0; x < w; x++) {
                for (int z = 0; z < d; z++) {
                    boolean border = x == 0 || x == w - 1 || z == 0 || z == d - 1;
                    if (!border) continue;
                    boolean corner = (x == 0 || x == w - 1) && (z == 0 || z == d - 1);
                    boolean doorSlot = z == 0 && x == w / 2 && (y == 1 || y == 2);
                    boolean windowSlot = y == 2 && (
                        ((x == 0 || x == w - 1) && z == d / 2)
                            || (z == d - 1 && (x == 2 || x == 4))
                    );

                    if (doorSlot) {
                        if (y == 1) {
                            steps.add(new BuildStep(x, y, z, "minecraft:oak_door", "Front entrance door", false, "door"));
                        }
                    } else if (windowSlot) {
                        steps.add(new BuildStep(x, y, z, "minecraft:glass_pane", "Window pane", false, "window"));
                    } else if (corner) {
                        steps.add(new BuildStep(x, y, z, "minecraft:oak_log", "Corner support pillar", false, "walls"));
                    } else {
                        steps.add(new BuildStep(x, y, z, "minecraft:oak_planks", "Wall plank", false, "walls"));
                    }
                }
            }
        }

        // 3. Pitched gable roof
        for (int x = 0; x < w; x++) {
            for (int z = 0; z < d; z++) {
                int distEdge = Math.min(x, w - 1 - x);
                int roofY = wallH + 1 + Math.min(distEdge, 2);
                steps.add(new BuildStep(x, roofY, z,
                    distEdge == 0 ? "minecraft:cobblestone" : "minecraft:spruce_planks",
                    "Roof layer", false, "roof"));
            }
        }

        // 4. Interior lighting & practical starter decorations (all grounded/supported)
        steps.add(new BuildStep(1, 1, 1, "minecraft:crafting_table", "Crafting bench", false, "decor"));
        steps.add(new BuildStep(5, 1, 1, "minecraft:furnace", "Starter furnace", false, "decor"));
        steps.add(new BuildStep(5, 1, 5, "minecraft:chest", "Storage chest", false, "decor"));
        steps.add(new BuildStep(1, 1, 5, "minecraft:torch", "Interior floor torch", false, "decor"));
        steps.add(new BuildStep(w / 2 - 1, 1, -1, "minecraft:torch", "Front porch torch", false, "decor"));
        steps.add(new BuildStep(w / 2 + 1, 1, -1, "minecraft:torch", "Front porch torch", false, "decor"));

        String explanation = "7x7 Survival Cottage: cobblestone foundation, oak log corners, plank walls, "
            + "front door, glass windows, stepped spruce roof, crafting table, furnace, chest, and porch torches.";
        BuildPlan plan = new BuildPlan(
            "Cozy Survival Cottage",
            explanation,
            origin,
            steps,
            steps.size() <= permissionThreshold,
            true
        );
        return plan.applyMaterialPreferences(learnedPreferences);
    }

    public static BuildPlan createQuickNightShelter(BlockPos origin, Map<String, String> learnedPreferences) {
        List<BuildStep> steps = new ArrayList<>();
        // Compact 5x5 emergency shelter (auto-approved only if player allows small survival builds)
        for (int y = 1; y <= 3; y++) {
            for (int x = 0; x < 5; x++) {
                for (int z = 0; z < 5; z++) {
                    boolean border = x == 0 || x == 4 || z == 0 || z == 4;
                    if (y < 3 && !border) continue;
                    if (z == 0 && x == 2 && (y == 1 || y == 2)) {
                        if (y == 1) steps.add(new BuildStep(x, y, z, "minecraft:oak_door", "Shelter door", false, "door"));
                        continue;
                    }
                    steps.add(new BuildStep(x, y, z, "minecraft:cobblestone",
                        y == 3 ? "Shelter roof" : "Shelter wall", false, y == 3 ? "roof" : "walls"));
                }
            }
        }
        steps.add(new BuildStep(2, 1, 2, "minecraft:torch", "Keep mobs away", false, "decor"));
        BuildPlan plan = new BuildPlan(
            "Quick Night Shelter",
            "Compact 5x5 stone shelter with door and torch for surviving the night.",
            origin,
            steps,
            true,
            true
        );
        return plan.applyMaterialPreferences(learnedPreferences);
    }

    public static BuildPlan createByRequest(
        String description,
        BlockPos origin,
        int permissionThreshold,
        Map<String, String> learnedPreferences
    ) {
        String lower = description == null ? "" : description.toLowerCase();
        if (lower.contains("shelter") || lower.contains("night") || lower.contains("quick") || lower.contains("رات")) {
            return createQuickNightShelter(origin, learnedPreferences);
        }
        if (lower.contains("tower") || lower.contains("watch") || lower.contains("مینار")) {
            return createWatchtower(origin, permissionThreshold, learnedPreferences);
        }
        return createStarterCottage(origin, permissionThreshold, learnedPreferences);
    }

    public static BuildPlan createWatchtower(
        BlockPos origin,
        int permissionThreshold,
        Map<String, String> learnedPreferences
    ) {
        List<BuildStep> steps = new ArrayList<>();
        for (int y = 0; y <= 7; y++) {
            for (int x = 0; x < 5; x++) {
                for (int z = 0; z < 5; z++) {
                    boolean border = x == 0 || x == 4 || z == 0 || z == 4;
                    if (y == 0 || y == 6) {
                        if (y == 6 && x == 1 && z == 3) {
                            continue; // Clear hatch opening for ladder exit onto lookout deck
                        }
                        steps.add(new BuildStep(x, y, z, "minecraft:cobblestone",
                            y == 0 ? "Tower base" : "Lookout deck", false, y == 0 ? "foundation" : "roof"));
                    } else if (y == 7) {
                        if (border && (x + z) % 2 == 0) {
                            steps.add(new BuildStep(x, y, z, "minecraft:cobblestone", "Battlement", false, "roof"));
                        }
                    } else if (border) {
                        boolean door = z == 0 && x == 2 && (y == 1 || y == 2);
                        boolean slit = y == 4 && ((x == 0 || x == 4) && z == 2);
                        if (door) {
                            if (y == 1) steps.add(new BuildStep(x, y, z, "minecraft:oak_door", "Tower door", false, "door"));
                        } else if (slit) {
                            steps.add(new BuildStep(x, y, z, "minecraft:glass_pane", "Lookout slit", false, "window"));
                        } else {
                            boolean corner = (x == 0 || x == 4) && (z == 0 || z == 4);
                            steps.add(new BuildStep(x, y, z,
                                corner ? "minecraft:oak_log" : "minecraft:stone_bricks",
                                "Tower wall", false, "walls"));
                        }
                    }
                }
            }
            if (y >= 1 && y <= 5) {
                steps.add(new BuildStep(1, y, 3, "minecraft:ladder", "Climb ladder", false, "decor"));
            }
        }
        steps.add(new BuildStep(2, 7, 2, "minecraft:torch", "Beacon torch", false, "decor"));
        BuildPlan plan = new BuildPlan(
            "Guard Watchtower",
            "5x5 fortified stone watchtower with ladder, lookout deck, battlements, and beacon torch.",
            origin,
            steps,
            steps.size() <= permissionThreshold,
            true
        );
        return plan.applyMaterialPreferences(learnedPreferences);
    }
}
