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
        super.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);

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
            default -> {}
        }
    }
}

