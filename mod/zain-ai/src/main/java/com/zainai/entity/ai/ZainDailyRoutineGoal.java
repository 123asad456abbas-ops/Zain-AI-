package com.zainai.entity.ai;

import com.zainai.data.MemoryEntry;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEmote;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.npc.Villager;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;

/**
 * Living Daily Routine & Player-Like Behaviour Goal:
 * - Adapts naturally to Morning, Afternoon, Evening, and Night without rigid scripting.
 * - Notices new biomes, scenic spots, weather changes, villagers, campfires, and friendship milestones.
 * - Relaxes beside lit campfires at night or when tired (SIT_REST + real energy recovery).
 * - Performs natural idle player-like animations (thinking, glancing around, gentle pacing) when safe.
 * - Uses ZainLifeManager for varied, non-repeating bilingual dialogue and never interrupts urgent commands.
 */
public class ZainDailyRoutineGoal extends Goal {
    private final ZainEntity zain;
    private int checkTicker = 0;
    private boolean lastRaining = false;
    private boolean lastThundering = false;
    private boolean lastDay = true;
    private boolean wasLowHpInFight = false;

    public ZainDailyRoutineGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        return zain.isAutonomous() && com.zainai.config.ZainConfig.COMMON.enableDailyRoutine.get();
    }

    @Override
    public void tick() {
        if (++checkTicker < 100) return; // Runs every 5 seconds — gentle for low-end PCs
        checkTicker = 0;
        if (!(zain.level() instanceof ServerLevel sl)) return;

        ZainSavedData data = ZainSavedData.get(sl);
        ServerPlayer owner = zain.getOwnerPlayer();
        long gameTime = sl.getGameTime();
        long currentDay = sl.getDayTime() / 24000L;
        boolean isDay = sl.isDay();
        boolean isRaining = sl.isRaining();
        boolean isThundering = sl.isThundering();

        // Keep Zain's personal ambitions aligned with real world progression
        ZainLifeManager.refreshPersonalAmbitions(zain, sl, data);

        // Respect urgent danger / active combat first
        boolean inCombat = zain.getTarget() != null && zain.getTarget().isAlive();
        if (inCombat) {
            if (zain.getHealth() < zain.getMaxHealth() * 0.45f) {
                wasLowHpInFight = true;
            }
            return;
        }
        if (wasLowHpInFight) {
            wasLowHpInFight = false;
            if (zain.getHealth() >= zain.getMaxHealth() * 0.30f
                && System.currentTimeMillis() - data.getLastCloseFightMs() > 60_000L) {
                data.setLastCloseFightMs(System.currentTimeMillis());
                data.recordMistake("Close fight — prepare better armor, shield, and food before risky battles.");
                data.adjustEnergy(-10);
                ZainLifeManager.speakCloseFight(zain, data);
            }
        }

        // Skip chat/idle distractions if player issued an active direct command
        boolean ownerCmdActive = zain.isOwnerCommandActive(gameTime);

        // 1. Weather transition reactions (varied non-repeating dialogue)
        if ((isRaining && !lastRaining) || (isThundering && !lastThundering)) {
            zain.setMood(isThundering ? ZainMood.WORRIED : ZainMood.CAUTIOUS);
            if (!ownerCmdActive && canSpeakSpontaneous(data, 75_000L)) {
                markSpontaneousSpoken(data);
                ZainLifeManager.speakWeather(zain, data, isThundering);
            }
        }
        lastRaining = isRaining;
        lastThundering = isThundering;

        // 2. Day / Night transitions + energy refresh at sunrise
        if (isDay && !lastDay) {
            data.incrementNightsSurvivedTogether();
            data.adjustEnergy(35);
            zain.setMood(ZainMood.CHEERFUL);
            zain.addFriendship(2);
            ZainLifeManager.checkFriendshipMilestone(zain, data, owner);
        } else if (!isDay && lastDay) {
            zain.setMood(ZainMood.CAUTIOUS);
        }
        lastDay = isDay;

        // 3. Natural Morning / Afternoon / Evening / Night phase greeting (at most once per real phase per day)
        ZainLifeManager.DayPhase phase = ZainLifeManager.getDayPhase(sl);
        String phaseKey = currentDay + ":" + phase.name();
        if (!phaseKey.equals(data.getLastDailyPhaseSpoken()) && owner != null && !ownerCmdActive) {
            data.setLastDailyPhaseSpoken(phaseKey);
            if (canSpeakSpontaneous(data, 50_000L)) {
                markSpontaneousSpoken(data);
                ZainLifeManager.speakDailyPhase(zain, data, phase);
            }
        }

        // 4. Biome & scenic location discovery (permanent memory + excitement once per new biome)
        ZainLifeManager.WorldSnapshot snap = ZainLifeManager.captureWorldSnapshot(zain, sl, data);
        if (!"unknown".equals(snap.biomeId()) && data.recordVisitedBiome(snap.biomeId())) {
            data.addMemory(MemoryEntry.Category.LANDMARK, "Explored " + snap.biomeLabel() + " biome on Day " + snap.worldDay());
            zain.addFriendship(3);
            if (owner != null && !ownerCmdActive && data.getVisitedBiomes().size() > 1 && canSpeakSpontaneous(data, 60_000L)) {
                markSpontaneousSpoken(data);
                zain.setMood(ZainMood.CURIOUS);
                zain.triggerEmote(ZainEmote.WAVE);
                zain.sendLocalizedToOwner(
                    "Wah! Hum pehli dafa " + snap.biomeLabel() + " mein aaye hain — dekhte hain yahan kya milta hai!",
                    "Whoa! First time seeing a " + snap.biomeLabel() + " biome — let's check what's around!",
                    "واہ! ہم پہلی بار " + snap.biomeLabel() + " میں آئے ہیں!",
                    ZainMood.CURIOUS
                );
            }
        }
        String scenicKey = ZainLifeManager.detectScenicSpotName(sl, zain.blockPosition(), snap.biomeId());
        if (scenicKey != null && data.recordFavouriteLocation(scenicKey, zain.blockPosition())) {
            String pretty = scenicKey.replace('_', ' ');
            data.addMemory(MemoryEntry.Category.LANDMARK, "Found a favourite " + pretty + " near " + zain.blockPosition().toShortString());
            if (owner != null && !ownerCmdActive && canSpeakSpontaneous(data, 60_000L)) {
                markSpontaneousSpoken(data);
                zain.sendLocalizedToOwner(
                    "Ye " + pretty + " bohat khoobsurat hai! Maine favorite spot mein save kar liya.",
                    "Look at this " + pretty + "! Saving it to my favourite spots.",
                    "یہ جگہ بہت خوبصورت ہے! میں نے پسندیدہ مقامات میں محفوظ کر لی۔",
                    ZainMood.CURIOUS
                );
            }
        }

        // 5. Villager social greeting (walk-free gentle wave + nod when passing villagers)
        if (!ownerCmdActive && zain.getZainState() == ZainState.FOLLOW && snap.nearbyVillagers() > 0
            && System.currentTimeMillis() - data.getLastVillagerGreetMs() > 180_000L) {
            List<Villager> villagers = sl.getEntitiesOfClass(
                Villager.class, zain.getBoundingBox().inflate(7.0), Villager::isAlive);
            if (!villagers.isEmpty()) {
                villagers.sort(Comparator.comparingDouble(zain::distanceToSqr));
                Villager nearest = villagers.get(0);
                zain.getLookControl().setLookAt(nearest, 30.0F, 30.0F);
                if (zain.getEmoteTicks() == 0) zain.triggerEmote(ZainEmote.WAVE);
                data.setLastVillagerGreetMs(System.currentTimeMillis());
                if (owner != null && canSpeakSpontaneous(data, 60_000L)) {
                    markSpontaneousSpoken(data);
                    zain.sendLocalizedToOwner(
                        "Oye villager mila! Good trades mil sakte hain — emerald jama rakhein.",
                        "Spotted a villager! Might be worth checking their trades when we have emeralds.",
                        "دیہاتی مل گیا! ایمیرلڈ ہوں تو ٹریڈنگ چیک کرتے ہیں۔",
                        ZainMood.CURIOUS
                    );
                }
            }
        }

        // 6. Safe real bed-sleeping at night when unoccupied bed is nearby and no hostiles threaten
        boolean routineBlocked = !com.zainai.brain.ZainUnifiedBrainEngine.isAuthorizedFor(zain.getUUID(), "routine", 25, gameTime);
        if (zain.isSleeping() && (isDay || snap.nearbyHostiles() > 0 || ownerCmdActive || routineBlocked)) {
            zain.stopSleeping();
            data.adjustEnergy(25);
        }
        boolean calmState = zain.getZainState() == ZainState.FOLLOW || zain.getZainState() == ZainState.STAY;
        if (!routineBlocked && !zain.isSleeping() && calmState && snap.nearbyHostiles() == 0 && !zain.isAutonomousTaskActive()
            && !ownerCmdActive && phase == ZainLifeManager.DayPhase.NIGHT
            && sl.dimension().equals(net.minecraft.world.level.Level.OVERWORLD)) {
            BlockPos freeBed = findNearbyUnoccupiedBed(sl, zain.blockPosition(), 10);
            if (freeBed != null) {
                if (zain.blockPosition().distSqr(freeBed) > 4.0) {
                    zain.getNavigation().moveTo(freeBed.getX() + 0.5, freeBed.getY(), freeBed.getZ() + 0.5, 1.0D);
                    zain.setCurrentTask("Walking to bed for the night");
                } else {
                    zain.getNavigation().stop();
                    zain.startSleeping(freeBed);
                    zain.setCurrentTask("Sleeping safely until morning");
                    data.adjustEnergy(15);
                    return;
                }
            }
        }

        // 6B. Cozy campfire rest when safe & idle at night/evening or low energy
        if (!routineBlocked && !zain.isSleeping() && calmState && snap.nearbyHostiles() == 0 && !zain.isAutonomousTaskActive()
            && (phase == ZainLifeManager.DayPhase.NIGHT || phase == ZainLifeManager.DayPhase.EVENING || data.getEnergy() < 55)) {
            BlockPos fire = ZainLifeManager.findNearbyCampfire(sl, zain.blockPosition(), 9);
            if (fire != null) {
                double distSq = zain.blockPosition().distSqr(fire);
                if (distSq > 9.0 && zain.getZainState() == ZainState.FOLLOW && !ownerCmdActive) {
                    zain.getNavigation().moveTo(fire.getX() + 1.5, fire.getY(), fire.getZ() + 0.5, 0.92D);
                } else if (distSq <= 16.0) {
                    zain.getLookControl().setLookAt(fire.getX() + 0.5, fire.getY() + 0.5, fire.getZ() + 0.5);
                    if (zain.getEmoteTicks() == 0) {
                        zain.triggerEmote(ZainEmote.SIT_REST, 100);
                    }
                    data.adjustEnergy(8);
                    if (zain.getHealth() < zain.getMaxHealth() && zain.getFoodLevel() >= 10) zain.heal(1.0f);
                    sl.sendParticles(ParticleTypes.HEART, zain.getX(), zain.getY() + 1.25, zain.getZ(), 1, 0.2, 0.2, 0.2, 0.01);
                    if (owner != null && System.currentTimeMillis() - data.getLastCampfireRestMs() > 240_000L
                        && canSpeakSpontaneous(data, 60_000L)) {
                        data.setLastCampfireRestMs(System.currentTimeMillis());
                        markSpontaneousSpoken(data);
                        ZainLifeManager.speakCampfireRest(zain, data);
                    }
                }
            }
        }

        // 7. Gentle idle player-like life (thinking, looking at base objects, sharing occasional opinion)
        if (!routineBlocked && calmState && snap.nearbyHostiles() == 0 && !zain.isAutonomousTaskActive() && !ownerCmdActive) {
            if (zain.getNavigation().isDone() && zain.getEmoteTicks() == 0 && zain.getRandom().nextInt(3) == 0) {
                zain.triggerEmote(ZainEmote.THINK, 50);
            }
            if (owner != null && zain.distanceTo(owner) < 12.0f
                && System.currentTimeMillis() - data.getLastIdleThoughtMs() > 210_000L
                && canSpeakSpontaneous(data, 90_000L)) {
                data.setLastIdleThoughtMs(System.currentTimeMillis());
                markSpontaneousSpoken(data);
                ZainLifeManager.speakIdleThought(zain, data);
            }
        }

        // 8. Occasional real-item friendship gift (at most once per Minecraft day, never free items)
        if (owner != null && data.getFriendship() >= 180 && data.getLastGiftDay() < currentDay && zain.distanceTo(owner) < 6.0f) {
            if (zain.getRandom().nextInt(6) == 0 && zain.dropGiftForOwner(owner, "Ye lo dost, tumhare liye chota sa gift!")) {
                data.setLastGiftDay(currentDay);
                data.addMemory(MemoryEntry.Category.ADVENTURE, "Shared a gift with " + owner.getGameProfile().getName());
            }
        }

        // 9. Friendship milestone check
        ZainLifeManager.checkFriendshipMilestone(zain, data, owner);

        // 10. Passive rest recovery when calm/idle (no enemies nearby)
        if (snap.nearbyHostiles() == 0 && calmState && !zain.isAutonomousTaskActive()) {
            data.adjustEnergy(2);
        }
    }

    private boolean canSpeakSpontaneous(ZainSavedData data, long cooldownMs) {
        return System.currentTimeMillis() - data.getLastSpontaneousChatMs() >= cooldownMs;
    }

    private BlockPos findNearbyUnoccupiedBed(ServerLevel sl, BlockPos center, int radius) {
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -2; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p)) continue;
                    net.minecraft.world.level.block.state.BlockState st = sl.getBlockState(p);
                    if (st.getBlock() instanceof net.minecraft.world.level.block.BedBlock
                        && st.getValue(net.minecraft.world.level.block.BedBlock.PART) == net.minecraft.world.level.block.state.properties.BedPart.HEAD
                        && !st.getValue(net.minecraft.world.level.block.BedBlock.OCCUPIED)) {
                        double d = center.distSqr(p);
                        if (d < bestDistSq) {
                            bestDistSq = d;
                            best = p.immutable();
                        }
                    }
                }
            }
        }
        return best;
    }

    private void markSpontaneousSpoken(ZainSavedData data) {
        data.setLastSpontaneousChatMs(System.currentTimeMillis());
    }
}
