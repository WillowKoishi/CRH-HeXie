package willow.train.hexie.ui.paint;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import willow.train.hexie.core.paint.CrhPanelBinaryCodec;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.paint.PaintFace;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;

/**
 * Aqua modal popup for sharing & importing {@code .crhpanel} binary panel files (stored in
 * {@code .minecraft/CRHpanel/}) and single-line Base64 clipboard share codes ({@code CRHP1:...}).
 */
final class CrhPanelSharePopup implements AutoCloseable {
    private static final int VISIBLE_ROWS = 5;
    private static final int ROW_H = 26;

    private final int x, y, width, height;
    private final Supplier<CrhPanelBinaryCodec.PanelData> currentPanelSupplier;
    private final Consumer<CrhPanelBinaryCodec.PanelData> onImportPanel;
    private final Runnable onClose;

    private String exportName;
    private List<CrhPanelStorage.StoredPanelEntry> entries = List.of();
    private int scrollRow = 0;
    private String feedbackMsg = "";
    private boolean feedbackError = false;

    private final Map<String, ThumbTex> thumbs = new HashMap<>();

    private static final class ThumbTex {
        DynamicTexture texture;
        ResourceLocation location;

        void close() {
            var mc = Minecraft.getInstance();
            var tm = mc != null ? mc.getTextureManager() : null;
            if (tm != null && location != null) {
                tm.release(location);
            } else if (texture != null) {
                texture.close();
            }
            texture = null;
            location = null;
        }
    }

    CrhPanelSharePopup(int screenW, int screenH,
                       String initialExportName,
                       Supplier<CrhPanelBinaryCodec.PanelData> currentPanelSupplier,
                       Consumer<CrhPanelBinaryCodec.PanelData> onImportPanel,
                       Runnable onClose) {
        this.width = 336;
        this.height = 270;
        this.x = Math.max(4, (screenW - width) / 2);
        this.y = Math.max(4, (screenH - height) / 2);
        this.exportName = initialExportName != null ? initialExportName.trim() : "";
        this.currentPanelSupplier = currentPanelSupplier;
        this.onImportPanel = onImportPanel;
        this.onClose = onClose;
        refreshLibrary();
    }

    private void refreshLibrary() {
        releaseThumbs();
        this.entries = CrhPanelStorage.scanLibrary();
        int maxScroll = Math.max(0, entries.size() - VISIBLE_ROWS);
        this.scrollRow = Math.max(0, Math.min(scrollRow, maxScroll));
    }

    private void setFeedback(String msg, boolean error) {
        this.feedbackMsg = msg != null ? msg : "";
        this.feedbackError = error;
    }

    private ResourceLocation getOrBuildThumb(CrhPanelStorage.StoredPanelEntry entry) {
        String key = entry.fileName();
        ThumbTex existing = thumbs.get(key);
        if (existing != null) return existing.location;

        int[] front = entry.panel().facePixels().get(PaintFace.FRONT);
        int sz = entry.panel().resolution().size();
        if (front == null || front.length < sz * sz) return null;

        var mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) return null;

        NativeImage img = new NativeImage(NativeImage.Format.RGBA, sz, sz, false);
        for (int py = 0; py < sz; py++) {
            for (int px = 0; px < sz; px++) {
                int c = front[py * sz + px];
                int a = (c >>> 24) & 0xFF;
                int r = (c >>> 16) & 0xFF;
                int g = (c >>> 8) & 0xFF;
                int b = c & 0xFF;
                if (a < 255) {
                    int bg = ((px + py) & 1) == 0 ? 0xC8 : 0xA2;
                    r = (r * a + bg * (255 - a)) / 255;
                    g = (g * a + bg * (255 - a)) / 255;
                    b = (b * a + bg * (255 - a)) / 255;
                }
                img.setPixelRGBA(px, py, (0xFF << 24) | (b << 16) | (g << 8) | r);
            }
        }
        DynamicTexture dyn = new DynamicTexture(img);
        dyn.bind();
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        ResourceLocation loc = ResourceLocation.fromNamespaceAndPath("hexie",
                "crhpanel_thumb_" + Integer.toUnsignedString(key.hashCode()));
        mc.getTextureManager().register(loc, dyn);
        ThumbTex tt = new ThumbTex();
        tt.texture = dyn;
        tt.location = loc;
        thumbs.put(key, tt);
        return loc;
    }

    private void releaseThumbs() {
        for (ThumbTex tt : thumbs.values()) {
            tt.close();
        }
        thumbs.clear();
    }

    void render(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        gui.flush();
        gui.pose().pushPose();
        gui.pose().translate(0.0f, 0.0f, 600.0f);

        // Backdrop scrim & Aqua dialog frame
        gui.fill(x - 8, y - 8, x + width + 8, y + height + 8, 0xAA000000);
        gui.fill(x, y, x + width, y + height, AquaTheme.WINDOW_BG_A);
        gui.fillGradient(x, y, x + width, y + 20, AquaTheme.TITLEBAR_TOP, AquaTheme.TITLEBAR_BOT);
        gui.renderOutline(x, y, width, height, AquaTheme.BORDER_OUTER);

        AquaTheme.drawText(gui, font,
                AquaTheme.trimText(font, tr("gui.hexie.free_paint.share_title"), width - 32),
                x + 8, y + 6, AquaTheme.TEXT_PRIMARY);

        // Close [X] button
        int closeX = x + width - 18, closeY = y + 3;
        boolean closeHov = hit(mouseX, mouseY, closeX, closeY, 14, 14);
        gui.fill(closeX, closeY, closeX + 14, closeY + 14, closeHov ? 0xFFE05A5A : 0xFFCBD2DC);
        gui.renderOutline(closeX, closeY, 14, 14, AquaTheme.BORDER_OUTER);
        AquaTheme.drawTextCentered(gui, font, "X", closeX + 7, closeY + 3,
                closeHov ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);

        // --- Section 1: Export current panel ---
        int sx = x + 8, sy = y + 25, sw = width - 16;
        gui.fill(sx, sy, sx + sw, sy + 46, AquaTheme.SIDEBAR_BG);
        gui.renderOutline(sx, sy, sw, 46, AquaTheme.BORDER_INNER);

        // Name input field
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

        // Row 2 inside export box: [Copy Base64 Share Code] [Import Clipboard] [Open CRHpanel Folder]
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
        drawBtn(gui, font, x + width - 156, listHeaderY - 1, 74, 14,
                tr("gui.hexie.free_paint.share_import_ext"), mouseX, mouseY, false);
        drawBtn(gui, font, x + width - 78, listHeaderY - 1, 70, 14,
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
                boolean rowHov = hit(mouseX, mouseY, rx, ry, rowW - 60, ROW_H);

                gui.fill(rx, ry, rx + rowW, ry + ROW_H, rowHov ? 0xFFD9EAFF : 0xFFF7F9FC);
                gui.renderOutline(rx, ry, rowW, ROW_H, rowHov ? AquaTheme.AQUA_BLUE : AquaTheme.BORDER_INNER);

                // Thumbnail preview (20x20)
                int tx = rx + 4, ty = ry + 3;
                gui.fill(tx, ty, tx + 20, ty + 20, 0xFF000000 | e.panel().edgeColorRgb());
                ResourceLocation thumb = getOrBuildThumb(e);
                if (thumb != null) {
                    int sz = e.panel().resolution().size();
                    RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
                    gui.blit(thumb, tx, ty, 20, 20, 0, 0, sz, sz, sz, sz);
                }
                gui.renderOutline(tx, ty, 20, 20, AquaTheme.BORDER_OUTER);

                String dispName = e.panel().name().isEmpty() ? e.fileName() : e.panel().name();
                String typeTag = tr(e.panel().panelType().displayKey());
                AquaTheme.drawText(gui, font, AquaTheme.trimText(font, dispName, rowW - 92),
                        rx + 28, ry + 3, AquaTheme.TEXT_PRIMARY);
                String meta = typeTag + " · " + e.panel().resolution().size() + "px T:"
                        + PaintLimits.formatTenth(e.panel().thickness()) + " O:" + PaintLimits.formatSignedTenth(e.panel().depthOffset())
                        + " · " + CrhPanelStorage.formatBytes(e.byteSize())
                        + " · " + CrhPanelStorage.formatCodecSummary(e.codecs());
                AquaTheme.drawText(gui, font, AquaTheme.trimText(font, meta, rowW - 92),
                        rx + 28, ry + 14, AquaTheme.TEXT_SECONDARY);

                // Copy share code for this entry
                drawBtn(gui, font, codeX, ry + 5, 34, 16,
                        tr("gui.hexie.free_paint.share_code_short"), mouseX, mouseY, false);

                // Delete button
                boolean delHov = hit(mouseX, mouseY, delX, ry + 5, 14, 16);
                gui.fill(delX, ry + 5, delX + 14, ry + 21, delHov ? 0xFFD94A4A : 0xFFD4DBE5);
                AquaTheme.drawTextCentered(gui, font, "x", delX + 7, ry + 9,
                        delHov ? 0xFFFFFFFF : AquaTheme.TEXT_SECONDARY);
            }
        }

        // Footer feedback line
        int fy = y + height - 20;
        gui.fill(x + 1, fy - 2, x + width - 1, y + height - 1, AquaTheme.FOOTER_TOP);
        String footer = !feedbackMsg.isEmpty()
                ? feedbackMsg
                : tr("gui.hexie.free_paint.share_footer_hint");
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, footer, width - 16),
                x + 8, fy + 4, feedbackError ? 0xFFB02A2A : AquaTheme.TEXT_HEADER_NAVY);

        gui.flush();
        gui.pose().popPose();
    }

    boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return true;
        int closeX = x + width - 18, closeY = y + 3;
        if (hit(mx, my, closeX, closeY, 14, 14) || mx < x || mx > x + width || my < y || my > y + height) {
            close();
            onClose.run();
            return true;
        }

        int sx = x + 8, sy = y + 25, sw = width - 16;
        int nameX = sx + 6, nameY = sy + 5, nameW = 196;

        // [Export .crhpanel]
        if (hit(mx, my, nameX + nameW + 6, nameY, 106, 16)) {
            exportCurrentToFile();
            return true;
        }

        // [Copy Base64 Share Code]
        int actY = sy + 25;
        if (hit(mx, my, sx + 6, actY, 100, 16)) {
            copyCurrentShareCode();
            return true;
        }
        // [Import Clipboard Share Code]
        if (hit(mx, my, sx + 110, actY, 100, 16)) {
            importFromClipboard();
            return true;
        }
        // [Open CRHpanel Folder]
        if (hit(mx, my, sx + 214, actY, 100, 16)) {
            CrhPanelStorage.openPanelDirectory();
            setFeedback(tr("gui.hexie.free_paint.share_dir_opened",
                    CrhPanelStorage.panelDirectory().toAbsolutePath().toString()), false);
            return true;
        }

        int listHeaderY = sy + 52;
        // [Import External .crhpanel]
        if (hit(mx, my, x + width - 156, listHeaderY - 1, 74, 14)) {
            CrhPanelStorage.openExternalPanelPickerAsync(path -> {
                try {
                    var dec = CrhPanelStorage.loadFromFile(path);
                    close();
                    onImportPanel.accept(dec.panel());
                } catch (CrhPanelBinaryCodec.UnsupportedPanelTypeException ex) {
                    setFeedback(tr("gui.hexie.free_paint.share_unsupported_type", ex.panelType().wireLabel()), true);
                } catch (Throwable ex) {
                    setFeedback(tr("gui.hexie.free_paint.share_import_fail", ex.getMessage()), true);
                }
            }, err -> setFeedback(tr("gui.hexie.free_paint.share_import_fail", err), true));
            return true;
        }
        // [Refresh]
        if (hit(mx, my, x + width - 78, listHeaderY - 1, 70, 14)) {
            refreshLibrary();
            setFeedback(tr("gui.hexie.free_paint.share_refreshed", entries.size()), false);
            return true;
        }

        // Library rows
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

            if (hit(mx, my, delX, ry + 5, 14, 16)) {
                if (CrhPanelStorage.deleteFile(e.file())) {
                    refreshLibrary();
                    setFeedback(tr("gui.hexie.free_paint.share_deleted", e.fileName()), false);
                }
                return true;
            }
            if (hit(mx, my, codeX, ry + 5, 34, 16)) {
                try {
                    byte[] raw = java.nio.file.Files.readAllBytes(e.file());
                    String code = CrhPanelBinaryCodec.encodeShareCode(raw);
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.keyboardHandler != null) {
                        mc.keyboardHandler.setClipboard(code);
                    }
                    setFeedback(tr("gui.hexie.free_paint.share_code_copied",
                            CrhPanelStorage.formatBytes(raw.length), code.length()), false);
                } catch (Throwable ex) {
                    setFeedback(tr("gui.hexie.free_paint.share_export_fail", ex.getMessage()), true);
                }
                return true;
            }
            if (hit(mx, my, rx, ry, rowW - 60, ROW_H)) {
                close();
                onImportPanel.accept(e.panel());
                return true;
            }
        }
        return true;
    }

    private void exportCurrentToFile() {
        try {
            CrhPanelBinaryCodec.PanelData base = currentPanelSupplier.get();
            String finalName = exportName.isBlank()
                    ? (base.name().isBlank() ? tr("gui.hexie.free_paint.default_preset_name") : base.name())
                    : exportName.trim();
            CrhPanelBinaryCodec.PanelData named = new CrhPanelBinaryCodec.PanelData(
                    base.panelType(), base.resolution(), base.thickness(), base.depthOffset(),
                    base.backMode(), base.sideMode(), base.edgeColorRgb(), base.facePixels(),
                    finalName, base.author(), base.createdAtMs(), base.modVersion());
            CrhPanelStorage.SaveOutcome out = CrhPanelStorage.saveToLibrary(named, finalName);
            refreshLibrary();
            setFeedback(tr("gui.hexie.free_paint.share_exported_ok",
                    out.file().getFileName().toString(),
                    CrhPanelStorage.formatBytes(out.byteSize()),
                    CrhPanelStorage.formatCodecSummary(out.chosenCodecs())), false);
        } catch (Throwable ex) {
            setFeedback(tr("gui.hexie.free_paint.share_export_fail", ex.getMessage()), true);
        }
    }

    private void copyCurrentShareCode() {
        try {
            CrhPanelBinaryCodec.PanelData base = currentPanelSupplier.get();
            String finalName = exportName.isBlank() ? base.name() : exportName.trim();
            CrhPanelBinaryCodec.PanelData named = new CrhPanelBinaryCodec.PanelData(
                    base.panelType(), base.resolution(), base.thickness(), base.depthOffset(),
                    base.backMode(), base.sideMode(), base.edgeColorRgb(), base.facePixels(),
                    finalName, base.author(), base.createdAtMs(), base.modVersion());
            CrhPanelBinaryCodec.EncodeResult enc = CrhPanelBinaryCodec.encode(named);
            String code = CrhPanelBinaryCodec.encodeShareCode(enc.bytes());
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.keyboardHandler != null) {
                mc.keyboardHandler.setClipboard(code);
            }
            setFeedback(tr("gui.hexie.free_paint.share_code_copied",
                    CrhPanelStorage.formatBytes(enc.bytes().length), code.length()), false);
        } catch (Throwable ex) {
            setFeedback(tr("gui.hexie.free_paint.share_export_fail", ex.getMessage()), true);
        }
    }

    private void importFromClipboard() {
        Minecraft mc = Minecraft.getInstance();
        String clip = (mc != null && mc.keyboardHandler != null) ? mc.keyboardHandler.getClipboard() : "";
        try {
            CrhPanelBinaryCodec.DecodeResult dec = CrhPanelBinaryCodec.decodeShareCode(clip);
            close();
            onImportPanel.accept(dec.panel());
        } catch (CrhPanelBinaryCodec.UnsupportedPanelTypeException ex) {
            setFeedback(tr("gui.hexie.free_paint.share_unsupported_type", ex.panelType().wireLabel()), true);
        } catch (Throwable ex) {
            setFeedback(tr("gui.hexie.free_paint.share_import_fail", ex.getMessage()), true);
        }
    }

    boolean mouseScrolled(double delta) {
        int maxScroll = Math.max(0, entries.size() - VISIBLE_ROWS);
        scrollRow = Math.max(0, Math.min(maxScroll, scrollRow + (delta < 0 ? 1 : -1)));
        return true;
    }

    boolean charTyped(char codePoint) {
        if (codePoint >= 32 && exportName.length() < 32) {
            exportName += codePoint;
        }
        return true;
    }

    boolean keyPressed(int keyCode) {
        if (keyCode == 256) {
            close();
            onClose.run();
            return true;
        }
        if (keyCode == 259 && !exportName.isEmpty()) {
            exportName = exportName.substring(0, exportName.length() - 1);
            return true;
        }
        if (keyCode == 257 || keyCode == 335) {
            exportCurrentToFile();
            return true;
        }
        return true;
    }

    @Override
    public void close() {
        releaseThumbs();
    }

    private static void drawBtn(GuiGraphics gui, Font font, int bx, int by, int bw, int bh,
                                String label, int mx, int my, boolean primary) {
        boolean hov = hit(mx, my, bx, by, bw, bh);
        int top = primary ? (hov ? 0xFF4CA2FF : 0xFF348CF2) : (hov ? 0xFFE6EDF6 : 0xFFECEFF4);
        int bot = primary ? (hov ? 0xFF287EE0 : 0xFF1E6ED0) : (hov ? 0xFFCFD8E6 : 0xFFD4DBE5);
        gui.fillGradient(bx, by, bx + bw, by + bh, top, bot);
        gui.renderOutline(bx, by, bw, bh, primary ? 0xFF1A56A6 : AquaTheme.BORDER_OUTER);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, label, bw - 4),
                bx + bw / 2, by + (bh - 8) / 2, primary ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
    }

    private static boolean hit(double mx, double my, int bx, int by, int bw, int bh) {
        return mx >= bx && mx < bx + bw && my >= by && my < by + bh;
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }
}
