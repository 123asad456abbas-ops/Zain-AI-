package com.zainai.network;

import com.zainai.data.MemoryEntry;
import com.zainai.data.ZainSavedData;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainMood;
import com.zainai.entity.ZainState;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * Sends companion control commands (Follow/Stay/Explore/Return/Mine/Farm/Craft/Autonomous/Memory) to the server.
 */
public final class C2SZainCommandPacket {
    public enum Action {
        FOLLOW,
        STAY,
        EXPLORE,
        RETURN,
        MINE,
        FARM,
        CRAFT,
        TOGGLE_AUTONOMOUS,
        SUMMON,
        REMEMBER_FACT,
        REQUEST_BUILD,
        OPEN_BACKPACK,
        SET_MOOD,
        PLAY_EMOTE
    }

    private final Action action;
    private final String parameter;

    public C2SZainCommandPacket(Action action, String parameter) {
        this.action = action;
        this.parameter = parameter == null ? "" : parameter;
    }

    public static void encode(C2SZainCommandPacket msg, FriendlyByteBuf buf) {
        buf.writeEnum(msg.action);
        buf.writeUtf(msg.parameter, 256);
    }

    public static C2SZainCommandPacket decode(FriendlyByteBuf buf) {
        return new C2SZainCommandPacket(buf.readEnum(Action.class), buf.readUtf(256));
    }

    public static void handle(C2SZainCommandPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null) return;
            ZainEntity zain = ZainEntity.findOrSummon(player.serverLevel(), player);
            if (zain == null) return;
            ZainSavedData data = ZainSavedData.get(player.serverLevel());

            switch (msg.action) {
                case FOLLOW -> {
                    zain.setZainState(ZainState.FOLLOW);
                    zain.setCurrentTask("Following " + player.getGameProfile().getName());
                }
                case STAY -> {
                    zain.setZainState(ZainState.STAY);
                    zain.getNavigation().stop();
                    zain.setCurrentTask("Holding position");
                }
                case EXPLORE -> {
                    zain.setZainState(ZainState.EXPLORE);
                    zain.setCurrentTask("Exploring caves & villages");
                }
                case RETURN -> {
                    zain.recallToOwner(player);
                    zain.setZainState(ZainState.RETURN_TO_PLAYER);
                }
                case MINE -> {
                    zain.setRequestedMineTarget(msg.parameter.isBlank() ? "ore" : msg.parameter);
                    zain.setZainState(ZainState.MINE);
                    zain.setCurrentTask("Mining " + zain.getRequestedMineTarget());
                }
                case FARM -> {
                    zain.setZainState(ZainState.FARM);
                    zain.setCurrentTask("Tending crops");
                }
                case CRAFT -> {
                    zain.setRequestedCraftItem(msg.parameter.isBlank() ? "torch" : msg.parameter);
                    zain.setZainState(ZainState.CRAFT);
                }
                case TOGGLE_AUTONOMOUS -> {
                    boolean next = !zain.isAutonomous();
                    zain.setAutonomous(next);
                    zain.setMood(next ? ZainMood.CURIOUS : ZainMood.FOCUSED);
                    zain.setCurrentTask(next ? "Autonomous mode enabled" : "Manual command mode");
                }
                case SUMMON -> zain.recallToOwner(player);
                case REMEMBER_FACT -> {
                    data.addMemory(MemoryEntry.Category.PREFERENCE, msg.parameter);
                    zain.addFriendship(5);
                }
                case REQUEST_BUILD -> zain.requestQuickBuild(msg.parameter, player);
                case OPEN_BACKPACK -> zain.openBackpack(player);
                case SET_MOOD -> {
                    try {
                        zain.setMood(ZainMood.valueOf(msg.parameter.trim().toUpperCase()));
                    } catch (IllegalArgumentException ignored) {}
                }
                case PLAY_EMOTE -> zain.triggerEmote(com.zainai.entity.ZainEmote.fromName(msg.parameter));
            }
            zain.syncSnapshotToOwner();
        });
        ctx.setPacketHandled(true);
    }
}
