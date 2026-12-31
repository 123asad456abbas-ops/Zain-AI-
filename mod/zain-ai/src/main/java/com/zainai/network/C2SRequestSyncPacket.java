package com.zainai.network;

import com.zainai.entity.ZainEntity;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public final class C2SRequestSyncPacket {
    public C2SRequestSyncPacket() {}

    public static void encode(C2SRequestSyncPacket msg, FriendlyByteBuf buf) {}

    public static C2SRequestSyncPacket decode(FriendlyByteBuf buf) {
        return new C2SRequestSyncPacket();
    }

    public static void handle(C2SRequestSyncPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;
            ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
            if (zain != null) {
                com.zainai.data.ZainSavedData data = com.zainai.data.ZainSavedData.get(player.serverLevel());
                if (data.getOwnerUuid() == null) {
                    zain.setOwner(player);
                }
                if (C2SZainCommandPacket.hasControlPermission(player, data)) {
                    zain.syncSnapshotToOwner();
                } else {
                    ModNetwork.CHANNEL.send(
                        net.minecraftforge.network.PacketDistributor.PLAYER.with(() -> player),
                        S2CZainSyncPacket.fromEntity(zain, data)
                    );
                }
            }
        });
        ctx.setPacketHandled(true);
    }
}
