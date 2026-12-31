package com.zainai.client;

import com.zainai.network.S2CZainChatMessagePacket;
import com.zainai.network.S2CZainSyncPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Isolated client-only packet handler referenced strictly through DistExecutor
 * so dedicated Forge servers never attempt to classload Minecraft client classes.
 */
public final class ClientPacketHandler {
    private ClientPacketHandler() {}

    public static void handleSync(S2CZainSyncPacket msg) {
        ClientZainCache.applySync(msg);
    }

    public static void handleChat(S2CZainChatMessagePacket msg) {
        ClientZainCache.appendChat(msg.speaker, msg.message);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(
                Component.literal("§a[" + msg.speaker + "] §f" + msg.message), false);
        }
    }

    public static void handleOpenScreen() {
        Minecraft.getInstance().setScreen(new ZainScreen());
    }

    public static void handleAreaState(com.zainai.network.S2CAreaStatePacket msg) {
        ClientZainCache.applyAreaState(msg);
        if (msg != null && msg.openPresetsScreen) {
            Minecraft.getInstance().setScreen(new BuilderPresetsScreen());
        }
    }

    public static void handleDashboard(com.zainai.network.S2CDashboardDataPacket msg) {
        ClientDashboardCache.applySnapshot(msg);
    }
}
