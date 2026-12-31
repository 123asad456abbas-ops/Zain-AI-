package com.zainai.data;

import com.zainai.entity.ZainEntity;
import com.zainai.entity.ai.ZainCampaignManager;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 5-Layer Persistent World Historian & Chronological Continuity Service.
 *
 * Stored inside {@link ZainSavedData} under a backward-compatible NBT sub-tag ("WorldChronicle").
 * Pure data/query/verification service — NOT a second decision-making brain.
 *
 * Layers:
 *   1. Core Identity & Owner Preferences
 *   2. Chronological Milestone Ledger (append-only from Day 1)
 *   3. Spatial Registry (16 categories, strict dimension separation, never invents coords)
 *   4. Storage & Inventory Registry (12 categories, explicit quantity verification status)
 *   5. Open Threads (Projects, Permanent Death & Failure History, Session Snapshots)
 */
public final class ZainWorldChronicle {

    public static final int MAX_MILESTONES = 400;
    public static final int MAX_SPATIAL = 128;
    public static final int MAX_STORAGE = 64;
    public static final int MAX_PROJECTS = 64;
    public static final int MAX_DEATHS = 100;
    public static final int MAX_SESSIONS = 32;

    public static final String MISSING_MEMORY_REPLY =
        "I don't have a confirmed record of that event in my available Minecraft memory. "
            + "Please confirm it or provide the relevant world state so I can update the history accurately.";

    private static final Pattern MEM_UPDATE_PATTERN = Pattern.compile(
        "\\[MEM_UPDATE\\]\\s*(.*?)\\s*\\[/MEM_UPDATE\\]",
        Pattern.DOTALL | Pattern.CASE_INSENSITIVE
    );
    private static final Pattern KV_PATTERN = Pattern.compile(
        "(?m)^\\s*(day|dim|type|summary|coords)\\s*=\\s*(.+?)\\s*$",
        Pattern.CASE_INSENSITIVE
    );
    private static final Pattern DAY_QUERY_PATTERN = Pattern.compile(
        "\\bday\\s*(\\d+)\\b",
        Pattern.CASE_INSENSITIVE
    );

    public enum VerificationStatus {
        CONFIRMED,
        UNCONFIRMED,
        ESTIMATED,
        UNKNOWN,
        OUTDATED,
        COMPLETED;

        public static VerificationStatus fromString(String raw, VerificationStatus fallback) {
            if (raw == null || raw.isBlank()) return fallback;
            try {
                return valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return fallback;
            }
        }
    }

    public enum EventType {
        MILESTONE,
        BUILD,
        SPATIAL,
        COMBAT,
        ECONOMY,
        INVENTORY,
        STORAGE,
        PROJECT,
        NOTE;

        public static EventType fromString(String raw) {
            if (raw == null || raw.isBlank()) return NOTE;
            try {
                return valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return NOTE;
            }
        }
    }

    public enum LocationCategory {
        MAIN_BASE,
        SECONDARY_BASE,
        TEMP_SHELTER,
        MINE,
        VILLAGE,
        FARM,
        MOB_FARM,
        TRADING_HALL,
        NETHER_PORTAL,
        NETHER_FORTRESS,
        STRONGHOLD,
        END_CITY,
        STORAGE_BUILDING,
        IMPORTANT_STRUCTURE,
        DANGEROUS_AREA,
        RESOURCE_LOCATION;

        public static LocationCategory fromString(String raw) {
            if (raw == null || raw.isBlank()) return IMPORTANT_STRUCTURE;
            String n = raw.trim().toUpperCase(Locale.ROOT).replace(' ', '_');
            try {
                return valueOf(n);
            } catch (IllegalArgumentException ignored) {
                return IMPORTANT_STRUCTURE;
            }
        }
    }

    public enum StorageCategory {
        MAIN_STORAGE,
        BUILDING_MATERIALS,
        MINING_RESOURCES,
        FOOD_STORAGE,
        WEAPONS_ARMOUR,
        TOOLS,
        REDSTONE_COMPONENTS,
        NETHER_RESOURCES,
        END_RESOURCES,
        RARE_ITEMS,
        ENCHANTED_BOOKS,
        MOB_DROPS;

        public static StorageCategory fromString(String raw) {
            if (raw == null || raw.isBlank()) return MAIN_STORAGE;
            String n = raw.trim().toUpperCase(Locale.ROOT).replace(' ', '_');
            try {
                return valueOf(n);
            } catch (IllegalArgumentException ignored) {
                return MAIN_STORAGE;
            }
        }
    }

    public enum ProjectStatus {
        PLANNED,
        NOT_STARTED,
        IN_PROGRESS,
        WAITING_FOR_RESOURCES,
        TEMPORARILY_PAUSED,
        BLOCKED,
        COMPLETED,
        CANCELLED;

        public static ProjectStatus fromString(String raw) {
            if (raw == null || raw.isBlank()) return PLANNED;
            String n = raw.trim().toUpperCase(Locale.ROOT).replace(' ', '_');
            try {
                return valueOf(n);
            } catch (IllegalArgumentException ignored) {
                return PLANNED;
            }
        }

        public boolean isOpen() {
            return this != COMPLETED && this != CANCELLED;
        }
    }

    public enum RecoveryStatus {
        UNRESOLVED,
        PARTIAL,
        RECOVERED;

        public static RecoveryStatus fromString(String raw) {
            if (raw == null || raw.isBlank()) return UNRESOLVED;
            try {
                return valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return UNRESOLVED;
            }
        }
    }

    // ---- Layer 1: Core Identity & Owner Preferences ----
    public static final class WorldIdentity {
        public String ownerName = "unknown";
        public String preferredLanguage = "unknown";
        public String editionVersion = "Forge 1.20.1";
        public String gameMode = "unknown";
        public String difficulty = "unknown";
        public String worldName = "unknown";
        public String worldSeed = "unknown";
        public String buildingStyle = "unknown";
        public String strategyNotes = "unknown";
        public String restrictions = "none recorded";

        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putString("OwnerName", safe(ownerName));
            t.putString("Lang", safe(preferredLanguage));
            t.putString("Edition", safe(editionVersion));
            t.putString("GameMode", safe(gameMode));
            t.putString("Difficulty", safe(difficulty));
            t.putString("WorldName", safe(worldName));
            t.putString("Seed", safe(worldSeed));
            t.putString("BuildStyle", safe(buildingStyle));
            t.putString("Strategy", safe(strategyNotes));
            t.putString("Restrictions", safe(restrictions));
            return t;
        }

        public void loadFromTag(CompoundTag t) {
            ownerName = orDefault(t.getString("OwnerName"), "unknown");
            preferredLanguage = orDefault(t.getString("Lang"), "unknown");
            editionVersion = orDefault(t.getString("Edition"), "Forge 1.20.1");
            gameMode = orDefault(t.getString("GameMode"), "unknown");
            difficulty = orDefault(t.getString("Difficulty"), "unknown");
            worldName = orDefault(t.getString("WorldName"), "unknown");
            worldSeed = orDefault(t.getString("Seed"), "unknown");
            buildingStyle = orDefault(t.getString("BuildStyle"), "unknown");
            strategyNotes = orDefault(t.getString("Strategy"), "unknown");
            restrictions = orDefault(t.getString("Restrictions"), "none recorded");
        }

        public String toSummaryLine() {
            return String.format(
                "Owner=%s | %s | Mode=%s | Diff=%s | World=%s | Seed=%s | Style=%s",
                ownerName, editionVersion, gameMode, difficulty, worldName, worldSeed, buildingStyle
            );
        }
    }

    // ---- Layer 2: Chronological Milestone Entry ----
    public record MilestoneEntry(
        long seqId,
        long day, // -1 means unknown
        String dimension,
        EventType type,
        String summary,
        String coords,
        VerificationStatus status,
        String source,
        long recordedAtMs
    ) {
        public String dayLabel() {
            return day >= 0 ? ("Day " + day) : "day=unknown";
        }

        public String toShortLine() {
            return String.format("#%d [%s | %s | %s | %s] %s (coords=%s)",
                seqId, dayLabel(), dimension, type.name().toLowerCase(Locale.ROOT),
                status.name(), summary, coords);
        }

        public String toMemUpdateBlock() {
            return formatMemUpdate(day, dimension, type.name().toLowerCase(Locale.ROOT), summary, coords);
        }

        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putLong("Seq", seqId);
            t.putLong("Day", day);
            t.putString("Dim", safe(dimension));
            t.putString("Type", type.name());
            t.putString("Summary", safe(summary));
            t.putString("Coords", safe(coords));
            t.putString("Status", status.name());
            t.putString("Source", safe(source));
            t.putLong("TimeMs", recordedAtMs);
            return t;
        }

        public static MilestoneEntry fromTag(CompoundTag t) {
            return new MilestoneEntry(
                t.getLong("Seq"),
                t.contains("Day") ? t.getLong("Day") : -1L,
                normalizeDim(t.getString("Dim")),
                EventType.fromString(t.getString("Type")),
                orDefault(t.getString("Summary"), ""),
                orDefault(t.getString("Coords"), "unknown"),
                VerificationStatus.fromString(t.getString("Status"), VerificationStatus.UNCONFIRMED),
                orDefault(t.getString("Source"), "saved"),
                t.getLong("TimeMs")
            );
        }
    }

    // ---- Layer 3: Spatial Registry Record ----
    public record SpatialRecord(
        String name,
        LocationCategory category,
        String dimension,
        String coords, // exact "x,y,z" or "Unknown"
        long discoveryDay, // -1 means unknown
        String purpose,
        String nearbyStructures,
        String resources,
        String accessRoute,
        String connectedPortal,
        String condition,
        String relatedBuilds,
        VerificationStatus status
    ) {
        public String toShortLine() {
            return String.format("%s [%s | %s | Coords: %s | %s | %s]",
                name, category.name(), dimension, coords,
                discoveryDay >= 0 ? "Day " + discoveryDay : "day=unknown",
                status.name());
        }

        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putString("Name", safe(name));
            t.putString("Cat", category.name());
            t.putString("Dim", safe(dimension));
            t.putString("Coords", safe(coords));
            t.putLong("Day", discoveryDay);
            t.putString("Purpose", safe(purpose));
            t.putString("Nearby", safe(nearbyStructures));
            t.putString("Res", safe(resources));
            t.putString("Route", safe(accessRoute));
            t.putString("Portal", safe(connectedPortal));
            t.putString("Cond", safe(condition));
            t.putString("Builds", safe(relatedBuilds));
            t.putString("Status", status.name());
            return t;
        }

        public static SpatialRecord fromTag(CompoundTag t) {
            return new SpatialRecord(
                orDefault(t.getString("Name"), "Unnamed"),
                LocationCategory.fromString(t.getString("Cat")),
                normalizeDim(t.getString("Dim")),
                orDefault(t.getString("Coords"), "Unknown"),
                t.contains("Day") ? t.getLong("Day") : -1L,
                orDefault(t.getString("Purpose"), "unknown"),
                orDefault(t.getString("Nearby"), "unknown"),
                orDefault(t.getString("Res"), "unknown"),
                orDefault(t.getString("Route"), "unknown"),
                orDefault(t.getString("Portal"), "none"),
                orDefault(t.getString("Cond"), "unknown"),
                orDefault(t.getString("Builds"), "none"),
                VerificationStatus.fromString(t.getString("Status"), VerificationStatus.UNCONFIRMED)
            );
        }
    }

    // ---- Layer 4: Storage & Inventory Record ----
    public record StorageRecord(
        String chestName,
        StorageCategory category,
        String dimension,
        String coords,
        String contents,
        VerificationStatus quantityStatus,
        long lastConfirmedDay
    ) {
        public String toShortLine() {
            return String.format("%s [%s | %s | Coords: %s | %s]: %s",
                chestName, category.name(), dimension, coords, quantityStatus.name(), contents);
        }

        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putString("Name", safe(chestName));
            t.putString("Cat", category.name());
            t.putString("Dim", safe(dimension));
            t.putString("Coords", safe(coords));
            t.putString("Contents", safe(contents));
            t.putString("QStatus", quantityStatus.name());
            t.putLong("Day", lastConfirmedDay);
            return t;
        }

        public static StorageRecord fromTag(CompoundTag t) {
            return new StorageRecord(
                orDefault(t.getString("Name"), "Unnamed Chest"),
                StorageCategory.fromString(t.getString("Cat")),
                normalizeDim(t.getString("Dim")),
                orDefault(t.getString("Coords"), "Unknown"),
                orDefault(t.getString("Contents"), "unknown"),
                VerificationStatus.fromString(t.getString("QStatus"), VerificationStatus.UNKNOWN),
                t.contains("Day") ? t.getLong("Day") : -1L
            );
        }
    }

    // ---- Layer 5: Active Projects, Permanent Deaths & Session History ----
    public record ProjectRecord(
        String name,
        String objective,
        ProjectStatus status,
        long startDay,
        String location,
        String coords,
        String requiredMaterials,
        String collectedMaterials,
        String completedStages,
        String remainingWork,
        String blocker,
        String lastProgress,
        String nextAction
    ) {
        public String toShortLine() {
            return String.format("%s [%s | %s | Coords: %s] Next: %s",
                name, status.name(), location, coords, nextAction);
        }

        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putString("Name", safe(name));
            t.putString("Obj", safe(objective));
            t.putString("Status", status.name());
            t.putLong("Day", startDay);
            t.putString("Loc", safe(location));
            t.putString("Coords", safe(coords));
            t.putString("Req", safe(requiredMaterials));
            t.putString("Col", safe(collectedMaterials));
            t.putString("Done", safe(completedStages));
            t.putString("Rem", safe(remainingWork));
            t.putString("Blocker", safe(blocker));
            t.putString("Prog", safe(lastProgress));
            t.putString("Next", safe(nextAction));
            return t;
        }

        public static ProjectRecord fromTag(CompoundTag t) {
            return new ProjectRecord(
                orDefault(t.getString("Name"), "Unnamed Project"),
                orDefault(t.getString("Obj"), "unknown"),
                ProjectStatus.fromString(t.getString("Status")),
                t.contains("Day") ? t.getLong("Day") : -1L,
                orDefault(t.getString("Loc"), "unknown"),
                orDefault(t.getString("Coords"), "Unknown"),
                orDefault(t.getString("Req"), "unknown"),
                orDefault(t.getString("Col"), "unknown"),
                orDefault(t.getString("Done"), "unknown"),
                orDefault(t.getString("Rem"), "unknown"),
                orDefault(t.getString("Blocker"), "none"),
                orDefault(t.getString("Prog"), "unknown"),
                orDefault(t.getString("Next"), "Confirm current progress")
            );
        }
    }

    public record DeathHistoryEntry(
        long seqId,
        String victim, // OWNER or COMPANION
        long day,
        String dimension,
        String coords,
        String cause,
        String itemsLost,
        String itemsRecovered,
        String recoveryLocation,
        RecoveryStatus recoveryStatus,
        String lesson
    ) {
        public String toShortLine() {
            return String.format("#%d %s death [%s | %s | Coords: %s | %s] Cause=%s Lost=%s",
                seqId, victim, day >= 0 ? "Day " + day : "day=unknown",
                dimension, coords, recoveryStatus.name(), cause, itemsLost);
        }

        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putLong("Seq", seqId);
            t.putString("Victim", safe(victim));
            t.putLong("Day", day);
            t.putString("Dim", safe(dimension));
            t.putString("Coords", safe(coords));
            t.putString("Cause", safe(cause));
            t.putString("Lost", safe(itemsLost));
            t.putString("Rec", safe(itemsRecovered));
            t.putString("RecLoc", safe(recoveryLocation));
            t.putString("RecStatus", recoveryStatus.name());
            t.putString("Lesson", safe(lesson));
            return t;
        }

        public static DeathHistoryEntry fromTag(CompoundTag t) {
            return new DeathHistoryEntry(
                t.getLong("Seq"),
                orDefault(t.getString("Victim"), "OWNER"),
                t.contains("Day") ? t.getLong("Day") : -1L,
                normalizeDim(t.getString("Dim")),
                orDefault(t.getString("Coords"), "Unknown"),
                orDefault(t.getString("Cause"), "unknown"),
                orDefault(t.getString("Lost"), "unknown"),
                orDefault(t.getString("Rec"), "unknown"),
                orDefault(t.getString("RecLoc"), "unknown"),
                RecoveryStatus.fromString(t.getString("RecStatus")),
                orDefault(t.getString("Lesson"), "")
            );
        }
    }

    public record SessionSnapshot(
        int sessionNum,
        long day,
        String dimension,
        String lastLocation,
        String accomplishments,
        String newResources,
        String deathsOrLosses,
        String completedProjects,
        String remainingProjects,
        String nextObjective,
        String unresolvedInfo
    ) {
        public String toFormattedSummary() {
            return String.format(
                "Session #%d (%s | %s | Loc: %s)\n- Accomplishments: %s\n- Resources: %s\n- Deaths/Losses: %s\n- Completed: %s\n- Remaining: %s\n- Next: %s\n- Unresolved: %s",
                sessionNum, day >= 0 ? "Day " + day : "day=unknown", dimension, lastLocation,
                accomplishments, newResources, deathsOrLosses, completedProjects, remainingProjects,
                nextObjective, unresolvedInfo
            );
        }

        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putInt("Num", sessionNum);
            t.putLong("Day", day);
            t.putString("Dim", safe(dimension));
            t.putString("Loc", safe(lastLocation));
            t.putString("Acc", safe(accomplishments));
            t.putString("Res", safe(newResources));
            t.putString("Loss", safe(deathsOrLosses));
            t.putString("Comp", safe(completedProjects));
            t.putString("Rem", safe(remainingProjects));
            t.putString("Next", safe(nextObjective));
            t.putString("Unres", safe(unresolvedInfo));
            return t;
        }

        public static SessionSnapshot fromTag(CompoundTag t) {
            return new SessionSnapshot(
                Math.max(1, t.getInt("Num")),
                t.contains("Day") ? t.getLong("Day") : -1L,
                normalizeDim(t.getString("Dim")),
                orDefault(t.getString("Loc"), "unknown"),
                orDefault(t.getString("Acc"), "none recorded"),
                orDefault(t.getString("Res"), "unknown"),
                orDefault(t.getString("Loss"), "none recorded"),
                orDefault(t.getString("Comp"), "none"),
                orDefault(t.getString("Rem"), "none"),
                orDefault(t.getString("Next"), "unknown"),
                orDefault(t.getString("Unres"), "none")
            );
        }
    }

    public record ParseResult(String cleanedText, int appliedCount, List<MilestoneEntry> appliedEntries) {}

    // ---- Instance State (owned per world by ZainSavedData) ----
    private final WorldIdentity identity = new WorldIdentity();
    private final List<MilestoneEntry> milestones = new ArrayList<>();
    private final List<SpatialRecord> spatialRecords = new ArrayList<>();
    private final List<StorageRecord> storageRecords = new ArrayList<>();
    private final List<ProjectRecord> projects = new ArrayList<>();
    private final List<DeathHistoryEntry> deathHistory = new ArrayList<>();
    private final List<SessionSnapshot> sessions = new ArrayList<>();
    private final List<String> compressedArchives = new ArrayList<>();
    private long nextMilestoneSeq = 1L;
    private long nextDeathSeq = 1L;
    private int nextSessionNum = 1;

    public synchronized WorldIdentity getIdentity() { return identity; }
    public synchronized List<MilestoneEntry> getMilestones() { return List.copyOf(milestones); }
    public synchronized List<SpatialRecord> getSpatialRecords() { return List.copyOf(spatialRecords); }
    public synchronized List<StorageRecord> getStorageRecords() { return List.copyOf(storageRecords); }
    public synchronized List<ProjectRecord> getProjects() { return List.copyOf(projects); }
    public synchronized List<DeathHistoryEntry> getDeathHistory() { return List.copyOf(deathHistory); }
    public synchronized List<SessionSnapshot> getSessions() { return List.copyOf(sessions); }

    // ---- Append-Only Ledger & Registry Mutations ----

    public synchronized MilestoneEntry appendMilestone(
        long day, String dimension, EventType type, String summary, String coords,
        VerificationStatus status, String source
    ) {
        if (summary == null || summary.isBlank()) return null;
        String cleanSum = summary.trim().replace('\n', ' ');
        if (cleanSum.length() > 180) cleanSum = cleanSum.substring(0, 180);
        String dim = normalizeDim(dimension);
        String c = normalizeCoords(coords);
        // Prevent exact duplicate back-to-back entries
        if (!milestones.isEmpty()) {
            MilestoneEntry last = milestones.get(milestones.size() - 1);
            if (last.day() == day && last.dimension().equals(dim)
                && last.type() == type && last.summary().equalsIgnoreCase(cleanSum)) {
                return last;
            }
        }
        if (milestones.size() >= MAX_MILESTONES) {
            compressOldestNonPermanentMilestones();
        }
        MilestoneEntry entry = new MilestoneEntry(
            nextMilestoneSeq++, day, dim, type, cleanSum, c,
            status == null ? VerificationStatus.CONFIRMED : status,
            source == null || source.isBlank() ? "world_event" : source,
            System.currentTimeMillis()
        );
        milestones.add(entry);
        return entry;
    }

    private void compressOldestNonPermanentMilestones() {
        // Never discard Day 1 entries, combat/death milestones, or major builds — compress oldest NOTE/INVENTORY slice
        int removeIdx = -1;
        for (int i = 0; i < milestones.size(); i++) {
            MilestoneEntry m = milestones.get(i);
            if (m.day() != 1L && (m.type() == EventType.NOTE || m.type() == EventType.INVENTORY)) {
                removeIdx = i;
                break;
            }
        }
        if (removeIdx < 0) return;
        MilestoneEntry old = milestones.remove(removeIdx);
        String archiveLine = old.dayLabel() + " [" + old.dimension() + "/" + old.type().name() + "]: " + old.summary();
        if (compressedArchives.size() >= 64) {
            compressedArchives.remove(0);
        }
        compressedArchives.add(archiveLine);
    }

    public synchronized void upsertSpatial(SpatialRecord record) {
        if (record == null || record.name().isBlank()) return;
        for (int i = 0; i < spatialRecords.size(); i++) {
            SpatialRecord ex = spatialRecords.get(i);
            if (ex.name().equalsIgnoreCase(record.name()) && ex.dimension().equals(record.dimension())) {
                spatialRecords.set(i, record);
                return;
            }
        }
        if (spatialRecords.size() >= MAX_SPATIAL) {
            spatialRecords.remove(0);
        }
        spatialRecords.add(record);
    }

    public synchronized void upsertStorage(StorageRecord record) {
        if (record == null || record.chestName().isBlank()) return;
        for (int i = 0; i < storageRecords.size(); i++) {
            StorageRecord ex = storageRecords.get(i);
            if (ex.chestName().equalsIgnoreCase(record.chestName()) && ex.dimension().equals(record.dimension())) {
                storageRecords.set(i, record);
                return;
            }
        }
        if (storageRecords.size() >= MAX_STORAGE) {
            storageRecords.remove(0);
        }
        storageRecords.add(record);
    }

    public synchronized void upsertProject(ProjectRecord record) {
        if (record == null || record.name().isBlank()) return;
        for (int i = 0; i < projects.size(); i++) {
            if (projects.get(i).name().equalsIgnoreCase(record.name())) {
                projects.set(i, record);
                return;
            }
        }
        if (projects.size() >= MAX_PROJECTS) {
            projects.remove(0);
        }
        projects.add(record);
    }

    public synchronized DeathHistoryEntry appendDeathRecord(
        String victim, long day, String dimension, String coords, String cause,
        String itemsLost, RecoveryStatus status, String lesson
    ) {
        DeathHistoryEntry entry = new DeathHistoryEntry(
            nextDeathSeq++,
            orDefault(victim, "OWNER"),
            day,
            normalizeDim(dimension),
            normalizeCoords(coords),
            orDefault(cause, "unknown"),
            orDefault(itemsLost, "unknown"),
            "unknown",
            "unknown",
            status == null ? RecoveryStatus.UNRESOLVED : status,
            safe(lesson)
        );
        if (deathHistory.size() >= MAX_DEATHS) {
            deathHistory.remove(0);
        }
        deathHistory.add(entry);
        appendMilestone(day, entry.dimension(), EventType.COMBAT,
            entry.victim() + " died (" + entry.cause() + "). Recovery: " + entry.recoveryStatus().name(),
            entry.coords(), VerificationStatus.CONFIRMED, "death_event");
        return entry;
    }

    public synchronized SessionSnapshot recordSessionEnd(ServerLevel sl, ZainEntity zain, ZainSavedData data) {
        long day = sl != null ? ZainCampaignManager.getWorldDay(sl) : -1L;
        String dim = sl != null ? normalizeDim(sl.dimension().location().toString()) : "unknown";
        String loc = zain != null ? zain.blockPosition().toShortString() : "unknown";

        List<String> openProj = new ArrayList<>();
        List<String> doneProj = new ArrayList<>();
        for (ProjectRecord p : projects) {
            if (p.status() == ProjectStatus.COMPLETED) doneProj.add(p.name());
            else if (p.status().isOpen()) openProj.add(p.name() + "(" + p.status().name() + ")");
        }
        String recentAcc = milestones.isEmpty() ? "none recorded"
            : milestones.get(milestones.size() - 1).toShortLine();
        long unresolvedDeaths = deathHistory.stream().filter(d -> d.recoveryStatus() == RecoveryStatus.UNRESOLVED).count();
        String losses = unresolvedDeaths > 0 ? (unresolvedDeaths + " unresolved death recovery record(s)") : "none recorded";
        String nextObj = !openProj.isEmpty() ? openProj.get(0)
            : (data != null && data.getCurrentTask() != null && !data.getCurrentTask().isBlank() ? data.getCurrentTask() : "unknown");
        SessionSnapshot snap = new SessionSnapshot(
            nextSessionNum++, day, dim, loc, recentAcc,
            "check inventory/storage registry",
            losses,
            doneProj.isEmpty() ? "none" : String.join(", ", doneProj),
            openProj.isEmpty() ? "none" : String.join(", ", openProj),
            nextObj,
            unresolvedDeaths > 0 ? "death item recovery unconfirmed" : "none"
        );
        if (sessions.size() >= MAX_SESSIONS) {
            sessions.remove(0);
        }
        sessions.add(snap);
        if (data != null) data.setDirty();
        return snap;
    }

    // ---- [MEM_UPDATE] Protocol Formatter & Parser ----

    public static String formatMemUpdate(long day, String dim, String type, String summary, String coords) {
        String d = day >= 0 ? String.valueOf(day) : "unknown";
        String cleanSum = summary == null ? "" : summary.replace('"', '\'').replace('\n', ' ').trim();
        return "[MEM_UPDATE]\n"
            + "day=" + d + "\n"
            + "dim=" + normalizeDim(dim) + "\n"
            + "type=" + (type == null || type.isBlank() ? "note" : type.trim().toLowerCase(Locale.ROOT)) + "\n"
            + "summary=\"" + cleanSum + "\"\n"
            + "coords=\"" + normalizeCoords(coords) + "\"\n"
            + "[/MEM_UPDATE]";
    }

    public static ParseResult parseAndApplyMemUpdates(String rawText, ZainSavedData data, String source) {
        if (rawText == null || rawText.isBlank() || data == null) {
            return new ParseResult(rawText == null ? "" : rawText, 0, List.of());
        }
        Matcher m = MEM_UPDATE_PATTERN.matcher(rawText);
        if (!m.find()) {
            return new ParseResult(rawText, 0, List.of());
        }
        m.reset();
        ZainWorldChronicle ch = data.getChronicle();
        List<MilestoneEntry> applied = new ArrayList<>();
        StringBuffer cleaned = new StringBuffer();
        while (m.find()) {
            String block = m.group(1);
            long day = -1L;
            String dim = "unknown";
            EventType type = EventType.NOTE;
            String summary = "";
            String coords = "unknown";
            Matcher kv = KV_PATTERN.matcher(block);
            while (kv.find()) {
                String k = kv.group(1).toLowerCase(Locale.ROOT);
                String v = stripQuotes(kv.group(2));
                switch (k) {
                    case "day" -> {
                        try {
                            day = Long.parseLong(v);
                            if (day < 0) day = -1L;
                        } catch (NumberFormatException ignored) {
                            day = -1L;
                        }
                    }
                    case "dim" -> dim = normalizeDim(v);
                    case "type" -> type = EventType.fromString(v);
                    case "summary" -> summary = v;
                    case "coords" -> coords = normalizeCoords(v);
                    default -> {}
                }
            }
            if (!summary.isBlank() && !isHypotheticalSummary(summary)) {
                MilestoneEntry entry = ch.appendMilestone(
                    day, dim, type, summary, coords, VerificationStatus.CONFIRMED, source
                );
                if (entry != null) {
                    applied.add(entry);
                    if (type == EventType.SPATIAL && !"unknown".equalsIgnoreCase(coords) && !"none".equalsIgnoreCase(coords)) {
                        ch.upsertSpatial(new SpatialRecord(
                            summary.length() > 40 ? summary.substring(0, 40) : summary,
                            LocationCategory.IMPORTANT_STRUCTURE, dim, coords, day,
                            summary, "unknown", "unknown", "unknown", "none", "confirmed", "none",
                            VerificationStatus.CONFIRMED
                        ));
                    }
                }
            }
            m.appendReplacement(cleaned, "");
        }
        m.appendTail(cleaned);
        if (!applied.isEmpty()) {
            data.setDirty();
        }
        return new ParseResult(cleaned.toString().replaceAll("\\n{3,}", "\n\n").trim(), applied.size(), applied);
    }

    private static boolean isHypotheticalSummary(String s) {
        String l = s.toLowerCase(Locale.ROOT);
        return l.contains("maybe ") || l.contains("might ") || l.contains("could build")
            || l.contains("could ") || l.contains("would ") || l.contains("plan to ")
            || l.contains("try to ") || l.contains("let's ")
            || l.contains("suggest ") || l.contains("we should ") || l.contains("example");
    }

    // ---- Honest Natural-Language History Query Engine ----

    public static String tryAnswerHistoryQuery(String query, ZainSavedData data, ServerLevel sl, ZainEntity zain) {
        if (query == null || query.isBlank() || data == null) return null;
        String l = query.toLowerCase(Locale.ROOT).trim();
        ZainWorldChronicle ch = data.getChronicle();

        boolean asksDay = DAY_QUERY_PATTERN.matcher(l).find()
            && (l.contains("what") || l.contains("did") || l.contains("build") || l.contains("happen") || l.contains("kya"));
        boolean asksBase = (l.contains("where") || l.contains("coord") || l.contains("kahan"))
            && (l.contains("main base") || l.contains("home") || l.contains("base"));
        boolean asksPortal = (l.contains("where") || l.contains("coord") || l.contains("kahan"))
            && l.contains("portal");
        boolean asksProjects = (l.contains("unfinished") || l.contains("active") || l.contains("ongoing") || l.contains("remaining"))
            && (l.contains("project") || l.contains("build") || l.contains("task"));
        boolean asksDeath = l.contains("where did i die") || l.contains("death history") || l.contains("death coord")
            || l.contains("recover") && (l.contains("diamond") || l.contains("item") || l.contains("gear"));
        boolean asksLastSession = l.contains("last session") || l.contains("previous session");
        boolean asksHistory = l.contains("complete minecraft history") || l.contains("full history")
            || l.contains("milestone ledger") || l.contains("show me our history") || l.contains("world history");

        if (!asksDay && !asksBase && !asksPortal && !asksProjects && !asksDeath && !asksLastSession && !asksHistory) {
            return null;
        }

        if (asksDay) {
            Matcher dm = DAY_QUERY_PATTERN.matcher(l);
            if (dm.find()) {
                long targetDay;
                try {
                    targetDay = Long.parseLong(dm.group(1));
                } catch (NumberFormatException ignored) {
                    return MISSING_MEMORY_REPLY;
                }
                List<MilestoneEntry> matches = new ArrayList<>();
                synchronized (ch) {
                    for (MilestoneEntry e : ch.milestones) {
                        if (e.day() == targetDay) matches.add(e);
                    }
                }
                if (matches.isEmpty()) return MISSING_MEMORY_REPLY;
                StringBuilder sb = new StringBuilder("Confirmed records for Day " + targetDay + ":\n");
                for (MilestoneEntry e : matches) sb.append("- ").append(e.toShortLine()).append("\n");
                return sb.toString().trim();
            }
        }
        if (asksBase) {
            BlockPos home = data.getHome("minecraft:overworld");
            String homeLine = home != null
                ? ("Confirmed Overworld Home: X=" + home.getX() + ", Y=" + home.getY() + ", Z=" + home.getZ())
                : null;
            List<SpatialRecord> bases = new ArrayList<>();
            synchronized (ch) {
                for (SpatialRecord r : ch.spatialRecords) {
                    if (r.category() == LocationCategory.MAIN_BASE || r.name().toLowerCase(Locale.ROOT).contains("base")) {
                        bases.add(r);
                    }
                }
            }
            if (homeLine == null && bases.isEmpty()) return MISSING_MEMORY_REPLY;
            StringBuilder sb = new StringBuilder();
            if (homeLine != null) sb.append(homeLine).append("\n");
            for (SpatialRecord r : bases) sb.append("- ").append(r.toShortLine()).append("\n");
            return sb.toString().trim();
        }
        if (asksPortal) {
            StringBuilder sb = new StringBuilder();
            for (String d : new String[] { "minecraft:overworld", "minecraft:the_nether", "minecraft:the_end" }) {
                BlockPos pp = data.getPortalPos(d);
                if (pp != null) {
                    sb.append("- ").append(normalizeDim(d)).append(" portal: X=")
                        .append(pp.getX()).append(", Y=").append(pp.getY()).append(", Z=").append(pp.getZ()).append("\n");
                }
            }
            synchronized (ch) {
                for (SpatialRecord r : ch.spatialRecords) {
                    if (r.category() == LocationCategory.NETHER_PORTAL || r.name().toLowerCase(Locale.ROOT).contains("portal")) {
                        sb.append("- ").append(r.toShortLine()).append("\n");
                    }
                }
            }
            if (sb.isEmpty()) return MISSING_MEMORY_REPLY;
            return "Confirmed portal records:\n" + sb.toString().trim();
        }
        if (asksProjects) {
            List<ProjectRecord> open = new ArrayList<>();
            synchronized (ch) {
                for (ProjectRecord p : ch.projects) {
                    if (p.status().isOpen()) open.add(p);
                }
            }
            if (open.isEmpty()) {
                return "No unfinished projects are currently recorded in the Chronicle (active BuildPlan: "
                    + (data.getActiveBuildPlan() != null && !data.getActiveBuildPlan().isComplete()
                        ? data.getActiveBuildPlan().getName() : "none") + ").";
            }
            StringBuilder sb = new StringBuilder("Unfinished projects:\n");
            for (ProjectRecord p : open) sb.append("- ").append(p.toShortLine()).append("\n");
            return sb.toString().trim();
        }
        if (asksDeath) {
            synchronized (ch) {
                if (ch.deathHistory.isEmpty() && !data.isOwnerDeathPending()) {
                    return MISSING_MEMORY_REPLY;
                }
                StringBuilder sb = new StringBuilder("Death & recovery records:\n");
                if (data.isOwnerDeathPending() && data.getOwnerDeathPos() != null) {
                    sb.append("- Latest owner death marker [UNRESOLVED]: ")
                        .append(data.getOwnerDeathPos().toShortString())
                        .append(" [").append(data.getOwnerDeathDimension()).append("]\n");
                }
                int start = Math.max(0, ch.deathHistory.size() - 6);
                for (int i = start; i < ch.deathHistory.size(); i++) {
                    sb.append("- ").append(ch.deathHistory.get(i).toShortLine()).append("\n");
                }
                return sb.toString().trim();
            }
        }
        if (asksLastSession) {
            synchronized (ch) {
                if (ch.sessions.isEmpty()) return MISSING_MEMORY_REPLY;
                return ch.sessions.get(ch.sessions.size() - 1).toFormattedSummary();
            }
        }
        if (asksHistory) {
            return ch.buildLedgerReport(18);
        }
        return null;
    }

    // ---- Session Start / End & Formatted Layer Reports ----

    public synchronized String buildSessionStartRecap(long currentDay, String currentDim) {
        if (milestones.isEmpty() && spatialRecords.isEmpty() && projects.isEmpty() && deathHistory.isEmpty()) {
            return "";
        }
        long latestDay = currentDay >= 0 ? currentDay : (milestones.isEmpty() ? -1L : milestones.get(milestones.size() - 1).day());
        String lastMilestone = milestones.isEmpty() ? "none recorded" : milestones.get(milestones.size() - 1).toShortLine();
        long openProjects = projects.stream().filter(p -> p.status().isOpen()).count();
        long unresolvedDeaths = deathHistory.stream().filter(d -> d.recoveryStatus() == RecoveryStatus.UNRESOLVED).count();
        return String.format(
            "Chronicle [%s | %s] Latest: %s | Locations=%d | OpenProjects=%d | UnresolvedDeaths=%d",
            latestDay >= 0 ? "Day " + latestDay : "day=unknown",
            normalizeDim(currentDim), lastMilestone, spatialRecords.size(), openProjects, unresolvedDeaths
        );
    }

    public synchronized String buildLedgerReport(int maxLines) {
        if (milestones.isEmpty() && compressedArchives.isEmpty()) {
            return "Milestone Ledger: empty. Use /zain chronicle log <type> <summary> or confirmed world events.";
        }
        StringBuilder sb = new StringBuilder("=== MILESTONE LEDGER (" + milestones.size() + " entries");
        if (!compressedArchives.isEmpty()) sb.append(", ").append(compressedArchives.size()).append(" archived");
        sb.append(") ===\n");
        if (!compressedArchives.isEmpty()) {
            sb.append("[Archived older notes: ").append(compressedArchives.size()).append("]\n");
        }
        int start = Math.max(0, milestones.size() - Math.max(1, maxLines));
        for (int i = start; i < milestones.size(); i++) {
            sb.append("- ").append(milestones.get(i).toShortLine()).append("\n");
        }
        return sb.toString().trim();
    }

    public synchronized String buildSpatialReport() {
        if (spatialRecords.isEmpty()) return "Spatial Registry: no confirmed locations saved yet.";
        StringBuilder sb = new StringBuilder("=== SPATIAL REGISTRY (" + spatialRecords.size() + ") ===\n");
        for (SpatialRecord r : spatialRecords) sb.append("- ").append(r.toShortLine()).append("\n");
        return sb.toString().trim();
    }

    public synchronized String buildStorageReport() {
        if (storageRecords.isEmpty()) return "Storage Registry: no chests documented yet.";
        StringBuilder sb = new StringBuilder("=== STORAGE REGISTRY (" + storageRecords.size() + ") ===\n");
        for (StorageRecord r : storageRecords) sb.append("- ").append(r.toShortLine()).append("\n");
        return sb.toString().trim();
    }

    public synchronized String buildProjectsReport() {
        if (projects.isEmpty()) return "Projects Registry: no projects tracked yet.";
        StringBuilder sb = new StringBuilder("=== PROJECTS & OPEN THREADS (" + projects.size() + ") ===\n");
        for (ProjectRecord p : projects) sb.append("- ").append(p.toShortLine()).append("\n");
        return sb.toString().trim();
    }

    public synchronized String buildDeathsReport() {
        if (deathHistory.isEmpty()) return "Death History: no deaths recorded.";
        StringBuilder sb = new StringBuilder("=== DEATH & RECOVERY HISTORY (" + deathHistory.size() + ") ===\n");
        for (DeathHistoryEntry d : deathHistory) sb.append("- ").append(d.toShortLine()).append("\n");
        return sb.toString().trim();
    }

    public synchronized String buildPromptContextBlock() {
        StringBuilder sb = new StringBuilder("Chronicle5L[");
        sb.append("ID=").append(identity.worldName).append("/").append(identity.gameMode);
        sb.append(" | Milestones=").append(milestones.size());
        if (!milestones.isEmpty()) {
            sb.append(" Last=").append(milestones.get(milestones.size() - 1).dayLabel())
                .append(":").append(milestones.get(milestones.size() - 1).summary());
        }
        sb.append(" | Spatial=").append(spatialRecords.size());
        sb.append(" | Storage=").append(storageRecords.size());
        long open = projects.stream().filter(p -> p.status().isOpen()).count();
        long unresDeaths = deathHistory.stream().filter(d -> d.recoveryStatus() == RecoveryStatus.UNRESOLVED).count();
        sb.append(" | OpenProj=").append(open);
        sb.append(" | UnresDeaths=").append(unresDeaths);
        sb.append("]");
        return sb.toString();
    }

    // ---- NBT Serialization (backward compatible inside ZainSavedData) ----

    public synchronized CompoundTag toTag() {
        CompoundTag root = new CompoundTag();
        root.put("Identity", identity.toTag());
        root.putLong("NextMSeq", nextMilestoneSeq);
        root.putLong("NextDSeq", nextDeathSeq);
        root.putInt("NextSNum", nextSessionNum);

        ListTag mList = new ListTag();
        for (MilestoneEntry m : milestones) mList.add(m.toTag());
        root.put("Milestones", mList);

        ListTag spList = new ListTag();
        for (SpatialRecord r : spatialRecords) spList.add(r.toTag());
        root.put("Spatial", spList);

        ListTag stList = new ListTag();
        for (StorageRecord r : storageRecords) stList.add(r.toTag());
        root.put("Storage", stList);

        ListTag pList = new ListTag();
        for (ProjectRecord p : projects) pList.add(p.toTag());
        root.put("Projects", pList);

        ListTag dList = new ListTag();
        for (DeathHistoryEntry d : deathHistory) dList.add(d.toTag());
        root.put("Deaths", dList);

        ListTag sList = new ListTag();
        for (SessionSnapshot s : sessions) sList.add(s.toTag());
        root.put("Sessions", sList);

        ListTag aList = new ListTag();
        for (String a : compressedArchives) {
            CompoundTag at = new CompoundTag();
            at.putString("Text", a);
            aList.add(at);
        }
        root.put("Archives", aList);
        return root;
    }

    public synchronized void loadFromTag(CompoundTag root) {
        if (root == null) return;
        if (root.contains("Identity", Tag.TAG_COMPOUND)) {
            identity.loadFromTag(root.getCompound("Identity"));
        }
        nextMilestoneSeq = Math.max(1L, root.getLong("NextMSeq"));
        nextDeathSeq = Math.max(1L, root.getLong("NextDSeq"));
        nextSessionNum = Math.max(1, root.getInt("NextSNum"));

        milestones.clear();
        if (root.contains("Milestones", Tag.TAG_LIST)) {
            ListTag l = root.getList("Milestones", Tag.TAG_COMPOUND);
            for (int i = 0; i < l.size() && milestones.size() < MAX_MILESTONES; i++) {
                milestones.add(MilestoneEntry.fromTag(l.getCompound(i)));
            }
        }
        spatialRecords.clear();
        if (root.contains("Spatial", Tag.TAG_LIST)) {
            ListTag l = root.getList("Spatial", Tag.TAG_COMPOUND);
            for (int i = 0; i < l.size() && spatialRecords.size() < MAX_SPATIAL; i++) {
                spatialRecords.add(SpatialRecord.fromTag(l.getCompound(i)));
            }
        }
        storageRecords.clear();
        if (root.contains("Storage", Tag.TAG_LIST)) {
            ListTag l = root.getList("Storage", Tag.TAG_COMPOUND);
            for (int i = 0; i < l.size() && storageRecords.size() < MAX_STORAGE; i++) {
                storageRecords.add(StorageRecord.fromTag(l.getCompound(i)));
            }
        }
        projects.clear();
        if (root.contains("Projects", Tag.TAG_LIST)) {
            ListTag l = root.getList("Projects", Tag.TAG_COMPOUND);
            for (int i = 0; i < l.size() && projects.size() < MAX_PROJECTS; i++) {
                projects.add(ProjectRecord.fromTag(l.getCompound(i)));
            }
        }
        deathHistory.clear();
        if (root.contains("Deaths", Tag.TAG_LIST)) {
            ListTag l = root.getList("Deaths", Tag.TAG_COMPOUND);
            for (int i = 0; i < l.size() && deathHistory.size() < MAX_DEATHS; i++) {
                deathHistory.add(DeathHistoryEntry.fromTag(l.getCompound(i)));
            }
        }
        sessions.clear();
        if (root.contains("Sessions", Tag.TAG_LIST)) {
            ListTag l = root.getList("Sessions", Tag.TAG_COMPOUND);
            for (int i = 0; i < l.size() && sessions.size() < MAX_SESSIONS; i++) {
                sessions.add(SessionSnapshot.fromTag(l.getCompound(i)));
            }
        }
        compressedArchives.clear();
        if (root.contains("Archives", Tag.TAG_LIST)) {
            ListTag l = root.getList("Archives", Tag.TAG_COMPOUND);
            for (int i = 0; i < l.size() && compressedArchives.size() < 64; i++) {
                String txt = l.getCompound(i).getString("Text");
                if (!txt.isBlank()) compressedArchives.add(txt);
            }
        }
    }

    // ---- Helpers ----

    public static String normalizeDim(String raw) {
        if (raw == null || raw.isBlank()) return "unknown";
        String l = raw.trim().toLowerCase(Locale.ROOT);
        if (l.contains("overworld")) return "overworld";
        if (l.contains("nether")) return "nether";
        if (l.contains("end")) return "end";
        return "unknown";
    }

    public static String normalizeCoords(String raw) {
        if (raw == null || raw.isBlank()) return "unknown";
        String t = raw.trim();
        if (t.equalsIgnoreCase("none") || t.equalsIgnoreCase("unknown")) return t.toLowerCase(Locale.ROOT);
        return t;
    }

    private static String stripQuotes(String s) {
        String t = s.trim();
        if (t.length() >= 2 && ((t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("'") && t.endsWith("'")))) {
            return t.substring(1, t.length() - 1).trim();
        }
        return t;
    }

    private static String safe(String s) { return s == null ? "" : s; }
    private static String orDefault(String s, String def) { return (s == null || s.isBlank()) ? def : s; }
}
