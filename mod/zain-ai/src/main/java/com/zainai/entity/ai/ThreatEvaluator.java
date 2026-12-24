package com.zainai.entity.ai;

import com.zainai.entity.ZainEntity;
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
import net.minecraft.world.phys.AABB;

import java.util.Comparator;
import java.util.List;

/**
 * Evaluates hostile mob threats around Zain and the player.
 * Prioritizes priming creepers, dangerous bosses, mobs actively hurting the player,
 * and ranged shooters before standard melee mobs.
 */
public final class ThreatEvaluator {
    private ThreatEvaluator() {}

    public static LivingEntity findHighestPriorityThreat(ZainEntity zain, Player owner, double radius) {
        AABB box = zain.getBoundingBox().inflate(radius);
        List<LivingEntity> candidates = zain.level().getEntitiesOfClass(
            LivingEntity.class,
            box,
            e -> e.isAlive() && e != zain && e != owner && isHostileThreat(e, zain, owner)
        );
        if (candidates.isEmpty()) return null;

        return candidates.stream()
            .max(Comparator.comparingDouble(e -> scoreThreat(e, zain, owner)))
            .orElse(null);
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
