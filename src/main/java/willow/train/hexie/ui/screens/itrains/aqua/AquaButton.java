package willow.train.hexie.ui.screens.itrains.aqua;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/** Classic Mac OS X Aqua button widget supporting Silver Pill, Blue Primary, and Toolbar styles. */
public final class AquaButton extends Button {
    public enum Style {
        SILVER_PILL,
        BLUE_PRIMARY,
        TOOLBAR
    }

    private Style style;
    private boolean selected;

    public AquaButton(int x, int y, int w, int h, Component message, OnPress onPress, Style style) {
        super(x, y, w, h, message, onPress, DEFAULT_NARRATION);
        this.style = style;
    }

    public static AquaButton silver(int x, int y, int w, int h, Component label, OnPress onPress) {
        return new AquaButton(x, y, w, h, label, onPress, Style.SILVER_PILL);
    }

    public static AquaButton primary(int x, int y, int w, int h, Component label, OnPress onPress) {
        return new AquaButton(x, y, w, h, label, onPress, Style.BLUE_PRIMARY);
    }

    public static AquaButton toolbar(int x, int y, int w, int h, Component label, OnPress onPress) {
        return new AquaButton(x, y, w, h, label, onPress, Style.TOOLBAR);
    }

    public static AquaButton toggle(int x, int y, int w, int h, Component label, boolean activeState, OnPress onPress) {
        return new AquaButton(x, y, w, h, label, onPress, Style.SILVER_PILL).selected(activeState);
    }

    public AquaButton style(Style style) {
        this.style = style;
        return this;
    }

    public AquaButton selected(boolean selected) {
        this.selected = selected;
        return this;
    }

    public AquaButton withTooltip(@Nullable Tooltip tip) {
        setTooltip(tip);
        return this;
    }

    @Override
    protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        boolean compact = this.height <= 16 && style != Style.TOOLBAR;
        int stateCol;
        if (!this.active) {
            stateCol = 3;
        } else if (this.selected) {
            stateCol = 2;
        } else if (this.isHoveredOrFocused()) {
            stateCol = 1;
        } else {
            stateCol = 0;
        }

        if (compact) {
            int col = !this.active ? 3
                    : (style == Style.BLUE_PRIMARY || this.selected ? 2
                    : (this.isHoveredOrFocused() ? 1 : 0));
            AquaTheme.blitHorizontal3Slice(gui, getX(), getY(), width, height, col * 64, 60, 64, 16, 6);
        } else {
            int v = switch (style) {
                case SILVER_PILL -> 0;
                case BLUE_PRIMARY -> 20;
                case TOOLBAR -> 40;
            };
            int cap = style == Style.TOOLBAR ? 5 : 7;
            AquaTheme.blitHorizontal3Slice(gui, getX(), getY(), width, height, stateCol * 64, v, 64, 18, cap);
        }

        Component msg = getMessage();
        if (msg == null || msg.getString().isEmpty()) return;

        Font font = Minecraft.getInstance().font;
        boolean whiteText = (style == Style.BLUE_PRIMARY && this.active)
                || (this.selected && this.active);

        int textColor = !this.active ? AquaTheme.TEXT_DISABLED : (whiteText ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
        int maxW = Math.max(4, width - 6);
        String raw = msg.getString();
        String drawStr = AquaTheme.trimText(font, raw, maxW);
        int tx = getX() + (width - AquaTheme.textWidth(font, drawStr)) / 2;
        int ty = getY() + (height - 9) / 2;

        if (this.active) {
            if (whiteText) {
                AquaTheme.drawText(gui, font, drawStr, tx, ty - 1, 0x550B2A5A);
            } else {
                AquaTheme.drawText(gui, font, drawStr, tx, ty + 1, 0x99FFFFFF);
            }
        }
        AquaTheme.drawText(gui, font, drawStr, tx, ty, textColor);
    }
}
