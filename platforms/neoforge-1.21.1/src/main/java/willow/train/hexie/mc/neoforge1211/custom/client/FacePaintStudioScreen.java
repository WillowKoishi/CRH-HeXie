package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphics;
import willow.train.hexie.custom.paint.FacePaintCanvas;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.PaintCanvasSession.PixelGrid;
import willow.train.hexie.custom.paint.PaintCanvasSession.ToolKind;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.mc.neoforge1211.base.client.AquaColorPicker;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/** Controls shared by the panel and cuboid editors. The roof uses a stitched canvas. */
abstract class FacePaintStudioScreen<C extends PaintConfig, S extends FacePaintCanvas<C, ?>,
                                     V extends PaintStudioViewport> extends PaintStudioScreen<C, S, V> {
    static final int VIEW_X = 114;
    static final int VIEW_Y = 62;
    static final int PRIMARY_ROW = 20;
    static final int FACE_ROW = 38;
    private static final int TOP_AREA_H = 56;
    private static final int LEFT_W = 108;
    private static final PaintFace[] FACES = PaintFace.values();
    private static final ToolKind[] TOOLS = ToolKind.values();

    FacePaintStudioScreen(String prefix, String titleSuffix, Layout layout, S session, V viewport,
                          FreePaintEntranceAnimator.WorldAnchor anchor, Supplier<List<PaintPresetEntry>> presets,
                          Consumer<C> onApply) {
        super(prefix, titleSuffix, layout, session, viewport, anchor, presets, onApply);
    }

    abstract PixelGrid faceGrid();
    abstract PaintStudioViewport.FacePick pickFace(double screenX, double screenY);
    abstract void startGeometryDrag(int mode, double screenX, double screenY);
    abstract boolean clickFaceOptions(double mx, double my);
    abstract boolean clickGeometry(double mx, double my);

    static String faceShortLabel(PaintFace f) {
        return switch (f) {
            case FRONT -> tr("gui.hexie.free_paint.front");
            case BACK -> tr("gui.hexie.free_paint.back");
            case TOP -> tr("gui.hexie.free_paint.face_top");
            case BOTTOM -> tr("gui.hexie.free_paint.face_bottom");
            case LEFT -> tr("gui.hexie.free_paint.face_left");
            case RIGHT -> tr("gui.hexie.free_paint.face_right");
        };
    }

    final void renderFrame(GuiGraphics gui, int mx, int my, int rightX) {
        int w = layout.width();
        int h = layout.height();
        AquaTheme.drawWindowFrame(gui, 0, 0, w, h, PRIMARY_ROW, TOP_AREA_H, 0, FOOTER_H, true);
        gui.fillGradient(1, 8, w - 1, TOP_AREA_H, 0xFFE3E7EE, 0xFFC2C9D4);
        gui.hLine(8, w - 9, 1, AquaTheme.BORDER_HIGHLIGHT);
        gui.hLine(1, w - 2, TOP_AREA_H, 0xFF838C9A);
        gui.hLine(1, w - 2, TOP_AREA_H + 1, 0xAAFFFFFF);

        gui.fill(rightX, TOP_AREA_H + 1, w - 1, h - FOOTER_H, AquaTheme.SIDEBAR_BG);
        gui.vLine(LEFT_W, TOP_AREA_H + 1, h - FOOTER_H - 1, AquaTheme.BORDER_INNER);
        gui.vLine(LEFT_W + 1, TOP_AREA_H + 1, h - FOOTER_H - 1, 0x99FFFFFF);
        gui.vLine(rightX, TOP_AREA_H + 1, h - FOOTER_H - 1, AquaTheme.BORDER_INNER);

        AquaTheme.drawTrafficLights(gui, 8, 6,
                hit(mx, my, 8, 6, 8, 8),
                hit(mx, my, 20, 6, 8, 8),
                hit(mx, my, 32, 6, 8, 8));

        String header = titleSuffix.isEmpty() ? title.getString() : (title.getString() + " — " + titleSuffix);
        int titleW = AquaTheme.textWidth(font, header);
        int titleCx = w / 2 + 5;
        int proxyX = titleCx - titleW / 2 - 14;
        gui.fill(proxyX, 5, proxyX + 10, 15, 0xFF000000 | session.currentColorRgb());
        gui.fill(proxyX + 1, 6, proxyX + 9, 9, 0x38FFFFFF);
        gui.renderOutline(proxyX, 5, 10, 10, 0xFF5D6775);
        AquaTheme.drawTextCentered(gui, font, header, titleCx, 6.8f, 0xB8FFFFFF);
        AquaTheme.drawTextCentered(gui, font, header, titleCx, 6.0f, AquaTheme.TEXT_PRIMARY);

        boolean view2D = session.isView2DMode();
        AquaTheme.drawSegmentedControl(gui, font, 8, PRIMARY_ROW, 16,
                new String[]{tr("gui.hexie.free_paint.mode_3d"), tr("gui.hexie.free_paint.mode_2d")},
                new int[]{42, 42}, view2D ? 1 : 0, mx, my);
        AquaTheme.drawSegmentedControl(gui, font, 97, PRIMARY_ROW, 16,
                new String[]{"16px", "32px"},
                new int[]{32, 32}, session.resolution() == PaintResolution.RES_32 ? 1 : 0, mx, my);
        AquaTheme.drawSegmentedControl(gui, font, 166, PRIMARY_ROW, 16,
                new String[]{tr("gui.hexie.free_paint.extract_btn"), tr("gui.hexie.free_paint.import_btn")},
                new int[]{58, 52}, -1, mx, my);

        String[] labels = new String[FACES.length];
        for (int i = 0; i < FACES.length; i++) labels[i] = faceShortLabel(FACES[i]);
        AquaTheme.drawSegmentedControl(gui, font, 8, FACE_ROW, 16, labels,
                new int[]{38, 38, 38, 38, 38, 38}, session.activeFace().ordinal(), mx, my);
    }

    final void drawBtn(GuiGraphics gui, int bx, int by, int bw, int bh, String label, int mx, int my, boolean active) {
        boolean hov = hit(mx, my, bx, by, bw, bh);
        AquaTheme.drawAquaPill(gui, font, bx, by, bw, bh, label, hov, active, false);
    }

    final void renderPalette(GuiGraphics gui, int mouseX, int mouseY, PixelGrid grid, int badgeY, int boxHeight) {
        AquaTheme.drawGroupBox(gui, 6, 62, 96, 68);
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.tools"), 11, 65, AquaTheme.TEXT_HEADER_NAVY);

        for (int i = 0; i < TOOLS.length; i++) {
            int bx = 10 + (i % 2) * 45;
            int by = 77 + (i / 2) * 17;
            drawBtn(gui, bx, by, 43, 15, tr(TOOLS[i].langKey()), mouseX, mouseY, session.selectedTool() == TOOLS[i]);
        }

        AquaTheme.drawGroupBox(gui, 6, 134, 96, 48);
        AquaTheme.drawSegmentedControl(gui, font, 10, 139, 15,
                new String[]{"H↔", "V↕", "90°"}, new int[]{29, 29, 30}, -1, mouseX, mouseY);
        drawBtn(gui, 10, 159, 30, 15, tr("gui.hexie.free_paint.grid"), mouseX, mouseY, session.isShowGrid());
        AquaTheme.drawSegmentedControl(gui, font, 42, 159, 15,
                new String[]{"↩", "↪"}, new int[]{28, 28}, -1, mouseX, mouseY);

        AquaTheme.drawGroupBox(gui, 6, 186, 96, boxHeight);
        int curRgb = session.currentColorRgb();
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint.color"), 11, 189, AquaTheme.TEXT_HEADER_NAVY);
        AquaTheme.drawText(gui, font, String.format("#%06X", curRgb), 54, 189, AquaTheme.TEXT_SECONDARY);
        AquaTheme.drawClickableSwatch(gui, 10, 201, 88, 16, curRgb, hit(mouseX, mouseY, 10, 201, 88, 16));

        int swCount = FacePaintCanvas.swatchCount();
        for (int i = 0; i < swCount; i++) {
            int sx = 11 + (i % 4) * 22;
            int sy = 221 + (i / 4) * 16;
            int rgb = FacePaintCanvas.swatchRgb(i);
            AquaTheme.drawClickableSwatch(gui, sx, sy, 20, 14, rgb, hit(mouseX, mouseY, sx, sy, 20, 14));
            if (rgb == curRgb) {
                gui.renderOutline(sx - 1, sy - 1, 22, 16, AquaTheme.AQUA_BLUE);
            }
        }

        PaintFace active = session.activeFace();
        String faceInfo = faceShortLabel(active) + " · " + grid.columns() + "×" + grid.rows();
        gui.fill(10, badgeY, 98, badgeY + 14, 0xFFD9E3F0);
        gui.renderOutline(10, badgeY, 88, 14, 0xFF9FB0C6);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, faceInfo, 84),
                54, badgeY + 3, AquaTheme.TEXT_HEADER_NAVY);
    }

    final void render2DCanvas(GuiGraphics gui, int mouseX, int mouseY, PixelGrid cr) {
        int viewW = layout.viewport().w();
        int viewH = layout.viewport().h();
        gui.fill(VIEW_X, VIEW_Y, VIEW_X + viewW, VIEW_Y + viewH, 0xFF20252E);
        int sz = session.resolutionSize();
        int cell = cr.cellSize();
        int[] display = session.displayPixelsFor(session.activeFace());
        boolean grid = session.isShowGrid();

        for (int y = 0; y < cr.rows(); y++) {
            for (int x = 0; x < cr.columns(); x++) {
                int rx = cr.x() + x * cell;
                int ry = cr.y() + y * cell;
                int bg = ((x + y) & 1) == 0 ? 0xFFD0D4DA : 0xFFB4B9C2;
                gui.fill(rx, ry, rx + cell, ry + cell, bg);
                int argb = display[y * sz + x];
                if (((argb >>> 24) & 0xFF) > 0) {
                    gui.fill(rx, ry, rx + cell, ry + cell, argb);
                }
                if (grid && cell >= 5) {
                    gui.fill(rx, ry, rx + cell, ry + 1, 0x22000000);
                    gui.fill(rx, ry, rx + 1, ry + cell, 0x22000000);
                }
            }
        }
        gui.renderOutline(cr.x() - 1, cr.y() - 1, cr.width() + 2, cr.height() + 2, AquaTheme.AQUA_BLUE);

        boolean locked = session.isFaceReadOnly(session.activeFace());
        if (!locked && !hasModalPopup()) {
            int[] hover = cr.pick(mouseX, mouseY);
            if (hover != null) {
                gui.renderOutline(cr.x() + hover[0] * cell, cr.y() + hover[1] * cell, cell, cell, 0xFFFFFFFF);
            }
        }
        if (locked) {
            gui.fill(VIEW_X + 4, VIEW_Y + viewH - 18, VIEW_X + viewW - 4, VIEW_Y + viewH - 2, 0xCC181E28);
            AquaTheme.drawTextCentered(gui, font, tr("gui.hexie.free_paint.back_readonly"),
                    VIEW_X + viewW / 2, VIEW_Y + viewH - 14, 0xFFE6C229);
        }
    }

    final void renderFooter(GuiGraphics gui, int mx, int my, String hintKey) {
        int w = layout.width();
        int y = layout.height() - FOOTER_H;
        boolean hasStatus = !statusMsg.isEmpty() && System.currentTimeMillis() < statusUntilMs;
        String text = hasStatus ? statusMsg : tr(hintKey);
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, text, w - 172), 12, y + 9,
                hasStatus ? AquaTheme.TEXT_HEADER_NAVY : AquaTheme.TEXT_SECONDARY);
        AquaTheme.drawAquaPill(gui, font, w - 152, y + 4, 68, 18, tr("gui.cancel"),
                hit(mx, my, w - 152, y + 4, 68, 18), false, false);
        AquaTheme.drawAquaPill(gui, font, w - 78, y + 4, 70, 18, tr("gui.hexie.free_paint.apply"),
                hit(mx, my, w - 78, y + 4, 70, 18), true, true);
    }

    @Override
    final boolean clickStudio(double screenMx, double screenMy, int button, double mx, double my) {
        if (layout.viewport().contains(mx, my)) {
            return clickViewport(screenMx, screenMy, button, mx, my);
        }
        if (button != 0) return false;
        return clickTitle(mx, my)
                || clickToolbar(mx, my)
                || clickFaceOptions(mx, my)
                || clickTools(mx, my)
                || clickGeometry(mx, my)
                || clickFooter(mx, my);
    }

    private boolean clickViewport(double screenMx, double screenMy, int button, double mx, double my) {
        if (session.isView2DMode()) {
            int[] pixel = faceGrid().pick(mx, my);
            if (pixel == null || (button != 0 && button != 1)) return false;
            if (button == 1 || hasAltDown()) {
                session.pickColor(session.activeFace(), pixel[0], pixel[1], false);
            } else {
                session.beginStroke(session.activeFace(), pixel[0], pixel[1]);
                flushSessionStatus();
            }
            return true;
        }
        if (hasControlDown() && (button == 0 || button == 1)) {
            startGeometryDrag(button == 0 ? 1 : 2, screenMx, screenMy);
        } else if (button == 2 || (button == 1 && hasShiftDown())) {
            panning3D = true;
        } else if (button == 1) {
            orbiting3D = true;
        } else if (button == 0) {
            var hit = pickFace(screenMx, screenMy);
            if (hit == null) {
                orbiting3D = true;
            } else if (hasAltDown()) {
                session.setActiveFace(hit.face());
                session.pickColor(hit.face(), hit.px(), hit.py(), false);
            } else {
                session.beginStroke(hit.face(), hit.px(), hit.py());
                flushSessionStatus();
            }
        } else {
            return false;
        }
        return true;
    }

    final boolean dragCanvas(double screenX, double screenY, int button, double dx, double dy) {
        if (!session.isView2DMode()) {
            if (orbiting3D) {
                viewport3D.orbit(dx / uiScale, dy / uiScale);
                return true;
            }
            if (panning3D) {
                viewport3D.pan(dx / uiScale, dy / uiScale);
                return true;
            }
        }
        if (!session.isStrokeActive() || button != 0) return false;
        if (session.isView2DMode()) {
            int[] pixel = faceGrid().pick(toLocalX(screenX), toLocalY(screenY));
            if (pixel == null) return true;
            session.continueStroke(session.activeFace(), pixel[0], pixel[1]);
        } else {
            var hit = pickFace(screenX, screenY);
            if (hit == null) return true;
            session.continueStroke(hit.face(), hit.px(), hit.py());
        }
        flushSessionStatus();
        return true;
    }

    private boolean clickTitle(double mx, double my) {
        if (hit(mx, my, 8, 6, 8, 8)) {
            onClose();
            return true;
        }
        if (hit(mx, my, 20, 6, 8, 8)) {
            session.toggleView2DMode();
            return true;
        }
        if (hit(mx, my, 32, 6, 8, 8)) {
            resetCamera();
            return true;
        }
        return false;
    }

    private boolean clickToolbar(double mx, double my) {
        if (hit(mx, my, 8, PRIMARY_ROW, 84, 16)) {
            session.setView2DMode(mx >= 50);
        } else if (hit(mx, my, 97, PRIMARY_ROW, 64, 16)) {
            session.changeResolution(mx < 129 ? PaintResolution.RES_16 : PaintResolution.RES_32);
        } else if (hit(mx, my, 166, PRIMARY_ROW, 110, 16)) {
            PaintFace face = session.activeFace();
            if (session.isFaceReadOnly(face)) {
                setStatus(tr("gui.hexie.free_paint.back_readonly"));
            } else if (mx < 224) {
                extractTexture(pixels -> session.applyExtractedTexture(face, pixels));
            } else {
                PixelGrid grid = faceGrid();
                importImage(grid.columns(), grid.rows(), result -> session.applyImportedCrop(face, result));
            }
        } else if (hit(mx, my, 8, FACE_ROW, 38 * FACES.length, 16)) {
            selectSurfaceByIndex((int) (mx - 8) / 38);
        } else {
            return false;
        }
        return true;
    }

    private boolean clickTools(double mx, double my) {
        for (int i = 0; i < TOOLS.length; i++) {
            int bx = 10 + (i % 2) * 45;
            int by = 77 + (i / 2) * 17;
            if (hit(mx, my, bx, by, 43, 15)) {
                session.selectTool(TOOLS[i]);
                return true;
            }
        }
        if (hit(mx, my, 10, 139, 29, 15)) {
            session.flipHorizontal();
            flushSessionStatus();
            return true;
        }
        if (hit(mx, my, 39, 139, 29, 15)) {
            session.flipVertical();
            flushSessionStatus();
            return true;
        }
        if (hit(mx, my, 68, 139, 30, 15)) {
            session.rotate90CW();
            flushSessionStatus();
            return true;
        }
        if (hit(mx, my, 10, 159, 30, 15)) {
            session.toggleShowGrid();
            return true;
        }
        if (hit(mx, my, 42, 159, 28, 15)) {
            session.undo();
            return true;
        }
        if (hit(mx, my, 70, 159, 28, 15)) {
            session.redo();
            return true;
        }

        if (hit(mx, my, 10, 201, 88, 16)) {
            int pickerX = screenWinX + Math.round(108 * uiScale);
            int pickerY = screenWinY + Math.round(186 * uiScale);
            colorPicker = new AquaColorPicker(pickerX, pickerY, width, height, session.currentColorRgb(),
                    session::setCurrentColorRgb, () -> colorPicker = null);
            return true;
        }
        int py = 221;
        int swCount = FacePaintCanvas.swatchCount();
        for (int i = 0; i < swCount; i++) {
            int sx = 11 + (i % 4) * 22;
            int sy = py + (i / 4) * 16;
            if (hit(mx, my, sx, sy, 20, 14)) {
                session.selectSwatch(i);
                return true;
            }
        }
        return false;
    }

    private boolean clickFooter(double mx, double my) {
        int fy = layout.height() - FOOTER_H;
        if (hit(mx, my, layout.width() - 152, fy + 4, 68, 18)) {
            onClose();
            return true;
        }
        if (hit(mx, my, layout.width() - 78, fy + 4, 70, 18)) {
            commitApplyAndClose();
            return true;
        }
        return false;
    }
}
