package willow.train.hexie.mc.neoforge1211.custom.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import willow.train.hexie.custom.paint.CrhPanelBinaryCodec.PanelData;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.custom.client.CrhPanelStorage.SaveOutcome;

public final class CrhPanelSharePopup extends CrhSharePopup<PanelData, CrhPanelStorage.StoredPanelEntry> {
    public CrhPanelSharePopup(int screenW, int screenH,
                              String initialExportName,
                              Supplier<PanelData> currentPanelSupplier,
                              Consumer<PanelData> onImportPanel,
                              Runnable onClose) {
        super(screenW, screenH, initialExportName, currentPanelSupplier, onImportPanel, onClose,
                CrhPanelStorage::scanLibrary);
    }

    @Override
    PanelData readFile(Path path) throws IOException {
        return CrhPanelStorage.loadFromFile(path).panel();
    }

    @Override
    PanelData readCode(String code) throws IOException {
        return CrhPanelStorage.importPanelShareCode(code).panel();
    }

    @Override
    String writeCode(PanelData data) throws IOException {
        return CrhPanelStorage.exportPanelShareCode(exportName.isBlank() ? data : data.withName(exportName.trim()));
    }

    @Override
    SaveOutcome writeFile(PanelData data) throws IOException {
        String name = exportName.isBlank() ? data.name() : exportName.trim();
        if (name.isBlank()) name = tr("gui.hexie.free_paint.default_preset_name");
        return CrhPanelStorage.saveToLibrary(data.withName(name), name);
    }

    @Override
    String exportedMessage(SaveOutcome out) {
        return tr("gui.hexie.free_paint.share_exported_ok", out.file().getFileName().toString(),
                CrhPanelStorage.formatBytes(out.byteSize()), CrhPanelStorage.formatCodecSummary(out.chosenCodecs()));
    }

    @Override
    String copiedMessage(String code) {
        int bytes = CrhPanelStorage.shareCodeBinarySize(code);
        return tr("gui.hexie.free_paint.share_code_copied", CrhPanelStorage.formatBytes(bytes), code.length());
    }

    @Override
    void renderContents(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        // Backdrop scrim & Aqua dialog frame
        gui.fill(x - 8, y - 8, x + WIDTH + 8, y + HEIGHT + 8, 0xAA000000);
        gui.fill(x, y, x + WIDTH, y + HEIGHT, AquaTheme.WINDOW_BG_A);
        gui.fillGradient(x, y, x + WIDTH, y + 20, AquaTheme.TITLEBAR_TOP, AquaTheme.TITLEBAR_BOT);
        gui.renderOutline(x, y, WIDTH, HEIGHT, AquaTheme.BORDER_OUTER);

        AquaTheme.drawText(gui, font,
                AquaTheme.trimText(font, tr("gui.hexie.free_paint.share_title"), WIDTH - 32),
                x + 8, y + 6, AquaTheme.TEXT_PRIMARY);

        // Close [X] button
        int closeX = x + WIDTH - 18, closeY = y + 3;
        boolean closeHov = inRect(mouseX, mouseY, closeX, closeY, 14, 14);
        gui.fill(closeX, closeY, closeX + 14, closeY + 14, closeHov ? 0xFFE05A5A : 0xFFCBD2DC);
        gui.renderOutline(closeX, closeY, 14, 14, AquaTheme.BORDER_OUTER);
        AquaTheme.drawTextCentered(gui, font, "X", closeX + 7, closeY + 3,
                closeHov ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);

        // --- Section 1: Export current panel ---
        int sx = x + 8, sy = y + 25, sw = WIDTH - 16;
        gui.fill(sx, sy, sx + sw, sy + 46, AquaTheme.SIDEBAR_BG);
        gui.renderOutline(sx, sy, sw, 46, AquaTheme.BORDER_INNER);

        int nameX = sx + 6, nameY = sy + 5, nameW = 196, nameH = 16;
        gui.fill(nameX, nameY, nameX + nameW, nameY + nameH, 0xFFFFFFFF);
        gui.renderOutline(nameX, nameY, nameW, nameH, AquaTheme.BORDER_INNER);
        String nameDisp = exportName.isEmpty()
                ? tr("gui.hexie.free_paint.share_name_hint")
                : exportName + "_";
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, nameDisp, nameW - 8),
                nameX + 4, nameY + 4, exportName.isEmpty() ? AquaTheme.TEXT_DISABLED : AquaTheme.TEXT_PRIMARY);

        drawBtn(gui, font, nameX + nameW + 6, nameY, 106, 16,
                tr("gui.hexie.free_paint.share_export_file"), mouseX, mouseY, true);

        int actY = sy + 25;
        drawBtn(gui, font, sx + 6, actY, 100, 16,
                tr("gui.hexie.free_paint.share_copy_code"), mouseX, mouseY, false);
        drawBtn(gui, font, sx + 110, actY, 100, 16,
                tr("gui.hexie.free_paint.share_paste_code"), mouseX, mouseY, false);
        drawBtn(gui, font, sx + 214, actY, 100, 16,
                tr("gui.hexie.free_paint.share_open_dir"), mouseX, mouseY, false);

        // --- Section 2: Local .minecraft/CRHpanel library ---
        int listHeaderY = sy + 52;
        AquaTheme.drawText(gui, font,
                tr("gui.hexie.free_paint.share_library_header", entries.size()),
                sx, listHeaderY + 2, AquaTheme.TEXT_HEADER_NAVY);
        drawBtn(gui, font, x + WIDTH - 156, listHeaderY - 1, 74, 14,
                tr("gui.hexie.free_paint.share_import_ext"), mouseX, mouseY, false);
        drawBtn(gui, font, x + WIDTH - 78, listHeaderY - 1, 70, 14,
                tr("gui.hexie.free_paint.share_refresh"), mouseX, mouseY, false);

        int lx = sx, ly = listHeaderY + 16, lw = sw, lh = VISIBLE_ROWS * (ROW_H + 2) + 4;
        gui.fill(lx, ly, lx + lw, ly + lh, 0xFFECEFF4);
        gui.renderOutline(lx, ly, lw, lh, AquaTheme.BORDER_INNER);

        if (entries.isEmpty()) {
            AquaTheme.drawTextCentered(gui, font, tr("gui.hexie.free_paint.share_empty"),
                    lx + lw / 2, ly + lh / 2 - 4, AquaTheme.TEXT_DISABLED);
        } else {
            for (int i = 0; i < VISIBLE_ROWS; i++) {
                int idx = scrollRow + i;
                if (idx >= entries.size()) break;
                CrhPanelStorage.StoredPanelEntry e = entries.get(idx);
                int ry = ly + 3 + i * (ROW_H + 2);
                int rowW = lw - 6;
                int rx = lx + 3;
                int delX = rx + rowW - 18;
                int codeX = rx + rowW - 56;
                boolean rowHov = inRect(mouseX, mouseY, rx, ry, rowW - 60, ROW_H);

                gui.fill(rx, ry, rx + rowW, ry + ROW_H, rowHov ? 0xFFD9EAFF : 0xFFF7F9FC);
                gui.renderOutline(rx, ry, rowW, ROW_H, rowHov ? AquaTheme.AQUA_BLUE : AquaTheme.BORDER_INNER);

                // Thumbnail preview (20x20 via pure GuiGraphics pixel grid)
                int tx = rx + 4, ty = ry + 3;
                gui.fill(tx, ty, tx + 20, ty + 20, 0xFF000000 | e.panel().edgeColorRgb());
                int[] front = e.panel().facePixels().get(PaintFace.FRONT);
                int sz = e.panel().resolution().size();
                if (front != null && front.length >= sz * sz) {
                    AquaTheme.drawPixelGrid(gui, tx, ty, 20, 20, front, sz, sz, true);
                }
                gui.renderOutline(tx, ty, 20, 20, AquaTheme.BORDER_OUTER);

                String dispName = e.panel().name().isEmpty() ? e.fileName() : e.panel().name();
                String typeTag = tr(e.panel().panelType().displayKey());
                AquaTheme.drawText(gui, font, AquaTheme.trimText(font, dispName, rowW - 92),
                        rx + 28, ry + 3, AquaTheme.TEXT_PRIMARY);
                String meta = typeTag + " · " + sz + "px T:"
                        + PaintLimits.formatTenth(e.panel().thickness())
                        + " O:" + PaintLimits.formatSignedTenth(e.panel().depthOffset())
                        + " · " + CrhPanelStorage.formatBytes(e.byteSize())
                        + " · " + CrhPanelStorage.formatCodecSummary(e.codecs());
                AquaTheme.drawText(gui, font, AquaTheme.trimText(font, meta, rowW - 92),
                        rx + 28, ry + 14, AquaTheme.TEXT_SECONDARY);

                drawBtn(gui, font, codeX, ry + 5, 34, 16,
                        tr("gui.hexie.free_paint.share_code_short"), mouseX, mouseY, false);

                boolean delHov = inRect(mouseX, mouseY, delX, ry + 5, 14, 16);
                gui.fill(delX, ry + 5, delX + 14, ry + 21, delHov ? 0xFFD94A4A : 0xFFD4DBE5);
                AquaTheme.drawTextCentered(gui, font, "x", delX + 7, ry + 9,
                        delHov ? 0xFFFFFFFF : AquaTheme.TEXT_SECONDARY);
            }
        }

        // Footer feedback line
        int fy = y + HEIGHT - 20;
        gui.fill(x + 1, fy - 2, x + WIDTH - 1, y + HEIGHT - 1, AquaTheme.FOOTER_TOP);
        String footer = !feedbackMsg.isEmpty()
                ? feedbackMsg
                : tr("gui.hexie.free_paint.share_footer_hint");
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, footer, WIDTH - 16),
                x + 8, fy + 4, feedbackError ? 0xFFB02A2A : AquaTheme.TEXT_HEADER_NAVY);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return true;
        int closeX = x + WIDTH - 18, closeY = y + 3;
        if (inRect(mx, my, closeX, closeY, 14, 14) || mx < x || mx > x + WIDTH || my < y || my > y + HEIGHT) {
            dismiss();
            return true;
        }

        int sx = x + 8, sy = y + 25, sw = WIDTH - 16;
        int nameX = sx + 6, nameY = sy + 5, nameW = 196;

        if (inRect(mx, my, nameX + nameW + 6, nameY, 106, 16)) {
            exportCurrent();
            return true;
        }

        int actY = sy + 25;
        if (inRect(mx, my, sx + 6, actY, 100, 16)) {
            copyCode(null);
            return true;
        }
        if (inRect(mx, my, sx + 110, actY, 100, 16)) {
            pasteCode();
            return true;
        }
        if (inRect(mx, my, sx + 214, actY, 100, 16)) {
            CrhPanelStorage.openPanelDirectory();
            setFeedback(tr("gui.hexie.free_paint.share_dir_opened",
                    CrhPanelStorage.panelDirectory().toAbsolutePath().toString()), false);
            return true;
        }

        int listHeaderY = sy + 52;
        if (inRect(mx, my, x + WIDTH - 156, listHeaderY - 1, 74, 14)) {
            pickFile();
            return true;
        }
        if (inRect(mx, my, x + WIDTH - 78, listHeaderY - 1, 70, 14)) {
            refreshLibrary();
            setFeedback(tr("gui.hexie.free_paint.share_refreshed", entries.size()), false);
            return true;
        }

        int lx = sx, ly = listHeaderY + 16, lw = sw;
        for (int i = 0; i < VISIBLE_ROWS; i++) {
            int idx = scrollRow + i;
            if (idx >= entries.size()) break;
            CrhPanelStorage.StoredPanelEntry e = entries.get(idx);
            int ry = ly + 3 + i * (ROW_H + 2);
            int rowW = lw - 6;
            int rx = lx + 3;
            int delX = rx + rowW - 18;
            int codeX = rx + rowW - 56;

            if (inRect(mx, my, delX, ry + 5, 14, 16)) {
                delete(e);
                return true;
            }
            if (inRect(mx, my, codeX, ry + 5, 34, 16)) {
                copyCode(e.file());
                return true;
            }
            if (inRect(mx, my, rx, ry, rowW - 60, ROW_H)) {
                accept(e.panel());
                return true;
            }
        }
        return true;
    }

    @Override
    public boolean charTyped(char codePoint) {
        if (codePoint >= 32 && exportName.length() < 32) {
            exportName += codePoint;
        }
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode) {
        if (keyCode == 256) {
            dismiss();
            return true;
        }
        if (keyCode == 259 && !exportName.isEmpty()) {
            exportName = exportName.substring(0, exportName.length() - 1);
            return true;
        }
        if (keyCode == 257 || keyCode == 335) {
            exportCurrent();
            return true;
        }
        return true;
    }

    private static void drawBtn(GuiGraphics gui, Font font, int bx, int by, int bw, int bh,
                                String label, int mx, int my, boolean primary) {
        boolean hov = inRect(mx, my, bx, by, bw, bh);
        int top = primary ? (hov ? 0xFF4CA2FF : 0xFF348CF2) : (hov ? 0xFFE6EDF6 : 0xFFECEFF4);
        int bot = primary ? (hov ? 0xFF287EE0 : 0xFF1E6ED0) : (hov ? 0xFFCFD8E6 : 0xFFD4DBE5);
        gui.fillGradient(bx, by, bx + bw, by + bh, top, bot);
        gui.renderOutline(bx, by, bw, bh, primary ? 0xFF1A56A6 : AquaTheme.BORDER_OUTER);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, label, bw - 4),
                bx + bw / 2, by + (bh - 8) / 2, primary ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
    }
}
