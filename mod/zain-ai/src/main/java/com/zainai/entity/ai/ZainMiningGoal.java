package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.MemoryEntry;
import com.zainai.data.SkillType;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.EnumSet;
import java.util.List;

/**
 * Real mining goal:
 * - Walks to nearby ore, stone, or wood logs using ground pathfinding.
 * - Shows real arm swing and block break progress crack animation.
 * - Breaks blocks with authentic drops collected into Zain's backpack.
 * - Avoids lava-adjacent blocks and tracks unreachable blocks with cooldowns.
 */
public class ZainMiningGoal extends Goal {
    private final ZainEntity zain;
    private BlockPos targetPos;
    private int scanCooldown = 0;
    private int breakTicks = 0;
    private int travelTicks = 0;
    private Direction tunnelDirection = null;
    private int tunnelSteps = 0;

    public ZainMiningGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        return zain.getZainState() == ZainState.MINE;
    }

    @Override
    public void start() {
        zain.setMood(ZainMood.FOCUSED);
        int pick = ZainInventoryManager.findBestPickaxeSlot(zain.getBackpack());
        if (pick >= 0) {
            ItemStack desired = zain.getBackpack().getItem(pick);
            ItemStack old = zain.getMainHandItem().copy();
            zain.setItemInHand(InteractionHand.MAIN_HAND, desired.copy());
            zain.getBackpack().setItem(pick, old);
        }
        if ("tunnel".equalsIgnoreCase(zain.getRequestedMineTarget())) {
            tunnelDirection = zain.getDirection();
            tunnelSteps = 0;
        }
    }

    @Override
    public void stop() {
        if (targetPos != null && zain.level() instanceof ServerLevel sl) {
            sl.destroyBlockProgress(zain.getId(), targetPos, -1);
        }
        targetPos = null;
        breakTicks = 0;
        travelTicks = 0;
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        long gameTime = sl.getGameTime();

        if (targetPos == null || (!isTunnelMode() && !matchesTarget(sl.getBlockState(targetPos), zain.getRequestedMineTarget()))) {
            if (--scanCooldown > 0) return;
            scanCooldown = isTunnelMode() ? 6 : ZainConfig.COMMON.aiScanCooldownTicks.get();
            targetPos = isTunnelMode()
                ? findNextTunnelBlock(sl)
                : findBestBlock(sl, zain.blockPosition(), zain.getRequestedMineTarget(), gameTime);
            travelTicks = 0;
            breakTicks = 0;
            if (targetPos == null) {
                if (isTunnelMode()) {
                    zain.getNavigation().moveTo(
                        zain.getX() + activeTunnelDir().getStepX() * 1.2,
                        zain.getY(),
                        zain.getZ() + activeTunnelDir().getStepZ() * 1.2,
                        1.05D
                    );
                    tunnelSteps++;
                    if (tunnelSteps % 6 == 0) tryPlaceTunnelTorch(sl);
                    if (tunnelSteps >= 48) {
                        zain.sendChatToOwner("Tunnel complete! Safe rasta bana diya.", ZainMood.PROUD, "roman_urdu");
                        zain.setZainState(ZainState.FOLLOW);
                    }
                    return;
                }
                zain.setCurrentTask("No safe " + zain.getRequestedMineTarget() + " nearby");
                zain.sendChatToOwner("No safe " + zain.getRequestedMineTarget() + " in range right now! Switching back to follow.",
                    ZainMood.CURIOUS, "en");
                zain.setZainState(ZainState.FOLLOW);
                return;
            }
            zain.setCurrentTask(isTunnelMode()
                ? "Tunnel mining (" + tunnelSteps + "/48)"
                : "Mining " + BuiltInRegistries.BLOCK.getKey(sl.getBlockState(targetPos).getBlock()).getPath());
        }

        double distSq = zain.distanceToSqr(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5);
        zain.getLookControl().setLookAt(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5);

        if (distSq > 9.5) {
            zain.getNavigation().moveTo(targetPos.getX() + 0.5, targetPos.getY(), targetPos.getZ() + 0.5, 1.12D);
            if (++travelTicks > 180) {
                zain.getCooldowns().recordPositionFailure(targetPos, gameTime);
                targetPos = null;
                travelTicks = 0;
            }
            return;
        }

        zain.getNavigation().stop();
        BlockState state = sl.getBlockState(targetPos);
        if (isAdjacentToLava(sl, targetPos)) {
            zain.getCooldowns().recordPositionFailure(targetPos, gameTime);
            zain.sendChatToOwner("Whoa, lava behind that block! Skipping it.", ZainMood.CAUTIOUS, "en");
            targetPos = null;
            return;
        }

        float speedMult = zain.getSkills().miningSpeedMultiplier();
        int totalTicks = Math.max(12, Math.round(36 / speedMult));
        breakTicks++;
        if (breakTicks % 6 == 0) {
            zain.swing(InteractionHand.MAIN_HAND);
        }
        int stage = Math.min(9, (breakTicks * 10) / totalTicks);
        sl.destroyBlockProgress(zain.getId(), targetPos, stage);

        if (breakTicks >= totalTicks) {
            sl.destroyBlockProgress(zain.getId(), targetPos, -1);
            List<ItemStack> drops = Block.getDrops(state, sl, targetPos, null, zain, zain.getMainHandItem());
            sl.destroyBlock(targetPos, false, zain);
            for (ItemStack drop : drops) {
                if (!zain.tryAddToBackpack(drop)) {
                    Block.popResource(sl, targetPos, drop);
                }
            }
            if (state.is(Blocks.DIAMOND_ORE) || state.is(Blocks.DEEPSLATE_DIAMOND_ORE)) {
                ZainSavedData.get(sl).addMemory(MemoryEntry.Category.ADVENTURE,
                    "Found diamond ore together at " + targetPos.toShortString() + "!");
                zain.addFriendship(12);
                zain.sendLocalizedToOwner(
                    "DIAMONDS! Humein sach me heera mil gaya!",
                    "DIAMONDS! We actually found diamonds!",
                    "ہیرا مل گیا!",
                    ZainMood.PROUD
                );
            }
            zain.awardSkillXp(SkillType.MINING, 12, "mined " + state.getBlock().getName().getString());
            zain.addFriendship(1);
            zain.getCooldowns().clearPosition(targetPos);
            targetPos = null;
            breakTicks = 0;
        }
    }

    private BlockPos findBestBlock(ServerLevel level, BlockPos center, String query, long gameTime) {
        int r = ZainConfig.COMMON.scanRadiusBlocks.get();
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -6; dy <= 6; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (zain.getCooldowns().isPositionBlocked(pos, gameTime)) continue;
                    BlockState st = level.getBlockState(pos);
                    if (!matchesTarget(st, query)) continue;
                    if (isAdjacentToLava(level, pos)) continue;
                    double d = center.distSqr(pos);
                    if (d < bestDistSq) {
                        bestDistSq = d;
                        best = pos.immutable();
                    }
                }
            }
        }
        return best;
    }

    private boolean matchesTarget(BlockState state, String query) {
        if (state.isAir() || state.getDestroySpeed(zain.level(), BlockPos.ZERO) < 0) return false;
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        String q = query == null ? "ore" : query.toLowerCase();
        if (q.contains("wood") || q.contains("log") || q.contains("tree") || q.contains("لکڑی")) {
            return state.is(BlockTags.LOGS);
        }
        if (q.contains("coal") || q.contains("کوئلہ")) return id.contains("coal_ore");
        if (q.contains("iron") || q.contains("لوہا")) return id.contains("iron_ore");
        if (q.contains("gold") || q.contains("سونا")) return id.contains("gold_ore");
        if (q.contains("diamond") || q.contains("ہیرا")) return id.contains("diamond_ore");
        if (q.contains("copper")) return id.contains("copper_ore");
        if (q.contains("stone") || q.contains("cobble") || q.contains("پتھر")) {
            return state.is(Blocks.STONE) || state.is(Blocks.COBBLESTONE) || state.is(Blocks.DEEPSLATE);
        }
        // Default: any valuable ore first, then logs
        return id.endsWith("_ore") || state.is(BlockTags.LOGS);
    }

    private boolean isTunnelMode() {
        return "tunnel".equalsIgnoreCase(zain.getRequestedMineTarget());
    }

    private Direction activeTunnelDir() {
        if (tunnelDirection == null || tunnelDirection.getAxis().isVertical()) {
            tunnelDirection = zain.getDirection();
        }
        return tunnelDirection;
    }

    private BlockPos findNextTunnelBlock(ServerLevel level) {
        Direction dir = activeTunnelDir();
        BlockPos base = zain.blockPosition().relative(dir);
        BlockPos head = base.above();
        if (!level.isEmptyBlock(head) && level.getBlockState(head).getDestroySpeed(level, head) >= 0) {
            return head;
        }
        if (!level.isEmptyBlock(base) && level.getBlockState(base).getDestroySpeed(level, base) >= 0) {
            return base;
        }
        return null;
    }

    private void tryPlaceTunnelTorch(ServerLevel level) {
        if (ZainInventoryManager.countItem(zain.getBackpack(), Items.TORCH) <= 0) return;
        BlockPos pos = zain.blockPosition();
        if (level.isEmptyBlock(pos) && level.getBlockState(pos.below()).isSolidRender(level, pos.below())) {
            ZainInventoryManager.consumeItem(zain.getBackpack(), Items.TORCH, 1);
            level.setBlockAndUpdate(pos, Blocks.TORCH.defaultBlockState());
        }
    }

    private boolean isAdjacentToLava(ServerLevel level, BlockPos pos) {
        for (Direction dir : Direction.values()) {
            if (level.getBlockState(pos.relative(dir)).is(Blocks.LAVA)) return true;
        }
        return false;
    }
}
