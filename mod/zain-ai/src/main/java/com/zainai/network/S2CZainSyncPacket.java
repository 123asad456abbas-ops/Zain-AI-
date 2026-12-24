package com.zainai.network;

import com.zainai.building.BuildPlan;
import com.zainai.data.MemoryEntry;
import com.zainai.data.SkillSet;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import com.zainai.entity.ai.ZainInventoryManager;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Full live snapshot pushed from server to client every second and upon state changes.
 * Powers the Zain GUI, Memory & Skills display, Build Tab, and 3D in-world Build Preview.
 */
public final class S2CZainSyncPacket {
    public final ZainState state;
    public final ZainMood mood;
    public final boolean autonomous;
    public final String currentTask;
    public final float health;
    public final float maxHealth;
    public final int foodLevel;
    public final int friendship;
    public final SkillSet skills;
    public final List<MemoryEntry> recentMemories;
    public final String inventorySummary;
    public final BuildPlan activeBuildPlan;
    public final List<String> personalGoals;
    public final String languagePreference;
    public final List<String> landmarks;
    public final boolean hasZainLocation;
    public final double zainX;
    public final double zainY;
    public final double zainZ;
    public final String zainDimension;
    public final int zainEntityId;
    public final boolean hasOwnerDeathPos;
    public final int ownerDeathX;
    public final int ownerDeathY;
    public final int ownerDeathZ;
    public final String ownerDeathDimension;
    public final String playstylePreset;
    public final String activeJobsSummary;
    public final boolean independentMode;
    public final String chatVerbosity;
    public final String progressionMode;
    public final String gearShareMode;

    public S2CZainSyncPacket(
        ZainState state,
        ZainMood mood,
        boolean autonomous,
        String currentTask,
        float health,
        float maxHealth,
        int foodLevel,
        int friendship,
        SkillSet skills,
        List<MemoryEntry> recentMemories,
        String inventorySummary,
        BuildPlan activeBuildPlan,
        List<String> personalGoals,
        String languagePreference,
        List<String> landmarks,
        boolean hasZainLocation,
        double zainX,
        double zainY,
        double zainZ,
        String zainDimension,
        int zainEntityId,
        boolean hasOwnerDeathPos,
        int ownerDeathX,
        int ownerDeathY,
        int ownerDeathZ,
        String ownerDeathDimension,
        String playstylePreset,
        String activeJobsSummary,
        boolean independentMode,
        String chatVerbosity,
        String progressionMode,
        String gearShareMode
    ) {
        this.state = state;
        this.mood = mood;
        this.autonomous = autonomous;
        this.currentTask = currentTask;
        this.health = health;
        this.maxHealth = maxHealth;
        this.foodLevel = foodLevel;
        this.friendship = friendship;
        this.skills = skills;
        this.recentMemories = recentMemories;
        this.inventorySummary = inventorySummary;
        this.activeBuildPlan = activeBuildPlan;
        this.personalGoals = personalGoals;
        this.languagePreference = languagePreference == null || languagePreference.isBlank() ? "roman_urdu" : languagePreference;
        this.landmarks = landmarks == null ? List.of() : landmarks;
        this.hasZainLocation = hasZainLocation;
        this.zainX = zainX;
        this.zainY = zainY;
        this.zainZ = zainZ;
        this.zainDimension = zainDimension == null || zainDimension.isBlank() ? "minecraft:overworld" : zainDimension;
        this.zainEntityId = zainEntityId;
        this.hasOwnerDeathPos = hasOwnerDeathPos;
        this.ownerDeathX = ownerDeathX;
        this.ownerDeathY = ownerDeathY;
        this.ownerDeathZ = ownerDeathZ;
        this.ownerDeathDimension = ownerDeathDimension == null || ownerDeathDimension.isBlank() ? "minecraft:overworld" : ownerDeathDimension;
        this.playstylePreset = playstylePreset == null || playstylePreset.isBlank() ? "balanced" : playstylePreset;
        this.activeJobsSummary = activeJobsSummary == null ? "" : activeJobsSummary;
        this.independentMode = independentMode;
        this.chatVerbosity = chatVerbosity == null || chatVerbosity.isBlank() ? "balanced" : chatVerbosity;
        this.progressionMode = progressionMode == null || progressionMode.isBlank() ? "ask" : progressionMode;
        this.gearShareMode = gearShareMode == null || gearShareMode.isBlank() ? "upgrade_and_share" : gearShareMode;
    }

    public static S2CZainSyncPacket fromEntity(ZainEntity zain, ZainSavedData data) {
        List<MemoryEntry> all = data.getMemories();
        int from = Math.max(0, all.size() - 12);
        List<MemoryEntry> recent = new ArrayList<>(all.subList(from, all.size()));
        List<String> landmarkList = new ArrayList<>();
        data.getLandmarks().forEach((name, pos) -> landmarkList.add(name + " (" + pos.toShortString() + ")"));
        net.minecraft.core.BlockPos deathPos = data.getOwnerDeathPos();
        boolean hasDeath = data.isOwnerDeathPending() && deathPos != null;
        return new S2CZainSyncPacket(
            zain.getZainState(),
            zain.getMood(),
            zain.isAutonomous(),
            zain.getCurrentTask(),
            zain.getHealth(),
            zain.getMaxHealth(),
            zain.getFoodLevel(),
            data.getFriendship(),
            data.getSkills(),
            recent,
            ZainInventoryManager.summarizeInventory(zain.getBackpack()),
            data.getActiveBuildPlan(),
            new ArrayList<>(data.getPersonalGoals()),
            data.getLanguagePreference(),
            landmarkList,
            zain.isAlive(),
            zain.getX(),
            zain.getY(),
            zain.getZ(),
            zain.level().dimension().location().toString(),
            zain.getId(),
            hasDeath,
            hasDeath ? deathPos.getX() : 0,
            hasDeath ? deathPos.getY() : 0,
            hasDeath ? deathPos.getZ() : 0,
            data.getOwnerDeathDimension(),
            data.getPlaystylePreset(),
            zain.level() instanceof net.minecraft.server.level.ServerLevel sl ? zain.buildActiveJobsSummary(sl) : "",
            data.isIndependentMode(),
            data.getChatVerbosity(),
            data.getProgressionMode(),
            data.getGearShareMode()
        );
    }

    public static void encode(S2CZainSyncPacket msg, FriendlyByteBuf buf) {
        buf.writeEnum(msg.state);
        buf.writeEnum(msg.mood);
        buf.writeBoolean(msg.autonomous);
        buf.writeUtf(msg.currentTask, 128);
        buf.writeFloat(msg.health);
        buf.writeFloat(msg.maxHealth);
        buf.writeVarInt(msg.foodLevel);
        buf.writeVarInt(msg.friendship);
        msg.skills.encode(buf);
        buf.writeVarInt(msg.recentMemories.size());
        for (MemoryEntry m : msg.recentMemories) m.encode(buf);
        buf.writeUtf(msg.inventorySummary, 256);
        buf.writeBoolean(msg.activeBuildPlan != null);
        if (msg.activeBuildPlan != null) msg.activeBuildPlan.encodePreview(buf);
        buf.writeVarInt(msg.personalGoals.size());
        for (String g : msg.personalGoals) buf.writeUtf(g, 128);
        buf.writeUtf(msg.languagePreference, 32);
        buf.writeVarInt(msg.landmarks.size());
        for (String lm : msg.landmarks) buf.writeUtf(lm, 96);
        buf.writeBoolean(msg.hasZainLocation);
        buf.writeDouble(msg.zainX);
        buf.writeDouble(msg.zainY);
        buf.writeDouble(msg.zainZ);
        buf.writeUtf(msg.zainDimension, 64);
        buf.writeVarInt(msg.zainEntityId);
        buf.writeBoolean(msg.hasOwnerDeathPos);
        buf.writeVarInt(msg.ownerDeathX);
        buf.writeVarInt(msg.ownerDeathY);
        buf.writeVarInt(msg.ownerDeathZ);
        buf.writeUtf(msg.ownerDeathDimension, 64);
        buf.writeUtf(msg.playstylePreset, 24);
        buf.writeUtf(msg.activeJobsSummary, 128);
        buf.writeBoolean(msg.independentMode);
        buf.writeUtf(msg.chatVerbosity, 24);
        buf.writeUtf(msg.progressionMode, 24);
        buf.writeUtf(msg.gearShareMode, 32);
    }

    public static S2CZainSyncPacket decode(FriendlyByteBuf buf) {
        ZainState state = buf.readEnum(ZainState.class);
        ZainMood mood = buf.readEnum(ZainMood.class);
        boolean auto = buf.readBoolean();
        String task = buf.readUtf(128);
        float hp = buf.readFloat();
        float maxHp = buf.readFloat();
        int food = buf.readVarInt();
        int friendship = buf.readVarInt();
        SkillSet skills = new SkillSet();
        skills.decode(buf);
        int memCount = Math.max(0, Math.min(64, buf.readVarInt()));
        List<MemoryEntry> memories = new ArrayList<>(memCount);
        for (int i = 0; i < memCount; i++) memories.add(MemoryEntry.decode(buf));
        String inv = buf.readUtf(256);
        BuildPlan plan = buf.readBoolean() ? BuildPlan.decodePreview(buf) : null;
        int goalCount = Math.max(0, Math.min(64, buf.readVarInt()));
        List<String> goals = new ArrayList<>(goalCount);
        for (int i = 0; i < goalCount; i++) goals.add(buf.readUtf(128));
        String lang = buf.readUtf(32);
        int lmCount = Math.max(0, Math.min(128, buf.readVarInt()));
        List<String> landmarks = new ArrayList<>(lmCount);
        for (int i = 0; i < lmCount; i++) landmarks.add(buf.readUtf(96));
        boolean hasLoc = buf.readBoolean();
        double zx = buf.readDouble();
        double zy = buf.readDouble();
        double zz = buf.readDouble();
        String zDim = buf.readUtf(64);
        int zId = buf.readVarInt();
        boolean hasDeath = buf.readBoolean();
        int dx = buf.readVarInt();
        int dy = buf.readVarInt();
        int dz = buf.readVarInt();
        String dDim = buf.readUtf(64);
        String preset = buf.readUtf(24);
        String activeJobs = buf.readUtf(128);
        boolean indMode = buf.readBoolean();
        String chatVerb = buf.readUtf(24);
        String progMode = buf.readUtf(24);
        String gearMode = buf.readUtf(32);
        return new S2CZainSyncPacket(
            state, mood, auto, task, hp, maxHp, food, friendship, skills, memories, inv, plan, goals, lang, landmarks,
            hasLoc, zx, zy, zz, zDim, zId, hasDeath, dx, dy, dz, dDim, preset, activeJobs,
            indMode, chatVerb, progMode, gearMode
        );
    }

    public static void handle(S2CZainSyncPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
            com.zainai.client.ClientPacketHandler.handleSync(msg)
        ));
        ctx.setPacketHandled(true);
    }
}
