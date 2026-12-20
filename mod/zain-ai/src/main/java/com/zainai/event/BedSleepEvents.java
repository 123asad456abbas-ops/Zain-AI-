package com.zainai.event;

import com.zainai.ZainAiMod;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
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
        zain.setMood(ZainMood.CAUTIOUS);
        zain.setCurrentTask("Guarding while you sleep");
        zain.sendLocalizedToOwner(
            "So jao dost, main bahar pehra de raha hoon! Good night.",
            "Get some rest — I'll keep watch outside! Good night.",
            "سو جاؤ دوست، میں باہر پہرہ دے رہا ہوں!",
            ZainMood.CAUTIOUS
        );
    }

    @SubscribeEvent
    public static void onPlayerWake(PlayerWakeUpEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (event.wakeImmediately()) return;
        ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
        if (zain == null || zain.distanceTo(player) > 24.0F) return;
        zain.setMood(ZainMood.CHEERFUL);
        zain.addFriendship(2);
        zain.setFoodLevel(Math.min(20, zain.getFoodLevel() + 2));
        zain.setCurrentTask("Ready for a new day");
        zain.sendLocalizedToOwner(
            "Good morning! Naya din, naya adventure — aaj kya karein?",
            "Good morning! New day, new adventure — what's our plan?",
            "صبح بخیر! آج کیا کریں؟",
            ZainMood.CHEERFUL
        );
        zain.syncSnapshotToOwner();
    }
}
