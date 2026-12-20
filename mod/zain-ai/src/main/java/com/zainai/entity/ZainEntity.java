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
import com.zainai.entity.ai.ZainBuildGoal;
import com.zainai.entity.ai.ZainCombatGoal;
import com.zainai.entity.ai.ZainCraftGoal;
import com.zainai.entity.ai.ZainDailyRoutineGoal;
import com.zainai.entity.ai.ZainExploreGoal;
import com.zainai.entity.ai.ZainFarmGoal;
import com.zainai.entity.ai.ZainFollowPlayerGoal;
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
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.network.PacketDistributor;

import java.util.List;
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
    private String requestedCraftItem = "torch";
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
        this.goalSelector.addGoal(9, new ZainExploreGoal(this));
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
        this.requestedMineTarget = (target == null || target.isBlank()) ? "ore" : target.toLowerCase();
    }

    public String getRequestedCraftItem() { return requestedCraftItem; }
    public void setRequestedCraftItem(String item) {
        this.requestedCraftItem = (item == null || item.isBlank()) ? "torch" : item.toLowerCase();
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
        backpack.addItem(new ItemStack(Items.BREAD, 8));
        backpack.addItem(new ItemStack(Items.TORCH, 16));
        backpack.addItem(new ItemStack(Items.OAK_PLANKS, 24));
        backpack.addItem(new ItemStack(Items.COBBLESTONE, 24));
        backpack.addItem(new ItemStack(Items.WOODEN_PICKAXE, 1));
        backpack.addItem(new ItemStack(Items.STONE_SWORD, 1));
        backpack.addItem(new ItemStack(Items.SHIELD, 1));
        backpack.addItem(new ItemStack(Items.ARROW, 12));
        this.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE_SWORD));
        ZainInventoryManager.equipBestOffhandShield(this);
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
            if (lowNow && !wasOwnerLowHp) {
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

        // Sync live telemetry snapshot every 20 ticks (1s) — gentle on bandwidth
        if (++syncTicker >= 20) {
            syncTicker = 0;
            syncSnapshotToOwner();
        }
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
                Creeper.class, this.getBoundingBox().inflate(8.5), Creeper::isAlive);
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
                itemEntity.discard();
                playSound(SoundEvents.ITEM_PICKUP, 0.25f, 1.4f);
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
        // Items are backed up into ZainSavedData so Zain never loses or duplicates gear on death.
    }

    @Override
    public void die(DamageSource source) {
        if (this.level() instanceof ServerLevel sl) {
            ZainSavedData data = ZainSavedData.get(sl);
            data.setSavedBackpack(captureInventorySnapshot());
            data.addMemory(MemoryEntry.Category.ADVENTURE,
                "Fell in battle to " + source.getMsgId() + " — gear safely backed up for recall.");
            sendLocalizedToOwner(
                "Ouch, unhon ne mujhe maar diya! Mera saman safe hai — Recall Horn ya /zain summon se bula lo!",
                "Ouch, they got me! My gear is safely backed up — use the Recall Horn or /zain summon!",
                "اوچ، میں ہار گیا! میرا سامان محفوظ ہے، مجھے دوبارہ بلا لو!",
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
        tag.putString("CraftItem", requestedCraftItem);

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
        if (tag.contains("CraftItem")) requestedCraftItem = tag.getString("CraftItem");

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

    public static ZainEntity findExisting(ServerLevel level) {
        ZainSavedData data = ZainSavedData.get(level);
        UUID id = data.getCompanionUuid();
        if (id != null) {
            for (ServerLevel sl : level.getServer().getAllLevels()) {
                Entity found = sl.getEntity(id);
                if (found instanceof ZainEntity zain && zain.isAlive()) return zain;
            }
        }
        return null;
    }

    public static ZainEntity findOrSummon(ServerLevel level, ServerPlayer player) {
        ZainEntity existing = findExisting(level);
        if (existing != null) {
            existing.setOwner(player);
            return existing;
        }
        ZainEntity zain = ModEntities.ZAIN.get().create(level);
        if (zain == null) return null;
        BlockPos pos = player.blockPosition().offset(2, 0, 1);
        zain.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, player.getYRot(), 0.0F);
        zain.setOwner(player);
        zain.giveStarterKitIfNeeded();
        level.addFreshEntity(zain);
        ZainSavedData.get(level).addMemory(MemoryEntry.Category.ADVENTURE,
            "Joined " + player.getGameProfile().getName() + " at " + pos.toShortString());
        ZainAiMod.LOGGER.info("Summoned Zain companion for player {}", player.getGameProfile().getName());
        return zain;
    }

    public boolean isSafeToStandOn(BlockPos pos) {
        BlockState below = this.level().getBlockState(pos.below());
        if (below.isAir()) return false;
        return !below.getFluidState().isSource() || below.isSolidRender(this.level(), pos.below());
    }
}
