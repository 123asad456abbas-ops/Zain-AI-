package com.zainai.registry;

import com.zainai.ZainAiMod;
import com.zainai.item.CompanionHornItem;
import com.zainai.item.ZainBuilderWandItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraftforge.common.ForgeSpawnEggItem;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Registers Zain AI items (Spawn Egg & Recall Horn) and adds them to Creative tabs.
 */
@Mod.EventBusSubscriber(modid = ZainAiMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class ModItems {
    public static final DeferredRegister<Item> ITEMS =
        DeferredRegister.create(ForgeRegistries.ITEMS, ZainAiMod.MOD_ID);

    public static final RegistryObject<Item> ZAIN_SPAWN_EGG = ITEMS.register("zain_spawn_egg",
        () -> new ForgeSpawnEggItem(ModEntities.ZAIN, 0x2F6F5E, 0xE6B84C, new Item.Properties()));

    public static final RegistryObject<Item> COMPANION_HORN = ITEMS.register("companion_horn",
        () -> new CompanionHornItem(new Item.Properties().stacksTo(1)));

    public static final RegistryObject<Item> BUILDER_WAND = ITEMS.register("builder_wand",
        () -> new ZainBuilderWandItem(new Item.Properties().stacksTo(1)));

    private ModItems() {}

    @SubscribeEvent
    public static void onCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.SPAWN_EGGS) {
            event.accept(ZAIN_SPAWN_EGG);
        }
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(COMPANION_HORN);
            event.accept(BUILDER_WAND);
        }
    }
}
