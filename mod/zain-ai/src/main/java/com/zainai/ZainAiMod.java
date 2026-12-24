package com.zainai;

import com.mojang.logging.LogUtils;
import com.zainai.config.ZainConfig;
import com.zainai.network.ModNetwork;
import com.zainai.registry.ModEntities;
import com.zainai.registry.ModItems;
import com.zainai.registry.ModMenus;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;

/**
 * Main entry point for the standalone Zain AI Minecraft Forge 1.20.1 mod.
 */
@Mod(ZainAiMod.MOD_ID)
public class ZainAiMod {
    public static final String MOD_ID = "zainai";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ZainAiMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        ModEntities.ENTITIES.register(modBus);
        ModItems.ITEMS.register(modBus);
        ModMenus.MENUS.register(modBus);
        modBus.addListener(this::commonSetup);

        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, ZainConfig.COMMON_SPEC);
        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, ZainConfig.CLIENT_SPEC);
        LOGGER.info("Zain AI by TracerGaming initialized (Forge 1.20.1 / Java 17).");
    }

    private void commonSetup(final FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            ModNetwork.register();
            net.minecraftforge.common.world.ForgeChunkManager.setForcedChunkLoadingCallback(
                MOD_ID,
                (level, ticketHelper) -> {
                    if (!ZainConfig.COMMON.keepZainChunkLoaded.get()) {
                        new java.util.ArrayList<>(ticketHelper.getEntityTickets().keySet())
                            .forEach(ticketHelper::removeAllTickets);
                    }
                }
            );
        });
    }
}
