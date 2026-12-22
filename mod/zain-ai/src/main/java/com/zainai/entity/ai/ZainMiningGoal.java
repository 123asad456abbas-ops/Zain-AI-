package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.MemoryEntry;
import com.zainai.data.SkillType;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEmote;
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

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;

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
    private BlockPos dropPickupPos;
    private int pickupWaitTicks = 0;
    private boolean pendingFinishAfterPickup = false;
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
        ZainInventoryManager.equipBestToolForMineTarget(zain, zain.getRequestedMineTarget());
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
        dropPickupPos = null;
        pickupWaitTicks = 0;
        pendingFinishAfterPickup = false;
        breakTicks = 0;
        travelTicks = 0;
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        long gameTime = sl.getGameTime();

        // Phase 0: After breaking a block, walk over to pick up real dropped ItemEntities like a player!
        if (dropPickupPos != null) {
            if (pickupWaitTicks-- > 0) {
                List<ItemEntity> drops = sl.getEntitiesOfClass(
                    ItemEntity.class,
                    new AABB(dropPickupPos).inflate(4.5),
                    it -> it.isAlive() && it.getPersistentData().getLong("ZainDroppedUntilTick") <= gameTime
                );
                if (!drops.isEmpty()) {
                    zain.getNavigation().moveTo(drops.get(0), 1.22D);
                    zain.setCurrentTask("Picking up mined drops");
                    return;
                }
            }
            dropPickupPos = null;
            pickupWaitTicks = 0;
            if (pendingFinishAfterPickup) {
                pendingFinishAfterPickup = false;
                finishMiningTarget(sl);
                return;
            }
        }

        // Autonomous full-backpack safety: stop mining to deposit surplus instead of wasting drops
        if (zain.isAutonomousTaskActive() && !isTunnelMode()
            && ZainInventoryManager.countFilledSlots(zain.getBackpack()) >= 23) {
            zain.setRequestedMineCount(0);
            zain.setAutonomousTaskActive(false);
            zain.setCurrentTask("Backpack nearly full — heading to store");
            zain.setZainState(ZainState.FOLLOW);
            return;
        }

        // Durability safety: avoid shattering the last usable tool mid-mining
        if (!isTunnelMode()) {
            String reqTarget = zain.getRequestedMineTarget();
            int lowDur = ZainConfig.COMMON.lowToolDurabilityThreshold.get();
            String neededKind = (reqTarget.contains("wood") || reqTarget.contains("log") || reqTarget.contains("tree")) ? "axe"
                : (reqTarget.contains("dirt") || reqTarget.contains("sand") || reqTarget.contains("gravel") || reqTarget.contains("clay")) ? "shovel"
                : "pickaxe";
            if (ZainResourcePlanner.isToolDamaged(zain.getMainHandItem(), lowDur)
                && ZainResourcePlanner.isMissingOrDamagedTool(zain, neededKind, lowDur)) {
                zain.setRequestedMineCount(0);
                zain.setAutonomousTaskActive(true);
                zain.setRequestedCraftItem(neededKind);
                zain.setZainState(ZainState.CRAFT);
                zain.setCurrentTask("Tool low durability — replacing " + neededKind);
                return;
            }
        }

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
                        zain.sendLocalizedToOwner(
                            "Tunnel complete! Safe rasta bana diya.",
                            "Tunnel complete! I carved a safe path.",
                            "سرنگ مکمل ہو گئی! محفوظ راستہ بنا دیا۔",
                            ZainMood.PROUD
                        );
                        zain.triggerEmote(ZainEmote.CELEBRATE);
                        zain.setAutonomousTaskActive(false);
                        zain.setZainState(ZainState.FOLLOW);
                    }
                    return;
                }
                int got = zain.getMinedCountProgress();
                int want = zain.getRequestedMineCount();
                String targetKey = zain.getRequestedMineTarget().toLowerCase();
                String targetName = targetKey.replace('_', ' ');
                ZainSavedData data = ZainSavedData.get(sl);
                long unpTicks = ZainConfig.COMMON.unproductiveCooldownMinutes.get() * 1200L;
                data.recordUnproductiveSpot(targetKey, zain.blockPosition(), gameTime, unpTicks);
                data.recordGoalFailure("mine:" + targetKey);
                zain.setCurrentTask("No safe " + targetName + " nearby");
                if (!zain.isAutonomousTaskActive()) {
                    if (want > 0 && got > 0) {
                        zain.sendLocalizedToOwner(
                            "Aas paas aur " + targetName + " nahi mila — maine " + got + "/" + want + " collect kar liye hain! Follow kar raha hoon.",
                            "No more safe " + targetName + " in range — collected " + got + "/" + want + "! Returning to follow.",
                            "آس پاس مزید " + targetName + " نہیں ملا — " + got + "/" + want + " جمع کر لیے!",
                            ZainMood.CURIOUS
                        );
                    } else {
                        zain.sendLocalizedToOwner(
                            "Abhi aas paas koi safe " + targetName + " nahi mila! Follow mode mein wapas aa raha hoon.",
                            "No safe " + targetName + " in range right now! Switching back to follow.",
                            "ابھی آس پاس کوئی محفوظ " + targetName + " نہیں ملا!",
                            ZainMood.CURIOUS
                        );
                    }
                }
                zain.setRequestedMineCount(0);
                zain.setAutonomousTaskActive(false);
                if (zain.isDeliverToOwnerAfterMine()) {
                    zain.setZainState(ZainState.RETURN_TO_PLAYER);
                    zain.setCurrentTask("Returning with " + got + "x " + targetName);
                    zain.syncSnapshotToOwner();
                    return;
                }
                if (zain.isResumeBuildWhenGathered()) {
                    com.zainai.building.BuildPlan plan = data.getActiveBuildPlan();
                    if (got > 0 && plan != null && plan.isApproved() && !plan.isComplete()) {
                        zain.setResumeBuildWhenGathered(false);
                        zain.setZainState(ZainState.BUILD);
                        zain.setCurrentTask("Resuming " + plan.getName());
                        zain.syncSnapshotToOwner();
                        return;
                    }
                    zain.setResumeBuildWhenGathered(false);
                }
                zain.setZainState(ZainState.FOLLOW);
                return;
            }
            // Remember discovered valuable resource site
            String foundPath = BuiltInRegistries.BLOCK.getKey(sl.getBlockState(targetPos).getBlock()).getPath();
            if (foundPath.endsWith("_ore") || sl.getBlockState(targetPos).is(BlockTags.LOGS)) {
                ZainSavedData.get(sl).recordResourceSpot(zain.getRequestedMineTarget(), targetPos, gameTime);
            }
            String blockPath = BuiltInRegistries.BLOCK.getKey(sl.getBlockState(targetPos).getBlock()).getPath();
            int targetCount = zain.getRequestedMineCount();
            zain.setCurrentTask(isTunnelMode()
                ? "Tunnel mining (" + tunnelSteps + "/48)"
                : (targetCount > 0
                    ? "Collecting " + blockPath + " (" + zain.getMinedCountProgress() + "/" + targetCount + ")"
                    : "Mining " + blockPath));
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
            zain.sendLocalizedToOwner(
                "Whoa, us block ke peeche lava hai! Chhod raha hoon.",
                "Whoa, lava behind that block! Skipping it.",
                "اوہ، اس بلاک کے پیچھے لاوا ہے! چھوڑ رہا ہوں۔",
                ZainMood.CAUTIOUS
            );
            targetPos = null;
            return;
        }

        // Always match the exact tool to the block being mined (recovers cleanly after combat swaps or in tunnel mode)
        if (breakTicks == 0 || breakTicks % 10 == 0) {
            ZainInventoryManager.equipBestToolForMineTarget(zain, toolKindForBlock(state));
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
            // Authentic Minecraft break: drop REAL ItemEntities into the world with sound & particles!
            sl.destroyBlock(targetPos, true, zain);
            ItemStack held = zain.getMainHandItem();
            if (!held.isEmpty() && held.isDamageableItem()) {
                held.hurtAndBreak(1, zain, e -> e.broadcastBreakEvent(InteractionHand.MAIN_HAND));
            }
            dropPickupPos = targetPos.immutable();
            pickupWaitTicks = 40;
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

            int targetCount = zain.getRequestedMineCount();
            if (targetCount > 0 && !isTunnelMode()) {
                int done = zain.incrementMinedCountProgress();
                String targetName = zain.getRequestedMineTarget().replace('_', ' ');
                if (done >= targetCount) {
                    zain.setRequestedMineCount(0);
                    zain.triggerEmote(ZainEmote.CELEBRATE);
                    zain.setMood(ZainMood.PROUD);
                    zain.setCurrentTask("Picking up final " + targetName);
                    zain.sendLocalizedToOwner(
                        "Done dost! Maine " + done + "x " + targetName + " collect kar liye hain, aakhri drop utha raha hoon!",
                        "Done! Collected " + done + "x " + targetName + ", picking up the final drop!",
                        "ہو گیا دوست! " + done + "x " + targetName + " جمع کر لیے، آخری ڈراپ اٹھا رہا ہوں!",
                        ZainMood.PROUD
                    );
                    pendingFinishAfterPickup = true;
                    targetPos = null;
                    breakTicks = 0;
                    return;
                } else if (done % 5 == 0) {
                    zain.sendLocalizedToOwner(
                        "Progress: " + done + "/" + targetCount + " " + targetName + " collect ho gaye!",
                        "Progress: " + done + "/" + targetCount + " " + targetName + " collected!",
                        "پیش رفت: " + done + "/" + targetCount + " " + targetName + " جمع ہو گئے!",
                        ZainMood.FOCUSED
                    );
                }
            }
            targetPos = null;
            breakTicks = 0;
        }
    }

    private void finishMiningTarget(ServerLevel sl) {
        ZainSavedData data = ZainSavedData.get(sl);
        data.clearGoalFailure("mine:" + zain.getRequestedMineTarget().toLowerCase());
        data.recordRoutineCompleted("MINING_GATHER", sl.getGameTime());
        zain.setAutonomousTaskActive(false);
        if (zain.isResumeBuildWhenGathered()) {
            com.zainai.building.BuildPlan plan = ZainSavedData.get(sl).getActiveBuildPlan();
            zain.setResumeBuildWhenGathered(false);
            if (plan != null && plan.isApproved() && !plan.isComplete()) {
                zain.setZainState(ZainState.BUILD);
                zain.setCurrentTask("Resuming " + plan.getName());
                zain.syncSnapshotToOwner();
                return;
            }
        }
        if (zain.isDeliverToOwnerAfterMine()) {
            zain.setZainState(ZainState.RETURN_TO_PLAYER);
            zain.setCurrentTask("Returning to deliver " + zain.getDeliverQuery().replace('_', ' '));
            zain.syncSnapshotToOwner();
            return;
        }
        zain.setZainState(ZainState.FOLLOW);
        zain.syncSnapshotToOwner();
    }

    private BlockPos findBestBlock(ServerLevel level, BlockPos center, String query, long gameTime) {
        int r = ZainConfig.COMMON.scanRadiusBlocks.get();
        ZainSavedData data = ZainSavedData.get(level);
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -6; dy <= 6; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (zain.getCooldowns().isPositionBlocked(pos, gameTime)) continue;
                    if (data.isNearDangerSpot(pos, 4.0)) continue;
                    if (ZainTeamworkCoordinator.isTooCloseToOwnerWork(zain.getOwnerPlayer(), pos)) continue;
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
        if (q.equals("oak_log") || q.equals("oak_wood")) return id.equals("oak_log") || id.equals("oak_wood");
        if (q.equals("spruce_log") || q.equals("spruce_wood")) return id.equals("spruce_log") || id.equals("spruce_wood");
        if (q.equals("birch_log") || q.equals("birch_wood")) return id.equals("birch_log") || id.equals("birch_wood");
        if (q.contains("wood") || q.contains("log") || q.contains("tree") || q.contains("لکڑی")) {
            return state.is(BlockTags.LOGS);
        }
        if (q.contains("coal") || q.contains("کوئلہ")) return id.contains("coal_ore");
        if (q.contains("iron") || q.contains("لوہا")) return id.contains("iron_ore");
        if (q.contains("gold") || q.contains("سونا")) return id.contains("gold_ore");
        if (q.contains("diamond") || q.contains("ہیرا")) return id.contains("diamond_ore");
        if (q.contains("copper")) return id.contains("copper_ore");
        if (q.contains("redstone")) return id.contains("redstone_ore");
        if (q.contains("lapis")) return id.contains("lapis_ore");
        if (q.contains("emerald")) return id.contains("emerald_ore");
        if (q.contains("clay")) return state.is(Blocks.CLAY);
        if (q.contains("stone") || q.contains("cobble") || q.contains("پتھر")) {
            return state.is(Blocks.STONE) || state.is(Blocks.COBBLESTONE) || state.is(Blocks.DEEPSLATE);
        }
        if (q.contains("dirt") || q.contains("grass") || q.contains("mitti")) {
            return state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.PODZOL);
        }
        if (q.contains("sand") || q.contains("ret")) {
            return state.is(Blocks.SAND) || state.is(Blocks.RED_SAND);
        }
        if (q.contains("gravel")) {
            return state.is(Blocks.GRAVEL);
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

    private String toolKindForBlock(BlockState state) {
        if (state.is(BlockTags.LOGS) || state.is(BlockTags.MINEABLE_WITH_AXE)) return "axe";
        if (state.is(BlockTags.MINEABLE_WITH_SHOVEL)) return "shovel";
        if (state.is(BlockTags.MINEABLE_WITH_HOE)) return "hoe";
        return "pickaxe";
    }

    private boolean isAdjacentToLava(ServerLevel level, BlockPos pos) {
        for (Direction dir : Direction.values()) {
            if (level.getBlockState(pos.relative(dir)).is(Blocks.LAVA)) return true;
        }
        return false;
    }
}
