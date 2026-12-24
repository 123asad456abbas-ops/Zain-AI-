package com.zainai.area;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

/**
 * Single physical block operation executed by Zain inside a validated AreaSelection.
 */
public final class AreaBlockOp {
    public enum Action {
        REMOVE,
        PLACE
    }

    private final int x;
    private final int y;
    private final int z;
    private final Action action;
    private final String blockId;

    public AreaBlockOp(int x, int y, int z, Action action, String blockId) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.action = action == null ? Action.REMOVE : action;
        this.blockId = (blockId == null || blockId.isBlank()) ? "minecraft:air" : blockId;
    }

    public AreaBlockOp(BlockPos pos, Action action, String blockId) {
        this(pos.getX(), pos.getY(), pos.getZ(), action, blockId);
    }

    public int getX() { return x; }
    public int getY() { return y; }
    public int getZ() { return z; }
    public BlockPos toBlockPos() { return new BlockPos(x, y, z); }
    public Action getAction() { return action; }
    public String getBlockId() { return blockId; }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("X", x);
        tag.putInt("Y", y);
        tag.putInt("Z", z);
        tag.putString("A", action.name());
        tag.putString("B", blockId);
        return tag;
    }

    public static AreaBlockOp fromTag(CompoundTag tag) {
        int x = tag.getInt("X");
        int y = tag.getInt("Y");
        int z = tag.getInt("Z");
        Action a;
        try {
            a = Action.valueOf(tag.getString("A"));
        } catch (IllegalArgumentException ignored) {
            a = Action.REMOVE;
        }
        String b = tag.contains("B") ? tag.getString("B") : "minecraft:air";
        return new AreaBlockOp(x, y, z, a, b);
    }
}
