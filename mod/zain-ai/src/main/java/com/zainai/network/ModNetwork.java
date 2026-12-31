package com.zainai.network;

import com.zainai.ZainAiMod;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;

/**
 * Forge SimpleChannel networking registry for Zain AI.
 */
public final class ModNetwork {
    private static final String PROTOCOL = "1";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        new ResourceLocation(ZainAiMod.MOD_ID, "main"),
        () -> PROTOCOL,
        PROTOCOL::equals,
        PROTOCOL::equals
    );

    private ModNetwork() {}

    public static void register() {
        int id = 0;
        CHANNEL.registerMessage(id++, C2SZainCommandPacket.class,
            C2SZainCommandPacket::encode, C2SZainCommandPacket::decode,
            C2SZainCommandPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(id++, C2SZainChatPacket.class,
            C2SZainChatPacket::encode, C2SZainChatPacket::decode,
            C2SZainChatPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(id++, C2SZainBuildActionPacket.class,
            C2SZainBuildActionPacket::encode, C2SZainBuildActionPacket::decode,
            C2SZainBuildActionPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(id++, C2SZainSubmitPlanPacket.class,
            C2SZainSubmitPlanPacket::encode, C2SZainSubmitPlanPacket::decode,
            C2SZainSubmitPlanPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(id++, C2SRequestSyncPacket.class,
            C2SRequestSyncPacket::encode, C2SRequestSyncPacket::decode,
            C2SRequestSyncPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(id++, C2SZainSettingsPacket.class,
            C2SZainSettingsPacket::encode, C2SZainSettingsPacket::decode,
            C2SZainSettingsPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(id++, C2SZainSpeakingPacket.class,
            C2SZainSpeakingPacket::encode, C2SZainSpeakingPacket::decode,
            C2SZainSpeakingPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(id++, S2CZainSyncPacket.class,
            S2CZainSyncPacket::encode, S2CZainSyncPacket::decode,
            S2CZainSyncPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(id++, S2CZainChatMessagePacket.class,
            S2CZainChatMessagePacket::encode, S2CZainChatMessagePacket::decode,
            S2CZainChatMessagePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(id++, S2COpenZainScreenPacket.class,
            S2COpenZainScreenPacket::encode, S2COpenZainScreenPacket::decode,
            S2COpenZainScreenPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(id++, S2CAreaStatePacket.class,
            S2CAreaStatePacket::encode, S2CAreaStatePacket::decode,
            S2CAreaStatePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(id++, C2SAreaPresetActionPacket.class,
            C2SAreaPresetActionPacket::encode, C2SAreaPresetActionPacket::decode,
            C2SAreaPresetActionPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(id++, C2SRequestDashboardPacket.class,
            C2SRequestDashboardPacket::encode, C2SRequestDashboardPacket::decode,
            C2SRequestDashboardPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));

        CHANNEL.registerMessage(id++, S2CDashboardDataPacket.class,
            S2CDashboardDataPacket::encode, S2CDashboardDataPacket::decode,
            S2CDashboardDataPacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));

        CHANNEL.registerMessage(id++, C2SDashboardActionPacket.class,
            C2SDashboardActionPacket::encode, C2SDashboardActionPacket::decode,
            C2SDashboardActionPacket::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }
}
