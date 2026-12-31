package com.zainai.client;

import com.zainai.ai.GeminiConnectionStatus;
import com.zainai.data.MemoryEntry;
import com.zainai.data.SkillType;
import com.zainai.data.ZainPersonality;
import com.zainai.network.C2SRequestSyncPacket;
import com.zainai.network.C2SZainCommandPacket;
import com.zainai.network.ModNetwork;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import javax.swing.JFileChooser;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.io.File;
import java.nio.file.Path;
import java.util.List;

/**
 * Complete 4-tab in-game Forge GUI for Zain AI:
 *  - Talk: real chat transcript (English & Urdu), text send, Mic ON/OFF, Mute, Reconnect, Disconnect,
 *          live volume bar, API connection status.
 *  - Actions: Follow, Stay, Explore, Return, Mine, Farm, Craft, Autonomous toggle, live HP/Hunger/Mood.
 *  - Build: Pick reference image (.png/.jpg), pick multiple video frames, analyze design,
 *           material list, Approve & Build / Cancel buttons matching the 3D preview.
 *  - Memory: Friendship score & tier, personal goals, recent memories, and all 6 Skill XP bars.
 */
public class ZainScreen extends Screen {
    private enum Tab { TALK, ACTIONS, BUILD, MEMORY, MODES, HUB, KEY }

    private static final int PANEL_W = 300;
    private static final int PANEL_H = 224;
    private static final ResourceLocation LOGO_TEX = new ResourceLocation("zainai", "textures/gui/zain_logo.png");

    private Tab activeTab = Tab.TALK;
    private int left;
    private int top;
    private EditBox chatInput;
    private EditBox buildPromptInput;
    private EditBox apiKeyInput;
    private String keyFeedback = "";
    private int chatScrollOffset = 0;

    public ZainScreen() {
        super(Component.translatable("gui.zainai.title"));
    }

    @Override
    protected void init() {
        super.init();
        ModNetwork.CHANNEL.sendToServer(new C2SRequestSyncPacket());
        this.left = (this.width - PANEL_W) / 2;
        this.top = (this.height - PANEL_H) / 2;
        rebuildTabWidgets();
    }

    private void switchTab(Tab next) {
        this.activeTab = next;
        this.clearWidgets();
        rebuildTabWidgets();
    }

    private void rebuildTabWidgets() {
        // 8 compact tabs: Talk, Actions, Build, Memory, Modes, Hub, Key, Dash (Control Centre)
        int tabW = 35;
        int gap = 2;
        int x = left + 3;
        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.tab.talk"),
            b -> switchTab(Tab.TALK)).bounds(x, top + 24, tabW, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.tab.actions"),
            b -> switchTab(Tab.ACTIONS)).bounds(x + (tabW + gap), top + 24, tabW, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.tab.build"),
            b -> switchTab(Tab.BUILD)).bounds(x + (tabW + gap) * 2, top + 24, tabW, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.tab.memory"),
            b -> switchTab(Tab.MEMORY)).bounds(x + (tabW + gap) * 3, top + 24, tabW, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.tab.modes"),
            b -> switchTab(Tab.MODES)).bounds(x + (tabW + gap) * 4, top + 24, tabW, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.tab.hub"),
            b -> switchTab(Tab.HUB)).bounds(x + (tabW + gap) * 5, top + 24, tabW, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.tab.key"),
            b -> switchTab(Tab.KEY)).bounds(x + (tabW + gap) * 6, top + 24, tabW, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.tab.dash"),
            b -> {
                if (this.minecraft != null) {
                    this.minecraft.setScreen(new ZainDashboardScreen(this));
                }
            }).bounds(x + (tabW + gap) * 7, top + 24, tabW, 18).build());

        switch (activeTab) {
            case TALK -> buildTalkTab();
            case ACTIONS -> buildActionsTab();
            case BUILD -> buildBuildTab();
            case MEMORY -> buildMemoryTab();
            case MODES -> buildModesTab();
            case HUB -> buildHubTab();
            case KEY -> buildKeyTab();
        }
    }

    private void buildHubTab() {
        int col1 = left + 10;
        int col2 = left + 104;
        int col3 = left + 198;
        int bw = 92;
        int bh = 18;
        int y0 = top + 98;
        int step = 21;

        // Row 1: Pause / Resume / Refresh
        addRenderableWidget(Button.builder(Component.literal("Pause"),
            b -> runServerSlash("zain pause")).bounds(col1, y0, bw, bh).build());
        addRenderableWidget(Button.builder(Component.literal("Resume"),
            b -> runServerSlash("zain resume")).bounds(col2, y0, bw, bh).build());
        addRenderableWidget(Button.builder(Component.literal("Sync Live"),
            b -> ModNetwork.CHANNEL.sendToServer(new C2SRequestSyncPacket())).bounds(col3, y0, bw, bh).build());

        // Row 2: Expedition / Trade / Survival
        addRenderableWidget(Button.builder(Component.literal("Expedition"),
            b -> runServerSlash("zain expedition report")).bounds(col1, y0 + step, bw, bh).build());
        addRenderableWidget(Button.builder(Component.literal("Trade Scan"),
            b -> runServerSlash("zain trade scan")).bounds(col2, y0 + step, bw, bh).build());
        addRenderableWidget(Button.builder(Component.literal("Survival"),
            b -> runServerSlash("zain survival status")).bounds(col3, y0 + step, bw, bh).build());

        // Row 3: Dimension / Transport / Redstone
        addRenderableWidget(Button.builder(Component.literal("Dimensions"),
            b -> runServerSlash("zain dimension status")).bounds(col1, y0 + step * 2, bw, bh).build());
        addRenderableWidget(Button.builder(Component.literal("Transport"),
            b -> runServerSlash("zain transport compare")).bounds(col2, y0 + step * 2, bw, bh).build());
        addRenderableWidget(Button.builder(Component.literal("Redstone"),
            b -> runServerSlash("zain redstone scan")).bounds(col3, y0 + step * 2, bw, bh).build());

        // Row 4: Treasure / Recovery / Team
        addRenderableWidget(Button.builder(Component.literal("Treasure"),
            b -> runServerSlash("zain treasure status")).bounds(col1, y0 + step * 3, bw, bh).build());
        addRenderableWidget(Button.builder(Component.literal("Recovery"),
            b -> runServerSlash("zain recovery report")).bounds(col2, y0 + step * 3, bw, bh).build());
        addRenderableWidget(Button.builder(Component.literal("Team Report"),
            b -> runServerSlash("zain team report")).bounds(col3, y0 + step * 3, bw, bh).build());

        // Row 5: Kingdom / Brain Report / Home
        addRenderableWidget(Button.builder(Component.literal("Kingdom"),
            b -> runServerSlash("zain kingdom")).bounds(col1, y0 + step * 4, bw, bh).build());
        addRenderableWidget(Button.builder(Component.literal("Go Home"),
            b -> sendCmd(C2SZainCommandPacket.Action.GO_HOME, "")).bounds(col2, y0 + step * 4, bw, bh).build());
        addRenderableWidget(Button.builder(Component.literal("Journal"),
            b -> runServerSlash("zain journal")).bounds(col3, y0 + step * 4, bw, bh).build());
    }

    private void runServerSlash(String cmdNoSlash) {
        if (this.minecraft != null && this.minecraft.player != null && this.minecraft.player.connection != null) {
            this.minecraft.player.connection.sendCommand(cmdNoSlash);
        }
    }

    private void buildTalkTab() {
        chatInput = new EditBox(this.font, left + 10, top + PANEL_H - 52, 224, 18, Component.literal("Message"));
        chatInput.setMaxLength(256);
        chatInput.setHint(Component.literal("Talk in English or Urdu..."));
        addRenderableWidget(chatInput);

        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.btn.send"), b -> {
            String text = chatInput.getValue().trim();
            if (!text.isEmpty()) {
                ClientZainCache.sendPlayerChat(text);
                chatInput.setValue("");
            }
        }).bounds(left + 238, top + PANEL_H - 52, 52, 18).build());

        // Real Voice / Live API Controls: Mic / Mute, Reconnect, Disconnect
        boolean liveRunning = ClientZainCache.getLiveClient().getCapture().isRunning();
        boolean muted = ClientZainCache.getLiveClient().getCapture().isMuted();
        String micLabel = !liveRunning ? "Start Mic" : (muted ? "Unmute" : "Mute Mic");

        addRenderableWidget(Button.builder(Component.literal(micLabel), b -> {
            ClientZainCache.toggleMuteOrStartVoice();
            switchTab(Tab.TALK);
        }).bounds(left + 10, top + PANEL_H - 28, 86, 18).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.btn.reconnect"), b -> {
            ClientZainCache.connectVoiceSession();
            switchTab(Tab.TALK);
        }).bounds(left + 102, top + PANEL_H - 28, 88, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Disconnect"), b -> {
            ClientZainCache.disconnectVoice();
            switchTab(Tab.TALK);
        }).bounds(left + 196, top + PANEL_H - 28, 94, 18).build());
    }

    private void buildActionsTab() {
        int col1 = left + 12;
        int col2 = left + 108;
        int col3 = left + 204;
        int bw = 86;

        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.btn.follow"),
            b -> sendCmd(C2SZainCommandPacket.Action.FOLLOW, "")).bounds(col1, top + 76, bw, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.btn.stay"),
            b -> sendCmd(C2SZainCommandPacket.Action.STAY, "")).bounds(col2, top + 76, bw, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.btn.explore"),
            b -> sendCmd(C2SZainCommandPacket.Action.EXPLORE, "")).bounds(col3, top + 76, bw, 20).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.btn.mine"),
            b -> sendCmd(C2SZainCommandPacket.Action.MINE, "ore")).bounds(col1, top + 100, bw, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.btn.farm"),
            b -> sendCmd(C2SZainCommandPacket.Action.FARM, "")).bounds(col2, top + 100, bw, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.btn.craft"),
            b -> sendCmd(C2SZainCommandPacket.Action.CRAFT, "torch")).bounds(col3, top + 100, bw, 20).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.btn.return"),
            b -> sendCmd(C2SZainCommandPacket.Action.RETURN, "")).bounds(col1, top + 124, bw, 20).build());

        addRenderableWidget(Button.builder(
            Component.translatable(ClientZainCache.autonomous ? "gui.zainai.btn.auto_on" : "gui.zainai.btn.auto_off"),
            b -> {
                sendCmd(C2SZainCommandPacket.Action.TOGGLE_AUTONOMOUS, "");
                ClientZainCache.autonomous = !ClientZainCache.autonomous;
                switchTab(Tab.ACTIONS);
            }).bounds(col2, top + 124, 182, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Tunnel Mine"),
            b -> sendCmd(C2SZainCommandPacket.Action.MINE, "tunnel")).bounds(col1, top + 148, bw, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Mine Iron"),
            b -> sendCmd(C2SZainCommandPacket.Action.MINE, "iron")).bounds(col2, top + 148, bw, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.btn.backpack"),
            b -> {
                sendCmd(C2SZainCommandPacket.Action.OPEN_BACKPACK, "");
                this.onClose();
            }).bounds(col3, top + 148, bw, 20).build());
    }

    private void buildBuildTab() {
        int col1 = left + 12;
        int hw = 134;
        int col2 = left + 154;

        addRenderableWidget(Button.builder(Component.literal("Saved Areas (B)"),
            b -> BuilderPresetsScreen.openIfAllowed()).bounds(col1, top + 52, hw, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Give Builder Wand"),
            b -> {
                if (this.minecraft != null && this.minecraft.player != null) {
                    this.minecraft.player.connection.sendCommand("zain wand");
                }
            }).bounds(col2, top + 52, hw, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Flatten"),
            b -> sendAreaCmd("flatten")).bounds(col1, top + 78, 66, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Fill"),
            b -> sendAreaCmd("fill with cobblestone")).bounds(col1 + 69, top + 78, 65, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Dig 3"),
            b -> sendAreaCmd("dig 3 blocks deep")).bounds(col2, top + 78, 66, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Hollow"),
            b -> sendAreaCmd("build hollow box")).bounds(col2 + 69, top + 78, 65, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Wall"),
            b -> sendAreaCmd("build wall")).bounds(col1, top + 100, 66, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Roof"),
            b -> sendAreaCmd("build roof")).bounds(col1 + 69, top + 100, 65, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Undo"),
            b -> ModNetwork.CHANNEL.sendToServer(new com.zainai.network.C2SAreaPresetActionPacket(
                com.zainai.network.C2SAreaPresetActionPacket.Action.UNDO_LAST, "", "")))
            .bounds(col2, top + 100, 66, 18).build());
        addRenderableWidget(Button.builder(Component.literal("Reset"),
            b -> sendAreaCmd("reset selection")).bounds(col2 + 69, top + 100, 65, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Confirm Area"),
            b -> ModNetwork.CHANNEL.sendToServer(new com.zainai.network.C2SAreaPresetActionPacket(
                com.zainai.network.C2SAreaPresetActionPacket.Action.TASK_CONFIRM, "", "")))
            .bounds(col1, top + PANEL_H - 28, 88, 20).build());
        addRenderableWidget(Button.builder(
            Component.literal("PAUSED".equals(ClientZainCache.areaTaskStatus) ? "Resume" : "Pause"),
            b -> ModNetwork.CHANNEL.sendToServer(new com.zainai.network.C2SAreaPresetActionPacket(
                "PAUSED".equals(ClientZainCache.areaTaskStatus)
                    ? com.zainai.network.C2SAreaPresetActionPacket.Action.TASK_RESUME
                    : com.zainai.network.C2SAreaPresetActionPacket.Action.TASK_PAUSE, "", "")))
            .bounds(left + 106, top + PANEL_H - 28, 88, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Stop Task"),
            b -> ModNetwork.CHANNEL.sendToServer(new com.zainai.network.C2SAreaPresetActionPacket(
                com.zainai.network.C2SAreaPresetActionPacket.Action.TASK_STOP, "", "")))
            .bounds(left + 200, top + PANEL_H - 28, 88, 20).build());
    }

    private void sendAreaCmd(String cmd) {
        ModNetwork.CHANNEL.sendToServer(new com.zainai.network.C2SAreaPresetActionPacket(
            com.zainai.network.C2SAreaPresetActionPacket.Action.RUN_CHAT_COMMAND, "", cmd));
    }

    private void buildMemoryTab() {
        addRenderableWidget(Button.builder(Component.literal("Refresh"),
            b -> ModNetwork.CHANNEL.sendToServer(new C2SRequestSyncPacket()))
            .bounds(left + PANEL_W - 76, top + PANEL_H - 26, 66, 18).build());
    }

    private void buildModesTab() {
        int col1 = left + 12;
        int col2 = left + 154;
        int hw = 134;

        addRenderableWidget(Button.builder(
            Component.literal("Independent: " + (ClientZainCache.independentMode ? "ON" : "OFF")),
            b -> {
                boolean next = !ClientZainCache.independentMode;
                ClientZainCache.independentMode = next;
                sendCmd(C2SZainCommandPacket.Action.SET_INDEPENDENT, next ? "on" : "off");
                switchTab(Tab.MODES);
            }).bounds(col1, top + 58, hw, 20).build());

        addRenderableWidget(Button.builder(
            Component.literal("Chat: " + formatChatLabel(ClientZainCache.chatVerbosity)),
            b -> {
                String next = cycleValue(ClientZainCache.chatVerbosity,
                    new String[] { "quiet", "balanced", "expressive", "minimal" });
                ClientZainCache.chatVerbosity = next;
                sendCmd(C2SZainCommandPacket.Action.SET_CHAT_VERBOSITY, next);
                switchTab(Tab.MODES);
            }).bounds(col2, top + 58, hw, 20).build());

        addRenderableWidget(Button.builder(
            Component.literal("Prog: " + formatProgLabel(ClientZainCache.progressionMode)),
            b -> {
                String next = cycleValue(ClientZainCache.progressionMode,
                    new String[] { "ask", "auto", "command", "overworld" });
                ClientZainCache.progressionMode = next;
                sendCmd(C2SZainCommandPacket.Action.SET_PROGRESSION_MODE, next);
                switchTab(Tab.MODES);
            }).bounds(col1, top + 82, hw, 20).build());

        addRenderableWidget(Button.builder(
            Component.literal("Gear: " + formatGearLabel(ClientZainCache.gearShareMode)),
            b -> {
                String next = cycleValue(ClientZainCache.gearShareMode,
                    new String[] { "upgrade_and_share", "ask_rare", "spare_player", "player_first" });
                ClientZainCache.gearShareMode = next;
                sendCmd(C2SZainCommandPacket.Action.SET_GEAR_MODE, next);
                switchTab(Tab.MODES);
            }).bounds(col2, top + 82, hw, 20).build());

        addRenderableWidget(Button.builder(
            Component.literal("Preset: " + formatPresetLabel(ClientZainCache.playstylePreset)),
            b -> {
                String next = cycleValue(ClientZainCache.playstylePreset,
                    new String[] { "balanced", "builder", "fighter" });
                ClientZainCache.playstylePreset = next;
                sendCmd(C2SZainCommandPacket.Action.SET_PRESET, next);
                switchTab(Tab.MODES);
            }).bounds(col1, top + 106, PANEL_W - 24, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Ore Y-Levels"),
            b -> sendCmd(C2SZainCommandPacket.Action.SHOW_ORE_GUIDE, ""))
            .bounds(col1, top + 132, hw, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Enchant / Repair"),
            b -> sendCmd(C2SZainCommandPacket.Action.ENCHANT_GEAR, ""))
            .bounds(col2, top + 132, hw, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Refresh Status"),
            b -> ModNetwork.CHANNEL.sendToServer(new C2SRequestSyncPacket()))
            .bounds(left + PANEL_W - 102, top + PANEL_H - 26, 92, 18).build());
    }

    private static String cycleValue(String current, String[] options) {
        for (int i = 0; i < options.length; i++) {
            if (options[i].equalsIgnoreCase(current)) {
                return options[(i + 1) % options.length];
            }
        }
        return options[0];
    }

    private static String formatChatLabel(String mode) {
        return switch (mode == null ? "balanced" : mode) {
            case "quiet" -> "Quiet";
            case "expressive" -> "Expressive";
            case "minimal" -> "Minimal";
            default -> "Balanced";
        };
    }

    private static String formatProgLabel(String mode) {
        return switch (mode == null ? "ask" : mode) {
            case "auto" -> "Auto";
            case "command" -> "Command";
            case "overworld" -> "Overworld";
            default -> "Ask";
        };
    }

    private static String formatGearLabel(String mode) {
        return switch (mode == null ? "upgrade_and_share" : mode) {
            case "ask_rare" -> "Ask Rare";
            case "spare_player" -> "Spare";
            case "player_first" -> "Player 1st";
            default -> "Up+Share";
        };
    }

    private static String formatPresetLabel(String mode) {
        return switch (mode == null ? "balanced" : mode) {
            case "builder" -> "Builder";
            case "fighter" -> "Fighter";
            default -> "Balanced";
        };
    }

    private void buildKeyTab() {
        apiKeyInput = new EditBox(this.font, left + 12, top + 72, PANEL_W - 24, 18, Component.literal("Gemini API Key"));
        apiKeyInput.setMaxLength(256);
        apiKeyInput.setHint(Component.literal("Paste your Gemini API key here..."));
        // Visually mask typed/pasted characters so the key is never exposed on screen
        apiKeyInput.setFormatter((text, offset) ->
            net.minecraft.util.FormattedCharSequence.forward("*".repeat(text.length()), net.minecraft.network.chat.Style.EMPTY));
        addRenderableWidget(apiKeyInput);

        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.btn.save_key"), b -> saveKeyFromInput())
            .bounds(left + 12, top + 94, 134, 18).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.btn.clear_key"), b -> {
            ClientZainCache.disconnectVoice();
            boolean deleted = com.zainai.ai.GeminiApiKeyProvider.clearLocalKey();
            keyFeedback = deleted ? "Local saved key removed." : "No local saved key found.";
            if (apiKeyInput != null) apiKeyInput.setValue("");
        }).bounds(left + 154, top + 94, 134, 18).build());

        addRenderableWidget(Button.builder(
            Component.literal("Lang: " + ClientZainCache.getLanguageLabel()),
            b -> {
                ClientZainCache.cycleLanguagePreference();
                switchTab(Tab.KEY);
            }).bounds(left + 12, top + 118, 134, 18).build());

        addRenderableWidget(Button.builder(
            Component.literal("Mic: " + ClientZainCache.getSelectedMicLabel()),
            b -> {
                ClientZainCache.cycleMicDevice();
                switchTab(Tab.KEY);
            }).bounds(left + 154, top + 118, 134, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Vol -"), b -> {
            ClientZainCache.adjustVolume(-10);
            switchTab(Tab.KEY);
        }).bounds(left + 12, top + 140, 44, 18).build());

        addRenderableWidget(Button.builder(Component.literal("Vol +"), b -> {
            ClientZainCache.adjustVolume(10);
            switchTab(Tab.KEY);
        }).bounds(left + 106, top + 140, 44, 18).build());

        addRenderableWidget(Button.builder(
            Component.literal("Voice: " + ClientZainCache.getVoicePresetLabel()),
            b -> {
                ClientZainCache.cycleVoicePreset();
                switchTab(Tab.KEY);
            }).bounds(left + 154, top + 140, 134, 18).build());

        addRenderableWidget(Button.builder(
            Component.literal(ClientZainCache.isPushToTalkMode() ? "Mic Mode: Hold V (PTT)" : "Mic Mode: Toggle V"),
            b -> {
                ClientZainCache.togglePushToTalkMode();
                switchTab(Tab.KEY);
            }).bounds(left + 12, top + 162, 138, 18).build());

        boolean moodFx = true;
        try {
            moodFx = com.zainai.config.ZainConfig.CLIENT.showMoodParticles.get();
        } catch (IllegalStateException ignored) {}
        final boolean currentMoodFx = moodFx;
        addRenderableWidget(Button.builder(
            Component.literal("Mood FX: " + (currentMoodFx ? "ON" : "OFF")),
            b -> {
                try {
                    com.zainai.config.ZainConfig.CLIENT.showMoodParticles.set(!currentMoodFx);
                    com.zainai.config.ZainConfig.CLIENT.showMoodParticles.save();
                } catch (IllegalStateException ignored) {}
                keyFeedback = "Mood particles " + (!currentMoodFx ? "enabled." : "disabled.");
                switchTab(Tab.KEY);
            }).bounds(left + 154, top + 162, 134, 18).build());

        addRenderableWidget(Button.builder(
            Component.translatable("gui.zainai.btn.pick_skin"),
            b -> ZainCustomSkinManager.pickSkinWithDialog(msg -> keyFeedback = msg))
            .bounds(left + 12, top + 184, 134, 16).build());

        addRenderableWidget(Button.builder(
            Component.translatable("gui.zainai.btn.reset_skin"),
            b -> ZainCustomSkinManager.resetToDefault(msg -> keyFeedback = msg))
            .bounds(left + 154, top + 184, 134, 16).build());
    }

    private void saveKeyFromInput() {
        if (apiKeyInput == null) return;
        String entered = apiKeyInput.getValue().trim();
        if (entered.isEmpty()) {
            keyFeedback = "Please paste a valid Gemini API key first.";
            return;
        }
        boolean ok = com.zainai.ai.GeminiApiKeyProvider.saveLocalKey(entered);
        apiKeyInput.setValue("");
        keyFeedback = ok
            ? "Saved locally to config/zainai-secrets.properties!"
            : "Could not save key file. Check folder permissions.";
    }

    private void openFilePicker(boolean multiple) {
        String typed = buildPromptInput != null ? buildPromptInput.getValue().trim() : "";
        if (!typed.isEmpty() && (typed.contains("/") || typed.contains("\\"))) {
            java.nio.file.Path candidate = java.nio.file.Path.of(typed.replace("\"", ""));
            if (java.nio.file.Files.isDirectory(candidate)) {
                try (java.util.stream.Stream<java.nio.file.Path> stream = java.nio.file.Files.list(candidate)) {
                    List<java.nio.file.Path> imgs = stream
                        .filter(p -> {
                            String n = p.getFileName().toString().toLowerCase();
                            return n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".webp")
                                || n.endsWith(".gif") || n.endsWith(".bmp") || n.endsWith(".tif") || n.endsWith(".tiff");
                        })
                        .sorted()
                        .limit(8)
                        .toList();
                    if (!imgs.isEmpty()) {
                        ClientZainCache.selectedMediaFiles.clear();
                        ClientZainCache.selectedMediaFiles.addAll(imgs);
                        ClientZainCache.analyzeStatus = "Loaded " + imgs.size() + " image(s) from folder.";
                        return;
                    }
                } catch (Exception ignored) {}
            } else if (java.nio.file.Files.isRegularFile(candidate)) {
                ClientZainCache.selectedMediaFiles.clear();
                ClientZainCache.selectedMediaFiles.add(candidate);
                ClientZainCache.analyzeStatus = "Loaded " + candidate.getFileName() + ". Click Analyze Plan.";
                return;
            }
        }

        // Run native OS file dialog off the render thread using LWJGL TinyFileDialogs
        // (bundled with Minecraft 1.20.1 — works reliably even when AWT is headless/fullscreen!).
        new Thread(() -> {
            try {
                try (org.lwjgl.system.MemoryStack stack = org.lwjgl.system.MemoryStack.stackPush()) {
                    org.lwjgl.PointerBuffer filters = stack.mallocPointer(13);
                    filters.put(stack.UTF8("*.png"));
                    filters.put(stack.UTF8("*.jpg"));
                    filters.put(stack.UTF8("*.jpeg"));
                    filters.put(stack.UTF8("*.webp"));
                    filters.put(stack.UTF8("*.gif"));
                    filters.put(stack.UTF8("*.bmp"));
                    filters.put(stack.UTF8("*.tif"));
                    filters.put(stack.UTF8("*.tiff"));
                    filters.put(stack.UTF8("*.mp4"));
                    filters.put(stack.UTF8("*.mov"));
                    filters.put(stack.UTF8("*.mkv"));
                    filters.put(stack.UTF8("*.webm"));
                    filters.put(stack.UTF8("*.avi"));
                    filters.flip();

                    String title = multiple
                        ? "Select Image Frames or Video Files"
                        : "Select Image or Video from Your PC";
                    String picked = org.lwjgl.util.tinyfd.TinyFileDialogs.tinyfd_openFileDialog(
                        title,
                        System.getProperty("user.home") + File.separator,
                        filters,
                        "Images & Videos (PNG, JPG, WEBP, GIF, BMP, TIFF, MP4, MOV, MKV, WEBM, AVI)",
                        multiple
                    );
                    if (picked != null && !picked.isBlank()) {
                        List<Path> validPaths = new java.util.ArrayList<>();
                        String[] parts = multiple ? picked.split("\\|") : new String[] { picked };
                        for (String pStr : parts) {
                            Path p = Path.of(pStr.trim());
                            if (java.nio.file.Files.isRegularFile(p)) {
                                validPaths.add(p);
                            }
                        }
                        if (!validPaths.isEmpty()) {
                            net.minecraft.client.Minecraft.getInstance().execute(() -> {
                                ClientZainCache.selectedMediaFiles.clear();
                                ClientZainCache.selectedMediaFiles.addAll(validPaths);
                                String firstName = validPaths.get(0).getFileName().toString();
                                ClientZainCache.analyzeStatus = validPaths.size() == 1
                                    ? "Loaded " + firstName + ". Click Analyze Plan."
                                    : "Loaded " + validPaths.size() + " files. Click Analyze Plan.";
                            });
                            return;
                        }
                    }
                    net.minecraft.client.Minecraft.getInstance().execute(() ->
                        ClientZainCache.analyzeStatus = "Selection cancelled.");
                    return;
                }
            } catch (Throwable ignored) {
                // Fallback to Swing JFileChooser on systems without native tinyfd support
            }

            SwingUtilities.invokeLater(() -> {
                try {
                    JFileChooser chooser = new JFileChooser();
                    chooser.setMultiSelectionEnabled(multiple);
                    chooser.setDialogTitle(multiple ? "Select Video Frames or MP4" : "Select Reference Image or Video");
                    chooser.setFileFilter(new FileNameExtensionFilter(
                        "Images & Videos (PNG, JPG, WEBP, GIF, BMP, TIFF, MP4, MOV, MKV, WEBM, AVI)",
                        "png", "jpg", "jpeg", "webp", "gif", "bmp", "tif", "tiff", "mp4", "mov", "mkv", "webm", "avi"
                    ));
                    int res = chooser.showOpenDialog(null);
                    if (res == JFileChooser.APPROVE_OPTION) {
                        List<Path> pickedFiles = new java.util.ArrayList<>();
                        if (multiple) {
                            for (File f : chooser.getSelectedFiles()) {
                                pickedFiles.add(f.toPath());
                            }
                        } else if (chooser.getSelectedFile() != null) {
                            pickedFiles.add(chooser.getSelectedFile().toPath());
                        }
                        net.minecraft.client.Minecraft.getInstance().execute(() -> {
                            ClientZainCache.selectedMediaFiles.clear();
                            ClientZainCache.selectedMediaFiles.addAll(pickedFiles);
                            ClientZainCache.analyzeStatus = "Loaded " + pickedFiles.size() + " file(s). Click Analyze Plan.";
                        });
                    }
                } catch (Throwable e) {
                    net.minecraft.client.Minecraft.getInstance().execute(() ->
                        ClientZainCache.analyzeStatus = "Paste full file path above, then click Pick Image.");
                }
            });
        }, "ZainAI-FilePicker").start();
    }

    private void sendCmd(C2SZainCommandPacket.Action action, String param) {
        ModNetwork.CHANNEL.sendToServer(new C2SZainCommandPacket(action, param));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);

        // Panel background & crisp border
        g.fill(left, top, left + PANEL_W, top + PANEL_H, 0xEE111827);
        g.renderOutline(left, top, PANEL_W, PANEL_H, 0xFF334155);
        g.fill(left, top, left + PANEL_W, top + 20, 0xFF1E293B);

        // Title, official logo icon & live API status badge
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        g.blit(LOGO_TEX, left + 6, top + 2, 0.0f, 0.0f, 16, 16, 16, 16);
        g.drawString(this.font, Component.translatable("gui.zainai.title"), left + 25, top + 6, 0xFFE2E8F0, false);
        GeminiConnectionStatus st = ClientZainCache.getConnectionStatus();
        int statusColor = switch (st) {
            case LIVE_VOICE_ACTIVE -> 0xFF34D399;
            case TEXT_READY -> 0xFF60A5FA;
            case CONNECTING -> 0xFFFBBF24;
            case NO_API_KEY -> 0xFFF59E0B;
            default -> 0xFFF87171;
        };
        Component stLabel = Component.translatable(st.getTranslationKey());
        g.drawString(this.font, stLabel, left + PANEL_W - this.font.width(stLabel) - 10, top + 6, statusColor, false);

        switch (activeTab) {
            case TALK -> renderTalkContent(g);
            case ACTIONS -> renderActionsContent(g);
            case BUILD -> renderBuildContent(g);
            case MEMORY -> renderMemoryContent(g);
            case MODES -> renderModesContent(g);
            case HUB -> renderHubContent(g);
            case KEY -> renderKeyContent(g);
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    private void renderHubContent(GuiGraphics g) {
        g.fill(left + 10, top + 46, left + PANEL_W - 10, top + 93, 0xAA0B1120);
        String line1 = String.format("HP %.0f/%.0f | Food %d | Bond %d | %s",
            ClientZainCache.health, ClientZainCache.maxHealth,
            ClientZainCache.foodLevel, ClientZainCache.friendship,
            ClientZainCache.state.getLabel());
        g.drawString(this.font, line1, left + 15, top + 51, 0xFF6EE7B7, false);

        String loc = ClientZainCache.hasZainLocation
            ? String.format("Pos: %d, %d, %d (%s)",
                Math.round(ClientZainCache.zainX),
                Math.round(ClientZainCache.zainY),
                Math.round(ClientZainCache.zainZ),
                shortDim(ClientZainCache.zainDimension))
            : "Pos: waiting for sync";
        g.drawString(this.font, loc, left + 15, top + 62, 0xFF93C5FD, false);

        String task = "Task: " + (ClientZainCache.currentTask == null ? "idle" : ClientZainCache.currentTask);
        if (task.length() > 44) task = task.substring(0, 41) + "...";
        g.drawString(this.font, task, left + 15, top + 73, 0xFFE2E8F0, false);

        String flags = "Auto:" + (ClientZainCache.autonomous ? "ON" : "OFF")
            + " Ind:" + (ClientZainCache.independentMode ? "ON" : "OFF")
            + " Areas:" + ClientZainCache.savedAreaPresets.size()
            + " Q:" + ClientZainCache.areaQueueCount;
        g.drawString(this.font, flags, left + 15, top + 83, 0xFFFDE68A, false);

        g.drawString(this.font, "Live reports run in chat.",
            left + 12, top + 206, 0xFF94A3B8, false);
        String credit = "by TracerGaming";
        g.drawString(this.font, credit,
            left + PANEL_W - this.font.width(credit) - 12, top + 206, 0xFF64748B, false);
    }

    private static String shortDim(String dimId) {
        if (dimId == null || dimId.isBlank()) return "overworld";
        int idx = dimId.indexOf(':');
        return idx >= 0 ? dimId.substring(idx + 1) : dimId;
    }

    private void renderTalkContent(GuiGraphics g) {
        g.drawString(this.font,
            "Mood: " + ClientZainCache.mood.getLabel() + "  |  Mode: " + ClientZainCache.state.getLabel(),
            left + 12, top + 45, 0xFF93C5FD, false);
        g.fill(left + 10, top + 56, left + PANEL_W - 10, top + PANEL_H - 64, 0xAA0B1120);

        List<ClientZainCache.ChatLine> log = ClientZainCache.getChatSnapshot();
        List<net.minecraft.util.FormattedCharSequence> wrapped = new java.util.ArrayList<>();
        List<Integer> colors = new java.util.ArrayList<>();
        int maxTextWidth = PANEL_W - 32;
        for (ClientZainCache.ChatLine line : log) {
            int color = "Zain".equals(line.speaker()) ? 0xFF6EE7B7 : 0xFFE2E8F0;
            Component comp = Component.literal(line.speaker() + ": " + line.text());
            for (net.minecraft.util.FormattedCharSequence seq : this.font.split(comp, maxTextWidth)) {
                wrapped.add(seq);
                colors.add(color);
            }
        }

        int visibleLines = 9;
        int maxScroll = Math.max(0, wrapped.size() - visibleLines);
        chatScrollOffset = Math.max(0, Math.min(chatScrollOffset, maxScroll));
        int start = Math.max(0, wrapped.size() - visibleLines - chatScrollOffset);
        int end = Math.min(wrapped.size(), start + visibleLines);

        int y = top + 60;
        for (int i = start; i < end; i++) {
            g.drawString(this.font, wrapped.get(i), left + 15, y, colors.get(i), false);
            y += 10;
        }
        if (wrapped.isEmpty()) {
            g.drawString(this.font, "Roman Urdu/English me bolo ya Start Mic dabao!", left + 15, y, 0xFF94A3B8, false);
        }

        // Live microphone input level meter
        int level = ClientZainCache.getLiveClient().getCapture().getLevelPercent();
        int barW = PANEL_W - 20;
        g.fill(left + 10, top + PANEL_H - 60, left + 10 + barW, top + PANEL_H - 56, 0xFF1F2937);
        int filled = (barW * level) / 100;
        g.fill(left + 10, top + PANEL_H - 60, left + 10 + filled, top + PANEL_H - 56, 0xFF34D399);
    }

    private void renderActionsContent(GuiGraphics g) {
        String info = String.format("Mode: %s  |  Mood: %s",
            ClientZainCache.state.getLabel(), ClientZainCache.mood.getLabel());
        g.drawString(this.font, info, left + 12, top + 50, 0xFF93C5FD, false);
        String vitals = String.format("HP: %.1f/%.1f  |  Food: %d/20",
            ClientZainCache.health, ClientZainCache.maxHealth, ClientZainCache.foodLevel);
        g.drawString(this.font, vitals, left + 12, top + 62, 0xFFE2E8F0, false);

        g.drawString(this.font, "Task: " + ClientZainCache.currentTask, left + 12, top + 178, 0xFFCBD5E1, false);
        String inv = "Pack: " + ClientZainCache.inventorySummary;
        if (inv.length() > 46) inv = inv.substring(0, 43) + "...";
        g.drawString(this.font, inv, left + 12, top + 191, 0xFF94A3B8, false);
    }

    private void renderBuildContent(GuiGraphics g) {
        int y = top + 126;
        g.drawString(this.font, "Builder Wand & Saved Areas", left + 12, y, 0xFF93C5FD, false);
        y += 12;
        if (ClientZainCache.hasAreaPos1 && ClientZainCache.hasAreaPos2) {
            var p1 = ClientZainCache.areaPos1;
            var p2 = ClientZainCache.areaPos2;
            int w = Math.abs(p1.getX() - p2.getX()) + 1;
            int h = Math.abs(p1.getY() - p2.getY()) + 1;
            int l = Math.abs(p1.getZ() - p2.getZ()) + 1;
            String sel = String.format("Sel: %dx%dx%d (%d blocks)", w, h, l, (long) w * h * l);
            g.drawString(this.font, sel, left + 12, y, 0xFF6EE7B7, false);
        } else if (ClientZainCache.hasAreaPos1 || ClientZainCache.hasAreaPos2) {
            g.drawString(this.font, "Select the other corner with Wand.", left + 12, y, 0xFFFDE68A, false);
        } else {
            g.drawString(this.font, "Left=Pos1 | Right=Pos2 | Shift+R=Reset", left + 12, y, 0xFF94A3B8, false);
        }
        y += 12;
        String presetLine = "Saved: " + ClientZainCache.savedAreaPresets.size()
            + " | Queue: " + ClientZainCache.areaQueueCount
            + " | Undo: " + ClientZainCache.areaUndoCount;
        g.drawString(this.font, presetLine, left + 12, y, 0xFFCBD5E1, false);
        y += 12;
        if (ClientZainCache.hasAreaTask) {
            String t = ClientZainCache.areaTaskName + " [" + ClientZainCache.areaTaskStatus + "] "
                + ClientZainCache.areaDoneOps + "/" + ClientZainCache.areaTotalOps;
            if (t.length() > 46) t = t.substring(0, 43) + "...";
            g.drawString(this.font, t, left + 12, y, 0xFF38BDF8, false);
        } else {
            g.drawString(this.font, "Chat: flatten, fill, dig, wall, hollow, roof", left + 12, y, 0xFF64748B, false);
        }
    }

    private void renderMemoryContent(GuiGraphics g) {
        String tier = ZainPersonality.getFriendshipTier(ClientZainCache.friendship);
        g.drawString(this.font,
            "Friendship: " + ClientZainCache.friendship + "/1000 (" + tier + ")",
            left + 12, top + 48, 0xFFFCD34D, false);

        SkillType[] allSkills = SkillType.values();
        int colW = 140;
        int startY = top + 62;
        for (int i = 0; i < allSkills.length; i++) {
            SkillType st = allSkills[i];
            int col = i / 5;
            int row = i % 5;
            int sx = left + 12 + col * colW;
            int sy = startY + row * 12;
            int lvl = ClientZainCache.skills.getLevel(st);
            int cur = ClientZainCache.skills.getXpIntoCurrentLevel(st);
            int req = Math.max(1, ClientZainCache.skills.getXpRequiredForNext(st));
            g.drawString(this.font,
                Component.translatable(st.getTranslationKey()).getString() + " " + lvl,
                sx, sy, 0xFFE2E8F0, false);
            int bx = sx + 66;
            int bw = 64;
            g.fill(bx, sy + 1, bx + bw, sy + 7, 0xFF1E293B);
            g.fill(bx, sy + 1, bx + (bw * cur) / req, sy + 7, 0xFF34D399);
        }
        int y = startY + 5 * 12 + 4;
        if (!ClientZainCache.landmarks.isEmpty()) {
            String lm = "Landmark: " + ClientZainCache.landmarks.get(ClientZainCache.landmarks.size() - 1);
            if (lm.length() > 46) lm = lm.substring(0, 43) + "...";
            g.drawString(this.font, lm, left + 12, y, 0xFF60A5FA, false);
            y += 10;
        }
        if (!ClientZainCache.personalGoals.isEmpty()) {
            String goal = "Goal: " + ClientZainCache.personalGoals.get(ClientZainCache.personalGoals.size() - 1);
            if (goal.length() > 46) goal = goal.substring(0, 43) + "...";
            g.drawString(this.font, goal, left + 12, y, 0xFFFDE68A, false);
            y += 10;
        }
        g.drawString(this.font, "Recent Memories:", left + 12, y, 0xFF93C5FD, false);
        y += 10;
        List<MemoryEntry> mems = ClientZainCache.recentMemories;
        int start = Math.max(0, mems.size() - 3);
        for (int i = start; i < mems.size(); i++) {
            String txt = "- " + mems.get(i).getText();
            if (txt.length() > 46) txt = txt.substring(0, 43) + "...";
            g.drawString(this.font, txt, left + 12, y, 0xFFCBD5E1, false);
            y += 10;
        }
    }

    private void renderModesContent(GuiGraphics g) {
        g.drawString(this.font, "Companion Modes & Automation", left + 12, top + 46, 0xFF93C5FD, false);

        g.fill(left + 10, top + 158, left + PANEL_W - 10, top + 194, 0xAA0B1120);
        g.drawString(this.font, "Workstation Timers:", left + 15, top + 162, 0xFFFCD34D, false);
        String timers = (ClientZainCache.activeJobsSummary == null || ClientZainCache.activeJobsSummary.isBlank())
            ? "none active"
            : ClientZainCache.activeJobsSummary;
        if (timers.length() > 44) timers = timers.substring(0, 41) + "...";
        g.drawString(this.font, timers, left + 15, top + 174, 0xFF6EE7B7, false);

        String summary = String.format("Ind:%s | Chat:%s | Prog:%s",
            ClientZainCache.independentMode ? "ON" : "OFF",
            formatChatLabel(ClientZainCache.chatVerbosity),
            formatProgLabel(ClientZainCache.progressionMode));
        g.drawString(this.font, summary, left + 12, top + 201, 0xFF94A3B8, false);
    }

    private void renderKeyContent(GuiGraphics g) {
        g.drawString(this.font, "API Key & Voice Settings", left + 12, top + 46, 0xFFE2E8F0, false);
        g.drawString(this.font, "Source: " + com.zainai.ai.GeminiApiKeyProvider.getKeySourceLabel(),
            left + 12, top + 58, 0xFF93C5FD, false);
        String volLabel = ClientZainCache.getVolumePercent() + "%";
        int vw = this.font.width(volLabel);
        g.drawString(this.font, volLabel, left + 81 - (vw / 2), top + 145, 0xFFE2E8F0, false);
        if (!keyFeedback.isEmpty()) {
            String fb = keyFeedback.length() > 46 ? keyFeedback.substring(0, 43) + "..." : keyFeedback;
            g.drawString(this.font, fb, left + 12, top + 206, 0xFF6EE7B7, false);
        } else {
            g.drawString(this.font,
                "Skin: " + ZainCustomSkinManager.getCurrentSkinLabel() + " | Echo Guard: ON",
                left + 12, top + 206, 0xFF94A3B8, false);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (activeTab == Tab.TALK) {
            chatScrollOffset = Math.max(0, chatScrollOffset + (delta > 0 ? 1 : -1));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER || keyCode == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER) {
            if (activeTab == Tab.TALK && chatInput != null && chatInput.isFocused()) {
                String text = chatInput.getValue().trim();
                if (!text.isEmpty()) {
                    ClientZainCache.sendPlayerChat(text);
                    chatInput.setValue("");
                }
                return true;
            }
            if (activeTab == Tab.BUILD && buildPromptInput != null && buildPromptInput.isFocused()) {
                triggerBuildAnalyze();
                return true;
            }
            if (activeTab == Tab.KEY && apiKeyInput != null && apiKeyInput.isFocused()) {
                saveKeyFromInput();
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void triggerBuildAnalyze() {
        String val = buildPromptInput != null ? buildPromptInput.getValue().trim() : "";
        if (com.zainai.building.VideoTutorialFetcher.isHttpUrl(val)) {
            ClientZainCache.analyzeVideoTutorialUrlAsync(val, "");
        } else {
            ClientZainCache.analyzeSelectedMediaAsync(val);
        }
    }

    @Override
    public void onFilesDrop(List<Path> paths) {
        if (paths == null || paths.isEmpty()) return;
        List<Path> accepted = paths.stream()
            .filter(p -> {
                if (!java.nio.file.Files.isRegularFile(p)) return false;
                String n = p.getFileName().toString().toLowerCase();
                return n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".webp")
                    || n.endsWith(".gif") || n.endsWith(".bmp") || n.endsWith(".tif") || n.endsWith(".tiff")
                    || n.endsWith(".mp4") || n.endsWith(".mov") || n.endsWith(".mkv")
                    || n.endsWith(".webm") || n.endsWith(".avi");
            })
            .limit(8)
            .toList();
        if (!accepted.isEmpty()) {
            ClientZainCache.selectedMediaFiles.clear();
            ClientZainCache.selectedMediaFiles.addAll(accepted);
            ClientZainCache.analyzeStatus = accepted.size() == 1
                ? "Dropped " + accepted.get(0).getFileName() + ". Click Analyze Plan."
                : "Dropped " + accepted.size() + " files. Click Analyze Plan.";
            if (this.activeTab != Tab.BUILD) {
                switchTab(Tab.BUILD);
            }
        } else {
            ClientZainCache.analyzeStatus = "Unsupported file. Use PNG/JPG/WEBP/GIF/BMP/TIFF/MP4/MOV/MKV/WEBM.";
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false; // Keep world & real-time voice flowing while menu is open
    }
}
