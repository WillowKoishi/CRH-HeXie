package willow.train.hexie.ui.screens.itrains.aqua;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import willow.train.hexie.ui.hud.HudFonts;

/** Crisp white recessed Mac OS X Aqua text field with glowing blue focus halo and Heiti font support. */
public final class AquaEditBox extends EditBox {
    public AquaEditBox(Font fallbackFont, int x, int y, int w, int h, Component message) {
        super(HudFonts.heitiOrFallback(fallbackFont), x, y, w, h, message);
        setBordered(false);
        setTextShadow(false);
        setTextColor(AquaTheme.TEXT_PRIMARY);
        setTextColorUneditable(AquaTheme.TEXT_DISABLED);
    }

    @Override
    public void setValue(String value) {
        HudFonts.primeHeiti(value);
        super.setValue(value);
    }

    @Override
    public void insertText(String text) {
        HudFonts.primeHeiti(text);
        super.insertText(text);
    }

    @Override
    public void setHint(Component hint) {
        if (hint != null) {
            HudFonts.primeHeiti(hint.getString());
        }
        super.setHint(hint);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        HudFonts.primeHeiti(codePoint);
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public int getInnerWidth() {
        return Math.max(8, this.width - 8);
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        super.onClick(mouseX - 4.0, mouseY);
    }

    @Override
    public void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        if (!isVisible()) return;
        HudFonts.primeHeiti(getValue());
        int u = !this.active ? 128 : (this.isFocused() ? 64 : 0);
        AquaTheme.blitNineSlice(gui, getX(), getY(), width, height, u, 120, 64, 18, 4, 4);

        float padY = Math.max(2.0f, (height - 9.0f) / 2.0f) + HudFonts.heitiYOffset();
        gui.pose().pushPose();
        gui.pose().translate(4.0f, padY, 0.0f);
        super.renderWidget(gui, mouseX, mouseY, partialTick);
        gui.pose().popPose();
    }
}
