package com.zainai.client;

import com.zainai.ai.GeminiApiKeyProvider;
import com.zainai.ai.GeminiConnectionStatus;
import com.zainai.data.SkillSet;
import com.zainai.network.C2SDashboardActionPacket;
import com.zainai.network.C2SRequestDashboardPacket;
import com.zainai.network.ModNetwork;
import com.zainai.network.S2CDashboardDataPacket;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * In-game Minecraft pixel/block-style ZAIN AI CONTROL CENTRE with exactly 9 categories:
 *   1. OVERVIEW   2. TASKS       3. BUILDS
 *   4. INVENTORY  5. WORLD       6. AI ACTIVITY
 *   7. AI COMMANDS 8. CHAT & VOICE 9. HISTORY
 *
 * Refreshes every 1 second (20 ticks) from server-authoritative S2CDashboardDataPacket snapshots.
 * All players may view; only the owner/operator may execute control actions (enforced server-side).
 */
public class ZainDashboardScreen extends Screen {
    public enum Category {
        OVERVIEW("Overview"),
        TASKS("Tasks"),
        BUILDS("Builds"),
        INVENTORY("Inventory"),
        WORLD("World"),
        AI_ACTIVITY("AI Activity"),
        AI_COMMANDS("AI Commands"),
        CHAT_VOICE("Chat & Voice"),
        HISTORY("History");

        public final String label;
        Category(String label) { this.label = label; }
    }

    private static final ResourceLocation LOGO_TEX = new ResourceLocation("zainai", "textures/gui/zain_logo.png");
    private static final String[] SUPPORTED_EXAMPLES = {
        "follow me", "organize my storage", "find my iron", "build a wooden house",
        "create a storage room", "build an animal barn", "prepare materials",
        "check building progress", "find nearby villagers", "best emerald trade",
        "find a librarian", "trade for food", "explore", "stop"
    };

    // Minecraft-inspired dark obsidian/slate block palette
    private static final int COL_OUTER_BG = 0xEE0F131A;
    private static final int COL_BORDER_HI = 0xFF4B5563;
    private static final int COL_BORDER_LO = 0xFF1F2937;
    private static final int COL_HEADER = 0xFF1E2430;
    private static final int COL_SIDEBAR = 0xFF141923;
    private static final int COL_CARD = 0xDD1A202C;
    private static final int COL_CARD_ALT = 0xCC121721;
    private static final int COL_ACCENT = 0xFF34D399;
    private static final int COL_GOLD = 0xFFFBBF24;
    private static final int COL_BLUE = 0xFF60A5FA;
    private static final int COL_RED = 0xFFF87171;
    private static final int COL_TEXT = 0xFFE5E7EB;
    private static final int COL_MUTED = 0xFF9CA3AF;

    private final Screen parentScreen;
    private Category activeCategory = Category.OVERVIEW;
    private int panelW;
    private int panelH;
    private int left;
    private int top;
    private int sidebarW = 92;
    private int contentX;
    private int contentY;
    private int contentW;
    private int contentH;

    private int refreshTicks = 0;
    private int scrollOffset = 0;
    private String taskFilter = "ALL";

    private EditBox commandInput;
    private EditBox chatInput;
    private EditBox waypointInput;
    private Button taskPauseBtn;
    private Button taskResumeBtn;
    private Button taskCancelBtn;
    private Button buildApproveBtn;
    private Button buildPrepBtn;
    private Button buildCancelBtn;
    private Button cmdSendBtn;
    private Button worldAddBtn;
    private Button worldGoBtn;
    private Button worldDelBtn;
    private int selectedWorldIdx = -1;
    private int worldListY = 0;
    private int worldListH = 0;
    private int worldRowH = 14;
    private ItemStack hoveredStack = ItemStack.EMPTY;
    private Component hoveredCustomTip = null;
    private final List<Button> cmdQuickBtns = new ArrayList<>();
    private boolean showDebugOverlay = false;
    private Button debugToggleBtn;
    private boolean overviewSkillsMode = false;
    private Button overviewSkillsBtn;

    public ZainDashboardScreen(Screen parentScreen) {
        super(Component.literal("Zain AI Control Centre"));
        this.parentScreen = parentScreen;
    }

    @Override
    protected void init() {
        super.init();
        this.panelW = Math.min(430, Math.max(320, this.width - 16));
        this.panelH = Math.min(254, Math.max(200, this.height - 16));
        this.left = (this.width - this.panelW) / 2;
        this.top = (this.height - this.panelH) / 2;
        this.sidebarW = this.panelW < 360 ? 78 : 92;
        this.contentX = this.left + this.sidebarW + 6;
        this.contentY = this.top + 26;
        this.contentW = this.panelW - this.sidebarW - 12;
        this.contentH = this.panelH - 32;

        requestRefresh();
        rebuildWidgets();
    }

    private void requestRefresh() {
        if (this.minecraft != null && this.minecraft.getConnection() != null) {
            ModNetwork.CHANNEL.sendToServer(new C2SRequestDashboardPacket());
        }
    }

    private void switchCategory(Category next) {
        this.activeCategory = next;
        this.scrollOffset = 0;
        this.selectedWorldIdx = -1;
        rebuildWidgets();
    }

    private boolean canControl() {
        S2CDashboardDataPacket snap = ClientDashboardCache.snapshot;
        return snap != null && snap.canControl;
    }

    @Override
    protected void rebuildWidgets() {
        this.clearWidgets();
        // Header: Debug toggle, Refresh & Back
        debugToggleBtn = Button.builder(Component.literal(showDebugOverlay ? "DBG*" : "DBG"),
            b -> toggleDebugOverlay()).bounds(left + panelW - 128, top + 3, 28, 16).build();
        addRenderableWidget(debugToggleBtn);
        addRenderableWidget(Button.builder(Component.literal("Refresh"),
            b -> requestRefresh()).bounds(left + panelW - 96, top + 3, 48, 16).build());
        addRenderableWidget(Button.builder(Component.literal("Back"),
            b -> {
                if (this.minecraft != null) {
                    this.minecraft.setScreen(parentScreen != null ? parentScreen : new ZainScreen());
                }
            }).bounds(left + panelW - 44, top + 3, 38, 16).build());

        // Left pixel sidebar: EXACTLY the 9 categories
        Category[] cats = Category.values();
        int btnH = Math.max(17, Math.min(20, (panelH - 34) / cats.length - 2));
        int sy = top + 26;
        for (Category c : cats) {
            String title = (c == activeCategory ? "> " : "") + c.label;
            Button btn = Button.builder(Component.literal(title), b -> switchCategory(c))
                .bounds(left + 4, sy, sidebarW - 6, btnH).build();
            if (c == activeCategory) {
                btn.active = false;
            }
            addRenderableWidget(btn);
            sy += btnH + 2;
        }

        switch (activeCategory) {
            case OVERVIEW -> buildOverviewWidgets();
            case TASKS -> buildTasksWidgets();
            case BUILDS -> buildBuildsWidgets();
            case WORLD -> buildWorldWidgets();
            case AI_COMMANDS -> buildCommandsWidgets();
            case CHAT_VOICE -> buildChatVoiceWidgets();
            default -> {}
        }
    }

    private void buildOverviewWidgets() {
        overviewSkillsBtn = Button.builder(
            Component.literal(overviewSkillsMode ? "Status" : "Skills"),
            b -> {
                overviewSkillsMode = !overviewSkillsMode;
                if (overviewSkillsBtn != null) {
                    overviewSkillsBtn.setMessage(Component.literal(overviewSkillsMode ? "Status" : "Skills"));
                }
            }).bounds(contentX + contentW - 56, contentY - 2, 56, 13).build();
        addRenderableWidget(overviewSkillsBtn);
    }

    private void buildWorldWidgets() {
        boolean ctrl = canControl();
        int topBarY = contentY + 13;
        waypointInput = new EditBox(this.font, contentX, topBarY, contentW - 60, 16, Component.literal("Waypoint"));
        waypointInput.setMaxLength(36);
        waypointInput.setHint(Component.literal(ctrl ? "Waypoint name at my pos..." : "Owner only (read-only view)"));
        waypointInput.setEditable(ctrl);
        addRenderableWidget(waypointInput);

        worldAddBtn = Button.builder(Component.literal("Add Here"), b -> submitWaypoint())
            .bounds(contentX + contentW - 56, topBarY, 56, 16).build();
        worldAddBtn.active = ctrl;
        addRenderableWidget(worldAddBtn);

        int by = contentY + contentH - 20;
        int bw = (contentW - 6) / 2;
        worldGoBtn = Button.builder(Component.literal("Go Here"), b -> sendGoToSelected())
            .bounds(contentX, by, bw, 17).build();
        worldDelBtn = Button.builder(Component.literal("Delete"), b -> sendDeleteSelected())
            .bounds(contentX + bw + 6, by, bw, 17).build();
        addRenderableWidget(worldGoBtn);
        addRenderableWidget(worldDelBtn);
        syncDynamicButtonStates();
    }

    private void submitWaypoint() {
        if (!canControl() || waypointInput == null) return;
        String name = waypointInput.getValue().trim();
        if (name.isEmpty()) return;
        ModNetwork.CHANNEL.sendToServer(new C2SDashboardActionPacket(C2SDashboardActionPacket.Action.ADD_WAYPOINT, name));
        waypointInput.setValue("");
    }

    private void sendGoToSelected() {
        if (!canControl()) return;
        S2CDashboardDataPacket snap = ClientDashboardCache.snapshot;
        if (snap == null || selectedWorldIdx < 0 || selectedWorldIdx >= snap.worldRows.size()) return;
        S2CDashboardDataPacket.WorldRow wr = snap.worldRows.get(selectedWorldIdx);
        if (!wr.hasPos()) return;
        String payload = wr.x() + "," + wr.y() + "," + wr.z() + "|" + wr.dimension() + "|" + wr.name();
        ModNetwork.CHANNEL.sendToServer(new C2SDashboardActionPacket(C2SDashboardActionPacket.Action.GO_TO_LOCATION, payload));
    }

    private void sendDeleteSelected() {
        if (!canControl()) return;
        S2CDashboardDataPacket snap = ClientDashboardCache.snapshot;
        if (snap == null || selectedWorldIdx < 0 || selectedWorldIdx >= snap.worldRows.size()) return;
        S2CDashboardDataPacket.WorldRow wr = snap.worldRows.get(selectedWorldIdx);
        if (!wr.removable()) return;
        ModNetwork.CHANNEL.sendToServer(new C2SDashboardActionPacket(C2SDashboardActionPacket.Action.DELETE_WAYPOINT, wr.name()));
        selectedWorldIdx = -1;
    }

    private void buildTasksWidgets() {
        int fy = contentY + 14;
        String[] filters = { "ALL", "ACTIVE", "PENDING", "BLOCKED", "COMPLETED", "FAILED" };
        int fw = Math.max(36, (contentW - 10) / filters.length - 2);
        int fx = contentX;
        for (String f : filters) {
            String label = f.equals("COMPLETED") ? "DONE" : f;
            Button fb = Button.builder(Component.literal(label), b -> {
                taskFilter = f;
                scrollOffset = 0;
                switchCategory(Category.TASKS);
            }).bounds(fx, fy, fw, 15).build();
            if (f.equals(taskFilter)) fb.active = false;
            addRenderableWidget(fb);
            fx += fw + 2;
        }

        boolean ctrl = canControl();
        int by = contentY + contentH - 20;
        int bw = (contentW - 8) / 3;
        taskPauseBtn = Button.builder(Component.literal("Pause AI"), b -> {
            ModNetwork.CHANNEL.sendToServer(new C2SDashboardActionPacket(C2SDashboardActionPacket.Action.PAUSE_TASK, ""));
        }).bounds(contentX, by, bw, 17).build();
        taskResumeBtn = Button.builder(Component.literal("Resume AI"), b -> {
            ModNetwork.CHANNEL.sendToServer(new C2SDashboardActionPacket(C2SDashboardActionPacket.Action.RESUME_TASK, ""));
        }).bounds(contentX + bw + 4, by, bw, 17).build();
        taskCancelBtn = Button.builder(Component.literal("Cancel Active"), b -> {
            ModNetwork.CHANNEL.sendToServer(new C2SDashboardActionPacket(C2SDashboardActionPacket.Action.CANCEL_TASK, ""));
        }).bounds(contentX + (bw + 4) * 2, by, bw, 17).build();
        taskPauseBtn.active = ctrl;
        taskResumeBtn.active = ctrl;
        taskCancelBtn.active = ctrl;
        addRenderableWidget(taskPauseBtn);
        addRenderableWidget(taskResumeBtn);
        addRenderableWidget(taskCancelBtn);
    }

    private void buildBuildsWidgets() {
        S2CDashboardDataPacket snap = ClientDashboardCache.snapshot;
        boolean hasPlan = snap != null && snap.hasBuildPlan;
        boolean ctrl = canControl();
        int by = contentY + contentH - 20;
        int bw = (contentW - 8) / 3;

        buildApproveBtn = Button.builder(Component.literal("Approve & Build"), b -> {
            ModNetwork.CHANNEL.sendToServer(new C2SDashboardActionPacket(C2SDashboardActionPacket.Action.APPROVE_BUILD, ""));
        }).bounds(contentX, by, bw, 17).build();
        buildPrepBtn = Button.builder(Component.literal("Prepare Mats"), b -> {
            ModNetwork.CHANNEL.sendToServer(new C2SDashboardActionPacket(C2SDashboardActionPacket.Action.PREPARE_BUILD_MATERIALS, ""));
        }).bounds(contentX + bw + 4, by, bw, 17).build();
        buildCancelBtn = Button.builder(Component.literal("Cancel Build"), b -> {
            ModNetwork.CHANNEL.sendToServer(new C2SDashboardActionPacket(C2SDashboardActionPacket.Action.CANCEL_BUILD, ""));
        }).bounds(contentX + (bw + 4) * 2, by, bw, 17).build();
        buildApproveBtn.active = ctrl && hasPlan && !snap.buildApproved && snap.buildDone < snap.buildTotal;
        buildPrepBtn.active = ctrl && hasPlan;
        buildCancelBtn.active = ctrl && hasPlan;
        addRenderableWidget(buildApproveBtn);
        addRenderableWidget(buildPrepBtn);
        addRenderableWidget(buildCancelBtn);
    }

    private void buildCommandsWidgets() {
        boolean ctrl = canControl();
        cmdQuickBtns.clear();
        commandInput = new EditBox(this.font, contentX, contentY + 18, contentW - 56, 17, Component.literal("AI Command"));
        commandInput.setMaxLength(200);
        commandInput.setHint(Component.literal(ctrl ? "e.g. follow me, mine iron, stop..." : "Owner only (read-only view)"));
        commandInput.setEditable(ctrl);
        addRenderableWidget(commandInput);

        cmdSendBtn = Button.builder(Component.literal("Send"), b -> submitCommand())
            .bounds(contentX + contentW - 52, contentY + 18, 52, 17).build();
        cmdSendBtn.active = ctrl;
        addRenderableWidget(cmdSendBtn);

        // Quick real supported command buttons (2 compact rows)
        String[] quick = { "Follow me", "Stay here", "Go home", "Explore", "Farm", "Stop" };
        int qw = (contentW - 10) / 3;
        for (int i = 0; i < quick.length; i++) {
            String cmd = quick[i];
            int qx = contentX + (i % 3) * (qw + 5);
            int qy = contentY + 40 + (i / 3) * 18;
            Button qb = Button.builder(Component.literal(cmd), b -> sendDashboardCommand(cmd))
                .bounds(qx, qy, qw, 15).build();
            qb.active = ctrl;
            cmdQuickBtns.add(qb);
            addRenderableWidget(qb);
        }
    }

    private void submitCommand() {
        if (commandInput == null) return;
        String text = commandInput.getValue().trim();
        if (text.isEmpty()) return;
        sendDashboardCommand(text);
        commandInput.setValue("");
    }

    private void sendDashboardCommand(String text) {
        if (!canControl()) return;
        ClientDashboardCache.noteSentCommand(text);
        ModNetwork.CHANNEL.sendToServer(new C2SDashboardActionPacket(C2SDashboardActionPacket.Action.SEND_COMMAND, text));
    }

    private void buildChatVoiceWidgets() {
        int inputY = contentY + contentH - 42;
        chatInput = new EditBox(this.font, contentX, inputY, contentW - 96, 17, Component.literal("Chat"));
        chatInput.setMaxLength(256);
        chatInput.setHint(Component.literal("Message Zain (English / Roman Urdu)..."));
        addRenderableWidget(chatInput);

        addRenderableWidget(Button.builder(Component.literal("Send"), b -> submitChat())
            .bounds(contentX + contentW - 92, inputY, 44, 17).build());
        addRenderableWidget(Button.builder(Component.literal("Clear"), b -> ClientZainCache.chatLog.clear())
            .bounds(contentX + contentW - 44, inputY, 44, 17).build());

        // Real Voice Controls — honestly gated by Gemini API key requirement
        boolean hasKey = GeminiApiKeyProvider.hasKey();
        boolean running = ClientZainCache.getLiveClient().getCapture().isRunning();
        boolean muted = ClientZainCache.getLiveClient().getCapture().isMuted();
        int vy = contentY + contentH - 20;
        int vw = (contentW - 8) / 3;

        Button micBtn = Button.builder(
            Component.literal(!hasKey ? "Voice: No Key" : (!running ? "Start Mic" : "Stop Mic")),
            b -> {
                if (!running) ClientZainCache.connectVoiceSession();
                else ClientZainCache.disconnectVoice();
                switchCategory(Category.CHAT_VOICE);
            }).bounds(contentX, vy, vw, 17).build();
        micBtn.active = hasKey;
        addRenderableWidget(micBtn);

        Button muteBtn = Button.builder(
            Component.literal(muted ? "Unmute Mic" : "Mute Mic"),
            b -> {
                ClientZainCache.toggleMuteOrStartVoice();
                switchCategory(Category.CHAT_VOICE);
            }).bounds(contentX + vw + 4, vy, vw, 17).build();
        muteBtn.active = hasKey && running;
        addRenderableWidget(muteBtn);

        Button pttBtn = Button.builder(
            Component.literal(ClientZainCache.isPushToTalkMode() ? "Mode: Hold V" : "Mode: Toggle V"),
            b -> {
                ClientZainCache.togglePushToTalkMode();
                switchCategory(Category.CHAT_VOICE);
            }).bounds(contentX + (vw + 4) * 2, vy, vw, 17).build();
        pttBtn.active = hasKey;
        addRenderableWidget(pttBtn);
    }

    private void submitChat() {
        if (chatInput == null) return;
        String text = chatInput.getValue().trim();
        if (text.isEmpty()) return;
        ClientZainCache.sendPlayerChat(text);
        chatInput.setValue("");
    }

    @Override
    public void tick() {
        super.tick();
        syncDynamicButtonStates();
        if (++refreshTicks >= 20) {
            refreshTicks = 0;
            requestRefresh();
        }
    }

    private void syncDynamicButtonStates() {
        boolean ctrl = canControl();
        S2CDashboardDataPacket snap = ClientDashboardCache.snapshot;
        if (activeCategory == Category.TASKS) {
            if (taskPauseBtn != null) taskPauseBtn.active = ctrl;
            if (taskResumeBtn != null) taskResumeBtn.active = ctrl;
            if (taskCancelBtn != null) taskCancelBtn.active = ctrl;
        } else if (activeCategory == Category.BUILDS) {
            boolean hasPlan = snap != null && snap.hasBuildPlan;
            if (buildApproveBtn != null) {
                buildApproveBtn.active = ctrl && hasPlan && !snap.buildApproved && snap.buildDone < snap.buildTotal;
            }
            if (buildPrepBtn != null) buildPrepBtn.active = ctrl && hasPlan;
            if (buildCancelBtn != null) buildCancelBtn.active = ctrl && hasPlan;
        } else if (activeCategory == Category.AI_COMMANDS) {
            if (commandInput != null) commandInput.setEditable(ctrl);
            if (cmdSendBtn != null) cmdSendBtn.active = ctrl;
            for (Button b : cmdQuickBtns) b.active = ctrl;
        } else if (activeCategory == Category.WORLD) {
            if (waypointInput != null) waypointInput.setEditable(ctrl);
            if (worldAddBtn != null) worldAddBtn.active = ctrl;
            S2CDashboardDataPacket.WorldRow sel = (snap != null && selectedWorldIdx >= 0 && selectedWorldIdx < snap.worldRows.size())
                ? snap.worldRows.get(selectedWorldIdx) : null;
            if (worldGoBtn != null) worldGoBtn.active = ctrl && sel != null && sel.hasPos();
            if (worldDelBtn != null) worldDelBtn.active = ctrl && sel != null && sel.removable();
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);

        // Outer Minecraft block-style bevel frame
        drawBlockPanel(g, left, top, panelW, panelH, COL_OUTER_BG);
        g.fill(left + 1, top + 1, left + panelW - 1, top + 21, COL_HEADER);
        g.fill(left + 1, top + 21, left + panelW - 1, top + 22, COL_BORDER_HI);

        // Sidebar backing
        g.fill(left + 1, top + 22, left + sidebarW, top + panelH - 1, COL_SIDEBAR);
        g.fill(left + sidebarW, top + 22, left + sidebarW + 1, top + panelH - 1, COL_BORDER_LO);

        // Header logo, title & live badges
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        g.blit(LOGO_TEX, left + 6, top + 3, 0.0f, 0.0f, 15, 15, 15, 15);
        String headerTitle = panelW < 385 ? "ZAIN CONTROL" : "ZAIN AI CONTROL CENTRE";
        g.drawString(this.font, headerTitle, left + 25, top + 7, COL_TEXT, false);

        S2CDashboardDataPacket snap = ClientDashboardCache.snapshot;
        int badgeMaxRight = left + panelW - 134;
        int titleRight = left + 25 + this.font.width(headerTitle) + 8;
        if (snap != null) {
            String badge = "D" + snap.worldDay + " | " + (snap.zainOnline ? "ONLINE" : "OFFLINE");
            if (!snap.canControl) badge += " [VIEW]";
            int bWidth = this.font.width(badge);
            if (badgeMaxRight - bWidth >= titleRight) {
                int bColor = !snap.canControl ? COL_GOLD : (snap.zainOnline ? COL_ACCENT : COL_RED);
                g.drawString(this.font, badge, badgeMaxRight - bWidth, top + 7, bColor, false);
            } else {
                String shortBadge = snap.zainOnline ? "ON" : "OFF";
                int sbw = this.font.width(shortBadge);
                if (badgeMaxRight - sbw >= titleRight) {
                    g.drawString(this.font, shortBadge, badgeMaxRight - sbw, top + 7,
                        snap.zainOnline ? COL_ACCENT : COL_RED, false);
                }
            }
        } else if (badgeMaxRight - this.font.width("Sync...") >= titleRight) {
            g.drawString(this.font, "Sync...", badgeMaxRight - this.font.width("Sync..."), top + 7, COL_MUTED, false);
        }

        // Reset tooltip each frame before drawing icons
        hoveredStack = ItemStack.EMPTY;
        hoveredCustomTip = null;

        // Category panel content
        switch (activeCategory) {
            case OVERVIEW -> renderOverview(g, snap);
            case TASKS -> renderTasks(g, snap);
            case BUILDS -> renderBuilds(g, snap, mouseX, mouseY);
            case INVENTORY -> renderInventory(g, snap, mouseX, mouseY);
            case WORLD -> renderWorld(g, snap);
            case AI_ACTIVITY -> renderAiActivity(g, snap);
            case AI_COMMANDS -> renderAiCommands(g, snap);
            case CHAT_VOICE -> renderChatVoice(g);
            case HISTORY -> renderHistory(g, snap);
        }

        super.render(g, mouseX, mouseY, partialTick);

        if (showDebugOverlay) {
            renderDebugOverlay(g, snap);
        }

        if (hoveredCustomTip != null) {
            g.renderTooltip(this.font, hoveredCustomTip, mouseX, mouseY);
        } else if (!hoveredStack.isEmpty()) {
            g.renderTooltip(this.font, hoveredStack, mouseX, mouseY);
        }
    }

    private void toggleDebugOverlay() {
        this.showDebugOverlay = !this.showDebugOverlay;
        if (this.debugToggleBtn != null) {
            this.debugToggleBtn.setMessage(Component.literal(this.showDebugOverlay ? "DBG*" : "DBG"));
        }
    }

    private void renderDebugOverlay(GuiGraphics g, S2CDashboardDataPacket snap) {
        int ox = contentX;
        int oy = contentY;
        int ow = contentW;
        int oh = contentH;

        // High-contrast translucent dark backing with crisp pixel border inside content bounds
        // (keeps header DBG/Refresh/Back and sidebar category buttons accessible).
        g.fill(ox, oy, ox + ow, oy + oh, 0xF20A0E16);
        g.fill(ox, oy, ox + ow, oy + 1, COL_ACCENT);
        g.fill(ox, oy + oh - 1, ox + ow, oy + oh, COL_BORDER_HI);
        g.fill(ox, oy, ox + 1, oy + oh, COL_ACCENT);
        g.fill(ox + ow - 1, oy, ox + ow, oy + oh, COL_BORDER_HI);

        int px = ox + 7;
        int innerW = ow - 14;
        int y = oy + 6;

        String liveTag = (snap != null && snap.zainOnline) ? "LIVE" : "OFFLINE";
        g.drawString(this.font, "AI DEBUG OVERLAY", px, y, COL_ACCENT, false);
        String hint = liveTag + " [D/DBG]";
        g.drawString(this.font, hint, ox + ow - 7 - this.font.width(hint), y,
            (snap != null && snap.zainOnline) ? COL_GOLD : COL_RED, false);
        y += 12;
        g.fill(px, y - 2, ox + ow - 7, y - 1, 0xFF263042);

        if (snap == null) {
            g.drawString(this.font, "Waiting for server telemetry snapshot...", px, y + 6, COL_MUTED, false);
            return;
        }

        // Section 1: Active AI Goal
        int s1H = 50;
        drawBlockPanel(g, px - 2, y, innerW + 4, s1H, 0xDD111827);
        g.drawString(this.font, "ACTIVE AI GOAL", px + 3, y + 4, COL_GOLD, false);
        g.drawString(this.font, trimToWidth("Goal: " + orUnknown(snap.debugActiveGoal), innerW - 4), px + 3, y + 15, COL_TEXT, false);
        g.drawString(this.font, trimToWidth(orUnknown(snap.debugGoalMeta), innerW - 4), px + 3, y + 26, COL_BLUE, false);
        drawWrapped(g, "Why: " + orUnknown(snap.debugLastDecision), px + 3, y + 37, innerW - 4, 1, COL_MUTED);
        y += s1H + 4;

        // Section 2: Pathfinding & Cached A* Heuristic
        int s2H = 40;
        drawBlockPanel(g, px - 2, y, innerW + 4, s2H, 0xDD111827);
        g.drawString(this.font, "PATHFINDING & CACHED A*", px + 3, y + 4, COL_BLUE, false);
        g.drawString(this.font, trimToWidth("Target: " + orUnknown(snap.debugPathTarget), innerW - 4), px + 3, y + 15, COL_TEXT, false);
        g.drawString(this.font, trimToWidth(orUnknown(snap.debugPathStats), innerW - 4), px + 3, y + 26, COL_ACCENT, false);
        y += s2H + 4;

        // Section 3: Memory States
        int s3H = Math.max(38, oh - (y - oy) - 5);
        drawBlockPanel(g, px - 2, y, innerW + 4, s3H, 0xDD111827);
        g.drawString(this.font, "MEMORY STATES", px + 3, y + 4, COL_ACCENT, false);
        g.drawString(this.font, trimToWidth(orUnknown(snap.debugMemoryState), innerW - 4), px + 3, y + 15, COL_TEXT, false);
        g.drawString(this.font, trimToWidth(orUnknown(snap.debugMemoryDetail), innerW - 4), px + 3, y + 26, COL_BLUE, false);
        if (s3H >= 48) {
            String runtime = "Pos: " + orUnknown(snap.zainCoords) + " [" + shortDim(snap.zainDim) + "]"
                + " | Done:" + snap.completedTaskTotal + " Fail:" + snap.failedTaskTotal
                + " | Auto:" + (snap.autonomyPaused ? "PAUSED" : (snap.autonomous ? "ON" : "OFF"));
            g.drawString(this.font, trimToWidth(runtime, innerW - 4), px + 3, y + 37, COL_MUTED, false);
        }
    }

    // ---- 1. OVERVIEW ----
    private void renderOverview(GuiGraphics g, S2CDashboardDataPacket snap) {
        if (overviewSkillsMode) {
            renderOverviewSkills(g, snap);
            return;
        }
        g.drawString(this.font, "1. OVERVIEW", contentX, contentY, COL_ACCENT, false);
        Player p = this.minecraft != null ? this.minecraft.player : null;
        int y = contentY + 13;

        drawBlockPanel(g, contentX, y, contentW, 86, COL_CARD);
        g.drawString(this.font, "PLAYER STATUS (LIVE)", contentX + 7, y + 6, COL_GOLD, false);
        if (p != null) {
            float hp = p.getHealth();
            float maxHp = p.getMaxHealth();
            g.drawString(this.font, String.format("Health: %.1f / %.1f HP", hp, maxHp), contentX + 7, y + 20, COL_TEXT, false);
            drawPixelHearts(g, contentX + 138, y + 20, hp, maxHp);

            int food = p.getFoodData().getFoodLevel();
            g.drawString(this.font, "Hunger: " + food + " / 20", contentX + 7, y + 34, COL_TEXT, false);
            drawPixelBar(g, contentX + 138, y + 35, 100, 7, food / 20.0f, 0xFFD97706);

            g.drawString(this.font, String.format("XP Level: %d  (%.0f%%)", p.experienceLevel, p.experienceProgress * 100f),
                contentX + 7, y + 48, COL_ACCENT, false);
            drawPixelBar(g, contentX + 138, y + 49, 100, 7, p.experienceProgress, 0xFF22C55E);

            int armor = p.getArmorValue();
            g.drawString(this.font, "Armour: " + armor + " / 20", contentX + 7, y + 62, COL_BLUE, false);
            drawPixelBar(g, contentX + 138, y + 63, 100, 7, Math.min(1f, armor / 20.0f), 0xFF60A5FA);

            String pDim = shortDim(p.level().dimension().location().toString());
            g.drawString(this.font, String.format("Coords: %d, %d, %d  |  Dimension: %s",
                p.blockPosition().getX(), p.blockPosition().getY(), p.blockPosition().getZ(), pDim),
                contentX + 7, y + 75, COL_MUTED, false);
        } else {
            g.drawString(this.font, "Player data: UNKNOWN", contentX + 7, y + 24, COL_MUTED, false);
        }

        int y2 = y + 93;
        drawBlockPanel(g, contentX, y2, contentW, 88, COL_CARD);
        g.drawString(this.font, "ZAIN AI STATUS", contentX + 7, y2 + 6, COL_BLUE, false);
        if (snap != null && !snap.skills.isEmpty()) {
            String miniSkills = String.format("Lv M:%d F:%d C:%d B:%d",
                findSkillLevel(snap, "MINING"),
                findSkillLevel(snap, "FARMING"),
                findSkillLevel(snap, "COMBAT"),
                findSkillLevel(snap, "BUILDING"));
            int mw = this.font.width(miniSkills);
            if (contentW - 14 - mw > this.font.width("ZAIN AI STATUS") + 8) {
                g.drawString(this.font, miniSkills, contentX + contentW - 7 - mw, y2 + 6, COL_GOLD, false);
            }
        }
        if (snap != null) {
            g.drawString(this.font, "Status: " + (snap.zainOnline ? "ONLINE" : "OFFLINE")
                + "  |  State: " + snap.zainState + "  |  Mood: " + snap.zainMood,
                contentX + 7, y2 + 21, snap.zainOnline ? COL_ACCENT : COL_RED, false);
            drawWrapped(g, "Activity: " + orUnknown(snap.zainActivity), contentX + 7, y2 + 35, contentW - 14, 2, COL_TEXT);
            g.drawString(this.font, "Zain Pos: " + orUnknown(snap.zainCoords) + "  [" + shortDim(snap.zainDim) + "]",
                contentX + 7, y2 + 57, COL_MUTED, false);
            g.drawString(this.font, "Autonomy: " + (snap.autonomyPaused ? "PAUSED" : (snap.autonomous ? "ON" : "OFF"))
                + "  |  Independent: " + (snap.independentMode ? "ON" : "OFF")
                + "  |  Day: " + snap.worldDay,
                contentX + 7, y2 + 71, COL_GOLD, false);
        } else {
            g.drawString(this.font, "Waiting for server snapshot...", contentX + 7, y2 + 24, COL_MUTED, false);
        }

        String perm = (snap != null && !snap.canControl)
            ? "Access: READ-ONLY (owner/op required for controls)"
            : "Access: OWNER CONTROLS ENABLED (auto-refresh: 1s)";
        g.drawString(this.font, perm, contentX, contentY + contentH - 10,
            (snap != null && !snap.canControl) ? COL_GOLD : COL_MUTED, false);
    }

    private void renderOverviewSkills(GuiGraphics g, S2CDashboardDataPacket snap) {
        String title = contentW < 260 ? "1. SKILL PROGRESSION" : "1. OVERVIEW — SKILL PROGRESSION";
        g.drawString(this.font, trimToWidth(title, contentW - 62), contentX, contentY, COL_ACCENT, false);

        int y = contentY + 13;
        if (snap == null || snap.skills.isEmpty()) {
            drawBlockPanel(g, contentX, y, contentW, 44, COL_CARD);
            g.drawString(this.font, "Waiting for persisted skill data from server...", contentX + 7, y + 16, COL_MUTED, false);
            return;
        }

        String[] coreKeys = { "MINING", "FARMING", "COMBAT", "BUILDING" };
        int[] coreColors = { COL_GOLD, COL_ACCENT, COL_RED, COL_BLUE };

        int totalCoreXp = 0;
        int sumCoreLv = 0;
        int coreFound = 0;
        for (String key : coreKeys) {
            S2CDashboardDataPacket.SkillRow r = findSkillRow(snap, key);
            if (r != null) {
                totalCoreXp += r.totalXp();
                sumCoreLv += r.level();
                coreFound++;
            }
        }
        float avgLv = coreFound > 0 ? (float) sumCoreLv / coreFound : 1.0f;

        drawBlockPanel(g, contentX, y, contentW, 18, COL_CARD_ALT);
        String summary = String.format("Core XP: %,d  |  Avg Lv: %.1f  |  Cap: Lv %d",
            totalCoreXp, avgLv, SkillSet.MAX_LEVEL);
        g.drawString(this.font, trimToWidth(summary, contentW - 14), contentX + 7, y + 5, COL_GOLD, false);
        y += 21;

        int availH = contentH - (y - contentY) - 2;
        boolean showOther = availH >= 152;
        int coreAreaH = showOther ? (availH - 29) : availH;
        int cardH = Math.max(27, Math.min(37, (coreAreaH - 9) / 4));

        for (int i = 0; i < coreKeys.length; i++) {
            S2CDashboardDataPacket.SkillRow row = findSkillRow(snap, coreKeys[i]);
            int col = coreColors[i];
            drawBlockPanel(g, contentX, y, contentW, cardH, COL_CARD);
            if (row == null) {
                g.drawString(this.font, coreKeys[i] + ": NOT RECORDED", contentX + 7, y + 8, COL_MUTED, false);
            } else {
                boolean isMax = row.level() >= SkillSet.MAX_LEVEL || row.xpRequired() <= 0;
                float ratio = isMax ? 1.0f : Math.min(1.0f, (float) row.xpIntoLevel() / (float) Math.max(1, row.xpRequired()));
                int pct = Math.round(ratio * 100f);

                String head = row.label() + "  Lv " + row.level() + (isMax ? " (MAX)" : "");
                g.drawString(this.font, head, contentX + 7, y + 4, col, false);
                if (!row.bonusText().isBlank()) {
                    String bonus = "Bonus: " + row.bonusText();
                    int bw = this.font.width(bonus);
                    if (contentW - 14 - bw > this.font.width(head) + 8) {
                        g.drawString(this.font, bonus, contentX + contentW - 7 - bw, y + 4, COL_TEXT, false);
                    }
                }

                String xpLabel = isMax
                    ? String.format("MAX (%,d XP)", row.totalXp())
                    : String.format("%d/%d XP (%d%%)", row.xpIntoLevel(), row.xpRequired(), pct);
                int labelW = this.font.width(xpLabel);
                int barX = contentX + 7;
                int barW = Math.max(40, contentW - 18 - labelW);
                drawPixelBar(g, barX, y + 16, barW, 7, ratio, col);
                g.drawString(this.font, xpLabel, barX + barW + 4, y + 16, isMax ? COL_GOLD : COL_TEXT, false);

                if (cardH >= 35) {
                    int toNext = Math.max(0, row.xpRequired() - row.xpIntoLevel());
                    String meta = isMax
                        ? String.format("Total XP: %,d  |  Mastered", row.totalXp())
                        : String.format("Total XP: %,d  |  Next level: %d XP left", row.totalXp(), toNext);
                    g.drawString(this.font, trimToWidth(meta, contentW - 14), contentX + 7, y + 26, COL_MUTED, false);
                }
            }
            y += cardH + 3;
        }

        if (showOther) {
            int otherH = Math.max(24, contentY + contentH - y - 2);
            drawBlockPanel(g, contentX, y, contentW, otherH, COL_CARD_ALT);
            g.drawString(this.font, "OTHER SKILLS", contentX + 7, y + 4, COL_MUTED, false);
            StringBuilder line = new StringBuilder();
            for (S2CDashboardDataPacket.SkillRow r : snap.skills) {
                if ("MINING".equals(r.key()) || "FARMING".equals(r.key())
                    || "COMBAT".equals(r.key()) || "BUILDING".equals(r.key())) continue;
                if (!line.isEmpty()) line.append("  ");
                String abbr = switch (r.key()) {
                    case "EXPLORATION" -> "Exp";
                    case "CRAFTING" -> "Cft";
                    case "SURVIVAL" -> "Srv";
                    case "NAVIGATION" -> "Nav";
                    case "RESOURCE_MANAGEMENT" -> "Res";
                    case "TEAMWORK" -> "Tm";
                    default -> r.label();
                };
                line.append(abbr).append(":").append(r.level());
            }
            g.drawString(this.font, trimToWidth(line.toString(), contentW - 14), contentX + 7, y + 14, COL_TEXT, false);
        }
    }

    private static S2CDashboardDataPacket.SkillRow findSkillRow(S2CDashboardDataPacket snap, String key) {
        if (snap == null) return null;
        for (S2CDashboardDataPacket.SkillRow r : snap.skills) {
            if (key.equals(r.key())) return r;
        }
        return null;
    }

    private static int findSkillLevel(S2CDashboardDataPacket snap, String key) {
        S2CDashboardDataPacket.SkillRow r = findSkillRow(snap, key);
        return r != null ? r.level() : 1;
    }

    // ---- 2. TASKS ----
    private void renderTasks(GuiGraphics g, S2CDashboardDataPacket snap) {
        g.drawString(this.font, "2. TASKS  (" + taskFilter + ")", contentX, contentY, COL_ACCENT, false);
        if (snap != null) {
            String stats = "Done:" + snap.completedTaskTotal + "  Failed:" + snap.failedTaskTotal
                + (snap.autonomyPaused ? "  [PAUSED]" : "");
            g.drawString(this.font, stats, contentX + contentW - this.font.width(stats), contentY, COL_GOLD, false);
        }

        int listY = contentY + 34;
        int listH = contentH - 60;
        drawBlockPanel(g, contentX, listY, contentW, listH, COL_CARD_ALT);

        List<String> lines = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        if (snap != null) {
            for (S2CDashboardDataPacket.TaskRow r : snap.tasks) {
                if (!"ALL".equals(taskFilter) && !r.bucket().equalsIgnoreCase(taskFilter)) continue;
                int col = switch (r.bucket()) {
                    case "ACTIVE" -> COL_ACCENT;
                    case "PENDING" -> COL_BLUE;
                    case "BLOCKED" -> COL_GOLD;
                    case "FAILED" -> COL_RED;
                    default -> COL_MUTED;
                };
                String head = "[" + r.bucket() + " " + r.id() + " P" + r.priority() + "] " + r.label()
                    + " (" + r.progress() + "/" + Math.max(1, r.maxProgress()) + ")";
                lines.add(trimToWidth(head, contentW - 14));
                colors.add(col);
                if (("BLOCKED".equals(r.bucket()) || "FAILED".equals(r.bucket())) && r.reason() != null && !r.reason().isBlank()) {
                    lines.add("   Reason: " + trimToWidth(r.reason(), contentW - 26));
                    colors.add(COL_TEXT);
                }
            }
        }
        if (lines.isEmpty()) {
            lines.add("No tasks recorded for filter: " + taskFilter);
            colors.add(COL_MUTED);
        }
        renderScrollLines(g, lines, colors, contentX + 6, listY + 6, listH - 12);
    }

    // ---- 3. BUILDS ----
    private void renderBuilds(GuiGraphics g, S2CDashboardDataPacket snap, int mouseX, int mouseY) {
        g.drawString(this.font, "3. BUILDS", contentX, contentY, COL_ACCENT, false);
        int cardY = contentY + 13;
        drawBlockPanel(g, contentX, cardY, contentW, 56, COL_CARD);

        if (snap == null || !snap.hasBuildPlan) {
            g.drawString(this.font, "Current Project: NONE", contentX + 7, cardY + 8, COL_MUTED, false);
            g.drawString(this.font, "No active BuildPlan is recorded on the server.", contentX + 7, cardY + 22, COL_MUTED, false);
            g.drawString(this.font, "Progress & materials are only shown for real plans.", contentX + 7, cardY + 36, COL_MUTED, false);
        } else {
            float pct = snap.buildTotal > 0 ? Math.min(1f, (float) snap.buildDone / (float) snap.buildTotal) : 0f;
            g.drawString(this.font, trimToWidth("Project: " + snap.buildName + " (" + snap.buildDims + ")", contentW - 14),
                contentX + 7, cardY + 6, COL_TEXT, false);
            int stCol = "COMPLETED".equals(snap.buildStatus) ? COL_ACCENT
                : (snap.buildApproved ? COL_BLUE : COL_GOLD);
            g.drawString(this.font, trimToWidth("Status: " + snap.buildStatus + " | Stage: " + orUnknown(snap.buildStage), contentW - 14),
                contentX + 7, cardY + 19, stCol, false);
            String progLabel = String.format("Progress: %d/%d (%d%%, left:%d)",
                snap.buildDone, snap.buildTotal, snap.buildPercent, snap.buildRemaining);
            g.drawString(this.font, progLabel, contentX + 7, cardY + 32, COL_TEXT, false);
            int barX = contentX + 10 + this.font.width(progLabel);
            int barW = (contentX + contentW - 8) - barX;
            if (barW >= 20) {
                drawPixelBar(g, barX, cardY + 33, barW, 7, pct, stCol);
            }
            g.drawString(this.font, "Origin: " + snap.buildOrigin + "  [" + shortDim(snap.buildDim) + "]",
                contentX + 7, cardY + 44, COL_MUTED, false);
        }

        int matY = cardY + 62;
        int matH = contentH - 102;
        drawBlockPanel(g, contentX, matY, contentW, matH, COL_CARD_ALT);
        int colReqX = contentX + contentW - 118;
        int colAvailX = contentX + contentW - 80;
        int colMissX = contentX + contentW - 40;
        g.drawString(this.font, "MATERIAL", contentX + 24, matY + 6, COL_GOLD, false);
        g.drawString(this.font, "REQ", colReqX, matY + 6, COL_GOLD, false);
        g.drawString(this.font, "AVAIL", colAvailX, matY + 6, COL_GOLD, false);
        g.drawString(this.font, "MISS", colMissX, matY + 6, COL_GOLD, false);

        int tableY = matY + 18;
        int tableH = Math.max(18, matH - 24);
        int rowStep = 18;
        if (snap != null && snap.hasBuildPlan && !snap.buildMaterials.isEmpty()) {
            int visible = Math.max(1, tableH / rowStep);
            int maxScroll = Math.max(0, snap.buildMaterials.size() - visible);
            scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
            int end = Math.min(snap.buildMaterials.size(), scrollOffset + visible);
            int ry = tableY;
            int maxNameW = Math.max(40, colReqX - (contentX + 28));
            for (int i = scrollOffset; i < end; i++) {
                S2CDashboardDataPacket.MaterialRow m = snap.buildMaterials.get(i);
                int rowCol = m.missing() > 0 ? COL_RED : COL_ACCENT;
                ItemStack icon = resolveItemStack(m.itemId(), 1);
                if (!icon.isEmpty()) {
                    g.renderItem(icon, contentX + 5, ry - 1);
                    if (mouseX >= contentX + 5 && mouseX < contentX + 21 && mouseY >= ry - 1 && mouseY < ry + 15) {
                        hoveredCustomTip = Component.literal(m.itemName() + " — Req: " + m.required()
                            + ", Avail: " + m.available() + ", Missing: " + m.missing());
                    }
                }
                g.drawString(this.font, trimToWidth(m.itemName(), maxNameW), contentX + 24, ry + 3, rowCol, false);
                g.drawString(this.font, String.valueOf(m.required()), colReqX, ry + 3, COL_TEXT, false);
                g.drawString(this.font, String.valueOf(m.available()), colAvailX, ry + 3, COL_TEXT, false);
                g.drawString(this.font, String.valueOf(m.missing()), colMissX, ry + 3, rowCol, false);
                ry += rowStep;
            }
            if (maxScroll > 0) {
                String ind = (scrollOffset + 1) + "-" + end + "/" + snap.buildMaterials.size();
                g.drawString(this.font, ind, contentX + contentW - 6 - this.font.width(ind), matY + matH - 9, COL_MUTED, false);
            }
        } else {
            g.drawString(this.font, "NOT RECORDED (no active project)", contentX + 6, tableY + 2, COL_MUTED, false);
        }
    }

    // ---- 4. INVENTORY ----
    private void renderInventory(GuiGraphics g, S2CDashboardDataPacket snap, int mouseX, int mouseY) {
        g.drawString(this.font, "4. INVENTORY & RECORDED CHESTS", contentX, contentY, COL_ACCENT, false);
        int y = contentY + 13;

        // Player live item icon grid (up to 18 visible compact Minecraft slots per row layout)
        int slotSize = 18;
        int cols = Math.max(6, Math.min(12, (contentW - 12) / slotSize));
        int pCardH = 48;
        drawBlockPanel(g, contentX, y, contentW, pCardH, COL_CARD);
        g.drawString(this.font, "PLAYER INVENTORY (LIVE)", contentX + 6, y + 4, COL_GOLD, false);
        Player p = this.minecraft != null ? this.minecraft.player : null;
        if (p != null) {
            List<ItemStack> playerStacks = new ArrayList<>();
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
                ItemStack st = p.getInventory().getItem(i);
                if (!st.isEmpty()) playerStacks.add(st);
            }
            int maxShow = cols * 2;
            drawSlotGrid(g, playerStacks, contentX + 6, y + 14, cols, maxShow, slotSize, mouseX, mouseY);
            if (playerStacks.isEmpty()) {
                g.drawString(this.font, "Empty", contentX + 10, y + 22, COL_MUTED, false);
            } else if (playerStacks.size() > maxShow) {
                g.drawString(this.font, "+" + (playerStacks.size() - maxShow) + " more", contentX + contentW - 44, y + 4, COL_MUTED, false);
            }
        } else {
            g.drawString(this.font, "UNKNOWN", contentX + 6, y + 20, COL_MUTED, false);
        }

        // Zain backpack real item icon grid
        int y2 = y + pCardH + 4;
        int zCardH = 48;
        drawBlockPanel(g, contentX, y2, contentW, zCardH, COL_CARD);
        g.drawString(this.font, "ZAIN BACKPACK" + (snap != null && !snap.zainOnline ? " (OFFLINE)" : ""), contentX + 6, y2 + 4, COL_BLUE, false);
        if (snap != null && snap.zainOnline) {
            List<ItemStack> bpStacks = new ArrayList<>();
            for (S2CDashboardDataPacket.ItemSlotRow r : snap.backpackSlots) {
                ItemStack s = resolveItemStack(r.itemId(), r.count());
                if (!s.isEmpty()) bpStacks.add(s);
            }
            int maxShow = cols * 2;
            drawSlotGrid(g, bpStacks, contentX + 6, y2 + 14, cols, maxShow, slotSize, mouseX, mouseY);
            if (bpStacks.isEmpty()) {
                g.drawString(this.font, "Empty", contentX + 10, y2 + 22, COL_MUTED, false);
            } else if (bpStacks.size() > maxShow) {
                g.drawString(this.font, "+" + (bpStacks.size() - maxShow) + " more", contentX + contentW - 44, y2 + 4, COL_MUTED, false);
            }
        } else {
            g.drawString(this.font, "UNKNOWN (Zain offline)", contentX + 6, y2 + 20, COL_MUTED, false);
        }

        // Discovered chests scrollable list with Minecraft Chest icons
        int cY = y2 + zCardH + 4;
        int cH = Math.max(40, (contentY + contentH) - cY);
        drawBlockPanel(g, contentX, cY, contentW, cH, COL_CARD_ALT);
        g.drawString(this.font, "CHESTS (" + (snap != null ? snap.indexedChestCount : 0) + ")",
            contentX + 6, cY + 4, COL_GOLD, false);
        if (snap != null && !snap.storageCategorySummary.isBlank()) {
            String sum = trimToWidth(snap.storageCategorySummary, Math.max(60, contentW - 72));
            g.drawString(this.font, sum, contentX + contentW - 6 - this.font.width(sum), cY + 4, COL_ACCENT, false);
        }

        int listTop = cY + 15;
        int listH = Math.max(18, cH - 18);
        if (snap == null || snap.chests.isEmpty()) {
            g.drawString(this.font, "NOT RECORDED (no chests discovered yet)", contentX + 6, listTop + 2, COL_MUTED, false);
        } else {
            int rowH = 22;
            int visible = Math.max(1, listH / rowH);
            int maxScroll = Math.max(0, snap.chests.size() - visible);
            scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
            int end = Math.min(snap.chests.size(), scrollOffset + visible);
            ItemStack chestIcon = new ItemStack(Items.CHEST);
            int ry = listTop;
            for (int i = scrollOffset; i < end; i++) {
                S2CDashboardDataPacket.ChestRow c = snap.chests.get(i);
                g.renderItem(chestIcon, contentX + 5, ry + 1);
                g.drawString(this.font, trimToWidth("[" + c.label() + "] " + c.coords() + " (" + shortDim(c.dimension()) + ")", contentW - 30),
                    contentX + 24, ry + 1, COL_ACCENT, false);
                g.drawString(this.font, trimToWidth(c.contents(), contentW - 30),
                    contentX + 24, ry + 11, COL_TEXT, false);
                ry += rowH;
            }
            if (maxScroll > 0) {
                String ind = (scrollOffset + 1) + "-" + end + "/" + snap.chests.size();
                g.drawString(this.font, ind, contentX + contentW - 6 - this.font.width(ind), cY + 4, COL_MUTED, false);
            }
        }
    }

    private void drawSlotGrid(GuiGraphics g, List<ItemStack> stacks, int startX, int startY, int cols, int maxSlots, int slotSize, int mouseX, int mouseY) {
        int slotsToDraw = Math.min(maxSlots, Math.max(cols, stacks.size()));
        for (int i = 0; i < slotsToDraw; i++) {
            int col = i % cols;
            int row = i / cols;
            int sx = startX + col * slotSize;
            int sy = startY + row * 16;
            if (sy + 16 > startY + 32) break;
            // Minecraft recessed slot frame
            g.fill(sx, sy, sx + 16, sy + 16, 0xFF0E131B);
            g.fill(sx, sy, sx + 16, sy + 1, 0xFF1F2937);
            g.fill(sx, sy, sx + 1, sy + 16, 0xFF1F2937);
            g.fill(sx, sy + 15, sx + 16, sy + 16, 0xFF4B5563);
            g.fill(sx + 15, sy, sx + 16, sy + 16, 0xFF4B5563);
            if (i < stacks.size()) {
                ItemStack st = stacks.get(i);
                g.renderItem(st, sx, sy);
                g.renderItemDecorations(this.font, st, sx, sy);
                if (mouseX >= sx && mouseX < sx + 16 && mouseY >= sy && mouseY < sy + 16) {
                    hoveredStack = st;
                }
            }
        }
    }

    // ---- 5. WORLD ----
    private void renderWorld(GuiGraphics g, S2CDashboardDataPacket snap) {
        g.drawString(this.font, "5. WORLD & WAYPOINTS", contentX, contentY, COL_ACCENT, false);
        String curDim = (this.minecraft != null && this.minecraft.level != null)
            ? shortDim(this.minecraft.level.dimension().location().toString()) : "UNKNOWN";
        g.drawString(this.font, "Dim: " + curDim, contentX + contentW - this.font.width("Dim: " + curDim), contentY, COL_BLUE, false);

        worldListY = contentY + 33;
        worldListH = contentH - 68;
        drawBlockPanel(g, contentX, worldListY, contentW, worldListH, COL_CARD_ALT);

        if (snap == null || snap.worldRows.isEmpty()) {
            g.drawString(this.font, "No saved bases, portals, farms, or waypoints yet.", contentX + 6, worldListY + 8, COL_MUTED, false);
            g.drawString(this.font, "Type a name above and click 'Add Here'.", contentX + 6, worldListY + 20, COL_MUTED, false);
        } else {
            if (selectedWorldIdx >= snap.worldRows.size()) selectedWorldIdx = -1;
            int visible = Math.max(1, (worldListH - 8) / worldRowH);
            int maxScroll = Math.max(0, snap.worldRows.size() - visible);
            scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
            int end = Math.min(snap.worldRows.size(), scrollOffset + visible);
            int ry = worldListY + 4;
            for (int i = scrollOffset; i < end; i++) {
                S2CDashboardDataPacket.WorldRow wr = snap.worldRows.get(i);
                boolean selected = (i == selectedWorldIdx);
                if (selected) {
                    g.fill(contentX + 3, ry - 1, contentX + contentW - 3, ry + worldRowH - 2, 0x6634D399);
                }
                int catCol = switch (wr.category()) {
                    case "BASE", "HOME" -> COL_ACCENT;
                    case "PORTAL" -> COL_GOLD;
                    case "FARM" -> COL_BLUE;
                    case "VILLAGER" -> 0xFF2DD4BF;
                    case "WAYPOINT" -> 0xFFC084FC;
                    default -> COL_TEXT;
                };
                String label = "[" + wr.category() + "] " + wr.name() + "  " + wr.coords() + " (" + shortDim(wr.dimension()) + ")";
                g.drawString(this.font, trimToWidth(label, contentW - 14), contentX + 6, ry + 2,
                    selected ? 0xFFFFFFFF : catCol, false);
                ry += worldRowH;
            }
            if (maxScroll > 0) {
                String ind = (scrollOffset + 1) + "-" + end + "/" + snap.worldRows.size();
                g.drawString(this.font, ind, contentX + contentW - 6 - this.font.width(ind), worldListY + worldListH - 9, COL_MUTED, false);
            }
        }

        // Honest status feedback line above Go Here / Delete buttons
        String statusLine = (snap != null && !snap.lastCommandResponse.isBlank())
            ? (snap.lastCommandStatus + ": " + snap.lastCommandResponse)
            : "Click any row to select it, then Go Here or Delete.";
        int sCol = (snap != null && "FAILED".equals(snap.lastCommandStatus)) ? COL_RED
            : (snap != null && "OK".equals(snap.lastCommandStatus) ? COL_ACCENT : COL_MUTED);
        g.drawString(this.font, trimToWidth(statusLine, contentW), contentX, contentY + contentH - 32, sCol, false);
    }

    // ---- 6. AI ACTIVITY ----
    private void renderAiActivity(GuiGraphics g, S2CDashboardDataPacket snap) {
        g.drawString(this.font, "6. AI ACTIVITY & REAL DECISIONS", contentX, contentY, COL_ACCENT, false);
        int topY = contentY + 13;
        drawBlockPanel(g, contentX, topY, contentW, 82, COL_CARD);

        if (snap == null) {
            g.drawString(this.font, "Waiting for live brain snapshot...", contentX + 7, topY + 10, COL_MUTED, false);
        } else {
            g.drawString(this.font, "Stage: " + orUnknown(snap.pipelineStage), contentX + 7, topY + 6, COL_GOLD, false);
            g.drawString(this.font, trimToWidth("Current: " + orUnknown(snap.zainActivity), contentW - 14), contentX + 7, topY + 19, COL_ACCENT, false);
            g.drawString(this.font, trimToWidth("Objective: " + orUnknown(snap.currentObjective), contentW - 14), contentX + 7, topY + 32, COL_TEXT, false);
            g.drawString(this.font, trimToWidth("Last Done: " + orUnknown(snap.lastCompletedAction), contentW - 14), contentX + 7, topY + 45, COL_BLUE, false);
            g.drawString(this.font, trimToWidth("Next Plan: " + orUnknown(snap.nextPlannedAction), contentW - 14), contentX + 7, topY + 58, COL_TEXT, false);
            g.drawString(this.font, trimToWidth("Reason: " + orUnknown(snap.decisionReason), contentW - 14), contentX + 7, topY + 70, COL_MUTED, false);
        }

        int logY = topY + 88;
        int logH = contentH - 104;
        drawBlockPanel(g, contentX, logY, contentW, logH, COL_CARD_ALT);
        List<String> lines = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        lines.add("=== RECENT AI ACTIVITY LOG ===");
        colors.add(COL_GOLD);
        if (snap == null || snap.activityLog.isEmpty()) {
            lines.add("NOT RECORDED");
            colors.add(COL_MUTED);
        } else {
            for (String s : snap.activityLog) {
                lines.add(trimToWidth("- " + s, contentW - 14));
                colors.add(COL_TEXT);
            }
        }
        renderScrollLines(g, lines, colors, contentX + 6, logY + 6, logH - 12);
    }

    // ---- 7. AI COMMANDS ----
    private void renderAiCommands(GuiGraphics g, S2CDashboardDataPacket snap) {
        g.drawString(this.font, "7. AI COMMAND CENTRE", contentX, contentY, COL_ACCENT, false);
        if (snap != null && !snap.canControl) {
            g.drawString(this.font, "[LOCKED: OWNER ONLY]", contentX + contentW - 115, contentY, COL_GOLD, false);
        }

        int boxY = contentY + 80;
        drawBlockPanel(g, contentX, boxY, contentW, 44, COL_CARD);
        String lastSt = snap != null && !snap.lastCommandStatus.isBlank() ? snap.lastCommandStatus : "READY";
        String lastResp = snap != null && !snap.lastCommandResponse.isBlank() ? snap.lastCommandResponse : "Enter a supported command above.";
        int stCol = "OK".equals(lastSt) ? COL_ACCENT : ("READY".equals(lastSt) ? COL_BLUE : COL_RED);
        g.drawString(this.font, "Status: " + lastSt, contentX + 7, boxY + 6, stCol, false);
        drawWrapped(g, "Response: " + lastResp, contentX + 7, boxY + 18, contentW - 14, 2, COL_TEXT);

        int histY = boxY + 50;
        int histH = contentH - 134;
        drawBlockPanel(g, contentX, histY, contentW, histH, COL_CARD_ALT);
        List<String> lines = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        lines.add("=== COMMAND HISTORY ===");
        colors.add(COL_GOLD);
        if (ClientDashboardCache.commandHistory.isEmpty()) {
            lines.add("No commands sent this session.");
            colors.add(COL_MUTED);
        } else {
            for (ClientDashboardCache.CommandLogEntry e : ClientDashboardCache.commandHistory) {
                lines.add(trimToWidth("[" + e.status() + "] > " + e.command(), contentW - 14));
                colors.add("OK".equals(e.status()) ? COL_ACCENT : COL_RED);
                if (!e.response().isBlank()) {
                    lines.add(trimToWidth("   " + e.response(), contentW - 14));
                    colors.add(COL_MUTED);
                }
            }
        }
        lines.add("");
        colors.add(COL_MUTED);
        lines.add("Supported: " + String.join(", ", SUPPORTED_EXAMPLES));
        colors.add(COL_BLUE);
        renderScrollLines(g, lines, colors, contentX + 6, histY + 6, histH - 12);
    }

    // ---- 8. CHAT & VOICE ----
    private void renderChatVoice(GuiGraphics g) {
        g.drawString(this.font, "8. CHAT & VOICE", contentX, contentY, COL_ACCENT, false);
        GeminiConnectionStatus st = ClientZainCache.getConnectionStatus();
        boolean hasKey = GeminiApiKeyProvider.hasKey();
        String vNote = hasKey
            ? ("Voice: " + st.name() + " | Mic " + (ClientZainCache.getLiveClient().getCapture().isMuted() ? "MUTED" : "LIVE"))
            : (contentW < 285 ? "Voice: Needs API Key" : "Voice: REQUIRES GEMINI API KEY (Key tab)");
        g.drawString(this.font, trimToWidth(vNote, Math.max(80, contentW - 92)),
            contentX + contentW - Math.min(this.font.width(vNote), Math.max(80, contentW - 92)), contentY,
            hasKey ? COL_BLUE : COL_GOLD, false);

        int chatY = contentY + 13;
        int chatH = contentH - 60;
        drawBlockPanel(g, contentX, chatY, contentW, chatH, COL_CARD_ALT);

        List<ClientZainCache.ChatLine> log = ClientZainCache.getChatSnapshot();
        List<FormattedCharSequence> wrapped = new ArrayList<>();
        List<Integer> wColors = new ArrayList<>();
        for (ClientZainCache.ChatLine cl : log) {
            int col = "Zain".equals(cl.speaker()) ? COL_ACCENT : COL_TEXT;
            for (FormattedCharSequence seq : this.font.split(Component.literal(cl.speaker() + ": " + cl.text()), contentW - 14)) {
                wrapped.add(seq);
                wColors.add(col);
            }
        }
        int visible = Math.max(1, (chatH - 12) / 10);
        int maxScroll = Math.max(0, wrapped.size() - visible);
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
        int start = Math.max(0, wrapped.size() - visible - scrollOffset);
        int end = Math.min(wrapped.size(), start + visible);
        int y = chatY + 6;
        if (wrapped.isEmpty()) {
            g.drawString(this.font, "No messages yet. Text chat works independently below!", contentX + 6, y, COL_MUTED, false);
        } else {
            for (int i = start; i < end; i++) {
                g.drawString(this.font, wrapped.get(i), contentX + 6, y, wColors.get(i), false);
                y += 10;
            }
        }
    }

    // ---- 9. HISTORY ----
    private void renderHistory(GuiGraphics g, S2CDashboardDataPacket snap) {
        g.drawString(this.font, "9. CHRONOLOGICAL HISTORY (DAY 1+)", contentX, contentY, COL_ACCENT, false);
        int listY = contentY + 13;
        int listH = contentH - 16;
        drawBlockPanel(g, contentX, listY, contentW, listH, COL_CARD_ALT);

        List<String> lines = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        if (snap == null || snap.historyEntries.isEmpty()) {
            lines.add("NOT RECORDED — no milestones, deaths, or completed projects yet.");
            colors.add(COL_MUTED);
        } else {
            for (String h : snap.historyEntries) {
                int col = h.startsWith("[DEATH]") ? COL_RED
                    : h.startsWith("[PROJECT DONE]") ? COL_GOLD
                    : COL_TEXT;
                lines.add(trimToWidth(h, contentW - 14));
                colors.add(col);
            }
        }
        renderScrollLines(g, lines, colors, contentX + 6, listY + 6, listH - 12);
    }

    // ---- UI Drawing Helpers ----

    private void drawBlockPanel(GuiGraphics g, int x, int y, int w, int h, int fill) {
        g.fill(x, y, x + w, y + h, fill);
        g.fill(x, y, x + w, y + 1, COL_BORDER_HI);
        g.fill(x, y, x + 1, y + h, COL_BORDER_HI);
        g.fill(x, y + h - 1, x + w, y + h, COL_BORDER_LO);
        g.fill(x + w - 1, y, x + w, y + h, COL_BORDER_LO);
    }

    private void drawPixelBar(GuiGraphics g, int x, int y, int w, int h, float ratio, int color) {
        float r = Math.max(0f, Math.min(1f, ratio));
        g.fill(x, y, x + w, y + h, 0xFF0B0F17);
        int fw = Math.round((w - 2) * r);
        if (fw > 0) g.fill(x + 1, y + 1, x + 1 + fw, y + h - 1, color);
        g.renderOutline(x, y, w, h, 0xFF374151);
    }

    private void drawPixelHearts(GuiGraphics g, int x, int y, float hp, float maxHp) {
        int totalHearts = Math.min(10, Math.max(1, (int) Math.ceil(maxHp / 2.0f)));
        int full = (int) Math.floor(hp / 2.0f);
        boolean half = (hp - full * 2.0f) >= 0.5f;
        for (int i = 0; i < totalHearts; i++) {
            int hx = x + i * 9;
            g.fill(hx, y + 1, hx + 7, y + 7, 0xFF1F2937);
            if (i < full) {
                g.fill(hx + 1, y + 1, hx + 6, y + 6, 0xFFEF4444);
                g.fill(hx + 1, y + 1, hx + 3, y + 3, 0xFFFCA5A5);
            } else if (i == full && half) {
                g.fill(hx + 1, y + 1, hx + 3, y + 6, 0xFFEF4444);
            }
        }
    }

    private void renderScrollLines(GuiGraphics g, List<String> lines, List<Integer> colors, int x, int y, int maxH) {
        int visible = Math.max(1, maxH / 10);
        int maxScroll = Math.max(0, lines.size() - visible);
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
        int end = Math.min(lines.size(), scrollOffset + visible);
        int cy = y;
        for (int i = scrollOffset; i < end; i++) {
            g.drawString(this.font, lines.get(i), x, cy, colors.get(i), false);
            cy += 10;
        }
        if (maxScroll > 0) {
            String ind = (scrollOffset + 1) + "-" + end + "/" + lines.size();
            g.drawString(this.font, ind, x + contentW - 14 - this.font.width(ind), y + maxH - 8, COL_MUTED, false);
        }
    }

    private void drawWrapped(GuiGraphics g, String text, int x, int y, int maxW, int maxLines, int color) {
        List<FormattedCharSequence> split = this.font.split(Component.literal(text), maxW);
        int count = Math.min(maxLines, split.size());
        for (int i = 0; i < count; i++) {
            g.drawString(this.font, split.get(i), x, y + i * 10, color, false);
        }
    }

    private String trimToWidth(String s, int maxW) {
        if (s == null) return "";
        if (this.font.width(s) <= maxW) return s;
        String out = s;
        while (out.length() > 4 && this.font.width(out + "...") > maxW) {
            out = out.substring(0, out.length() - 1);
        }
        return out + "...";
    }

    private static String orUnknown(String s) {
        return (s == null || s.isBlank()) ? "UNKNOWN" : s;
    }

    private static String shortDim(String dimId) {
        if (dimId == null || dimId.isBlank()) return "UNKNOWN";
        int idx = dimId.indexOf(':');
        return idx >= 0 && idx + 1 < dimId.length() ? dimId.substring(idx + 1) : dimId;
    }

    private static ItemStack resolveItemStack(String itemId, int count) {
        if (itemId == null || itemId.isBlank() || count <= 0) return ItemStack.EMPTY;
        try {
            ResourceLocation rl = new ResourceLocation(itemId);
            Item item = BuiltInRegistries.ITEM.get(rl);
            if (item == null || item == Items.AIR) return ItemStack.EMPTY;
            return new ItemStack(item, Math.max(1, count));
        } catch (Exception ignored) {
            return ItemStack.EMPTY;
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (showDebugOverlay && mouseX >= contentX && mouseX <= contentX + contentW
            && mouseY >= contentY && mouseY <= contentY + contentH) {
            return true;
        }
        if (button == 0 && activeCategory == Category.WORLD) {
            S2CDashboardDataPacket snap = ClientDashboardCache.snapshot;
            if (snap != null && mouseX >= contentX + 3 && mouseX <= contentX + contentW - 3
                && mouseY >= worldListY + 4 && mouseY <= worldListY + worldListH - 4) {
                int relY = (int) (mouseY - (worldListY + 4));
                int idx = scrollOffset + (relY / worldRowH);
                if (idx >= 0 && idx < snap.worldRows.size()) {
                    selectedWorldIdx = idx;
                    syncDynamicButtonStates();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (activeCategory == Category.CHAT_VOICE) {
            scrollOffset = Math.max(0, scrollOffset + (delta > 0 ? 1 : -1));
        } else {
            scrollOffset = Math.max(0, scrollOffset + (delta > 0 ? -1 : 1));
        }
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        boolean typing = (commandInput != null && commandInput.isFocused())
            || (waypointInput != null && waypointInput.isFocused())
            || (chatInput != null && chatInput.isFocused());
        if (!typing && keyCode == GLFW.GLFW_KEY_D) {
            toggleDebugOverlay();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            if (activeCategory == Category.AI_COMMANDS && commandInput != null && commandInput.isFocused()) {
                submitCommand();
                return true;
            }
            if (activeCategory == Category.WORLD && waypointInput != null && waypointInput.isFocused()) {
                submitWaypoint();
                return true;
            }
            if (activeCategory == Category.CHAT_VOICE && chatInput != null && chatInput.isFocused()) {
                submitChat();
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
