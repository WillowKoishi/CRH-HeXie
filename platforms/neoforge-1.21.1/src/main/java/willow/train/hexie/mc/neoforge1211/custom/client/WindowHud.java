package willow.train.hexie.mc.neoforge1211.custom.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.space.payload.WindowMotion.Style;

import static willow.train.hexie.mc.neoforge1211.custom.client.WindowInteractionClient.label;

/** Compact vertical travel scale, anchored at the reticle like a cab lever. */
final class WindowHud {
    private static final int BACKGROUND = 0xD019202B, TEXT = 0xFFE9F3FF, ACCENT = 0xFF80DCFF;
    private WindowHud() {}

    static void lean(Minecraft mc, GuiGraphics gui, boolean left) {
        var more = mc.options.keyLeft.getTranslatedKeyMessage();
        var less = mc.options.keyRight.getTranslatedKeyMessage();
        var line = Component.empty().append(left ? more : less).append(" ").append(label("extend"))
                .append("   ").append(left ? less : more).append(" ").append(label("retract"))
                .append("   ·   ").append(label("exit"));
        hint(mc, gui, line);
    }

    static void hover(Minecraft mc, GuiGraphics gui, WindowMotion motion, boolean lean) {
        String key = motion.inner() > 0 ? "drag" : switch (motion.style()) {
            case INWARD_TILT -> motion.reversed() ? "lift" : "tilt";
            case HALF_LIFT -> motion.reversed() ? "tilt" : "lift";
            default -> "drag";
        };
        var line = label(key).copy();
        if (lean) line.append("   ·   ").append(label("lean"));
        hint(mc, gui, line);
    }

    static void hint(Minecraft mc, GuiGraphics gui, Component text) {
        CustomToolHud.draw(mc, gui, BACKGROUND, TEXT, text);
    }

    static void slider(Minecraft mc, GuiGraphics gui, WindowMotion m, boolean outer, boolean down, float value) {
        int height = Math.min(116, gui.guiHeight() / 3);
        int top = Math.min((gui.guiHeight() - height) / 2, CustomToolHud.bottom(mc, gui) - height - 29);
        int x = gui.guiWidth() / 2 + 20;
        int end = top + height;
        int y = top + Math.round(height * (down ? value : 1 - value));
        gui.fill(x - 7, top - 7, x + 8, end + 8, BACKGROUND);
        gui.fill(x - 1, top, x + 2, end + 1, 0xFF596674);
        gui.fill(x - 1, down ? top : y, x + 2, down ? y + 1 : end + 1, ACCENT);
        for (int i = 0; i <= 4; i++) {
            int mark = top + height * i / 4;
            gui.fill(x - 4, mark, x + 5, mark + 1, 0xBBECF6FF);
        }
        gui.fill(x - 6, y - 2, x + 7, y + 3, TEXT);
        String s = m.style() == Style.INWARD_TILT ? Math.round(value * (m.reversed() ? 140 : 30)) + "°"
                : Math.round(value * 100) + "%";
        var text = Component.empty();
        if (m.style() == Style.DOUBLE_LIFT) {
            text.append(label(outer ? "outer" : "inner")).append("  ");
        }
        text.append(s);
        if (m.style() == Style.DOUBLE_LIFT) text.append("   ·   ").append(label("layer"));
        hint(mc, gui, text);
    }
}
