package com.zainai.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.zainai.ZainAiMod;
import com.zainai.building.BuildPlan;
import com.zainai.data.ZainPersonality;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import com.zainai.entity.ai.ZainInventoryManager;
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
            .then(Commands.literal("follow").executes(ctx -> setMode(ctx.getSource(), ZainState.FOLLOW)))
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
                    "StrictBuild:%s | Table3x3:%s | ChunkLoad:%s | KeepInvDeath:%s | AutoJoin:%s | AutoRespawn:%s",
                    com.zainai.config.ZainConfig.COMMON.strictSurvivalBuilding.get(),
                    com.zainai.config.ZainConfig.COMMON.requireCraftingTableFor3x3.get(),
                    com.zainai.config.ZainConfig.COMMON.keepZainChunkLoaded.get(),
                    com.zainai.config.ZainConfig.COMMON.keepInventoryOnDeath.get(),
                    com.zainai.config.ZainConfig.COMMON.autoJoinOnWorldLoad.get(),
                    com.zainai.config.ZainConfig.COMMON.autoRespawnOnDeath.get()
                );
                ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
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
