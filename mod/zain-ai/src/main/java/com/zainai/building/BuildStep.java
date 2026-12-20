package com.zainai.building;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

/**
 * Single block placement/clearing instruction inside a BuildPlan.
 */
public final class BuildStep {
    private final int dx;
    private final int dy;
    private final int dz;
    private final String blockId;
    private final String note;
    private final boolean requiresClearing;
    private final String layer;

    public BuildStep(int dx, int dy, int dz, String blockId, String note, boolean requiresClearing, String layer) {
        this.dx = dx;
        this.dy = dy;
        this.dz = dz;
        this.blockId = blockId == null ? "minecraft:oak_planks" : blockId.trim().toLowerCase();
        this.note = note == null ? "" : note;
        this.requiresClearing = requiresClearing;
        this.layer = layer == null ? "structure" : layer;
    }

    public int getDx() { return dx; }
    public int getDy() { return dy; }
    public int getDz() { return dz; }
    public String getBlockId() { return blockId; }
    public String getNote() { return note; }
    public boolean isRequiresClearing() { return requiresClearing; }
    public String getLayer() { return layer; }

    public BuildStep withBlockId(String newBlockId) {
        return new BuildStep(dx, dy, dz, newBlockId, note, requiresClearing, layer);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("dx", dx);
        tag.putInt("dy", dy);
        tag.putInt("dz", dz);
        tag.putString("block", blockId);
        tag.putString("note", note);
        tag.putBoolean("clear", requiresClearing);
        tag.putString("layer", layer);
        return tag;
    }

    public static BuildStep fromTag(CompoundTag tag) {
        return new BuildStep(
            tag.getInt("dx"),
            tag.getInt("dy"),
            tag.getInt("dz"),
            tag.getString("block"),
            tag.getString("note"),
            tag.getBoolean("clear"),
            tag.getString("layer")
        );
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(dx);
        buf.writeVarInt(dy);
        buf.writeVarInt(dz);
        buf.writeUtf(blockId, 128);
        buf.writeUtf(note, 128);
        buf.writeBoolean(requiresClearing);
        buf.writeUtf(layer, 32);
    }

    public static BuildStep decode(FriendlyByteBuf buf) {
        return new BuildStep(
            buf.readVarInt(),
            buf.readVarInt(),
            buf.readVarInt(),
            buf.readUtf(128),
            buf.readUtf(128),
            buf.readBoolean(),
            buf.readUtf(32)
        );
    }
}
