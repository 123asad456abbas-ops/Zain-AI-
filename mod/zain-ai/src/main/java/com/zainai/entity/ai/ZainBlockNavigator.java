package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.entity.ZainEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BoatItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Real-world terrain navigation, bridging, vertical pillaring, and physics-based parkour helper.
 * Strictly consumes REAL blocks from Zain's backpack — NEVER generates free blocks or teleports.
 */
public final class ZainBlockNavigator {
    private static final List<Item> PREFERRED_BRIDGE_BLOCKS = List.of(
        Items.COBBLESTONE,
        Items.DIRT,
        Items.COBBLED_DEEPSLATE,
        Items.NETHERRACK,
        Items.ANDESITE,
        Items.DIORITE,
        Items.GRANITE,
        Items.OAK_PLANKS,
        Items.SPRUCE_PLANKS,
        Items.BIRCH_PLANKS,
        Items.STONE
    );

    private static final int MAX_TEMP_BLOCKS = 24;
    private final Deque<BlockPos> placedBridgeBlocks = new ArrayDeque<>();

    public static int findBuildableBlockSlot(SimpleContainer inv) {
        for (Item pref : PREFERRED_BRIDGE_BLOCKS) {
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack st = inv.getItem(i);
                if (st.is(pref) && st.getItem() instanceof BlockItem) {
                    return i;
                }
            }
        }
        // Fallback: any safe non-rare full-block item in backpack
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || ZainInventoryManager.isRareItem(st.getItem())) continue;
            if (st.getItem() instanceof BlockItem bi) {
                Block b = bi.getBlock();
                if (b != Blocks.TNT && b != Blocks.SAND && b != Blocks.GRAVEL && b != Blocks.CHEST
                    && b != Blocks.FURNACE && b != Blocks.CRAFTING_TABLE && b != Blocks.TORCH) {
                    BlockState def = b.defaultBlockState();
                    if (def.isSolid() && !def.hasBlockEntity()) {
                        return i;
                    }
                }
            }
        }
        return -1;
    }

    public static Direction horizontalDirToward(BlockPos from, BlockPos to) {
        int dx = to.getX() - from.getX();
        int dz = to.getZ() - from.getZ();
        if (Math.abs(dx) >= Math.abs(dz)) {
            return dx >= 0 ? Direction.EAST : Direction.WEST;
        }
        return dz >= 0 ? Direction.SOUTH : Direction.NORTH;
    }

    /**
     * Checks whether standing near {@code pos} faces a dangerous ledge (3+ block drop or lava/fire).
     */
    public static boolean isDangerousEdge(ServerLevel sl, BlockPos feetPos) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos side = feetPos.relative(d);
            BlockState below1 = sl.getBlockState(side.below());
            BlockState below2 = sl.getBlockState(side.below(2));
            BlockState below3 = sl.getBlockState(side.below(3));
            if (below1.is(Blocks.LAVA) || below1.is(Blocks.FIRE) || below2.is(Blocks.LAVA)) {
                return true;
            }
            if (below1.canBeReplaced() && below2.canBeReplaced() && below3.canBeReplaced()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Attempts a genuine Minecraft physics parkour jump across a 1- or 2-block gap toward {@code dest}.
     * Uses real velocity impulse and jump control — no teleportation.
     */
    public boolean tryParkourJump(ZainEntity zain, ServerLevel sl, BlockPos dest) {
        if (!zain.onGround() || zain.isInWater()) return false;
        BlockPos feet = zain.blockPosition();
        Direction dir = horizontalDirToward(feet, dest);

        // Require clear headroom above current and leap positions
        if (!sl.isEmptyBlock(feet.above(2))) return false;
        BlockPos gap1 = feet.relative(dir);
        if (!passable(sl, gap1) || !passable(sl, gap1.above())) return false;
        if (sl.getBlockState(gap1.below()).isSolidRender(sl, gap1.below())) return false; // No gap to leap

        for (int reach = 2; reach <= 3; reach++) {
            BlockPos land = feet.relative(dir, reach);
            BlockState ground = sl.getBlockState(land.below());
            if (ground.isSolidRender(sl, land.below())
                && !ground.is(Blocks.LAVA)
                && passable(sl, land) && passable(sl, land.above())) {
                // Verify intermediate blocks are passable air
                boolean clear = true;
                for (int i = 1; i < reach; i++) {
                    BlockPos mid = feet.relative(dir, i);
                    if (!passable(sl, mid) || !passable(sl, mid.above())) {
                        clear = false;
                        break;
                    }
                }
                if (!clear) continue;
                zain.getLookControl().setLookAt(land.getX() + 0.5, land.getY() + 0.5, land.getZ() + 0.5);
                zain.setSprinting(true);
                zain.getJumpControl().jump();
                double speed = reach >= 3 ? 0.34D : 0.25D;
                zain.setDeltaMovement(dir.getStepX() * speed, 0.43D, dir.getStepZ() * speed);
                zain.setCurrentTask("Parkour jumping gap!");
                return true;
            }
        }
        return false;
    }

    /**
     * Bridges a real gap or river toward {@code dest} by examining the terrain, verifying validity,
     * consuming 1 REAL block from Zain's backpack, and placing it in the world.
     */
    public boolean tryBridgeGap(ZainEntity zain, ServerLevel sl, BlockPos dest) {
        BlockPos feet = zain.blockPosition();
        Direction dir = horizontalDirToward(feet, dest);
        BlockPos ahead = feet.relative(dir);
        BlockPos support = ahead.below();

        if (!sl.isInWorldBounds(support) || !sl.hasChunkAt(support) || !sl.hasChunkAt(ahead)) return false;
        if (!passable(sl, ahead) || !passable(sl, ahead.above())) return false;

        BlockState supportState = sl.getBlockState(support);
        if (ZainProgressionHelper.isProtectedPlayerBlock(supportState)) return false;
        boolean needsBridge = supportState.isAir()
            || supportState.canBeReplaced()
            || supportState.is(Blocks.WATER)
            || supportState.is(Blocks.LAVA);
        if (!needsBridge) return false;

        // Check gap span against autonomous small-bridge safety limits
        if (zain.isAutonomousTaskActive() || zain.getOwnerPlayer() == null || zain.distanceTo(zain.getOwnerPlayer()) > 10.0f) {
            if (!ZainConfig.COMMON.autonomousSmallBridges.get()) return false;
            int maxSpan = ZainConfig.COMMON.maxAutonomousBridgeLength.get();
            int span = countGapSpan(sl, feet, dir, maxSpan + 2);
            if (span > maxSpan) return false;
        }

        // Avoid wasting blocks directly inside deep lava source if too risky
        if (supportState.is(Blocks.LAVA) && sl.getBlockState(feet).is(Blocks.LAVA)) return false;

        int slot = findBuildableBlockSlot(zain.getBackpack());
        if (slot < 0) return false;

        ItemStack stack = zain.getBackpack().getItem(slot);
        if (!(stack.getItem() instanceof BlockItem blockItem)) return false;
        BlockState placeState = blockItem.getBlock().defaultBlockState();

        // Real survival consumption
        stack.shrink(1);
        if (stack.isEmpty()) zain.getBackpack().setItem(slot, ItemStack.EMPTY);
        zain.getBackpack().setChanged();

        zain.getLookControl().setLookAt(support.getX() + 0.5, support.getY() + 0.5, support.getZ() + 0.5);
        sl.setBlockAndUpdate(support, placeState);
        SoundType snd = placeState.getSoundType(sl, support, zain);
        sl.playSound(null, support, snd.getPlaceSound(), SoundSource.BLOCKS, 0.7f, 1.0f);
        zain.swing(InteractionHand.MAIN_HAND);

        // Remember temporary bridge block
        placedBridgeBlocks.addLast(support.immutable());
        while (placedBridgeBlocks.size() > MAX_TEMP_BLOCKS) {
            placedBridgeBlocks.removeFirst();
        }

        // Step onto newly verified solid bridge block
        zain.getNavigation().moveTo(ahead.getX() + 0.5, ahead.getY(), ahead.getZ() + 0.5, 1.08D);
        zain.setCurrentTask("Bridging gap (" + blockItem.getBlock().getName().getString() + ")");
        return true;
    }

    /**
     * Vertical navigation: when Zain needs to reach higher terrain or a cliff ledge,
     * jumps and places 1 REAL block underneath his feet from his backpack.
     */
    public boolean tryPillarOrStepUp(ZainEntity zain, ServerLevel sl, BlockPos dest) {
        if (dest.getY() <= zain.blockPosition().getY() + 1) return false;
        BlockPos feet = zain.blockPosition();
        if (!sl.isEmptyBlock(feet.above(2)) || !sl.isEmptyBlock(feet.above(3))) return false;
        if (!zain.onGround()) return false;

        int slot = findBuildableBlockSlot(zain.getBackpack());
        if (slot < 0) return false;

        ItemStack stack = zain.getBackpack().getItem(slot);
        if (!(stack.getItem() instanceof BlockItem blockItem)) return false;
        BlockState placeState = blockItem.getBlock().defaultBlockState();

        // Real survival consumption
        stack.shrink(1);
        if (stack.isEmpty()) zain.getBackpack().setItem(slot, ItemStack.EMPTY);
        zain.getBackpack().setChanged();

        zain.getJumpControl().jump();
        Vec3 cur = zain.getDeltaMovement();
        zain.setDeltaMovement(cur.x * 0.25, 0.42, cur.z * 0.25);
        zain.setPos(zain.getX(), feet.getY() + 1.02, zain.getZ());
        sl.setBlockAndUpdate(feet, placeState);
        SoundType snd = placeState.getSoundType(sl, feet, zain);
        sl.playSound(null, feet, snd.getPlaceSound(), SoundSource.BLOCKS, 0.7f, 1.0f);
        zain.swing(InteractionHand.MAIN_HAND);

        placedBridgeBlocks.addLast(feet.immutable());
        while (placedBridgeBlocks.size() > MAX_TEMP_BLOCKS) {
            placedBridgeBlocks.removeFirst();
        }
        zain.setCurrentTask("Building up safely");
        return true;
    }

    /**
     * Counts consecutive gap/water/lava support tiles ahead along {@code dir}, up to {@code maxCheck}.
     */
    public static int countGapSpan(ServerLevel sl, BlockPos feetPos, Direction dir, int maxCheck) {
        int span = 0;
        for (int i = 1; i <= maxCheck; i++) {
            BlockPos below = feetPos.relative(dir, i).below();
            if (!sl.isInWorldBounds(below)) break;
            BlockState st = sl.getBlockState(below);
            if (st.isAir() || st.canBeReplaced() || st.is(Blocks.WATER) || st.is(Blocks.LAVA)) {
                span++;
            } else {
                break;
            }
        }
        return span;
    }

    /**
     * Uses a REAL boat from Zain's backpack to cross wide water (> 8 blocks) when swimming would be slow.
     * Never spawns free boats.
     */
    public boolean tryPlaceBoatForCrossing(ZainEntity zain, ServerLevel sl, BlockPos dest) {
        if (zain.getVehicle() instanceof Boat || !zain.isInWater()) return false;
        BlockPos feet = zain.blockPosition();
        Direction dir = horizontalDirToward(feet, dest);
        int waterSpan = countWaterSpan(sl, feet, dir, 10);
        if (waterSpan < 8) return false;

        SimpleContainer inv = zain.getBackpack();
        int boatSlot = -1;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).getItem() instanceof BoatItem) {
                boatSlot = i;
                break;
            }
        }
        if (boatSlot < 0) return false;

        ItemStack stack = inv.getItem(boatSlot);
        Boat.Type boatType = resolveBoatType(stack.getItem());
        stack.shrink(1);
        if (stack.isEmpty()) inv.setItem(boatSlot, ItemStack.EMPTY);
        inv.setChanged();

        double boatY = Math.max(zain.getY(), feet.getY() + 0.1D);
        Boat boat = new Boat(sl, zain.getX(), boatY, zain.getZ());
        boat.setVariant(boatType);
        boat.setYRot(zain.getYRot());
        sl.addFreshEntity(boat);
        zain.startRiding(boat, true);
        zain.setCurrentTask("Crossing water by boat");
        return true;
    }

    private static Boat.Type resolveBoatType(Item item) {
        if (item == Items.SPRUCE_BOAT || item == Items.SPRUCE_CHEST_BOAT) return Boat.Type.SPRUCE;
        if (item == Items.BIRCH_BOAT || item == Items.BIRCH_CHEST_BOAT) return Boat.Type.BIRCH;
        if (item == Items.JUNGLE_BOAT || item == Items.JUNGLE_CHEST_BOAT) return Boat.Type.JUNGLE;
        if (item == Items.ACACIA_BOAT || item == Items.ACACIA_CHEST_BOAT) return Boat.Type.ACACIA;
        if (item == Items.DARK_OAK_BOAT || item == Items.DARK_OAK_CHEST_BOAT) return Boat.Type.DARK_OAK;
        if (item == Items.MANGROVE_BOAT || item == Items.MANGROVE_CHEST_BOAT) return Boat.Type.MANGROVE;
        if (item == Items.CHERRY_BOAT || item == Items.CHERRY_CHEST_BOAT) return Boat.Type.CHERRY;
        if (item == Items.BAMBOO_RAFT || item == Items.BAMBOO_CHEST_RAFT) return Boat.Type.BAMBOO;
        return Boat.Type.OAK;
    }

    private static int countWaterSpan(ServerLevel sl, BlockPos feetPos, Direction dir, int maxCheck) {
        int count = 0;
        for (int i = 1; i <= maxCheck; i++) {
            BlockPos p = feetPos.relative(dir, i);
            if (!sl.isInWorldBounds(p)) break;
            if (sl.getBlockState(p).is(Blocks.WATER) || sl.getBlockState(p.below()).is(Blocks.WATER)) {
                count++;
            } else {
                break;
            }
        }
        return count;
    }

    /**
     * Attempts a legitimate water-bucket clutch during a dangerous fall (> 4.5 blocks).
     * Never works in ultra-warm dimensions (like the Nether) and consumes a REAL water bucket
     * from Zain's backpack, returning the water source BlockPos so Zain can scoop it back up.
     */
    public static BlockPos tryWaterBucketClutch(ZainEntity zain, ServerLevel sl) {
        if (!ZainConfig.COMMON.enableFallClutching.get()) return null;
        if (zain.onGround() || zain.isInWater() || zain.isInLava() || zain.isFallFlying()) return null;
        if (zain.fallDistance < 4.5f || zain.getDeltaMovement().y > -0.25D) return null;
        if (MinecraftGameKnowledge.isWaterEvaporatingDimension(sl)) return null;

        BlockPos feet = zain.blockPosition();
        BlockPos groundBelow = findSolidGroundWithin(sl, feet, 4);
        if (groundBelow == null) return null;
        BlockPos placePos = groundBelow.above();
        BlockState existing = sl.getBlockState(placePos);
        if (existing.is(Blocks.WATER)) return null;
        if (!existing.isAir() && !existing.canBeReplaced()) return null;

        SimpleContainer inv = zain.getBackpack();
        if (!ZainInventoryManager.consumeItem(inv, Items.WATER_BUCKET, 1)) return null;
        ItemStack empty = new ItemStack(Items.BUCKET);
        if (!zain.tryAddToBackpack(empty)) {
            zain.spawnAtLocation(empty);
        }

        zain.getLookControl().setLookAt(placePos.getX() + 0.5D, placePos.getY(), placePos.getZ() + 0.5D);
        sl.setBlockAndUpdate(placePos, Blocks.WATER.defaultBlockState());
        sl.playSound(null, placePos, net.minecraft.sounds.SoundEvents.BUCKET_EMPTY, SoundSource.PLAYERS, 0.85f, 1.0f);
        zain.swing(InteractionHand.MAIN_HAND);
        zain.fallDistance = 0.0f;
        zain.setCurrentTask("Water bucket clutch!");
        return placePos.immutable();
    }

    /**
     * Scoops back up a water source placed during a clutch if Zain carries an empty bucket.
     */
    public static boolean tryPickupClutchWater(ZainEntity zain, ServerLevel sl, BlockPos waterPos) {
        if (waterPos == null || !sl.hasChunkAt(waterPos)) return false;
        if (!sl.getBlockState(waterPos).is(Blocks.WATER)) return false;
        if (zain.blockPosition().distSqr(waterPos) > 16.0D) return false;
        if (!ZainInventoryManager.consumeItem(zain.getBackpack(), Items.BUCKET, 1)) return false;
        ItemStack full = new ItemStack(Items.WATER_BUCKET);
        if (!zain.tryAddToBackpack(full)) {
            zain.spawnAtLocation(full);
        }
        sl.setBlockAndUpdate(waterPos, Blocks.AIR.defaultBlockState());
        sl.playSound(null, waterPos, net.minecraft.sounds.SoundEvents.BUCKET_FILL, SoundSource.PLAYERS, 0.8f, 1.0f);
        return true;
    }

    /**
     * Attempts a block clutch underneath Zain while falling (e.g., over lava or in the Nether
     * where water evaporates). Consumes a REAL block from Zain's backpack.
     */
    public static boolean tryBlockClutch(ZainEntity zain, ServerLevel sl) {
        if (!ZainConfig.COMMON.enableFallClutching.get()) return false;
        if (zain.onGround() || zain.isInWater() || zain.isFallFlying()) return false;
        if (zain.fallDistance < 4.5f || zain.getDeltaMovement().y > -0.25D) return false;

        BlockPos below = zain.blockPosition().below();
        if (!sl.isInWorldBounds(below) || !sl.hasChunkAt(below)) return false;
        BlockState existing = sl.getBlockState(below);
        // Only clutch onto air/replaceable/lava when falling fast
        if (!existing.isAir() && !existing.canBeReplaced() && !existing.is(Blocks.LAVA)) return false;
        if (ZainProgressionHelper.isProtectedPlayerBlock(existing)) return false;

        int slot = findBuildableBlockSlot(zain.getBackpack());
        if (slot < 0) return false;
        ItemStack stack = zain.getBackpack().getItem(slot);
        if (!(stack.getItem() instanceof BlockItem blockItem)) return false;
        BlockState placeState = blockItem.getBlock().defaultBlockState();
        stack.shrink(1);
        if (stack.isEmpty()) zain.getBackpack().setItem(slot, ItemStack.EMPTY);
        zain.getBackpack().setChanged();

        sl.setBlockAndUpdate(below, placeState);
        SoundType snd = placeState.getSoundType(sl, below, zain);
        sl.playSound(null, below, snd.getPlaceSound(), SoundSource.BLOCKS, 0.75f, 1.0f);
        zain.swing(InteractionHand.MAIN_HAND);
        // Reduce lethal fall impact slightly when actually catching ledge
        zain.fallDistance = Math.min(zain.fallDistance, 2.5f);
        zain.setCurrentTask("Block clutch!");
        return true;
    }

    private static BlockPos findSolidGroundWithin(ServerLevel sl, BlockPos start, int maxDepth) {
        for (int dy = 1; dy <= maxDepth; dy++) {
            BlockPos p = start.below(dy);
            if (!sl.isInWorldBounds(p) || !sl.hasChunkAt(p)) return null;
            BlockState st = sl.getBlockState(p);
            if (st.is(Blocks.WATER)) return null;
            if (!st.getCollisionShape(sl, p).isEmpty() || st.is(Blocks.LAVA)) {
                return p;
            }
        }
        return null;
    }

    /**
     * Counts total usable building blocks currently in Zain's backpack (excludes rare/protected/gravity blocks).
     */
    public static int countBuildableBlocks(SimpleContainer inv) {
        int total = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty() || ZainInventoryManager.isRareItem(st.getItem())) continue;
            if (st.getItem() instanceof BlockItem bi) {
                Block b = bi.getBlock();
                if (b != Blocks.TNT && b != Blocks.SAND && b != Blocks.GRAVEL && b != Blocks.CHEST
                    && b != Blocks.FURNACE && b != Blocks.CRAFTING_TABLE && b != Blocks.TORCH) {
                    BlockState def = b.defaultBlockState();
                    if (def.isSolid() && !def.hasBlockEntity()) {
                        total += st.getCount();
                    }
                }
            }
        }
        return total;
    }

    /**
     * Checks whether {@code feetPos} is safe solid ground with 2 blocks of clear headroom and no nearby hazards.
     */
    public static boolean isStandingOnSafeGround(ServerLevel sl, BlockPos feetPos) {
        if (!sl.isInWorldBounds(feetPos) || !sl.hasChunkAt(feetPos)) return false;
        BlockState below = sl.getBlockState(feetPos.below());
        BlockState body = sl.getBlockState(feetPos);
        BlockState head = sl.getBlockState(feetPos.above());
        if (below.getCollisionShape(sl, feetPos.below()).isEmpty()) return false;
        if (MinecraftGameKnowledge.isHazardBlock(below)
            || MinecraftGameKnowledge.isHazardBlock(body)
            || MinecraftGameKnowledge.isHazardBlock(head)) {
            return false;
        }
        if (body.is(Blocks.WATER) || body.is(Blocks.LAVA) || head.is(Blocks.LAVA)) return false;
        return passable(sl, feetPos) && passable(sl, feetPos.above());
    }

    /**
     * Places ONE real building block from Zain's backpack at {@code pos}, respecting protected structures.
     */
    public static boolean placeRealBlockAt(ZainEntity zain, ServerLevel sl, BlockPos pos) {
        if (pos == null || !sl.isInWorldBounds(pos) || !sl.hasChunkAt(pos)) return false;
        BlockState existing = sl.getBlockState(pos);
        if (!existing.isAir() && !existing.canBeReplaced() && !existing.is(Blocks.WATER) && !existing.is(Blocks.LAVA)) {
            return false;
        }
        com.zainai.data.ZainSavedData data = com.zainai.data.ZainSavedData.get(sl);
        String dimId = sl.dimension().location().toString();
        if (data.isProtectedFromBreaking(dimId, pos, data.getActiveBuildPlan())) return false;
        if (ZainProgressionHelper.isProtectedPlayerBlock(existing)) return false;

        int slot = findBuildableBlockSlot(zain.getBackpack());
        if (slot < 0) return false;
        ItemStack stack = zain.getBackpack().getItem(slot);
        if (!(stack.getItem() instanceof BlockItem blockItem)) return false;
        BlockState placeState = blockItem.getBlock().defaultBlockState();

        stack.shrink(1);
        if (stack.isEmpty()) zain.getBackpack().setItem(slot, ItemStack.EMPTY);
        zain.getBackpack().setChanged();

        zain.getLookControl().setLookAt(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D);
        sl.setBlockAndUpdate(pos, placeState);
        SoundType snd = placeState.getSoundType(sl, pos, zain);
        sl.playSound(null, pos, snd.getPlaceSound(), SoundSource.BLOCKS, 0.75f, 1.0f);
        zain.swing(InteractionHand.MAIN_HAND);
        return true;
    }

    /**
     * Legitimately mines ONE non-protected, non-bedrock block for staircase/escape digging,
     * collecting real Minecraft drops into Zain's backpack (spawning leftovers if full).
     */
    public static boolean tryMineSafeEscapeBlock(ZainEntity zain, ServerLevel sl, BlockPos pos) {
        if (pos == null || !sl.isInWorldBounds(pos) || !sl.hasChunkAt(pos)) return false;
        BlockState state = sl.getBlockState(pos);
        if (state.isAir() || state.getCollisionShape(sl, pos).isEmpty()) return false;
        if (state.getDestroySpeed(sl, pos) < 0.0f) return false; // bedrock / unbreakable
        if (state.hasBlockEntity()) return false; // never break chests/furnaces/spawners
        if (ZainProgressionHelper.isProtectedPlayerBlock(state)) return false;
        if (MinecraftGameKnowledge.isHazardBlock(state)) return false;

        com.zainai.data.ZainSavedData data = com.zainai.data.ZainSavedData.get(sl);
        String dimId = sl.dimension().location().toString();
        if (data.isProtectedFromBreaking(dimId, pos, data.getActiveBuildPlan())) return false;

        // Avoid breaking into lava/water right behind the block
        for (Direction d : Direction.values()) {
            BlockPos adj = pos.relative(d);
            if (!sl.hasChunkAt(adj)) continue;
            if (sl.getBlockState(adj).is(Blocks.LAVA)) return false;
        }

        // Equip appropriate real tool from backpack if available
        String path = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (path.contains("dirt") || path.contains("grass") || path.contains("sand") || path.contains("gravel")) {
            ZainInventoryManager.equipBestToolForMineTarget(zain, "dirt");
        } else if (path.contains("log") || path.contains("wood") || path.contains("plank")) {
            ZainInventoryManager.equipBestToolForMineTarget(zain, "wood");
        } else {
            ZainInventoryManager.equipBestToolForMineTarget(zain, "stone");
        }

        ItemStack tool = zain.getMainHandItem();
        zain.getLookControl().setLookAt(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D);
        zain.swing(InteractionHand.MAIN_HAND);

        // Compute authentic Minecraft loot drops
        List<ItemStack> drops = Block.getDrops(state, sl, pos, null, zain, tool);
        boolean destroyed = sl.destroyBlock(pos, false, zain);
        if (!destroyed) return false;
        for (ItemStack drop : drops) {
            if (!drop.isEmpty() && !zain.tryAddToBackpack(drop.copy())) {
                zain.spawnAtLocation(drop.copy());
            }
        }
        if (!tool.isEmpty() && tool.isDamageableItem()) {
            tool.hurtAndBreak(1, zain, e -> e.broadcastBreakEvent(InteractionHand.MAIN_HAND));
        }
        return true;
    }

    private static boolean passable(ServerLevel sl, BlockPos pos) {
        BlockState st = sl.getBlockState(pos);
        return st.isAir() || st.getCollisionShape(sl, pos).isEmpty();
    }
}
