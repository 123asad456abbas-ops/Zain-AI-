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

        if (!sl.isInWorldBounds(support)) return false;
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
        stack.shrink(1);
        if (stack.isEmpty()) inv.setItem(boatSlot, ItemStack.EMPTY);
        inv.setChanged();

        Boat boat = new Boat(sl, zain.getX(), Math.ceil(zain.getY()), zain.getZ());
        boat.setVariant(Boat.Type.OAK);
        boat.setYRot(zain.getYRot());
        sl.addFreshEntity(boat);
        zain.startRiding(boat, true);
        zain.setCurrentTask("Crossing water by boat");
        return true;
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

    private static boolean passable(ServerLevel sl, BlockPos pos) {
        BlockState st = sl.getBlockState(pos);
        return st.isAir() || st.getCollisionShape(sl, pos).isEmpty();
    }
}
