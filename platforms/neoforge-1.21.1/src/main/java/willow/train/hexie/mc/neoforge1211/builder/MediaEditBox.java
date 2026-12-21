package willow.train.hexie.mc.neoforge1211.builder;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/** Validate whole characters even when the last one barely fits the field. */
class MediaEditBox extends EditBox {
    private char high;

    MediaEditBox(Font font, int x, int y, int width, int height, Component label) {
        super(font, x, y, width, height, label);
    }

    void limitText(int byteLimit, int unitLimit) {
        setMaxLength(unitLimit);
        setFilter(value -> value.length() <= unitLimit && MediaText.fits(value, byteLimit));
    }

    @Override
    public boolean charTyped(char c, int modifiers) {
        // KeyboardHandler delivers supplementary characters as two consecutive callbacks.
        char previous = high;
        high = 0;
        if (!canConsumeInput()) return false;
        if (Character.isHighSurrogate(c)) {
            high = c;
            return true;
        }
        if (!Character.isLowSurrogate(c)) return super.charTyped(c, modifiers);
        if (previous != 0) insertText(new String(new char[] { previous, c }));
        return true;
    }
}
