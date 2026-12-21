package com.zainai.entity.ai;

import com.zainai.data.SkillType;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.ai.goal.Goal;
import com.zainai.config.ZainConfig;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.EnumSet;

/**
 * Real survival crafting goal:
 * - Consumes actual ingredients from Zain's backpack (and retrieves missing tools/ingredients
 *   from nearby base chests with real lid animations/sounds before giving up).
 * - Supports planks, sticks, torches, bread, crafting table, chest, furnace, pickaxe, axe,
 *   shovel, hoe, sword, shield, bed, door, boat, bucket, flint & steel, bow, arrows, and armor.
 * - Immediately equips newly crafted tools, weapons, shields, and armor.
 */
public class ZainCraftGoal extends Goal {
    private final ZainEntity zain;
    private int cooldown = 0;
    private int chestWalkTicks = 0;
    private boolean walkingToChest = false;
    private int tableWalkTicks = 0;
    private boolean walkingToTable = false;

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
    public void stop() {
        walkingToChest = false;
        chestWalkTicks = 0;
        walkingToTable = false;
        tableWalkTicks = 0;
    }

    @Override
    public void tick() {
        if (cooldown > 0 && !walkingToChest && !walkingToTable) {
            cooldown--;
            return;
        }
        String req = zain.getRequestedCraftItem();
        SimpleContainer inv = zain.getBackpack();
        boolean autoTask = zain.isAutonomousTaskActive();

        // Enforce real Crafting Table proximity for 3x3 survival recipes when enabled
        if (ZainConfig.COMMON.requireCraftingTableFor3x3.get()
            && isThreeByThreeRecipe(req)
            && zain.level() instanceof ServerLevel sl) {
            int tableStatus = ensureCraftingTableNearby(sl, inv, req);
            if (tableStatus == 1) {
                if (++tableWalkTicks < 160) {
                    walkingToTable = true;
                    return;
                }
                walkingToTable = false;
                tableWalkTicks = 0;
            } else if (tableStatus == -1) {
                // Only fail on missing table if we don't have planks/table in a nearby chest either
                int chestStatus = tryRetrieveToolsAndIngredientsFromNearbyChest(sl, req);
                if (chestStatus == 1) {
                    if (++chestWalkTicks < 160) {
                        walkingToChest = true;
                        return;
                    }
                    walkingToChest = false;
                    chestWalkTicks = 0;
                } else if (chestStatus == 2) {
                    int retryStatus = ensureCraftingTableNearby(sl, inv, req);
                    if (retryStatus == 0) {
                        tableStatus = 0;
                    } else if (retryStatus == 1) {
                        walkingToTable = true;
                        return;
                    }
                }
                if (tableStatus == -1) {
                    com.zainai.data.ZainSavedData.get(sl).recordGoalFailure("craft:" + req);
                    zain.setCurrentTask("Need Crafting Table for " + req);
                    if (!autoTask) {
                        zain.sendLocalizedToOwner(
                            "Ye 3x3 recipe hai — " + req + " banane ke liye paas ek Crafting Table (ya 4 planks) chahiye!",
                            "That's a 3x3 recipe — I need a nearby Crafting Table (or 4 planks to place one) to craft " + req + "!",
                            "یہ 3x3 ریسپی ہے — " + req + " بنانے کے لیے کرافٹنگ ٹیبل یا 4 پلینکس چاہیے!",
                            ZainMood.CURIOUS
                        );
                    }
                    walkingToChest = false;
                    chestWalkTicks = 0;
                    walkingToTable = false;
                    tableWalkTicks = 0;
                    zain.setAutonomousTaskActive(false);
                    zain.setZainState(ZainState.FOLLOW);
                    zain.syncSnapshotToOwner();
                    cooldown = 20;
                    return;
                }
            }
            walkingToTable = false;
            tableWalkTicks = 0;
        }

        // First try crafting with what's already in backpack
        String craftedName = craftRequestedOrEssential(inv, req);

        // If missing ingredients or tools, physically walk to and pull from a nearby storage container first!
        if (craftedName == null && zain.level() instanceof ServerLevel sl) {
            int status = tryRetrieveToolsAndIngredientsFromNearbyChest(sl, req);
            if (status == 1) {
                // Still walking to chest — stay in CRAFT mode until arrival (with timeout)
                if (++chestWalkTicks < 160) {
                    walkingToChest = true;
                    return;
                }
            }
            walkingToChest = false;
            chestWalkTicks = 0;
            if (status == 2) {
                craftedName = craftRequestedOrEssential(inv, req);
            }
        }
        if (craftedName != null) {
            ZainInventoryManager.equipAllBestGear(zain);
            if (zain.level() instanceof ServerLevel sl) {
                com.zainai.data.ZainSavedData data = com.zainai.data.ZainSavedData.get(sl);
                data.recordCraftedItem(req, 1);
                data.clearGoalFailure("craft:" + req);
                data.recordRoutineCompleted("CRAFT_UPGRADE", sl.getGameTime());
                ZainEconomyManager.recordConsumedCategory(sl, "crafting", 1);
            }
            zain.playSound(SoundEvents.WOOD_PLACE, 0.7f, 1.2f);
            zain.awardSkillXp(SkillType.CRAFTING, 16, "crafted " + craftedName);
            zain.setMood(ZainMood.PROUD);
            zain.setCurrentTask("Crafted " + craftedName);
            if (!autoTask || craftedName.contains("Diamond") || craftedName.contains("Netherite") || craftedName.contains("Shield")) {
                zain.sendLocalizedToOwner(
                    "Lo dost, " + craftedName + " craft kar ke ready kar liya!",
                    "Crafted " + craftedName + " and equipped anything usable!",
                    "لو دوست، " + craftedName + " بنا کر تیار کر لیا!",
                    ZainMood.PROUD
                );
            }
        } else {
            if (zain.level() instanceof ServerLevel sl) {
                com.zainai.data.ZainSavedData.get(sl).recordGoalFailure("craft:" + req);
            }
            zain.setCurrentTask("Missing materials to craft " + req);
            if (!autoTask) {
                zain.sendLocalizedToOwner(
                    "Abhi mere backpack ya paas wale chest mein " + req + " ke liye saman poora nahi hai.",
                    "I don't have enough ingredients for " + req + " in my backpack or nearby chests yet.",
                    "میرے بیگ یا قریب کے چیسٹ میں ابھی " + req + " کے لیے سامان پورا نہیں ہے۔",
                    ZainMood.CURIOUS
                );
            }
        }
        walkingToChest = false;
        chestWalkTicks = 0;
        walkingToTable = false;
        tableWalkTicks = 0;
        zain.setAutonomousTaskActive(false);
        zain.setZainState(ZainState.FOLLOW);
        zain.syncSnapshotToOwner();
        cooldown = 20;
    }

    /** True for vanilla 3x3 Crafting Table recipes (2x2 hand-craftable items return false). */
    private boolean isThreeByThreeRecipe(String req) {
        String r = req == null ? "" : req.toLowerCase();
        if (r.contains("plank") || r.contains("stick") || r.contains("torch")
            || r.contains("table") || r.contains("bench") || r.contains("flint") || r.contains("lighter")) {
            return false;
        }
        return r.contains("pick") || r.contains("axe") || r.contains("shovel") || r.contains("spade")
            || r.contains("hoe") || r.contains("sword") || r.contains("shield") || r.contains("bed")
            || r.contains("door") || r.contains("boat") || r.contains("bucket") || r.contains("bow")
            || r.contains("arrow") || r.contains("bread") || r.contains("chest") || r.contains("furnace")
            || r.contains("helmet") || r.contains("cap") || r.contains("chestplate") || r.contains("armor")
            || r.contains("armour") || r.contains("legging") || r.contains("pants") || r.contains("boot");
    }

    /**
     * Ensures a real Crafting Table is within reach for 3x3 crafting.
     * Returns: 0 = ready (within 4 blocks of a real table), 1 = walking to table, -1 = no table available.
     */
    private int ensureCraftingTableNearby(ServerLevel sl, SimpleContainer inv, String req) {
        BlockPos table = findNearestCraftingTable(sl, zain.blockPosition(), 16);
        if (table != null) {
            double distSq = zain.distanceToSqr(table.getX() + 0.5, table.getY() + 0.5, table.getZ() + 0.5);
            if (distSq <= 16.0) {
                zain.getLookControl().setLookAt(table.getX() + 0.5, table.getY() + 0.5, table.getZ() + 0.5);
                return 0;
            }
            zain.getNavigation().moveTo(table.getX() + 0.5, table.getY(), table.getZ() + 0.5, 1.16D);
            zain.setCurrentTask("Walking to crafting table for " + req);
            return 1;
        }
        // Try placing a real Crafting Table already in backpack
        if (ZainInventoryManager.countItem(inv, Items.CRAFTING_TABLE) > 0) {
            if (placeCraftingTableBesideZain(sl, inv)) return 0;
        }
        // Otherwise legitimately craft one from 4 planks (or 1 log) and place it directly (safe even if bag is full)
        if (canConsumeAnyPlanks(inv, 4)) {
            BlockPos spot = findPlacementSpotBesideZain(sl);
            if (spot != null && consumeAnyPlanks(inv, 4)) {
                sl.setBlockAndUpdate(spot, Blocks.CRAFTING_TABLE.defaultBlockState());
                zain.playSound(SoundEvents.WOOD_PLACE, 0.7f, 1.0f);
                zain.awardSkillXp(SkillType.CRAFTING, 6, "set up crafting table");
                return 0;
            }
        }
        return -1;
    }

    private BlockPos findNearestCraftingTable(ServerLevel sl, BlockPos center, int radius) {
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p) || !sl.getBlockState(p).is(Blocks.CRAFTING_TABLE)) continue;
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

    private BlockPos findPlacementSpotBesideZain(ServerLevel sl) {
        BlockPos base = zain.blockPosition();
        for (int r = 1; r <= 2; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    for (int dy = 0; dy >= -1; dy--) {
                        BlockPos pos = base.offset(dx, dy, dz);
                        if (!sl.hasChunkAt(pos) || !sl.isEmptyBlock(pos)) continue;
                        BlockState below = sl.getBlockState(pos.below());
                        if (!below.isSolidRender(sl, pos.below())) continue;
                        return pos.immutable();
                    }
                }
            }
        }
        return null;
    }

    private boolean placeCraftingTableBesideZain(ServerLevel sl, SimpleContainer inv) {
        BlockPos pos = findPlacementSpotBesideZain(sl);
        if (pos == null) return false;
        if (ZainInventoryManager.consumeItem(inv, Items.CRAFTING_TABLE, 1)) {
            sl.setBlockAndUpdate(pos, Blocks.CRAFTING_TABLE.defaultBlockState());
            zain.playSound(SoundEvents.WOOD_PLACE, 0.7f, 1.0f);
            return true;
        }
        return false;
    }

    /** Returns: 0 = no chest nearby / nothing pulled, 1 = walking to chest, 2 = pulled supplies. */
    private int tryRetrieveToolsAndIngredientsFromNearbyChest(ServerLevel sl, String req) {
        String r = req == null ? "" : req.toLowerCase();
        BlockPos chestPos = ZainEconomyManager.findRememberedChestForQuery(sl, zain.blockPosition(), r, 22);
        if (chestPos == null) {
            chestPos = ZainInventoryManager.findNearestStorageContainer(sl, zain.blockPosition(), 16, null);
        }
        if (chestPos == null) return 0;
        double distSq = zain.distanceToSqr(chestPos.getX() + 0.5, chestPos.getY() + 0.5, chestPos.getZ() + 0.5);
        if (distSq > 16.0) {
            zain.getNavigation().moveTo(chestPos.getX() + 0.5, chestPos.getY(), chestPos.getZ() + 0.5, 1.18D);
            zain.setCurrentTask("Fetching crafting supplies from chest");
            return 1;
        }
        int pulled = 0;
        pulled += ZainInventoryManager.openAndRetrieveTools(zain, sl, chestPos);
        // Also pull common survival crafting ingredients relevant to the requested item
        Item[] needed = {
            Items.OAK_LOG, Items.SPRUCE_LOG, Items.BIRCH_LOG,
            Items.OAK_PLANKS, Items.SPRUCE_PLANKS, Items.BIRCH_PLANKS,
            Items.STICK, Items.COBBLESTONE, Items.IRON_INGOT,
            Items.COAL, Items.CHARCOAL, Items.WHEAT,
            Items.STRING, Items.FLINT, Items.FEATHER, Items.WHITE_WOOL
        };
        for (Item item : needed) {
            if (isIngredientRelevant(r, item) && ZainInventoryManager.countItem(zain.getBackpack(), item) < 8) {
                pulled += ZainInventoryManager.openAndRetrieveItem(zain, sl, chestPos, item, 8);
            }
        }
        return pulled > 0 ? 2 : 0;
    }

    private boolean isIngredientRelevant(String r, Item item) {
        if (item == Items.OAK_LOG || item == Items.SPRUCE_LOG || item == Items.BIRCH_LOG
            || item == Items.OAK_PLANKS || item == Items.SPRUCE_PLANKS || item == Items.BIRCH_PLANKS
            || item == Items.STICK) return true;
        if (r.contains("torch")) return item == Items.COAL || item == Items.CHARCOAL;
        if (r.contains("bread")) return item == Items.WHEAT;
        if (r.contains("bow")) return item == Items.STRING;
        if (r.contains("arrow")) return item == Items.FLINT || item == Items.FEATHER;
        if (r.contains("flint") || r.contains("lighter")) return item == Items.FLINT || item == Items.IRON_INGOT;
        if (r.contains("bed")) return item == Items.WHITE_WOOL;
        return item == Items.COBBLESTONE || item == Items.IRON_INGOT;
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
                addCraftedOutput(new ItemStack(Items.STICK, 4));
                return "4x Sticks";
            }
        }
        if (r.contains("torch")) {
            if (ZainInventoryManager.countItem(inv, Items.STICK) >= 1) {
                if (ZainInventoryManager.consumeItem(inv, Items.COAL, 1)
                    || ZainInventoryManager.consumeItem(inv, Items.CHARCOAL, 1)) {
                    ZainInventoryManager.consumeItem(inv, Items.STICK, 1);
                    addCraftedOutput(new ItemStack(Items.TORCH, 4));
                    return "4x Torches";
                }
            }
        }
        if (r.contains("bread")) {
            if (ZainInventoryManager.consumeItem(inv, Items.WHEAT, 3)) {
                addCraftedOutput(new ItemStack(Items.BREAD, 1));
                return "1x Bread";
            }
        }
        if (r.contains("table") || r.contains("bench")) {
            if (consumeAnyPlanks(inv, 4)) {
                addCraftedOutput(new ItemStack(Items.CRAFTING_TABLE, 1));
                return "1x Crafting Table";
            }
        }
        if (r.contains("chest")) {
            if (consumeAnyPlanks(inv, 8)) {
                addCraftedOutput(new ItemStack(Items.CHEST, 1));
                return "1x Chest";
            }
        }
        if (r.contains("furnace")) {
            if (ZainInventoryManager.consumeItem(inv, Items.COBBLESTONE, 8)) {
                addCraftedOutput(new ItemStack(Items.FURNACE, 1));
                return "1x Furnace";
            }
        }
        if (r.contains("netherite_pick")) {
            if (ZainInventoryManager.countItem(inv, Items.NETHERITE_INGOT) >= 1
                && ZainInventoryManager.countItem(inv, Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE) >= 1) {
                boolean hasInBag = ZainInventoryManager.countItem(inv, Items.DIAMOND_PICKAXE) >= 1;
                boolean hasInHand = zain.getMainHandItem().is(Items.DIAMOND_PICKAXE);
                if (hasInBag || hasInHand) {
                    if (hasInBag) ZainInventoryManager.consumeItem(inv, Items.DIAMOND_PICKAXE, 1);
                    else zain.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    ZainInventoryManager.consumeItem(inv, Items.NETHERITE_INGOT, 1);
                    ZainInventoryManager.consumeItem(inv, Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 1);
                    addCraftedOutput(new ItemStack(Items.NETHERITE_PICKAXE, 1));
                    return "1x Netherite Pickaxe";
                }
            }
        }
        if (r.contains("netherite_sword")) {
            if (ZainInventoryManager.countItem(inv, Items.NETHERITE_INGOT) >= 1
                && ZainInventoryManager.countItem(inv, Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE) >= 1) {
                boolean hasInBag = ZainInventoryManager.countItem(inv, Items.DIAMOND_SWORD) >= 1;
                boolean hasInHand = zain.getMainHandItem().is(Items.DIAMOND_SWORD);
                if (hasInBag || hasInHand) {
                    if (hasInBag) ZainInventoryManager.consumeItem(inv, Items.DIAMOND_SWORD, 1);
                    else zain.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    ZainInventoryManager.consumeItem(inv, Items.NETHERITE_INGOT, 1);
                    ZainInventoryManager.consumeItem(inv, Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 1);
                    addCraftedOutput(new ItemStack(Items.NETHERITE_SWORD, 1));
                    return "1x Netherite Sword";
                }
            }
        }
        if (r.contains("pick")) {
            if (ZainInventoryManager.countItem(inv, Items.DIAMOND) >= 3 && ZainInventoryManager.countItem(inv, Items.STICK) >= 2) {
                ZainInventoryManager.consumeItem(inv, Items.DIAMOND, 3);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.DIAMOND_PICKAXE, 1));
                return "1x Diamond Pickaxe";
            }
            if (ZainInventoryManager.countItem(inv, Items.IRON_INGOT) >= 3 && ZainInventoryManager.countItem(inv, Items.STICK) >= 2) {
                ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 3);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.IRON_PICKAXE, 1));
                return "1x Iron Pickaxe";
            }
            if (ZainInventoryManager.countItem(inv, Items.COBBLESTONE) >= 3 && ZainInventoryManager.countItem(inv, Items.STICK) >= 2) {
                ZainInventoryManager.consumeItem(inv, Items.COBBLESTONE, 3);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.STONE_PICKAXE, 1));
                return "1x Stone Pickaxe";
            }
            if (ZainInventoryManager.countItem(inv, Items.STICK) >= 2 && canConsumeAnyPlanks(inv, 3) && consumeAnyPlanks(inv, 3)) {
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.WOODEN_PICKAXE, 1));
                return "1x Wooden Pickaxe";
            }
        }
        if (r.contains("axe") && !r.contains("pick")) {
            if (ZainInventoryManager.countItem(inv, Items.DIAMOND) >= 3 && ZainInventoryManager.countItem(inv, Items.STICK) >= 2) {
                ZainInventoryManager.consumeItem(inv, Items.DIAMOND, 3);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.DIAMOND_AXE, 1));
                return "1x Diamond Axe";
            }
            if (ZainInventoryManager.countItem(inv, Items.IRON_INGOT) >= 3 && ZainInventoryManager.countItem(inv, Items.STICK) >= 2) {
                ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 3);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.IRON_AXE, 1));
                return "1x Iron Axe";
            }
            if (ZainInventoryManager.countItem(inv, Items.COBBLESTONE) >= 3 && ZainInventoryManager.countItem(inv, Items.STICK) >= 2) {
                ZainInventoryManager.consumeItem(inv, Items.COBBLESTONE, 3);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.STONE_AXE, 1));
                return "1x Stone Axe";
            }
            if (ZainInventoryManager.countItem(inv, Items.STICK) >= 2 && canConsumeAnyPlanks(inv, 3) && consumeAnyPlanks(inv, 3)) {
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.WOODEN_AXE, 1));
                return "1x Wooden Axe";
            }
        }
        if (r.contains("shovel") || r.contains("spade")) {
            if (ZainInventoryManager.countItem(inv, Items.DIAMOND) >= 1 && ZainInventoryManager.countItem(inv, Items.STICK) >= 2) {
                ZainInventoryManager.consumeItem(inv, Items.DIAMOND, 1);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.DIAMOND_SHOVEL, 1));
                return "1x Diamond Shovel";
            }
            if (ZainInventoryManager.countItem(inv, Items.IRON_INGOT) >= 1 && ZainInventoryManager.countItem(inv, Items.STICK) >= 2) {
                ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 1);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.IRON_SHOVEL, 1));
                return "1x Iron Shovel";
            }
            if (ZainInventoryManager.countItem(inv, Items.COBBLESTONE) >= 1 && ZainInventoryManager.countItem(inv, Items.STICK) >= 2) {
                ZainInventoryManager.consumeItem(inv, Items.COBBLESTONE, 1);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.STONE_SHOVEL, 1));
                return "1x Stone Shovel";
            }
            if (ZainInventoryManager.countItem(inv, Items.STICK) >= 2 && canConsumeAnyPlanks(inv, 1) && consumeAnyPlanks(inv, 1)) {
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.WOODEN_SHOVEL, 1));
                return "1x Wooden Shovel";
            }
        }
        if (r.contains("hoe")) {
            if (ZainInventoryManager.countItem(inv, Items.DIAMOND) >= 2 && ZainInventoryManager.countItem(inv, Items.STICK) >= 2) {
                ZainInventoryManager.consumeItem(inv, Items.DIAMOND, 2);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.DIAMOND_HOE, 1));
                return "1x Diamond Hoe";
            }
            if (ZainInventoryManager.countItem(inv, Items.IRON_INGOT) >= 2 && ZainInventoryManager.countItem(inv, Items.STICK) >= 2) {
                ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 2);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.IRON_HOE, 1));
                return "1x Iron Hoe";
            }
            if (ZainInventoryManager.countItem(inv, Items.COBBLESTONE) >= 2 && ZainInventoryManager.countItem(inv, Items.STICK) >= 2) {
                ZainInventoryManager.consumeItem(inv, Items.COBBLESTONE, 2);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.STONE_HOE, 1));
                return "1x Stone Hoe";
            }
            if (ZainInventoryManager.countItem(inv, Items.STICK) >= 2 && canConsumeAnyPlanks(inv, 2) && consumeAnyPlanks(inv, 2)) {
                ZainInventoryManager.consumeItem(inv, Items.STICK, 2);
                addCraftedOutput(new ItemStack(Items.WOODEN_HOE, 1));
                return "1x Wooden Hoe";
            }
        }
        if (r.contains("sword")) {
            if (ZainInventoryManager.countItem(inv, Items.DIAMOND) >= 2 && ZainInventoryManager.countItem(inv, Items.STICK) >= 1) {
                ZainInventoryManager.consumeItem(inv, Items.DIAMOND, 2);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 1);
                addCraftedOutput(new ItemStack(Items.DIAMOND_SWORD, 1));
                return "1x Diamond Sword";
            }
            if (ZainInventoryManager.countItem(inv, Items.IRON_INGOT) >= 2 && ZainInventoryManager.countItem(inv, Items.STICK) >= 1) {
                ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 2);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 1);
                addCraftedOutput(new ItemStack(Items.IRON_SWORD, 1));
                return "1x Iron Sword";
            }
            if (ZainInventoryManager.countItem(inv, Items.COBBLESTONE) >= 2 && ZainInventoryManager.countItem(inv, Items.STICK) >= 1) {
                ZainInventoryManager.consumeItem(inv, Items.COBBLESTONE, 2);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 1);
                addCraftedOutput(new ItemStack(Items.STONE_SWORD, 1));
                return "1x Stone Sword";
            }
            if (ZainInventoryManager.countItem(inv, Items.STICK) >= 1 && canConsumeAnyPlanks(inv, 2) && consumeAnyPlanks(inv, 2)) {
                ZainInventoryManager.consumeItem(inv, Items.STICK, 1);
                addCraftedOutput(new ItemStack(Items.WOODEN_SWORD, 1));
                return "1x Wooden Sword";
            }
        }
        if (r.contains("shield")) {
            if (ZainInventoryManager.countItem(inv, Items.IRON_INGOT) >= 1 && canConsumeAnyPlanks(inv, 6)) {
                ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 1);
                consumeAnyPlanks(inv, 6);
                addCraftedOutput(new ItemStack(Items.SHIELD, 1));
                return "1x Shield";
            }
        }
        if (r.contains("bed")) {
            // Check BOTH wool and planks BEFORE consuming anything so wool is never lost!
            if (canConsumeAnyWool(inv, 3) && canConsumeAnyPlanks(inv, 3)) {
                consumeAnyWool(inv, 3);
                consumeAnyPlanks(inv, 3);
                addCraftedOutput(new ItemStack(Items.RED_BED, 1));
                return "1x Bed";
            }
        }
        if (r.contains("door")) {
            if (consumeAnyPlanks(inv, 6)) {
                addCraftedOutput(new ItemStack(Items.OAK_DOOR, 3));
                return "3x Oak Doors";
            }
        }
        if (r.contains("boat")) {
            if (consumeAnyPlanks(inv, 5)) {
                addCraftedOutput(new ItemStack(Items.OAK_BOAT, 1));
                return "1x Oak Boat";
            }
        }
        if (r.contains("bucket")) {
            if (ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 3)) {
                addCraftedOutput(new ItemStack(Items.BUCKET, 1));
                return "1x Bucket";
            }
        }
        if (r.contains("flint") || r.contains("lighter")) {
            if (ZainInventoryManager.countItem(inv, Items.IRON_INGOT) >= 1 && ZainInventoryManager.countItem(inv, Items.FLINT) >= 1) {
                ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 1);
                ZainInventoryManager.consumeItem(inv, Items.FLINT, 1);
                addCraftedOutput(new ItemStack(Items.FLINT_AND_STEEL, 1));
                return "1x Flint & Steel";
            }
        }
        if (r.contains("bow")) {
            if (ZainInventoryManager.countItem(inv, Items.STICK) >= 3 && ZainInventoryManager.countItem(inv, Items.STRING) >= 3) {
                ZainInventoryManager.consumeItem(inv, Items.STICK, 3);
                ZainInventoryManager.consumeItem(inv, Items.STRING, 3);
                addCraftedOutput(new ItemStack(Items.BOW, 1));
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
                addCraftedOutput(new ItemStack(Items.ARROW, 4));
                return "4x Arrows";
            }
        }
        if (r.contains("helmet") || r.contains("cap")) {
            if (ZainInventoryManager.consumeItem(inv, Items.DIAMOND, 5)) {
                addCraftedOutput(new ItemStack(Items.DIAMOND_HELMET, 1));
                return "1x Diamond Helmet";
            }
            if (ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 5)) {
                addCraftedOutput(new ItemStack(Items.IRON_HELMET, 1));
                return "1x Iron Helmet";
            }
        }
        if (r.contains("chestplate") || r.contains("armor") || r.contains("armour")) {
            if (ZainInventoryManager.consumeItem(inv, Items.DIAMOND, 8)) {
                addCraftedOutput(new ItemStack(Items.DIAMOND_CHESTPLATE, 1));
                return "1x Diamond Chestplate";
            }
            if (ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 8)) {
                addCraftedOutput(new ItemStack(Items.IRON_CHESTPLATE, 1));
                return "1x Iron Chestplate";
            }
        }
        if (r.contains("legging") || r.contains("pants")) {
            if (ZainInventoryManager.consumeItem(inv, Items.DIAMOND, 7)) {
                addCraftedOutput(new ItemStack(Items.DIAMOND_LEGGINGS, 1));
                return "1x Diamond Leggings";
            }
            if (ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 7)) {
                addCraftedOutput(new ItemStack(Items.IRON_LEGGINGS, 1));
                return "1x Iron Leggings";
            }
        }
        if (r.contains("boot")) {
            if (ZainInventoryManager.consumeItem(inv, Items.DIAMOND, 4)) {
                addCraftedOutput(new ItemStack(Items.DIAMOND_BOOTS, 1));
                return "1x Diamond Boots";
            }
            if (ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 4)) {
                addCraftedOutput(new ItemStack(Items.IRON_BOOTS, 1));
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
                addCraftedOutput(new ItemStack(pairs[i][1], 4));
                return names[i];
            }
        }
        return null;
    }

    private void addCraftedOutput(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;
        if (!zain.tryAddToBackpack(stack)) {
            zain.spawnAtLocation(stack);
        }
    }

    private static final Item[][] PLANK_LOG_PAIRS = {
        { Items.OAK_PLANKS, Items.OAK_LOG },
        { Items.SPRUCE_PLANKS, Items.SPRUCE_LOG },
        { Items.BIRCH_PLANKS, Items.BIRCH_LOG },
        { Items.JUNGLE_PLANKS, Items.JUNGLE_LOG },
        { Items.ACACIA_PLANKS, Items.ACACIA_LOG },
        { Items.DARK_OAK_PLANKS, Items.DARK_OAK_LOG },
        { Items.MANGROVE_PLANKS, Items.MANGROVE_LOG },
        { Items.CHERRY_PLANKS, Items.CHERRY_LOG }
    };

    private boolean canConsumeAnyPlanks(SimpleContainer inv, int amount) {
        for (Item[] p : PLANK_LOG_PAIRS) {
            int have = ZainInventoryManager.countItem(inv, p[0]);
            if (have + (ZainInventoryManager.countItem(inv, p[1]) * 4) >= amount) return true;
        }
        return false;
    }

    /** Matches planks and logs of the SAME wood type so wrong logs are never wasted. */
    private boolean consumeAnyPlanks(SimpleContainer inv, int amount) {
        for (Item[] p : PLANK_LOG_PAIRS) {
            if (ZainInventoryManager.consumeItem(inv, p[0], amount)) return true;
        }
        for (Item[] p : PLANK_LOG_PAIRS) {
            int have = ZainInventoryManager.countItem(inv, p[0]);
            int logs = ZainInventoryManager.countItem(inv, p[1]);
            if (have + logs * 4 >= amount) {
                while (ZainInventoryManager.countItem(inv, p[0]) < amount && ZainInventoryManager.consumeItem(inv, p[1], 1)) {
                    addCraftedOutput(new ItemStack(p[0], 4));
                }
                if (ZainInventoryManager.consumeItem(inv, p[0], amount)) return true;
            }
        }
        return false;
    }

    private boolean canConsumeAnyWool(SimpleContainer inv, int amount) {
        Item[] wools = {
            Items.WHITE_WOOL, Items.RED_WOOL, Items.BLUE_WOOL, Items.BLACK_WOOL,
            Items.BROWN_WOOL, Items.GRAY_WOOL, Items.LIGHT_GRAY_WOOL, Items.GREEN_WOOL
        };
        for (Item w : wools) {
            if (ZainInventoryManager.countItem(inv, w) >= amount) return true;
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
