package com.zainai.entity.ai;

import com.zainai.area.AreaBlockOp;
import com.zainai.area.AreaTask;
import com.zainai.area.AreaTaskController;
import com.zainai.area.AreaTaskPlanner;
import com.zainai.area.AreaTaskType;
import com.zainai.area.AreaUndoRecord;
import com.zainai.building.BlueprintParser;
import com.zainai.config.ZainConfig;
import com.zainai.data.SkillType;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.EnumSet;
import java.util.Map;

/**
 * Executes confirmed Builder Wand AreaTasks physically in Minecraft:
 * - Walks to each target block using real navigation (never teleports or instant-edits from afar).
 * - Checks backpack and base chests via ZainEconomyManager/ZainInventoryManager before placing.
 * - Never destroys protected structures unless explicitly approved by the owner.
 * - Respects maxAreaOpsPerTick and handles unloaded chunks safely.
 * - Saves exact progress cursor after operations so pause/resume and restarts work seamlessly.
 */
public class ZainAreaWorkGoal extends Goal {
    private final ZainEntity zain;
    private int opCooldown = 0;
    private int syncTicker = 0;
    private BlockPos fetchingChestPos = null;
    private Item fetchingItem = null;
    private int fetchingNeed = 0;
    private String lastMissingNotice = "";
    private int stuckWalkTicks = 0;
    private BlockPos lastWalkTarget = null;
    private AreaUndoRecord activeUndoRecord = null;
    private String activeUndoTaskId = "";

    public ZainAreaWorkGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!(zain.level() instanceof ServerLevel sl)) return false;
        AreaTask task = ZainSavedData.get(sl).getActiveAreaTask();
        if (task == null || task.getStatus() != AreaTask.Status.ACTIVE || task.isComplete()) return false;
        if (!sl.dimension().location().toString().equals(task.getDimensionId())) return false;
        return com.zainai.brain.ZainUnifiedBrainEngine.isAuthorizedFor(zain.getUUID(), "area", 68, sl.getGameTime());
    }

    @Override
    public boolean canContinueToUse() {
        return canUse();
    }

    @Override
    public void start() {
        if (zain.level() instanceof ServerLevel sl) {
            AreaTask task = ZainSavedData.get(sl).getActiveAreaTask();
            String label = task != null ? task.getTaskType().name() : "area";
            com.zainai.brain.ZainUnifiedBrainEngine.authorizeExecution(
                zain.getUUID(), "area", 68, "area:" + label, label, "complete area task", sl.getGameTime(), 1200);
        }
    }

    @Override
    public void stop() {
        if (zain.level() instanceof ServerLevel sl) {
            com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "area", sl.getGameTime(), "area work stopped");
        }
        fetchingChestPos = null;
        fetchingItem = null;
        fetchingNeed = 0;
        stuckWalkTicks = 0;
        lastWalkTarget = null;
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        ZainSavedData data = ZainSavedData.get(sl);
        AreaTask task = data.getActiveAreaTask();
        if (task == null || task.getStatus() != AreaTask.Status.ACTIVE) return;

        if (task.isComplete()) {
            finishTask(sl, data, task);
            return;
        }

        // If currently walking to a remembered chest to fetch missing placement materials
        if (fetchingChestPos != null && fetchingItem != null) {
            handleChestFetch(sl, data, task);
            return;
        }

        if (opCooldown > 0) {
            opCooldown--;
            return;
        }

        int maxPerTick = 2;
        try {
            maxPerTick = ZainConfig.COMMON.maxAreaOpsPerTick.get();
        } catch (IllegalStateException ignored) {}

        int doneThisCycle = 0;
        String dimId = sl.dimension().location().toString();

        while (doneThisCycle < maxPerTick && !task.isComplete()) {
            AreaBlockOp op = task.peekNextOp();
            if (op == null) break;
            BlockPos pos = op.toBlockPos();

            // Strict safety: never touch outside the exact selected box
            if (!task.getSelection().contains(dimId, pos) && !isDigDepthValid(task, sl, pos)) {
                task.advanceCursor();
                data.setDirty();
                continue;
            }

            // Never force-load unloaded chunks
            if (!sl.hasChunkAt(pos)) {
                zain.getNavigation().moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 1.15D);
                zain.setCurrentTask("Waiting for chunk near " + pos.toShortString());
                opCooldown = 20;
                return;
            }

            // Walk physically within working range (6 blocks)
            double distSq = zain.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
            if (distSq > 36.0D) {
                zain.getNavigation().moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 1.25D);
                zain.setCurrentTask("Walking to " + task.getShortTaskTitle() + " (" + task.getCursor() + "/" + task.getTotalOps() + ")");
                if (pos.equals(lastWalkTarget)) {
                    stuckWalkTicks++;
                } else {
                    lastWalkTarget = pos;
                    stuckWalkTicks = 0;
                }
                if (stuckWalkTicks > 100 && distSq > 49.0D) {
                    // Gently nudge closer to ground edge only if pathfinding genuinely got stuck on terrain
                    zain.getNavigation().stop();
                    stuckWalkTicks = 0;
                    opCooldown = 25;
                    return;
                }
                return;
            }
            stuckWalkTicks = 0;
            lastWalkTarget = null;

            zain.getLookControl().setLookAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
            BlockState existing = sl.getBlockState(pos);

            // Hard protection guard on every single operation
            if (op.getAction() == AreaBlockOp.Action.REMOVE) {
                if (!existing.isAir()) {
                    if (AreaTaskPlanner.isUnbreakable(existing, sl, pos)) {
                        task.advanceCursor();
                        data.setDirty();
                        continue;
                    }
                    if (!task.isProtectedOverlapConfirmed() && data.isProtectedFromAreaEdit(dimId, pos)) {
                        task.incrementSkippedProtected();
                        task.advanceCursor();
                        data.setDirty();
                        continue;
                    }
                    String toolHint = existing.getBlock().getDescriptionId();
                    ZainInventoryManager.equipBestToolForMineTarget(zain, toolHint);
                    recordUndoSnapshot(task, dimId, pos, existing);
                    Block.dropResources(existing, sl, pos, sl.getBlockEntity(pos), zain, zain.getMainHandItem().copy());
                    sl.destroyBlock(pos, false, zain);
                    zain.swing(InteractionHand.MAIN_HAND);
                    task.incrementRemovedDone();
                    zain.awardSkillXp(SkillType.MINING, 2, "area excavation");
                }
            } else {
                Block targetBlock = BlueprintParser.resolveBlock(op.getBlockId());
                if (existing.getBlock() != targetBlock) {
                    if (!task.isProtectedOverlapConfirmed() && data.isProtectedFromAreaEdit(dimId, pos)) {
                        task.incrementSkippedProtected();
                        task.advanceCursor();
                        data.setDirty();
                        continue;
                    }
                    Item neededItem = targetBlock.asItem();
                    boolean strict = true;
                    try {
                        strict = ZainConfig.COMMON.strictSurvivalBuilding.get();
                    } catch (IllegalStateException ignored) {}

                    if (neededItem != null && neededItem != Items.AIR) {
                        boolean consumed = ZainInventoryManager.consumeItem(zain.getBackpack(), neededItem, 1);
                        if (!consumed && strict) {
                            // Try pulling from known base storage chests before pausing!
                            String itemKey = AreaTask.shortBlock(op.getBlockId());
                            int needTotal = countRemainingMaterial(task, op.getBlockId(), neededItem);
                            BlockPos chestPos = findChestWithBlock(sl, data, neededItem, itemKey);
                            if (chestPos != null) {
                                fetchingChestPos = chestPos;
                                fetchingItem = neededItem;
                                fetchingNeed = Math.min(64, Math.max(1, needTotal));
                                zain.setCurrentTask("Fetching " + itemKey + " from chest");
                                task.setMissingSummary("Fetching " + fetchingNeed + "x " + itemKey);
                                syncOwner(sl);
                                return;
                            }

                            task.setMissingSummary("Need " + needTotal + "x " + itemKey);
                            zain.setCurrentTask("Waiting for " + needTotal + "x " + itemKey);
                            if (!itemKey.equals(lastMissingNotice)) {
                                lastMissingNotice = itemKey;
                                ServerPlayer owner = findOwner(sl, data);
                                if (owner != null) {
                                    zain.sendLocalizedToOwner(
                                        "Area task ke liye " + needTotal + "x " + itemKey + " chahiye! (Bag + known chests check kar liye). Saman de do ya chest mein rakh do.",
                                        "Missing " + needTotal + "x " + itemKey + " for " + task.getShortTaskTitle() + " (checked backpack & known chests). Please supply it or place in a base chest!",
                                        "ایریا ٹاسک کے لیے " + needTotal + "x " + itemKey + " چاہیے! بیگ اور چیسٹ چیک کر لیے۔",
                                        ZainMood.CAUTIOUS
                                    );
                                }
                                syncOwner(sl);
                            }
                            opCooldown = 60;
                            return;
                        }
                    }

                    lastMissingNotice = "";
                    task.setMissingSummary("");
                    BlockState placed = BlueprintParser.resolveState(op.getBlockId());
                    if (!existing.isAir() && !existing.canBeReplaced()) {
                        if (AreaTaskPlanner.isUnbreakable(existing, sl, pos)) {
                            task.advanceCursor();
                            data.setDirty();
                            continue;
                        }
                        Block.dropResources(existing, sl, pos, sl.getBlockEntity(pos), zain, zain.getMainHandItem().copy());
                        sl.destroyBlock(pos, false, zain);
                    }
                    recordUndoSnapshot(task, dimId, pos, existing);
                    sl.setBlockAndUpdate(pos, placed);
                    // Verify real placement
                    if (sl.getBlockState(pos).getBlock() == targetBlock) {
                        SoundType st = placed.getSoundType(sl, pos, zain);
                        sl.playSound(null, pos, st.getPlaceSound(), SoundSource.BLOCKS, 0.65F, 1.0F);
                        zain.swing(InteractionHand.MAIN_HAND);
                        task.incrementPlacedDone();
                        ZainEconomyManager.recordConsumedCategory(sl, "build_blocks", 1);
                        zain.awardSkillXp(SkillType.BUILDING, 2, "area placement");
                    }
                }
            }

            task.advanceCursor();
            data.setDirty();
            doneThisCycle++;
            zain.setCurrentTask(task.getShortTaskTitle() + " (" + task.getCursor() + "/" + task.getTotalOps() + ")");
        }

        if (task.isComplete()) {
            finishTask(sl, data, task);
            return;
        }

        if (++syncTicker >= 10) {
            syncTicker = 0;
            syncOwner(sl);
        }
        opCooldown = Math.max(2, zain.getSkills().buildCooldownTicks());
    }

    private boolean isDigDepthValid(AreaTask task, ServerLevel sl, BlockPos pos) {
        if (task.getTaskType() != com.zainai.area.AreaTaskType.DIG_DEPTH) return false;
        int minX = task.getSelection().getMinX(), maxX = task.getSelection().getMaxX();
        int minZ = task.getSelection().getMinZ(), maxZ = task.getSelection().getMaxZ();
        int topY = task.getSelection().getMaxY();
        int bottomY = Math.max(sl.getMinBuildHeight(), task.getTargetY());
        return pos.getX() >= minX && pos.getX() <= maxX
            && pos.getZ() >= minZ && pos.getZ() <= maxZ
            && pos.getY() >= bottomY && pos.getY() <= topY;
    }

    private void handleChestFetch(ServerLevel sl, ZainSavedData data, AreaTask task) {
        BlockPos chest = fetchingChestPos;
        if (!sl.hasChunkAt(chest)) {
            fetchingChestPos = null;
            fetchingItem = null;
            return;
        }
        double distSq = zain.distanceToSqr(chest.getX() + 0.5, chest.getY() + 0.5, chest.getZ() + 0.5);
        if (distSq > 16.0D) {
            zain.getNavigation().moveTo(chest.getX() + 0.5, chest.getY(), chest.getZ() + 0.5, 1.25D);
            return;
        }
        int pulled = ZainInventoryManager.openAndRetrieveItem(zain, sl, chest, fetchingItem, fetchingNeed);
        if (pulled > 0) {
            data.markStorageDirty();
            lastMissingNotice = "";
            task.setMissingSummary("");
        }
        fetchingChestPos = null;
        fetchingItem = null;
        fetchingNeed = 0;
        opCooldown = 8;
        syncOwner(sl);
    }

    private BlockPos findChestWithBlock(ServerLevel sl, ZainSavedData data, Item item, String itemKey) {
        ZainEconomyManager.auditAllBaseStorage(zain, sl, false);
        for (BlockPos pos : data.getAllUniqueIndexedChests()) {
            if (!sl.hasChunkAt(pos)) continue;
            if (pos.distSqr(zain.blockPosition()) > 48.0D * 48.0D) continue;
            Map<String, Integer> counts = data.getStorageItemCounts(pos);
            if (counts.getOrDefault(itemKey.toLowerCase(java.util.Locale.ROOT), 0) > 0) {
                return pos;
            }
            var container = ZainBlockInteractHelper.resolveContainer(sl, pos);
            if (container != null && ZainInventoryManager.containerHasItem(container, item)) {
                return pos;
            }
        }
        BlockPos nearest = ZainInventoryManager.findNearestStorageContainer(sl, zain.blockPosition(), 16,
            c -> ZainInventoryManager.containerHasItem(c, item));
        return nearest;
    }

    private int countRemainingMaterial(AreaTask task, String blockId, Item item) {
        int needed = 0;
        var ops = task.getOps();
        for (int i = task.getCursor(); i < ops.size(); i++) {
            AreaBlockOp op = ops.get(i);
            if (op.getAction() == AreaBlockOp.Action.PLACE && blockId.equals(op.getBlockId())) {
                needed++;
            }
        }
        int have = ZainInventoryManager.countItem(zain.getBackpack(), item);
        return Math.max(1, needed - have);
    }

    private void finishTask(ServerLevel sl, ZainSavedData data, AreaTask task) {
        task.setStatus(AreaTask.Status.COMPLETED);
        task.setMissingSummary("");
        int removed = task.getBlocksRemovedDone();
        int placed = task.getBlocksPlacedDone();
        int skippedProt = task.getBlocksSkippedProtected();
        String title = task.getShortTaskTitle();

        // Real verification summary against finished world blocks
        int verifiedMatches = 0;
        int checked = 0;
        for (AreaBlockOp op : task.getOps()) {
            BlockPos p = op.toBlockPos();
            if (!sl.hasChunkAt(p)) continue;
            checked++;
            BlockState st = sl.getBlockState(p);
            if (op.getAction() == AreaBlockOp.Action.REMOVE) {
                if (st.isAir()) verifiedMatches++;
            } else {
                if (st.getBlock() == BlueprintParser.resolveBlock(op.getBlockId())) verifiedMatches++;
            }
        }

        // Smart task memory: remember the last completed task for this saved area preset
        String pName = task.getPresetName();
        if (pName != null && !pName.isBlank()) {
            com.zainai.area.SavedAreaPreset preset = data.findAreaPresetExact(pName);
            if (preset != null) {
                preset.recordTask(task.getShortTaskTitle().replace(pName + ": ", "")
                    + " (rm:" + removed + ", pl:" + placed + ")");
                data.setDirty();
            }
        }

        // Save captured undo snapshot (skip when running an undo restore itself)
        if (task.getTaskType() != AreaTaskType.UNDO_RESTORE
            && activeUndoRecord != null
            && task.getId().equals(activeUndoTaskId)
            && !activeUndoRecord.isEmpty()) {
            data.pushAreaUndo(activeUndoRecord);
        }
        activeUndoRecord = null;
        activeUndoTaskId = "";

        data.setActiveAreaTask(null);

        // Auto-advance sequential area task queue if another task is waiting
        AreaTask nextQueued = data.pollNextQueuedAreaTask();
        String queueNote = "";
        if (nextQueued != null) {
            nextQueued.setConfirmed(true);
            nextQueued.setStatus(AreaTask.Status.ACTIVE);
            data.setActiveAreaTask(nextQueued);
            queueNote = " | Starting queued: " + nextQueued.getShortTaskTitle();
            zain.setCurrentTask(nextQueued.getShortTaskTitle());
        } else {
            zain.setCurrentTask("Ready for adventure");
        }

        zain.setMood(ZainMood.PROUD);
        zain.addFriendship(3);

        String protPart = skippedProt > 0 ? " (protected skipped: " + skippedProt + ")" : "";
        zain.sendLocalizedToOwner(
            "Area task complete: " + title + "! Removed: " + removed + ", Placed: " + placed
                + ", Verified: " + verifiedMatches + "/" + checked + protPart + queueNote,
            "Completed " + title + "! Removed: " + removed + ", Placed: " + placed
                + ", Verified: " + verifiedMatches + "/" + checked + protPart + queueNote,
            title + " مکمل! ہٹائے گئے: " + removed + "، رکھے گئے: " + placed + protPart + queueNote,
            ZainMood.PROUD
        );
        syncOwner(sl);
    }

    private void recordUndoSnapshot(AreaTask task, String dimId, BlockPos pos, BlockState priorState) {
        if (task == null || task.getTaskType() == AreaTaskType.UNDO_RESTORE || priorState == null) return;
        if (activeUndoRecord == null || !task.getId().equals(activeUndoTaskId)) {
            activeUndoRecord = new AreaUndoRecord(task.getShortTaskTitle(), dimId);
            activeUndoTaskId = task.getId();
        }
        ResourceLocation key = BuiltInRegistries.BLOCK.getKey(priorState.getBlock());
        activeUndoRecord.record(pos, key == null ? "minecraft:air" : key.toString());
    }

    private void syncOwner(ServerLevel sl) {
        ZainSavedData data = ZainSavedData.get(sl);
        ServerPlayer owner = findOwner(sl, data);
        if (owner != null) {
            AreaTaskController.syncToPlayer(owner);
        }
    }

    private ServerPlayer findOwner(ServerLevel sl, ZainSavedData data) {
        if (data.getOwnerUuid() != null) {
            ServerPlayer sp = sl.getServer().getPlayerList().getPlayer(data.getOwnerUuid());
            if (sp != null) return sp;
        }
        return sl.getServer().getPlayerList().getPlayers().isEmpty()
            ? null : sl.getServer().getPlayerList().getPlayers().get(0);
    }
}
