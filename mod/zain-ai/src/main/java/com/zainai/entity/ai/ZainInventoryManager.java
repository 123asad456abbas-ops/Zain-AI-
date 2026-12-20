package com.zainai.entity.ai;

import com.zainai.entity.ZainEntity;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.SwordItem;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Smart inventory manager for Zain:
 * - Equips best sword, axe, pickaxe, bow, shield, and armor automatically.
 * - Preserves rare resources (diamonds, emeralds, netherite, ancient debris, golden apples).
 * - Picks sensible food items for survival eating.
 */
public final class ZainInventoryManager {
    private static final Set<Item> RARE_ITEMS = Set.of(
        Items.DIAMOND,
        Items.DIAMOND_BLOCK,
        Items.EMERALD,
        Items.NETHERITE_INGOT,
        Items.NETHERITE_SCRAP,
        Items.ANCIENT_DEBRIS,
        Items.GOLDEN_APPLE,
        Items.ENCHANTED_GOLDEN_APPLE,
        Items.NETHER_STAR,
        Items.TOTEM_OF_UNDYING
    );

    private ZainInventoryManager() {}

    public static boolean isRareItem(Item item) {
        return RARE_ITEMS.contains(item);
    }

    public static int countItem(SimpleContainer inv, Item item) {
        int total = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.is(item)) total += st.getCount();
        }
        return total;
    }

    public static boolean consumeItem(SimpleContainer inv, Item item, int amount) {
        if (countItem(inv, item) < amount) return false;
        int remaining = amount;
        for (int i = 0; i < inv.getContainerSize() && remaining > 0; i++) {
            ItemStack st = inv.getItem(i);
            if (st.is(item)) {
                int take = Math.min(remaining, st.getCount());
                st.shrink(take);
                remaining -= take;
                if (st.isEmpty()) inv.setItem(i, ItemStack.EMPTY);
            }
        }
        return true;
    }

    public static int findFoodSlot(SimpleContainer inv, boolean emergency) {
        int bestSlot = -1;
        int bestScore = Integer.MIN_VALUE;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || !st.isEdible()) continue;
            if (!emergency && (st.is(Items.GOLDEN_APPLE) || st.is(Items.ENCHANTED_GOLDEN_APPLE))) continue;
            FoodProperties props = st.getFoodProperties(null);
            if (props == null) continue;
            int score = props.getNutrition() * 2 + (int) (props.getSaturationModifier() * 4);
            if (emergency && st.is(Items.GOLDEN_APPLE)) score += 100;
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    public static float getMeleeWeaponScore(ItemStack st) {
        if (st == null || st.isEmpty()) return 0f;
        if (st.getItem() instanceof SwordItem sword) {
            return sword.getDamage() + 1.5f;
        }
        if (st.getItem() instanceof AxeItem axe) {
            return axe.getAttackDamage();
        }
        return 0f;
    }

    public static int findBestWeaponSlot(SimpleContainer inv) {
        int bestSlot = -1;
        float bestDmg = 0f;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            float dmg = getMeleeWeaponScore(inv.getItem(i));
            if (dmg > bestDmg) {
                bestDmg = dmg;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    public static int findBestPickaxeSlot(SimpleContainer inv) {
        int bestSlot = -1;
        float bestSpeed = 0f;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.getItem() instanceof PickaxeItem pick) {
                float speed = pick.getTier().getSpeed();
                if (speed > bestSpeed) { bestSpeed = speed; bestSlot = i; }
            }
        }
        return bestSlot;
    }

    public static int findBowSlot(SimpleContainer inv) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).getItem() instanceof BowItem) return i;
        }
        return -1;
    }

    public static int findShieldSlot(SimpleContainer inv) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).getItem() instanceof ShieldItem) return i;
        }
        return -1;
    }

    public static void equipBestArmor(ZainEntity zain) {
        SimpleContainer inv = zain.getBackpack();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack candidate = inv.getItem(i);
            if (!(candidate.getItem() instanceof ArmorItem armor)) continue;
            EquipmentSlot slot = armor.getEquipmentSlot();
            ItemStack current = zain.getItemBySlot(slot);
            int curDef = current.getItem() instanceof ArmorItem ca ? ca.getDefense() : -1;
            if (armor.getDefense() > curDef) {
                ItemStack old = current.copy();
                zain.setItemSlot(slot, candidate.copy());
                inv.setItem(i, old);
            }
        }
    }

    public static void equipBestOffhandShield(ZainEntity zain) {
        if (zain.getOffhandItem().getItem() instanceof ShieldItem) return;
        SimpleContainer inv = zain.getBackpack();
        int shieldSlot = findShieldSlot(inv);
        if (shieldSlot >= 0) {
            ItemStack oldOff = zain.getOffhandItem().copy();
            zain.setItemSlot(EquipmentSlot.OFFHAND, inv.getItem(shieldSlot).copy());
            inv.setItem(shieldSlot, oldOff);
        }
    }

    public static String summarizeInventory(SimpleContainer inv) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty()) continue;
            String key = BuiltInRegistries.ITEM.getKey(st.getItem()).getPath();
            counts.merge(key, st.getCount(), Integer::sum);
        }
        if (counts.isEmpty()) return "empty";
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (shown >= 12) { sb.append("..."); break; }
            if (!sb.isEmpty()) sb.append(", ");
            sb.append(e.getValue()).append("x ").append(e.getKey());
            shown++;
        }
        return sb.toString();
    }

    public static boolean hasBlockItem(SimpleContainer inv, Item item) {
        return countItem(inv, item) > 0;
    }

    public static ItemStack pickGiftItem(SimpleContainer inv, int friendship) {
        // Choose thoughtful non-essential gift based on friendship level
        Item[] highTier = { Items.IRON_INGOT, Items.COOKED_BEEF, Items.GOLDEN_CARROT, Items.TORCH };
        Item[] lowTier = { Items.POPPY, Items.DANDELION, Items.BREAD, Items.COOKED_BEEF, Items.TORCH };
        Item[] pool = friendship >= 550 ? highTier : lowTier;
        for (Item item : pool) {
            if (countItem(inv, item) >= 2 && !isRareItem(item)) {
                consumeItem(inv, item, 1);
                return new ItemStack(item, 1);
            }
        }
        return ItemStack.EMPTY; // Never conjure free items out of thin air
    }
}
