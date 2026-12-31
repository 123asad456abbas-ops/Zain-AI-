package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.SkillType;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SmokerBlockEntity;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Real Furnace Smelting & Physical Chest Storage/Fetch Goal (Fire-and-Forget):
 * - Executes player-ordered chest tasks first (fetch item from chest/base & deliver to player,
 *   deposit surplus resources, retrieve tools/weapons/armor & equip).
 * - Loads raw ores/food into a FREE furnace with exact fuel once, tracks its finish time,
 *   and immediately leaves so Zain stays busy on other survival tasks instead of hovering.
 * - Returns ONLY when smelting is complete to collect all finished output in a single trip
 *   (even if Zain no longer carries raw ores or fuel).
 * - Autonomously deposits surplus stacks when backpack fills up (skipping full chests!) and
 *   restocks low food/torches/cobblestone from nearby containers.
 */
public class ZainSmeltAndStoreGoal extends Goal {
    private static final Set<Item> SMELTABLES = Set.of(
        Items.RAW_IRON, Items.RAW_GOLD, Items.RAW_COPPER,
        Items.BEEF, Items.PORKCHOP, Items.CHICKEN, Items.MUTTON,
        Items.POTATO, Items.COD, Items.SALMON, Items.COBBLESTONE
    );

    private static final long REGULAR_COOK_TICKS = 200L;
    private static final long FAST_COOK_TICKS = 100L;
    private static final long COAL_BURN_TICKS = 1600L;
    private static final long FINISH_SAFETY_BUFFER_TICKS = 20L;
    private static final double READY_PICKUP_RANGE_SQ = 96.0 * 96.0;

    private final ZainEntity zain;
    private final Map<BlockPos, Long> furnaceIgnoreUntil = new HashMap<>();
    private BlockPos targetFurnacePos = null;
    private boolean targetIsPickup = false;
    private int scanCooldown = 0;
    private int taskTimeoutTicks = 0;
    private boolean deliveringToOwner = false;
    private boolean activeAutonomousAction = false;
    private int autonomousTimeoutTicks = 0;
    private int pulledToDeliver = 0;

    public ZainSmeltAndStoreGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (zain.hasPendingChestTask()) return true;
        boolean explicitSmelt = zain.getZainState() == ZainState.CRAFT
            && "smelt".equalsIgnoreCase(zain.getRequestedCraftItem());
        if (explicitSmelt) return true;
        if (zain.getZainState() == ZainState.STAY || zain.getZainState() == ZainState.FIGHT) return false;
        if (scanCooldown > 0) {
            scanCooldown--;
            return false;
        }
        if (!(zain.level() instanceof ServerLevel sl)) return false;
        long now = sl.getGameTime();
        if (!com.zainai.brain.ZainUnifiedBrainEngine.isAuthorizedFor(zain.getUUID(), "smelt", 52, now)) {
            return false;
        }
        pruneStaleJobs(sl, now);

        // Always return to pick up finished smelting jobs even if not in autonomous mode or out of raw ores
        if (findReadyFurnaceToCollect(sl, now) != null) {
            return true;
        }

        if (!zain.isAutonomous() || zain.getZainState() == ZainState.FARM) return false;

        // Only claim MOVE/LOOK for loading if there is genuinely a FREE furnace nearby to load
        if (hasSmeltableWithFuel() && zain.getZainState() != ZainState.MINE) {
            if (findFreeNearbyFurnace(sl, zain.blockPosition(), now) != null) {
                return true;
            }
        }
        return ZainInventoryManager.countFilledSlots(zain.getBackpack()) >= 22 || needsEssentialRefill();
    }

    @Override
    public boolean canContinueToUse() {
        return zain.hasPendingChestTask() || deliveringToOwner || activeAutonomousAction;
    }

    @Override
    public void stop() {
        taskTimeoutTicks = 0;
        deliveringToOwner = false;
        activeAutonomousAction = false;
        autonomousTimeoutTicks = 0;
        pulledToDeliver = 0;
        targetFurnacePos = null;
        targetIsPickup = false;
        com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "smelt", zain.level().getGameTime(), "smelt/storage stopped");
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        long now = sl.getGameTime();
        pruneStaleJobs(sl, now);

        // Priority 1: Explicit player-ordered chest task (fetch / deposit / retrieve tools)
        if (zain.hasPendingChestTask() || deliveringToOwner) {
            com.zainai.brain.ZainUnifiedBrainEngine.authorizeExecution(
                zain.getUUID(), "smelt", 60, "chest:" + zain.getPendingChestMode(), "container", "complete chest request", now, 320);
            tickPendingChestTask(sl);
            return;
        }
        if (!com.zainai.brain.ZainUnifiedBrainEngine.isAuthorizedFor(zain.getUUID(), "smelt", 52, now)) {
            clearFurnaceActionAndLeave(40);
            return;
        }
        com.zainai.brain.ZainUnifiedBrainEngine.authorizeExecution(
            zain.getUUID(), "smelt", 52, "smelt:auto", "furnace/chest", "manage smelting & storage", now, 260);

        boolean explicitSmelt = zain.getZainState() == ZainState.CRAFT
            && "smelt".equalsIgnoreCase(zain.getRequestedCraftItem());
        if (activeAutonomousAction && ++autonomousTimeoutTicks > 220) {
            if (targetFurnacePos != null) {
                // Avoid spamming an unreachable furnace; go do other work for 20s first
                furnaceIgnoreUntil.put(targetFurnacePos.immutable(), now + 400L);
            }
            targetFurnacePos = null;
            targetIsPickup = false;
            activeAutonomousAction = false;
            autonomousTimeoutTicks = 0;
            scanCooldown = 80;
            return;
        }

        // Priority 2: Collect any finished furnace batch in ONE trip (never hover or re-check early)
        BlockPos pickupPos = (targetFurnacePos != null && targetIsPickup && sl.hasChunkAt(targetFurnacePos))
            ? targetFurnacePos
            : findReadyFurnaceToCollect(sl, now);
        if (pickupPos != null && !explicitSmelt) {
            double distSq = zain.distanceToSqr(pickupPos.getX() + 0.5, pickupPos.getY() + 0.5, pickupPos.getZ() + 0.5);
            if (distSq > 9.0) {
                targetFurnacePos = pickupPos;
                targetIsPickup = true;
                activeAutonomousAction = true;
                zain.getNavigation().moveTo(pickupPos.getX() + 0.5, pickupPos.getY(), pickupPos.getZ() + 0.5, 1.24D);
                zain.setCurrentTask("Collecting finished smelting batch");
                return;
            }
            zain.getNavigation().stop();
            collectFromFinishedFurnace(sl, pickupPos, sl.getBlockEntity(pickupPos), now);
            clearFurnaceActionAndLeave(60);
            return;
        }

        // Priority 3: Load a FREE idle furnace once, record finish time, and immediately leave to do other work
        if (hasSmeltableWithFuel() || explicitSmelt) {
            if (!hasSmeltableWithFuel()) {
                clearFurnaceActionAndLeave(60);
                if (explicitSmelt) {
                    zain.sendLocalizedToOwner(
                        "Smelt karne ke liye mere paas raw items ya coal/charcoal kam hai.",
                        "I'm missing smeltable items or coal/charcoal fuel right now.",
                        "پگھلانے کے لیے سامان یا ایندھن کم ہے۔",
                        ZainMood.CURIOUS
                    );
                    zain.setRequestedCraftItem("torch");
                    zain.setZainState(ZainState.FOLLOW);
                }
                return;
            }
            BlockPos freeFurnace = (targetFurnacePos != null && !targetIsPickup && sl.hasChunkAt(targetFurnacePos))
                ? targetFurnacePos
                : findFreeNearbyFurnace(sl, zain.blockPosition(), now);
            if (freeFurnace != null) {
                double distSq = zain.distanceToSqr(freeFurnace.getX() + 0.5, freeFurnace.getY() + 0.5, freeFurnace.getZ() + 0.5);
                if (distSq > 9.0) {
                    targetFurnacePos = freeFurnace;
                    targetIsPickup = false;
                    activeAutonomousAction = true;
                    zain.getNavigation().moveTo(freeFurnace.getX() + 0.5, freeFurnace.getY(), freeFurnace.getZ() + 0.5, 1.24D);
                    zain.setCurrentTask("Walking to free furnace");
                    return;
                }
                zain.getNavigation().stop();
                boolean started = loadFurnaceAndLeave(sl, freeFurnace, sl.getBlockEntity(freeFurnace), now, explicitSmelt);
                clearFurnaceActionAndLeave(started ? 40 : 80);
                if (explicitSmelt) {
                    zain.setRequestedCraftItem("torch");
                    zain.setZainState(ZainState.FOLLOW);
                }
                return;
            } else {
                // No free furnace right now (all busy cooking or missing) — leave immediately and do other work!
                clearFurnaceActionAndLeave(80);
                if (explicitSmelt) {
                    boolean hasBusy = zain.hasTrackedBusySmeltJob(currentDimId(sl), now);
                    if (hasBusy) {
                        zain.sendLocalizedToOwner(
                            "Paas wala furnace pehle se cooking kar raha hai — ready hone pe aake utha lunga, tab tak dusra kaam karta hoon!",
                            "The nearby furnace is already smelting — I'll grab it when ready and stay productive meanwhile!",
                            "قریب کی بھٹی پہلے سے چل رہی ہے — تیار ہونے پر اٹھا لوں گا، تب تک دوسرا کام کرتا ہوں!",
                            ZainMood.CURIOUS
                        );
                    } else {
                        zain.sendLocalizedToOwner(
                            "Paas koi khaali furnace nahi mila dost! Ek rakh do ya craft karne do.",
                            "I couldn't find a free nearby furnace!",
                            "قریب کوئی خالی بھٹی نہیں ملی!",
                            ZainMood.CURIOUS
                        );
                    }
                    zain.setRequestedCraftItem("torch");
                    zain.setZainState(ZainState.FOLLOW);
                }
                return;
            }
        }
        scanCooldown = 40;

        int scanRadius = Math.min(14, ZainConfig.COMMON.scanRadiusBlocks.get());

        // Autonomous surplus storage — picks smartest matching container and skips FULL containers!
        if (ZainInventoryManager.countFilledSlots(zain.getBackpack()) >= 22) {
            BlockPos chestPos = ZainEconomyManager.findBestStorageForDeposit(zain, sl, scanRadius);
            if (chestPos != null) {
                double distSq = zain.distanceToSqr(chestPos.getX() + 0.5, chestPos.getY() + 0.5, chestPos.getZ() + 0.5);
                if (distSq > 9.0) {
                    activeAutonomousAction = true;
                    zain.getNavigation().moveTo(chestPos.getX() + 0.5, chestPos.getY(), chestPos.getZ() + 0.5, 1.22D);
                    zain.setCurrentTask("Storing surplus items in container");
                    return;
                }
                activeAutonomousAction = false;
                autonomousTimeoutTicks = 0;
                int moved = ZainInventoryManager.openAndDepositSurplus(zain, sl, chestPos, 16);
                if (moved == 0) {
                    moved = ZainInventoryManager.openAndDepositSurplus(zain, sl, chestPos, 1);
                }
                if (moved > 0) {
                    String blockName = sl.getBlockState(chestPos).getBlock().getName().getString();
                    zain.setCurrentTask("Stored " + moved + " stack(s) in " + blockName);
                    zain.sendLocalizedToOwner(
                        "Extra saman (" + moved + " stack) paas wale " + blockName + " mein rakh diya!",
                        "Organized " + moved + " extra stack(s) into the nearby " + blockName + "!",
                        "اضافی سامان (" + moved + " اسٹیک) " + blockName + " میں رکھ دیا!",
                        ZainMood.CHEERFUL
                    );
                }
                return;
            }
        }

        // Autonomous essential restock from nearest chest with supplies
        if (needsEssentialRefill()) {
            BlockPos chestPos = ZainInventoryManager.findNearestStorageContainer(sl, zain.blockPosition(), scanRadius,
                c -> ZainInventoryManager.containerHasMatching(c, "food")
                    || ZainInventoryManager.containerHasItem(c, Items.TORCH)
                    || ZainInventoryManager.containerHasItem(c, Items.COBBLESTONE));
            if (chestPos != null) {
                double distSq = zain.distanceToSqr(chestPos.getX() + 0.5, chestPos.getY() + 0.5, chestPos.getZ() + 0.5);
                if (distSq > 9.0) {
                    activeAutonomousAction = true;
                    zain.getNavigation().moveTo(chestPos.getX() + 0.5, chestPos.getY(), chestPos.getZ() + 0.5, 1.22D);
                    zain.setCurrentTask("Restocking essentials from container");
                    return;
                }
                activeAutonomousAction = false;
                autonomousTimeoutTicks = 0;
                refillEssentialsFromContainer(sl, chestPos);
                return;
            }
        }
        activeAutonomousAction = false;
        autonomousTimeoutTicks = 0;
    }

    private void tickPendingChestTask(ServerLevel sl) {
        if (deliveringToOwner) {
            ServerPlayer owner = zain.getOwnerPlayer();
            if (owner == null || !owner.isAlive()) {
                deliveringToOwner = false;
                zain.clearPendingChestTask();
                return;
            }
            if (zain.distanceTo(owner) > 3.5 && ++taskTimeoutTicks < 240) {
                zain.getNavigation().moveTo(owner, 1.25D);
                zain.setCurrentTask("Bringing " + zain.getPendingChestQuery() + " to you");
                return;
            }
            String q = zain.getPendingChestQuery();
            int qty = Math.max(1, pulledToDeliver > 0 ? pulledToDeliver : zain.getPendingChestCount());
            deliveringToOwner = false;
            pulledToDeliver = 0;
            taskTimeoutTicks = 0;
            zain.clearPendingChestTask();
            zain.giveItemToOwner(owner, q, qty);
            zain.setZainState(ZainState.FOLLOW);
            return;
        }

        String mode = zain.getPendingChestMode();
        BlockPos pos = zain.getPendingChestPos();
        if (pos == null || !sl.hasChunkAt(pos)) {
            zain.clearPendingChestTask();
            return;
        }
        if (++taskTimeoutTicks > 260) {
            taskTimeoutTicks = 0;
            zain.clearPendingChestTask();
            zain.sendLocalizedToOwner(
                "Us chest tak pahunchne mein mushkil ho rahi hai — rasta block to nahi?",
                "I couldn't reach that chest in time — is the path blocked?",
                "اس چیسٹ تک پہنچنے میں مشکل ہو رہی ہے!",
                ZainMood.CAUTIOUS
            );
            return;
        }
        double distSq = zain.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        if (distSq > 12.25) {
            zain.getNavigation().moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 1.22D);
            zain.setCurrentTask("Walking to chest (" + mode.toLowerCase().replace('_', ' ') + ")");
            return;
        }

        zain.getNavigation().stop();
        String blockName = sl.getBlockState(pos).getBlock().getName().getString();
        switch (mode) {
            case "FETCH_FOR_PLAYER" -> {
                String q = zain.getPendingChestQuery();
                int want = Math.max(1, zain.getPendingChestCount());
                int pulled = ZainInventoryManager.openAndRetrieveMatching(zain, sl, pos, q, want);
                if (pulled > 0) {
                    deliveringToOwner = true;
                    pulledToDeliver = pulled;
                    taskTimeoutTicks = 0;
                    zain.setCurrentTask("Delivering " + pulled + "x " + q + " from " + blockName);
                    zain.sendLocalizedToOwner(
                        blockName + " khol kar " + pulled + "x " + q + " nikaal liya — le kar aa raha hoon!",
                        "Opened the " + blockName + " and grabbed " + pulled + "x " + q + " — bringing it to you!",
                        blockName + " سے " + pulled + "x " + q + " نکال لیا، لے کر آ رہا ہوں!",
                        ZainMood.CHEERFUL
                    );
                } else {
                    zain.clearPendingChestTask();
                    taskTimeoutTicks = 0;
                    zain.sendLocalizedToOwner(
                        blockName + " check kiya, usmein abhi " + q + " nahi mila.",
                        "Checked the " + blockName + ", couldn't find any " + q + " inside.",
                        blockName + " چیک کیا، اس میں " + q + " نہیں ملا۔",
                        ZainMood.CURIOUS
                    );
                }
            }
            case "DEPOSIT" -> {
                boolean quiet = zain.isAutonomousTaskActive();
                int moved = ZainInventoryManager.openAndDepositSurplus(zain, sl, pos, 1);
                zain.clearPendingChestTask();
                zain.setAutonomousTaskActive(false);
                taskTimeoutTicks = 0;
                if (moved > 0) {
                    if (!quiet) {
                        zain.sendLocalizedToOwner(
                            "Done dost! " + moved + " stack " + blockName + " mein rakh diye hain (tools/food/rares safe mere paas hain).",
                            "Done! Deposited " + moved + " stack(s) into the " + blockName + " (kept your tools, food, and rares).",
                            "ہو گیا! " + moved + " اسٹیک " + blockName + " میں رکھ دیے!",
                            ZainMood.PROUD
                        );
                    }
                    zain.setCurrentTask("Stored " + moved + " stack(s)");
                } else if (!quiet) {
                    zain.sendLocalizedToOwner(
                        "Deposit karne ke liye koi extra stack nahi tha ya " + blockName + " full hai.",
                        "Nothing surplus to deposit or the " + blockName + " is full.",
                        "رکھنے کے لیے کوئی اضافی سامان نہیں تھا یا چیسٹ بھرا ہوا ہے۔",
                        ZainMood.CURIOUS
                    );
                }
            }
            case "RETRIEVE_TOOLS" -> {
                boolean quiet = zain.isAutonomousTaskActive();
                int pulled = ZainInventoryManager.openAndRetrieveTools(zain, sl, pos);
                zain.clearPendingChestTask();
                zain.setAutonomousTaskActive(false);
                taskTimeoutTicks = 0;
                if (pulled > 0) {
                    com.zainai.data.ZainSavedData.get(sl).clearGoalFailure("chest_tools");
                    if (!quiet) {
                        zain.sendLocalizedToOwner(
                            blockName + " se " + pulled + " tool/armor/weapon nikaal kar pehn liye hain!",
                            "Retrieved and equipped " + pulled + " tool(s)/armor/weapon(s) from the " + blockName + "!",
                            blockName + " سے " + pulled + " آلات/آرمر پہن لیے!",
                            ZainMood.PROUD
                        );
                    }
                    zain.setCurrentTask("Equipped gear from " + blockName);
                } else {
                    com.zainai.data.ZainSavedData.get(sl).recordGoalFailure("chest_tools");
                    if (!quiet) {
                        zain.sendLocalizedToOwner(
                            blockName + " mein mere current gear se behtar tool ya armor nahi mila.",
                            "No better tools or armor found inside the " + blockName + ".",
                            blockName + " میں میرے پاس موجود سامان سے بہتر کچھ نہیں ملا۔",
                            ZainMood.CURIOUS
                        );
                    }
                }
            }
            default -> {
                zain.clearPendingChestTask();
                zain.setAutonomousTaskActive(false);
            }
        }
        zain.syncSnapshotToOwner();
    }

    private void clearFurnaceActionAndLeave(int nextCooldown) {
        activeAutonomousAction = false;
        autonomousTimeoutTicks = 0;
        targetFurnacePos = null;
        targetIsPickup = false;
        scanCooldown = nextCooldown;
        com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "smelt", zain.level().getGameTime(), "furnace visit finished");
    }

    private String currentDimId(ServerLevel sl) {
        return sl.dimension().location().toString();
    }

    private long cookTicksPerItem(AbstractFurnaceBlockEntity furnace) {
        return (furnace instanceof BlastFurnaceBlockEntity || furnace instanceof SmokerBlockEntity)
            ? FAST_COOK_TICKS
            : REGULAR_COOK_TICKS;
    }

    private void pruneStaleJobs(ServerLevel sl, long now) {
        furnaceIgnoreUntil.entrySet().removeIf(e -> now >= e.getValue());
        String dim = currentDimId(sl);
        Iterator<Map.Entry<BlockPos, ZainEntity.ActiveSmeltJob>> it = zain.getActiveSmeltJobs().entrySet().iterator();
        while (it.hasNext()) {
            ZainEntity.ActiveSmeltJob job = it.next().getValue();
            if (!dim.equals(job.dimensionId())) continue;
            if (!sl.hasChunkAt(job.pos())) continue;
            if (!ZainBlockInteractHelper.isFurnace(sl.getBlockEntity(job.pos()))) {
                it.remove();
            }
        }
    }

    private boolean isFurnaceIgnored(BlockPos pos, long now) {
        Long until = furnaceIgnoreUntil.get(pos);
        return until != null && now < until;
    }

    private BlockPos findReadyFurnaceToCollect(ServerLevel sl, long now) {
        String dim = currentDimId(sl);
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        BlockPos self = zain.blockPosition();
        for (ZainEntity.ActiveSmeltJob job : zain.getActiveSmeltJobs().values()) {
            if (!dim.equals(job.dimensionId())) continue;
            if (now < job.readyAtGameTime()) continue;
            BlockPos pos = job.pos();
            if (isFurnaceIgnored(pos, now)) continue;
            if (!sl.hasChunkAt(pos)) continue;
            double d = self.distSqr(pos);
            if (d > READY_PICKUP_RANGE_SQ) continue;
            if (zain.getZainState() == ZainState.MINE && d > 20.0 * 20.0) continue;
            if (d < bestDistSq) {
                bestDistSq = d;
                best = pos;
            }
        }
        if (best != null) return best;

        // Also catch any finished furnace left nearby with empty input and waiting output (e.g. after restart)
        int r = Math.min(12, ZainConfig.COMMON.scanRadiusBlocks.get());
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos pos = self.offset(dx, dy, dz);
                    if (isFurnaceIgnored(pos, now) || !sl.hasChunkAt(pos)) continue;
                    BlockEntity be = sl.getBlockEntity(pos);
                    if (!(be instanceof AbstractFurnaceBlockEntity furnace)) continue;
                    ZainEntity.ActiveSmeltJob tracked = zain.getActiveSmeltJobs().get(pos);
                    if (tracked != null && now < tracked.readyAtGameTime()) continue;
                    if (furnace.getItem(0).isEmpty() && !furnace.getItem(2).isEmpty()) {
                        double d = self.distSqr(pos);
                        if (d < bestDistSq) {
                            bestDistSq = d;
                            best = pos.immutable();
                        }
                    }
                }
            }
        }
        return best;
    }

    /** Safely transfers as much of a furnace output stack as fits in Zain's backpack without duplicating items. */
    private int collectOutputSafely(ServerLevel sl, AbstractFurnaceBlockEntity furnace, SimpleContainer inv, String[] outNameRef) {
        ItemStack out = furnace.getItem(2);
        if (out.isEmpty()) return 0;
        int initialCount = out.getCount();
        ItemStack copyForLog = out.copy();
        String itemName = out.getHoverName().getString();
        ItemStack leftover = inv.addItem(out.copy());
        int moved = initialCount - leftover.getCount();
        if (moved > 0) {
            furnace.setItem(2, leftover.isEmpty() ? ItemStack.EMPTY : leftover);
            copyForLog.setCount(moved);
            ZainEconomyManager.recordProducedStack(sl, copyForLog);
            inv.setChanged();
            if (outNameRef != null && outNameRef.length > 0) outNameRef[0] = itemName;
        }
        return moved;
    }

    private void collectFromFinishedFurnace(ServerLevel sl, BlockPos pos, BlockEntity be, long now) {
        if (!(be instanceof AbstractFurnaceBlockEntity furnace)) {
            zain.removeSmeltJob(pos);
            return;
        }
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, true);
        SimpleContainer inv = zain.getBackpack();
        String[] nameRef = new String[] { "item" };
        int moved = collectOutputSafely(sl, furnace, inv, nameRef);
        boolean outputLeft = !furnace.getItem(2).isEmpty();
        ItemStack remainingIn = furnace.getItem(0);
        ItemStack remainingFuel = furnace.getItem(1);

        if (moved > 0) {
            zain.awardSkillXp(SkillType.CRAFTING, 10, "collected smelted items");
            zain.setMood(ZainMood.CHEERFUL);
        }

        if (!remainingIn.isEmpty()) {
            long perItem = cookTicksPerItem(furnace);
            String label = remainingIn.getHoverName().getString();
            if (remainingFuel.isEmpty()) {
                int addedFuel = loadFuelIntoFurnace(sl, furnace, inv, remainingIn.getCount(), perItem);
                if (addedFuel > 0) {
                    long finishAt = now + remainingIn.getCount() * perItem + FINISH_SAFETY_BUFFER_TICKS;
                    zain.registerSmeltJob(pos, currentDimId(sl), finishAt, remainingIn.getCount(), label);
                    zain.setCurrentTask("Refueled furnace & leaving to work");
                } else {
                    // Out of fuel — back off so Zain goes to gather coal instead of hovering at the furnace
                    zain.removeSmeltJob(pos);
                    furnaceIgnoreUntil.put(pos.immutable(), now + 600L);
                    zain.setCurrentTask("Need fuel to finish smelting");
                }
            } else {
                // Still actively cooking (e.g. chunk was unloaded earlier) — reschedule and leave immediately
                long finishAt = now + Math.max(60L, remainingIn.getCount() * perItem + FINISH_SAFETY_BUFFER_TICKS);
                zain.registerSmeltJob(pos, currentDimId(sl), finishAt, remainingIn.getCount(), label);
                zain.setCurrentTask("Smelting still running — continuing other work");
            }
        } else {
            if (outputLeft) {
                // Backpack full — step away and deposit surplus before retrying pickup
                furnaceIgnoreUntil.put(pos.immutable(), now + 200L);
                zain.setCurrentTask("Backpack full — storing items before furnace pickup");
            } else {
                zain.removeSmeltJob(pos);
                zain.setCurrentTask("Collected " + moved + "x " + nameRef[0]);
            }
            if (moved > 0) {
                zain.sendWithVerbosity("alert",
                    "Furnace ready tha — " + moved + "x " + nameRef[0] + " ek baar mein utha liya!",
                    "Smelting finished — picked up " + moved + "x " + nameRef[0] + " in one trip!",
                    "بھٹی تیار تھی — " + moved + "x " + nameRef[0] + " ایک ہی بار میں اٹھا لیا!",
                    ZainMood.PROUD
                );
            }
        }
        furnace.setChanged();
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, false);
    }

    private boolean loadFurnaceAndLeave(ServerLevel sl, BlockPos pos, BlockEntity be, long now, boolean explicitSmelt) {
        if (!(be instanceof AbstractFurnaceBlockEntity furnace)) return false;
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, true);
        SimpleContainer inv = zain.getBackpack();

        // Collect any leftover finished output sitting in slot 2 first
        int preCollected = collectOutputSafely(sl, furnace, inv, null);

        // If another player/process filled slot 0 while Zain walked over, don't disturb it!
        if (!furnace.getItem(0).isEmpty()) {
            furnace.setChanged();
            ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, false);
            furnaceIgnoreUntil.put(pos.immutable(), now + 200L);
            return false;
        }

        ItemStack loadedStack = ItemStack.EMPTY;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && isCompatibleForFurnace(furnace, st.getItem())) {
                loadedStack = st.copy();
                furnace.setItem(0, loadedStack.copy());
                inv.setItem(i, ItemStack.EMPTY);
                break;
            }
        }
        if (loadedStack.isEmpty()) {
            furnace.setChanged();
            ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, false);
            furnaceIgnoreUntil.put(pos.immutable(), now + 200L);
            return false;
        }

        long perItem = cookTicksPerItem(furnace);
        int loadedCount = loadedStack.getCount();
        String loadedName = loadedStack.getHoverName().getString();
        int fuelAvailable = furnace.getItem(1).getCount();
        if (fuelAvailable == 0) {
            fuelAvailable = loadFuelIntoFurnace(sl, furnace, inv, loadedCount, perItem);
        } else {
            int neededFuel = (int) Math.max(1L, (loadedCount * perItem + COAL_BURN_TICKS - 1L) / COAL_BURN_TICKS);
            Item existingFuelItem = furnace.getItem(1).getItem();
            if (fuelAvailable < neededFuel && (existingFuelItem == Items.COAL || existingFuelItem == Items.CHARCOAL)) {
                int extra = Math.min(neededFuel - fuelAvailable, ZainInventoryManager.countItem(inv, existingFuelItem));
                if (extra > 0) {
                    ZainInventoryManager.consumeItem(inv, existingFuelItem, extra);
                    ZainEconomyManager.recordConsumedCategory(sl, "fuel", extra);
                    furnace.getItem(1).grow(extra);
                    fuelAvailable += extra;
                }
            }
        }

        if (fuelAvailable <= 0) {
            // Never strand raw items in an unfueled furnace — refund back to backpack and gather fuel first
            ItemStack refundLeftover = inv.addItem(loadedStack.copy());
            furnace.setItem(0, refundLeftover.isEmpty() ? ItemStack.EMPTY : refundLeftover);
            furnace.setChanged();
            inv.setChanged();
            ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, false);
            furnaceIgnoreUntil.put(pos.immutable(), now + 600L);
            return false;
        }

        furnace.setChanged();
        inv.setChanged();
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, false);

        long durationTicks = loadedCount * perItem + FINISH_SAFETY_BUFFER_TICKS;
        long readyAt = now + durationTicks;
        zain.registerSmeltJob(pos, currentDimId(sl), readyAt, loadedCount, loadedName);
        long estSecs = Math.max(5L, Math.round(durationTicks / 20.0));
        zain.setCurrentTask("Smelting " + loadedCount + "x " + loadedName + " (away)");
        if (explicitSmelt || loadedCount >= 4 || preCollected > 0) {
            zain.sendWithVerbosity("alert",
                "Smelting pe rakh diya (" + loadedCount + "x " + loadedName + ") — ~" + estSecs + "s mein ready hoga, tab tak dusra kaam karta hoon!",
                "Loaded " + loadedCount + "x " + loadedName + " into the furnace (~" + estSecs + "s) — heading off to do other tasks until it's done!",
                loadedCount + "x " + loadedName + " بھٹی میں رکھ دیا (~" + estSecs + " سیکنڈ) — تیار ہونے تک دوسرا کام کرتا ہوں!",
                ZainMood.CHEERFUL
            );
        }
        return true;
    }

    private int loadFuelIntoFurnace(ServerLevel sl, AbstractFurnaceBlockEntity furnace, SimpleContainer inv, int itemCount, long perItem) {
        int neededFuel = (int) Math.max(1L, (itemCount * perItem + COAL_BURN_TICKS - 1L) / COAL_BURN_TICKS);
        Item[] fuels = { Items.COAL, Items.CHARCOAL };
        for (Item fuel : fuels) {
            int have = ZainInventoryManager.countItem(inv, fuel);
            if (have > 0) {
                int move = Math.min(neededFuel, have);
                ZainInventoryManager.consumeItem(inv, fuel, move);
                ZainEconomyManager.recordConsumedCategory(sl, "fuel", move);
                furnace.setItem(1, new ItemStack(fuel, move));
                return move;
            }
        }
        return 0;
    }

    private boolean isCompatibleForFurnace(AbstractFurnaceBlockEntity furnace, Item item) {
        if (!SMELTABLES.contains(item)) return false;
        boolean isBlast = furnace instanceof BlastFurnaceBlockEntity;
        boolean isSmoker = furnace instanceof SmokerBlockEntity;
        boolean isOre = item == Items.RAW_IRON || item == Items.RAW_GOLD || item == Items.RAW_COPPER;
        boolean isFood = item.isEdible();
        if (isBlast) return isOre;
        if (isSmoker) return isFood;
        return true;
    }

    private boolean hasCompatibleSmeltableFor(AbstractFurnaceBlockEntity furnace, SimpleContainer inv) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && isCompatibleForFurnace(furnace, st.getItem())) return true;
        }
        return false;
    }

    private void refillEssentialsFromContainer(ServerLevel sl, BlockPos pos) {
        Container container = ZainBlockInteractHelper.resolveContainer(sl, pos);
        if (container == null) return;
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, true);
        SimpleContainer inv = zain.getBackpack();
        int taken = 0;

        for (int c = 0; c < container.getContainerSize(); c++) {
            ItemStack cs = container.getItem(c);
            if (cs.isEmpty()) continue;

            int need = 0;
            if (cs.isEdible() && countEdibleItems(inv) < 4) {
                need = Math.min(8, cs.getCount());
            } else if (cs.is(Items.TORCH) && ZainInventoryManager.countItem(inv, Items.TORCH) < 4) {
                need = Math.min(12, cs.getCount());
            } else if (cs.is(Items.COBBLESTONE) && ZainInventoryManager.countItem(inv, Items.COBBLESTONE) < 8) {
                need = Math.min(24, cs.getCount());
            }
            if (need <= 0) continue;

            ItemStack pulled = cs.copy();
            pulled.setCount(need);
            ItemStack leftover = inv.addItem(pulled);
            int moved = need - leftover.getCount();
            if (moved > 0) {
                cs.shrink(moved);
                if (cs.isEmpty()) container.setItem(c, ItemStack.EMPTY);
                taken++;
            }
        }

        if (taken > 0) {
            container.setChanged();
            inv.setChanged();
        }
        ZainEconomyManager.indexContainer(sl, pos, container);
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, false);
        if (taken > 0) {
            String blockName = sl.getBlockState(pos).getBlock().getName().getString();
            zain.setCurrentTask("Restocked supplies from " + blockName);
            zain.sendLocalizedToOwner(
                blockName + " se thora khana/torches/cobble refill kar liya!",
                "Restocked a few essentials from the nearby " + blockName + "!",
                blockName + " سے ضروری سامان لے لیا!",
                ZainMood.CHEERFUL
            );
        }
    }

    private boolean needsEssentialRefill() {
        SimpleContainer inv = zain.getBackpack();
        return countEdibleItems(inv) < 4
            || ZainInventoryManager.countItem(inv, Items.TORCH) < 4
            || ZainInventoryManager.countItem(inv, Items.COBBLESTONE) < 8;
    }

    private int countEdibleItems(SimpleContainer inv) {
        int total = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.isEdible()) total += st.getCount();
        }
        return total;
    }

    /** Returns only a truly FREE furnace (empty input, compatible item in backpack, fuel available, not busy/ignored). */
    private BlockPos findFreeNearbyFurnace(ServerLevel level, BlockPos center, long now) {
        int r = Math.min(12, ZainConfig.COMMON.scanRadiusBlocks.get());
        SimpleContainer inv = zain.getBackpack();
        boolean hasBagFuel = ZainInventoryManager.countItem(inv, Items.COAL) > 0
            || ZainInventoryManager.countItem(inv, Items.CHARCOAL) > 0;
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (isFurnaceIgnored(pos, now)) continue;
                    ZainEntity.ActiveSmeltJob tracked = zain.getActiveSmeltJobs().get(pos);
                    if (tracked != null && now < tracked.readyAtGameTime()) continue;
                    if (!level.hasChunkAt(pos)) continue;
                    BlockEntity be = level.getBlockEntity(pos);
                    if (!(be instanceof AbstractFurnaceBlockEntity furnace)) continue;
                    // NEVER disturb a furnace that already has items inside slot 0
                    if (!furnace.getItem(0).isEmpty()) continue;
                    if (!hasCompatibleSmeltableFor(furnace, inv)) continue;
                    if (!hasBagFuel && furnace.getItem(1).isEmpty()) continue;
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

    private boolean hasSmeltableWithFuel() {
        SimpleContainer inv = zain.getBackpack();
        boolean hasFuel = ZainInventoryManager.countItem(inv, Items.COAL) > 0
            || ZainInventoryManager.countItem(inv, Items.CHARCOAL) > 0;
        if (!hasFuel) return false;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && SMELTABLES.contains(st.getItem())) return true;
        }
        return false;
    }
}
