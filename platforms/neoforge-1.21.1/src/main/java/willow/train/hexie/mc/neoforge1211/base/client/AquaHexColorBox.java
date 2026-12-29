package willow.train.hexie.mc.neoforge1211.base.client;

import java.util.function.IntConsumer;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Editable RGB field and its adjacent paste button. Incomplete edits keep the last valid preview. */
public final class AquaHexColorBox extends AquaEditBox {
    private static final int BUTTON_WIDTH = 16;
    private static final Component PASTE = Component.translatable("gui.hexie.itrains.paste_color");
    private final Button pasteButton;
    private long invalidPasteUntil;
    private int rgb;

    public AquaHexColorBox(Font font, int x, int y, int totalWidth, int height, int initial, IntConsumer onChange) {
        super(font, x, y, totalWidth - BUTTON_WIDTH - 2, height, Component.literal("#RRGGBB"));
        setMaxLength(8);
        setFilter(HexColorInput::editable);
        setRgb(initial);
        setResponder(value -> HexColorInput.parse(value).ifPresent(next -> {
            if (next != rgb) {
                rgb = next;
                onChange.accept(next);
            }
        }));
        pasteButton = new Button(Button.builder(PASTE, button -> pasteColor())
                .bounds(x + totalWidth - BUTTON_WIDTH, y, BUTTON_WIDTH, height)) {
            @Override
            public void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
                AquaTheme.drawCompactPill(gui, getX(), getY(), getWidth(), getHeight(), isHoveredOrFocused() ? 1 : 0);
                int left = getX() + 4, top = getY() + (getHeight() - 10) / 2;
                int ink = Util.getMillis() < invalidPasteUntil ? AquaTheme.AQUA_RED : AquaTheme.TEXT_PRIMARY;
                gui.renderOutline(left, top + 1, 8, 9, ink);
                gui.fill(left + 2, top, left + 6, top + 3, ink);
                gui.hLine(left + 2, left + 5, top + 5, ink);
                gui.hLine(left + 2, left + 4, top + 7, ink);
            }
        };
        pasteButton.setTooltip(Tooltip.create(PASTE));
    }

    public Button pasteButton() { return pasteButton; }

    public int rgb() { return rgb; }

    public void setRgb(int color) {
        rgb = color & 0xFFFFFF;
        setValue(HexColorInput.format(rgb));
    }

    private void pasteColor() {
        var value = HexColorInput.extract(Minecraft.getInstance().keyboardHandler.getClipboard());
        if (value.isEmpty()) {
            invalidPasteUntil = Util.getMillis() + 1200;
            return;
        }
        invalidPasteUntil = 0;
        setValue(HexColorInput.format(value.getAsInt()));
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        if (isFocused()) {
            super.onClick(mouseX, mouseY);
        } else {
            moveCursorToEnd(false);
            setHighlightPos(0);
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (canConsumeInput() && Screen.isPaste(keyCode)) {
            pasteColor();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }
}
