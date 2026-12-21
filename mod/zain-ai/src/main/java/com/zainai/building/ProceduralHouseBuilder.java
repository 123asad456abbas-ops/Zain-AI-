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
        java.util.LinkedHashMap<String, BuildStep> foundation = new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String, BuildStep> structure = new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String, BuildStep> roof = new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String, BuildStep> finishing = new java.util.LinkedHashMap<>();

        // Helper lambdas via local inner class for clean zero-duplicate layered assembly
        final class Placer {
            void put(java.util.LinkedHashMap<String, BuildStep> map, int x, int y, int z, String block, String note, String layer) {
                map.put(x + "," + y + "," + z, new BuildStep(x, y, z, block, note, false, layer));
            }
            void put(java.util.LinkedHashMap<String, BuildStep> map, int x, int y, int z, String block, String note) {
                put(map, x, y, z, block, note, "structure");
            }
        }
        Placer p = new Placer();

        // Main cabin footprint: x=0..8 (9 wide), z=0..4 (5 deep), front faces +Z (south)
        // 1. Cobblestone & stone-brick foundation + oak planks floor
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 4; z++) {
                boolean border = x == 0 || x == 8 || z == 0 || z == 4;
                String mat = border
                    ? ((x + z) % 3 == 0 ? "minecraft:stone_bricks" : "minecraft:cobblestone")
                    : "minecraft:oak_planks";
                p.put(foundation, x, 0, z, mat, border ? "Foundation border" : "Cabin floor", "foundation");
            }
        }

        // Front raised porch deck (x=3..8, z=5..6) & 3-wide entrance steps (x=3..5, z=7)
        for (int x = 3; x <= 8; x++) {
            for (int z = 5; z <= 6; z++) {
                String mat = ((x + z) % 4 == 0) ? "minecraft:stone_bricks" : "minecraft:cobblestone";
                p.put(foundation, x, 0, z, mat, "Front porch deck", "foundation");
            }
        }
        for (int x = 3; x <= 5; x++) {
            p.put(foundation, x, 0, 7, "minecraft:cobblestone_stairs[facing=north,half=bottom]", "Porch steps", "foundation");
        }

        // Stepping stone & coarse dirt front path (x=3..5, z=8..10)
        for (int z = 8; z <= 10; z++) {
            int cx = (z % 2 == 0) ? 4 : 3;
            p.put(foundation, cx, 0, z, "minecraft:cobblestone", "Front path stone", "path");
            p.put(foundation, cx + 1, 0, z, "minecraft:coarse_dirt", "Front path dirt", "path");
        }

        // Side fenced wheat garden (x=-4..-1, z=0..4) with center water block (-2, 0, 2)
        for (int x = -3; x <= -1; x++) {
            for (int z = 1; z <= 3; z++) {
                if (x == -2 && z == 2) {
                    p.put(foundation, x, 0, z, "minecraft:water", "Garden irrigation water", "garden");
                } else {
                    p.put(foundation, x, 0, z, "minecraft:farmland[moisture=7]", "Garden soil", "garden");
                    p.put(finishing, x, 1, z, "minecraft:wheat[age=7]", "Garden wheat", "garden");
                }
            }
        }
        // Garden fence perimeter & cobblestone corner posts topped with lanterns
        for (int x = -4; x <= -1; x++) {
            p.put(structure, x, 1, 0, "minecraft:oak_fence", "Garden back fence", "garden");
            p.put(structure, x, 1, 4, "minecraft:oak_fence", "Garden front fence", "garden");
        }
        for (int z = 1; z <= 3; z++) {
            p.put(structure, -4, 1, z, "minecraft:oak_fence", "Garden side fence", "garden");
        }
        p.put(structure, -4, 1, 0, "minecraft:cobblestone_wall", "Garden corner post", "garden");
        p.put(structure, -4, 1, 4, "minecraft:cobblestone_wall", "Garden corner post", "garden");
        p.put(structure, -1, 1, 4, "minecraft:cobblestone_wall", "Garden corner post", "garden");
        p.put(finishing, -4, 2, 0, "minecraft:lantern[hanging=false]", "Garden post lantern", "lighting");
        p.put(finishing, -4, 2, 4, "minecraft:lantern[hanging=false]", "Garden post lantern", "lighting");
        p.put(finishing, -1, 2, 4, "minecraft:lantern[hanging=false]", "Garden post lantern", "lighting");

        // 2. Main walls (y=1..3): oak_log pillars at x=0,3,5,8, oak_planks walls, glass_pane windows, front oak_door
        for (int y = 1; y <= 3; y++) {
            for (int x = 0; x <= 8; x++) {
                for (int z = 0; z <= 4; z++) {
                    boolean border = x == 0 || x == 8 || z == 0 || z == 4;
                    if (!border) continue;
                    boolean pillar = ((x == 0 || x == 8) && (z == 0 || z == 4))
                        || ((z == 0 || z == 4) && (x == 3 || x == 5));
                    boolean frontDoor = z == 4 && x == 4 && (y == 1 || y == 2);
                    boolean window = y == 2 && (
                        ((z == 4 || z == 0) && (x == 1 || x == 2 || x == 6 || x == 7))
                            || ((x == 0 || x == 8) && z == 2)
                    );
                    if (frontDoor) {
                        if (y == 1) {
                            p.put(finishing, x, y, z, "minecraft:oak_door[facing=south,half=lower]", "Front oak door", "door");
                        }
                    } else if (window) {
                        p.put(structure, x, y, z, "minecraft:glass_pane", "Glass pane window", "window");
                    } else if (pillar) {
                        p.put(structure, x, y, z, "minecraft:oak_log", "Oak log pillar", "walls");
                    } else {
                        p.put(structure, x, y, z, "minecraft:oak_planks", "Cabin oak wall", "walls");
                    }
                }
            }
        }

        // Gable triangle wall fills at x=0 (west) and x=8 (east)
        for (int gx : new int[]{0, 8}) {
            for (int z = 1; z <= 3; z++) {
                p.put(roof, gx, 4, z, "minecraft:oak_planks", "Gable wall", "walls");
            }
            p.put(roof, gx, 5, 2, "minecraft:oak_planks", "Gable peak wall", "walls");
        }

        // 3. Porch fences, support posts, stacked barrels, and berry planter box
        p.put(structure, 3, 1, 6, "minecraft:oak_fence", "Porch corner post", "porch");
        p.put(structure, 3, 2, 6, "minecraft:oak_fence", "Porch awning support", "porch");
        p.put(structure, 6, 1, 6, "minecraft:oak_fence", "Porch awning post", "porch");
        p.put(structure, 6, 2, 6, "minecraft:oak_fence", "Porch awning support", "porch");
        p.put(structure, 7, 1, 6, "minecraft:oak_fence", "Porch railing", "porch");
        p.put(structure, 8, 1, 6, "minecraft:oak_fence", "Porch corner railing", "porch");
        p.put(structure, 8, 1, 5, "minecraft:oak_fence", "Porch side railing", "porch");
        // Stacked barrels on right side of porch
        p.put(structure, 7, 1, 5, "minecraft:barrel[facing=up]", "Porch storage barrel", "decor");
        p.put(structure, 8, 1, 5, "minecraft:barrel[facing=up]", "Porch storage barrel", "decor");
        p.put(structure, 8, 2, 5, "minecraft:barrel[facing=up]", "Stacked porch barrel", "decor");
        // Sweet berry planter box under front-left window
        p.put(structure, 1, 1, 5, "minecraft:dirt", "Planter box soil", "decor");
        p.put(structure, 2, 1, 5, "minecraft:dirt", "Planter box soil", "decor");
        p.put(finishing, 1, 2, 5, "minecraft:sweet_berry_bush[age=3]", "Sweet berry bush", "decor");
        p.put(finishing, 2, 2, 5, "minecraft:sweet_berry_bush[age=3]", "Sweet berry bush", "decor");
        p.put(finishing, 1, 1, 6, "minecraft:spruce_trapdoor[facing=south,open=true,half=bottom]", "Planter box trapdoor", "decor");
        p.put(finishing, 2, 1, 6, "minecraft:spruce_trapdoor[facing=south,open=true,half=bottom]", "Planter box trapdoor", "decor");
        p.put(finishing, 0, 1, 5, "minecraft:spruce_trapdoor[facing=west,open=true,half=bottom]", "Planter box side trapdoor", "decor");

        // 4. Pitched main roof (ridge along X at z=2, y=6) with cobblestone/stone-brick gable trim
        //    and alternating spruce/oak stair stripes matching the screenshot
        for (int x = -1; x <= 9; x++) {
            boolean trimEdge = (x == -1 || x == 9);
            // Alternate spruce and oak stripes across the main roof planks
            String woodStair = ((x == 1 || x == 2 || x == 6 || x == 7) ? "minecraft:spruce_stairs" : "minecraft:oak_stairs");
            String woodSlab = (x % 2 == 0) ? "minecraft:oak_slab[type=bottom]" : "minecraft:spruce_slab[type=bottom]";

            // North slope (climbing up toward +Z => facing=south)
            String northBase = trimEdge ? "minecraft:cobblestone_stairs" : woodStair;
            p.put(roof, x, 3, -1, northBase + "[facing=south,half=bottom]", "Roof north eave", "roof");
            p.put(roof, x, 4, 0, (trimEdge ? "minecraft:stone_brick_stairs" : woodStair) + "[facing=south,half=bottom]", "Roof north slope", "roof");
            p.put(roof, x, 5, 1, northBase + "[facing=south,half=bottom]", "Roof north upper", "roof");

            // Central ridge peak (z=2, y=6)
            p.put(roof, x, 6, 2, trimEdge ? "minecraft:stone_bricks" : woodSlab, "Roof ridge", "roof");

            // South slope (climbing up toward -Z => facing=north)
            String southBase = trimEdge ? "minecraft:cobblestone_stairs" : woodStair;
            p.put(roof, x, 5, 3, southBase + "[facing=north,half=bottom]", "Roof south upper", "roof");
            if (!(x == 4)) {
                p.put(roof, x, 4, 4, (trimEdge ? "minecraft:stone_brick_stairs" : woodStair) + "[facing=north,half=bottom]", "Roof south slope", "roof");
            }
            if (!(x >= 3 && x <= 5)) {
                p.put(roof, x, 3, 5, trimEdge ? "minecraft:cobblestone" : southBase + "[facing=north,half=bottom]", "Roof south eave", "roof");
            }
            if (trimEdge) {
                // Sturdy corner eave block so hanging corner lanterns survive neighbor updates
                p.put(roof, x, 3, -1, "minecraft:cobblestone", "Roof north eave corner", "roof");
            }
        }

        // Front porch dormer gable centered at x=4, extending to z=6
        for (int z = 4; z <= 6; z++) {
            boolean outer = (z == 6);
            String leftStair = outer ? "minecraft:cobblestone_stairs[facing=east,half=bottom]" : "minecraft:spruce_stairs[facing=east,half=bottom]";
            String rightStair = outer ? "minecraft:cobblestone_stairs[facing=west,half=bottom]" : "minecraft:spruce_stairs[facing=west,half=bottom]";
            if (z >= 5) {
                p.put(roof, 2, 3, z, leftStair, "Dormer roof left eave", "roof");
                p.put(roof, 6, 3, z, rightStair, "Dormer roof right eave", "roof");
            }
            p.put(roof, 3, 4, z, outer ? "minecraft:stone_brick_stairs[facing=east,half=bottom]" : leftStair, "Dormer roof left slope", "roof");
            p.put(roof, 4, 5, z, outer ? "minecraft:stone_bricks" : "minecraft:spruce_planks", "Dormer ridge peak", "roof");
            p.put(roof, 5, 4, z, outer ? "minecraft:stone_brick_stairs[facing=west,half=bottom]" : rightStair, "Dormer roof right slope", "roof");
        }
        p.put(roof, 4, 4, 4, "minecraft:oak_planks", "Dormer gable fill", "roof");

        // Unlit campfire pergola awning over the front porch door (x=3..5, z=5..6, y=3)
        for (int x = 3; x <= 5; x++) {
            for (int z = 5; z <= 6; z++) {
                p.put(finishing, x, 3, z, "minecraft:campfire[facing=north,lit=false]", "Porch awning pergola", "porch");
            }
        }

        // Cobblestone & stone-brick chimney on left side of roof (x=1, z=1..2)
        p.put(roof, 1, 5, 1, "minecraft:cobblestone", "Chimney base", "chimney");
        p.put(roof, 1, 6, 1, "minecraft:stone_bricks", "Chimney shaft", "chimney");
        p.put(roof, 1, 7, 1, "minecraft:cobblestone", "Chimney upper", "chimney");
        p.put(roof, 1, 8, 1, "minecraft:cobblestone", "Chimney top", "chimney");
        p.put(roof, 1, 6, 2, "minecraft:cobblestone", "Chimney flue", "chimney");
        p.put(roof, 1, 7, 2, "minecraft:stone_bricks", "Chimney top flue", "chimney");

        // 5. Hanging lanterns (placed AFTER roof so solid supports already exist)
        p.put(roof, 4, 6, 2, "minecraft:oak_planks", "Interior lantern ridge mount", "roof");
        p.put(finishing, 4, 4, 6, "minecraft:lantern[hanging=true]", "Dormer hanging lantern", "lighting");
        p.put(finishing, -1, 2, 5, "minecraft:lantern[hanging=true]", "Front-left eave lantern", "lighting");
        p.put(finishing, 9, 2, 5, "minecraft:lantern[hanging=true]", "Front-right eave lantern", "lighting");
        p.put(finishing, -1, 2, -1, "minecraft:lantern[hanging=true]", "Back-left eave lantern", "lighting");
        p.put(finishing, 9, 2, -1, "minecraft:lantern[hanging=true]", "Back-right eave lantern", "lighting");
        p.put(finishing, 4, 5, 2, "minecraft:lantern[hanging=true]", "Interior ceiling lantern", "lighting");

        // 6. Full survival interior (x=1..7, z=1..3)
        p.put(finishing, 1, 1, 1, "minecraft:crafting_table", "Crafting bench", "decor");
        p.put(finishing, 2, 1, 1, "minecraft:red_bed[facing=east]", "Cozy starter bed", "decor");
        p.put(finishing, 6, 1, 1, "minecraft:furnace[facing=south]", "Starter furnace", "decor");
        p.put(finishing, 7, 1, 1, "minecraft:chest[facing=south]", "Storage chest", "decor");
        p.put(finishing, 7, 1, 2, "minecraft:barrel[facing=up]", "Interior barrel", "decor");
        p.put(finishing, 1, 1, 3, "minecraft:chest[facing=north]", "Supply chest", "decor");

        List<BuildStep> steps = new ArrayList<>(foundation.size() + structure.size() + roof.size() + finishing.size());
        steps.addAll(foundation.values());
        steps.addAll(structure.values());
        steps.addAll(roof.values());
        steps.addAll(finishing.values());

        String explanation = "Cozy Oak & Cobblestone Starter Cottage: 9x5 cabin with oak log pillars, pitched spruce/oak roof, "
            + "cobblestone gable trim, front dormer lantern, campfire pergola porch, stacked barrels, sweet berry planter, "
            + "chimney, fenced wheat garden, stone path, and full survival interior.";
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
