package com.zainai.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.zainai.ZainAiMod;
import com.zainai.registry.ModEntities;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/**
 * Client-side registrations: entity renderer, HUD overlay, and keybinds (Z = GUI, V = Mic toggle).
 */
public final class ClientSetup {
    public static final KeyMapping OPEN_GUI_KEY = new KeyMapping(
        "key.zainai.open_gui",
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_Z,
        "key.categories.zainai"
    );

    public static final KeyMapping VOICE_MIC_KEY = new KeyMapping(
        "key.zainai.push_to_talk",
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_V,
        "key.categories.zainai"
    );

    public static final KeyMapping OPEN_AREA_PRESETS_KEY = new KeyMapping(
        "key.zainai.open_presets",
        InputConstants.Type.KEYSYM,
        GLFW.GLFW_KEY_B,
        "key.categories.zainai"
    );

    private ClientSetup() {}

    @Mod.EventBusSubscriber(modid = ZainAiMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class ModBusEvents {
        @SubscribeEvent
        public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
            event.registerEntityRenderer(ModEntities.ZAIN.get(), ZainRenderer::new);
        }

        @SubscribeEvent
        public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
            event.register(OPEN_GUI_KEY);
            event.register(VOICE_MIC_KEY);
            event.register(OPEN_AREA_PRESETS_KEY);
        }

        @SubscribeEvent
        public static void onRegisterOverlays(RegisterGuiOverlaysEvent event) {
            event.registerAboveAll("zain_hud", ZainHudOverlay.INSTANCE);
        }

        @SubscribeEvent
        public static void onClientSetup(net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent event) {
            event.enqueueWork(() -> net.minecraft.client.gui.screens.MenuScreens.register(
                com.zainai.registry.ModMenus.ZAIN_BACKPACK.get(),
                ZainBackpackScreen::new
            ));
        }
    }

    @Mod.EventBusSubscriber(modid = ZainAiMod.MOD_ID, value = Dist.CLIENT)
    public static final class ForgeBusEvents {
        @SubscribeEvent
        public static void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null) return;
            while (OPEN_GUI_KEY.consumeClick()) {
                mc.setScreen(new ZainScreen());
            }
            while (OPEN_AREA_PRESETS_KEY.consumeClick()) {
                com.zainai.network.ModNetwork.CHANNEL.sendToServer(
                    new com.zainai.network.C2SAreaPresetActionPacket(
                        com.zainai.network.C2SAreaPresetActionPacket.Action.REQUEST_SYNC, "", ""));
                mc.setScreen(new BuilderPresetsScreen());
            }
            if (ClientZainCache.isPushToTalkMode()) {
                boolean held = VOICE_MIC_KEY.isDown();
                ClientZainCache.setPushToTalkHeld(held);
                if (held && !ClientZainCache.getLiveClient().getCapture().isRunning()) {
                    ClientZainCache.connectVoiceSession();
                }
                while (VOICE_MIC_KEY.consumeClick()) {} // drain click queue
            } else {
                while (VOICE_MIC_KEY.consumeClick()) {
                    ClientZainCache.toggleMuteOrStartVoice();
                }
            }
        }

        @SubscribeEvent
        public static void onClientLogout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
            ClientZainCache.onWorldDisconnect();
        }
    }
}
