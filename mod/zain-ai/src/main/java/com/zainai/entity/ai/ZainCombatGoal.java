package com.zainai.entity.ai;

import com.zainai.data.SkillType;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.monster.RangedAttackMob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.phys.Vec3;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;

/**
 * Advanced Combat Goal:
 * - Prioritizes threats hurting the player or priming creepers.
 * - Uses swords/axes in melee, bows at range, and shields defensively.
 * - Dodges priming creepers and strafes around ranged skeletons.
 * - Retreats and raises shield when health drops below 30%.
 * - Safely collects dropped post-combat loot once the immediate threat is down.
 */
public class ZainCombatGoal extends Goal {
    private final ZainEntity zain;
    private LivingEntity target;
    private BlockPos lootPickupPos;
    private int lootWaitTicks = 0;
    private int attackCooldown = 0;
    private int bowCooldown = 0;
    private int shieldHoldTicks = 0;
    private int strafeDir = 1;

    public ZainCombatGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        LivingEntity forced = zain.getForcedCombatTarget();
        if (forced != null && forced.isAlive()) {
            this.target = forced;
            return true;
        }
        if (zain.getZainState() == ZainState.STAY && zain.getLastHurtByMob() == null && !zain.isProtectMode()) return false;
        Player owner = zain.getOwnerPlayer();
        double radius = zain.isProtectMode() ? 22.0 : 16.0;
        LivingEntity threat = ThreatEvaluator.findHighestPriorityThreat(zain, owner, radius);
        if (threat == null) return false;
        this.target = threat;
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        if (target != null && target.isAlive()) {
            float maxDist = (target instanceof EnderDragon || target instanceof WitherBoss) ? 72.0f : 28.0f;
            if (zain.distanceTo(target) < maxDist) return true;
        }
        return lootPickupPos != null && lootWaitTicks > 0;
    }

    @Override
    public void start() {
        zain.setTarget(target);
        zain.setMood(ZainMood.FOCUSED);
        ZainInventoryManager.equipBestOffhandShield(zain);
        ZainInventoryManager.equipBestCombatWeapon(zain, target);
        zain.setCurrentTask("Defending against " + target.getType().getDescription().getString());
    }

    @Override
    public void stop() {
        zain.stopUsingItem();
        target = null;
        lootPickupPos = null;
        lootWaitTicks = 0;
        zain.setTarget(null);
    }

    @Override
    public void tick() {
        if ((target == null || !target.isAlive()) && lootPickupPos != null) {
            if (lootWaitTicks-- > 0 && zain.getHealth() >= zain.getMaxHealth() * 0.4f) {
                long nowTick = zain.level().getGameTime();
                List<ItemEntity> drops = zain.level().getEntitiesOfClass(
                    ItemEntity.class,
                    new AABB(lootPickupPos).inflate(5.0),
                    it -> it.isAlive() && it.getPersistentData().getLong("ZainDroppedUntilTick") <= nowTick
                );
                if (!drops.isEmpty()) {
                    zain.getNavigation().moveTo(drops.get(0), 1.18D);
                    zain.setCurrentTask("Picking up combat drops");
                    return;
                }
            }
            lootPickupPos = null;
            lootWaitTicks = 0;
            return;
        }
        if (target == null || !target.isAlive()) return;
        if (attackCooldown > 0) attackCooldown--;
        if (bowCooldown > 0) bowCooldown--;

        zain.getLookControl().setLookAt(target, 30.0F, 30.0F);
        double dist = zain.distanceTo(target);

        // 1. Tactical retreat & shield when low HP or priming creeper/warden close
        if (ThreatEvaluator.isTooDangerousAlone(target, zain)) {
            Vec3 away = zain.position().subtract(target.position()).normalize();
            zain.getNavigation().moveTo(zain.getX() + away.x * 7.0, zain.getY(), zain.getZ() + away.z * 7.0, 1.32D);
            raiseShieldIfAvailable();
            zain.setMood(ZainMood.CAUTIOUS);
            zain.setCurrentTask("Backing off from " + target.getType().getDescription().getString());
            return;
        }

        // 2. Deflect ranged skeleton shots briefly with shield
        if (target instanceof RangedAttackMob && shieldHoldTicks <= 0 && dist > 4.5 && dist < 15.0 && zain.getRandom().nextInt(35) == 0) {
            shieldHoldTicks = 18;
        }
        if (shieldHoldTicks > 0) {
            shieldHoldTicks--;
            raiseShieldIfAvailable();
        } else {
            zain.stopUsingItem();
        }

        // 3. Bow combat (also prioritizes End Crystals during Ender Dragon fight; skips Endermen since they dodge arrows!)
        boolean hasBow = ZainInventoryManager.hasUsableBow(zain);
        boolean hasArrow = ZainInventoryManager.countItem(zain.getBackpack(), Items.ARROW) > 0;
        if (target instanceof EnderDragon && hasBow && hasArrow && bowCooldown <= 0) {
            List<EndCrystal> crystals = zain.level().getEntitiesOfClass(
                EndCrystal.class,
                zain.getBoundingBox().inflate(56.0),
                c -> c.isAlive() && zain.hasLineOfSight(c)
            );
            if (!crystals.isEmpty()) {
                crystals.sort(Comparator.comparingDouble(zain::distanceToSqr));
                EndCrystal crystal = crystals.get(0);
                ZainInventoryManager.equipBowIfAvailable(zain);
                zain.getLookControl().setLookAt(crystal, 35.0F, 35.0F);
                fireArrowAtEntity(crystal);
                bowCooldown = 34;
                zain.setCurrentTask("Destroying End Crystal!");
                return;
            }
        }
        boolean targetDodgesArrows = target instanceof EnderMan;
        double bowMaxRange = (target instanceof EnderDragon || target instanceof WitherBoss) ? 48.0 : 18.0;
        if (!targetDodgesArrows && hasBow && hasArrow && dist >= 7.5 && dist <= bowMaxRange && zain.hasLineOfSight(target)) {
            ZainInventoryManager.equipBowIfAvailable(zain);
            zain.getMoveControl().strafe(0.0F, 0.35F * strafeDir);
            if (zain.tickCount % 40 == 0) strafeDir = -strafeDir;
            if (bowCooldown <= 0) {
                fireArrowAt(target);
                bowCooldown = 36;
            }
            return;
        }

        // 4. Creeper hit-and-run dodge
        if (target instanceof Creeper creeper && creeper.getSwellDir() > 0) {
            Vec3 away = zain.position().subtract(target.position()).normalize();
            zain.getNavigation().moveTo(zain.getX() + away.x * 6.0, zain.getY(), zain.getZ() + away.z * 6.0, 1.35D);
            raiseShieldIfAvailable();
            return;
        }

        // 5. Melee engagement: Sword preferred normally, Axe vs shield-blocking target
        ZainInventoryManager.equipBestCombatWeapon(zain, target);

        zain.getNavigation().moveTo(target, 1.22D);
        if (dist <= 3.1 && attackCooldown <= 0) {
            zain.swing(InteractionHand.MAIN_HAND);
            zain.doHurtTarget(target);
            attackCooldown = 16;
            if (!target.isAlive()) {
                lootPickupPos = target.blockPosition().immutable();
                lootWaitTicks = 45;
                zain.awardSkillXp(SkillType.COMBAT, 14, "protected the player");
            }
        }
    }

    private void raiseShieldIfAvailable() {
        if (zain.getOffhandItem().getItem() instanceof ShieldItem) {
            zain.startUsingItem(InteractionHand.OFF_HAND);
        }
    }

    private void fireArrowAt(LivingEntity target) {
        fireArrowAtEntity(target);
    }

    private void fireArrowAtEntity(Entity target) {
        if (!ZainInventoryManager.consumeItem(zain.getBackpack(), Items.ARROW, 1)) return;
        ItemStack held = zain.getMainHandItem();
        boolean usingRealBow = held.getItem() instanceof BowItem;
        ItemStack bow = usingRealBow ? held : new ItemStack(Items.BOW);
        AbstractArrow arrow = ProjectileUtil.getMobArrow(zain, bow, 1.0F);
        double dx = target.getX() - zain.getX();
        double dy = (target.getY() + target.getBbHeight() * 0.45D) - arrow.getY();
        double dz = target.getZ() - zain.getZ();
        double horiz = Math.sqrt(dx * dx + dz * dz);
        arrow.shoot(dx, dy + horiz * 0.18D, dz, 1.8F, 4.5F);
        zain.playSound(SoundEvents.ARROW_SHOOT, 0.9F, 1.0F / (zain.getRandom().nextFloat() * 0.4F + 0.8F));
        zain.level().addFreshEntity(arrow);
        if (usingRealBow && !zain.level().isClientSide) {
            held.hurtAndBreak(1, zain, e -> e.broadcastBreakEvent(InteractionHand.MAIN_HAND));
        }
        zain.awardSkillXp(SkillType.COMBAT, 6, "ranged bow shot");
    }
}
