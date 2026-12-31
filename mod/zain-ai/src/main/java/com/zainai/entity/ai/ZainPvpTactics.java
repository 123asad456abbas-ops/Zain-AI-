package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.entity.ZainEntity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Deterministic human-like PvP movement & timing engine for Zain:
 * - Authentic W-tapping (brief sprint release after landing a hit, then clean sprint re-engage).
 * - Authentic S-tapping (brief safe backward spacing step with hazard/cliff check).
 * - Dynamic strafing with non-robotic cadence flips & opponent counter-strafing.
 * - Critical-hit jump timing (jump when cooldown >= 72%, drop sprint during falling crit window).
 * - Reactive projectile dodging against visible incoming arrows/tridents/fireballs.
 * - Optional mace smash evaluation ONLY when a modded/backport mace is equipped.
 */
public final class ZainPvpTactics {
    public enum MoveStyle {
        APPROACH,
        WTAP_RESET,
        STAP_SPACE,
        STRAFE_COMBO,
        CRIT_JUMP,
        DODGE_PROJECTILE,
        MACE_DROP,
        RETREAT
    }

    private MoveStyle currentStyle = MoveStyle.APPROACH;
    private int wTapTicks = 0;
    private int sTapTicks = 0;
    private int strafeDir = 1;
    private int strafeSwitchTimer = 26;
    private int critAttemptCooldown = 0;
    private int projectileDodgeTicks = 0;
    private Vec3 dodgeDir = Vec3.ZERO;
    private boolean critSwingPlanned = false;
    private String lastTechnique = "melee";

    public MoveStyle getCurrentStyle() { return currentStyle; }
    public String getLastTechnique() { return lastTechnique; }
    public boolean isCritSwingPlanned() { return critSwingPlanned; }

    public void reset() {
        currentStyle = MoveStyle.APPROACH;
        wTapTicks = 0;
        sTapTicks = 0;
        critAttemptCooldown = 0;
        projectileDodgeTicks = 0;
        dodgeDir = Vec3.ZERO;
        critSwingPlanned = false;
        lastTechnique = "melee";
    }

    public void tickTimers() {
        if (wTapTicks > 0) wTapTicks--;
        if (sTapTicks > 0) sTapTicks--;
        if (critAttemptCooldown > 0) critAttemptCooldown--;
        if (projectileDodgeTicks > 0) projectileDodgeTicks--;
        if (--strafeSwitchTimer <= 0) {
            strafeDir = -strafeDir;
            // Non-robotic irregular switch intervals
            strafeSwitchTimer = 18 + (int) (Math.random() * 28);
        }
    }

    /**
     * Called right after Zain lands a melee hit to trigger realistic W-tap or S-tap sprint reset.
     */
    public void onMeleeHitLanded(
        ZainEntity zain,
        LivingEntity target,
        double dist,
        boolean wasCrit,
        OpponentBehaviorAnalyzer.Profile profile,
        CombatExperienceMemory mem,
        String oppKey
    ) {
        if (!ZainConfig.COMMON.enableAdvancedPvpMechanics.get()) return;
        double wScore = mem != null ? mem.getTechniqueScore(oppKey, "wtap") : 0.55D;
        double sScore = mem != null ? mem.getTechniqueScore(oppKey, "stap") : 0.50D;

        boolean aggressiveEnemy = profile != null && profile.archetype == OpponentBehaviorAnalyzer.Archetype.AGGRESSIVE_RUSHER;
        boolean critterEnemy = profile != null && profile.archetype == OpponentBehaviorAnalyzer.Archetype.JUMP_CRITTER;

        // S-tap when enemy is crowding too close or rushing aggressively
        boolean wantSTap = (dist < 2.25D && (aggressiveEnemy || critterEnemy || sScore > wScore + 0.08D))
            || (dist < 1.95D);
        Vec3 away = safeHorizontalDir(zain.position().subtract(target.position()));

        if (wantSTap && MinecraftGameKnowledge.isDirectionSafe(zain.level(), zain.blockPosition(), away, 1.35D)) {
            sTapTicks = 4 + zain.getRandom().nextInt(3); // 4-6 ticks backstep (0.2-0.3s)
            wTapTicks = 0;
            zain.setSprinting(false);
            currentStyle = MoveStyle.STAP_SPACE;
            lastTechnique = "stap";
        } else if (!wasCrit || dist >= 2.2D) {
            // Classic Java W-tap: release sprint briefly (3-5 ticks) for extra knockback combo reset
            wTapTicks = 3 + zain.getRandom().nextInt(3);
            sTapTicks = 0;
            zain.setSprinting(false);
            currentStyle = MoveStyle.WTAP_RESET;
            lastTechnique = "wtap";
        }
    }

    /**
     * Checks visible incoming projectiles heading near Zain and prepares a perpendicular dodge.
     */
    public boolean tryPrepareProjectileDodge(ZainEntity zain) {
        if (projectileDodgeTicks > 0) return true;
        Level level = zain.level();
        AABB scan = zain.getBoundingBox().inflate(10.0D);
        List<Projectile> projectiles = level.getEntitiesOfClass(
            Projectile.class,
            scan,
            p -> p.isAlive() && p.getOwner() != zain && !p.onGround()
        );
        Vec3 myCenter = zain.position().add(0.0D, zain.getBbHeight() * 0.5D, 0.0D);
        for (Projectile proj : projectiles) {
            Vec3 vel = proj.getDeltaMovement();
            if (vel.lengthSqr() < 0.08D) continue;
            Vec3 toMe = myCenter.subtract(proj.position());
            double dist = toMe.length();
            if (dist < 0.8D || dist > 11.0D) continue;
            double approachCos = vel.normalize().dot(toMe.normalize());
            if (approachCos < 0.82D) continue; // Not aimed toward Zain

            Vec3 perp = new Vec3(-vel.z, 0.0D, vel.x);
            if (perp.lengthSqr() < 1e-4) continue;
            perp = perp.normalize().scale(strafeDir);
            if (!MinecraftGameKnowledge.isDirectionSafe(level, zain.blockPosition(), perp, 1.5D)) {
                perp = perp.scale(-1.0D);
                if (!MinecraftGameKnowledge.isDirectionSafe(level, zain.blockPosition(), perp, 1.5D)) {
                    continue;
                }
            }
            dodgeDir = perp;
            projectileDodgeTicks = 8;
            currentStyle = MoveStyle.DODGE_PROJECTILE;
            return true;
        }
        return false;
    }

    /**
     * Executes tick-level movement combining W-tap, S-tap, strafing, crit-jumps, dodging,
     * and optional mace drop timing. Returns {@code true} if Zain should swing NOW.
     */
    public boolean executeMeleeMovementAndDecideSwing(
        ZainEntity zain,
        LivingEntity target,
        double dist,
        float attackStrength,
        ItemStack heldWeapon,
        OpponentBehaviorAnalyzer.Profile profile,
        CombatExperienceMemory mem,
        String oppKey
    ) {
        double reach = MinecraftGameKnowledge.getEffectiveMeleeReach(target);
        Level level = zain.level();
        Vec3 toTarget = safeHorizontalDir(target.position().subtract(zain.position()));
        Vec3 away = toTarget.scale(-1.0D);

        // Counter-strafe opposite to agile strafers
        if (profile != null && profile.archetype == OpponentBehaviorAnalyzer.Archetype.STRAFER && strafeSwitchTimer < 10) {
            strafeDir = profile.preferredStrafeCounter;
        }

        Vec3 right = new Vec3(-toTarget.z, 0.0D, toTarget.x);
        Vec3 strafeVec = right.scale(strafeDir);
        if (!MinecraftGameKnowledge.isDirectionSafe(level, zain.blockPosition(), strafeVec, 1.4D)) {
            strafeDir = -strafeDir;
            strafeVec = right.scale(strafeDir);
        }

        // 1. Reactive projectile dodge takes brief priority
        if (projectileDodgeTicks > 0 && dodgeDir.lengthSqr() > 0.01D) {
            currentStyle = MoveStyle.DODGE_PROJECTILE;
            zain.getNavigation().stop();
            Vec3 cur = zain.getDeltaMovement();
            zain.setDeltaMovement(dodgeDir.x * 0.28D, cur.y, dodgeDir.z * 0.28D);
            zain.setSprinting(true);
            return dist <= reach && attackStrength >= 0.92f;
        }

        // 2. W-tap sprint reset phase (brief release, still strafing subtly)
        if (wTapTicks > 0) {
            currentStyle = MoveStyle.WTAP_RESET;
            zain.setSprinting(false);
            zain.getNavigation().stop();
            zain.getMoveControl().strafe(0.05F, 0.42F * strafeDir);
            return false;
        }

        // 3. S-tap spacing phase (brief safe backward step)
        if (sTapTicks > 0) {
            if (MinecraftGameKnowledge.isDirectionSafe(level, zain.blockPosition(), away, 1.25D)) {
                currentStyle = MoveStyle.STAP_SPACE;
                zain.setSprinting(false);
                zain.getNavigation().stop();
                Vec3 cur = zain.getDeltaMovement();
                zain.setDeltaMovement(away.x * 0.20D + strafeVec.x * 0.06D, cur.y, away.z * 0.20D + strafeVec.z * 0.06D);
                return false;
            }
            sTapTicks = 0; // Abort immediately if backing up became unsafe
        }

        // 4. Optional modded/backport Mace smash drop check
        boolean maceEquipped = MinecraftGameKnowledge.isMaceItem(heldWeapon);
        if (maceEquipped && MinecraftGameKnowledge.canPerformMaceSmash(zain, heldWeapon)) {
            currentStyle = MoveStyle.MACE_DROP;
            lastTechnique = "mace_smash";
            zain.setSprinting(false);
            // Steer cleanly over target while falling for smash hit
            zain.getNavigation().moveTo(target, 1.15D);
            return dist <= reach + 0.65D && zain.fallDistance >= 1.8f;
        }

        // 5. Critical-hit jump decision (respect real game mechanics & experience score)
        boolean advPvp = ZainConfig.COMMON.enableAdvancedPvpMechanics.get();
        double critPref = mem != null ? mem.getTechniqueScore(oppKey, "crit_hit") : 0.55D;
        boolean enemyShielding = target.isBlocking();
        boolean critSafeEnv = !zain.isInWater() && !zain.isInLava() && !zain.onClimbable() && !zain.isPassenger();
        double vertGap = Math.abs((target.getY() + target.getBbHeight() * 0.5D) - (zain.getY() + zain.getBbHeight() * 0.5D));
        boolean shouldTryCrit = advPvp && critSafeEnv && !enemyShielding
            && vertGap <= 2.2D
            && zain.hasLineOfSight(target)
            && zain.getHealth() >= zain.getMaxHealth() * 0.35f
            && dist >= 1.6D && dist <= reach + 1.15D
            && (critPref >= 0.35D || zain.getRandom().nextFloat() < 0.30f);

        // If already airborne and FALLING -> execute authentic crit timing!
        if (critSwingPlanned && !zain.onGround() && critSafeEnv) {
            currentStyle = MoveStyle.CRIT_JUMP;
            lastTechnique = "crit_hit";
            // CRITICAL: Sprint MUST be off during the falling swing so Java registers a real crit!
            zain.setSprinting(false);
            zain.getNavigation().moveTo(target, 1.05D);
            if (zain.getDeltaMovement().y < -0.04D && zain.fallDistance > 0.05f
                && dist <= reach && attackStrength >= 0.91f) {
                critSwingPlanned = false;
                return true;
            }
            // Don't swing prematurely while still rising — wait for apex/fall!
            return false;
        } else if (zain.onGround()) {
            critSwingPlanned = false;
        }

        // Launch a crit jump when attack cooldown is nearly ready & enemy isn't far
        if (shouldTryCrit && zain.onGround() && critAttemptCooldown <= 0
            && attackStrength >= 0.68f && attackStrength <= 0.98f && dist <= reach + 0.55D) {
            // Avoid jumping directly into low ceiling or hazard
            if (level.isEmptyBlock(zain.blockPosition().above(2))) {
                currentStyle = MoveStyle.CRIT_JUMP;
                zain.setSprinting(false);
                zain.getJumpControl().jump();
                critSwingPlanned = true;
                critAttemptCooldown = 20 + zain.getRandom().nextInt(14);
                return false;
            }
        }

        // 6. Standard approach & dynamic strafe combo
        if (dist > reach + 1.2D) {
            currentStyle = MoveStyle.APPROACH;
            boolean canSprint = zain.getFoodLevel() > 6 && !zain.isShiftKeyDown();
            zain.setSprinting(canSprint);
            zain.getNavigation().moveTo(target, canSprint ? 1.32D : 1.15D);
            return false;
        }

        // Inside close combat range: circle strafe + maintain spacing without bumping through target
        currentStyle = MoveStyle.STRAFE_COMBO;
        lastTechnique = "strafe";
        float forward = dist > reach - 0.55D ? 0.85F : dist < 1.65D ? -0.25F : 0.20F;
        if (forward < 0f && !MinecraftGameKnowledge.isDirectionSafe(level, zain.blockPosition(), away, 1.1D)) {
            forward = 0.0F;
        }
        zain.setSprinting(forward > 0.5F && zain.getFoodLevel() > 6);
        zain.getNavigation().stop();
        zain.getMoveControl().strafe(forward, 0.52F * strafeDir);

        // Swing ONLY when attack cooldown is legitimately full (>= 0.90) & in real reach
        return dist <= reach && attackStrength >= 0.91f;
    }

    private static Vec3 safeHorizontalDir(Vec3 raw) {
        Vec3 h = new Vec3(raw.x, 0.0D, raw.z);
        if (h.lengthSqr() < 1e-5) return new Vec3(1.0D, 0.0D, 0.0D);
        return h.normalize();
    }
}
