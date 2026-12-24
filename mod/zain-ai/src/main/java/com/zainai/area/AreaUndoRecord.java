package com.zainai.area;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Snapshot of prior block states captured during a Builder Wand AreaTask so mutations
 * can be cleanly undone/rolled back in reverse order.
 */
public final class AreaUndoRecord {
    public static final int MAX_ENTRIES_PER_RECORD = 4096;

    public record BlockSnapshot(int x, int y, int z, String blockId) {
        public BlockPos toBlockPos() { return new BlockPos(x, y, z); }

        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putInt("X", x);
            t.putInt("Y", y);
            t.putInt("Z", z);
            t.putString("B", blockId == null ? "minecraft:air" : blockId);
            return t;
        }

        public static BlockSnapshot fromTag(CompoundTag t) {
            return new BlockSnapshot(
                t.getInt("X"),
                t.getInt("Y"),
                t.getInt("Z"),
                t.contains("B") ? t.getString("B") : "minecraft:air"
            );
        }
    }

    private final String id;
    private final String label;
    private final String dimensionId;
    private final long timestampMs;
    private final List<BlockSnapshot> snapshots = new ArrayList<>();

    public AreaUndoRecord(String label, String dimensionId) {
        this(UUID.randomUUID().toString(), label, dimensionId, System.currentTimeMillis());
    }

    public AreaUndoRecord(String id, String label, String dimensionId, long timestampMs) {
        this.id = (id == null || id.isBlank()) ? UUID.randomUUID().toString() : id;
        this.label = (label == null || label.isBlank()) ? "Area Edit" : label.trim();
        this.dimensionId = (dimensionId == null || dimensionId.isBlank()) ? "minecraft:overworld" : dimensionId;
        this.timestampMs = timestampMs <= 0L ? System.currentTimeMillis() : timestampMs;
    }

    public String getId() { return id; }
    public String getLabel() { return label; }
    public String getDimensionId() { return dimensionId; }
    public long getTimestampMs() { return timestampMs; }
    public List<BlockSnapshot> getSnapshots() { return Collections.unmodifiableList(snapshots); }
    public int size() { return snapshots.size(); }
    public boolean isEmpty() { return snapshots.isEmpty(); }

    public void record(BlockPos pos, String priorBlockId) {
        if (pos == null || snapshots.size() >= MAX_ENTRIES_PER_RECORD) return;
        String idSafe = (priorBlockId == null || priorBlockId.isBlank()) ? "minecraft:air" : priorBlockId;
        snapshots.add(new BlockSnapshot(pos.getX(), pos.getY(), pos.getZ(), idSafe));
    }

    /**
     * Converts this snapshot record into a reverse-ordered AreaTask that restores prior blocks.
     */
    public AreaTask toRestoreTask() {
        if (snapshots.isEmpty()) return null;
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        List<AreaBlockOp> ops = new ArrayList<>(snapshots.size());
        int removeCount = 0;
        int placeCount = 0;
        for (int i = snapshots.size() - 1; i >= 0; i--) {
            BlockSnapshot s = snapshots.get(i);
            if (s.x < minX) minX = s.x;
            if (s.y < minY) minY = s.y;
            if (s.z < minZ) minZ = s.z;
            if (s.x > maxX) maxX = s.x;
            if (s.y > maxY) maxY = s.y;
            if (s.z > maxZ) maxZ = s.z;
            if ("minecraft:air".equals(s.blockId)) {
                ops.add(new AreaBlockOp(s.x, s.y, s.z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                removeCount++;
            } else {
                ops.add(new AreaBlockOp(s.x, s.y, s.z, AreaBlockOp.Action.PLACE, s.blockId));
                placeCount++;
            }
        }
        AreaSelection bounds = new AreaSelection(
            dimensionId,
            new BlockPos(minX, minY, minZ),
            new BlockPos(maxX, maxY, maxZ)
        );
        AreaTask task = new AreaTask(
            UUID.randomUUID().toString(),
            AreaTaskType.UNDO_RESTORE,
            dimensionId,
            bounds,
            minY,
            0,
            "minecraft:air",
            "",
            false,
            List.of(),
            ops,
            Collections.emptyMap(),
            removeCount,
            placeCount,
            System.currentTimeMillis()
        );
        task.setConfirmed(true);
        task.setProtectedOverlapConfirmed(true); // Undo must restore blocks cleanly
        task.setStatus(AreaTask.Status.ACTIVE);
        task.setPresetName("Undo: " + label);
        return task;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Id", id);
        tag.putString("Label", label);
        tag.putString("Dim", dimensionId);
        tag.putLong("Ts", timestampMs);
        ListTag list = new ListTag();
        for (BlockSnapshot s : snapshots) {
            list.add(s.toTag());
        }
        tag.put("Snaps", list);
        return tag;
    }

    public static AreaUndoRecord fromTag(CompoundTag tag) {
        if (tag == null) return null;
        AreaUndoRecord rec = new AreaUndoRecord(
            tag.getString("Id"),
            tag.getString("Label"),
            tag.getString("Dim"),
            tag.getLong("Ts")
        );
        if (tag.contains("Snaps", Tag.TAG_LIST)) {
            ListTag list = tag.getList("Snaps", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size() && rec.snapshots.size() < MAX_ENTRIES_PER_RECORD; i++) {
                rec.snapshots.add(BlockSnapshot.fromTag(list.getCompound(i)));
            }
        }
        return rec.isEmpty() ? null : rec;
    }
}
