package com.zainai.data;

import com.zainai.building.BuildPlan;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * World-persistent storage for Zain AI (saved inside world/data/zainai_memory.dat).
 * Survives world restarts, server restarts, dimension changes, and companion recalls.
 * Never resets friendship, skills, memories, landmarks, or learned building corrections.
 */
public final class ZainSavedData extends SavedData {
    public static final String DATA_NAME = "zainai_memory";
    private static final int MAX_MEMORIES = 64;
    private static final int MAX_GOALS = 8;

    private UUID companionUuid;
    private UUID ownerUuid;
    private ZainState state = ZainState.FOLLOW;
    private ZainMood mood = ZainMood.CHEERFUL;
    private boolean autonomous = true;
    private int friendship = 80;
    private String languagePreference = "roman_urdu";
    private String currentTask = "Ready for adventure";
    private long lastGiftDay = -1L;
    private long lastSpontaneousChatMs = 0L;
    private final SkillSet skills = new SkillSet();
    private final List<MemoryEntry> memories = new ArrayList<>();
    private final Map<String, BlockPos> landmarks = new LinkedHashMap<>();
    private final Map<String, String> buildMaterialCorrections = new LinkedHashMap<>();
    private final List<String> personalGoals = new ArrayList<>();
    private final Map<Long, String> recentBuiltBlocks = new LinkedHashMap<>();
    private BuildPlan activeBuildPlan;
    private CompoundTag savedBackpack;

    public static ZainSavedData get(ServerLevel level) {
        ServerLevel overworld = level.getServer().overworld();
        return overworld.getDataStorage().computeIfAbsent(ZainSavedData::load, ZainSavedData::new, DATA_NAME);
    }

    public UUID getCompanionUuid() { return companionUuid; }
    public void setCompanionUuid(UUID id) { this.companionUuid = id; setDirty(); }

    public UUID getOwnerUuid() { return ownerUuid; }
    public void setOwnerUuid(UUID id) { this.ownerUuid = id; setDirty(); }

    public ZainState getState() { return state; }
    public void setState(ZainState state) { this.state = state == null ? ZainState.FOLLOW : state; setDirty(); }

    public ZainMood getMood() { return mood; }
    public void setMood(ZainMood mood) { this.mood = mood == null ? ZainMood.CHEERFUL : mood; setDirty(); }

    public boolean isAutonomous() { return autonomous; }
    public void setAutonomous(boolean autonomous) { this.autonomous = autonomous; setDirty(); }

    public int getFriendship() { return friendship; }
    public void addFriendship(int delta) {
        int clamped = Math.max(0, Math.min(ZainPersonality.MAX_FRIENDSHIP, friendship + delta));
        if (clamped != friendship) {
            friendship = clamped;
            setDirty();
        }
    }

    public String getLanguagePreference() { return languagePreference; }
    public void setLanguagePreference(String pref) {
        this.languagePreference = pref == null || pref.isBlank() ? "roman_urdu" : pref.trim().toLowerCase();
        setDirty();
    }

    public String getCurrentTask() { return currentTask; }
    public void setCurrentTask(String task) {
        this.currentTask = task == null ? "" : task;
        setDirty();
    }

    public long getLastGiftDay() { return lastGiftDay; }
    public void setLastGiftDay(long day) { this.lastGiftDay = day; setDirty(); }

    public long getLastSpontaneousChatMs() { return lastSpontaneousChatMs; }
    public void setLastSpontaneousChatMs(long ms) { this.lastSpontaneousChatMs = ms; setDirty(); }

    public SkillSet getSkills() { return skills; }

    public List<MemoryEntry> getMemories() { return Collections.unmodifiableList(memories); }
    public void addMemory(MemoryEntry.Category category, String text) {
        if (text == null || text.isBlank()) return;
        String trimmed = text.trim();
        // Avoid spamming exact duplicate back-to-back memories
        if (!memories.isEmpty() && memories.get(memories.size() - 1).getText().equalsIgnoreCase(trimmed)) {
            return;
        }
        memories.add(new MemoryEntry(category, trimmed, System.currentTimeMillis()));
        while (memories.size() > MAX_MEMORIES) {
            memories.remove(0);
        }
        setDirty();
    }

    public Map<String, BlockPos> getLandmarks() { return Collections.unmodifiableMap(landmarks); }
    public void setLandmark(String name, BlockPos pos) {
        if (name == null || name.isBlank() || pos == null) return;
        landmarks.put(name.trim().toLowerCase(), pos.immutable());
        setDirty();
    }

    public BuildPlan getActiveBuildPlan() { return activeBuildPlan; }
    public void setActiveBuildPlan(BuildPlan plan) {
        this.activeBuildPlan = plan;
        setDirty();
    }

    public Map<String, String> getBuildMaterialCorrections() {
        return Collections.unmodifiableMap(buildMaterialCorrections);
    }

    public void recordBuiltBlock(BlockPos pos, String blockId) {
        recentBuiltBlocks.put(pos.asLong(), blockId);
        while (recentBuiltBlocks.size() > 200) {
            Long oldest = recentBuiltBlocks.keySet().iterator().next();
            recentBuiltBlocks.remove(oldest);
        }
        setDirty();
    }

    public String getOriginalBuiltBlock(BlockPos pos) {
        return recentBuiltBlocks.get(pos.asLong());
    }

    public void learnMaterialCorrection(String originalBlockId, String playerBlockId) {
        if (originalBlockId == null || playerBlockId == null || originalBlockId.equals(playerBlockId)) return;
        buildMaterialCorrections.put(originalBlockId, playerBlockId);
        addMemory(MemoryEntry.Category.BUILD,
            "Learned player prefers " + playerBlockId.replace("minecraft:", "")
                + " instead of " + originalBlockId.replace("minecraft:", ""));
        setDirty();
    }

    public List<String> getPersonalGoals() { return Collections.unmodifiableList(personalGoals); }
    public void addPersonalGoal(String goal) {
        if (goal == null || goal.isBlank() || personalGoals.contains(goal)) return;
        personalGoals.add(goal.trim());
        while (personalGoals.size() > MAX_GOALS) personalGoals.remove(0);
        setDirty();
    }

    public void completePersonalGoal(String goal) {
        if (personalGoals.remove(goal)) {
            setDirty();
        }
    }

    public CompoundTag getSavedBackpack() {
        return savedBackpack == null ? null : savedBackpack.copy();
    }

    public void setSavedBackpack(CompoundTag backpackTag) {
        this.savedBackpack = backpackTag == null ? null : backpackTag.copy();
        setDirty();
    }

    public void clearSavedBackpack() {
        this.savedBackpack = null;
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        if (companionUuid != null) tag.putUUID("CompanionUuid", companionUuid);
        if (ownerUuid != null) tag.putUUID("OwnerUuid", ownerUuid);
        tag.putString("State", state.name());
        tag.putString("Mood", mood.name());
        tag.putBoolean("Autonomous", autonomous);
        tag.putInt("Friendship", friendship);
        tag.putString("Language", languagePreference);
        tag.putString("Task", currentTask);
        tag.putLong("LastGiftDay", lastGiftDay);
        tag.putLong("LastSpontaneousChat", lastSpontaneousChatMs);
        tag.put("Skills", skills.toTag());

        ListTag memList = new ListTag();
        for (MemoryEntry entry : memories) {
            memList.add(entry.toTag());
        }
        tag.put("Memories", memList);

        CompoundTag landmarkTag = new CompoundTag();
        for (Map.Entry<String, BlockPos> e : landmarks.entrySet()) {
            landmarkTag.putLong(e.getKey(), e.getValue().asLong());
        }
        tag.put("Landmarks", landmarkTag);

        CompoundTag corrTag = new CompoundTag();
        for (Map.Entry<String, String> e : buildMaterialCorrections.entrySet()) {
            corrTag.putString(e.getKey(), e.getValue());
        }
        tag.put("BuildCorrections", corrTag);

        ListTag goalList = new ListTag();
        for (String g : personalGoals) {
            CompoundTag gt = new CompoundTag();
            gt.putString("Text", g);
            goalList.add(gt);
        }
        tag.put("PersonalGoals", goalList);

        CompoundTag builtTag = new CompoundTag();
        for (Map.Entry<Long, String> e : recentBuiltBlocks.entrySet()) {
            builtTag.putString(Long.toString(e.getKey()), e.getValue());
        }
        tag.put("RecentBuiltBlocks", builtTag);

        if (activeBuildPlan != null) {
            tag.put("ActiveBuildPlan", activeBuildPlan.toTag());
        }
        if (savedBackpack != null) {
            tag.put("SavedBackpack", savedBackpack.copy());
        }
        return tag;
    }

    public static ZainSavedData load(CompoundTag tag) {
        ZainSavedData data = new ZainSavedData();
        if (tag.hasUUID("CompanionUuid")) data.companionUuid = tag.getUUID("CompanionUuid");
        if (tag.hasUUID("OwnerUuid")) data.ownerUuid = tag.getUUID("OwnerUuid");
        try { data.state = ZainState.valueOf(tag.getString("State")); } catch (IllegalArgumentException ignored) {}
        try { data.mood = ZainMood.valueOf(tag.getString("Mood")); } catch (IllegalArgumentException ignored) {}
        if (tag.contains("Autonomous")) data.autonomous = tag.getBoolean("Autonomous");
        if (tag.contains("Friendship")) data.friendship = Math.max(0, Math.min(ZainPersonality.MAX_FRIENDSHIP, tag.getInt("Friendship")));
        if (tag.contains("Language")) data.languagePreference = tag.getString("Language");
        if (tag.contains("Task")) data.currentTask = tag.getString("Task");
        data.lastGiftDay = tag.getLong("LastGiftDay");
        data.lastSpontaneousChatMs = tag.getLong("LastSpontaneousChat");
        data.skills.fromTag(tag.getCompound("Skills"));

        ListTag memList = tag.getList("Memories", Tag.TAG_COMPOUND);
        for (int i = 0; i < memList.size(); i++) {
            data.memories.add(MemoryEntry.fromTag(memList.getCompound(i)));
        }

        CompoundTag landmarkTag = tag.getCompound("Landmarks");
        for (String key : landmarkTag.getAllKeys()) {
            data.landmarks.put(key, BlockPos.of(landmarkTag.getLong(key)));
        }

        CompoundTag corrTag = tag.getCompound("BuildCorrections");
        for (String key : corrTag.getAllKeys()) {
            data.buildMaterialCorrections.put(key, corrTag.getString(key));
        }

        ListTag goalList = tag.getList("PersonalGoals", Tag.TAG_COMPOUND);
        for (int i = 0; i < goalList.size(); i++) {
            data.personalGoals.add(goalList.getCompound(i).getString("Text"));
        }

        CompoundTag builtTag = tag.getCompound("RecentBuiltBlocks");
        for (String key : builtTag.getAllKeys()) {
            try {
                data.recentBuiltBlocks.put(Long.parseLong(key), builtTag.getString(key));
            } catch (NumberFormatException ignored) {}
        }

        if (tag.contains("ActiveBuildPlan")) {
            data.activeBuildPlan = BuildPlan.fromTag(tag.getCompound("ActiveBuildPlan"));
        }
        if (tag.contains("SavedBackpack")) {
            data.savedBackpack = tag.getCompound("SavedBackpack").copy();
        }
        return data;
    }
}
