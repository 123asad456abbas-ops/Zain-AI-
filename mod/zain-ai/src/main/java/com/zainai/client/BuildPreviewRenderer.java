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
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;

        BuildPlan plan = ClientZainCache.activeBuildPlan;
        String currentDim = mc.level.dimension().location().toString();
        boolean drawPlan = plan != null && plan.isPreviewEnabled() && !plan.isComplete()
            && currentDim.equals(plan.getDimensionId());
        boolean drawArea = (ClientZainCache.hasAreaPos1 || ClientZainCache.hasAreaPos2)
            && currentDim.equals(ClientZainCache.areaDimension);
        boolean drawHighlight = ClientZainCache.hasAreaHighlight
            && ClientZainCache.areaHighlightExpiresAtMs > System.currentTimeMillis()
            && currentDim.equals(ClientZainCache.areaHighlightDim);

        if (!drawPlan && !drawArea && !drawHighlight) return;

        PoseStack poseStack = event.getPoseStack();
        Vec3 cam = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer lineBuffer = buffers.getBuffer(RenderType.lines());

        poseStack.pushPose();
        poseStack.translate(-cam.x, -cam.y, -cam.z);

        if (drawPlan) {
            boolean approved = plan.isApproved();
            float r = approved ? 0.25F : 0.96F;
            float g = approved ? 0.85F : 0.65F;
            float b = approved ? 0.55F : 0.22F;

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
        }

        if (drawArea) {
            // Cyan marker for Position 1
            if (ClientZainCache.hasAreaPos1) {
                AABB p1Box = new AABB(ClientZainCache.areaPos1).inflate(0.025);
                LevelRenderer.renderLineBox(poseStack, lineBuffer, p1Box, 0.15F, 0.90F, 1.00F, 0.95F);
            }
            // Gold marker for Position 2
            if (ClientZainCache.hasAreaPos2) {
                AABB p2Box = new AABB(ClientZainCache.areaPos2).inflate(0.025);
                LevelRenderer.renderLineBox(poseStack, lineBuffer, p2Box, 1.00F, 0.72F, 0.15F, 0.95F);
            }
            // Full exact bounding box when both corners are selected
            if (ClientZainCache.hasAreaPos1 && ClientZainCache.hasAreaPos2) {
                BlockPos a = ClientZainCache.areaPos1;
                BlockPos b = ClientZainCache.areaPos2;
                double minX = Math.min(a.getX(), b.getX());
                double minY = Math.min(a.getY(), b.getY());
                double minZ = Math.min(a.getZ(), b.getZ());
                double maxX = Math.max(a.getX(), b.getX()) + 1.0;
                double maxY = Math.max(a.getY(), b.getY()) + 1.0;
                double maxZ = Math.max(a.getZ(), b.getZ()) + 1.0;
                AABB region = new AABB(minX, minY, minZ, maxX, maxY, maxZ).inflate(0.01);

                float ar = 0.35F, ag = 0.78F, ab = 1.00F; // Sky blue = idle selection
                if (ClientZainCache.hasAreaTask) {
                    if (ClientZainCache.areaHasProtectedOverlap) {
                        ar = 0.98F; ag = 0.25F; ab = 0.25F; // Red = overlaps protected structure
                    } else if ("ACTIVE".equals(ClientZainCache.areaTaskStatus)) {
                        ar = 0.22F; ag = 0.92F; ab = 0.55F; // Emerald = executing
                    } else if ("PAUSED".equals(ClientZainCache.areaTaskStatus)) {
                        ar = 0.75F; ag = 0.45F; ab = 0.98F; // Purple = paused
                    } else if (ClientZainCache.areaRequiresConfirm) {
                        ar = 0.98F; ag = 0.72F; ab = 0.18F; // Amber = awaiting confirm
                    }
                }
                LevelRenderer.renderLineBox(poseStack, lineBuffer, region, ar, ag, ab, 0.90F);
            }
        }

        if (drawHighlight) {
            BlockPos hMin = ClientZainCache.areaHighlightMin;
            BlockPos hMax = ClientZainCache.areaHighlightMax;
            AABB hlBox = new AABB(
                hMin.getX(), hMin.getY(), hMin.getZ(),
                hMax.getX() + 1.0, hMax.getY() + 1.0, hMax.getZ() + 1.0
            ).inflate(0.035);
            float pulse = 0.55F + 0.40F * (float) Math.sin((System.currentTimeMillis() % 1000L) / 1000.0 * Math.PI * 2.0);
            int rgb = ClientZainCache.areaHighlightProtected ? 0xEF4444 : ClientZainCache.areaHighlightColorHex;
            float hr = ((rgb >> 16) & 0xFF) / 255.0F;
            float hg = ((rgb >> 8) & 0xFF) / 255.0F;
            float hb = (rgb & 0xFF) / 255.0F;
            LevelRenderer.renderLineBox(poseStack, lineBuffer, hlBox, hr, hg, hb, pulse);
        }

        poseStack.popPose();
        buffers.endBatch(RenderType.lines());

        // Floating 3D world labels (camera-facing) above active selection / highlighted preset
        if (drawArea && ClientZainCache.hasAreaPos1 && ClientZainCache.hasAreaPos2) {
            BlockPos a = ClientZainCache.areaPos1;
            BlockPos b = ClientZainCache.areaPos2;
            double cx = (Math.min(a.getX(), b.getX()) + Math.max(a.getX(), b.getX()) + 1.0) * 0.5;
            double cy = Math.max(a.getY(), b.getY()) + 1.65;
            double cz = (Math.min(a.getZ(), b.getZ()) + Math.max(a.getZ(), b.getZ()) + 1.0) * 0.5;
            int w = Math.abs(a.getX() - b.getX()) + 1;
            int h = Math.abs(a.getY() - b.getY()) + 1;
            int l = Math.abs(a.getZ() - b.getZ()) + 1;
            String label = !ClientZainCache.activeAreaPresetName.isBlank()
                ? (ClientZainCache.activeAreaPresetName + (ClientZainCache.activeAreaPresetProtected ? " [P]" : "") + " " + w + "x" + h + "x" + l)
                : ("Selection " + w + "x" + h + "x" + l);
            int color = ClientZainCache.activeAreaPresetProtected ? 0xFFFF7A7A : 0xFFBAE6FD;
            renderFloatingLabel(mc, event, buffers, cx, cy, cz, label, color);
        }
        if (drawHighlight && !ClientZainCache.areaHighlightName.isBlank()) {
            boolean sameAsActive = drawArea && ClientZainCache.hasAreaPos1 && ClientZainCache.hasAreaPos2
                && ClientZainCache.areaHighlightName.equalsIgnoreCase(ClientZainCache.activeAreaPresetName);
            if (!sameAsActive) {
                BlockPos hMin = ClientZainCache.areaHighlightMin;
                BlockPos hMax = ClientZainCache.areaHighlightMax;
                double cx = (hMin.getX() + hMax.getX() + 1.0) * 0.5;
                double cy = hMax.getY() + 1.65;
                double cz = (hMin.getZ() + hMax.getZ() + 1.0) * 0.5;
                String hlLabel = ClientZainCache.areaHighlightName + (ClientZainCache.areaHighlightProtected ? " [PROTECTED]" : "");
                int hlColor = ClientZainCache.areaHighlightProtected ? 0xFFFF6B6B : (0xFF000000 | (ClientZainCache.areaHighlightColorHex & 0xFFFFFF));
                renderFloatingLabel(mc, event, buffers, cx, cy, cz, hlLabel, hlColor);
            }
        }
        buffers.endBatch();
    }

    private static void renderFloatingLabel(
        Minecraft mc,
        RenderLevelStageEvent event,
        MultiBufferSource.BufferSource buffers,
        double wx, double wy, double wz,
        String text,
        int textColor
    ) {
        Vec3 cam = event.getCamera().getPosition();
        double distSq = cam.distanceToSqr(wx, wy, wz);
        if (distSq > 96.0 * 96.0) return;

        PoseStack ps = event.getPoseStack();
        ps.pushPose();
        ps.translate(wx - cam.x, wy - cam.y, wz - cam.z);
        ps.mulPose(event.getCamera().rotation());
        float scale = Math.max(0.025F, Math.min(0.08F, (float) Math.sqrt(distSq) * 0.0028F + 0.022F));
        ps.scale(-scale, -scale, scale);

        float halfW = -mc.font.width(text) * 0.5F;
        mc.font.drawInBatch(
            text, halfW, 0.0F, textColor, false,
            ps.last().pose(), buffers,
            net.minecraft.client.gui.Font.DisplayMode.SEE_THROUGH,
            0x66000000, 0xF000F0
        );
        ps.popPose();
    }
}
