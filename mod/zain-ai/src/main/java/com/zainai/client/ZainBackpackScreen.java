package com.zainai.client;

import com.zainai.menu.ZainBackpackMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;

/**
 * Clean chest-style Forge screen for Zain's 27-slot backpack plus 6-slot equipment sidebar
 * (Helmet, Chestplate, Leggings, Boots, Main Hand, Off Hand).
 */
public class ZainBackpackScreen extends AbstractContainerScreen<ZainBackpackMenu> {
    private static final ResourceLocation CHEST_TEXTURE =
        new ResourceLocation("minecraft", "textures/gui/container/generic_54.png");
    private static final String[] EQUIP_LABELS = { "Helm", "Body", "Legs", "Boot", "Hand", "Off" };

    public ZainBackpackScreen(ZainBackpackMenu menu, Inventory playerInv, Component title) {
        super(menu, playerInv, title);
        this.imageWidth = 228;
        this.imageHeight = 166;
        this.inventoryLabelY = this.imageHeight - 94;
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = (this.width - this.imageWidth) / 2;
        int y = (this.height - this.imageHeight) / 2;

        // Top 3 rows (Zain's 27-slot backpack)
        g.blit(CHEST_TEXTURE, x, y, 0, 0, 176, 3 * 18 + 17);
        // Bottom player inventory & hotbar
        g.blit(CHEST_TEXTURE, x, y + 3 * 18 + 17, 0, 126, 176, 95);

        // Equipment sidebar panel on right
        int sideX = x + 178;
        g.fill(sideX, y, x + this.imageWidth, y + 144, 0xEE1E293B);
        g.renderOutline(sideX, y, this.imageWidth - 178, 144, 0xFF475569);
        g.drawString(this.font, "Gear", sideX + 12, y + 6, 0xFFE2E8F0, false);

        for (int i = 0; i < EQUIP_LABELS.length; i++) {
            int sy = y + 18 + i * 20;
            g.fill(x + 181, sy - 1, x + 199, sy + 17, 0xFF0F172A);
            g.renderOutline(x + 181, sy - 1, 18, 18, 0xFF64748B);
            g.drawString(this.font, EQUIP_LABELS[i], x + 202, sy + 4, 0xFFCBD5E1, false);
        }

        // Show live backpack fullness (used/27 slots)
        int used = 0;
        for (int i = 0; i < 27; i++) {
            if (this.menu.getSlot(i).hasItem()) used++;
        }
        String slotBadge = used + "/27";
        g.drawString(this.font, slotBadge, x + 168 - this.font.width(slotBadge), y + 6, 0xFF475569, false);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g);
        super.render(g, mouseX, mouseY, partialTick);
        this.renderTooltip(g, mouseX, mouseY);
    }
}
