package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.SkillType;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.EnumSet;
import java.util.List;

/**
 * Real farming goal: harvests mature crops, collects produce into Zain's backpack,
 * and replants matching seeds automatically.
 */
public class ZainFarmGoal extends Goal {
    private final ZainEntity zain;
    private BlockPos targetCrop;
    private int scanCooldown = 0;

    public ZainFarmGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        return zain.getZainState() == ZainState.FARM;
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        if (targetCrop == null || !isMatureCrop(sl.getBlockState(targetCrop))) {
            if (--scanCooldown > 0) return;
            scanCooldown = ZainConfig.COMMON.aiScanCooldownTicks.get();
            targetCrop = findMatureCrop(sl, zain.blockPosition());
            if (targetCrop == null) {
                zain.setCurrentTask("All nearby crops checked");
                zain.setZainState(ZainState.FOLLOW);
                return;
            }
            zain.setCurrentTask("Harvesting & replanting crops");
        }

        double distSq = zain.distanceToSqr(targetCrop.getX() + 0.5, targetCrop.getY() + 0.5, targetCrop.getZ() + 0.5);
        if (distSq > 6.25) {
            zain.getNavigation().moveTo(targetCrop.getX() + 0.5, targetCrop.getY(), targetCrop.getZ() + 0.5, 1.08D);
            return;
        }

        BlockState state = sl.getBlockState(targetCrop);
        if (state.getBlock() instanceof CropBlock crop && crop.isMaxAge(state)) {
            zain.swing(InteractionHand.MAIN_HAND);
            List<ItemStack> drops = Block.getDrops(state, sl, targetCrop, null, zain, zain.getMainHandItem());
            for (ItemStack drop : drops) {
                if (!zain.tryAddToBackpack(drop)) Block.popResource(sl, targetCrop, drop);
            }
            Item seed = getSeedForCrop(state.getBlock());
            if (seed != null && ZainInventoryManager.consumeItem(zain.getBackpack(), seed, 1)) {
                sl.setBlockAndUpdate(targetCrop, crop.getStateForAge(0));
            } else {
                sl.destroyBlock(targetCrop, false, zain);
            }
            zain.awardSkillXp(SkillType.SURVIVAL, 10, "harvested & replanted crop");
            zain.setMood(ZainMood.CHEERFUL);
        }
        targetCrop = null;
    }

    private BlockPos findMatureCrop(ServerLevel level, BlockPos center) {
        int r = Math.min(12, ZainConfig.COMMON.scanRadiusBlocks.get());
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (isMatureCrop(level.getBlockState(pos))) return pos.immutable();
                }
            }
        }
        return null;
    }

    private boolean isMatureCrop(BlockState state) {
        return state.getBlock() instanceof CropBlock crop && crop.isMaxAge(state);
    }

    private Item getSeedForCrop(Block block) {
        if (block == Blocks.WHEAT) return Items.WHEAT_SEEDS;
        if (block == Blocks.CARROTS) return Items.CARROT;
        if (block == Blocks.POTATOES) return Items.POTATO;
        if (block == Blocks.BEETROOTS) return Items.BEETROOT_SEEDS;
        return null;
    }
}
