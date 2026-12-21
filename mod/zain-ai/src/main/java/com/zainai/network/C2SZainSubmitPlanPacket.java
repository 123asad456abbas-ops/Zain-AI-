package com.zainai.network;

import com.zainai.building.BlueprintParser;
import com.zainai.building.BuildPlan;
import com.zainai.config.ZainConfig;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Submits a validated Gemini-analyzed BuildPlan JSON from the client's reference image/video-frame
 * analysis to the server, anchoring it safely in front of the player with an in-world preview.
 */
public final class C2SZainSubmitPlanPacket {
    private final String jsonBlueprint;

    public C2SZainSubmitPlanPacket(String jsonBlueprint) {
        this.jsonBlueprint = jsonBlueprint == null ? "" : jsonBlueprint;
    }

    public static void encode(C2SZainSubmitPlanPacket msg, FriendlyByteBuf buf) {
        buf.writeUtf(msg.jsonBlueprint, 32767);
    }

    public static C2SZainSubmitPlanPacket decode(FriendlyByteBuf buf) {
        return new C2SZainSubmitPlanPacket(buf.readUtf(32767));
    }

    public static void handle(C2SZainSubmitPlanPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || msg.jsonBlueprint.isBlank()) return;
            ZainSavedData data = ZainSavedData.get(player.serverLevel());
            ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
            if (zain == null) {
                if (data.isPendingRespawn()) {
                    long remTicks = Math.max(0L, data.getRespawnReadyGameTime() - player.serverLevel().getServer().overworld().getGameTime());
                    long remSec = (remTicks + 19L) / 20L;
                    player.displayClientMessage(
                        net.minecraft.network.chat.Component.literal("§e[Zain] §fRespawning in " + remSec + "s..."),
                        false
                    );
                    return;
                }
                zain = ZainEntity.findOrSummon(player.serverLevel(), player);
                if (zain == null) return;
            }
            BlockPos origin = player.blockPosition().relative(player.getDirection(), 4);

            BuildPlan parsed = BlueprintParser.parseFromJson(
                msg.jsonBlueprint,
                origin,
                ZainConfig.COMMON.largeBuildPermissionThreshold.get()
            );
            if (parsed == null) {
                zain.sendChatToOwner("I couldn't parse that blueprint JSON — try a clearer image or prompt.",
                    ZainMood.CURIOUS, "en");
                return;
            }
            BuildPlan personalized = parsed.applyMaterialPreferences(data.getBuildMaterialCorrections());
            personalized.setDimensionId(player.serverLevel().dimension().location().toString());
            data.setActiveBuildPlan(personalized);
            zain.setResumeBuildWhenGathered(false);
            zain.setZainState(ZainState.BUILD);
            if (!personalized.isApproved()) {
                zain.setCurrentTask("Awaiting approval: " + personalized.getName());
                zain.sendChatToOwner(
                    "Plan ready: " + personalized.getName() + " (" + personalized.getSteps().size()
                        + " blocks). Preview shown! Approve in Build tab (Z) or /zain plan approve.",
                    ZainMood.CURIOUS, "en"
                );
            } else {
                zain.setCurrentTask("Building " + personalized.getName());
            }
            zain.syncSnapshotToOwner();
        });
        ctx.setPacketHandled(true);
    }
}
