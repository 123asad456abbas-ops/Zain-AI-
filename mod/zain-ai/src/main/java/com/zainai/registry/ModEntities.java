package com.zainai.registry;

import com.zainai.ZainAiMod;
import com.zainai.entity.ZainEntity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Registers the real Zain AI companion entity and its Forge attributes.
 */
@Mod.EventBusSubscriber(modid = ZainAiMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class ModEntities {
    public static final DeferredRegister<EntityType<?>> ENTITIES =
        DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, ZainAiMod.MOD_ID);

    public static final RegistryObject<EntityType<ZainEntity>> ZAIN = ENTITIES.register("zain",
        () -> EntityType.Builder.of(ZainEntity::new, MobCategory.CREATURE)
            .sized(0.6F, 1.8F)
            .clientTrackingRange(10)
            .updateInterval(2)
            .canSpawnFarFromPlayer()
            .build(ZainAiMod.MOD_ID + ":zain"));

    private ModEntities() {}

    @SubscribeEvent
    public static void onAttributeCreate(EntityAttributeCreationEvent event) {
        event.put(ZAIN.get(), ZainEntity.createAttributes().build());
    }
}
