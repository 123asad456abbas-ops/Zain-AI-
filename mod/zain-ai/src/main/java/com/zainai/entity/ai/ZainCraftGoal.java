package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.SkillType;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.List;

/**
 * Fast, reliable survival crafting goal:
 * - Consumes actual ingredients from Zain's backpack (and retrieves missing tools/ingredients
 *   from nearby base chests with real lid animations/sounds before giving up).
 * - Auto-converts logs -> planks (mixed wood supported) -> sticks inside a single craft step
 *   so crafting never stalls or falsely reports "missing materials".
 * - Respects requested material tiers (wood/stone/iron/diamond/netherite) and preserves
 *   enchantments/NBT on smithing upgrades.
 * - Immediately equips newly crafted tools, weapons, shields, and armor.
 */
public class ZainCraftGoal extends Goal {
    private static final Item[][] PLANK_LOG_PAIRS = {
        { Items.OAK_PLANKS, Items.OAK_LOG },
        { Items.SPRUCE_PLANKS, Items.SPRUCE_LOG },
        { Items.BIRCH_PLANKS, Items.BIRCH_LOG },
        { Items.JUNGLE_PLANKS, Items.JUNGLE_LOG },
        { Items.ACACIA_PLANKS, Items.ACACIA_LOG },
        { Items.DARK_OAK_PLANKS, Items.DARK_OAK_LOG },
        { Items.MANGROVE_PLANKS, Items.MANGROVE_LOG },
        { Items.CHERRY_PLANKS, Items.CHERRY_LOG },
        { Items.CRIMSON_PLANKS, Items.CRIMSON_STEM },
        { Items.WARPED_PLANKS, Items.WARPED_STEM }
    };

    private static final Item[] ALL_WOOLS = {
        Items.WHITE_WOOL, Items.ORANGE_WOOL, Items.MAGENTA_WOOL, Items.LIGHT_BLUE_WOOL,
        Items.YELLOW_WOOL, Items.LIME_WOOL, Items.PINK_WOOL, Items.GRAY_WOOL,
        Items.LIGHT_GRAY_WOOL, Items.CYAN_WOOL, Items.PURPLE_WOOL, Items.BLUE_WOOL,
        Items.BROWN_WOOL, Items.GREEN_WOOL, Items.RED_WOOL, Items.BLACK_WOOL
    };

    private static final double READY_TABLE_PICKUP_RANGE_SQ = 96.0 * 96.0;
    private static final long SIMPLE_TABLE_CRAFT_TICKS = 80L;  // 4s
    private static final long HEAVY_TABLE_CRAFT_TICKS = 120L;  // 6s

    private final ZainEntity zain;
    private int cooldown = 0;
    private int chestWalkTicks = 0;
    private boolean walkingToChest = false;
    private boolean triedChestThisCraft = false;
    private int tableWalkTicks = 0;
    private boolean walkingToTable = false;
    private BlockPos activeTablePos = null;
    private boolean stagingAtTable = false;
    private final List<ItemStack> stagedOutputs = new ArrayList<>();
    private int pickupWalkTicks = 0;

    public ZainCraftGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        if (zain.getZainState() == ZainState.CRAFT
            && !"smelt".equalsIgnoreCase(zain.getRequestedCraftItem())) {
            return true;
        }
        if (zain.getZainState() == ZainState.STAY || zain.getZainState() == ZainState.FIGHT) return false;
        if (!(zain.level() instanceof ServerLevel sl)) return false;
        ZainEntity.ActiveCraftJob ready = zain.findNearestReadyCraftJob(sl, sl.getGameTime(), READY_TABLE_PICKUP_RANGE_SQ);
        if (ready == null) return false;
        // Never fight pathfinding during active mining/building unless already standing right beside the table
        if (zain.getZainState() == ZainState.MINE || zain.getZainState() == ZainState.BUILD) {
            return zain.blockPosition().distSqr(ready.tablePos()) <= 16.0;
        }
        return true;
    }

    @Override
    public void start() {
        if (zain.level() instanceof ServerLevel sl
            && zain.getZainState() == ZainState.CRAFT
            && !"smelt".equalsIgnoreCase(zain.getRequestedCraftItem())) {
            String req = zain.getRequestedCraftItem();
            String label = (req == null || req.isBlank()) ? "torch" : req;
            com.zainai.brain.ZainUnifiedBrainEngine.authorizeExecution(
                zain.getUUID(), "craft", 58, "craft:" + label, label, "crafted " + label, sl.getGameTime(), 500);
        }
    }

    @Override
    public void stop() {
        if (zain.level() instanceof ServerLevel sl) {
            com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "craft", sl.getGameTime(), "crafting stopped");
        }
        walkingToChest = false;
        chestWalkTicks = 0;
        triedChestThisCraft = false;
        walkingToTable = false;
        tableWalkTicks = 0;
        activeTablePos = null;
        stagingAtTable = false;
        stagedOutputs.clear();
        pickupWalkTicks = 0;
    }

    @Override
    public void tick() {
        // Priority 1: Return to pick up any completed Crafting Table job in ONE trip!
        if (zain.level() instanceof ServerLevel sl) {
            long now = sl.getGameTime();
            ZainEntity.ActiveCraftJob ready = zain.findNearestReadyCraftJob(sl, now, READY_TABLE_PICKUP_RANGE_SQ);
            if (ready != null) {
                boolean busyOther = zain.getZainState() == ZainState.MINE || zain.getZainState() == ZainState.BUILD;
                double distSq = zain.blockPosition().distSqr(ready.tablePos());
                if (!busyOther || distSq <= 16.0) {
                    if (distSq > 16.0 && ++pickupWalkTicks < 180) {
                        if (com.zainai.brain.ZainUnifiedBrainEngine.isNavigationAuthorized(zain.getUUID(), "craft", 58, now)
                            && zain.getTarget() == null) {
                            zain.getNavigation().moveTo(ready.tablePos().getX() + 0.5, ready.tablePos().getY(), ready.tablePos().getZ() + 0.5, 1.25D);
                            zain.setCurrentTask("Returning to table for " + ready.itemLabel());
                        }
                        return;
                    }
                    pickupWalkTicks = 0;
                    collectAllReadyJobsAtTable(sl, ready.tablePos(), now);
                    if (zain.getZainState() != ZainState.CRAFT) return;
                }
            }
        }

        if (zain.getZainState() != ZainState.CRAFT || "smelt".equalsIgnoreCase(zain.getRequestedCraftItem())) {
            return;
        }
        if (cooldown > 0 && !walkingToChest && !walkingToTable) {
            cooldown--;
            return;
        }
        String req = zain.getRequestedCraftItem();
        if (req == null || req.isBlank()) req = "torch";
        SimpleContainer inv = zain.getBackpack();
        boolean autoTask = zain.isAutonomousTaskActive();
        activeTablePos = null;

        // Enforce real Crafting Table proximity for 3x3 survival recipes when enabled
        boolean useTable = ZainConfig.COMMON.requireCraftingTableFor3x3.get() && isThreeByThreeRecipe(req);
        if (useTable && zain.level() instanceof ServerLevel sl) {
            int tableStatus = ensureCraftingTableNearby(sl, inv, req);
            if (tableStatus == 1) {
                if (++tableWalkTicks < 140) {
                    walkingToTable = true;
                    return;
                }
                walkingToTable = false;
                tableWalkTicks = 0;
            } else if (tableStatus == -1) {
                // Only check a nearby chest ONCE per craft attempt so we never loop on missing tables
                if (!triedChestThisCraft) {
                    int chestStatus = tryRetrieveToolsAndIngredientsFromNearbyChest(sl, req);
                    if (chestStatus == 1) {
                        if (++chestWalkTicks < 140) {
                            walkingToChest = true;
                            return;
                        }
                    }
                    walkingToChest = false;
                    chestWalkTicks = 0;
                    triedChestThisCraft = true;
                    if (chestStatus == 2) {
                        int retryStatus = ensureCraftingTableNearby(sl, inv, req);
                        if (retryStatus == 0) {
                            tableStatus = 0;
                        } else if (retryStatus == 1) {
                            walkingToTable = true;
                            return;
                        }
                    }
                }
                if (tableStatus == -1) {
                    ZainSavedData.get(sl).recordGoalFailure("craft:" + req);
                    com.zainai.brain.ZainCognitiveEngine.recordActionOutcome(
                        zain.getUUID(), ZainSavedData.get(sl), "craft:" + req, false, "missing crafting table", sl.getGameTime());
                    zain.setCurrentTask("Need Crafting Table for " + req);
                    if (!autoTask) {
                        zain.sendLocalizedToOwner(
                            "Ye 3x3 recipe hai — " + req + " banane ke liye paas ek Crafting Table (ya 4 planks) chahiye!",
                            "That's a 3x3 recipe — I need a nearby Crafting Table (or 4 planks to place one) to craft " + req + "!",
                            "یہ 3x3 ریسپی ہے — " + req + " بنانے کے لیے کرافٹنگ ٹیبل یا 4 پلینکس چاہیے!",
                            ZainMood.CURIOUS
                        );
                    }
                    finishCraftCycle();
                    return;
                }
            }
            walkingToTable = false;
            tableWalkTicks = 0;
        }

        // First try crafting directly (stage final 3x3 output at the Crafting Table so Zain leaves immediately!)
        stagingAtTable = useTable && activeTablePos != null;
        stagedOutputs.clear();
        String craftedName = craftRequestedOrEssential(inv, req);

        // If missing ingredients or tools, physically walk to and pull from a nearby storage container AT MOST ONCE!
        if (craftedName == null && !triedChestThisCraft && zain.level() instanceof ServerLevel sl) {
            stagingAtTable = false;
            stagedOutputs.clear();
            int status = tryRetrieveToolsAndIngredientsFromNearbyChest(sl, req);
            if (status == 1) {
                if (++chestWalkTicks < 140) {
                    walkingToChest = true;
                    return;
                }
            }
            walkingToChest = false;
            chestWalkTicks = 0;
            triedChestThisCraft = true;
            if (status == 2) {
                stagingAtTable = useTable && activeTablePos != null;
                stagedOutputs.clear();
                craftedName = craftRequestedOrEssential(inv, req);
            }
        }

        if (craftedName != null) {
            // Fire-and-forget: if this was a 3x3 recipe at a Crafting Table, register persistent job & LEAVE immediately!
            if (stagingAtTable && !stagedOutputs.isEmpty() && activeTablePos != null && zain.level() instanceof ServerLevel sl) {
                long duration = isHeavyCraftItem(req) ? HEAVY_TABLE_CRAFT_TICKS : SIMPLE_TABLE_CRAFT_TICKS;
                long readyAt = sl.getGameTime() + duration;
                String dimId = sl.dimension().location().toString();
                for (ItemStack out : stagedOutputs) {
                    zain.registerCraftJob(activeTablePos, dimId, readyAt, craftedName, out);
                }
                ZainSavedData data = ZainSavedData.get(sl);
                data.clearGoalFailure("craft:" + req);
                com.zainai.brain.ZainCognitiveEngine.rememberShortTerm(
                    zain.getUUID(),
                    "Staged craft on table (pending pickup): " + craftedName);
                ZainEconomyManager.recordConsumedCategory(sl, "crafting", 1);
                zain.playSound(SoundEvents.WOOD_PLACE, 0.7f, 1.0f);
                long estSecs = Math.max(2L, Math.round(duration / 20.0));
                zain.setCurrentTask("Crafting " + craftedName + " on table (away)");
                if (!autoTask || craftedName.contains("Diamond") || craftedName.contains("Netherite") || craftedName.contains("Shield") || craftedName.contains("Enchanting")) {
                    zain.sendWithVerbosity("alert",
                        "Crafting Table par " + craftedName + " rakh diya (~" + estSecs + "s) — ready hone pe aake utha lunga, tab tak dusra kaam karta hoon!",
                        "Set " + craftedName + " up on the crafting table (~" + estSecs + "s) — leaving to handle other tasks until it's ready!",
                        craftedName + " کرافٹنگ ٹیبل پر رکھ دیا (~" + estSecs + " سیکنڈ) — تیار ہونے پر اٹھا لوں گا!",
                        ZainMood.FOCUSED
                    );
                }
                stagingAtTable = false;
                stagedOutputs.clear();
                finishCraftCycle();
                return;
            }

            // 2x2 hand-craftable item (planks/sticks/torches/crafting table/flint & steel): immediate in-hand craft!
            stagingAtTable = false;
            stagedOutputs.clear();
            if (autoTask && req.toLowerCase().contains("torch")
                && ZainResourcePlanner.countTorches(inv) < ZainConfig.COMMON.minTorchTarget.get()) {
                craftRequestedOrEssential(inv, req);
            }
            ZainInventoryManager.equipAllBestGear(zain);
            if (zain.level() instanceof ServerLevel sl) {
                ZainSavedData data = ZainSavedData.get(sl);
                data.recordCraftedItem(req, 1);
                data.clearGoalFailure("craft:" + req);
                data.recordRoutineCompleted("CRAFT_UPGRADE", sl.getGameTime());
                com.zainai.brain.ZainCognitiveEngine.recordActionOutcome(
                    zain.getUUID(), data, "craft:" + req, true, craftedName, sl.getGameTime());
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
            stagingAtTable = false;
            stagedOutputs.clear();
            if (zain.level() instanceof ServerLevel sl) {
                ZainSavedData failData = ZainSavedData.get(sl);
                failData.recordGoalFailure("craft:" + req);
                com.zainai.brain.ZainCognitiveEngine.recordActionOutcome(
                    zain.getUUID(), failData, "craft:" + req, false, "missing materials", sl.getGameTime());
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
        finishCraftCycle();
    }

    private void collectAllReadyJobsAtTable(ServerLevel sl, BlockPos tablePos, long now) {
        String dim = sl.dimension().location().toString();
        SimpleContainer inv = zain.getBackpack();
        int collected = 0;
        String lastLabel = "item";
        Iterator<ZainEntity.ActiveCraftJob> it = zain.getActiveCraftJobs().iterator();
        while (it.hasNext()) {
            ZainEntity.ActiveCraftJob job = it.next();
            if (!dim.equals(job.dimensionId())) continue;
            if (now < job.readyAtGameTime()) continue;
            if (!job.tablePos().equals(tablePos)) continue;
            ItemStack out = job.outputStack();
            if (out != null && !out.isEmpty()) {
                ItemStack leftover = inv.addItem(out.copy());
                if (!leftover.isEmpty()) {
                    zain.spawnAtLocation(leftover);
                }
                lastLabel = job.itemLabel();
                collected++;
                ZainSavedData data = ZainSavedData.get(sl);
                data.recordCraftedItem(lastLabel, 1);
                data.recordRoutineCompleted("CRAFT_UPGRADE", now);
            }
            it.remove();
        }
        if (collected > 0) {
            inv.setChanged();
            ZainInventoryManager.equipAllBestGear(zain);
            ZainSavedData data = ZainSavedData.get(sl);
            String verifiedKey = "craft:" + lastLabel.trim().toLowerCase().replace(' ', '_');
            com.zainai.brain.ZainCognitiveEngine.recordActionOutcome(
                zain.getUUID(), data, verifiedKey, true, "collected " + collected + "x " + lastLabel, now);
            zain.playSound(SoundEvents.WOOD_PLACE, 0.7f, 1.2f);
            zain.awardSkillXp(SkillType.CRAFTING, 16 * collected, "collected crafted " + lastLabel);
            zain.setMood(ZainMood.PROUD);
            zain.setCurrentTask("Collected " + lastLabel + " from table");
            zain.sendWithVerbosity("alert",
                collected == 1
                    ? "Crafting Table ready tha — " + lastLabel + " utha kar equip kar liya!"
                    : "Crafting Table ready tha — " + collected + " crafted items utha kar equip kar liye!",
                collected == 1
                    ? "Crafting table finished — picked up and equipped " + lastLabel + "!"
                    : "Crafting table finished — picked up " + collected + " crafted items!",
                collected == 1
                    ? "کرافٹنگ ٹیبل تیار تھا — " + lastLabel + " اٹھا کر پہن لیا!"
                    : "کرافٹنگ ٹیبل تیار تھا — " + collected + " آئٹمز اٹھا لیے!",
                ZainMood.PROUD
            );
            zain.syncSnapshotToOwner();
        }
    }

    private boolean isHeavyCraftItem(String req) {
        String r = req == null ? "" : req.toLowerCase();
        return r.contains("helmet") || r.contains("chestplate") || r.contains("legging")
            || r.contains("boot") || r.contains("armor") || r.contains("armour")
            || r.contains("netherite") || r.contains("bed") || r.contains("enchant")
            || r.contains("anvil");
    }

    private void finishCraftCycle() {
        if (zain.level() instanceof ServerLevel sl) {
            com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "craft", sl.getGameTime(), "craft cycle finished");
        }
        walkingToChest = false;
        chestWalkTicks = 0;
        triedChestThisCraft = false;
        walkingToTable = false;
        tableWalkTicks = 0;
        activeTablePos = null;
        stagingAtTable = false;
        stagedOutputs.clear();
        zain.setAutonomousTaskActive(false);
        zain.setZainState(ZainState.FOLLOW);
        zain.syncSnapshotToOwner();
        cooldown = 4;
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
            || r.contains("armour") || r.contains("legging") || r.contains("pants") || r.contains("boot")
            || r.contains("enchant") || r.contains("bookshelf") || r.contains("anvil") || r.contains("iron_block");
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
                activeTablePos = table.immutable();
                zain.getLookControl().setLookAt(table.getX() + 0.5, table.getY() + 0.5, table.getZ() + 0.5);
                return 0;
            }
            if (com.zainai.brain.ZainUnifiedBrainEngine.isNavigationAuthorized(zain.getUUID(), "craft", 58, sl.getGameTime())
                && zain.getTarget() == null) {
                zain.getNavigation().moveTo(table.getX() + 0.5, table.getY(), table.getZ() + 0.5, 1.25D);
                zain.setCurrentTask("Walking to crafting table for " + req);
            }
            return 1;
        }
        // Try placing a real Crafting Table already in backpack
        if (ZainInventoryManager.countItem(inv, Items.CRAFTING_TABLE) > 0) {
            if (placeCraftingTableBesideZain(sl, inv)) return 0;
        }
        // Otherwise legitimately craft one from 4 planks/logs (mixed wood allowed) and place it directly
        if (canConsumeAnyPlanks(inv, 4)) {
            BlockPos spot = findPlacementSpotBesideZain(sl);
            if (spot != null && consumeAnyPlanks(inv, 4)) {
                sl.setBlockAndUpdate(spot, Blocks.CRAFTING_TABLE.defaultBlockState());
                activeTablePos = spot.immutable();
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
        for (int r = 1; r <= 3; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    for (int dy = 1; dy >= -1; dy--) {
                        BlockPos pos = base.offset(dx, dy, dz);
                        if (!sl.isInWorldBounds(pos) || !sl.hasChunkAt(pos)) continue;
                        BlockState cur = sl.getBlockState(pos);
                        if (!cur.isAir() && !cur.canBeReplaced()) continue;
                        if (cur.is(Blocks.LAVA) || cur.is(Blocks.WATER)) continue;
                        BlockPos belowPos = pos.below();
                        if (!sl.hasChunkAt(belowPos)) continue;
                        BlockState below = sl.getBlockState(belowPos);
                        if (!below.isSolidRender(sl, belowPos) && !below.isFaceSturdy(sl, belowPos, net.minecraft.core.Direction.UP)) {
                            continue;
                        }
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
            activeTablePos = pos.immutable();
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
            if (com.zainai.brain.ZainUnifiedBrainEngine.isNavigationAuthorized(zain.getUUID(), "craft", 58, sl.getGameTime())
                && zain.getTarget() == null) {
                zain.getNavigation().moveTo(chestPos.getX() + 0.5, chestPos.getY(), chestPos.getZ() + 0.5, 1.25D);
                zain.setCurrentTask("Fetching crafting supplies from chest");
            }
            return 1;
        }
        Container container = ZainBlockInteractHelper.resolveContainer(sl, chestPos);
        if (container == null) return 0;

        // Retrieve better tools first, then open the chest ONCE to batch-pull all needed ingredients cleanly
        int pulled = ZainInventoryManager.openAndRetrieveTools(zain, sl, chestPos);
        SimpleContainer inv = zain.getBackpack();
        ZainBlockInteractHelper.setContainerVisualOpen(sl, chestPos, true);
        int batchPulled = 0;

        // Always pull relevant wood/logs/planks (all types) and sticks if short
        if (countTotalPlanks(inv) < 8) {
            for (Item[] p : PLANK_LOG_PAIRS) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, p[0], 8);
                if (countTotalPlanks(inv) >= 8) break;
            }
            if (countTotalPlanks(inv) < 8) {
                for (Item[] p : PLANK_LOG_PAIRS) {
                    batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, p[1], 4);
                    if (countTotalLogs(inv) >= 4) break;
                }
            }
        }
        if (ZainInventoryManager.countItem(inv, Items.STICK) < 4) {
            batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.STICK, 8);
        }
        if (r.contains("torch") && ZainResourcePlanner.countFuel(inv) < 8) {
            batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.COAL, 8);
            batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.CHARCOAL, 8);
        }
        if (r.contains("bread") && ZainInventoryManager.countItem(inv, Items.WHEAT) < 6) {
            batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.WHEAT, 12);
        }
        if (r.contains("bow") && ZainInventoryManager.countItem(inv, Items.STRING) < 3) {
            batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.STRING, 6);
        }
        if (r.contains("arrow")) {
            if (ZainInventoryManager.countItem(inv, Items.FLINT) < 4) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.FLINT, 8);
            }
            if (ZainInventoryManager.countItem(inv, Items.FEATHER) < 4) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.FEATHER, 8);
            }
        }
        if (r.contains("flint") || r.contains("lighter")) {
            if (ZainInventoryManager.countItem(inv, Items.FLINT) < 1) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.FLINT, 2);
            }
            if (ZainInventoryManager.countItem(inv, Items.IRON_INGOT) < 1) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.IRON_INGOT, 4);
            }
        }
        if (r.contains("bed") && ZainResourcePlanner.countWool(inv) < 3) {
            for (Item w : ALL_WOOLS) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, w, 3);
                if (ZainResourcePlanner.countWool(inv) >= 3) break;
            }
        }
        if (r.contains("netherite")) {
            batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.NETHERITE_INGOT, 2);
            batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 2);
            if (r.contains("pick")) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.DIAMOND_PICKAXE, 1);
            } else if (r.contains("sword")) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.DIAMOND_SWORD, 1);
            } else if (r.contains("axe")) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.DIAMOND_AXE, 1);
            } else if (r.contains("shovel") || r.contains("spade")) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.DIAMOND_SHOVEL, 1);
            } else if (r.contains("helmet") || r.contains("cap")) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.DIAMOND_HELMET, 1);
            } else if (r.contains("chestplate")) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.DIAMOND_CHESTPLATE, 1);
            } else if (r.contains("legging") || r.contains("pants")) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.DIAMOND_LEGGINGS, 1);
            } else if (r.contains("boot")) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.DIAMOND_BOOTS, 1);
            }
        }
        // Always grab cobble/iron/diamond if crafting tools, armor, furnace, shield, bucket
        boolean needsMineral = r.contains("pick") || r.contains("axe") || r.contains("shovel") || r.contains("spade")
            || r.contains("hoe") || r.contains("sword") || r.contains("shield") || r.contains("bucket")
            || r.contains("furnace") || r.contains("helmet") || r.contains("cap") || r.contains("chestplate")
            || r.contains("armor") || r.contains("armour") || r.contains("legging") || r.contains("pants")
            || r.contains("boot");
        if (needsMineral) {
            if (ZainInventoryManager.countItem(inv, Items.COBBLESTONE) < 8) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.COBBLESTONE, 12);
            }
            if (ZainInventoryManager.countItem(inv, Items.IRON_INGOT) < 8) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.IRON_INGOT, 8);
            }
            if (ZainInventoryManager.countItem(inv, Items.DIAMOND) < 8) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.DIAMOND, 8);
            }
        }
        if (r.contains("enchant") || r.contains("bookshelf")) {
            if (ZainInventoryManager.countItem(inv, Items.OBSIDIAN) < 4) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.OBSIDIAN, 4);
            }
            if (ZainInventoryManager.countItem(inv, Items.BOOK) < 3) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.BOOK, 3);
            }
            if (ZainInventoryManager.countItem(inv, Items.DIAMOND) < 2) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.DIAMOND, 2);
            }
        }
        if (r.contains("anvil")) {
            if (ZainInventoryManager.countItem(inv, Items.IRON_BLOCK) < 3) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.IRON_BLOCK, 3);
            }
            if (ZainInventoryManager.countItem(inv, Items.IRON_INGOT) < 31) {
                batchPulled += ZainInventoryManager.pullFromOpenContainer(container, inv, Items.IRON_INGOT, 31);
            }
        }
        if (batchPulled > 0) {
            container.setChanged();
            inv.setChanged();
        }
        ZainEconomyManager.indexContainer(sl, chestPos, container);
        ZainBlockInteractHelper.setContainerVisualOpen(sl, chestPos, false);
        return (pulled + batchPulled) > 0 ? 2 : 0;
    }

    private String craftRequestedOrEssential(SimpleContainer inv, String req) {
        String r = req == null ? "torch" : req.toLowerCase();
        String tier = detectRequestedTier(r);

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
            if (hasFuel(inv) && ensureSticks(inv, 1)) {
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
        // Check ARMOR before wooden "chest" so "chestplate" NEVER turns into a Chest!
        if (r.contains("netherite_helmet")) {
            return upgradeToNetherite(inv, Items.DIAMOND_HELMET, Items.NETHERITE_HELMET, "1x Netherite Helmet", EquipmentSlot.HEAD);
        }
        if (r.contains("netherite_chestplate")) {
            return upgradeToNetherite(inv, Items.DIAMOND_CHESTPLATE, Items.NETHERITE_CHESTPLATE, "1x Netherite Chestplate", EquipmentSlot.CHEST);
        }
        if (r.contains("netherite_leggings")) {
            return upgradeToNetherite(inv, Items.DIAMOND_LEGGINGS, Items.NETHERITE_LEGGINGS, "1x Netherite Leggings", EquipmentSlot.LEGS);
        }
        if (r.contains("netherite_boots")) {
            return upgradeToNetherite(inv, Items.DIAMOND_BOOTS, Items.NETHERITE_BOOTS, "1x Netherite Boots", EquipmentSlot.FEET);
        }
        if (r.contains("helmet") || r.contains("cap")) {
            return craftArmorPiece(inv, tier, 5, Items.DIAMOND_HELMET, "Diamond Helmet", Items.IRON_HELMET, "Iron Helmet");
        }
        if (r.contains("chestplate")) {
            return craftArmorPiece(inv, tier, 8, Items.DIAMOND_CHESTPLATE, "Diamond Chestplate", Items.IRON_CHESTPLATE, "Iron Chestplate");
        }
        if (r.contains("legging") || r.contains("pants")) {
            return craftArmorPiece(inv, tier, 7, Items.DIAMOND_LEGGINGS, "Diamond Leggings", Items.IRON_LEGGINGS, "Iron Leggings");
        }
        if (r.contains("boot")) {
            return craftArmorPiece(inv, tier, 4, Items.DIAMOND_BOOTS, "Diamond Boots", Items.IRON_BOOTS, "Iron Boots");
        }
        if (r.contains("armor") || r.contains("armour")) {
            return craftBestMissingArmorPiece(inv, tier);
        }
        if (r.contains("chest") && !r.contains("chestplate")) {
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
            return upgradeToNetherite(inv, Items.DIAMOND_PICKAXE, Items.NETHERITE_PICKAXE, "1x Netherite Pickaxe", null);
        }
        if (r.contains("netherite_sword")) {
            return upgradeToNetherite(inv, Items.DIAMOND_SWORD, Items.NETHERITE_SWORD, "1x Netherite Sword", null);
        }
        if (r.contains("netherite_axe")) {
            return upgradeToNetherite(inv, Items.DIAMOND_AXE, Items.NETHERITE_AXE, "1x Netherite Axe", null);
        }
        if (r.contains("netherite_shovel")) {
            return upgradeToNetherite(inv, Items.DIAMOND_SHOVEL, Items.NETHERITE_SHOVEL, "1x Netherite Shovel", null);
        }
        if (r.contains("pick")) {
            return craftToolWithAutoSticks(inv, tier, 3, 2,
                Items.DIAMOND_PICKAXE, "Diamond Pickaxe",
                Items.IRON_PICKAXE, "Iron Pickaxe",
                Items.STONE_PICKAXE, "Stone Pickaxe",
                Items.WOODEN_PICKAXE, "Wooden Pickaxe");
        }
        if (r.contains("axe") && !r.contains("pick")) {
            return craftToolWithAutoSticks(inv, tier, 3, 2,
                Items.DIAMOND_AXE, "Diamond Axe",
                Items.IRON_AXE, "Iron Axe",
                Items.STONE_AXE, "Stone Axe",
                Items.WOODEN_AXE, "Wooden Axe");
        }
        if (r.contains("shovel") || r.contains("spade")) {
            return craftToolWithAutoSticks(inv, tier, 1, 2,
                Items.DIAMOND_SHOVEL, "Diamond Shovel",
                Items.IRON_SHOVEL, "Iron Shovel",
                Items.STONE_SHOVEL, "Stone Shovel",
                Items.WOODEN_SHOVEL, "Wooden Shovel");
        }
        if (r.contains("hoe")) {
            return craftToolWithAutoSticks(inv, tier, 2, 2,
                Items.DIAMOND_HOE, "Diamond Hoe",
                Items.IRON_HOE, "Iron Hoe",
                Items.STONE_HOE, "Stone Hoe",
                Items.WOODEN_HOE, "Wooden Hoe");
        }
        if (r.contains("sword")) {
            return craftToolWithAutoSticks(inv, tier, 2, 1,
                Items.DIAMOND_SWORD, "Diamond Sword",
                Items.IRON_SWORD, "Iron Sword",
                Items.STONE_SWORD, "Stone Sword",
                Items.WOODEN_SWORD, "Wooden Sword");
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
            if (ZainInventoryManager.countItem(inv, Items.STRING) >= 3 && ensureSticks(inv, 3)) {
                ZainInventoryManager.consumeItem(inv, Items.STICK, 3);
                ZainInventoryManager.consumeItem(inv, Items.STRING, 3);
                addCraftedOutput(new ItemStack(Items.BOW, 1));
                return "1x Bow";
            }
        }
        if (r.contains("arrow")) {
            if (ZainInventoryManager.countItem(inv, Items.FLINT) >= 1
                && ZainInventoryManager.countItem(inv, Items.FEATHER) >= 1
                && ensureSticks(inv, 1)) {
                ZainInventoryManager.consumeItem(inv, Items.FLINT, 1);
                ZainInventoryManager.consumeItem(inv, Items.STICK, 1);
                ZainInventoryManager.consumeItem(inv, Items.FEATHER, 1);
                addCraftedOutput(new ItemStack(Items.ARROW, 4));
                return "4x Arrows";
            }
        }
        if (r.contains("enchant")) {
            if (ZainInventoryManager.countItem(inv, Items.OBSIDIAN) >= 4
                && ZainInventoryManager.countItem(inv, Items.DIAMOND) >= 2
                && ZainInventoryManager.countItem(inv, Items.BOOK) >= 1) {
                ZainInventoryManager.consumeItem(inv, Items.OBSIDIAN, 4);
                ZainInventoryManager.consumeItem(inv, Items.DIAMOND, 2);
                ZainInventoryManager.consumeItem(inv, Items.BOOK, 1);
                addCraftedOutput(new ItemStack(Items.ENCHANTING_TABLE, 1));
                return "1x Enchanting Table";
            }
        }
        if (r.contains("bookshelf")) {
            if (ZainInventoryManager.countItem(inv, Items.BOOK) >= 3 && canConsumeAnyPlanks(inv, 6)) {
                ZainInventoryManager.consumeItem(inv, Items.BOOK, 3);
                consumeAnyPlanks(inv, 6);
                addCraftedOutput(new ItemStack(Items.BOOKSHELF, 1));
                return "1x Bookshelf";
            }
        }
        if (r.contains("iron_block")) {
            if (ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 9)) {
                addCraftedOutput(new ItemStack(Items.IRON_BLOCK, 1));
                return "1x Iron Block";
            }
        }
        if (r.contains("anvil")) {
            int blocks = ZainInventoryManager.countItem(inv, Items.IRON_BLOCK);
            int ingots = ZainInventoryManager.countItem(inv, Items.IRON_INGOT);
            int needBlocks = Math.max(0, 3 - blocks);
            if (ingots >= needBlocks * 9 + 4) {
                if (needBlocks > 0) {
                    ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, needBlocks * 9);
                    addImmediateOutput(new ItemStack(Items.IRON_BLOCK, needBlocks));
                }
                ZainInventoryManager.consumeItem(inv, Items.IRON_BLOCK, 3);
                ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 4);
                addCraftedOutput(new ItemStack(Items.ANVIL, 1));
                return "1x Anvil";
            }
        }
        return null;
    }

    private String detectRequestedTier(String r) {
        if (r.contains("netherite")) return "netherite";
        if (r.contains("diamond")) return "diamond";
        if (r.contains("iron")) return "iron";
        if (r.contains("stone") || r.contains("cobble")) return "stone";
        if (r.contains("wood")) return "wood";
        return "any";
    }

    private String craftBestMissingArmorPiece(SimpleContainer inv, String tier) {
        boolean allowDia = "any".equals(tier) || "diamond".equals(tier);
        boolean allowIron = "any".equals(tier) || "iron".equals(tier);
        if (allowDia) {
            if (ZainResourcePlanner.getTierLevel(zain.getItemBySlot(EquipmentSlot.CHEST)) < 4
                && ZainInventoryManager.consumeItem(inv, Items.DIAMOND, 8)) {
                addCraftedOutput(new ItemStack(Items.DIAMOND_CHESTPLATE, 1));
                return "1x Diamond Chestplate";
            }
            if (ZainResourcePlanner.getTierLevel(zain.getItemBySlot(EquipmentSlot.LEGS)) < 4
                && ZainInventoryManager.consumeItem(inv, Items.DIAMOND, 7)) {
                addCraftedOutput(new ItemStack(Items.DIAMOND_LEGGINGS, 1));
                return "1x Diamond Leggings";
            }
            if (ZainResourcePlanner.getTierLevel(zain.getItemBySlot(EquipmentSlot.HEAD)) < 4
                && ZainInventoryManager.consumeItem(inv, Items.DIAMOND, 5)) {
                addCraftedOutput(new ItemStack(Items.DIAMOND_HELMET, 1));
                return "1x Diamond Helmet";
            }
            if (ZainResourcePlanner.getTierLevel(zain.getItemBySlot(EquipmentSlot.FEET)) < 4
                && ZainInventoryManager.consumeItem(inv, Items.DIAMOND, 4)) {
                addCraftedOutput(new ItemStack(Items.DIAMOND_BOOTS, 1));
                return "1x Diamond Boots";
            }
        }
        if (allowIron) {
            if (ZainResourcePlanner.getTierLevel(zain.getItemBySlot(EquipmentSlot.CHEST)) < 3
                && ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 8)) {
                addCraftedOutput(new ItemStack(Items.IRON_CHESTPLATE, 1));
                return "1x Iron Chestplate";
            }
            if (ZainResourcePlanner.getTierLevel(zain.getItemBySlot(EquipmentSlot.LEGS)) < 3
                && ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 7)) {
                addCraftedOutput(new ItemStack(Items.IRON_LEGGINGS, 1));
                return "1x Iron Leggings";
            }
            if (ZainResourcePlanner.getTierLevel(zain.getItemBySlot(EquipmentSlot.HEAD)) < 3
                && ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 5)) {
                addCraftedOutput(new ItemStack(Items.IRON_HELMET, 1));
                return "1x Iron Helmet";
            }
            if (ZainResourcePlanner.getTierLevel(zain.getItemBySlot(EquipmentSlot.FEET)) < 3
                && ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, 4)) {
                addCraftedOutput(new ItemStack(Items.IRON_BOOTS, 1));
                return "1x Iron Boots";
            }
        }
        return null;
    }

    private String craftArmorPiece(
        SimpleContainer inv,
        String tier,
        int cost,
        Item diaOut, String diaName,
        Item ironOut, String ironName
    ) {
        boolean allowDia = "any".equals(tier) || "diamond".equals(tier);
        boolean allowIron = "any".equals(tier) || "iron".equals(tier);
        if (allowDia && ZainInventoryManager.consumeItem(inv, Items.DIAMOND, cost)) {
            addCraftedOutput(new ItemStack(diaOut, 1));
            return "1x " + diaName;
        }
        if (allowIron && ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, cost)) {
            addCraftedOutput(new ItemStack(ironOut, 1));
            return "1x " + ironName;
        }
        return null;
    }

    private String craftToolWithAutoSticks(
        SimpleContainer inv,
        String tier,
        int matCost,
        int stickCost,
        Item diaOut, String diaName,
        Item ironOut, String ironName,
        Item stoneOut, String stoneName,
        Item woodOut, String woodName
    ) {
        boolean allowDia = "any".equals(tier) || "diamond".equals(tier);
        boolean allowIron = "any".equals(tier) || "iron".equals(tier);
        boolean allowStone = "any".equals(tier) || "stone".equals(tier);
        boolean allowWood = "any".equals(tier) || "wood".equals(tier);

        if (allowDia && ZainInventoryManager.countItem(inv, Items.DIAMOND) >= matCost && ensureSticks(inv, stickCost)) {
            ZainInventoryManager.consumeItem(inv, Items.DIAMOND, matCost);
            ZainInventoryManager.consumeItem(inv, Items.STICK, stickCost);
            addCraftedOutput(new ItemStack(diaOut, 1));
            return "1x " + diaName;
        }
        if (allowIron && ZainInventoryManager.countItem(inv, Items.IRON_INGOT) >= matCost && ensureSticks(inv, stickCost)) {
            ZainInventoryManager.consumeItem(inv, Items.IRON_INGOT, matCost);
            ZainInventoryManager.consumeItem(inv, Items.STICK, stickCost);
            addCraftedOutput(new ItemStack(ironOut, 1));
            return "1x " + ironName;
        }
        if (allowStone && ZainInventoryManager.countItem(inv, Items.COBBLESTONE) >= matCost && ensureSticks(inv, stickCost)) {
            ZainInventoryManager.consumeItem(inv, Items.COBBLESTONE, matCost);
            ZainInventoryManager.consumeItem(inv, Items.STICK, stickCost);
            addCraftedOutput(new ItemStack(stoneOut, 1));
            return "1x " + stoneName;
        }
        if (allowWood && canAffordWoodTool(inv, matCost, stickCost)) {
            ensureSticks(inv, stickCost);
            if (ZainInventoryManager.countItem(inv, Items.STICK) >= stickCost && consumeAnyPlanks(inv, matCost)) {
                ZainInventoryManager.consumeItem(inv, Items.STICK, stickCost);
                addCraftedOutput(new ItemStack(woodOut, 1));
                return "1x " + woodName;
            }
        }
        return null;
    }

    private String upgradeToNetherite(SimpleContainer inv, Item diamondBase, Item netheriteOut, String label, EquipmentSlot armorSlot) {
        if (ZainInventoryManager.countItem(inv, Items.NETHERITE_INGOT) < 1
            || ZainInventoryManager.countItem(inv, Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE) < 1) {
            return null;
        }
        ItemStack baseCopy = ItemStack.EMPTY;
        int bagSlot = -1;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.is(diamondBase)) {
                bagSlot = i;
                baseCopy = st.copy();
                break;
            }
        }
        boolean fromHand = false;
        boolean fromArmorSlot = false;
        if (bagSlot < 0 && armorSlot != null && zain.getItemBySlot(armorSlot).is(diamondBase)) {
            baseCopy = zain.getItemBySlot(armorSlot).copy();
            fromArmorSlot = true;
        } else if (bagSlot < 0 && zain.getMainHandItem().is(diamondBase)) {
            baseCopy = zain.getMainHandItem().copy();
            fromHand = true;
        }
        if (baseCopy.isEmpty()) return null;

        if (bagSlot >= 0) {
            inv.setItem(bagSlot, ItemStack.EMPTY);
            inv.setChanged();
        } else if (fromArmorSlot && armorSlot != null) {
            zain.setItemSlot(armorSlot, ItemStack.EMPTY);
        } else if (fromHand) {
            zain.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }
        ZainInventoryManager.consumeItem(inv, Items.NETHERITE_INGOT, 1);
        ZainInventoryManager.consumeItem(inv, Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE, 1);

        ItemStack upgraded = new ItemStack(netheriteOut, 1);
        if (baseCopy.hasTag()) {
            upgraded.setTag(baseCopy.getTag().copy());
        }
        addCraftedOutput(upgraded);
        return label;
    }

    private boolean hasFuel(SimpleContainer inv) {
        return ZainInventoryManager.countItem(inv, Items.COAL) > 0
            || ZainInventoryManager.countItem(inv, Items.CHARCOAL) > 0;
    }

    private boolean canAffordWoodTool(SimpleContainer inv, int plankCost, int stickCost) {
        int haveSticks = ZainInventoryManager.countItem(inv, Items.STICK);
        int extraSticksNeeded = Math.max(0, stickCost - haveSticks);
        int stickSets = (extraSticksNeeded + 3) / 4;
        int totalPlankCost = plankCost + stickSets * 2;
        return canConsumeAnyPlanks(inv, totalPlankCost);
    }

    /** Auto-converts planks (or logs -> planks) into sticks so crafting never falsely fails. */
    private boolean ensureSticks(SimpleContainer inv, int needed) {
        while (ZainInventoryManager.countItem(inv, Items.STICK) < needed) {
            if (!consumeAnyPlanks(inv, 2)) {
                return false;
            }
            addImmediateOutput(new ItemStack(Items.STICK, 4));
        }
        return true;
    }

    private String craftLogToPlanks(SimpleContainer inv) {
        String[] names = {
            "4x Oak Planks", "4x Spruce Planks", "4x Birch Planks", "4x Jungle Planks",
            "4x Acacia Planks", "4x Dark Oak Planks", "4x Mangrove Planks", "4x Cherry Planks",
            "4x Crimson Planks", "4x Warped Planks"
        };
        for (int i = 0; i < PLANK_LOG_PAIRS.length; i++) {
            if (ZainInventoryManager.consumeItem(inv, PLANK_LOG_PAIRS[i][1], 1)) {
                addImmediateOutput(new ItemStack(PLANK_LOG_PAIRS[i][0], 4));
                return names[i];
            }
        }
        return null;
    }

    private void addImmediateOutput(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;
        if (!zain.tryAddToBackpack(stack)) {
            zain.spawnAtLocation(stack);
        }
    }

    private void addCraftedOutput(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;
        if (stagingAtTable) {
            stagedOutputs.add(stack.copy());
            return;
        }
        addImmediateOutput(stack);
    }

    private int countTotalPlanks(SimpleContainer inv) {
        int total = 0;
        for (Item[] p : PLANK_LOG_PAIRS) {
            total += ZainInventoryManager.countItem(inv, p[0]);
        }
        return total;
    }

    private int countTotalLogs(SimpleContainer inv) {
        int total = 0;
        for (Item[] p : PLANK_LOG_PAIRS) {
            total += ZainInventoryManager.countItem(inv, p[1]);
        }
        return total;
    }

    /** True if total planks across ALL wood types (including convertible logs) meets {@code amount}. */
    private boolean canConsumeAnyPlanks(SimpleContainer inv, int amount) {
        return countTotalPlanks(inv) + countTotalLogs(inv) * 4 >= amount;
    }

    /** Consumes planks from any wood type (prefers single-type first, then mixes & converts logs). */
    private boolean consumeAnyPlanks(SimpleContainer inv, int amount) {
        if (!canConsumeAnyPlanks(inv, amount)) return false;
        for (Item[] p : PLANK_LOG_PAIRS) {
            if (ZainInventoryManager.consumeItem(inv, p[0], amount)) return true;
        }
        int remaining = amount;
        // Convert just enough logs so we reach the needed plank total cleanly
        while (countTotalPlanks(inv) < remaining) {
            boolean converted = false;
            for (Item[] p : PLANK_LOG_PAIRS) {
                if (ZainInventoryManager.consumeItem(inv, p[1], 1)) {
                    addImmediateOutput(new ItemStack(p[0], 4));
                    converted = true;
                    break;
                }
            }
            if (!converted) break;
        }
        for (Item[] p : PLANK_LOG_PAIRS) {
            if (remaining <= 0) break;
            int have = ZainInventoryManager.countItem(inv, p[0]);
            if (have > 0) {
                int take = Math.min(remaining, have);
                if (ZainInventoryManager.consumeItem(inv, p[0], take)) {
                    remaining -= take;
                }
            }
        }
        return remaining == 0;
    }

    private boolean canConsumeAnyWool(SimpleContainer inv, int amount) {
        for (Item w : ALL_WOOLS) {
            if (ZainInventoryManager.countItem(inv, w) >= amount) return true;
        }
        return false;
    }

    private boolean consumeAnyWool(SimpleContainer inv, int amount) {
        for (Item w : ALL_WOOLS) {
            if (ZainInventoryManager.consumeItem(inv, w, amount)) return true;
        }
        return false;
    }
}
