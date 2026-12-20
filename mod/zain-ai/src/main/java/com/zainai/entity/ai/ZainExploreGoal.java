package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.MemoryEntry;
import com.zainai.data.SkillType;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;

/**
 * Exploration goal: roams safely to scout caves, villages, and terrain,
 * places torches in dark spots using real backpack torches, records landmarks
 * to persistent memory, and awards Exploration XP.
 */
public class ZainExploreGoal extends Goal {
    private final ZainEntity zain;
    private int wanderCooldown = 0;
    private int villageCheckCooldown = 0;
    private int torchCooldown = 0;

    public ZainExploreGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        return zain.getZainState() == ZainState.EXPLORE;
    }

    @Override
    public void start() {
        zain.setMood(ZainMood.CURIOUS);
        zain.setCurrentTask("Exploring nearby surroundings");
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;

        // Place torch in dark caves/areas
        if (torchCooldown > 0) torchCooldown--;
        BlockPos pos = zain.blockPosition();
        if (torchCooldown == 0 && sl.getBrightness(LightLayer.BLOCK, pos) <= 4 && sl.getBrightness(LightLayer.SKY, pos) <= 6) {
            if (sl.isEmptyBlock(pos) && sl.getBlockState(pos.below()).isSolidRender(sl, pos.below())
                && ZainInventoryManager.consumeItem(zain.getBackpack(), Items.TORCH, 1)) {
                sl.setBlockAndUpdate(pos, Blocks.TORCH.defaultBlockState());
                torchCooldown = 80;
                zain.awardSkillXp(SkillType.EXPLORATION, 6, "lit dark area with torch");
            }
        }

        // Check for nearby village occasionally (lightweight for low-end PCs)
        if (villageCheckCooldown > 0) {
            villageCheckCooldown--;
        } else {
            villageCheckCooldown = 400;
            BlockPos village = sl.findNearestMapStructure(StructureTags.VILLAGE, pos, 24, false);
            if (village != null && village.distSqr(pos) < 160 * 160) {
                ZainSavedData data = ZainSavedData.get(sl);
                if (!data.getLandmarks().containsKey("village")) {
                    data.setLandmark("village", village);
                    data.addMemory(MemoryEntry.Category.LANDMARK, "Discovered a village near " + village.toShortString());
                    zain.awardSkillXp(SkillType.EXPLORATION, 35, "discovered a village");
                    zain.addFriendship(10);
                    zain.sendLocalizedToOwner(
                        "Oye! Wahan ek village hai: " + village.toShortString() + "!",
                        "Hey! There's a village around " + village.toShortString() + "!",
                        "وہاں ایک گاؤں ہے: " + village.toShortString() + "!",
                        ZainMood.CURIOUS
                    );
                }
            }
        }

        if (wanderCooldown > 0) {
            wanderCooldown--;
            return;
        }

        int range = Math.min(20, 10 + zain.getSkills().explorationBonusRadius() / 2);
        Vec3 dest = DefaultRandomPos.getPos(zain, range, 5);
        if (dest != null) {
            zain.getNavigation().moveTo(dest.x, dest.y, dest.z, 1.05D);
            wanderCooldown = Math.max(50, ZainConfig.COMMON.aiScanCooldownTicks.get() * 2);
            zain.awardSkillXp(SkillType.EXPLORATION, 4, "scouted terrain");
        }
    }
}
