package willow.train.hexie.ui.screens.itrains.aqua;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/** Glossy Mac OS X Aqua integer slider with recessed groove, sky-blue progress bar, and crystal orb knob. */
public final class AquaIntSlider extends AbstractSliderButton {
    private final int min;
    private final int max;
    private final IntFunction<Component> labelFormatter;
    private final IntConsumer onChange;
    private int currentValue;

    public AquaIntSlider(int x, int y, int width, int height, int min, int max, int initial,
            IntFunction<Component> labelFormatter, IntConsumer onChange) {
        super(x, y, width, height, Component.empty(),
                max > min ? (double) (Mth.clamp(initial, min, max) - min) / (double) (max - min) : 0.0);
        this.min = min;
        this.max = max;
        this.labelFormatter = labelFormatter;
        this.onChange = onChange;
        this.currentValue = Mth.clamp(initial, min, max);
        updateMessage();
    }

    public void setIntValue(int val) {
        int clamped = Mth.clamp(val, min, max);
        this.currentValue = clamped;
        this.value = max > min ? (double) (clamped - min) / (double) (max - min) : 0.0;
        updateMessage();
    }

    @Override
    protected void updateMessage() {
        setMessage(labelFormatter.apply(currentValue));
    }

    @Override
    protected void applyValue() {
        int next = min + (int) Math.round(this.value * (max - min));
        next = Mth.clamp(next, min, max);
        if (next != currentValue) {
            currentValue = next;
            updateMessage();
            onChange.accept(currentValue);
        } else {
            updateMessage();
        }
    }

    @Override
    public void onRelease(double mouseX, double mouseY) {
        super.onRelease(mouseX, mouseY);
        if (max > min) {
            this.value = (double) (currentValue - min) / (double) (max - min);
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 263 || keyCode == 262) {
            int delta = keyCode == 263 ? -1 : 1;
            int next = Mth.clamp(currentValue + delta, min, max);
            if (next != currentValue) {
                setIntValue(next);
                onChange.accept(currentValue);
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        int trackY = getY() + (height - 8) / 2;
        AquaTheme.blitHorizontal3Slice(gui, getX(), trackY, width, 8, 0, 104, 64, 8, 4);

        int thumbSize = 14;
        int travel = Math.max(0, width - thumbSize);
        int thumbX = getX() + (int) Math.round(this.value * travel);
        int fillW = Math.min(width, (thumbX - getX()) + thumbSize / 2 + 2);
        if (fillW >= 6) {
            AquaTheme.blitHorizontal3Slice(gui, getX(), trackY, fillW, 8, 64, 104, 64, 8, 4);
        }

        int thumbY = getY() + (height - thumbSize) / 2;
        RenderSystem.enableBlend();
        gui.blit(AquaTheme.ATLAS, thumbX, thumbY, this.isHoveredOrFocused() ? 148 : 132, 101,
                thumbSize, thumbSize, AquaTheme.TEX_W, AquaTheme.TEX_H);
        RenderSystem.disableBlend();

        Font font = Minecraft.getInstance().font;
        String text = getMessage().getString();
        int tw = AquaTheme.textWidth(font, text);
        int pillW = Math.min(width - 4, tw + 8);
        int px = getX() + (width - pillW) / 2;
        int py = getY() + (height - 11) / 2;
        gui.fill(px + 1, py, px + pillW - 1, py + 11, 0xD8FFFFFF);
        gui.fill(px, py + 1, px + pillW, py + 10, 0xD8FFFFFF);
        gui.renderOutline(px, py, pillW, 11, 0x887C94B4);
        String clipped = AquaTheme.trimText(font, text, pillW - 4);
        AquaTheme.drawText(gui, font, clipped, px + (pillW - AquaTheme.textWidth(font, clipped)) / 2f,
                py + 1.5f, AquaTheme.TEXT_PRIMARY);
    }
}
