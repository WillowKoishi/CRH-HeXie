package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import willow.train.hexie.mc.neoforge1211.mixin.GuiOverlayAccessor;

/** Align placement, projection and operation notes below the work area and above vanilla HUD bars. */
final class CustomToolHud {
    private CustomToolHud() {}

    static int bottom(Minecraft mc, GuiGraphics gui) {
        // Match Gui.renderSelectedItemName, even after the highlighted name has faded.
        int bars = Math.max(59, Math.max(mc.gui.leftHeight, mc.gui.rightHeight));
        int nameTop = gui.guiHeight() - bars + (mc.gameMode != null && !mc.gameMode.canHurtPlayer() ? 14 : 0);
        // Gui.renderOverlayMessage draws at y = height - (bars + 9) - 4.
        if (((GuiOverlayAccessor) mc.gui).hexie$overlayMessageTime() > 0) nameTop = gui.guiHeight() - bars - 13;
        return nameTop - 4;
    }

    static void draw(Minecraft mc, GuiGraphics gui, int background, int foreground, Component... notes) {
        if (mc.options.hideGui) return;
        int available = Math.max(48, gui.guiWidth() - 28);
        var rows = new ArrayList<FormattedCharSequence>(notes.length);
        for (Component note : notes) {
            if (mc.font.width(note) <= available) rows.add(note.getVisualOrderText());
            else rows.addAll(mc.font.split(note, available));
        }
        if (rows.isEmpty()) return;
        int half = 0;
        for (var row : rows) half = Math.max(half, (mc.font.width(row) + 1) / 2 + 7);
        int center = gui.guiWidth() / 2;
        int line = mc.font.lineHeight + 3;
        int height = rows.size() * line + 5;
        int top = Math.max(2, bottom(mc, gui) - height);
        gui.fill(center - half, top, center + half, top + height, background);
        for (int i = 0; i < rows.size(); i++) {
            gui.drawCenteredString(mc.font, rows.get(i), center, top + 4 + i * line, foreground);
        }
    }
}
