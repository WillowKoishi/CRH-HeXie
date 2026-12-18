package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import willow.train.hexie.custom.paint.CrhPanelBinaryCodec.Design;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.custom.client.CrhPanelStorage.StoredEntry;

/** The roof and omni dialogs have the same controls but different previews and dimensions. */
abstract class CrhBlockSharePopup<D extends Design, E extends StoredEntry<D>> extends CrhSharePopup<D, E> {
    record Preview(int[] pixels, int fallbackColor, String dimensions) {}

    private record Button(int left, int top, int w, int h, String label, Runnable action) {
        boolean contains(double x, double y) {
            return inRect(x, y, left, top, w, h);
        }
    }

    private final String translationPrefix;
    private final String defaultName;
    private final List<Button> buttons;

    CrhBlockSharePopup(int screenW, int screenH, String initialName, Supplier<D> current,
                       Consumer<D> onImport, Runnable onClose, Supplier<List<E>> scan, String type) {
        super(screenW, screenH, initialName, current, data -> {
            if (onImport != null) onImport.accept(data);
            if (onClose != null) onClose.run();
        }, onClose, scan);
        translationPrefix = "gui.hexie.free_paint_" + type + ".share_";
        defaultName = "custom_" + type;
        buttons = List.of(
                new Button(10, 30, 98, 16, "export_file", this::exportCurrent),
                new Button(112, 30, 102, 16, "copy_code", () -> copyCode(null)),
                new Button(218, 30, 108, 16, "paste_code", this::pasteCode),
                new Button(10, 50, 104, 15, "import_ext", this::pickFile),
                new Button(118, 50, 104, 15, "open_dir", CrhPanelStorage::openPanelDirectory),
                new Button(226, 50, 100, 15, "refresh", this::refreshLibrary));
    }

    abstract Preview preview(D data);

    final String fileName(D data) {
        if (!data.name().isEmpty()) return data.name();
        return exportName.isEmpty() ? defaultName : exportName;
    }

    @Override
    final void renderContents(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        gui.fill(x - 8, y - 8, x + WIDTH + 8, y + HEIGHT + 8, 0xAA000000);
        AquaTheme.drawWindowFrame(gui, x, y, WIDTH, HEIGHT, 22, 0, 26);
        boolean closeHov = inRect(mouseX, mouseY, x + 8, y + 7, 8, 8);
        AquaTheme.drawCloseOrb(gui, x + 8, y + 7, closeHov);
        AquaTheme.drawTextCentered(gui, font, tr(translationPrefix + "title"),
                x + WIDTH / 2, y + 6, AquaTheme.TEXT_PRIMARY);

        for (Button button : buttons) {
            drawPill(gui, font, x + button.left, y + button.top, button.w, button.h,
                    tr("gui.hexie.free_paint.share_" + button.label),
                    button.contains(mouseX - x, mouseY - y), button == buttons.getFirst());
        }

        AquaTheme.drawText(gui, font, tr(translationPrefix + "library", entries.size()),
                x + 12, y + 71, AquaTheme.TEXT_HEADER_NAVY);

        int lx = x + 10, ly = y + 84, lw = WIDTH - 28, lh = VISIBLE_ROWS * ROW_H + 4;
        gui.fill(lx, ly, lx + lw, ly + lh, 0xFFF7F9FC);
        gui.renderOutline(lx, ly, lw, lh, AquaTheme.BORDER_INNER);

        if (entries.isEmpty()) {
            AquaTheme.drawTextCentered(gui, font, tr(translationPrefix + "empty"),
                    lx + lw / 2, ly + lh / 2 - 4, AquaTheme.TEXT_SECONDARY);
        } else {
            for (int i = 0; i < VISIBLE_ROWS; i++) {
                int idx = scrollRow + i;
                if (idx >= entries.size()) break;
                E entry = entries.get(idx);
                int ry = ly + 2 + i * ROW_H;
                boolean rowHov = inRect(mouseX, mouseY, lx + 2, ry, lw - 4, ROW_H - 2);
                gui.fill(lx + 2, ry, lx + lw - 2, ry + ROW_H - 2,
                        rowHov ? 0xFFE3EFFD : ((i & 1) == 0 ? 0xFFFFFFFF : 0xFFF2F5FA));

                D data = entry.data();
                Preview preview = preview(data);
                int res = data.resolution().size();
                int[] px = preview.pixels();
                if (px != null && px.length >= res * res) {
                    AquaTheme.drawPixelGrid(gui, lx + 5, ry + 2, 20, 20, px, res, res, true);
                } else {
                    gui.fill(lx + 5, ry + 2, lx + 25, ry + 22, preview.fallbackColor());
                }
                gui.renderOutline(lx + 5, ry + 2, 20, 20, 0xFF9EA6B3);
                String displayName = data.name().isEmpty() ? entry.fileName() : data.name();
                AquaTheme.drawText(gui, font, AquaTheme.trimText(font, displayName, lw - 110),
                        lx + 30, ry + 3, AquaTheme.TEXT_PRIMARY);
                String meta = res + "px · " + preview.dimensions() + " · " + entry.byteSize() + "B";
                AquaTheme.drawText(gui, font, AquaTheme.trimText(font, meta, lw - 110),
                        lx + 30, ry + 14, AquaTheme.TEXT_SECONDARY);

                int loadX = lx + lw - 66, delX = lx + lw - 24;
                drawPill(gui, font, loadX, ry + 5, 38, 14, tr("gui.hexie.free_paint_roof.load"),
                        inRect(mouseX, mouseY, loadX, ry + 5, 38, 14), true);
                drawPill(gui, font, delX, ry + 5, 18, 14, "×",
                        inRect(mouseX, mouseY, delX, ry + 5, 18, 14), false);
            }
        }

        int maxScroll = Math.max(0, entries.size() - VISIBLE_ROWS);
        AquaTheme.drawVerticalScrollbar(gui, lx + lw + 3, ly, lh, scrollRow, maxScroll, VISIBLE_ROWS, entries.size());

        if (!feedbackMsg.isEmpty()) {
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, feedbackMsg, WIDTH - 24),
                    x + 12, y + HEIGHT - 38, feedbackError ? AquaTheme.AQUA_RED : AquaTheme.AQUA_GREEN);
        }

        int closeBtnX = x + WIDTH - 66, closeBtnY = y + HEIGHT - 21;
        drawPill(gui, font, closeBtnX, closeBtnY, 56, 16, tr("gui.hexie.free_paint_roof.close"),
                inRect(mouseX, mouseY, closeBtnX, closeBtnY, 56, 16), false);
    }

    @Override
    public final boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return true;
        if (!inRect(mx, my, x, y, WIDTH, HEIGHT)
                || inRect(mx, my, x + 8, y + 7, 8, 8)
                || inRect(mx, my, x + WIDTH - 66, y + HEIGHT - 21, 56, 16)) {
            dismiss();
            return true;
        }
        for (Button control : buttons) {
            if (control.contains(mx - x, my - y)) {
                control.action().run();
                return true;
            }
        }
        int lx = x + 10, ly = y + 84, lw = WIDTH - 28;
        for (int i = 0; i < VISIBLE_ROWS && scrollRow + i < entries.size(); i++) {
            E entry = entries.get(scrollRow + i);
            int ry = ly + 2 + i * ROW_H;
            if (inRect(mx, my, lx + lw - 66, ry + 5, 38, 14)) {
                accept(entry.data());
                return true;
            }
            if (inRect(mx, my, lx + lw - 24, ry + 5, 18, 14)) {
                delete(entry);
                return true;
            }
        }
        return true;
    }

    private static void drawPill(GuiGraphics gui, Font font, int x, int y, int w, int h,
                                 String label, boolean hovered, boolean primary) {
        AquaTheme.drawCompactPill(gui, x, y, w, h, primary ? 2 : (hovered ? 1 : 0));
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, label, Math.max(4, w - 4)),
                x + w / 2f, y + (h - 8) / 2f, primary ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
    }
}
