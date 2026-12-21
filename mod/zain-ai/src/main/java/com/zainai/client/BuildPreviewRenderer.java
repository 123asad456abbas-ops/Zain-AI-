package com.zainai.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.zainai.ZainAiMod;
import com.zainai.building.BuildPlan;
import com.zainai.building.BuildStep;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Renders a crisp 3D translucent wireframe preview in-world for active/pending BuildPlans
 * so the player sees exact placement & footprint before approving large constructions.
 * Amber outline = awaiting player approval; Emerald outline = approved & building.
 */
@Mod.EventBusSubscriber(modid = ZainAiMod.MOD_ID, value = Dist.CLIENT)
public final class BuildPreviewRenderer {
    private BuildPreviewRenderer() {}

    @SubscribeEvent
    public static void onRenderWorld(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        BuildPlan plan = ClientZainCache.activeBuildPlan;
        if (plan == null || !plan.isPreviewEnabled() || plan.isComplete()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (!mc.level.dimension().location().toString().equals(plan.getDimensionId())) return;

        PoseStack poseStack = event.getPoseStack();
        Vec3 cam = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer lineBuffer = buffers.getBuffer(RenderType.lines());

        boolean approved = plan.isApproved();
        float r = approved ? 0.25F : 0.96F;
        float g = approved ? 0.85F : 0.65F;
        float b = approved ? 0.55F : 0.22F;

        poseStack.pushPose();
        poseStack.translate(-cam.x, -cam.y, -cam.z);

        // Render up to 160 remaining block outlines color-coded by role
        int rendered = 0;
        for (int i = plan.getCurrentIndex(); i < plan.getSteps().size() && rendered < 160; i++) {
            BuildStep step = plan.getSteps().get(i);
            BlockPos pos = plan.getOrigin().offset(step.getDx(), step.getDy(), step.getDz());
            AABB box = new AABB(pos).inflate(0.005);

            float br = r, bg = g, bb = b;
            String id = step.getBlockId();
            if (step.isRequiresClearing() || "minecraft:air".equals(id)) {
                br = 0.96F; bg = 0.25F; bb = 0.25F; // Red = clear/destroy
            } else if (id.contains("door") || id.contains("glass") || id.contains("pane")) {
                br = 0.22F; bg = 0.85F; bb = 0.96F; // Cyan = doors & windows
            }
            LevelRenderer.renderLineBox(poseStack, lineBuffer, box, br, bg, bb, 0.78F);
            rendered++;
        }

        poseStack.popPose();
        buffers.endBatch(RenderType.lines());
    }
}
