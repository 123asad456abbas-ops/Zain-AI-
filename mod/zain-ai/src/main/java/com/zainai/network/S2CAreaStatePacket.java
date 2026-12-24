package com.zainai.network;

import com.zainai.area.AreaSelection;
import com.zainai.area.AreaTask;
import com.zainai.area.AreaTaskController;
import com.zainai.area.SavedAreaPreset;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/**
 * Dedicated-server-safe packet syncing the player's Builder Wand selection box,
 * active/preview AreaTask status, saved area presets list, and temporary highlight outline.
 */
public final class S2CAreaStatePacket {
    private static final int MAX_SYNCED_PRESETS = 64;

    public record PresetSummary(
        String name,
        String dimensionId,
        BlockPos pos1,
        BlockPos pos2,
        BlockPos minPos,
        BlockPos maxPos,
        boolean protectedFlag,
        boolean approvedForClear,
        long updatedTimeMs,
        String lastTaskSummary,
        String category,
        int colorHex,
        String historySummary
    ) {
        public int width() { return maxPos.getX() - minPos.getX() + 1; }
        public int height() { return maxPos.getY() - minPos.getY() + 1; }
        public int length() { return maxPos.getZ() - minPos.getZ() + 1; }
        public long volume() { return (long) width() * (long) height() * (long) length(); }
    }

    public final String dimensionId;
    public final boolean hasPos1;
    public final BlockPos pos1;
    public final boolean hasPos2;
    public final BlockPos pos2;

    public final boolean hasTask;
    public final String taskName;
    public final String taskStatus;
    public final int doneOps;
    public final int totalOps;
    public final int toRemove;
    public final int toPlace;
    public final boolean requiresConfirm;
    public final boolean hasProtectedOverlap;
    public final String missingSummary;

    public final String activePresetName;
    public final boolean activePresetProtected;
    public final boolean hasHighlight;
    public final String highlightName;
    public final String highlightDim;
    public final BlockPos highlightMin;
    public final BlockPos highlightMax;
    public final boolean highlightProtected;
    public final int highlightColorHex;
    public final int highlightRemainingMs;
    public final int queueCount;
    public final int undoCount;
    public final boolean openPresetsScreen;
    public final List<PresetSummary> presets;

    public S2CAreaStatePacket(
        String dimensionId,
        boolean hasPos1, BlockPos pos1,
        boolean hasPos2, BlockPos pos2,
        boolean hasTask, String taskName, String taskStatus,
        int doneOps, int totalOps, int toRemove, int toPlace,
        boolean requiresConfirm, boolean hasProtectedOverlap, String missingSummary,
        String activePresetName, boolean activePresetProtected,
        boolean hasHighlight, String highlightName, String highlightDim,
        BlockPos highlightMin, BlockPos highlightMax, boolean highlightProtected, int highlightColorHex, int highlightRemainingMs,
        int queueCount, int undoCount,
        boolean openPresetsScreen, List<PresetSummary> presets
    ) {
        this.dimensionId = dimensionId == null ? "minecraft:overworld" : dimensionId;
        this.hasPos1 = hasPos1 && pos1 != null;
        this.pos1 = pos1 == null ? BlockPos.ZERO : pos1.immutable();
        this.hasPos2 = hasPos2 && pos2 != null;
        this.pos2 = pos2 == null ? BlockPos.ZERO : pos2.immutable();
        this.hasTask = hasTask;
        this.taskName = taskName == null ? "" : taskName;
        this.taskStatus = taskStatus == null ? "" : taskStatus;
        this.doneOps = Math.max(0, doneOps);
        this.totalOps = Math.max(0, totalOps);
        this.toRemove = Math.max(0, toRemove);
        this.toPlace = Math.max(0, toPlace);
        this.requiresConfirm = requiresConfirm;
        this.hasProtectedOverlap = hasProtectedOverlap;
        this.missingSummary = missingSummary == null ? "" : missingSummary;
        this.activePresetName = activePresetName == null ? "" : activePresetName;
        this.activePresetProtected = activePresetProtected;
        this.hasHighlight = hasHighlight && highlightMin != null && highlightMax != null;
        this.highlightName = highlightName == null ? "" : highlightName;
        this.highlightDim = highlightDim == null ? "minecraft:overworld" : highlightDim;
        this.highlightMin = highlightMin == null ? BlockPos.ZERO : highlightMin.immutable();
        this.highlightMax = highlightMax == null ? BlockPos.ZERO : highlightMax.immutable();
        this.highlightProtected = highlightProtected;
        this.highlightColorHex = highlightColorHex == 0 ? 0x38BDF8 : (highlightColorHex & 0xFFFFFF);
        this.highlightRemainingMs = Math.max(0, highlightRemainingMs);
        this.queueCount = Math.max(0, queueCount);
        this.undoCount = Math.max(0, undoCount);
        this.openPresetsScreen = openPresetsScreen;
        this.presets = presets == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(presets));
    }

    public static S2CAreaStatePacket fromServerState(
        AreaSelection sel,
        AreaTask task,
        String activePresetName,
        boolean activePresetProtected,
        AreaTaskController.HighlightState hl,
        List<SavedAreaPreset> savedPresets,
        int queueCount,
        int undoCount,
        boolean openPresetsScreen
    ) {
        String dim = sel != null ? sel.getDimensionId() : (task != null ? task.getDimensionId() : "minecraft:overworld");
        boolean hp1 = sel != null && sel.getPos1() != null;
        BlockPos p1 = hp1 ? sel.getPos1() : BlockPos.ZERO;
        boolean hp2 = sel != null && sel.getPos2() != null;
        BlockPos p2 = hp2 ? sel.getPos2() : BlockPos.ZERO;
        boolean ht = task != null && task.getStatus() != AreaTask.Status.COMPLETED
            && task.getStatus() != AreaTask.Status.CANCELLED;

        boolean hasHl = hl != null && hl.expiresAtMs() > System.currentTimeMillis();
        int hlRem = hasHl ? (int) Math.min(60_000L, Math.max(0L, hl.expiresAtMs() - System.currentTimeMillis())) : 0;

        List<PresetSummary> summaries = new ArrayList<>();
        if (savedPresets != null) {
            int count = Math.min(savedPresets.size(), MAX_SYNCED_PRESETS);
            for (int i = 0; i < count; i++) {
                SavedAreaPreset sp = savedPresets.get(i);
                List<String> hist = sp.getTaskHistory();
                int hLim = Math.min(3, hist.size());
                String histJoin = hLim == 0 ? "" : String.join(" | ", hist.subList(0, hLim));
                if (histJoin.length() > 140) histJoin = histJoin.substring(0, 140);
                summaries.add(new PresetSummary(
                    sp.getName(), sp.getDimensionId(),
                    sp.getPos1(), sp.getPos2(), sp.getMinPos(), sp.getMaxPos(),
                    sp.isProtected(), sp.isApprovedForClear(),
                    sp.getUpdatedTimeMs(), sp.getLastTaskSummary(),
                    sp.getCategory(), sp.getColorHex(), histJoin
                ));
            }
        }

        return new S2CAreaStatePacket(
            dim, hp1, p1, hp2, p2,
            ht,
            ht ? task.getShortTaskTitle() : "",
            ht ? task.getStatus().name() : "",
            ht ? task.getCursor() : 0,
            ht ? task.getTotalOps() : 0,
            ht ? task.getBlocksToRemove() : 0,
            ht ? task.getBlocksToPlace() : 0,
            ht && task.getStatus() == AreaTask.Status.PREVIEW,
            ht && task.hasProtectedOverlap(),
            ht ? task.getMissingSummary() : "",
            activePresetName, activePresetProtected,
            hasHl,
            hasHl ? hl.name() : "",
            hasHl ? hl.dimensionId() : "minecraft:overworld",
            hasHl ? hl.minPos() : BlockPos.ZERO,
            hasHl ? hl.maxPos() : BlockPos.ZERO,
            hasHl && hl.protectedFlag(),
            hasHl ? hl.colorHex() : 0x38BDF8,
            hlRem,
            queueCount,
            undoCount,
            openPresetsScreen,
            summaries
        );
    }

    public static void encode(S2CAreaStatePacket msg, FriendlyByteBuf buf) {
        buf.writeUtf(msg.dimensionId, 64);
        buf.writeBoolean(msg.hasPos1);
        buf.writeBlockPos(msg.pos1);
        buf.writeBoolean(msg.hasPos2);
        buf.writeBlockPos(msg.pos2);
        buf.writeBoolean(msg.hasTask);
        buf.writeUtf(msg.taskName, 96);
        buf.writeUtf(msg.taskStatus, 24);
        buf.writeInt(msg.doneOps);
        buf.writeInt(msg.totalOps);
        buf.writeInt(msg.toRemove);
        buf.writeInt(msg.toPlace);
        buf.writeBoolean(msg.requiresConfirm);
        buf.writeBoolean(msg.hasProtectedOverlap);
        buf.writeUtf(msg.missingSummary, 96);

        buf.writeUtf(msg.activePresetName, 48);
        buf.writeBoolean(msg.activePresetProtected);
        buf.writeBoolean(msg.hasHighlight);
        buf.writeUtf(msg.highlightName, 48);
        buf.writeUtf(msg.highlightDim, 64);
        buf.writeBlockPos(msg.highlightMin);
        buf.writeBlockPos(msg.highlightMax);
        buf.writeBoolean(msg.highlightProtected);
        buf.writeInt(msg.highlightColorHex);
        buf.writeInt(msg.highlightRemainingMs);
        buf.writeVarInt(msg.queueCount);
        buf.writeVarInt(msg.undoCount);
        buf.writeBoolean(msg.openPresetsScreen);

        int count = Math.min(msg.presets.size(), MAX_SYNCED_PRESETS);
        buf.writeVarInt(count);
        for (int i = 0; i < count; i++) {
            PresetSummary ps = msg.presets.get(i);
            buf.writeUtf(ps.name(), 48);
            buf.writeUtf(ps.dimensionId(), 64);
            buf.writeBlockPos(ps.pos1());
            buf.writeBlockPos(ps.pos2());
            buf.writeBlockPos(ps.minPos());
            buf.writeBlockPos(ps.maxPos());
            buf.writeBoolean(ps.protectedFlag());
            buf.writeBoolean(ps.approvedForClear());
            buf.writeLong(ps.updatedTimeMs());
            buf.writeUtf(ps.lastTaskSummary() == null ? "" : ps.lastTaskSummary(), 80);
            buf.writeUtf(ps.category() == null ? "General" : ps.category(), 24);
            buf.writeInt(ps.colorHex());
            buf.writeUtf(ps.historySummary() == null ? "" : ps.historySummary(), 160);
        }
    }

    public static S2CAreaStatePacket decode(FriendlyByteBuf buf) {
        String dim = buf.readUtf(64);
        boolean hp1 = buf.readBoolean();
        BlockPos p1 = buf.readBlockPos();
        boolean hp2 = buf.readBoolean();
        BlockPos p2 = buf.readBlockPos();
        boolean ht = buf.readBoolean();
        String tName = buf.readUtf(96);
        String tStatus = buf.readUtf(24);
        int done = buf.readInt();
        int total = buf.readInt();
        int toRm = buf.readInt();
        int toPl = buf.readInt();
        boolean reqConfirm = buf.readBoolean();
        boolean protOv = buf.readBoolean();
        String missing = buf.readUtf(96);

        String activePreset = buf.readUtf(48);
        boolean activeProt = buf.readBoolean();
        boolean hasHl = buf.readBoolean();
        String hlName = buf.readUtf(48);
        String hlDim = buf.readUtf(64);
        BlockPos hlMin = buf.readBlockPos();
        BlockPos hlMax = buf.readBlockPos();
        boolean hlProt = buf.readBoolean();
        int hlColor = buf.readInt();
        int hlRem = buf.readInt();
        int qCount = buf.readVarInt();
        int uCount = buf.readVarInt();
        boolean openGui = buf.readBoolean();

        int count = Math.max(0, Math.min(buf.readVarInt(), MAX_SYNCED_PRESETS));
        List<PresetSummary> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(new PresetSummary(
                buf.readUtf(48),
                buf.readUtf(64),
                buf.readBlockPos(),
                buf.readBlockPos(),
                buf.readBlockPos(),
                buf.readBlockPos(),
                buf.readBoolean(),
                buf.readBoolean(),
                buf.readLong(),
                buf.readUtf(80),
                buf.readUtf(24),
                buf.readInt(),
                buf.readUtf(160)
            ));
        }

        return new S2CAreaStatePacket(
            dim, hp1, p1, hp2, p2,
            ht, tName, tStatus, done, total, toRm, toPl, reqConfirm, protOv, missing,
            activePreset, activeProt,
            hasHl, hlName, hlDim, hlMin, hlMax, hlProt, hlColor, hlRem,
            qCount, uCount,
            openGui, list
        );
    }

    public static void handle(S2CAreaStatePacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
            () -> () -> com.zainai.client.ClientPacketHandler.handleAreaState(msg)));
        ctx.setPacketHandled(true);
    }
}
