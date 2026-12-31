package com.zainai.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.zainai.ZainAiMod;
import com.zainai.building.BuildPlan;
import com.zainai.data.MemoryEntry;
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
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;

/**
 * Registers /zain Brigadier commands for quick survival control.
 */
@Mod.EventBusSubscriber(modid = ZainAiMod.MOD_ID)
public final class ZainCommands {
    private static final List<String> DIRECTIONS = List.of("up", "down", "north", "south", "east", "west", "all");

    private static final SuggestionProvider<CommandSourceStack> PRESET_SUGGESTIONS = (ctx, builder) -> {
        try {
            ServerPlayer player = ctx.getSource().getPlayerOrException();
            List<String> names = ZainSavedData.get(player.serverLevel()).getAreaPresets().stream()
                .map(com.zainai.area.SavedAreaPreset::getName)
                .toList();
            return SharedSuggestionProvider.suggest(names, builder);
        } catch (Exception ignored) {
            return builder.buildFuture();
        }
    };

    private static final SuggestionProvider<CommandSourceStack> DIRECTION_SUGGESTIONS =
        (ctx, builder) -> SharedSuggestionProvider.suggest(DIRECTIONS, builder);

    private ZainCommands() {}

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();

        // Root two-way TPA commands specifically integrated with Zain companion identity
        d.register(Commands.literal("tpa")
            .then(Commands.argument("target", StringArgumentType.word())
                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(List.of("Zain"), builder))
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String target = StringArgumentType.getString(ctx, "target").trim();
                    if ("zain".equalsIgnoreCase(target)
                        || ZainSavedData.get(player.serverLevel()).getZainDisplayName().equalsIgnoreCase(target)) {
                        return com.zainai.entity.ai.ZainTpaManager.requestPlayerToZain(player) ? 1 : 0;
                    }
                    ctx.getSource().sendFailure(Component.literal("Zain TPA: use /tpa Zain (to request teleporting to Zain) or /tpahere Zain."));
                    return 0;
                })));

        d.register(Commands.literal("tpahere")
            .then(Commands.argument("target", StringArgumentType.word())
                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(List.of("Zain"), builder))
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String target = StringArgumentType.getString(ctx, "target").trim();
                    if ("zain".equalsIgnoreCase(target)
                        || ZainSavedData.get(player.serverLevel()).getZainDisplayName().equalsIgnoreCase(target)) {
                        return com.zainai.entity.ai.ZainTpaManager.requestZainToPlayer(player, false) ? 1 : 0;
                    }
                    ctx.getSource().sendFailure(Component.literal("Zain TPA: use /tpahere Zain to request Zain to teleport to you."));
                    return 0;
                })));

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
            .then(Commands.literal("team")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    String team = zain != null
                        ? com.zainai.entity.ai.ZainTeamworkCoordinator.buildTeamSummary(zain, player.serverLevel(), data)
                        : "Zain not active";
                    String roster = com.zainai.expansion.ZainMultiplayerTeamManager.buildTeamReport(data);
                    ctx.getSource().sendSuccess(() -> Component.literal(team + "\n" + roster), false);
                    return 1;
                })
                .then(Commands.literal("status").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    String team = zain != null
                        ? com.zainai.entity.ai.ZainTeamworkCoordinator.buildTeamSummary(zain, player.serverLevel(), data)
                        : "Zain not active";
                    ctx.getSource().sendSuccess(() -> Component.literal(team + "\n" + com.zainai.expansion.ZainMultiplayerTeamManager.buildTeamReport(data)), false);
                    return 1;
                }))
                .then(Commands.literal("report").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + com.zainai.expansion.ZainMultiplayerTeamManager.buildTeamReport(ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                }))
                .then(Commands.literal("invite")
                    .then(Commands.argument("player", StringArgumentType.word())
                        .executes(ctx -> {
                            ServerPlayer actor = ctx.getSource().getPlayerOrException();
                            String target = StringArgumentType.getString(ctx, "player");
                            String msg = com.zainai.expansion.ZainMultiplayerTeamManager.inviteMember(actor, ZainSavedData.get(actor.serverLevel()), target, "TRUSTED");
                            ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                            return 1;
                        })
                        .then(Commands.argument("role", StringArgumentType.word()).executes(ctx -> {
                            ServerPlayer actor = ctx.getSource().getPlayerOrException();
                            String target = StringArgumentType.getString(ctx, "player");
                            String role = StringArgumentType.getString(ctx, "role");
                            String msg = com.zainai.expansion.ZainMultiplayerTeamManager.inviteMember(actor, ZainSavedData.get(actor.serverLevel()), target, role);
                            ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                            return 1;
                        }))))
                .then(Commands.literal("remove")
                    .then(Commands.argument("player", StringArgumentType.word()).executes(ctx -> {
                        ServerPlayer actor = ctx.getSource().getPlayerOrException();
                        String target = StringArgumentType.getString(ctx, "player");
                        String msg = com.zainai.expansion.ZainMultiplayerTeamManager.removeMember(actor, ZainSavedData.get(actor.serverLevel()), target);
                        ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                        return 1;
                    }))))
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
                .then(Commands.argument("behaviour", StringArgumentType.word())
                    .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(List.of("independent", "team", "stay", "companion", "autonomous"), builder))
                    .executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ZainSavedData data = ZainSavedData.get(player.serverLevel());
                        ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                        ZainBehaviourMode mode = ZainBehaviourMode.fromString(StringArgumentType.getString(ctx, "behaviour"));
                        if (zain != null) {
                            zain.setBehaviourMode(mode);
                            if (mode == ZainBehaviourMode.STAY) {
                                data.setIndependentMode(false);
                                zain.getNavigation().stop();
                                zain.setAutonomousTaskActive(false);
                                zain.setZainState(ZainState.STAY);
                                zain.setCurrentTask("Holding position (Stay mode)");
                            } else if (mode == ZainBehaviourMode.INDEPENDENT) {
                                com.zainai.entity.ai.ZainIndependentPlanner.startIndependentMode(zain, player.serverLevel(), data, player);
                            } else if (mode == ZainBehaviourMode.TEAM_ADVENTURE) {
                                data.setIndependentMode(false);
                                zain.setZainState(ZainState.FOLLOW);
                                zain.setCurrentTask("Team mode — ready with you");
                            }
                            zain.syncSnapshotToOwner();
                        }
                        ctx.getSource().sendSuccess(() -> Component.literal("Zain behaviour mode: " + mode.getLabel() + " — " + mode.getDescription()), false);
                        return 1;
                    })))
            .then(Commands.literal("stop").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                if (zain != null) {
                    data.setIndependentMode(false);
                    zain.setBehaviourMode(ZainBehaviourMode.STAY);
                    zain.setAutonomousTaskActive(false);
                    zain.getNavigation().stop();
                    zain.setZainState(ZainState.STAY);
                    zain.setCurrentTask("Stopped & waiting");
                    zain.syncSnapshotToOwner();
                }
                ctx.getSource().sendSuccess(() -> Component.literal("Zain stopped and switched to Stay mode."), false);
                return 1;
            }))
            .then(Commands.literal("decision").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                String summary = com.zainai.entity.ai.ZainDecisionCycle.buildSnapshotSummary(
                    zain != null ? zain.getUUID() : null, data);
                ctx.getSource().sendSuccess(() -> Component.literal("§b" + summary), false);
                return 1;
            }))
            .then(Commands.literal("lessons")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    List<String> lessons = data.getRecentMistakes();
                    if (lessons.isEmpty()) {
                        ctx.getSource().sendSuccess(() -> Component.literal("No mistake lessons recorded yet."), false);
                    } else {
                        ctx.getSource().sendSuccess(() -> Component.literal("§bZain Lessons (" + lessons.size() + "): §f" + String.join(" | ", lessons)), false);
                    }
                    return 1;
                })
                .then(Commands.literal("clear").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    int n = data.clearRecentMistakes();
                    ctx.getSource().sendSuccess(() -> Component.literal("Cleared " + n + " recorded learning lesson(s)."), false);
                    return 1;
                })))
            .then(Commands.literal("objective")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    if (data.getSharedObjectiveTitle().isEmpty()) {
                        ctx.getSource().sendSuccess(() -> Component.literal("No active shared objective. Use: /zain objective set <goal>"), false);
                        return 1;
                    }
                    List<String> steps = data.getSharedObjectiveSteps();
                    int done = data.getSharedObjectiveDoneCount();
                    StringBuilder sb = new StringBuilder("§bShared Objective: §f")
                        .append(data.getSharedObjectiveTitle())
                        .append(" (").append(done).append("/").append(steps.size()).append(")");
                    for (int i = 0; i < steps.size(); i++) {
                        sb.append(i < done ? "\n§a[x] " : "\n§7[ ] ").append(steps.get(i));
                    }
                    String msg = sb.toString();
                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                })
                .then(Commands.literal("status").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    if (data.getSharedObjectiveTitle().isEmpty()) {
                        ctx.getSource().sendSuccess(() -> Component.literal("No active shared objective."), false);
                    } else {
                        ctx.getSource().sendSuccess(() -> Component.literal(
                            "§bShared Objective: §f" + data.getSharedObjectiveTitle()
                                + " (" + data.getSharedObjectiveDoneCount() + "/" + data.getSharedObjectiveSteps().size() + ")"
                        ), false);
                    }
                    return 1;
                }))
                .then(Commands.literal("set")
                    .then(Commands.argument("goal", StringArgumentType.greedyString()).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ZainSavedData data = ZainSavedData.get(player.serverLevel());
                        String goal = StringArgumentType.getString(ctx, "goal").trim();
                        List<String> steps = com.zainai.entity.ai.ZainDecisionCycle.breakdownSharedObjective(goal);
                        data.setSharedObjective(goal, steps);
                        ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                        if (zain != null) {
                            zain.setBehaviourMode(ZainBehaviourMode.TEAM_ADVENTURE);
                            zain.syncSnapshotToOwner();
                        }
                        ctx.getSource().sendSuccess(() -> Component.literal(
                            "§aShared objective set: §f" + goal + " (" + steps.size() + " steps planned) — Team mode active!"
                        ), false);
                        return 1;
                    })))
                .then(Commands.literal("next").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    if (!data.advanceSharedObjectiveStep()) {
                        ctx.getSource().sendFailure(Component.literal("No remaining objective step to complete."));
                        return 0;
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal(
                        "§aObjective progress: §f" + data.getSharedObjectiveDoneCount() + "/" + data.getSharedObjectiveSteps().size()
                    ), false);
                    return 1;
                }))
                .then(Commands.literal("clear").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData.get(player.serverLevel()).clearSharedObjective();
                    ctx.getSource().sendSuccess(() -> Component.literal("§eShared objective cleared."), false);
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
                String msg = ZainCampaignManager.buildDay1000Report(zain, player.serverLevel(), data)
                    + "\n" + com.zainai.brain.ZainBrainCore.buildKingdomSummary(zain, player.serverLevel(), data);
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
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    String msg = ZainProgressionHelper.getRecoverySummary(data)
                        + "\n" + com.zainai.expansion.ZainDeathRecoveryManager.buildRecoveryReport(player.serverLevel(), data);
                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                })
                .then(Commands.literal("report").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ctx.getSource().sendSuccess(() -> Component.literal(
                        com.zainai.expansion.ZainDeathRecoveryManager.buildRecoveryReport(player.serverLevel(), ZainSavedData.get(player.serverLevel()))
                    ), false);
                    return 1;
                }))
                .then(Commands.literal("go").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    String msg = com.zainai.expansion.ZainDeathRecoveryManager.attemptSafeRecovery(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()));
                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                }))
                .then(Commands.literal("clear").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData.get(player.serverLevel()).clearRecoveryPending();
                    ZainSavedData.get(player.serverLevel()).getDetailedDeathRecord().active = false;
                    ZainSavedData.get(player.serverLevel()).setDirty();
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
                if (com.zainai.entity.ai.ZainTpaManager.denyOrCancelPending(player, false)) {
                    return 1;
                }
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                if (zain != null && ZainProgressionHelper.denyPending(zain, data)) {
                    ctx.getSource().sendSuccess(() -> Component.literal("Permission denied/cancelled."), false);
                    return 1;
                }
                ctx.getSource().sendFailure(Component.literal("No pending TPA or permission request."));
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
            .then(Commands.literal("chat")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String cur = ZainSavedData.get(player.serverLevel()).getChatVerbosity();
                    ctx.getSource().sendSuccess(() -> Component.literal(
                        "Zain chat verbosity: " + cur + " (options: quiet, balanced, expressive, minimal)"
                    ), false);
                    return 1;
                })
                .then(Commands.argument("level", StringArgumentType.word()).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String req = StringArgumentType.getString(ctx, "level").trim().toLowerCase();
                    if (!"quiet".equals(req) && !"balanced".equals(req) && !"expressive".equals(req) && !"minimal".equals(req)) {
                        ctx.getSource().sendFailure(Component.literal("Valid options: quiet, balanced, expressive, minimal"));
                        return 0;
                    }
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    data.setChatVerbosity(req);
                    ctx.getSource().sendSuccess(() -> Component.literal("Zain chat verbosity set to: " + data.getChatVerbosity()), false);
                    return 1;
                })))
            .then(Commands.literal("progression")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String cur = ZainSavedData.get(player.serverLevel()).getProgressionMode();
                    ctx.getSource().sendSuccess(() -> Component.literal(
                        "Zain progression mode: " + cur + " (options: ask, auto, command, overworld)"
                    ), false);
                    return 1;
                })
                .then(Commands.argument("mode", StringArgumentType.word()).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String req = StringArgumentType.getString(ctx, "mode").trim().toLowerCase();
                    if (!"ask".equals(req) && !"auto".equals(req) && !"command".equals(req) && !"overworld".equals(req)) {
                        ctx.getSource().sendFailure(Component.literal("Valid options: ask, auto, command, overworld"));
                        return 0;
                    }
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    data.setProgressionMode(req);
                    ctx.getSource().sendSuccess(() -> Component.literal("Zain progression mode set to: " + data.getProgressionMode()), false);
                    return 1;
                })))
            .then(Commands.literal("gearmode")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String cur = ZainSavedData.get(player.serverLevel()).getGearShareMode();
                    ctx.getSource().sendSuccess(() -> Component.literal(
                        "Zain gear mode: " + cur + " (options: upgrade_and_share, ask_rare, spare_player, player_first)"
                    ), false);
                    return 1;
                })
                .then(Commands.argument("mode", StringArgumentType.word()).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String req = StringArgumentType.getString(ctx, "mode").trim().toLowerCase();
                    if (!"upgrade_and_share".equals(req) && !"ask_rare".equals(req) && !"spare_player".equals(req) && !"player_first".equals(req)) {
                        ctx.getSource().sendFailure(Component.literal("Valid options: upgrade_and_share, ask_rare, spare_player, player_first"));
                        return 0;
                    }
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    data.setGearShareMode(req);
                    ctx.getSource().sendSuccess(() -> Component.literal("Zain gear mode set to: " + data.getGearShareMode()), false);
                    return 1;
                })))
            .then(Commands.literal("ores").executes(ctx -> {
                String guide = com.zainai.entity.ai.ZainMiningPlanner.getAllOreDepthsGuide();
                ctx.getSource().sendSuccess(() -> Component.literal("MC 1.20.1 Ore Y-Levels: " + guide), false);
                return 1;
            }))
            .then(Commands.literal("storage").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                if (zain == null) return 0;
                com.zainai.entity.ai.ZainEconomyManager.auditAllBaseStorage(zain, player.serverLevel(), true);
                String report = com.zainai.entity.ai.ZainEconomyManager.buildFullStorageAuditReport(zain, player.serverLevel());
                ctx.getSource().sendSuccess(() -> Component.literal(report), false);
                return 1;
            }))
            .then(Commands.literal("structures").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                java.util.List<ZainSavedData.ProtectedStructure> list = data.getProtectedStructures();
                if (list.isEmpty()) {
                    ctx.getSource().sendSuccess(() -> Component.literal("No protected structures registered yet."), false);
                    return 1;
                }
                StringBuilder sb = new StringBuilder("Protected structures (" + list.size() + "): ");
                for (int i = 0; i < list.size(); i++) {
                    ZainSavedData.ProtectedStructure s = list.get(i);
                    if (i > 0) sb.append(" | ");
                    sb.append(s.name).append(" [").append(s.structureType)
                      .append(", Y=").append(s.foundationY)
                      .append(", ").append(s.minPos.toShortString()).append("->").append(s.maxPos.toShortString())
                      .append(", ").append(s.completed ? "DONE" : "ACTIVE")
                      .append(", ").append(s.protectedFlag ? "PROTECTED" : "UNPROTECTED")
                      .append(", blocks:").append(s.placedBlocks.size()).append("]");
                }
                String out = sb.toString();
                ctx.getSource().sendSuccess(() -> Component.literal(out), false);
                return 1;
            }))
            .then(Commands.literal("unprotect")
                .then(Commands.argument("name", StringArgumentType.greedyString()).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String name = StringArgumentType.getString(ctx, "name").trim();
                    boolean removed = ZainSavedData.get(player.serverLevel()).removeProtectionByName(name);
                    if (removed) {
                        ctx.getSource().sendSuccess(() -> Component.literal("Unprotected structure matching: " + name), false);
                        return 1;
                    }
                    ctx.getSource().sendFailure(Component.literal("No protected structure matched: " + name));
                    return 0;
                })))
            .then(Commands.literal("wand").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                net.minecraft.world.item.ItemStack wand = new net.minecraft.world.item.ItemStack(
                    com.zainai.registry.ModItems.BUILDER_WAND.get());
                if (!player.getInventory().add(wand)) {
                    player.drop(wand, false);
                }
                ctx.getSource().sendSuccess(() -> Component.literal(
                    "Gave Zain Builder Wand! Left-click=Pos1, Right-click=Pos2, Shift+Right-click=Reset."
                ), false);
                return 1;
            }))
            .then(Commands.literal("area")
                .then(Commands.literal("pos1").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String dim = player.serverLevel().dimension().location().toString();
                    var sel = com.zainai.area.AreaTaskController.setPos1(player, dim, player.blockPosition());
                    com.zainai.area.AreaTaskController.sendSelectionFeedback(player, sel, "Position 1", player.blockPosition());
                    return 1;
                }))
                .then(Commands.literal("pos2").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String dim = player.serverLevel().dimension().location().toString();
                    var sel = com.zainai.area.AreaTaskController.setPos2(player, dim, player.blockPosition());
                    com.zainai.area.AreaTaskController.sendSelectionFeedback(player, sel, "Position 2", player.blockPosition());
                    return 1;
                }))
                .then(Commands.literal("clear").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    com.zainai.area.AreaTaskController.clearSelection(player);
                    return 1;
                }))
                .then(Commands.literal("info").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    var sel = data.getAreaSelection(player.getUUID());
                    var task = data.getActiveAreaTask();
                    String sInfo = sel != null ? sel.toCompactSummary() : "No selection";
                    String tInfo = task != null
                        ? (task.getShortTaskTitle() + " [" + task.getStatus() + "] " + task.getCursor() + "/" + task.getTotalOps())
                        : "None";
                    ctx.getSource().sendSuccess(() -> Component.literal("Selection: " + sInfo + " | Task: " + tInfo), false);
                    return 1;
                }))
                .then(Commands.literal("confirm").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return com.zainai.area.AreaTaskController.confirmTask(player, false) ? 1 : 0;
                }))
                .then(Commands.literal("allowprotected").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return com.zainai.area.AreaTaskController.confirmTask(player, true) ? 1 : 0;
                }))
                .then(Commands.literal("cancel").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return com.zainai.area.AreaTaskController.cancelTask(player) ? 1 : 0;
                }))
                .then(Commands.literal("pause").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return com.zainai.area.AreaTaskController.pauseTask(player) ? 1 : 0;
                }))
                .then(Commands.literal("resume").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return com.zainai.area.AreaTaskController.resumeTask(player) ? 1 : 0;
                }))
                .then(Commands.literal("stop").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return com.zainai.area.AreaTaskController.stopTask(player) ? 1 : 0;
                }))
                .then(Commands.literal("protect")
                    .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(PRESET_SUGGESTIONS).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ZainSavedData data = ZainSavedData.get(player.serverLevel());
                        String name = StringArgumentType.getString(ctx, "name").trim();
                        if (!data.findAreaPresetsMatching(name).isEmpty()) {
                            return com.zainai.area.AreaTaskController.setPresetProtected(player, name, true) ? 1 : 0;
                        }
                        var sel = data.getAreaSelection(player.getUUID());
                        if (sel == null || !sel.isComplete()) {
                            ctx.getSource().sendFailure(Component.literal("Select Position 1 and Position 2 first (or provide a saved area name)."));
                            return 0;
                        }
                        data.markOwnerProtectedRegion(name, sel);
                        ctx.getSource().sendSuccess(() -> Component.literal("Protected region '" + name + "': " + sel.toCompactSummary()), false);
                        return 1;
                    })))
                .then(Commands.literal("unprotect")
                    .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(PRESET_SUGGESTIONS).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        String name = StringArgumentType.getString(ctx, "name").trim();
                        return com.zainai.area.AreaTaskController.setPresetProtected(player, name, false) ? 1 : 0;
                    })))
                .then(Commands.literal("save")
                    .then(Commands.argument("name", StringArgumentType.greedyString()).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        String name = StringArgumentType.getString(ctx, "name").trim();
                        return com.zainai.area.AreaTaskController.saveSelectionAsPreset(player, name, false) ? 1 : 0;
                    })))
                .then(Commands.literal("list").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return com.zainai.area.AreaTaskController.listSavedPresets(player) ? 1 : 0;
                }))
                .then(Commands.literal("presets").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    com.zainai.area.AreaTaskController.syncToPlayer(player, true);
                    return 1;
                }))
                .then(Commands.literal("gui").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    com.zainai.area.AreaTaskController.syncToPlayer(player, true);
                    return 1;
                }))
                .then(Commands.literal("select")
                    .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(PRESET_SUGGESTIONS).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        String name = StringArgumentType.getString(ctx, "name").trim();
                        return com.zainai.area.AreaTaskController.selectPreset(player, name) ? 1 : 0;
                    })))
                .then(Commands.literal("coords")
                    .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(PRESET_SUGGESTIONS).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        String name = StringArgumentType.getString(ctx, "name").trim();
                        return com.zainai.area.AreaTaskController.showPresetCoords(player, name) ? 1 : 0;
                    })))
                .then(Commands.literal("highlight")
                    .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(PRESET_SUGGESTIONS).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        String name = StringArgumentType.getString(ctx, "name").trim();
                        return com.zainai.area.AreaTaskController.highlightPreset(player, name) ? 1 : 0;
                    })))
                .then(Commands.literal("update")
                    .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(PRESET_SUGGESTIONS).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        String name = StringArgumentType.getString(ctx, "name").trim();
                        return com.zainai.area.AreaTaskController.requestUpdatePreset(player, name, false) ? 1 : 0;
                    })))
                .then(Commands.literal("delete")
                    .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(PRESET_SUGGESTIONS).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        String name = StringArgumentType.getString(ctx, "name").trim();
                        return com.zainai.area.AreaTaskController.requestDeletePreset(player, name, false) ? 1 : 0;
                    })))
                .then(Commands.literal("approve")
                    .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(PRESET_SUGGESTIONS).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        String name = StringArgumentType.getString(ctx, "name").trim();
                        return com.zainai.area.AreaTaskController.approvePresetClear(player, name) ? 1 : 0;
                    })))
                .then(Commands.literal("rename")
                    .then(Commands.argument("old_name", StringArgumentType.string()).suggests(PRESET_SUGGESTIONS)
                        .then(Commands.argument("new_name", StringArgumentType.greedyString()).executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            String oldN = StringArgumentType.getString(ctx, "old_name").trim();
                            String newN = StringArgumentType.getString(ctx, "new_name").trim();
                            return com.zainai.area.AreaTaskController.renamePreset(player, oldN, newN) ? 1 : 0;
                        }))))
                .then(Commands.literal("category")
                    .then(Commands.argument("name", StringArgumentType.string()).suggests(PRESET_SUGGESTIONS)
                        .then(Commands.argument("category", StringArgumentType.word()).executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            return com.zainai.area.AreaTaskController.cyclePresetCategory(
                                player, StringArgumentType.getString(ctx, "name"), StringArgumentType.getString(ctx, "category")) ? 1 : 0;
                        }))))
                .then(Commands.literal("color")
                    .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(PRESET_SUGGESTIONS).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        return com.zainai.area.AreaTaskController.cyclePresetColor(player, StringArgumentType.getString(ctx, "name").trim()) ? 1 : 0;
                    })))
                .then(Commands.literal("undo").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return com.zainai.area.AreaTaskController.undoLastTask(player) ? 1 : 0;
                }))
                .then(Commands.literal("queue").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return com.zainai.area.AreaTaskController.listQueue(player) ? 1 : 0;
                }))
                .then(Commands.literal("clearqueue").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return com.zainai.area.AreaTaskController.clearQueue(player) ? 1 : 0;
                }))
                .then(Commands.literal("expand")
                    .then(Commands.argument("dir", StringArgumentType.word()).suggests(DIRECTION_SUGGESTIONS)
                        .executes(ctx -> com.zainai.area.AreaTaskController.expandSelection(
                            ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "dir"), 1) ? 1 : 0)
                        .then(Commands.argument("amount", IntegerArgumentType.integer(1, 32)).executes(ctx ->
                            com.zainai.area.AreaTaskController.expandSelection(
                                ctx.getSource().getPlayerOrException(),
                                StringArgumentType.getString(ctx, "dir"),
                                IntegerArgumentType.getInteger(ctx, "amount")) ? 1 : 0))))
                .then(Commands.literal("shrink")
                    .then(Commands.argument("dir", StringArgumentType.word()).suggests(DIRECTION_SUGGESTIONS)
                        .executes(ctx -> com.zainai.area.AreaTaskController.shrinkSelection(
                            ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "dir"), 1) ? 1 : 0)
                        .then(Commands.argument("amount", IntegerArgumentType.integer(1, 32)).executes(ctx ->
                            com.zainai.area.AreaTaskController.shrinkSelection(
                                ctx.getSource().getPlayerOrException(),
                                StringArgumentType.getString(ctx, "dir"),
                                IntegerArgumentType.getInteger(ctx, "amount")) ? 1 : 0))))
                .then(Commands.literal("shift")
                    .then(Commands.argument("dir", StringArgumentType.word()).suggests(DIRECTION_SUGGESTIONS)
                        .executes(ctx -> com.zainai.area.AreaTaskController.shiftSelection(
                            ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "dir"), 1) ? 1 : 0)
                        .then(Commands.argument("amount", IntegerArgumentType.integer(1, 32)).executes(ctx ->
                            com.zainai.area.AreaTaskController.shiftSelection(
                                ctx.getSource().getPlayerOrException(),
                                StringArgumentType.getString(ctx, "dir"),
                                IntegerArgumentType.getInteger(ctx, "amount")) ? 1 : 0))))
                .then(Commands.literal("copy").executes(ctx ->
                    com.zainai.area.AreaTaskController.copySelection(ctx.getSource().getPlayerOrException()) ? 1 : 0))
                .then(Commands.literal("paste").executes(ctx ->
                    com.zainai.area.AreaTaskController.pasteClipboard(ctx.getSource().getPlayerOrException()) ? 1 : 0))
                .then(Commands.literal("rotate").executes(ctx ->
                    com.zainai.area.AreaTaskController.rotateClipboard(ctx.getSource().getPlayerOrException()) ? 1 : 0))
                .then(Commands.literal("mirror")
                    .executes(ctx -> com.zainai.area.AreaTaskController.mirrorClipboard(ctx.getSource().getPlayerOrException(), "x") ? 1 : 0)
                    .then(Commands.argument("axis", StringArgumentType.word()).executes(ctx ->
                        com.zainai.area.AreaTaskController.mirrorClipboard(
                            ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "axis")) ? 1 : 0)))
                .then(Commands.literal("export").executes(ctx ->
                    com.zainai.area.AreaTaskController.exportPresets(ctx.getSource().getPlayerOrException()) ? 1 : 0))
                .then(Commands.literal("import").executes(ctx ->
                    com.zainai.area.AreaTaskController.importPresets(ctx.getSource().getPlayerOrException()) ? 1 : 0))
                .then(Commands.literal("do")
                    .then(Commands.argument("instruction", StringArgumentType.greedyString()).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        String instr = StringArgumentType.getString(ctx, "instruction");
                        if (!com.zainai.area.AreaTaskController.handleChatOrCommand(player, instr)) {
                            ctx.getSource().sendFailure(Component.literal("Could not parse area command. Try: flatten House Foundation, dig 3 blocks deep, fill Storage Area with cobblestone, hollow, cylinder, roof, undo."));
                            return 0;
                        }
                        return 1;
                    }))))
            .then(Commands.literal("combat")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    boolean maceRuntime = com.zainai.entity.ai.MinecraftGameKnowledge.isMaceSupportedInRuntime();
                    String msg = "§bZain Combat Experience: §f" + data.getCombatExperience().toCompactSummary()
                        + " §7| Mace runtime support: " + (maceRuntime ? "YES" : "NO (vanilla 1.20.1)");
                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                })
                .then(Commands.literal("stats").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    boolean maceRuntime = com.zainai.entity.ai.MinecraftGameKnowledge.isMaceSupportedInRuntime();
                    String msg = "§bZain Combat Experience: §f" + data.getCombatExperience().toCompactSummary()
                        + " §7| Mace runtime support: " + (maceRuntime ? "YES" : "NO (vanilla 1.20.1)");
                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                }))
                .then(Commands.literal("reset").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    data.getCombatExperience().reset();
                    data.setDirty();
                    ctx.getSource().sendSuccess(() -> Component.literal("§eZain combat experience memory reset."), false);
                    return 1;
                })))
            .then(Commands.literal("escape")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    String msg = "§bZain Escape: §factive=" + data.isEscapeActive()
                        + " strategy=" + data.getEscapeStrategy()
                        + " goalY=" + data.getEscapeGoalY()
                        + " blocksUsed=" + data.getEscapeBlocksUsed()
                        + " avoidedPits=" + data.getTrapAvoidSpots().size()
                        + (data.getLastEscapeSummary().isEmpty() ? "" : " | last: " + data.getLastEscapeSummary());
                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                })
                .then(Commands.literal("status").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    String msg = "§bZain Escape: §factive=" + data.isEscapeActive()
                        + " strategy=" + data.getEscapeStrategy()
                        + " goalY=" + data.getEscapeGoalY()
                        + " blocksUsed=" + data.getEscapeBlocksUsed()
                        + " avoidedPits=" + data.getTrapAvoidSpots().size()
                        + (data.getLastEscapeSummary().isEmpty() ? "" : " | last: " + data.getLastEscapeSummary());
                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                }))
                .then(Commands.literal("clear").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    data.clearEscapeState();
                    ctx.getSource().sendSuccess(() -> Component.literal("§eZain escape recovery state cleared."), false);
                    return 1;
                })))
            .then(Commands.literal("come").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                return com.zainai.entity.ai.ZainTpaManager.requestZainToPlayer(player, false) ? 1 : 0;
            }))
            .then(Commands.literal("teleport")
                .then(Commands.literal("here").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return com.zainai.entity.ai.ZainTpaManager.requestZainToPlayer(player, false) ? 1 : 0;
                })))
            .then(Commands.literal("request").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                return com.zainai.entity.ai.ZainTpaManager.requestPlayerToZain(player) ? 1 : 0;
            }))
            .then(Commands.literal("requesttp").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                return com.zainai.entity.ai.ZainTpaManager.requestZainToPlayer(player, false) ? 1 : 0;
            }))
            .then(Commands.literal("accept").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                return com.zainai.entity.ai.ZainTpaManager.acceptPending(player) ? 1 : 0;
            }))
            .then(Commands.literal("tpaccept").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                return com.zainai.entity.ai.ZainTpaManager.acceptPending(player) ? 1 : 0;
            }))
            .then(Commands.literal("tpdeny").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                if (!com.zainai.entity.ai.ZainTpaManager.denyOrCancelPending(player, false)) {
                    ctx.getSource().sendFailure(Component.literal("No pending TPA request to deny."));
                    return 0;
                }
                return 1;
            }))
            .then(Commands.literal("tpcancel").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                if (!com.zainai.entity.ai.ZainTpaManager.denyOrCancelPending(player, true)) {
                    ctx.getSource().sendFailure(Component.literal("No pending TPA request to cancel."));
                    return 0;
                }
                return 1;
            }))
            .then(Commands.literal("tpa")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    return com.zainai.entity.ai.ZainTpaManager.requestZainToPlayer(player, false) ? 1 : 0;
                })
                .then(Commands.literal("status").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String msg = com.zainai.entity.ai.ZainTpaManager.buildStatusSummary(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                    return 1;
                }))
                .then(Commands.literal("on").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    if (!com.zainai.entity.ai.ZainTpaManager.isAuthorized(player, data)) {
                        ctx.getSource().sendFailure(Component.literal("Only Zain's owner or ops can toggle TPA."));
                        return 0;
                    }
                    data.setTpaEnabled(true);
                    ctx.getSource().sendSuccess(() -> Component.literal("§aZain TPA system: ON"), false);
                    return 1;
                }))
                .then(Commands.literal("off").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    if (!com.zainai.entity.ai.ZainTpaManager.isAuthorized(player, data)) {
                        ctx.getSource().sendFailure(Component.literal("Only Zain's owner or ops can toggle TPA."));
                        return 0;
                    }
                    data.setTpaEnabled(false);
                    data.clearPendingTpa();
                    ctx.getSource().sendSuccess(() -> Component.literal("§eZain TPA system: OFF"), false);
                    return 1;
                }))
                .then(Commands.literal("auto")
                    .then(Commands.argument("enabled", BoolArgumentType.bool()).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ZainSavedData data = ZainSavedData.get(player.serverLevel());
                        if (!com.zainai.entity.ai.ZainTpaManager.isAuthorized(player, data)) {
                            ctx.getSource().sendFailure(Component.literal("Only Zain's owner or ops can change auto-accept."));
                            return 0;
                        }
                        boolean on = BoolArgumentType.getBool(ctx, "enabled");
                        data.setAutoAcceptTpa(on);
                        ctx.getSource().sendSuccess(() -> Component.literal("Zain single-player auto-accept TPA: " + (on ? "ON" : "OFF")), false);
                        return 1;
                    }))))
            .then(Commands.literal("tab").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                com.zainai.entity.ai.ZainTabListManager.syncToPlayer(player);
                String msg = com.zainai.entity.ai.ZainTabListManager.buildStatusSummary(player.serverLevel());
                ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                return 1;
            }))
            // ---- ZAIN BRAIN 2.0 Commands ----
            .then(Commands.literal("brain")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    String msg = com.zainai.brain.ZainBrainCore.buildBrainStatus(zain, player.serverLevel(), data);
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                    return 1;
                })
                .then(Commands.literal("status").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    String msg = com.zainai.brain.ZainBrainCore.buildBrainStatus(zain, player.serverLevel(), data);
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                    return 1;
                }))
                .then(Commands.literal("pause").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    com.zainai.brain.ZainUnifiedBrainEngine.handleOwnerPause(zain, player.serverLevel(), data, "Paused via /zain brain pause");
                    ctx.getSource().sendSuccess(() -> Component.literal("§eUnified Brain autonomous activities PAUSED. Use /zain brain resume to continue."), false);
                    return 1;
                }))
                .then(Commands.literal("resume").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    if (zain != null) zain.setAutonomous(true);
                    com.zainai.brain.ZainUnifiedBrainEngine.handleOwnerResume(zain, player.serverLevel(), data, player);
                    ctx.getSource().sendSuccess(() -> Component.literal("§aUnified Brain autonomous activities RESUMED."), false);
                    return 1;
                }))
                .then(Commands.literal("report").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    if (zain == null) {
                        ctx.getSource().sendFailure(Component.literal("§eZain is not currently spawned in this dimension."));
                        return 0;
                    }
                    String report = com.zainai.brain.ZainCognitiveEngine.buildFullIntelligenceReport(zain.getUUID(), data);
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + report), false);
                    return 1;
                })))
            .then(Commands.literal("personality")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    ZainPersonality.PersonalityProfile prof = com.zainai.brain.ZainBrainCore.getEffectiveProfile(data);
                    ctx.getSource().sendSuccess(() -> Component.literal(
                        "§bPersonality: §f" + prof.formatWeightsSummary() + " §7— " + prof.getDescription()
                    ), false);
                    return 1;
                })
                .then(Commands.argument("profile", StringArgumentType.word())
                    .suggests((ctx, builder) -> {
                        for (String opt : List.of("balanced", "adventurous", "builder", "warrior", "explorer")) {
                            builder.suggest(opt);
                        }
                        return builder.buildFuture();
                    })
                    .executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        String raw = StringArgumentType.getString(ctx, "profile");
                        ZainPersonality.PersonalityProfile prof = ZainPersonality.PersonalityProfile.fromString(raw);
                        ZainSavedData data = ZainSavedData.get(player.serverLevel());
                        data.setPersonalityProfile(prof.name().toLowerCase(java.util.Locale.ROOT));
                        ctx.getSource().sendSuccess(() -> Component.literal(
                            "§aZain personality set to §f" + prof.getLabel() + "§a: " + prof.getDescription()
                        ), false);
                        return 1;
                    })))
            .then(Commands.literal("skills").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                String msg = "=== ZAIN SKILLS (10) === " + data.getSkills().toCompactSummary();
                ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                return 1;
            }))
            .then(Commands.literal("journal").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                String msg = com.zainai.brain.ZainBrainCore.buildJournalSummary(ZainSavedData.get(player.serverLevel()), null, 10);
                ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                return 1;
            }))
            .then(Commands.literal("history").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                String msg = com.zainai.brain.ZainBrainCore.buildJournalSummary(data, null, 15);
                String chronicleLedger = data.getChronicle().buildLedgerReport(15);
                ctx.getSource().sendSuccess(() -> Component.literal("§7" + msg + "\n§b" + chronicleLedger), false);
                return 1;
            }))
            .then(Commands.literal("chronicle")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    String msg = data.getChronicle().buildLedgerReport(12);
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                    return 1;
                })
                .then(Commands.literal("ledger").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String msg = ZainSavedData.get(player.serverLevel()).getChronicle().buildLedgerReport(20);
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                    return 1;
                }))
                .then(Commands.literal("spatial").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String msg = ZainSavedData.get(player.serverLevel()).getChronicle().buildSpatialReport();
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                    return 1;
                }))
                .then(Commands.literal("storage").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String msg = ZainSavedData.get(player.serverLevel()).getChronicle().buildStorageReport();
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                    return 1;
                }))
                .then(Commands.literal("projects").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String msg = ZainSavedData.get(player.serverLevel()).getChronicle().buildProjectsReport();
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                    return 1;
                }))
                .then(Commands.literal("deaths").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String msg = ZainSavedData.get(player.serverLevel()).getChronicle().buildDeathsReport();
                    ctx.getSource().sendSuccess(() -> Component.literal("§c" + msg), false);
                    return 1;
                }))
                .then(Commands.literal("identity").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String msg = ZainSavedData.get(player.serverLevel()).getChronicle().getIdentity().toSummaryLine();
                    ctx.getSource().sendSuccess(() -> Component.literal("§b[World Identity] §f" + msg), false);
                    return 1;
                }))
                .then(Commands.literal("session")
                    .then(Commands.literal("start").executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ServerLevel sl = player.serverLevel();
                        long day = ZainCampaignManager.getWorldDay(sl);
                        String dim = sl.dimension().location().toString();
                        String msg = ZainSavedData.get(sl).getChronicle().buildSessionStartRecap(day, dim);
                        ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                        return 1;
                    }))
                    .then(Commands.literal("end").executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ServerLevel sl = player.serverLevel();
                        ZainSavedData data = ZainSavedData.get(sl);
                        ZainEntity zain = ZainEntity.findExisting(sl);
                        com.zainai.data.ZainWorldChronicle.SessionSnapshot snap =
                            data.getChronicle().recordSessionEnd(sl, zain, data);
                        ctx.getSource().sendSuccess(() -> Component.literal("§a" + snap.toFormattedSummary()), false);
                        return 1;
                    })))
                .then(Commands.literal("log")
                    .then(Commands.argument("type", StringArgumentType.word())
                        .then(Commands.argument("summary", StringArgumentType.greedyString()).executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayerOrException();
                            ServerLevel sl = player.serverLevel();
                            ZainSavedData data = ZainSavedData.get(sl);
                            String rawType = StringArgumentType.getString(ctx, "type");
                            String summary = StringArgumentType.getString(ctx, "summary");
                            long day = ZainCampaignManager.getWorldDay(sl);
                            String dim = sl.dimension().location().toString();
                            com.zainai.data.ZainWorldChronicle.EventType evType =
                                com.zainai.data.ZainWorldChronicle.EventType.fromString(rawType);
                            com.zainai.data.ZainWorldChronicle.MilestoneEntry entry =
                                data.getChronicle().appendMilestone(
                                    day,
                                    dim,
                                    evType,
                                    summary,
                                    player.blockPosition().toShortString(),
                                    com.zainai.data.ZainWorldChronicle.VerificationStatus.CONFIRMED,
                                    "owner_command"
                                );
                            if (entry == null) {
                                ctx.getSource().sendFailure(Component.literal("Summary cannot be blank."));
                                return 0;
                            }
                            data.setDirty();
                            ctx.getSource().sendSuccess(() -> Component.literal("§a[Chronicle Logged] §f" + entry.toShortLine()), false);
                            return 1;
                        })))))
            .then(Commands.literal("discoveries").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                String v = com.zainai.brain.ZainBrainCore.buildJournalSummary(data, com.zainai.brain.ZainBrainCore.JournalType.VILLAGE, 8);
                String discoveries = com.zainai.brain.ZainBrainCore.buildJournalSummary(data, com.zainai.brain.ZainBrainCore.JournalType.DISCOVERY, 8);
                ctx.getSource().sendSuccess(() -> Component.literal("§a" + v + "\n" + discoveries), false);
                return 1;
            }))
            .then(Commands.literal("locations").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                String msg = com.zainai.brain.ZainBrainCore.buildLocationsAndMapSummary(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()));
                ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                return 1;
            }))
            .then(Commands.literal("memories").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                List<MemoryEntry> mems = data.getMemories();
                if (mems.isEmpty()) {
                    ctx.getSource().sendSuccess(() -> Component.literal("§7No saved memories yet."), false);
                    return 1;
                }
                StringBuilder sb = new StringBuilder("§b=== ZAIN MEMORIES (" + mems.size() + ") ===\n");
                int start = Math.max(0, mems.size() - 10);
                for (int i = start; i < mems.size(); i++) {
                    MemoryEntry m = mems.get(i);
                    sb.append("§7- [").append(m.getCategory().name()).append("] §f").append(m.getText()).append("\n");
                }
                ctx.getSource().sendSuccess(() -> Component.literal(sb.toString().trim()), false);
                return 1;
            }))
            .then(Commands.literal("map").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                String msg = com.zainai.brain.ZainBrainCore.buildLocationsAndMapSummary(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()));
                ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                return 1;
            }))
            .then(Commands.literal("waypoint")
                .then(Commands.literal("list").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainSavedData data = ZainSavedData.get(player.serverLevel());
                    if (data.getWaypoints().isEmpty()) {
                        ctx.getSource().sendSuccess(() -> Component.literal("§7No waypoints saved yet. Use /zain waypoint add <name>."), false);
                        return 1;
                    }
                    StringBuilder sb = new StringBuilder("§b=== WAYPOINTS (" + data.getWaypoints().size() + ") ===\n");
                    for (com.zainai.brain.ZainBrainCore.NamedLocation wp : data.getWaypoints()) {
                        sb.append("§f- ").append(wp.toShortLine()).append("\n");
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal(sb.toString().trim()), false);
                    return 1;
                }))
                .then(Commands.literal("add")
                    .then(Commands.argument("name", StringArgumentType.greedyString()).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        String name = StringArgumentType.getString(ctx, "name").trim();
                        if (name.isEmpty()) return 0;
                        ServerLevel sl = player.serverLevel();
                        ZainSavedData data = ZainSavedData.get(sl);
                        String dimId = sl.dimension().location().toString();
                        long day = ZainCampaignManager.getWorldDay(sl);
                        data.addWaypoint(new com.zainai.brain.ZainBrainCore.NamedLocation(name, "WAYPOINT", dimId, player.blockPosition(), true, day));
                        data.addJournalEntry(new com.zainai.brain.ZainBrainCore.JournalEntry(
                            com.zainai.brain.ZainBrainCore.JournalType.DISCOVERY, "Saved waypoint '" + name + "'", dimId, player.blockPosition(), day));
                        ctx.getSource().sendSuccess(() -> Component.literal("§aSaved waypoint '§f" + name + "§a' at " + player.blockPosition().toShortString()), false);
                        return 1;
                    })))
                .then(Commands.literal("go")
                    .then(Commands.argument("name", StringArgumentType.greedyString()).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        String name = StringArgumentType.getString(ctx, "name").trim();
                        ServerLevel sl = player.serverLevel();
                        ZainSavedData data = ZainSavedData.get(sl);
                        com.zainai.brain.ZainBrainCore.NamedLocation wp = data.findWaypoint(name);
                        if (wp == null) {
                            ctx.getSource().sendFailure(Component.literal("No waypoint found matching '" + name + "'."));
                            return 0;
                        }
                        String dimId = sl.dimension().location().toString();
                        if (!wp.dimensionId().equals(dimId)) {
                            ctx.getSource().sendFailure(Component.literal("Waypoint '" + wp.name() + "' is in " + com.zainai.brain.ZainBrainCore.shortDim(wp.dimensionId()) + "."));
                            return 0;
                        }
                        ZainEntity zain = ZainEntity.findOrSummon(sl, player);
                        if (zain == null) return 0;
                        String hint = com.zainai.brain.ZainBrainCore.suggestSafeRouteHint(data, dimId, zain.blockPosition(), wp.pos());
                        zain.markOwnerCommandActive(1200L);
                        zain.getNavigation().moveTo(wp.pos().getX() + 0.5, wp.pos().getY(), wp.pos().getZ() + 0.5, 1.15D);
                        zain.setCurrentTask("Navigating to waypoint: " + wp.name());
                        ctx.getSource().sendSuccess(() -> Component.literal("§aHeading to §f" + wp.name() + " §7(" + hint + ")"), false);
                        return 1;
                    }))))
            .then(Commands.literal("kingdom").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                String msg = com.zainai.brain.ZainBrainCore.buildKingdomSummary(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()));
                ctx.getSource().sendSuccess(() -> Component.literal("§6" + msg), false);
                return 1;
            }))
            .then(Commands.literal("tasks").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                String msg = com.zainai.brain.ZainBrainCore.buildTaskBoardSummary(ZainSavedData.get(player.serverLevel()));
                ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                return 1;
            }))
            .then(Commands.literal("personalhome")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    String msg = com.zainai.brain.ZainBrainCore.getPersonalHomeStatus(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()));
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                    return 1;
                })
                .then(Commands.literal("status").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    String msg = com.zainai.brain.ZainBrainCore.getPersonalHomeStatus(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()));
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + msg), false);
                    return 1;
                }))
                .then(Commands.literal("set").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    String msg = com.zainai.brain.ZainBrainCore.setPersonalHomeSafely(player, player.serverLevel(), ZainSavedData.get(player.serverLevel()));
                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                }))
                .then(Commands.literal("go").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ServerLevel sl = player.serverLevel();
                    ZainSavedData data = ZainSavedData.get(sl);
                    BlockPos target = data.getPersonalHomePos() != null ? data.getPersonalHomePos() : data.getHome(sl.dimension().location().toString());
                    if (target == null) {
                        ctx.getSource().sendFailure(Component.literal("No personal home or shared base set yet."));
                        return 0;
                    }
                    ZainEntity zain = ZainEntity.findOrSummon(sl, player);
                    if (zain == null) return 0;
                    zain.markOwnerCommandActive(1200L);
                    zain.getNavigation().moveTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, 1.15D);
                    zain.setCurrentTask("Returning to home");
                    ctx.getSource().sendSuccess(() -> Component.literal("§aZain is heading home: §f" + target.toShortString()), false);
                    return 1;
                }))
                .then(Commands.literal("improve").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ServerLevel sl = player.serverLevel();
                    ZainSavedData data = ZainSavedData.get(sl);
                    ZainEntity zain = ZainEntity.findExisting(sl);
                    BlockPos anchor = data.getPersonalHomePos() != null ? data.getPersonalHomePos() : data.getHome(sl.dimension().location().toString());
                    if (anchor == null) anchor = player.blockPosition();
                    String shortage = zain != null ? com.zainai.brain.ZainBrainCore.analyzeResourceShortage(zain, sl, data, com.zainai.brain.ZainBrainCore.getEffectiveProfile(data)) : "unknown";
                    com.zainai.brain.ZainBrainCore.createOrReuseTask(
                        data, "Improve home storage room and lighting", 58, "wood, cobblestone, torches, chests",
                        "BUILDING", sl.dimension().location().toString(), anchor, 4, "easy", "storage", "home_upgrade", true,
                        ZainCampaignManager.getWorldDay(sl));
                    ctx.getSource().sendSuccess(() -> Component.literal("§aQueued home improvement task (checking materials; low: " + shortage + ")."), false);
                    return 1;
                })))
            // ---- EXPANSION 3.0 Commands ----
            .then(Commands.literal("resume").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                if (zain != null) zain.setAutonomous(true);
                com.zainai.brain.ZainUnifiedBrainEngine.handleOwnerResume(zain, player.serverLevel(), data, player);
                ctx.getSource().sendSuccess(() -> Component.literal("§aZain resumed active/autonomous tasks."), false);
                return 1;
            }))
            .then(Commands.literal("dashboard").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                if (zain != null) zain.syncSnapshotToOwner();
                com.zainai.network.ModNetwork.CHANNEL.send(
                    net.minecraftforge.network.PacketDistributor.PLAYER.with(() -> player),
                    new com.zainai.network.S2COpenZainScreenPacket()
                );
                return 1;
            }))
            .then(Commands.literal("expedition")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + com.zainai.expansion.ZainExpeditionManager.buildReport(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                })
                .then(Commands.literal("plan")
                    .executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                        ctx.getSource().sendSuccess(() -> Component.literal("§b" + com.zainai.expansion.ZainExpeditionManager.planExpedition(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()), "cave")), false);
                        return 1;
                    })
                    .then(Commands.argument("type", StringArgumentType.word()).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                        String type = StringArgumentType.getString(ctx, "type");
                        ctx.getSource().sendSuccess(() -> Component.literal("§b" + com.zainai.expansion.ZainExpeditionManager.planExpedition(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()), type)), false);
                        return 1;
                    })))
                .then(Commands.literal("start")
                    .executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                        ctx.getSource().sendSuccess(() -> Component.literal(com.zainai.expansion.ZainExpeditionManager.startExpedition(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()), "")), false);
                        return 1;
                    })
                    .then(Commands.argument("type", StringArgumentType.word()).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                        String type = StringArgumentType.getString(ctx, "type");
                        ctx.getSource().sendSuccess(() -> Component.literal(com.zainai.expansion.ZainExpeditionManager.startExpedition(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()), type)), false);
                        return 1;
                    })))
                .then(Commands.literal("pause").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal(com.zainai.expansion.ZainExpeditionManager.pauseExpedition(zain, ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                }))
                .then(Commands.literal("resume").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal(com.zainai.expansion.ZainExpeditionManager.resumeExpedition(zain, ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                }))
                .then(Commands.literal("cancel").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal(com.zainai.expansion.ZainExpeditionManager.cancelOrReturn(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                }))
                .then(Commands.literal("report").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + com.zainai.expansion.ZainExpeditionManager.buildReport(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                })))
            .then(Commands.literal("trade")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + com.zainai.expansion.ZainTradingManager.scanNearbyTrades(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                })
                .then(Commands.literal("scan").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + com.zainai.expansion.ZainTradingManager.scanNearbyTrades(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                }))
                .then(Commands.literal("report").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal("§6" + com.zainai.expansion.ZainTradingManager.buildEconomyTradeReport(zain, ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                }))
                .then(Commands.literal("buy")
                    .then(Commands.argument("item", StringArgumentType.greedyString()).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                        String item = StringArgumentType.getString(ctx, "item");
                        ctx.getSource().sendSuccess(() -> Component.literal(com.zainai.expansion.ZainTradingManager.executeBestAffordableTrade(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()), item)), false);
                        return 1;
                    }))))
            .then(Commands.literal("survival")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal("§a" + com.zainai.expansion.ZainSurvivalLifeManager.buildSurvivalSummary(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                })
                .then(Commands.literal("status").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal("§a" + com.zainai.expansion.ZainSurvivalLifeManager.buildSurvivalSummary(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                }))
                .then(Commands.literal("animals").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal(com.zainai.expansion.ZainSurvivalLifeManager.tryTendAnimals(zain, player.serverLevel())), false);
                    return 1;
                }))
                .then(Commands.literal("fish").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal(com.zainai.expansion.ZainSurvivalLifeManager.checkFishingReadiness(zain, player.serverLevel())), false);
                    return 1;
                }))
                .then(Commands.literal("cook").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + com.zainai.expansion.ZainSurvivalLifeManager.checkCookingStatus(zain, player.serverLevel())), false);
                    return 1;
                })))
            .then(Commands.literal("dimension")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal("§d" + com.zainai.expansion.ZainDimensionIntelligence.buildDimensionStatus(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                })
                .then(Commands.literal("nether").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ctx.getSource().sendSuccess(() -> Component.literal("§c" + com.zainai.expansion.ZainDimensionIntelligence.checkNetherReadiness(ZainEntity.findExisting(player.serverLevel()))), false);
                    return 1;
                }))
                .then(Commands.literal("end").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ctx.getSource().sendSuccess(() -> Component.literal("§5" + com.zainai.expansion.ZainDimensionIntelligence.checkEndReadiness(ZainEntity.findExisting(player.serverLevel()))), false);
                    return 1;
                }))
                .then(Commands.literal("portal").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal(com.zainai.expansion.ZainDimensionIntelligence.saveNearestPortal(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                })))
            .then(Commands.literal("transport")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + com.zainai.expansion.ZainTransportManager.scanTransportOptions(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                })
                .then(Commands.literal("status").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal("§b" + com.zainai.expansion.ZainTransportManager.scanTransportOptions(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                }))
                .then(Commands.literal("compare")
                    .then(Commands.argument("distance", IntegerArgumentType.integer(1, 5000)).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        int dist = IntegerArgumentType.getInteger(ctx, "distance");
                        ctx.getSource().sendSuccess(() -> Component.literal("§b" + com.zainai.expansion.ZainTransportManager.recommendMode(ZainEntity.findExisting(player.serverLevel()), player.serverLevel(), dist)), false);
                        return 1;
                    })))
                .then(Commands.literal("mount").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ctx.getSource().sendSuccess(() -> Component.literal(com.zainai.expansion.ZainTransportManager.tryMountNearest(ZainEntity.findExisting(player.serverLevel()), player.serverLevel())), false);
                    return 1;
                }))
                .then(Commands.literal("dismount").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ctx.getSource().sendSuccess(() -> Component.literal(com.zainai.expansion.ZainTransportManager.dismountSafely(ZainEntity.findExisting(player.serverLevel()))), false);
                    return 1;
                })))
            .then(Commands.literal("redstone")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ctx.getSource().sendSuccess(() -> Component.literal("§c" + com.zainai.expansion.ZainRedstoneEngineer.scanNearbyComponents(ZainEntity.findExisting(player.serverLevel()), player.serverLevel())), false);
                    return 1;
                })
                .then(Commands.literal("scan").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ctx.getSource().sendSuccess(() -> Component.literal("§c" + com.zainai.expansion.ZainRedstoneEngineer.scanNearbyComponents(ZainEntity.findExisting(player.serverLevel()), player.serverLevel())), false);
                    return 1;
                }))
                .then(Commands.literal("projects").executes(ctx -> {
                    ctx.getSource().sendSuccess(() -> Component.literal("§c" + com.zainai.expansion.ZainRedstoneEngineer.listProjects()), false);
                    return 1;
                }))
                .then(Commands.literal("plan")
                    .then(Commands.argument("project", StringArgumentType.word()).executes(ctx -> {
                        ServerPlayer player = ctx.getSource().getPlayerOrException();
                        String proj = StringArgumentType.getString(ctx, "project");
                        ctx.getSource().sendSuccess(() -> Component.literal("§c" + com.zainai.expansion.ZainRedstoneEngineer.planProject(ZainEntity.findExisting(player.serverLevel()), player.serverLevel(), ZainSavedData.get(player.serverLevel()), proj)), false);
                        return 1;
                    }))))
            .then(Commands.literal("treasure")
                .executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ctx.getSource().sendSuccess(() -> Component.literal("§6" + com.zainai.expansion.ZainTreasureHunter.buildTreasureSummary(ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                })
                .then(Commands.literal("status").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ctx.getSource().sendSuccess(() -> Component.literal("§6" + com.zainai.expansion.ZainTreasureHunter.buildTreasureSummary(ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                }))
                .then(Commands.literal("map").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                    ctx.getSource().sendSuccess(() -> Component.literal(com.zainai.expansion.ZainTreasureHunter.inspectMapsInBackpack(zain, player.serverLevel(), ZainSavedData.get(player.serverLevel()))), false);
                    return 1;
                })))
            .then(Commands.literal("assign")
                .then(Commands.argument("player", StringArgumentType.word())
                    .then(Commands.argument("task", StringArgumentType.greedyString()).executes(ctx -> {
                        ServerPlayer actor = ctx.getSource().getPlayerOrException();
                        String target = StringArgumentType.getString(ctx, "player");
                        String task = StringArgumentType.getString(ctx, "task");
                        ctx.getSource().sendSuccess(() -> Component.literal(com.zainai.expansion.ZainMultiplayerTeamManager.assignTask(actor, ZainSavedData.get(actor.serverLevel()), target, task)), false);
                        return 1;
                    }))))
            .then(Commands.literal("help").executes(ctx -> {
                ctx.getSource().sendSuccess(() -> Component.literal(
                    "Zain 3.0: /zain dashboard|expedition [plan|start|pause|resume|cancel|report]|trade [scan|buy|report]|survival [status|animals|fish|cook]|dimension [nether|end|portal]|transport [status|compare|mount|dismount]|redstone [scan|projects|plan]|treasure [status|map]|team [status|invite|remove|report]|assign <p> <task>|recovery [report|go|clear]|brain [status|pause|resume]|personality|skills|journal|history|discoveries|locations|memories|map|waypoint|kingdom|tasks|personalhome|mode|stop|pause|resume|objective|decision|lessons|tab|tpa|wand|area|combat|escape|status|config"
                ), false);
                return 1;
            }))
            .then(Commands.literal("status").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
                String bag = zain != null ? ZainInventoryManager.summarizeInventory(zain.getBackpack()) : "not summoned";
                String jobs = zain != null ? zain.buildActiveJobsSummary(player.serverLevel()) : "";
                String brain = com.zainai.brain.ZainBrainCore.buildBrainStatus(zain, player.serverLevel(), data);
                String summary = String.format("Mode: %s | Mood: %s | %s | Chat: %s | Prog: %s | Gear: %s | Friendship: %d (%s) | Jobs: %s | Skills: %s | Bag: %s",
                    data.getState().getLabel(),
                    data.getMood().getLabel(),
                    brain,
                    data.getChatVerbosity(),
                    data.getProgressionMode(),
                    data.getGearShareMode(),
                    data.getFriendship(),
                    ZainPersonality.getFriendshipTier(data.getFriendship()),
                    jobs.isEmpty() ? "none" : jobs,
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
