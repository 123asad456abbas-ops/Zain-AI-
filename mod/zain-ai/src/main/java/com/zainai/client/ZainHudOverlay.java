package com.zainai.client;

import com.zainai.ai.GeminiConnectionStatus;
import com.zainai.building.BuildPlan;
import com.zainai.config.ZainConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;

/**
 * Compact non-intrusive corner indicator shown only when voice mic is active
 * or Zain is awaiting build approval.
 */
public final class ZainHudOverlay implements IGuiOverlay {
    public static final ZainHudOverlay INSTANCE = new ZainHudOverlay();

    private ZainHudOverlay() {}

    @Override
    public void render(ForgeGui gui, GuiGraphics g, float partialTick, int width, int height) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) return;
        try {
            if (!ZainConfig.CLIENT.showHudStatusChip.get()) return;
        } catch (IllegalStateException ignored) {}

        GeminiConnectionStatus status = ClientZainCache.getConnectionStatus();
        BuildPlan plan = ClientZainCache.activeBuildPlan;
        boolean showMic = status == GeminiConnectionStatus.LIVE_VOICE_ACTIVE
            || status == GeminiConnectionStatus.CONNECTING
            || status == GeminiConnectionStatus.ERROR;
        boolean showBuildPrompt = plan != null && !plan.isApproved();
        if (!showMic && !showBuildPrompt) return;

        int x = 8;
        int y = 8;
        if (showMic) {
            boolean muted = ClientZainCache.getLiveClient().getCapture().isMuted();
            int color = switch (status) {
                case ERROR -> 0xFFEF4444;
                case CONNECTING -> 0xFF60A5FA;
                default -> muted ? 0xFFF59E0B : 0xFF34D399;
            };
            String label = switch (status) {
                case ERROR -> "Zain Voice Error (Z)";
                case CONNECTING -> "Zain Voice Connecting...";
                default -> muted ? "Zain Mic: Muted (V)" : (ClientZainCache.isPushToTalkMode() ? "Zain PTT: Hold V" : "Zain Mic: Live");
            };
            int chipW = Math.max(128, mc.font.width(label) + 16);
            g.fill(x, y, x + chipW, y + 16, 0xCC111827);
            g.fill(x, y, x + 3, y + 16, color);
            g.drawString(mc.font, label, x + 8, y + 4, 0xFFE5E7EB, false);
            y += 20;
        }
        if (showBuildPrompt) {
            g.fill(x, y, x + 178, y + 16, 0xCC111827);
            g.fill(x, y, x + 3, y + 16, 0xFFF59E0B);
            g.drawString(mc.font, "Build waiting approval (Z)", x + 8, y + 4, 0xFFFDE68A, false);
        }
    }
}
