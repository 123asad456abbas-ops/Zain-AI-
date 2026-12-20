package com.zainai.network;

import com.zainai.entity.ZainEntity;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Syncs real-time Gemini Live voice playback state so Zain's head-bob speaking animation runs in-world.
 */
public final class C2SZainSpeakingPacket {
    private final boolean speaking;

    public C2SZainSpeakingPacket(boolean speaking) {
        this.speaking = speaking;
    }

    public static void encode(C2SZainSpeakingPacket msg, FriendlyByteBuf buf) {
        buf.writeBoolean(msg.speaking);
    }

    public static C2SZainSpeakingPacket decode(FriendlyByteBuf buf) {
        return new C2SZainSpeakingPacket(buf.readBoolean());
    }

    public static void handle(C2SZainSpeakingPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;
            ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
            if (zain != null) {
                zain.setSpeaking(msg.speaking);
            }
        });
        ctx.setPacketHandled(true);
    }
}
