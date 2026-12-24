package com.zainai.area;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Persistent Builder Wand schematic clipboard for copy, paste, rotate (90 deg Y), and mirror (X/Z).
 */
public final class AreaClipboard {
    public static final int MAX_BLOCKS = 4096;

    public record Entry(int dx, int dy, int dz, String blockId) {}

    private final int width;
    private final int height;
    private final int length;
    private final String sourceLabel;
    private final List<Entry> entries = new ArrayList<>();

    public AreaClipboard(int width, int height, int length, String sourceLabel, List<Entry> entries) {
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        this.length = Math.max(1, length);
        this.sourceLabel = (sourceLabel == null || sourceLabel.isBlank()) ? "Copied Area" : sourceLabel.trim();
        if (entries != null) {
            int limit = Math.min(entries.size(), MAX_BLOCKS);
            for (int i = 0; i < limit; i++) {
                this.entries.add(entries.get(i));
            }
        }
    }

    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public int getLength() { return length; }
    public String getSourceLabel() { return sourceLabel; }
    public List<Entry> getEntries() { return Collections.unmodifiableList(entries); }
    public int getBlockCount() { return entries.size(); }
    public boolean isEmpty() { return entries.isEmpty(); }

    /** Rotates 90 degrees clockwise around Y axis (x, z) -> (length - 1 - z, x). */
    public AreaClipboard rotateY90() {
        List<Entry> rot = new ArrayList<>(entries.size());
        for (Entry e : entries) {
            int nx = (length - 1) - e.dz;
            int nz = e.dx;
            rot.add(new Entry(nx, e.dy, nz, e.blockId));
        }
        return new AreaClipboard(length, height, width, sourceLabel + " (rot90)", rot);
    }

    public AreaClipboard mirrorX() {
        List<Entry> mir = new ArrayList<>(entries.size());
        for (Entry e : entries) {
            mir.add(new Entry((width - 1) - e.dx, e.dy, e.dz, e.blockId));
        }
        return new AreaClipboard(width, height, length, sourceLabel + " (mirrorX)", mir);
    }

    public AreaClipboard mirrorZ() {
        List<Entry> mir = new ArrayList<>(entries.size());
        for (Entry e : entries) {
            mir.add(new Entry(e.dx, e.dy, (length - 1) - e.dz, e.blockId));
        }
        return new AreaClipboard(width, height, length, sourceLabel + " (mirrorZ)", mir);
    }

    public String toCompactSummary() {
        return String.format("%s (%dx%dx%d, %d blocks)", sourceLabel, width, height, length, entries.size());
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("W", width);
        tag.putInt("H", height);
        tag.putInt("L", length);
        tag.putString("Label", sourceLabel);
        ListTag list = new ListTag();
        for (Entry e : entries) {
            CompoundTag t = new CompoundTag();
            t.putInt("X", e.dx);
            t.putInt("Y", e.dy);
            t.putInt("Z", e.dz);
            t.putString("B", e.blockId);
            list.add(t);
        }
        tag.put("Blocks", list);
        return tag;
    }

    public static AreaClipboard fromTag(CompoundTag tag) {
        if (tag == null || !tag.contains("Blocks", Tag.TAG_LIST)) return null;
        int w = tag.getInt("W");
        int h = tag.getInt("H");
        int l = tag.getInt("L");
        String label = tag.getString("Label");
        ListTag list = tag.getList("Blocks", Tag.TAG_COMPOUND);
        List<Entry> entries = new ArrayList<>(list.size());
        for (int i = 0; i < list.size() && i < MAX_BLOCKS; i++) {
            CompoundTag t = list.getCompound(i);
            entries.add(new Entry(t.getInt("X"), t.getInt("Y"), t.getInt("Z"), t.getString("B")));
        }
        return entries.isEmpty() ? null : new AreaClipboard(w, h, l, label, entries);
    }
}
