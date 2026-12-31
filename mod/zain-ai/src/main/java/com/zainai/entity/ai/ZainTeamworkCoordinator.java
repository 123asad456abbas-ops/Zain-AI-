package com.zainai.entity.ai;

import com.zainai.building.BuildPlan;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.HoeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Smart Teamwork & Cooperation coordinator for Zain.
 * Recognizes what the owner is actively doing (combat danger, mining, farming, building, exploring)
 * and assigns complementary support tasks WITHOUT duplicating the owner's exact block work
 * or overriding direct owner commands.
 */
public final class ZainTeamworkCoordinator {
    public enum OwnerActivity {
        NONE,
        COMBAT_DANGER,
        MINING,
        FARMING,
        BUILDING,
        EXPLORING,
        BUSY_AWAY
    }

    public record TeamworkSignal(OwnerActivity activity, String summary) {}

    private static final long TEAMWORK_CHAT_COOLDOWN_MS = 75_000L;

    private ZainTeamworkCoordinator() {}

    public static TeamworkSignal evaluateOwnerActivity(ZainEntity zain, ServerLevel sl, ServerPlayer owner) {
        if (owner == null || !owner.isAlive()) {
            return new TeamworkSignal(OwnerActivity.NONE, "solo survival");
        }
        double dist = zain.distanceTo(owner);
        if (dist > 36.0) {
            return new TeamworkSignal(OwnerActivity.BUSY_AWAY, "owner away (" + Math.round(dist) + "m)");
        }

        // 1. Immediate owner combat / injury danger
        boolean ownerHurt = owner.getHealth() < 10.0f;
        boolean ownerThreat = ThreatEvaluator.findHighestPriorityThreat(zain, owner, 10.0) != null;
        if (ownerHurt || (ownerThreat && dist < 24.0)) {
            return new TeamworkSignal(OwnerActivity.COMBAT_DANGER, ownerHurt ? "owner low HP" : "threat near owner");
        }

        ItemStack held = owner.getMainHandItem();
        Item heldItem = held.getItem();
        ZainSavedData data = ZainSavedData.get(sl);

        // 2. Owner building near an active BuildPlan or holding building blocks
        BuildPlan plan = data.getActiveBuildPlan();
        if (plan != null && !plan.isComplete() && owner.blockPosition().distSqr(plan.getOrigin()) <= 20.0 * 20.0) {
            data.recordSharedProject("Build " + plan.getName() + " @ " + plan.getOrigin().toShortString());
            return new TeamworkSignal(OwnerActivity.BUILDING, "shared build: " + plan.getName());
        }
        if (heldItem instanceof BlockItem && !held.is(ItemTags.SAPLINGS) && dist <= 16.0) {
            return new TeamworkSignal(OwnerActivity.BUILDING, "owner placing blocks");
        }

        // 3. Owner mining underground or holding a pickaxe
        boolean underground = owner.getY() < 58 && sl.getBrightness(LightLayer.SKY, owner.blockPosition()) <= 4;
        if (heldItem instanceof PickaxeItem || (underground && dist <= 18.0)) {
            data.recordSharedProject("Mining run near " + owner.blockPosition().toShortString());
            return new TeamworkSignal(OwnerActivity.MINING, underground ? "underground mining together" : "owner mining");
        }

        // 4. Owner farming near crops / holding hoe or seeds
        if (heldItem instanceof HoeItem || heldItem == Items.WHEAT_SEEDS || heldItem == Items.BONE_MEAL
            || hasMatureCropNear(sl, owner.blockPosition(), 6)) {
            if (dist <= 16.0) {
                data.recordSharedProject("Farm harvest @ " + owner.blockPosition().toShortString());
                return new TeamworkSignal(OwnerActivity.FARMING, "owner farming");
            }
        }

        // 5. Owner exploring with sword/axe/moving away quickly
        if (heldItem instanceof SwordItem || heldItem instanceof AxeItem || dist > 18.0) {
            return new TeamworkSignal(OwnerActivity.EXPLORING, "scouting with owner");
        }

        return new TeamworkSignal(OwnerActivity.NONE, "ready to cooperate");
    }

    /**
     * Prevents duplicating the exact block the owner is currently standing next to / mining.
     */
    public static boolean isTooCloseToOwnerWork(ServerPlayer owner, BlockPos candidatePos) {
        if (owner == null || candidatePos == null) return false;
        return owner.blockPosition().distSqr(candidatePos) <= 2.25 * 2.25;
    }

    /**
     * Places a torch if Zain is backing up an underground mining owner in darkness (uses real backpack torch).
     */
    public static boolean tryLightDarkMiningArea(ZainEntity zain, ServerLevel sl, ServerPlayer owner) {
        if (owner == null || ZainInventoryManager.countItem(zain.getBackpack(), Items.TORCH) <= 0) return false;
        BlockPos pos = zain.blockPosition();
        if (sl.getBrightness(LightLayer.BLOCK, pos) <= 4 && sl.getBrightness(LightLayer.SKY, pos) <= 4
            && sl.isEmptyBlock(pos) && sl.getBlockState(pos.below()).isSolidRender(sl, pos.below())) {
            if (ZainInventoryManager.consumeItem(zain.getBackpack(), Items.TORCH, 1)) {
                sl.setBlockAndUpdate(pos, Blocks.TORCH.defaultBlockState());
                ZainEconomyManager.recordConsumedCategory(sl, "fuel", 1);
                return true;
            }
        }
        return false;
    }

    public static void maybeAnnounceTeamwork(ZainEntity zain, ZainSavedData data, ServerPlayer owner, String romanUrdu, String en, String ur, ZainMood mood) {
        if (owner == null) return;
        long now = System.currentTimeMillis();
        if (now - data.getLastTeamworkChatMs() < TEAMWORK_CHAT_COOLDOWN_MS) return;
        data.setLastTeamworkChatMs(now);
        zain.sendLocalizedToOwner(romanUrdu, en, ur, mood);
    }

    public static boolean hasMatureCropNear(ServerLevel sl, BlockPos center, int radius) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int cx = center.getX();
        int cy = center.getY();
        int cz = center.getZ();
        for (int dx = -radius; dx <= radius; dx += 2) {
            for (int dz = -radius; dz <= radius; dz += 2) {
                int x = cx + dx;
                int z = cz + dz;
                if (!sl.hasChunk(x >> 4, z >> 4)) continue;
                for (int dy = -2; dy <= 2; dy++) {
                    cursor.set(x, cy + dy, z);
                    BlockState st = sl.getBlockState(cursor);
                    if (st.getBlock() instanceof CropBlock crop && crop.isMaxAge(st)) return true;
                }
            }
        }
        return false;
    }

    public static String buildTeamSummary(ZainEntity zain, ServerLevel sl, ZainSavedData data) {
        ServerPlayer owner = zain.getOwnerPlayer();
        TeamworkSignal sig = evaluateOwnerActivity(zain, sl, owner);
        String projects = data.getSharedProjects().isEmpty()
            ? "none"
            : String.join("; ", data.getSharedProjects());
        return String.format("Owner:%s (%s) | SharedProjects:%s", sig.activity().name(), sig.summary(), projects);
    }
}
