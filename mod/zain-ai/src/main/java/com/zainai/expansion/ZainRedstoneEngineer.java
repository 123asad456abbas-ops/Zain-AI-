package com.zainai.expansion;

import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ai.ZainInventoryManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Expansion 3.0 — Redstone Engineer.
 * Scans real vanilla redstone components, checks live signal strength honestly,
 * and computes block-level material plans for 7 simple approved contraptions
 * (never claims arbitrary circuits work without testing).
 */
public final class ZainRedstoneEngineer {
    private static final Map<String, String> PROJECT_PLANS = new LinkedHashMap<>();

    static {
        PROJECT_PLANS.put("crop_farm", "Auto Crop Farm: 1 observer, 1 piston, 1 redstone dust, 1 hopper, 1 chest, 8 building blocks");
        PROJECT_PLANS.put("item_sorter", "Basic Item Sorter: 3 hoppers, 1 comparator, 2 redstone dust, 1 repeater, 1 redstone torch, 2 chests");
        PROJECT_PLANS.put("storage_input", "Auto Storage Input: 4 hoppers, 2 chests, 1 barrel (connects drop chest to storage)");
        PROJECT_PLANS.put("piston_door", "Simple 1x2 Piston Door: 2 sticky pistons, 2 redstone dust, 1 redstone torch, 2 pressure plates");
        PROJECT_PLANS.put("auto_smelter", "Auto Smelter: 1 furnace, 3 hoppers, 2 chests (top input, side fuel, bottom output)");
        PROJECT_PLANS.put("lighting", "Auto Night Lighting: 1 daylight detector (inverted), 4 redstone dust, 2 redstone lamps");
        PROJECT_PLANS.put("mob_drop", "Safe Drop Collector: 4 hoppers, 2 chests, 8 slabs (no unsafe spawning chamber)");
    }

    private ZainRedstoneEngineer() {}

    public static String scanNearbyComponents(ZainEntity zain, ServerLevel sl) {
        if (zain == null) return "Redstone: Zain not active.";
        BlockPos center = zain.blockPosition();
        int r = 10;
        int total = 0;
        int powered = 0;
        Map<String, Integer> counts = new LinkedHashMap<>();

        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -3; dy <= 4; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p)) continue;
                    BlockState st = sl.getBlockState(p);
                    String name = classifyRedstoneBlock(st.getBlock());
                    if (name == null) continue;
                    total++;
                    counts.merge(name, 1, Integer::sum);
                    if (sl.hasChunkAt(p.north()) && sl.hasChunkAt(p.south())
                        && sl.hasChunkAt(p.east()) && sl.hasChunkAt(p.west())
                        && sl.getBestNeighborSignal(p) > 0) {
                        powered++;
                    }
                }
            }
        }
        if (total == 0) return "No vanilla redstone components detected within 10 blocks.";
        StringBuilder sb = new StringBuilder("=== REDSTONE SCAN (10m) === Total: " + total + " (powered neighbors: " + powered + ") | ");
        counts.forEach((k, v) -> sb.append(k).append("=").append(v).append(" "));
        return sb.toString().trim();
    }

    public static String listProjects() {
        return "Supported redstone plans: " + String.join(", ", PROJECT_PLANS.keySet())
            + " (use /zain redstone plan <name> to calculate real required materials).";
    }

    public static String planProject(ZainEntity zain, ServerLevel sl, ZainSavedData data, String projectKey) {
        String key = projectKey == null ? "" : projectKey.trim().toLowerCase(java.util.Locale.ROOT);
        String plan = PROJECT_PLANS.get(key);
        if (plan == null) return "Unknown project '" + key + "'. " + listProjects();

        String protectedWarn = "";
        if (zain != null && data.isPositionInProtectedArea(sl.dimension().location().toString(), zain.blockPosition()) != null) {
            protectedWarn = " [WARNING: standing in protected area — pick an approved build zone first!]";
        }
        if (zain == null) return plan + protectedWarn;

        SimpleContainer inv = zain.getBackpack();
        int dust = ZainInventoryManager.countItem(inv, Items.REDSTONE);
        int hoppers = ZainInventoryManager.countItem(inv, Items.HOPPER);
        int pistons = ZainInventoryManager.countItem(inv, Items.PISTON) + ZainInventoryManager.countItem(inv, Items.STICKY_PISTON);
        int chests = ZainInventoryManager.countItem(inv, Items.CHEST);
        return plan + " | Bag check: dust=" + dust + ", hoppers=" + hoppers + ", pistons=" + pistons + ", chests=" + chests
            + " (approve build zone before placing blocks)" + protectedWarn;
    }

    private static String classifyRedstoneBlock(Block b) {
        if (b == Blocks.REDSTONE_WIRE) return "dust";
        if (b == Blocks.REPEATER) return "repeater";
        if (b == Blocks.COMPARATOR) return "comparator";
        if (b == Blocks.LEVER) return "lever";
        if (b == Blocks.STONE_BUTTON || b == Blocks.OAK_BUTTON) return "button";
        if (b == Blocks.STONE_PRESSURE_PLATE || b == Blocks.OAK_PRESSURE_PLATE) return "plate";
        if (b == Blocks.PISTON) return "piston";
        if (b == Blocks.STICKY_PISTON) return "sticky_piston";
        if (b == Blocks.OBSERVER) return "observer";
        if (b == Blocks.HOPPER) return "hopper";
        if (b == Blocks.DROPPER) return "dropper";
        if (b == Blocks.DISPENSER) return "dispenser";
        if (b == Blocks.REDSTONE_LAMP) return "lamp";
        if (b == Blocks.REDSTONE_TORCH || b == Blocks.REDSTONE_WALL_TORCH) return "torch";
        if (b == Blocks.DAYLIGHT_DETECTOR) return "daylight";
        return null;
    }
}
