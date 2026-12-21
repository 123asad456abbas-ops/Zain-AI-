package com.zainai.entity.ai;

import com.zainai.data.MemoryEntry;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.EnumSet;

/**
 * Real-Life Behaviour & Daily Routine Goal:
 * - Maintains realistic daily routines (morning gather/check, midday work, dusk light/prep, night guard).
 * - Reacts naturally to weather, nightfall, sunrise, and friendship milestones.
 * - Occasionally initiates natural conversations and drops thoughtful gifts.
 * - Keeps Zain productive in Autonomous mode instead of standing still unnecessarily.
 */
public class ZainDailyRoutineGoal extends Goal {
    private final ZainEntity zain;
    private int checkTicker = 0;
    private boolean lastRaining = false;
    private boolean lastDay = true;

    public ZainDailyRoutineGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        return zain.isAutonomous();
    }

    @Override
    public void tick() {
        if (++checkTicker < 100) return; // Runs every 5 seconds — ultra light for low-end PCs
        checkTicker = 0;
        if (!(zain.level() instanceof ServerLevel sl)) return;

        ZainSavedData data = ZainSavedData.get(sl);
        ServerPlayer owner = zain.getOwnerPlayer();
        long dayTime = sl.getDayTime() % 24000L;
        long currentDay = sl.getDayTime() / 24000L;
        boolean isDay = sl.isDay();
        boolean isRaining = sl.isRaining();

        // 1. Weather reaction
        if (isRaining && !lastRaining) {
            zain.setMood(ZainMood.CAUTIOUS);
            if (sl.isThundering()) {
                maybeInitiateChat(data, owner,
                    "Toofan aa raha hai! Qareeb rehna ya shelter bana lein!",
                    "Thunderstorm incoming! Stay close or let's build a roof!",
                    "طوفان آ رہا ہے، قریب رہنا!",
                    ZainMood.CAUTIOUS);
            } else {
                maybeInitiateChat(data, owner,
                    "Baarish shuru ho gayi — shelter banana hai?",
                    "Rain started — feels cozy! Need a shelter?",
                    "بارش شروع ہو گئی، شیلٹر بنائیں؟",
                    ZainMood.CAUTIOUS);
            }
        }
        lastRaining = isRaining;

        // 2. Day/Night cycle reaction & daily goal assignment
        if (isDay && !lastDay) {
            zain.setMood(ZainMood.CHEERFUL);
            data.addPersonalGoal("Check nearby resources & crops");
            maybeInitiateChat(data, owner,
                "Good morning! Raat guzar gayi — aaj kya plan hai?",
                "Good morning! We survived another night! What's our plan today?",
                "صبح بخیر! آج کیا پلان ہے؟",
                ZainMood.CHEERFUL);
        } else if (!isDay && lastDay) {
            zain.setMood(ZainMood.CAUTIOUS);
            data.addPersonalGoal("Watch over player through the night");
            maybeInitiateChat(data, owner,
                "Shaam ho gayi — mobs aane wale hain, main nazar rakhunga!",
                "Sun's going down — mobs will spawn soon. I'll keep watch!",
                "شام ہو گئی، میں نظر رکھوں گا!",
                ZainMood.CAUTIOUS);
        }
        lastDay = isDay;

        // 3. Occasional friendship gift (at most once per Minecraft day)
        if (owner != null && data.getFriendship() >= 180 && data.getLastGiftDay() < currentDay && zain.distanceTo(owner) < 6.0f) {
            if (zain.getRandom().nextInt(6) == 0) {
                data.setLastGiftDay(currentDay);
                data.addMemory(MemoryEntry.Category.ADVENTURE, "Shared a gift with " + owner.getGameProfile().getName());
                zain.dropGiftForOwner(owner, "Ye lo dost, tumhare liye chota sa gift!");
            }
        }

        // 4. Dusk warning & ambient situational mood (autonomous task dispatch lives in ZainAutonomousBrainGoal)
        if (owner != null && zain.getZainState() == ZainState.FOLLOW && zain.distanceTo(owner) < 12.0f) {
            if (dayTime >= 11500 && dayTime <= 12500) {
                int torches = ZainResourcePlanner.countTorches(zain.getBackpack());
                int wood = ZainResourcePlanner.countAllWoodValue(zain.getBackpack());
                if (torches < 4 || wood < 8) {
                    maybeInitiateChat(data, owner,
                        "Andhera hone wala hai dost! Main resources aur torches check kar raha hoon — tum safe rehna!",
                        "Night is coming soon! I'm checking torches and supplies — stay safe!",
                        "رات ہونے والی ہے! میں سامان اور مشعلیں دیکھ رہا ہوں!",
                        ZainMood.CAUTIOUS);
                }
            }
        }
    }

    private void maybeInitiateChat(ZainSavedData data, ServerPlayer owner, String romanUrdu, String en, String ur, ZainMood mood) {
        if (owner == null) return;
        long now = System.currentTimeMillis();
        if (now - data.getLastSpontaneousChatMs() < 90_000L) return; // At most once per 90s
        data.setLastSpontaneousChatMs(now);
        zain.sendLocalizedToOwner(romanUrdu, en, ur, mood);
    }
}
