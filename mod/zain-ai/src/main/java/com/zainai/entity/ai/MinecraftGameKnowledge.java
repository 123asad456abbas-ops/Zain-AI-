package com.zainai.entity.ai;

import com.zainai.entity.ZainEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.RangedAttackMob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.HoeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.ShovelItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * Deterministic Minecraft 1.20.1 game-mechanics knowledge helper.
 * Uses real Minecraft registries, attributes, enchantment formulas, and block/entity state
 * so combat timing, critical hits, weapon roles, and hazard checks rely on actual game rules
 * rather than guesses or artificial stat boosts.
 */
public final class MinecraftGameKnowledge {
    private static final double VANILLA_BASE_ATTACK_SPEED = 4.0D;

    private MinecraftGameKnowledge() {}

    // ---- Weapon & Version-Safe Item Recognition ----

    /**
     * Checks whether an ItemStack is a mace-type weapon added by a backport/mod.
     * NEVER references Items.MACE directly because vanilla Minecraft 1.20.1 does not include it.
     */
    public static boolean isMaceItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id == null) return false;
        String path = id.getPath();
        return path.equals("mace") || path.endsWith("_mace");
    }

    /**
     * Checks whether any installed mod or backport registers a mace item in this runtime.
     */
    public static boolean isMaceSupportedInRuntime() {
        for (ResourceLocation key : ForgeRegistries.ITEMS.getKeys()) {
            String path = key.getPath();
            if (path.equals("mace") || path.endsWith("_mace")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether an ItemStack is a spear-type weapon provided by a mod (not in vanilla 1.20.1).
     */
    public static boolean isSpearItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id == null) return false;
        String path = id.getPath();
        return path.equals("spear") || path.endsWith("_spear");
    }

    public static boolean isMeleeWeapon(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        Item item = stack.getItem();
        return item instanceof SwordItem
            || item instanceof AxeItem
            || item instanceof TridentItem
            || isMaceItem(stack)
            || isSpearItem(stack);
    }

    public static boolean isRangedWeapon(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        Item item = stack.getItem();
        return item instanceof BowItem
            || item instanceof CrossbowItem
            || item instanceof TridentItem;
    }

    public static int getRemainingDurability(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.isDamageableItem()) return Integer.MAX_VALUE;
        return Math.max(0, stack.getMaxDamage() - stack.getDamageValue());
    }

    public static boolean isAlmostBroken(ItemStack stack, int threshold) {
        return stack != null && !stack.isEmpty() && stack.isDamageableItem()
            && getRemainingDurability(stack) <= Math.max(1, threshold);
    }

    // ---- Real Vanilla 1.9+ Attack Cooldown & Critical-Hit Physics ----

    /**
     * Authentic vanilla Java attack speed (swings per second) for each weapon category.
     */
    public static double getAttackSpeedForItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return VANILLA_BASE_ATTACK_SPEED;
        Item item = stack.getItem();
        if (item instanceof SwordItem) return 1.6D;
        if (isMaceItem(stack)) return 0.6D;
        if (item instanceof TridentItem) return 1.1D;
        if (item instanceof PickaxeItem) return 1.2D;
        if (item instanceof ShovelItem) return 1.0D;
        if (item instanceof AxeItem axe) {
            float tierDmg = axe.getTier().getAttackDamageBonus();
            if (tierDmg >= 3.0f) return 1.0D; // diamond / netherite axe
            if (tierDmg >= 2.0f) return 0.9D; // iron axe
            if (tierDmg <= 0.0f) return 1.0D; // gold axe
            return 0.8D; // wood / stone axe
        }
        if (item instanceof HoeItem hoe) {
            float lvl = hoe.getTier().getLevel();
            return Math.min(4.0D, 1.0D + lvl);
        }
        if (isSpearItem(stack)) return 1.25D;
        return VANILLA_BASE_ATTACK_SPEED;
    }

    /**
     * Full attack cooldown period in game ticks (20 ticks/sec) matching Java Edition.
     */
    public static int getFullCooldownTicks(ItemStack stack) {
        double speed = Math.max(0.25D, getAttackSpeedForItem(stack));
        return Math.max(5, (int) Math.ceil(20.0D / speed));
    }

    /**
     * Vanilla Java Edition attack cooldown strength: ratio clamped to [0, 1].
     * Damage scaling formula used by vanilla players: 0.2 + 0.8 * ratio^2.
     */
    public static float getAttackStrengthScale(ItemStack stack, int ticksSinceLastAttack) {
        int full = getFullCooldownTicks(stack);
        if (full <= 0) return 1.0f;
        float ratio = (ticksSinceLastAttack + 0.5f) / full;
        return Math.max(0.0f, Math.min(1.0f, ratio));
    }

    public static float getVanillaCooldownDamageMultiplier(float strengthScale) {
        float clamped = Math.max(0.0f, Math.min(1.0f, strengthScale));
        return 0.2f + clamped * clamped * 0.8f;
    }

    /**
     * Exact vanilla Java Edition critical-hit preconditions:
     * - Attacker is falling (fallDistance > 0 && vertical velocity < -0.02)
     * - Not on ground, not on climbable, not in water/lava
     * - Not blinded, not riding a vehicle
     * - Not sprinting (Java requires sprint off at the moment of the crit hit!)
     * - Attack cooldown strength > 0.9
     */
    public static boolean canPerformCriticalHit(ZainEntity zain, float attackStrength) {
        return attackStrength > 0.90f
            && zain.fallDistance > 0.0f
            && zain.getDeltaMovement().y < -0.02D
            && !zain.onGround()
            && !zain.onClimbable()
            && !zain.isInWater()
            && !zain.isInLava()
            && !zain.hasEffect(MobEffects.BLINDNESS)
            && !zain.isPassenger()
            && !zain.isSprinting();
    }

    /**
     * Checks whether a smash attack with a modded/backport mace is feasible right now.
     * Standard smash rule requires falling >= 1.5 blocks with clear fall velocity.
     */
    public static boolean canPerformMaceSmash(ZainEntity zain, ItemStack held) {
        return isMaceItem(held)
            && !zain.onGround()
            && !zain.isInWater()
            && !zain.isFallFlying()
            && zain.fallDistance >= 1.5f
            && zain.getDeltaMovement().y < -0.08D;
    }

    /**
     * Computes additional enchantment damage bonus against the real target MobType.
     */
    public static float getEnchantmentDamageBonus(ItemStack weapon, LivingEntity target) {
        if (weapon == null || weapon.isEmpty() || target == null) return 0f;
        MobType mobType = target.getMobType();
        return EnchantmentHelper.getDamageBonus(weapon, mobType);
    }

    public static int getKnockbackLevel(ItemStack weapon) {
        return (weapon == null || weapon.isEmpty()) ? 0 : EnchantmentHelper.getItemEnchantmentLevel(Enchantments.KNOCKBACK, weapon);
    }

    public static int getFireAspectLevel(ItemStack weapon) {
        return (weapon == null || weapon.isEmpty()) ? 0 : EnchantmentHelper.getItemEnchantmentLevel(Enchantments.FIRE_ASPECT, weapon);
    }

    public static int getArmorEnchantScore(ItemStack armor) {
        if (armor == null || armor.isEmpty()) return 0;
        int prot = EnchantmentHelper.getItemEnchantmentLevel(Enchantments.ALL_DAMAGE_PROTECTION, armor);
        int fire = EnchantmentHelper.getItemEnchantmentLevel(Enchantments.FIRE_PROTECTION, armor);
        int blast = EnchantmentHelper.getItemEnchantmentLevel(Enchantments.BLAST_PROTECTION, armor);
        int proj = EnchantmentHelper.getItemEnchantmentLevel(Enchantments.PROJECTILE_PROTECTION, armor);
        int feather = EnchantmentHelper.getItemEnchantmentLevel(Enchantments.FALL_PROTECTION, armor);
        int unbr = EnchantmentHelper.getItemEnchantmentLevel(Enchantments.UNBREAKING, armor);
        int thorns = EnchantmentHelper.getItemEnchantmentLevel(Enchantments.THORNS, armor);
        int mend = EnchantmentHelper.getItemEnchantmentLevel(Enchantments.MENDING, armor);
        return prot * 8 + fire * 3 + blast * 3 + proj * 3 + feather * 4 + unbr * 2 + thorns * 2 + mend * 5;
    }

    /**
     * Legitimate effective reach in blocks for Zain (matches Java survival player reach).
     */
    public static double getEffectiveMeleeReach(LivingEntity target) {
        if (target instanceof EnderDragon) return 4.6D;
        if (target instanceof WitherBoss) return 4.0D;
        return 3.05D;
    }

    // ---- Environment & Hazard Checks ----

    public static boolean isHazardBlock(BlockState state) {
        if (state == null) return false;
        return state.is(Blocks.LAVA)
            || state.is(Blocks.FIRE)
            || state.is(Blocks.SOUL_FIRE)
            || state.is(Blocks.MAGMA_BLOCK)
            || state.is(Blocks.CACTUS)
            || state.is(Blocks.SWEET_BERRY_BUSH)
            || state.is(Blocks.CAMPFIRE)
            || state.is(Blocks.SOUL_CAMPFIRE)
            || state.is(Blocks.POWDER_SNOW)
            || state.is(Blocks.WITHER_ROSE);
    }

    /**
     * Checks if stepping toward {@code worldDir} from Zain's feet leads into a hazard or 3+ block drop.
     * Used by S-tapping, strafing, and dodging so Zain never backs off a cliff or into lava.
     */
    public static boolean isDirectionSafe(Level level, BlockPos feetPos, Vec3 worldDir, double stepDist) {
        if (worldDir.lengthSqr() < 1e-5) return true;
        Vec3 norm = worldDir.normalize();
        int tx = (int) Math.floor(feetPos.getX() + 0.5D + norm.x * stepDist);
        int tz = (int) Math.floor(feetPos.getZ() + 0.5D + norm.z * stepDist);
        BlockPos targetFeet = new BlockPos(tx, feetPos.getY(), tz);
        if (!level.hasChunkAt(targetFeet) || !level.isInWorldBounds(targetFeet)) return false;

        BlockState body = level.getBlockState(targetFeet);
        BlockState head = level.getBlockState(targetFeet.above());
        if (isHazardBlock(body) || isHazardBlock(head)) return false;
        // Require passable space (allow climbing 1 block up)
        if (!body.getCollisionShape(level, targetFeet).isEmpty()) {
            BlockPos stepUp = targetFeet.above();
            if (!level.getBlockState(stepUp).getCollisionShape(level, stepUp).isEmpty()
                || !level.getBlockState(stepUp.above()).getCollisionShape(level, stepUp.above()).isEmpty()) {
                return false;
            }
            return true;
        }
        // Check drop depth under target (allow up to 2 blocks drop)
        for (int dy = 1; dy <= 3; dy++) {
            BlockPos below = targetFeet.below(dy);
            if (!level.hasChunkAt(below)) return false;
            BlockState st = level.getBlockState(below);
            if (isHazardBlock(st)) return false;
            if (!st.getCollisionShape(level, below).isEmpty() || st.is(Blocks.WATER)) {
                return true;
            }
        }
        return false; // 3+ block drop
    }

    public static boolean isWaterEvaporatingDimension(Level level) {
        return level != null && level.dimensionType().ultraWarm();
    }

    /**
     * Estimates an opponent's combat archetype key purely from visible game state.
     */
    public static String getOpponentCategoryKey(LivingEntity entity) {
        if (entity == null) return "unknown";
        if (entity instanceof Player) return "player";
        if (entity instanceof EnderDragon) return "ender_dragon";
        if (entity instanceof WitherBoss) return "wither";
        if (entity instanceof Creeper) return "creeper";
        if (entity instanceof EnderMan) return "enderman";
        if (entity instanceof RangedAttackMob) return "ranged_mob";
        if (entity instanceof Enemy) return "melee_mob";
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath();
    }

    /**
     * Computes a compact armor defense rating for any visible LivingEntity (including Zain or opponents).
     */
    public static float estimateEntityArmorValue(LivingEntity entity) {
        if (entity == null) return 0f;
        float total = (float) entity.getArmorValue();
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack st = entity.getItemBySlot(slot);
            if (st.getItem() instanceof ArmorItem armor) {
                total += armor.getToughness() * 0.5f;
            }
        }
        return total;
    }

    /**
     * Evaluates rough melee threat ratio (opponent DPS proxy vs Zain effective HP) for fight-or-flight decisions.
     */
    public static double estimateOpponentThreatRatio(ZainEntity zain, LivingEntity target) {
        double myHp = Math.max(1.0D, zain.getHealth());
        double myArmorFactor = 1.0D - Math.min(0.70D, estimateEntityArmorValue(zain) * 0.032D);
        double enemyDmg = 3.0D;
        if (target.getAttributes().hasAttribute(Attributes.ATTACK_DAMAGE)) {
            enemyDmg = Math.max(enemyDmg, target.getAttributeValue(Attributes.ATTACK_DAMAGE));
        }
        ItemStack enemyHand = target.getMainHandItem();
        if (enemyHand.getItem() instanceof SwordItem s) enemyDmg = Math.max(enemyDmg, 1.0D + s.getDamage());
        if (enemyHand.getItem() instanceof AxeItem a) enemyDmg = Math.max(enemyDmg, 1.0D + a.getAttackDamage());
        if (isMaceItem(enemyHand)) enemyDmg = Math.max(enemyDmg, 7.0D);
        double effectiveHit = Math.max(0.5D, enemyDmg * myArmorFactor);
        return effectiveHit / myHp;
    }

    public static Direction approximateCardinal(Vec3 v) {
        if (Math.abs(v.x) >= Math.abs(v.z)) {
            return v.x >= 0 ? Direction.EAST : Direction.WEST;
        }
        return v.z >= 0 ? Direction.SOUTH : Direction.NORTH;
    }

    /**
     * Returns true when a shield can meaningfully block an incoming threat right now.
     */
    public static boolean isShieldEffectiveAgainst(ZainEntity zain, LivingEntity target) {
        if (!(zain.getOffhandItem().getItem() instanceof ShieldItem)) return false;
        if (target == null || !target.isAlive()) return false;
        // Don't hold shield helplessly against an axe rusher right next to us unless hurt
        if (target.getMainHandItem().getItem() instanceof AxeItem && zain.distanceTo(target) < 3.6f && zain.getHealth() > 8.0f) {
            return false;
        }
        return true;
    }

    /**
     * Checks if {@code food} is an edible item worth consuming in combat/survival.
     */
    public static boolean isEmergencyHealItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return stack.is(Items.ENCHANTED_GOLDEN_APPLE)
            || stack.is(Items.GOLDEN_APPLE)
            || stack.is(Items.POTION);
    }
}
