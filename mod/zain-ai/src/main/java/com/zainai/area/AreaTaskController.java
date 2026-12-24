package com.zainai.area;

import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.network.ModNetwork;
import com.zainai.network.S2CAreaStatePacket;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.PacketDistributor;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Central coordinator for Builder Wand selections, Saved Area presets, temporary highlights,
 * smart name-based task resolution, confirmation safety flows, and client HUD/outline sync.
 */
public final class AreaTaskController {
    private static final long PENDING_EXPIRY_MS = 120_000L;
    private static final long HIGHLIGHT_DURATION_MS = 15_000L;

    public enum PendingType { DELETE, OVERWRITE_SAVE, UPDATE_COORDS }

    public record PendingPresetAction(
        PendingType type,
        String presetId,
        String presetName,
        AreaSelection replacementSelection,
        long expiresAtMs
    ) {}

    public record HighlightState(
        String name,
        String dimensionId,
        BlockPos minPos,
        BlockPos maxPos,
        boolean protectedFlag,
        int colorHex,
        long expiresAtMs
    ) {}

    private static final Map<UUID, PendingPresetAction> PENDING_ACTIONS = new ConcurrentHashMap<>();
    private static final Map<UUID, HighlightState> ACTIVE_HIGHLIGHTS = new ConcurrentHashMap<>();

    private AreaTaskController() {}

    public static void clearPlayerTransientState(UUID playerId) {
        if (playerId == null) return;
        PENDING_ACTIONS.remove(playerId);
        ACTIVE_HIGHLIGHTS.remove(playerId);
    }

    public static AreaSelection setPos1(ServerPlayer player, String dimId, BlockPos pos) {
        if (player == null || pos == null) return null;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaSelection sel = data.getOrCreateAreaSelection(player.getUUID(), dimId);
        sel.setPos1(dimId, pos);
        data.setAreaSelection(player.getUUID(), sel);
        data.setActiveAreaPresetName(player.getUUID(), ""); // Manual edit detaches from saved preset
        syncToPlayer(player);
        return sel;
    }

    public static AreaSelection setPos2(ServerPlayer player, String dimId, BlockPos pos) {
        if (player == null || pos == null) return null;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaSelection sel = data.getOrCreateAreaSelection(player.getUUID(), dimId);
        sel.setPos2(dimId, pos);
        data.setAreaSelection(player.getUUID(), sel);
        data.setActiveAreaPresetName(player.getUUID(), ""); // Manual edit detaches from saved preset
        syncToPlayer(player);
        return sel;
    }

    public static void clearSelection(ServerPlayer player) {
        if (player == null) return;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        data.clearAreaSelection(player.getUUID());
        ACTIVE_HIGHLIGHTS.remove(player.getUUID());
        player.displayClientMessage(Component.literal("§7[Builder Wand] Selection cleared."), false);
        syncToPlayer(player);
    }

    public static void sendSelectionFeedback(ServerPlayer player, AreaSelection sel, String cornerLabel, BlockPos clicked) {
        if (player == null || sel == null) return;
        if (sel.isComplete()) {
            player.displayClientMessage(Component.literal(
                String.format("§b[Builder Wand] §f%s set to §e%s §7| Region: §f%dx%dx%d §7(%d blocks) | Min: %s Max: %s",
                    cornerLabel, clicked.toShortString(),
                    sel.getWidth(), sel.getHeight(), sel.getLength(), sel.getVolume(),
                    sel.getMinPos().toShortString(), sel.getMaxPos().toShortString())
            ), false);
            warnOverlapIfAny(player, ZainSavedData.get(player.serverLevel()), sel, null);
        } else {
            player.displayClientMessage(Component.literal(
                "§b[Builder Wand] §f" + cornerLabel + " set to §e" + clicked.toShortString()
                    + " §7— select the other corner to complete your region."
            ), false);
        }
    }

    // ---- Saved Area Preset Management ----

    public static boolean saveSelectionAsPreset(ServerPlayer player, String rawName, boolean confirmedOverwrite) {
        if (player == null) return false;
        ServerLevel sl = player.serverLevel();
        ZainSavedData data = ZainSavedData.get(sl);
        AreaSelection sel = data.getAreaSelection(player.getUUID());
        if (sel == null || !sel.isComplete()) {
            player.displayClientMessage(Component.literal(
                "§c[Saved Areas] §fSelect both Position 1 (left-click) and Position 2 (right-click) with the Builder Wand first."
            ), false);
            return false;
        }
        String name = SavedAreaPreset.cleanName(rawName);
        SavedAreaPreset existing = data.findAreaPresetExact(name);
        if (existing != null && !confirmedOverwrite) {
            PENDING_ACTIONS.put(player.getUUID(), new PendingPresetAction(
                PendingType.OVERWRITE_SAVE, existing.getId(), existing.getName(),
                sel.copy(), System.currentTimeMillis() + PENDING_EXPIRY_MS
            ));
            player.displayClientMessage(Component.literal(
                "§e[Saved Areas] §f'" + existing.getName() + "' already exists ("
                    + existing.getPos1().toShortString() + " -> " + existing.getPos2().toShortString()
                    + "). Never silently overwriting! Type §fconfirm§f to overwrite its coordinates, or §fcancel§f."
            ), false);
            return true;
        }

        String worldId = sl.getServer().getWorldData().getLevelName();
        SavedAreaPreset saved;
        if (existing != null) {
            existing.updateFromSelection(sel, worldId);
            data.putAreaPreset(existing);
            saved = existing;
            PENDING_ACTIONS.remove(player.getUUID());
        } else {
            long now = System.currentTimeMillis();
            saved = new SavedAreaPreset(
                UUID.randomUUID().toString(), name, worldId, sel.getDimensionId(),
                sel.getPos1(), sel.getPos2(),
                player.getUUID(), player.getGameProfile().getName(),
                now, now, false
            );
            if (!data.putAreaPreset(saved)) {
                player.displayClientMessage(Component.literal(
                    "§c[Saved Areas] §fPreset limit reached (64). Delete an unused area first."
                ), false);
                return false;
            }
        }

        data.setActiveAreaPresetName(player.getUUID(), saved.getName());
        setHighlight(player.getUUID(), saved);
        player.displayClientMessage(Component.literal(
            "§a[Saved Areas] §fSaved §e" + saved.getName() + "§f [" + SavedAreaPreset.shortDim(saved.getDimensionId())
                + "] " + saved.getWidth() + "x" + saved.getHeight() + "x" + saved.getLength()
                + " (" + saved.getVolume() + " blocks) | "
                + saved.getPos1().toShortString() + " -> " + saved.getPos2().toShortString()
        ), false);
        warnOverlapIfAny(player, data, saved.toSelection(), saved.getId());
        syncToPlayer(player);
        return true;
    }

    public static boolean listSavedPresets(ServerPlayer player) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        List<SavedAreaPreset> list = data.getAreaPresets();
        if (list.isEmpty()) {
            player.displayClientMessage(Component.literal(
                "§7[Saved Areas] No saved areas yet. Select Pos1 & Pos2 with the Builder Wand, then say: §f\"Zain, save this area as House Foundation.\""
            ), false);
            return true;
        }
        StringBuilder sb = new StringBuilder("§b[Saved Areas (" + list.size() + ")]§r");
        int shown = Math.min(list.size(), 12);
        for (int i = 0; i < shown; i++) {
            SavedAreaPreset p = list.get(i);
            sb.append("\n§7• ").append(p.toCompactLine());
            if (!p.getLastTaskSummary().isBlank()) {
                sb.append(" §8(last: ").append(p.getLastTaskSummary()).append(")");
            }
        }
        if (list.size() > shown) {
            sb.append("\n§7...and ").append(list.size() - shown).append(" more. Right-click air with the Builder Wand to view all!");
        }
        player.displayClientMessage(Component.literal(sb.toString()), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean selectPreset(ServerPlayer player, String query) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        SavedAreaPreset preset = resolvePresetOrExplain(player, data, query);
        if (preset == null) return true;

        data.setAreaSelection(player.getUUID(), preset.toSelection());
        data.setActiveAreaPresetName(player.getUUID(), preset.getName());
        setHighlight(player.getUUID(), preset);

        String currentDim = player.serverLevel().dimension().location().toString();
        String dimWarn = currentDim.equals(preset.getDimensionId()) ? ""
            : " §e(Note: this area is in " + SavedAreaPreset.shortDim(preset.getDimensionId()) + "!)";
        String prot = preset.isProtected() ? "§cPROTECTED" : "§aOPEN";
        player.displayClientMessage(Component.literal(
            "§b[Saved Areas] §fSelected §e" + preset.getName() + "§f [" + SavedAreaPreset.shortDim(preset.getDimensionId())
                + "] " + prot + " §7| " + preset.getWidth() + "x" + preset.getHeight() + "x" + preset.getLength()
                + " | (" + preset.getPos1().toShortString() + ") -> (" + preset.getPos2().toShortString() + ")" + dimWarn
        ), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean showPresetCoords(ServerPlayer player, String query) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        SavedAreaPreset preset = resolvePresetOrExplain(player, data, query);
        if (preset == null) return true;

        String taskInfo = preset.getLastTaskSummary().isBlank() ? "none" : preset.getLastTaskSummary();
        player.displayClientMessage(Component.literal(
            String.format("§b[%s] §7Dim: §f%s §7| World: §f%s §7| Prot: %s\n§7Pos1: §e%s §7| Pos2: §e%s §7| Min: %s Max: %s\n§7Size: §f%dx%dx%d §7(%d blocks) | Owner: %s | Updated: %s | Last Task: %s",
                preset.getName(), SavedAreaPreset.shortDim(preset.getDimensionId()), preset.getWorldId(),
                preset.isProtected() ? "§cPROTECTED" : "§aOPEN",
                preset.getPos1().toShortString(), preset.getPos2().toShortString(),
                preset.getMinPos().toShortString(), preset.getMaxPos().toShortString(),
                preset.getWidth(), preset.getHeight(), preset.getLength(), preset.getVolume(),
                preset.getOwnerName(), SavedAreaPreset.formatDate(preset.getUpdatedTimeMs()), taskInfo)
        ), false);
        return true;
    }

    public static boolean highlightPreset(ServerPlayer player, String query) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        SavedAreaPreset preset = resolvePresetOrExplain(player, data, query);
        if (preset == null) return true;

        setHighlight(player.getUUID(), preset);
        String currentDim = player.serverLevel().dimension().location().toString();
        String note = currentDim.equals(preset.getDimensionId())
            ? "Outline visible for 15s!"
            : "Switch to " + SavedAreaPreset.shortDim(preset.getDimensionId()) + " to view outline!";
        player.displayClientMessage(Component.literal(
            "§e[Saved Areas] §fHighlighting §b" + preset.getName() + "§f ("
                + preset.getPos1().toShortString() + " -> " + preset.getPos2().toShortString() + "). " + note
        ), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean renamePreset(ServerPlayer player, String oldQuery, String rawNewName) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        SavedAreaPreset preset = resolvePresetOrExplain(player, data, oldQuery);
        if (preset == null) return true;
        if (!requireEditPermission(player, preset)) return false;

        String newName = SavedAreaPreset.cleanName(rawNewName);
        SavedAreaPreset clash = data.findAreaPresetExact(newName);
        if (clash != null && !clash.getId().equals(preset.getId())) {
            player.displayClientMessage(Component.literal(
                "§c[Saved Areas] §fAnother saved area named '" + clash.getName() + "' already exists."
            ), false);
            return false;
        }
        String oldName = preset.getName();
        preset.setName(newName);
        data.putAreaPreset(preset);
        if (oldName.equalsIgnoreCase(data.getActiveAreaPresetName(player.getUUID()))) {
            data.setActiveAreaPresetName(player.getUUID(), newName);
        }
        player.displayClientMessage(Component.literal(
            "§a[Saved Areas] §fRenamed §e" + oldName + "§f -> §b" + newName + "§f."
        ), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean requestUpdatePreset(ServerPlayer player, String query, boolean confirmed) {
        if (player == null) return false;
        ServerLevel sl = player.serverLevel();
        ZainSavedData data = ZainSavedData.get(sl);
        SavedAreaPreset preset = resolvePresetOrExplain(player, data, query);
        if (preset == null) return true;
        if (!requireEditPermission(player, preset)) return false;

        AreaSelection sel = data.getAreaSelection(player.getUUID());
        if (sel == null || !sel.isComplete()) {
            player.displayClientMessage(Component.literal(
                "§c[Saved Areas] §fSelect new Pos1 and Pos2 with the Builder Wand before updating '" + preset.getName() + "'."
            ), false);
            return false;
        }
        if (!confirmed) {
            PENDING_ACTIONS.put(player.getUUID(), new PendingPresetAction(
                PendingType.UPDATE_COORDS, preset.getId(), preset.getName(),
                sel.copy(), System.currentTimeMillis() + PENDING_EXPIRY_MS
            ));
            player.displayClientMessage(Component.literal(
                "§e[Saved Areas] §fConfirm updating §e" + preset.getName() + "§f from ("
                    + preset.getPos1().toShortString() + " -> " + preset.getPos2().toShortString()
                    + ") to (" + sel.getPos1().toShortString() + " -> " + sel.getPos2().toShortString()
                    + ")? Type §fconfirm§f or §fcancel§f."
            ), false);
            return true;
        }

        String worldId = sl.getServer().getWorldData().getLevelName();
        preset.updateFromSelection(sel, worldId);
        data.putAreaPreset(preset);
        data.setActiveAreaPresetName(player.getUUID(), preset.getName());
        PENDING_ACTIONS.remove(player.getUUID());
        setHighlight(player.getUUID(), preset);
        player.displayClientMessage(Component.literal(
            "§a[Saved Areas] §fUpdated §e" + preset.getName() + "§f coordinates to "
                + preset.getPos1().toShortString() + " -> " + preset.getPos2().toShortString()
                + " (" + preset.getWidth() + "x" + preset.getHeight() + "x" + preset.getLength() + ")."
        ), false);
        warnOverlapIfAny(player, data, preset.toSelection(), preset.getId());
        syncToPlayer(player);
        return true;
    }

    public static boolean setPresetProtected(ServerPlayer player, String query, Boolean explicitValue) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        SavedAreaPreset preset = resolvePresetOrExplain(player, data, query);
        if (preset == null) return true;
        if (!requireEditPermission(player, preset)) return false;

        boolean next = explicitValue == null ? !preset.isProtected() : explicitValue;
        preset.setProtected(next);
        data.putAreaPreset(preset);
        setHighlight(player.getUUID(), preset);
        player.displayClientMessage(Component.literal(
            next
                ? "§c[Saved Areas] §fProtection §cON§f for §e" + preset.getName() + "§f — Zain will not destroy or mine blocks inside it."
                : "§a[Saved Areas] §fProtection §aOFF§f for §e" + preset.getName() + "§f — edits allowed with confirmation."
        ), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean approvePresetClear(ServerPlayer player, String query) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        SavedAreaPreset preset = resolvePresetOrExplain(player, data, query);
        if (preset == null) return true;
        if (!requireEditPermission(player, preset)) return false;

        preset.setApprovedForClear(true);
        data.putAreaPreset(preset);
        player.displayClientMessage(Component.literal(
            "§a[Saved Areas] §fMarked §e" + preset.getName() + "§f as approved for clearing."
        ), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean cyclePresetCategory(ServerPlayer player, String query, String explicitCategory) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        SavedAreaPreset preset = resolvePresetOrExplain(player, data, query);
        if (preset == null) return true;
        if (!requireEditPermission(player, preset)) return false;
        if (explicitCategory != null && !explicitCategory.isBlank()) {
            preset.setCategory(explicitCategory);
        } else {
            preset.cycleCategory();
        }
        data.putAreaPreset(preset);
        player.displayClientMessage(Component.literal(
            "§b[Saved Areas] §f" + preset.getName() + " category -> §e" + preset.getCategory()
        ), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean cyclePresetColor(ServerPlayer player, String query) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        SavedAreaPreset preset = resolvePresetOrExplain(player, data, query);
        if (preset == null) return true;
        if (!requireEditPermission(player, preset)) return false;
        preset.cycleColor();
        data.putAreaPreset(preset);
        setHighlight(player.getUUID(), preset);
        player.displayClientMessage(Component.literal(
            String.format("§b[Saved Areas] §f%s outline color -> §e#%06X", preset.getName(), preset.getColorHex())
        ), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean requestDeletePreset(ServerPlayer player, String query, boolean confirmed) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        SavedAreaPreset preset = resolvePresetOrExplain(player, data, query);
        if (preset == null) return true;
        if (!requireEditPermission(player, preset)) return false;

        if (!confirmed) {
            PENDING_ACTIONS.put(player.getUUID(), new PendingPresetAction(
                PendingType.DELETE, preset.getId(), preset.getName(),
                null, System.currentTimeMillis() + PENDING_EXPIRY_MS
            ));
            player.displayClientMessage(Component.literal(
                "§c[Saved Areas] §fReally delete saved area §e" + preset.getName()
                    + "§f (" + preset.getPos1().toShortString() + " -> " + preset.getPos2().toShortString()
                    + ")? Type §fconfirm§f to delete, or §fcancel§f."
            ), false);
            return true;
        }

        String deletedName = preset.getName();
        data.removeAreaPreset(preset.getId());
        if (deletedName.equalsIgnoreCase(data.getActiveAreaPresetName(player.getUUID()))) {
            data.setActiveAreaPresetName(player.getUUID(), "");
        }
        PENDING_ACTIONS.remove(player.getUUID());
        ACTIVE_HIGHLIGHTS.remove(player.getUUID());
        player.displayClientMessage(Component.literal(
            "§e[Saved Areas] §fDeleted saved area §f" + deletedName + "§e."
        ), false);
        syncToPlayer(player);
        return true;
    }

    // ---- Main Chat / Command Dispatch ----

    public static boolean handleChatOrCommand(ServerPlayer player, String message) {
        if (player == null || message == null || message.isBlank()) return false;
        ServerLevel sl = player.serverLevel();
        ZainSavedData data = ZainSavedData.get(sl);
        AreaSelection sel = data.getAreaSelection(player.getUUID());
        AreaTask current = data.getActiveAreaTask();
        boolean hasSel = sel != null && sel.isComplete();
        boolean hasTask = current != null && current.getStatus() != AreaTask.Status.COMPLETED
            && current.getStatus() != AreaTask.Status.CANCELLED;
        boolean hasPendingPreset = getValidPendingAction(player.getUUID()) != null;
        boolean hasPresets = !data.getAreaPresets().isEmpty();

        AreaCommandParser.ParsedAreaCommand parsed = AreaCommandParser.parse(
            message, hasSel, hasTask, hasPendingPreset, hasPresets);
        if (parsed == null) return false;

        if (parsed.isControl()) {
            return switch (parsed.control()) {
                case CONFIRM -> handleConfirm(player);
                case ALLOW_PROTECTED -> confirmTask(player, true);
                case CANCEL -> handleCancel(player);
                case PAUSE -> pauseTask(player);
                case RESUME -> resumeTask(player);
                case STOP -> stopTask(player);
                case RESET_SELECTION -> { clearSelection(player); yield true; }
                case SAVE_AREA -> saveSelectionAsPreset(player, parsed.presetName(), false);
                case LIST_AREAS -> listSavedPresets(player);
                case SELECT_AREA -> selectPreset(player, parsed.presetName());
                case SHOW_AREA_COORDS -> showPresetCoords(player, parsed.presetName());
                case HIGHLIGHT_AREA -> highlightPreset(player, parsed.presetName());
                case RENAME_AREA -> renamePreset(player, parsed.presetName(), parsed.newPresetName());
                case UPDATE_AREA -> requestUpdatePreset(player, parsed.presetName(), false);
                case DELETE_AREA -> requestDeletePreset(player, parsed.presetName(), false);
                case PROTECT_AREA -> setPresetProtected(player, parsed.presetName(), true);
                case UNPROTECT_AREA -> setPresetProtected(player, parsed.presetName(), false);
                case APPROVE_AREA -> approvePresetClear(player, parsed.presetName());
                case UNDO_LAST -> undoLastTask(player);
                case QUEUE_LIST -> listQueue(player);
                case QUEUE_CLEAR -> clearQueue(player);
                case EXPAND_SEL -> expandSelection(player, parsed.direction(), parsed.amount() == null ? 1 : parsed.amount());
                case SHRINK_SEL -> shrinkSelection(player, parsed.direction(), parsed.amount() == null ? 1 : parsed.amount());
                case SHIFT_SEL -> shiftSelection(player, parsed.direction(), parsed.amount() == null ? 1 : parsed.amount());
                case COPY_AREA -> copySelection(player);
                case PASTE_AREA -> pasteClipboard(player);
                case ROTATE_CLIPBOARD -> rotateClipboard(player);
                case MIRROR_CLIPBOARD -> mirrorClipboard(player, parsed.direction());
                case EXPORT_AREAS -> exportPresets(player);
                case IMPORT_AREAS -> importPresets(player);
                default -> false;
            };
        }

        boolean shouldQueue = current != null && current.getStatus() == AreaTask.Status.ACTIVE;

        AreaSelection targetSelection = sel;
        String resolvedPresetName = data.getActiveAreaPresetName(player.getUUID());
        SavedAreaPreset targetPreset = null;

        // If the command names a saved area (e.g., "flatten House Foundation"), resolve it safely!
        if (parsed.hasPresetTarget()) {
            targetPreset = resolvePresetOrExplain(player, data, parsed.presetName());
            if (targetPreset == null) {
                return true; // Either ambiguous (asked for clarification) or not found
            }
            targetSelection = targetPreset.toSelection();
            resolvedPresetName = targetPreset.getName();
            // Load exact saved selection so wireframe & HUD always match what Zain works on
            data.setAreaSelection(player.getUUID(), targetSelection);
            data.setActiveAreaPresetName(player.getUUID(), resolvedPresetName);
            setHighlight(player.getUUID(), targetPreset);
        }

        if (targetPreset != null && parsed.explicitApproved() && !targetPreset.isApprovedForClear()) {
            if (targetPreset.isProtected()) {
                player.displayClientMessage(Component.literal(
                    "§c[Saved Areas] §f'" + targetPreset.getName() + "' is §cPROTECTED§f. Unlock it first or explicitly type §fallow protected§f after previewing."
                ), false);
            } else {
                targetPreset.setApprovedForClear(true);
                data.putAreaPreset(targetPreset);
            }
        }

        AreaTaskPlanner.PlanResult res = AreaTaskPlanner.createTask(sl, data, targetSelection, parsed, resolvedPresetName);
        if (!res.ok()) {
            player.displayClientMessage(Component.literal("§c[Zain Area] §f" + res.error()), false);
            syncToPlayer(player);
            return true;
        }

        AreaTask task = res.task();
        if (shouldQueue) {
            if (data.enqueueAreaTask(task)) {
                player.displayClientMessage(Component.literal(
                    "§b[Area Queue] §fQueued §e" + task.getShortTaskTitle()
                        + "§f (#" + data.getAreaTaskQueueCount() + "). It will start automatically when the current task finishes!"
                ), false);
            } else {
                player.displayClientMessage(Component.literal(
                    "§c[Area Queue] §fQueue is full (max 16). Wait or run §fclear queue§f."
                ), false);
            }
            syncToPlayer(player);
            return true;
        }

        data.setActiveAreaTask(task);
        warnOverlapIfAny(player, data, targetSelection, targetPreset != null ? targetPreset.getId() : null);

        // Always require confirmation for destructive tasks or protected overlaps
        boolean needConfirm = task.isRequiresConfirmation() || task.hasProtectedOverlap() || task.isDestructiveTask();
        if (!needConfirm) {
            task.setConfirmed(true);
            task.setStatus(AreaTask.Status.ACTIVE);
            data.setDirty();
            notifyZain(sl, "Started area task: " + task.getShortTaskTitle(), ZainMood.FOCUSED);
            player.displayClientMessage(Component.literal(
                "§a[Zain Area] §fStarting §e" + task.getShortTaskTitle()
                    + "§f (" + task.getTotalOps() + " ops). Say §fpause§f or §fstop§f anytime."
            ), false);
        } else {
            player.displayClientMessage(Component.literal(task.formatPreviewReport()), false);
        }
        syncToPlayer(player);
        return true;
    }

    private static boolean handleConfirm(ServerPlayer player) {
        PendingPresetAction pending = getValidPendingAction(player.getUUID());
        if (pending != null) {
            return switch (pending.type()) {
                case DELETE -> requestDeletePreset(player, pending.presetName(), true);
                case OVERWRITE_SAVE -> {
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    if (pending.replacementSelection() != null) {
                        data.setAreaSelection(player.getUUID(), pending.replacementSelection());
                    }
                    yield saveSelectionAsPreset(player, pending.presetName(), true);
                }
                case UPDATE_COORDS -> {
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    if (pending.replacementSelection() != null) {
                        data.setAreaSelection(player.getUUID(), pending.replacementSelection());
                    }
                    yield requestUpdatePreset(player, pending.presetName(), true);
                }
            };
        }
        return confirmTask(player, false);
    }

    private static boolean handleCancel(ServerPlayer player) {
        PendingPresetAction pending = PENDING_ACTIONS.remove(player.getUUID());
        if (pending != null) {
            player.displayClientMessage(Component.literal(
                "§7[Saved Areas] Cancelled pending " + pending.type().name().toLowerCase() + " for '" + pending.presetName() + "'."
            ), false);
            return true;
        }
        return cancelTask(player);
    }

    public static boolean confirmTask(ServerPlayer player, boolean allowProtected) {
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaTask task = data.getActiveAreaTask();
        if (task == null || task.isComplete() || task.getStatus() == AreaTask.Status.CANCELLED) {
            player.displayClientMessage(Component.literal("§7[Zain Area] No pending area task to confirm."), false);
            return false;
        }
        if (task.hasProtectedOverlap() && !allowProtected && !task.isProtectedOverlapConfirmed()) {
            player.displayClientMessage(Component.literal(
                "§e[Zain Area] §fProtected overlap detected (" + String.join(", ", task.getOverlappingStructures())
                    + "). Starting task while §aPROTECTING§f those blocks. Type §fallow protected§f only if you explicitly want to edit them."
            ), false);
        }
        if (allowProtected) {
            task.setProtectedOverlapConfirmed(true);
        }
        task.setConfirmed(true);
        task.setStatus(AreaTask.Status.ACTIVE);
        task.setMissingSummary("");
        data.setDirty();
        notifyZain(player.serverLevel(), "Area task: " + task.getShortTaskTitle(), ZainMood.FOCUSED);
        player.displayClientMessage(Component.literal(
            "§a[Zain Area] §fConfirmed §e" + task.getShortTaskTitle() + "§f — Zain is moving to work!"
        ), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean cancelTask(ServerPlayer player) {
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaTask task = data.getActiveAreaTask();
        if (task == null) {
            player.displayClientMessage(Component.literal("§7[Zain Area] No active area task."), false);
            return false;
        }
        task.setStatus(AreaTask.Status.CANCELLED);
        data.setActiveAreaTask(null);
        notifyZain(player.serverLevel(), "Ready for adventure", ZainMood.CHEERFUL);
        player.displayClientMessage(Component.literal("§e[Zain Area] §fCancelled area task."), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean pauseTask(ServerPlayer player) {
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaTask task = data.getActiveAreaTask();
        if (task == null || task.getStatus() != AreaTask.Status.ACTIVE) {
            player.displayClientMessage(Component.literal("§7[Zain Area] No active task to pause."), false);
            return false;
        }
        task.setStatus(AreaTask.Status.PAUSED);
        data.setDirty();
        notifyZain(player.serverLevel(), "Paused: " + task.getShortTaskTitle(), ZainMood.CAUTIOUS);
        player.displayClientMessage(Component.literal(
            "§e[Zain Area] §fPaused §e" + task.getShortTaskTitle() + "§f at " + task.getCursor() + "/" + task.getTotalOps() + ". Say §fresume§f to continue."
        ), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean resumeTask(ServerPlayer player) {
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaTask task = data.getActiveAreaTask();
        if (task == null || task.getStatus() != AreaTask.Status.PAUSED) {
            player.displayClientMessage(Component.literal("§7[Zain Area] No paused task to resume."), false);
            return false;
        }
        task.setStatus(AreaTask.Status.ACTIVE);
        task.setMissingSummary("");
        data.setDirty();
        notifyZain(player.serverLevel(), "Resumed: " + task.getShortTaskTitle(), ZainMood.FOCUSED);
        player.displayClientMessage(Component.literal(
            "§a[Zain Area] §fResumed §e" + task.getShortTaskTitle() + "§f (" + task.getCursor() + "/" + task.getTotalOps() + ")."
        ), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean stopTask(ServerPlayer player) {
        return cancelTask(player);
    }

    public static boolean undoLastTask(ServerPlayer player) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaTask current = data.getActiveAreaTask();
        if (current != null && current.getStatus() == AreaTask.Status.ACTIVE) {
            player.displayClientMessage(Component.literal(
                "§e[Undo] §fPause or stop the active task before undoing."
            ), false);
            return false;
        }
        AreaUndoRecord rec = data.popAreaUndo();
        if (rec == null || rec.isEmpty()) {
            player.displayClientMessage(Component.literal("§7[Undo] Nothing to undo yet."), false);
            return false;
        }
        AreaTask restore = rec.toRestoreTask();
        if (restore == null) return false;
        data.setActiveAreaTask(restore);
        notifyZain(player.serverLevel(), "Undoing: " + rec.getLabel(), ZainMood.FOCUSED);
        player.displayClientMessage(Component.literal(
            "§e[Undo] §fRolling back §b" + rec.getLabel() + "§f (" + rec.size() + " block snapshots, "
                + data.getAreaUndoCount() + " undo left)."
        ), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean listQueue(ServerPlayer player) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        List<AreaTask> q = data.getQueuedAreaTasks();
        if (q.isEmpty()) {
            player.displayClientMessage(Component.literal("§7[Area Queue] Queue is empty."), false);
            return true;
        }
        StringBuilder sb = new StringBuilder("§b[Area Queue (" + q.size() + ")]§r");
        for (int i = 0; i < q.size(); i++) {
            sb.append("\n§7").append(i + 1).append(". §f").append(q.get(i).getShortTaskTitle());
        }
        player.displayClientMessage(Component.literal(sb.toString()), false);
        return true;
    }

    public static boolean clearQueue(ServerPlayer player) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        int n = data.clearAreaTaskQueue();
        player.displayClientMessage(Component.literal("§e[Area Queue] §fCleared " + n + " queued task(s)."), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean expandSelection(ServerPlayer player, String dir, int amount) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaSelection sel = data.getAreaSelection(player.getUUID());
        if (sel == null || !sel.isComplete()) {
            player.displayClientMessage(Component.literal("§c[Builder Wand] §fSelect Pos1 and Pos2 first."), false);
            return false;
        }
        if (!sel.expand(dir, Math.max(1, Math.min(32, amount)))) {
            player.displayClientMessage(Component.literal("§c[Builder Wand] §fInvalid direction: " + dir), false);
            return false;
        }
        data.setAreaSelection(player.getUUID(), sel);
        data.setActiveAreaPresetName(player.getUUID(), "");
        player.displayClientMessage(Component.literal(
            "§b[Builder Wand] §fExpanded " + dir + " by " + amount + " -> " + sel.toCompactSummary()
        ), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean shrinkSelection(ServerPlayer player, String dir, int amount) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaSelection sel = data.getAreaSelection(player.getUUID());
        if (sel == null || !sel.isComplete()) {
            player.displayClientMessage(Component.literal("§c[Builder Wand] §fSelect Pos1 and Pos2 first."), false);
            return false;
        }
        if (!sel.shrink(dir, Math.max(1, Math.min(32, amount)))) {
            player.displayClientMessage(Component.literal("§c[Builder Wand] §fInvalid direction: " + dir), false);
            return false;
        }
        data.setAreaSelection(player.getUUID(), sel);
        data.setActiveAreaPresetName(player.getUUID(), "");
        player.displayClientMessage(Component.literal(
            "§b[Builder Wand] §fShrunk " + dir + " by " + amount + " -> " + sel.toCompactSummary()
        ), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean shiftSelection(ServerPlayer player, String dir, int amount) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaSelection sel = data.getAreaSelection(player.getUUID());
        if (sel == null || !sel.isComplete()) {
            player.displayClientMessage(Component.literal("§c[Builder Wand] §fSelect Pos1 and Pos2 first."), false);
            return false;
        }
        if (!sel.shift(dir, Math.max(1, Math.min(32, amount)))) {
            player.displayClientMessage(Component.literal("§c[Builder Wand] §fInvalid direction: " + dir), false);
            return false;
        }
        data.setAreaSelection(player.getUUID(), sel);
        data.setActiveAreaPresetName(player.getUUID(), "");
        player.displayClientMessage(Component.literal(
            "§b[Builder Wand] §fShifted " + dir + " by " + amount + " -> " + sel.toCompactSummary()
        ), false);
        syncToPlayer(player);
        return true;
    }

    public static boolean copySelection(ServerPlayer player) {
        if (player == null) return false;
        ServerLevel sl = player.serverLevel();
        ZainSavedData data = ZainSavedData.get(sl);
        AreaSelection sel = data.getAreaSelection(player.getUUID());
        if (sel == null || !sel.isComplete()) {
            player.displayClientMessage(Component.literal("§c[Clipboard] §fSelect Pos1 and Pos2 first."), false);
            return false;
        }
        if (sel.getVolume() > AreaClipboard.MAX_BLOCKS) {
            player.displayClientMessage(Component.literal("§c[Clipboard] §fSelection too large to copy (max " + AreaClipboard.MAX_BLOCKS + " blocks)."), false);
            return false;
        }
        List<AreaClipboard.Entry> entries = new java.util.ArrayList<>();
        int minX = sel.getMinX(), minY = sel.getMinY(), minZ = sel.getMinZ();
        for (int y = minY; y <= sel.getMaxY(); y++) {
            for (int x = minX; x <= sel.getMaxX(); x++) {
                for (int z = minZ; z <= sel.getMaxZ(); z++) {
                    BlockPos p = new BlockPos(x, y, z);
                    if (!sl.hasChunkAt(p)) continue;
                    net.minecraft.resources.ResourceLocation key = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(sl.getBlockState(p).getBlock());
                    String bId = key == null ? "minecraft:air" : key.toString();
                    if (!"minecraft:air".equals(bId)) {
                        entries.add(new AreaClipboard.Entry(x - minX, y - minY, z - minZ, bId));
                    }
                }
            }
        }
        String label = data.getActiveAreaPresetName(player.getUUID());
        if (label == null || label.isBlank()) label = "Selection";
        AreaClipboard clip = new AreaClipboard(sel.getWidth(), sel.getHeight(), sel.getLength(), label, entries);
        data.setAreaClipboard(clip);
        player.displayClientMessage(Component.literal("§a[Clipboard] §fCopied §e" + clip.toCompactSummary()), false);
        return true;
    }

    public static boolean pasteClipboard(ServerPlayer player) {
        if (player == null) return false;
        ServerLevel sl = player.serverLevel();
        ZainSavedData data = ZainSavedData.get(sl);
        AreaClipboard clip = data.getAreaClipboard();
        if (clip == null || clip.isEmpty()) {
            player.displayClientMessage(Component.literal("§c[Clipboard] §fNothing copied yet! Use 'copy' on a selection first."), false);
            return false;
        }
        AreaSelection sel = data.getAreaSelection(player.getUUID());
        BlockPos origin = (sel != null && sel.getPos1() != null) ? sel.getPos1() : player.blockPosition();
        AreaTaskPlanner.PlanResult res = AreaTaskPlanner.createPasteTask(sl, data, origin, clip);
        if (!res.ok()) {
            player.displayClientMessage(Component.literal("§c[Clipboard] §f" + res.error()), false);
            return false;
        }
        AreaTask task = res.task();
        if (data.getActiveAreaTask() != null && data.getActiveAreaTask().getStatus() == AreaTask.Status.ACTIVE) {
            data.enqueueAreaTask(task);
            player.displayClientMessage(Component.literal("§b[Area Queue] §fQueued paste task (#" + data.getAreaTaskQueueCount() + ")."), false);
        } else {
            data.setActiveAreaTask(task);
            player.displayClientMessage(Component.literal(task.formatPreviewReport()), false);
        }
        syncToPlayer(player);
        return true;
    }

    public static boolean rotateClipboard(ServerPlayer player) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaClipboard clip = data.getAreaClipboard();
        if (clip == null || clip.isEmpty()) {
            player.displayClientMessage(Component.literal("§c[Clipboard] §fClipboard is empty."), false);
            return false;
        }
        AreaClipboard rotated = clip.rotateY90();
        data.setAreaClipboard(rotated);
        player.displayClientMessage(Component.literal("§a[Clipboard] §fRotated 90° -> §e" + rotated.toCompactSummary()), false);
        return true;
    }

    public static boolean mirrorClipboard(ServerPlayer player, String axis) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaClipboard clip = data.getAreaClipboard();
        if (clip == null || clip.isEmpty()) {
            player.displayClientMessage(Component.literal("§c[Clipboard] §fClipboard is empty."), false);
            return false;
        }
        AreaClipboard mirrored = "z".equalsIgnoreCase(axis) ? clip.mirrorZ() : clip.mirrorX();
        data.setAreaClipboard(mirrored);
        player.displayClientMessage(Component.literal("§a[Clipboard] §fMirrored -> §e" + mirrored.toCompactSummary()), false);
        return true;
    }

    public static boolean exportPresets(ServerPlayer player) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaPresetStorageIO.IoResult res = AreaPresetStorageIO.exportPresets(data);
        player.displayClientMessage(Component.literal((res.ok() ? "§a[Saved Areas] §f" : "§c[Saved Areas] §f") + res.message()), false);
        return res.ok();
    }

    public static boolean importPresets(ServerPlayer player) {
        if (player == null) return false;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaPresetStorageIO.IoResult res = AreaPresetStorageIO.importPresets(data);
        player.displayClientMessage(Component.literal((res.ok() ? "§a[Saved Areas] §f" : "§c[Saved Areas] §f") + res.message()), false);
        syncToPlayer(player);
        return res.ok();
    }

    public static void syncToPlayer(ServerPlayer player) {
        syncToPlayer(player, false);
    }

    public static void syncToPlayer(ServerPlayer player, boolean openPresetsGui) {
        if (player == null || player.hasDisconnected()) return;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        AreaSelection sel = data.getAreaSelection(player.getUUID());
        AreaTask task = data.getActiveAreaTask();
        String activeName = data.getActiveAreaPresetName(player.getUUID());
        SavedAreaPreset activePreset = activeName.isBlank() ? null : data.findAreaPresetExact(activeName);
        boolean activeProt = activePreset != null && activePreset.isProtected();

        HighlightState hl = ACTIVE_HIGHLIGHTS.get(player.getUUID());
        if (hl != null && hl.expiresAtMs() <= System.currentTimeMillis()) {
            ACTIVE_HIGHLIGHTS.remove(player.getUUID());
            hl = null;
        }

        S2CAreaStatePacket pkt = S2CAreaStatePacket.fromServerState(
            sel, task, activeName, activeProt, hl, data.getAreaPresets(),
            data.getAreaTaskQueueCount(), data.getAreaUndoCount(), openPresetsGui);
        ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), pkt);
    }

    // ---- Helpers ----

    private static SavedAreaPreset resolvePresetOrExplain(ServerPlayer player, ZainSavedData data, String query) {
        List<SavedAreaPreset> matches = data.findAreaPresetsMatching(query);
        if (matches.isEmpty()) {
            player.displayClientMessage(Component.literal(
                "§c[Saved Areas] §fNo saved area matched §e'" + query + "'§f. Say §f\"Zain, show my saved areas.\"§f to see names."
            ), false);
            return null;
        }
        if (matches.size() > 1) {
            String names = matches.stream().map(SavedAreaPreset::getName).collect(Collectors.joining(", "));
            player.displayClientMessage(Component.literal(
                "§e[Saved Areas] §fMultiple areas match §e'" + query + "'§f: §b" + names
                    + "§f. Please repeat using the exact area name!"
            ), false);
            return null;
        }
        return matches.get(0);
    }

    private static void warnOverlapIfAny(ServerPlayer player, ZainSavedData data, AreaSelection sel, String excludeId) {
        if (sel == null || !sel.isComplete()) return;
        List<SavedAreaPreset> overlaps = data.findOverlappingPresets(sel, excludeId);
        if (!overlaps.isEmpty()) {
            String names = overlaps.stream()
                .map(p -> p.getName() + (p.isProtected() ? " [PROT]" : ""))
                .collect(Collectors.joining(", "));
            player.displayClientMessage(Component.literal(
                "§e[Saved Areas] §fWarning: This selection overlaps saved area(s): §c" + names + "§f."
            ), false);
        }
    }

    private static PendingPresetAction getValidPendingAction(UUID playerId) {
        PendingPresetAction p = PENDING_ACTIONS.get(playerId);
        if (p == null) return null;
        if (System.currentTimeMillis() > p.expiresAtMs()) {
            PENDING_ACTIONS.remove(playerId);
            return null;
        }
        return p;
    }

    private static boolean canEditPreset(ServerPlayer player, SavedAreaPreset preset) {
        if (player == null || preset == null) return false;
        if (player.hasPermissions(2)) return true;
        return preset.getOwnerUuid() == null || preset.getOwnerUuid().equals(player.getUUID());
    }

    private static boolean requireEditPermission(ServerPlayer player, SavedAreaPreset preset) {
        if (canEditPreset(player, preset)) return true;
        player.displayClientMessage(Component.literal(
            "§c[Saved Areas] §fOnly the owner (§e" + preset.getOwnerName() + "§f) or an operator can modify '" + preset.getName() + "'."
        ), false);
        return false;
    }

    private static void setHighlight(UUID playerId, SavedAreaPreset preset) {
        if (playerId == null || preset == null) return;
        ACTIVE_HIGHLIGHTS.put(playerId, new HighlightState(
            preset.getName(), preset.getDimensionId(),
            preset.getMinPos(), preset.getMaxPos(),
            preset.isProtected(),
            preset.getColorHex(),
            System.currentTimeMillis() + HIGHLIGHT_DURATION_MS
        ));
    }

    private static void notifyZain(ServerLevel sl, String taskLabel, ZainMood mood) {
        ZainEntity zain = ZainEntity.findExisting(sl);
        if (zain != null && zain.isAlive()) {
            zain.setCurrentTask(taskLabel);
            zain.setMood(mood);
        }
    }
}
