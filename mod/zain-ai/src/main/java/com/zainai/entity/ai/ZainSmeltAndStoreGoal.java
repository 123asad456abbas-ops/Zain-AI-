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
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.EnumSet;
import java.util.Set;

/**
 * Real Furnace Smelting & Physical Chest Storage/Fetch Goal:
 * - Executes player-ordered chest tasks first (fetch item from chest/base & deliver to player,
 *   deposit surplus resources, retrieve tools/weapons/armor & equip).
 * - Loads raw ores/food into nearby furnaces with coal/charcoal fuel and retrieves finished items.
 * - Autonomously deposits surplus stacks when backpack fills up (skipping full chests!) and
 *   restocks low food/torches/cobblestone from nearby containers.
 */
public class ZainSmeltAndStoreGoal extends Goal {
    private static final Set<Item> SMELTABLES = Set.of(
        Items.RAW_IRON, Items.RAW_GOLD, Items.RAW_COPPER,
        Items.BEEF, Items.PORKCHOP, Items.CHICKEN, Items.MUTTON,
        Items.POTATO, Items.COD, Items.SALMON, Items.COBBLESTONE
    );

    private final ZainEntity zain;
    private int scanCooldown = 0;
    private int taskTimeoutTicks = 0;
    private boolean deliveringToOwner = false;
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
        if (!zain.isAutonomous() && !explicitSmelt) return false;
        if (!explicitSmelt && (zain.getZainState() == ZainState.STAY || zain.getZainState() == ZainState.FARM)) return false;
        if (scanCooldown > 0 && !explicitSmelt) {
            scanCooldown--;
            return false;
        }
        return explicitSmelt || hasSmeltableWithFuel() || ZainInventoryManager.countFilledSlots(zain.getBackpack()) >= 22 || needsEssentialRefill();
    }

    @Override
    public boolean canContinueToUse() {
        return zain.hasPendingChestTask() || deliveringToOwner;
    }

    @Override
    public void stop() {
        taskTimeoutTicks = 0;
        deliveringToOwner = false;
        pulledToDeliver = 0;
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;

        // Priority 1: Explicit player-ordered chest task (fetch / deposit / retrieve tools)
        if (zain.hasPendingChestTask() || deliveringToOwner) {
            tickPendingChestTask(sl);
            return;
        }

        boolean explicitSmelt = zain.getZainState() == ZainState.CRAFT
            && "smelt".equalsIgnoreCase(zain.getRequestedCraftItem());
        scanCooldown = 120; // Autonomous scan every 6 seconds

        if (hasSmeltableWithFuel() || explicitSmelt) {
            if (!hasSmeltableWithFuel()) {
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
            BlockPos furnacePos = findNearbyFurnace(sl, zain.blockPosition());
            if (furnacePos != null) {
                double distSq = zain.distanceToSqr(furnacePos.getX() + 0.5, furnacePos.getY() + 0.5, furnacePos.getZ() + 0.5);
                if (distSq > 9.0) {
                    zain.getNavigation().moveTo(furnacePos.getX() + 0.5, furnacePos.getY(), furnacePos.getZ() + 0.5, 1.08D);
                    zain.setCurrentTask("Walking to furnace");
                    return;
                }
                interactWithFurnace(sl, furnacePos, sl.getBlockEntity(furnacePos));
                if (explicitSmelt) {
                    zain.setRequestedCraftItem("torch");
                    zain.setZainState(ZainState.FOLLOW);
                }
                return;
            } else if (explicitSmelt) {
                zain.sendLocalizedToOwner(
                    "Paas koi furnace nahi mila dost! Ek rakh do ya craft karne do.",
                    "I couldn't find a nearby furnace!",
                    "قریب کوئی بھٹی نہیں ملی!",
                    ZainMood.CURIOUS
                );
                zain.setRequestedCraftItem("torch");
                zain.setZainState(ZainState.FOLLOW);
                return;
            }
        }

        int scanRadius = Math.min(14, ZainConfig.COMMON.scanRadiusBlocks.get());

        // Autonomous surplus storage — picks smartest matching container and skips FULL containers!
        if (ZainInventoryManager.countFilledSlots(zain.getBackpack()) >= 22) {
            BlockPos chestPos = ZainEconomyManager.findBestStorageForDeposit(zain, sl, scanRadius);
            if (chestPos != null) {
                double distSq = zain.distanceToSqr(chestPos.getX() + 0.5, chestPos.getY() + 0.5, chestPos.getZ() + 0.5);
                if (distSq > 9.0) {
                    zain.getNavigation().moveTo(chestPos.getX() + 0.5, chestPos.getY(), chestPos.getZ() + 0.5, 1.08D);
                    zain.setCurrentTask("Storing surplus items in container");
                    return;
                }
                int moved = ZainInventoryManager.openAndDepositSurplus(zain, sl, chestPos, 16);
                if (moved == 0) {
                    // Bag is full of small stacks — deposit non-reserve stacks of any size so Zain never gets stuck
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
                    zain.getNavigation().moveTo(chestPos.getX() + 0.5, chestPos.getY(), chestPos.getZ() + 0.5, 1.08D);
                    zain.setCurrentTask("Restocking essentials from container");
                    return;
                }
                refillEssentialsFromContainer(sl, chestPos);
            }
        }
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

    private void interactWithFurnace(ServerLevel sl, BlockPos pos, BlockEntity be) {
        if (!(be instanceof AbstractFurnaceBlockEntity furnace)) return;
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, true);
        SimpleContainer inv = zain.getBackpack();

        // 1. Collect finished output first
        ItemStack out = furnace.getItem(2);
        if (!out.isEmpty()) {
            ItemStack outCopy = out.copy();
            if (zain.tryAddToBackpack(out)) {
                furnace.setItem(2, ItemStack.EMPTY);
                ZainEconomyManager.recordProducedStack(sl, outCopy);
                zain.awardSkillXp(SkillType.CRAFTING, 10, "collected smelted items");
                zain.setMood(ZainMood.CHEERFUL);
            }
        }

        // 2. Load compatible raw ore/food into input slot 0 (never jam smoker with ore or blast furnace with food)
        if (furnace.getItem(0).isEmpty()) {
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack st = inv.getItem(i);
                if (!st.isEmpty() && isCompatibleForFurnace(furnace, st.getItem())) {
                    furnace.setItem(0, st.copy());
                    inv.setItem(i, ItemStack.EMPTY);
                    break;
                }
            }
        }

        // 3. Load fuel into slot 1
        if (furnace.getItem(1).isEmpty()) {
            Item[] fuels = { Items.COAL, Items.CHARCOAL };
            for (Item fuel : fuels) {
                if (ZainInventoryManager.countItem(inv, fuel) > 0) {
                    int move = Math.min(8, ZainInventoryManager.countItem(inv, fuel));
                    ZainInventoryManager.consumeItem(inv, fuel, move);
                    ZainEconomyManager.recordConsumedCategory(sl, "fuel", move);
                    furnace.setItem(1, new ItemStack(fuel, move));
                    break;
                }
            }
        }
        furnace.setChanged();
        inv.setChanged();
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, false);
        zain.setCurrentTask("Smelting items in furnace");
    }

    private boolean isCompatibleForFurnace(AbstractFurnaceBlockEntity furnace, Item item) {
        if (!SMELTABLES.contains(item)) return false;
        boolean isBlast = furnace instanceof net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
        boolean isSmoker = furnace instanceof net.minecraft.world.level.block.entity.SmokerBlockEntity;
        boolean isOre = item == Items.RAW_IRON || item == Items.RAW_GOLD || item == Items.RAW_COPPER;
        boolean isFood = item.isEdible();
        if (isBlast) return isOre;
        if (isSmoker) return isFood;
        return true;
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

    private BlockPos findNearbyFurnace(ServerLevel level, BlockPos center) {
        int r = Math.min(12, ZainConfig.COMMON.scanRadiusBlocks.get());
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)) continue;
                    BlockEntity be = level.getBlockEntity(pos);
                    if (!ZainBlockInteractHelper.isFurnace(be)) continue;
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
