package com.zainai.entity.ai;

import com.zainai.config.ZainConfig;
import com.zainai.data.SkillType;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.monster.RangedAttackMob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Advanced Human-Like PvP & Survival Combat Goal:
 * Observe -> Analyze opponent -> Evaluate risk/benefit -> Select gear ->
 * Execute W-tap/S-tap/strafe/crit-jump/projectile-dodge/ranged/shield-break ->
 * Verify real hit/crit/shield-break -> Record outcome in persistent CombatExperienceMemory.
 *
 * Uses strictly legitimate Minecraft 1.20.1 mechanics — zero fake crits or artificial damage buffs.
 */
public class ZainCombatGoal extends Goal {
    private final ZainEntity zain;
    private final OpponentBehaviorAnalyzer analyzer = new OpponentBehaviorAnalyzer();
    private final ZainPvpTactics tactics = new ZainPvpTactics();

    private LivingEntity target;
    private OpponentBehaviorAnalyzer.Profile targetProfile;
    private BlockPos lootPickupPos;
    private int lootWaitTicks = 0;
    private int bowCooldown = 0;
    private int shieldHoldTicks = 0;
    private int analyzeTicker = 0;
    private int weaponSwapCooldown = 0;
    private int healCooldown = 0;
    private int retreatLogCooldown = 0;
    private int unreachableTicks = 0;
    private double bestApproachDist = Double.MAX_VALUE;
    private final Map<UUID, Long> unreachableMobCooldowns = new ConcurrentHashMap<>();

    public ZainCombatGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        long nowTick = zain.level().getGameTime();
        com.zainai.brain.ZainUnifiedBrainEngine.TaskAuthorization cur =
            com.zainai.brain.ZainUnifiedBrainEngine.getActiveAuthorization(zain.getUUID(), nowTick);
        if (cur != null && "survive".equals(cur.executionOwner())
            && (zain.isInLava() || zain.isOnFire() || (zain.isInWater() && zain.getAirSupply() < 80))) {
            return false;
        }
        LivingEntity forced = zain.getForcedCombatTarget();
        if (forced != null && forced.isAlive() && !isMobCoolingDown(forced.getUUID(), nowTick)) {
            ThreatEvaluator.CombatAccess acc = ThreatEvaluator.evaluateAccess(zain, forced, true);
            if (acc.canEngage() || forced instanceof EnderDragon || forced instanceof WitherBoss) {
                this.target = forced;
                return true;
            }
        }
        if (zain.getZainState() == ZainState.STAY && zain.getLastHurtByMob() == null && !zain.isProtectMode()) return false;
        Player owner = zain.getOwnerPlayer();
        double radius = zain.isProtectMode() ? 22.0 : 16.0;
        LivingEntity threat = ThreatEvaluator.findHighestPriorityThreat(zain, owner, radius);
        if (threat == null || isMobCoolingDown(threat.getUUID(), nowTick)) return false;
        this.target = threat;
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        if (target != null && target.isAlive()) {
            if (unreachableTicks > 65) return false;
            float maxDist = (target instanceof EnderDragon || target instanceof WitherBoss) ? 72.0f : 26.0f;
            if (zain.distanceTo(target) < maxDist) return true;
        }
        return lootPickupPos != null && lootWaitTicks > 0;
    }

    private boolean isMobCoolingDown(UUID mobId, long nowTick) {
        Long until = unreachableMobCooldowns.get(mobId);
        if (until == null) return false;
        if (nowTick >= until) {
            unreachableMobCooldowns.remove(mobId);
            return false;
        }
        return true;
    }

    private void abandonUnreachableTarget(ServerLevel sl, String reason, long nowTick) {
        if (target != null) {
            unreachableMobCooldowns.entrySet().removeIf(e -> nowTick >= e.getValue());
            unreachableMobCooldowns.put(target.getUUID(), nowTick + 200L);
            if (unreachableMobCooldowns.size() > 64) {
                unreachableMobCooldowns.entrySet().removeIf(e -> nowTick >= e.getValue());
                if (unreachableMobCooldowns.size() > 64) {
                    var it = unreachableMobCooldowns.keySet().iterator();
                    if (it.hasNext()) { it.next(); it.remove(); }
                }
            }
            ZainDecisionCycle.recordDecision(
                zain.getUUID(), ZainSavedData.get(sl), ZainDecisionCycle.Phase.VERIFY, "combat:abandon",
                "Abandoned unreachable " + target.getType().getDescription().getString() + " (" + reason + ")"
            );
            com.zainai.brain.ZainCognitiveEngine.recordActionOutcome(
                zain.getUUID(), ZainSavedData.get(sl), "combat:" + MinecraftGameKnowledge.getOpponentCategoryKey(target),
                false, reason, nowTick
            );
        }
        com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "combat", nowTick, reason);
        zain.getNavigation().stop();
        zain.setTarget(null);
        target = null;
        unreachableTicks = 0;
        bestApproachDist = Double.MAX_VALUE;
    }

    @Override
    public void start() {
        tactics.reset();
        analyzeTicker = 0;
        weaponSwapCooldown = 0;
        unreachableTicks = 0;
        bestApproachDist = target != null ? zain.distanceTo(target) : Double.MAX_VALUE;
        int leasePri = (target instanceof EnderDragon || target instanceof WitherBoss) ? 92 : 75;
        com.zainai.brain.ZainUnifiedBrainEngine.authorizeExecution(
            zain.getUUID(), "combat", leasePri, "combat", target != null ? target.getType().getDescription().getString() : "hostile",
            "neutralize or evade threat", zain.level().getGameTime(), 240
        );
        zain.setTarget(target);
        zain.setMood(ZainMood.FOCUSED);
        equipBestOffhandForHealth();
        ZainInventoryManager.equipBestCombatWeapon(zain, target);
        zain.setCurrentTask("Defending against " + target.getType().getDescription().getString());
    }

    @Override
    public void stop() {
        zain.stopUsingItem();
        zain.setSprinting(false);
        com.zainai.brain.ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "combat", zain.level().getGameTime(), "combat stopped");
        tactics.reset();
        target = null;
        targetProfile = null;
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
                    zain.getNavigation().moveTo(drops.get(0), 1.28D);
                    zain.setCurrentTask("Picking up combat drops");
                    return;
                }
            }
            lootPickupPos = null;
            lootWaitTicks = 0;
            return;
        }
        if (target == null || !target.isAlive()) return;
        if (!(zain.level() instanceof ServerLevel sl)) return;

        long nowTick = sl.getGameTime();
        ZainSavedData data = ZainSavedData.get(sl);
        CombatExperienceMemory mem = data.getCombatExperience();
        String oppKey = MinecraftGameKnowledge.getOpponentCategoryKey(target);

        tactics.tickTimers();
        if (bowCooldown > 0) bowCooldown--;
        if (weaponSwapCooldown > 0) weaponSwapCooldown--;
        if (healCooldown > 0) healCooldown--;
        if (retreatLogCooldown > 0) retreatLogCooldown--;

        // 1. Observe opponent behavior on configurable cadence
        if (ZainConfig.COMMON.enableOpponentAdaptation.get() && --analyzeTicker <= 0) {
            analyzeTicker = Math.max(1, ZainConfig.COMMON.pvpDecisionIntervalTicks.get());
            targetProfile = analyzer.observe(zain, target, nowTick);
        }

        zain.getLookControl().setLookAt(target, 35.0F, 35.0F);
        double dist = zain.distanceTo(target);

        // 1b. Vertical & wall-obstruction combat access validation (separate detection from attacking!)
        boolean isBoss = target instanceof EnderDragon || target instanceof WitherBoss;
        ThreatEvaluator.CombatAccess access = ThreatEvaluator.evaluateAccess(zain, target, !isBoss && dist > 3.2D);
        if (!isBoss) {
            if (dist + 0.6D < bestApproachDist) {
                bestApproachDist = dist;
                unreachableTicks = Math.max(0, unreachableTicks - 2);
            } else if (!access.canMeleeAttackNow()) {
                unreachableTicks++;
            } else {
                unreachableTicks = 0;
            }
            if (!access.hasClearLos() && !access.hasReachablePath() && access.verticalDiff() > 3.5D) {
                abandonUnreachableTarget(sl, access.reason(), nowTick);
                return;
            }
            if (unreachableTicks > 55 && !access.canMeleeAttackNow()) {
                abandonUnreachableTarget(sl, access.reason(), nowTick);
                return;
            }
        }

        // Keep offhand smart (Totem at critically low HP, otherwise Shield)
        equipBestOffhandForHealth();

        // 2. Risk/Benefit Fight-or-Flight + Emergency Healing
        boolean tooDangerous = ThreatEvaluator.isTooDangerousAlone(target, zain)
            || (zain.getHealth() < zain.getMaxHealth() * 0.25f && MinecraftGameKnowledge.estimateOpponentThreatRatio(zain, target) > 0.45D);
        if (tooDangerous) {
            Vec3 away = safeHorizontal(zain.position().subtract(target.position()));
            if (!MinecraftGameKnowledge.isDirectionSafe(sl, zain.blockPosition(), away, 2.0D)) {
                // Turn perpendicular if backing up leads into lava/cliff
                away = new Vec3(-away.z, 0.0D, away.x);
            }
            zain.setSprinting(true);
            zain.getNavigation().moveTo(zain.getX() + away.x * 7.5D, zain.getY(), zain.getZ() + away.z * 7.5D, 1.34D);
            raiseShieldIfEffective();
            tryEmergencyHealInCombat(sl);
            zain.setMood(ZainMood.CAUTIOUS);
            zain.setCurrentTask("Tactical retreat from " + target.getType().getDescription().getString());
            if (retreatLogCooldown <= 0) {
                retreatLogCooldown = 160;
                mem.recordTechnique(oppKey, "retreat", true, false, nowTick);
            }
            return;
        }

        // 3. Reactive Projectile Dodge (visible incoming arrows/tridents/fireballs)
        if (ZainConfig.COMMON.enableAdvancedPvpMechanics.get() && tactics.tryPrepareProjectileDodge(zain)) {
            if (dist > 3.5D) {
                raiseShieldIfEffective();
            }
        }

        // 4. Shield defense against aiming shooters / incoming attacks
        boolean shooterAiming = target instanceof RangedAttackMob
            && dist > 3.5D && dist < 18.0D
            && (target.isUsingItem() || zain.getRandom().nextInt(18) == 0);
        boolean enemyRaisingBow = (target.getMainHandItem().getItem() instanceof BowItem
            || target.getMainHandItem().getItem() instanceof CrossbowItem)
            && target.isUsingItem() && dist > 3.2D;
        if ((shooterAiming || enemyRaisingBow) && shieldHoldTicks <= 0
            && MinecraftGameKnowledge.isShieldEffectiveAgainst(zain, target)) {
            shieldHoldTicks = 20;
        }
        if (shieldHoldTicks > 0) {
            shieldHoldTicks--;
            raiseShieldIfEffective();
        } else if (zain.isUsingItem() && zain.getUseItem().getItem() instanceof ShieldItem) {
            zain.stopUsingItem();
        }

        // 5. Creeper swell dodge
        if (target instanceof Creeper creeper && (creeper.getSwellDir() > 0 || creeper.isIgnited())) {
            Vec3 away = safeHorizontal(zain.position().subtract(target.position()));
            zain.setSprinting(true);
            zain.getNavigation().moveTo(zain.getX() + away.x * 6.5D, zain.getY(), zain.getZ() + away.z * 6.5D, 1.38D);
            raiseShieldIfEffective();
            zain.setCurrentTask("Dodging priming Creeper!");
            return;
        }

        // 6. Ranged combat (End Crystals during Ender Dragon fight, Bow / Crossbow at range; skip Endermen!)
        boolean hasBow = ZainInventoryManager.hasUsableBow(zain);
        boolean hasCrossbow = ZainInventoryManager.hasUsableCrossbow(zain);
        boolean hasArrow = ZainInventoryManager.countItem(zain.getBackpack(), Items.ARROW) > 0;
        if (target instanceof EnderDragon && hasBow && hasArrow && bowCooldown <= 0) {
            List<EndCrystal> crystals = sl.getEntitiesOfClass(
                EndCrystal.class,
                zain.getBoundingBox().inflate(56.0D),
                c -> c.isAlive() && zain.hasLineOfSight(c)
            );
            if (!crystals.isEmpty()) {
                crystals.sort(Comparator.comparingDouble(zain::distanceToSqr));
                EndCrystal crystal = crystals.get(0);
                ZainInventoryManager.equipBowIfAvailable(zain);
                zain.getLookControl().setLookAt(crystal, 35.0F, 35.0F);
                fireProjectileAtEntity(crystal, false);
                bowCooldown = 34;
                zain.setCurrentTask("Destroying End Crystal!");
                return;
            }
        }
        boolean targetDodgesArrows = target instanceof EnderMan;
        double rangedMax = (target instanceof EnderDragon || target instanceof WitherBoss) ? 48.0D : 20.0D;
        boolean preferRanged = (dist >= 7.5D && dist <= rangedMax)
            || (targetProfile != null && targetProfile.archetype == OpponentBehaviorAnalyzer.Archetype.RANGED_KITER && dist >= 5.8D);
        if (!targetDodgesArrows && (hasBow || hasCrossbow) && hasArrow && preferRanged && zain.hasLineOfSight(target)) {
            if (weaponSwapCooldown <= 0) {
                boolean switched = hasBow ? ZainInventoryManager.equipBowIfAvailable(zain)
                    : ZainInventoryManager.equipCrossbowIfAvailable(zain);
                if (switched) weaponSwapCooldown = 8;
            }
            zain.getNavigation().stop();
            zain.getMoveControl().strafe(dist > 14.0D ? 0.35F : -0.10F, 0.42F * (zain.tickCount % 60 < 30 ? 1 : -1));
            if (bowCooldown <= 0) {
                boolean isCross = zain.getMainHandItem().getItem() instanceof CrossbowItem;
                fireProjectileAtEntity(target, isCross);
                mem.recordTechnique(oppKey, isCross ? "crossbow" : "bow", true, false, nowTick);
                bowCooldown = isCross ? 30 : 34;
            }
            return;
        }

        // 7. Tactical weapon switching (avoid unnecessary swap spam)
        if (weaponSwapCooldown <= 0) {
            boolean wantMace = MinecraftGameKnowledge.isMaceSupportedInRuntime()
                && !zain.onGround() && zain.fallDistance >= 1.8f
                && ZainInventoryManager.findMaceSlot(zain.getBackpack()) >= 0;
            boolean changed;
            if (wantMace) {
                changed = ZainInventoryManager.equipMaceIfAvailable(zain);
            } else {
                changed = ZainInventoryManager.equipBestCombatWeapon(zain, target);
            }
            if (changed) {
                weaponSwapCooldown = target.isBlocking() ? 4 : 10;
            }
        }

        // 7b. Vertical/wall gate before melee tactics: never swing at a wall or jump uselessly at a cliff edge!
        if (!isBoss && (!access.verticalMeleeOk() || !access.hasClearLos())) {
            zain.setSprinting(false);
            if (access.hasReachablePath()) {
                zain.getNavigation().moveTo(target, 1.18D);
                zain.setCurrentTask("Finding safe route to " + target.getType().getDescription().getString());
            } else {
                abandonUnreachableTarget(sl, access.reason(), nowTick);
            }
            return;
        }

        // 8. Execute deterministic PvP movement & decide exact cooldown-accurate swing timing
        ItemStack held = zain.getMainHandItem();
        float attackStrength = zain.getCurrentAttackStrength();
        boolean shouldSwing = tactics.executeMeleeMovementAndDecideSwing(
            zain, target, dist, attackStrength, held, targetProfile, mem, oppKey
        );

        // Final mandatory attack validation: alive, hitbox reach, vertical alignment, AND clear line of sight
        if (shouldSwing && target.isAlive() && access.canMeleeAttackNow()) {
            // Stop holding shield right before swinging so hits register naturally
            if (zain.isUsingItem() && zain.getUseItem().getItem() instanceof ShieldItem) {
                zain.stopUsingItem();
            }
            String plannedTech = tactics.getLastTechnique();
            boolean wasBlocking = target.isBlocking();
            zain.swing(InteractionHand.MAIN_HAND);
            boolean hit = zain.doHurtTarget(target);
            boolean wasCrit = zain.wasLastHitCritical();
            boolean brokeShield = zain.didLastHitBreakShield();
            boolean killed = !target.isAlive();

            if (brokeShield) {
                mem.recordTechnique(oppKey, "shield_break", true, false, nowTick);
            } else if (wasBlocking && !hit) {
                mem.recordTechnique(oppKey, "shield_break", false, false, nowTick);
            }

            mem.recordAttackOutcome(oppKey, wasCrit ? "crit_hit" : plannedTech, hit, wasCrit, killed, nowTick);
            if (hit) {
                com.zainai.brain.ZainCognitiveEngine.recordCombatAssistEngagement(zain, target, true, killed, nowTick);
            }

            if (hit && !killed) {
                tactics.onMeleeHitLanded(zain, target, dist, wasCrit, targetProfile, mem, oppKey);
            }
            if (killed) {
                lootPickupPos = target.blockPosition().immutable();
                lootWaitTicks = 30;
                zain.awardSkillXp(SkillType.COMBAT, wasCrit ? 18 : 14, wasCrit ? "critical combat finish" : "protected the player");
            }
        }
    }

    private void equipBestOffhandForHealth() {
        if (zain.getHealth() < zain.getMaxHealth() * 0.30f) {
            if (ZainInventoryManager.equipEmergencyTotemOffhand(zain)) return;
        }
        ZainInventoryManager.equipBestOffhandShield(zain);
    }

    private void raiseShieldIfEffective() {
        if (MinecraftGameKnowledge.isShieldEffectiveAgainst(zain, target)) {
            zain.startUsingItem(InteractionHand.OFF_HAND);
        }
    }

    private void tryEmergencyHealInCombat(ServerLevel sl) {
        if (healCooldown > 0 || zain.getHealth() >= zain.getMaxHealth() * 0.55f) return;
        var inv = zain.getBackpack();
        int potSlot = ZainInventoryManager.findHealingPotionSlot(inv);
        if (potSlot >= 0) {
            ItemStack pot = inv.getItem(potSlot);
            for (var eff : net.minecraft.world.item.alchemy.PotionUtils.getMobEffects(pot)) {
                zain.addEffect(new net.minecraft.world.effect.MobEffectInstance(eff));
            }
            pot.shrink(1);
            if (pot.isEmpty()) inv.setItem(potSlot, new ItemStack(Items.GLASS_BOTTLE));
            inv.setChanged();
            zain.playSound(SoundEvents.GENERIC_DRINK, 0.85f, 1.0f);
            healCooldown = 60;
            zain.setCurrentTask("Using healing potion!");
            return;
        }
        int gappleSlot = ZainInventoryManager.findFoodSlot(inv, true);
        if (gappleSlot >= 0) {
            ItemStack food = inv.getItem(gappleSlot);
            var props = food.getFoodProperties(zain);
            if (props != null) {
                zain.setFoodLevel(Math.min(20, zain.getFoodLevel() + props.getNutrition()));
                zain.heal(Math.max(2.0f, props.getNutrition() * 0.7f));
                if (food.is(Items.GOLDEN_APPLE) || food.is(Items.ENCHANTED_GOLDEN_APPLE)) {
                    zain.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.REGENERATION, 100, 1));
                    zain.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.ABSORPTION, 2400, 0));
                }
                food.shrink(1);
                if (food.isEmpty()) inv.setItem(gappleSlot, ItemStack.EMPTY);
                inv.setChanged();
                zain.playSound(SoundEvents.GENERIC_EAT, 0.85f, 1.0f);
                healCooldown = 45;
                zain.setCurrentTask("Eating to recover HP!");
            }
        }
    }

    private void fireProjectileAtEntity(Entity target, boolean crossbow) {
        ItemStack held = zain.getMainHandItem();
        if (!(held.getItem() instanceof BowItem) && !(held.getItem() instanceof CrossbowItem)) return;
        if (!ZainInventoryManager.consumeItem(zain.getBackpack(), Items.ARROW, 1)) return;
        AbstractArrow arrow = ProjectileUtil.getMobArrow(zain, held, 1.0F);
        double speed = crossbow ? 2.65D : 2.20D;
        double horiz0 = Math.sqrt(
            Math.pow(target.getX() - zain.getX(), 2) + Math.pow(target.getZ() - zain.getZ(), 2)
        );
        double flightTime = horiz0 / speed;
        Vec3 vel = target.getDeltaMovement();
        double predX = target.getX() + vel.x * flightTime * 0.65D;
        double predY = (target.getY() + target.getBbHeight() * 0.52D) + vel.y * flightTime * 0.35D;
        double predZ = target.getZ() + vel.z * flightTime * 0.65D;

        double dx = predX - zain.getX();
        double dy = predY - arrow.getY();
        double dz = predZ - zain.getZ();
        double horiz = Math.sqrt(dx * dx + dz * dz);
        arrow.shoot(dx, dy + horiz * (crossbow ? 0.14D : 0.19D), dz, (float) speed, crossbow ? 1.8F : 2.4F);
        zain.playSound(crossbow ? SoundEvents.CROSSBOW_SHOOT : SoundEvents.ARROW_SHOOT, 0.9F, 1.0F / (zain.getRandom().nextFloat() * 0.4F + 0.8F));
        zain.level().addFreshEntity(arrow);
        if (!zain.level().isClientSide) {
            held.hurtAndBreak(1, zain, e -> e.broadcastBreakEvent(InteractionHand.MAIN_HAND));
        }
        zain.awardSkillXp(SkillType.COMBAT, 6, crossbow ? "crossbow shot" : "ranged bow shot");
    }

    private static Vec3 safeHorizontal(Vec3 raw) {
        Vec3 h = new Vec3(raw.x, 0.0D, raw.z);
        return h.lengthSqr() < 1e-5 ? new Vec3(1.0D, 0.0D, 0.0D) : h.normalize();
    }
}
