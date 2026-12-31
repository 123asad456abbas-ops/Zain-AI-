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
        if (lower.contains("bridge") || lower.contains("pul")) {
            return createSurvivalBridge(origin, permissionThreshold, learnedPreferences);
        }
        if (lower.contains("portal") || lower.contains("nether")) {
            return createNetherPortalFrame(origin, permissionThreshold, learnedPreferences);
        }
        if (lower.contains("castle") || lower.contains("keep") || lower.contains("qila")) {
            return createCastleKeep(origin, permissionThreshold, learnedPreferences);
        }
        if (lower.contains("wall") || lower.contains("fort") || lower.contains("deewar")) {
            return createKingdomWall(origin, permissionThreshold, learnedPreferences);
        }
        if (lower.contains("dock") || lower.contains("harbour") || lower.contains("harbor") || lower.contains("port")) {
            return createHarbourDock(origin, permissionThreshold, learnedPreferences);
        }
        if (lower.contains("farm") || lower.contains("garden") || lower.contains("khet")) {
            return createStarterWaterFarm(origin, permissionThreshold, learnedPreferences);
        }
        if (lower.contains("storage") || lower.contains("warehouse") || lower.contains("chest room") || lower.contains("godam")) {
            return createStorageRoom(origin, permissionThreshold, learnedPreferences);
        }
        if (lower.contains("barn") || lower.contains("enclosure") || lower.contains("pen") || lower.contains("animal")) {
            return createAnimalBarn(origin, permissionThreshold, learnedPreferences);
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

    public static BuildPlan createSurvivalBridge(BlockPos origin, int permissionThreshold, Map<String, String> learnedPreferences) {
        List<BuildStep> steps = new ArrayList<>();
        for (int z = 0; z < 12; z++) {
            for (int x = 0; x <= 2; x++) {
                steps.add(new BuildStep(x, 0, z, "minecraft:cobblestone", "Bridge deck", false, "foundation"));
            }
            steps.add(new BuildStep(0, 1, z, "minecraft:oak_fence", "Left guardrail", false, "walls"));
            steps.add(new BuildStep(2, 1, z, "minecraft:oak_fence", "Right guardrail", false, "walls"));
            if (z % 4 == 0) {
                steps.add(new BuildStep(0, 2, z, "minecraft:torch", "Bridge lamp", false, "lighting"));
                steps.add(new BuildStep(2, 2, z, "minecraft:torch", "Bridge lamp", false, "lighting"));
            }
        }
        BuildPlan plan = new BuildPlan(
            "Survival Stone Bridge",
            "3x12 cobblestone bridge with oak fence railings and spacing torches (uses real backpack blocks).",
            origin,
            steps,
            steps.size() <= permissionThreshold,
            true
        );
        return plan.applyMaterialPreferences(learnedPreferences);
    }

    public static BuildPlan createNetherPortalFrame(BlockPos origin, int permissionThreshold, Map<String, String> learnedPreferences) {
        List<BuildStep> steps = new ArrayList<>();
        // Standard 4x5 obsidian portal frame (10 obsidian minimum corners left cobblestone)
        steps.add(new BuildStep(1, 0, 0, "minecraft:obsidian", "Portal bottom", false, "foundation"));
        steps.add(new BuildStep(2, 0, 0, "minecraft:obsidian", "Portal bottom", false, "foundation"));
        for (int y = 1; y <= 3; y++) {
            steps.add(new BuildStep(0, y, 0, "minecraft:obsidian", "Portal left pillar", false, "structure"));
            steps.add(new BuildStep(3, y, 0, "minecraft:obsidian", "Portal right pillar", false, "structure"));
        }
        steps.add(new BuildStep(1, 4, 0, "minecraft:obsidian", "Portal top", false, "roof"));
        steps.add(new BuildStep(2, 4, 0, "minecraft:obsidian", "Portal top", false, "roof"));
        // Corner framing stone for clean look
        steps.add(new BuildStep(0, 0, 0, "minecraft:stone_bricks", "Portal corner", false, "foundation"));
        steps.add(new BuildStep(3, 0, 0, "minecraft:stone_bricks", "Portal corner", false, "foundation"));
        steps.add(new BuildStep(0, 4, 0, "minecraft:stone_bricks", "Portal corner", false, "roof"));
        steps.add(new BuildStep(3, 4, 0, "minecraft:stone_bricks", "Portal corner", false, "roof"));
        BuildPlan plan = new BuildPlan(
            "Nether Portal Frame",
            "10-obsidian survival Nether portal frame (light manually with flint & steel once approved).",
            origin,
            steps,
            false, // Always request approval before placing rare obsidian
            true
        );
        return plan.applyMaterialPreferences(learnedPreferences);
    }

    public static BuildPlan createKingdomWall(BlockPos origin, int permissionThreshold, Map<String, String> learnedPreferences) {
        List<BuildStep> steps = new ArrayList<>();
        for (int x = 0; x <= 14; x++) {
            for (int y = 0; y <= 4; y++) {
                String mat = (y == 0) ? "minecraft:cobblestone" : "minecraft:stone_bricks";
                steps.add(new BuildStep(x, y, 0, mat, "Kingdom wall", false, y == 0 ? "foundation" : "walls"));
            }
            if (x % 2 == 0) {
                steps.add(new BuildStep(x, 5, 0, "minecraft:stone_bricks", "Battlement", false, "roof"));
            }
            steps.add(new BuildStep(x, 4, 1, "minecraft:stone_bricks", "Wall walkway", false, "roof"));
            if (x % 5 == 0) {
                steps.add(new BuildStep(x, 6, 0, "minecraft:torch", "Wall torch", false, "lighting"));
            }
        }
        BuildPlan plan = new BuildPlan(
            "Kingdom Curtain Wall",
            "15-block stone brick kingdom wall segment with walkway, battlements, and torches.",
            origin,
            steps,
            false,
            true
        );
        return plan.applyMaterialPreferences(learnedPreferences);
    }

    public static BuildPlan createCastleKeep(BlockPos origin, int permissionThreshold, Map<String, String> learnedPreferences) {
        List<BuildStep> steps = new ArrayList<>();
        for (int y = 0; y <= 8; y++) {
            for (int x = 0; x <= 10; x++) {
                for (int z = 0; z <= 10; z++) {
                    boolean border = x == 0 || x == 10 || z == 0 || z == 10;
                    boolean corner = (x <= 1 || x >= 9) && (z <= 1 || z >= 9);
                    if (y == 0) {
                        steps.add(new BuildStep(x, y, z, border ? "minecraft:stone_bricks" : "minecraft:cobblestone", "Castle foundation", false, "foundation"));
                    } else if (y == 7 && (border || x == 5 || z == 5)) {
                        steps.add(new BuildStep(x, y, z, "minecraft:stone_bricks", "Upper parapet", false, "roof"));
                    } else if (y == 8) {
                        if (border && ((x + z) % 2 == 0 || corner)) {
                            steps.add(new BuildStep(x, y, z, "minecraft:stone_bricks", "Castle battlement", false, "roof"));
                        }
                    } else if (border) {
                        boolean gate = z == 10 && x >= 4 && x <= 6 && y <= 3;
                        boolean window = (y == 4 || y == 5) && ((x == 3 || x == 7) && (z == 0 || z == 10) || (z == 3 || z == 7) && (x == 0 || x == 10));
                        if (gate) {
                            continue;
                        } else if (window) {
                            steps.add(new BuildStep(x, y, z, "minecraft:iron_bars", "Arrow slit", false, "window"));
                        } else {
                            steps.add(new BuildStep(x, y, z, corner ? "minecraft:cobblestone" : "minecraft:stone_bricks", "Keep wall", false, "walls"));
                        }
                    }
                }
            }
        }
        steps.add(new BuildStep(2, 9, 2, "minecraft:torch", "Corner beacon", false, "lighting"));
        steps.add(new BuildStep(8, 9, 2, "minecraft:torch", "Corner beacon", false, "lighting"));
        steps.add(new BuildStep(2, 9, 8, "minecraft:torch", "Corner beacon", false, "lighting"));
        steps.add(new BuildStep(8, 9, 8, "minecraft:torch", "Corner beacon", false, "lighting"));
        BuildPlan plan = new BuildPlan(
            "Central Castle Keep",
            "11x11 fortified stone brick castle keep with gatehouse opening, arrow slits, battlements, and corner beacons.",
            origin,
            steps,
            false, // Large kingdom structure always requires explicit player approval
            true
        );
        return plan.applyMaterialPreferences(learnedPreferences);
    }

    public static BuildPlan createHarbourDock(BlockPos origin, int permissionThreshold, Map<String, String> learnedPreferences) {
        List<BuildStep> steps = new ArrayList<>();
        for (int z = 0; z < 10; z++) {
            for (int x = 0; x <= 3; x++) {
                steps.add(new BuildStep(x, 0, z, "minecraft:oak_planks", "Dock decking", false, "foundation"));
            }
            if (z % 4 == 0) {
                steps.add(new BuildStep(0, 1, z, "minecraft:oak_fence", "Mooring post", false, "walls"));
                steps.add(new BuildStep(3, 1, z, "minecraft:oak_fence", "Mooring post", false, "walls"));
                steps.add(new BuildStep(0, 2, z, "minecraft:torch", "Dock lamp", false, "lighting"));
                steps.add(new BuildStep(3, 2, z, "minecraft:torch", "Dock lamp", false, "lighting"));
            }
        }
        steps.add(new BuildStep(1, 1, 0, "minecraft:barrel[facing=up]", "Cargo barrel", false, "decor"));
        steps.add(new BuildStep(2, 1, 0, "minecraft:chest[facing=south]", "Dock storage", false, "decor"));
        BuildPlan plan = new BuildPlan(
            "Harbour Dock",
            "4x10 wooden harbour dock with mooring posts, torches, barrel, and dock storage chest.",
            origin,
            steps,
            steps.size() <= permissionThreshold,
            true
        );
        return plan.applyMaterialPreferences(learnedPreferences);
    }

    public static BuildPlan createStarterWaterFarm(BlockPos origin, int permissionThreshold, Map<String, String> learnedPreferences) {
        List<BuildStep> steps = new ArrayList<>();
        for (int x = 0; x <= 6; x++) {
            for (int z = 0; z <= 6; z++) {
                boolean border = x == 0 || x == 6 || z == 0 || z == 6;
                if (border) {
                    steps.add(new BuildStep(x, 1, z, "minecraft:oak_fence", "Farm fence", false, "walls"));
                } else if (x == 3 && z == 3) {
                    steps.add(new BuildStep(x, 0, z, "minecraft:water", "Center irrigation", false, "foundation"));
                } else {
                    steps.add(new BuildStep(x, 0, z, "minecraft:farmland[moisture=7]", "Farm plot", false, "foundation"));
                }
            }
        }
        steps.add(new BuildStep(0, 2, 0, "minecraft:torch", "Farm light", false, "lighting"));
        steps.add(new BuildStep(6, 2, 0, "minecraft:torch", "Farm light", false, "lighting"));
        steps.add(new BuildStep(0, 2, 6, "minecraft:torch", "Farm light", false, "lighting"));
        steps.add(new BuildStep(6, 2, 6, "minecraft:torch", "Farm light", false, "lighting"));
        BuildPlan plan = new BuildPlan(
            "Irrigated Crop Farm",
            "7x7 fenced irrigated farmland plot ready for wheat, carrots, or potatoes.",
            origin,
            steps,
            steps.size() <= permissionThreshold,
            true
        );
        return plan.applyMaterialPreferences(learnedPreferences);
    }

    /** 9x5x7 organized Wooden Storage Room with foundation, walls, roof, double chests, and lighting. */
    public static BuildPlan createStorageRoom(BlockPos origin, int permissionThreshold, Map<String, String> learnedPreferences) {
        List<BuildStep> steps = new ArrayList<>();
        int maxX = 8, maxZ = 6;
        // 1. Foundation & Floor
        for (int x = 0; x <= maxX; x++) {
            for (int z = 0; z <= maxZ; z++) {
                boolean border = x == 0 || x == maxX || z == 0 || z == maxZ;
                steps.add(new BuildStep(x, 0, z, border ? "minecraft:cobblestone" : "minecraft:oak_planks",
                    border ? "Foundation border" : "Storage floor", false, border ? "foundation" : "floor"));
            }
        }
        // 2. Walls (Y=1..3)
        for (int y = 1; y <= 3; y++) {
            for (int x = 0; x <= maxX; x++) {
                for (int z = 0; z <= maxZ; z++) {
                    boolean border = x == 0 || x == maxX || z == 0 || z == maxZ;
                    if (!border) continue;
                    boolean corner = (x == 0 || x == maxX) && (z == 0 || z == maxZ);
                    boolean doorSpot = z == 0 && x == 4 && (y == 1 || y == 2);
                    if (doorSpot) continue;
                    boolean winSpot = y == 2 && ((z == maxZ && (x == 2 || x == 6)) || ((x == 0 || x == maxX) && z == 3));
                    if (winSpot) {
                        steps.add(new BuildStep(x, y, z, "minecraft:glass", "Storage window", false, "window"));
                    } else {
                        steps.add(new BuildStep(x, y, z, corner ? "minecraft:oak_log" : "minecraft:oak_planks",
                            corner ? "Corner pillar" : "Storage wall", false, "walls"));
                    }
                }
            }
        }
        // 3. Doors
        steps.add(new BuildStep(4, 1, 0, "minecraft:oak_door[half=lower,facing=south]", "Storage door", false, "door"));
        steps.add(new BuildStep(4, 2, 0, "minecraft:oak_door[half=upper,facing=south]", "Storage door top", false, "door"));
        // 4. Flat Timber Roof (Y=4)
        for (int x = 0; x <= maxX; x++) {
            for (int z = 0; z <= maxZ; z++) {
                boolean edge = x == 0 || x == maxX || z == 0 || z == maxZ;
                steps.add(new BuildStep(x, 4, z, edge ? "minecraft:cobblestone" : "minecraft:spruce_planks",
                    "Storage roof", false, "roof"));
            }
        }
        // 5. Interior Chests (4 categories on each side wall) + Crafting Table + Torches
        for (int cx : new int[] { 2, 3, 5, 6 }) {
            steps.add(new BuildStep(cx, 1, 5, "minecraft:chest[facing=north]", "Category storage chest", false, "interior"));
        }
        steps.add(new BuildStep(1, 1, 3, "minecraft:crafting_table", "Prep workbench", false, "interior"));
        steps.add(new BuildStep(7, 1, 3, "minecraft:barrel[facing=west]", "Overflow barrel", false, "interior"));
        steps.add(new BuildStep(1, 3, 1, "minecraft:torch", "Interior light", false, "lighting"));
        steps.add(new BuildStep(7, 3, 1, "minecraft:torch", "Interior light", false, "lighting"));
        steps.add(new BuildStep(1, 3, 5, "minecraft:torch", "Interior light", false, "lighting"));
        steps.add(new BuildStep(7, 3, 5, "minecraft:torch", "Interior light", false, "lighting"));

        BuildPlan plan = new BuildPlan(
            "Wooden Storage Room",
            "9x5x7 organized storage room with cobblestone foundation, glass windows, chests, barrel, and crafting table.",
            origin, steps, steps.size() <= permissionThreshold, true
        );
        plan.setStructureType("storage");
        return plan.applyMaterialPreferences(learnedPreferences);
    }

    /** 9x4x9 fenced Animal Barn & Enclosure with shelter roof, gate, hay accents, and torches. */
    public static BuildPlan createAnimalBarn(BlockPos origin, int permissionThreshold, Map<String, String> learnedPreferences) {
        List<BuildStep> steps = new ArrayList<>();
        int max = 8;
        // 1. Foundation perimeter + Floor
        for (int x = 0; x <= max; x++) {
            for (int z = 0; z <= max; z++) {
                boolean border = x == 0 || x == max || z == 0 || z == max;
                if (border) {
                    steps.add(new BuildStep(x, 0, z, "minecraft:cobblestone", "Barn base", false, "foundation"));
                } else if (z >= 5) {
                    steps.add(new BuildStep(x, 0, z, "minecraft:oak_planks", "Covered stall floor", false, "floor"));
                }
            }
        }
        // 2. Fence enclosure (front) + Barn shelter walls (back)
        for (int x = 0; x <= max; x++) {
            for (int z = 0; z <= max; z++) {
                boolean border = x == 0 || x == max || z == 0 || z == max;
                if (!border) continue;
                boolean gate = z == 0 && x == 4;
                if (gate) {
                    steps.add(new BuildStep(x, 1, z, "minecraft:oak_fence_gate[facing=south]", "Barn gate", false, "door"));
                } else if (z < 5) {
                    steps.add(new BuildStep(x, 1, z, "minecraft:oak_fence", "Enclosure fence", false, "walls"));
                } else {
                    boolean corner = x == 0 || x == max;
                    steps.add(new BuildStep(x, 1, z, corner ? "minecraft:oak_log" : "minecraft:oak_planks", "Barn wall", false, "walls"));
                    steps.add(new BuildStep(x, 2, z, corner ? "minecraft:oak_log" : "minecraft:oak_planks", "Barn wall", false, "walls"));
                }
            }
        }
        // 3. Shelter Roof over back half (z=5..8)
        for (int x = 0; x <= max; x++) {
            for (int z = 5; z <= max; z++) {
                steps.add(new BuildStep(x, 3, z, "minecraft:spruce_planks", "Barn roof", false, "roof"));
            }
        }
        // 4. Interior hay & water trough + Lighting
        steps.add(new BuildStep(1, 1, 7, "minecraft:hay_block", "Animal feed hay", false, "interior"));
        steps.add(new BuildStep(7, 1, 7, "minecraft:hay_block", "Animal feed hay", false, "interior"));
        steps.add(new BuildStep(0, 2, 0, "minecraft:torch", "Gate light", false, "lighting"));
        steps.add(new BuildStep(8, 2, 0, "minecraft:torch", "Gate light", false, "lighting"));
        steps.add(new BuildStep(2, 2, 6, "minecraft:torch", "Barn light", false, "lighting"));
        steps.add(new BuildStep(6, 2, 6, "minecraft:torch", "Barn light", false, "lighting"));

        BuildPlan plan = new BuildPlan(
            "Animal Barn & Enclosure",
            "9x4x9 fenced animal pen with covered spruce-roof shelter, gate, hay blocks, and lighting.",
            origin, steps, steps.size() <= permissionThreshold, true
        );
        plan.setStructureType("barn");
        return plan.applyMaterialPreferences(learnedPreferences);
    }
}
