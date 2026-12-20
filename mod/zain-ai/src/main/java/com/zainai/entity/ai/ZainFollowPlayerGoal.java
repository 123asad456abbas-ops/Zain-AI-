package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import java.util.EnumSet;

/**
 * Realistic ground pathfinding follow goal: walks, sprints when behind,
 * opens doors, jumps obstacles, and safely bridges small air gaps with cobblestone when stuck.
 */
public class ZainFollowPlayerGoal extends Goal {
    private final ZainEntity zain;
    private Player owner;
    private int recalcTicks = 0;
    private int stuckTicks = 0;
    private BlockPos lastPos = BlockPos.ZERO;

    public ZainFollowPlayerGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        ZainState state = zain.getZainState();
        if (state != ZainState.FOLLOW && state != ZainState.RETURN_TO_PLAYER) return false;
        this.owner = zain.getOwnerPlayer();
        if (owner == null || owner.isSpectator()) return false;
        if (zain.getVehicle() instanceof Boat || owner.getVehicle() instanceof Boat) return true;
        int minDist = ZainConfig.COMMON.followDistanceBlocks.get();
        return zain.distanceTo(owner) > minDist;
    }

    @Override
    public boolean canContinueToUse() {
        if (owner == null || !owner.isAlive()) return false;
        ZainState state = zain.getZainState();
        if (state != ZainState.FOLLOW && state != ZainState.RETURN_TO_PLAYER) return false;
        if (zain.getVehicle() instanceof Boat || owner.getVehicle() instanceof Boat) return true;
        return zain.distanceTo(owner) > Math.max(2, ZainConfig.COMMON.followDistanceBlocks.get() - 1);
    }

    @Override
    public void tick() {
        if (owner == null) return;
        zain.getLookControl().setLookAt(owner, 18.0F, zain.getMaxHeadXRot());
        double dist = zain.distanceTo(owner);

        // Smooth ocean/river crossing: ride inside owner's boat when available
        if (owner.getVehicle() instanceof Boat boat) {
            if (zain.getVehicle() == boat) {
                return;
            }
            if (dist <= 6.0 && boat.getPassengers().size() < 2) {
                zain.startRiding(boat, true);
                zain.setCurrentTask("Riding boat with you");
                return;
            }
        } else if (zain.getVehicle() instanceof Boat) {
            zain.stopRiding();
        }

        if (--recalcTicks <= 0) {
            recalcTicks = dist > 12 ? 8 : 14;
            double speed = dist > 14 ? 1.28D : dist > 7 ? 1.15D : 1.0D;
            zain.setSprinting(dist > 14);
            zain.getNavigation().moveTo(owner, speed);
        }

        // Smooth obstacle jump assist
        if (zain.horizontalCollision && zain.onGround()) {
            zain.getJumpControl().jump();
        }

        // Detect prolonged stall and safely place a cobblestone bridge block over an air gap
        BlockPos current = zain.blockPosition();
        if (current.equals(lastPos) && dist > 5.0) {
            if (++stuckTicks >= 35) {
                stuckTicks = 0;
                tryBridgeGapTowardOwner();
            }
        } else {
            lastPos = current;
            stuckTicks = 0;
        }

        if (zain.getZainState() == ZainState.RETURN_TO_PLAYER && dist <= 4.0) {
            zain.setZainState(ZainState.FOLLOW);
            zain.setCurrentTask("Right beside you");
        }
    }

    private void tryBridgeGapTowardOwner() {
        if (!(zain.level() instanceof ServerLevel sl) || owner == null) return;
        if (ZainInventoryManager.countItem(zain.getBackpack(), Items.COBBLESTONE) <= 0) return;

        double dx = owner.getX() - zain.getX();
        double dz = owner.getZ() - zain.getZ();
        Direction dir = Math.abs(dx) >= Math.abs(dz)
            ? (dx >= 0 ? Direction.EAST : Direction.WEST)
            : (dz >= 0 ? Direction.SOUTH : Direction.NORTH);

        BlockPos bridgePos = zain.blockPosition().relative(dir).below();
        if (sl.isEmptyBlock(bridgePos) && sl.isEmptyBlock(bridgePos.above())
            && !sl.getBlockState(bridgePos.below()).is(Blocks.LAVA)) {
            ZainInventoryManager.consumeItem(zain.getBackpack(), Items.COBBLESTONE, 1);
            sl.setBlockAndUpdate(bridgePos, Blocks.COBBLESTONE.defaultBlockState());
            zain.swing(InteractionHand.MAIN_HAND);
            zain.setCurrentTask("Bridging gap safely");
        }
    }

    @Override
    public void stop() {
        zain.setSprinting(false);
        stuckTicks = 0;
    }
}
