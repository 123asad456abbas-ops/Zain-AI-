package com.zainai.client;

import com.zainai.entity.ZainEmote;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;

/**
 * Animated humanoid model for Zain with realistic walking, combat arm swing,
 * head tracking, mood posture, speaking cadence, and expressive player-style emotes.
 */
public class ZainModel extends HumanoidModel<ZainEntity> {
    public ZainModel(ModelPart root) {
        super(root);
    }

    @Override
    public void setupAnim(
        ZainEntity entity,
        float limbSwing,
        float limbSwingAmount,
        float ageInTicks,
        float netHeadYaw,
        float headPitch
    ) {
        // Real action-linked crouching posture before parent animation computes offsets
        this.crouching = entity.isShiftKeyDown();
        this.riding = entity.isPassenger() || entity.getActiveEmote() == ZainEmote.SIT_REST;
        super.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);

        // Player-like swimming, climbing, jumping, and sprinting motion
        if (entity.isInWater() && !entity.onGround()) {
            float stroke = (float) Math.sin(ageInTicks * 0.28F);
            this.rightArm.xRot = -1.75F + stroke * 0.75F;
            this.leftArm.xRot = -1.75F - stroke * 0.75F;
            this.rightLeg.xRot = stroke * 0.45F;
            this.leftLeg.xRot = -stroke * 0.45F;
        } else if (entity.onClimbable()) {
            float climb = (float) Math.sin(ageInTicks * 0.45F);
            this.rightArm.xRot = -1.45F + climb * 0.55F;
            this.leftArm.xRot = -1.45F - climb * 0.55F;
            this.rightLeg.xRot = -climb * 0.5F;
            this.leftLeg.xRot = climb * 0.5F;
        } else if (!entity.onGround() && !entity.isPassenger()) {
            // Natural mid-air jump / landing pose
            this.rightLeg.xRot = -0.35F;
            this.leftLeg.xRot = 0.28F;
            this.rightArm.zRot += 0.14F;
            this.leftArm.zRot -= 0.14F;
        } else if (entity.isSprinting() && limbSwingAmount > 0.2F) {
            this.body.xRot += 0.08F;
            this.head.xRot += 0.04F;
        }

        ZainMood mood = entity.getMood();
        ZainEmote emote = entity.getActiveEmote();

        // Subtle mood-driven posture
        if (mood == ZainMood.TIRED) {
            this.head.xRot += 0.22F;
            this.rightArm.xRot *= 0.65F;
            this.leftArm.xRot *= 0.65F;
        } else if (mood == ZainMood.PROUD) {
            this.head.xRot -= 0.08F;
        } else if (mood == ZainMood.WORRIED || mood == ZainMood.CAUTIOUS) {
            this.head.yRot += (float) Math.sin(ageInTicks * 0.14F) * 0.08F;
        }

        // Expressive speaking cadence when live voice playback is active
        if (entity.isSpeaking()) {
            this.head.xRot += (float) Math.sin(ageInTicks * 0.45F) * 0.06F;
            this.rightArm.xRot -= 0.18F + (float) Math.sin(ageInTicks * 0.35F) * 0.08F;
        }

        // Subtle breathing & natural shield-blocking pose when using an item
        if (!entity.isUsingItem() && limbSwingAmount < 0.05F && !entity.isInWater()) {
            this.rightArm.zRot += (float) Math.cos(ageInTicks * 0.09F) * 0.03F + 0.03F;
            this.leftArm.zRot -= (float) Math.cos(ageInTicks * 0.09F) * 0.03F + 0.03F;
        }
        if (entity.isUsingItem() && entity.getOffhandItem().getItem() instanceof net.minecraft.world.item.ShieldItem) {
            this.leftArm.xRot = -1.05F;
            this.leftArm.yRot = 0.42F;
        }

        // Player-style body-language emotes
        switch (emote) {
            case WAVE -> {
                this.rightArm.xRot = -2.35F;
                this.rightArm.zRot = 0.25F + (float) Math.sin(ageInTicks * 0.65F) * 0.38F;
            }
            case CELEBRATE -> {
                float bounce = (float) Math.sin(ageInTicks * 0.7F) * 0.25F;
                this.rightArm.xRot = -2.65F + bounce;
                this.leftArm.xRot = -2.65F - bounce;
                this.rightArm.zRot = 0.22F;
                this.leftArm.zRot = -0.22F;
                this.head.xRot -= 0.15F;
            }
            case NOD -> this.head.xRot += (float) Math.sin(ageInTicks * 0.6F) * 0.26F;
            case SHAKE_HEAD -> this.head.yRot += (float) Math.sin(ageInTicks * 0.7F) * 0.34F;
            case SHY -> {
                this.head.zRot = 0.12F;
                this.head.xRot += 0.12F;
                this.rightArm.zRot = -0.18F;
                this.leftArm.zRot = 0.18F;
            }
            case SNEAK_GUARD -> {
                this.head.xRot += 0.1F;
                this.leftArm.xRot = -0.95F;
                this.leftArm.yRot = 0.35F;
            }
            case EAT -> {
                this.rightArm.xRot = -1.35F + (float) Math.sin(ageInTicks * 0.9F) * 0.16F;
                this.rightArm.yRot = -0.35F;
                this.head.xRot += 0.18F;
            }
            case SIT_REST -> {
                this.rightLeg.xRot = -1.38F;
                this.leftLeg.xRot = -1.38F;
                this.rightLeg.yRot = 0.22F;
                this.leftLeg.yRot = -0.22F;
                this.rightArm.xRot = -0.58F + (float) Math.sin(ageInTicks * 0.08F) * 0.05F;
                this.leftArm.xRot = -0.52F - (float) Math.sin(ageInTicks * 0.08F) * 0.05F;
                this.head.xRot += 0.06F + (float) Math.sin(ageInTicks * 0.06F) * 0.04F;
            }
            case THINK -> {
                this.head.zRot = -0.14F;
                this.head.xRot += 0.10F + (float) Math.sin(ageInTicks * 0.12F) * 0.05F;
                this.rightArm.xRot = -1.55F;
                this.rightArm.yRot = -0.38F;
                this.leftArm.xRot = -0.35F;
            }
            default -> {}
        }
    }
}

