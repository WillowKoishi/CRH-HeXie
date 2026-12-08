package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import willow.train.hexie.custom.paint.CrhPanelBinaryCodec;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/**
 * Thin NeoForge 1.21.1 Mac OS X Aqua modal popup for sharing &amp; importing {@code .crhpanel} roof files
 * ({@code PTYP = ROOF_PANEL}) stored in {@code .minecraft/CRHpanel/} and clipboard {@code CRHP1:...} share codes.
 *
 * <p>Renders 20x20 roof thumbnails strictly via {@link AquaTheme#drawPixelGrid} (ZERO {@code DynamicTexture})
 * and delegates all scanning, saving, deleting, and share-code codec operations to {@link CrhPanelStorage}
 * ({@code :core} {@code CrhPanelLibraryService}).</p>
 */
public final class CrhRoofSharePopup implements AutoCloseable {
    private static final int VISIBLE_ROWS = 5;
    private static final int ROW_H = 26;

    private final int x, y, width, height;
    private final Supplier<CrhPanelBinaryCodec.RoofData> currentRoofSupplier;
    private final Consumer<CrhPanelBinaryCodec.RoofData> onImportRoof;
    private final Runnable onClose;

    private final String exportName;
    private List<CrhPanelStorage.StoredRoofEntry> entries = List.of();
    private int scrollRow = 0;
    private String feedbackMsg = "";
    private boolean feedbackError = false;

    public CrhRoofSharePopup(int screenW, int screenH,
                             String initialExportName,
                             Supplier<CrhPanelBinaryCodec.RoofData> currentRoofSupplier,
                             Consumer<CrhPanelBinaryCodec.RoofData> onImportRoof,
                             Runnable onClose) {
        this.width = 336;
        this.height = 270;
        this.x = Math.max(4, (screenW - width) / 2);
        this.y = Math.max(4, (screenH - height) / 2);
        this.exportName = initialExportName != null ? initialExportName.trim() : "";
        this.currentRoofSupplier = currentRoofSupplier;
        this.onImportRoof = onImportRoof;
        this.onClose = onClose;
        refreshLibrary();
    }

    private void refreshLibrary() {
        this.entries = CrhPanelStorage.scanRoofLibrary();
        int maxScroll = Math.max(0, entries.size() - VISIBLE_ROWS);
        this.scrollRow = Math.max(0, Math.min(scrollRow, maxScroll));
    }

    private void setFeedback(String msg, boolean error) {
        this.feedbackMsg = msg != null ? msg : "";
        this.feedbackError = error;
    }

    public void render(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        gui.flush();
        gui.pose().pushPose();
        gui.pose().translate(0.0f, 0.0f, 600.0f);

        gui.fill(x - 8, y - 8, x + width + 8, y + height + 8, 0xAA000000);
        AquaTheme.drawWindowFrame(gui, x, y, width, height, 22, 0, 26);
        boolean closeHov = inRect(mouseX, mouseY, x + 8, y + 7, 8, 8);
        AquaTheme.drawCloseOrb(gui, x + 8, y + 7, closeHov);
        AquaTheme.drawTextCentered(gui, font, tr("gui.hexie.free_paint_roof.share_title"),
                x + width / 2, y + 6, AquaTheme.TEXT_PRIMARY);

        // Top action buttons
        int bx = x + 10, by = y + 30;
        drawPill(gui, font, bx, by, 98, 16, tr("gui.hexie.free_paint.share_export_file"),
                inRect(mouseX, mouseY, bx, by, 98, 16), true);
        drawPill(gui, font, bx + 102, by, 102, 16, tr("gui.hexie.free_paint.share_copy_code"),
                inRect(mouseX, mouseY, bx + 102, by, 102, 16), false);
        drawPill(gui, font, bx + 208, by, 108, 16, tr("gui.hexie.free_paint.share_paste_code"),
                inRect(mouseX, mouseY, bx + 208, by, 108, 16), false);

        int bx2 = x + 10, by2 = y + 50;
        drawPill(gui, font, bx2, by2, 104, 15, tr("gui.hexie.free_paint.share_import_ext"),
                inRect(mouseX, mouseY, bx2, by2, 104, 15), false);
        drawPill(gui, font, bx2 + 108, by2, 104, 15, tr("gui.hexie.free_paint.share_open_dir"),
                inRect(mouseX, mouseY, bx2 + 108, by2, 104, 15), false);
        drawPill(gui, font, bx2 + 216, by2, 100, 15, tr("gui.hexie.free_paint.share_refresh"),
                inRect(mouseX, mouseY, bx2 + 216, by2, 100, 15), false);

        // Library header
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.share_library", entries.size()),
                x + 12, y + 71, AquaTheme.TEXT_HEADER_NAVY);

        int lx = x + 10, ly = y + 84, lw = width - 28, lh = VISIBLE_ROWS * ROW_H + 4;
        gui.fill(lx, ly, lx + lw, ly + lh, 0xFFF7F9FC);
        gui.renderOutline(lx, ly, lw, lh, AquaTheme.BORDER_INNER);

        if (entries.isEmpty()) {
            AquaTheme.drawTextCentered(gui, font, tr("gui.hexie.free_paint_roof.share_empty"),
                    lx + lw / 2, ly + lh / 2 - 4, AquaTheme.TEXT_SECONDARY);
        } else {
            for (int i = 0; i < VISIBLE_ROWS; i++) {
                int idx = scrollRow + i;
                if (idx >= entries.size()) break;
                CrhPanelStorage.StoredRoofEntry entry = entries.get(idx);
                int ry = ly + 2 + i * ROW_H;
                boolean rowHov = inRect(mouseX, mouseY, lx + 2, ry, lw - 4, ROW_H - 2);
                gui.fill(lx + 2, ry, lx + lw - 2, ry + ROW_H - 2,
                        rowHov ? 0xFFE3EFFD : ((i & 1) == 0 ? 0xFFFFFFFF : 0xFFF2F5FA));

                int res = entry.roof().resolution().size();
                int[] px = entry.roof().slotPixels().get(RoofPaintSlot.CROWN_SIDE);
                if (px == null) px = entry.roof().slotPixels().get(RoofPaintSlot.WALL_OUTER);
                if (px != null && px.length >= res * res) {
                    AquaTheme.drawPixelGrid(gui, lx + 5, ry + 2, 20, 20, px, res, res, true);
                } else {
                    gui.fill(lx + 5, ry + 2, lx + 25, ry + 22, 0xFF7B808A);
                }
                gui.renderOutline(lx + 5, ry + 2, 20, 20, 0xFF9EA6B3);

                String displayName = entry.roof().name().isEmpty() ? entry.fileName() : entry.roof().name();
                AquaTheme.drawText(gui, font, AquaTheme.trimText(font, displayName, lw - 110),
                        lx + 30, ry + 3, AquaTheme.TEXT_PRIMARY);
                String meta = res + "px · H" + PaintLimits.formatTenth(entry.roof().wallHeight())
                        + " · " + entry.byteSize() + "B";
                AquaTheme.drawText(gui, font, meta, lx + 30, ry + 14, AquaTheme.TEXT_SECONDARY);

                int loadX = lx + lw - 66, delX = lx + lw - 24;
                drawPill(gui, font, loadX, ry + 5, 38, 14, tr("gui.hexie.free_paint_roof.load"),
                        inRect(mouseX, mouseY, loadX, ry + 5, 38, 14), true);
                drawPill(gui, font, delX, ry + 5, 18, 14, "×",
                        inRect(mouseX, mouseY, delX, ry + 5, 18, 14), false);
            }
        }

        int maxScroll = Math.max(0, entries.size() - VISIBLE_ROWS);
        AquaTheme.drawVerticalScrollbar(gui, lx + lw + 3, ly, lh, scrollRow, maxScroll, VISIBLE_ROWS, entries.size());

        // Feedback line
        if (!feedbackMsg.isEmpty()) {
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, feedbackMsg, width - 24),
                    x + 12, y + height - 38, feedbackError ? AquaTheme.AQUA_RED : AquaTheme.AQUA_GREEN);
        }

        // Footer close button
        int closeBtnX = x + width - 66, closeBtnY = y + height - 21;
        drawPill(gui, font, closeBtnX, closeBtnY, 56, 16, tr("gui.hexie.free_paint_roof.close"),
                inRect(mouseX, mouseY, closeBtnX, closeBtnY, 56, 16), false);

        gui.flush();
        gui.pose().popPose();
    }

    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return true;
        if (!inRect(mx, my, x, y, width, height)
                || inRect(mx, my, x + 8, y + 7, 8, 8)
                || inRect(mx, my, x + width - 66, y + height - 21, 56, 16)) {
            close();
            if (onClose != null) onClose.run();
            return true;
        }
        int bx = x + 10, by = y + 30;
        if (inRect(mx, my, bx, by, 98, 16)) {
            doExportFile();
            return true;
        }
        if (inRect(mx, my, bx + 102, by, 102, 16)) {
            doCopyShareCode();
            return true;
        }
        if (inRect(mx, my, bx + 208, by, 108, 16)) {
            doPasteShareCode();
            return true;
        }

        int bx2 = x + 10, by2 = y + 50;
        if (inRect(mx, my, bx2, by2, 104, 15)) {
            CrhPanelStorage.openExternalPanelPickerAsync(path -> {
                try {
                    var res = CrhPanelStorage.loadRoofFromFile(path);
                    close();
                    if (onImportRoof != null) onImportRoof.accept(res.roof());
                    if (onClose != null) onClose.run();
                } catch (CrhPanelBinaryCodec.UnsupportedPanelTypeException ex) {
                    setFeedback(tr("gui.hexie.free_paint.share_unsupported_type", ex.panelType().wireLabel()), true);
                } catch (Exception e) {
                    setFeedback(e.getMessage(), true);
                }
            }, err -> setFeedback(err, true));
            return true;
        }
        if (inRect(mx, my, bx2 + 108, by2, 104, 15)) {
            CrhPanelStorage.openPanelDirectory();
            return true;
        }
        if (inRect(mx, my, bx2 + 216, by2, 100, 15)) {
            refreshLibrary();
            return true;
        }

        int lx = x + 10, ly = y + 84, lw = width - 28;
        for (int i = 0; i < VISIBLE_ROWS; i++) {
            int idx = scrollRow + i;
            if (idx >= entries.size()) break;
            CrhPanelStorage.StoredRoofEntry entry = entries.get(idx);
            int ry = ly + 2 + i * ROW_H;
            int loadX = lx + lw - 66, delX = lx + lw - 24;
            if (inRect(mx, my, loadX, ry + 5, 38, 14)) {
                close();
                if (onImportRoof != null) onImportRoof.accept(entry.roof());
                if (onClose != null) onClose.run();
                return true;
            }
            if (inRect(mx, my, delX, ry + 5, 18, 14)) {
                if (CrhPanelStorage.deleteFile(entry.file())) {
                    refreshLibrary();
                    setFeedback(tr("gui.hexie.free_paint.share_deleted", entry.fileName()), false);
                }
                return true;
            }
        }
        return true;
    }

    public boolean mouseScrolled(double deltaY) {
        int maxScroll = Math.max(0, entries.size() - VISIBLE_ROWS);
        if (maxScroll > 0) {
            scrollRow = Math.max(0, Math.min(maxScroll, scrollRow + (deltaY > 0 ? -1 : 1)));
        }
        return true;
    }

    public boolean mouseScrolled(double mx, double my, double deltaY) {
        return mouseScrolled(deltaY);
    }

    public boolean keyPressed(int keyCode) {
        if (keyCode == 256) {
            close();
            if (onClose != null) onClose.run();
            return true;
        }
        return true;
    }

    private void doExportFile() {
        try {
            CrhPanelBinaryCodec.RoofData data = currentRoofSupplier.get();
            String name = !data.name().isEmpty() ? data.name() : (exportName.isEmpty() ? "custom_roof" : exportName);
            CrhPanelStorage.SaveOutcome out = CrhPanelStorage.saveRoofToLibrary(data, name);
            refreshLibrary();
            setFeedback(tr("gui.hexie.free_paint_roof.share_exported",
                    out.file().getFileName().toString(), out.byteSize()), false);
        } catch (Exception e) {
            setFeedback(e.getMessage(), true);
        }
    }

    private void doCopyShareCode() {
        try {
            CrhPanelBinaryCodec.RoofData data = currentRoofSupplier.get();
            String code = CrhPanelStorage.exportRoofShareCode(data);
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.keyboardHandler != null) {
                mc.keyboardHandler.setClipboard(code);
            }
            setFeedback(tr("gui.hexie.free_paint_roof.share_code_copied", code.length()), false);
        } catch (Exception e) {
            setFeedback(e.getMessage(), true);
        }
    }

    private void doPasteShareCode() {
        try {
            Minecraft mc = Minecraft.getInstance();
            String clip = (mc != null && mc.keyboardHandler != null) ? mc.keyboardHandler.getClipboard() : "";
            var res = CrhPanelStorage.importRoofShareCode(clip);
            close();
            if (onImportRoof != null) onImportRoof.accept(res.roof());
            if (onClose != null) onClose.run();
        } catch (CrhPanelBinaryCodec.UnsupportedPanelTypeException ex) {
            setFeedback(tr("gui.hexie.free_paint.share_unsupported_type", ex.panelType().wireLabel()), true);
        } catch (Exception e) {
            setFeedback(e.getMessage(), true);
        }
    }

    private static void drawPill(GuiGraphics gui, Font font, int x, int y, int w, int h,
                                 String label, boolean hovered, boolean primary) {
        AquaTheme.drawCompactPill(gui, x, y, w, h, primary ? 2 : (hovered ? 1 : 0));
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, label, Math.max(4, w - 4)),
                x + w / 2f, y + (h - 8) / 2f, primary ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
    }

    private static boolean inRect(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    @Override
    public void close() {}
}
