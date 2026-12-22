package com.zainai.event;

import com.zainai.ZainAiMod;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ai.ZainLifeManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.player.PlayerSleepInBedEvent;
import net.minecraftforge.event.entity.player.PlayerWakeUpEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Adds warm, realistic bedtime guard and morning wake-up reactions when the player sleeps near Zain.
 */
@Mod.EventBusSubscriber(modid = ZainAiMod.MOD_ID)
public final class BedSleepEvents {
    private BedSleepEvents() {}

    @SubscribeEvent
    public static void onPlayerSleep(PlayerSleepInBedEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
        if (zain == null || zain.distanceTo(player) > 24.0F) return;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        zain.setMood(ZainMood.CAUTIOUS);
        zain.setCurrentTask("Guarding while you sleep");
        ZainLifeManager.speakBedtime(zain, data);
    }

    @SubscribeEvent
    public static void onPlayerWake(PlayerWakeUpEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (event.wakeImmediately()) return;
        ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
        if (zain == null || zain.distanceTo(player) > 24.0F) return;
        ZainSavedData data = ZainSavedData.get(player.serverLevel());
        data.setEnergy(100);
        data.incrementNightsSurvivedTogether();
        zain.setMood(ZainMood.CHEERFUL);
        zain.addFriendship(3);
        zain.heal(4.0F);
        zain.setCurrentTask("Rested & ready for a new day");
        ZainLifeManager.speakWakeup(zain, data);
        ZainLifeManager.checkFriendshipMilestone(zain, data, player);
        zain.syncSnapshotToOwner();
    }
}
