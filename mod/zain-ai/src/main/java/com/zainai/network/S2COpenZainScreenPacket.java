package com.zainai.network;

import com.zainai.client.ClientPacketHandler;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public final class S2COpenZainScreenPacket {
    public S2COpenZainScreenPacket() {}

    public static void encode(S2COpenZainScreenPacket msg, FriendlyByteBuf buf) {}

    public static S2COpenZainScreenPacket decode(FriendlyByteBuf buf) {
        return new S2COpenZainScreenPacket();
    }

    public static void handle(S2COpenZainScreenPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
            ClientPacketHandler.handleOpenScreen()
        ));
        ctx.setPacketHandled(true);
    }
}
