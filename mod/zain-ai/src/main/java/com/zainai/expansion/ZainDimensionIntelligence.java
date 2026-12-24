package com.zainai.expansion;

import com.zainai.brain.ZainBrainCore;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ai.ZainCampaignManager;
import com.zainai.entity.ai.ZainInventoryManager;
import com.zainai.entity.ai.ZainResourcePlanner;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

/**
 * Expansion 3.0 — Nether & End Dimension Intelligence.
 * Keeps strictly separate per-dimension memory & portal coordinates (NEVER confuses coords across dimensions),
 * and evaluates legitimate pre-entry readiness checklists for Nether & End expeditions.
 */
public final class ZainDimensionIntelligence {
    private ZainDimensionIntelligence() {}

    public static String buildDimensionStatus(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        String dimId = sl.dimension().location().toString();
        BlockPos portal = data.getPortalPos(dimId);
        BlockPos home = data.getHome(dimId);
        StringBuilder sb = new StringBuilder("=== DIMENSION INTELLIGENCE ===\n");
        sb.append("Active Dim: ").append(ZainBrainCore.shortDim(dimId)).append("\n");
        sb.append("Dim Home: ").append(home != null ? home.toShortString() : "not set").append("\n");
        sb.append("Saved Portal: ").append(portal != null ? portal.toShortString() : "none").append("\n");
        sb.append("OW Portal: ").append(formatOpt(data.getPortalPos(Level.OVERWORLD.location().toString())))
          .append(" | Nether Portal: ").append(formatOpt(data.getPortalPos(Level.NETHER.location().toString())))
          .append(" | End Portal: ").append(formatOpt(data.getPortalPos(Level.END.location().toString())));
        if (zain != null) {
            sb.append("\nNether Ready: ").append(checkNetherReadiness(zain).startsWith("READY") ? "YES" : "NO");
            sb.append(" | End Ready: ").append(checkEndReadiness(zain).startsWith("READY") ? "YES" : "NO");
        }
        return sb.toString();
    }

    public static String saveNearestPortal(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        BlockPos center = zain != null ? zain.blockPosition() : BlockPos.ZERO;
        String dimId = sl.dimension().location().toString();
        BlockPos found = null;
        int r = 10;
        for (int dx = -r; dx <= r && found == null; dx++) {
            for (int dy = -4; dy <= 6 && found == null; dy++) {
                for (int dz = -r; dz <= r && found == null; dz++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p)) continue;
                    var st = sl.getBlockState(p);
                    if (st.is(Blocks.NETHER_PORTAL) || st.is(Blocks.END_PORTAL) || st.is(Blocks.END_PORTAL_FRAME)) {
                        found = p.immutable();
                    }
                }
            }
        }
        BlockPos save = found != null ? found : center.immutable();
        data.setPortalPos(dimId, save);
        data.addWaypoint(new ZainBrainCore.NamedLocation("portal_" + ZainBrainCore.shortDim(dimId), "PORTAL", dimId, save, true, ZainCampaignManager.getWorldDay(sl)));
        return found != null
            ? "§aSaved observed portal in §f" + ZainBrainCore.shortDim(dimId) + " §aat " + save.toShortString()
            : "§eNo portal block seen within 10m; saved current marker in " + ZainBrainCore.shortDim(dimId) + " at " + save.toShortString();
    }

    public static String checkNetherReadiness(ZainEntity zain) {
        if (zain == null) return "NOT READY: Zain offline.";
        SimpleContainer inv = zain.getBackpack();
        List<String> miss = new ArrayList<>();
        if (ZainResourcePlanner.getArmorDefenseTotal(zain) < 12) miss.add("armor<12");
        if (ZainResourcePlanner.countAllFood(inv) < 12) miss.add("food<12");
        if (ZainResourcePlanner.countCobbleAndStone(inv) < 32) miss.add("blocks<32");
        if (ZainInventoryManager.findBestWeaponSlot(inv) < 0 && ZainInventoryManager.getMeleeWeaponScore(zain.getMainHandItem()) <= 0f) miss.add("weapon");
        if (ZainInventoryManager.countItem(inv, Items.FLINT_AND_STEEL) <= 0) miss.add("flint_and_steel");
        return miss.isEmpty()
            ? "READY for Nether (armor/food/blocks/weapon/flint&steel OK — remember portal return coords!)."
            : "NOT READY for Nether — missing: " + String.join(", ", miss);
    }

    public static String checkEndReadiness(ZainEntity zain) {
        if (zain == null) return "NOT READY: Zain offline.";
        SimpleContainer inv = zain.getBackpack();
        List<String> miss = new ArrayList<>();
        if (ZainResourcePlanner.getArmorDefenseTotal(zain) < 15) miss.add("armor<15");
        if (ZainResourcePlanner.countAllFood(inv) < 16) miss.add("food<16");
        if (ZainResourcePlanner.countCobbleAndStone(inv) < 48) miss.add("blocks<48");
        if (!ZainInventoryManager.hasUsableBow(zain)) miss.add("bow");
        if (ZainInventoryManager.countItem(inv, Items.ARROW) < 24) miss.add("arrows<24");
        if (ZainInventoryManager.countItem(inv, Items.WATER_BUCKET) <= 0) miss.add("water_bucket");
        return miss.isEmpty()
            ? "READY for End (gear, ranged, food, blocks, water bucket OK — approval required before Dragon fight!)."
            : "NOT READY for End — missing: " + String.join(", ", miss);
    }

    private static String formatOpt(BlockPos p) {
        return p != null ? p.toShortString() : "none";
    }
}
