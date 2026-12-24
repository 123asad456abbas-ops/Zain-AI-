package com.zainai.area;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Persistent named Builder Wand area preset stored inside ZainSavedData.
 * Survives Minecraft/world/server restarts, player deaths, Zain respawns, and unloaded chunks.
 */
public final class SavedAreaPreset {
    private static final SimpleDateFormat DATE_FMT = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);

    private final String id;
    private String name;
    private String worldId;
    private String dimensionId;
    private BlockPos pos1;
    private BlockPos pos2;
    private BlockPos minPos;
    private BlockPos maxPos;
    private UUID ownerUuid;
    private String ownerName;
    private final long createdTimeMs;
    private long updatedTimeMs;
    private boolean protectedFlag;
    private boolean approvedForClear;
    public static final String[] CATEGORIES = {"General", "Base", "Road", "Farm", "Mine", "Castle"};
    public static final int[] COLOR_PALETTE = {0x38BDF8, 0x22C55E, 0xF59E0B, 0xA855F7, 0xEC4899, 0x14B8A6};
    public static final int MAX_HISTORY = 10;

    private String lastTaskSummary;
    private long lastTaskTimeMs;
    private String category = "General";
    private int colorHex = 0x38BDF8;
    private final List<String> taskHistory = new ArrayList<>();

    public SavedAreaPreset(
        String id,
        String name,
        String worldId,
        String dimensionId,
        BlockPos pos1,
        BlockPos pos2,
        UUID ownerUuid,
        String ownerName,
        long createdTimeMs,
        long updatedTimeMs,
        boolean protectedFlag
    ) {
        this.id = (id == null || id.isBlank()) ? UUID.randomUUID().toString() : id;
        this.name = cleanName(name);
        this.worldId = (worldId == null || worldId.isBlank()) ? "world" : worldId;
        this.dimensionId = (dimensionId == null || dimensionId.isBlank()) ? "minecraft:overworld" : dimensionId;
        this.pos1 = pos1.immutable();
        this.pos2 = pos2.immutable();
        recomputeBounds();
        this.ownerUuid = ownerUuid;
        this.ownerName = (ownerName == null || ownerName.isBlank()) ? "Owner" : ownerName;
        this.createdTimeMs = createdTimeMs <= 0L ? System.currentTimeMillis() : createdTimeMs;
        this.updatedTimeMs = updatedTimeMs <= 0L ? this.createdTimeMs : updatedTimeMs;
        this.protectedFlag = protectedFlag;
        this.approvedForClear = false;
        this.lastTaskSummary = "";
        this.lastTaskTimeMs = 0L;
    }

    public static String cleanName(String raw) {
        if (raw == null) return "Area";
        String s = raw.trim().replaceAll("\\s+", " ");
        if (s.length() > 40) s = s.substring(0, 40).trim();
        return s.isEmpty() ? "Area" : s;
    }

    public static String normalizeKey(String raw) {
        if (raw == null) return "";
        return raw.trim().toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9\\s_-]", "")
            .replaceAll("\\s+", " ");
    }

    private void recomputeBounds() {
        int minX = Math.min(pos1.getX(), pos2.getX());
        int minY = Math.min(pos1.getY(), pos2.getY());
        int minZ = Math.min(pos1.getZ(), pos2.getZ());
        int maxX = Math.max(pos1.getX(), pos2.getX());
        int maxY = Math.max(pos1.getY(), pos2.getY());
        int maxZ = Math.max(pos1.getZ(), pos2.getZ());
        this.minPos = new BlockPos(minX, minY, minZ);
        this.maxPos = new BlockPos(maxX, maxY, maxZ);
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) {
        this.name = cleanName(name);
        this.updatedTimeMs = System.currentTimeMillis();
    }

    public String getWorldId() { return worldId; }
    public String getDimensionId() { return dimensionId; }
    public BlockPos getPos1() { return pos1; }
    public BlockPos getPos2() { return pos2; }
    public BlockPos getMinPos() { return minPos; }
    public BlockPos getMaxPos() { return maxPos; }

    public int getWidth() { return maxPos.getX() - minPos.getX() + 1; }
    public int getHeight() { return maxPos.getY() - minPos.getY() + 1; }
    public int getLength() { return maxPos.getZ() - minPos.getZ() + 1; }
    public long getVolume() { return (long) getWidth() * (long) getHeight() * (long) getLength(); }

    public UUID getOwnerUuid() { return ownerUuid; }
    public String getOwnerName() { return ownerName; }
    public long getCreatedTimeMs() { return createdTimeMs; }
    public long getUpdatedTimeMs() { return updatedTimeMs; }

    public boolean isProtected() { return protectedFlag; }
    public void setProtected(boolean protectedFlag) {
        this.protectedFlag = protectedFlag;
        this.updatedTimeMs = System.currentTimeMillis();
    }

    public boolean isApprovedForClear() { return approvedForClear; }
    public void setApprovedForClear(boolean approvedForClear) {
        this.approvedForClear = approvedForClear;
        this.updatedTimeMs = System.currentTimeMillis();
    }

    public String getCategory() { return (category == null || category.isBlank()) ? "General" : category; }
    public void setCategory(String category) {
        this.category = (category == null || category.isBlank()) ? "General" : category.trim();
        this.updatedTimeMs = System.currentTimeMillis();
    }
    public void cycleCategory() {
        int idx = 0;
        for (int i = 0; i < CATEGORIES.length; i++) {
            if (CATEGORIES[i].equalsIgnoreCase(getCategory())) { idx = i; break; }
        }
        setCategory(CATEGORIES[(idx + 1) % CATEGORIES.length]);
    }

    public int getColorHex() { return colorHex == 0 ? 0x38BDF8 : (colorHex & 0xFFFFFF); }
    public void setColorHex(int colorHex) {
        this.colorHex = colorHex & 0xFFFFFF;
        this.updatedTimeMs = System.currentTimeMillis();
    }
    public void cycleColor() {
        int cur = getColorHex();
        int idx = 0;
        for (int i = 0; i < COLOR_PALETTE.length; i++) {
            if (COLOR_PALETTE[i] == cur) { idx = i; break; }
        }
        setColorHex(COLOR_PALETTE[(idx + 1) % COLOR_PALETTE.length]);
    }

    public List<String> getTaskHistory() { return Collections.unmodifiableList(taskHistory); }

    public String getLastTaskSummary() { return lastTaskSummary == null ? "" : lastTaskSummary; }
    public long getLastTaskTimeMs() { return lastTaskTimeMs; }
    public void recordTask(String taskSummary) {
        String clean = taskSummary == null ? "" : taskSummary.trim();
        this.lastTaskSummary = clean;
        this.lastTaskTimeMs = System.currentTimeMillis();
        this.updatedTimeMs = this.lastTaskTimeMs;
        if (!clean.isEmpty()) {
            this.taskHistory.add(0, clean);
            while (this.taskHistory.size() > MAX_HISTORY) {
                this.taskHistory.remove(this.taskHistory.size() - 1);
            }
        }
    }

    public void updateFromSelection(AreaSelection sel, String worldId) {
        if (sel == null || !sel.isComplete()) return;
        this.dimensionId = sel.getDimensionId();
        if (worldId != null && !worldId.isBlank()) this.worldId = worldId;
        this.pos1 = sel.getPos1().immutable();
        this.pos2 = sel.getPos2().immutable();
        recomputeBounds();
        this.approvedForClear = false; // Require fresh approval if bounds changed
        this.updatedTimeMs = System.currentTimeMillis();
    }

    public AreaSelection toSelection() {
        return new AreaSelection(dimensionId, pos1, pos2);
    }

    public boolean contains(String dimId, BlockPos pos) {
        if (pos == null || dimId == null || !dimensionId.equals(dimId)) return false;
        return pos.getX() >= minPos.getX() && pos.getX() <= maxPos.getX()
            && pos.getY() >= minPos.getY() && pos.getY() <= maxPos.getY()
            && pos.getZ() >= minPos.getZ() && pos.getZ() <= maxPos.getZ();
    }

    public boolean intersectsBox(String dimId, BlockPos otherMin, BlockPos otherMax) {
        if (dimId == null || otherMin == null || otherMax == null || !dimensionId.equals(dimId)) return false;
        int oMinX = Math.min(otherMin.getX(), otherMax.getX());
        int oMaxX = Math.max(otherMin.getX(), otherMax.getX());
        int oMinY = Math.min(otherMin.getY(), otherMax.getY());
        int oMaxY = Math.max(otherMin.getY(), otherMax.getY());
        int oMinZ = Math.min(otherMin.getZ(), otherMax.getZ());
        int oMaxZ = Math.max(otherMin.getZ(), otherMax.getZ());
        return minPos.getX() <= oMaxX && maxPos.getX() >= oMinX
            && minPos.getY() <= oMaxY && maxPos.getY() >= oMinY
            && minPos.getZ() <= oMaxZ && maxPos.getZ() >= oMinZ;
    }

    public boolean intersects(SavedAreaPreset other) {
        if (other == null) return false;
        return intersectsBox(other.dimensionId, other.minPos, other.maxPos);
    }

    public static String shortDim(String dimId) {
        if (dimId == null) return "OW";
        if (dimId.contains("nether")) return "Nether";
        if (dimId.contains("end")) return "End";
        if (dimId.contains("overworld")) return "OW";
        int c = dimId.indexOf(':');
        return c >= 0 && c + 1 < dimId.length() ? dimId.substring(c + 1) : dimId;
    }

    public static String formatDate(long ms) {
        if (ms <= 0L) return "Unknown";
        synchronized (DATE_FMT) {
            return DATE_FMT.format(new Date(ms));
        }
    }

    public String toCompactLine() {
        String prot = protectedFlag ? "§c[PROTECTED]" : "§a[OPEN]";
        String app = approvedForClear ? " §e[APPROVED]" : "";
        return String.format("§f%s %s%s §7[%s] %dx%dx%d (%d) | (%s)->(%s)",
            name, prot, app, shortDim(dimensionId),
            getWidth(), getHeight(), getLength(), getVolume(),
            pos1.toShortString(), pos2.toShortString());
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Id", id);
        tag.putString("Name", name);
        tag.putString("WorldId", worldId);
        tag.putString("Dim", dimensionId);
        tag.putLong("Pos1", pos1.asLong());
        tag.putLong("Pos2", pos2.asLong());
        tag.putLong("Min", minPos.asLong());
        tag.putLong("Max", maxPos.asLong());
        tag.putInt("W", getWidth());
        tag.putInt("H", getHeight());
        tag.putInt("L", getLength());
        if (ownerUuid != null) tag.putUUID("OwnerUuid", ownerUuid);
        tag.putString("OwnerName", ownerName);
        tag.putLong("CreatedMs", createdTimeMs);
        tag.putLong("UpdatedMs", updatedTimeMs);
        tag.putBoolean("Protected", protectedFlag);
        tag.putBoolean("ApprovedClear", approvedForClear);
        tag.putString("Category", getCategory());
        tag.putInt("ColorHex", getColorHex());
        if (lastTaskSummary != null && !lastTaskSummary.isBlank()) {
            tag.putString("LastTask", lastTaskSummary);
            tag.putLong("LastTaskMs", lastTaskTimeMs);
        }
        if (!taskHistory.isEmpty()) {
            ListTag hist = new ListTag();
            for (String h : taskHistory) {
                hist.add(StringTag.valueOf(h));
            }
            tag.put("TaskHistory", hist);
        }
        return tag;
    }

    public static SavedAreaPreset fromTag(CompoundTag tag) {
        if (tag == null || !tag.contains("Pos1") || !tag.contains("Pos2")) return null;
        String id = tag.contains("Id") ? tag.getString("Id") : UUID.randomUUID().toString();
        String name = tag.contains("Name") ? tag.getString("Name") : "Area";
        String worldId = tag.contains("WorldId") ? tag.getString("WorldId") : "world";
        String dim = tag.contains("Dim") ? tag.getString("Dim") : "minecraft:overworld";
        BlockPos p1 = BlockPos.of(tag.getLong("Pos1"));
        BlockPos p2 = BlockPos.of(tag.getLong("Pos2"));
        UUID ownerUuid = tag.hasUUID("OwnerUuid") ? tag.getUUID("OwnerUuid") : null;
        String ownerName = tag.contains("OwnerName") ? tag.getString("OwnerName") : "Owner";
        long created = tag.getLong("CreatedMs");
        long updated = tag.getLong("UpdatedMs");
        boolean prot = tag.getBoolean("Protected");
        SavedAreaPreset preset = new SavedAreaPreset(id, name, worldId, dim, p1, p2, ownerUuid, ownerName, created, updated, prot);
        preset.approvedForClear = tag.getBoolean("ApprovedClear");
        if (tag.contains("Category")) preset.category = tag.getString("Category");
        if (tag.contains("ColorHex")) preset.colorHex = tag.getInt("ColorHex");
        if (tag.contains("LastTask")) preset.lastTaskSummary = tag.getString("LastTask");
        if (tag.contains("LastTaskMs")) preset.lastTaskTimeMs = tag.getLong("LastTaskMs");
        if (tag.contains("TaskHistory", Tag.TAG_LIST)) {
            ListTag hist = tag.getList("TaskHistory", Tag.TAG_STRING);
            for (int i = 0; i < hist.size() && preset.taskHistory.size() < MAX_HISTORY; i++) {
                String entry = hist.getString(i);
                if (!entry.isBlank()) preset.taskHistory.add(entry);
            }
        }
        return preset;
    }
}
