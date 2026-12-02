package willow.train.hexie.ui.screens.itrains.aqua;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/**
 * Classic Mac OS X Finder / iTunes Source-List sidebar row with optional pill count badge.
 * Pass {@code hitCount < 0} for non-counted summary / overview rows (renders an Aqua info glyph).
 */
public final class AquaSidebarRow extends Button {
    private final boolean selected;
    private final int hitCount;

    public AquaSidebarRow(int x, int y, int w, int h, Component label, int hitCount, boolean selected, OnPress onPress) {
        super(x, y, w, h, label, onPress, DEFAULT_NARRATION);
        this.hitCount = hitCount;
        this.selected = selected;
    }

    @Override
    protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        if (this.selected) {
            RenderSystem.enableBlend();
            gui.blit(AquaTheme.ATLAS, getX(), getY(), width, height, 0, 142, 128, 20, AquaTheme.TEX_W, AquaTheme.TEX_H);
            RenderSystem.disableBlend();
        } else if (this.isHoveredOrFocused()) {
            RenderSystem.enableBlend();
            gui.blit(AquaTheme.ATLAS, getX(), getY(), width, height, 132, 142, 64, 20, AquaTheme.TEX_W, AquaTheme.TEX_H);
            RenderSystem.disableBlend();
        }

        Font font = Minecraft.getInstance().font;
        int badgeX;
        if (hitCount >= 0) {
            String badge = Integer.toString(hitCount);
            int badgeTextW = AquaTheme.textWidth(font, badge);
            int badgeW = Math.max(14, badgeTextW + 6);
            int badgeH = 11;
            badgeX = getX() + width - badgeW - 3;
            int badgeY = getY() + (height - badgeH) / 2;

            int badgeBg = this.selected ? 0xE6FFFFFF : 0xFF8EA1BC;
            int badgeFg = this.selected ? 0xFF286AC2 : 0xFFFFFFFF;
            gui.fill(badgeX + 1, badgeY, badgeX + badgeW - 1, badgeY + badgeH, badgeBg);
            gui.fill(badgeX, badgeY + 1, badgeX + badgeW, badgeY + badgeH - 1, badgeBg);
            AquaTheme.drawText(gui, font, badge, badgeX + (badgeW - badgeTextW) / 2f, badgeY + 1.5f, badgeFg);
        } else {
            // Overview row: subtle Aqua "i" badge on the right
            int badgeW = 13;
            int badgeH = 11;
            badgeX = getX() + width - badgeW - 3;
            int badgeY = getY() + (height - badgeH) / 2;
            int badgeBg = this.selected ? 0xE6FFFFFF : 0xFF5A8AC8;
            int badgeFg = this.selected ? 0xFF286AC2 : 0xFFFFFFFF;
            gui.fill(badgeX + 1, badgeY, badgeX + badgeW - 1, badgeY + badgeH, badgeBg);
            gui.fill(badgeX, badgeY + 1, badgeX + badgeW, badgeY + badgeH - 1, badgeBg);
            AquaTheme.drawTextCentered(gui, font, "i", badgeX + badgeW / 2, badgeY + 1.5f, badgeFg);
        }

        int textX = getX() + 4;
        int maxLabelW = Math.max(8, badgeX - textX - 3);
        String labelStr = AquaTheme.trimText(font, getMessage().getString(), maxLabelW);
        int ty = getY() + (height - 9) / 2;
        if (this.selected) {
            AquaTheme.drawText(gui, font, labelStr, textX, ty + 1, 0x550C2B5C);
            AquaTheme.drawText(gui, font, labelStr, textX, ty, 0xFFFFFFFF);
        } else {
            AquaTheme.drawText(gui, font, labelStr, textX, ty, AquaTheme.TEXT_PRIMARY);
        }
    }
}
