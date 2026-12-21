package com.zainai.entity;

import com.zainai.ZainAiMod;
import com.zainai.building.BuildPlan;
import com.zainai.building.ProceduralHouseBuilder;
import com.zainai.config.ZainConfig;
import com.zainai.data.MemoryEntry;
import com.zainai.data.SkillSet;
import com.zainai.data.SkillType;
import com.zainai.data.ZainPersonality;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ai.ActionCooldownTracker;
import com.zainai.entity.ai.ZainAutonomousBrainGoal;
import com.zainai.entity.ai.ZainBlockInteractHelper;
import com.zainai.entity.ai.ZainBuildGoal;
import com.zainai.entity.ai.ZainCombatGoal;
import com.zainai.entity.ai.ZainCraftGoal;
import com.zainai.entity.ai.ZainDailyRoutineGoal;
import com.zainai.entity.ai.ZainEconomyManager;
import com.zainai.entity.ai.ZainExploreGoal;
import com.zainai.entity.ai.ZainFarmGoal;
import com.zainai.entity.ai.ZainFollowPlayerGoal;
import com.zainai.entity.ai.ZainFoodGatherGoal;
import com.zainai.entity.ai.ZainInventoryManager;
import com.zainai.entity.ai.ZainMiningGoal;
import com.zainai.entity.ai.ZainSmeltAndStoreGoal;
import com.zainai.entity.ai.ZainSurviveGoal;
import com.zainai.menu.ZainBackpackMenu;
import com.zainai.network.ModNetwork;
import com.zainai.network.S2CZainChatMessagePacket;
import com.zainai.network.S2CZainSyncPacket;
import com.zainai.registry.ModEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.phys.AABB;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.common.world.ForgeChunkManager;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Zain: a real, persistent, intelligent AI companion entity for Minecraft 1.20.1 Survival.
 * Uses realistic pathfinding, door navigation, hazard avoidance, real inventory/equipment,
 * skill XP progression, emotions, friendship, and async Gemini Live brain integration.
 */
public class ZainEntity extends PathfinderMob {
    private static final EntityDataAccessor<String> DATA_STATE =
        SynchedEntityData.defineId(ZainEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_MOOD =
        SynchedEntityData.defineId(ZainEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> DATA_TASK =
        SynchedEntityData.defineId(ZainEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Boolean> DATA_AUTONOMOUS =
        SynchedEntityData.defineId(ZainEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> DATA_SPEAKING =
        SynchedEntityData.defineId(ZainEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Integer> DATA_FRIENDSHIP =
        SynchedEntityData.defineId(ZainEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> DATA_FOOD =
        SynchedEntityData.defineId(ZainEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<String> DATA_EMOTE =
        SynchedEntityData.defineId(ZainEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> DATA_EMOTE_TICKS =
        SynchedEntityData.defineId(ZainEntity.class, EntityDataSerializers.INT);

    private final SimpleContainer backpack = new SimpleContainer(27);
    private final ActionCooldownTracker cooldowns = new ActionCooldownTracker();

    private UUID ownerUuid;
    private String requestedMineTarget = "ore";
    private int requestedMineCount = 0;
    private int minedCountProgress = 0;
    private String requestedCraftItem = "torch";
    private boolean protectMode = false;
    private LivingEntity forcedCombatTarget = null;
    private int syncTicker = 0;
    private int pickupTicker = 0;
    private int hungerTicker = 0;
    private int armorTicker = 0;
    private int awarenessTicker = 0;
    private int emoteTicksRemaining = 0;
    private long lastCreeperWarnMs = 0L;
    private long lastCrouchGreetMs = 0L;
    private long lastFriendlyFireMs = 0L;
    private long lastRareFindMs = 0L;
    private boolean starterKitGiven = false;
    private boolean wasOwnerLowHp = false;
    private boolean resumeBuildWhenGathered = false;
    private String pendingChestMode = "";
    private String pendingChestQuery = "";
    private int pendingChestCount = 0;
    private BlockPos pendingChestPos = null;
    private long ownerCommandActiveUntilTick = 0L;
    private boolean autonomousTaskActive = false;
    private int chunkTicketTicker = 0;
    private int lastForcedChunkX = Integer.MIN_VALUE;
    private int lastForcedChunkZ = Integer.MIN_VALUE;
    private ResourceKey<Level> lastForcedDim = null;

    public ZainEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        this.setPersistenceRequired();
        this.setCustomName(Component.translatable("entity.zainai.zain"));
        this.setCustomNameVisible(true);

        // Hazard pathfinding penalties for realistic survival awareness
        this.setPathfindingMalus(BlockPathTypes.LAVA, -1.0F);
        this.setPathfindingMalus(BlockPathTypes.DANGER_FIRE, 16.0F);
        this.setPathfindingMalus(BlockPathTypes.DAMAGE_FIRE, -1.0F);
        this.setPathfindingMalus(BlockPathTypes.DAMAGE_OTHER, 12.0F);
        this.setPathfindingMalus(BlockPathTypes.DANGER_OTHER, 8.0F);
        this.setPathfindingMalus(BlockPathTypes.POWDER_SNOW, 10.0F);
        this.setPathfindingMalus(BlockPathTypes.WATER, 4.0F);

        if (this.getNavigation() instanceof GroundPathNavigation nav) {
            nav.setCanOpenDoors(true);
            nav.setCanPassDoors(true);
            nav.setCanFloat(true);
        }
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
            .add(Attributes.MAX_HEALTH, 30.0D)
            .add(Attributes.MOVEMENT_SPEED, 0.30D)
            .add(Attributes.ATTACK_DAMAGE, 4.5D)
            .add(Attributes.FOLLOW_RANGE, 48.0D)
            .add(Attributes.ARMOR, 2.0D)
            .add(Attributes.KNOCKBACK_RESISTANCE, 0.15D);
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        this.entityData.define(DATA_STATE, ZainState.FOLLOW.name());
        this.entityData.define(DATA_MOOD, ZainMood.CHEERFUL.name());
        this.entityData.define(DATA_TASK, "Ready for adventure");
        this.entityData.define(DATA_AUTONOMOUS, true);
        this.entityData.define(DATA_SPEAKING, false);
        this.entityData.define(DATA_FRIENDSHIP, 80);
        this.entityData.define(DATA_FOOD, 20);
        this.entityData.define(DATA_EMOTE, ZainEmote.NONE.name());
        this.entityData.define(DATA_EMOTE_TICKS, 0);
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new ZainSurviveGoal(this));
        this.goalSelector.addGoal(2, new OpenDoorGoal(this, true));
        this.goalSelector.addGoal(3, new ZainCombatGoal(this));
        this.goalSelector.addGoal(4, new ZainBuildGoal(this));
        this.goalSelector.addGoal(5, new ZainMiningGoal(this));
        this.goalSelector.addGoal(6, new ZainCraftGoal(this));
        this.goalSelector.addGoal(7, new ZainSmeltAndStoreGoal(this));
        this.goalSelector.addGoal(8, new ZainFarmGoal(this));
        this.goalSelector.addGoal(8, new ZainFoodGatherGoal(this));
        this.goalSelector.addGoal(9, new ZainExploreGoal(this));
        this.goalSelector.addGoal(10, new ZainAutonomousBrainGoal(this));
        this.goalSelector.addGoal(10, new ZainFollowPlayerGoal(this));
        this.goalSelector.addGoal(11, new ZainDailyRoutineGoal(this));
        this.goalSelector.addGoal(12, new LookAtPlayerGoal(this, Player.class, 10.0F));
        this.goalSelector.addGoal(13, new RandomLookAroundGoal(this));
    }

    // ---- Synced State Getters/Setters ----

    public ZainState getZainState() {
        try {
            return ZainState.valueOf(this.entityData.get(DATA_STATE));
        } catch (IllegalArgumentException e) {
            return ZainState.FOLLOW;
        }
    }

    public void setZainState(ZainState state) {
        ZainState safe = state == null ? ZainState.FOLLOW : state;
        this.entityData.set(DATA_STATE, safe.name());
        if (this.level() instanceof ServerLevel sl) {
            ZainSavedData.get(sl).setState(safe);
        }
    }

    public ZainMood getMood() {
        try {
            return ZainMood.valueOf(this.entityData.get(DATA_MOOD));
        } catch (IllegalArgumentException e) {
            return ZainMood.CHEERFUL;
        }
    }

    public void setMood(ZainMood mood) {
        ZainMood safe = mood == null ? ZainMood.CHEERFUL : mood;
        this.entityData.set(DATA_MOOD, safe.name());
        if (this.level() instanceof ServerLevel sl) {
            ZainSavedData.get(sl).setMood(safe);
        }
    }

    public String getCurrentTask() { return this.entityData.get(DATA_TASK); }
    public void setCurrentTask(String task) {
        String safe = task == null ? "" : task;
        this.entityData.set(DATA_TASK, safe);
        if (this.level() instanceof ServerLevel sl) {
            ZainSavedData.get(sl).setCurrentTask(safe);
        }
    }

    public boolean isAutonomous() { return this.entityData.get(DATA_AUTONOMOUS); }
    public void setAutonomous(boolean auto) {
        this.entityData.set(DATA_AUTONOMOUS, auto);
        if (this.level() instanceof ServerLevel sl) {
            ZainSavedData.get(sl).setAutonomous(auto);
        }
    }

    public boolean isSpeaking() { return this.entityData.get(DATA_SPEAKING); }
    public void setSpeaking(boolean speaking) { this.entityData.set(DATA_SPEAKING, speaking); }

    public int getFriendship() { return this.entityData.get(DATA_FRIENDSHIP); }
    public void addFriendship(int delta) {
        if (this.level() instanceof ServerLevel sl) {
            ZainSavedData data = ZainSavedData.get(sl);
            data.addFriendship(delta);
            this.entityData.set(DATA_FRIENDSHIP, data.getFriendship());
        }
    }

    public int getFoodLevel() { return this.entityData.get(DATA_FOOD); }
    public void setFoodLevel(int food) {
        this.entityData.set(DATA_FOOD, Math.max(0, Math.min(20, food)));
    }

    public ZainEmote getActiveEmote() {
        return ZainEmote.fromName(this.entityData.get(DATA_EMOTE));
    }

    public int getEmoteTicks() {
        return this.entityData.get(DATA_EMOTE_TICKS);
    }

    public void triggerEmote(ZainEmote emote) {
        ZainEmote safe = emote == null ? ZainEmote.NONE : emote;
        triggerEmote(safe, safe.getDefaultDurationTicks());
    }

    public void triggerEmote(ZainEmote emote, int durationTicks) {
        ZainEmote safe = emote == null ? ZainEmote.NONE : emote;
        int ticks = Math.max(0, durationTicks);
        this.emoteTicksRemaining = ticks;
        this.entityData.set(DATA_EMOTE, safe.name());
        this.entityData.set(DATA_EMOTE_TICKS, ticks);
        if (safe == ZainEmote.NONE || !(this.level() instanceof ServerLevel sl)) return;
        switch (safe) {
            case CELEBRATE -> {
                if (this.onGround()) this.getJumpControl().jump();
                sl.sendParticles(ParticleTypes.HAPPY_VILLAGER, getX(), getY() + 1.35, getZ(), 8, 0.35, 0.35, 0.35, 0.05);
            }
            case SHY -> sl.sendParticles(ParticleTypes.HEART, getX(), getY() + 1.4, getZ(), 4, 0.25, 0.2, 0.25, 0.02);
            case WAVE -> sl.sendParticles(ParticleTypes.NOTE, getX(), getY() + 1.9, getZ(), 2, 0.2, 0.1, 0.2, 0.0);
            case CROUCH_GREET -> sl.sendParticles(ParticleTypes.HAPPY_VILLAGER, getX(), getY() + 1.1, getZ(), 3, 0.2, 0.2, 0.2, 0.02);
            case SNEAK_GUARD -> this.setShiftKeyDown(true);
            default -> {}
        }
    }

    public SimpleContainer getBackpack() { return backpack; }
    public ActionCooldownTracker getCooldowns() { return cooldowns; }

    public void openBackpack(ServerPlayer player) {
        if (player == null) return;
        setOwner(player);
        NetworkHooks.openScreen(
            player,
            new SimpleMenuProvider(
                (id, inv, p) -> new ZainBackpackMenu(id, inv, this.backpack, this),
                Component.translatable("gui.zainai.backpack")
            ),
            buf -> buf.writeVarInt(this.getId())
        );
    }

    public String getRequestedMineTarget() { return requestedMineTarget; }
    public void setRequestedMineTarget(String target) {
        this.requestedMineTarget = (target == null || target.isBlank()) ? "ore" : target.toLowerCase(Locale.ROOT);
    }

    public int getRequestedMineCount() { return requestedMineCount; }
    public void setRequestedMineCount(int count) {
        this.requestedMineCount = Math.max(0, Math.min(256, count));
        this.minedCountProgress = 0;
    }

    public int getMinedCountProgress() { return minedCountProgress; }
    public int incrementMinedCountProgress() { return ++this.minedCountProgress; }

    public boolean isResumeBuildWhenGathered() { return resumeBuildWhenGathered; }
    public void setResumeBuildWhenGathered(boolean resume) { this.resumeBuildWhenGathered = resume; }

    public boolean hasPendingChestTask() { return pendingChestMode != null && !pendingChestMode.isEmpty() && pendingChestPos != null; }
    public String getPendingChestMode() { return pendingChestMode; }
    public String getPendingChestQuery() { return pendingChestQuery; }
    public int getPendingChestCount() { return pendingChestCount; }
    public BlockPos getPendingChestPos() { return pendingChestPos; }
    public void clearPendingChestTask() {
        this.pendingChestMode = "";
        this.pendingChestQuery = "";
        this.pendingChestCount = 0;
        this.pendingChestPos = null;
    }

    public void markOwnerCommandActive(long durationTicks) {
        if (this.level() instanceof ServerLevel sl) {
            this.ownerCommandActiveUntilTick = sl.getGameTime() + Math.max(0L, durationTicks);
        }
        this.autonomousTaskActive = false;
    }

    public boolean isOwnerCommandActive(long currentGameTime) {
        return currentGameTime < ownerCommandActiveUntilTick;
    }

    public boolean isAutonomousTaskActive() { return autonomousTaskActive; }
    public void setAutonomousTaskActive(boolean active) { this.autonomousTaskActive = active; }

    public void requestDepositSurplusQuiet(BlockPos chestPos) {
        if (chestPos == null) return;
        this.resumeBuildWhenGathered = false;
        this.autonomousTaskActive = true;
        this.pendingChestMode = "DEPOSIT";
        this.pendingChestQuery = "";
        this.pendingChestCount = 0;
        this.pendingChestPos = chestPos.immutable();
        setCurrentTask("Autonomous: storing surplus items");
    }

    public void requestRetrieveToolsQuiet(BlockPos chestPos) {
        if (chestPos == null) return;
        this.resumeBuildWhenGathered = false;
        this.autonomousTaskActive = true;
        this.pendingChestMode = "RETRIEVE_TOOLS";
        this.pendingChestQuery = "tools";
        this.pendingChestCount = 0;
        this.pendingChestPos = chestPos.immutable();
        setCurrentTask("Autonomous: checking chest for tools");
    }

    /**
     * Places a utility block (crafting table, furnace, chest) near home using a REAL item
     * consumed from Zain's backpack. Never conjures free blocks.
     */
    public boolean tryPlaceUtilityBlockNearHome(ServerLevel sl, net.minecraft.world.level.block.Block block, net.minecraft.world.item.Item item) {
        if (ZainInventoryManager.countItem(backpack, item) <= 0) return false;
        BlockPos home = ZainSavedData.get(sl).getHome(sl.dimension().location().toString());
        BlockPos center = (home != null && sl.hasChunkAt(home)) ? home : this.blockPosition();
        for (int r = 1; r <= 4; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    for (int dy = -1; dy <= 1; dy++) {
                        BlockPos pos = center.offset(dx, dy, dz);
                        if (!sl.hasChunkAt(pos) || !sl.isEmptyBlock(pos)) continue;
                        BlockState below = sl.getBlockState(pos.below());
                        if (!below.isSolidRender(sl, pos.below())) continue;
                        if (pos.equals(this.blockPosition()) || pos.equals(this.blockPosition().above())) continue;
                        if (ZainInventoryManager.consumeItem(backpack, item, 1)) {
                            sl.setBlockAndUpdate(pos, block.defaultBlockState());
                            playSound(SoundEvents.WOOD_PLACE, 0.7f, 1.0f);
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /**
     * Scans nearby containers (and saved home base if loaded) for a matching item, and dispatches
     * Zain to physically walk over, open the chest, pull the item, and deliver it to the player.
     */
    public boolean requestFetchFromChest(ServerPlayer owner, String itemQuery, int count) {
        if (!(this.level() instanceof ServerLevel sl) || itemQuery == null || itemQuery.isBlank()) return false;
        if (owner != null) setOwner(owner);
        String query = itemQuery.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
        int want = Math.max(1, Math.min(64, count));

        BlockPos chestPos = ZainInventoryManager.findNearestStorageContainer(
            sl, this.blockPosition(), 24, c -> ZainInventoryManager.containerHasMatching(c, query));
        if (chestPos == null && owner != null) {
            chestPos = ZainInventoryManager.findNearestStorageContainer(
                sl, owner.blockPosition(), 24, c -> ZainInventoryManager.containerHasMatching(c, query));
        }
        if (chestPos == null) {
            BlockPos home = ZainSavedData.get(sl).getHome(sl.dimension().location().toString());
            if (home != null && sl.hasChunkAt(home)) {
                chestPos = ZainInventoryManager.findNearestStorageContainer(
                    sl, home, 20, c -> ZainInventoryManager.containerHasMatching(c, query));
            }
        }
        if (chestPos == null) {
            chestPos = ZainEconomyManager.findRememberedChestForQuery(sl, this.blockPosition(), query, 0);
        }
        if (chestPos != null) {
            this.resumeBuildWhenGathered = false;
            this.pendingChestMode = "FETCH_FOR_PLAYER";
            this.pendingChestQuery = query;
            this.pendingChestCount = want;
            this.pendingChestPos = chestPos;
            setCurrentTask("Going to chest for " + want + "x " + query.replace('_', ' '));
            setMood(ZainMood.FOCUSED);
            sendLocalizedToOwner(
                "Haan dost! Chest se " + want + "x " + query.replace('_', ' ') + " la raha hoon!",
                "On it! Heading to the chest to grab " + want + "x " + query.replace('_', ' ') + " for you!",
                "چیسٹ سے " + want + "x " + query.replace('_', ' ') + " لا رہا ہوں!",
                ZainMood.FOCUSED
            );
            syncSnapshotToOwner();
            return true;
        }
        return false;
    }

    public boolean requestDepositSurplus(ServerPlayer owner) {
        if (!(this.level() instanceof ServerLevel sl)) return false;
        if (owner != null) setOwner(owner);
        BlockPos chestPos = ZainEconomyManager.findBestStorageForDeposit(this, sl, 24);
        if (chestPos == null) {
            BlockPos home = ZainSavedData.get(sl).getHome(sl.dimension().location().toString());
            if (home != null && sl.hasChunkAt(home)) {
                chestPos = ZainInventoryManager.findNearestStorageContainer(
                    sl, home, 20, ZainInventoryManager::containerHasFreeSpace);
            }
        }
        if (chestPos == null) {
            sendLocalizedToOwner(
                "Aas paas koi khali chest/barrel nahi mila!",
                "I couldn't find any storage container with free space nearby!",
                "آس پاس کوئی خالی چیسٹ نہیں ملا!",
                ZainMood.CURIOUS
            );
            return false;
        }
        this.resumeBuildWhenGathered = false;
        this.pendingChestMode = "DEPOSIT";
        this.pendingChestQuery = "";
        this.pendingChestCount = 0;
        this.pendingChestPos = chestPos;
        setCurrentTask("Going to deposit surplus items");
        setMood(ZainMood.FOCUSED);
        sendLocalizedToOwner(
            "Theek hai! Extra saman paas wale chest mein rakhne ja raha hoon!",
            "Got it! Heading over to deposit surplus items into the chest!",
            "ٹھیک ہے! اضافی سامان چیسٹ میں رکھنے جا رہا ہوں!",
            ZainMood.FOCUSED
        );
        syncSnapshotToOwner();
        return true;
    }

    public boolean requestEquipAndRetrieveTools(ServerPlayer owner) {
        if (owner != null) setOwner(owner);
        boolean equippedLocal = ZainInventoryManager.equipAllBestGear(this);
        if (this.level() instanceof ServerLevel sl) {
            BlockPos chestPos = ZainInventoryManager.findNearestStorageContainer(
                sl, this.blockPosition(), 24, ZainInventoryManager::containerHasToolOrArmor);
            if (chestPos == null) {
                chestPos = ZainEconomyManager.findRememberedChestForTools(sl, this.blockPosition(), 36);
            }
            if (chestPos == null) {
                BlockPos home = ZainSavedData.get(sl).getHome(sl.dimension().location().toString());
                if (home != null && sl.hasChunkAt(home)) {
                    chestPos = ZainInventoryManager.findNearestStorageContainer(
                        sl, home, 20, ZainInventoryManager::containerHasToolOrArmor);
                }
            }
            if (chestPos != null) {
                this.resumeBuildWhenGathered = false;
                this.pendingChestMode = "RETRIEVE_TOOLS";
                this.pendingChestQuery = "tools";
                this.pendingChestCount = 0;
                this.pendingChestPos = chestPos;
                setCurrentTask("Checking chest for better gear");
                sendLocalizedToOwner(
                    equippedLocal
                        ? "Backpack se best gear pehn liya — ab chest bhi check kar ke better tools/armor la raha hoon!"
                        : "Chest se tools, weapon aur armor check kar ke pehnne ja raha hoon!",
                    equippedLocal
                        ? "Equipped best gear from my bag — checking the chest for upgrades too!"
                        : "Heading to the chest to grab and equip tools, weapons, and armor!",
                    "چیسٹ سے آلات اور آرمر لے کر پہننے جا رہا ہوں!",
                    ZainMood.FOCUSED
                );
                syncSnapshotToOwner();
                return true;
            }
        }
        if (equippedLocal) {
            playSound(SoundEvents.ARMOR_EQUIP_GENERIC, 0.7f, 1.0f);
            sendLocalizedToOwner(
                "Lo dost! Apna best armor, shield aur weapon pehn liya!",
                "Equipped my best armor, shield, and weapon from my backpack!",
                "اپنا بہترین آرمر اور ہتھیار پہن لیا!",
                ZainMood.PROUD
            );
        } else {
            sendLocalizedToOwner(
                "Mere paas ya aas paas ke chest mein koi better armor/tool nahi mila abhi.",
                "No better armor or tools in my backpack or nearby chests right now.",
                "میرے بیگ یا قریب کے چیسٹ میں ابھی بہتر آرمر یا ٹول نہیں ملا۔",
                ZainMood.CURIOUS
            );
        }
        syncSnapshotToOwner();
        return equippedLocal;
    }

    public boolean isProtectMode() { return protectMode; }
    public void setProtectMode(boolean protect) {
        this.protectMode = protect;
        if (protect) {
            setMood(ZainMood.FOCUSED);
            setCurrentTask("Protecting player");
        }
    }

    public LivingEntity getForcedCombatTarget() {
        if (forcedCombatTarget != null && (!forcedCombatTarget.isAlive() || forcedCombatTarget.isRemoved())) {
            forcedCombatTarget = null;
        }
        return forcedCombatTarget;
    }

    public void setForcedCombatTarget(LivingEntity target) {
        this.forcedCombatTarget = target;
        if (target != null && target.isAlive()) {
            this.setTarget(target);
        }
    }

    public String getRequestedCraftItem() { return requestedCraftItem; }
    public void setRequestedCraftItem(String item) {
        this.requestedCraftItem = (item == null || item.isBlank()) ? "torch" : item.toLowerCase(Locale.ROOT);
    }

    public UUID getOwnerUuid() { return ownerUuid; }
    public void setOwner(Player player) {
        this.ownerUuid = player.getUUID();
        if (this.level() instanceof ServerLevel sl) {
            ZainSavedData data = ZainSavedData.get(sl);
            data.setOwnerUuid(ownerUuid);
            data.setCompanionUuid(this.getUUID());
        }
    }

    public ServerPlayer getOwnerPlayer() {
        if (!(this.level() instanceof ServerLevel sl) || ownerUuid == null) return null;
        Player p = sl.getServer().getPlayerList().getPlayer(ownerUuid);
        return p instanceof ServerPlayer sp ? sp : null;
    }

    public SkillSet getSkills() {
        if (this.level() instanceof ServerLevel sl) {
            return ZainSavedData.get(sl).getSkills();
        }
        return new SkillSet();
    }

    public void awardSkillXp(SkillType type, int amount, String reason) {
        if (!(this.level() instanceof ServerLevel sl)) return;
        ZainSavedData data = ZainSavedData.get(sl);
        boolean leveledUp = data.getSkills().addXp(type, amount);
        if (leveledUp) {
            int newLevel = data.getSkills().getLevel(type);
            setMood(ZainMood.PROUD);
            addFriendship(8);
            data.addMemory(MemoryEntry.Category.ADVENTURE,
                "Reached " + type.name() + " Level " + newLevel + " (" + reason + ")");
            playSound(SoundEvents.PLAYER_LEVELUP, 0.8f, 1.1f);
            triggerEmote(ZainEmote.CELEBRATE);
            sendLocalizedToOwner(
                "Woo! Mera " + type.name().toLowerCase() + " level " + newLevel + " ho gaya!",
                "Woo! My " + type.name().toLowerCase() + " just hit level " + newLevel + "!",
                "میرا " + type.name().toLowerCase() + " لیول " + newLevel + " ہو گیا!",
                ZainMood.PROUD
            );
        }
    }

    public void sendLocalizedToOwner(String romanUrdu, String en, String ur, ZainMood mood) {
        String lang = "roman_urdu";
        if (this.level() instanceof ServerLevel sl) {
            lang = ZainSavedData.get(sl).getLanguagePreference();
        }
        String text = switch (lang) {
            case "en" -> en;
            case "ur" -> ur;
            default -> romanUrdu;
        };
        sendChatToOwner(text, mood, lang);
    }

    public void sendChatToOwner(String message, ZainMood mood, String lang) {
        ServerPlayer owner = getOwnerPlayer();
        if (owner == null || message == null || message.isBlank()) return;
        ModNetwork.CHANNEL.send(
            PacketDistributor.PLAYER.with(() -> owner),
            new S2CZainChatMessagePacket("Zain", message, mood.name(), lang)
        );
    }

    public void syncSnapshotToOwner() {
        ServerPlayer owner = getOwnerPlayer();
        if (owner == null || !(this.level() instanceof ServerLevel sl)) return;
        ZainSavedData data = ZainSavedData.get(sl);
        ModNetwork.CHANNEL.send(
            PacketDistributor.PLAYER.with(() -> owner),
            S2CZainSyncPacket.fromEntity(this, data)
        );
    }

    public void giveStarterKitIfNeeded() {
        if (starterKitGiven) return;
        starterKitGiven = true;
        if (this.level() instanceof ServerLevel sl) {
            ZainSavedData data = ZainSavedData.get(sl);
            CompoundTag backup = data.getSavedBackpack();
            if (backup != null && !backup.isEmpty()) {
                restoreInventorySnapshot(backup);
                data.clearSavedBackpack();
                triggerEmote(ZainEmote.WAVE);
                sendLocalizedToOwner(
                    "Main wapas aa gaya — mera saman aur armor sab safe hai!",
                    "I'm back — all my gear and armor are safe!",
                    "میں واپس آ گیا ہوں، میرا سامان محفوظ ہے!",
                    ZainMood.CHEERFUL
                );
                return;
            }
        }
        // True survival start: NO free tools, food, planks, cobble, or armor!
        // Zain must gather every single resource in the world just like a real player.
    }

    private CompoundTag captureInventorySnapshot() {
        CompoundTag snap = new CompoundTag();
        ListTag invTag = new ListTag();
        for (int i = 0; i < backpack.getContainerSize(); i++) {
            ItemStack st = backpack.getItem(i);
            if (!st.isEmpty()) {
                CompoundTag slotTag = new CompoundTag();
                slotTag.putInt("Slot", i);
                st.save(slotTag);
                invTag.add(slotTag);
            }
        }
        snap.put("Backpack", invTag);

        ListTag eqTag = new ListTag();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack st = this.getItemBySlot(slot);
            if (!st.isEmpty()) {
                CompoundTag stTag = new CompoundTag();
                stTag.putString("Slot", slot.getName());
                st.save(stTag);
                eqTag.add(stTag);
            }
        }
        snap.put("Equipment", eqTag);
        return snap;
    }

    private void restoreInventorySnapshot(CompoundTag snap) {
        backpack.clearContent();
        ListTag invTag = snap.getList("Backpack", Tag.TAG_COMPOUND);
        for (int i = 0; i < invTag.size(); i++) {
            CompoundTag slotTag = invTag.getCompound(i);
            int slot = slotTag.getInt("Slot");
            if (slot >= 0 && slot < backpack.getContainerSize()) {
                backpack.setItem(slot, ItemStack.of(slotTag));
            }
        }
        ListTag eqTag = snap.getList("Equipment", Tag.TAG_COMPOUND);
        for (int i = 0; i < eqTag.size(); i++) {
            CompoundTag stTag = eqTag.getCompound(i);
            EquipmentSlot slot = EquipmentSlot.byName(stTag.getString("Slot"));
            this.setItemSlot(slot, ItemStack.of(stTag));
        }
    }

    public void recallToOwner(ServerPlayer player) {
        setOwner(player);
        double dist = this.distanceTo(player);
        if (ZainConfig.COMMON.allowEmergencyRecallTeleport.get()
            && dist > ZainConfig.COMMON.emergencyRecallDistance.get()
            || !this.level().dimension().equals(player.level().dimension())) {
            BlockPos target = player.blockPosition().offset(2, 0, 2);
            this.teleportTo(player.serverLevel(), target.getX() + 0.5, target.getY(), target.getZ() + 0.5,
                java.util.Set.of(), this.getYRot(), this.getXRot());
        } else {
            this.getNavigation().moveTo(player, 1.25D);
        }
        setMood(ZainMood.CHEERFUL);
        setCurrentTask("Heading back to " + player.getGameProfile().getName());
    }

    public void dropGiftForOwner(ServerPlayer owner, String message) {
        ItemStack gift = ZainInventoryManager.pickGiftItem(backpack, getFriendship());
        if (gift.isEmpty()) return;
        ItemEntity dropped = new ItemEntity(this.level(), this.getX(), this.getY() + 0.6, this.getZ(), gift);
        dropped.setDeltaMovement(
            (owner.getX() - this.getX()) * 0.08,
            0.22,
            (owner.getZ() - this.getZ()) * 0.08
        );
        this.level().addFreshEntity(dropped);
        if (this.level() instanceof ServerLevel sl) {
            sl.sendParticles(ParticleTypes.HEART, getX(), getY() + 1.4, getZ(), 4, 0.25, 0.25, 0.25, 0.02);
        }
        setMood(ZainMood.PLAYFUL);
        triggerEmote(ZainEmote.SHY);
        sendLocalizedToOwner(
            message,
            "Here's a little gift for you, friend!",
            "یہ لو دوست، تمہارے لیے چھوٹا سا تحفہ!",
            ZainMood.PLAYFUL
        );
    }

    /**
     * Transfers REAL items from Zain's backpack to the player's inventory.
     * Never conjures free items or duplicates resources.
     */
    public int giveItemToOwner(ServerPlayer player, String itemQuery, int requestedCount) {
        if (player == null || itemQuery == null || itemQuery.isBlank()) return 0;
        setOwner(player);
        int want = Math.max(1, Math.min(64, requestedCount));
        String query = itemQuery.trim().toLowerCase(Locale.ROOT).replace(' ', '_');

        int transferred = 0;
        String matchedName = query.replace('_', ' ');

        for (int i = 0; i < backpack.getContainerSize() && transferred < want; i++) {
            ItemStack slot = backpack.getItem(i);
            if (slot.isEmpty() || !ZainInventoryManager.matchesItemQuery(slot, query)) continue;
            matchedName = slot.getHoverName().getString();
            int take = Math.min(want - transferred, slot.getCount());
            ItemStack toGive = slot.split(take);
            if (slot.isEmpty()) backpack.setItem(i, ItemStack.EMPTY);
            boolean added = player.getInventory().add(toGive);
            if (!added && !toGive.isEmpty()) {
                ItemEntity dropped = new ItemEntity(this.level(), player.getX(), player.getY() + 0.5, player.getZ(), toGive);
                this.level().addFreshEntity(dropped);
            }
            transferred += take;
        }

        if (transferred > 0) {
            backpack.setChanged();
            playSound(SoundEvents.ITEM_PICKUP, 0.5f, 1.15f);
            triggerEmote(ZainEmote.WAVE);
            addFriendship(3);
            setMood(ZainMood.CHEERFUL);
            if (this.level() instanceof ServerLevel sl) {
                ZainEconomyManager.recordConsumedCategory(sl, "shared", transferred);
                sl.sendParticles(ParticleTypes.HEART, getX(), getY() + 1.4, getZ(), 4, 0.25, 0.25, 0.25, 0.02);
            }
            if (transferred < want) {
                int remaining = want - transferred;
                if (!requestFetchFromChest(player, query, remaining)) {
                    sendLocalizedToOwner(
                        "Mere paas sirf " + transferred + "x " + matchedName + " tha (chests mein aur nahi mila), sab de diya!",
                        "I only had " + transferred + "x " + matchedName + " (none left in nearby chests) and gave it all to you!",
                        "میرے پاس صرف " + transferred + "x " + matchedName + " تھا، سب دے دیا!",
                        ZainMood.CHEERFUL
                    );
                } else {
                    sendLocalizedToOwner(
                        "Backpack se " + transferred + "x " + matchedName + " de diya — baaki " + remaining + " chest se la raha hoon!",
                        "Gave you " + transferred + "x " + matchedName + " from my bag — grabbing the remaining " + remaining + " from the chest!",
                        "بیگ سے " + transferred + "x " + matchedName + " دے دیا، باقی چیسٹ سے لا رہا ہوں!",
                        ZainMood.CHEERFUL
                    );
                }
            } else {
                sendLocalizedToOwner(
                    "Ye lo dost! " + transferred + "x " + matchedName + " tumhare inventory mein transfer kar diya!",
                    "Here you go! Transferred " + transferred + "x " + matchedName + " straight from my backpack.",
                    "یہ لو! " + transferred + "x " + matchedName + " تمہیں دے دیا!",
                    ZainMood.CHEERFUL
                );
            }
        } else {
            // Try nearby base chests first so Zain physically brings items instead of refusing!
            if (requestFetchFromChest(player, query, want)) {
                return 0;
            }
            // If not in chests AND it's a gatherable survival resource, proactively start collecting it!
            boolean gatherable = query.contains("wood") || query.contains("log") || query.contains("lakri")
                || query.contains("iron") || query.contains("loha") || query.contains("coal")
                || query.contains("stone") || query.contains("cobble") || query.contains("pathar")
                || query.contains("gold") || query.contains("diamond") || query.contains("dirt") || query.contains("sand");
            if (gatherable) {
                String mineTarget = query.contains("wood") || query.contains("log") || query.contains("lakri") ? "wood"
                    : query.contains("stone") || query.contains("cobble") || query.contains("pathar") ? "stone"
                    : query.contains("iron") || query.contains("loha") ? "iron"
                    : query.contains("coal") ? "coal"
                    : query.contains("gold") ? "gold"
                    : query.contains("diamond") ? "diamond"
                    : query.contains("sand") ? "sand" : "dirt";
                setResumeBuildWhenGathered(false);
                setRequestedMineTarget(mineTarget);
                setRequestedMineCount(want);
                setZainState(ZainState.MINE);
                setCurrentTask("Gathering " + want + "x " + mineTarget + " for you");
                sendLocalizedToOwner(
                    "Bag aur chests mein " + matchedName + " nahi tha — is liye main khud " + want + "x " + mineTarget + " collect karne ja raha hoon!",
                    "None in my bag or nearby chests — going to physically gather " + want + "x " + mineTarget + " for you!",
                    "بیگ اور چیسٹ میں نہیں ملا، اس لیے خود " + want + "x " + mineTarget + " جمع کرنے جا رہا ہوں!",
                    ZainMood.FOCUSED
                );
            } else {
                sendLocalizedToOwner(
                    "Bag aur paas ke chests check kiye — abhi " + matchedName + " nahi mila.",
                    "Checked my backpack and nearby chests — I don't have any " + matchedName + " right now.",
                    "بیگ اور قریب کے چیسٹ چیک کیے — ابھی " + matchedName + " نہیں ملا۔",
                    ZainMood.CAUTIOUS
                );
            }
        }
        syncSnapshotToOwner();
        return transferred;
    }

    /**
     * Finds and targets the nearest matching hostile (or named) mob within 24 blocks.
     */
    public boolean setForcedCombatTargetByName(ServerPlayer owner, String mobQuery) {
        if (owner != null) setOwner(owner);
        String q = mobQuery == null ? "mob" : mobQuery.trim().toLowerCase(Locale.ROOT);
        boolean anyEnemy = q.isEmpty() || q.equals("mob") || q.equals("enemy") || q.equals("nearest") || q.equals("that");
        AABB search = this.getBoundingBox().inflate(24.0);
        List<LivingEntity> candidates = this.level().getEntitiesOfClass(LivingEntity.class, search, e -> {
            if (e == this || !e.isAlive() || e instanceof Player) return false;
            if (anyEnemy) return e instanceof Enemy;
            ResourceLocation key = ForgeRegistries.ENTITY_TYPES.getKey(e.getType());
            String path = key != null ? key.getPath().toLowerCase(Locale.ROOT) : "";
            return path.contains(q);
        });
        candidates.sort(Comparator.comparingDouble(this::distanceToSqr));
        if (candidates.isEmpty()) {
            sendLocalizedToOwner(
                "Aas paas koi " + (anyEnemy ? "hostile mob" : q) + " nazar nahi aa raha!",
                "I don't see any " + (anyEnemy ? "hostile mob" : q) + " nearby.",
                "آس پاس کوئی " + (anyEnemy ? "دشمن" : q) + " نظر نہیں آ رہا!",
                ZainMood.CURIOUS
            );
            return false;
        }
        LivingEntity chosen = candidates.get(0);
        setForcedCombatTarget(chosen);
        setZainState(ZainState.FIGHT);
        setMood(ZainMood.FOCUSED);
        String name = chosen.getType().getDescription().getString();
        setCurrentTask("Attacking " + name);
        sendLocalizedToOwner(
            "Target locked! Abhi " + name + " ko sambhalta hoon!",
            "Target locked! Engaging " + name + "!",
            "ٹارگٹ مل گیا! " + name + " سے لڑ رہا ہوں!",
            ZainMood.FOCUSED
        );
        syncSnapshotToOwner();
        return true;
    }

    public void setHomeHere(ServerPlayer owner) {
        if (!(this.level() instanceof ServerLevel sl) || owner == null) return;
        BlockPos pos = owner.blockPosition().immutable();
        String dimId = sl.dimension().location().toString();
        ZainSavedData.get(sl).setHome(dimId, pos);
        String dimLabel = formatDimensionName(dimId);
        triggerEmote(ZainEmote.NOD);
        sendLocalizedToOwner(
            dimLabel + " ka home save kar liya: " + pos.toShortString(),
            dimLabel + " home saved at " + pos.toShortString() + "!",
            dimLabel + " کا گھر محفوظ کر لیا: " + pos.toShortString(),
            ZainMood.CHEERFUL
        );
        syncSnapshotToOwner();
    }

    public boolean returnHome(ServerPlayer owner) {
        if (!(this.level() instanceof ServerLevel sl)) return false;
        ZainSavedData data = ZainSavedData.get(sl);
        String dimId = sl.dimension().location().toString();
        String dimLabel = formatDimensionName(dimId);
        BlockPos home = data.getHome(dimId);
        if (home == null) {
            if (owner != null) {
                BlockPos owHome = data.getHome("minecraft:overworld");
                if (!"minecraft:overworld".equals(dimId) && owHome != null) {
                    sendLocalizedToOwner(
                        dimLabel + " ka home abhi set nahi hai (Overworld home: " + owHome.toShortString() + "). Yahan /zain sethome karo!",
                        "No home saved in " + dimLabel + " yet (Overworld home is " + owHome.toShortString() + "). Use /zain sethome here!",
                        dimLabel + " میں ابھی گھر سیٹ نہیں ہے۔ /zain sethome استعمال کریں!",
                        ZainMood.CURIOUS
                    );
                } else {
                    sendLocalizedToOwner(
                        "Abhi koi home set nahi hai! Pehle 'set home' bolo ya /zain sethome use karo.",
                        "No home landmark saved yet! Say 'set home' or use /zain sethome first.",
                        "ابھی کوئی گھر سیٹ نہیں ہے۔ پہلے /zain sethome استعمال کریں!",
                        ZainMood.CURIOUS
                    );
                }
            }
            return false;
        }
        double distSq = this.blockPosition().distSqr(home);
        if (distSq > 48.0 * 48.0) {
            this.teleportTo(sl, home.getX() + 0.5, home.getY(), home.getZ() + 0.5,
                java.util.Set.of(), this.getYRot(), this.getXRot());
        } else {
            this.getNavigation().moveTo(home.getX() + 0.5, home.getY(), home.getZ() + 0.5, 1.25D);
        }
        setZainState(ZainState.STAY);
        setCurrentTask("At " + dimLabel + " home (" + home.toShortString() + ")");
        sendLocalizedToOwner(
            dimLabel + " home wapas aa gaya (" + home.toShortString() + ")!",
            "Back at " + dimLabel + " home (" + home.toShortString() + ")!",
            dimLabel + " گھر واپس آ گیا ہوں!",
            ZainMood.CHEERFUL
        );
        syncSnapshotToOwner();
        return true;
    }

    public static String formatDimensionName(String dimId) {
        if ("minecraft:overworld".equals(dimId)) return "Overworld";
        if ("minecraft:the_nether".equals(dimId)) return "Nether";
        if ("minecraft:the_end".equals(dimId)) return "End";
        return dimId == null ? "World" : dimId;
    }

    public void requestQuickBuild(String description, ServerPlayer owner) {
        if (!(this.level() instanceof ServerLevel sl)) return;
        ZainSavedData data = ZainSavedData.get(sl);
        BlockPos origin = owner.blockPosition().relative(owner.getDirection(), 4);
        BuildPlan plan = ProceduralHouseBuilder.createByRequest(
            description,
            origin,
            ZainConfig.COMMON.largeBuildPermissionThreshold.get(),
            data.getBuildMaterialCorrections()
        );
        plan.setDimensionId(sl.dimension().location().toString());
        data.setActiveBuildPlan(plan);
        setZainState(ZainState.BUILD);
        if (!plan.isApproved()) {
            setCurrentTask("Awaiting approval: " + plan.getName());
            triggerEmote(ZainEmote.NOD);
            sendLocalizedToOwner(
                "Maine " + plan.getName() + " (" + plan.getWidth() + "x" + plan.getHeight() + "x"
                    + plan.getDepth() + ", " + plan.getSteps().size() + " blocks) plan kar liya hai. Preview dekh kar Build tab (Z) ya /zain plan approve se ijazat do!",
                "I planned a " + plan.getName() + " (" + plan.getWidth() + "x" + plan.getHeight() + "x"
                    + plan.getDepth() + ", " + plan.getSteps().size() + " blocks). Preview is shown in-world. Approve in Build tab (Z) or /zain plan approve!",
                plan.getName() + " کا منصوبہ تیار ہے، Build ٹیب (Z) سے اجازت دیں!",
                ZainMood.CURIOUS
            );
        } else {
            setCurrentTask("Building " + plan.getName());
        }
        syncSnapshotToOwner();
    }

    public boolean tryAddToBackpack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        ItemStack leftover = backpack.addItem(stack.copy());
        return leftover.isEmpty();
    }

    // ---- Tick Logic (Optimized for Low-End PCs) ----

    @Override
    public void tick() {
        super.tick();
        if (this.level().isClientSide) return;

        // Pull persistent settings on first tick after load
        if (this.tickCount == 1 && this.level() instanceof ServerLevel sl) {
            ZainSavedData data = ZainSavedData.get(sl);
            if (ownerUuid == null && data.getOwnerUuid() != null) ownerUuid = data.getOwnerUuid();
            this.entityData.set(DATA_FRIENDSHIP, data.getFriendship());
            this.entityData.set(DATA_AUTONOMOUS, data.isAutonomous());
            this.entityData.set(DATA_STATE, data.getState().name());
            this.entityData.set(DATA_MOOD, data.getMood().name());
            giveStarterKitIfNeeded();
            data.setCompanionUuid(this.getUUID());
        }

        // Slow hunger drain during activity
        if (++hungerTicker >= 240) {
            hungerTicker = 0;
            if (getFoodLevel() > 2 && (getZainState() == ZainState.MINE || getZainState() == ZainState.FIGHT || getZainState() == ZainState.BUILD)) {
                setFoodLevel(getFoodLevel() - 1);
            }
            cooldowns.prune(this.level().getGameTime());
        }

        // Auto-collect nearby dropped items into backpack
        if (++pickupTicker >= 12) {
            pickupTicker = 0;
            collectNearbyItems();
            if (this.horizontalCollision && this.level() instanceof ServerLevel sl) {
                ZainBlockInteractHelper.openNearbyBlockingPassage(this, sl);
            }
        }

        // Periodic armor & offhand upgrade check
        if (++armorTicker >= 60) {
            armorTicker = 0;
            ZainInventoryManager.equipBestArmor(this);
            ZainInventoryManager.equipBestOffhandShield(this);
        }

        // Monitor owner safety (react when player is hurt)
        ServerPlayer owner = getOwnerPlayer();
        if (owner != null) {
            boolean lowNow = owner.getHealth() < 8.0f && owner.isAlive();
            if (lowNow && !wasOwnerLowHp && this.distanceTo(owner) < 28.0f) {
                setMood(ZainMood.WORRIED);
                sendLocalizedToOwner(
                    "Careful! Tumhari health kam hai — main cover karta hoon!",
                    "Careful! Your health is low — let me cover you!",
                    "ہوشیار! تمہاری صحت کم ہے، میں سنبھالتا ہوں!",
                    ZainMood.WORRIED
                );
                if (getZainState() == ZainState.EXPLORE || getZainState() == ZainState.MINE || getZainState() == ZainState.FARM) {
                    setZainState(ZainState.FOLLOW);
                }
            }
            wasOwnerLowHp = lowNow;
        }

        // Emote countdown & MC-style crouch-spam greeting animation
        if (emoteTicksRemaining > 0) {
            emoteTicksRemaining--;
            this.entityData.set(DATA_EMOTE_TICKS, emoteTicksRemaining);
            ZainEmote active = getActiveEmote();
            if (active == ZainEmote.CROUCH_GREET) {
                this.setShiftKeyDown((emoteTicksRemaining / 6) % 2 == 0);
            } else if (active == ZainEmote.CELEBRATE && this.onGround() && emoteTicksRemaining % 14 == 0) {
                this.getJumpControl().jump();
            } else if (active == ZainEmote.SNEAK_GUARD) {
                this.setShiftKeyDown(true);
            }
            if (emoteTicksRemaining == 0) {
                this.entityData.set(DATA_EMOTE, ZainEmote.NONE.name());
                this.setShiftKeyDown(false);
            }
        }

        // Situational real-player awareness: creeper danger, owner crouch-greet, tired mood
        if (++awarenessTicker >= 12) {
            awarenessTicker = 0;
            checkRealPlayerAwareness();
        }

        // Subtle speaking particles so voice replies feel alive in-world
        if (isSpeaking() && this.tickCount % 16 == 0 && this.level() instanceof ServerLevel sl) {
            sl.sendParticles(ParticleTypes.NOTE, getX(), getY() + 2.05, getZ(), 1, 0.18, 0.08, 0.18, 0.0);
        }

        // Optional chunk-forcing ticket for far-away survival activity (OFF by default for low-end PCs)
        if (++chunkTicketTicker >= 40 && this.level() instanceof ServerLevel sl) {
            chunkTicketTicker = 0;
            updateForcedChunkTicket(sl);
        }

        // Sync live telemetry snapshot every 20 ticks (1s) — gentle on bandwidth
        if (++syncTicker >= 20) {
            syncTicker = 0;
            syncSnapshotToOwner();
        }
    }

    private void updateForcedChunkTicket(ServerLevel sl) {
        if (!ZainConfig.COMMON.keepZainChunkLoaded.get()) {
            releaseForcedChunkTicket(sl);
            return;
        }
        int cx = this.blockPosition().getX() >> 4;
        int cz = this.blockPosition().getZ() >> 4;
        ResourceKey<Level> dim = sl.dimension();
        if (lastForcedDim != null && dim.equals(lastForcedDim) && cx == lastForcedChunkX && cz == lastForcedChunkZ) {
            return;
        }
        releaseForcedChunkTicket(sl);
        try {
            ForgeChunkManager.forceChunk(sl, ZainAiMod.MOD_ID, this, cx, cz, true, true);
            lastForcedChunkX = cx;
            lastForcedChunkZ = cz;
            lastForcedDim = dim;
        } catch (Throwable t) {
            ZainAiMod.LOGGER.debug("Chunk ticket force skipped: {}", t.getMessage());
        }
    }

    public void releaseForcedChunkTicket(ServerLevel sl) {
        if (lastForcedDim == null || lastForcedChunkX == Integer.MIN_VALUE || lastForcedChunkZ == Integer.MIN_VALUE) {
            return;
        }
        ServerLevel ticketLevel = sl != null && sl.getServer() != null
            ? sl.getServer().getLevel(lastForcedDim)
            : sl;
        if (ticketLevel != null) {
            try {
                ForgeChunkManager.forceChunk(ticketLevel, ZainAiMod.MOD_ID, this,
                    lastForcedChunkX, lastForcedChunkZ, false, true);
            } catch (Throwable ignored) {}
        }
        lastForcedChunkX = Integer.MIN_VALUE;
        lastForcedChunkZ = Integer.MIN_VALUE;
        lastForcedDim = null;
    }

    private void checkRealPlayerAwareness() {
        long now = System.currentTimeMillis();
        // 1. Trigger TIRED mood when hungry or exhausted late at night
        if (getFoodLevel() <= 5 && getMood() != ZainMood.WORRIED && getMood() != ZainMood.TIRED) {
            setMood(ZainMood.TIRED);
        }

        // 2. Creeper proximity panic warning
        if (now - lastCreeperWarnMs > 18_000L) {
            List<Creeper> creepers = this.level().getEntitiesOfClass(
                Creeper.class, this.getBoundingBox().inflate(protectMode ? 12.0 : 8.5), Creeper::isAlive);
            if (!creepers.isEmpty()) {
                lastCreeperWarnMs = now;
                setMood(ZainMood.WORRIED);
                triggerEmote(ZainEmote.SNEAK_GUARD, 48);
                sendLocalizedToOwner(
                    "CREEPER!! Peechhe hato dost, phatne wala hai!",
                    "CREEPER nearby!! Watch out, step back!",
                    "کریپر قریب ہے!! پیچھے ہٹ جاؤ!",
                    ZainMood.WORRIED
                );
                return;
            }
        }

        // 2b. Protect mode: immediately intercept any hostile mob near the owner
        ServerPlayer protectedOwner = getOwnerPlayer();
        if (protectMode && protectedOwner != null && this.getTarget() == null) {
            List<Mob> threats = this.level().getEntitiesOfClass(Mob.class,
                protectedOwner.getBoundingBox().inflate(10.0),
                m -> m.isAlive() && m instanceof Enemy);
            if (!threats.isEmpty()) {
                threats.sort(Comparator.comparingDouble(protectedOwner::distanceToSqr));
                setForcedCombatTarget(threats.get(0));
            }
        }

        // 3. Mirror owner's classic Minecraft crouch-spam greeting!
        ServerPlayer owner = getOwnerPlayer();
        if (owner != null && owner.isShiftKeyDown() && this.distanceTo(owner) <= 6.0f
            && emoteTicksRemaining == 0 && now - lastCrouchGreetMs > 20_000L) {
            lastCrouchGreetMs = now;
            setMood(ZainMood.PLAYFUL);
            triggerEmote(ZainEmote.CROUCH_GREET, 36);
            this.getLookControl().setLookAt(owner, 30.0F, 30.0F);
            addFriendship(2);
            sendLocalizedToOwner(
                "Hehe salaam dost! Kya haal hain?",
                "Hehe hey friend! Ready for something fun?",
                "ہیلو دوست! کیا حال ہیں؟",
                ZainMood.PLAYFUL
            );
        }
    }

    private void collectNearbyItems() {
        AABB box = this.getBoundingBox().inflate(2.4);
        List<ItemEntity> items = this.level().getEntitiesOfClass(ItemEntity.class, box,
            e -> e.isAlive() && !e.hasPickUpDelay());
        for (ItemEntity itemEntity : items) {
            ItemStack st = itemEntity.getItem();
            ItemStack leftover = backpack.addItem(st.copy());
            if (leftover.isEmpty()) {
                this.take(itemEntity, st.getCount());
                if (this.level() instanceof ServerLevel sl) {
                    ZainEconomyManager.recordProducedStack(sl, st);
                }
                itemEntity.discard();
                playSound(SoundEvents.ITEM_PICKUP, 0.25f, 1.4f);
                ZainInventoryManager.equipBestArmor(this);
                ZainInventoryManager.equipBestOffhandShield(this);
                // Celebrate rare finds like diamonds, emeralds, or ancient debris!
                if ((st.is(Items.DIAMOND) || st.is(Items.EMERALD) || st.is(Items.ANCIENT_DEBRIS))
                    && System.currentTimeMillis() - lastRareFindMs > 15_000L) {
                    lastRareFindMs = System.currentTimeMillis();
                    setMood(ZainMood.PROUD);
                    triggerEmote(ZainEmote.CELEBRATE);
                    addFriendship(5);
                    sendLocalizedToOwner(
                        "OOO!! " + st.getHoverName().getString() + " mila hai dost! Kya baat hai!",
                        "WHOA!! We got " + st.getHoverName().getString() + "! Awesome find!",
                        "زبردست!! " + st.getHoverName().getString() + " مل گیا!",
                        ZainMood.PROUD
                    );
                }
            } else if (leftover.getCount() < st.getCount()) {
                int picked = st.getCount() - leftover.getCount();
                if (this.level() instanceof ServerLevel sl) {
                    ItemStack partial = st.copy();
                    partial.setCount(picked);
                    ZainEconomyManager.recordProducedStack(sl, partial);
                }
                itemEntity.setItem(leftover);
            }
        }
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (!this.level().isClientSide && player instanceof ServerPlayer sp) {
            // Protect ownership on multiplayer / LAN worlds
            if (ownerUuid == null) {
                setOwner(sp);
            } else if (!ownerUuid.equals(sp.getUUID())) {
                sp.displayClientMessage(Component.literal("§e[Zain] §fMain kisi aur dost ka companion hoon!"), true);
                return InteractionResult.FAIL;
            }
            // Shift + Right-Click opens Zain's real inventory & equipment screen directly!
            if (player.isShiftKeyDown()) {
                openBackpack(sp);
                return InteractionResult.sidedSuccess(this.level().isClientSide);
            }
            ItemStack held = player.getItemInHand(hand);
            // Allow gifting food/tools/blocks directly to Zain
            if (!held.isEmpty()) {
                ItemStack single = held.copy();
                single.setCount(1);
                if (tryAddToBackpack(single)) {
                    if (!player.getAbilities().instabuild) held.shrink(1);
                    addFriendship(6);
                    setMood(ZainMood.CHEERFUL);
                    if (this.level() instanceof ServerLevel sl) {
                        sl.sendParticles(ParticleTypes.HEART, getX(), getY() + 1.3, getZ(), 4, 0.25, 0.25, 0.25, 0.02);
                    }
                    sendLocalizedToOwner(
                        "Shukriya dost! " + single.getHoverName().getString() + " rakh liya!",
                        "Thanks for the " + single.getHoverName().getString() + "!",
                        "شکریہ دوست!",
                        ZainMood.CHEERFUL
                    );
                    syncSnapshotToOwner();
                    return InteractionResult.CONSUME;
                }
            }
            syncSnapshotToOwner();
            ModNetwork.CHANNEL.send(
                PacketDistributor.PLAYER.with(() -> sp),
                new com.zainai.network.S2COpenZainScreenPacket()
            );
        }
        return InteractionResult.sidedSuccess(this.level().isClientSide);
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        boolean hit = super.hurt(source, amount);
        if (hit && !this.level().isClientSide) {
            Entity attacker = source.getEntity();
            if (attacker instanceof Player p && ownerUuid != null && ownerUuid.equals(p.getUUID())) {
                long now = System.currentTimeMillis();
                if (now - lastFriendlyFireMs > 8_000L) {
                    lastFriendlyFireMs = now;
                    setMood(ZainMood.WORRIED);
                    triggerEmote(ZainEmote.SHAKE_HEAD);
                    sendLocalizedToOwner(
                        "Arey yaar! Friendly fire! Galti se lag gaya ya naraz ho?",
                        "Hey! Friendly fire! Was that an accident or are you mad at me?",
                        "ارے یار! غلطی سے مار دیا کیا؟",
                        ZainMood.WORRIED
                    );
                }
            } else if (attacker instanceof Mob mob) {
                this.setTarget(mob);
            }
            if (this.getHealth() < this.getMaxHealth() * 0.35f) {
                setMood(ZainMood.CAUTIOUS);
            }
        }
        return hit;
    }

    @Override
    public boolean doHurtTarget(Entity target) {
        float base = (float) this.getAttributeValue(Attributes.ATTACK_DAMAGE);
        float bonus = getSkills().combatDamageBonus();
        boolean hit = target.hurt(this.damageSources().mobAttack(this), base + bonus);
        if (hit && target instanceof Mob mob && !mob.isAlive()) {
            awardSkillXp(SkillType.COMBAT, 18, "defeated " + mob.getType().getDescription().getString());
            addFriendship(3);
        }
        return hit;
    }

    @Override
    public boolean removeWhenFarAway(double dist) {
        return false; // Never despawn Zain!
    }

    @Override
    protected void dropAllDeathLoot(DamageSource source) {
        if (ZainConfig.COMMON.keepInventoryOnDeath.get()) {
            // Keep-inventory mode: items are backed up into ZainSavedData with zero drops (no duplication).
            return;
        }
        // Survival-authentic mode: physically drop real backpack and equipment items once.
        for (int i = 0; i < backpack.getContainerSize(); i++) {
            ItemStack st = backpack.getItem(i);
            if (!st.isEmpty()) {
                this.spawnAtLocation(st.copy());
                backpack.setItem(i, ItemStack.EMPTY);
            }
        }
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack st = this.getItemBySlot(slot);
            if (!st.isEmpty()) {
                this.spawnAtLocation(st.copy());
                this.setItemSlot(slot, ItemStack.EMPTY);
            }
        }
        backpack.setChanged();
    }

    @Override
    public void remove(RemovalReason reason) {
        if (!this.level().isClientSide && this.level() instanceof ServerLevel sl) {
            releaseForcedChunkTicket(sl);
        }
        super.remove(reason);
    }

    @Override
    public void die(DamageSource source) {
        if (this.level() instanceof ServerLevel sl) {
            releaseForcedChunkTicket(sl);
            ZainSavedData data = ZainSavedData.get(sl);
            if (ZainConfig.COMMON.keepInventoryOnDeath.get()) {
                data.setSavedBackpack(captureInventorySnapshot());
            } else {
                data.clearSavedBackpack();
            }
            int delaySecs = ZainConfig.COMMON.respawnDelaySeconds.get();
            if (ZainConfig.COMMON.autoRespawnOnDeath.get()) {
                data.scheduleRespawn(sl.getServer().overworld().getGameTime() + (delaySecs * 20L));
            } else {
                data.setCompanionUuid(null);
            }
            data.addMemory(MemoryEntry.Category.ADVENTURE,
                "Fell in battle to " + source.getMsgId() + " — memories & progression preserved.");
            boolean keep = ZainConfig.COMMON.keepInventoryOnDeath.get();
            sendLocalizedToOwner(
                "Ouch, main haar gaya (" + source.getMsgId() + ")! "
                    + (keep ? "Mera saman safe hai." : "Mera saman wahin gir gaya — utha lena!")
                    + (ZainConfig.COMMON.autoRespawnOnDeath.get() ? " " + delaySecs + "s me respawn ho jaunga!" : ""),
                "Ouch, I fell to " + source.getMsgId() + "! "
                    + (keep ? "My gear is safely backed up." : "My gear dropped where I fell!")
                    + (ZainConfig.COMMON.autoRespawnOnDeath.get() ? " Respawning in " + delaySecs + "s." : ""),
                "اوچ، میں ہار گیا! " + (ZainConfig.COMMON.autoRespawnOnDeath.get() ? delaySecs + " سیکنڈ میں واپس آ جاؤں گا۔" : ""),
                ZainMood.WORRIED
            );
        }
        super.die(source);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (ownerUuid != null) tag.putUUID("OwnerUuid", ownerUuid);
        tag.putBoolean("StarterKit", starterKitGiven);
        tag.putInt("FoodLevel", getFoodLevel());
        tag.putString("MineTarget", requestedMineTarget);
        tag.putInt("MineCount", requestedMineCount);
        tag.putBoolean("ProtectMode", protectMode);
        tag.putString("CraftItem", requestedCraftItem);
        tag.putBoolean("ResumeBuild", resumeBuildWhenGathered);
        tag.putBoolean("AutonomousTask", autonomousTaskActive);
        if (pendingChestMode != null && !pendingChestMode.isEmpty()) {
            tag.putString("PendingChestMode", pendingChestMode);
            tag.putString("PendingChestQuery", pendingChestQuery == null ? "" : pendingChestQuery);
            tag.putInt("PendingChestCount", pendingChestCount);
            if (pendingChestPos != null) tag.putLong("PendingChestPos", pendingChestPos.asLong());
        }

        ListTag invTag = new ListTag();
        for (int i = 0; i < backpack.getContainerSize(); i++) {
            ItemStack st = backpack.getItem(i);
            if (!st.isEmpty()) {
                CompoundTag slotTag = new CompoundTag();
                slotTag.putInt("Slot", i);
                st.save(slotTag);
                invTag.add(slotTag);
            }
        }
        tag.put("Backpack", invTag);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (tag.hasUUID("OwnerUuid")) ownerUuid = tag.getUUID("OwnerUuid");
        starterKitGiven = tag.getBoolean("StarterKit");
        if (tag.contains("FoodLevel")) setFoodLevel(tag.getInt("FoodLevel"));
        if (tag.contains("MineTarget")) requestedMineTarget = tag.getString("MineTarget");
        if (tag.contains("MineCount")) requestedMineCount = Math.max(0, tag.getInt("MineCount"));
        if (tag.contains("ProtectMode")) protectMode = tag.getBoolean("ProtectMode");
        if (tag.contains("CraftItem")) requestedCraftItem = tag.getString("CraftItem");
        resumeBuildWhenGathered = tag.getBoolean("ResumeBuild");
        autonomousTaskActive = tag.getBoolean("AutonomousTask");
        pendingChestMode = tag.getString("PendingChestMode");
        pendingChestQuery = tag.getString("PendingChestQuery");
        pendingChestCount = Math.max(0, tag.getInt("PendingChestCount"));
        pendingChestPos = tag.contains("PendingChestPos") ? BlockPos.of(tag.getLong("PendingChestPos")) : null;

        backpack.clearContent();
        ListTag invTag = tag.getList("Backpack", Tag.TAG_COMPOUND);
        for (int i = 0; i < invTag.size(); i++) {
            CompoundTag slotTag = invTag.getCompound(i);
            int slot = slotTag.getInt("Slot");
            if (slot >= 0 && slot < backpack.getContainerSize()) {
                backpack.setItem(slot, ItemStack.of(slotTag));
            }
        }
    }

    public static ZainEntity findByUuidAcrossLevels(net.minecraft.server.MinecraftServer server, UUID id) {
        if (server == null || id == null) return null;
        for (ServerLevel sl : server.getAllLevels()) {
            Entity found = sl.getEntity(id);
            if (found instanceof ZainEntity zain && zain.isAlive()) return zain;
        }
        return null;
    }

    public static ZainEntity findExisting(ServerLevel level) {
        ZainSavedData data = ZainSavedData.get(level);
        ZainEntity byId = findByUuidAcrossLevels(level.getServer(), data.getCompanionUuid());
        if (byId != null) return byId;

        // Secondary scan across loaded entities so chunks/reloads never lose canonical companion
        for (ServerLevel sl : level.getServer().getAllLevels()) {
            for (Entity e : sl.getAllEntities()) {
                if (e instanceof ZainEntity zain && zain.isAlive()) {
                    data.setCompanionUuid(zain.getUUID());
                    return zain;
                }
            }
        }
        return null;
    }

    /**
     * Finds a safe solid standing spot near {@code anchor} (no lava/fire/suffocation).
     */
    public static BlockPos findSafeSpawnNear(ServerLevel level, BlockPos anchor) {
        int[][] offsets = {
            {2, 1}, {-2, 1}, {1, 2}, {-1, -2}, {3, 0}, {-3, 0}, {0, 3}, {0, -3},
            {2, -2}, {-2, 2}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}
        };
        for (int[] off : offsets) {
            for (int dy = 2; dy >= -3; dy--) {
                BlockPos cand = anchor.offset(off[0], dy, off[1]);
                if (!level.isInWorldBounds(cand)) continue;
                BlockState floor = level.getBlockState(cand.below());
                BlockState body = level.getBlockState(cand);
                BlockState head = level.getBlockState(cand.above());
                if (floor.isSolidRender(level, cand.below())
                    && !floor.is(net.minecraft.world.level.block.Blocks.LAVA)
                    && !floor.is(net.minecraft.world.level.block.Blocks.FIRE)
                    && !floor.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)
                    && !floor.is(net.minecraft.world.level.block.Blocks.CACTUS)
                    && body.getCollisionShape(level, cand).isEmpty()
                    && head.getCollisionShape(level, cand.above()).isEmpty()
                    && !body.is(net.minecraft.world.level.block.Blocks.LAVA)) {
                    return cand.immutable();
                }
            }
        }
        return anchor.offset(2, 0, 1).immutable();
    }

    /**
     * Spawns the single canonical Zain companion at a safe position near {@code anchor}.
     * On respawn ({@code isRespawn == true}), skips free starter kit if keep-inventory is false
     * so items are never duplicated!
     */
    public static ZainEntity spawnAtSafeLocation(ServerLevel level, ServerPlayer player, BlockPos anchor, boolean isRespawn) {
        ZainEntity existing = findExisting(level);
        if (existing != null) {
            if (player != null) existing.setOwner(player);
            return existing;
        }
        ZainEntity zain = ModEntities.ZAIN.get().create(level);
        if (zain == null) return null;
        BlockPos pos = findSafeSpawnNear(level, anchor);
        zain.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, player != null ? player.getYRot() : 0.0F, 0.0F);
        if (player != null) {
            zain.setOwner(player);
        } else {
            ZainSavedData.get(level).setCompanionUuid(zain.getUUID());
        }
        if (isRespawn && !ZainConfig.COMMON.keepInventoryOnDeath.get()) {
            // Survival-authentic respawn: never conjure replacement starter gear after dropping real items
            zain.starterKitGiven = true;
        } else {
            zain.giveStarterKitIfNeeded();
        }
        if (!level.addFreshEntity(zain)) {
            return findExisting(level);
        }
        ZainSavedData data = ZainSavedData.get(level);
        data.setCompanionUuid(zain.getUUID());
        if (!isRespawn && player != null) {
            data.addMemory(MemoryEntry.Category.ADVENTURE,
                "Joined " + player.getGameProfile().getName() + " at " + pos.toShortString());
        }
        ZainAiMod.LOGGER.info("{} Zain companion at {}", isRespawn ? "Respawned" : "Spawned", pos.toShortString());
        return zain;
    }

    public static ZainEntity findOrSummon(ServerLevel level, ServerPlayer player) {
        ZainEntity existing = findExisting(level);
        if (existing != null) {
            existing.setOwner(player);
            return existing;
        }
        ZainSavedData data = ZainSavedData.get(level);
        if (data.isPendingRespawn()) {
            // Explicit summon/command clears pending timer so player is never stuck waiting
            data.clearPendingRespawn();
        }
        return spawnAtSafeLocation(level, player, player.blockPosition(), data.hasJoinedWorldOnce());
    }

    public boolean isSafeToStandOn(BlockPos pos) {
        BlockState below = this.level().getBlockState(pos.below());
        if (below.isAir()) return false;
        return !below.getFluidState().isSource() || below.isSolidRender(this.level(), pos.below());
    }
}
