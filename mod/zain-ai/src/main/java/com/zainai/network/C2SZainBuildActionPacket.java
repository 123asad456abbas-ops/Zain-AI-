package com.zainai.network;

import com.zainai.building.BuildPlan;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Approves or cancels the pending BuildPlan (enforcing the large/destructive safety gate).
 */
public final class C2SZainBuildActionPacket {
    public enum Action {
        APPROVE,
        CANCEL
    }

    private final Action action;

    public C2SZainBuildActionPacket(Action action) {
        this.action = action;
    }

    public static void encode(C2SZainBuildActionPacket msg, FriendlyByteBuf buf) {
        buf.writeEnum(msg.action);
    }

    public static C2SZainBuildActionPacket decode(FriendlyByteBuf buf) {
        return new C2SZainBuildActionPacket(buf.readEnum(Action.class));
    }

    public static void handle(C2SZainBuildActionPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;
            ZainSavedData data = ZainSavedData.get(player.serverLevel());
            if (!C2SZainCommandPacket.hasControlPermission(player, data)) {
                player.displayClientMessage(
                    net.minecraft.network.chat.Component.literal("§c[Zain] §fOnly the companion owner can approve or cancel builds."),
                    false
                );
                return;
            }
            ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
            BuildPlan plan = data.getActiveBuildPlan();
            if (plan == null) return;

            if (msg.action == Action.APPROVE) {
                plan.setApproved(true);
                data.setActiveBuildPlan(plan);
                if (zain != null) {
                    zain.setZainState(ZainState.BUILD);
                    zain.setMood(ZainMood.FOCUSED);
                    zain.setCurrentTask("Building " + plan.getName());
                    zain.sendChatToOwner("Approved! Starting construction of " + plan.getName() + "!",
                        ZainMood.FOCUSED, "en");
                    zain.syncSnapshotToOwner();
                }
            } else {
                data.setActiveBuildPlan(null);
                if (zain != null) {
                    zain.setResumeBuildWhenGathered(false);
                    zain.setZainState(ZainState.FOLLOW);
                    zain.setCurrentTask("Build plan cancelled");
                    zain.sendChatToOwner("Got it, cancelling that build plan.", ZainMood.CHEERFUL, "en");
                    zain.syncSnapshotToOwner();
                }
            }
        });
        ctx.setPacketHandled(true);
    }
}
