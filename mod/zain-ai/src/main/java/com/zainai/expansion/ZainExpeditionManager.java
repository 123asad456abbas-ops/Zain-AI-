package com.zainai.expansion;

import com.zainai.brain.ZainBrainCore;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import com.zainai.entity.ai.ZainCampaignManager;
import com.zainai.entity.ai.ZainInventoryManager;
import com.zainai.entity.ai.ZainResourcePlanner;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Expansion 3.0 — Expedition Intelligence.
 * Evaluates full readiness checklist before leaving, tracks active expedition state,
 * supports pause/resume/cancel/return, logs discoveries to Brain 2.0 Adventure Journal,
 * and never claims supplies or discoveries that don't actually exist.
 */
public final class ZainExpeditionManager {
    public enum ExpeditionType {
        CAVE("cave", "Cave Exploration", "medium", 8, 8, 8, 16),
        MINING("mining", "Mining Expedition", "medium", 8, 8, 12, 24),
        VILLAGE("village", "Village Discovery", "easy", 6, 4, 4, 8),
        WOODLAND("woodland", "Woodland Exploration", "hard", 14, 14, 12, 24),
        OCEAN("ocean", "Ocean Exploration", "medium", 10, 8, 8, 16),
        STRONGHOLD("stronghold", "Stronghold Search", "hard", 16, 16, 16, 32),
        NETHER("nether", "Nether Expedition", "very_hard", 16, 16, 12, 48),
        END("end", "End Expedition", "very_hard", 18, 18, 12, 48),
        STRUCTURE("structure", "Structure Discovery", "medium", 10, 10, 8, 16),
        TREASURE("treasure", "Treasure Hunting", "medium", 8, 8, 8, 16),
        RESOURCE("resource", "Resource Collection", "easy", 6, 4, 6, 12),
        OWNER("owner", "Owner-Assisted Adventure", "variable", 6, 4, 6, 12);

        public final String id;
        public final String label;
        public final String difficulty;
        public final int minArmor;
        public final int minFood;
        public final int minTorches;
        public final int minBlocks;

        ExpeditionType(String id, String label, String difficulty, int minArmor, int minFood, int minTorches, int minBlocks) {
            this.id = id;
            this.label = label;
            this.difficulty = difficulty;
            this.minArmor = minArmor;
            this.minFood = minFood;
            this.minTorches = minTorches;
            this.minBlocks = minBlocks;
        }

        public static ExpeditionType fromString(String raw) {
            if (raw == null || raw.isBlank()) return CAVE;
            String n = raw.trim().toLowerCase(Locale.ROOT);
            for (ExpeditionType t : values()) {
                if (t.id.equals(n) || t.name().equalsIgnoreCase(n)) return t;
            }
            if (n.contains("mine")) return MINING;
            if (n.contains("vill")) return VILLAGE;
            if (n.contains("wood") || n.contains("mans")) return WOODLAND;
            if (n.contains("ocean") || n.contains("sea")) return OCEAN;
            if (n.contains("strong")) return STRONGHOLD;
            if (n.contains("nether")) return NETHER;
            if (n.contains("end")) return END;
            if (n.contains("treas")) return TREASURE;
            if (n.contains("struct")) return STRUCTURE;
            if (n.contains("res")) return RESOURCE;
            if (n.contains("owner") || n.contains("team")) return OWNER;
            return CAVE;
        }
    }

    public enum ExpeditionStatus {
        NONE,
        PLANNED,
        ACTIVE,
        PAUSED,
        RETURNING,
        COMPLETED,
        CANCELLED
    }

    public record ReadinessReport(boolean ready, List<String> missing, String summary) {}

    public static final class ExpeditionState {
        public ExpeditionType type = ExpeditionType.CAVE;
        public ExpeditionStatus status = ExpeditionStatus.NONE;
        public String dimensionId = "minecraft:overworld";
        public BlockPos originPos = null;
        public BlockPos targetPos = null;
        public int startItemCount = 0;
        public int collectedEstimate = 0;
        public long startDay = 1L;
        public String lastNote = "";

        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putString("Type", type.id);
            t.putString("Status", status.name());
            t.putString("Dim", dimensionId == null ? "minecraft:overworld" : dimensionId);
            if (originPos != null) t.putLong("Origin", originPos.asLong());
            if (targetPos != null) t.putLong("Target", targetPos.asLong());
            t.putInt("StartItems", startItemCount);
            t.putInt("Collected", collectedEstimate);
            t.putLong("StartDay", startDay);
            t.putString("Note", lastNote == null ? "" : lastNote);
            return t;
        }

        public static ExpeditionState fromTag(CompoundTag t) {
            ExpeditionState s = new ExpeditionState();
            if (t == null) return s;
            s.type = ExpeditionType.fromString(t.getString("Type"));
            try { s.status = ExpeditionStatus.valueOf(t.getString("Status")); } catch (IllegalArgumentException ignored) {}
            s.dimensionId = t.contains("Dim") ? t.getString("Dim") : "minecraft:overworld";
            if (t.contains("Origin")) s.originPos = BlockPos.of(t.getLong("Origin"));
            if (t.contains("Target")) s.targetPos = BlockPos.of(t.getLong("Target"));
            s.startItemCount = Math.max(0, t.getInt("StartItems"));
            s.collectedEstimate = Math.max(0, t.getInt("Collected"));
            s.startDay = Math.max(1L, t.getLong("StartDay"));
            s.lastNote = t.getString("Note");
            return s;
        }
    }

    private ZainExpeditionManager() {}

    public static ReadinessReport evaluateReadiness(ZainEntity zain, ServerLevel sl, ExpeditionType type) {
        List<String> missing = new ArrayList<>();
        if (zain == null) {
            missing.add("Zain is not summoned");
            return new ReadinessReport(false, missing, "Expedition blocked: Zain is offline.");
        }
        SimpleContainer inv = zain.getBackpack();
        int food = ZainResourcePlanner.countAllFood(inv);
        int armor = ZainResourcePlanner.getArmorDefenseTotal(zain);
        int torches = ZainResourcePlanner.countTorches(inv);
        int blocks = ZainResourcePlanner.countCobbleAndStone(inv) + ZainResourcePlanner.countAllWoodValue(inv);
        int freeSlots = Math.max(0, inv.getContainerSize() - ZainInventoryManager.countFilledSlots(inv));
        boolean hasWeapon = ZainInventoryManager.findBestWeaponSlot(inv) >= 0
            || ZainInventoryManager.getMeleeWeaponScore(zain.getMainHandItem()) > 0f;
        boolean hasShield = zain.getOffhandItem().is(Items.SHIELD) || ZainInventoryManager.findShieldSlot(inv) >= 0;

        if (zain.getHealth() < zain.getMaxHealth() * 0.65f) missing.add("HP low (" + Math.round(zain.getHealth()) + ")");
        if (food < type.minFood) missing.add("food " + food + "/" + type.minFood);
        if (armor < type.minArmor) missing.add("armor " + armor + "/" + type.minArmor);
        if (torches < type.minTorches) missing.add("torches " + torches + "/" + type.minTorches);
        if (blocks < type.minBlocks) missing.add("blocks " + blocks + "/" + type.minBlocks);
        if (!hasWeapon) missing.add("melee weapon");
        if (!hasShield && (type == ExpeditionType.NETHER || type == ExpeditionType.END || type == ExpeditionType.WOODLAND || type == ExpeditionType.STRONGHOLD)) {
            missing.add("shield");
        }
        if (freeSlots < 4) missing.add("free bag slots " + freeSlots + "/4");

        boolean ready = missing.isEmpty();
        String weather = sl.isRaining() ? "rain" : "clear";
        String time = sl.isDay() ? "day" : "night";
        String summary = ready
            ? "READY for " + type.label + " [" + type.difficulty + "] (" + time + "/" + weather + ", bag free=" + freeSlots + ")"
            : "NOT fully ready for " + type.label + " — missing: " + String.join(", ", missing);
        return new ReadinessReport(ready, missing, summary);
    }

    public static String planExpedition(ZainEntity zain, ServerLevel sl, ZainSavedData data, String rawType) {
        ExpeditionType type = ExpeditionType.fromString(rawType);
        ReadinessReport rr = evaluateReadiness(zain, sl, type);
        ExpeditionState st = data.getExpeditionState();
        st.type = type;
        st.status = ExpeditionStatus.PLANNED;
        st.dimensionId = sl.dimension().location().toString();
        st.originPos = zain != null ? zain.blockPosition().immutable() : null;
        st.startDay = ZainCampaignManager.getWorldDay(sl);
        st.lastNote = rr.summary();
        data.setDirty();
        return rr.summary();
    }

    public static String startExpedition(ZainEntity zain, ServerLevel sl, ZainSavedData data, String rawType) {
        if (zain == null) return "Cannot start expedition: Zain is not summoned.";
        ExpeditionState st = data.getExpeditionState();
        ExpeditionType type = (rawType == null || rawType.isBlank()) ? st.type : ExpeditionType.fromString(rawType);
        ReadinessReport rr = evaluateReadiness(zain, sl, type);
        st.type = type;
        st.dimensionId = sl.dimension().location().toString();
        st.originPos = zain.blockPosition().immutable();
        st.startItemCount = ZainInventoryManager.countAllItems(zain.getBackpack());
        st.collectedEstimate = 0;
        st.startDay = ZainCampaignManager.getWorldDay(sl);

        if (!rr.ready() && (type == ExpeditionType.NETHER || type == ExpeditionType.END)) {
            st.status = ExpeditionStatus.PLANNED;
            st.lastNote = "Held back: " + rr.summary();
            data.setDirty();
            return "§eSafety hold — " + rr.summary();
        }

        st.status = ExpeditionStatus.ACTIVE;
        st.lastNote = rr.ready() ? "Started prepared" : "Started cautiously (missing: " + String.join(", ", rr.missing()) + ")";
        data.setAutonomyPaused(false);
        data.setDirty();

        ZainBrainCore.createOrReuseTask(
            data, "Expedition: " + type.label, 68, "food, torches, armor, blocks", "EXPLORATION",
            st.dimensionId, st.originPos, 4, type.difficulty, "explore", type.id, false, st.startDay);
        data.addJournalEntry(new ZainBrainCore.JournalEntry(
            ZainBrainCore.JournalType.DISCOVERY, "Started " + type.label + " (" + st.lastNote + ")",
            st.dimensionId, st.originPos, st.startDay));

        zain.setAutonomousTaskActive(true);
        zain.setZainState(type == ExpeditionType.MINING ? ZainState.MINE : ZainState.EXPLORE);
        zain.setCurrentTask("Expedition: " + type.label);
        zain.setMood(ZainMood.CURIOUS);
        return "§aStarted §f" + type.label + " §7— " + st.lastNote;
    }

    public static String pauseExpedition(ZainEntity zain, ZainSavedData data) {
        ExpeditionState st = data.getExpeditionState();
        if (st.status != ExpeditionStatus.ACTIVE && st.status != ExpeditionStatus.RETURNING) {
            return "No active expedition to pause.";
        }
        st.status = ExpeditionStatus.PAUSED;
        if (zain != null) {
            st.collectedEstimate = Math.max(0, ZainInventoryManager.countAllItems(zain.getBackpack()) - st.startItemCount);
            zain.setAutonomousTaskActive(false);
            zain.setZainState(ZainState.FOLLOW);
            zain.setCurrentTask("Expedition paused");
        }
        ZainBrainCore.pauseActiveTask(data, "Expedition paused");
        data.setDirty();
        return "§ePaused expedition: " + st.type.label;
    }

    public static String resumeExpedition(ZainEntity zain, ZainSavedData data) {
        ExpeditionState st = data.getExpeditionState();
        if (st.status != ExpeditionStatus.PAUSED) return "No paused expedition to resume.";
        st.status = ExpeditionStatus.ACTIVE;
        if (zain != null) {
            zain.setAutonomousTaskActive(true);
            zain.setZainState(st.type == ExpeditionType.MINING ? ZainState.MINE : ZainState.EXPLORE);
            zain.setCurrentTask("Expedition: " + st.type.label);
        }
        data.setDirty();
        return "§aResumed expedition: " + st.type.label;
    }

    public static String cancelOrReturn(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        ExpeditionState st = data.getExpeditionState();
        if (st.status == ExpeditionStatus.NONE || st.status == ExpeditionStatus.COMPLETED) {
            return "No expedition currently running.";
        }
        int gained = zain != null ? Math.max(0, ZainInventoryManager.countAllItems(zain.getBackpack()) - st.startItemCount) : st.collectedEstimate;
        st.collectedEstimate = gained;
        st.status = ExpeditionStatus.CANCELLED;
        st.lastNote = "Ended/returned; net item delta: +" + gained;
        ZainBrainCore.pauseActiveTask(data, "Expedition ended/returned");
        data.setDirty();
        data.addJournalEntry(new ZainBrainCore.JournalEntry(
            ZainBrainCore.JournalType.DISCOVERY, "Ended " + st.type.label + " (items +" + gained + ")",
            sl.dimension().location().toString(), zain != null ? zain.blockPosition() : st.originPos,
            ZainCampaignManager.getWorldDay(sl)));
        if (zain != null) {
            BlockPos ret = data.getHome(sl.dimension().location().toString());
            if (ret == null) ret = st.originPos;
            zain.setAutonomousTaskActive(false);
            if (ret != null) {
                zain.getNavigation().moveTo(ret.getX() + 0.5, ret.getY(), ret.getZ() + 0.5, 1.15D);
            }
            zain.setZainState(ZainState.FOLLOW);
            zain.setCurrentTask("Returning from expedition");
        }
        return "§eExpedition ended. Net items gained: +" + gained + ". Returning safely.";
    }

    public static String buildReport(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        ExpeditionState st = data.getExpeditionState();
        int delta = (zain != null && st.status == ExpeditionStatus.ACTIVE)
            ? Math.max(0, ZainInventoryManager.countAllItems(zain.getBackpack()) - st.startItemCount)
            : st.collectedEstimate;
        String origin = st.originPos != null ? st.originPos.toShortString() : "n/a";
        return String.format(
            "=== EXPEDITION === Type: %s | Status: %s | Origin: %s (%s) | StartDay: %d | NetItems: +%d | Note: %s",
            st.type.label, st.status.name(), origin, ZainBrainCore.shortDim(st.dimensionId),
            st.startDay, delta, st.lastNote.isEmpty() ? "none" : st.lastNote
        );
    }
}
