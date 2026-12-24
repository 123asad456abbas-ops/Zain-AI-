package com.zainai.expansion;

import com.zainai.data.ZainSavedData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Locale;

/**
 * Expansion 3.0 — Authorized Multiplayer Team Intelligence.
 * Supports explicit roles, owner-only permission validation, task assignments without
 * conflicting with Zain's work, and privacy-safe team status reports.
 */
public final class ZainMultiplayerTeamManager {
    public enum TeamRole {
        OWNER,
        TRUSTED,
        BUILDER,
        MINER,
        EXPLORER,
        COMBAT_SUPPORT,
        OBSERVER;

        public static TeamRole fromString(String raw) {
            if (raw == null || raw.isBlank()) return TRUSTED;
            String n = raw.trim().toUpperCase(Locale.ROOT);
            for (TeamRole r : values()) {
                if (r.name().equals(n)) return r;
            }
            if (n.contains("BUILD")) return BUILDER;
            if (n.contains("MINE")) return MINER;
            if (n.contains("EXPLOR")) return EXPLORER;
            if (n.contains("COMB") || n.contains("FIGHT")) return COMBAT_SUPPORT;
            if (n.contains("OBS")) return OBSERVER;
            return TRUSTED;
        }
    }

    public static final class TeamMember {
        public final String playerName;
        public TeamRole role;
        public String assignedTask;

        public TeamMember(String playerName, TeamRole role, String assignedTask) {
            this.playerName = playerName == null ? "" : playerName.trim();
            this.role = role == null ? TeamRole.TRUSTED : role;
            this.assignedTask = assignedTask == null ? "" : assignedTask.trim();
        }

        public CompoundTag toTag() {
            CompoundTag t = new CompoundTag();
            t.putString("Name", playerName);
            t.putString("Role", role.name());
            t.putString("Task", assignedTask);
            return t;
        }

        public static TeamMember fromTag(CompoundTag t) {
            return new TeamMember(
                t.getString("Name"),
                TeamRole.fromString(t.getString("Role")),
                t.getString("Task")
            );
        }

        public String toShortLine() {
            String task = assignedTask.isEmpty() ? "unassigned" : assignedTask;
            return playerName + " [" + role.name() + "] -> " + task;
        }
    }

    private ZainMultiplayerTeamManager() {}

    public static boolean isOwnerOrOp(ServerPlayer player, ZainSavedData data) {
        if (player == null) return false;
        if (data.getOwnerUuid() != null && data.getOwnerUuid().equals(player.getUUID())) return true;
        if (player.getServer() != null && player.getServer().isSingleplayerOwner(player.getGameProfile())) return true;
        return player.hasPermissions(2);
    }

    public static String inviteMember(ServerPlayer actor, ZainSavedData data, String targetName, String roleRaw) {
        if (!isOwnerOrOp(actor, data)) return "§cPermission denied: only the owner or an OP can invite teammates.";
        if (targetName == null || targetName.isBlank()) return "Specify a player name.";
        TeamRole role = TeamRole.fromString(roleRaw);
        data.upsertTeamMember(new TeamMember(targetName, role, ""));
        return "§aAdded teammate §f" + targetName + " §awith role §b" + role.name() + "§a.";
    }

    public static String removeMember(ServerPlayer actor, ZainSavedData data, String targetName) {
        if (!isOwnerOrOp(actor, data)) return "§cPermission denied: only the owner or an OP can remove teammates.";
        return data.removeTeamMember(targetName)
            ? "§eRemoved teammate §f" + targetName + "§e."
            : "No teammate found named '" + targetName + "'.";
    }

    public static String assignTask(ServerPlayer actor, ZainSavedData data, String targetName, String task) {
        if (!isOwnerOrOp(actor, data)) return "§cPermission denied: only the owner or an OP can assign team tasks.";
        if (targetName == null || targetName.isBlank() || task == null || task.isBlank()) {
            return "Usage: /zain assign <player> <task>";
        }
        TeamMember existing = data.findTeamMember(targetName);
        if (existing == null) {
            existing = new TeamMember(targetName, TeamRole.TRUSTED, task);
        } else {
            existing.assignedTask = task.trim();
        }
        data.upsertTeamMember(existing);
        return "§aAssigned task to §f" + existing.playerName + "§a: " + existing.assignedTask;
    }

    public static String buildTeamReport(ZainSavedData data) {
        List<TeamMember> members = data.getTeamMembers();
        if (members.isEmpty()) return "=== TEAM ROSTER === No extra teammates registered yet (owner has full control).";
        StringBuilder sb = new StringBuilder("=== TEAM ROSTER (" + members.size() + ") ===\n");
        for (TeamMember m : members) sb.append("- ").append(m.toShortLine()).append("\n");
        return sb.toString().trim();
    }
}
