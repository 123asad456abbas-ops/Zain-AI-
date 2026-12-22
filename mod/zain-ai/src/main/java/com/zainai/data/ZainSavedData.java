package com.zainai.data;

import com.zainai.building.BuildPlan;
import com.zainai.entity.ZainBehaviourMode;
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
    private boolean hasJoinedWorldOnce = false;
    private boolean pendingRespawn = false;
    private long respawnReadyGameTime = 0L;
    private final List<BlockPos> exploredSpots = new ArrayList<>();
    private final List<BlockPos> dangerSpots = new ArrayList<>();

    private static final int MAX_RESOURCE_SPOTS = 48;
    private static final int MAX_UNPRODUCTIVE_SPOTS = 48;

    public record ResourceSpot(String type, BlockPos pos, long gameTime) {}
    public record UnproductiveSpot(String type, BlockPos pos, long expiryGameTime) {}

    private final List<ResourceSpot> resourceSpots = new ArrayList<>();
    private final List<UnproductiveSpot> unproductiveSpots = new ArrayList<>();
    private String activeGoalKey = "";
    private String activeGoalTarget = "";
    private final Map<String, Integer> goalFailures = new LinkedHashMap<>();
    private final Map<String, Integer> craftedHistory = new LinkedHashMap<>();
    private long lastHelpAskMs = 0L;
    private long lastOwnerTaskCompletedMs = 0L;

    // Independent Economy: production/consumption ledger & remembered chest categories
    private static final int MAX_STORAGE_RECORDS = 32;
    private static final int MAX_CHESTS_PER_CATEGORY = 8;
    private static final int MAX_SHARED_PROJECTS = 10;
    private final Map<String, BlockPos> dimensionHomes = new LinkedHashMap<>();
    private final Map<String, Integer> economyProduced = new LinkedHashMap<>();
    private final Map<String, Integer> economyConsumed = new LinkedHashMap<>();
    private final Map<String, BlockPos> storageLocations = new LinkedHashMap<>();
    private final Map<String, List<BlockPos>> storageLocationsMulti = new LinkedHashMap<>();
    private final Map<Long, String> storageSummaries = new LinkedHashMap<>();

    // Dynamic Daily Routine: last completion tick per activity & current phase label
    private final Map<String, Long> routineLastDoneTick = new LinkedHashMap<>();
    private String currentRoutinePhase = "EVALUATING";

    // Smart Teamwork: remembered shared projects & non-spammy cooperation comms timer
    private final List<String> sharedProjects = new ArrayList<>();
    private long lastTeamworkChatMs = 0L;

    // 1000-Day Campaign, Behaviour Modes, Death Recovery & Permission Gating
    private static final int MAX_COMPLETED_MISSIONS = 64;
    private ZainBehaviourMode behaviourMode = ZainBehaviourMode.AUTONOMOUS;
    private final List<String> completedMissions = new ArrayList<>();
    private final Map<String, Integer> bossesDefeated = new LinkedHashMap<>();
    private int structuresBuiltCount = 0;
    private int deathCount = 0;
    private BlockPos lastDeathPos = null;
    private String lastDeathDimension = "minecraft:overworld";
    private boolean recoveryPending = false;
    private String pendingPermissionKey = "";
    private String pendingPermissionDesc = "";
    private boolean day1000ReportSent = false;
    private long lastProactiveNoteMs = 0L;

    // Life, Personality & Personal Development (additive & backward-compatible)
    private static final int MAX_VISITED_BIOMES = 48;
    private static final int MAX_FAVOURITE_LOCATIONS = 20;
    private static final int MAX_PROMISES = 12;
    private static final int MAX_MISTAKES = 12;
    private static final int MAX_RECENT_DIALOGUES = 16;
    private int energy = 90; // 0-100 simulated rest/stamina affecting routine & mood
    private String personalityStyle = "loyal, witty, curious, brave-but-cautious, practical teammate";
    private String playerPreferenceNote = "";
    private String lastDailyPhaseSpoken = "";
    private String lastMilestoneTier = "New Companion";
    private final List<String> visitedBiomes = new ArrayList<>();
    private final Map<String, BlockPos> favouriteLocations = new LinkedHashMap<>();
    private final List<String> promises = new ArrayList<>();
    private final List<String> recentMistakes = new ArrayList<>();
    private final List<String> recentDialogueIds = new ArrayList<>();
    private long lastVillagerGreetMs = 0L;
    private long lastCampfireRestMs = 0L;
    private long lastCloseFightMs = 0L;
    private long lastIdleThoughtMs = 0L;
    private int nightsSurvivedTogether = 0;
    private int sharedWinsCount = 0;

    // Owner death waypoint (for XP-bar locator recovery) & playstyle preset
    private BlockPos ownerDeathPos = null;
    private String ownerDeathDimension = "minecraft:overworld";
    private boolean ownerDeathPending = false;
    private String playstylePreset = "balanced";

    // Pro Miner Expedition Memory (additive & backward-compatible; zero X-ray)
    private static final int MAX_EXPLORED_CAVES = 32;
    private static final int MAX_LAVA_HAZARDS = 48;
    private static final int MAX_COMPLETED_BRANCHES = 64;
    private final List<BlockPos> exploredCaves = new ArrayList<>();
    private final List<BlockPos> lavaHazardSpots = new ArrayList<>();
    private final List<String> completedBranches = new ArrayList<>();
    private String miningStrategy = "IDLE";
    private BlockPos miningHubPos = null;
    private String miningAxis = "NORTH";
    private int miningBranchIndex = 0;
    private int miningBranchDepth = 0;
    private String miningExpeditionTarget = "";
    private int miningExpeditionCollected = 0;
    private int miningCaveFailCount = 0;
    private String lastMiningReport = "";

    // Independent Mode Self-Planning State (additive & backward-compatible)
    private static final int MAX_INDEPENDENT_STEPS = 8;
    private boolean independentMode = false;
    private final List<String> independentPlanSteps = new ArrayList<>();
    private String independentCurrentStep = "";
    private String independentLastCompleted = "";
    private int independentCompletedCount = 0;
    private String independentAiNote = "";
    private long lastIndependentAiPlanMs = 0L;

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

    // ---- Per-Dimension Home Landmarks ----

    public void setHome(String dimensionId, BlockPos pos) {
        if (pos == null) return;
        String dim = (dimensionId == null || dimensionId.isBlank())
            ? "minecraft:overworld"
            : dimensionId.trim().toLowerCase();
        BlockPos imm = pos.immutable();
        dimensionHomes.put(dim, imm);
        if ("minecraft:overworld".equals(dim)) {
            landmarks.put("home", imm);
        } else if ("minecraft:the_nether".equals(dim)) {
            landmarks.put("home_nether", imm);
        } else if ("minecraft:the_end".equals(dim)) {
            landmarks.put("home_end", imm);
        } else {
            landmarks.put("home_" + dim.replace(':', '_').replace('/', '_'), imm);
        }
        setDirty();
    }

    public BlockPos getHome(String dimensionId) {
        String dim = (dimensionId == null || dimensionId.isBlank())
            ? "minecraft:overworld"
            : dimensionId.trim().toLowerCase();
        BlockPos pos = dimensionHomes.get(dim);
        if (pos != null) return pos;
        if ("minecraft:overworld".equals(dim)) {
            return landmarks.get("home");
        }
        return null;
    }

    public boolean hasHome(String dimensionId) {
        return getHome(dimensionId) != null;
    }

    public Map<String, BlockPos> getDimensionHomes() {
        Map<String, BlockPos> copy = new LinkedHashMap<>(dimensionHomes);
        if (!copy.containsKey("minecraft:overworld") && landmarks.containsKey("home")) {
            copy.put("minecraft:overworld", landmarks.get("home"));
        }
        return Collections.unmodifiableMap(copy);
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

    public boolean hasJoinedWorldOnce() { return hasJoinedWorldOnce; }
    public void setHasJoinedWorldOnce(boolean joined) {
        this.hasJoinedWorldOnce = joined;
        setDirty();
    }

    public boolean isPendingRespawn() { return pendingRespawn; }
    public long getRespawnReadyGameTime() { return respawnReadyGameTime; }
    public void scheduleRespawn(long readyGameTime) {
        this.pendingRespawn = true;
        this.respawnReadyGameTime = readyGameTime;
        this.companionUuid = null;
        setDirty();
    }

    public void clearPendingRespawn() {
        this.pendingRespawn = false;
        this.respawnReadyGameTime = 0L;
        setDirty();
    }

    public List<BlockPos> getExploredSpots() { return Collections.unmodifiableList(exploredSpots); }
    public void recordExploredSpot(BlockPos pos) {
        if (pos == null) return;
        for (BlockPos existing : exploredSpots) {
            if (existing.distSqr(pos) < 24.0 * 24.0) return;
        }
        exploredSpots.add(pos.immutable());
        while (exploredSpots.size() > 24) exploredSpots.remove(0);
        setDirty();
    }

    public List<BlockPos> getDangerSpots() { return Collections.unmodifiableList(dangerSpots); }
    public void recordDangerSpot(BlockPos pos) {
        if (pos == null) return;
        for (BlockPos existing : dangerSpots) {
            if (existing.distSqr(pos) < 12.0 * 12.0) return;
        }
        dangerSpots.add(pos.immutable());
        while (dangerSpots.size() > 24) dangerSpots.remove(0);
        setDirty();
    }

    public boolean isNearDangerSpot(BlockPos pos, double radius) {
        double rSq = radius * radius;
        for (BlockPos d : dangerSpots) {
            if (d.distSqr(pos) <= rSq) return true;
        }
        return false;
    }

    // ---- Autonomous World Knowledge & Goal Tracking ----

    public List<ResourceSpot> getResourceSpots() {
        return Collections.unmodifiableList(resourceSpots);
    }

    public void recordResourceSpot(String type, BlockPos pos, long gameTime) {
        if (type == null || type.isBlank() || pos == null) return;
        String key = type.trim().toLowerCase();
        for (int i = 0; i < resourceSpots.size(); i++) {
            ResourceSpot existing = resourceSpots.get(i);
            if (existing.type().equals(key) && existing.pos().distSqr(pos) < 14.0 * 14.0) {
                resourceSpots.set(i, new ResourceSpot(key, existing.pos(), gameTime));
                setDirty();
                return;
            }
        }
        resourceSpots.add(new ResourceSpot(key, pos.immutable(), gameTime));
        while (resourceSpots.size() > MAX_RESOURCE_SPOTS) resourceSpots.remove(0);
        setDirty();
    }

    public BlockPos findNearestResourceSpot(String type, BlockPos from, double maxDist) {
        if (type == null || from == null) return null;
        String key = type.trim().toLowerCase();
        double maxSq = maxDist * maxDist;
        BlockPos best = null;
        double bestSq = maxSq;
        for (ResourceSpot spot : resourceSpots) {
            if (!spot.type().equals(key) && !spot.type().contains(key) && !key.contains(spot.type())) continue;
            double d = spot.pos().distSqr(from);
            if (d <= bestSq) {
                bestSq = d;
                best = spot.pos();
            }
        }
        return best;
    }

    public void removeResourceSpotNear(String type, BlockPos pos, double radius) {
        if (type == null || pos == null) return;
        String key = type.trim().toLowerCase();
        double rSq = radius * radius;
        boolean removed = resourceSpots.removeIf(s -> s.type().equals(key) && s.pos().distSqr(pos) <= rSq);
        if (removed) setDirty();
    }

    public void recordUnproductiveSpot(String type, BlockPos pos, long gameTime, long durationTicks) {
        if (type == null || type.isBlank() || pos == null) return;
        String key = type.trim().toLowerCase();
        long expiry = gameTime + Math.max(1200L, durationTicks);
        unproductiveSpots.removeIf(u -> u.expiryGameTime() <= gameTime
            || (u.type().equals(key) && u.pos().distSqr(pos) < 14.0 * 14.0));
        unproductiveSpots.add(new UnproductiveSpot(key, pos.immutable(), expiry));
        while (unproductiveSpots.size() > MAX_UNPRODUCTIVE_SPOTS) unproductiveSpots.remove(0);
        setDirty();
    }

    public boolean isUnproductiveSpot(String type, BlockPos pos, long gameTime, double radius) {
        if (type == null || pos == null) return false;
        String key = type.trim().toLowerCase();
        double rSq = radius * radius;
        for (UnproductiveSpot u : unproductiveSpots) {
            if (u.expiryGameTime() <= gameTime) continue;
            if (u.type().equals(key) && u.pos().distSqr(pos) <= rSq) return true;
        }
        return false;
    }

    public int getUnproductiveCount(long gameTime) {
        int c = 0;
        for (UnproductiveSpot u : unproductiveSpots) {
            if (u.expiryGameTime() > gameTime) c++;
        }
        return c;
    }

    public String getActiveGoalKey() { return activeGoalKey; }
    public String getActiveGoalTarget() { return activeGoalTarget; }
    public void setActiveGoal(String key, String target) {
        String k = key == null ? "" : key;
        String t = target == null ? "" : target;
        if (!k.equals(activeGoalKey) || !t.equals(activeGoalTarget)) {
            activeGoalKey = k;
            activeGoalTarget = t;
            setDirty();
        }
    }

    public int getGoalFailureCount(String goalKey) {
        return goalKey == null ? 0 : goalFailures.getOrDefault(goalKey, 0);
    }

    public int recordGoalFailure(String goalKey) {
        if (goalKey == null || goalKey.isBlank()) return 0;
        int next = goalFailures.getOrDefault(goalKey, 0) + 1;
        goalFailures.put(goalKey, next);
        while (goalFailures.size() > 32) {
            String oldest = goalFailures.keySet().iterator().next();
            goalFailures.remove(oldest);
        }
        setDirty();
        return next;
    }

    public void clearGoalFailure(String goalKey) {
        if (goalKey != null && goalFailures.remove(goalKey) != null) {
            setDirty();
        }
    }

    public void recordCraftedItem(String itemKey, int count) {
        if (itemKey == null || itemKey.isBlank() || count <= 0) return;
        String key = itemKey.trim().toLowerCase();
        craftedHistory.merge(key, count, Integer::sum);
        while (craftedHistory.size() > 48) {
            String oldest = craftedHistory.keySet().iterator().next();
            craftedHistory.remove(oldest);
        }
        setDirty();
    }

    public int getCraftedCount(String itemKey) {
        return itemKey == null ? 0 : craftedHistory.getOrDefault(itemKey.toLowerCase(), 0);
    }

    public Map<String, Integer> getCraftedHistory() {
        return Collections.unmodifiableMap(craftedHistory);
    }

    public long getLastHelpAskMs() { return lastHelpAskMs; }
    public void setLastHelpAskMs(long ms) {
        this.lastHelpAskMs = ms;
        setDirty();
    }

    public long getLastOwnerTaskCompletedMs() { return lastOwnerTaskCompletedMs; }
    public void setLastOwnerTaskCompletedMs(long ms) {
        this.lastOwnerTaskCompletedMs = ms;
        setDirty();
    }

    public String toBrainKnowledgeSummary() {
        StringBuilder sb = new StringBuilder();
        if (!activeGoalKey.isEmpty()) {
            sb.append("Active goal: ").append(activeGoalKey);
            if (!activeGoalTarget.isEmpty()) sb.append(" (").append(activeGoalTarget).append(")");
            sb.append(" | ");
        }
        sb.append("Known spots: ").append(exploredSpots.size()).append(" explored, ")
            .append(resourceSpots.size()).append(" resource, ")
            .append(dangerSpots.size()).append(" danger");
        if (!craftedHistory.isEmpty()) {
            int totalCrafted = 0;
            for (int v : craftedHistory.values()) totalCrafted += v;
            sb.append(" | Crafted total: ").append(totalCrafted);
        }
        Map<String, BlockPos> homes = getDimensionHomes();
        if (!homes.isEmpty()) {
            sb.append(" | Homes: ").append(homes.size());
            if (homes.containsKey("minecraft:overworld")) {
                sb.append(" (OW ").append(homes.get("minecraft:overworld").toShortString()).append(")");
            }
        }
        if (!personalGoals.isEmpty()) {
            sb.append(" | Notes: ").append(personalGoals.get(personalGoals.size() - 1));
        }
        if (!currentRoutinePhase.isEmpty() && !"EVALUATING".equals(currentRoutinePhase)) {
            sb.append(" | Routine: ").append(currentRoutinePhase);
        }
        int totalChests = getTotalIndexedChests();
        if (totalChests > 0) {
            sb.append(" | Storage: ").append(totalChests).append(" chest(s) in ")
                .append(Math.max(storageLocations.size(), storageLocationsMulti.size())).append(" categories");
        }
        if (!sharedProjects.isEmpty()) {
            sb.append(" | Shared project: ").append(sharedProjects.get(sharedProjects.size() - 1));
        }
        sb.append(" | Mode: ").append(behaviourMode.getLabel());
        if (!completedMissions.isEmpty()) {
            sb.append(" | Missions: ").append(completedMissions.size());
        }
        if (!bossesDefeated.isEmpty()) {
            sb.append(" | Bosses: ").append(bossesDefeated.toString());
        }
        if (recoveryPending && lastDeathPos != null) {
            sb.append(" | RECOVERY PENDING at ").append(lastDeathPos.toShortString());
        }
        if (!pendingPermissionKey.isEmpty()) {
            sb.append(" | Awaiting permission: ").append(pendingPermissionDesc);
        }
        sb.append(" | Energy: ").append(energy).append("/100");
        if (!visitedBiomes.isEmpty()) {
            sb.append(" | Biomes seen: ").append(visitedBiomes.size());
        }
        if (!promises.isEmpty()) {
            sb.append(" | Promise: ").append(promises.get(promises.size() - 1));
        }
        if (!recentMistakes.isEmpty()) {
            sb.append(" | Lesson: ").append(recentMistakes.get(recentMistakes.size() - 1));
        }
        return sb.toString();
    }

    // ---- Independent Economy Persistence ----

    public void recordEconomyProduced(String category, int amount) {
        if (category == null || category.isBlank() || amount <= 0) return;
        String key = category.trim().toLowerCase();
        economyProduced.merge(key, amount, Integer::sum);
        setDirty();
    }

    public void recordEconomyConsumed(String category, int amount) {
        if (category == null || category.isBlank() || amount <= 0) return;
        String key = category.trim().toLowerCase();
        economyConsumed.merge(key, amount, Integer::sum);
        setDirty();
    }

    public Map<String, Integer> getEconomyProduced() { return Collections.unmodifiableMap(economyProduced); }
    public Map<String, Integer> getEconomyConsumed() { return Collections.unmodifiableMap(economyConsumed); }

    public int getTotalProduced() {
        int sum = 0;
        for (int v : economyProduced.values()) sum += v;
        return sum;
    }

    public int getTotalConsumed() {
        int sum = 0;
        for (int v : economyConsumed.values()) sum += v;
        return sum;
    }

    public void recordStorageLocation(String category, BlockPos pos) {
        if (category == null || category.isBlank() || pos == null) return;
        String key = category.trim().toLowerCase();
        BlockPos imm = pos.immutable();
        storageLocations.put(key, imm);
        while (storageLocations.size() > MAX_STORAGE_RECORDS) {
            String oldest = storageLocations.keySet().iterator().next();
            storageLocations.remove(oldest);
        }
        List<BlockPos> list = storageLocationsMulti.computeIfAbsent(key, k -> new ArrayList<>());
        list.remove(imm);
        list.add(0, imm); // most recently seen/used first
        while (list.size() > MAX_CHESTS_PER_CATEGORY) {
            list.remove(list.size() - 1);
        }
        while (storageLocationsMulti.size() > MAX_STORAGE_RECORDS) {
            String oldest = storageLocationsMulti.keySet().iterator().next();
            storageLocationsMulti.remove(oldest);
        }
        setDirty();
    }

    public BlockPos getStorageLocation(String category) {
        if (category == null || category.isBlank()) return null;
        String key = category.trim().toLowerCase();
        List<BlockPos> list = storageLocationsMulti.get(key);
        if (list != null && !list.isEmpty()) return list.get(0);
        return storageLocations.get(key);
    }

    public List<BlockPos> getStorageLocationList(String category) {
        if (category == null || category.isBlank()) return Collections.emptyList();
        String key = category.trim().toLowerCase();
        List<BlockPos> list = storageLocationsMulti.get(key);
        if (list != null && !list.isEmpty()) {
            return Collections.unmodifiableList(new ArrayList<>(list));
        }
        BlockPos single = storageLocations.get(key);
        return single != null ? Collections.singletonList(single) : Collections.emptyList();
    }

    public Map<String, List<BlockPos>> getAllStorageLocationsMulti() {
        Map<String, List<BlockPos>> out = new LinkedHashMap<>();
        for (Map.Entry<String, List<BlockPos>> e : storageLocationsMulti.entrySet()) {
            if (!e.getValue().isEmpty()) {
                out.put(e.getKey(), Collections.unmodifiableList(new ArrayList<>(e.getValue())));
            }
        }
        for (Map.Entry<String, BlockPos> e : storageLocations.entrySet()) {
            if (!out.containsKey(e.getKey())) {
                out.put(e.getKey(), Collections.singletonList(e.getValue()));
            }
        }
        return Collections.unmodifiableMap(out);
    }

    public Map<String, BlockPos> getStorageLocations() {
        return Collections.unmodifiableMap(storageLocations);
    }

    public int getTotalIndexedChests() {
        java.util.Set<BlockPos> unique = new java.util.LinkedHashSet<>();
        for (List<BlockPos> list : storageLocationsMulti.values()) {
            unique.addAll(list);
        }
        unique.addAll(storageLocations.values());
        return unique.size();
    }

    public void recordStorageSummary(BlockPos pos, String summary) {
        if (pos == null || summary == null) return;
        storageSummaries.put(pos.asLong(), summary);
        while (storageSummaries.size() > MAX_STORAGE_RECORDS) {
            Long oldest = storageSummaries.keySet().iterator().next();
            storageSummaries.remove(oldest);
        }
        setDirty();
    }

    public String getStorageSummary(BlockPos pos) {
        return pos == null ? "" : storageSummaries.getOrDefault(pos.asLong(), "");
    }

    public void removeStorageAt(BlockPos pos) {
        if (pos == null) return;
        boolean changed = storageSummaries.remove(pos.asLong()) != null;
        java.util.Iterator<Map.Entry<String, List<BlockPos>>> it = storageLocationsMulti.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, List<BlockPos>> e = it.next();
            if (e.getValue().remove(pos)) {
                changed = true;
                if (e.getValue().isEmpty()) {
                    storageLocations.remove(e.getKey());
                    it.remove();
                } else {
                    storageLocations.put(e.getKey(), e.getValue().get(0));
                }
            }
        }
        changed |= storageLocations.entrySet().removeIf(e -> e.getValue().equals(pos));
        if (changed) setDirty();
    }

    // ---- Dynamic Daily Routine Persistence ----

    public void recordRoutineCompleted(String activityKey, long gameTime) {
        if (activityKey == null || activityKey.isBlank()) return;
        routineLastDoneTick.put(activityKey.trim().toUpperCase(), gameTime);
        setDirty();
    }

    public long getRoutineLastDoneTick(String activityKey) {
        if (activityKey == null || activityKey.isBlank()) return -1L;
        return routineLastDoneTick.getOrDefault(activityKey.trim().toUpperCase(), -1L);
    }

    public String getCurrentRoutinePhase() { return currentRoutinePhase; }
    public void setCurrentRoutinePhase(String phase) {
        String safe = phase == null || phase.isBlank() ? "EVALUATING" : phase.trim().toUpperCase();
        if (!safe.equals(currentRoutinePhase)) {
            currentRoutinePhase = safe;
            setDirty();
        }
    }

    // ---- Smart Teamwork Persistence ----

    public List<String> getSharedProjects() { return Collections.unmodifiableList(sharedProjects); }

    public void recordSharedProject(String project) {
        if (project == null || project.isBlank()) return;
        String clean = project.trim();
        sharedProjects.removeIf(p -> p.equalsIgnoreCase(clean));
        sharedProjects.add(clean);
        while (sharedProjects.size() > MAX_SHARED_PROJECTS) sharedProjects.remove(0);
        setDirty();
    }

    public void completeSharedProject(String matchSubstring) {
        if (matchSubstring == null || matchSubstring.isBlank()) return;
        String lower = matchSubstring.trim().toLowerCase();
        if (sharedProjects.removeIf(p -> p.toLowerCase().contains(lower))) {
            setDirty();
        }
    }

    public long getLastTeamworkChatMs() { return lastTeamworkChatMs; }
    public void setLastTeamworkChatMs(long ms) {
        this.lastTeamworkChatMs = ms;
        setDirty();
    }

    // ---- 1000-Day Campaign, Modes, Death Recovery & Permission Persistence ----

    public ZainBehaviourMode getBehaviourMode() { return behaviourMode; }
    public void setBehaviourMode(ZainBehaviourMode mode) {
        ZainBehaviourMode safe = mode == null ? ZainBehaviourMode.AUTONOMOUS : mode;
        this.behaviourMode = safe;
        this.autonomous = safe != ZainBehaviourMode.COMPANION;
        setDirty();
    }

    public List<String> getCompletedMissions() { return Collections.unmodifiableList(completedMissions); }
    public boolean completeMission(String missionId) {
        if (missionId == null || missionId.isBlank()) return false;
        String key = missionId.trim().toLowerCase();
        if (completedMissions.contains(key)) return false;
        completedMissions.add(key);
        while (completedMissions.size() > MAX_COMPLETED_MISSIONS) completedMissions.remove(0);
        setDirty();
        return true;
    }

    public Map<String, Integer> getBossesDefeated() { return Collections.unmodifiableMap(bossesDefeated); }
    public int getBossDefeatCount(String bossId) {
        return bossId == null ? 0 : bossesDefeated.getOrDefault(bossId.trim().toLowerCase(), 0);
    }
    public void recordBossDefeat(String bossId) {
        if (bossId == null || bossId.isBlank()) return;
        bossesDefeated.merge(bossId.trim().toLowerCase(), 1, Integer::sum);
        setDirty();
    }

    public int getStructuresBuiltCount() { return structuresBuiltCount; }
    public void incrementStructuresBuilt() {
        structuresBuiltCount++;
        setDirty();
    }

    public int getDeathCount() { return deathCount; }
    public BlockPos getLastDeathPos() { return lastDeathPos; }
    public String getLastDeathDimension() { return lastDeathDimension; }
    public boolean isRecoveryPending() { return recoveryPending; }

    public void recordDeath(BlockPos pos, String dimensionId, boolean pendingDropRecovery) {
        this.deathCount++;
        this.lastDeathPos = pos == null ? null : pos.immutable();
        this.lastDeathDimension = (dimensionId == null || dimensionId.isBlank()) ? "minecraft:overworld" : dimensionId;
        this.recoveryPending = pendingDropRecovery;
        setDirty();
    }

    public void clearRecoveryPending() {
        if (this.recoveryPending) {
            this.recoveryPending = false;
            setDirty();
        }
    }

    public String getPendingPermissionKey() { return pendingPermissionKey; }
    public String getPendingPermissionDesc() { return pendingPermissionDesc; }
    public void setPendingPermission(String key, String desc) {
        this.pendingPermissionKey = key == null ? "" : key.trim();
        this.pendingPermissionDesc = desc == null ? "" : desc.trim();
        setDirty();
    }
    public void clearPendingPermission() {
        if (!pendingPermissionKey.isEmpty() || !pendingPermissionDesc.isEmpty()) {
            this.pendingPermissionKey = "";
            this.pendingPermissionDesc = "";
            setDirty();
        }
    }

    public boolean isDay1000ReportSent() { return day1000ReportSent; }
    public void setDay1000ReportSent(boolean sent) {
        this.day1000ReportSent = sent;
        setDirty();
    }

    public long getLastProactiveNoteMs() { return lastProactiveNoteMs; }
    public void setLastProactiveNoteMs(long ms) {
        this.lastProactiveNoteMs = ms;
        setDirty();
    }

    // ---- Life, Personality, Needs & Personal Development Persistence ----

    public int getEnergy() { return energy; }
    public void setEnergy(int value) {
        int clamped = Math.max(0, Math.min(100, value));
        if (clamped != this.energy) {
            this.energy = clamped;
            setDirty();
        }
    }
    public void adjustEnergy(int delta) {
        setEnergy(this.energy + delta);
    }

    public String getPersonalityStyle() { return personalityStyle; }
    public void setPersonalityStyle(String style) {
        if (style != null && !style.isBlank()) {
            this.personalityStyle = style.trim();
            setDirty();
        }
    }

    public String getPlayerPreferenceNote() { return playerPreferenceNote; }
    public void setPlayerPreferenceNote(String note) {
        this.playerPreferenceNote = note == null ? "" : note.trim();
        setDirty();
    }

    public String getLastDailyPhaseSpoken() { return lastDailyPhaseSpoken; }
    public void setLastDailyPhaseSpoken(String key) {
        this.lastDailyPhaseSpoken = key == null ? "" : key.trim();
        setDirty();
    }

    public String getLastMilestoneTier() { return lastMilestoneTier; }
    public void setLastMilestoneTier(String tier) {
        if (tier != null && !tier.isBlank() && !tier.equals(this.lastMilestoneTier)) {
            this.lastMilestoneTier = tier;
            setDirty();
        }
    }

    public List<String> getVisitedBiomes() { return Collections.unmodifiableList(visitedBiomes); }
    public boolean recordVisitedBiome(String biomeId) {
        if (biomeId == null || biomeId.isBlank()) return false;
        String clean = biomeId.trim().toLowerCase();
        if (visitedBiomes.contains(clean)) return false;
        visitedBiomes.add(clean);
        while (visitedBiomes.size() > MAX_VISITED_BIOMES) visitedBiomes.remove(0);
        setDirty();
        return true;
    }

    public Map<String, BlockPos> getFavouriteLocations() { return Collections.unmodifiableMap(favouriteLocations); }
    public boolean recordFavouriteLocation(String name, BlockPos pos) {
        if (name == null || name.isBlank() || pos == null) return false;
        String key = name.trim().toLowerCase();
        if (favouriteLocations.containsKey(key)) return false;
        favouriteLocations.put(key, pos.immutable());
        while (favouriteLocations.size() > MAX_FAVOURITE_LOCATIONS) {
            String oldest = favouriteLocations.keySet().iterator().next();
            favouriteLocations.remove(oldest);
        }
        setDirty();
        return true;
    }

    public List<String> getPromises() { return Collections.unmodifiableList(promises); }
    public void addPromise(String promise) {
        if (promise == null || promise.isBlank()) return;
        String clean = promise.trim();
        for (String existing : promises) {
            if (existing.equalsIgnoreCase(clean)) return;
        }
        promises.add(clean);
        while (promises.size() > MAX_PROMISES) promises.remove(0);
        setDirty();
    }
    public void completePromise(String substring) {
        if (substring == null || substring.isBlank()) return;
        String lower = substring.trim().toLowerCase();
        if (promises.removeIf(p -> p.toLowerCase().contains(lower))) {
            setDirty();
        }
    }

    public List<String> getRecentMistakes() { return Collections.unmodifiableList(recentMistakes); }
    public void recordMistake(String lesson) {
        if (lesson == null || lesson.isBlank()) return;
        String clean = lesson.trim();
        if (!recentMistakes.isEmpty() && recentMistakes.get(recentMistakes.size() - 1).equalsIgnoreCase(clean)) {
            return;
        }
        recentMistakes.add(clean);
        while (recentMistakes.size() > MAX_MISTAKES) recentMistakes.remove(0);
        setDirty();
    }

    public boolean wasDialogueUsedRecently(String id) {
        return id != null && recentDialogueIds.contains(id);
    }
    public void recordDialogueUsed(String id) {
        if (id == null || id.isBlank()) return;
        recentDialogueIds.remove(id);
        recentDialogueIds.add(id);
        while (recentDialogueIds.size() > MAX_RECENT_DIALOGUES) recentDialogueIds.remove(0);
        setDirty();
    }

    public long getLastVillagerGreetMs() { return lastVillagerGreetMs; }
    public void setLastVillagerGreetMs(long ms) { this.lastVillagerGreetMs = ms; setDirty(); }

    public long getLastCampfireRestMs() { return lastCampfireRestMs; }
    public void setLastCampfireRestMs(long ms) { this.lastCampfireRestMs = ms; setDirty(); }

    public long getLastCloseFightMs() { return lastCloseFightMs; }
    public void setLastCloseFightMs(long ms) { this.lastCloseFightMs = ms; setDirty(); }

    public long getLastIdleThoughtMs() { return lastIdleThoughtMs; }
    public void setLastIdleThoughtMs(long ms) { this.lastIdleThoughtMs = ms; setDirty(); }

    public int getNightsSurvivedTogether() { return nightsSurvivedTogether; }
    public void incrementNightsSurvivedTogether() { this.nightsSurvivedTogether++; setDirty(); }

    public int getSharedWinsCount() { return sharedWinsCount; }
    public void incrementSharedWinsCount() { this.sharedWinsCount++; setDirty(); }

    // ---- Owner Death Waypoint & Playstyle Preset ----

    public BlockPos getOwnerDeathPos() { return ownerDeathPos; }
    public String getOwnerDeathDimension() { return ownerDeathDimension; }
    public boolean isOwnerDeathPending() { return ownerDeathPending && ownerDeathPos != null; }

    public void recordOwnerDeath(BlockPos pos, String dimensionId) {
        if (pos == null) return;
        this.ownerDeathPos = pos.immutable();
        this.ownerDeathDimension = (dimensionId == null || dimensionId.isBlank()) ? "minecraft:overworld" : dimensionId;
        this.ownerDeathPending = true;
        setDirty();
    }

    public void clearOwnerDeathWaypoint() {
        if (this.ownerDeathPending) {
            this.ownerDeathPending = false;
            setDirty();
        }
    }

    public String getPlaystylePreset() {
        return playstylePreset == null || playstylePreset.isBlank() ? "balanced" : playstylePreset;
    }

    public void setPlaystylePreset(String preset) {
        String norm = preset == null ? "balanced" : preset.trim().toLowerCase();
        if (!"builder".equals(norm) && !"fighter".equals(norm) && !"balanced".equals(norm)) {
            norm = "balanced";
        }
        this.playstylePreset = norm;
        setDirty();
    }

    // ---- Pro Miner Persistent Memory ----

    public List<BlockPos> getExploredCaves() { return Collections.unmodifiableList(exploredCaves); }
    public void recordExploredCave(BlockPos pos) {
        if (pos == null) return;
        for (BlockPos existing : exploredCaves) {
            if (existing.distSqr(pos) < 18.0 * 18.0) return;
        }
        exploredCaves.add(pos.immutable());
        while (exploredCaves.size() > MAX_EXPLORED_CAVES) exploredCaves.remove(0);
        setDirty();
    }
    public boolean isExploredCaveNear(BlockPos pos, double radius) {
        if (pos == null) return false;
        double rSq = radius * radius;
        for (BlockPos c : exploredCaves) {
            if (c.distSqr(pos) <= rSq) return true;
        }
        return false;
    }

    public List<BlockPos> getLavaHazardSpots() { return Collections.unmodifiableList(lavaHazardSpots); }
    public void recordLavaHazard(BlockPos pos) {
        if (pos == null) return;
        for (BlockPos existing : lavaHazardSpots) {
            if (existing.distSqr(pos) < 6.0 * 6.0) return;
        }
        lavaHazardSpots.add(pos.immutable());
        while (lavaHazardSpots.size() > MAX_LAVA_HAZARDS) lavaHazardSpots.remove(0);
        setDirty();
    }
    public boolean isNearLavaHazard(BlockPos pos, double radius) {
        if (pos == null) return false;
        double rSq = radius * radius;
        for (BlockPos h : lavaHazardSpots) {
            if (h.distSqr(pos) <= rSq) return true;
        }
        return false;
    }

    public List<String> getCompletedBranches() { return Collections.unmodifiableList(completedBranches); }
    public void markBranchCompleted(String branchKey) {
        if (branchKey == null || branchKey.isBlank() || completedBranches.contains(branchKey)) return;
        completedBranches.add(branchKey);
        while (completedBranches.size() > MAX_COMPLETED_BRANCHES) completedBranches.remove(0);
        setDirty();
    }
    public boolean isBranchCompleted(String branchKey) {
        return branchKey != null && completedBranches.contains(branchKey);
    }

    public String getMiningStrategy() { return miningStrategy == null || miningStrategy.isBlank() ? "IDLE" : miningStrategy; }
    public void setMiningStrategy(String strategy) {
        String safe = (strategy == null || strategy.isBlank()) ? "IDLE" : strategy.trim().toUpperCase();
        if (!safe.equals(this.miningStrategy)) {
            this.miningStrategy = safe;
            setDirty();
        }
    }

    public BlockPos getMiningHubPos() { return miningHubPos; }
    public void setMiningHubPos(BlockPos pos) {
        this.miningHubPos = pos == null ? null : pos.immutable();
        setDirty();
    }

    public String getMiningAxis() { return miningAxis == null || miningAxis.isBlank() ? "NORTH" : miningAxis; }
    public void setMiningAxis(String axis) {
        this.miningAxis = (axis == null || axis.isBlank()) ? "NORTH" : axis.trim().toUpperCase();
        setDirty();
    }

    public int getMiningBranchIndex() { return miningBranchIndex; }
    public void setMiningBranchIndex(int idx) {
        this.miningBranchIndex = Math.max(0, idx);
        setDirty();
    }

    public int getMiningBranchDepth() { return miningBranchDepth; }
    public void setMiningBranchDepth(int depth) {
        this.miningBranchDepth = Math.max(0, depth);
        setDirty();
    }

    public String getMiningExpeditionTarget() { return miningExpeditionTarget == null ? "" : miningExpeditionTarget; }
    public void setMiningExpeditionTarget(String target) {
        String safe = target == null ? "" : target.trim().toLowerCase();
        if (!safe.equals(this.miningExpeditionTarget)) {
            this.miningExpeditionTarget = safe;
            this.miningExpeditionCollected = 0;
            setDirty();
        }
    }

    public int getMiningExpeditionCollected() { return miningExpeditionCollected; }
    public void addMiningExpeditionCollected(int delta) {
        if (delta <= 0) return;
        this.miningExpeditionCollected += delta;
        setDirty();
    }

    public int getMiningCaveFailCount() { return miningCaveFailCount; }
    public void incrementMiningCaveFailCount() {
        this.miningCaveFailCount++;
        setDirty();
    }
    public void resetMiningCaveFailCount() {
        if (this.miningCaveFailCount != 0) {
            this.miningCaveFailCount = 0;
            setDirty();
        }
    }

    public String getLastMiningReport() { return lastMiningReport == null ? "" : lastMiningReport; }
    public void setLastMiningReport(String report) {
        this.lastMiningReport = report == null ? "" : report.trim();
        setDirty();
    }

    // ---- Independent Mode Persistence ----

    public boolean isIndependentMode() {
        return independentMode || behaviourMode == ZainBehaviourMode.INDEPENDENT;
    }

    public void setIndependentMode(boolean active) {
        this.independentMode = active;
        if (active) {
            this.behaviourMode = ZainBehaviourMode.INDEPENDENT;
            this.autonomous = true;
        } else if (this.behaviourMode == ZainBehaviourMode.INDEPENDENT) {
            this.behaviourMode = ZainBehaviourMode.AUTONOMOUS;
        }
        setDirty();
    }

    public List<String> getIndependentPlanSteps() {
        return Collections.unmodifiableList(independentPlanSteps);
    }

    public void setIndependentPlanSteps(List<String> steps) {
        independentPlanSteps.clear();
        if (steps != null) {
            for (String s : steps) {
                if (s != null && !s.isBlank()) {
                    independentPlanSteps.add(s.trim());
                    if (independentPlanSteps.size() >= MAX_INDEPENDENT_STEPS) break;
                }
            }
        }
        setDirty();
    }

    public String getIndependentCurrentStep() { return independentCurrentStep == null ? "" : independentCurrentStep; }
    public void setIndependentCurrentStep(String step) {
        String safe = step == null ? "" : step.trim();
        if (!safe.equals(this.independentCurrentStep)) {
            this.independentCurrentStep = safe;
            setDirty();
        }
    }

    public String getIndependentLastCompleted() { return independentLastCompleted == null ? "" : independentLastCompleted; }
    public void recordIndependentStepCompleted(String step) {
        if (step == null || step.isBlank()) return;
        this.independentLastCompleted = step.trim();
        this.independentCompletedCount++;
        independentPlanSteps.removeIf(s -> s.equalsIgnoreCase(this.independentLastCompleted));
        setDirty();
    }

    public int getIndependentCompletedCount() { return independentCompletedCount; }

    public String getIndependentAiNote() { return independentAiNote == null ? "" : independentAiNote; }
    public void setIndependentAiNote(String note) {
        this.independentAiNote = note == null ? "" : note.trim();
        setDirty();
    }

    public long getLastIndependentAiPlanMs() { return lastIndependentAiPlanMs; }
    public void setLastIndependentAiPlanMs(long ms) {
        this.lastIndependentAiPlanMs = ms;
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
        tag.putBoolean("HasJoinedOnce", hasJoinedWorldOnce);
        tag.putBoolean("PendingRespawn", pendingRespawn);
        tag.putLong("RespawnReadyTime", respawnReadyGameTime);

        long[] expArr = new long[exploredSpots.size()];
        for (int i = 0; i < exploredSpots.size(); i++) expArr[i] = exploredSpots.get(i).asLong();
        tag.putLongArray("ExploredSpots", expArr);

        long[] dngArr = new long[dangerSpots.size()];
        for (int i = 0; i < dangerSpots.size(); i++) dngArr[i] = dangerSpots.get(i).asLong();
        tag.putLongArray("DangerSpots", dngArr);

        ListTag resList = new ListTag();
        for (ResourceSpot spot : resourceSpots) {
            CompoundTag rt = new CompoundTag();
            rt.putString("Type", spot.type());
            rt.putLong("Pos", spot.pos().asLong());
            rt.putLong("Time", spot.gameTime());
            resList.add(rt);
        }
        tag.put("ResourceSpots", resList);

        ListTag unpList = new ListTag();
        for (UnproductiveSpot spot : unproductiveSpots) {
            CompoundTag ut = new CompoundTag();
            ut.putString("Type", spot.type());
            ut.putLong("Pos", spot.pos().asLong());
            ut.putLong("Expiry", spot.expiryGameTime());
            unpList.add(ut);
        }
        tag.put("UnproductiveSpots", unpList);

        tag.putString("ActiveGoalKey", activeGoalKey);
        tag.putString("ActiveGoalTarget", activeGoalTarget);
        tag.putLong("LastHelpAskMs", lastHelpAskMs);
        tag.putLong("LastOwnerTaskDoneMs", lastOwnerTaskCompletedMs);

        CompoundTag failTag = new CompoundTag();
        for (Map.Entry<String, Integer> e : goalFailures.entrySet()) {
            failTag.putInt(e.getKey(), e.getValue());
        }
        tag.put("GoalFailures", failTag);

        CompoundTag craftTag = new CompoundTag();
        for (Map.Entry<String, Integer> e : craftedHistory.entrySet()) {
            craftTag.putInt(e.getKey(), e.getValue());
        }
        tag.put("CraftedHistory", craftTag);

        CompoundTag prodTag = new CompoundTag();
        for (Map.Entry<String, Integer> e : economyProduced.entrySet()) prodTag.putInt(e.getKey(), e.getValue());
        tag.put("EconomyProduced", prodTag);

        CompoundTag consTag = new CompoundTag();
        for (Map.Entry<String, Integer> e : economyConsumed.entrySet()) consTag.putInt(e.getKey(), e.getValue());
        tag.put("EconomyConsumed", consTag);

        CompoundTag dimHomeTag = new CompoundTag();
        for (Map.Entry<String, BlockPos> e : dimensionHomes.entrySet()) {
            dimHomeTag.putLong(e.getKey(), e.getValue().asLong());
        }
        tag.put("DimensionHomes", dimHomeTag);

        CompoundTag storeLocTag = new CompoundTag();
        for (Map.Entry<String, BlockPos> e : storageLocations.entrySet()) storeLocTag.putLong(e.getKey(), e.getValue().asLong());
        tag.put("StorageLocations", storeLocTag);

        CompoundTag storeMultiTag = new CompoundTag();
        for (Map.Entry<String, List<BlockPos>> e : storageLocationsMulti.entrySet()) {
            long[] arr = new long[e.getValue().size()];
            for (int i = 0; i < e.getValue().size(); i++) arr[i] = e.getValue().get(i).asLong();
            storeMultiTag.putLongArray(e.getKey(), arr);
        }
        tag.put("StorageLocationsMulti", storeMultiTag);

        CompoundTag storeSumTag = new CompoundTag();
        for (Map.Entry<Long, String> e : storageSummaries.entrySet()) storeSumTag.putString(Long.toString(e.getKey()), e.getValue());
        tag.put("StorageSummaries", storeSumTag);

        CompoundTag routineTag = new CompoundTag();
        for (Map.Entry<String, Long> e : routineLastDoneTick.entrySet()) routineTag.putLong(e.getKey(), e.getValue());
        tag.put("RoutineLastDone", routineTag);
        tag.putString("CurrentRoutinePhase", currentRoutinePhase);

        ListTag projList = new ListTag();
        for (String proj : sharedProjects) {
            CompoundTag pt = new CompoundTag();
            pt.putString("Text", proj);
            projList.add(pt);
        }
        tag.put("SharedProjects", projList);
        tag.putLong("LastTeamworkChatMs", lastTeamworkChatMs);

        tag.putString("BehaviourMode", behaviourMode.name());
        ListTag missionList = new ListTag();
        for (String m : completedMissions) {
            CompoundTag mt = new CompoundTag();
            mt.putString("Id", m);
            missionList.add(mt);
        }
        tag.put("CompletedMissions", missionList);
        CompoundTag bossTag = new CompoundTag();
        for (Map.Entry<String, Integer> e : bossesDefeated.entrySet()) {
            bossTag.putInt(e.getKey(), e.getValue());
        }
        tag.put("BossesDefeated", bossTag);
        tag.putInt("StructuresBuiltCount", structuresBuiltCount);
        tag.putInt("DeathCount", deathCount);
        if (lastDeathPos != null) tag.putLong("LastDeathPos", lastDeathPos.asLong());
        tag.putString("LastDeathDimension", lastDeathDimension);
        tag.putBoolean("RecoveryPending", recoveryPending);
        tag.putString("PendingPermKey", pendingPermissionKey);
        tag.putString("PendingPermDesc", pendingPermissionDesc);
        tag.putBoolean("Day1000ReportSent", day1000ReportSent);
        tag.putLong("LastProactiveNoteMs", lastProactiveNoteMs);

        tag.putInt("LifeEnergy", energy);
        tag.putString("PersonalityStyle", personalityStyle);
        tag.putString("PlayerPrefNote", playerPreferenceNote);
        tag.putString("LastDailyPhase", lastDailyPhaseSpoken);
        tag.putString("LastMilestoneTier", lastMilestoneTier);
        tag.putLong("LastVillagerGreetMs", lastVillagerGreetMs);
        tag.putLong("LastCampfireRestMs", lastCampfireRestMs);
        tag.putLong("LastCloseFightMs", lastCloseFightMs);
        tag.putLong("LastIdleThoughtMs", lastIdleThoughtMs);
        tag.putInt("NightsSurvived", nightsSurvivedTogether);
        tag.putInt("SharedWins", sharedWinsCount);

        ListTag biomeList = new ListTag();
        for (String b : visitedBiomes) {
            CompoundTag bt = new CompoundTag();
            bt.putString("Id", b);
            biomeList.add(bt);
        }
        tag.put("VisitedBiomes", biomeList);

        CompoundTag favTag = new CompoundTag();
        for (Map.Entry<String, BlockPos> e : favouriteLocations.entrySet()) {
            favTag.putLong(e.getKey(), e.getValue().asLong());
        }
        tag.put("FavouriteLocations", favTag);

        ListTag promiseList = new ListTag();
        for (String p : promises) {
            CompoundTag pt = new CompoundTag();
            pt.putString("Text", p);
            promiseList.add(pt);
        }
        tag.put("Promises", promiseList);

        ListTag mistakeList = new ListTag();
        for (String m : recentMistakes) {
            CompoundTag mt = new CompoundTag();
            mt.putString("Text", m);
            mistakeList.add(mt);
        }
        tag.put("RecentMistakes", mistakeList);

        ListTag dlgList = new ListTag();
        for (String dId : recentDialogueIds) {
            CompoundTag dt = new CompoundTag();
            dt.putString("Id", dId);
            dlgList.add(dt);
        }
        tag.put("RecentDialogues", dlgList);

        if (ownerDeathPos != null) tag.putLong("OwnerDeathPos", ownerDeathPos.asLong());
        tag.putString("OwnerDeathDimension", ownerDeathDimension);
        tag.putBoolean("OwnerDeathPending", ownerDeathPending);
        tag.putString("PlaystylePreset", getPlaystylePreset());

        long[] caveArr = new long[exploredCaves.size()];
        for (int i = 0; i < exploredCaves.size(); i++) caveArr[i] = exploredCaves.get(i).asLong();
        tag.putLongArray("ExploredCaves", caveArr);

        long[] lavaArr = new long[lavaHazardSpots.size()];
        for (int i = 0; i < lavaHazardSpots.size(); i++) lavaArr[i] = lavaHazardSpots.get(i).asLong();
        tag.putLongArray("LavaHazards", lavaArr);

        ListTag branchList = new ListTag();
        for (String bk : completedBranches) {
            CompoundTag bt = new CompoundTag();
            bt.putString("Key", bk);
            branchList.add(bt);
        }
        tag.put("CompletedBranches", branchList);

        tag.putString("MiningStrategy", getMiningStrategy());
        if (miningHubPos != null) tag.putLong("MiningHubPos", miningHubPos.asLong());
        tag.putString("MiningAxis", getMiningAxis());
        tag.putInt("MiningBranchIndex", miningBranchIndex);
        tag.putInt("MiningBranchDepth", miningBranchDepth);
        tag.putString("MiningExpTarget", getMiningExpeditionTarget());
        tag.putInt("MiningExpCollected", miningExpeditionCollected);
        tag.putInt("MiningCaveFails", miningCaveFailCount);
        tag.putString("LastMiningReport", getLastMiningReport());

        tag.putBoolean("IndependentMode", isIndependentMode());
        ListTag indList = new ListTag();
        for (String step : independentPlanSteps) {
            CompoundTag st = new CompoundTag();
            st.putString("Text", step);
            indList.add(st);
        }
        tag.put("IndependentPlanSteps", indList);
        tag.putString("IndependentCurrent", getIndependentCurrentStep());
        tag.putString("IndependentLastDone", getIndependentLastCompleted());
        tag.putInt("IndependentDoneCount", independentCompletedCount);
        tag.putString("IndependentAiNote", getIndependentAiNote());
        tag.putLong("LastIndependentAiPlanMs", lastIndependentAiPlanMs);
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
        data.hasJoinedWorldOnce = tag.getBoolean("HasJoinedOnce");
        data.pendingRespawn = tag.getBoolean("PendingRespawn");
        data.respawnReadyGameTime = tag.getLong("RespawnReadyTime");
        for (long l : tag.getLongArray("ExploredSpots")) {
            data.exploredSpots.add(BlockPos.of(l));
        }
        for (long l : tag.getLongArray("DangerSpots")) {
            data.dangerSpots.add(BlockPos.of(l));
        }

        if (tag.contains("ResourceSpots", Tag.TAG_LIST)) {
            ListTag resList = tag.getList("ResourceSpots", Tag.TAG_COMPOUND);
            for (int i = 0; i < resList.size(); i++) {
                CompoundTag rt = resList.getCompound(i);
                data.resourceSpots.add(new ResourceSpot(rt.getString("Type"), BlockPos.of(rt.getLong("Pos")), rt.getLong("Time")));
            }
        }
        if (tag.contains("UnproductiveSpots", Tag.TAG_LIST)) {
            ListTag unpList = tag.getList("UnproductiveSpots", Tag.TAG_COMPOUND);
            for (int i = 0; i < unpList.size(); i++) {
                CompoundTag ut = unpList.getCompound(i);
                data.unproductiveSpots.add(new UnproductiveSpot(ut.getString("Type"), BlockPos.of(ut.getLong("Pos")), ut.getLong("Expiry")));
            }
        }
        if (tag.contains("ActiveGoalKey")) data.activeGoalKey = tag.getString("ActiveGoalKey");
        if (tag.contains("ActiveGoalTarget")) data.activeGoalTarget = tag.getString("ActiveGoalTarget");
        if (tag.contains("LastHelpAskMs")) data.lastHelpAskMs = tag.getLong("LastHelpAskMs");
        if (tag.contains("LastOwnerTaskDoneMs")) data.lastOwnerTaskCompletedMs = tag.getLong("LastOwnerTaskDoneMs");
        if (tag.contains("GoalFailures", Tag.TAG_COMPOUND)) {
            CompoundTag failTag = tag.getCompound("GoalFailures");
            for (String key : failTag.getAllKeys()) {
                data.goalFailures.put(key, failTag.getInt(key));
            }
        }
        if (tag.contains("CraftedHistory", Tag.TAG_COMPOUND)) {
            CompoundTag craftTag = tag.getCompound("CraftedHistory");
            for (String key : craftTag.getAllKeys()) {
                data.craftedHistory.put(key, craftTag.getInt(key));
            }
        }
        if (tag.contains("EconomyProduced", Tag.TAG_COMPOUND)) {
            CompoundTag prodTag = tag.getCompound("EconomyProduced");
            for (String key : prodTag.getAllKeys()) data.economyProduced.put(key, prodTag.getInt(key));
        }
        if (tag.contains("EconomyConsumed", Tag.TAG_COMPOUND)) {
            CompoundTag consTag = tag.getCompound("EconomyConsumed");
            for (String key : consTag.getAllKeys()) data.economyConsumed.put(key, consTag.getInt(key));
        }
        if (tag.contains("DimensionHomes", Tag.TAG_COMPOUND)) {
            CompoundTag dimHomeTag = tag.getCompound("DimensionHomes");
            for (String key : dimHomeTag.getAllKeys()) {
                data.dimensionHomes.put(key, BlockPos.of(dimHomeTag.getLong(key)));
            }
        }
        // Backward compatibility: migrate legacy Overworld "home" landmark into dimensionHomes
        if (!data.dimensionHomes.containsKey("minecraft:overworld") && data.landmarks.containsKey("home")) {
            data.dimensionHomes.put("minecraft:overworld", data.landmarks.get("home"));
        }
        if (tag.contains("StorageLocations", Tag.TAG_COMPOUND)) {
            CompoundTag storeLocTag = tag.getCompound("StorageLocations");
            for (String key : storeLocTag.getAllKeys()) {
                BlockPos p = BlockPos.of(storeLocTag.getLong(key));
                data.storageLocations.put(key, p);
            }
        }
        if (tag.contains("StorageLocationsMulti", Tag.TAG_COMPOUND)) {
            CompoundTag storeMultiTag = tag.getCompound("StorageLocationsMulti");
            for (String key : storeMultiTag.getAllKeys()) {
                long[] arr = storeMultiTag.getLongArray(key);
                List<BlockPos> list = new ArrayList<>();
                for (long v : arr) {
                    BlockPos p = BlockPos.of(v);
                    if (!list.contains(p)) list.add(p);
                }
                if (!list.isEmpty()) {
                    data.storageLocationsMulti.put(key, list);
                    data.storageLocations.put(key, list.get(0));
                }
            }
        }
        // Seed multi-chest map from legacy single entries if missing
        for (Map.Entry<String, BlockPos> e : data.storageLocations.entrySet()) {
            data.storageLocationsMulti.computeIfAbsent(e.getKey(), k -> new ArrayList<>(Collections.singletonList(e.getValue())));
        }
        if (tag.contains("StorageSummaries", Tag.TAG_COMPOUND)) {
            CompoundTag storeSumTag = tag.getCompound("StorageSummaries");
            for (String key : storeSumTag.getAllKeys()) {
                try {
                    data.storageSummaries.put(Long.parseLong(key), storeSumTag.getString(key));
                } catch (NumberFormatException ignored) {}
            }
        }
        if (tag.contains("RoutineLastDone", Tag.TAG_COMPOUND)) {
            CompoundTag routineTag = tag.getCompound("RoutineLastDone");
            for (String key : routineTag.getAllKeys()) data.routineLastDoneTick.put(key, routineTag.getLong(key));
        }
        if (tag.contains("CurrentRoutinePhase")) data.currentRoutinePhase = tag.getString("CurrentRoutinePhase");
        if (tag.contains("SharedProjects", Tag.TAG_LIST)) {
            ListTag projList = tag.getList("SharedProjects", Tag.TAG_COMPOUND);
            for (int i = 0; i < projList.size(); i++) {
                data.sharedProjects.add(projList.getCompound(i).getString("Text"));
            }
        }
        if (tag.contains("LastTeamworkChatMs")) data.lastTeamworkChatMs = tag.getLong("LastTeamworkChatMs");
        if (tag.contains("BehaviourMode")) {
            try { data.behaviourMode = ZainBehaviourMode.valueOf(tag.getString("BehaviourMode")); }
            catch (IllegalArgumentException ignored) {}
        } else {
            data.behaviourMode = data.autonomous ? ZainBehaviourMode.AUTONOMOUS : ZainBehaviourMode.COMPANION;
        }
        if (tag.contains("CompletedMissions", Tag.TAG_LIST)) {
            ListTag missionList = tag.getList("CompletedMissions", Tag.TAG_COMPOUND);
            for (int i = 0; i < missionList.size(); i++) {
                String id = missionList.getCompound(i).getString("Id");
                if (!id.isBlank() && !data.completedMissions.contains(id)) data.completedMissions.add(id);
            }
        }
        if (tag.contains("BossesDefeated", Tag.TAG_COMPOUND)) {
            CompoundTag bossTag = tag.getCompound("BossesDefeated");
            for (String key : bossTag.getAllKeys()) data.bossesDefeated.put(key, bossTag.getInt(key));
        }
        if (tag.contains("StructuresBuiltCount")) data.structuresBuiltCount = Math.max(0, tag.getInt("StructuresBuiltCount"));
        if (tag.contains("DeathCount")) data.deathCount = Math.max(0, tag.getInt("DeathCount"));
        if (tag.contains("LastDeathPos")) data.lastDeathPos = BlockPos.of(tag.getLong("LastDeathPos"));
        if (tag.contains("LastDeathDimension")) data.lastDeathDimension = tag.getString("LastDeathDimension");
        if (tag.contains("RecoveryPending")) data.recoveryPending = tag.getBoolean("RecoveryPending");
        if (tag.contains("PendingPermKey")) data.pendingPermissionKey = tag.getString("PendingPermKey");
        if (tag.contains("PendingPermDesc")) data.pendingPermissionDesc = tag.getString("PendingPermDesc");
        if (tag.contains("Day1000ReportSent")) data.day1000ReportSent = tag.getBoolean("Day1000ReportSent");
        if (tag.contains("LastProactiveNoteMs")) data.lastProactiveNoteMs = tag.getLong("LastProactiveNoteMs");

        if (tag.contains("LifeEnergy")) data.energy = Math.max(0, Math.min(100, tag.getInt("LifeEnergy")));
        if (tag.contains("PersonalityStyle")) data.personalityStyle = tag.getString("PersonalityStyle");
        if (tag.contains("PlayerPrefNote")) data.playerPreferenceNote = tag.getString("PlayerPrefNote");
        if (tag.contains("LastDailyPhase")) data.lastDailyPhaseSpoken = tag.getString("LastDailyPhase");
        if (tag.contains("LastMilestoneTier")) data.lastMilestoneTier = tag.getString("LastMilestoneTier");
        if (tag.contains("LastVillagerGreetMs")) data.lastVillagerGreetMs = tag.getLong("LastVillagerGreetMs");
        if (tag.contains("LastCampfireRestMs")) data.lastCampfireRestMs = tag.getLong("LastCampfireRestMs");
        if (tag.contains("LastCloseFightMs")) data.lastCloseFightMs = tag.getLong("LastCloseFightMs");
        if (tag.contains("LastIdleThoughtMs")) data.lastIdleThoughtMs = tag.getLong("LastIdleThoughtMs");
        if (tag.contains("NightsSurvived")) data.nightsSurvivedTogether = Math.max(0, tag.getInt("NightsSurvived"));
        if (tag.contains("SharedWins")) data.sharedWinsCount = Math.max(0, tag.getInt("SharedWins"));

        if (tag.contains("VisitedBiomes", Tag.TAG_LIST)) {
            ListTag biomeList = tag.getList("VisitedBiomes", Tag.TAG_COMPOUND);
            for (int i = 0; i < biomeList.size(); i++) {
                String b = biomeList.getCompound(i).getString("Id");
                if (!b.isBlank() && !data.visitedBiomes.contains(b)) data.visitedBiomes.add(b);
            }
        }
        if (tag.contains("FavouriteLocations", Tag.TAG_COMPOUND)) {
            CompoundTag favTag = tag.getCompound("FavouriteLocations");
            for (String key : favTag.getAllKeys()) {
                data.favouriteLocations.put(key, BlockPos.of(favTag.getLong(key)));
            }
        }
        if (tag.contains("Promises", Tag.TAG_LIST)) {
            ListTag promiseList = tag.getList("Promises", Tag.TAG_COMPOUND);
            for (int i = 0; i < promiseList.size(); i++) {
                String p = promiseList.getCompound(i).getString("Text");
                if (!p.isBlank()) data.promises.add(p);
            }
        }
        if (tag.contains("RecentMistakes", Tag.TAG_LIST)) {
            ListTag mistakeList = tag.getList("RecentMistakes", Tag.TAG_COMPOUND);
            for (int i = 0; i < mistakeList.size(); i++) {
                String m = mistakeList.getCompound(i).getString("Text");
                if (!m.isBlank()) data.recentMistakes.add(m);
            }
        }
        if (tag.contains("RecentDialogues", Tag.TAG_LIST)) {
            ListTag dlgList = tag.getList("RecentDialogues", Tag.TAG_COMPOUND);
            for (int i = 0; i < dlgList.size(); i++) {
                String dId = dlgList.getCompound(i).getString("Id");
                if (!dId.isBlank()) data.recentDialogueIds.add(dId);
            }
        }
        if (tag.contains("OwnerDeathPos")) data.ownerDeathPos = BlockPos.of(tag.getLong("OwnerDeathPos"));
        if (tag.contains("OwnerDeathDimension")) data.ownerDeathDimension = tag.getString("OwnerDeathDimension");
        if (tag.contains("OwnerDeathPending")) data.ownerDeathPending = tag.getBoolean("OwnerDeathPending");
        if (tag.contains("PlaystylePreset")) data.setPlaystylePreset(tag.getString("PlaystylePreset"));

        if (tag.contains("ExploredCaves")) {
            for (long l : tag.getLongArray("ExploredCaves")) data.exploredCaves.add(BlockPos.of(l));
        }
        if (tag.contains("LavaHazards")) {
            for (long l : tag.getLongArray("LavaHazards")) data.lavaHazardSpots.add(BlockPos.of(l));
        }
        if (tag.contains("CompletedBranches", Tag.TAG_LIST)) {
            ListTag branchList = tag.getList("CompletedBranches", Tag.TAG_COMPOUND);
            for (int i = 0; i < branchList.size(); i++) {
                String bk = branchList.getCompound(i).getString("Key");
                if (!bk.isBlank() && !data.completedBranches.contains(bk)) data.completedBranches.add(bk);
            }
        }
        if (tag.contains("MiningStrategy")) data.miningStrategy = tag.getString("MiningStrategy");
        if (tag.contains("MiningHubPos")) data.miningHubPos = BlockPos.of(tag.getLong("MiningHubPos"));
        if (tag.contains("MiningAxis")) data.miningAxis = tag.getString("MiningAxis");
        if (tag.contains("MiningBranchIndex")) data.miningBranchIndex = Math.max(0, tag.getInt("MiningBranchIndex"));
        if (tag.contains("MiningBranchDepth")) data.miningBranchDepth = Math.max(0, tag.getInt("MiningBranchDepth"));
        if (tag.contains("MiningExpTarget")) data.miningExpeditionTarget = tag.getString("MiningExpTarget");
        if (tag.contains("MiningExpCollected")) data.miningExpeditionCollected = Math.max(0, tag.getInt("MiningExpCollected"));
        if (tag.contains("MiningCaveFails")) data.miningCaveFailCount = Math.max(0, tag.getInt("MiningCaveFails"));
        if (tag.contains("LastMiningReport")) data.lastMiningReport = tag.getString("LastMiningReport");

        if (tag.contains("IndependentMode")) data.independentMode = tag.getBoolean("IndependentMode");
        if (tag.contains("IndependentPlanSteps", Tag.TAG_LIST)) {
            ListTag indList = tag.getList("IndependentPlanSteps", Tag.TAG_COMPOUND);
            for (int i = 0; i < indList.size(); i++) {
                String txt = indList.getCompound(i).getString("Text");
                if (!txt.isBlank()) data.independentPlanSteps.add(txt);
            }
        }
        if (tag.contains("IndependentCurrent")) data.independentCurrentStep = tag.getString("IndependentCurrent");
        if (tag.contains("IndependentLastDone")) data.independentLastCompleted = tag.getString("IndependentLastDone");
        if (tag.contains("IndependentDoneCount")) data.independentCompletedCount = Math.max(0, tag.getInt("IndependentDoneCount"));
        if (tag.contains("IndependentAiNote")) data.independentAiNote = tag.getString("IndependentAiNote");
        if (tag.contains("LastIndependentAiPlanMs")) data.lastIndependentAiPlanMs = tag.getLong("LastIndependentAiPlanMs");
        return data;
    }
}
