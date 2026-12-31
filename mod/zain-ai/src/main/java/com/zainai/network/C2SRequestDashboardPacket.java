package com.zainai.network;

import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;

import java.util.function.Supplier;

/**
 * Requests a live read-only snapshot for the 9-category in-game Zain AI Control Centre.
 * Allowed for ALL players (viewing is public); control actions are strictly owner/op validated.
 * Never changes companion ownership.
 */
public final class C2SRequestDashboardPacket {
    public C2SRequestDashboardPacket() {}

    public static void encode(C2SRequestDashboardPacket msg, FriendlyByteBuf buf) {}

    public static C2SRequestDashboardPacket decode(FriendlyByteBuf buf) {
        return new C2SRequestDashboardPacket();
    }

    public static void handle(C2SRequestDashboardPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;
            ZainSavedData data = ZainSavedData.get(player.serverLevel());
            ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
            S2CDashboardDataPacket pkt = S2CDashboardDataPacket.fromServer(player, zain, data, "", "");
            ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), pkt);
        });
        ctx.setPacketHandled(true);
    }
}
