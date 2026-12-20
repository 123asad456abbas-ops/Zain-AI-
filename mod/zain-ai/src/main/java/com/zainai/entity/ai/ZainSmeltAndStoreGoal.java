package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.SkillType;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import java.util.EnumSet;
import java.util.Set;

/**
 * Real Furnace Smelting & Chest Storage Goal:
 * - Loads raw ores (iron, gold, copper) and raw food into nearby furnaces with coal/charcoal fuel.
 * - Collects finished smelted ingots/cooked food back into Zain's backpack.
 * - Deposits surplus non-essential blocks into nearby base chests when backpack is nearly full.
 */
public class ZainSmeltAndStoreGoal extends Goal {
    private static final Set<Item> SMELTABLES = Set.of(
        Items.RAW_IRON, Items.RAW_GOLD, Items.RAW_COPPER,
        Items.BEEF, Items.PORKCHOP, Items.CHICKEN, Items.MUTTON,
        Items.POTATO, Items.COD, Items.SALMON, Items.COBBLESTONE
    );

    private final ZainEntity zain;
    private int scanCooldown = 0;

    public ZainSmeltAndStoreGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        boolean explicitSmelt = zain.getZainState() == ZainState.CRAFT
            && "smelt".equalsIgnoreCase(zain.getRequestedCraftItem());
        if (!zain.isAutonomous() && !explicitSmelt) return false;
        if (scanCooldown > 0 && !explicitSmelt) {
            scanCooldown--;
            return false;
        }
        return explicitSmelt || hasSmeltableWithFuel() || countFilledSlots() >= 22 || needsEssentialRefill();
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        boolean explicitSmelt = zain.getZainState() == ZainState.CRAFT
            && "smelt".equalsIgnoreCase(zain.getRequestedCraftItem());
        scanCooldown = 120; // Runs gently every 6 seconds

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
            BlockPos furnacePos = findNearbyBlockEntity(sl, zain.blockPosition(), true);
            if (furnacePos != null) {
                double distSq = zain.distanceToSqr(furnacePos.getX() + 0.5, furnacePos.getY() + 0.5, furnacePos.getZ() + 0.5);
                if (distSq > 9.0) {
                    zain.getNavigation().moveTo(furnacePos.getX() + 0.5, furnacePos.getY(), furnacePos.getZ() + 0.5, 1.08D);
                    zain.setCurrentTask("Walking to furnace");
                    return;
                }
                interactWithFurnace(sl.getBlockEntity(furnacePos));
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

        if (countFilledSlots() >= 22) {
            BlockPos chestPos = findNearbyBlockEntity(sl, zain.blockPosition(), false);
            if (chestPos != null) {
                double distSq = zain.distanceToSqr(chestPos.getX() + 0.5, chestPos.getY() + 0.5, chestPos.getZ() + 0.5);
                if (distSq > 9.0) {
                    zain.getNavigation().moveTo(chestPos.getX() + 0.5, chestPos.getY(), chestPos.getZ() + 0.5, 1.08D);
                    zain.setCurrentTask("Storing surplus items in chest");
                    return;
                }
                depositSurplusInChest(sl.getBlockEntity(chestPos));
                return;
            }
        }

        // Auto chest-refill when food, torches, or building cobble run low
        if (needsEssentialRefill()) {
            BlockPos chestPos = findNearbyBlockEntity(sl, zain.blockPosition(), false);
            if (chestPos != null) {
                double distSq = zain.distanceToSqr(chestPos.getX() + 0.5, chestPos.getY() + 0.5, chestPos.getZ() + 0.5);
                if (distSq > 9.0) {
                    zain.getNavigation().moveTo(chestPos.getX() + 0.5, chestPos.getY(), chestPos.getZ() + 0.5, 1.08D);
                    zain.setCurrentTask("Restocking essentials from chest");
                    return;
                }
                refillEssentialsFromChest(sl.getBlockEntity(chestPos));
            }
        }
    }

    private void interactWithFurnace(BlockEntity be) {
        if (!(be instanceof AbstractFurnaceBlockEntity furnace)) return;
        SimpleContainer inv = zain.getBackpack();

        // 1. Collect finished output first
        ItemStack out = furnace.getItem(2);
        if (!out.isEmpty() && zain.tryAddToBackpack(out)) {
            furnace.setItem(2, ItemStack.EMPTY);
            zain.awardSkillXp(SkillType.CRAFTING, 10, "collected smelted items");
            zain.setMood(ZainMood.CHEERFUL);
        }

        // 2. Load raw ore/food into input slot 0
        if (furnace.getItem(0).isEmpty()) {
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack st = inv.getItem(i);
                if (!st.isEmpty() && SMELTABLES.contains(st.getItem())) {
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
                    furnace.setItem(1, new ItemStack(fuel, move));
                    break;
                }
            }
        }
        furnace.setChanged();
        zain.setCurrentTask("Smelting items in furnace");
    }

    private void depositSurplusInChest(BlockEntity be) {
        if (!(be instanceof ChestBlockEntity chest)) return;
        SimpleContainer inv = zain.getBackpack();
        int moved = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty()) continue;
            // Keep essentials, rare items, weapons, armor, tools, and food
            if (st.isEdible() || st.is(Items.TORCH) || st.is(Items.ARROW) || ZainInventoryManager.isRareItem(st.getItem())) continue;
            if (st.isDamageableItem()) continue;
            if (st.getCount() < 16) continue;

            for (int c = 0; c < chest.getContainerSize(); c++) {
                ItemStack cs = chest.getItem(c);
                if (cs.isEmpty()) {
                    chest.setItem(c, st.copy());
                    inv.setItem(i, ItemStack.EMPTY);
                    moved++;
                    break;
                } else if (ItemStack.isSameItemSameTags(cs, st) && cs.getCount() < cs.getMaxStackSize()) {
                    int add = Math.min(st.getCount(), cs.getMaxStackSize() - cs.getCount());
                    cs.grow(add);
                    st.shrink(add);
                    if (st.isEmpty()) {
                        inv.setItem(i, ItemStack.EMPTY);
                        moved++;
                        break;
                    }
                }
            }
        }
        if (moved > 0) {
            chest.setChanged();
            zain.setCurrentTask("Stored " + moved + " stack(s) in chest");
            zain.sendLocalizedToOwner(
                "Extra saman (" + moved + " stack) paas wale chest mein rakh diya!",
                "Organized " + moved + " extra stack(s) into the nearby chest!",
                "اضافی سامان (" + moved + " اسٹیک) چیسٹ میں رکھ دیا!",
                ZainMood.CHEERFUL
            );
        }
    }

    private void refillEssentialsFromChest(BlockEntity be) {
        if (!(be instanceof ChestBlockEntity chest)) return;
        SimpleContainer inv = zain.getBackpack();
        int taken = 0;

        for (int c = 0; c < chest.getContainerSize(); c++) {
            ItemStack cs = chest.getItem(c);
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
            if (zain.tryAddToBackpack(pulled)) {
                cs.shrink(need);
                if (cs.isEmpty()) chest.setItem(c, ItemStack.EMPTY);
                taken++;
            }
        }

        if (taken > 0) {
            chest.setChanged();
            zain.setCurrentTask("Restocked supplies from chest");
            zain.sendLocalizedToOwner(
                "Chest se thora khana/torches/cobble refill kar liya!",
                "Restocked a few essentials from the nearby chest!",
                "چیسٹ سے ضروری سامان لے لیا!",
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

    private BlockPos findNearbyBlockEntity(ServerLevel level, BlockPos center, boolean wantFurnace) {
        int r = Math.min(12, ZainConfig.COMMON.scanRadiusBlocks.get());
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    BlockEntity be = level.getBlockEntity(pos);
                    if (wantFurnace && be instanceof AbstractFurnaceBlockEntity) return pos.immutable();
                    if (!wantFurnace && be instanceof ChestBlockEntity) return pos.immutable();
                }
            }
        }
        return null;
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

    private int countFilledSlots() {
        SimpleContainer inv = zain.getBackpack();
        int count = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (!inv.getItem(i).isEmpty()) count++;
        }
        return count;
    }
}
