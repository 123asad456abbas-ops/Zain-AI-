package com.zainai.entity.ai;

import com.zainai.data.SkillType;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.Creeper;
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
        if (target != null && target.isAlive() && zain.distanceTo(target) < 28.0f) return true;
        return lootPickupPos != null && lootWaitTicks > 0;
    }

    @Override
    public void start() {
        zain.setTarget(target);
        zain.setMood(ZainMood.FOCUSED);
        ZainInventoryManager.equipBestOffhandShield(zain);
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
                List<ItemEntity> drops = zain.level().getEntitiesOfClass(
                    ItemEntity.class,
                    new AABB(lootPickupPos).inflate(5.0),
                    ItemEntity::isAlive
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

        // 3. Bow combat when target is mid/far range and arrows are available
        int bowSlot = ZainInventoryManager.findBowSlot(zain.getBackpack());
        boolean hasArrow = ZainInventoryManager.countItem(zain.getBackpack(), Items.ARROW) > 0;
        if (bowSlot >= 0 && hasArrow && dist >= 7.5 && dist <= 18.0 && zain.hasLineOfSight(target)) {
            equipSlotToMainHand(bowSlot);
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

        // 5. Melee engagement with highest-damage sword or axe (no swapping loops)
        int weaponSlot = ZainInventoryManager.findBestWeaponSlot(zain.getBackpack());
        if (weaponSlot >= 0) {
            float bagScore = ZainInventoryManager.getMeleeWeaponScore(zain.getBackpack().getItem(weaponSlot));
            float handScore = ZainInventoryManager.getMeleeWeaponScore(zain.getMainHandItem());
            if (bagScore > handScore) {
                equipSlotToMainHand(weaponSlot);
            }
        }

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

    private void equipSlotToMainHand(int slot) {
        ItemStack desired = zain.getBackpack().getItem(slot);
        if (desired.isEmpty()) return;
        ItemStack oldMain = zain.getMainHandItem().copy();
        zain.setItemInHand(InteractionHand.MAIN_HAND, desired.copy());
        zain.getBackpack().setItem(slot, oldMain);
    }

    private void fireArrowAt(LivingEntity target) {
        if (!ZainInventoryManager.consumeItem(zain.getBackpack(), Items.ARROW, 1)) return;
        ItemStack bow = zain.getMainHandItem().getItem() instanceof BowItem ? zain.getMainHandItem() : new ItemStack(Items.BOW);
        AbstractArrow arrow = ProjectileUtil.getMobArrow(zain, bow, 1.0F);
        double dx = target.getX() - zain.getX();
        double dy = target.getY(0.3333333333333333D) - arrow.getY();
        double dz = target.getZ() - zain.getZ();
        double horiz = Math.sqrt(dx * dx + dz * dz);
        arrow.shoot(dx, dy + horiz * 0.2D, dz, 1.6F, 6.0F);
        zain.playSound(SoundEvents.ARROW_SHOOT, 0.9F, 1.0F / (zain.getRandom().nextFloat() * 0.4F + 0.8F));
        zain.level().addFreshEntity(arrow);
        zain.awardSkillXp(SkillType.COMBAT, 6, "ranged bow shot");
    }
}
