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
        PLAY_EMOTE,
        GIVE_ITEM,
        ATTACK_MOB,
        PROTECT,
        SET_HOME,
        GO_HOME,
        FETCH_FROM_CHEST,
        DEPOSIT_TO_CHEST,
        EQUIP_GEAR,
        SET_INDEPENDENT,
        SET_CHAT_VERBOSITY,
        SET_PROGRESSION_MODE,
        SET_GEAR_MODE,
        SET_PRESET,
        SHOW_ORE_GUIDE,
        ENCHANT_GEAR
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

    /** Shared server-side permission validator: only companion owner (or op level >= 2) may control Zain. */
    public static boolean hasControlPermission(ServerPlayer player, ZainSavedData data) {
        if (player == null) return false;
        if (data == null || data.getOwnerUuid() == null) return true;
        return data.getOwnerUuid().equals(player.getUUID()) || player.hasPermissions(2);
    }

    public static void handle(C2SZainCommandPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
        NetworkEvent.Context ctx = ctxSupplier.get();
        ctx.enqueueWork(() -> {
            ServerPlayer player = ctx.getSender();
            if (player == null || msg.action == null) return;
            ZainSavedData data = ZainSavedData.get(player.serverLevel());
            if (!hasControlPermission(player, data)) {
                player.displayClientMessage(
                    net.minecraft.network.chat.Component.literal("§c[Zain] §fOnly the companion owner can control Zain AI."),
                    false
                );
                return;
            }
            ZainEntity zain = ZainEntity.findExisting(player.serverLevel());
            if (zain == null) {
                if (msg.action != Action.SUMMON && data.isPendingRespawn()) {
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

            if (msg.action != Action.SET_MOOD && msg.action != Action.PLAY_EMOTE
                && msg.action != Action.REMEMBER_FACT && msg.action != Action.TOGGLE_AUTONOMOUS
                && msg.action != Action.SET_CHAT_VERBOSITY && msg.action != Action.SET_PROGRESSION_MODE
                && msg.action != Action.SET_GEAR_MODE && msg.action != Action.SET_PRESET
                && msg.action != Action.SHOW_ORE_GUIDE && msg.action != Action.SET_INDEPENDENT) {
                zain.markOwnerCommandActive(1200L);
            }

            switch (msg.action) {
                case FOLLOW -> {
                    zain.setResumeBuildWhenGathered(false);
                    zain.clearPendingChestTask();
                    zain.setZainState(ZainState.FOLLOW);
                    zain.setCurrentTask("Following " + player.getGameProfile().getName());
                }
                case STAY -> {
                    zain.setResumeBuildWhenGathered(false);
                    zain.clearPendingChestTask();
                    zain.setZainState(ZainState.STAY);
                    zain.getNavigation().stop();
                    zain.setCurrentTask("Holding position");
                }
                case EXPLORE -> {
                    zain.setResumeBuildWhenGathered(false);
                    zain.clearPendingChestTask();
                    zain.setZainState(ZainState.EXPLORE);
                    zain.setCurrentTask("Exploring caves & villages");
                }
                case RETURN -> {
                    zain.setResumeBuildWhenGathered(false);
                    zain.clearPendingChestTask();
                    zain.recallToOwner(player);
                    zain.setZainState(ZainState.RETURN_TO_PLAYER);
                }
                case MINE -> {
                    zain.setResumeBuildWhenGathered(false);
                    zain.clearPendingChestTask();
                    String raw = msg.parameter.isBlank() ? "ore" : msg.parameter.trim();
                    String target = raw;
                    int count = 0;
                    int colon = raw.indexOf(':');
                    if (colon > 0) {
                        target = raw.substring(0, colon);
                        try { count = Integer.parseInt(raw.substring(colon + 1)); } catch (NumberFormatException ignored) {}
                    }
                    zain.setRequestedMineTarget(target);
                    zain.setRequestedMineCount(count);
                    zain.setZainState(ZainState.MINE);
                    zain.setCurrentTask(count > 0 ? "Collecting " + count + "x " + target : "Mining " + target);
                }
                case FARM -> {
                    zain.setResumeBuildWhenGathered(false);
                    zain.clearPendingChestTask();
                    zain.setZainState(ZainState.FARM);
                    zain.setCurrentTask("Tending crops");
                }
                case CRAFT -> {
                    zain.setResumeBuildWhenGathered(false);
                    zain.clearPendingChestTask();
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
                case REQUEST_BUILD -> {
                    zain.setResumeBuildWhenGathered(false);
                    zain.clearPendingChestTask();
                    zain.requestQuickBuild(msg.parameter, player);
                }
                case OPEN_BACKPACK -> zain.openBackpack(player);
                case SET_MOOD -> {
                    try {
                        zain.setMood(ZainMood.valueOf(msg.parameter.trim().toUpperCase()));
                    } catch (IllegalArgumentException ignored) {}
                }
                case PLAY_EMOTE -> zain.triggerEmote(com.zainai.entity.ZainEmote.fromName(msg.parameter));
                case GIVE_ITEM -> {
                    String item = msg.parameter.trim();
                    int count = 4;
                    int colon = item.indexOf(':');
                    if (colon > 0) {
                        try { count = Integer.parseInt(item.substring(colon + 1)); } catch (NumberFormatException ignored) {}
                        item = item.substring(0, colon);
                    }
                    zain.giveItemToOwner(player, item, count);
                }
                case ATTACK_MOB -> zain.setForcedCombatTargetByName(player, msg.parameter);
                case PROTECT -> {
                    boolean active = msg.parameter.isBlank() || !"false".equalsIgnoreCase(msg.parameter.trim());
                    zain.setProtectMode(active);
                    zain.setZainState(ZainState.FOLLOW);
                    zain.sendLocalizedToOwner(
                        active ? "Protect mode ON! Main tumhare saath guard kar raha hoon." : "Protect mode OFF.",
                        active ? "Protect mode ON! I've got your back." : "Protect mode OFF.",
                        active ? "حفاظت موڈ آن!" : "حفاظت موڈ آف!",
                        active ? ZainMood.FOCUSED : ZainMood.CHEERFUL
                    );
                }
                case SET_HOME -> zain.setHomeHere(player);
                case GO_HOME -> zain.returnHome(player);
                case FETCH_FROM_CHEST -> {
                    String item = msg.parameter.trim();
                    int count = 8;
                    int colon = item.indexOf(':');
                    if (colon > 0) {
                        try { count = Integer.parseInt(item.substring(colon + 1)); } catch (NumberFormatException ignored) {}
                        item = item.substring(0, colon);
                    }
                    if (!zain.requestFetchFromChest(player, item, count)) {
                        zain.giveItemToOwner(player, item, count);
                    }
                }
                case DEPOSIT_TO_CHEST -> zain.requestDepositSurplus(player);
                case EQUIP_GEAR -> zain.requestEquipAndRetrieveTools(player);
                case SET_INDEPENDENT -> {
                    String arg = msg.parameter.trim().toLowerCase();
                    boolean turnOn = "toggle".equals(arg) || arg.isBlank()
                        ? !data.isIndependentMode()
                        : ("true".equals(arg) || "on".equals(arg) || "1".equals(arg));
                    if (turnOn) {
                        com.zainai.entity.ai.ZainIndependentPlanner.startIndependentMode(zain, player.serverLevel(), data, player);
                    } else {
                        com.zainai.entity.ai.ZainIndependentPlanner.stopIndependentMode(zain, player.serverLevel(), data, true);
                        zain.sendLocalizedToOwner(
                            "Independent Mode OFF — wapas tumhare saath follow kar raha hoon!",
                            "Independent Mode OFF — back to following you!",
                            "انڈیپینڈنٹ موڈ آف — واپس آپ کے ساتھ ہوں!",
                            ZainMood.CHEERFUL
                        );
                    }
                }
                case SET_CHAT_VERBOSITY -> {
                    data.setChatVerbosity(msg.parameter);
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "§e[Zain] §fChat verbosity: §a" + data.getChatVerbosity()), false);
                }
                case SET_PROGRESSION_MODE -> {
                    data.setProgressionMode(msg.parameter);
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "§e[Zain] §fProgression mode: §a" + data.getProgressionMode()), false);
                }
                case SET_GEAR_MODE -> {
                    data.setGearShareMode(msg.parameter);
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "§e[Zain] §fGear mode: §a" + data.getGearShareMode()), false);
                }
                case SET_PRESET -> {
                    data.setPlaystylePreset(msg.parameter);
                    if ("fighter".equals(data.getPlaystylePreset())) {
                        zain.setProtectMode(true);
                    }
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "§e[Zain] §fPlaystyle preset: §a" + data.getPlaystylePreset()), false);
                }
                case SHOW_ORE_GUIDE -> {
                    String guide = com.zainai.entity.ai.ZainMiningPlanner.getAllOreDepthsGuide();
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "§b[Zain Ores 1.20.1] §f" + guide), false);
                }
                case ENCHANT_GEAR -> {
                    zain.requestEnchantAndRepair();
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "§d[Zain] §fChecking enchanting table, bookshelves & anvil for gear upgrades!"), false);
                }
            }
            zain.syncSnapshotToOwner();
        });
        ctx.setPacketHandled(true);
    }
}
