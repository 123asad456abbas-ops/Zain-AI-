package com.zainai.network;

import com.zainai.area.AreaTaskController;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Client-to-server actions from the Builder Wand Saved Areas / Selection Presets screen.
 */
public final class C2SAreaPresetActionPacket {
    public enum Action {
        REQUEST_SYNC,
        SAVE,
        SAVE_OVERWRITE,
        SELECT,
        HIGHLIGHT,
        RENAME,
        UPDATE_CONFIRM,
        TOGGLE_PROTECT,
        DELETE_CONFIRM,
        CYCLE_CATEGORY,
        CYCLE_COLOR,
        RUN_TASK_ON_PRESET,
        TASK_CONFIRM,
        TASK_PAUSE,
        TASK_RESUME,
        TASK_STOP,
        UNDO_LAST,
        EXPORT_PRESETS,
        IMPORT_PRESETS,
        RUN_CHAT_COMMAND,
        OPEN_PRESETS_GUI
    }

    private final Action action;
    private final String name;
    private final String newName;

    public C2SAreaPresetActionPacket(Action action, String name, String newName) {
        this.action = action == null ? Action.REQUEST_SYNC : action;
        this.name = name == null ? "" : name;
        this.newName = newName == null ? "" : newName;
    }

    public static void encode(C2SAreaPresetActionPacket msg, FriendlyByteBuf buf) {
        buf.writeEnum(msg.action);
        buf.writeUtf(msg.name, 48);
        buf.writeUtf(msg.newName, 128);
    }

    public static C2SAreaPresetActionPacket decode(FriendlyByteBuf buf) {
        return new C2SAreaPresetActionPacket(
            buf.readEnum(Action.class),
            buf.readUtf(48),
            buf.readUtf(128)
        );
    }

    public static void handle(C2SAreaPresetActionPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || msg.action == null) return;
            switch (msg.action) {
                case REQUEST_SYNC -> AreaTaskController.syncToPlayer(player);
                case OPEN_PRESETS_GUI -> AreaTaskController.syncToPlayer(player, true);
                case SAVE -> AreaTaskController.saveSelectionAsPreset(player, msg.name, false);
                case SAVE_OVERWRITE -> AreaTaskController.saveSelectionAsPreset(player, msg.name, true);
                case SELECT -> AreaTaskController.selectPreset(player, msg.name);
                case HIGHLIGHT -> AreaTaskController.highlightPreset(player, msg.name);
                case RENAME -> AreaTaskController.renamePreset(player, msg.name, msg.newName);
                case UPDATE_CONFIRM -> AreaTaskController.requestUpdatePreset(player, msg.name, true);
                case TOGGLE_PROTECT -> AreaTaskController.setPresetProtected(player, msg.name, null);
                case DELETE_CONFIRM -> AreaTaskController.requestDeletePreset(player, msg.name, true);
                case CYCLE_CATEGORY -> AreaTaskController.cyclePresetCategory(player, msg.name, msg.newName);
                case CYCLE_COLOR -> AreaTaskController.cyclePresetColor(player, msg.name);
                case RUN_TASK_ON_PRESET -> {
                    String cmd = msg.name.isBlank()
                        ? msg.newName
                        : (msg.newName + " " + msg.name);
                    AreaTaskController.handleChatOrCommand(player, cmd);
                }
                case TASK_CONFIRM -> AreaTaskController.confirmTask(player, false);
                case TASK_PAUSE -> AreaTaskController.pauseTask(player);
                case TASK_RESUME -> AreaTaskController.resumeTask(player);
                case TASK_STOP -> AreaTaskController.stopTask(player);
                case UNDO_LAST -> AreaTaskController.undoLastTask(player);
                case EXPORT_PRESETS -> AreaTaskController.exportPresets(player);
                case IMPORT_PRESETS -> AreaTaskController.importPresets(player);
                case RUN_CHAT_COMMAND -> AreaTaskController.handleChatOrCommand(player, msg.newName);
            }
        });
        ctx.setPacketHandled(true);
    }
}
