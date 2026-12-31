package com.zainai.entity.ai;

import com.zainai.entity.ZainEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.HoeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.ShovelItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.alchemy.PotionUtils;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Smart inventory, equipment, and physical chest-container manager for Zain:
 * - Equips best sword, axe, pickaxe, shovel, hoe, bow, shield, and armor (defense + toughness).
 * - Physically opens storage containers (chests, double chests, barrels, shulker boxes, hoppers,
 *   dispensers) with real lid animations/sounds to deposit surplus resources or retrieve tools & items.
 * - Matches bilingual item queries cleanly across backpack and chests.
 * - Preserves rare resources and picks sensible food items for survival eating.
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

    public static int countFilledSlots(SimpleContainer inv) {
        int count = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (!inv.getItem(i).isEmpty()) count++;
        }
        return count;
    }

    public static int countItem(SimpleContainer inv, Item item) {
        int total = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.is(item)) total += st.getCount();
        }
        return total;
    }

    public static int countAllItems(SimpleContainer inv) {
        int total = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty()) total += st.getCount();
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
        inv.setChanged();
        return true;
    }

    public static boolean matchesItemQuery(ItemStack stack, String rawQuery) {
        if (stack == null || stack.isEmpty() || rawQuery == null || rawQuery.isBlank()) return false;
        String query = rawQuery.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
        ResourceLocation key = ForgeRegistries.ITEMS.getKey(stack.getItem());
        String path = key != null ? key.getPath().toLowerCase(Locale.ROOT) : "";
        String display = stack.getHoverName().getString().toLowerCase(Locale.ROOT);
        if (path.contains(query) || display.contains(query.replace('_', ' '))) return true;
        return switch (query) {
            case "wood", "lakri", "log", "logs" -> path.endsWith("_log") || path.endsWith("_wood") || path.endsWith("_planks");
            case "oak_log", "oak_wood" -> path.equals("oak_log") || path.equals("oak_wood");
            case "spruce_log", "spruce_wood" -> path.equals("spruce_log") || path.equals("spruce_wood");
            case "birch_log", "birch_wood" -> path.equals("birch_log") || path.equals("birch_wood");
            case "plank", "planks" -> path.endsWith("_planks");
            case "stone", "cobble", "cobblestone", "pathar" -> path.contains("cobblestone") || path.equals("stone");
            case "iron", "loha" -> path.contains("iron_ingot") || path.contains("raw_iron") || path.contains("iron_ore");
            case "gold", "sona" -> path.contains("gold_ingot") || path.contains("raw_gold");
            case "diamond", "heera" -> path.contains("diamond");
            case "copper" -> path.contains("copper_ingot") || path.contains("raw_copper");
            case "coal", "fuel" -> path.equals("coal") || path.equals("charcoal");
            case "food", "roti", "khana", "bread" -> stack.getItem().isEdible();
            case "torch", "torches" -> path.equals("torch");
            case "arrow", "arrows" -> path.equals("arrow");
            case "table", "crafting_table" -> path.equals("crafting_table");
            case "pick", "pickaxe" -> stack.getItem() instanceof PickaxeItem;
            case "axe" -> stack.getItem() instanceof AxeItem;
            case "shovel", "spade" -> stack.getItem() instanceof ShovelItem;
            case "hoe" -> stack.getItem() instanceof HoeItem;
            case "sword", "weapon" -> stack.getItem() instanceof SwordItem || stack.getItem() instanceof AxeItem;
            case "shield" -> stack.getItem() instanceof ShieldItem;
            case "bow" -> stack.getItem() instanceof BowItem;
            case "armor", "armour" -> stack.getItem() instanceof ArmorItem;
            case "helmet", "cap" -> stack.getItem() instanceof ArmorItem a && a.getEquipmentSlot() == EquipmentSlot.HEAD;
            case "chestplate" -> stack.getItem() instanceof ArmorItem a && a.getEquipmentSlot() == EquipmentSlot.CHEST;
            case "leggings", "legging", "pants" -> stack.getItem() instanceof ArmorItem a && a.getEquipmentSlot() == EquipmentSlot.LEGS;
            case "boots", "boot" -> stack.getItem() instanceof ArmorItem a && a.getEquipmentSlot() == EquipmentSlot.FEET;
            case "seed", "seeds" -> path.contains("seed");
            case "tool", "tools" -> isToolOrWeapon(stack);
            default -> false;
        };
    }

    public static boolean isToolOrWeapon(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        Item item = stack.getItem();
        return item instanceof PickaxeItem
            || item instanceof AxeItem
            || item instanceof ShovelItem
            || item instanceof HoeItem
            || item instanceof SwordItem
            || item instanceof BowItem
            || item instanceof CrossbowItem
            || item instanceof TridentItem
            || item instanceof ShieldItem
            || MinecraftGameKnowledge.isMaceItem(stack)
            || MinecraftGameKnowledge.isSpearItem(stack);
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
        return getCombatWeaponScore(st, null);
    }

    /**
     * Proper Minecraft weapon role scoring:
     * - Against a shield-blocking target: Axe wins (disables shields).
     * - Against normal melee targets: Sword wins over Axe of equal/lower tier (faster DPS + sweeping).
     * - Only uses Axe if no Sword exists; avoids Pickaxe/Shovel/Hoe unless no real weapon exists.
     */
    public static float getCombatWeaponScore(ItemStack st, LivingEntity target) {
        if (st == null || st.isEmpty()) return 0f;
        // Preserve nearly-broken gear in combat if config is enabled
        boolean protectLowDur = com.zainai.config.ZainConfig.COMMON.preserveLowDurabilityGear.get();
        if (protectLowDur && MinecraftGameKnowledge.isAlmostBroken(st, 3)) {
            return 0.25f;
        }
        boolean targetBlocking = target != null && target.isBlocking();
        float enchBonus = target != null ? MinecraftGameKnowledge.getEnchantmentDamageBonus(st, target) : 0f;
        float fireBonus = MinecraftGameKnowledge.getFireAspectLevel(st) * 1.5f;
        float kbBonus = MinecraftGameKnowledge.getKnockbackLevel(st) * 0.6f;
        float bonus = enchBonus * 2.0f + fireBonus + kbBonus;

        // Optional modded/backport mace wins when Zain is actively high in the air falling!
        if (MinecraftGameKnowledge.isMaceItem(st)) {
            return 18.0f + bonus;
        }
        if (st.getItem() instanceof AxeItem axe) {
            return (targetBlocking ? 48.0f : 11.0f) + axe.getAttackDamage() + bonus;
        }
        if (st.getItem() instanceof SwordItem sword) {
            return 25.0f + sword.getDamage() + bonus;
        }
        if (st.getItem() instanceof TridentItem) {
            return 21.0f + bonus;
        }
        if (MinecraftGameKnowledge.isSpearItem(st)) {
            return 20.0f + bonus;
        }
        if (st.getItem() instanceof PickaxeItem pick) {
            return 2.0f + pick.getAttackDamage();
        }
        if (st.getItem() instanceof ShovelItem shovel) {
            return 1.5f + shovel.getAttackDamage();
        }
        return 0f;
    }

    /**
     * Raw attack bonus of a held tool/weapon so damage applies accurately even on the same tick it is swapped in.
     */
    public static float getDirectWeaponAttackBonus(ItemStack st) {
        if (st == null || st.isEmpty()) return 0f;
        if (MinecraftGameKnowledge.isMaceItem(st)) return 6.0f;
        if (st.getItem() instanceof TridentItem) return 8.0f;
        if (st.getItem() instanceof SwordItem sword) return sword.getDamage() + 1.0f;
        if (st.getItem() instanceof AxeItem axe) return axe.getAttackDamage() + 1.0f;
        if (st.getItem() instanceof PickaxeItem pick) return pick.getAttackDamage() + 1.0f;
        if (st.getItem() instanceof ShovelItem shovel) return shovel.getAttackDamage() + 1.0f;
        if (MinecraftGameKnowledge.isSpearItem(st)) return 6.0f;
        return 0f;
    }

    public static float getToolSpeedScore(ItemStack st, String kind) {
        if (st == null || st.isEmpty()) return 0f;
        return switch (kind) {
            case "pickaxe" -> st.getItem() instanceof PickaxeItem p ? p.getTier().getSpeed() : 0f;
            case "axe" -> st.getItem() instanceof AxeItem a ? a.getTier().getSpeed() : 0f;
            case "shovel" -> st.getItem() instanceof ShovelItem s ? s.getTier().getSpeed() : 0f;
            case "hoe" -> st.getItem() instanceof HoeItem h ? h.getTier().getSpeed() : 0f;
            default -> 0f;
        };
    }

    public static int findBestWeaponSlot(SimpleContainer inv) {
        return findBestCombatWeaponSlot(inv, null);
    }

    public static int findBestCombatWeaponSlot(SimpleContainer inv, LivingEntity target) {
        int bestSlot = -1;
        float bestScore = 0f;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            float score = getCombatWeaponScore(inv.getItem(i), target);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    public static int findBestPickaxeSlot(SimpleContainer inv) {
        return findBestToolSlot(inv, "pickaxe");
    }

    public static int findBestAxeSlot(SimpleContainer inv) {
        return findBestToolSlot(inv, "axe");
    }

    public static int findBestShovelSlot(SimpleContainer inv) {
        return findBestToolSlot(inv, "shovel");
    }

    public static int findBestHoeSlot(SimpleContainer inv) {
        return findBestToolSlot(inv, "hoe");
    }

    public static int findBestToolSlot(SimpleContainer inv, String kind) {
        int bestSlot = -1;
        float bestSpeed = 0f;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            float speed = getToolSpeedScore(inv.getItem(i), kind);
            if (speed > bestSpeed) {
                bestSpeed = speed;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    /** Equips the best pickaxe/axe/shovel/hoe from backpack into main hand ONLY if better than current main hand. */
    public static boolean equipBestToolForMineTarget(ZainEntity zain, String mineTarget) {
        String q = mineTarget == null ? "ore" : mineTarget.toLowerCase(Locale.ROOT);
        String kind = "pickaxe";
        if (q.equals("hoe") || q.contains("crop") || q.contains("farm") || q.contains("wheat")) {
            kind = "hoe";
        } else if (q.contains("wood") || q.contains("log") || q.contains("tree") || q.contains("plank") || q.contains("لکڑی")) {
            kind = "axe";
        } else if (q.contains("dirt") || q.contains("grass") || q.contains("sand") || q.contains("gravel") || q.contains("clay") || q.contains("mitti") || q.contains("ret")) {
            kind = "shovel";
        }
        SimpleContainer inv = zain.getBackpack();
        int bestSlot = findBestToolSlot(inv, kind);
        if (bestSlot < 0) return false;
        float bagScore = getToolSpeedScore(inv.getItem(bestSlot), kind);
        float handScore = getToolSpeedScore(zain.getMainHandItem(), kind);
        if (bagScore > handScore) {
            ItemStack desired = inv.getItem(bestSlot);
            ItemStack old = zain.getMainHandItem().copy();
            zain.setItemInHand(InteractionHand.MAIN_HAND, desired.copy());
            inv.setItem(bestSlot, old);
            inv.setChanged();
            return true;
        }
        return handScore > 0f;
    }

    public static int findBowSlot(SimpleContainer inv) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).getItem() instanceof BowItem) return i;
        }
        return -1;
    }

    /** Checks BOTH main hand and backpack so Zain keeps using a bow already in hand instead of swapping away. */
    public static boolean hasUsableBow(ZainEntity zain) {
        if (zain == null) return false;
        return zain.getMainHandItem().getItem() instanceof BowItem
            || findBowSlot(zain.getBackpack()) >= 0;
    }

    public static boolean equipBowIfAvailable(ZainEntity zain) {
        if (zain.getMainHandItem().getItem() instanceof BowItem) return true;
        SimpleContainer inv = zain.getBackpack();
        int bowSlot = findBowSlot(inv);
        if (bowSlot < 0) return false;
        ItemStack desired = inv.getItem(bowSlot);
        ItemStack old = zain.getMainHandItem().copy();
        zain.setItemInHand(InteractionHand.MAIN_HAND, desired.copy());
        inv.setItem(bowSlot, old);
        inv.setChanged();
        return true;
    }

    public static int findShieldSlot(SimpleContainer inv) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.getItem() instanceof ShieldItem && !MinecraftGameKnowledge.isAlmostBroken(st, 2)) return i;
        }
        return -1;
    }

    public static int findCrossbowSlot(SimpleContainer inv) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.getItem() instanceof CrossbowItem && !MinecraftGameKnowledge.isAlmostBroken(st, 2)) return i;
        }
        return -1;
    }

    public static boolean hasUsableCrossbow(ZainEntity zain) {
        return zain != null && (zain.getMainHandItem().getItem() instanceof CrossbowItem
            || findCrossbowSlot(zain.getBackpack()) >= 0);
    }

    public static boolean equipCrossbowIfAvailable(ZainEntity zain) {
        if (zain.getMainHandItem().getItem() instanceof CrossbowItem) return true;
        SimpleContainer inv = zain.getBackpack();
        int slot = findCrossbowSlot(inv);
        if (slot < 0) return false;
        swapMainHandSlot(zain, inv, slot);
        return true;
    }

    public static int findTridentSlot(SimpleContainer inv) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.getItem() instanceof TridentItem && !MinecraftGameKnowledge.isAlmostBroken(st, 2)) return i;
        }
        return -1;
    }

    public static int findMaceSlot(SimpleContainer inv) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (MinecraftGameKnowledge.isMaceItem(st) && !MinecraftGameKnowledge.isAlmostBroken(st, 2)) return i;
        }
        return -1;
    }

    public static boolean equipMaceIfAvailable(ZainEntity zain) {
        if (MinecraftGameKnowledge.isMaceItem(zain.getMainHandItem())) return true;
        SimpleContainer inv = zain.getBackpack();
        int slot = findMaceSlot(inv);
        if (slot < 0) return false;
        swapMainHandSlot(zain, inv, slot);
        return true;
    }

    public static int findTotemSlot(SimpleContainer inv) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).is(Items.TOTEM_OF_UNDYING)) return i;
        }
        return -1;
    }

    public static boolean equipEmergencyTotemOffhand(ZainEntity zain) {
        if (zain.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) return true;
        SimpleContainer inv = zain.getBackpack();
        int slot = findTotemSlot(inv);
        if (slot < 0) return false;
        ItemStack oldOff = zain.getOffhandItem().copy();
        zain.setItemSlot(EquipmentSlot.OFFHAND, inv.getItem(slot).copy());
        inv.setItem(slot, oldOff);
        inv.setChanged();
        return true;
    }

    /**
     * Finds a real drinkable Healing or Regeneration potion inside Zain's backpack.
     */
    public static int findHealingPotionSlot(SimpleContainer inv) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.is(Items.POTION)) continue;
            var pot = PotionUtils.getPotion(st);
            if (pot == Potions.HEALING || pot == Potions.STRONG_HEALING
                || pot == Potions.REGENERATION || pot == Potions.LONG_REGENERATION || pot == Potions.STRONG_REGENERATION) {
                return i;
            }
            for (var eff : PotionUtils.getMobEffects(st)) {
                if (eff.getEffect() == MobEffects.HEAL || eff.getEffect() == MobEffects.REGENERATION) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static void swapMainHandSlot(ZainEntity zain, SimpleContainer inv, int slot) {
        ItemStack desired = inv.getItem(slot);
        ItemStack old = zain.getMainHandItem().copy();
        zain.setItemInHand(InteractionHand.MAIN_HAND, desired.copy());
        inv.setItem(slot, old);
        inv.setChanged();
    }

    private static float getArmorScore(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return -1f;
        if (stack.getItem() instanceof ArmorItem armor) {
            float durPenalty = MinecraftGameKnowledge.isAlmostBroken(stack, 3) ? -25f : 0f;
            float ench = MinecraftGameKnowledge.getArmorEnchantScore(stack) * 0.5f;
            return armor.getDefense() * 10f + armor.getToughness() * 2f + ench + durPenalty;
        }
        return -1f;
    }

    public static boolean equipBestArmor(ZainEntity zain) {
        SimpleContainer inv = zain.getBackpack();
        boolean changed = false;
        EquipmentSlot[] armorSlots = { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET };
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack candidate = inv.getItem(i);
            if (candidate.isEmpty()) continue;
            if (candidate.getItem() instanceof ArmorItem armor) {
                EquipmentSlot slot = armor.getEquipmentSlot();
                ItemStack current = zain.getItemBySlot(slot);
                if (getArmorScore(candidate) > getArmorScore(current)) {
                    ItemStack old = current.copy();
                    zain.setItemSlot(slot, candidate.copy());
                    inv.setItem(i, old);
                    changed = true;
                }
            } else {
                // Support Elytra / Carved Pumpkin / Mob Heads in empty armor slots
                for (EquipmentSlot slot : armorSlots) {
                    if (zain.getItemBySlot(slot).isEmpty() && candidate.canEquip(slot, zain)) {
                        zain.setItemSlot(slot, candidate.copyWithCount(1));
                        candidate.shrink(1);
                        if (candidate.isEmpty()) inv.setItem(i, ItemStack.EMPTY);
                        changed = true;
                        break;
                    }
                }
            }
        }
        if (changed) inv.setChanged();
        return changed;
    }

    public static boolean equipBestOffhandShield(ZainEntity zain) {
        if (zain.getOffhandItem().getItem() instanceof ShieldItem) return false;
        SimpleContainer inv = zain.getBackpack();
        int shieldSlot = findShieldSlot(inv);
        if (shieldSlot >= 0) {
            ItemStack oldOff = zain.getOffhandItem().copy();
            zain.setItemSlot(EquipmentSlot.OFFHAND, inv.getItem(shieldSlot).copy());
            inv.setItem(shieldSlot, oldOff);
            inv.setChanged();
            return true;
        }
        return false;
    }

    public static boolean equipBestWeapon(ZainEntity zain) {
        return equipBestCombatWeapon(zain, null);
    }

    public static boolean equipBestCombatWeapon(ZainEntity zain, LivingEntity target) {
        SimpleContainer inv = zain.getBackpack();
        int bestSlot = findBestCombatWeaponSlot(inv, target);
        if (bestSlot < 0) return false;
        float bagScore = getCombatWeaponScore(inv.getItem(bestSlot), target);
        float handScore = getCombatWeaponScore(zain.getMainHandItem(), target);
        if (bagScore > handScore) {
            ItemStack desired = inv.getItem(bestSlot);
            ItemStack old = zain.getMainHandItem().copy();
            zain.setItemInHand(InteractionHand.MAIN_HAND, desired.copy());
            inv.setItem(bestSlot, old);
            inv.setChanged();
            return true;
        }
        return false;
    }

    /** Equips best armor, shield, and melee weapon available in Zain's backpack right now. */
    public static boolean equipAllBestGear(ZainEntity zain) {
        boolean a = equipBestArmor(zain);
        boolean s = equipBestOffhandShield(zain);
        boolean w = equipBestWeapon(zain);
        return a || s || w;
    }

    // ---- Physical World Chest & Container Operations ----

    public static BlockPos findNearestStorageContainer(
        ServerLevel level,
        BlockPos center,
        int radius,
        Predicate<Container> filter
    ) {
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -4; dy <= 4; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)) continue;
                    BlockEntity be = level.getBlockEntity(pos);
                    if (!ZainBlockInteractHelper.isStorageContainer(be)) continue;
                    double d = center.distSqr(pos);
                    if (d >= bestDistSq) continue;
                    if (filter != null) {
                        Container c = ZainBlockInteractHelper.resolveContainer(level, pos);
                        if (c == null || !filter.test(c)) continue;
                    }
                    bestDistSq = d;
                    best = pos.immutable();
                }
            }
        }
        return best;
    }

    public static boolean containerHasFreeSpace(Container container) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack cs = container.getItem(i);
            if (cs.isEmpty() || cs.getCount() < cs.getMaxStackSize()) return true;
        }
        return false;
    }

    public static boolean containerHasItem(Container container, Item item) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            if (container.getItem(i).is(item)) return true;
        }
        return false;
    }

    public static boolean containerHasMatching(Container container, String query) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            if (matchesItemQuery(container.getItem(i), query)) return true;
        }
        return false;
    }

    public static boolean containerHasToolOrArmor(Container container) {
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack st = container.getItem(i);
            if (isToolOrWeapon(st) || st.getItem() instanceof ArmorItem) return true;
        }
        return false;
    }

    /**
     * Physically opens a storage container (lid animation + sound), deposits surplus non-essential
     * backpack items into it, closes the container, and returns the number of moved stacks.
     */
    public static int openAndDepositSurplus(
        ZainEntity zain,
        ServerLevel sl,
        BlockPos pos,
        int minStackToDeposit
    ) {
        Container container = ZainBlockInteractHelper.resolveContainer(sl, pos);
        if (container == null) return 0;
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, true);
        SimpleContainer inv = zain.getBackpack();
        int movedStacks = 0;
        boolean anyChanged = false;
        int chestTotalBefore = countTotalItemsInContainer(container);

        com.zainai.data.ZainSavedData economyData = com.zainai.data.ZainSavedData.get(sl);
        int bestPickSlot = findBestPickaxeSlot(inv);
        int bestAxeSlot = findBestAxeSlot(inv);
        int bestShovelSlot = findBestShovelSlot(inv);
        int bestWeaponSlotKeep = findBestWeaponSlot(inv);
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty()) continue;
            // Always keep food, torches, arrows, rare items, and BuildPlan/survival reserves
            if (st.isEdible() || st.is(Items.TORCH) || st.is(Items.ARROW) || isRareItem(st.getItem())) continue;
            // Keep one best backup of each tool/weapon kind; deposit extra spares/old tiers to base chests!
            if (st.getItem() instanceof ArmorItem armor) {
                float equippedScore = getArmorScore(zain.getItemBySlot(armor.getEquipmentSlot()));
                if (equippedScore <= 0f || getArmorScore(st) > equippedScore) continue;
            } else if (isToolOrWeapon(st)) {
                boolean isBestBackup = i == bestPickSlot || i == bestAxeSlot || i == bestShovelSlot || i == bestWeaponSlotKeep;
                if (isBestBackup) continue;
            } else if (st.isDamageableItem()) {
                continue;
            }
            if (ZainEconomyManager.isReservedForBuildPlan(economyData, st)) continue;
            if (ZainEconomyManager.isProtectedReserve(zain, economyData, st)) continue;
            if (st.getCount() < minStackToDeposit) continue;

            String cat = ZainEconomyManager.categorizeItem(st);
            int maxDeposit = st.getCount();
            if ("wood".equals(cat) || "stone".equals(cat) || "fuel".equals(cat)) {
                int minKeep = ZainEconomyManager.getMinReserveForCategory(cat);
                int curTotal = "wood".equals(cat) ? ZainResourcePlanner.countAllWoodValue(inv)
                    : "stone".equals(cat) ? ZainResourcePlanner.countCobbleAndStone(inv)
                    : ZainResourcePlanner.countFuel(inv);
                int excess = curTotal - minKeep;
                if (excess <= 0) continue;
                // Convert plank-equivalent wood excess conservatively if depositing logs
                int maxUnits = ("wood".equals(cat) && st.is(net.minecraft.tags.ItemTags.LOGS)) ? (excess / 4) : excess;
                if (maxUnits <= 0) continue;
                maxDeposit = Math.min(st.getCount(), maxUnits);
            }

            int remainingToMove = maxDeposit;
            for (int c = 0; c < container.getContainerSize() && remainingToMove > 0; c++) {
                ItemStack cs = container.getItem(c);
                if (cs.isEmpty()) {
                    ItemStack move = st.split(remainingToMove);
                    container.setItem(c, move);
                    remainingToMove = 0;
                    movedStacks++;
                    anyChanged = true;
                    if (st.isEmpty()) inv.setItem(i, ItemStack.EMPTY);
                    break;
                } else if (ItemStack.isSameItemSameTags(cs, st) && cs.getCount() < cs.getMaxStackSize()) {
                    int add = Math.min(remainingToMove, cs.getMaxStackSize() - cs.getCount());
                    if (add > 0) {
                        cs.grow(add);
                        st.shrink(add);
                        remainingToMove -= add;
                        anyChanged = true;
                    }
                    if (st.isEmpty()) {
                        inv.setItem(i, ItemStack.EMPTY);
                        movedStacks++;
                        break;
                    }
                }
            }
            if (remainingToMove < maxDeposit && !st.isEmpty()) {
                movedStacks++;
            }
        }
        int chestTotalAfter = countTotalItemsInContainer(container);
        boolean verifiedDeposit = chestTotalAfter > chestTotalBefore;
        if (anyChanged || verifiedDeposit) {
            container.setChanged();
            inv.setChanged();
            economyData.markStorageDirty();
        }
        ZainEconomyManager.indexContainer(sl, pos, container);
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, false);
        return verifiedDeposit ? Math.max(1, movedStacks) : 0;
    }

    private static int countTotalItemsInContainer(Container container) {
        int total = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack st = container.getItem(i);
            if (!st.isEmpty()) total += st.getCount();
        }
        return total;
    }

    /**
     * Physically opens a storage container and retrieves missing or upgraded tools, weapons, shields,
     * and armor into Zain's backpack, then auto-equips the best gear.
     */
    public static int openAndRetrieveTools(ZainEntity zain, ServerLevel sl, BlockPos pos) {
        Container container = ZainBlockInteractHelper.resolveContainer(sl, pos);
        if (container == null) return 0;
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, true);
        SimpleContainer inv = zain.getBackpack();
        int pulled = 0;

        String[] toolKinds = { "pickaxe", "axe", "shovel", "hoe" };
        for (String kind : toolKinds) {
            float haveBest = Math.max(
                getToolSpeedScore(zain.getMainHandItem(), kind),
                findBestToolSlot(inv, kind) >= 0 ? getToolSpeedScore(inv.getItem(findBestToolSlot(inv, kind)), kind) : 0f
            );
            int bestChestSlot = -1;
            float bestChestScore = haveBest;
            for (int c = 0; c < container.getContainerSize(); c++) {
                float score = getToolSpeedScore(container.getItem(c), kind);
                if (score > bestChestScore) {
                    bestChestScore = score;
                    bestChestSlot = c;
                }
            }
            if (bestChestSlot >= 0) {
                ItemStack pulledStack = container.getItem(bestChestSlot).copy();
                if (zain.tryAddToBackpack(pulledStack)) {
                    container.setItem(bestChestSlot, ItemStack.EMPTY);
                    pulled++;
                }
            }
        }

        // Best melee weapon
        float bestWeaponHave = Math.max(
            getMeleeWeaponScore(zain.getMainHandItem()),
            findBestWeaponSlot(inv) >= 0 ? getMeleeWeaponScore(inv.getItem(findBestWeaponSlot(inv))) : 0f
        );
        int bestWeaponSlot = -1;
        for (int c = 0; c < container.getContainerSize(); c++) {
            float dmg = getMeleeWeaponScore(container.getItem(c));
            if (dmg > bestWeaponHave) {
                bestWeaponHave = dmg;
                bestWeaponSlot = c;
            }
        }
        if (bestWeaponSlot >= 0 && zain.tryAddToBackpack(container.getItem(bestWeaponSlot).copy())) {
            container.setItem(bestWeaponSlot, ItemStack.EMPTY);
            pulled++;
        }

        // Shield if missing
        if (!(zain.getOffhandItem().getItem() instanceof ShieldItem) && findShieldSlot(inv) < 0) {
            for (int c = 0; c < container.getContainerSize(); c++) {
                ItemStack cs = container.getItem(c);
                if (cs.getItem() instanceof ShieldItem && zain.tryAddToBackpack(cs.copy())) {
                    container.setItem(c, ItemStack.EMPTY);
                    pulled++;
                    break;
                }
            }
        }

        // Better armor pieces
        for (EquipmentSlot slot : new EquipmentSlot[]{ EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET }) {
            float curScore = getArmorScore(zain.getItemBySlot(slot));
            int bestArmorSlot = -1;
            for (int c = 0; c < container.getContainerSize(); c++) {
                ItemStack cs = container.getItem(c);
                if (cs.getItem() instanceof ArmorItem a && a.getEquipmentSlot() == slot) {
                    float sc = getArmorScore(cs);
                    if (sc > curScore) {
                        curScore = sc;
                        bestArmorSlot = c;
                    }
                }
            }
            if (bestArmorSlot >= 0 && zain.tryAddToBackpack(container.getItem(bestArmorSlot).copy())) {
                container.setItem(bestArmorSlot, ItemStack.EMPTY);
                pulled++;
            }
        }

        if (pulled > 0) {
            container.setChanged();
            inv.setChanged();
            com.zainai.data.ZainSavedData.get(sl).markStorageDirty();
            equipAllBestGear(zain);
        }
        ZainEconomyManager.indexContainer(sl, pos, container);
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, false);
        return pulled;
    }

    /**
     * Physically opens a storage container and transfers up to {@code maxCount} exact {@code item}
     * into Zain's backpack (useful for crafting, smelting, and building).
     */
    public static int openAndRetrieveItem(ZainEntity zain, ServerLevel sl, BlockPos pos, Item item, int maxCount) {
        Container container = ZainBlockInteractHelper.resolveContainer(sl, pos);
        if (container == null) return 0;
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, true);
        SimpleContainer inv = zain.getBackpack();
        int moved = pullFromOpenContainer(container, inv, item, maxCount);

        if (moved > 0) {
            container.setChanged();
            inv.setChanged();
            com.zainai.data.ZainSavedData.get(sl).markStorageDirty();
        }
        ZainEconomyManager.indexContainer(sl, pos, container);
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, false);
        return moved;
    }

    /** Shared item-transfer helper from an already-open container into a backpack (zero duplication). */
    public static int pullFromOpenContainer(Container container, SimpleContainer inv, Item item, int maxCount) {
        if (container == null || inv == null || item == null || maxCount <= 0) return 0;
        int moved = 0;
        for (int c = 0; c < container.getContainerSize() && moved < maxCount; c++) {
            ItemStack cs = container.getItem(c);
            if (!cs.is(item)) continue;
            int want = Math.min(maxCount - moved, cs.getCount());
            ItemStack part = cs.copy();
            part.setCount(want);
            ItemStack leftover = inv.addItem(part);
            int actuallyAdded = want - leftover.getCount();
            if (actuallyAdded > 0) {
                cs.shrink(actuallyAdded);
                if (cs.isEmpty()) container.setItem(c, ItemStack.EMPTY);
                moved += actuallyAdded;
            }
            if (!leftover.isEmpty()) break;
        }
        return moved;
    }

    /** Shared lookup for live ground drops that are past Zain's own drop-ignore cooldown. */
    public static List<ItemEntity> findPickupableDrops(ServerLevel sl, BlockPos center, double radius, long nowTick) {
        if (sl == null || center == null) return List.of();
        return sl.getEntitiesOfClass(
            ItemEntity.class,
            new AABB(center).inflate(radius),
            it -> it.isAlive() && it.getPersistentData().getLong("ZainDroppedUntilTick") <= nowTick
        );
    }

    /**
     * Physically opens a storage container and retrieves up to {@code maxCount} items matching
     * a natural bilingual query (e.g., "wood", "iron", "pickaxe", "bread").
     */
    public static int openAndRetrieveMatching(ZainEntity zain, ServerLevel sl, BlockPos pos, String query, int maxCount) {
        Container container = ZainBlockInteractHelper.resolveContainer(sl, pos);
        if (container == null) return 0;
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, true);
        SimpleContainer inv = zain.getBackpack();
        int moved = 0;

        for (int c = 0; c < container.getContainerSize() && moved < maxCount; c++) {
            ItemStack cs = container.getItem(c);
            if (!matchesItemQuery(cs, query)) continue;
            int want = Math.min(maxCount - moved, cs.getCount());
            ItemStack part = cs.copy();
            part.setCount(want);
            ItemStack leftover = inv.addItem(part);
            int actuallyAdded = want - leftover.getCount();
            if (actuallyAdded > 0) {
                cs.shrink(actuallyAdded);
                if (cs.isEmpty()) container.setItem(c, ItemStack.EMPTY);
                moved += actuallyAdded;
            }
            if (!leftover.isEmpty()) break; // backpack full
        }

        if (moved > 0) {
            container.setChanged();
            inv.setChanged();
            com.zainai.data.ZainSavedData.get(sl).markStorageDirty();
        }
        ZainEconomyManager.indexContainer(sl, pos, container);
        ZainBlockInteractHelper.setContainerVisualOpen(sl, pos, false);
        return moved;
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
