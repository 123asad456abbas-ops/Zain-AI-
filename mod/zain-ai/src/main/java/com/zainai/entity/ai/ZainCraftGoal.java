package com.zainai.entity.ai;

import com.zainai.data.SkillType;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.EnumSet;

/**
 * Real survival crafting goal: consumes actual ingredients from Zain's backpack
 * to craft useful survival items (planks, sticks, torches, crafting table, tools, furnace, chest, bread).
 * Awards real Crafting XP and avoids wasting rare items.
 */
public class ZainCraftGoal extends Goal {
    private final ZainEntity zain;
    private int cooldown = 0;

    public ZainCraftGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        return zain.getZainState() == ZainState.CRAFT
            && !"smelt".equalsIgnoreCase(zain.getRequestedCraftItem());
    }

    @Override
    public void tick() {
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        String req = zain.getRequestedCraftItem();
        SimpleContainer inv = zain.getBackpack();
        String craftedName = craftRequestedOrEssential(inv, req);

        if (craftedName != null) {
            zain.playSound(SoundEvents.WOOD_PLACE, 0.7f, 1.2f);
            zain.awardSkillXp(SkillType.CRAFTING, 16, "crafted " + craftedName);
            zain.setMood(ZainMood.PROUD);
            zain.setCurrentTask("Crafted " + craftedName);
            zain.sendLocalizedToOwner(
                "Lo dost, backpack se " + craftedName + " craft kar liya!",
                "Crafted " + craftedName + " from my backpack!",
                "بیگ سے " + craftedName + " بنا لیا!",
                ZainMood.PROUD
            );
        } else {
            zain.setCurrentTask("Missing materials to craft " + req);
            zain.sendLocalizedToOwner(
                "Abhi mere paas " + req + " ke liye saman poora nahi hai.",
                "I don't have enough ingredients for " + req + " yet.",
                "میرے پاس ابھی " + req + " کے لیے سامان پورا نہیں ہے۔",
                ZainMood.CURIOUS
            );
        }
        zain.setZainState(ZainState.FOLLOW);
        cooldown = 20;
    }

    private String craftRequestedOrEssential(SimpleContainer inv, String req) {
        String r = req == null ? "torch" : req.toLowerCase();
        // Auto-convert logs to matching planks when explicitly requested
        if (r.contains("plank") || r.contains("wood")) {
            String planks = craftLogToPlanks(inv);
            if (planks != null) return planks;
        }
        if (r.contains("stick")) {
            if (consumeAnyPlanks(inv, 2)) {
                zain.tryAddToBackpack(new ItemStack(Items.STICK, 4));
                return "4x Sticks";
            }
        }
        if (r.contains("torch")) {
            if (ZainInventoryManager.countItem(inv, Items.COAL) >= 1 && ZainInventoryManager.countItem(inv, Items.STICK) >= 1) {
                ZainInventoryManager.consumeItem(inv, Items.COAL, 1);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 1);
                zain.tryAddToBackpack(new ItemStack(Items.TORCH, 4));
                return "4x Torches";
            }
        }
        if (r.contains("bread")) {
            if (ZainInventoryManager.consumeItem(inv, Items.WHEAT, 3)) {
                zain.tryAddToBackpack(new ItemStack(Items.BREAD, 1));
                return "1x Bread";
            }
        }
        if (r.contains("table") || r.contains("bench")) {
            if (consumeAnyPlanks(inv, 4)) {
                zain.tryAddToBackpack(new ItemStack(Items.CRAFTING_TABLE, 1));
                return "1x Crafting Table";
            }
        }
        if (r.contains("chest")) {
            if (consumeAnyPlanks(inv, 8)) {
                zain.tryAddToBackpack(new ItemStack(Items.CHEST, 1));
                return "1x Chest";
            }
        }
        if (r.contains("furnace")) {
            if (ZainInventoryManager.consumeItem(inv, Items.COBBLESTONE, 8)) {
                zain.tryAddToBackpack(new ItemStack(Items.FURNACE, 1));
                return "1x Furnace";
            }
        }
        if (r.contains("pick")) {
            if (ZainInventoryManager.countItem(inv, Items.IRON_INGOT) >= 3 && ZainInventoryManager.countItem(inv, Items.STICK) >= 2) {
                ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 3);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                zain.tryAddToBackpack(new ItemStack(Items.IRON_PICKAXE, 1));
                return "1x Iron Pickaxe";
            }
            if (ZainInventoryManager.countItem(inv, Items.COBBLESTONE) >= 3 && ZainInventoryManager.countItem(inv, Items.STICK) >= 2) {
                ZainInventoryManager.consumeItem(inv, Items.COBBLESTONE, 3);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                zain.tryAddToBackpack(new ItemStack(Items.STONE_PICKAXE, 1));
                return "1x Stone Pickaxe";
            }
        }
        if (r.contains("sword")) {
            if (ZainInventoryManager.countItem(inv, Items.IRON_INGOT) >= 2 && ZainInventoryManager.countItem(inv, Items.STICK) >= 1) {
                ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 2);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 1);
                zain.tryAddToBackpack(new ItemStack(Items.IRON_SWORD, 1));
                return "1x Iron Sword";
            }
            if (ZainInventoryManager.countItem(inv, Items.COBBLESTONE) >= 2 && ZainInventoryManager.countItem(inv, Items.STICK) >= 1) {
                ZainInventoryManager.consumeItem(inv, Items.COBBLESTONE, 2);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 1);
                zain.tryAddToBackpack(new ItemStack(Items.STONE_SWORD, 1));
                return "1x Stone Sword";
            }
        }
        if (r.contains("shield")) {
            if (ZainInventoryManager.countItem(inv, Items.IRON_INGOT) >= 1 && consumeAnyPlanks(inv, 6)) {
                ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 1);
                zain.tryAddToBackpack(new ItemStack(Items.SHIELD, 1));
                return "1x Shield";
            }
        }
        if (r.contains("bed")) {
            if (consumeAnyWool(inv, 3) && consumeAnyPlanks(inv, 3)) {
                zain.tryAddToBackpack(new ItemStack(Items.RED_BED, 1));
                return "1x Bed";
            }
        }
        if (r.contains("door")) {
            if (consumeAnyPlanks(inv, 6)) {
                zain.tryAddToBackpack(new ItemStack(Items.OAK_DOOR, 3));
                return "3x Oak Doors";
            }
        }
        if (r.contains("boat")) {
            if (consumeAnyPlanks(inv, 5)) {
                zain.tryAddToBackpack(new ItemStack(Items.OAK_BOAT, 1));
                return "1x Oak Boat";
            }
        }
        if (r.contains("bucket")) {
            if (ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 3)) {
                zain.tryAddToBackpack(new ItemStack(Items.BUCKET, 1));
                return "1x Bucket";
            }
        }
        if (r.contains("flint") || r.contains("lighter")) {
            if (ZainInventoryManager.countItem(inv, Items.IRON_INGOT) >= 1 && ZainInventoryManager.countItem(inv, Items.FLINT) >= 1) {
                ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 1);
                ZainInventoryManager.consumeItem(inv, Items.FLINT, 1);
                zain.tryAddToBackpack(new ItemStack(Items.FLINT_AND_STEEL, 1));
                return "1x Flint & Steel";
            }
        }
        if (r.contains("bow")) {
            if (ZainInventoryManager.countItem(inv, Items.STICK) >= 3 && ZainInventoryManager.countItem(inv, Items.STRING) >= 3) {
                ZainInventoryManager.consumeItem(inv, Items.STICK, 3);
                ZainInventoryManager.consumeItem(inv, Items.STRING, 3);
                zain.tryAddToBackpack(new ItemStack(Items.BOW, 1));
                return "1x Bow";
            }
        }
        if (r.contains("arrow")) {
            if (ZainInventoryManager.countItem(inv, Items.FLINT) >= 1
                && ZainInventoryManager.countItem(inv, Items.STICK) >= 1
                && ZainInventoryManager.countItem(inv, Items.FEATHER) >= 1) {
                ZainInventoryManager.consumeItem(inv, Items.FLINT, 1);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 1);
                ZainInventoryManager.consumeItem(inv, Items.FEATHER, 1);
                zain.tryAddToBackpack(new ItemStack(Items.ARROW, 4));
                return "4x Arrows";
            }
        }
        if (r.contains("helmet") || r.contains("cap")) {
            if (ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 5)) {
                zain.tryAddToBackpack(new ItemStack(Items.IRON_HELMET, 1));
                return "1x Iron Helmet";
            }
        }
        if (r.contains("chestplate") || r.contains("armor") || r.contains("armour")) {
            if (ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 8)) {
                zain.tryAddToBackpack(new ItemStack(Items.IRON_CHESTPLATE, 1));
                return "1x Iron Chestplate";
            }
        }
        if (r.contains("legging") || r.contains("pants")) {
            if (ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 7)) {
                zain.tryAddToBackpack(new ItemStack(Items.IRON_LEGGINGS, 1));
                return "1x Iron Leggings";
            }
        }
        if (r.contains("boot")) {
            if (ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 4)) {
                zain.tryAddToBackpack(new ItemStack(Items.IRON_BOOTS, 1));
                return "1x Iron Boots";
            }
        }
        return null;
    }

    private String craftLogToPlanks(SimpleContainer inv) {
        Item[][] pairs = {
            { Items.OAK_LOG, Items.OAK_PLANKS },
            { Items.SPRUCE_LOG, Items.SPRUCE_PLANKS },
            { Items.BIRCH_LOG, Items.BIRCH_PLANKS },
            { Items.JUNGLE_LOG, Items.JUNGLE_PLANKS },
            { Items.ACACIA_LOG, Items.ACACIA_PLANKS },
            { Items.DARK_OAK_LOG, Items.DARK_OAK_PLANKS },
            { Items.MANGROVE_LOG, Items.MANGROVE_PLANKS },
            { Items.CHERRY_LOG, Items.CHERRY_PLANKS }
        };
        String[] names = {
            "4x Oak Planks", "4x Spruce Planks", "4x Birch Planks", "4x Jungle Planks",
            "4x Acacia Planks", "4x Dark Oak Planks", "4x Mangrove Planks", "4x Cherry Planks"
        };
        for (int i = 0; i < pairs.length; i++) {
            if (ZainInventoryManager.consumeItem(inv, pairs[i][0], 1)) {
                zain.tryAddToBackpack(new ItemStack(pairs[i][1], 4));
                return names[i];
            }
        }
        return null;
    }

    private boolean consumeAnyPlanks(SimpleContainer inv, int amount) {
        Item[] planks = { Items.OAK_PLANKS, Items.SPRUCE_PLANKS, Items.BIRCH_PLANKS, Items.JUNGLE_PLANKS, Items.ACACIA_PLANKS, Items.DARK_OAK_PLANKS, Items.MANGROVE_PLANKS, Items.CHERRY_PLANKS };
        for (Item p : planks) {
            if (ZainInventoryManager.consumeItem(inv, p, amount)) return true;
        }
        if (craftLogToPlanks(inv) != null) {
            for (Item p : planks) {
                if (ZainInventoryManager.consumeItem(inv, p, amount)) return true;
            }
        }
        return false;
    }

    private boolean consumeAnyWool(SimpleContainer inv, int amount) {
        Item[] wools = {
            Items.WHITE_WOOL, Items.RED_WOOL, Items.BLUE_WOOL, Items.BLACK_WOOL,
            Items.BROWN_WOOL, Items.GRAY_WOOL, Items.LIGHT_GRAY_WOOL, Items.GREEN_WOOL
        };
        for (Item w : wools) {
            if (ZainInventoryManager.consumeItem(inv, w, amount)) return true;
        }
        return false;
    }
}
