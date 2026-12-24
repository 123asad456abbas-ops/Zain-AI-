package com.zainai.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public final class S2CZainChatMessagePacket {
    public final String speaker;
    public final String message;
    public final String mood;
    public final String language;

    public S2CZainChatMessagePacket(String speaker, String message, String mood, String language) {
        this.speaker = speaker == null ? "Zain" : speaker;
        this.message = message == null ? "" : message;
        this.mood = mood == null ? "CHEERFUL" : mood;
        this.language = language == null ? "en" : language;
    }

    public static void encode(S2CZainChatMessagePacket msg, FriendlyByteBuf buf) {
        buf.writeUtf(msg.speaker, 32);
        buf.writeUtf(msg.message, 512);
        buf.writeUtf(msg.mood, 32);
        buf.writeUtf(msg.language, 16);
    }

    public static S2CZainChatMessagePacket decode(FriendlyByteBuf buf) {
        return new S2CZainChatMessagePacket(buf.readUtf(32), buf.readUtf(512), buf.readUtf(32), buf.readUtf(16));
    }

    public static void handle(S2CZainChatMessagePacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
            com.zainai.client.ClientPacketHandler.handleChat(msg)
        ));
        ctx.setPacketHandled(true);
    }
}
