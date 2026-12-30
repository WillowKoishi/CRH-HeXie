package willow.train.hexie.mc.neoforge1211.itrains.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/** A bounded, keyboard-accessible menu shared by the tools, views and object list. */
final class ProMenu {
    private record Row(Component text, Runnable action) {}
    private final List<Row> rows = new ArrayList<>();
    private static final int HEIGHT = 17;
    private final ITrainsScreen screen;
    private final int x, y, w, max;
    private int first, selection, oldX = -1, oldY = -1;

    ProMenu(ITrainsScreen screen, int left, int top) {
        this.screen = screen;
        w = Math.min(176, screen.width - 8);
        x = Mth.clamp(left, 4, screen.width - w - 4);
        y = Math.max(4, Math.min(top, screen.height - 112));
        max = Math.max(1, (screen.height - y - 10) / HEIGHT);
    }

    void add(Component text, Runnable action) { rows.add(new Row(text, action)); }

    void keepPosition(ProMenu previous) {
        first = previous.first;
        selection = previous.selection;
        scroll(0);
    }

    private int hit(double mx, double my) {
        if (mx < x || mx >= x + w || my < y + 3) return -1;
        int row = (int)((my - y - 3) / HEIGHT);
        return row >= max || first + row >= rows.size() ? -1 : first + row;
    }

    Runnable click(double mx, double my) {
        int hit = hit(mx, my);
        return hit < 0 ? null : rows.get(hit).action;
    }

    void scroll(int step) {
        first = Mth.clamp(first + step, 0, Math.max(0, rows.size() - max));
        selection = Mth.clamp(selection, first, Math.min(rows.size(), first + max) - 1);
        oldY = -1;
    }

    Runnable key(int key) {
        if (rows.isEmpty()) return null;
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) return rows.get(selection).action;
        if (key == GLFW.GLFW_KEY_DOWN || key == GLFW.GLFW_KEY_UP) {
            selection = Math.floorMod(selection + (key == GLFW.GLFW_KEY_UP ? -1 : 1), rows.size());
            first = Mth.clamp(first, Math.max(0, selection + 1 - max), selection);
        }
        return null;
    }

    void draw(GuiGraphics gui, int mx, int my) {
        int visible = Math.min(max, rows.size());
        int h = visible * HEIGHT + 6;
        gui.pose().pushPose();
        gui.pose().translate(0, 0, 380);
        gui.fill(x + 2, y + 3, x + w + 3, y + h + 3, 0x55061524);
        gui.fill(x, y, x + w, y + h, 0xfff5f8fb);
        gui.renderOutline(x, y, w, h, 0xff7b899f);
        int hover = hit(mx, my);
        if ((oldX != mx || oldY != my) && hover >= 0) selection = hover;
        oldX = mx;
        oldY = my;
        for (int n = 0; n < visible; n++) {
            int index = first + n;
            int py = y + 3 + n * HEIGHT;
            boolean active = index == selection;
            if (active) gui.fillGradient(x + 2, py, x + w - 3, py + HEIGHT, 0xff5ba8fe, 0xff2464d3);
            String name = AquaTheme.trimText(screen.font(), rows.get(index).text.getString(), w - 16);
            AquaTheme.drawText(gui, screen.font(), name, x + 7, py + 4, active ? 0xffffffff : AquaTheme.TEXT_PRIMARY);
        }
        if (rows.size() > visible) {
            int size = Math.max(6, (h - 6) * visible / rows.size());
            int py = y + 3 + first * (h - 6 - size) / (rows.size() - visible);
            gui.fill(x + w - 5, py, x + w - 2, py + size, 0xff96a7bb);
        }
        gui.pose().popPose();
    }
}
