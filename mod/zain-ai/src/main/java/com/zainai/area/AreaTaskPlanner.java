package com.zainai.area;

import com.zainai.building.BlueprintParser;
import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FlowerBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.TallGrassBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Validates AreaSelection limits, checks ProtectedStructure overlaps, scans actual world blocks
 * safely (skipping unloaded chunks), and generates ordered physical REMOVE/PLACE operation queues.
 */
public final class AreaTaskPlanner {
    public record PlanResult(boolean ok, AreaTask task, String error) {}

    private AreaTaskPlanner() {}

    public static PlanResult createTask(
        ServerLevel sl,
        ZainSavedData data,
        AreaSelection selection,
        AreaCommandParser.ParsedAreaCommand cmd
    ) {
        return createTask(sl, data, selection, cmd, "");
    }

    public static PlanResult createTask(
        ServerLevel sl,
        ZainSavedData data,
        AreaSelection selection,
        AreaCommandParser.ParsedAreaCommand cmd,
        String presetName
    ) {
        if (sl == null || data == null || selection == null || !selection.isComplete()) {
            return new PlanResult(false, null, "Select both Position 1 (left-click) and Position 2 (right-click) with the Builder Wand first.");
        }
        String levelDim = sl.dimension().location().toString();
        if (!levelDim.equals(selection.getDimensionId())) {
            return new PlanResult(false, null, "Your selection is in another dimension (" + selection.getDimensionId() + ").");
        }

        int maxSide = 32;
        int maxVol = 4096;
        int confirmThreshold = 12;
        try {
            maxSide = ZainConfig.COMMON.maxAreaSideLength.get();
            maxVol = ZainConfig.COMMON.maxAreaVolume.get();
            confirmThreshold = ZainConfig.COMMON.areaConfirmThreshold.get();
        } catch (IllegalStateException ignored) {}

        int w = selection.getWidth();
        int h = selection.getHeight();
        int l = selection.getLength();
        long vol = selection.getVolume();
        if (w > maxSide || h > maxSide || l > maxSide) {
            return new PlanResult(false, null,
                String.format("Selection %dx%dx%d exceeds max side limit of %d blocks. Select a smaller area (or adjust builder_safety config).", w, h, l, maxSide));
        }
        if (vol > maxVol) {
            return new PlanResult(false, null,
                String.format("Selection volume (%d blocks) exceeds max limit of %d blocks.", vol, maxVol));
        }

        AreaTaskType type = cmd.taskType() == null ? AreaTaskType.FLATTEN : cmd.taskType();
        String targetBlockId = (cmd.targetBlockId() == null || cmd.targetBlockId().isBlank())
            ? "minecraft:cobblestone" : cmd.targetBlockId();
        String filterBlockId = cmd.filterBlockId() == null ? "" : cmd.filterBlockId();

        // Validate target block for placement tasks
        Block targetBlock = Blocks.AIR;
        if (!"minecraft:air".equals(targetBlockId)) {
            targetBlock = BlueprintParser.resolveBlock(targetBlockId);
            if (isDisallowedPlacementBlock(targetBlock)) {
                return new PlanResult(false, null, "Refusing unsafe placement block: " + targetBlockId);
            }
            ResourceLocation key = BuiltInRegistries.BLOCK.getKey(targetBlock);
            if (key != null) targetBlockId = key.toString();
        }

        Block filterBlock = null;
        if (!filterBlockId.isBlank()) {
            filterBlock = BlueprintParser.resolveBlock(filterBlockId);
            ResourceLocation fkey = BuiltInRegistries.BLOCK.getKey(filterBlock);
            if (fkey != null) filterBlockId = fkey.toString();
        }

        int minX = selection.getMinX(), maxX = selection.getMaxX();
        int minY = selection.getMinY(), maxY = selection.getMaxY();
        int minZ = selection.getMinZ(), maxZ = selection.getMaxZ();

        int targetY = cmd.targetY() != null ? cmd.targetY() : minY;
        if (type == AreaTaskType.LEVEL_Y) {
            targetY = Math.max(sl.getMinBuildHeight(), Math.min(sl.getMaxBuildHeight() - 1, targetY));
        } else if (type == AreaTaskType.FLATTEN || type == AreaTaskType.PREPARE_GROUND) {
            targetY = cmd.targetY() != null ? Math.max(minY, Math.min(maxY, cmd.targetY())) : minY;
        }
        int depth = cmd.depth() != null ? Math.max(1, Math.min(32, cmd.depth())) : 3;

        List<AreaBlockOp> removeOps = new ArrayList<>();
        List<AreaBlockOp> placeOps = new ArrayList<>();
        Map<String, Integer> requiredMats = new LinkedHashMap<>();
        int unloadedSkipped = 0;

        switch (type) {
            case FLATTEN, LEVEL_Y, PREPARE_GROUND -> {
                String fillId = type == AreaTaskType.PREPARE_GROUND ? "minecraft:dirt" : targetBlockId;
                // Pass 1: Remove blocks above targetY inside selection (top-down)
                for (int y = maxY; y > targetY; y--) {
                    for (int x = minX; x <= maxX; x++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            BlockPos p = new BlockPos(x, y, z);
                            if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                            BlockState st = sl.getBlockState(p);
                            if (st.isAir() || isUnbreakable(st, sl, p)) continue;
                            if (type == AreaTaskType.PREPARE_GROUND || !st.isAir()) {
                                removeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                            }
                        }
                    }
                }
                // Pass 2: Fill air/water holes at targetY (and below within selection) bottom-up
                int fillFromY = Math.max(minY, targetY - (type == AreaTaskType.LEVEL_Y ? 0 : 0));
                if (minY <= targetY) {
                    for (int y = fillFromY; y <= targetY; y++) {
                        for (int x = minX; x <= maxX; x++) {
                            for (int z = minZ; z <= maxZ; z++) {
                                BlockPos p = new BlockPos(x, y, z);
                                if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                                BlockState st = sl.getBlockState(p);
                                if (st.isAir() || st.canBeReplaced() || isVegetation(st)) {
                                    placeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.PLACE, fillId));
                                    requiredMats.merge(fillId, 1, Integer::sum);
                                }
                            }
                        }
                    }
                }
            }
            case CLEAR_VEGETATION -> {
                for (int y = maxY; y >= minY; y--) {
                    for (int x = minX; x <= maxX; x++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            BlockPos p = new BlockPos(x, y, z);
                            if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                            BlockState st = sl.getBlockState(p);
                            if (isVegetation(st)) {
                                removeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                            }
                        }
                    }
                }
            }
            case FILL_HOLES -> {
                for (int y = minY; y <= maxY; y++) {
                    for (int x = minX; x <= maxX; x++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            BlockPos p = new BlockPos(x, y, z);
                            if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                            BlockState st = sl.getBlockState(p);
                            if (st.isAir() || st.canBeReplaced()) {
                                placeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.PLACE, targetBlockId));
                                requiredMats.merge(targetBlockId, 1, Integer::sum);
                            }
                        }
                    }
                }
            }
            case DIG_AREA, DIG_BETWEEN -> {
                for (int y = maxY; y >= minY; y--) {
                    for (int x = minX; x <= maxX; x++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            BlockPos p = new BlockPos(x, y, z);
                            if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                            BlockState st = sl.getBlockState(p);
                            if (!st.isAir() && !isUnbreakable(st, sl, p)) {
                                removeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                            }
                        }
                    }
                }
            }
            case DIG_DEPTH -> {
                int bottomY = Math.max(sl.getMinBuildHeight(), maxY - depth + 1);
                // Keep dig strictly clamped to selection's X/Z and safe world height
                for (int y = maxY; y >= bottomY; y--) {
                    for (int x = minX; x <= maxX; x++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            BlockPos p = new BlockPos(x, y, z);
                            if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                            BlockState st = sl.getBlockState(p);
                            if (!st.isAir() && !isUnbreakable(st, sl, p)) {
                                removeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                            }
                        }
                    }
                }
                targetY = bottomY;
            }
            case DIG_TUNNEL -> {
                // Carves a walkable horizontal tunnel along the longer horizontal axis (centered, min 2 high)
                boolean alongX = w >= l;
                int midX = (minX + maxX) / 2;
                int midZ = (minZ + maxZ) / 2;
                int tunMinX = alongX ? minX : Math.max(minX, midX - 1);
                int tunMaxX = alongX ? maxX : Math.min(maxX, midX + (w >= 3 ? 1 : 0));
                int tunMinZ = alongX ? Math.max(minZ, midZ - 1) : minZ;
                int tunMaxZ = alongX ? Math.min(maxZ, midZ + (l >= 3 ? 1 : 0)) : maxZ;
                int tunMaxY = Math.min(maxY, minY + 2);
                for (int y = tunMaxY; y >= minY; y--) {
                    for (int x = tunMinX; x <= tunMaxX; x++) {
                        for (int z = tunMinZ; z <= tunMaxZ; z++) {
                            BlockPos p = new BlockPos(x, y, z);
                            if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                            BlockState st = sl.getBlockState(p);
                            if (!st.isAir() && !isUnbreakable(st, sl, p)) {
                                removeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                            }
                        }
                    }
                }
            }
            case REMOVE_BLOCK -> {
                if (filterBlock == null || filterBlock == Blocks.AIR) {
                    return new PlanResult(false, null, "Specify a valid block name to remove (e.g., \"remove only dirt\").");
                }
                for (int y = maxY; y >= minY; y--) {
                    for (int x = minX; x <= maxX; x++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            BlockPos p = new BlockPos(x, y, z);
                            if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                            BlockState st = sl.getBlockState(p);
                            if (st.getBlock() == filterBlock && !isUnbreakable(st, sl, p)) {
                                removeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                            }
                        }
                    }
                }
            }
            case FILL_BLOCK -> {
                for (int y = minY; y <= maxY; y++) {
                    for (int x = minX; x <= maxX; x++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            BlockPos p = new BlockPos(x, y, z);
                            if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                            BlockState st = sl.getBlockState(p);
                            if (st.getBlock() == targetBlock) continue;
                            if (!st.isAir() && !st.canBeReplaced()) {
                                if (isUnbreakable(st, sl, p)) continue;
                                removeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                            }
                            placeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.PLACE, targetBlockId));
                            requiredMats.merge(targetBlockId, 1, Integer::sum);
                        }
                    }
                }
            }
            case REPLACE_BLOCK -> {
                if (filterBlock == null || filterBlock == Blocks.AIR) {
                    return new PlanResult(false, null, "Specify both source and target blocks (e.g., \"replace dirt with cobblestone\").");
                }
                for (int y = minY; y <= maxY; y++) {
                    for (int x = minX; x <= maxX; x++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            BlockPos p = new BlockPos(x, y, z);
                            if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                            BlockState st = sl.getBlockState(p);
                            if (st.getBlock() == filterBlock && st.getBlock() != targetBlock && !isUnbreakable(st, sl, p)) {
                                removeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                                placeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.PLACE, targetBlockId));
                                requiredMats.merge(targetBlockId, 1, Integer::sum);
                            }
                        }
                    }
                }
            }
            case BUILD_FLOOR, BUILD_FOUNDATION -> {
                int y = minY;
                for (int x = minX; x <= maxX; x++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        BlockPos p = new BlockPos(x, y, z);
                        if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                        BlockState st = sl.getBlockState(p);
                        if (st.getBlock() == targetBlock) continue;
                        if (!st.isAir() && !st.canBeReplaced()) {
                            if (isUnbreakable(st, sl, p)) continue;
                            removeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                        }
                        placeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.PLACE, targetBlockId));
                        requiredMats.merge(targetBlockId, 1, Integer::sum);
                    }
                }
            }
            case BUILD_WALL -> {
                for (int y = minY; y <= maxY; y++) {
                    for (int x = minX; x <= maxX; x++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            boolean onEdge = (x == minX || x == maxX || z == minZ || z == maxZ);
                            if (!onEdge) continue;
                            BlockPos p = new BlockPos(x, y, z);
                            if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                            BlockState st = sl.getBlockState(p);
                            if (st.getBlock() == targetBlock) continue;
                            if (!st.isAir() && !st.canBeReplaced()) {
                                if (isUnbreakable(st, sl, p)) continue;
                                removeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                            }
                            placeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.PLACE, targetBlockId));
                            requiredMats.merge(targetBlockId, 1, Integer::sum);
                        }
                    }
                }
            }
            case BUILD_PATH -> {
                // Bresenham straight line between Pos1 and Pos2 projected along X/Z at minY
                BlockPos a = selection.getPos1();
                BlockPos b = selection.getPos2();
                int x0 = a.getX(), z0 = a.getZ();
                int x1 = b.getX(), z1 = b.getZ();
                int dx = Math.abs(x1 - x0);
                int dz = Math.abs(z1 - z0);
                int sx = x0 < x1 ? 1 : -1;
                int sz = z0 < z1 ? 1 : -1;
                int err = dx - dz;
                int y = Math.min(a.getY(), b.getY());
                int guard = 0;
                while (guard++ < 512) {
                    BlockPos p = new BlockPos(x0, y, z0);
                    if (selection.contains(levelDim, p) && sl.hasChunkAt(p)) {
                        BlockState st = sl.getBlockState(p);
                        if (st.getBlock() != targetBlock && !isUnbreakable(st, sl, p)) {
                            if (!st.isAir() && !st.canBeReplaced()) {
                                removeOps.add(new AreaBlockOp(x0, y, z0, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                            }
                            placeOps.add(new AreaBlockOp(x0, y, z0, AreaBlockOp.Action.PLACE, targetBlockId));
                            requiredMats.merge(targetBlockId, 1, Integer::sum);
                        }
                    }
                    if (x0 == x1 && z0 == z1) break;
                    int e2 = 2 * err;
                    if (e2 > -dz) { err -= dz; x0 += sx; }
                    if (e2 < dx) { err += dx; z0 += sz; }
                }
            }
            case BUILD_HOLLOW -> {
                for (int y = minY; y <= maxY; y++) {
                    for (int x = minX; x <= maxX; x++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            boolean onShell = (x == minX || x == maxX || y == minY || y == maxY || z == minZ || z == maxZ);
                            if (!onShell) continue;
                            BlockPos p = new BlockPos(x, y, z);
                            if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                            BlockState st = sl.getBlockState(p);
                            if (st.getBlock() == targetBlock) continue;
                            if (!st.isAir() && !st.canBeReplaced()) {
                                if (isUnbreakable(st, sl, p)) continue;
                                removeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                            }
                            placeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.PLACE, targetBlockId));
                            requiredMats.merge(targetBlockId, 1, Integer::sum);
                        }
                    }
                }
            }
            case BUILD_CYLINDER -> {
                double cx = (minX + maxX) * 0.5;
                double cz = (minZ + maxZ) * 0.5;
                double rx = Math.max(0.5, (maxX - minX) * 0.5);
                double rz = Math.max(0.5, (maxZ - minZ) * 0.5);
                for (int y = minY; y <= maxY; y++) {
                    for (int x = minX; x <= maxX; x++) {
                        for (int z = minZ; z <= maxZ; z++) {
                            double nx = (x - cx) / rx;
                            double nz = (z - cz) / rz;
                            double dist = nx * nx + nz * nz;
                            if (dist > 1.05 || (rx >= 1.5 && rz >= 1.5 && dist < 0.45)) continue;
                            BlockPos p = new BlockPos(x, y, z);
                            if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                            BlockState st = sl.getBlockState(p);
                            if (st.getBlock() == targetBlock) continue;
                            if (!st.isAir() && !st.canBeReplaced()) {
                                if (isUnbreakable(st, sl, p)) continue;
                                removeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                            }
                            placeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.PLACE, targetBlockId));
                            requiredMats.merge(targetBlockId, 1, Integer::sum);
                        }
                    }
                }
            }
            case BUILD_ROOF -> {
                boolean ridgeAlongX = w >= l;
                int halfSpan = ridgeAlongX ? Math.max(1, (l - 1) / 2) : Math.max(1, (w - 1) / 2);
                int steps = Math.min(h, halfSpan + 1);
                for (int step = 0; step < steps; step++) {
                    int y = minY + step;
                    if (y > maxY) break;
                    if (ridgeAlongX) {
                        int zA = minZ + step;
                        int zB = maxZ - step;
                        for (int x = minX; x <= maxX; x++) {
                            for (int z : (zA == zB ? new int[]{zA} : new int[]{zA, zB})) {
                                if (z < minZ || z > maxZ) continue;
                                BlockPos p = new BlockPos(x, y, z);
                                if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                                BlockState st = sl.getBlockState(p);
                                if (st.getBlock() == targetBlock) continue;
                                if (!st.isAir() && !st.canBeReplaced()) {
                                    if (isUnbreakable(st, sl, p)) continue;
                                    removeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                                }
                                placeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.PLACE, targetBlockId));
                                requiredMats.merge(targetBlockId, 1, Integer::sum);
                            }
                        }
                    } else {
                        int xA = minX + step;
                        int xB = maxX - step;
                        for (int z = minZ; z <= maxZ; z++) {
                            for (int x : (xA == xB ? new int[]{xA} : new int[]{xA, xB})) {
                                if (x < minX || x > maxX) continue;
                                BlockPos p = new BlockPos(x, y, z);
                                if (!sl.hasChunkAt(p)) { unloadedSkipped++; continue; }
                                BlockState st = sl.getBlockState(p);
                                if (st.getBlock() == targetBlock) continue;
                                if (!st.isAir() && !st.canBeReplaced()) {
                                    if (isUnbreakable(st, sl, p)) continue;
                                    removeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.REMOVE, "minecraft:air"));
                                }
                                placeOps.add(new AreaBlockOp(x, y, z, AreaBlockOp.Action.PLACE, targetBlockId));
                                requiredMats.merge(targetBlockId, 1, Integer::sum);
                            }
                        }
                    }
                }
            }
            case UNDO_RESTORE, PASTE_CLIPBOARD -> {
                return new PlanResult(false, null, "Use the dedicated undo or paste command for this action.");
            }
        }

        List<AreaBlockOp> allOps = new ArrayList<>(removeOps.size() + placeOps.size());
        allOps.addAll(removeOps);
        allOps.addAll(placeOps);

        if (allOps.isEmpty()) {
            String note = unloadedSkipped > 0
                ? "Some chunks in the selection are unloaded. Walk closer and try again."
                : "No block changes needed in the selected area for that task.";
            return new PlanResult(false, null, note);
        }

        // Check protection overlaps against permanent ProtectedStructure registry
        List<String> overlaps = data.findProtectedStructuresInSelection(levelDim, selection);
        boolean requiresConfirm = !overlaps.isEmpty()
            || type.isDestructiveByDefault()
            || removeOps.size() >= confirmThreshold
            || allOps.size() >= confirmThreshold;

        AreaTask task = new AreaTask(
            UUID.randomUUID().toString(),
            type,
            levelDim,
            selection,
            targetY,
            depth,
            targetBlockId,
            filterBlockId,
            requiresConfirm,
            overlaps,
            allOps,
            requiredMats,
            removeOps.size(),
            placeOps.size(),
            System.currentTimeMillis()
        );
        if (presetName != null && !presetName.isBlank()) {
            task.setPresetName(presetName);
        }
        return new PlanResult(true, task, "");
    }

    public static PlanResult createPasteTask(
        ServerLevel sl,
        ZainSavedData data,
        BlockPos origin,
        AreaClipboard clipboard
    ) {
        if (sl == null || data == null || origin == null || clipboard == null || clipboard.isEmpty()) {
            return new PlanResult(false, null, "Clipboard is empty. Use 'copy' on a selection first.");
        }
        String levelDim = sl.dimension().location().toString();
        AreaSelection bounds = new AreaSelection(
            levelDim,
            origin,
            origin.offset(clipboard.getWidth() - 1, clipboard.getHeight() - 1, clipboard.getLength() - 1)
        );
        List<AreaBlockOp> removeOps = new ArrayList<>();
        List<AreaBlockOp> placeOps = new ArrayList<>();
        Map<String, Integer> mats = new LinkedHashMap<>();

        for (AreaClipboard.Entry e : clipboard.getEntries()) {
            BlockPos p = origin.offset(e.dx(), e.dy(), e.dz());
            if (!sl.hasChunkAt(p)) continue;
            Block target = BlueprintParser.resolveBlock(e.blockId());
            if (isDisallowedPlacementBlock(target)) continue;
            BlockState existing = sl.getBlockState(p);
            if ("minecraft:air".equals(e.blockId())) {
                if (!existing.isAir() && !isUnbreakable(existing, sl, p)) {
                    removeOps.add(new AreaBlockOp(p.getX(), p.getY(), p.getZ(), AreaBlockOp.Action.REMOVE, "minecraft:air"));
                }
            } else if (existing.getBlock() != target) {
                if (!existing.isAir() && !existing.canBeReplaced() && !isUnbreakable(existing, sl, p)) {
                    removeOps.add(new AreaBlockOp(p.getX(), p.getY(), p.getZ(), AreaBlockOp.Action.REMOVE, "minecraft:air"));
                }
                placeOps.add(new AreaBlockOp(p.getX(), p.getY(), p.getZ(), AreaBlockOp.Action.PLACE, e.blockId()));
                mats.merge(e.blockId(), 1, Integer::sum);
            }
        }
        List<AreaBlockOp> allOps = new ArrayList<>(removeOps.size() + placeOps.size());
        allOps.addAll(removeOps);
        allOps.addAll(placeOps);
        if (allOps.isEmpty()) {
            return new PlanResult(false, null, "Nothing to paste at this location (chunks unloaded or blocks already match).");
        }
        List<String> overlaps = data.findProtectedStructuresInSelection(levelDim, bounds);
        AreaTask task = new AreaTask(
            UUID.randomUUID().toString(),
            AreaTaskType.PASTE_CLIPBOARD,
            levelDim,
            bounds,
            origin.getY(),
            0,
            "minecraft:air",
            "",
            true,
            overlaps,
            allOps,
            mats,
            removeOps.size(),
            placeOps.size(),
            System.currentTimeMillis()
        );
        task.setPresetName(clipboard.getSourceLabel());
        return new PlanResult(true, task, "");
    }

    public static boolean isVegetation(BlockState state) {
        if (state == null || state.isAir()) return false;
        Block b = state.getBlock();
        return b instanceof TallGrassBlock
            || b instanceof FlowerBlock
            || b instanceof DoublePlantBlock
            || b instanceof BushBlock
            || b instanceof VineBlock
            || b instanceof LeavesBlock
            || state.is(BlockTags.FLOWERS)
            || state.is(BlockTags.SAPLINGS)
            || state.is(BlockTags.LEAVES)
            || state.is(Blocks.GRASS)
            || state.is(Blocks.TALL_GRASS)
            || state.is(Blocks.FERN)
            || state.is(Blocks.LARGE_FERN)
            || state.is(Blocks.DEAD_BUSH)
            || state.is(Blocks.VINE)
            || state.is(Blocks.BROWN_MUSHROOM)
            || state.is(Blocks.RED_MUSHROOM);
    }

    public static boolean isUnbreakable(BlockState state, ServerLevel sl, BlockPos pos) {
        return state.getDestroySpeed(sl, pos) < 0.0F || state.is(Blocks.BEDROCK) || state.is(Blocks.END_PORTAL_FRAME);
    }

    private static boolean isDisallowedPlacementBlock(Block block) {
        return block == Blocks.TNT
            || block == Blocks.LAVA
            || block == Blocks.FIRE
            || block == Blocks.SOUL_FIRE
            || block == Blocks.BEDROCK
            || block == Blocks.END_PORTAL_FRAME;
    }
}
