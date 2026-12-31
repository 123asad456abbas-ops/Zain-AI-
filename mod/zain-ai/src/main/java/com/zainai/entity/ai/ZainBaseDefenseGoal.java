package com.zainai.entity.ai;

import com.zainai.brain.ZainUnifiedBrainEngine;
import com.zainai.config.ZainConfig;
import com.zainai.data.SkillType;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import com.zainai.expansion.ZainBaseDefenseManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;
import java.util.List;

/**
 * Physical base-defense goal:
 *  1. Immediately backs away when a nearby creeper is swelling/ignited (keeps base safe too).
 *  2. Walks to queued creeper-blast crater blocks and repairs them using real backpack blocks.
 */
public class ZainBaseDefenseGoal extends Goal {
    private final ZainEntity zain;
    private Creeper dangerCreeper = null;
    private ZainBaseDefenseManager.RepairEntry activeRepair = null;
    private int repairCooldown = 0;
    private int scanCooldown = 10;
    private long lastMissingWarnTick = -1000L;

    public ZainBaseDefenseGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!(zain.level() instanceof ServerLevel sl)) return false;

        // 1. High priority: dodge swelling/ignited creeper immediately
        if (isDefenseEnabled()) {
            Creeper threat = findSwellingCreeper(sl);
            if (threat != null) {
                dangerCreeper = threat;
                activeRepair = null;
                return true;
            }
        }

        // 2. Lower priority: repair creeper craters when safe and not doing higher-priority work
        if (!isRepairEnabled()) return false;
        if (zain.getTarget() != null && zain.getTarget().isAlive()) return false;
        if (zain.isOnFire() || zain.isInLava()) return false;
        ZainState state = zain.getZainState();
        if (state == ZainState.STAY || state == ZainState.MINE || state == ZainState.BUILD || state == ZainState.FIGHT) {
            return false;
        }
        if (zain.isOwnerCommandActive(sl.getGameTime())) return false;
        if (!ZainUnifiedBrainEngine.isAuthorizedFor(zain.getUUID(), "defense", 52, sl.getGameTime())) return false;

        if (--scanCooldown > 0) return false;
        scanCooldown = 25;

        String dimId = sl.dimension().location().toString();
        if (!ZainBaseDefenseManager.hasPendingRepairs(dimId)) return false;

        ZainBaseDefenseManager.RepairEntry entry = ZainBaseDefenseManager.peekRepairNear(sl, zain.blockPosition(), 48.0D);
        if (entry != null) {
            dangerCreeper = null;
            activeRepair = entry;
            return true;
        }
        return false;
    }

    @Override
    public boolean canContinueToUse() {
        if (!(zain.level() instanceof ServerLevel sl)) return false;
        if (dangerCreeper != null) {
            return dangerCreeper.isAlive()
                && (dangerCreeper.getSwellDir() > 0 || dangerCreeper.isIgnited())
                && zain.distanceToSqr(dangerCreeper) <= 12.0D * 12.0D;
        }
        if (activeRepair != null) {
            if (zain.getTarget() != null && zain.getTarget().isAlive()) return false;
            return ZainBaseDefenseManager.hasPendingRepairs(sl.dimension().location().toString())
                && ZainUnifiedBrainEngine.isAuthorizedFor(zain.getUUID(), "defense", 52, sl.getGameTime());
        }
        return false;
    }

    @Override
    public void start() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        if (dangerCreeper != null) {
            ZainUnifiedBrainEngine.authorizeExecution(
                zain.getUUID(), "defense", 92, "defense:creeper_evade", "Evading creeper", "avoid blast", sl.getGameTime(), 120);
            zain.setMood(ZainMood.CAUTIOUS);
            zain.setCurrentTask("Avoiding creeper blast!");
        } else if (activeRepair != null) {
            ZainUnifiedBrainEngine.authorizeExecution(
                zain.getUUID(), "defense", 52, "defense:creeper_repair", "Repairing creeper damage", "restore base", sl.getGameTime(), 600);
            zain.setCurrentTask("Repairing creeper damage");
        }
    }

    @Override
    public void stop() {
        if (zain.level() instanceof ServerLevel sl) {
            ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "defense", sl.getGameTime(), "defense task ended");
        }
        dangerCreeper = null;
        activeRepair = null;
        repairCooldown = 0;
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;

        // Branch 1: Lead away from swelling creeper (and prefer moving away from home base)
        if (dangerCreeper != null && dangerCreeper.isAlive()) {
            Vec3 away = zain.position().subtract(dangerCreeper.position());
            if (away.lengthSqr() < 0.01D) away = new Vec3(1.0D, 0.0D, 0.0D);
            BlockPos home = ZainSavedData.get(sl).getHome(sl.dimension().location().toString());
            if (home != null && dangerCreeper.blockPosition().distSqr(home) < 16.0D * 16.0D) {
                Vec3 fromHome = zain.position().subtract(Vec3.atCenterOf(home));
                if (fromHome.lengthSqr() > 0.01D) {
                    away = away.normalize().add(fromHome.normalize().scale(0.6D));
                }
            }
            Vec3 target = zain.position().add(away.normalize().scale(7.0D));
            zain.getNavigation().moveTo(target.x, zain.getY(), target.z, 1.35D);
            return;
        }

        // Branch 2: Physical creeper crater repair
        if (repairCooldown > 0) {
            repairCooldown--;
            return;
        }
        if (activeRepair == null) {
            activeRepair = ZainBaseDefenseManager.peekRepairNear(sl, zain.blockPosition(), 48.0D);
            if (activeRepair == null) return;
        }

        BlockPos pos = activeRepair.pos();
        if (!sl.hasChunkAt(pos)) {
            ZainBaseDefenseManager.removeRepair(activeRepair);
            activeRepair = null;
            return;
        }

        double distSq = zain.distanceToSqr(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D);
        if (distSq > 30.25D) {
            zain.getNavigation().moveTo(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D, 1.2D);
            return;
        }

        BlockState current = sl.getBlockState(pos);
        if (!current.isAir() && !current.canBeReplaced()) {
            ZainBaseDefenseManager.removeRepair(activeRepair);
            activeRepair = ZainBaseDefenseManager.peekRepairNear(sl, zain.blockPosition(), 48.0D);
            return;
        }

        BlockState targetState = activeRepair.state();
        Item neededItem = targetState.getBlock().asItem();
        boolean strict = true;
        try {
            strict = ZainConfig.COMMON.strictSurvivalBuilding.get();
        } catch (IllegalStateException ignored) {}

        if (strict && neededItem != null && neededItem != Items.AIR) {
            boolean consumed = ZainInventoryManager.consumeItem(zain.getBackpack(), neededItem, 1);
            if (!consumed) {
                if (sl.getGameTime() - lastMissingWarnTick > 600L) {
                    lastMissingWarnTick = sl.getGameTime();
                    String name = targetState.getBlock().getName().getString();
                    zain.sendLocalizedToOwner(
                        "Creeper damage repair ke liye " + name + " chahiye!",
                        "Need " + name + " in my backpack to finish repairing creeper damage!",
                        "کریپر مرمت کے لیے " + name + " چاہیے!",
                        ZainMood.CAUTIOUS
                    );
                }
                ZainBaseDefenseManager.removeRepair(activeRepair);
                activeRepair = ZainBaseDefenseManager.peekRepairNear(sl, zain.blockPosition(), 48.0D);
                repairCooldown = 16;
                return;
            }
        }

        zain.getLookControl().setLookAt(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D);
        sl.setBlockAndUpdate(pos, targetState);
        SoundType st = targetState.getSoundType(sl, pos, zain);
        sl.playSound(null, pos, st.getPlaceSound(), SoundSource.BLOCKS, 0.7F, 1.0F);
        zain.swing(InteractionHand.MAIN_HAND);
        zain.awardSkillXp(SkillType.BUILDING, 2, "creeper repair");
        ZainBaseDefenseManager.removeRepair(activeRepair);
        activeRepair = ZainBaseDefenseManager.peekRepairNear(sl, zain.blockPosition(), 48.0D);
        repairCooldown = 6;
    }

    private Creeper findSwellingCreeper(ServerLevel sl) {
        List<Creeper> creepers = sl.getEntitiesOfClass(
            Creeper.class,
            zain.getBoundingBox().inflate(8.5D, 4.0D, 8.5D),
            c -> c.isAlive() && (c.getSwellDir() > 0 || c.isIgnited())
        );
        Creeper best = null;
        double bestDist = Double.MAX_VALUE;
        for (Creeper c : creepers) {
            double d = zain.distanceToSqr(c);
            if (d < bestDist) {
                bestDist = d;
                best = c;
            }
        }
        return best;
    }

    private static boolean isDefenseEnabled() {
        try {
            return ZainConfig.COMMON.enableAutoBaseDefense.get();
        } catch (IllegalStateException ignored) {
            return true;
        }
    }

    private static boolean isRepairEnabled() {
        try {
            return ZainConfig.COMMON.enableCreeperRepair.get();
        } catch (IllegalStateException ignored) {
            return true;
        }
    }
}
