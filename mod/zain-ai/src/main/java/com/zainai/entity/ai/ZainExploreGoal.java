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
    private final ZainBlockNavigator blockNav = new ZainBlockNavigator();
    private int wanderCooldown = 0;
    private int villageCheckCooldown = 0;
    private int torchCooldown = 0;
    private int recordCooldown = 0;
    private int resourceScanCooldown = 0;
    private int biomeCheckCooldown = 0;
    private int stuckTicks = 0;
    private BlockPos lastPos = BlockPos.ZERO;
    private BlockPos activeDest = null;

    public ZainExploreGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (zain.getZainState() != ZainState.EXPLORE) return false;
        if (zain.level() instanceof ServerLevel sl
            && !com.zainai.brain.ZainUnifiedBrainEngine.isAuthorizedFor(zain.getUUID(), "explore", 40, sl.getGameTime())) {
            return false;
        }
        return true;
    }

    @Override
    public void start() {
        if (zain.level() instanceof ServerLevel sl) {
            com.zainai.brain.ZainUnifiedBrainEngine.authorizeExecution(
                zain.getUUID(), "explore", 40, "explore:scout", "scout terrain", "discover landmarks/resources", sl.getGameTime(), 800);
        }
        zain.setMood(ZainMood.CURIOUS);
        zain.setCurrentTask("Exploring nearby surroundings");
        activeDest = null;
        stuckTicks = 0;
    }

    @Override
    public void stop() {
        if (zain.level() instanceof ServerLevel sl) {
            com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "explore", sl.getGameTime(), "exploration stopped");
        }
        activeDest = null;
        stuckTicks = 0;
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        ZainSavedData data = ZainSavedData.get(sl);
        BlockPos pos = zain.blockPosition();
        long gameTime = sl.getGameTime();

        // Return home automatically if survival conditions require it (night + low HP or no food)
        BlockPos dimHome = data.getHome(sl.dimension().location().toString());
        if (!sl.isDay() && (zain.getHealth() < 12.0f || zain.getFoodLevel() <= 4) && dimHome != null) {
            BlockPos home = dimHome;
            if (sl.hasChunkAt(home)) {
                double distSqHome = zain.blockPosition().distSqr(home);
                if (distSqHome > 16.0) {
                    zain.getNavigation().moveTo(home.getX() + 0.5, home.getY(), home.getZ() + 0.5, 1.28D);
                    zain.setCurrentTask("Retreating home to recover");
                    if (recordCooldown == 0) {
                        recordCooldown = 160;
                        zain.sendLocalizedToOwner(
                            "Raat hai aur health/food kam hai — ghar ki taraf ja raha hoon!",
                            "It's night and I'm low on health/food — heading back toward home!",
                            "رات ہے اور صحت کم ہے، گھر کی طرف جا رہا ہوں!",
                            ZainMood.CAUTIOUS
                        );
                    }
                    return;
                }
                zain.setAutonomousTaskActive(false);
                zain.setZainState(ZainState.STAY);
                zain.setCurrentTask("Resting safely at home");
                return;
            }
        }

        // Remember lava/fire hazard zones so future routes avoid them
        if (sl.getBlockState(pos.below()).is(Blocks.LAVA) || ZainBlockNavigator.isDangerousEdge(sl, pos)) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (sl.getBlockState(pos.offset(dx, -1, dz)).is(Blocks.LAVA)) {
                        data.recordDangerSpot(pos.offset(dx, -1, dz));
                    }
                }
            }
        }

        // Throttled explored-region logging (every 40 ticks instead of every single tick)
        if (recordCooldown > 0) {
            recordCooldown--;
        } else {
            recordCooldown = 40;
            data.recordExploredSpot(pos);
        }

        // Scan nearby exposed ores, trees, and dark cave entrances to remember real resource sites
        if (resourceScanCooldown > 0) {
            resourceScanCooldown--;
        } else {
            resourceScanCooldown = 80;
            scanAndRememberResources(sl, data, pos, gameTime);
        }

        // Place torch in dark caves/areas using real backpack torches
        if (torchCooldown > 0) torchCooldown--;
        if (torchCooldown == 0 && sl.getBrightness(LightLayer.BLOCK, pos) <= 4 && sl.getBrightness(LightLayer.SKY, pos) <= 6) {
            if (sl.isEmptyBlock(pos) && sl.getBlockState(pos.below()).isSolidRender(sl, pos.below())
                && ZainInventoryManager.consumeItem(zain.getBackpack(), Items.TORCH, 1)) {
                sl.setBlockAndUpdate(pos, Blocks.TORCH.defaultBlockState());
                torchCooldown = 80;
                zain.awardSkillXp(SkillType.EXPLORATION, 6, "lit dark area with torch");
            }
        }

        // Throttled biome discovery check (O(1) lookup every 60 ticks — zero lag)
        if (biomeCheckCooldown > 0) {
            biomeCheckCooldown--;
        } else {
            biomeCheckCooldown = 60;
            String dimId = sl.dimension().location().toString();
            String biomeKey = sl.getBiome(pos).unwrapKey()
                .map(k -> k.location().getPath())
                .orElse("");
            if (!biomeKey.isEmpty()
                && com.zainai.brain.ZainCognitiveEngine.recordDiscovery(zain, dimId, "biome", biomeKey, pos, gameTime)) {
                data.addMemory(MemoryEntry.Category.LANDMARK, "Explored biome '" + biomeKey + "' near " + pos.toShortString());
                data.addJournalEntry(new com.zainai.brain.ZainBrainCore.JournalEntry(
                    com.zainai.brain.ZainBrainCore.JournalType.DISCOVERY,
                    "Discovered biome: " + biomeKey, dimId, pos.immutable(), ZainCampaignManager.getWorldDay(sl)));
                zain.awardSkillXp(SkillType.EXPLORATION, 12, "discovered biome " + biomeKey);
            }
        }

        // Check for nearby village occasionally (lightweight for low-end PCs)
        if (villageCheckCooldown > 0) {
            villageCheckCooldown--;
        } else {
            villageCheckCooldown = 400;
            BlockPos village = sl.findNearestMapStructure(StructureTags.VILLAGE, pos, 24, false);
            if (village != null && village.distSqr(pos) < 160 * 160) {
                if (!data.getLandmarks().containsKey("village")) {
                    data.setLandmark("village", village);
                    data.addMemory(MemoryEntry.Category.LANDMARK, "Discovered a village near " + village.toShortString());
                    String dimId = sl.dimension().location().toString();
                    long day = ZainCampaignManager.getWorldDay(sl);
                    data.addWaypoint(new com.zainai.brain.ZainBrainCore.NamedLocation("village", "VILLAGE", dimId, village, true, day));
                    data.addJournalEntry(new com.zainai.brain.ZainBrainCore.JournalEntry(
                        com.zainai.brain.ZainBrainCore.JournalType.VILLAGE,
                        "Observed village near " + village.toShortString(), dimId, village, day));
                    com.zainai.brain.ZainBrainCore.completeTaskByObjectiveHint(data, "village", sl);
                    com.zainai.brain.ZainCognitiveEngine.recordDiscovery(zain, dimId, "structure", "village", village, gameTime);
                    com.zainai.brain.ZainCognitiveEngine.recordActionOutcome(
                        zain.getUUID(), data, "explore:scout", true, "found village at " + village.toShortString(), gameTime);
                    zain.awardSkillXp(SkillType.EXPLORATION, 35, "discovered a village");
                    zain.awardSkillXp(SkillType.NAVIGATION, 12, "mapped village GPS");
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

        // Use real parkour/bridging when exploring across gaps
        if (activeDest != null && pos.equals(lastPos)) {
            if (++stuckTicks >= 24) {
                if (!blockNav.tryParkourJump(zain, sl, activeDest)) {
                    blockNav.tryBridgeGap(zain, sl, activeDest);
                }
                stuckTicks = 0;
            }
        } else {
            lastPos = pos;
            stuckTicks = 0;
        }

        if (wanderCooldown > 0) {
            wanderCooldown--;
            return;
        }

        int profileDelta = com.zainai.brain.ZainBrainCore.getEffectiveProfile(data).getExplorationRadiusDelta();
        int cfgRange = Math.max(8, Math.min(48, ZainConfig.COMMON.explorationRadiusBlocks.get() + profileDelta));
        int range = Math.min(cfgRange, 10 + zain.getSkills().explorationBonusRadius() / 2);
        BlockPos bestDest = null;
        double bestScore = -Double.MAX_VALUE;
        for (int attempt = 0; attempt < 6; attempt++) {
            Vec3 dest = DefaultRandomPos.getPos(zain, range, 5);
            if (dest == null) continue;
            BlockPos destPos = BlockPos.containing(dest);
            if (data.isNearDangerSpot(destPos, 10.0) || data.isNearTrapAvoidSpot(destPos, 7.0)) continue;
            // Score unvisited spots higher than already-explored terrain
            double minExploredSq = 64.0 * 64.0;
            for (BlockPos exp : data.getExploredSpots()) {
                double d = exp.distSqr(destPos);
                if (d < minExploredSq) minExploredSq = d;
            }
            if (minExploredSq > bestScore) {
                bestScore = minExploredSq;
                bestDest = destPos;
            }
        }
        if (bestDest != null) {
            activeDest = bestDest;
            zain.getNavigation().moveTo(bestDest.getX() + 0.5, bestDest.getY(), bestDest.getZ() + 0.5, 1.20D);
            wanderCooldown = Math.max(30, ZainConfig.COMMON.aiScanCooldownTicks.get() * 2);
            zain.awardSkillXp(SkillType.EXPLORATION, 4, "scouted terrain");
        }
    }

    private void scanAndRememberResources(ServerLevel sl, ZainSavedData data, BlockPos center, long gameTime) {
        int r = 8;
        for (int dx = -r; dx <= r; dx += 2) {
            for (int dy = -4; dy <= 4; dy += 2) {
                for (int dz = -r; dz <= r; dz += 2) {
                    BlockPos p = center.offset(dx, dy, dz);
                    if (!sl.hasChunkAt(p)) continue;
                    net.minecraft.world.level.block.state.BlockState st = sl.getBlockState(p);
                    if (st.isAir()) {
                        if (dy <= -2 && sl.getBrightness(LightLayer.SKY, p) <= 2 && sl.getBrightness(LightLayer.BLOCK, p) <= 4
                            && ZainOreVisibility.hasLineOfSight(sl, zain, zain.getEyePosition(), p)) {
                            int before = data.getResourceSpots().size();
                            data.recordResourceSpot("cave", p, gameTime);
                            if (data.getResourceSpots().size() > before) {
                                com.zainai.brain.ZainCognitiveEngine.recordDiscovery(
                                    zain, sl.dimension().location().toString(), "cave", "dark cave entrance", p, gameTime);
                            }
                        }
                        continue;
                    }
                    String path = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).getPath();
                    if (st.is(net.minecraft.tags.BlockTags.LOGS)) {
                        if (ZainOreVisibility.isLegitimatelyVisible(sl, zain, p)) {
                            data.recordResourceSpot("wood", p, gameTime);
                        }
                        continue;
                    }
                    if (!path.contains("_ore")) continue;
                    // STRICT NO X-RAY: only remember ores that are actually exposed & in line-of-sight!
                    if (!ZainOreVisibility.isLegitimatelyVisible(sl, zain, p)) continue;
                    int beforeOre = data.getResourceSpots().size();
                    String oreKey = null;
                    if (path.contains("diamond_ore")) oreKey = "diamond";
                    else if (path.contains("iron_ore")) oreKey = "iron";
                    else if (path.contains("coal_ore")) oreKey = "coal";
                    else if (path.contains("gold_ore")) oreKey = "gold";
                    else if (path.contains("copper_ore")) oreKey = "copper";
                    else if (path.contains("redstone_ore")) oreKey = "redstone";
                    else if (path.contains("lapis_ore")) oreKey = "lapis";
                    if (oreKey != null) {
                        data.recordResourceSpot(oreKey, p, gameTime);
                        if (data.getResourceSpots().size() > beforeOre) {
                            com.zainai.brain.ZainCognitiveEngine.recordDiscovery(
                                zain, sl.dimension().location().toString(), "ore", oreKey, p, gameTime);
                        }
                    }
                }
            }
        }
    }
}
