package com.zainai.client;

import com.zainai.network.S2CDashboardDataPacket;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Isolated client-side cache for the 9-category Zain AI Control Centre.
 * Refreshed every second from server-authoritative S2CDashboardDataPacket snapshots.
 * Never mutates permanent server memory.
 */
public final class ClientDashboardCache {
    public record CommandLogEntry(String command, String status, String response) {}

    public static volatile S2CDashboardDataPacket snapshot = null;
    public static volatile String pendingCommand = "";
    public static final List<CommandLogEntry> commandHistory = new CopyOnWriteArrayList<>();

    private ClientDashboardCache() {}

    public static void applySnapshot(S2CDashboardDataPacket pkt) {
        if (pkt == null) return;
        snapshot = pkt;
        if (pkt.lastCommandStatus != null && !pkt.lastCommandStatus.isBlank()) {
            String cmd = pendingCommand == null || pendingCommand.isBlank() ? "(action)" : pendingCommand;
            pendingCommand = "";
            commandHistory.add(0, new CommandLogEntry(cmd, pkt.lastCommandStatus, pkt.lastCommandResponse));
            while (commandHistory.size() > 16) {
                commandHistory.remove(commandHistory.size() - 1);
            }
        }
    }

    public static void noteSentCommand(String cmd) {
        pendingCommand = cmd == null ? "" : cmd.trim();
    }

    public static void clear() {
        snapshot = null;
        pendingCommand = "";
        commandHistory.clear();
    }
}
