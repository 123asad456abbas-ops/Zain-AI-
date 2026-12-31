package com.zainai.entity.ai;

import com.zainai.data.SkillType;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.ShovelItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TieredItem;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.EnumSet;

/**
 * Handles survival-authentic enchanting table placement, bookshelf ring setup (up to 15),
 * Lapis-powered enchanting, and Anvil repairs using real backpack materials.
 */
public class ZainEnchantGoal extends Goal {
    private static final int SEARCH_RADIUS = 16;
    private static final int MAX_BOOKSHELVES = 15;
    private static final int AUTO_COOLDOWN_TICKS = 200; // 10s between autonomous checks
    private static final EquipmentSlot[] ARMOR_SLOTS = {
        EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    private final ZainEntity zain;
    private int cooldown = 40;
    private int walkTicks = 0;
    private BlockPos targetPos = null;
    private ActionMode activeMode = ActionMode.NONE;
    private boolean forcedRequest = false;

    private enum ActionMode {
        NONE,
        ENCHANT,
        REPAIR
    }

    public ZainEnchantGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        if (!(zain.level() instanceof ServerLevel sl)) return false;
        if (zain.isEnchantRequestPending()) {
            return true;
        }
        ZainState st = zain.getZainState();
        if (st == ZainState.STAY || st == ZainState.FIGHT || st == ZainState.MINE || st == ZainState.BUILD) {
            return false;
        }
        if (cooldown > 0) {
            cooldown--;
            return false;
        }
        String progMode = ZainSavedData.get(sl).getProgressionMode();
        if ("command".equals(progMode)) {
            return false;
        }
        if (!com.zainai.brain.ZainUnifiedBrainEngine.isAuthorizedFor(zain.getUUID(), "enchant", 54, sl.getGameTime())) {
            return false;
        }
        return hasAnyUtilityWork(sl);
    }

    @Override
    public boolean canContinueToUse() {
        return activeMode != ActionMode.NONE && walkTicks < 180;
    }

    @Override
    public void start() {
        walkTicks = 0;
        targetPos = null;
        activeMode = ActionMode.NONE;
        forcedRequest = zain.consumeEnchantRequest();
        if (zain.level() instanceof ServerLevel sl) {
            int prio = forcedRequest ? 62 : 54;
            com.zainai.brain.ZainUnifiedBrainEngine.authorizeExecution(
                zain.getUUID(), "enchant", prio, "enchant:gear", "enchanting/anvil", "enchant or repair gear", sl.getGameTime(), 240);
        }
    }

    @Override
    public void stop() {
        walkTicks = 0;
        targetPos = null;
        activeMode = ActionMode.NONE;
        forcedRequest = false;
        cooldown = AUTO_COOLDOWN_TICKS;
        com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "enchant", zain.level().getGameTime(), "enchant/repair finished");
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) {
            activeMode = ActionMode.NONE;
            return;
        }
        SimpleContainer inv = zain.getBackpack();
        String dimId = sl.dimension().location().toString();
        BlockPos home = ZainSavedData.get(sl).getHome(dimId);
        BlockPos anchor = (home != null && home.distSqr(zain.blockPosition()) <= 32.0 * 32.0) ? home : zain.blockPosition();

        // Step 1: Place Enchanting Table, Anvil, or Bookshelves from backpack if available
        boolean placedAny = false;
        BlockPos tablePos = findNearestBlock(sl, anchor, SEARCH_RADIUS, false);
        if (tablePos == null && ZainInventoryManager.countItem(inv, Items.ENCHANTING_TABLE) > 0) {
            BlockPos placed = tryPlaceUtilityBlockNearHome(sl, anchor, Items.ENCHANTING_TABLE, Blocks.ENCHANTING_TABLE.defaultBlockState());
            if (placed != null) {
                tablePos = placed;
                placedAny = true;
                zain.playSound(SoundEvents.STONE_PLACE, 0.8f, 1.0f);
                zain.sendWithVerbosity("alert",
                    "Base ke paas Enchanting Table laga diya!",
                    "Placed the Enchanting Table near base!",
                    "بیس کے قریب اینچنٹنگ ٹیبل لگا دیا!",
                    ZainMood.PROUD
                );
            }
        }

        BlockPos anvilPos = findNearestBlock(sl, anchor, SEARCH_RADIUS, true);
        if (anvilPos == null && ZainInventoryManager.countItem(inv, Items.ANVIL) > 0) {
            BlockPos placed = tryPlaceUtilityBlockNearHome(sl, anchor, Items.ANVIL, Blocks.ANVIL.defaultBlockState());
            if (placed != null) {
                anvilPos = placed;
                placedAny = true;
                zain.playSound(SoundEvents.ANVIL_PLACE, 0.8f, 1.0f);
                zain.sendWithVerbosity("alert",
                    "Base ke paas Anvil bhi set kar diya repairs ke liye!",
                    "Placed the Anvil near base for gear repairs!",
                    "مرمت کے لیے بیس کے قریب اینول لگا دیا!",
                    ZainMood.PROUD
                );
            }
        }

        if (tablePos != null && ZainInventoryManager.countItem(inv, Items.BOOKSHELF) > 0) {
            int shelvesPlaced = placeBookshelvesInRing(sl, tablePos, inv);
            if (shelvesPlaced > 0) {
                placedAny = true;
                int total = countValidBookshelves(sl, tablePos);
                zain.playSound(SoundEvents.WOOD_PLACE, 0.8f, 1.0f);
                zain.sendWithVerbosity("alert",
                    shelvesPlaced + "x Bookshelf ring mein laga diye (Total: " + total + "/15)!",
                    "Placed " + shelvesPlaced + " bookshelf(s) around the enchanting table (" + total + "/15)!",
                    shelvesPlaced + " بک شیلف اینچنٹنگ ٹیبل کے گرد لگا دیے (" + total + "/15)!",
                    ZainMood.PROUD
                );
            }
        }

        // Step 2: Decide whether to walk to Anvil (repairs) or Enchanting Table (enchanting)
        if (activeMode == ActionMode.NONE) {
            if (anvilPos != null && findDamagedGear(inv) != null) {
                targetPos = anvilPos;
                activeMode = ActionMode.REPAIR;
            } else if (tablePos != null && findEnchantableItem(inv) != null && ZainInventoryManager.countItem(inv, Items.LAPIS_LAZULI) >= requiredLapis(countValidBookshelves(sl, tablePos))) {
                targetPos = tablePos;
                activeMode = ActionMode.ENCHANT;
            } else {
                if (forcedRequest && !placedAny) {
                    String status = buildMissingStatusMessage(sl, tablePos, anvilPos, inv);
                    zain.sendLocalizedToOwner(status, status, status, ZainMood.CURIOUS);
                }
                activeMode = ActionMode.NONE;
                walkTicks = 200;
                return;
            }
        }

        if (targetPos == null) {
            activeMode = ActionMode.NONE;
            walkTicks = 200;
            return;
        }

        double distSq = zain.distanceToSqr(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5);
        if (distSq > 9.0) {
            int prio = forcedRequest ? 62 : 54;
            if (!com.zainai.brain.ZainUnifiedBrainEngine.isNavigationAuthorized(zain.getUUID(), "enchant", prio, sl.getGameTime())) {
                activeMode = ActionMode.NONE;
                walkTicks = 200;
                return;
            }
            walkTicks++;
            zain.getNavigation().moveTo(targetPos.getX() + 0.5, targetPos.getY(), targetPos.getZ() + 0.5, 1.15D);
            zain.setCurrentTask(activeMode == ActionMode.REPAIR ? "Walking to Anvil to repair gear" : "Walking to Enchanting Table");
            return;
        }

        zain.getNavigation().stop();
        zain.getLookControl().setLookAt(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5);

        if (activeMode == ActionMode.REPAIR) {
            performAnvilRepair(sl, inv);
        } else if (activeMode == ActionMode.ENCHANT) {
            performEnchanting(sl, targetPos, inv);
        }

        activeMode = ActionMode.NONE;
        walkTicks = 200;
        cooldown = AUTO_COOLDOWN_TICKS;
    }

    private boolean hasAnyUtilityWork(ServerLevel sl) {
        SimpleContainer inv = zain.getBackpack();
        BlockPos anchor = zain.blockPosition();
        BlockPos tablePos = findNearestBlock(sl, anchor, SEARCH_RADIUS, false);
        BlockPos anvilPos = findNearestBlock(sl, anchor, SEARCH_RADIUS, true);

        if (tablePos == null && ZainInventoryManager.countItem(inv, Items.ENCHANTING_TABLE) > 0) return true;
        if (anvilPos == null && ZainInventoryManager.countItem(inv, Items.ANVIL) > 0) return true;
        if (tablePos != null && ZainInventoryManager.countItem(inv, Items.BOOKSHELF) > 0
            && countValidBookshelves(sl, tablePos) < MAX_BOOKSHELVES) return true;
        if (anvilPos != null && findDamagedGear(inv) != null) return true;
        if (tablePos != null && findEnchantableItem(inv) != null) {
            int shelves = countValidBookshelves(sl, tablePos);
            if (ZainInventoryManager.countItem(inv, Items.LAPIS_LAZULI) >= requiredLapis(shelves)) {
                return true;
            }
        }
        return false;
    }

    private String buildMissingStatusMessage(ServerLevel sl, BlockPos tablePos, BlockPos anvilPos, SimpleContainer inv) {
        if (tablePos == null && anvilPos == null) {
            return "Abhi paas Enchanting Table ya Anvil nahi hai — 4 Obsidian + 2 Diamond + 1 Book (table) ya 3 Iron Block + 4 Iron (anvil) milte hi bana dunga!";
        }
        if (tablePos != null) {
            int shelves = countValidBookshelves(sl, tablePos);
            int needLapis = requiredLapis(shelves);
            if (findEnchantableItem(inv) == null) {
                return "Sab equipped gear pehle se enchanted hai ya koi eligible tool/armor nahi hai (Bookshelves: " + shelves + "/15).";
            }
            if (ZainInventoryManager.countItem(inv, Items.LAPIS_LAZULI) < needLapis) {
                return "Enchant karne ke liye " + needLapis + "x Lapis Lazuli chahiye (Y=0 pe mine kar sakta hoon)!";
            }
        }
        if (anvilPos != null && findDamagedGear(inv) == null) {
            return "Koi tool/armor 45% durability se neeche nahi hai ya repair material missing hai.";
        }
        return "Enchant/repair check complete — abhi sab theek hai!";
    }

    private void performEnchanting(ServerLevel sl, BlockPos tablePos, SimpleContainer inv) {
        int shelves = countValidBookshelves(sl, tablePos);
        int lapisCost = requiredLapis(shelves);
        if (ZainInventoryManager.countItem(inv, Items.LAPIS_LAZULI) < lapisCost) return;

        ItemStack target = findEnchantableItem(inv);
        if (target == null || target.isEmpty() || !EnchantmentHelper.getEnchantments(target).isEmpty()) return;

        if (!ZainInventoryManager.consumeItem(inv, Items.LAPIS_LAZULI, lapisCost)) return;
        inv.setChanged();

        int tierPower = shelves >= 12 ? 3 : (shelves >= 5 ? 2 : 1);
        String enchLabel = applyAuthenticEnchantments(target, tierPower);
        zain.playSound(SoundEvents.ENCHANTMENT_TABLE_USE, 1.0f, 1.0f);
        zain.awardSkillXp(SkillType.CRAFTING, 24 + shelves * 2, "enchanted " + target.getHoverName().getString());
        zain.setMood(ZainMood.PROUD);
        String itemName = target.getHoverName().getString();
        zain.setCurrentTask("Enchanted " + itemName);
        zain.sendWithVerbosity("alert",
            itemName + " ko " + enchLabel + " se enchant kar diya (" + lapisCost + " Lapis, " + shelves + "/15 shelves)!",
            "Enchanted " + itemName + " with " + enchLabel + " (" + lapisCost + " Lapis, " + shelves + "/15 shelves)!",
            itemName + " کو " + enchLabel + " سے اینچنٹ کر دیا (" + lapisCost + " لاپس)!",
            ZainMood.PROUD
        );
        zain.syncSnapshotToOwner();
    }

    private String applyAuthenticEnchantments(ItemStack stack, int tierPower) {
        Item item = stack.getItem();
        if (item instanceof ArmorItem armor) {
            int protLvl = tierPower >= 3 ? 3 : tierPower;
            stack.enchant(Enchantments.ALL_DAMAGE_PROTECTION, protLvl);
            if (armor.getEquipmentSlot() == EquipmentSlot.FEET && tierPower >= 2) {
                stack.enchant(Enchantments.FALL_PROTECTION, Math.min(3, tierPower));
                return "Protection " + protLvl + " + Feather Falling " + Math.min(3, tierPower);
            }
            if (tierPower >= 2) {
                stack.enchant(Enchantments.UNBREAKING, Math.min(3, tierPower - 1));
                return "Protection " + protLvl + " + Unbreaking " + Math.min(3, tierPower - 1);
            }
            return "Protection " + protLvl;
        }
        if (item instanceof SwordItem) {
            int sharpLvl = tierPower >= 3 ? 3 : tierPower;
            stack.enchant(Enchantments.SHARPNESS, sharpLvl);
            if (tierPower >= 2) {
                stack.enchant(Enchantments.UNBREAKING, Math.min(3, tierPower - 1));
                return "Sharpness " + sharpLvl + " + Unbreaking " + Math.min(3, tierPower - 1);
            }
            return "Sharpness " + sharpLvl;
        }
        if (item instanceof PickaxeItem) {
            int effLvl = tierPower >= 3 ? 4 : (tierPower == 2 ? 2 : 1);
            stack.enchant(Enchantments.BLOCK_EFFICIENCY, effLvl);
            if (tierPower >= 3) {
                stack.enchant(Enchantments.BLOCK_FORTUNE, 2);
                return "Efficiency " + effLvl + " + Fortune 2";
            }
            if (tierPower >= 2) {
                stack.enchant(Enchantments.UNBREAKING, 2);
                return "Efficiency " + effLvl + " + Unbreaking 2";
            }
            return "Efficiency " + effLvl;
        }
        if (item instanceof AxeItem || item instanceof ShovelItem) {
            int effLvl = tierPower >= 3 ? 3 : tierPower;
            stack.enchant(Enchantments.BLOCK_EFFICIENCY, effLvl);
            if (tierPower >= 2) {
                stack.enchant(Enchantments.UNBREAKING, Math.min(3, tierPower));
                return "Efficiency " + effLvl + " + Unbreaking " + Math.min(3, tierPower);
            }
            return "Efficiency " + effLvl;
        }
        stack.enchant(Enchantments.UNBREAKING, tierPower);
        return "Unbreaking " + tierPower;
    }

    private void performAnvilRepair(ServerLevel sl, SimpleContainer inv) {
        ItemStack damaged = findDamagedGear(inv);
        if (damaged == null || damaged.isEmpty() || !damaged.isDamageableItem()) return;
        Item mat = getRepairMaterial(damaged);
        if (mat == null || !ZainInventoryManager.consumeItem(inv, mat, 1)) return;
        inv.setChanged();

        int restore = Math.max(1, damaged.getMaxDamage() / 4);
        int newDamage = Math.max(0, damaged.getDamageValue() - restore);
        damaged.setDamageValue(newDamage);

        zain.playSound(SoundEvents.ANVIL_USE, 0.9f, 1.0f);
        zain.awardSkillXp(SkillType.CRAFTING, 12, "repaired " + damaged.getHoverName().getString());
        String itemName = damaged.getHoverName().getString();
        String matName = mat.getDescription().getString();
        zain.setCurrentTask("Repaired " + itemName);
        zain.sendWithVerbosity("alert",
            "Anvil pe " + itemName + " ko 1x " + matName + " se repair kar diya!",
            "Repaired " + itemName + " on the anvil using 1x " + matName + "!",
            "اینول پر " + itemName + " کو 1 " + matName + " سے مرمت کر دیا!",
            ZainMood.FOCUSED
        );
        zain.syncSnapshotToOwner();
    }

    private ItemStack findEnchantableItem(SimpleContainer inv) {
        // Priority 1: Equipped armor pieces that are unenchanted
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            ItemStack st = zain.getItemBySlot(slot);
            if (!st.isEmpty() && st.getItem() instanceof ArmorItem && EnchantmentHelper.getEnchantments(st).isEmpty()) {
                return st;
            }
        }
        // Priority 2: Held weapon/tool
        ItemStack main = zain.getMainHandItem();
        if (isEnchantableToolOrWeapon(main) && EnchantmentHelper.getEnchantments(main).isEmpty()) {
            return main;
        }
        // Priority 3: Best unenchanted tool/weapon in backpack
        ItemStack best = null;
        int bestTier = -1;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!isEnchantableToolOrWeapon(st) || !EnchantmentHelper.getEnchantments(st).isEmpty()) continue;
            int tier = ZainResourcePlanner.getTierLevel(st);
            if (tier > bestTier) {
                bestTier = tier;
                best = st;
            }
        }
        return best;
    }

    private boolean isEnchantableToolOrWeapon(ItemStack st) {
        if (st == null || st.isEmpty()) return false;
        Item it = st.getItem();
        return it instanceof SwordItem || it instanceof PickaxeItem || it instanceof AxeItem || it instanceof ShovelItem;
    }

    private ItemStack findDamagedGear(SimpleContainer inv) {
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            ItemStack st = zain.getItemBySlot(slot);
            if (needsRepair(st) && hasRepairMaterial(inv, st)) return st;
        }
        ItemStack main = zain.getMainHandItem();
        if (needsRepair(main) && hasRepairMaterial(inv, main)) return main;

        ItemStack best = null;
        int bestTier = -1;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!needsRepair(st) || !hasRepairMaterial(inv, st)) continue;
            int tier = ZainResourcePlanner.getTierLevel(st);
            if (tier > bestTier) {
                bestTier = tier;
                best = st;
            }
        }
        return best;
    }

    private boolean needsRepair(ItemStack st) {
        if (st == null || st.isEmpty() || !st.isDamageableItem()) return false;
        int max = st.getMaxDamage();
        if (max <= 0) return false;
        int remaining = max - st.getDamageValue();
        return remaining < (max * 45) / 100;
    }

    private boolean hasRepairMaterial(SimpleContainer inv, ItemStack st) {
        Item mat = getRepairMaterial(st);
        return mat != null && ZainInventoryManager.countItem(inv, mat) >= 1;
    }

    private Item getRepairMaterial(ItemStack st) {
        Item it = st.getItem();
        if (it instanceof ArmorItem armor) {
            if (armor.getMaterial() == ArmorMaterials.NETHERITE) return Items.NETHERITE_INGOT;
            if (armor.getMaterial() == ArmorMaterials.DIAMOND) return Items.DIAMOND;
            if (armor.getMaterial() == ArmorMaterials.IRON) return Items.IRON_INGOT;
            if (armor.getMaterial() == ArmorMaterials.GOLD) return Items.GOLD_INGOT;
            return null;
        }
        if (it instanceof TieredItem tiered) {
            if (tiered.getTier() == Tiers.NETHERITE) return Items.NETHERITE_INGOT;
            if (tiered.getTier() == Tiers.DIAMOND) return Items.DIAMOND;
            if (tiered.getTier() == Tiers.IRON) return Items.IRON_INGOT;
            if (tiered.getTier() == Tiers.STONE) return Items.COBBLESTONE;
            return null;
        }
        return null;
    }

    private int requiredLapis(int bookshelves) {
        if (bookshelves >= 12) return 3;
        if (bookshelves >= 5) return 2;
        return 1;
    }

    private BlockPos findNearestBlock(ServerLevel sl, BlockPos center, int radius, boolean anvil) {
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -4; dy <= 4; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p)) continue;
                    BlockState state = sl.getBlockState(p);
                    boolean match = anvil
                        ? (state.is(Blocks.ANVIL) || state.is(Blocks.CHIPPED_ANVIL) || state.is(Blocks.DAMAGED_ANVIL))
                        : state.is(Blocks.ENCHANTING_TABLE);
                    if (!match) continue;
                    double d = center.distSqr(p);
                    if (d < bestDistSq) {
                        bestDistSq = d;
                        best = p.immutable();
                    }
                }
            }
        }
        return best;
    }

    public static int countValidBookshelves(ServerLevel sl, BlockPos tablePos) {
        int count = 0;
        for (int dy = 0; dy <= 1; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (Math.abs(dx) != 2 && Math.abs(dz) != 2) continue;
                    BlockPos shelfPos = tablePos.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(shelfPos) || !sl.getBlockState(shelfPos).is(Blocks.BOOKSHELF)) continue;
                    BlockPos between = tablePos.offset(Integer.compare(dx, 0), dy, Integer.compare(dz, 0));
                    if (sl.hasChunkAt(between) && sl.getBlockState(between).isAir()) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    private int placeBookshelvesInRing(ServerLevel sl, BlockPos tablePos, SimpleContainer inv) {
        int existing = countValidBookshelves(sl, tablePos);
        int placed = 0;
        for (int dy = 0; dy <= 1 && (existing + placed) < MAX_BOOKSHELVES; dy++) {
            for (int dx = -2; dx <= 2 && (existing + placed) < MAX_BOOKSHELVES; dx++) {
                for (int dz = -2; dz <= 2 && (existing + placed) < MAX_BOOKSHELVES; dz++) {
                    if (Math.abs(dx) != 2 && Math.abs(dz) != 2) continue;
                    // Leave a doorway gap straight South for easy player/companion access
                    if (dx == 0 && dz == 2) continue;
                    if (ZainInventoryManager.countItem(inv, Items.BOOKSHELF) <= 0) return placed;
                    BlockPos pos = tablePos.offset(dx, dy, dz);
                    BlockPos between = tablePos.offset(Integer.compare(dx, 0), dy, Integer.compare(dz, 0));
                    if (!sl.isInWorldBounds(pos) || !sl.hasChunkAt(pos) || !sl.hasChunkAt(between)) continue;
                    BlockState cur = sl.getBlockState(pos);
                    if (!cur.isAir() && !cur.canBeReplaced()) continue;
                    if (!sl.getBlockState(between).isAir()) continue;
                    if (ZainInventoryManager.consumeItem(inv, Items.BOOKSHELF, 1)) {
                        sl.setBlockAndUpdate(pos, Blocks.BOOKSHELF.defaultBlockState());
                        placed++;
                    }
                }
            }
        }
        return placed;
    }

    private BlockPos tryPlaceUtilityBlockNearHome(ServerLevel sl, BlockPos anchor, Item item, BlockState blockState) {
        for (int r = 2; r <= 5; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    for (int dy = 1; dy >= -1; dy--) {
                        BlockPos pos = anchor.offset(dx, dy, dz);
                        if (!sl.isInWorldBounds(pos) || !sl.hasChunkAt(pos)) continue;
                        BlockState cur = sl.getBlockState(pos);
                        if (!cur.isAir() && !cur.canBeReplaced()) continue;
                        BlockPos below = pos.below();
                        if (!sl.hasChunkAt(below)) continue;
                        if (!sl.getBlockState(below).isFaceSturdy(sl, below, Direction.UP)) continue;
                        if (ZainInventoryManager.consumeItem(zain.getBackpack(), item, 1)) {
                            sl.setBlockAndUpdate(pos, blockState);
                            return pos.immutable();
                        }
                    }
                }
            }
        }
        return null;
    }
}
