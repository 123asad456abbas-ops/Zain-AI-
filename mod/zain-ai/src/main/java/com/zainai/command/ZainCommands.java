package com.zainai.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.zainai.ZainAiMod;
import com.zainai.building.BuildPlan;
import com.zainai.data.ZainPersonality;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainBehaviourMode;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import com.zainai.entity.ai.ZainCampaignManager;
import com.zainai.entity.ai.ZainInventoryManager;
import com.zainai.entity.ai.ZainProgressionHelper;
import com.zainai.network.C2SZainChatPacket;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Registers /zain Brigadier commands for quick survival control.
 */
@Mod.EventBusSubscriber(modid = ZainAiMod.MOD_ID)
public final class ZainCommands {
    private ZainCommands() {}

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();
        d.register(Commands.literal("zain")
            .then(Commands.literal("summon").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                if (zain != null) {
                    zain.recallToOwner(player);
                    ctx.getSource().sendSuccess(() -> Component.translatable("msg.zainai.summoned"), false);
                }
                return 1;
            }))
            .then(Commands.literal("recall").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                if (zain != null) {
                    zain.recallToOwner(player);
                    zain.setZainState(ZainState.RETURN_TO_PLAYER);
                    ctx.getSource().sendSuccess(() -> Component.translatable("msg.zainai.recalled"), false);
                }
                return 1;
            }))
            .then(Commands.literal("follow").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                if (data.isIndependentMode()) {
                    ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                    if (zain != null) {
                        com.zainai.entity.ai.ZainIndependentPlanner.stopIndependentMode(zain, player.serverLevel(), data, true);
                    } else {
                        data.setIndependentMode(false);
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal("Stopped Independent Mode — Zain is following you now."), false);
                    return 1;
                }
                return setMode(ctx.getSource(), ZainState.FOLLOW);
            }))
            .then(Commands.literal("stay").executes(ctx -> setMode(ctx.getSource(), ZainState.STAY)))
            .then(Commands.literal("explore").executes(ctx -> setMode(ctx.getSource(), ZainState.EXPLORE)))
            .then(Commands.literal("farm").executes(ctx -> setMode(ctx.getSource(), ZainState.FARM)))
            .then(Commands.literal("mine")
                .then(Commands.argument("target", StringArgumentType.word()).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                    if (zain != null) {
                        String target = StringArgumentType.getString(ctx, "target");
                        zain.setResumeBuildWhenGathered(false);
                        zain.clearPendingChestTask();
                        zain.setRequestedMineTarget(target);
                        zain.setZainState(ZainState.MINE);
                        ctx.getSource().sendSuccess(() -> Component.literal("Zain is mining: " + target), false);
                    }
                    return 1;
                })))
            .then(Commands.literal("auto")
                .then(Commands.argument("enabled", BoolArgumentType.bool()).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    boolean on = BoolArgumentType.getBool(ctx, "enabled");
                    ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                    if (zain != null) {
                        zain.setAutonomous(on);
                        zain.syncSnapshotToOwner();
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal("Zain autonomous mode: " + (on ? "ON" : "OFF")), false);
                    return 1;
                })))
            .then(Commands.literal("build")
                .then(Commands.argument("type", StringArgumentType.word()).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                    if (zain != null) {
                        zain.requestQuickBuild(StringArgumentType.getString(ctx, "type"), player);
                    }
                    return 1;
                })))
            .then(Commands.literal("plan")
                .then(Commands.literal("approve").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    BuildPlan plan = data.getActiveBuildPlan();
                    if (plan == null) {
                        ctx.getSource().sendFailure(Component.literal("No pending build plan."));
                        return 0;
                    }
                    plan.setApproved(true);
                    data.setActiveBuildPlan(plan);
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    if (zain != null) {
                        zain.setZainState(ZainState.BUILD);
                        zain.setMood(ZainMood.FOCUSED);
                        zain.syncSnapshotToOwner();
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal("Approved build plan: " + plan.getName()), false);
                    return 1;
                }))
                .then(Commands.literal("cancel").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    data.setActiveBuildPlan(null);
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    if (zain != null) {
                        zain.setResumeBuildWhenGathered(false);
                        zain.clearPendingChestTask();
                        zain.setZainState(ZainState.FOLLOW);
                        zain.syncSnapshotToOwner();
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal("Cancelled build plan."), false);
                    return 1;
                })))
            .then(Commands.literal("inv").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                if (zain != null) zain.openBackpack(player);
                return 1;
            }))
            .then(Commands.literal("inventory").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                if (zain != null) zain.openBackpack(player);
                return 1;
            }))
            .then(Commands.literal("give")
                .then(Commands.argument("item", StringArgumentType.word())
                    .executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                        if (zain != null) zain.giveItemToOwner(player, StringArgumentType.getString(ctx, "item"), 4);
                        return 1;
                    })
                    .then(Commands.argument("count", IntegerArgumentType.integer(1, 64))
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                            if (zain != null) {
                                zain.giveItemToOwner(player,
                                    StringArgumentType.getString(ctx, "item"),
                                    IntegerArgumentType.getInteger(ctx, "count"));
                            }
                            return 1;
                        }))))
            .then(Commands.literal("drop")
                .then(Commands.argument("item", StringArgumentType.word())
                    .executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                        if (zain != null) zain.giveItemToOwner(player, StringArgumentType.getString(ctx, "item"), 1);
                        return 1;
                    })
                    .then(Commands.argument("count", IntegerArgumentType.integer(1, 64))
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                            if (zain != null) {
                                zain.giveItemToOwner(player,
                                    StringArgumentType.getString(ctx, "item"),
                                    IntegerArgumentType.getInteger(ctx, "count"));
                            }
                            return 1;
                        }))))
            .then(Commands.literal("collect")
                .then(Commands.argument("resource", StringArgumentType.word())
                    .then(Commands.argument("count", IntegerArgumentType.integer(1, 64))
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                            if (zain != null) {
                                String resource = StringArgumentType.getString(ctx, "resource");
                                int count = IntegerArgumentType.getInteger(ctx, "count");
                                zain.setResumeBuildWhenGathered(false);
                                zain.clearPendingChestTask();
                                zain.setRequestedMineTarget(resource);
                                zain.setRequestedMineCount(count);
                                zain.setZainState(ZainState.MINE);
                                zain.setCurrentTask("Collecting " + count + "x " + resource);
                                zain.syncSnapshotToOwner();
                                ctx.getSource().sendSuccess(() -> Component.literal("Zain is collecting " + count + "x " + resource), false);
                            }
                            return 1;
                        }))))
            .then(Commands.literal("attack")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                    if (zain != null) zain.setForcedCombatTargetByName(player, "nearest");
                    return 1;
                })
                .then(Commands.argument("mob", StringArgumentType.word()).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                    if (zain != null) zain.setForcedCombatTargetByName(player, StringArgumentType.getString(ctx, "mob"));
                    return 1;
                })))
            .then(Commands.literal("protect").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                if (zain != null) {
                    boolean next = !zain.isProtectMode();
                    zain.setProtectMode(next);
                    zain.setZainState(ZainState.FOLLOW);
                    zain.syncSnapshotToOwner();
                    ctx.getSource().sendSuccess(() -> Component.literal("Zain protect mode: " + (next ? "ON" : "OFF")), false);
                }
                return 1;
            }))
            .then(Commands.literal("sethome").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                if (zain != null) zain.setHomeHere(player);
                return 1;
            }))
            .then(Commands.literal("home").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                if (zain != null) zain.returnHome(player);
                return 1;
            }))
            .then(Commands.literal("say")
                .then(Commands.argument("message", StringArgumentType.greedyString()).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    C2SZainChatPacket.processPlayerMessage(player, StringArgumentType.getString(ctx, "message"));
                    return 1;
                })))
            .then(Commands.literal("fetch")
                .then(Commands.argument("item", StringArgumentType.word())
                    .executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                        String item = StringArgumentType.getString(ctx, "item");
                        if (zain != null && !zain.requestFetchFromChest(player, item, 8)) {
                            zain.giveItemToOwner(player, item, 8);
                        }
                        return 1;
                    })
                    .then(Commands.argument("count", IntegerArgumentType.integer(1, 64))
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                            String item = StringArgumentType.getString(ctx, "item");
                            int count = IntegerArgumentType.getInteger(ctx, "count");
                            if (zain != null && !zain.requestFetchFromChest(player, item, count)) {
                                zain.giveItemToOwner(player, item, count);
                            }
                            return 1;
                        }))))
            .then(Commands.literal("store").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                if (zain != null) zain.requestDepositSurplus(player);
                return 1;
            }))
            .then(Commands.literal("equip").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                if (zain != null) zain.requestEquipAndRetrieveTools(player);
                return 1;
            }))
            .then(Commands.literal("goals").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                String res = zain != null ? com.zainai.entity.ai.ZainResourcePlanner.buildStatusSummary(zain) : "not active";
                String brain = data.toBrainKnowledgeSummary();
                long unp = data.getUnproductiveCount(player.serverLevel().getGameTime());
                ctx.getSource().sendSuccess(() -> Component.literal(res + " | " + brain + " | Cooldown spots: " + unp), false);
                return 1;
            }))
            .then(Commands.literal("economy").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                String econ = zain != null
                    ? com.zainai.entity.ai.ZainEconomyManager.buildEconomySummary(zain, data)
                    : "Zain not active";
                ctx.getSource().sendSuccess(() -> Component.literal(econ), false);
                return 1;
            }))
            .then(Commands.literal("routine").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                if (zain == null) {
                    ctx.getSource().sendSuccess(() -> Component.literal("Zain not active"), false);
                    return 1;
                }
                com.zainai.entity.ai.ZainRoutineScheduler.ScheduleDecision dec =
                    com.zainai.entity.ai.ZainRoutineScheduler.evaluateBestActivity(zain, player.serverLevel(), data, player);
                ctx.getSource().sendSuccess(() -> Component.literal(
                    "Routine: " + dec.activity().name() + " (score " + dec.score() + ") — " + dec.reason()
                ), false);
                return 1;
            }))
            .then(Commands.literal("team").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                String team = zain != null
                    ? com.zainai.entity.ai.ZainTeamworkCoordinator.buildTeamSummary(zain, player.serverLevel(), data)
                    : "Zain not active";
                ctx.getSource().sendSuccess(() -> Component.literal(team), false);
                return 1;
            }))
            .then(Commands.literal("homes").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                java.util.Map<String, net.minecraft.core.BlockPos> homes = data.getDimensionHomes();
                if (homes.isEmpty()) {
                    ctx.getSource().sendSuccess(() -> Component.literal("No dimension homes saved yet. Use /zain sethome."), false);
                    return 1;
                }
                StringBuilder sb = new StringBuilder("Homes: ");
                boolean first = true;
                for (java.util.Map.Entry<String, net.minecraft.core.BlockPos> e : homes.entrySet()) {
                    if (!first) sb.append(" | ");
                    first = false;
                    sb.append(ZainEntity.formatDimensionName(e.getKey())).append("=").append(e.getValue().toShortString());
                }
                String msg = sb.toString();
                ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                return 1;
            }))
            .then(Commands.literal("chests").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                String msg = com.zainai.entity.ai.ZainEconomyManager.buildChestIndexSummary(data);
                ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                return 1;
            }))
            .then(Commands.literal("config").executes(ctx -> {
                String msg = String.format(
                    "StrictBuild:%s | Table3x3:%s | ChunkLoad:%s | KeepInvDeath:%s | AutoJoin:%s | AutoRespawn:%s | SmallBridges:%s(max %d) | BossPerm:%s | Day1000Report:%s",
                    com.zainai.config.ZainConfig.COMMON.strictSurvivalBuilding.get(),
                    com.zainai.config.ZainConfig.COMMON.requireCraftingTableFor3x3.get(),
                    com.zainai.config.ZainConfig.COMMON.keepZainChunkLoaded.get(),
                    com.zainai.config.ZainConfig.COMMON.keepInventoryOnDeath.get(),
                    com.zainai.config.ZainConfig.COMMON.autoJoinOnWorldLoad.get(),
                    com.zainai.config.ZainConfig.COMMON.autoRespawnOnDeath.get(),
                    com.zainai.config.ZainConfig.COMMON.autonomousSmallBridges.get(),
                    com.zainai.config.ZainConfig.COMMON.maxAutonomousBridgeLength.get(),
                    com.zainai.config.ZainConfig.COMMON.requirePermissionForBosses.get(),
                    com.zainai.config.ZainConfig.COMMON.enableDay1000Report.get()
                );
                ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                return 1;
            }))
            .then(Commands.literal("mode")
                .then(Commands.argument("behaviour", StringArgumentType.word()).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                    ZainBehaviourMode mode = ZainBehaviourMode.fromString(StringArgumentType.getString(ctx, "behaviour"));
                    if (zain != null) zain.setBehaviourMode(mode);
                    ctx.getSource().sendSuccess(() -> Component.literal("Zain behaviour mode: " + mode.getLabel() + " — " + mode.getDescription()), false);
                    return 1;
                })))
            .then(Commands.literal("campaign").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                String msg = ZainCampaignManager.buildCampaignStatus(zain, player.serverLevel(), data);
                ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                return 1;
            }))
            .then(Commands.literal("report").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                String msg = ZainCampaignManager.buildDay1000Report(zain, player.serverLevel(), data);
                ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                return 1;
            }))
            .then(Commands.literal("boss")
                .then(Commands.argument("name", StringArgumentType.word()).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    String name = StringArgumentType.getString(ctx, "name");
                    if (zain == null) return 0;
                    ZainCampaignManager.BossReadiness br = ZainCampaignManager.checkBossReadiness(zain, name);
                    if (com.zainai.config.ZainConfig.COMMON.requirePermissionForBosses.get() && br.ready()) {
                        ZainProgressionHelper.requestPermission(
                            zain, data, "boss:" + br.bossId(), br.bossId() + " boss fight",
                            br.summary() + " — fight start karoon?",
                            br.summary() + " — ready to start the fight?",
                            br.summary()
                        );
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal(br.summary()), false);
                    return 1;
                })))
            .then(Commands.literal("deliver")
                .then(Commands.argument("item", StringArgumentType.word())
                    .then(Commands.argument("count", IntegerArgumentType.integer(1, 64)).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                        String item = StringArgumentType.getString(ctx, "item");
                        int count = IntegerArgumentType.getInteger(ctx, "count");
                        if (zain != null) zain.requestCollectAndDeliver(player, item, count);
                        return 1;
                    }))))
            .then(Commands.literal("recovery")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String msg = ZainProgressionHelper.getRecoverySummary(ZainSavedData.get(player.serverLevel()));
                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                })
                .then(Commands.literal("clear").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData.get(player.serverLevel()).clearRecoveryPending();
                    ctx.getSource().sendSuccess(() -> Component.literal("Cleared pending death recovery reminder."), false);
                    return 1;
                })))
            .then(Commands.literal("approve").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                if (zain != null && ZainProgressionHelper.approvePending(zain, player, data)) {
                    ctx.getSource().sendSuccess(() -> Component.literal("Permission approved."), false);
                    return 1;
                }
                ctx.getSource().sendFailure(Component.literal("No pending permission request."));
                return 0;
            }))
            .then(Commands.literal("deny").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                if (zain != null && ZainProgressionHelper.denyPending(zain, data)) {
                    ctx.getSource().sendSuccess(() -> Component.literal("Permission denied/cancelled."), false);
                    return 1;
                }
                ctx.getSource().sendFailure(Component.literal("No pending permission request."));
                return 0;
            }))
            .then(Commands.literal("pause").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                if (zain != null) zain.pauseActiveTask();
                ctx.getSource().sendSuccess(() -> Component.literal("Zain paused active task."), false);
                return 1;
            }))
            .then(Commands.literal("life").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                if (zain == null) return 0;
                com.zainai.entity.ai.ZainLifeManager.refreshPersonalAmbitions(zain, player.serverLevel(), data);
                String msg = com.zainai.entity.ai.ZainLifeManager.buildLifeStatusSummary(zain, player.serverLevel(), data);
                ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                return 1;
            }))
            .then(Commands.literal("diary").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                String msg = com.zainai.entity.ai.ZainLifeManager.buildDiarySummary(data);
                ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                return 1;
            }))
            .then(Commands.literal("promise")
                .then(Commands.literal("done")
                    .then(Commands.argument("keyword", StringArgumentType.greedyString()).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ZainSavedData data = ZainSavedData.get(player.serverLevel());
                        String kw = StringArgumentType.getString(ctx, "keyword");
                        int before = data.getPromises().size();
                        data.completePromise(kw);
                        int removed = before - data.getPromises().size();
                        if (removed > 0) {
                            ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                            if (zain != null) {
                                zain.addFriendship(5);
                                zain.setMood(ZainMood.PROUD);
                                zain.triggerEmote(com.zainai.entity.ZainEmote.CELEBRATE);
                            }
                            ctx.getSource().sendSuccess(() -> Component.literal("Completed " + removed + " promise(s) matching: " + kw), false);
                            return 1;
                        }
                        ctx.getSource().sendFailure(Component.literal("No promise matched: " + kw));
                        return 0;
                    })))
                .then(Commands.argument("text", StringArgumentType.greedyString()).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    String text = StringArgumentType.getString(ctx, "text");
                    data.addPromise(text);
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    if (zain != null) {
                        zain.addFriendship(2);
                        zain.triggerEmote(com.zainai.entity.ZainEmote.NOD);
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal("Zain remembered promise: " + text), false);
                    return 1;
                })))
            .then(Commands.literal("locate").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                if (zain == null || !zain.isAlive()) {
                    ctx.getSource().sendFailure(Component.literal("Zain is not currently active in a loaded chunk."));
                    return 0;
                }
                String zDim = zain.level().dimension().location().toString();
                String pDim = player.level().dimension().location().toString();
                String dimLabel = ZainEntity.formatDimensionName(zDim);
                String posStr = zain.blockPosition().toShortString();
                if (zDim.equals(pDim)) {
                    int dist = (int) Math.round(zain.distanceTo(player));
                    ctx.getSource().sendSuccess(() -> Component.literal(
                        "Zain is at " + posStr + " [" + dimLabel + "] (" + dist + "m away) — shown as a dot on your XP bar!"
                    ), false);
                } else {
                    ctx.getSource().sendSuccess(() -> Component.literal(
                        "Zain is in " + dimLabel + " at " + posStr + " (purple badge on your XP bar)."
                    ), false);
                }
                zain.syncSnapshotToOwner();
                return 1;
            }))
            .then(Commands.literal("death")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    net.minecraft.core.BlockPos dp = data.getOwnerDeathPos();
                    if (!data.isOwnerDeathPending() || dp == null) {
                        ctx.getSource().sendSuccess(() -> Component.literal("No active death waypoint saved."), false);
                        return 1;
                    }
                    String dim = ZainEntity.formatDimensionName(data.getOwnerDeathDimension());
                    boolean sameDim = player.level().dimension().location().toString().equals(data.getOwnerDeathDimension());
                    String distPart = sameDim
                        ? " (" + (int) Math.round(Math.sqrt(player.blockPosition().distSqr(dp))) + "m away)"
                        : "";
                    ctx.getSource().sendSuccess(() -> Component.literal(
                        "Death waypoint: " + dp.toShortString() + " [" + dim + "]" + distPart + " — red dot on XP bar. Clear: /zain death clear"
                    ), false);
                    return 1;
                })
                .then(Commands.literal("clear").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData.get(player.serverLevel()).clearOwnerDeathWaypoint();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    if (zain != null) zain.syncSnapshotToOwner();
                    ctx.getSource().sendSuccess(() -> Component.literal("Cleared death waypoint."), false);
                    return 1;
                })))
            .then(Commands.literal("preset")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String cur = ZainSavedData.get(player.serverLevel()).getPlaystylePreset();
                    ctx.getSource().sendSuccess(() -> Component.literal(
                        "Zain playstyle preset: " + cur + " (options: balanced, builder, fighter)"
                    ), false);
                    return 1;
                })
                .then(Commands.argument("name", StringArgumentType.word()).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String requested = StringArgumentType.getString(ctx, "name").trim().toLowerCase();
                    if (!"balanced".equals(requested) && !"builder".equals(requested) && !"fighter".equals(requested)) {
                        ctx.getSource().sendFailure(Component.literal("Valid presets: balanced, builder, fighter"));
                        return 0;
                    }
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    data.setPlaystylePreset(requested);
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    if (zain != null) {
                        if ("fighter".equals(requested)) {
                            zain.setProtectMode(true);
                            zain.setMood(ZainMood.FOCUSED);
                        } else if ("builder".equals(requested)) {
                            zain.setMood(ZainMood.CHEERFUL);
                        }
                        zain.syncSnapshotToOwner();
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal(
                        "Zain preset set to: " + requested + (
                            "builder".equals(requested) ? " (extra wood, stone & torches)"
                            : "fighter".equals(requested) ? " (extra food, iron & protect mode ON)"
                            : " (balanced survival)"
                        )
                    ), false);
                    return 1;
                })))
            .then(Commands.literal("mining").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                String msg = com.zainai.entity.ai.ZainMiningPlanner.buildMiningStatusSummary(zain, player.serverLevel(), data);
                ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                return 1;
            }))
            .then(Commands.literal("independent")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                    if (zain == null) return 0;
                    com.zainai.entity.ai.ZainIndependentPlanner.startIndependentMode(zain, player.serverLevel(), data, player);
                    ctx.getSource().sendSuccess(() -> Component.literal("Zain Independent Mode: ON — planning & executing survival autonomously!"), false);
                    return 1;
                })
                .then(Commands.literal("stop").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    if (zain != null) {
                        com.zainai.entity.ai.ZainIndependentPlanner.stopIndependentMode(zain, player.serverLevel(), data, false);
                    } else {
                        data.setIndependentMode(false);
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal("Zain Independent Mode stopped safely."), false);
                    return 1;
                }))
                .then(Commands.literal("status").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    String msg = com.zainai.entity.ai.ZainIndependentPlanner.buildStatusSummary(zain, player.serverLevel(), data);
                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                })))
            .then(Commands.literal("help").executes(ctx -> {
                ctx.getSource().sendSuccess(() -> Component.literal(
                    "Zain commands: /zain independent [stop|status]|locate|death [clear]|preset [balanced|builder|fighter]|mining|summon|recall|follow|stay|explore|farm|mine <target>|collect <res> <n>|give <item> [n]|drop <item> [n]|fetch <item> [n]|store|equip|build <type>|plan approve|cancel|attack [mob]|protect|sethome|home|homes|chests|inv|mode <behaviour>|auto <bool>|life|diary|promise <text>|promise done <kw>|goals|economy|routine|team|campaign|report|boss <name>|recovery|approve|deny|pause|status|config"
                ), false);
                return 1;
            }))
            .then(Commands.literal("status").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                String bag = zain != null ? ZainInventoryManager.summarizeInventory(zain.getBackpack()) : "not summoned";
                String summary = String.format("Mode: %s | Mood: %s | Friendship: %d (%s) | Skills: %s | Bag: %s",
                    data.getState().getLabel(),
                    data.getMood().getLabel(),
                    data.getFriendship(),
                    ZainPersonality.getFriendshipTier(data.getFriendship()),
                    data.getSkills().toCompactSummary(),
                    bag);
                ctx.getSource().sendSuccess(() -> Component.literal(summary), false);
                return 1;
            }))
        );
    }

    private static int setMode(CommandSourceStack source, ZainState mode) {
        try {
            ServerPlayer player = source.getPlayerOrException();
            ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
            if (zain != null) {
                zain.markOwnerCommandActive(1200L);
                zain.setResumeBuildWhenGathered(false);
                zain.clearPendingChestTask();
                zain.setZainState(mode);
                zain.syncSnapshotToOwner();
            }
            source.sendSuccess(() -> Component.literal("Zain mode: " + mode.getLabel()), false);
            return 1;
        } catch (Exception e) {
            return 0;
        }
    }
}
