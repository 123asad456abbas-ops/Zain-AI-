package com.zainai.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.zainai.ZainAiMod;
import com.zainai.entity.ZainEmote;
import com.zainai.entity.ZainEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

/**
 * Renders Zain with custom skin texture, held tools/weapons/shield, equipped armor,
 * and a lightweight overhead emote/status badge visible within 24 blocks.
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
        return ZainCustomSkinManager.getActiveTexture(TEXTURE);
    }

    @Override
    public void render(ZainEntity entity, float entityYaw, float partialTick, PoseStack poseStack, MultiBufferSource buffer, int packedLight) {
        super.render(entity, entityYaw, partialTick, poseStack, buffer, packedLight);
        String badge = pickOverheadBadge(entity);
        if (badge == null || !entity.isAlive()) return;
        double distSq = this.entityRenderDispatcher.distanceToSqr(entity);
        if (distSq > 24.0 * 24.0) return;

        poseStack.pushPose();
        float yOffset = entity.getBbHeight() + (entity.hasCustomName() ? 0.78F : 0.52F);
        poseStack.translate(0.0F, yOffset, 0.0F);
        poseStack.mulPose(this.entityRenderDispatcher.cameraOrientation());
        poseStack.scale(-0.025F, -0.025F, 0.025F);

        Matrix4f matrix = poseStack.last().pose();
        Font font = this.getFont();
        Component text = Component.literal(badge);
        float halfW = (float) (-font.width(text) / 2);
        int bgColor = (int) (Minecraft.getInstance().options.getBackgroundOpacity(0.35F) * 255.0F) << 24;
        font.drawInBatch(text, halfW, 0.0F, 0xFFFFFFFF, false, matrix, buffer, Font.DisplayMode.NORMAL, bgColor, packedLight);
        poseStack.popPose();
    }

    private static String pickOverheadBadge(ZainEntity entity) {
        ZainEmote emote = entity.getActiveEmote();
        if (emote != null && emote != ZainEmote.NONE) {
            return switch (emote) {
                case CELEBRATE -> "§a* Yay! *";
                case WAVE, CROUCH_GREET -> "§e* Hi! *";
                case SIT_REST -> "§bZzz";
                case THINK -> "§f...";
                case SHY -> "§d<3";
                case SNEAK_GUARD -> "§c[!]";
                case EAT -> "§6+Food";
                case NOD -> "§aOK";
                case SHAKE_HEAD -> "§cNo";
                default -> null;
            };
        }
        float maxHp = Math.max(1.0F, entity.getMaxHealth());
        if (entity.getHealth() / maxHp < 0.35F) {
            return "§c[LOW HP]";
        }
        return null;
    }
}
