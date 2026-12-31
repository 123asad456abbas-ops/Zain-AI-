package com.zainai.entity.ai;

import com.zainai.entity.ZainEntity;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.entity.monster.WitherSkeleton;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Evaluates hostile mob threats around Zain and the player.
 * Prioritizes priming creepers, dangerous bosses, mobs actively hurting the player,
 * and ranged shooters before standard melee mobs.
 */
public final class ThreatEvaluator {
    private ThreatEvaluator() {}

    /**
     * Multi-stage combat access assessment: separates detection from targeting and attacking.
     * Prevents Zain from swinging at mobs far below/above cliffs or behind solid walls.
     */
    public record CombatAccess(
        double horizontalDist,
        double verticalDiff,
        double hitboxDist,
        boolean hasClearLos,
        boolean withinMeleeHitbox,
        boolean verticalMeleeOk,
        boolean hasReachablePath,
        boolean canMeleeAttackNow,
        boolean canEngage,
        String reason
    ) {}

    public static CombatAccess evaluateAccess(ZainEntity zain, LivingEntity target, boolean checkNavPath) {
        if (zain == null || target == null || !target.isAlive()) {
            return new CombatAccess(999, 999, 999, false, false, false, false, false, false, "invalid_target");
        }
        double dx = target.getX() - zain.getX();
        double dz = target.getZ() - zain.getZ();
        double horiz = Math.hypot(dx, dz);
        double vertDiff = Math.abs((target.getY() + target.getBbHeight() * 0.5D) - (zain.getY() + zain.getBbHeight() * 0.5D));

        Vec3 eye = zain.getEyePosition();
        AABB box = target.getBoundingBox();
        double cx = Mth.clamp(eye.x, box.minX, box.maxX);
        double cy = Mth.clamp(eye.y, box.minY, box.maxY);
        double cz = Mth.clamp(eye.z, box.minZ, box.maxZ);
        double hitboxDist = eye.distanceTo(new Vec3(cx, cy, cz));

        boolean clearLos = MinecraftGameKnowledge.hasClearColliderLineOfSight(
            zain.level(), eye, new Vec3(target.getX(), target.getY() + target.getBbHeight() * 0.6D, target.getZ()), zain
        ) || MinecraftGameKnowledge.hasClearColliderLineOfSight(
            zain.level(), eye, new Vec3(cx, cy, cz), zain
        );

        double reach = MinecraftGameKnowledge.getEffectiveMeleeReach(target);
        boolean verticalMeleeOk = (target instanceof EnderDragon || target instanceof WitherBoss)
            ? vertDiff <= 5.0D
            : vertDiff <= 3.0D;
        boolean withinMelee = hitboxDist <= reach && verticalMeleeOk;
        boolean canMeleeNow = withinMelee && clearLos;

        boolean isBoss = target instanceof EnderDragon || target instanceof WitherBoss;
        boolean hasPath = true;
        if (checkNavPath && !canMeleeNow && !isBoss) {
            Path path = zain.getNavigation().createPath(target, 0);
            hasPath = path != null && (path.canReach() || vertDiff <= 3.5D && horiz <= 10.0D);
        }

        boolean canEngage = isBoss || canMeleeNow || (clearLos && vertDiff <= 14.0D && horiz <= 20.0D && (hasPath || vertDiff <= 4.0D));
        String reason = "ok";
        if (!clearLos && !withinMelee) reason = "wall_blocked";
        else if (!clearLos) reason = "wall_blocked";
        else if (!verticalMeleeOk && !hasPath) reason = target.getY() < zain.getY() ? "too_far_below" : "too_far_above";
        else if (!verticalMeleeOk) reason = "vertical_approach_needed";
        else if (!withinMelee) reason = "out_of_range";

        if (!isBoss && !clearLos && vertDiff > 4.5D) {
            canEngage = false;
            reason = target.getY() < zain.getY() ? "unreachable_below_wall" : "unreachable_above_wall";
        }
        return new CombatAccess(horiz, vertDiff, hitboxDist, clearLos, withinMelee, verticalMeleeOk, hasPath, canMeleeNow, canEngage, reason);
    }

    public static LivingEntity findHighestPriorityThreat(ZainEntity zain, Player owner, double radius) {
        AABB box = zain.getBoundingBox().inflate(radius, Math.min(10.0D, radius * 0.65D), radius);
        List<LivingEntity> candidates = zain.level().getEntitiesOfClass(
            LivingEntity.class,
            box,
            e -> e.isAlive() && e != zain && e != owner && isHostileThreat(e, zain, owner)
        );
        if (candidates.isEmpty()) return null;

        LivingEntity best = null;
        double bestScore = -1.0D;
        for (LivingEntity e : candidates) {
            boolean directDanger = e == zain.getLastHurtByMob()
                || (owner != null && (e == owner.getLastHurtByMob() || e == owner.getLastHurtMob()))
                || e instanceof EnderDragon
                || e instanceof WitherBoss;
            CombatAccess access = evaluateAccess(zain, e, !directDanger);
            if (!directDanger && !access.canEngage()) {
                continue; // Never pick cave/cliff mobs far above/below or behind walls as melee targets
            }
            if (directDanger && !access.hasClearLos() && access.verticalDiff() > 6.5D && !(e instanceof EnderDragon || e instanceof WitherBoss)) {
                continue;
            }
            double score = scoreThreat(e, zain, owner);
            if (!access.hasClearLos()) score -= 55.0D;
            if (!access.verticalMeleeOk()) score -= Math.min(60.0D, access.verticalDiff() * 6.0D);
            if (score > bestScore) {
                bestScore = score;
                best = e;
            }
        }
        return best;
    }

    public static boolean isHostileThreat(LivingEntity entity, ZainEntity zain, Player owner) {
        if (entity instanceof EnderDragon || entity instanceof WitherBoss) return true;
        if (entity instanceof Enemy) return true;
        if (owner != null && owner.getLastHurtByMob() == entity) return true;
        if (owner != null && owner.getLastHurtMob() == entity && !(entity instanceof Player)) return true;
        return zain.getLastHurtByMob() == entity;
    }

    public static double scoreThreat(LivingEntity mob, ZainEntity zain, Player owner) {
        double score = 10.0;
        double distZain = zain.distanceTo(mob);
        double distOwner = owner != null ? owner.distanceTo(mob) : distZain;

        // Strong priority if mob is actively threatening the player
        if (owner != null) {
            if (owner.getLastHurtByMob() == mob) score += 80.0;
            if (owner.getLastHurtMob() == mob) score += 60.0;
            if (distOwner < 6.0) score += 45.0;
            score += Math.max(0.0, 24.0 - distOwner);
        } else {
            score += Math.max(0.0, 24.0 - distZain);
        }

        if (mob instanceof Creeper creeper) {
            score += creeper.isIgnited() || creeper.getSwellDir() > 0 ? 120.0 : 50.0;
        } else if (mob instanceof WitherBoss) {
            score += 110.0;
        } else if (mob instanceof EnderDragon) {
            score += 105.0;
        } else if (mob instanceof Warden) {
            score += 95.0; // Dangerous - Zain warns & coordinates retreat/defense
        } else if (mob instanceof WitherSkeleton) {
            score += 55.0;
        } else if (mob instanceof Skeleton || mob instanceof Blaze || mob instanceof Ghast) {
            score += 35.0;
        } else if (mob instanceof EnderMan em && (em.isCreepy() || em.getTarget() == owner || em.getTarget() == zain)) {
            score += 50.0;
        }

        return score;
    }

    public static boolean isTooDangerousAlone(LivingEntity mob, ZainEntity zain) {
        if (mob instanceof Warden) return true;
        if (mob instanceof WitherBoss && zain.getHealth() < zain.getMaxHealth() * 0.45f) return true;
        if (mob instanceof Creeper c && (c.getSwellDir() > 0 || c.isIgnited()) && zain.distanceTo(c) < 5.0f) return true;
        // Count nearby hostile mobs crowding Zain to make smarter outnumbered retreats
        int crowdingHostiles = zain.level().getEntitiesOfClass(
            LivingEntity.class,
            zain.getBoundingBox().inflate(6.5D),
            e -> e.isAlive() && e != zain && e instanceof Enemy
        ).size();
        if (crowdingHostiles >= 4 && zain.getHealth() < zain.getMaxHealth() * 0.50f) return true;
        double threatRatio = MinecraftGameKnowledge.estimateOpponentThreatRatio(zain, mob);
        if (threatRatio > 0.65D && zain.getHealth() < zain.getMaxHealth() * 0.42f) return true;
        return zain.getHealth() < zain.getMaxHealth() * 0.30f;
    }
}
