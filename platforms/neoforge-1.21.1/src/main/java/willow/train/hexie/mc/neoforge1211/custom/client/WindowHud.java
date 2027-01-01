package willow.train.hexie.mc.neoforge1211.custom.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.mc.neoforge1211.consist.WindowLeanCamera.View;

import static willow.train.hexie.mc.neoforge1211.custom.client.WindowInteractionClient.label;

/** Compact vertical travel scale, anchored at the reticle like a cab lever. */
final class WindowHud {
    private static final int BACKGROUND = 0xD019202B, TEXT = 0xFFE9F3FF, ACCENT = 0xFF80DCFF;
    private WindowHud() {}

    static void lean(Minecraft mc, GuiGraphics gui, boolean canExtend, boolean left) {
        var line = Component.empty();
        if (canExtend) {
            line.append(mc.options.keyLeft.getTranslatedKeyMessage()).append(" ").append(label(left ? "extend" : "retract"))
                    .append("   ").append(mc.options.keyRight.getTranslatedKeyMessage()).append(" ")
                    .append(label(left ? "retract" : "extend")).append("   ·   ");
        }
        line.append(Component.translatable("hud.hexie.window.exit", mc.options.keyShift.getTranslatedKeyMessage()));
        hint(mc, gui, line);
    }

    static void hover(Minecraft mc, GuiGraphics gui, WindowMotion motion, View view) {
        if (motion.style() == Style.SEALED) {
            hint(mc, gui, label("against"));
            return;
        }
        String key = motion.inner() > 0 ? "drag" : switch (motion.style()) {
            case INWARD_TILT -> motion.reversed() ? "lift" : "tilt";
            case HALF_LIFT -> motion.reversed() ? "tilt" : "lift";
            default -> "drag";
        };
        var line = label(key).copy();
        if (view != View.NONE) line.append("   ·   ").append(label(view == View.OUTSIDE ? "lean" : "against"));
        hint(mc, gui, line);
    }

    static void hint(Minecraft mc, GuiGraphics gui, Component text) {
        CustomToolHud.draw(mc, gui, BACKGROUND, TEXT, text);
    }

    static void slider(Minecraft mc, GuiGraphics gui, WindowMotion m, boolean outer, boolean down) {
        int height = Math.min(116, gui.guiHeight() / 3);
        int top = Math.min((gui.guiHeight() - height) / 2, CustomToolHud.bottom(mc, gui) - height - 29);
        int x = gui.guiWidth() / 2 + 20;
        scale(gui, x, top, height, m.inner(), down, !outer);
        if (m.style() == Style.DOUBLE_LIFT) {
            scale(gui, x + 19, top, height, m.outer(), false, outer);
            var text = Component.empty().append(sash("inner", m.inner(), !outer)).append("   ")
                    .append(sash("outer", m.outer(), outer)).append("   ·   ").append(label("layer"));
            hint(mc, gui, text);
            return;
        }
        String s = m.style() == Style.INWARD_TILT ? Math.round(m.inner() * (m.reversed() ? 140 : 30)) + "°"
                : Math.round(m.inner() * 100) + "%";
        hint(mc, gui, Component.literal(s));
    }

    private static Component sash(String key, float value, boolean selected) {
        var text = label(key).copy().append(" " + Math.round(value * 100) + "%");
        return selected ? text.withStyle(style -> style.withColor(ACCENT & 0xFFFFFF)) : text;
    }

    private static void scale(GuiGraphics gui, int x, int top, int height, float value, boolean down, boolean active) {
        int end = top + height;
        int y = top + Math.round(height * (down ? value : 1 - value));
        gui.fill(x - 7, top - 7, x + 8, end + 8, active ? BACKGROUND : 0x9919202B);
        gui.fill(x - 1, top, x + 2, end + 1, 0xFF596674);
        gui.fill(x - 1, down ? top : y, x + 2, down ? y + 1 : end + 1, active ? ACCENT : 0xFF91A6BA);
        for (int i = 0; i <= 4; i++) {
            int mark = top + height * i / 4;
            gui.fill(x - 4, mark, x + 5, mark + 1, 0xBBECF6FF);
        }
        if (active) gui.fill(x - 6, y - 2, x + 7, y + 3, TEXT);
        else gui.fill(x - 4, y - 1, x + 5, y + 2, 0xFFB4C2D0);
    }
}
