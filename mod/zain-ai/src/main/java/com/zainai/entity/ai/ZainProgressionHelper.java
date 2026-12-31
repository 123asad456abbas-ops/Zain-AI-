package com.zainai.entity.ai;

import com.zainai.building.BuildPlan;
import com.zainai.data.MemoryEntry;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEmote;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Progression safety helpers for:
 * - Permission prompts before major bosses, large structures, rare resources, or irreversible changes.
 * - Real verified boss kill tracking (only triggered from actual LivingDeathEvent).
 * - Protection of player-built / valuable blocks during autonomous bridging & navigation.
 * - Real death recovery reporting (zero duplication or silent erasing).
 * - Nether portal material verification (10 real obsidian + flint & steel).
 */
public final class ZainProgressionHelper {
    private ZainProgressionHelper() {}

    /**
     * Prevents Zain's autonomous pathing/bridging from overwriting or destroying player buildings,
     * storage containers, workstations, beds, portals, or valuable blocks.
     */
    public static boolean isProtectedPlayerBlock(BlockState state) {
        if (state == null || state.isAir()) return false;
        Block b = state.getBlock();
        return b == Blocks.CHEST
            || b == Blocks.TRAPPED_CHEST
            || b == Blocks.BARREL
            || b == Blocks.ENDER_CHEST
            || b == Blocks.CRAFTING_TABLE
            || b == Blocks.FURNACE
            || b == Blocks.BLAST_FURNACE
            || b == Blocks.SMOKER
            || b == Blocks.ENCHANTING_TABLE
            || b == Blocks.BREWING_STAND
            || b == Blocks.ANVIL
            || b == Blocks.CHIPPED_ANVIL
            || b == Blocks.DAMAGED_ANVIL
            || b == Blocks.BEACON
            || b == Blocks.NETHER_PORTAL
            || b == Blocks.END_PORTAL
            || b == Blocks.END_PORTAL_FRAME
            || b == Blocks.SPAWNER
            || b == Blocks.DIAMOND_BLOCK
            || b == Blocks.NETHERITE_BLOCK
            || b == Blocks.EMERALD_BLOCK
            || b == Blocks.GOLD_BLOCK
            || b == Blocks.OBSIDIAN
            || b == Blocks.CRYING_OBSIDIAN
            || state.hasBlockEntity();
    }

    public static boolean hasNetherPortalMaterials(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.OBSIDIAN) >= 10
            && ZainInventoryManager.countItem(inv, Items.FLINT_AND_STEEL) >= 1;
    }

    public static void requestPermission(
        ZainEntity zain,
        ZainSavedData data,
        String key,
        String description,
        String romanUrdu,
        String en,
        String ur
    ) {
        data.setPendingPermission(key, description);
        zain.setCurrentTask("Awaiting permission: " + description);
        zain.sendLocalizedToOwner(
            romanUrdu + " (Approve: /zain approve | Deny: /zain deny)",
            en + " (Approve: /zain approve | Deny: /zain deny)",
            ur + " (/zain approve | /zain deny)",
            ZainMood.CURIOUS
        );
        zain.syncSnapshotToOwner();
    }

    public static boolean approvePending(ZainEntity zain, ServerPlayer player, ZainSavedData data) {
        String key = data.getPendingPermissionKey();
        if (key == null || key.isEmpty()) {
            // Fall back to approving any unapproved BuildPlan
            BuildPlan plan = data.getActiveBuildPlan();
            if (plan != null && !plan.isApproved()) {
                plan.setApproved(true);
                data.setActiveBuildPlan(plan);
                zain.setZainState(ZainState.BUILD);
                zain.setMood(ZainMood.FOCUSED);
                zain.setCurrentTask("Building " + plan.getName());
                zain.syncSnapshotToOwner();
                return true;
            }
            return false;
        }
        String desc = data.getPendingPermissionDesc();
        data.clearPendingPermission();
        if (key.startsWith("build:")) {
            BuildPlan plan = data.getActiveBuildPlan();
            if (plan != null) {
                plan.setApproved(true);
                data.setActiveBuildPlan(plan);
                zain.setZainState(ZainState.BUILD);
                zain.setCurrentTask("Building " + plan.getName());
            }
        } else if (key.startsWith("boss:")) {
            String boss = key.substring("boss:".length());
            zain.setProtectMode(true);
            zain.setForcedCombatTargetByName(player, boss.contains("dragon") ? "ender_dragon" : boss);
            zain.setMood(ZainMood.FOCUSED);
            zain.setCurrentTask("Engaging boss: " + boss);
        } else if (key.startsWith("task:") && zain.level() instanceof ServerLevel sl) {
            String taskId = key.substring("task:".length()).trim();
            com.zainai.brain.ZainBrainCore.approveTask(zain, player, sl, data, taskId);
        } else {
            zain.setCurrentTask("Approved: " + desc);
        }
        zain.sendLocalizedToOwner(
            "Permission mil gayi! Start kar raha hoon: " + desc,
            "Approved! Starting: " + desc,
            "اجازت مل گئی! شروع کر رہا ہوں: " + desc,
            ZainMood.PROUD
        );
        zain.syncSnapshotToOwner();
        return true;
    }

    public static boolean denyPending(ZainEntity zain, ZainSavedData data) {
        String key = data.getPendingPermissionKey();
        if (key == null || key.isEmpty()) {
            BuildPlan plan = data.getActiveBuildPlan();
            if (plan != null && !plan.isApproved()) {
                data.setActiveBuildPlan(null);
                zain.setZainState(ZainState.FOLLOW);
                zain.setCurrentTask("Build cancelled");
                zain.syncSnapshotToOwner();
                return true;
            }
            return false;
        }
        String desc = data.getPendingPermissionDesc();
        data.clearPendingPermission();
        if (key.startsWith("build:")) {
            data.setActiveBuildPlan(null);
        } else if (key.startsWith("task:")) {
            String taskId = key.substring("task:".length()).trim();
            com.zainai.brain.ZainBrainCore.declineTask(zain, data, taskId);
        }
        zain.setZainState(ZainState.FOLLOW);
        zain.setCurrentTask("Cancelled: " + desc);
        zain.sendLocalizedToOwner(
            "Theek hai dost, cancel kar diya: " + desc,
            "Got it, cancelled: " + desc,
            "ٹھیک ہے دوست، منسوخ کر دیا: " + desc,
            ZainMood.CHEERFUL
        );
        zain.syncSnapshotToOwner();
        return true;
    }

    /**
     * Records a genuinely defeated boss from LivingDeathEvent.
     * Never called speculatively or simulated by chat.
     */
    public static void recordVerifiedBossDefeat(ServerLevel sl, ZainSavedData data, LivingEntity dead, ZainEntity zain, ServerPlayer owner) {
        String bossId = null;
        String displayName = null;
        if (dead instanceof EnderDragon) {
            bossId = "ender_dragon";
            displayName = "Ender Dragon";
        } else if (dead instanceof WitherBoss) {
            bossId = "wither";
            displayName = "Wither";
        }
        if (bossId == null) return;

        // Verify the boss actually died near Zain or owner (or in the same dimension)
        boolean involved = (zain != null && zain.isAlive() && zain.level().dimension().equals(sl.dimension()))
            || (owner != null && owner.level().dimension().equals(sl.dimension()));
        if (!involved) return;

        long bossDay = ZainCampaignManager.getWorldDay(sl);
        data.recordBossDefeat(bossId);
        data.completeMission("defeat_" + bossId);
        data.addMemory(MemoryEntry.Category.ADVENTURE,
            "Defeated the " + displayName + " on Day " + bossDay + "!");
        data.getChronicle().appendMilestone(
            bossDay,
            sl.dimension().location().toString(),
            com.zainai.data.ZainWorldChronicle.EventType.COMBAT,
            "Verified defeat of the " + displayName,
            dead.blockPosition().toShortString(),
            com.zainai.data.ZainWorldChronicle.VerificationStatus.CONFIRMED,
            "boss_death_event"
        );
        if (zain != null && zain.isAlive()) {
            zain.addFriendship(40);
            zain.setMood(ZainMood.PROUD);
            zain.triggerEmote(ZainEmote.CELEBRATE);
            zain.sendLocalizedToOwner(
                "HUM JEET GAYE!! " + displayName + " ko sach me hara diya! Historic din hai dost!",
                "WE DID IT!! We actually defeated the " + displayName + "! What a historic day!",
                "ہم جیت گئے!! " + displayName + " کو شکست دے دی!",
                ZainMood.PROUD
            );
            zain.syncSnapshotToOwner();
        }
        if ("ender_dragon".equals(bossId) && owner != null) {
            grantAdvancement(owner, "dragon_slayers");
        }
    }

    /**
     * Safely awards a custom Zain AI advancement if loaded on the server.
     */
    public static void grantAdvancement(ServerPlayer player, String advancementName) {
        if (player == null || advancementName == null || advancementName.isBlank()) return;
        if (player.getServer() == null) return;
        net.minecraft.resources.ResourceLocation id =
            new net.minecraft.resources.ResourceLocation(com.zainai.ZainAiMod.MOD_ID, advancementName);
        net.minecraft.advancements.Advancement adv = player.getServer().getAdvancements().getAdvancement(id);
        if (adv == null) return;
        net.minecraft.advancements.AdvancementProgress prog = player.getAdvancements().getOrStartProgress(adv);
        if (prog.isDone()) return;
        for (String criterion : prog.getRemainingCriteria()) {
            player.getAdvancements().award(adv, criterion);
        }
    }

    public static String getRecoverySummary(ZainSavedData data) {
        BlockPos pos = data.getLastDeathPos();
        if (pos == null) {
            return "No death recovery location recorded yet. Total deaths: " + data.getDeathCount();
        }
        String dim = ZainEntity.formatDimensionName(data.getLastDeathDimension());
        return String.format("Last death #%d at %s [%s] | Recovery pending: %s",
            data.getDeathCount(),
            pos.toShortString(),
            dim,
            data.isRecoveryPending() ? "YES (recover dropped gear there!)" : "NO (safe/backed up)");
    }
}
