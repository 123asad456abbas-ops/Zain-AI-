package com.zainai.area;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Persistent validated construction/terrain task created from a Builder Wand selection.
 * Stores exact operation list and cursor index so pause/resume and world restarts never lose progress.
 */
public final class AreaTask {
    public enum Status {
        PREVIEW,
        ACTIVE,
        PAUSED,
        COMPLETED,
        CANCELLED
    }

    private final String id;
    private final AreaTaskType taskType;
    private final String dimensionId;
    private final AreaSelection selection;
    private final int targetY;
    private final int depth;
    private final String targetBlockId;
    private final String filterBlockId;
    private final boolean requiresConfirmation;
    private boolean confirmed;
    private boolean protectedOverlapConfirmed;
    private final List<String> overlappingStructures = new ArrayList<>();
    private final List<AreaBlockOp> ops = new ArrayList<>();
    private final Map<String, Integer> requiredMaterials = new LinkedHashMap<>();
    private final int blocksToRemove;
    private final int blocksToPlace;

    private Status status = Status.PREVIEW;
    private int cursor = 0;
    private int blocksRemovedDone = 0;
    private int blocksPlacedDone = 0;
    private int blocksSkippedProtected = 0;
    private String missingSummary = "";
    private String presetName = "";
    private final long createdTimeMs;

    public AreaTask(
        String id,
        AreaTaskType taskType,
        String dimensionId,
        AreaSelection selection,
        int targetY,
        int depth,
        String targetBlockId,
        String filterBlockId,
        boolean requiresConfirmation,
        List<String> overlappingStructures,
        List<AreaBlockOp> ops,
        Map<String, Integer> requiredMaterials,
        int blocksToRemove,
        int blocksToPlace,
        long createdTimeMs
    ) {
        this.id = (id == null || id.isBlank()) ? UUID.randomUUID().toString() : id;
        this.taskType = taskType == null ? AreaTaskType.FLATTEN : taskType;
        this.dimensionId = (dimensionId == null || dimensionId.isBlank()) ? "minecraft:overworld" : dimensionId;
        this.selection = selection.copy();
        this.targetY = targetY;
        this.depth = depth;
        this.targetBlockId = targetBlockId == null ? "" : targetBlockId;
        this.filterBlockId = filterBlockId == null ? "" : filterBlockId;
        this.requiresConfirmation = requiresConfirmation;
        if (overlappingStructures != null) this.overlappingStructures.addAll(overlappingStructures);
        if (ops != null) this.ops.addAll(ops);
        if (requiredMaterials != null) this.requiredMaterials.putAll(requiredMaterials);
        this.blocksToRemove = Math.max(0, blocksToRemove);
        this.blocksToPlace = Math.max(0, blocksToPlace);
        this.createdTimeMs = createdTimeMs;
    }

    public String getId() { return id; }
    public AreaTaskType getTaskType() { return taskType; }
    public String getDimensionId() { return dimensionId; }
    public AreaSelection getSelection() { return selection; }
    public int getTargetY() { return targetY; }
    public int getDepth() { return depth; }
    public String getTargetBlockId() { return targetBlockId; }
    public String getFilterBlockId() { return filterBlockId; }
    public boolean isRequiresConfirmation() { return requiresConfirmation; }
    public boolean isConfirmed() { return confirmed; }
    public void setConfirmed(boolean confirmed) { this.confirmed = confirmed; }
    public boolean isProtectedOverlapConfirmed() { return protectedOverlapConfirmed; }
    public void setProtectedOverlapConfirmed(boolean v) { this.protectedOverlapConfirmed = v; }
    public boolean hasProtectedOverlap() { return !overlappingStructures.isEmpty(); }
    public List<String> getOverlappingStructures() { return Collections.unmodifiableList(overlappingStructures); }
    public List<AreaBlockOp> getOps() { return Collections.unmodifiableList(ops); }
    public Map<String, Integer> getRequiredMaterials() { return Collections.unmodifiableMap(requiredMaterials); }
    public int getBlocksToRemove() { return blocksToRemove; }
    public int getBlocksToPlace() { return blocksToPlace; }
    public int getTotalOps() { return ops.size(); }

    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status == null ? Status.PAUSED : status; }

    public int getCursor() { return cursor; }
    public boolean isComplete() { return cursor >= ops.size() || status == Status.COMPLETED; }

    public AreaBlockOp peekNextOp() {
        return cursor >= 0 && cursor < ops.size() ? ops.get(cursor) : null;
    }

    public void advanceCursor() {
        if (cursor < ops.size()) cursor++;
    }

    public int getBlocksRemovedDone() { return blocksRemovedDone; }
    public void incrementRemovedDone() { blocksRemovedDone++; }

    public int getBlocksPlacedDone() { return blocksPlacedDone; }
    public void incrementPlacedDone() { blocksPlacedDone++; }

    public int getBlocksSkippedProtected() { return blocksSkippedProtected; }
    public void incrementSkippedProtected() { blocksSkippedProtected++; }

    public String getMissingSummary() { return missingSummary; }
    public void setMissingSummary(String missingSummary) {
        this.missingSummary = missingSummary == null ? "" : missingSummary;
    }

    public long getCreatedTimeMs() { return createdTimeMs; }

    public String getPresetName() { return presetName == null ? "" : presetName; }
    public void setPresetName(String presetName) {
        this.presetName = presetName == null ? "" : presetName.trim();
    }

    public boolean isDestructiveTask() {
        return taskType.isDestructiveByDefault() || blocksToRemove > 0;
    }

    public String getShortTaskTitle() {
        String base = switch (taskType) {
            case LEVEL_Y -> "Level to Y=" + targetY;
            case DIG_DEPTH -> "Dig " + depth + " deep";
            case FILL_BLOCK -> "Fill w/ " + shortBlock(targetBlockId);
            case REPLACE_BLOCK -> "Replace " + shortBlock(filterBlockId) + "->" + shortBlock(targetBlockId);
            case REMOVE_BLOCK -> "Remove " + shortBlock(filterBlockId);
            case BUILD_FLOOR -> "Floor w/ " + shortBlock(targetBlockId);
            case BUILD_WALL -> "Wall w/ " + shortBlock(targetBlockId);
            case BUILD_PATH -> "Path w/ " + shortBlock(targetBlockId);
            case BUILD_FOUNDATION -> "Foundation w/ " + shortBlock(targetBlockId);
            case BUILD_HOLLOW -> "Hollow w/ " + shortBlock(targetBlockId);
            case BUILD_CYLINDER -> "Cylinder w/ " + shortBlock(targetBlockId);
            case BUILD_ROOF -> "Roof w/ " + shortBlock(targetBlockId);
            case UNDO_RESTORE -> "Undo Restore";
            case PASTE_CLIPBOARD -> "Paste Clipboard";
            default -> taskType.getDisplayName();
        };
        return (presetName != null && !presetName.isBlank()) ? (presetName + ": " + base) : base;
    }

    public static String shortBlock(String id) {
        if (id == null || id.isBlank()) return "block";
        int colon = id.indexOf(':');
        return colon >= 0 && colon + 1 < id.length() ? id.substring(colon + 1) : id;
    }

    public String formatPreviewReport() {
        StringBuilder sb = new StringBuilder();
        sb.append("§6[Area Preview] §f").append(getShortTaskTitle()).append("\n");
        sb.append("§7Coords: §f").append(selection.getPos1().toShortString())
          .append(" -> ").append(selection.getPos2().toShortString())
          .append(" §7(Min ").append(selection.getMinPos().toShortString())
          .append(", Max ").append(selection.getMaxPos().toShortString()).append(")\n");
        sb.append("§7Size: §f").append(selection.getWidth()).append("x")
          .append(selection.getHeight()).append("x").append(selection.getLength())
          .append(" (").append(selection.getVolume()).append(" vol) | ")
          .append("§cRemove: ").append(blocksToRemove)
          .append(" §7| §aPlace: ").append(blocksToPlace)
          .append(" §7| §eOps: ").append(ops.size());
        if (!requiredMaterials.isEmpty()) {
            sb.append("\n§7Materials: §f");
            int i = 0;
            for (Map.Entry<String, Integer> e : requiredMaterials.entrySet()) {
                if (i++ > 0) sb.append(", ");
                sb.append(e.getValue()).append("x ").append(shortBlock(e.getKey()));
            }
        }
        if (hasProtectedOverlap()) {
            sb.append("\n§cWARNING: Overlaps protected structure(s): ")
              .append(String.join(", ", overlappingStructures))
              .append(". Protected blocks will be skipped unless explicitly allowed!");
        }
        sb.append("\n§eType §fconfirm §e(or /zain area confirm) to start, §fcancel §eto abort.");
        return sb.toString();
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Id", id);
        tag.putString("Type", taskType.name());
        tag.putString("Dim", dimensionId);
        tag.put("Selection", selection.toTag());
        tag.putInt("TargetY", targetY);
        tag.putInt("Depth", depth);
        tag.putString("TargetBlock", targetBlockId);
        tag.putString("FilterBlock", filterBlockId);
        tag.putBoolean("ReqConfirm", requiresConfirmation);
        tag.putBoolean("Confirmed", confirmed);
        tag.putBoolean("ProtConfirm", protectedOverlapConfirmed);
        tag.putString("Status", status.name());
        tag.putInt("Cursor", cursor);
        tag.putInt("ToRemove", blocksToRemove);
        tag.putInt("ToPlace", blocksToPlace);
        tag.putInt("RemovedDone", blocksRemovedDone);
        tag.putInt("PlacedDone", blocksPlacedDone);
        tag.putInt("SkippedProt", blocksSkippedProtected);
        tag.putString("Missing", missingSummary);
        if (presetName != null && !presetName.isBlank()) {
            tag.putString("PresetName", presetName);
        }
        tag.putLong("CreatedMs", createdTimeMs);

        ListTag ovList = new ListTag();
        for (String s : overlappingStructures) {
            CompoundTag st = new CompoundTag();
            st.putString("N", s);
            ovList.add(st);
        }
        tag.put("Overlaps", ovList);

        CompoundTag matTag = new CompoundTag();
        for (Map.Entry<String, Integer> e : requiredMaterials.entrySet()) {
            matTag.putInt(e.getKey(), e.getValue());
        }
        tag.put("Materials", matTag);

        ListTag opList = new ListTag();
        for (AreaBlockOp op : ops) {
            opList.add(op.toTag());
        }
        tag.put("Ops", opList);
        return tag;
    }

    public static AreaTask fromTag(CompoundTag tag) {
        if (tag == null || !tag.contains("Selection", Tag.TAG_COMPOUND)) return null;
        AreaSelection sel = AreaSelection.fromTag(tag.getCompound("Selection"));
        if (sel == null || !sel.isComplete()) return null;

        List<String> overlaps = new ArrayList<>();
        if (tag.contains("Overlaps", Tag.TAG_LIST)) {
            ListTag ov = tag.getList("Overlaps", Tag.TAG_COMPOUND);
            for (int i = 0; i < ov.size(); i++) {
                String n = ov.getCompound(i).getString("N");
                if (!n.isBlank()) overlaps.add(n);
            }
        }

        Map<String, Integer> mats = new LinkedHashMap<>();
        if (tag.contains("Materials", Tag.TAG_COMPOUND)) {
            CompoundTag mt = tag.getCompound("Materials");
            for (String k : mt.getAllKeys()) {
                mats.put(k, Math.max(0, mt.getInt(k)));
            }
        }

        List<AreaBlockOp> ops = new ArrayList<>();
        if (tag.contains("Ops", Tag.TAG_LIST)) {
            ListTag ol = tag.getList("Ops", Tag.TAG_COMPOUND);
            for (int i = 0; i < ol.size(); i++) {
                ops.add(AreaBlockOp.fromTag(ol.getCompound(i)));
            }
        }

        AreaTask task = new AreaTask(
            tag.getString("Id"),
            AreaTaskType.fromName(tag.getString("Type")),
            tag.getString("Dim"),
            sel,
            tag.getInt("TargetY"),
            tag.getInt("Depth"),
            tag.getString("TargetBlock"),
            tag.getString("FilterBlock"),
            tag.getBoolean("ReqConfirm"),
            overlaps,
            ops,
            mats,
            tag.getInt("ToRemove"),
            tag.getInt("ToPlace"),
            tag.getLong("CreatedMs")
        );
        task.confirmed = tag.getBoolean("Confirmed");
        task.protectedOverlapConfirmed = tag.getBoolean("ProtConfirm");
        try {
            task.status = Status.valueOf(tag.getString("Status"));
        } catch (IllegalArgumentException ignored) {
            task.status = Status.PAUSED;
        }
        task.cursor = Math.max(0, Math.min(ops.size(), tag.getInt("Cursor")));
        task.blocksRemovedDone = Math.max(0, tag.getInt("RemovedDone"));
        task.blocksPlacedDone = Math.max(0, tag.getInt("PlacedDone"));
        task.blocksSkippedProtected = Math.max(0, tag.getInt("SkippedProt"));
        task.missingSummary = tag.getString("Missing");
        if (tag.contains("PresetName")) task.presetName = tag.getString("PresetName");
        return task;
    }
}
