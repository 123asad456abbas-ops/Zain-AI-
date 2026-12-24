package com.zainai.client;

import com.zainai.ai.GeminiConnectionStatus;
import com.zainai.building.BuildPlan;
import com.zainai.config.ZainConfig;
import com.zainai.entity.ZainEntity;
import com.zainai.entity.ZainState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;

/**
 * Compact corner indicator (voice mic / build approval) plus a Minecraft Locator Bar-style
 * directional dot rendered along the XP bar so the player can always find Zain and death loot.
 */
public final class ZainHudOverlay implements IGuiOverlay {
    public static final ZainHudOverlay INSTANCE = new ZainHudOverlay();

    private ZainHudOverlay() {}

    @Override
    public void render(ForgeGui gui, GuiGraphics g, float partialTick, int width, int height) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui) return;

        boolean showChips = true;
        boolean showLocator = true;
        try {
            showChips = ZainConfig.CLIENT.showHudStatusChip.get();
            showLocator = ZainConfig.CLIENT.showZainLocatorBar.get();
        } catch (IllegalStateException ignored) {}

        if (showChips) {
            renderCornerChips(mc, g);
        }
        if (showLocator) {
            renderXpLocatorBar(mc, g, partialTick, width, height);
        }
    }

    private void renderCornerChips(Minecraft mc, GuiGraphics g) {
        GeminiConnectionStatus status = ClientZainCache.getConnectionStatus();
        BuildPlan plan = ClientZainCache.activeBuildPlan;
        boolean showMic = status == GeminiConnectionStatus.LIVE_VOICE_ACTIVE
            || status == GeminiConnectionStatus.CONNECTING
            || status == GeminiConnectionStatus.ERROR;
        boolean showBuildPrompt = plan != null && !plan.isApproved();
        boolean showTimers = false;
        try {
            showTimers = ZainConfig.CLIENT.showWorkstationTimers.get()
                && ClientZainCache.activeJobsSummary != null
                && !ClientZainCache.activeJobsSummary.isBlank();
        } catch (IllegalStateException ignored) {}
        boolean showHighlight = ClientZainCache.hasAreaHighlight
            && ClientZainCache.areaHighlightExpiresAtMs > System.currentTimeMillis();
        boolean showArea = ClientZainCache.hasAreaPos1 || ClientZainCache.hasAreaPos2
            || ClientZainCache.hasAreaTask || showHighlight;
        if (!showMic && !showBuildPrompt && !showTimers && !showArea) return;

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
            y += 20;
        }
        if (showTimers) {
            String timerText = "Jobs: " + ClientZainCache.activeJobsSummary;
            boolean hasReady = timerText.contains("ready");
            int chipW = Math.min(260, Math.max(120, mc.font.width(timerText) + 16));
            g.fill(x, y, x + chipW, y + 16, 0xCC0F172A);
            g.fill(x, y, x + 3, y + 16, hasReady ? 0xFF34D399 : 0xFFF59E0B);
            g.drawString(mc.font, timerText, x + 8, y + 4, hasReady ? 0xFFA7F3D0 : 0xFFFDE68A, false);
            y += 20;
        }
        if (showArea) {
            if (ClientZainCache.hasAreaPos1 || ClientZainCache.hasAreaPos2) {
                String selText;
                if (ClientZainCache.hasAreaPos1 && ClientZainCache.hasAreaPos2) {
                    var p1 = ClientZainCache.areaPos1;
                    var p2 = ClientZainCache.areaPos2;
                    int w = Math.abs(p1.getX() - p2.getX()) + 1;
                    int h = Math.abs(p1.getY() - p2.getY()) + 1;
                    int l = Math.abs(p1.getZ() - p2.getZ()) + 1;
                    long vol = (long) w * (long) h * (long) l;
                    String prefix = !ClientZainCache.activeAreaPresetName.isBlank()
                        ? (ClientZainCache.activeAreaPresetName + (ClientZainCache.activeAreaPresetProtected ? " [PROT]" : "") + ": ")
                        : "Wand: ";
                    selText = String.format("%s%dx%dx%d (%d) | (%d,%d,%d)->(%d,%d,%d)",
                        prefix, w, h, l, vol, p1.getX(), p1.getY(), p1.getZ(), p2.getX(), p2.getY(), p2.getZ());
                } else if (ClientZainCache.hasAreaPos1) {
                    var p1 = ClientZainCache.areaPos1;
                    selText = String.format("Wand P1: (%d,%d,%d) | Right-click P2", p1.getX(), p1.getY(), p1.getZ());
                } else {
                    var p2 = ClientZainCache.areaPos2;
                    selText = String.format("Wand P2: (%d,%d,%d) | Left-click P1", p2.getX(), p2.getY(), p2.getZ());
                }
                int chipW = Math.min(340, Math.max(140, mc.font.width(selText) + 16));
                int accent = ClientZainCache.activeAreaPresetProtected ? 0xFFEF4444 : 0xFF38BDF8;
                g.fill(x, y, x + chipW, y + 16, 0xCC0F172A);
                g.fill(x, y, x + 3, y + 16, accent);
                g.drawString(mc.font, selText, x + 8, y + 4, 0xFFE0F2FE, false);
                y += 19;
            }
            if (showHighlight) {
                long secs = Math.max(1L, (ClientZainCache.areaHighlightExpiresAtMs - System.currentTimeMillis() + 999L) / 1000L);
                String hlText = "Highlight: " + ClientZainCache.areaHighlightName
                    + " [" + shortDim(ClientZainCache.areaHighlightDim) + "]"
                    + (ClientZainCache.areaHighlightProtected ? " [PROT]" : "")
                    + " (" + secs + "s)";
                int chipW = Math.min(280, Math.max(140, mc.font.width(hlText) + 16));
                int hAccent = ClientZainCache.areaHighlightProtected ? 0xFFEF4444 : 0xFFFBBF24;
                g.fill(x, y, x + chipW, y + 16, 0xCC0F172A);
                g.fill(x, y, x + 3, y + 16, hAccent);
                g.drawString(mc.font, hlText, x + 8, y + 4, 0xFFFEF3C7, false);
                y += 19;
            }
            if (ClientZainCache.hasAreaTask) {
                int accent = ClientZainCache.areaHasProtectedOverlap ? 0xFFEF4444
                    : "ACTIVE".equals(ClientZainCache.areaTaskStatus) ? 0xFF34D399
                    : "PAUSED".equals(ClientZainCache.areaTaskStatus) ? 0xFFA78BFA
                    : 0xFFF59E0B;
                String extraBadges = "";
                if (ClientZainCache.areaQueueCount > 0) extraBadges += " | Q:" + ClientZainCache.areaQueueCount;
                if (ClientZainCache.areaUndoCount > 0) extraBadges += " | U:" + ClientZainCache.areaUndoCount;
                String line1 = ClientZainCache.areaTaskName + " [" + ClientZainCache.areaTaskStatus + "] "
                    + ClientZainCache.areaDoneOps + "/" + ClientZainCache.areaTotalOps + extraBadges;
                String line2 = !ClientZainCache.areaMissingSummary.isBlank()
                    ? ClientZainCache.areaMissingSummary
                    : ClientZainCache.areaRequiresConfirm
                        ? "Rm:" + ClientZainCache.areaToRemove + " Pl:" + ClientZainCache.areaToPlace + " | confirm / cancel"
                        : "Rm:" + ClientZainCache.areaToRemove + " Pl:" + ClientZainCache.areaToPlace
                            + (ClientZainCache.areaHasProtectedOverlap ? " | PROTECTED!" : "");
                int chipW = Math.min(310, Math.max(150, Math.max(mc.font.width(line1), mc.font.width(line2)) + 16));
                g.fill(x, y, x + chipW, y + 29, 0xCC0F172A);
                g.fill(x, y, x + 3, y + 29, accent);
                g.drawString(mc.font, line1, x + 8, y + 3, 0xFFF8FAFC, false);
                g.drawString(mc.font, line2, x + 8, y + 13, 0xFFCBD5E1, false);
                // Thin progress bar along bottom edge
                int barW = chipW - 10;
                float pct = ClientZainCache.areaTotalOps > 0
                    ? Mth.clamp((float) ClientZainCache.areaDoneOps / (float) ClientZainCache.areaTotalOps, 0.0F, 1.0F)
                    : 0.0F;
                g.fill(x + 6, y + 24, x + 6 + barW, y + 26, 0x55FFFFFF);
                g.fill(x + 6, y + 24, x + 6 + Math.round(barW * pct), y + 26, accent);
            } else if (ClientZainCache.areaQueueCount > 0 || ClientZainCache.areaUndoCount > 0) {
                String badge = "Wand: "
                    + (ClientZainCache.areaQueueCount > 0 ? "Q:" + ClientZainCache.areaQueueCount + " " : "")
                    + (ClientZainCache.areaUndoCount > 0 ? "Undo:" + ClientZainCache.areaUndoCount + " " : "")
                    + "(B)";
                int bw = Math.max(110, mc.font.width(badge) + 16);
                g.fill(x, y, x + bw, y + 16, 0xCC0F172A);
                g.fill(x, y, x + 3, y + 16, 0xFF38BDF8);
                g.drawString(mc.font, badge, x + 8, y + 4, 0xFFBAE6FD, false);
            }
        }
    }

    /**
     * Renders Minecraft Locator Bar-style directional dots right on top of the XP bar:
     * - Zain dot (emerald normal, gold busy, red low HP/combat, purple different dimension)
     * - Owner death waypoint dot (crimson) when recovery is pending
     * Uses live interpolated entity position when Zain is loaded locally (60 FPS smooth),
     * and falls back to the synced server coordinates when far away or unloaded.
     */
    private void renderXpLocatorBar(Minecraft mc, GuiGraphics g, float partialTick, int width, int height) {
        if (!ClientZainCache.hasZainLocation && !ClientZainCache.hasOwnerDeathPos) return;

        int barW = 182;
        int left = width / 2 - 91;
        int centerX = width / 2;
        // Vanilla XP bar sits at [height - 29 .. height - 24]
        int barCenterY = height - 27;
        String playerDim = mc.level.dimension().location().toString();

        double px = Mth.lerp(partialTick, mc.player.xo, mc.player.getX());
        double py = Mth.lerp(partialTick, mc.player.yo, mc.player.getY());
        double pz = Mth.lerp(partialTick, mc.player.zo, mc.player.getZ());
        double yawRad = Math.toRadians(mc.player.getViewYRot(partialTick));
        double fwdX = -Math.sin(yawRad);
        double fwdZ = Math.cos(yawRad);
        double rightX = -Math.cos(yawRad);
        double rightZ = -Math.sin(yawRad);

        // Draw subtle guide track only in creative (survival already has the XP bar underneath)
        if (mc.player.isCreative()) {
            g.fill(left, barCenterY - 1, left + barW, barCenterY + 2, 0x55000000);
            g.fill(left + 1, barCenterY, left + barW - 1, barCenterY + 1, 0x44FFFFFF);
        }

        // 1. Owner death waypoint dot (red) + left-side compact distance tag (avoids offhand slot!)
        if (ClientZainCache.hasOwnerDeathPos) {
            boolean sameDim = playerDim.equals(ClientZainCache.ownerDeathDimension);
            int leftMargin = mc.player.getOffhandItem().isEmpty() ? 8 : 34;
            if (sameDim) {
                double dx = ClientZainCache.ownerDeathX + 0.5 - px;
                double dy = ClientZainCache.ownerDeathY - py;
                double dz = ClientZainCache.ownerDeathZ + 0.5 - pz;
                int dist = (int) Math.round(Math.sqrt(dx * dx + dz * dz));
                drawLocatorDot(g, dx, dy, dz, fwdX, fwdZ, rightX, rightZ, centerX, left, barW, barCenterY, 0xFFFF5555, 0xFFFFD6D6, true);
                String tag = "X " + dist + "m";
                int tagW = mc.font.width(tag);
                int tx = left - tagW - leftMargin;
                int ty = barCenterY - 4;
                g.fill(tx - 3, ty - 1, tx + tagW + 3, ty + 9, 0xAA1F0D0D);
                g.fill(tx - 3, ty - 1, tx - 1, ty + 9, 0xFFFF5555);
                g.drawString(mc.font, tag, tx, ty, 0xFFFF9999, false);
            } else {
                String tag = "X " + shortDim(ClientZainCache.ownerDeathDimension);
                int tagW = mc.font.width(tag);
                int tx = left - tagW - leftMargin;
                int ty = barCenterY - 4;
                g.fill(tx - 3, ty - 1, tx + tagW + 3, ty + 9, 0xAA1F0D0D);
                g.fill(tx - 3, ty - 1, tx - 1, ty + 9, 0xFFC084FC);
                g.drawString(mc.font, tag, tx, ty, 0xFFE9D5FF, false);
            }
        }

        // 2. Zain companion dot + right-side compact distance tag
        if (ClientZainCache.hasZainLocation) {
            boolean sameDim = playerDim.equals(ClientZainCache.zainDimension);
            int dotColor = pickZainDotColor(sameDim);
            int innerColor = sameDim ? 0xFFFFFFFF : 0xFFF3E8FF;

            if (sameDim) {
                double zx = ClientZainCache.zainX;
                double zy = ClientZainCache.zainY;
                double zz = ClientZainCache.zainZ;
                if (ClientZainCache.zainEntityId >= 0) {
                    Entity local = mc.level.getEntity(ClientZainCache.zainEntityId);
                    if (local instanceof ZainEntity ze && ze.isAlive()) {
                        zx = Mth.lerp(partialTick, ze.xo, ze.getX());
                        zy = Mth.lerp(partialTick, ze.yo, ze.getY());
                        zz = Mth.lerp(partialTick, ze.zo, ze.getZ());
                    }
                }
                double dx = zx - px;
                double dy = zy - py;
                double dz = zz - pz;
                int dist = (int) Math.round(Math.sqrt(dx * dx + dz * dz));

                drawLocatorDot(g, dx, dy, dz, fwdX, fwdZ, rightX, rightZ, centerX, left, barW, barCenterY, dotColor, innerColor, false);

                String tag = "Z " + dist + "m";
                int tagW = mc.font.width(tag);
                int tx = left + barW + 7;
                int ty = barCenterY - 4;
                g.fill(tx - 3, ty - 1, tx + tagW + 3, ty + 9, 0xAA0B1320);
                g.fill(tx + tagW + 1, ty - 1, tx + tagW + 3, ty + 9, dotColor);
                g.drawString(mc.font, tag, tx, ty, 0xFFE5E7EB, false);
            } else {
                String tag = "Z " + shortDim(ClientZainCache.zainDimension);
                int tagW = mc.font.width(tag);
                int tx = left + barW + 7;
                int ty = barCenterY - 4;
                g.fill(tx - 3, ty - 1, tx + tagW + 3, ty + 9, 0xAA1B1026);
                g.fill(tx + tagW + 1, ty - 1, tx + tagW + 3, ty + 9, 0xFFC084FC);
                g.drawString(mc.font, tag, tx, ty, 0xFFE9D5FF, false);
            }
        }
    }

    private int pickZainDotColor(boolean sameDim) {
        if (!sameDim) return 0xFFC084FC; // Purple for another dimension
        float maxHp = Math.max(1.0F, ClientZainCache.maxHealth);
        if (ClientZainCache.health / maxHp < 0.35F || ClientZainCache.state == ZainState.FIGHT) {
            return 0xFFEF4444; // Red: low HP or combat
        }
        if (ClientZainCache.state == ZainState.MINE
            || ClientZainCache.state == ZainState.BUILD
            || ClientZainCache.state == ZainState.EXPLORE
            || ClientZainCache.state == ZainState.FARM) {
            return 0xFFFBBF24; // Gold: busy working
        }
        return 0xFF34D399; // Emerald: healthy & following/ready
    }

    private void drawLocatorDot(
        GuiGraphics g,
        double dx, double dy, double dz,
        double fwdX, double fwdZ, double rightX, double rightZ,
        int centerX, int left, int barW, int barCenterY,
        int outerColor, int innerColor, boolean isCross
    ) {
        double horizSq = dx * dx + dz * dz;
        double angle = 0.0;
        if (horizSq > 0.25) {
            double forwardDot = dx * fwdX + dz * fwdZ;
            double rightDot = dx * rightX + dz * rightZ;
            angle = Math.atan2(rightDot, forwardDot);
        }

        // ±60° horizontal FOV mapped across the 182px XP bar
        double halfSpan = Math.PI / 3.0;
        boolean clamped = Math.abs(angle) > halfSpan;
        double norm = Mth.clamp(angle / halfSpan, -1.0, 1.0);
        int dotX = centerX + (int) Math.round(norm * (barW * 0.5 - 4.0));
        dotX = Mth.clamp(dotX, left + 3, left + barW - 4);

        // Dark 1px border diamond/square for crisp readability on green XP fill
        int shadow = 0xEE090D16;
        if (clamped) {
            // Compact edge marker with side tick pointing the direction to turn
            g.fill(dotX - 3, barCenterY - 3, dotX + 4, barCenterY + 4, shadow);
            g.fill(dotX - 2, barCenterY - 2, dotX + 3, barCenterY + 3, outerColor);
            g.fill(dotX - 1, barCenterY - 1, dotX + 2, barCenterY + 2, innerColor);
            int tickX = angle > 0 ? dotX + 4 : dotX - 5;
            g.fill(tickX, barCenterY - 1, tickX + 1, barCenterY + 2, outerColor);
        } else if (isCross) {
            // Distinct crimson beacon for owner death waypoint
            g.fill(dotX - 3, barCenterY - 3, dotX + 4, barCenterY + 4, shadow);
            g.fill(dotX - 2, barCenterY - 2, dotX + 3, barCenterY + 3, outerColor);
            g.fill(dotX - 1, barCenterY - 1, dotX + 2, barCenterY + 2, shadow);
            g.fill(dotX, barCenterY - 2, dotX + 1, barCenterY + 3, innerColor);
            g.fill(dotX - 2, barCenterY, dotX + 3, barCenterY + 1, innerColor);
        } else {
            // Clean diamond locator dot (Minecraft Locator Bar style)
            g.fill(dotX - 1, barCenterY - 4, dotX + 2, barCenterY + 5, shadow);
            g.fill(dotX - 4, barCenterY - 1, dotX + 5, barCenterY + 2, shadow);
            g.fill(dotX - 3, barCenterY - 3, dotX + 4, barCenterY + 4, shadow);
            g.fill(dotX, barCenterY - 3, dotX + 1, barCenterY + 4, outerColor);
            g.fill(dotX - 3, barCenterY, dotX + 4, barCenterY + 1, outerColor);
            g.fill(dotX - 2, barCenterY - 2, dotX + 3, barCenterY + 3, outerColor);
            g.fill(dotX - 1, barCenterY - 1, dotX + 2, barCenterY + 2, innerColor);
        }

        // Tiny elevation chevron (▲ above / ▼ below) if > 4 blocks vertical difference
        if (dy > 4.0) {
            int ay = barCenterY - 7;
            g.fill(dotX - 1, ay + 1, dotX + 2, ay + 2, shadow);
            g.fill(dotX, ay - 1, dotX + 1, ay + 1, outerColor);
            g.fill(dotX - 1, ay, dotX + 2, ay + 1, outerColor);
        } else if (dy < -4.0) {
            int ay = barCenterY + 6;
            g.fill(dotX - 1, ay - 1, dotX + 2, ay, shadow);
            g.fill(dotX - 1, ay, dotX + 2, ay + 1, outerColor);
            g.fill(dotX, ay + 1, dotX + 1, ay + 2, outerColor);
        }
    }

    private static String shortDim(String dimId) {
        if (dimId == null) return "?";
        if (dimId.contains("nether")) return "Nether";
        if (dimId.contains("end")) return "End";
        if (dimId.contains("overworld")) return "OW";
        int colon = dimId.indexOf(':');
        return colon >= 0 && colon + 1 < dimId.length() ? dimId.substring(colon + 1) : dimId;
    }
}
