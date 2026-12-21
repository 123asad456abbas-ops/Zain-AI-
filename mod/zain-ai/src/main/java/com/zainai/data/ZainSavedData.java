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
        return data;
    }
}
