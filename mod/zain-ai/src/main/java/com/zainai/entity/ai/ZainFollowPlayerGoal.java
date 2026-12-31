package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.Boat;

import java.util.EnumSet;

/**
 * Realistic ground pathfinding follow goal:
 * - Walks, sprints when behind, stops smoothly without crowding or bumping the owner.
 * - Swims upward in water, climbs ladders & vines, crouches near dangerous edges.
 * - Opens doors, rides boats with the owner, performs real physics parkour jumps,
 *   bridges gaps/rivers with real backpack blocks, and builds upward safely when stuck.
 * - Never teleports to simulate walking.
 */
public class ZainFollowPlayerGoal extends Goal {
    private final ZainEntity zain;
    private final ZainBlockNavigator blockNav = new ZainBlockNavigator();
    private Player owner;
    private int recalcTicks = 0;
    private int stuckTicks = 0;
    private int navCooldown = 0;
    private int failedNavAttempts = 0;
    private int locationSaveTicker = 0;
    private BlockPos lastPos = BlockPos.ZERO;

    public ZainFollowPlayerGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private boolean shouldYieldToLease(ServerLevel sl, ZainState state) {
        if (state == ZainState.RETURN_TO_PLAYER) return false;
        long nowTick = sl.getGameTime();
        if (zain.isOwnerCommandActive(nowTick)) return false;
        com.zainai.brain.ZainUnifiedBrainEngine.TaskAuthorization cur =
            com.zainai.brain.ZainUnifiedBrainEngine.getActiveAuthorization(zain.getUUID(), nowTick);
        if (cur == null) return false;
        if ("autonomous".equals(cur.executionOwner()) && cur.taskKey() != null && cur.taskKey().startsWith("assist:")) {
            return false;
        }
        return !com.zainai.brain.ZainUnifiedBrainEngine.isNavigationAuthorized(zain.getUUID(), "follow", 30, nowTick);
    }

    @Override
    public boolean canUse() {
        ZainState state = zain.getZainState();
        if (state != ZainState.FOLLOW && state != ZainState.RETURN_TO_PLAYER) return false;
        if (zain.level() instanceof ServerLevel sl) {
            if (state == ZainState.FOLLOW
                && zain.getBehaviourMode() == com.zainai.entity.ZainBehaviourMode.INDEPENDENT
                && !zain.isOwnerCommandActive(sl.getGameTime())) {
                return false;
            }
            if (shouldYieldToLease(sl, state)) return false;
        }
        this.owner = zain.getOwnerPlayer();
        if (owner == null || owner.isSpectator() || !owner.isAlive()) return false;
        if (zain.getVehicle() instanceof Boat || owner.getVehicle() instanceof Boat) return true;
        int minDist = ZainConfig.COMMON.followDistanceBlocks.get();
        return zain.distanceTo(owner) > minDist;
    }

    @Override
    public boolean canContinueToUse() {
        if (owner == null || !owner.isAlive()) return false;
        ZainState state = zain.getZainState();
        if (state != ZainState.FOLLOW && state != ZainState.RETURN_TO_PLAYER) return false;
        if (zain.level() instanceof ServerLevel sl) {
            if (state == ZainState.FOLLOW
                && zain.getBehaviourMode() == com.zainai.entity.ZainBehaviourMode.INDEPENDENT
                && !zain.isOwnerCommandActive(sl.getGameTime())) {
                return false;
            }
            if (shouldYieldToLease(sl, state)) return false;
        }
        if (zain.getVehicle() instanceof Boat || owner.getVehicle() instanceof Boat) return true;
        return zain.distanceTo(owner) > Math.max(2, ZainConfig.COMMON.followDistanceBlocks.get() - 1);
    }

    @Override
    public void tick() {
        if (owner == null || !(zain.level() instanceof ServerLevel sl)) return;
        zain.getLookControl().setLookAt(owner, 18.0F, zain.getMaxHeadXRot());
        double dist = zain.distanceTo(owner);
        if (navCooldown > 0) navCooldown--;

        // Periodically persist last known owner location so Zain remembers where to regroup after restarts
        if (++locationSaveTicker >= 100) {
            locationSaveTicker = 0;
            com.zainai.data.ZainSavedData.get(sl).updateLastKnownOwnerLocation(
                owner.blockPosition(), owner.level().dimension().location().toString());
        }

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

        // Prevent standing directly inside or repeatedly bumping the owner
        int desiredDist = Math.max(2, ZainConfig.COMMON.followDistanceBlocks.get());
        if (dist <= desiredDist - 0.3 && zain.getZainState() == ZainState.FOLLOW) {
            zain.getNavigation().stop();
            zain.setSprinting(false);
            failedNavAttempts = 0;
            return;
        }

        // If owner is in another dimension or extremely far away, ask politely via safe two-way TPA (respects cooldown)
        if (owner instanceof net.minecraft.server.level.ServerPlayer spOwner) {
            boolean differentDim = !zain.level().dimension().equals(owner.level().dimension());
            int criticalDist = ZainConfig.COMMON.criticalDistanceBlocks.get();
            if (differentDim || dist >= criticalDist) {
                com.zainai.entity.ai.ZainTpaManager.maybeRequestAutoTpa(zain, spOwner.serverLevel(), spOwner, dist, false);
            }
        }

        // Real swimming, drowning resurfacing & optional real boat crossing across rivers/oceans
        if (zain.isInWater()) {
            boolean lowAir = zain.getAirSupply() < 180;
            if (lowAir) {
                zain.getJumpControl().jump();
                zain.setDeltaMovement(zain.getDeltaMovement().x, Math.max(0.14, zain.getDeltaMovement().y + 0.08), zain.getDeltaMovement().z);
                zain.setCurrentTask("Resurfacing for air");
            } else if (navCooldown == 0 && !(zain.getVehicle() instanceof Boat)
                && blockNav.tryPlaceBoatForCrossing(zain, sl, owner.blockPosition())) {
                navCooldown = 40;
                return;
            } else if (zain.horizontalCollision || owner.getY() > zain.getY() - 0.5) {
                zain.getJumpControl().jump();
            }
        }

        // Real ladder & vine climbing when owner is higher
        if (zain.onClimbable()) {
            if (owner.getY() > zain.getY() + 0.5) {
                zain.setDeltaMovement(zain.getDeltaMovement().x * 0.5, 0.22, zain.getDeltaMovement().z * 0.5);
                zain.setCurrentTask("Climbing toward you");
            }
        }

        // Crouch carefully near dangerous drops or lava edges (unless an emote controls sneaking)
        if (zain.getEmoteTicks() == 0 && zain.onGround() && !zain.isInWater()) {
            boolean edge = ZainBlockNavigator.isDangerousEdge(sl, zain.blockPosition());
            zain.setShiftKeyDown(edge && dist <= desiredDist + 4);
        }

        if (--recalcTicks <= 0) {
            recalcTicks = dist > 12 ? 8 : 14;
            boolean shouldSprint = dist > 10.0 && !zain.isShiftKeyDown() && zain.getFoodLevel() > 6;
            double speed = shouldSprint ? 1.28D : dist > 6 ? 1.15D : 1.0D;
            zain.setSprinting(shouldSprint);
            zain.getNavigation().moveTo(owner, speed);
        }

        // Smooth obstacle jump assist
        if (zain.horizontalCollision && zain.onGround()) {
            zain.getJumpControl().jump();
        }

        // Terrain-aware parkour, bridging, and vertical step-up when genuinely stuck
        BlockPos current = zain.blockPosition();
        if (current.equals(lastPos) && dist > desiredDist + 1.5 && navCooldown == 0) {
            if (++stuckTicks >= 18) {
                BlockPos target = owner.blockPosition();
                boolean moved = false;
                if (zain.onGround() && !zain.isInWater()) {
                    moved = blockNav.tryParkourJump(zain, sl, target);
                }
                if (!moved && stuckTicks >= 26) {
                    moved = blockNav.tryBridgeGap(zain, sl, target);
                }
                if (!moved && stuckTicks >= 34 && target.getY() > current.getY() + 1) {
                    moved = blockNav.tryPillarOrStepUp(zain, sl, target);
                }
                if (moved) {
                    stuckTicks = 0;
                    failedNavAttempts = 0;
                    navCooldown = 14;
                } else if (stuckTicks >= 48) {
                    // Sidestep recovery to escape tight corners without teleporting
                    Direction dir = ZainBlockNavigator.horizontalDirToward(current, target).getClockWise();
                    BlockPos side = current.relative(dir, 2);
                    zain.getNavigation().moveTo(side.getX() + 0.5, side.getY(), side.getZ() + 0.5, 1.1D);
                    stuckTicks = 0;
                    navCooldown = 25;
                    failedNavAttempts++;
                    // Only prompt TPA after repeated legitimate recovery failures and significant separation
                    if (failedNavAttempts >= 3 && owner instanceof net.minecraft.server.level.ServerPlayer spOwner) {
                        com.zainai.entity.ai.ZainTpaManager.maybeRequestAutoTpa(zain, spOwner.serverLevel(), spOwner, dist, true);
                    }
                }
            }
        } else if (!current.equals(lastPos)) {
            lastPos = current;
            stuckTicks = 0;
            if (dist <= 16.0) {
                failedNavAttempts = 0;
            }
        }

        if (zain.getZainState() == ZainState.RETURN_TO_PLAYER && dist <= 4.0) {
            zain.setZainState(ZainState.FOLLOW);
            zain.setCurrentTask("Right beside you");
        }
    }

    @Override
    public void stop() {
        zain.setSprinting(false);
        if (zain.getEmoteTicks() == 0) {
            zain.setShiftKeyDown(false);
        }
        stuckTicks = 0;
        failedNavAttempts = 0;
    }
}
