package com.zainai.entity.ai;

import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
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
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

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

    // ---- Structured Minecraft 1.20.1 World, Item, Survival & Progression Knowledge ----

    /** Tracks epistemic certainty so Zain never invents world information. */
    public enum KnowledgeSource {
        VISIBLE,
        KNOWN_WORLD_STATE,
        REMEMBERED,
        UNKNOWN
    }

    public enum ItemCategory {
        LOG,
        PLANK,
        TOOL,
        WEAPON,
        ARMOR,
        ORE,
        INGOT_MINERAL,
        FOOD,
        SEED_CROP,
        UTILITY_BLOCK,
        STORAGE,
        LIGHTING,
        REDSTONE,
        TRANSPORT,
        BUILDING,
        OTHER
    }

    public record WorldSnapshot(
        String dimensionId,
        int x,
        int y,
        int z,
        int chunkX,
        int chunkZ,
        int minBuildY,
        int maxBuildY,
        String biomePath,
        boolean isMountain,
        int blockLight,
        int skyLight,
        long dayTime,
        boolean isDay,
        boolean isRaining,
        boolean isThundering,
        String standingBlockId,
        float standingHardness,
        boolean inWater,
        boolean inLava,
        KnowledgeSource source
    ) {
        public String toCompactSummary() {
            return String.format(
                "%s (%d,%d,%d chunk %d,%d) biome=%s%s light(b=%d,s=%d) %s%s",
                dimensionId, x, y, z, chunkX, chunkZ, biomePath,
                isMountain ? "[mountain]" : "",
                blockLight, skyLight,
                isDay ? "day" : "night",
                isThundering ? "/thunder" : (isRaining ? "/rain" : "")
            );
        }
    }

    public record ItemKnowledge(
        String registryId,
        ItemCategory category,
        int maxStackSize,
        int maxDurability,
        String toolType,
        boolean hasCraftingRecipe,
        boolean hasSmeltingRecipe,
        boolean renewable,
        boolean obtainableHere,
        boolean existsInRuntime
    ) {}

    public record SurvivalDiagnosis(
        float health,
        float maxHealth,
        int foodLevel,
        float armorValue,
        String primaryRisk,
        String riskReason,
        List<String> harmfulEffects,
        boolean needsEmergencyHeal,
        boolean needsFood,
        boolean needsShelter,
        boolean safeToFight
    ) {
        public String toCompactSummary() {
            String eff = harmfulEffects.isEmpty() ? "" : " effects=" + String.join(",", harmfulEffects);
            return String.format("HP=%.0f/%.0f Food=%d Armor=%.0f Risk=%s (%s)%s",
                health, maxHealth, foodLevel, armorValue, primaryRisk, riskReason, eff);
        }
    }

    public record ProgressionStage(
        int stageNumber,
        String stageName,
        String nextGoal,
        String resourceTarget,
        int suggestedCount,
        String reason
    ) {}

    private static final Map<ResourceLocation, Boolean> CRAFT_RECIPE_CACHE = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, Boolean> SMELT_RECIPE_CACHE = new ConcurrentHashMap<>();

    /**
     * Checks whether a block/item registry ID actually exists in this runtime (vanilla or modded).
     */
    public static boolean doesItemExistInRuntime(String registryId) {
        if (registryId == null || registryId.isBlank()) return false;
        ResourceLocation rl = ResourceLocation.tryParse(registryId.trim());
        return rl != null && ForgeRegistries.ITEMS.containsKey(rl);
    }

    /**
     * Reads authoritative live world state at {@code pos}. Returns UNKNOWN snapshot if chunk is unloaded.
     */
    public static WorldSnapshot inspectWorld(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.hasChunkAt(pos)) {
            return new WorldSnapshot(
                "unknown", 0, 0, 0, 0, 0, -64, 320, "unknown", false,
                0, 0, 0L, true, false, false, "unknown", 0f, false, false, KnowledgeSource.UNKNOWN
            );
        }
        String dimId = level.dimension().location().toString();
        Holder<Biome> biomeHolder = level.getBiome(pos);
        String biomePath = biomeHolder.unwrapKey().map(k -> k.location().getPath()).orElse("unknown");
        boolean mountain = ZainMiningPlanner.isMountainBiome(level, pos);
        int blockLight = level.getBrightness(LightLayer.BLOCK, pos);
        int skyLight = level.getBrightness(LightLayer.SKY, pos);
        long dayTime = level.getDayTime() % 24000L;
        BlockPos below = pos.below();
        BlockState floor = level.hasChunkAt(below) ? level.getBlockState(below) : Blocks.AIR.defaultBlockState();
        String floorId = BuiltInRegistries.BLOCK.getKey(floor.getBlock()).toString();
        float hardness = level.hasChunkAt(below) ? floor.getDestroySpeed(level, below) : 0f;
        BlockState here = level.getBlockState(pos);
        return new WorldSnapshot(
            dimId,
            pos.getX(), pos.getY(), pos.getZ(),
            pos.getX() >> 4, pos.getZ() >> 4,
            level.getMinBuildHeight(), level.getMaxBuildHeight(),
            biomePath, mountain, blockLight, skyLight,
            dayTime, level.isDay(), level.isRaining(), level.isThundering(),
            floorId, hardness,
            here.is(Blocks.WATER), here.is(Blocks.LAVA),
            KnowledgeSource.KNOWN_WORLD_STATE
        );
    }

    /**
     * Authoritative collision-block line-of-sight check between two world positions.
     * Prevents attacking or targeting through solid walls, cliffs, or ceilings.
     */
    public static boolean hasClearColliderLineOfSight(Level level, Vec3 from, Vec3 to, LivingEntity ignoreEntity) {
        if (level == null || from == null || to == null) return false;
        if (ignoreEntity == null) return false;
        HitResult hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, ignoreEntity));
        return hit.getType() == HitResult.Type.MISS;
    }

    /**
     * Checks whether a block is safely solid underfoot (collision shape non-empty and not a hazard).
     */
    public static boolean isSolidSafeSupport(Level level, BlockPos pos) {
        if (level == null || pos == null || !level.hasChunkAt(pos)) return false;
        BlockState st = level.getBlockState(pos);
        if (isHazardBlock(st)) return false;
        return !st.getCollisionShape(level, pos).isEmpty();
    }

    /**
     * Classifies any ItemStack using real Minecraft Forge 1.20.1 registries, tags, and RecipeManager.
     * Caches recipe checks per item ID for zero per-tick overhead.
     */
    public static ItemKnowledge inspectItem(ServerLevel level, ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return new ItemKnowledge("minecraft:air", ItemCategory.OTHER, 0, 0, "none", false, false, false, false, true);
        }
        Item item = stack.getItem();
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(item);
        String regId = id != null ? id.toString() : "unknown";
        ItemCategory cat = classifyItem(stack, regId);
        String toolType = resolveToolType(stack);

        boolean hasCraft = false;
        boolean hasSmelt = false;
        if (level != null && id != null) {
            if (CRAFT_RECIPE_CACHE.size() > 2048) CRAFT_RECIPE_CACHE.clear();
            if (SMELT_RECIPE_CACHE.size() > 2048) SMELT_RECIPE_CACHE.clear();
            hasCraft = CRAFT_RECIPE_CACHE.computeIfAbsent(id, k -> {
                for (CraftingRecipe r : level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING)) {
                    if (r.getResultItem(level.registryAccess()).is(item)) return true;
                }
                return false;
            });
            hasSmelt = SMELT_RECIPE_CACHE.computeIfAbsent(id, k -> {
                for (SmeltingRecipe r : level.getRecipeManager().getAllRecipesFor(RecipeType.SMELTING)) {
                    if (r.getResultItem(level.registryAccess()).is(item)) return true;
                }
                return false;
            });
        }

        boolean renewable = cat == ItemCategory.LOG || cat == ItemCategory.PLANK
            || cat == ItemCategory.FOOD || cat == ItemCategory.SEED_CROP
            || regId.contains("iron") || regId.contains("gold") || regId.contains("emerald");
        boolean obtainable = level == null || isLikelyObtainableInDimension(level, regId);
        return new ItemKnowledge(
            regId, cat, stack.getMaxStackSize(),
            stack.isDamageableItem() ? stack.getMaxDamage() : 0,
            toolType, hasCraft, hasSmelt, renewable, obtainable, id != null
        );
    }

    private static ItemCategory classifyItem(ItemStack stack, String regId) {
        Item item = stack.getItem();
        if (stack.is(ItemTags.LOGS)) return ItemCategory.LOG;
        if (stack.is(ItemTags.PLANKS)) return ItemCategory.PLANK;
        if (item instanceof ArmorItem) return ItemCategory.ARMOR;
        if (isMeleeWeapon(stack) || item instanceof BowItem || item instanceof CrossbowItem) return ItemCategory.WEAPON;
        if (item instanceof PickaxeItem || item instanceof AxeItem || item instanceof ShovelItem || item instanceof HoeItem) return ItemCategory.TOOL;
        if (stack.isEdible()) return ItemCategory.FOOD;
        if (regId.endsWith("_ore") || regId.contains("raw_iron") || regId.contains("raw_gold") || regId.contains("raw_copper")) return ItemCategory.ORE;
        if (regId.endsWith("_ingot") || regId.contains("diamond") || regId.contains("emerald") || regId.contains("lapis") || regId.contains("quartz") || regId.contains("coal")) return ItemCategory.INGOT_MINERAL;
        if (regId.contains("seed") || regId.contains("sapling") || regId.contains("wheat") || regId.contains("carrot") || regId.contains("potato")) return ItemCategory.SEED_CROP;
        if (regId.contains("chest") || regId.contains("barrel") || regId.contains("hopper") || regId.contains("shulker")) return ItemCategory.STORAGE;
        if (regId.contains("torch") || regId.contains("lantern") || regId.contains("glowstone")) return ItemCategory.LIGHTING;
        if (regId.contains("redstone") || regId.contains("repeater") || regId.contains("comparator") || regId.contains("piston") || regId.contains("observer") || regId.contains("lever") || regId.contains("button")) return ItemCategory.REDSTONE;
        if (regId.contains("boat") || regId.contains("minecart") || regId.contains("rail") || regId.contains("saddle") || regId.contains("elytra")) return ItemCategory.TRANSPORT;
        if (regId.contains("crafting_table") || regId.contains("furnace") || regId.contains("smoker") || regId.contains("anvil") || regId.contains("enchanting") || regId.contains("bed")) return ItemCategory.UTILITY_BLOCK;
        if (regId.contains("stone") || regId.contains("cobble") || regId.contains("brick") || regId.contains("glass") || regId.contains("stair") || regId.contains("slab") || regId.contains("fence") || regId.contains("door") || regId.contains("trapdoor")) return ItemCategory.BUILDING;
        return ItemCategory.OTHER;
    }

    private static String resolveToolType(ItemStack stack) {
        Item item = stack.getItem();
        if (item instanceof PickaxeItem) return "pickaxe";
        if (item instanceof AxeItem) return "axe";
        if (item instanceof ShovelItem) return "shovel";
        if (item instanceof HoeItem) return "hoe";
        if (item instanceof SwordItem) return "sword";
        if (item instanceof BowItem) return "bow";
        if (item instanceof CrossbowItem) return "crossbow";
        if (item instanceof TridentItem) return "trident";
        if (item instanceof ShieldItem) return "shield";
        if (isMaceItem(stack)) return "mace";
        return "none";
    }

    private static boolean isLikelyObtainableInDimension(ServerLevel level, String regId) {
        boolean inNether = level.dimension().equals(Level.NETHER);
        boolean inEnd = level.dimension().equals(Level.END);
        if (regId.contains("ancient_debris") || regId.contains("nether_quartz") || regId.contains("blaze") || regId.contains("netherite")) {
            return inNether;
        }
        if (regId.contains("chorus") || regId.contains("shulker") || regId.contains("elytra") || regId.contains("end_stone")) {
            return inEnd;
        }
        return !inEnd || regId.contains("end");
    }

    /**
     * Explains WHY Zain currently has a survival problem from real game state (not just raw HP numbers).
     */
    public static SurvivalDiagnosis diagnoseSurvival(ZainEntity zain, ServerLevel level) {
        float hp = zain.getHealth();
        float maxHp = Math.max(1.0f, zain.getMaxHealth());
        int food = zain.getFoodLevel();
        float armor = estimateEntityArmorValue(zain);
        List<String> harmful = new ArrayList<>();
        for (MobEffectInstance eff : zain.getActiveEffects()) {
            if (eff.getEffect().getCategory() == MobEffectCategory.HARMFUL) {
                harmful.add(eff.getEffect().getDisplayName().getString());
            }
        }

        String primaryRisk = "none";
        String reason = "Healthy and stable";
        boolean needsHeal = hp < maxHp * 0.45f;
        boolean needsFood = food <= 10;
        boolean needsShelter = level != null && !level.isDay() && level.dimension().equals(Level.OVERWORLD)
            && level.getBrightness(LightLayer.BLOCK, zain.blockPosition()) <= 4;

        if (zain.isInLava()) {
            primaryRisk = "lava";
            reason = "Standing inside lava — taking continuous fire damage";
            needsHeal = true;
        } else if (zain.isOnFire()) {
            primaryRisk = "fire";
            reason = "On fire — losing HP over time";
            needsHeal = true;
        } else if (zain.isInWater() && zain.getAirSupply() < 80) {
            primaryRisk = "drowning";
            reason = "Oxygen critically low underwater";
        } else if (zain.isInWall()) {
            primaryRisk = "suffocation";
            reason = "Head trapped inside a solid block";
        } else if (!harmful.isEmpty()) {
            primaryRisk = "status_effect";
            reason = "Affected by " + String.join(", ", harmful);
        } else if (hp < maxHp * 0.30f) {
            primaryRisk = "low_health";
            reason = "Health critically low — avoid risky combat and heal";
            needsHeal = true;
        } else if (food <= 6) {
            primaryRisk = "starvation";
            reason = "Hunger too low to sprint or regenerate health naturally";
            needsFood = true;
        } else if (needsShelter && armor < 8.0f) {
            primaryRisk = "dark_exposed_night";
            reason = "Nighttime darkness with low armor — hostile mobs can spawn nearby";
        }

        boolean safeToFight = hp >= maxHp * 0.35f && !zain.isInLava() && !zain.isInWall()
            && !(zain.isInWater() && zain.getAirSupply() < 80);
        return new SurvivalDiagnosis(hp, maxHp, food, armor, primaryRisk, reason, harmful, needsHeal, needsFood, needsShelter, safeToFight);
    }

    /**
     * Evaluates Zain's actual progression state from real inventory, gear, armor, and world state.
     * Never blindly follows a hardcoded order.
     */
    public static ProgressionStage evaluateProgression(ZainEntity zain, ServerLevel level, ZainSavedData data) {
        SimpleContainer inv = zain.getBackpack();
        int wood = ZainResourcePlanner.countAllWoodValue(inv);
        int cobble = ZainResourcePlanner.countCobbleAndStone(inv);
        int iron = ZainResourcePlanner.countIron(inv);
        int food = ZainResourcePlanner.countAllFood(inv);
        int diamond = ZainResourcePlanner.countDiamond(inv);
        int pickTier = ZainResourcePlanner.getBestToolTierLevel(zain, "pickaxe");
        int armor = ZainResourcePlanner.getArmorDefenseTotal(zain);
        String dimId = level != null ? level.dimension().location().toString() : "minecraft:overworld";
        boolean hasHome = data != null && (data.getHome(dimId) != null || data.getPersonalHomePos() != null);

        if (wood < 8 && pickTier == 0) {
            return new ProgressionStage(1, "Starting Survival", "Collect basic wood logs", "wood", 12,
                "Need wood for crafting table, sticks, and first wooden tools");
        }
        if (pickTier < 2 && cobble < 8) {
            return new ProgressionStage(2, "Stone Age Prep", "Mine cobblestone for stone tools & furnace", "stone", 16,
                "Stone pickaxe unlocks iron ore mining");
        }
        if (food < 6) {
            return new ProgressionStage(3, "Food Security", "Gather or farm reliable food stock", "food", 12,
                "Food is needed for natural regeneration and sprinting");
        }
        if (!hasHome && level != null && level.dimension().equals(Level.OVERWORLD)) {
            return new ProgressionStage(4, "Base Shelter", "Establish a safe base & storage area", "wood", 24,
                "A safe base with lighting protects against nighttime mobs");
        }
        if (pickTier < 3 || iron < 12 || armor < 12) {
            return new ProgressionStage(5, "Iron Progression", "Collect iron (Y=16 caves or mountain Y=200-232)", "iron", 24,
                "Iron pickaxe unlocks diamonds/redstone/gold and solid armor");
        }
        if (pickTier < 4 || diamond < 6 || armor < 18) {
            return new ProgressionStage(6, "Diamond Progression", "Branch mine diamonds at Y=-58", "diamond", 6,
                "Diamond tools unlock obsidian for Nether access and enchanting");
        }
        if (data != null && data.getBossDefeatCount("ender_dragon") == 0) {
            return new ProgressionStage(7, "Nether & End Preparation", "Prepare supplies for Nether/Stronghold expedition", "obsidian", 10,
                "Strong gear ready — plan Nether resources before End fight (approval required)");
        }
        return new ProgressionStage(8, "Late-Game Mastery", "Expand trading, automation, and building projects", "iron", 16,
            "Core survival milestones complete — focus on base optimization & team projects");
    }
}
