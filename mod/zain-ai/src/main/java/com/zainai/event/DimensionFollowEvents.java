package com.zainai.event;

import com.zainai.ZainAiMod;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Set;

/**
 * Automatically brings Zain across Nether/End portals when the player changes dimension
 * while Zain is in FOLLOW or RETURN_TO_PLAYER mode.
 */
@Mod.EventBusSubscriber(modid = ZainAiMod.MOD_ID)
public final class DimensionFollowEvents {
    private DimensionFollowEvents() {}

    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ServerLevel dest = player.serverLevel();
        com.zainai.entity.ai.ZainTabListManager.syncToPlayer(player);
        com.zainai.entity.ai.ZainTpaManager.onPlayerChangedDimension(dest, player);

        com.zainai.data.ZainSavedData data = com.zainai.data.ZainSavedData.get(dest);
        String destDim = dest.dimension().location().toString();
        if (data.getPortalPos(destDim) == null) {
            data.setPortalPos(destDim, player.blockPosition());
        }
        long pDay = com.zainai.entity.ai.ZainCampaignManager.getWorldDay(dest);
        data.getChronicle().appendMilestone(
            pDay, destDim,
            com.zainai.data.ZainWorldChronicle.EventType.SPATIAL,
            "Entered dimension: " + destDim.replace("minecraft:", ""),
            player.blockPosition().toShortString(),
            com.zainai.data.ZainWorldChronicle.VerificationStatus.CONFIRMED,
            "portal_event"
        );
        data.setDirty();

        ZainEntity zain = ZainEntity.findExisting(dest);
        if (zain == null || !zain.isAlive()) return;
        if (data.isPendingRespawn()) return;
        if (zain.getZainState() != ZainState.FOLLOW && zain.getZainState() != ZainState.RETURN_TO_PLAYER) {
            return;
        }
        if (zain.level().dimension().equals(dest.dimension())) return;

        BlockPos target = com.zainai.entity.ai.ZainTpaManager.findSafeTeleportPos(dest, player.blockPosition(), 6, data, player.blockPosition());
        if (target == null) {
            target = ZainEntity.findSafeSpawnNear(dest, player.blockPosition());
        }
        zain.teleportTo(dest, target.getX() + 0.5, target.getY(), target.getZ() + 0.5,
            Set.of(), player.getYRot(), 0.0F);
        zain.setOwner(player);
        zain.setMood(ZainMood.CURIOUS);
        zain.setCurrentTask("Following into " + dest.dimension().location().getPath());
        zain.sendLocalizedToOwner(
            "Portal ke paar aa gaya! Yahan thoda careful rehna.",
            "Right behind you through the portal! Watch your step here.",
            "پورٹل کے پار آ گیا! یہاں احتیاط کرنا۔",
            ZainMood.CURIOUS
        );
        zain.syncSnapshotToOwner();
        if (dest.getServer() != null) {
            com.zainai.entity.ai.ZainTabListManager.syncAll(dest.getServer(), true);
        }
    }
}
