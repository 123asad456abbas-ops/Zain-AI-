package com.zainai.network;

import com.zainai.ai.NaturalCommandParser;
import com.zainai.brain.ZainBrainCore;
import com.zainai.brain.ZainUnifiedBrainEngine;
import com.zainai.building.BuildPlan;
import com.zainai.building.ProceduralHouseBuilder;
import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.data.ZainWorldChronicle;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import com.zainai.entity.ai.ZainCampaignManager;
import com.zainai.entity.ai.ZainEconomyManager;
import com.zainai.expansion.ZainTradingManager;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;

import java.util.function.Supplier;

/**
 * Handles control actions sent from the in-game Zain AI Control Centre:
 * Task Pause / Resume / Cancel, Build Approve / Cancel, and AI Command dispatch.
 *
 * STRICT SERVER-SIDE PERMISSION CHECK: only the companion owner (or server operator level >= 2)
 * can execute actions. Non-owners receive an honest DENIED status.
 */
public final class C2SDashboardActionPacket {
    public enum Action {
        PAUSE_TASK,
        RESUME_TASK,
        CANCEL_TASK,
        APPROVE_BUILD,
        CANCEL_BUILD,
        PREPARE_BUILD_MATERIALS,
        SEND_COMMAND,
        ADD_WAYPOINT,
        DELETE_WAYPOINT,
        GO_TO_LOCATION
    }

    private final Action action;
    private final String payload;

    public C2SDashboardActionPacket(Action action, String payload) {
        this.action = action == null ? Action.SEND_COMMAND : action;
        this.payload = payload == null ? "" : (payload.length() > 256 ? payload.substring(0, 256) : payload);
    }

    public static void encode(C2SDashboardActionPacket msg, FriendlyByteBuf buf) {
        buf.writeEnum(msg.action);
        buf.writeUtf(msg.payload, 256);
    }

    public static C2SDashboardActionPacket decode(FriendlyByteBuf buf) {
        return new C2SDashboardActionPacket(buf.readEnum(Action.class), buf.readUtf(256));
    }

    public static void handle(C2SDashboardActionPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;
            ServerLevel sl = player.serverLevel();
            ZainSavedData data = ZainSavedData.get(sl);
            ZainEntity zain = ZainEntity.findExisting(sl);

            if (!C2SZainCommandPacket.hasControlPermission(player, data)) {
                sendResult(player, zain, data, "DENIED", "Only the companion owner or server operator can control Zain AI.");
                return;
            }

            String status = "OK";
            String response = "Done.";

            switch (msg.action) {
                case PAUSE_TASK -> {
                    ZainUnifiedBrainEngine.handleOwnerPause(zain, sl, data, "Paused from Dashboard");
                    if (zain != null) {
                        zain.setCurrentTask("Paused by owner");
                        zain.syncSnapshotToOwner();
                    }
                    response = "AI autonomous tasks paused.";
                }
                case RESUME_TASK -> {
                    if (zain != null) {
                        zain.setAutonomous(true);
                        ZainUnifiedBrainEngine.handleOwnerResume(zain, sl, data, player);
                        zain.syncSnapshotToOwner();
                        response = "AI tasks resumed.";
                    } else {
                        data.setAutonomyPaused(false);
                        status = "PARTIAL";
                        response = "Autonomy unpaused (Zain is not spawned in this dimension).";
                    }
                }
                case CANCEL_TASK -> {
                    String taskId = msg.payload.trim();
                    boolean cancelledAny = false;
                    if (!taskId.isEmpty()) {
                        for (ZainBrainCore.BrainTask bt : data.getBrainTasks()) {
                            if (bt.id.equalsIgnoreCase(taskId)) {
                                bt.status = ZainBrainCore.TaskState.CANCELLED;
                                bt.failureReason = "Cancelled by owner from Dashboard";
                                data.upsertBrainTask(bt);
                                cancelledAny = true;
                                break;
                            }
                        }
                    }
                    if (zain != null) {
                        ZainUnifiedBrainEngine.handleOwnerPause(zain, sl, data, "Cancelled from Dashboard");
                        zain.setResumeBuildWhenGathered(false);
                        zain.clearPendingChestTask();
                        zain.setZainState(ZainState.FOLLOW);
                        zain.setCurrentTask("Following " + player.getGameProfile().getName());
                        zain.syncSnapshotToOwner();
                        cancelledAny = true;
                    }
                    if (cancelledAny) {
                        response = taskId.isEmpty() ? "Cancelled active task and returned to follow." : ("Cancelled task " + taskId + ".");
                    } else {
                        status = "FAILED";
                        response = "No matching active or queued task to cancel.";
                    }
                }
                case APPROVE_BUILD -> {
                    BuildPlan plan = data.getActiveBuildPlan();
                    if (plan == null) {
                        status = "FAILED";
                        response = "No active build plan waiting for approval.";
                    } else if (plan.isComplete()) {
                        status = "FAILED";
                        response = "Build plan '" + plan.getName() + "' is already completed.";
                    } else {
                        plan.setApproved(true);
                        data.setActiveBuildPlan(plan);
                        if (zain != null) {
                            zain.markOwnerCommandActive(1200L);
                            zain.setZainState(ZainState.BUILD);
                            zain.setMood(ZainMood.FOCUSED);
                            zain.setCurrentTask("Building " + plan.getName());
                            zain.syncSnapshotToOwner();
                            response = "Approved and started build: " + plan.getName();
                        } else {
                            status = "PARTIAL";
                            response = "Approved '" + plan.getName() + "' (will build when Zain loads).";
                        }
                    }
                }
                case CANCEL_BUILD -> {
                    BuildPlan plan = data.getActiveBuildPlan();
                    if (plan == null) {
                        status = "FAILED";
                        response = "No active build plan to cancel.";
                    } else {
                        String oldName = plan.getName();
                        data.setActiveBuildPlan(null);
                        if (zain != null) {
                            zain.setResumeBuildWhenGathered(false);
                            zain.setZainState(ZainState.FOLLOW);
                            zain.setCurrentTask("Build plan cancelled");
                            zain.syncSnapshotToOwner();
                        }
                        response = "Cancelled build plan: " + oldName;
                    }
                }
                case PREPARE_BUILD_MATERIALS -> {
                    BuildPlan plan = data.getActiveBuildPlan();
                    if (plan == null) {
                        status = "FAILED";
                        response = "No active build plan to prepare materials for.";
                        break;
                    }
                    ZainEconomyManager.BuildPrepResult prep = ZainEconomyManager.prepareMaterialsForBuild(zain, sl, player, data, plan);
                    String tradeHint = ZainTradingManager.findTradesForMissingMaterials(zain, sl, data, prep.missingMaterials());
                    response = tradeHint.isEmpty() ? prep.summary() : (prep.summary() + " " + tradeHint);
                    if (zain != null) zain.syncSnapshotToOwner();
                }
                case SEND_COMMAND -> {
                    String cmd = msg.payload.trim();
                    if (cmd.isEmpty()) {
                        status = "FAILED";
                        response = "Command cannot be empty.";
                        break;
                    }
                    // 1. Check honest world-history queries first
                    String histReply = ZainWorldChronicle.tryAnswerHistoryQuery(cmd, data, sl, zain);
                    if (histReply != null && !histReply.isBlank()) {
                        response = histReply.replace('\n', ' ');
                        break;
                    }
                    // 2. Smart Storage commands (works with confirmed chests even if offline, retrieves when online)
                    String storageReply = ZainEconomyManager.tryHandleStorageCommand(cmd, zain, sl, player, data);
                    if (storageReply != null && !storageReply.isBlank()) {
                        response = storageReply.replace('\n', ' ');
                        break;
                    }
                    // 3. Intelligent Villager Trading commands
                    String tradeReply = ZainTradingManager.tryHandleTradingCommand(cmd, zain, sl, player, data);
                    if (tradeReply != null && !tradeReply.isBlank()) {
                        response = tradeReply.replace('\n', ' ');
                        break;
                    }
                    // 4. Advanced Building commands (integrated with Storage + Trading prep)
                    String buildReply = tryHandleBuildingCommand(cmd, zain, sl, player, data);
                    if (buildReply != null && !buildReply.isBlank()) {
                        response = buildReply.replace('\n', ' ');
                        break;
                    }
                    // 5. Ensure Zain exists (or honestly report respawn countdown)
                    if (zain == null) {
                        if (data.isPendingRespawn()) {
                            status = "FAILED";
                            response = "Zain is recovering and pending respawn.";
                        } else {
                            status = "FAILED";
                            response = "Zain is offline / not loaded in this dimension.";
                        }
                        break;
                    }
                    // 6. Parse via real NaturalCommandParser (never fake unsupported commands!)
                    NaturalCommandParser.ParsedIntent parsed = NaturalCommandParser.parse(cmd, false);
                    if (parsed == null) {
                        status = "UNSUPPORTED";
                        response = "Unsupported command. Try: follow me, organize my storage, find nearby villagers, build a wooden house, prepare materials, check building progress, stop.";
                        break;
                    }
                    String p = parsed.parameter() == null ? "" : parsed.parameter();
                    if ("BUILD".equals(parsed.mode() == null ? "" : parsed.mode().name()) && (p.isBlank() || "selected".equalsIgnoreCase(p))) {
                        BuildPlan bp = data.getActiveBuildPlan();
                        if (bp != null && !bp.isComplete()) {
                            bp.setApproved(true);
                            data.setActiveBuildPlan(bp);
                            zain.setZainState(ZainState.BUILD);
                            zain.setCurrentTask("Building " + bp.getName());
                            zain.syncSnapshotToOwner();
                            response = "Building selected project: " + bp.getName();
                            break;
                        }
                    }
                    boolean executed = C2SZainChatPacket.executeParsedIntent(zain, player, parsed);
                    if (executed) {
                        zain.syncSnapshotToOwner();
                        response = parsed.reply() != null && !parsed.reply().isBlank() ? parsed.reply() : ("Executed: " + cmd);
                    } else {
                        status = "FAILED";
                        response = "Command could not be executed right now.";
                    }
                }
                case ADD_WAYPOINT -> {
                    String name = msg.payload.trim();
                    if (name.isEmpty()) {
                        status = "FAILED";
                        response = "Waypoint name cannot be empty.";
                        break;
                    }
                    if (name.length() > 36) name = name.substring(0, 36);
                    BlockPos pPos = player.blockPosition().immutable();
                    String dimId = sl.dimension().location().toString();
                    long day = ZainCampaignManager.getWorldDay(sl);
                    data.addWaypoint(new ZainBrainCore.NamedLocation(name, "WAYPOINT", dimId, pPos, true, day));
                    data.getChronicle().upsertSpatial(new ZainWorldChronicle.SpatialRecord(
                        name, ZainWorldChronicle.LocationCategory.IMPORTANT_STRUCTURE,
                        dimId, pPos.toShortString(), day,
                        "Owner saved waypoint via Control Centre",
                        "unknown", "unknown", "unknown", "none", "active", "none",
                        ZainWorldChronicle.VerificationStatus.CONFIRMED
                    ));
                    data.setDirty();
                    response = "Saved waypoint '" + name + "' at " + pPos.toShortString() + ".";
                }
                case DELETE_WAYPOINT -> {
                    String name = msg.payload.trim();
                    if (name.isEmpty()) {
                        status = "FAILED";
                        response = "Select a saved waypoint to delete.";
                        break;
                    }
                    if (data.removeWaypoint(name)) {
                        response = "Removed waypoint '" + name + "'.";
                    } else {
                        status = "FAILED";
                        response = "Waypoint '" + name + "' not found or cannot be deleted.";
                    }
                }
                case GO_TO_LOCATION -> {
                    String[] parts = msg.payload.split("\\|", 3);
                    if (parts.length < 3) {
                        status = "FAILED";
                        response = "Invalid destination coordinates.";
                        break;
                    }
                    String[] xyz = parts[0].split(",");
                    if (xyz.length != 3) {
                        status = "FAILED";
                        response = "Invalid destination format.";
                        break;
                    }
                    if (zain == null) {
                        status = "FAILED";
                        response = data.isPendingRespawn()
                            ? "Zain is recovering and pending respawn."
                            : "Zain is offline / not loaded in this dimension.";
                        break;
                    }
                    String targetDim = parts[1].trim();
                    String targetLabel = parts[2].trim();
                    String zainDim = zain.level().dimension().location().toString();
                    if (!targetDim.isBlank() && !zainDim.equals(targetDim)) {
                        status = "FAILED";
                        response = "Cannot walk to '" + targetLabel + "' — it is in " + targetDim.replace("minecraft:", "") + ".";
                        break;
                    }
                    try {
                        int tx = Integer.parseInt(xyz[0].trim());
                        int ty = Integer.parseInt(xyz[1].trim());
                        int tz = Integer.parseInt(xyz[2].trim());
                        BlockPos dest = new BlockPos(tx, ty, tz);
                        ZainUnifiedBrainEngine.authorizeExecution(
                            zain.getUUID(), "owner", 85, "goto:" + targetLabel,
                            dest.toShortString(), "walk to " + targetLabel, sl.getGameTime(), 800);
                        zain.markOwnerCommandActive(800L);
                        zain.setZainState(ZainState.STAY);
                        zain.setCurrentTask("Heading to " + targetLabel + " (" + dest.toShortString() + ")");
                        zain.getNavigation().moveTo(tx + 0.5, ty, tz + 0.5, 1.22D);
                        zain.syncSnapshotToOwner();
                        response = "Sending Zain to '" + targetLabel + "' at " + dest.toShortString() + ".";
                    } catch (NumberFormatException ex) {
                        status = "FAILED";
                        response = "Invalid coordinate numbers.";
                    }
                }
            }
            sendResult(player, ZainEntity.findExisting(sl), data, status, response);
        });
        ctx.setPacketHandled(true);
    }

    private static String tryHandleBuildingCommand(
        String rawCmd, ZainEntity zain, ServerLevel sl, ServerPlayer player, ZainSavedData data
    ) {
        if (rawCmd == null || rawCmd.isBlank() || sl == null || player == null || data == null) return null;
        String lower = rawCmd.trim().toLowerCase(java.util.Locale.ROOT);

        if (lower.contains("building progress") || (lower.contains("check") && lower.contains("build") && lower.contains("progress"))) {
            BuildPlan plan = data.getActiveBuildPlan();
            if (plan == null) return "No active building project recorded right now.";
            return plan.getName() + " (" + plan.getWidth() + "x" + plan.getHeight() + "x" + plan.getDepth() + "): "
                + plan.getCompletionPercent() + "% (" + plan.getCurrentIndex() + "/" + plan.getSteps().size()
                + ", remaining: " + plan.getRemainingBlockCount() + "), Stage: " + plan.getCurrentStageName()
                + (plan.isApproved() ? " [APPROVED]" : " [AWAITING APPROVAL]");
        }
        if (lower.equals("pause construction") || lower.equals("pause build")) {
            ZainUnifiedBrainEngine.handleOwnerPause(zain, sl, data, "Paused construction from command");
            if (zain != null) {
                zain.setZainState(ZainState.STAY);
                zain.setCurrentTask("Construction paused");
                zain.syncSnapshotToOwner();
            }
            return "Paused construction (BuildPlan progress saved safely).";
        }
        if (lower.equals("resume construction") || lower.equals("resume build")) {
            BuildPlan plan = data.getActiveBuildPlan();
            if (plan == null || plan.isComplete()) return "No unfinished build plan to resume.";
            plan.setApproved(true);
            data.setActiveBuildPlan(plan);
            if (zain != null) {
                zain.setAutonomous(true);
                ZainUnifiedBrainEngine.handleOwnerResume(zain, sl, data, player);
                zain.setZainState(ZainState.BUILD);
                zain.setCurrentTask("Resuming " + plan.getName());
                zain.syncSnapshotToOwner();
            }
            return "Resumed construction: " + plan.getName() + " (" + plan.getCurrentStageName() + ").";
        }
        if (lower.equals("cancel this project") || lower.equals("cancel build") || lower.equals("cancel project")) {
            BuildPlan plan = data.getActiveBuildPlan();
            if (plan == null) return "No active build project to cancel.";
            String old = plan.getName();
            data.setActiveBuildPlan(null);
            if (zain != null) {
                zain.setResumeBuildWhenGathered(false);
                zain.setZainState(ZainState.FOLLOW);
                zain.setCurrentTask("Build project cancelled");
                zain.syncSnapshotToOwner();
            }
            return "Cancelled build project: " + old + ".";
        }
        if (lower.contains("prepare materials")) {
            BuildPlan plan = data.getActiveBuildPlan();
            if (plan == null) return "No active BuildPlan yet. Start a blueprint first (e.g. build a wooden house or storage room).";
            ZainEconomyManager.BuildPrepResult prep = ZainEconomyManager.prepareMaterialsForBuild(zain, sl, player, data, plan);
            String tradeHint = ZainTradingManager.findTradesForMissingMaterials(zain, sl, data, prep.missingMaterials());
            if (zain != null) zain.syncSnapshotToOwner();
            return tradeHint.isEmpty() ? prep.summary() : (prep.summary() + " " + tradeHint);
        }
        boolean isBlueprintCmd = (lower.startsWith("build ") || lower.startsWith("create ") || lower.startsWith("construct "))
            && (lower.contains("house") || lower.contains("cottage") || lower.contains("shelter")
                || lower.contains("storage") || lower.contains("warehouse") || lower.contains("farm")
                || lower.contains("barn") || lower.contains("enclosure") || lower.contains("watchtower")
                || lower.contains("tower") || lower.contains("bridge"));
        if (isBlueprintCmd) {
            BlockPos origin = player.blockPosition().relative(player.getDirection(), 4);
            BuildPlan plan = ProceduralHouseBuilder.createByRequest(
                rawCmd,
                origin,
                ZainConfig.COMMON.largeBuildPermissionThreshold.get(),
                data.getBuildMaterialCorrections()
            );
            plan.setDimensionId(sl.dimension().location().toString());
            data.setActiveBuildPlan(plan);
            ZainEconomyManager.BuildPrepResult prep = ZainEconomyManager.prepareMaterialsForBuild(zain, sl, player, data, plan);
            String tradeHint = ZainTradingManager.findTradesForMissingMaterials(zain, sl, data, prep.missingMaterials());
            if (zain != null) {
                zain.setZainState(ZainState.BUILD);
                zain.setCurrentTask(plan.isApproved() ? ("Building " + plan.getName()) : ("Awaiting approval: " + plan.getName()));
                zain.syncSnapshotToOwner();
            }
            String header = "Planned " + plan.getName() + " (" + plan.getWidth() + "x" + plan.getHeight() + "x" + plan.getDepth()
                + ", " + plan.getSteps().size() + " blocks, " + (plan.isApproved() ? "Approved" : "Awaiting Approval") + "). ";
            return header + prep.summary() + (tradeHint.isEmpty() ? "" : (" " + tradeHint));
        }
        return null;
    }

    private static void sendResult(ServerPlayer player, ZainEntity zain, ZainSavedData data, String status, String response) {
        ModNetwork.CHANNEL.send(
            PacketDistributor.PLAYER.with(() -> player),
            S2CDashboardDataPacket.fromServer(player, zain, data, status, response)
        );
    }
}
