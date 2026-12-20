package com.zainai.registry;

import com.zainai.ZainAiMod;
import com.zainai.menu.ZainBackpackMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Registers Forge container menus (Zain's 27-slot backpack).
 */
public final class ModMenus {
    public static final DeferredRegister<MenuType<?>> MENUS =
        DeferredRegister.create(ForgeRegistries.MENU_TYPES, ZainAiMod.MOD_ID);

    public static final RegistryObject<MenuType<ZainBackpackMenu>> ZAIN_BACKPACK =
        MENUS.register("zain_backpack", () -> IForgeMenuType.create(ZainBackpackMenu::new));

    private ModMenus() {}
}
