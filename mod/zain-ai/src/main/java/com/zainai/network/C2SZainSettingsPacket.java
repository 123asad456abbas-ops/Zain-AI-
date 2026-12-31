package com.zainai.network;

import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Syncs client-side preferences (language mode: en / roman_urdu / ur) to Zain's persistent world data.
 */
public final class C2SZainSettingsPacket {
    private final String languagePreference;

    public C2SZainSettingsPacket(String languagePreference) {
        this.languagePreference = languagePreference == null ? "roman_urdu" : languagePreference;
    }

    public static void encode(C2SZainSettingsPacket msg, FriendlyByteBuf buf) {
        buf.writeUtf(msg.languagePreference, 32);
    }

    public static C2SZainSettingsPacket decode(FriendlyByteBuf buf) {
        return new C2SZainSettingsPacket(buf.readUtf(32));
    }

    public static void handle(C2SZainSettingsPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;
            ZainSavedData data = ZainSavedData.get(player.serverLevel());
            if (!C2SZainCommandPacket.hasControlPermission(player, data)) {
                player.displayClientMessage(
                    net.minecraft.network.chat.Component.literal("§c[Zain] §fOnly the companion owner can change Zain settings."),
                    false
                );
                return;
            }
            data.setLanguagePreference(msg.languagePreference);
            ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
            if (zain != null) zain.syncSnapshotToOwner();
        });
        ctx.setPacketHandled(true);
    }
}
