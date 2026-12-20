package com.zainai.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.zainai.ZainAiMod;
import com.zainai.building.BuildPlan;
import com.zainai.data.ZainPersonality;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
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
                        zain.setZainState(ZainState.FOLLOW);
                        zain.syncSnapshotToOwner();
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal("Cancelled build plan."), false);
                    return 1;
                })))
            .then(Commands.literal("status").executes(ctx -> {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                ZainSavedData data = ZainSavedData.get(player.serverLevel());
                String summary = String.format("Mode: %s | Mood: %s | Friendship: %d (%s) | Skills: %s",
                    data.getState().getLabel(),
                    data.getMood().getLabel(),
                    data.getFriendship(),
                    ZainPersonality.getFriendshipTier(data.getFriendship()),
                    data.getSkills().toCompactSummary());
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
