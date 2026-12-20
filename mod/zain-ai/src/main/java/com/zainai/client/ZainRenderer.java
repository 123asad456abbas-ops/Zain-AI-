package com.zainai.client;

import com.zainai.ZainAiMod;
import com.zainai.entity.ZainEntity;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.resources.ResourceLocation;

/**
 * Renders Zain with custom skin texture, held tools/weapons/shield, and equipped armor.
 */
public class ZainRenderer extends HumanoidMobRenderer<ZainEntity, ZainModel> {
    private static final ResourceLocation TEXTURE =
        new ResourceLocation(ZainAiMod.MOD_ID, "textures/entity/zain.png");

    public ZainRenderer(EntityRendererProvider.Context context) {
        super(context, new ZainModel(context.bakeLayer(ModelLayers.PLAYER)), 0.5F);
        this.addLayer(new HumanoidArmorLayer<>(
            this,
            new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
            new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
            context.getModelManager()
        ));
    }

    @Override
    public ResourceLocation getTextureLocation(ZainEntity entity) {
        return TEXTURE;
    }
}
