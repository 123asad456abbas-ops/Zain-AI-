package com.zainai.expansion;

import com.zainai.brain.ZainBrainCore;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ai.ZainCampaignManager;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.saveddata.maps.MapDecoration;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

import java.util.ArrayList;
import java.util.List;

/**
 * Expansion 3.0 — Legitimate Treasure Hunting Intelligence.
 * Reads ONLY decorations legitimately exposed by actual MapItemSavedData in Zain's backpack
 * (or observed structure records). NEVER reveals hidden worldgen coordinates.
 */
public final class ZainTreasureHunter {
    public record TreasureSite(String type, String dimensionId, BlockPos pos, boolean looted, long worldDay) {
        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putString("Type", type == null ? "treasure" : type);
            t.putString("Dim", dimensionId == null ? "minecraft:overworld" : dimensionId);
            if (pos != null) t.putLong("Pos", pos.asLong());
            t.putBoolean("Looted", looted);
            t.putLong("Day", worldDay);
            return t;
        }

        public static TreasureSite fromTag(CompoundTag t) {
            return new TreasureSite(
                t.getString("Type"),
                t.getString("Dim"),
                t.contains("Pos") ? BlockPos.of(t.getLong("Pos")) : BlockPos.ZERO,
                t.getBoolean("Looted"),
                Math.max(1L, t.getLong("Day"))
            );
        }

        public String toShortLine() {
            return type + " @ " + pos.toShortString() + " (" + ZainBrainCore.shortDim(dimensionId) + ") [" + (looted ? "LOOTED" : "OPEN") + "]";
        }
    }

    private ZainTreasureHunter() {}

    /**
     * Inspects any filled treasure/explorer maps inside Zain's backpack using vanilla MapItem.getSavedData().
     */
    public static String inspectMapsInBackpack(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        if (zain == null) return "Treasure: Zain not active.";
        SimpleContainer inv = zain.getBackpack();
        List<String> found = new ArrayList<>();
        String dimId = sl.dimension().location().toString();
        long day = ZainCampaignManager.getWorldDay(sl);

        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.is(Items.FILLED_MAP)) continue;
            MapItemSavedData md = MapItem.getSavedData(st, sl);
            if (md == null) continue;
            String mapDim = md.dimension.location().toString();
            for (MapDecoration dec : md.getDecorations()) {
                MapDecoration.Type dt = dec.getType();
                if (dt == MapDecoration.Type.RED_X || dt == MapDecoration.Type.MANSION || dt == MapDecoration.Type.MONUMENT) {
                    int scale = 1 << md.scale;
                    int wx = md.centerX + (dec.getX() * scale) / 2;
                    int wz = md.centerZ + (dec.getY() * scale) / 2;
                    BlockPos estPos = new BlockPos(wx, zain.blockPosition().getY(), wz);
                    String label = dt == MapDecoration.Type.RED_X ? "buried_treasure"
                        : dt == MapDecoration.Type.MANSION ? "woodland_mansion" : "ocean_monument";
                    boolean alreadyKnown = data.getTreasureSites().stream()
                        .anyMatch(s -> s.dimensionId().equals(mapDim) && s.pos().distSqr(estPos) <= 64.0);
                    data.recordTreasureSite(new TreasureSite(label, mapDim, estPos, false, day));
                    if (!alreadyKnown) {
                        data.addJournalEntry(new ZainBrainCore.JournalEntry(
                            ZainBrainCore.JournalType.DISCOVERY,
                            "Read map marker: " + label + " (~" + wx + ", " + wz + ")", mapDim, estPos, day));
                    }
                    found.add(label + " ~(" + wx + ", " + wz + ") [" + ZainBrainCore.shortDim(mapDim) + "]");
                }
            }
        }
        if (found.isEmpty()) {
            return "No buried-treasure or explorer map markers found in Zain's backpack (current dim: " + ZainBrainCore.shortDim(dimId) + ").";
        }
        return "§aRead legitimate map marker(s): §f" + String.join(", ", found);
    }

    public static String buildTreasureSummary(ZainSavedData data) {
        List<TreasureSite> sites = data.getTreasureSites();
        if (sites.isEmpty()) return "Treasure Memory: no discovered treasure sites yet. Place an explorer/treasure map in Zain's bag and run /zain treasure map.";
        StringBuilder sb = new StringBuilder("=== TREASURE MEMORY (" + sites.size() + ") ===\n");
        for (TreasureSite ts : sites) sb.append("- ").append(ts.toShortLine()).append("\n");
        return sb.toString().trim();
    }
}
