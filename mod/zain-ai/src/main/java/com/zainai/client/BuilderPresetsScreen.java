package com.zainai.client;

import com.zainai.area.SavedAreaPreset;
import com.zainai.network.C2SAreaPresetActionPacket;
import com.zainai.network.ModNetwork;
import com.zainai.network.S2CAreaStatePacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Full-featured Builder Wand Saved Areas / Selection Presets screen (hotkey: B).
 * Includes search/filter, protected-only toggle, custom category & color cycle,
 * JSON export/import, quick-task buttons, active task controls, undo, task history,
 * Enter-key submit, and safe two-step confirmations for Update/Delete/Overwrite.
 */
public class BuilderPresetsScreen extends Screen {
    private static final int PANEL_W = 382;
    private static final int PANEL_H = 266;
    private static final int ROW_H = 24;
    private static final int VISIBLE_ROWS = 4;

    private int left;
    private int top;
    private int scrollOffset = 0;
    private int selectedIndex = 0;
    private boolean protectedOnly = false;
    private String searchQuery = "";
    private boolean confirmDeleteArmed = false;
    private boolean confirmUpdateArmed = false;
    private boolean confirmOverwriteSaveArmed = false;
    private String lastFeedback = "";

    private EditBox saveNameInput;
    private EditBox searchInput;
    private EditBox renameInput;

    public BuilderPresetsScreen() {
        super(Component.translatable("gui.zainai.presets.title"));
    }

    @Override
    protected void init() {
        super.init();
        ModNetwork.CHANNEL.sendToServer(new C2SAreaPresetActionPacket(C2SAreaPresetActionPacket.Action.REQUEST_SYNC, "", ""));
        this.left = (this.width - PANEL_W) / 2;
        this.top = (this.height - PANEL_H) / 2;
        rebuildWidgets();
    }

    private List<S2CAreaStatePacket.PresetSummary> getFilteredPresets() {
        String q = searchQuery == null ? "" : searchQuery.trim().toLowerCase(Locale.ROOT);
        List<S2CAreaStatePacket.PresetSummary> out = new ArrayList<>();
        for (S2CAreaStatePacket.PresetSummary p : ClientZainCache.savedAreaPresets) {
            if (protectedOnly && !p.protectedFlag()) continue;
            if (!q.isEmpty()) {
                boolean matchName = p.name().toLowerCase(Locale.ROOT).contains(q);
                boolean matchCat = p.category() != null && p.category().toLowerCase(Locale.ROOT).contains(q);
                if (!matchName && !matchCat) continue;
            }
            out.add(p);
        }
        return out;
    }

    @Override
    protected void rebuildWidgets() {
        String prevSave = saveNameInput != null ? saveNameInput.getValue() : "";
        String prevRename = renameInput != null ? renameInput.getValue() : "";
        this.clearWidgets();

        // Top Save bar
        saveNameInput = new EditBox(this.font, left + 10, top + 24, 198, 17, Component.translatable("gui.zainai.presets.save"));
        saveNameInput.setMaxLength(40);
        saveNameInput.setValue(prevSave);
        saveNameInput.setHint(Component.translatable("gui.zainai.presets.hint_save"));
        addRenderableWidget(saveNameInput);

        Component saveLabel = confirmOverwriteSaveArmed
            ? Component.translatable("gui.zainai.presets.confirm")
            : Component.translatable("gui.zainai.presets.save");
        addRenderableWidget(Button.builder(saveLabel, b -> onSaveClicked())
            .bounds(left + 212, top + 24, 72, 17).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.presets.export"), b -> {
            sendAction(C2SAreaPresetActionPacket.Action.EXPORT_PRESETS, "", "");
            lastFeedback = "Exported JSON to config/zainai-area-presets.json";
        }).bounds(left + 287, top + 24, 28, 17).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.zainai.presets.import"), b -> {
            sendAction(C2SAreaPresetActionPacket.Action.IMPORT_PRESETS, "", "");
            lastFeedback = "Importing saved areas from JSON...";
        }).bounds(left + 317, top + 24, 28, 17).build());

        addRenderableWidget(Button.builder(Component.literal("X"), b -> this.onClose())
            .bounds(left + 349, top + 24, 22, 17).build());

        // Search & Filter bar
        searchInput = new EditBox(this.font, left + 10, top + 45, 270, 16, Component.translatable("gui.zainai.presets.search"));
        searchInput.setMaxLength(40);
        searchInput.setValue(searchQuery);
        searchInput.setHint(Component.translatable("gui.zainai.presets.search"));
        searchInput.setResponder(text -> {
            this.searchQuery = text;
            this.scrollOffset = 0;
            this.selectedIndex = 0;
        });
        addRenderableWidget(searchInput);

        addRenderableWidget(Button.builder(
            Component.translatable(protectedOnly ? "gui.zainai.presets.filter_prot" : "gui.zainai.presets.filter_all"),
            b -> {
                protectedOnly = !protectedOnly;
                scrollOffset = 0;
                selectedIndex = 0;
                rebuildWidgets();
            }).bounds(left + 284, top + 45, 87, 16).build());

        List<S2CAreaStatePacket.PresetSummary> list = getFilteredPresets();
        clampSelection(list);

        // Scroll buttons
        addRenderableWidget(Button.builder(Component.literal("▲"), b -> {
            scrollOffset = Math.max(0, scrollOffset - 1);
            rebuildWidgets();
        }).bounds(left + PANEL_W - 26, top + 66, 18, 18).build());

        addRenderableWidget(Button.builder(Component.literal("▼"), b -> {
            int maxScroll = Math.max(0, list.size() - VISIBLE_ROWS);
            scrollOffset = Math.min(maxScroll, scrollOffset + 1);
            rebuildWidgets();
        }).bounds(left + PANEL_W - 26, top + 142, 18, 18).build());

        boolean hasSelected = !list.isEmpty() && selectedIndex >= 0 && selectedIndex < list.size();
        S2CAreaStatePacket.PresetSummary sel = hasSelected ? list.get(selectedIndex) : null;

        // Row 1: Preset management buttons
        int row1Y = top + 178;
        Button selectBtn = Button.builder(Component.literal("Sel"), b -> {
            if (sel != null) {
                sendAction(C2SAreaPresetActionPacket.Action.SELECT, sel.name(), "");
                lastFeedback = "Loaded '" + sel.name() + "'.";
            }
        }).bounds(left + 10, row1Y, 42, 17).build();
        selectBtn.active = hasSelected;
        addRenderableWidget(selectBtn);

        Button hlBtn = Button.builder(Component.literal("Show"), b -> {
            if (sel != null) {
                sendAction(C2SAreaPresetActionPacket.Action.HIGHLIGHT, sel.name(), "");
                lastFeedback = "Highlighting '" + sel.name() + "' (15s).";
            }
        }).bounds(left + 55, row1Y, 46, 17).build();
        hlBtn.active = hasSelected;
        addRenderableWidget(hlBtn);

        Button protBtn = Button.builder(Component.literal(sel != null && sel.protectedFlag() ? "Unlk" : "Prot"), b -> {
            if (sel != null) {
                sendAction(C2SAreaPresetActionPacket.Action.TOGGLE_PROTECT, sel.name(), "");
                lastFeedback = "Toggled protection on '" + sel.name() + "'.";
            }
        }).bounds(left + 104, row1Y, 46, 17).build();
        protBtn.active = hasSelected;
        addRenderableWidget(protBtn);

        Button catBtn = Button.builder(Component.literal(sel != null ? sel.category() : "Cat"), b -> {
            if (sel != null) {
                sendAction(C2SAreaPresetActionPacket.Action.CYCLE_CATEGORY, sel.name(), "");
                lastFeedback = "Cycled category for '" + sel.name() + "'.";
            }
        }).bounds(left + 153, row1Y, 58, 17).build();
        catBtn.active = hasSelected;
        addRenderableWidget(catBtn);

        Button colBtn = Button.builder(Component.literal("Color"), b -> {
            if (sel != null) {
                sendAction(C2SAreaPresetActionPacket.Action.CYCLE_COLOR, sel.name(), "");
                lastFeedback = "Cycled outline color for '" + sel.name() + "'.";
            }
        }).bounds(left + 214, row1Y, 44, 17).build();
        colBtn.active = hasSelected;
        addRenderableWidget(colBtn);

        Button updBtn = Button.builder(Component.literal(confirmUpdateArmed ? "Sure?" : "Upd"), b -> {
            if (sel == null) return;
            if (!ClientZainCache.hasAreaPos1 || !ClientZainCache.hasAreaPos2) {
                lastFeedback = "Select Pos1 & Pos2 with Wand first.";
                return;
            }
            if (!confirmUpdateArmed) {
                confirmUpdateArmed = true;
                confirmDeleteArmed = false;
                lastFeedback = "Click again to overwrite '" + sel.name() + "' coords.";
                rebuildWidgets();
            } else {
                confirmUpdateArmed = false;
                sendAction(C2SAreaPresetActionPacket.Action.UPDATE_CONFIRM, sel.name(), "");
                lastFeedback = "Updated '" + sel.name() + "'.";
                rebuildWidgets();
            }
        }).bounds(left + 261, row1Y, 50, 17).build();
        updBtn.active = hasSelected;
        addRenderableWidget(updBtn);

        Button delBtn = Button.builder(Component.literal(confirmDeleteArmed ? "Sure?" : "Del"), b -> {
            if (sel == null) return;
            if (!confirmDeleteArmed) {
                confirmDeleteArmed = true;
                confirmUpdateArmed = false;
                lastFeedback = "Click again to delete '" + sel.name() + "'.";
                rebuildWidgets();
            } else {
                confirmDeleteArmed = false;
                sendAction(C2SAreaPresetActionPacket.Action.DELETE_CONFIRM, sel.name(), "");
                lastFeedback = "Deleted '" + sel.name() + "'.";
                rebuildWidgets();
            }
        }).bounds(left + 314, row1Y, 57, 17).build();
        delBtn.active = hasSelected;
        addRenderableWidget(delBtn);

        // Row 2: Quick Tasks (Flatten, Fill Cobble, Dig 3, Wall, Hollow, Undo)
        int row2Y = top + 199;
        String targetName = sel != null ? sel.name() : "";
        boolean canRun = hasSelected || (ClientZainCache.hasAreaPos1 && ClientZainCache.hasAreaPos2);
        Button bFlat = Button.builder(Component.literal("Flatten"), b -> runQuickTask(targetName, "flatten"))
            .bounds(left + 10, row2Y, 58, 17).build();
        bFlat.active = canRun;
        addRenderableWidget(bFlat);

        Button bFill = Button.builder(Component.literal("Fill"), b -> runQuickTask(targetName, targetName.isEmpty() ? "fill with cobblestone" : "fill"))
            .bounds(left + 71, row2Y, 44, 17).build();
        bFill.active = canRun;
        addRenderableWidget(bFill);

        Button bDig = Button.builder(Component.literal("Dig 3"), b -> runQuickTask(targetName, "dig 3 blocks deep"))
            .bounds(left + 118, row2Y, 48, 17).build();
        bDig.active = canRun;
        addRenderableWidget(bDig);

        Button bWall = Button.builder(Component.literal("Wall"), b -> runQuickTask(targetName, targetName.isEmpty() ? "build wall" : "build wall inside"))
            .bounds(left + 169, row2Y, 46, 17).build();
        bWall.active = canRun;
        addRenderableWidget(bWall);

        Button bHol = Button.builder(Component.literal("Hollow"), b -> runQuickTask(targetName, targetName.isEmpty() ? "build hollow box" : "build hollow inside"))
            .bounds(left + 218, row2Y, 54, 17).build();
        bHol.active = canRun;
        addRenderableWidget(bHol);

        Button bUndo = Button.builder(Component.literal("Undo" + (ClientZainCache.areaUndoCount > 0 ? "(" + ClientZainCache.areaUndoCount + ")" : "")), b -> {
            sendAction(C2SAreaPresetActionPacket.Action.UNDO_LAST, "", "");
            lastFeedback = "Rolling back last area edit...";
        }).bounds(left + 275, row2Y, 96, 17).build();
        bUndo.active = ClientZainCache.areaUndoCount > 0;
        addRenderableWidget(bUndo);

        // Row 3: Active Task controls (Confirm / Pause-Resume / Stop)
        int row3Y = top + 220;
        boolean hasTask = ClientZainCache.hasAreaTask;
        boolean isPaused = "PAUSED".equals(ClientZainCache.areaTaskStatus);
        Button bConfirm = Button.builder(Component.literal("Confirm"), b -> {
            sendAction(C2SAreaPresetActionPacket.Action.TASK_CONFIRM, "", "");
            lastFeedback = "Confirmed active area task.";
        }).bounds(left + 10, row3Y, 114, 17).build();
        bConfirm.active = hasTask && ClientZainCache.areaRequiresConfirm;
        addRenderableWidget(bConfirm);

        Button bPause = Button.builder(Component.literal(isPaused ? "Resume" : "Pause"), b -> {
            sendAction(isPaused ? C2SAreaPresetActionPacket.Action.TASK_RESUME : C2SAreaPresetActionPacket.Action.TASK_PAUSE, "", "");
            lastFeedback = isPaused ? "Resumed task." : "Paused task.";
        }).bounds(left + 128, row3Y, 118, 17).build();
        bPause.active = hasTask && ("ACTIVE".equals(ClientZainCache.areaTaskStatus) || isPaused);
        addRenderableWidget(bPause);

        Button bStop = Button.builder(Component.literal("Stop"), b -> {
            sendAction(C2SAreaPresetActionPacket.Action.TASK_STOP, "", "");
            lastFeedback = "Stopped active area task.";
        }).bounds(left + 250, row3Y, 121, 17).build();
        bStop.active = hasTask;
        addRenderableWidget(bStop);

        // Row 4: Rename input + button
        int row4Y = top + 241;
        renameInput = new EditBox(this.font, left + 10, row4Y, 270, 17, Component.translatable("gui.zainai.presets.rename"));
        renameInput.setMaxLength(40);
        renameInput.setValue(prevRename);
        renameInput.setHint(Component.translatable("gui.zainai.presets.hint_rename"));
        renameInput.setEditable(hasSelected);
        addRenderableWidget(renameInput);

        Button renameBtn = Button.builder(Component.translatable("gui.zainai.presets.rename"), b -> onRenameClicked())
            .bounds(left + 284, row4Y, 87, 17).build();
        renameBtn.active = hasSelected;
        addRenderableWidget(renameBtn);
    }

    private void runQuickTask(String presetName, String actionVerb) {
        String cmd;
        if (presetName.isEmpty()) {
            cmd = actionVerb;
        } else if ("fill".equals(actionVerb)) {
            cmd = "fill " + presetName + " with cobblestone";
        } else if ("dig 3 blocks deep".equals(actionVerb)) {
            cmd = "dig " + presetName + " 3 blocks deep";
        } else {
            cmd = actionVerb + " " + presetName;
        }
        sendAction(C2SAreaPresetActionPacket.Action.RUN_CHAT_COMMAND, "", cmd);
        lastFeedback = "Ran: " + cmd;
    }

    private void onSaveClicked() {
        if (!ClientZainCache.hasAreaPos1 || !ClientZainCache.hasAreaPos2) {
            lastFeedback = "Set Pos1 (left-click) & Pos2 (right-click) with Wand first.";
            return;
        }
        String name = saveNameInput != null ? saveNameInput.getValue().trim() : "";
        if (name.isEmpty()) {
            lastFeedback = "Type a name before saving.";
            return;
        }
        boolean exists = ClientZainCache.savedAreaPresets.stream()
            .anyMatch(p -> SavedAreaPreset.normalizeKey(p.name()).equals(SavedAreaPreset.normalizeKey(name)));
        if (exists && !confirmOverwriteSaveArmed) {
            confirmOverwriteSaveArmed = true;
            lastFeedback = "'" + name + "' exists! Click again to overwrite.";
            rebuildWidgets();
            return;
        }
        C2SAreaPresetActionPacket.Action act = exists
            ? C2SAreaPresetActionPacket.Action.SAVE_OVERWRITE
            : C2SAreaPresetActionPacket.Action.SAVE;
        confirmOverwriteSaveArmed = false;
        sendAction(act, name, "");
        if (saveNameInput != null) saveNameInput.setValue("");
        lastFeedback = "Saved '" + name + "'.";
        rebuildWidgets();
    }

    private void onRenameClicked() {
        List<S2CAreaStatePacket.PresetSummary> list = getFilteredPresets();
        if (selectedIndex < 0 || selectedIndex >= list.size() || renameInput == null) return;
        S2CAreaStatePacket.PresetSummary sel = list.get(selectedIndex);
        String newN = renameInput.getValue().trim();
        if (newN.isEmpty()) {
            lastFeedback = "Enter a new name first.";
            return;
        }
        sendAction(C2SAreaPresetActionPacket.Action.RENAME, sel.name(), newN);
        renameInput.setValue("");
        lastFeedback = "Renaming '" + sel.name() + "' -> '" + newN + "'.";
    }

    private void sendAction(C2SAreaPresetActionPacket.Action act, String name, String newName) {
        ModNetwork.CHANNEL.sendToServer(new C2SAreaPresetActionPacket(act, name, newName));
    }

    private void clampSelection(List<S2CAreaStatePacket.PresetSummary> list) {
        if (list.isEmpty()) {
            selectedIndex = -1;
            scrollOffset = 0;
            return;
        }
        if (selectedIndex < 0) selectedIndex = 0;
        if (selectedIndex >= list.size()) selectedIndex = list.size() - 1;
        int maxScroll = Math.max(0, list.size() - VISIBLE_ROWS);
        if (scrollOffset > maxScroll) scrollOffset = maxScroll;
        if (scrollOffset < 0) scrollOffset = 0;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            if (saveNameInput != null && saveNameInput.isFocused()) {
                onSaveClicked();
                return true;
            }
            if (renameInput != null && renameInput.isFocused()) {
                onRenameClicked();
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            int listX = left + 10;
            int listY = top + 65;
            int listW = PANEL_W - 40;
            List<S2CAreaStatePacket.PresetSummary> list = getFilteredPresets();
            for (int i = 0; i < VISIBLE_ROWS; i++) {
                int idx = scrollOffset + i;
                if (idx >= list.size()) break;
                int ry = listY + i * ROW_H;
                if (mouseX >= listX && mouseX <= listX + listW && mouseY >= ry && mouseY <= ry + ROW_H - 2) {
                    if (selectedIndex != idx) {
                        selectedIndex = idx;
                        confirmDeleteArmed = false;
                        confirmUpdateArmed = false;
                        rebuildWidgets();
                    }
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        List<S2CAreaStatePacket.PresetSummary> list = getFilteredPresets();
        int maxScroll = Math.max(0, list.size() - VISIBLE_ROWS);
        scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset + (delta > 0 ? -1 : 1)));
        return true;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);

        g.fill(left, top, left + PANEL_W, top + PANEL_H, 0xEE111827);
        g.renderOutline(left, top, PANEL_W, PANEL_H, 0xFF334155);
        g.fill(left, top, left + PANEL_W, top + 20, 0xFF1E293B);

        g.drawString(this.font, Component.translatable("gui.zainai.presets.title"), left + 10, top + 6, 0xFFE2E8F0, false);
        List<S2CAreaStatePacket.PresetSummary> list = getFilteredPresets();
        clampSelection(list);
        String countTag = list.size() + "/" + ClientZainCache.savedAreaPresets.size()
            + (ClientZainCache.areaQueueCount > 0 ? " Q:" + ClientZainCache.areaQueueCount : "");
        g.drawString(this.font, countTag, left + PANEL_W - this.font.width(countTag) - 10, top + 6, 0xFF38BDF8, false);

        int listX = left + 10;
        int listY = top + 65;
        int listW = PANEL_W - 40;
        int listH = VISIBLE_ROWS * ROW_H;
        g.fill(listX, listY, listX + listW, listY + listH, 0xAA0B1120);

        if (list.isEmpty()) {
            g.drawString(this.font, Component.translatable("gui.zainai.presets.empty"), listX + 10, listY + 34, 0xFF94A3B8, false);
            g.drawString(this.font, "Select Pos1 & Pos2 with Builder Wand, then Save.", listX + 10, listY + 46, 0xFF64748B, false);
        } else {
            for (int i = 0; i < VISIBLE_ROWS; i++) {
                int idx = scrollOffset + i;
                if (idx >= list.size()) break;
                S2CAreaStatePacket.PresetSummary p = list.get(idx);
                int ry = listY + i * ROW_H;
                boolean isSel = (idx == selectedIndex);
                boolean isActive = p.name().equalsIgnoreCase(ClientZainCache.activeAreaPresetName);

                int bg = isSel ? 0xCC1E3A5F : (isActive ? 0xAA172554 : 0x66111827);
                g.fill(listX + 2, ry + 1, listX + listW - 2, ry + ROW_H - 2, bg);
                int swatch = p.protectedFlag() ? 0xFFEF4444 : (0xFF000000 | (p.colorHex() & 0xFFFFFF));
                g.fill(listX + 2, ry + 1, listX + 6, ry + ROW_H - 2, swatch);

                String dim = SavedAreaPreset.shortDim(p.dimensionId());
                String badge = p.protectedFlag() ? " [P]" : "";
                String cat = p.category() == null ? "General" : p.category();
                String header = p.name() + badge + " <" + cat + ">";
                if (header.length() > 36) header = header.substring(0, 33) + "...";
                g.drawString(this.font, header, listX + 10, ry + 3, isSel ? 0xFFFFFFFF : 0xFFE2E8F0, false);

                String rightMeta = dim + " " + p.width() + "x" + p.height() + "x" + p.length();
                g.drawString(this.font, rightMeta, listX + listW - this.font.width(rightMeta) - 6, ry + 3, 0xFF93C5FD, false);

                String sub = "(" + p.pos1().toShortString() + ")->(" + p.pos2().toShortString() + ")";
                String date = SavedAreaPreset.formatDate(p.updatedTimeMs());
                String line2 = sub + " | " + date;
                if (line2.length() > 58) line2 = line2.substring(0, 55) + "...";
                g.drawString(this.font, line2, listX + 10, ry + 13, 0xFF94A3B8, false);
            }
        }

        // Info strip: feedback OR selected preset task history
        int infoY = top + 165;
        if (!lastFeedback.isEmpty()) {
            String fb = lastFeedback;
            if (fb.length() > 64) fb = fb.substring(0, 61) + "...";
            g.drawString(this.font, fb, left + 10, infoY, 0xFFFDE68A, false);
        } else if (selectedIndex >= 0 && selectedIndex < list.size()) {
            S2CAreaStatePacket.PresetSummary sel = list.get(selectedIndex);
            String hist = sel.historySummary() != null && !sel.historySummary().isBlank()
                ? ("Hist: " + sel.historySummary())
                : (sel.lastTaskSummary().isBlank() ? "No tasks run yet on this area." : "Last: " + sel.lastTaskSummary());
            if (hist.length() > 64) hist = hist.substring(0, 61) + "...";
            g.drawString(this.font, hist, left + 10, infoY, 0xFF6EE7B7, false);
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    public static void openIfAllowed() {
        Minecraft.getInstance().setScreen(new BuilderPresetsScreen());
    }
}
