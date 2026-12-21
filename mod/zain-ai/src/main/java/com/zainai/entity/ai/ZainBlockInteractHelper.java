package com.zainai.entity.ai;

import com.zainai.entity.ZainEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;

/**
 * Shared helper enabling Zain to genuinely open, close, and interact with ALL
 * openable blocks and storage containers in Minecraft 1.20.1:
 *  - Wooden doors, fence gates, and trapdoors (real state toggle + sound + game event)
 *  - Chests, double chests, trapped chests, barrels, shulker boxes, hoppers, dispensers, droppers
 *  - Furnaces, blast furnaces, and smokers
 */
public final class ZainBlockInteractHelper {
    private ZainBlockInteractHelper() {}

    public static boolean isOpenablePassage(BlockState state) {
        if (state == null) return false;
        if (state.getBlock() instanceof DoorBlock && !state.is(Blocks.IRON_DOOR)) return true;
        if (state.getBlock() instanceof FenceGateBlock) return true;
        return state.getBlock() instanceof TrapDoorBlock && !state.is(Blocks.IRON_TRAPDOOR);
    }

    public static boolean isStorageContainer(BlockEntity be) {
        return be instanceof ChestBlockEntity
            || be instanceof BarrelBlockEntity
            || be instanceof ShulkerBoxBlockEntity
            || be instanceof HopperBlockEntity
            || be instanceof DispenserBlockEntity;
    }

    public static boolean isFurnace(BlockEntity be) {
        return be instanceof AbstractFurnaceBlockEntity;
    }

    /**
     * Resolves the real world Container (including double chests via ChestBlock.getContainer).
     */
    public static Container resolveContainer(ServerLevel sl, BlockPos pos) {
        BlockState state = sl.getBlockState(pos);
        BlockEntity be = sl.getBlockEntity(pos);
        if (be == null || !(be instanceof Container)) return null;
        if (state.getBlock() instanceof ChestBlock chestBlock) {
            return ChestBlock.getContainer(chestBlock, state, sl, pos, true);
        }
        return (Container) be;
    }

    /**
     * Plays real container lid animation and open/close audio so Zain visibly opens chests,
     * barrels, and shulker boxes like a real Minecraft player.
     */
    public static void setContainerVisualOpen(ServerLevel sl, BlockPos pos, boolean open) {
        BlockState state = sl.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock) {
            sl.blockEvent(pos, state.getBlock(), 1, open ? 1 : 0);
            sl.playSound(null, pos, open ? SoundEvents.CHEST_OPEN : SoundEvents.CHEST_CLOSE,
                SoundSource.BLOCKS, 0.55F, 0.9F + sl.random.nextFloat() * 0.1F);
            sl.gameEvent(null, open ? GameEvent.CONTAINER_OPEN : GameEvent.CONTAINER_CLOSE, pos);
        } else if (state.getBlock() instanceof BarrelBlock && state.hasProperty(BarrelBlock.OPEN)) {
            if (state.getValue(BarrelBlock.OPEN) != open) {
                sl.setBlock(pos, state.setValue(BarrelBlock.OPEN, open), 3);
            }
            sl.playSound(null, pos, open ? SoundEvents.BARREL_OPEN : SoundEvents.BARREL_CLOSE,
                SoundSource.BLOCKS, 0.55F, 0.9F + sl.random.nextFloat() * 0.1F);
            sl.gameEvent(null, open ? GameEvent.CONTAINER_OPEN : GameEvent.CONTAINER_CLOSE, pos);
        } else if (state.getBlock() instanceof ShulkerBoxBlock) {
            sl.blockEvent(pos, state.getBlock(), 1, open ? 1 : 0);
            sl.playSound(null, pos, open ? SoundEvents.SHULKER_BOX_OPEN : SoundEvents.SHULKER_BOX_CLOSE,
                SoundSource.BLOCKS, 0.55F, 0.9F + sl.random.nextFloat() * 0.1F);
            sl.gameEvent(null, open ? GameEvent.CONTAINER_OPEN : GameEvent.CONTAINER_CLOSE, pos);
        } else if (state.getBlock() instanceof AbstractFurnaceBlock && open) {
            sl.playSound(null, pos, SoundEvents.FURNACE_FIRE_CRACKLE, SoundSource.BLOCKS, 0.45F, 1.0F);
        }
    }

    /**
     * Opens or closes wooden doors, fence gates, and trapdoors using genuine Minecraft block state updates.
     */
    public static boolean setPassageOpen(ZainEntity zain, ServerLevel sl, BlockPos pos, boolean open) {
        BlockState state = sl.getBlockState(pos);
        if (state.getBlock() instanceof DoorBlock door && !state.is(Blocks.IRON_DOOR)) {
            if (door.isOpen(state) == open) return false;
            door.setOpen(zain, sl, state, pos, open);
            return true;
        }
        if (state.getBlock() instanceof FenceGateBlock && state.hasProperty(FenceGateBlock.OPEN)) {
            if (state.getValue(FenceGateBlock.OPEN) == open) return false;
            sl.setBlock(pos, state.setValue(FenceGateBlock.OPEN, open), 10);
            sl.playSound(null, pos, open ? SoundEvents.FENCE_GATE_OPEN : SoundEvents.FENCE_GATE_CLOSE,
                SoundSource.BLOCKS, 0.7F, 0.9F + sl.random.nextFloat() * 0.1F);
            sl.gameEvent(zain, open ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
            return true;
        }
        if (state.getBlock() instanceof TrapDoorBlock && !state.is(Blocks.IRON_TRAPDOOR)
            && state.hasProperty(TrapDoorBlock.OPEN)) {
            if (state.getValue(TrapDoorBlock.OPEN) == open) return false;
            sl.setBlock(pos, state.setValue(TrapDoorBlock.OPEN, open), 2);
            sl.playSound(null, pos, open ? SoundEvents.WOODEN_TRAPDOOR_OPEN : SoundEvents.WOODEN_TRAPDOOR_CLOSE,
                SoundSource.BLOCKS, 0.7F, 0.9F + sl.random.nextFloat() * 0.1F);
            sl.gameEvent(zain, open ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
            return true;
        }
        return false;
    }

    /**
     * Scans right around Zain and opens any blocking wooden fence gate, door, or trapdoor
     * along his walking path (so Zain smoothly enters/exits fenced farms, animal pens, and houses!).
     */
    public static boolean openNearbyBlockingPassage(ZainEntity zain, ServerLevel sl) {
        BlockPos center = zain.blockPosition();
        boolean openedAny = false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = 0; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    BlockState state = sl.getBlockState(pos);
                    if (isOpenablePassage(state)) {
                        if (setPassageOpen(zain, sl, pos, true)) {
                            openedAny = true;
                        }
                    }
                }
            }
        }
        return openedAny;
    }
}
