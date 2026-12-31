package com.zainai.entity.ai;

import com.zainai.brain.ZainUnifiedBrainEngine;
import com.zainai.config.ZainConfig;
import com.zainai.data.SkillType;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainBehaviourMode;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Cat;
import net.minecraft.world.entity.animal.Chicken;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Survival-authentic livestock breeding, shearing, milking, and owner pet care.
 * Always consumes real items (wheat, seeds, carrots, meat, fish, buckets) from Zain's backpack
 * and damages shears normally — never conjures free food or drops.
 */
public class ZainAnimalAndPetCareGoal extends Goal {
    private enum CareAction {
        NONE,
        HEAL_WOLF,
        HEAL_CAT,
        HEAL_HORSE,
        SHEAR_SHEEP,
        MILK_COW,
        BREED_ANIMAL
    }

    private static final int MAX_SPECIES_CAP = 16;
    private static final long MILK_COOLDOWN_TICKS = 2400L; // 2 minutes per cow
    private static final long PET_HEAL_COOLDOWN_TICKS = 40L;
    private static final Item[] CHICKEN_SEEDS = {
        Items.WHEAT_SEEDS, Items.MELON_SEEDS, Items.PUMPKIN_SEEDS, Items.BEETROOT_SEEDS
    };
    private static final Item[] PIG_FOODS = {
        Items.CARROT, Items.POTATO, Items.BEETROOT
    };
    private static final Item[] WOLF_MEATS = {
        Items.COOKED_BEEF, Items.BEEF, Items.COOKED_PORKCHOP, Items.PORKCHOP,
        Items.COOKED_CHICKEN, Items.CHICKEN, Items.COOKED_MUTTON, Items.MUTTON, Items.ROTTEN_FLESH
    };
    private static final Item[] CAT_FISH = {
        Items.COD, Items.SALMON
    };
    private static final Item[] HORSE_FOODS = {
        Items.HAY_BLOCK, Items.GOLDEN_CARROT, Items.APPLE, Items.WHEAT, Items.SUGAR
    };

    private final ZainEntity zain;
    private int scanCooldown = 30;
    private int actionCooldown = 0;
    private LivingEntity targetEntity = null;
    private CareAction activeAction = CareAction.NONE;
    private final Map<UUID, Long> lastMilkedTick = new HashMap<>();
    private final Map<UUID, Long> lastPetHealTick = new HashMap<>();

    public ZainAnimalAndPetCareGoal(ZainEntity zain) {
        this.zain = zain;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private boolean isEnabled() {
        try {
            return ZainConfig.COMMON.enableAnimalAndPetCare.get();
        } catch (IllegalStateException ignored) {
            return true;
        }
    }

    @Override
    public boolean canUse() {
        if (!isEnabled()) return false;
        if (!(zain.level() instanceof ServerLevel sl)) return false;
        if (zain.getTarget() != null && zain.getTarget().isAlive()) return false;
        if (zain.isOnFire() || zain.isInLava()) return false;

        ZainSavedData data = ZainSavedData.get(sl);
        if (data.getBehaviourMode() == ZainBehaviourMode.STAY) return false;
        ZainState state = zain.getZainState();
        if (state == ZainState.STAY || state == ZainState.MINE || state == ZainState.BUILD
            || state == ZainState.CRAFT || state == ZainState.FIGHT) {
            return false;
        }
        if (zain.isOwnerCommandActive(sl.getGameTime())) return false;
        if (!ZainUnifiedBrainEngine.isAuthorizedFor(zain.getUUID(), "farm", 46, sl.getGameTime())) return false;

        if (--scanCooldown > 0) return false;
        scanCooldown = 50;

        pruneCooldownMaps(sl.getGameTime());
        return pickBestTarget(sl, data);
    }

    @Override
    public boolean canContinueToUse() {
        if (!isEnabled()) return false;
        if (targetEntity == null || !targetEntity.isAlive() || activeAction == CareAction.NONE) return false;
        if (zain.getTarget() != null && zain.getTarget().isAlive()) return false;
        if (!(zain.level() instanceof ServerLevel sl)) return false;
        if (targetEntity.distanceToSqr(zain) > 22.0D * 22.0D) return false;
        return ZainUnifiedBrainEngine.isAuthorizedFor(zain.getUUID(), "farm", 46, sl.getGameTime());
    }

    @Override
    public void start() {
        if (zain.level() instanceof ServerLevel sl) {
            String label = switch (activeAction) {
                case HEAL_WOLF -> "Healing owner's dog";
                case HEAL_CAT -> "Healing owner's cat";
                case HEAL_HORSE -> "Feeding owner's horse";
                case SHEAR_SHEEP -> "Shearing sheep";
                case MILK_COW -> "Milking cow";
                case BREED_ANIMAL -> "Breeding farm animals";
                default -> "Caring for animals";
            };
            ZainUnifiedBrainEngine.authorizeExecution(
                zain.getUUID(), "farm", 46, "animal:" + activeAction.name().toLowerCase(), label, label, sl.getGameTime(), 400);
            zain.setCurrentTask(label);
        }
        actionCooldown = 0;
    }

    @Override
    public void stop() {
        if (zain.level() instanceof ServerLevel sl) {
            ZainUnifiedBrainEngine.releaseExecution(zain.getUUID(), "farm", sl.getGameTime(), "animal care finished");
        }
        targetEntity = null;
        activeAction = CareAction.NONE;
        actionCooldown = 0;
    }

    @Override
    public void tick() {
        if (!(zain.level() instanceof ServerLevel sl)) return;
        if (targetEntity == null || !targetEntity.isAlive()) {
            activeAction = CareAction.NONE;
            return;
        }
        if (actionCooldown > 0) {
            actionCooldown--;
            return;
        }

        zain.getLookControl().setLookAt(targetEntity, 30.0F, 30.0F);
        double distSq = zain.distanceToSqr(targetEntity);
        if (distSq > 11.0D) {
            zain.getNavigation().moveTo(targetEntity, 1.15D);
            return;
        }

        zain.getNavigation().stop();
        boolean done = switch (activeAction) {
            case HEAL_WOLF -> targetEntity instanceof Wolf wolf && healWolf(sl, wolf);
            case HEAL_CAT -> targetEntity instanceof Cat cat && healCat(sl, cat);
            case HEAL_HORSE -> targetEntity instanceof AbstractHorse horse && healHorse(sl, horse);
            case SHEAR_SHEEP -> targetEntity instanceof Sheep sheep && shearSheep(sl, sheep);
            case MILK_COW -> targetEntity instanceof Cow cow && milkCow(sl, cow);
            case BREED_ANIMAL -> targetEntity instanceof Animal animal && feedToBreed(sl, animal);
            default -> false;
        };

        if (done) {
            zain.swing(InteractionHand.MAIN_HAND);
            zain.awardSkillXp(SkillType.FARMING, 3, activeAction.name().toLowerCase());
            zain.setMood(ZainMood.CHEERFUL);
        }

        // Chain immediately to the next mate/task if available, otherwise release cleanly
        ZainSavedData data = ZainSavedData.get(sl);
        if (!pickBestTarget(sl, data)) {
            targetEntity = null;
            activeAction = CareAction.NONE;
        } else {
            actionCooldown = 14;
        }
    }

    private boolean pickBestTarget(ServerLevel sl, ZainSavedData data) {
        int radius = 14;
        try {
            radius = Math.min(18, Math.max(8, ZainConfig.COMMON.scanRadiusBlocks.get()));
        } catch (IllegalStateException ignored) {}

        AABB box = zain.getBoundingBox().inflate(radius, 5.0D, radius);
        SimpleContainer inv = zain.getBackpack();
        UUID ownerId = data.getOwnerUuid();
        long now = sl.getGameTime();

        // 1. Priority: Heal injured owner pets (wolves, cats, horses)
        if (ownerId != null) {
            for (Wolf wolf : sl.getEntitiesOfClass(Wolf.class, box, w ->
                w.isAlive() && w.isTame() && ownerId.equals(w.getOwnerUUID())
                    && w.getHealth() < w.getMaxHealth() * 0.85F
                    && now - lastPetHealTick.getOrDefault(w.getUUID(), -1000L) >= PET_HEAL_COOLDOWN_TICKS)) {
                if (findFirstAvailable(inv, WOLF_MEATS) != null) {
                    targetEntity = wolf;
                    activeAction = CareAction.HEAL_WOLF;
                    return true;
                }
            }
            for (Cat cat : sl.getEntitiesOfClass(Cat.class, box, c ->
                c.isAlive() && c.isTame() && ownerId.equals(c.getOwnerUUID())
                    && c.getHealth() < c.getMaxHealth() * 0.85F
                    && now - lastPetHealTick.getOrDefault(c.getUUID(), -1000L) >= PET_HEAL_COOLDOWN_TICKS)) {
                if (findFirstAvailable(inv, CAT_FISH) != null) {
                    targetEntity = cat;
                    activeAction = CareAction.HEAL_CAT;
                    return true;
                }
            }
            for (AbstractHorse horse : sl.getEntitiesOfClass(AbstractHorse.class, box, h ->
                h.isAlive() && h.isTamed() && ownerId.equals(h.getOwnerUUID())
                    && h.getHealth() < h.getMaxHealth() * 0.85F
                    && now - lastPetHealTick.getOrDefault(h.getUUID(), -1000L) >= PET_HEAL_COOLDOWN_TICKS)) {
                if (findFirstAvailable(inv, HORSE_FOODS) != null) {
                    targetEntity = horse;
                    activeAction = CareAction.HEAL_HORSE;
                    return true;
                }
            }
        }

        // 2. Shear ready sheep if shears exist in backpack
        if (findShearsSlot(inv) >= 0) {
            Sheep sheep = nearest(sl.getEntitiesOfClass(Sheep.class, box,
                s -> s.isAlive() && s.readyForShearing()));
            if (sheep != null) {
                targetEntity = sheep;
                activeAction = CareAction.SHEAR_SHEEP;
                return true;
            }
        }

        // 3. Milk cow if Zain carries an empty bucket (rate-limited per cow)
        if (ZainInventoryManager.countItem(inv, Items.BUCKET) > 0) {
            Cow cow = nearest(sl.getEntitiesOfClass(Cow.class, box,
                c -> c.isAlive() && !c.isBaby()
                    && now - lastMilkedTick.getOrDefault(c.getUUID(), -MILK_COOLDOWN_TICKS) >= MILK_COOLDOWN_TICKS));
            if (cow != null) {
                targetEntity = cow;
                activeAction = CareAction.MILK_COW;
                return true;
            }
        }

        // 4. Breed cows, sheep, chickens, or pigs when at least 2 ready adults exist & Zain holds matching food
        Animal breedTarget = findBreedCandidate(sl, box, Cow.class, inv, new Item[]{ Items.WHEAT });
        if (breedTarget == null) {
            breedTarget = findBreedCandidate(sl, box, Sheep.class, inv, new Item[]{ Items.WHEAT });
        }
        if (breedTarget == null) {
            breedTarget = findBreedCandidate(sl, box, Chicken.class, inv, CHICKEN_SEEDS);
        }
        if (breedTarget == null) {
            breedTarget = findBreedCandidate(sl, box, Pig.class, inv, PIG_FOODS);
        }
        if (breedTarget != null) {
            targetEntity = breedTarget;
            activeAction = CareAction.BREED_ANIMAL;
            return true;
        }

        targetEntity = null;
        activeAction = CareAction.NONE;
        return false;
    }

    private <T extends Animal> Animal findBreedCandidate(ServerLevel sl, AABB box, Class<T> cls, SimpleContainer inv, Item[] foods) {
        List<T> all = sl.getEntitiesOfClass(cls, box, LivingEntity::isAlive);
        if (all.size() >= MAX_SPECIES_CAP) return null;

        int foodTotal = countItems(inv, foods);
        if (foodTotal < 1) return null;

        List<T> ready = new ArrayList<>();
        int inLoveCount = 0;
        for (T a : all) {
            if (a.isInLove()) {
                inLoveCount++;
            } else if (!a.isBaby() && a.canFallInLove()) {
                ready.add(a);
            }
        }
        // Only feed if either a mate is already in love OR there are 2+ ready adults and enough food for both
        boolean canPair = (inLoveCount >= 1 && !ready.isEmpty()) || (ready.size() >= 2 && foodTotal >= 2);
        return canPair ? nearest(ready) : null;
    }

    private boolean healWolf(ServerLevel sl, Wolf wolf) {
        Item meat = findFirstAvailable(zain.getBackpack(), WOLF_MEATS);
        if (meat == null || !ZainInventoryManager.consumeItem(zain.getBackpack(), meat, 1)) return false;
        float amount = meat == Items.ROTTEN_FLESH ? 2.0F : 4.0F;
        wolf.heal(amount);
        lastPetHealTick.put(wolf.getUUID(), sl.getGameTime());
        sl.broadcastEntityEvent(wolf, (byte) 18);
        sl.playSound(null, wolf.blockPosition(), SoundEvents.WOLF_AMBIENT, SoundSource.NEUTRAL, 0.8F, 1.1F);
        zain.addFriendship(1);
        return true;
    }

    private boolean healCat(ServerLevel sl, Cat cat) {
        Item fish = findFirstAvailable(zain.getBackpack(), CAT_FISH);
        if (fish == null || !ZainInventoryManager.consumeItem(zain.getBackpack(), fish, 1)) return false;
        cat.heal(4.0F);
        lastPetHealTick.put(cat.getUUID(), sl.getGameTime());
        sl.broadcastEntityEvent(cat, (byte) 18);
        sl.playSound(null, cat.blockPosition(), SoundEvents.CAT_PURR, SoundSource.NEUTRAL, 0.8F, 1.0F);
        zain.addFriendship(1);
        return true;
    }

    private boolean healHorse(ServerLevel sl, AbstractHorse horse) {
        Item food = findFirstAvailable(zain.getBackpack(), HORSE_FOODS);
        if (food == null || !ZainInventoryManager.consumeItem(zain.getBackpack(), food, 1)) return false;
        float healAmt = food == Items.HAY_BLOCK ? 20.0F
            : (food == Items.GOLDEN_CARROT ? 4.0F
            : (food == Items.APPLE ? 3.0F
            : (food == Items.WHEAT ? 2.0F : 1.0F)));
        horse.heal(healAmt);
        lastPetHealTick.put(horse.getUUID(), sl.getGameTime());
        sl.broadcastEntityEvent(horse, (byte) 18);
        sl.playSound(null, horse.blockPosition(), SoundEvents.HORSE_EAT, SoundSource.NEUTRAL, 0.9F, 1.0F);
        return true;
    }

    private boolean shearSheep(ServerLevel sl, Sheep sheep) {
        if (!sheep.readyForShearing()) return false;
        SimpleContainer inv = zain.getBackpack();
        int slot = findShearsSlot(inv);
        if (slot < 0) return false;
        ItemStack shears = inv.getItem(slot);
        ItemStack prevHand = zain.getMainHandItem().copy();
        zain.setItemInHand(InteractionHand.MAIN_HAND, shears.copy());
        sheep.shear(SoundSource.NEUTRAL);
        zain.setItemInHand(InteractionHand.MAIN_HAND, prevHand);
        shears.hurtAndBreak(1, zain, e -> {});
        if (shears.isEmpty()) {
            inv.setItem(slot, ItemStack.EMPTY);
        }
        inv.setChanged();
        return true;
    }

    private boolean milkCow(ServerLevel sl, Cow cow) {
        SimpleContainer inv = zain.getBackpack();
        if (!ZainInventoryManager.consumeItem(inv, Items.BUCKET, 1)) return false;
        ItemStack milk = new ItemStack(Items.MILK_BUCKET);
        ItemStack leftover = inv.addItem(milk);
        if (!leftover.isEmpty()) {
            zain.spawnAtLocation(leftover);
        }
        inv.setChanged();
        lastMilkedTick.put(cow.getUUID(), sl.getGameTime());
        sl.playSound(null, cow.blockPosition(), SoundEvents.COW_MILK, SoundSource.NEUTRAL, 0.9F, 1.0F);
        return true;
    }

    private boolean feedToBreed(ServerLevel sl, Animal animal) {
        if (animal.isBaby() || !animal.canFallInLove()) return false;
        Item[] foods = foodsFor(animal);
        if (foods == null) return false;
        Item food = findFirstAvailable(zain.getBackpack(), foods);
        if (food == null || !ZainInventoryManager.consumeItem(zain.getBackpack(), food, 1)) return false;
        animal.setInLove(null);
        sl.broadcastEntityEvent(animal, (byte) 18);
        sl.playSound(null, animal.blockPosition(), SoundEvents.GENERIC_EAT, SoundSource.NEUTRAL, 0.65F, 1.1F);
        return true;
    }

    private static Item[] foodsFor(Animal animal) {
        if (animal instanceof Cow || animal instanceof Sheep) return new Item[]{ Items.WHEAT };
        if (animal instanceof Chicken) return CHICKEN_SEEDS;
        if (animal instanceof Pig) return PIG_FOODS;
        return null;
    }

    private static int findShearsSlot(SimpleContainer inv) {
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.is(Items.SHEARS) && st.getDamageValue() < st.getMaxDamage()) {
                return i;
            }
        }
        return -1;
    }

    private static Item findFirstAvailable(SimpleContainer inv, Item[] items) {
        for (Item item : items) {
            if (ZainInventoryManager.countItem(inv, item) > 0) return item;
        }
        return null;
    }

    private static int countItems(SimpleContainer inv, Item[] items) {
        int total = 0;
        for (Item item : items) {
            total += ZainInventoryManager.countItem(inv, item);
        }
        return total;
    }

    private <T extends LivingEntity> T nearest(List<T> list) {
        T best = null;
        double bestDist = Double.MAX_VALUE;
        for (T e : list) {
            double d = zain.distanceToSqr(e);
            if (d < bestDist) {
                bestDist = d;
                best = e;
            }
        }
        return best;
    }

    private void pruneCooldownMaps(long now) {
        lastMilkedTick.entrySet().removeIf(e -> now - e.getValue() > MILK_COOLDOWN_TICKS * 2L);
        lastPetHealTick.entrySet().removeIf(e -> now - e.getValue() > PET_HEAL_COOLDOWN_TICKS * 20L);
    }
}
