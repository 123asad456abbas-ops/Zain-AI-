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
import java.util.Locale;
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
    private final ZainWorldChronicle chronicle = new ZainWorldChronicle();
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
    private final Map<Long, Map<String, Integer>> storageItemCounts = new LinkedHashMap<>();
    private boolean storageDirty = true;
    private long lastStorageAuditMs = 0L;

    // Permanent Build Protection Registry (survives restarts, deaths, unloads)
    public static final class ProtectedStructure {
        public final String id;
        public final String name;
        public final String structureType;
        public final String dimensionId;
        public final BlockPos minPos;
        public final BlockPos maxPos;
        public final int foundationY;
        public boolean completed;
        public boolean protectedFlag;
        public final java.util.Set<Long> placedBlocks = new java.util.LinkedHashSet<>();

        public ProtectedStructure(
            String id, String name, String structureType, String dimensionId,
            BlockPos minPos, BlockPos maxPos, int foundationY, boolean completed, boolean protectedFlag
        ) {
            this.id = id;
            this.name = name == null || name.isBlank() ? "Structure" : name;
            this.structureType = structureType == null || structureType.isBlank() ? "building" : structureType;
            this.dimensionId = dimensionId == null || dimensionId.isBlank() ? "minecraft:overworld" : dimensionId;
            this.minPos = minPos.immutable();
            this.maxPos = maxPos.immutable();
            this.foundationY = foundationY;
            this.completed = completed;
            this.protectedFlag = protectedFlag;
        }

        public boolean containsBounds(String dim, BlockPos pos) {
            if (!protectedFlag || pos == null || !dimensionId.equals(dim)) return false;
            return pos.getX() >= minPos.getX() && pos.getX() <= maxPos.getX()
                && pos.getY() >= minPos.getY() && pos.getY() <= maxPos.getY()
                && pos.getZ() >= minPos.getZ() && pos.getZ() <= maxPos.getZ();
        }

        public boolean containsBlock(String dim, BlockPos pos) {
            if (!protectedFlag || pos == null || !dimensionId.equals(dim)) return false;
            return placedBlocks.contains(pos.asLong()) || (completed && containsBounds(dim, pos));
        }
    }

    private static final int MAX_PROTECTED_STRUCTURES = 64;
    private final List<ProtectedStructure> protectedStructures = new ArrayList<>();
    private final java.util.Set<Long> permanentPlacedBlocks = new java.util.LinkedHashSet<>();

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

    // Runtime preference overrides (empty = follow ZainConfig.COMMON defaults)
    private String chatVerbosity = "";
    private String progressionMode = "";
    private String gearShareMode = "";

    // Builder Wand selections, saved area presets & persistent area construction task
    private static final int MAX_AREA_PRESETS = 64;
    private static final int MAX_AREA_UNDO = 5;
    private static final int MAX_AREA_QUEUE = 16;
    private final Map<UUID, com.zainai.area.AreaSelection> areaSelections = new LinkedHashMap<>();
    private final Map<UUID, String> activeAreaPresetNames = new LinkedHashMap<>();
    private final List<com.zainai.area.SavedAreaPreset> areaPresets = new ArrayList<>();
    private final List<com.zainai.area.AreaUndoRecord> areaUndoHistory = new ArrayList<>();
    private final List<com.zainai.area.AreaTask> areaTaskQueue = new ArrayList<>();
    private com.zainai.area.AreaClipboard areaClipboard = null;
    private com.zainai.area.AreaTask activeAreaTask = null;
    private final com.zainai.entity.ai.CombatExperienceMemory combatExperience = new com.zainai.entity.ai.CombatExperienceMemory();

    // Persistent Vertical Fall Recovery & Trap-Avoidance Memory
    private static final int MAX_TRAP_AVOID_SPOTS = 24;
    private boolean escapeActive = false;
    private String escapeStrategy = "NONE";
    private BlockPos escapeOriginPos = null;
    private int escapeGoalY = 0;
    private String escapeDirection = "NORTH";
    private String escapeResumeState = "FOLLOW";
    private String escapeResumeTask = "";
    private int escapeBlocksUsed = 0;
    private int escapeFailures = 0;
    private String lastEscapeSummary = "";
    private final List<BlockPos> trapAvoidSpots = new ArrayList<>();

    // Persistent Companion TAB Identity & Two-Way TPA State
    private UUID zainTabUuid = null;
    private String zainDisplayName = "Zain";
    private boolean tpaEnabled = true;
    private boolean autoAcceptTpa = false;
    private BlockPos lastKnownOwnerPos = null;
    private String lastKnownOwnerDim = "minecraft:overworld";
    private String tpaPreTaskState = "";
    private String tpaPreTaskLabel = "";
    private long lastZainAutoTpaMs = 0L;
    private long lastOwnerTpaRequestMs = 0L;
    private long lastZainTpaRequestMs = 0L;
    private String pendingTpaDirection = "";
    private UUID pendingTpaRequesterUuid = null;
    private String pendingTpaRequesterName = "";
    private String pendingTpaTargetDim = "minecraft:overworld";
    private BlockPos pendingTpaTargetPos = null;
    private long pendingTpaExpiresMs = 0L;

    // Shared Team Objective & Decision Transparency
    private String sharedObjectiveTitle = "";
    private final List<String> sharedObjectiveSteps = new ArrayList<>();
    private int sharedObjectiveDoneCount = 0;
    private String lastDecisionReason = "";

    // ZAIN BRAIN 2.0 — Central Intelligence Persistent State (bounded collections)
    private static final int MAX_WAYPOINTS = 40;
    private static final int MAX_JOURNAL_ENTRIES = 60;
    private static final int MAX_BRAIN_TASKS = 32;
    private static final int MAX_DANGER_LOCATIONS = 24;

    private String personalityProfile = "";
    private boolean autonomyPaused = false;
    private BlockPos personalHomePos = null;
    private String personalHomeDim = "minecraft:overworld";
    private final List<com.zainai.brain.ZainBrainCore.NamedLocation> waypoints = new ArrayList<>();
    private final List<com.zainai.brain.ZainBrainCore.JournalEntry> adventureJournal = new ArrayList<>();
    private final List<com.zainai.brain.ZainBrainCore.BrainTask> brainTasks = new ArrayList<>();
    private final List<com.zainai.brain.ZainBrainCore.NamedLocation> dangerLocations = new ArrayList<>();
    private int completedTaskCount = 0;
    private int failedTaskCount = 0;
    private int nextTaskSeq = 1;
    private long lastAutonomousGoalDay = 0L;

    // EXPANSION 3.0 — Persistent State (bounded collections)
    private static final int MAX_TREASURE_SITES = 32;
    private static final int MAX_TEAM_MEMBERS = 24;
    private static final int MAX_VILLAGERS = 32;

    private com.zainai.expansion.ZainExpeditionManager.ExpeditionState expeditionState = new com.zainai.expansion.ZainExpeditionManager.ExpeditionState();
    private com.zainai.expansion.ZainDeathRecoveryManager.DeathRecord detailedDeathRecord = new com.zainai.expansion.ZainDeathRecoveryManager.DeathRecord();
    private final Map<String, BlockPos> portalPositions = new LinkedHashMap<>();
    private final List<com.zainai.expansion.ZainTreasureHunter.TreasureSite> treasureSites = new ArrayList<>();
    private final List<com.zainai.expansion.ZainMultiplayerTeamManager.TeamMember> teamMembers = new ArrayList<>();
    private final List<VillagerMemoryRecord> villagerMemories = new ArrayList<>();
    private int totalTradesCompleted = 0;
    private String lastTradeSummary = "";
    private String lastStorageAction = "";
    private String lastTradingAction = "";
    private static final int MAX_COG_METHODS = 48;
    private static final int MAX_COG_QUALITY = 32;
    private static final int MAX_COG_FAILURES = 64;
    private final List<CompoundTag> cognitiveMethods = new ArrayList<>();
    private final List<CompoundTag> cognitiveQuality = new ArrayList<>();
    private final Map<String, Integer> cognitiveFailures = new LinkedHashMap<>();
    private final Map<String, Long> cognitiveCooldowns = new LinkedHashMap<>();
    private String validatedAiPlanJson = "";
    private long validatedAiPlanMs = 0L;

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
        chronicle.upsertSpatial(new ZainWorldChronicle.SpatialRecord(
            "minecraft:overworld".equals(dim) ? "Main Base" : ("Base " + dim.replace("minecraft:", "")),
            "minecraft:overworld".equals(dim)
                ? ZainWorldChronicle.LocationCategory.MAIN_BASE
                : ZainWorldChronicle.LocationCategory.SECONDARY_BASE,
            dim,
            imm.toShortString(),
            -1L,
            "Saved companion home base",
            "unknown", "unknown", "unknown", "none", "active", "none",
            ZainWorldChronicle.VerificationStatus.CONFIRMED
        ));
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
        if (plan != null && plan.getName() != null && !plan.getName().isBlank()) {
            ZainWorldChronicle.ProjectStatus pStatus = plan.isComplete()
                ? ZainWorldChronicle.ProjectStatus.COMPLETED
                : (plan.isApproved()
                    ? ZainWorldChronicle.ProjectStatus.IN_PROGRESS
                    : ZainWorldChronicle.ProjectStatus.PLANNED);
            chronicle.upsertProject(new ZainWorldChronicle.ProjectRecord(
                plan.getName(),
                "BuildPlan (" + plan.getSteps().size() + " blocks)",
                pStatus,
                -1L,
                plan.getDimensionId(),
                plan.getOrigin().toShortString(),
                plan.toMaterialSummary(),
                "tracked in bag/chests",
                plan.getCurrentIndex() + "/" + plan.getSteps().size() + " blocks",
                Math.max(0, plan.getSteps().size() - plan.getCurrentIndex()) + " blocks remaining",
                "none",
                plan.isComplete() ? "Completed" : (plan.isApproved() ? "Approved & active" : "Awaiting owner approval"),
                plan.isComplete() ? "None" : (plan.isApproved() ? "Continue placement" : "Approve build")
            ));
        }
        setDirty();
    }

    public Map<String, String> getBuildMaterialCorrections() {
        return Collections.unmodifiableMap(buildMaterialCorrections);
    }

    public void recordBuiltBlock(BlockPos pos, String blockId) {
        long key = pos.asLong();
        recentBuiltBlocks.put(key, blockId);
        while (recentBuiltBlocks.size() > 200) {
            Long oldest = recentBuiltBlocks.keySet().iterator().next();
            recentBuiltBlocks.remove(oldest);
        }
        permanentPlacedBlocks.add(key);
        if (activeBuildPlan != null) {
            String dim = activeBuildPlan.getDimensionId();
            ProtectedStructure active = findOrCreateActiveStructureRecord(activeBuildPlan, dim);
            active.placedBlocks.add(key);
        }
        setDirty();
    }

    public ProtectedStructure findOrCreateActiveStructureRecord(BuildPlan plan, String dimId) {
        String dim = dimId == null || dimId.isBlank() ? "minecraft:overworld" : dimId;
        String id = plan.getName().toLowerCase().replaceAll("[^a-z0-9]+", "_")
            + "@" + plan.getOrigin().getX() + "_" + plan.getOrigin().getY() + "_" + plan.getOrigin().getZ();
        for (ProtectedStructure s : protectedStructures) {
            if (s.id.equals(id) && s.dimensionId.equals(dim)) return s;
        }
        int minX = plan.getOrigin().getX(), maxX = minX;
        int minY = plan.getOrigin().getY(), maxY = minY;
        int minZ = plan.getOrigin().getZ(), maxZ = minZ;
        for (com.zainai.building.BuildStep st : plan.getSteps()) {
            int wx = plan.getOrigin().getX() + st.getDx();
            int wy = plan.getOrigin().getY() + st.getDy();
            int wz = plan.getOrigin().getZ() + st.getDz();
            if (wx < minX) minX = wx; if (wx > maxX) maxX = wx;
            if (wy < minY) minY = wy; if (wy > maxY) maxY = wy;
            if (wz < minZ) minZ = wz; if (wz > maxZ) maxZ = wz;
        }
        ProtectedStructure created = new ProtectedStructure(
            id, plan.getName(), plan.getStructureType(), dim,
            new BlockPos(minX, minY, minZ), new BlockPos(maxX, maxY, maxZ),
            plan.getFoundationY() != 0 ? plan.getFoundationY() : plan.getOrigin().getY(),
            false, true
        );
        protectedStructures.add(created);
        while (protectedStructures.size() > MAX_PROTECTED_STRUCTURES) {
            protectedStructures.remove(0);
        }
        setDirty();
        return created;
    }

    public void finalizeProtectedStructure(BuildPlan plan, String dimId) {
        if (plan == null) return;
        ProtectedStructure s = findOrCreateActiveStructureRecord(plan, dimId);
        s.completed = true;
        s.protectedFlag = true;
        setDirty();
    }

    public boolean isProtectedBlock(String dimId, BlockPos pos) {
        if (pos == null) return false;
        long key = pos.asLong();
        if (permanentPlacedBlocks.contains(key)) return true;
        String dim = dimId == null || dimId.isBlank() ? "minecraft:overworld" : dimId;
        for (ProtectedStructure s : protectedStructures) {
            if (s.containsBlock(dim, pos)) return true;
        }
        return false;
    }

    /** Returns true if a block MUST NOT be broken (protects all completed builds; only allows editing the active unfinished build). */
    public boolean isProtectedFromBreaking(String dimId, BlockPos pos, BuildPlan currentActivePlan) {
        if (pos == null) return false;
        String dim = dimId == null || dimId.isBlank() ? "minecraft:overworld" : dimId;
        for (ProtectedStructure s : protectedStructures) {
            if (!s.protectedFlag || !s.dimensionId.equals(dim)) continue;
            if (s.completed && (s.placedBlocks.contains(pos.asLong()) || s.containsBounds(dim, pos))) {
                return true;
            }
            if (!s.completed && s.placedBlocks.contains(pos.asLong())) {
                if (currentActivePlan == null) return true;
                String activeId = currentActivePlan.getName().toLowerCase().replaceAll("[^a-z0-9]+", "_")
                    + "@" + currentActivePlan.getOrigin().getX() + "_" + currentActivePlan.getOrigin().getY() + "_" + currentActivePlan.getOrigin().getZ();
                if (!s.id.equals(activeId)) return true;
            }
        }
        for (com.zainai.area.SavedAreaPreset preset : areaPresets) {
            if (preset.isProtected() && preset.contains(dim, pos)) {
                return true;
            }
        }
        return permanentPlacedBlocks.contains(pos.asLong()) && (currentActivePlan == null);
    }

    public List<ProtectedStructure> getProtectedStructures() {
        return Collections.unmodifiableList(protectedStructures);
    }

    public boolean removeProtectionByName(String name) {
        if (name == null || name.isBlank()) return false;
        String target = name.trim().toLowerCase();
        boolean removed = false;
        for (ProtectedStructure s : protectedStructures) {
            if (s.name.toLowerCase().contains(target) && s.protectedFlag) {
                s.protectedFlag = false;
                permanentPlacedBlocks.removeAll(s.placedBlocks);
                removed = true;
            }
        }
        if (removed) setDirty();
        return removed;
    }

    // ---- Builder Wand Area Selection & Task Protection Helpers ----

    public com.zainai.area.AreaSelection getAreaSelection(UUID playerId) {
        return playerId == null ? null : areaSelections.get(playerId);
    }

    public com.zainai.area.AreaSelection getOrCreateAreaSelection(UUID playerId, String dimId) {
        com.zainai.area.AreaSelection sel = areaSelections.get(playerId);
        if (sel == null) {
            sel = new com.zainai.area.AreaSelection(dimId, null, null);
            areaSelections.put(playerId, sel);
        }
        return sel;
    }

    public void setAreaSelection(UUID playerId, com.zainai.area.AreaSelection selection) {
        if (playerId == null) return;
        if (selection == null || !selection.hasAnyPos()) {
            areaSelections.remove(playerId);
        } else {
            areaSelections.put(playerId, selection.copy());
        }
        setDirty();
    }

    public void clearAreaSelection(UUID playerId) {
        if (playerId != null) {
            boolean changed = areaSelections.remove(playerId) != null;
            changed |= activeAreaPresetNames.remove(playerId) != null;
            if (changed) setDirty();
        }
    }

    public String getActiveAreaPresetName(UUID playerId) {
        return playerId == null ? "" : activeAreaPresetNames.getOrDefault(playerId, "");
    }

    public void setActiveAreaPresetName(UUID playerId, String presetName) {
        if (playerId == null) return;
        if (presetName == null || presetName.isBlank()) {
            if (activeAreaPresetNames.remove(playerId) != null) setDirty();
        } else {
            activeAreaPresetNames.put(playerId, presetName.trim());
            setDirty();
        }
    }

    public List<com.zainai.area.SavedAreaPreset> getAreaPresets() {
        return Collections.unmodifiableList(areaPresets);
    }

    public com.zainai.area.SavedAreaPreset findAreaPresetExact(String name) {
        if (name == null || name.isBlank()) return null;
        String key = com.zainai.area.SavedAreaPreset.normalizeKey(name);
        for (com.zainai.area.SavedAreaPreset p : areaPresets) {
            if (com.zainai.area.SavedAreaPreset.normalizeKey(p.getName()).equals(key)) {
                return p;
            }
        }
        return null;
    }

    /**
     * Finds saved areas matching a query: returns exact match alone if present,
     * otherwise all substring/normalized matches so Zain never guesses ambiguously.
     */
    public List<com.zainai.area.SavedAreaPreset> findAreaPresetsMatching(String query) {
        if (query == null || query.isBlank()) return Collections.emptyList();
        String key = com.zainai.area.SavedAreaPreset.normalizeKey(query);
        if (key.isEmpty()) return Collections.emptyList();
        com.zainai.area.SavedAreaPreset exact = findAreaPresetExact(query);
        if (exact != null) return Collections.singletonList(exact);
        List<com.zainai.area.SavedAreaPreset> matches = new ArrayList<>();
        for (com.zainai.area.SavedAreaPreset p : areaPresets) {
            String pKey = com.zainai.area.SavedAreaPreset.normalizeKey(p.getName());
            if (pKey.contains(key) || (pKey.length() >= 3 && key.contains(pKey))) {
                matches.add(p);
            }
        }
        return matches;
    }

    public boolean putAreaPreset(com.zainai.area.SavedAreaPreset preset) {
        if (preset == null) return false;
        for (int i = 0; i < areaPresets.size(); i++) {
            if (areaPresets.get(i).getId().equals(preset.getId())) {
                areaPresets.set(i, preset);
                setDirty();
                return true;
            }
        }
        if (areaPresets.size() >= MAX_AREA_PRESETS) {
            return false;
        }
        areaPresets.add(preset);
        setDirty();
        return true;
    }

    public boolean removeAreaPreset(String id) {
        if (id == null || id.isBlank()) return false;
        boolean removed = areaPresets.removeIf(p -> p.getId().equals(id));
        if (removed) {
            setDirty();
        }
        return removed;
    }

    public List<com.zainai.area.SavedAreaPreset> findOverlappingPresets(com.zainai.area.AreaSelection sel, String excludeId) {
        List<com.zainai.area.SavedAreaPreset> overlaps = new ArrayList<>();
        if (sel == null || !sel.isComplete()) return overlaps;
        for (com.zainai.area.SavedAreaPreset p : areaPresets) {
            if (excludeId != null && excludeId.equals(p.getId())) continue;
            if (p.intersectsBox(sel.getDimensionId(), sel.getMinPos(), sel.getMaxPos())) {
                overlaps.add(p);
            }
        }
        return overlaps;
    }

    public com.zainai.area.AreaTask getActiveAreaTask() {
        return activeAreaTask;
    }

    public void setActiveAreaTask(com.zainai.area.AreaTask task) {
        this.activeAreaTask = task;
        setDirty();
    }

    public int getAreaUndoCount() { return areaUndoHistory.size(); }

    public com.zainai.area.AreaUndoRecord peekAreaUndo() {
        return areaUndoHistory.isEmpty() ? null : areaUndoHistory.get(areaUndoHistory.size() - 1);
    }

    public void pushAreaUndo(com.zainai.area.AreaUndoRecord record) {
        if (record == null || record.isEmpty()) return;
        areaUndoHistory.add(record);
        while (areaUndoHistory.size() > MAX_AREA_UNDO) {
            areaUndoHistory.remove(0);
        }
        setDirty();
    }

    public com.zainai.area.AreaUndoRecord popAreaUndo() {
        if (areaUndoHistory.isEmpty()) return null;
        com.zainai.area.AreaUndoRecord rec = areaUndoHistory.remove(areaUndoHistory.size() - 1);
        setDirty();
        return rec;
    }

    public List<com.zainai.area.AreaTask> getQueuedAreaTasks() {
        return Collections.unmodifiableList(areaTaskQueue);
    }

    public int getAreaTaskQueueCount() { return areaTaskQueue.size(); }

    public boolean enqueueAreaTask(com.zainai.area.AreaTask task) {
        if (task == null || areaTaskQueue.size() >= MAX_AREA_QUEUE) return false;
        areaTaskQueue.add(task);
        setDirty();
        return true;
    }

    public com.zainai.area.AreaTask pollNextQueuedAreaTask() {
        if (areaTaskQueue.isEmpty()) return null;
        com.zainai.area.AreaTask next = areaTaskQueue.remove(0);
        setDirty();
        return next;
    }

    public int clearAreaTaskQueue() {
        int n = areaTaskQueue.size();
        if (n > 0) {
            areaTaskQueue.clear();
            setDirty();
        }
        return n;
    }

    public com.zainai.area.AreaClipboard getAreaClipboard() { return areaClipboard; }

    public void setAreaClipboard(com.zainai.area.AreaClipboard clipboard) {
        this.areaClipboard = clipboard;
        setDirty();
    }

    public List<String> findProtectedStructuresInSelection(String dimId, com.zainai.area.AreaSelection sel) {
        List<String> names = new ArrayList<>();
        if (sel == null || !sel.isComplete()) return names;
        String dim = dimId == null || dimId.isBlank() ? "minecraft:overworld" : dimId;
        for (ProtectedStructure s : protectedStructures) {
            if (!s.protectedFlag || !s.dimensionId.equals(dim)) continue;
            if (sel.intersectsBox(dim, s.minPos, s.maxPos)) {
                if (!names.contains(s.name)) names.add(s.name);
            }
        }
        for (com.zainai.area.SavedAreaPreset p : areaPresets) {
            if (!p.isProtected() || !p.getDimensionId().equals(dim)) continue;
            if (sel.intersectsBox(dim, p.getMinPos(), p.getMaxPos())) {
                String label = p.getName() + " (Saved Area)";
                if (!names.contains(label)) names.add(label);
            }
        }
        return names;
    }

    public boolean isProtectedFromAreaEdit(String dimId, BlockPos pos) {
        return isProtectedFromBreaking(dimId, pos, null);
    }

    public ProtectedStructure markOwnerProtectedRegion(String name, com.zainai.area.AreaSelection sel) {
        if (sel == null || !sel.isComplete()) return null;
        String safeName = (name == null || name.isBlank()) ? "Owner Region" : name.trim();
        String id = "owner_" + safeName.toLowerCase().replaceAll("[^a-z0-9]+", "_")
            + "@" + sel.getMinX() + "_" + sel.getMinY() + "_" + sel.getMinZ();
        for (ProtectedStructure existing : protectedStructures) {
            if (existing.id.equals(id) && existing.dimensionId.equals(sel.getDimensionId())) {
                existing.completed = true;
                existing.protectedFlag = true;
                setDirty();
                return existing;
            }
        }
        ProtectedStructure created = new ProtectedStructure(
            id, safeName, "owner_region", sel.getDimensionId(),
            sel.getMinPos(), sel.getMaxPos(), sel.getMinY(), true, true
        );
        protectedStructures.add(created);
        while (protectedStructures.size() > MAX_PROTECTED_STRUCTURES) {
            protectedStructures.remove(0);
        }
        setDirty();
        return created;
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
        if (!areaPresets.isEmpty()) {
            sb.append(" | Saved areas (").append(areaPresets.size()).append("): ");
            int limit = Math.min(8, areaPresets.size());
            for (int i = 0; i < limit; i++) {
                if (i > 0) sb.append(", ");
                com.zainai.area.SavedAreaPreset ap = areaPresets.get(i);
                sb.append(ap.getName()).append(ap.isProtected() ? "[P]" : "");
            }
        }
        if (activeAreaTask != null) {
            sb.append(" | Area task: ").append(activeAreaTask.getShortTaskTitle())
              .append(" (").append(activeAreaTask.getStatus().name()).append(")");
        }
        if (!areaTaskQueue.isEmpty()) {
            sb.append(" | Queued area tasks: ").append(areaTaskQueue.size());
        }
        if (!promises.isEmpty()) {
            sb.append(" | Promise: ").append(promises.get(promises.size() - 1));
        }
        if (!recentMistakes.isEmpty()) {
            sb.append(" | Lesson: ").append(recentMistakes.get(recentMistakes.size() - 1));
        }
        if (combatExperience.getTotalAttacks() > 0 || combatExperience.getTotalClutchesSaved() > 0) {
            sb.append(" | Combat: ").append(combatExperience.toCompactSummary());
        }
        if (escapeActive) {
            sb.append(" | Escaping pit (").append(escapeStrategy).append(" -> Y=").append(escapeGoalY).append(")");
        }
        sb.append(" | TPA: ").append(tpaEnabled ? "ON" : "OFF");
        if (!pendingTpaDirection.isEmpty()) {
            sb.append(" (pending ").append(pendingTpaDirection).append(")");
        }
        if (lastKnownOwnerPos != null) {
            sb.append(" | Last owner pos: ").append(lastKnownOwnerPos.toShortString())
              .append(" [").append(lastKnownOwnerDim).append("]");
        }
        if (!sharedObjectiveTitle.isEmpty()) {
            sb.append(" | Shared objective: ").append(sharedObjectiveTitle)
              .append(" (").append(sharedObjectiveDoneCount).append("/").append(sharedObjectiveSteps.size()).append(")");
        }
        sb.append(" | Brain2: ").append(com.zainai.brain.ZainBrainCore.buildPromptContext(this));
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
        chronicle.upsertStorage(new ZainWorldChronicle.StorageRecord(
            "Chest [" + key + "] @ " + imm.toShortString(),
            mapToChronicleStorageCategory(key),
            "recorded",
            imm.toShortString(),
            storageSummaries.getOrDefault(imm.asLong(), "Contents not yet scanned"),
            storageSummaries.containsKey(imm.asLong())
                ? ZainWorldChronicle.VerificationStatus.CONFIRMED
                : ZainWorldChronicle.VerificationStatus.UNCONFIRMED,
            -1L
        ));
        setDirty();
    }

    private static ZainWorldChronicle.StorageCategory mapToChronicleStorageCategory(String key) {
        if (key == null) return ZainWorldChronicle.StorageCategory.MAIN_STORAGE;
        String k = key.toLowerCase(java.util.Locale.ROOT);
        if (k.contains("food") || k.contains("farm") || k.contains("crop")) return ZainWorldChronicle.StorageCategory.FOOD_STORAGE;
        if (k.contains("build") || k.contains("wood") || k.contains("stone")) return ZainWorldChronicle.StorageCategory.BUILDING_MATERIALS;
        if (k.contains("mine") || k.contains("ore") || k.contains("iron") || k.contains("coal")) return ZainWorldChronicle.StorageCategory.MINING_RESOURCES;
        if (k.contains("weapon") || k.contains("armor") || k.contains("armour")) return ZainWorldChronicle.StorageCategory.WEAPONS_ARMOUR;
        if (k.contains("tool")) return ZainWorldChronicle.StorageCategory.TOOLS;
        if (k.contains("redstone")) return ZainWorldChronicle.StorageCategory.REDSTONE_COMPONENTS;
        if (k.contains("nether")) return ZainWorldChronicle.StorageCategory.NETHER_RESOURCES;
        if (k.contains("end")) return ZainWorldChronicle.StorageCategory.END_RESOURCES;
        if (k.contains("rare") || k.contains("diamond")) return ZainWorldChronicle.StorageCategory.RARE_ITEMS;
        if (k.contains("enchant") || k.contains("book")) return ZainWorldChronicle.StorageCategory.ENCHANTED_BOOKS;
        if (k.contains("drop") || k.contains("mob")) return ZainWorldChronicle.StorageCategory.MOB_DROPS;
        return ZainWorldChronicle.StorageCategory.MAIN_STORAGE;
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
        chronicle.upsertStorage(new ZainWorldChronicle.StorageRecord(
            "Chest @ " + pos.toShortString(),
            ZainWorldChronicle.StorageCategory.MAIN_STORAGE,
            "recorded",
            pos.toShortString(),
            summary.isBlank() ? "Empty" : summary,
            ZainWorldChronicle.VerificationStatus.CONFIRMED,
            -1L
        ));
        setDirty();
    }

    public String getStorageSummary(BlockPos pos) {
        return pos == null ? "" : storageSummaries.getOrDefault(pos.asLong(), "");
    }

    public void removeStorageAt(BlockPos pos) {
        if (pos == null) return;
        boolean changed = storageSummaries.remove(pos.asLong()) != null;
        changed |= storageItemCounts.remove(pos.asLong()) != null;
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
        if (changed) {
            storageDirty = true;
            setDirty();
        }
    }

    public void recordStorageItemCounts(BlockPos pos, Map<String, Integer> counts) {
        if (pos == null) return;
        if (counts == null || counts.isEmpty()) {
            storageItemCounts.remove(pos.asLong());
        } else {
            storageItemCounts.put(pos.asLong(), new LinkedHashMap<>(counts));
            StringBuilder sb = new StringBuilder();
            int shown = 0;
            for (Map.Entry<String, Integer> e : counts.entrySet()) {
                if (shown >= 6) {
                    sb.append("...");
                    break;
                }
                if (!sb.isEmpty()) sb.append(", ");
                sb.append(e.getValue()).append("x ").append(e.getKey().replace("minecraft:", ""));
                shown++;
            }
            chronicle.upsertStorage(new ZainWorldChronicle.StorageRecord(
                "Chest @ " + pos.toShortString(),
                ZainWorldChronicle.StorageCategory.MAIN_STORAGE,
                "recorded",
                pos.toShortString(),
                sb.toString(),
                ZainWorldChronicle.VerificationStatus.CONFIRMED,
                -1L
            ));
        }
        setDirty();
    }

    public Map<String, Integer> getStorageItemCounts(BlockPos pos) {
        if (pos == null) return Collections.emptyMap();
        Map<String, Integer> map = storageItemCounts.get(pos.asLong());
        return map == null ? Collections.emptyMap() : Collections.unmodifiableMap(map);
    }

    public Map<Long, Map<String, Integer>> getAllStorageItemCounts() {
        return Collections.unmodifiableMap(storageItemCounts);
    }

    public java.util.Set<BlockPos> getAllUniqueIndexedChests() {
        java.util.Set<BlockPos> unique = new java.util.LinkedHashSet<>();
        for (List<BlockPos> list : storageLocationsMulti.values()) {
            unique.addAll(list);
        }
        unique.addAll(storageLocations.values());
        for (Long l : storageItemCounts.keySet()) {
            unique.add(BlockPos.of(l));
        }
        return unique;
    }

    public boolean isStorageDirty() { return storageDirty; }
    public void markStorageDirty() { this.storageDirty = true; }
    public void markStorageAudited(long nowMs) {
        this.storageDirty = false;
        this.lastStorageAuditMs = nowMs;
    }
    public long getLastStorageAuditMs() { return lastStorageAuditMs; }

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

    // ---- Chat Verbosity, Progression & Gear Share Mode Preferences ----

    public String getChatVerbosity() {
        String raw = (chatVerbosity == null || chatVerbosity.isBlank())
            ? com.zainai.config.ZainConfig.COMMON.chatVerbosity.get()
            : chatVerbosity;
        return normalizeChatVerbosity(raw);
    }

    public void setChatVerbosity(String mode) {
        this.chatVerbosity = normalizeChatVerbosity(mode);
        setDirty();
    }

    public static String normalizeChatVerbosity(String raw) {
        if (raw == null) return "balanced";
        return switch (raw.trim().toLowerCase()) {
            case "quiet", "low" -> "quiet";
            case "expressive", "high", "chatty" -> "expressive";
            case "minimal", "silent", "critical" -> "minimal";
            default -> "balanced";
        };
    }

    public String getProgressionMode() {
        String raw = (progressionMode == null || progressionMode.isBlank())
            ? com.zainai.config.ZainConfig.COMMON.progressionMode.get()
            : progressionMode;
        return normalizeProgressionMode(raw);
    }

    public void setProgressionMode(String mode) {
        this.progressionMode = normalizeProgressionMode(mode);
        setDirty();
    }

    public static String normalizeProgressionMode(String raw) {
        if (raw == null) return "ask";
        return switch (raw.trim().toLowerCase()) {
            case "auto", "autonomous", "full" -> "auto";
            case "command", "manual", "cmd" -> "command";
            case "overworld", "ow", "stay" -> "overworld";
            default -> "ask";
        };
    }

    public String getGearShareMode() {
        String raw = (gearShareMode == null || gearShareMode.isBlank())
            ? com.zainai.config.ZainConfig.COMMON.gearShareMode.get()
            : gearShareMode;
        return normalizeGearShareMode(raw);
    }

    public void setGearShareMode(String mode) {
        this.gearShareMode = normalizeGearShareMode(mode);
        setDirty();
    }

    public static String normalizeGearShareMode(String raw) {
        if (raw == null) return "upgrade_and_share";
        return switch (raw.trim().toLowerCase()) {
            case "ask_rare", "ask" -> "ask_rare";
            case "spare_player", "share", "match" -> "spare_player";
            case "player_first", "save", "player" -> "player_first";
            default -> "upgrade_and_share";
        };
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

        CompoundTag storeCountsTag = new CompoundTag();
        for (Map.Entry<Long, Map<String, Integer>> e : storageItemCounts.entrySet()) {
            CompoundTag itemTag = new CompoundTag();
            for (Map.Entry<String, Integer> ie : e.getValue().entrySet()) {
                itemTag.putInt(ie.getKey(), ie.getValue());
            }
            storeCountsTag.put(Long.toString(e.getKey()), itemTag);
        }
        tag.put("StorageItemCounts", storeCountsTag);

        ListTag protList = new ListTag();
        for (ProtectedStructure s : protectedStructures) {
            CompoundTag st = new CompoundTag();
            st.putString("Id", s.id);
            st.putString("Name", s.name);
            st.putString("Type", s.structureType);
            st.putString("Dim", s.dimensionId);
            st.putLong("Min", s.minPos.asLong());
            st.putLong("Max", s.maxPos.asLong());
            st.putInt("FoundationY", s.foundationY);
            st.putBoolean("Completed", s.completed);
            st.putBoolean("Protected", s.protectedFlag);
            long[] blockArr = new long[s.placedBlocks.size()];
            int idx = 0;
            for (Long bp : s.placedBlocks) blockArr[idx++] = bp;
            st.putLongArray("Blocks", blockArr);
            protList.add(st);
        }
        tag.put("ProtectedStructures", protList);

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
        if (!areaSelections.isEmpty()) {
            ListTag selList = new ListTag();
            for (Map.Entry<UUID, com.zainai.area.AreaSelection> e : areaSelections.entrySet()) {
                if (e.getValue() == null || !e.getValue().hasAnyPos()) continue;
                CompoundTag st = e.getValue().toTag();
                st.putUUID("Player", e.getKey());
                selList.add(st);
            }
            tag.put("AreaSelections", selList);
        }
        if (!activeAreaPresetNames.isEmpty()) {
            ListTag apList = new ListTag();
            for (Map.Entry<UUID, String> e : activeAreaPresetNames.entrySet()) {
                if (e.getValue() == null || e.getValue().isBlank()) continue;
                CompoundTag at = new CompoundTag();
                at.putUUID("Player", e.getKey());
                at.putString("Name", e.getValue());
                apList.add(at);
            }
            tag.put("ActiveAreaPresetNames", apList);
        }
        if (!areaPresets.isEmpty()) {
            ListTag presetList = new ListTag();
            for (com.zainai.area.SavedAreaPreset p : areaPresets) {
                presetList.add(p.toTag());
            }
            tag.put("AreaPresets", presetList);
        }
        if (activeAreaTask != null) {
            tag.put("ActiveAreaTask", activeAreaTask.toTag());
        }
        if (!areaUndoHistory.isEmpty()) {
            ListTag undoList = new ListTag();
            for (com.zainai.area.AreaUndoRecord r : areaUndoHistory) {
                undoList.add(r.toTag());
            }
            tag.put("AreaUndoHistory", undoList);
        }
        if (!areaTaskQueue.isEmpty()) {
            ListTag qList = new ListTag();
            for (com.zainai.area.AreaTask qt : areaTaskQueue) {
                qList.add(qt.toTag());
            }
            tag.put("AreaTaskQueue", qList);
        }
        if (areaClipboard != null && !areaClipboard.isEmpty()) {
            tag.put("AreaClipboard", areaClipboard.toTag());
        }
        tag.put("CombatExperience", combatExperience.toTag());
        tag.putBoolean("EscapeActive", escapeActive);
        tag.putString("EscapeStrategy", escapeStrategy == null ? "NONE" : escapeStrategy);
        if (escapeOriginPos != null) tag.putLong("EscapeOriginPos", escapeOriginPos.asLong());
        tag.putInt("EscapeGoalY", escapeGoalY);
        tag.putString("EscapeDir", escapeDirection == null ? "NORTH" : escapeDirection);
        tag.putString("EscapeResumeState", escapeResumeState == null ? "FOLLOW" : escapeResumeState);
        tag.putString("EscapeResumeTask", escapeResumeTask == null ? "" : escapeResumeTask);
        tag.putInt("EscapeBlocksUsed", escapeBlocksUsed);
        tag.putInt("EscapeFailures", escapeFailures);
        tag.putString("LastEscapeSummary", lastEscapeSummary == null ? "" : lastEscapeSummary);
        if (!trapAvoidSpots.isEmpty()) {
            long[] trapArr = new long[trapAvoidSpots.size()];
            for (int i = 0; i < trapAvoidSpots.size(); i++) trapArr[i] = trapAvoidSpots.get(i).asLong();
            tag.putLongArray("TrapAvoidSpots", trapArr);
        }
        if (zainTabUuid != null) tag.putUUID("ZainTabUuid", zainTabUuid);
        tag.putString("ZainDisplayName", sanitizeTabName(zainDisplayName));
        tag.putBoolean("TpaEnabled", tpaEnabled);
        tag.putBoolean("AutoAcceptTpa", autoAcceptTpa);
        if (lastKnownOwnerPos != null) tag.putLong("LastKnownOwnerPos", lastKnownOwnerPos.asLong());
        tag.putString("LastKnownOwnerDim", lastKnownOwnerDim == null ? "minecraft:overworld" : lastKnownOwnerDim);
        tag.putString("TpaPreTaskState", tpaPreTaskState == null ? "" : tpaPreTaskState);
        tag.putString("TpaPreTaskLabel", tpaPreTaskLabel == null ? "" : tpaPreTaskLabel);
        tag.putLong("LastZainAutoTpaMs", lastZainAutoTpaMs);
        tag.putLong("LastOwnerTpaRequestMs", lastOwnerTpaRequestMs);
        tag.putLong("LastZainTpaRequestMs", lastZainTpaRequestMs);
        tag.putString("PendingTpaDir", pendingTpaDirection == null ? "" : pendingTpaDirection);
        if (pendingTpaRequesterUuid != null) tag.putUUID("PendingTpaReqUuid", pendingTpaRequesterUuid);
        tag.putString("PendingTpaReqName", pendingTpaRequesterName == null ? "" : pendingTpaRequesterName);
        tag.putString("PendingTpaTargetDim", pendingTpaTargetDim == null ? "minecraft:overworld" : pendingTpaTargetDim);
        if (pendingTpaTargetPos != null) tag.putLong("PendingTpaTargetPos", pendingTpaTargetPos.asLong());
        tag.putLong("PendingTpaExpiresMs", pendingTpaExpiresMs);
        tag.putString("SharedObjTitle", sharedObjectiveTitle == null ? "" : sharedObjectiveTitle);
        tag.putInt("SharedObjDone", sharedObjectiveDoneCount);
        ListTag objStepList = new ListTag();
        for (String step : sharedObjectiveSteps) {
            CompoundTag st = new CompoundTag();
            st.putString("Text", step);
            objStepList.add(st);
        }
        tag.put("SharedObjSteps", objStepList);
        tag.putString("LastDecisionReason", lastDecisionReason == null ? "" : lastDecisionReason);
        tag.putLong("LastProactiveNoteMs", lastProactiveNoteMs);

        // ZAIN BRAIN 2.0 Persistence
        tag.putString("B2Personality", personalityProfile == null ? "" : personalityProfile);
        tag.putBoolean("B2Paused", autonomyPaused);
        if (personalHomePos != null) {
            tag.putLong("B2PersonalHomePos", personalHomePos.asLong());
            tag.putString("B2PersonalHomeDim", personalHomeDim == null ? "minecraft:overworld" : personalHomeDim);
        }
        tag.putInt("B2TaskDone", completedTaskCount);
        tag.putInt("B2TaskFail", failedTaskCount);
        tag.putInt("B2TaskSeq", nextTaskSeq);
        tag.putLong("B2LastGoalDay", lastAutonomousGoalDay);

        ListTag wpList = new ListTag();
        for (com.zainai.brain.ZainBrainCore.NamedLocation wp : waypoints) wpList.add(wp.toTag());
        tag.put("B2Waypoints", wpList);

        ListTag journalList = new ListTag();
        for (com.zainai.brain.ZainBrainCore.JournalEntry je : adventureJournal) journalList.add(je.toTag());
        tag.put("B2Journal", journalList);

        ListTag taskList = new ListTag();
        for (com.zainai.brain.ZainBrainCore.BrainTask bt : brainTasks) taskList.add(bt.toTag());
        tag.put("B2Tasks", taskList);

        ListTag dangerList = new ListTag();
        for (com.zainai.brain.ZainBrainCore.NamedLocation dl : dangerLocations) dangerList.add(dl.toTag());
        tag.put("B2Dangers", dangerList);

        // EXPANSION 3.0 Save
        tag.put("E3Expedition", expeditionState.toTag());
        tag.put("E3Death", detailedDeathRecord.toTag());
        tag.putInt("E3Trades", totalTradesCompleted);
        tag.putString("E3LastTrade", lastTradeSummary == null ? "" : lastTradeSummary);
        tag.putString("E3LastStorage", lastStorageAction == null ? "" : lastStorageAction);
        tag.putString("E3LastTrading", lastTradingAction == null ? "" : lastTradingAction);
        CompoundTag portalTag = new CompoundTag();
        for (Map.Entry<String, BlockPos> pe : portalPositions.entrySet()) {
            portalTag.putLong(pe.getKey(), pe.getValue().asLong());
        }
        tag.put("E3Portals", portalTag);
        ListTag treasureList = new ListTag();
        for (com.zainai.expansion.ZainTreasureHunter.TreasureSite ts : treasureSites) treasureList.add(ts.toTag());
        tag.put("E3Treasure", treasureList);
        ListTag teamList = new ListTag();
        for (com.zainai.expansion.ZainMultiplayerTeamManager.TeamMember tm : teamMembers) teamList.add(tm.toTag());
        tag.put("E3Team", teamList);
        ListTag villagerList = new ListTag();
        for (VillagerMemoryRecord vm : villagerMemories) villagerList.add(vm.toTag());
        tag.put("E3Villagers", villagerList);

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
        if (chatVerbosity != null && !chatVerbosity.isBlank()) tag.putString("ChatVerbosity", chatVerbosity);
        if (progressionMode != null && !progressionMode.isBlank()) tag.putString("ProgressionMode", progressionMode);
        if (gearShareMode != null && !gearShareMode.isBlank()) tag.putString("GearShareMode", gearShareMode);
        ListTag cmList = new ListTag();
        for (int i = 0; i < cognitiveMethods.size() && i < MAX_COG_METHODS; i++) {
            cmList.add(cognitiveMethods.get(i).copy());
        }
        tag.put("CogMethods", cmList);
        ListTag cqList = new ListTag();
        for (int i = 0; i < cognitiveQuality.size() && i < MAX_COG_QUALITY; i++) {
            cqList.add(cognitiveQuality.get(i).copy());
        }
        tag.put("CogQuality", cqList);
        CompoundTag cfTag = new CompoundTag();
        int cfCount = 0;
        for (Map.Entry<String, Integer> e : cognitiveFailures.entrySet()) {
            if (cfCount++ >= MAX_COG_FAILURES) break;
            cfTag.putInt(e.getKey(), e.getValue());
        }
        tag.put("CogFailures", cfTag);
        CompoundTag ccTag = new CompoundTag();
        int ccCount = 0;
        for (Map.Entry<String, Long> e : cognitiveCooldowns.entrySet()) {
            if (ccCount++ >= MAX_COG_FAILURES) break;
            ccTag.putLong(e.getKey(), e.getValue());
        }
        tag.put("CogCooldowns", ccTag);
        if (validatedAiPlanJson != null && !validatedAiPlanJson.isBlank()) {
            tag.putString("ValidatedAiPlanJson", validatedAiPlanJson);
            tag.putLong("ValidatedAiPlanMs", validatedAiPlanMs);
        }
        tag.put("WorldChronicle", chronicle.toTag());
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
        if (tag.contains("StorageItemCounts", Tag.TAG_COMPOUND)) {
            CompoundTag storeCountsTag = tag.getCompound("StorageItemCounts");
            for (String key : storeCountsTag.getAllKeys()) {
                try {
                    long posLong = Long.parseLong(key);
                    CompoundTag itemTag = storeCountsTag.getCompound(key);
                    Map<String, Integer> map = new LinkedHashMap<>();
                    for (String itemId : itemTag.getAllKeys()) {
                        int val = itemTag.getInt(itemId);
                        if (val > 0) map.put(itemId, val);
                    }
                    if (!map.isEmpty()) data.storageItemCounts.put(posLong, map);
                } catch (NumberFormatException ignored) {}
            }
        }
        if (tag.contains("ProtectedStructures", Tag.TAG_LIST)) {
            ListTag protList = tag.getList("ProtectedStructures", Tag.TAG_COMPOUND);
            for (int i = 0; i < protList.size(); i++) {
                CompoundTag st = protList.getCompound(i);
                ProtectedStructure ps = new ProtectedStructure(
                    st.getString("Id"),
                    st.getString("Name"),
                    st.getString("Type"),
                    st.getString("Dim"),
                    BlockPos.of(st.getLong("Min")),
                    BlockPos.of(st.getLong("Max")),
                    st.getInt("FoundationY"),
                    st.getBoolean("Completed"),
                    !st.contains("Protected") || st.getBoolean("Protected")
                );
                for (long bp : st.getLongArray("Blocks")) {
                    ps.placedBlocks.add(bp);
                    if (ps.protectedFlag) data.permanentPlacedBlocks.add(bp);
                }
                data.protectedStructures.add(ps);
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
        if (tag.contains("ChatVerbosity")) data.chatVerbosity = normalizeChatVerbosity(tag.getString("ChatVerbosity"));
        if (tag.contains("ProgressionMode")) data.progressionMode = normalizeProgressionMode(tag.getString("ProgressionMode"));
        if (tag.contains("GearShareMode")) data.gearShareMode = normalizeGearShareMode(tag.getString("GearShareMode"));
        if (tag.contains("AreaSelections", Tag.TAG_LIST)) {
            ListTag selList = tag.getList("AreaSelections", Tag.TAG_COMPOUND);
            for (int i = 0; i < selList.size(); i++) {
                CompoundTag st = selList.getCompound(i);
                if (!st.hasUUID("Player")) continue;
                UUID pid = st.getUUID("Player");
                com.zainai.area.AreaSelection sel = com.zainai.area.AreaSelection.fromTag(st);
                if (sel != null) data.areaSelections.put(pid, sel);
            }
        }
        if (tag.contains("ActiveAreaPresetNames", Tag.TAG_LIST)) {
            ListTag apList = tag.getList("ActiveAreaPresetNames", Tag.TAG_COMPOUND);
            for (int i = 0; i < apList.size(); i++) {
                CompoundTag at = apList.getCompound(i);
                if (!at.hasUUID("Player")) continue;
                String nm = at.getString("Name");
                if (!nm.isBlank()) data.activeAreaPresetNames.put(at.getUUID("Player"), nm);
            }
        }
        if (tag.contains("AreaPresets", Tag.TAG_LIST)) {
            ListTag presetList = tag.getList("AreaPresets", Tag.TAG_COMPOUND);
            for (int i = 0; i < presetList.size(); i++) {
                com.zainai.area.SavedAreaPreset p = com.zainai.area.SavedAreaPreset.fromTag(presetList.getCompound(i));
                if (p != null) data.areaPresets.add(p);
            }
        }
        if (tag.contains("ActiveAreaTask", Tag.TAG_COMPOUND)) {
            data.activeAreaTask = com.zainai.area.AreaTask.fromTag(tag.getCompound("ActiveAreaTask"));
        }
        if (tag.contains("AreaUndoHistory", Tag.TAG_LIST)) {
            ListTag undoList = tag.getList("AreaUndoHistory", Tag.TAG_COMPOUND);
            for (int i = 0; i < undoList.size(); i++) {
                com.zainai.area.AreaUndoRecord r = com.zainai.area.AreaUndoRecord.fromTag(undoList.getCompound(i));
                if (r != null) data.areaUndoHistory.add(r);
            }
        }
        if (tag.contains("AreaTaskQueue", Tag.TAG_LIST)) {
            ListTag qList = tag.getList("AreaTaskQueue", Tag.TAG_COMPOUND);
            for (int i = 0; i < qList.size(); i++) {
                com.zainai.area.AreaTask qt = com.zainai.area.AreaTask.fromTag(qList.getCompound(i));
                if (qt != null) data.areaTaskQueue.add(qt);
            }
        }
        if (tag.contains("AreaClipboard", Tag.TAG_COMPOUND)) {
            data.areaClipboard = com.zainai.area.AreaClipboard.fromTag(tag.getCompound("AreaClipboard"));
        }
        if (tag.contains("CombatExperience", Tag.TAG_COMPOUND)) {
            data.combatExperience.fromTag(tag.getCompound("CombatExperience"));
        }
        data.escapeActive = tag.getBoolean("EscapeActive");
        if (tag.contains("EscapeStrategy")) data.escapeStrategy = tag.getString("EscapeStrategy");
        if (tag.contains("EscapeOriginPos")) data.escapeOriginPos = BlockPos.of(tag.getLong("EscapeOriginPos"));
        data.escapeGoalY = tag.getInt("EscapeGoalY");
        if (tag.contains("EscapeDir")) data.escapeDirection = tag.getString("EscapeDir");
        if (tag.contains("EscapeResumeState")) data.escapeResumeState = tag.getString("EscapeResumeState");
        if (tag.contains("EscapeResumeTask")) data.escapeResumeTask = tag.getString("EscapeResumeTask");
        data.escapeBlocksUsed = Math.max(0, tag.getInt("EscapeBlocksUsed"));
        data.escapeFailures = Math.max(0, tag.getInt("EscapeFailures"));
        if (tag.contains("LastEscapeSummary")) data.lastEscapeSummary = tag.getString("LastEscapeSummary");
        if (tag.contains("TrapAvoidSpots")) {
            for (long l : tag.getLongArray("TrapAvoidSpots")) {
                data.trapAvoidSpots.add(BlockPos.of(l));
            }
        }
        if (tag.hasUUID("ZainTabUuid")) data.zainTabUuid = tag.getUUID("ZainTabUuid");
        if (tag.contains("ZainDisplayName")) data.zainDisplayName = sanitizeTabName(tag.getString("ZainDisplayName"));
        if (tag.contains("TpaEnabled")) data.tpaEnabled = tag.getBoolean("TpaEnabled");
        if (tag.contains("AutoAcceptTpa")) data.autoAcceptTpa = tag.getBoolean("AutoAcceptTpa");
        if (tag.contains("LastKnownOwnerPos")) data.lastKnownOwnerPos = BlockPos.of(tag.getLong("LastKnownOwnerPos"));
        if (tag.contains("LastKnownOwnerDim")) data.lastKnownOwnerDim = tag.getString("LastKnownOwnerDim");
        if (tag.contains("TpaPreTaskState")) data.tpaPreTaskState = tag.getString("TpaPreTaskState");
        if (tag.contains("TpaPreTaskLabel")) data.tpaPreTaskLabel = tag.getString("TpaPreTaskLabel");
        if (tag.contains("LastZainAutoTpaMs")) data.lastZainAutoTpaMs = tag.getLong("LastZainAutoTpaMs");
        if (tag.contains("LastOwnerTpaRequestMs")) data.lastOwnerTpaRequestMs = tag.getLong("LastOwnerTpaRequestMs");
        if (tag.contains("LastZainTpaRequestMs")) data.lastZainTpaRequestMs = tag.getLong("LastZainTpaRequestMs");
        if (tag.contains("PendingTpaDir")) data.pendingTpaDirection = tag.getString("PendingTpaDir");
        if (tag.hasUUID("PendingTpaReqUuid")) data.pendingTpaRequesterUuid = tag.getUUID("PendingTpaReqUuid");
        if (tag.contains("PendingTpaReqName")) data.pendingTpaRequesterName = tag.getString("PendingTpaReqName");
        if (tag.contains("PendingTpaTargetDim")) data.pendingTpaTargetDim = tag.getString("PendingTpaTargetDim");
        if (tag.contains("PendingTpaTargetPos")) data.pendingTpaTargetPos = BlockPos.of(tag.getLong("PendingTpaTargetPos"));
        if (tag.contains("PendingTpaExpiresMs")) data.pendingTpaExpiresMs = tag.getLong("PendingTpaExpiresMs");
        if (tag.contains("SharedObjTitle")) data.sharedObjectiveTitle = tag.getString("SharedObjTitle");
        data.sharedObjectiveDoneCount = Math.max(0, tag.getInt("SharedObjDone"));
        if (tag.contains("SharedObjSteps", Tag.TAG_LIST)) {
            ListTag objList = tag.getList("SharedObjSteps", Tag.TAG_COMPOUND);
            for (int i = 0; i < objList.size(); i++) {
                String txt = objList.getCompound(i).getString("Text");
                if (!txt.isBlank()) data.sharedObjectiveSteps.add(txt);
            }
        }
        if (tag.contains("LastDecisionReason")) data.lastDecisionReason = tag.getString("LastDecisionReason");

        // ZAIN BRAIN 2.0 Load
        if (tag.contains("B2Personality")) data.personalityProfile = tag.getString("B2Personality");
        if (tag.contains("B2Paused")) data.autonomyPaused = tag.getBoolean("B2Paused");
        if (tag.contains("B2PersonalHomePos")) {
            data.personalHomePos = BlockPos.of(tag.getLong("B2PersonalHomePos"));
            data.personalHomeDim = tag.contains("B2PersonalHomeDim") ? tag.getString("B2PersonalHomeDim") : "minecraft:overworld";
        }
        data.completedTaskCount = Math.max(0, tag.getInt("B2TaskDone"));
        data.failedTaskCount = Math.max(0, tag.getInt("B2TaskFail"));
        data.nextTaskSeq = Math.max(1, tag.getInt("B2TaskSeq"));
        data.lastAutonomousGoalDay = Math.max(0L, tag.getLong("B2LastGoalDay"));

        if (tag.contains("B2Waypoints", Tag.TAG_LIST)) {
            ListTag wpList = tag.getList("B2Waypoints", Tag.TAG_COMPOUND);
            for (int i = 0; i < wpList.size() && data.waypoints.size() < MAX_WAYPOINTS; i++) {
                data.waypoints.add(com.zainai.brain.ZainBrainCore.NamedLocation.fromTag(wpList.getCompound(i)));
            }
        }
        if (tag.contains("B2Journal", Tag.TAG_LIST)) {
            ListTag jList = tag.getList("B2Journal", Tag.TAG_COMPOUND);
            for (int i = 0; i < jList.size() && data.adventureJournal.size() < MAX_JOURNAL_ENTRIES; i++) {
                data.adventureJournal.add(com.zainai.brain.ZainBrainCore.JournalEntry.fromTag(jList.getCompound(i)));
            }
        }
        if (tag.contains("B2Tasks", Tag.TAG_LIST)) {
            ListTag tList = tag.getList("B2Tasks", Tag.TAG_COMPOUND);
            for (int i = 0; i < tList.size() && data.brainTasks.size() < MAX_BRAIN_TASKS; i++) {
                data.brainTasks.add(com.zainai.brain.ZainBrainCore.BrainTask.fromTag(tList.getCompound(i)));
            }
        }
        if (tag.contains("B2Dangers", Tag.TAG_LIST)) {
            ListTag dList = tag.getList("B2Dangers", Tag.TAG_COMPOUND);
            for (int i = 0; i < dList.size() && data.dangerLocations.size() < MAX_DANGER_LOCATIONS; i++) {
                data.dangerLocations.add(com.zainai.brain.ZainBrainCore.NamedLocation.fromTag(dList.getCompound(i)));
            }
        }

        // EXPANSION 3.0 Load
        if (tag.contains("E3Expedition", Tag.TAG_COMPOUND)) {
            data.expeditionState = com.zainai.expansion.ZainExpeditionManager.ExpeditionState.fromTag(tag.getCompound("E3Expedition"));
        }
        if (tag.contains("E3Death", Tag.TAG_COMPOUND)) {
            data.detailedDeathRecord = com.zainai.expansion.ZainDeathRecoveryManager.DeathRecord.fromTag(tag.getCompound("E3Death"));
        }
        data.totalTradesCompleted = Math.max(0, tag.getInt("E3Trades"));
        if (tag.contains("E3LastTrade")) data.lastTradeSummary = tag.getString("E3LastTrade");
        if (tag.contains("E3LastStorage")) data.lastStorageAction = tag.getString("E3LastStorage");
        if (tag.contains("E3LastTrading")) data.lastTradingAction = tag.getString("E3LastTrading");
        if (tag.contains("E3Portals", Tag.TAG_COMPOUND)) {
            CompoundTag pt = tag.getCompound("E3Portals");
            for (String k : pt.getAllKeys()) {
                data.portalPositions.put(k, BlockPos.of(pt.getLong(k)));
            }
        }
        if (tag.contains("E3Treasure", Tag.TAG_LIST)) {
            ListTag tsList = tag.getList("E3Treasure", Tag.TAG_COMPOUND);
            for (int i = 0; i < tsList.size() && data.treasureSites.size() < MAX_TREASURE_SITES; i++) {
                data.treasureSites.add(com.zainai.expansion.ZainTreasureHunter.TreasureSite.fromTag(tsList.getCompound(i)));
            }
        }
        if (tag.contains("E3Team", Tag.TAG_LIST)) {
            ListTag tmList = tag.getList("E3Team", Tag.TAG_COMPOUND);
            for (int i = 0; i < tmList.size() && data.teamMembers.size() < MAX_TEAM_MEMBERS; i++) {
                data.teamMembers.add(com.zainai.expansion.ZainMultiplayerTeamManager.TeamMember.fromTag(tmList.getCompound(i)));
            }
        }
        if (tag.contains("E3Villagers", Tag.TAG_LIST)) {
            ListTag vmList = tag.getList("E3Villagers", Tag.TAG_COMPOUND);
            for (int i = 0; i < vmList.size() && data.villagerMemories.size() < MAX_VILLAGERS; i++) {
                data.villagerMemories.add(VillagerMemoryRecord.fromTag(vmList.getCompound(i)));
            }
        }
        if (tag.contains("CogMethods", Tag.TAG_LIST)) {
            ListTag cmList = tag.getList("CogMethods", Tag.TAG_COMPOUND);
            for (int i = 0; i < cmList.size() && data.cognitiveMethods.size() < MAX_COG_METHODS; i++) {
                data.cognitiveMethods.add(cmList.getCompound(i).copy());
            }
        }
        if (tag.contains("CogQuality", Tag.TAG_LIST)) {
            ListTag cqList = tag.getList("CogQuality", Tag.TAG_COMPOUND);
            for (int i = 0; i < cqList.size() && data.cognitiveQuality.size() < MAX_COG_QUALITY; i++) {
                data.cognitiveQuality.add(cqList.getCompound(i).copy());
            }
        }
        if (tag.contains("CogFailures", Tag.TAG_COMPOUND)) {
            CompoundTag cfTag = tag.getCompound("CogFailures");
            int count = 0;
            for (String key : cfTag.getAllKeys()) {
                if (count++ >= MAX_COG_FAILURES) break;
                data.cognitiveFailures.put(key, Math.max(0, cfTag.getInt(key)));
            }
        }
        if (tag.contains("CogCooldowns", Tag.TAG_COMPOUND)) {
            CompoundTag ccTag = tag.getCompound("CogCooldowns");
            int count = 0;
            for (String key : ccTag.getAllKeys()) {
                if (count++ >= MAX_COG_FAILURES) break;
                data.cognitiveCooldowns.put(key, ccTag.getLong(key));
            }
        }
        if (tag.contains("ValidatedAiPlanJson")) {
            data.validatedAiPlanJson = tag.getString("ValidatedAiPlanJson");
            data.validatedAiPlanMs = tag.getLong("ValidatedAiPlanMs");
        }
        if (tag.contains("WorldChronicle", Tag.TAG_COMPOUND)) {
            data.chronicle.loadFromTag(tag.getCompound("WorldChronicle"));
        }
        return data;
    }

    public ZainWorldChronicle getChronicle() {
        return chronicle;
    }

    public com.zainai.entity.ai.CombatExperienceMemory getCombatExperience() {
        return combatExperience;
    }

    // ---- Persistent Fall Recovery & Pit-Avoidance Helpers ----

    public boolean isEscapeActive() { return escapeActive; }
    public String getEscapeStrategy() { return escapeStrategy; }
    public BlockPos getEscapeOriginPos() { return escapeOriginPos; }
    public int getEscapeGoalY() { return escapeGoalY; }
    public String getEscapeDirection() { return escapeDirection; }
    public String getEscapeResumeState() { return escapeResumeState; }
    public String getEscapeResumeTask() { return escapeResumeTask; }
    public int getEscapeBlocksUsed() { return escapeBlocksUsed; }
    public int getEscapeFailures() { return escapeFailures; }
    public String getLastEscapeSummary() { return lastEscapeSummary; }
    public List<BlockPos> getTrapAvoidSpots() { return Collections.unmodifiableList(trapAvoidSpots); }

    public void beginEscape(String strategy, BlockPos origin, int goalY, String dir, String resumeState, String resumeTask) {
        this.escapeActive = true;
        this.escapeStrategy = strategy == null ? "NONE" : strategy;
        this.escapeOriginPos = origin == null ? null : origin.immutable();
        this.escapeGoalY = goalY;
        this.escapeDirection = dir == null ? "NORTH" : dir;
        if (resumeState != null && !resumeState.isBlank()) this.escapeResumeState = resumeState;
        if (resumeTask != null && !resumeTask.isBlank()) this.escapeResumeTask = resumeTask;
        this.escapeBlocksUsed = 0;
        this.escapeFailures = 0;
        setDirty();
    }

    public void updateEscapeProgress(String strategy, String dir, int goalY, int addedBlocks, int failures) {
        if (strategy != null && !strategy.isBlank()) this.escapeStrategy = strategy;
        if (dir != null && !dir.isBlank()) this.escapeDirection = dir;
        this.escapeGoalY = goalY;
        this.escapeBlocksUsed = Math.max(0, this.escapeBlocksUsed + addedBlocks);
        this.escapeFailures = Math.max(0, failures);
        setDirty();
    }

    public void finishEscape(String summary) {
        this.escapeActive = false;
        this.escapeStrategy = "NONE";
        this.escapeFailures = 0;
        this.lastEscapeSummary = summary == null ? "" : summary;
        setDirty();
    }

    public void recordTrapAvoidSpot(BlockPos pos) {
        if (pos == null) return;
        for (BlockPos existing : trapAvoidSpots) {
            if (existing.distSqr(pos) < 36.0D) return; // within 6 blocks already remembered
        }
        trapAvoidSpots.add(pos.immutable());
        while (trapAvoidSpots.size() > MAX_TRAP_AVOID_SPOTS) {
            trapAvoidSpots.remove(0);
        }
        setDirty();
    }

    public boolean isNearTrapAvoidSpot(BlockPos pos, double radius) {
        if (pos == null) return false;
        double rSq = radius * radius;
        for (BlockPos t : trapAvoidSpots) {
            if (t.distSqr(pos) <= rSq) return true;
        }
        return false;
    }

    public void clearEscapeState() {
        this.escapeActive = false;
        this.escapeStrategy = "NONE";
        this.escapeOriginPos = null;
        this.escapeGoalY = 0;
        this.escapeBlocksUsed = 0;
        this.escapeFailures = 0;
        this.lastEscapeSummary = "cleared";
        setDirty();
    }

    // ---- Persistent TAB Identity & Two-Way TPA Helpers ----

    public static String sanitizeTabName(String raw) {
        if (raw == null) return "Zain";
        String cleaned = raw.trim().replaceAll("[^A-Za-z0-9_]", "");
        if (cleaned.isEmpty()) return "Zain";
        return cleaned.length() > 16 ? cleaned.substring(0, 16) : cleaned;
    }

    public UUID getOrCreateZainTabUuid() {
        if (zainTabUuid == null) {
            // Deterministic offline-style UUID namespace (never collides with Mojang v4 account UUIDs)
            zainTabUuid = UUID.nameUUIDFromBytes("zainai:companion:tab_identity".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            setDirty();
        }
        return zainTabUuid;
    }

    public String getZainDisplayName() {
        return sanitizeTabName(zainDisplayName);
    }

    public void setZainDisplayName(String name) {
        String safe = sanitizeTabName(name);
        if (!safe.equals(this.zainDisplayName)) {
            this.zainDisplayName = safe;
            setDirty();
        }
    }

    public boolean isTpaEnabled() { return tpaEnabled; }
    public void setTpaEnabled(boolean enabled) {
        this.tpaEnabled = enabled;
        setDirty();
    }

    public boolean isAutoAcceptTpa() { return autoAcceptTpa; }
    public void setAutoAcceptTpa(boolean enabled) {
        this.autoAcceptTpa = enabled;
        setDirty();
    }

    public BlockPos getLastKnownOwnerPos() { return lastKnownOwnerPos; }
    public String getLastKnownOwnerDim() { return lastKnownOwnerDim == null ? "minecraft:overworld" : lastKnownOwnerDim; }
    public void updateLastKnownOwnerLocation(BlockPos pos, String dimId) {
        if (pos == null) return;
        String safeDim = (dimId == null || dimId.isBlank()) ? "minecraft:overworld" : dimId;
        if (lastKnownOwnerPos == null || !safeDim.equals(lastKnownOwnerDim) || lastKnownOwnerPos.distSqr(pos) >= 9.0D) {
            this.lastKnownOwnerPos = pos.immutable();
            this.lastKnownOwnerDim = safeDim;
            setDirty();
        }
    }

    public String getTpaPreTaskState() { return tpaPreTaskState == null ? "" : tpaPreTaskState; }
    public String getTpaPreTaskLabel() { return tpaPreTaskLabel == null ? "" : tpaPreTaskLabel; }
    public void saveTpaPreTask(String stateName, String taskLabel) {
        this.tpaPreTaskState = stateName == null ? "" : stateName;
        this.tpaPreTaskLabel = taskLabel == null ? "" : taskLabel;
        setDirty();
    }
    public void clearTpaPreTask() {
        if (!tpaPreTaskState.isEmpty() || !tpaPreTaskLabel.isEmpty()) {
            this.tpaPreTaskState = "";
            this.tpaPreTaskLabel = "";
            setDirty();
        }
    }

    public long getLastZainAutoTpaMs() { return lastZainAutoTpaMs; }
    public void setLastZainAutoTpaMs(long ms) { this.lastZainAutoTpaMs = ms; setDirty(); }

    public long getLastOwnerTpaRequestMs() { return lastOwnerTpaRequestMs; }
    public void setLastOwnerTpaRequestMs(long ms) { this.lastOwnerTpaRequestMs = ms; setDirty(); }

    public long getLastZainTpaRequestMs() { return lastZainTpaRequestMs; }
    public void setLastZainTpaRequestMs(long ms) { this.lastZainTpaRequestMs = ms; setDirty(); }

    public String getPendingTpaDirection() { return pendingTpaDirection == null ? "" : pendingTpaDirection; }
    public UUID getPendingTpaRequesterUuid() { return pendingTpaRequesterUuid; }
    public String getPendingTpaRequesterName() { return pendingTpaRequesterName == null ? "" : pendingTpaRequesterName; }
    public String getPendingTpaTargetDim() { return pendingTpaTargetDim == null ? "minecraft:overworld" : pendingTpaTargetDim; }
    public BlockPos getPendingTpaTargetPos() { return pendingTpaTargetPos; }
    public long getPendingTpaExpiresMs() { return pendingTpaExpiresMs; }

    public void setPendingTpa(String direction, UUID requesterUuid, String requesterName, String targetDim, BlockPos targetPos, long expiresMs) {
        this.pendingTpaDirection = direction == null ? "" : direction;
        this.pendingTpaRequesterUuid = requesterUuid;
        this.pendingTpaRequesterName = requesterName == null ? "" : requesterName;
        this.pendingTpaTargetDim = (targetDim == null || targetDim.isBlank()) ? "minecraft:overworld" : targetDim;
        this.pendingTpaTargetPos = targetPos == null ? null : targetPos.immutable();
        this.pendingTpaExpiresMs = expiresMs;
        setDirty();
    }

    public void clearPendingTpa() {
        if (!pendingTpaDirection.isEmpty() || pendingTpaRequesterUuid != null || pendingTpaTargetPos != null) {
            this.pendingTpaDirection = "";
            this.pendingTpaRequesterUuid = null;
            this.pendingTpaRequesterName = "";
            this.pendingTpaTargetPos = null;
            this.pendingTpaExpiresMs = 0L;
            setDirty();
        }
    }

    // ---- Shared Team Objectives & Learning Reset Helpers ----

    public int clearRecentMistakes() {
        int n = recentMistakes.size();
        if (n > 0) {
            recentMistakes.clear();
            setDirty();
        }
        return n;
    }

    public String getSharedObjectiveTitle() { return sharedObjectiveTitle == null ? "" : sharedObjectiveTitle; }
    public List<String> getSharedObjectiveSteps() { return Collections.unmodifiableList(sharedObjectiveSteps); }
    public int getSharedObjectiveDoneCount() { return sharedObjectiveDoneCount; }
    public String getLastDecisionReason() { return lastDecisionReason == null ? "" : lastDecisionReason; }

    public void setLastDecisionReason(String reason) {
        String safe = reason == null ? "" : reason.trim();
        if (!safe.equals(this.lastDecisionReason)) {
            this.lastDecisionReason = safe.length() > 180 ? safe.substring(0, 180) : safe;
            setDirty();
        }
    }

    public void setSharedObjective(String title, List<String> steps) {
        this.sharedObjectiveTitle = title == null ? "" : title.trim();
        this.sharedObjectiveSteps.clear();
        if (steps != null) {
            for (String s : steps) {
                if (s != null && !s.isBlank() && this.sharedObjectiveSteps.size() < 8) {
                    this.sharedObjectiveSteps.add(s.trim());
                }
            }
        }
        this.sharedObjectiveDoneCount = 0;
        if (!this.sharedObjectiveTitle.isEmpty()) {
            recordSharedProject(this.sharedObjectiveTitle);
        }
        setDirty();
    }

    public boolean advanceSharedObjectiveStep() {
        if (sharedObjectiveTitle.isEmpty() || sharedObjectiveSteps.isEmpty()) return false;
        if (sharedObjectiveDoneCount < sharedObjectiveSteps.size()) {
            sharedObjectiveDoneCount++;
            setDirty();
            return true;
        }
        return false;
    }

    public void clearSharedObjective() {
        if (!sharedObjectiveTitle.isEmpty() || !sharedObjectiveSteps.isEmpty() || sharedObjectiveDoneCount > 0) {
            this.sharedObjectiveTitle = "";
            this.sharedObjectiveSteps.clear();
            this.sharedObjectiveDoneCount = 0;
            setDirty();
        }
    }

    // ---- ZAIN BRAIN 2.0 Persistence Helpers ----

    public String getPersonalityProfile() { return personalityProfile == null ? "" : personalityProfile; }
    public void setPersonalityProfile(String profile) {
        this.personalityProfile = profile == null ? "" : profile.trim().toLowerCase(java.util.Locale.ROOT);
        setDirty();
    }

    public boolean isAutonomyPaused() { return autonomyPaused; }
    public void setAutonomyPaused(boolean paused) {
        if (this.autonomyPaused != paused) {
            this.autonomyPaused = paused;
            setDirty();
        }
    }

    public BlockPos getPersonalHomePos() { return personalHomePos; }
    public String getPersonalHomeDim() { return personalHomeDim == null ? "minecraft:overworld" : personalHomeDim; }
    public void setPersonalHome(BlockPos pos, String dimId) {
        this.personalHomePos = pos == null ? null : pos.immutable();
        this.personalHomeDim = dimId == null || dimId.isBlank() ? "minecraft:overworld" : dimId;
        setDirty();
    }

    public com.zainai.area.SavedAreaPreset isPositionInProtectedArea(String dimId, BlockPos pos) {
        if (pos == null) return null;
        for (com.zainai.area.SavedAreaPreset p : areaPresets) {
            if (p.isProtected() && p.contains(dimId, pos)) return p;
        }
        return null;
    }

    public List<com.zainai.brain.ZainBrainCore.NamedLocation> getWaypoints() {
        return Collections.unmodifiableList(waypoints);
    }

    public void addWaypoint(com.zainai.brain.ZainBrainCore.NamedLocation wp) {
        if (wp == null || wp.name().isBlank()) return;
        waypoints.removeIf(existing -> existing.name().equalsIgnoreCase(wp.name()));
        waypoints.add(wp);
        while (waypoints.size() > MAX_WAYPOINTS) waypoints.remove(0);
        setDirty();
    }

    public boolean removeWaypoint(String name) {
        if (name == null || name.isBlank()) return false;
        boolean removed = waypoints.removeIf(w -> w.name().equalsIgnoreCase(name.trim()));
        if (removed) setDirty();
        return removed;
    }

    public com.zainai.brain.ZainBrainCore.NamedLocation findWaypoint(String name) {
        if (name == null || name.isBlank()) return null;
        String q = name.trim().toLowerCase(java.util.Locale.ROOT);
        for (com.zainai.brain.ZainBrainCore.NamedLocation wp : waypoints) {
            if (wp.name().equalsIgnoreCase(q)) return wp;
        }
        for (com.zainai.brain.ZainBrainCore.NamedLocation wp : waypoints) {
            if (wp.name().toLowerCase(java.util.Locale.ROOT).contains(q)) return wp;
        }
        return null;
    }

    public List<com.zainai.brain.ZainBrainCore.JournalEntry> getAdventureJournal() {
        return Collections.unmodifiableList(adventureJournal);
    }

    public void addJournalEntry(com.zainai.brain.ZainBrainCore.JournalEntry entry) {
        if (entry == null || entry.text().isBlank()) return;
        if (!adventureJournal.isEmpty()) {
            com.zainai.brain.ZainBrainCore.JournalEntry last = adventureJournal.get(adventureJournal.size() - 1);
            if (last.type() == entry.type() && last.text().equalsIgnoreCase(entry.text())) return;
        }
        adventureJournal.add(entry);
        while (adventureJournal.size() > MAX_JOURNAL_ENTRIES) adventureJournal.remove(0);
        setDirty();
    }

    public List<com.zainai.brain.ZainBrainCore.NamedLocation> getDangerLocations() {
        return Collections.unmodifiableList(dangerLocations);
    }

    public void recordDangerLocation(String name, String dimId, BlockPos pos, long worldDay) {
        if (pos == null) return;
        for (com.zainai.brain.ZainBrainCore.NamedLocation d : dangerLocations) {
            if (d.dimensionId().equals(dimId) && d.pos().distSqr(pos) <= 100.0) return;
        }
        dangerLocations.add(new com.zainai.brain.ZainBrainCore.NamedLocation(
            name == null || name.isBlank() ? "hazard" : name, "DANGER", dimId, pos.immutable(), true, worldDay
        ));
        while (dangerLocations.size() > MAX_DANGER_LOCATIONS) dangerLocations.remove(0);
        setDirty();
    }

    public List<com.zainai.brain.ZainBrainCore.BrainTask> getBrainTasks() {
        return Collections.unmodifiableList(brainTasks);
    }

    public String allocateNextTaskId() {
        String id = "T" + nextTaskSeq++;
        setDirty();
        return id;
    }

    public void upsertBrainTask(com.zainai.brain.ZainBrainCore.BrainTask task) {
        if (task == null) return;
        brainTasks.removeIf(t -> t.id.equalsIgnoreCase(task.id));
        brainTasks.add(task);
        if (brainTasks.size() > MAX_BRAIN_TASKS) {
            // Evict oldest completed/failed task first; fallback to oldest entry
            int removeIdx = -1;
            for (int i = 0; i < brainTasks.size(); i++) {
                var st = brainTasks.get(i).status;
                if (st == com.zainai.brain.ZainBrainCore.TaskState.COMPLETED
                    || st == com.zainai.brain.ZainBrainCore.TaskState.FAILED) {
                    removeIdx = i;
                    break;
                }
            }
            brainTasks.remove(removeIdx >= 0 ? removeIdx : 0);
        }
        setDirty();
    }

    public int getCompletedTaskCount() { return completedTaskCount; }
    public void incrementCompletedTaskCount() { this.completedTaskCount++; setDirty(); }
    public int getFailedTaskCount() { return failedTaskCount; }
    public void incrementFailedTaskCount() { this.failedTaskCount++; setDirty(); }
    public long getLastAutonomousGoalDay() { return lastAutonomousGoalDay; }
    public void setLastAutonomousGoalDay(long day) {
        if (day > this.lastAutonomousGoalDay) {
            this.lastAutonomousGoalDay = day;
            setDirty();
        }
    }

    // ---- EXPANSION 3.0 Persistence Helpers ----

    public com.zainai.expansion.ZainExpeditionManager.ExpeditionState getExpeditionState() {
        return expeditionState;
    }

    public com.zainai.expansion.ZainDeathRecoveryManager.DeathRecord getDetailedDeathRecord() {
        return detailedDeathRecord;
    }

    public BlockPos getPortalPos(String dimId) {
        return portalPositions.get(dimId == null ? "minecraft:overworld" : dimId);
    }

    public void setPortalPos(String dimId, BlockPos pos) {
        if (pos == null) return;
        String d = (dimId == null || dimId.isBlank()) ? "minecraft:overworld" : dimId;
        BlockPos imm = pos.immutable();
        portalPositions.put(d, imm);
        chronicle.upsertSpatial(new ZainWorldChronicle.SpatialRecord(
            (d.replace("minecraft:", "")) + " Portal",
            ZainWorldChronicle.LocationCategory.NETHER_PORTAL,
            d,
            imm.toShortString(),
            -1L,
            "Confirmed dimension portal",
            "unknown", "unknown", "unknown", d, "active", "none",
            ZainWorldChronicle.VerificationStatus.CONFIRMED
        ));
        setDirty();
    }

    public List<com.zainai.expansion.ZainTreasureHunter.TreasureSite> getTreasureSites() {
        return Collections.unmodifiableList(treasureSites);
    }

    public void recordTreasureSite(com.zainai.expansion.ZainTreasureHunter.TreasureSite site) {
        if (site == null) return;
        treasureSites.removeIf(s -> s.dimensionId().equals(site.dimensionId()) && s.pos().distSqr(site.pos()) <= 64.0);
        treasureSites.add(site);
        while (treasureSites.size() > MAX_TREASURE_SITES) treasureSites.remove(0);
        setDirty();
    }

    public List<com.zainai.expansion.ZainMultiplayerTeamManager.TeamMember> getTeamMembers() {
        return Collections.unmodifiableList(teamMembers);
    }

    public com.zainai.expansion.ZainMultiplayerTeamManager.TeamMember findTeamMember(String name) {
        if (name == null) return null;
        for (com.zainai.expansion.ZainMultiplayerTeamManager.TeamMember m : teamMembers) {
            if (m.playerName.equalsIgnoreCase(name.trim())) return m;
        }
        return null;
    }

    public void upsertTeamMember(com.zainai.expansion.ZainMultiplayerTeamManager.TeamMember member) {
        if (member == null || member.playerName.isBlank()) return;
        teamMembers.removeIf(m -> m.playerName.equalsIgnoreCase(member.playerName));
        teamMembers.add(member);
        while (teamMembers.size() > MAX_TEAM_MEMBERS) teamMembers.remove(0);
        setDirty();
    }

    public boolean removeTeamMember(String name) {
        if (name == null) return false;
        boolean rem = teamMembers.removeIf(m -> m.playerName.equalsIgnoreCase(name.trim()));
        if (rem) setDirty();
        return rem;
    }

    public record VillagerMemoryRecord(
        String uuid,
        String profession,
        String dimension,
        BlockPos pos,
        String offersSummary,
        int outOfStockCount,
        long lastScannedDay,
        String notes
    ) {
        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putString("Uuid", uuid == null ? "" : uuid);
            t.putString("Profession", profession == null ? "none" : profession);
            t.putString("Dim", dimension == null ? "minecraft:overworld" : dimension);
            t.putLong("Pos", pos == null ? 0L : pos.asLong());
            t.putString("Offers", offersSummary == null ? "" : offersSummary);
            t.putInt("OutCount", outOfStockCount);
            t.putLong("Day", lastScannedDay);
            t.putString("Notes", notes == null ? "" : notes);
            return t;
        }

        public static VillagerMemoryRecord fromTag(CompoundTag t) {
            return new VillagerMemoryRecord(
                t.getString("Uuid"),
                t.getString("Profession"),
                t.getString("Dim"),
                BlockPos.of(t.getLong("Pos")),
                t.getString("Offers"),
                t.getInt("OutCount"),
                t.getLong("Day"),
                t.getString("Notes")
            );
        }
    }

    public List<VillagerMemoryRecord> getVillagerMemories() {
        return Collections.unmodifiableList(villagerMemories);
    }

    public void upsertVillagerMemory(VillagerMemoryRecord rec) {
        if (rec == null || rec.uuid == null || rec.uuid.isBlank()) return;
        villagerMemories.removeIf(v -> v.uuid.equals(rec.uuid));
        villagerMemories.add(rec);
        while (villagerMemories.size() > MAX_VILLAGERS) villagerMemories.remove(0);
        setDirty();
    }

    public List<VillagerMemoryRecord> findVillagerMemoryByProfession(String query) {
        if (query == null || query.isBlank()) return getVillagerMemories();
        String q = query.trim().toLowerCase(Locale.ROOT);
        List<VillagerMemoryRecord> out = new ArrayList<>();
        for (VillagerMemoryRecord v : villagerMemories) {
            if (v.profession.toLowerCase(Locale.ROOT).contains(q)
                || v.offersSummary.toLowerCase(Locale.ROOT).contains(q)
                || v.notes.toLowerCase(Locale.ROOT).contains(q)) {
                out.add(v);
            }
        }
        return out;
    }

    public String getLastStorageAction() { return lastStorageAction == null ? "" : lastStorageAction; }
    public void setLastStorageAction(String action) {
        this.lastStorageAction = action == null ? "" : (action.length() > 180 ? action.substring(0, 180) : action);
        setDirty();
    }

    public String getLastTradingAction() { return lastTradingAction == null ? "" : lastTradingAction; }
    public void setLastTradingAction(String action) {
        this.lastTradingAction = action == null ? "" : (action.length() > 180 ? action.substring(0, 180) : action);
        setDirty();
    }

    public int getTotalTradesCompleted() { return totalTradesCompleted; }
    public String getLastTradeSummary() { return lastTradeSummary == null ? "" : lastTradeSummary; }
    public void recordTradeCompleted(String itemName, int count) {
        this.totalTradesCompleted++;
        this.lastTradeSummary = count + "x " + (itemName == null ? "item" : itemName);
        this.lastTradingAction = "Traded " + this.lastTradeSummary;
        setDirty();
    }

    public List<CompoundTag> getCognitiveMethods() {
        return Collections.unmodifiableList(cognitiveMethods);
    }

    public void setCognitiveMethods(List<CompoundTag> entries) {
        cognitiveMethods.clear();
        if (entries != null) {
            for (int i = 0; i < entries.size() && cognitiveMethods.size() < MAX_COG_METHODS; i++) {
                CompoundTag t = entries.get(i);
                if (t != null) cognitiveMethods.add(t.copy());
            }
        }
        setDirty();
    }

    public List<CompoundTag> getCognitiveQuality() {
        return Collections.unmodifiableList(cognitiveQuality);
    }

    public void setCognitiveQuality(List<CompoundTag> entries) {
        cognitiveQuality.clear();
        if (entries != null) {
            for (int i = 0; i < entries.size() && cognitiveQuality.size() < MAX_COG_QUALITY; i++) {
                CompoundTag t = entries.get(i);
                if (t != null) cognitiveQuality.add(t.copy());
            }
        }
        setDirty();
    }

    public Map<String, Integer> getCognitiveFailures() {
        return Collections.unmodifiableMap(cognitiveFailures);
    }

    public void setCognitiveFailures(Map<String, Integer> failures) {
        cognitiveFailures.clear();
        if (failures != null) {
            int count = 0;
            for (Map.Entry<String, Integer> e : failures.entrySet()) {
                if (count++ >= MAX_COG_FAILURES) break;
                if (e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null && e.getValue() > 0) {
                    cognitiveFailures.put(e.getKey(), e.getValue());
                }
            }
        }
        setDirty();
    }

    public Map<String, Long> getCognitiveCooldowns() {
        return Collections.unmodifiableMap(cognitiveCooldowns);
    }

    public void setCognitiveCooldowns(Map<String, Long> cooldowns) {
        cognitiveCooldowns.clear();
        if (cooldowns != null) {
            int count = 0;
            for (Map.Entry<String, Long> e : cooldowns.entrySet()) {
                if (count++ >= MAX_COG_FAILURES) break;
                if (e.getKey() != null && !e.getKey().isBlank() && e.getValue() != null && e.getValue() > 0L) {
                    cognitiveCooldowns.put(e.getKey(), e.getValue());
                }
            }
        }
        setDirty();
    }

    public String getValidatedAiPlanJson() {
        return validatedAiPlanJson == null ? "" : validatedAiPlanJson;
    }

    public long getValidatedAiPlanMs() {
        return validatedAiPlanMs;
    }

    public void setValidatedAiPlan(String json, long createdMs) {
        this.validatedAiPlanJson = json == null ? "" : json;
        this.validatedAiPlanMs = createdMs;
        setDirty();
    }

    public void clearValidatedAiPlan() {
        if ((validatedAiPlanJson == null || validatedAiPlanJson.isEmpty()) && validatedAiPlanMs == 0L) return;
        this.validatedAiPlanJson = "";
        this.validatedAiPlanMs = 0L;
        setDirty();
    }
}
