package com.zainai.area;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

/**
 * Exact two-corner 3D region selection for the Zain Builder Wand.
 * Supports arbitrary corner order, heights, and dimensions.
 */
public final class AreaSelection {
    private String dimensionId;
    private BlockPos pos1;
    private BlockPos pos2;

    public AreaSelection(String dimensionId, BlockPos pos1, BlockPos pos2) {
        this.dimensionId = (dimensionId == null || dimensionId.isBlank()) ? "minecraft:overworld" : dimensionId;
        this.pos1 = pos1 == null ? null : pos1.immutable();
        this.pos2 = pos2 == null ? null : pos2.immutable();
    }

    public String getDimensionId() { return dimensionId; }
    public BlockPos getPos1() { return pos1; }
    public BlockPos getPos2() { return pos2; }

    public void setPos1(String dimId, BlockPos pos) {
        if (dimId != null && !dimId.isBlank()) {
            if (!dimId.equals(this.dimensionId)) {
                this.pos2 = null;
            }
            this.dimensionId = dimId;
        }
        this.pos1 = pos == null ? null : pos.immutable();
    }

    public void setPos2(String dimId, BlockPos pos) {
        if (dimId != null && !dimId.isBlank()) {
            if (!dimId.equals(this.dimensionId)) {
                this.pos1 = null;
            }
            this.dimensionId = dimId;
        }
        this.pos2 = pos == null ? null : pos.immutable();
    }

    public boolean hasAnyPos() {
        return pos1 != null || pos2 != null;
    }

    public boolean isComplete() {
        return pos1 != null && pos2 != null;
    }

    public int getMinX() { return Math.min(pos1.getX(), pos2.getX()); }
    public int getMinY() { return Math.min(pos1.getY(), pos2.getY()); }
    public int getMinZ() { return Math.min(pos1.getZ(), pos2.getZ()); }

    public int getMaxX() { return Math.max(pos1.getX(), pos2.getX()); }
    public int getMaxY() { return Math.max(pos1.getY(), pos2.getY()); }
    public int getMaxZ() { return Math.max(pos1.getZ(), pos2.getZ()); }

    public BlockPos getMinPos() {
        return new BlockPos(getMinX(), getMinY(), getMinZ());
    }

    public BlockPos getMaxPos() {
        return new BlockPos(getMaxX(), getMaxY(), getMaxZ());
    }

    public int getWidth() { return isComplete() ? (getMaxX() - getMinX() + 1) : 0; }
    public int getHeight() { return isComplete() ? (getMaxY() - getMinY() + 1) : 0; }
    public int getLength() { return isComplete() ? (getMaxZ() - getMinZ() + 1) : 0; }

    public long getVolume() {
        if (!isComplete()) return 0L;
        return (long) getWidth() * (long) getHeight() * (long) getLength();
    }

    public boolean contains(String dim, BlockPos pos) {
        if (!isComplete() || pos == null || !dimensionId.equals(dim)) return false;
        return pos.getX() >= getMinX() && pos.getX() <= getMaxX()
            && pos.getY() >= getMinY() && pos.getY() <= getMaxY()
            && pos.getZ() >= getMinZ() && pos.getZ() <= getMaxZ();
    }

    public boolean intersectsBox(String dim, BlockPos otherMin, BlockPos otherMax) {
        if (!isComplete() || otherMin == null || otherMax == null || !dimensionId.equals(dim)) return false;
        int oMinX = Math.min(otherMin.getX(), otherMax.getX());
        int oMaxX = Math.max(otherMin.getX(), otherMax.getX());
        int oMinY = Math.min(otherMin.getY(), otherMax.getY());
        int oMaxY = Math.max(otherMin.getY(), otherMax.getY());
        int oMinZ = Math.min(otherMin.getZ(), otherMax.getZ());
        int oMaxZ = Math.max(otherMin.getZ(), otherMax.getZ());
        return getMinX() <= oMaxX && getMaxX() >= oMinX
            && getMinY() <= oMaxY && getMaxY() >= oMinY
            && getMinZ() <= oMaxZ && getMaxZ() >= oMinZ;
    }

    public AreaSelection copy() {
        return new AreaSelection(dimensionId, pos1, pos2);
    }

    /**
     * Expands the bounding box outward in the given direction ("up","down","north","south","east","west","all").
     * Normalizes pos1=min and pos2=max so directions remain consistent.
     */
    public boolean expand(String direction, int amount) {
        if (!isComplete() || amount <= 0) return false;
        int minX = getMinX(), minY = getMinY(), minZ = getMinZ();
        int maxX = getMaxX(), maxY = getMaxY(), maxZ = getMaxZ();
        String d = direction == null ? "all" : direction.trim().toLowerCase(java.util.Locale.ROOT);
        switch (d) {
            case "up", "u", "top" -> maxY += amount;
            case "down", "d", "bottom" -> minY -= amount;
            case "north", "n" -> minZ -= amount;
            case "south", "s" -> maxZ += amount;
            case "west", "w" -> minX -= amount;
            case "east", "e" -> maxX += amount;
            case "horiz", "horizontal", "sides" -> {
                minX -= amount; maxX += amount;
                minZ -= amount; maxZ += amount;
            }
            case "vert", "vertical" -> {
                minY -= amount; maxY += amount;
            }
            case "all", "every" -> {
                minX -= amount; maxX += amount;
                minY -= amount; maxY += amount;
                minZ -= amount; maxZ += amount;
            }
            default -> { return false; }
        }
        this.pos1 = new BlockPos(minX, minY, minZ);
        this.pos2 = new BlockPos(maxX, maxY, maxZ);
        return true;
    }

    /**
     * Shrinks the bounding box inward in the given direction without inverting min/max.
     */
    public boolean shrink(String direction, int amount) {
        if (!isComplete() || amount <= 0) return false;
        int minX = getMinX(), minY = getMinY(), minZ = getMinZ();
        int maxX = getMaxX(), maxY = getMaxY(), maxZ = getMaxZ();
        String d = direction == null ? "all" : direction.trim().toLowerCase(java.util.Locale.ROOT);
        switch (d) {
            case "up", "u", "top" -> maxY = Math.max(minY, maxY - amount);
            case "down", "d", "bottom" -> minY = Math.min(maxY, minY + amount);
            case "north", "n" -> minZ = Math.min(maxZ, minZ + amount);
            case "south", "s" -> maxZ = Math.max(minZ, maxZ - amount);
            case "west", "w" -> minX = Math.min(maxX, minX + amount);
            case "east", "e" -> maxX = Math.max(minX, maxX - amount);
            case "all", "every" -> {
                int newMinX = Math.min((minX + maxX) / 2, minX + amount);
                int newMaxX = Math.max(newMinX, maxX - amount);
                int newMinY = Math.min((minY + maxY) / 2, minY + amount);
                int newMaxY = Math.max(newMinY, maxY - amount);
                int newMinZ = Math.min((minZ + maxZ) / 2, minZ + amount);
                int newMaxZ = Math.max(newMinZ, maxZ - amount);
                minX = newMinX; maxX = newMaxX;
                minY = newMinY; maxY = newMaxY;
                minZ = newMinZ; maxZ = newMaxZ;
            }
            default -> { return false; }
        }
        this.pos1 = new BlockPos(minX, minY, minZ);
        this.pos2 = new BlockPos(maxX, maxY, maxZ);
        return true;
    }

    /**
     * Shifts both corners by amount along a cardinal direction.
     */
    public boolean shift(String direction, int amount) {
        if (!isComplete() || amount == 0) return false;
        int dx = 0, dy = 0, dz = 0;
        String d = direction == null ? "" : direction.trim().toLowerCase(java.util.Locale.ROOT);
        switch (d) {
            case "up", "u" -> dy = amount;
            case "down", "d" -> dy = -amount;
            case "north", "n" -> dz = -amount;
            case "south", "s" -> dz = amount;
            case "west", "w" -> dx = -amount;
            case "east", "e" -> dx = amount;
            default -> { return false; }
        }
        this.pos1 = pos1.offset(dx, dy, dz).immutable();
        this.pos2 = pos2.offset(dx, dy, dz).immutable();
        return true;
    }

    public String toCompactSummary() {
        if (!hasAnyPos()) return "No selection";
        if (!isComplete()) {
            String p1 = pos1 != null ? pos1.toShortString() : "unset";
            String p2 = pos2 != null ? pos2.toShortString() : "unset";
            return "Pos1: " + p1 + " | Pos2: " + p2;
        }
        return String.format("(%s) -> (%s) | %dx%dx%d (%d blocks)",
            pos1.toShortString(), pos2.toShortString(),
            getWidth(), getHeight(), getLength(), getVolume());
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Dim", dimensionId);
        if (pos1 != null) tag.putLong("Pos1", pos1.asLong());
        if (pos2 != null) tag.putLong("Pos2", pos2.asLong());
        return tag;
    }

    public static AreaSelection fromTag(CompoundTag tag) {
        if (tag == null) return null;
        String dim = tag.contains("Dim") ? tag.getString("Dim") : "minecraft:overworld";
        BlockPos p1 = tag.contains("Pos1") ? BlockPos.of(tag.getLong("Pos1")) : null;
        BlockPos p2 = tag.contains("Pos2") ? BlockPos.of(tag.getLong("Pos2")) : null;
        if (p1 == null && p2 == null) return null;
        return new AreaSelection(dim, p1, p2);
    }
}
