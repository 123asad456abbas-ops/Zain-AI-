package com.zainai.event;

import com.zainai.ZainAiMod;
import com.zainai.data.ZainSavedData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Watches player edits to blocks recently placed by Zain so Zain genuinely learns
 * the player's material preferences (e.g., swapping oak planks to spruce planks).
 */
@Mod.EventBusSubscriber(modid = ZainAiMod.MOD_ID)
public final class BuildCorrectionEvents {
    private BuildCorrectionEvents() {}

    @SubscribeEvent
    public static void onBlockPlace(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getLevel() instanceof ServerLevel sl)) return;
        if (!(event.getEntity() instanceof ServerPlayer)) return;
        BlockPos pos = event.getPos();
        ZainSavedData data = ZainSavedData.get(sl);
        String original = data.getOriginalBuiltBlock(pos);
        if (original == null) return;

        BlockState newState = event.getPlacedBlock();
        String replacement = BuiltInRegistries.BLOCK.getKey(newState.getBlock()).toString();
        if (!original.equals(replacement) && !"minecraft:air".equals(replacement)) {
            data.learnMaterialCorrection(original, replacement);
        }
    }
}
