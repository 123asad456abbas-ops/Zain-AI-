package com.zainai.entity.ai;

import com.zainai.entity.ZainEntity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.monster.RangedAttackMob;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Observes ONLY legitimate player-visible opponent state (velocity, jumping, blocking,
 * held weapons, strafing direction flips, and range changes) to adapt Zain's PvP tactics.
 * Never accesses hidden server state or tracks unseen entities.
 */
public final class OpponentBehaviorAnalyzer {
    public enum Archetype {
        BALANCED,
        AGGRESSIVE_RUSHER,
        DEFENSIVE_SHIELD,
        STRAFER,
        JUMP_CRITTER,
        RANGED_KITER,
        SPACING_CONTROLLER,
        CREEPER_SWELL
    }

    public static final class Profile {
        public final UUID entityId;
        public long lastSeenTick;
        public int sampleCount;
        public int rushSamples;
        public int retreatSamples;
        public int shieldSamples;
        public int jumpSamples;
        public int rangedSamples;
        public int strafeFlips;
        public int lastStrafeSign;
        public double lastDist = -1.0D;
        public boolean wasOnGround = true;
        public int preferredStrafeCounter = 1;
        public Archetype archetype = Archetype.BALANCED;

        Profile(UUID entityId, long nowTick) {
            this.entityId = entityId;
            this.lastSeenTick = nowTick;
        }
    }

    private static final int MAX_PROFILES = 24;
    private static final long EXPIRE_TICKS = 1200L; // 60 seconds
    private final Map<UUID, Profile> profiles = new HashMap<>();

    public Profile observe(ZainEntity zain, LivingEntity target, long gameTick) {
        if (target == null) return null;
        if (gameTick % 100L == 0L) prune(gameTick);

        Profile p = profiles.computeIfAbsent(target.getUUID(), id -> {
            if (profiles.size() >= MAX_PROFILES) {
                pruneOldest();
            }
            return new Profile(id, gameTick);
        });
        p.lastSeenTick = gameTick;
        p.sampleCount++;

        double dist = zain.distanceTo(target);
        Vec3 toTarget = target.position().subtract(zain.position());
        Vec3 horizTo = new Vec3(toTarget.x, 0.0D, toTarget.z);
        Vec3 right = horizTo.lengthSqr() > 1e-4
            ? new Vec3(-horizTo.z, 0.0D, horizTo.x).normalize()
            : new Vec3(1.0D, 0.0D, 0.0D);
        Vec3 vel = target.getDeltaMovement();
        Vec3 horizVel = new Vec3(vel.x, 0.0D, vel.z);

        // Observe closing / spacing speed
        if (p.lastDist > 0.0D) {
            double delta = dist - p.lastDist;
            if (delta < -0.10D) p.rushSamples++;
            else if (delta > 0.12D && dist > 3.2D) p.retreatSamples++;
        }
        p.lastDist = dist;

        // Observe lateral strafing & flips
        double lateral = horizVel.dot(right);
        if (Math.abs(lateral) > 0.05D) {
            int sign = lateral >= 0 ? 1 : -1;
            if (p.lastStrafeSign != 0 && sign != p.lastStrafeSign) {
                p.strafeFlips++;
            }
            p.lastStrafeSign = sign;
            // Counter-strafe opposite to opponent's lateral drift when fighting agile strafers
            p.preferredStrafeCounter = -sign;
        }

        // Observe jump-crit tendency
        boolean onGround = target.onGround();
        if (p.wasOnGround && !onGround && vel.y > 0.15D) {
            p.jumpSamples++;
        }
        p.wasOnGround = onGround;

        // Observe shield blocking
        ItemStack off = target.getOffhandItem();
        ItemStack main = target.getMainHandItem();
        if (target.isBlocking() || (target.isUsingItem() && (off.getItem() instanceof ShieldItem || main.getItem() instanceof ShieldItem))) {
            p.shieldSamples += 2;
        }

        // Observe ranged weapon usage
        if (target instanceof RangedAttackMob
            || main.getItem() instanceof BowItem
            || main.getItem() instanceof CrossbowItem
            || main.getItem() instanceof TridentItem) {
            p.rangedSamples++;
        }

        p.archetype = classify(target, p, dist);
        return p;
    }

    private Archetype classify(LivingEntity target, Profile p, double dist) {
        if (target instanceof Creeper c && (c.getSwellDir() > 0 || c.isIgnited())) {
            return Archetype.CREEPER_SWELL;
        }
        if (target instanceof EnderMan) {
            return Archetype.AGGRESSIVE_RUSHER;
        }
        int n = Math.max(1, p.sampleCount);
        if (p.shieldSamples >= Math.max(4, n / 4)) {
            return Archetype.DEFENSIVE_SHIELD;
        }
        if (p.rangedSamples >= Math.max(3, n / 3) && dist >= 4.5D) {
            return Archetype.RANGED_KITER;
        }
        if (p.jumpSamples >= Math.max(3, n / 6)) {
            return Archetype.JUMP_CRITTER;
        }
        if (p.strafeFlips >= 3) {
            return Archetype.STRAFER;
        }
        if (p.rushSamples > p.retreatSamples * 2 && p.rushSamples >= 4) {
            return Archetype.AGGRESSIVE_RUSHER;
        }
        if (p.retreatSamples >= 4 && p.retreatSamples >= p.rushSamples) {
            return Archetype.SPACING_CONTROLLER;
        }
        return Archetype.BALANCED;
    }

    private void prune(long gameTick) {
        Iterator<Map.Entry<UUID, Profile>> it = profiles.entrySet().iterator();
        while (it.hasNext()) {
            if (gameTick - it.next().getValue().lastSeenTick > EXPIRE_TICKS) {
                it.remove();
            }
        }
    }

    private void pruneOldest() {
        UUID oldestKey = null;
        long oldestTick = Long.MAX_VALUE;
        for (Map.Entry<UUID, Profile> e : profiles.entrySet()) {
            if (e.getValue().lastSeenTick < oldestTick) {
                oldestTick = e.getValue().lastSeenTick;
                oldestKey = e.getKey();
            }
        }
        if (oldestKey != null) profiles.remove(oldestKey);
    }

    public void clear() {
        profiles.clear();
    }
}
