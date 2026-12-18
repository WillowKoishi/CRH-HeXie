package willow.train.hexie.mc.neoforge1211.custom.client;

import java.io.IOException;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import willow.train.hexie.custom.paint.CrhPanelBinaryCodec;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.FreePaintRoofCanvasSession.SurfaceGroup;
import willow.train.hexie.custom.paint.FreePaintRoofCanvasSession;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.mc.neoforge1211.base.client.AquaColorPicker;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/** Roof paint controls and preview layout. */
public final class FreePaintRoofStudioScreen
        extends PaintStudioScreen<RoofConfig, FreePaintRoofCanvasSession, FreePaintRoof3DViewportV3> {
    private static final int WIN_W = 524;
    private static final int WIN_H = 316;
    private static final int SIDEBAR_W = 104;
    private static final int HEADER_H = 24;

    private static final int VIEW_X = 110;
    private static final int VIEW_Y = 66;
    private static final int VIEW_W = 246;
    private static final int VIEW_H = 166;

    private static final int RIGHT_X = 362;
    private static final int RIGHT_W = 154;

    private static final Map<RoofPaintSlot, String> PREVIEW_SLOT_HASHES = buildPreviewSlotHashes();

    private static Map<RoofPaintSlot, String> buildPreviewSlotHashes() {
        EnumMap<RoofPaintSlot, String> map = new EnumMap<>(RoofPaintSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            map.put(slot, FreePaintRoof3DViewportV3.roofPreviewHash(slot));
        }
        return Collections.unmodifiableMap(map);
    }

    private static final Layout LAYOUT = new Layout(WIN_W, WIN_H,
            new Rect(VIEW_X, VIEW_Y, VIEW_W, VIEW_H),
            new PaintPresetList(PaintPresetList.Style.ROOF,
                    new Rect(RIGHT_X, 42, RIGHT_W, PRESET_VISIBLE_ROWS * 31 + 4),
                    new Rect(RIGHT_X + 4, 239, 96, 18),
                    new Rect(RIGHT_X + 103, 240, 51, 16),
                    new Rect(RIGHT_X + 4, 261, 150, 18)));

    private boolean draggingWallHeightSlider = false;
    private boolean draggingVOffsetSlider = false;
    private double viewportCtrlAccum = 0.0;
    private FreePaintRoof3DViewportV3.PickHit lastHoverHit = null;

    public FreePaintRoofStudioScreen(RoofConfig initial, Consumer<RoofConfig> onApply) {
        this(initial, "", FreePaintEntranceAnimator.WorldAnchor.NONE, false, onApply);
    }

    public FreePaintRoofStudioScreen(RoofConfig initial,
                                     FreePaintEntranceAnimator.WorldAnchor worldAnchor,
                                     Consumer<RoofConfig> onApply) {
        this(initial, "", worldAnchor, false, onApply);
    }

    public FreePaintRoofStudioScreen(RoofConfig initial,
                                     FreePaintEntranceAnimator.WorldAnchor worldAnchor,
                                     boolean initialAcCutout,
                                     Consumer<RoofConfig> onApply) {
        this(initial, "", worldAnchor, initialAcCutout, onApply);
    }

    public FreePaintRoofStudioScreen(RoofConfig initial,
                                     String titleSuffix,
                                     FreePaintEntranceAnimator.WorldAnchor worldAnchor,
                                     boolean initialAcCutout,
                                     Consumer<RoofConfig> onApply) {
        super("gui.hexie.free_paint_roof", titleSuffix, LAYOUT,
                new FreePaintRoofCanvasSession(initial, initialAcCutout, CustomClientAssetCache::getRawBlob),
                new FreePaintRoof3DViewportV3(), worldAnchor, CustomClientAssetCache::savedRoofPresets, onApply);
    }

    private RoofConfig livePreviewConfig() {
        return session.livePreviewConfig(PREVIEW_SLOT_HASHES);
    }

    private void selectSurface(SurfaceGroup group) {
        session.selectSurface(group);
        switch (group) {
            case WALL_OUTER -> viewport3D.snapToWallOuter();
            case WALL_INNER -> viewport3D.snapToWallInner();
            case EAVE_OUTER -> viewport3D.snapToEaveOuter();
            case CEILING -> viewport3D.snapToCeilingInner();
            case AC_DECK -> viewport3D.snapToAcDeck();
            case CROWN -> viewport3D.snapToCrown();
        }
    }

    @Override
    void exportPresetToFile(PaintPresetEntry entry) {
        if (entry == null || !entry.isRoof() || entry.roofConfig() == null) return;
        try {
            CrhPanelBinaryCodec.RoofData data = FreePaintRoofCanvasSession.buildCrhRoofDataFromPreset(
                    entry, CustomClientAssetCache::getRawBlob, CrhPanelStorage.currentAuthorName());
            CrhPanelStorage.SaveOutcome out = CrhPanelStorage.saveRoofToLibrary(data, entry.name());
            setStatus(tr("gui.hexie.free_paint_roof.share_exported",
                    out.file().getFileName().toString(), out.byteSize()));
        } catch (IOException | RuntimeException ex) {
            setStatus(ex.getMessage());
        }
    }

    @Override
    void openSharePopup() {
        sharePopup = new CrhRoofSharePopup(width, height, currentPresetName(),
                () -> session.toCrhRoofData(currentPresetName(), CrhPanelStorage.currentAuthorName()),
                imported -> {
                    session.importCrhRoofData(imported);
                    sharePopup = null;
                    syncNameBoxFromSession();
                    flushSessionStatus();
                }, () -> sharePopup = null);
    }

    @Override
    void resetGeometryDrag() {
        draggingWallHeightSlider = false;
        draggingVOffsetSlider = false;
        viewportCtrlAccum = 0.0;
    }

    @Override
    void selectSurfaceByIndex(int index) {
        selectSurface(SurfaceGroup.values()[index]);
    }

    @Override
    boolean waitForEntrance() {
        return true;
    }

    @Override
    int localPixel(double value) {
        return (int) Math.round(value);
    }

    @Override
    int popupDepth() {
        return 0;
    }

    @Override
    void prepareEntrance() {
        RoofConfig liveCfg = livePreviewConfig();
        viewport3D.prepareTargetForEntrance(
                screenWinX, screenWinY, uiScale,
                VIEW_X, VIEW_Y, VIEW_W, VIEW_H,
                session.revision(), liveCfg, session::slotPixels);
    }

    @Override
    void renderEntrance(GuiGraphics gui, float progress, boolean landed) {
        RoofConfig liveCfg = livePreviewConfig();
        if (landed) {
            entranceAnimator.renderRoofLandedOverlay(gui, width, height, viewport3D,
                    liveCfg, session.isPreviewAcCutout());
        } else {
            entranceAnimator.renderRoofOverlay(gui, width, height, viewport3D,
                    liveCfg, session.isPreviewAcCutout(), progress);
        }
    }

    @Override
    void renderWindowLocal(GuiGraphics gui, int lmx, int lmy, int mouseX, int mouseY,
                           float partialTick, boolean hideViewportBody) {
        AquaTheme.drawWindowFrame(gui, 0, 0, WIN_W, WIN_H, HEADER_H, HEADER_H, SIDEBAR_W, FOOTER_H, false);

        renderTitlebar(gui, lmx, lmy, hideViewportBody);
        renderLeftSidebar(gui, lmx, lmy);
        renderCenterStage(gui, lmx, lmy, mouseX, mouseY, hideViewportBody);
        renderGeometryBar(gui, lmx, lmy);
        renderPresets(gui, lmx, lmy, partialTick);
        renderFooter(gui, lmx, lmy);
    }

    private void renderTitlebar(GuiGraphics gui, int lmx, int lmy, boolean hideViewportBody) {
        boolean closeHov = hit(lmx, lmy, 8, 8, 8, 8);
        AquaTheme.drawCloseOrb(gui, 8, 8, closeHov);

        String header = tr("gui.hexie.free_paint_roof.title")
                + (titleSuffix.isEmpty() ? "" : " · " + titleSuffix);
        AquaTheme.drawText(gui, font, header, 22, 8, AquaTheme.TEXT_PRIMARY);

        // Classic iTunes celadon LCD status capsule
        int lcdX = 148, lcdY = 3, lcdW = 198, lcdH = 18;
        AquaTheme.drawItunesLcd(gui, lcdX, lcdY, lcdW, lcdH);
        String acState = session.isPreviewAcCutout()
                ? tr("gui.hexie.free_paint_roof.ac_open")
                : tr("gui.hexie.free_paint_roof.ac_closed");
        String lcdText = hideViewportBody
                ? tr(entranceAnimator.currentStyle().langKey())
                : session.resolutionSize() + "px · "
                        + tr("gui.hexie.free_paint_roof.lcd_spec",
                                PaintLimits.formatTenth(session.wallHeight()), PaintLimits.formatSignedTenth(session.verticalOffset()), acState);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, lcdText, lcdW - 10),
                lcdX + lcdW / 2, lcdY + 5, AquaTheme.TEXT_LCD_TITLE);

        // Right-side titlebar pills: [3D/2D] [AC Cutout] [Lit/Unlit] [Reset]
        drawPill(gui, 352, 4, 36, 16, session.isView2DMode() ? "2D" : "3D",
                hit(lmx, lmy, 352, 4, 36, 16), session.isView2DMode());
        drawPill(gui, 391, 4, 52, 16, tr("gui.hexie.free_paint_roof.preview_ac"),
                hit(lmx, lmy, 391, 4, 52, 16), session.isPreviewAcCutout());
        drawPill(gui, 446, 4, 36, 16,
                viewport3D.isShadingEnabled() ? tr("gui.hexie.free_paint.lit") : tr("gui.hexie.free_paint.unlit"),
                hit(lmx, lmy, 446, 4, 36, 16), viewport3D.isShadingEnabled());
        drawPill(gui, 485, 4, 32, 16, tr("gui.hexie.free_paint.cam_reset"),
                hit(lmx, lmy, 485, 4, 32, 16), false);
    }

    private void renderLeftSidebar(GuiGraphics gui, int lmx, int lmy) {
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.tools"), 8, 30, AquaTheme.TEXT_HEADER_NAVY);

        FreePaintRoofCanvasSession.Tool[] tools = FreePaintRoofCanvasSession.Tool.values();
        for (int i = 0; i < tools.length; i++) {
            int col = i % 2;
            int row = i / 2;
            int bx = 6 + col * 47;
            int by = 42 + row * 18;
            drawPill(gui, bx, by, 45, 16, tr(tools[i].langKey()),
                    hit(lmx, lmy, bx, by, 45, 16), session.tool() == tools[i]);
        }

        // Undo / Redo / Grid
        drawPill(gui, 6, 99, 30, 15, "↩", hit(lmx, lmy, 6, 99, 30, 15), false);
        drawPill(gui, 38, 99, 30, 15, "↪", hit(lmx, lmy, 38, 99, 30, 15), false);
        drawPill(gui, 70, 99, 28, 15, tr("gui.hexie.free_paint.grid"),
                hit(lmx, lmy, 70, 99, 28, 15), session.isShowGrid());

        // Resolution toggle (16x16 / 32x32)
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.resolution"), 8, 120, AquaTheme.TEXT_HEADER_NAVY);
        drawPill(gui, 6, 131, 45, 15, "16×16",
                hit(lmx, lmy, 6, 131, 45, 15), session.resolution() == PaintResolution.RES_16);
        drawPill(gui, 53, 131, 45, 15, "32×32",
                hit(lmx, lmy, 53, 131, 45, 15), session.resolution() == PaintResolution.RES_32);

        // Active color + railway swatches
        int curRgb = session.currentColorRgb();
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint.color"), 8, 152, AquaTheme.TEXT_HEADER_NAVY);
        AquaTheme.drawClickableSwatch(gui, 6, 163, 28, 16, curRgb, hit(lmx, lmy, 6, 163, 28, 16));
        AquaTheme.drawText(gui, font, String.format("#%06X", curRgb), 38, 167, AquaTheme.TEXT_SECONDARY);

        int swCount = FreePaintRoofCanvasSession.swatchCount();
        for (int i = 0; i < swCount; i++) {
            int col = i % 6;
            int row = i / 6;
            int sx = 6 + col * 15;
            int sy = 183 + row * 14;
            int sw = FreePaintRoofCanvasSession.swatchRgb(i);
            AquaTheme.drawClickableSwatch(gui, sx, sy, 13, 12, sw, hit(lmx, lmy, sx, sy, 13, 12));
            if (sw == curRgb) {
                gui.renderOutline(sx - 1, sy - 1, 15, 14, AquaTheme.AQUA_BLUE);
            }
        }

        // Quick extract / import / reset buttons
        drawPill(gui, 6, 217, 92, 16, tr("gui.hexie.free_paint.extract_btn"),
                hit(lmx, lmy, 6, 217, 92, 16), false);
        drawPill(gui, 6, 236, 92, 16, tr("gui.hexie.free_paint.import_btn"),
                hit(lmx, lmy, 6, 236, 92, 16), false);
        drawPill(gui, 6, 255, 92, 16, tr("gui.hexie.free_paint_roof.reset_25g"),
                hit(lmx, lmy, 6, 255, 92, 16), false);
    }

    private void renderCenterStage(GuiGraphics gui, int lmx, int lmy, int rawMouseX, int rawMouseY,
                                   boolean hideViewportBody) {
        SurfaceGroup active = session.activeSurface();
        RoofPaintSlot.Zone zone = session.activeZone();

        // Row 1 (y=28): 3-Zone selector bar with color-coded dots (Red=Wall, Yellow=Eave, Blue=Crown)
        drawZoneTab(gui, 110, 28, 80, 16, 0xFFE04842, tr("gui.hexie.free_paint_roof.zone.wall"),
                hit(lmx, lmy, 110, 28, 80, 16), zone == RoofPaintSlot.Zone.WALL);
        drawZoneTab(gui, 193, 28, 86, 16, 0xFFE5A424, tr("gui.hexie.free_paint_roof.zone.eave"),
                hit(lmx, lmy, 193, 28, 86, 16), zone == RoofPaintSlot.Zone.EAVE);
        drawZoneTab(gui, 282, 28, 74, 16, 0xFF2882EC, tr("gui.hexie.free_paint_roof.zone.crown"),
                hit(lmx, lmy, 282, 28, 74, 16), zone == RoofPaintSlot.Zone.CROWN);

        // Row 2 (y=47): Sub-surface pills for the active zone
        if (zone == RoofPaintSlot.Zone.WALL) {
            drawPill(gui, 110, 47, 74, 15, tr(SurfaceGroup.WALL_OUTER.langKey()),
                    hit(lmx, lmy, 110, 47, 74, 15), active == SurfaceGroup.WALL_OUTER);
            drawPill(gui, 187, 47, 74, 15, tr(SurfaceGroup.WALL_INNER.langKey()),
                    hit(lmx, lmy, 187, 47, 74, 15), active == SurfaceGroup.WALL_INNER);
        } else if (zone == RoofPaintSlot.Zone.EAVE) {
            drawPill(gui, 110, 47, 78, 15, tr(SurfaceGroup.EAVE_OUTER.langKey()),
                    hit(lmx, lmy, 110, 47, 78, 15), active == SurfaceGroup.EAVE_OUTER);
            drawPill(gui, 191, 47, 82, 15, tr(SurfaceGroup.CEILING.langKey()),
                    hit(lmx, lmy, 191, 47, 82, 15), active == SurfaceGroup.CEILING);
            drawPill(gui, 276, 47, 80, 15, tr(SurfaceGroup.AC_DECK.langKey()),
                    hit(lmx, lmy, 276, 47, 80, 15), active == SurfaceGroup.AC_DECK);
        } else {
            drawPill(gui, 110, 47, 118, 15, tr(SurfaceGroup.CROWN.langKey()),
                    hit(lmx, lmy, 110, 47, 118, 15), active == SurfaceGroup.CROWN);
            AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.crown_split_hint"),
                    234, 51, AquaTheme.TEXT_SECONDARY);
        }

        // Main viewport frame
        gui.renderOutline(VIEW_X - 1, VIEW_Y - 1, VIEW_W + 2, VIEW_H + 2, AquaTheme.BORDER_OUTER);

        if (session.isView2DMode()) {
            lastHoverHit = null;
            render2DStitchedCanvas(gui, lmx, lmy);
        } else {
            RoofConfig liveCfg = livePreviewConfig();
            lastHoverHit = (hasModalPopup() || hideViewportBody)
                    ? null
                    : viewport3D.pick(rawMouseX, rawMouseY, liveCfg, session.isPreviewAcCutout());
            viewport3D.render(
                    gui, screenWinX, screenWinY, uiScale,
                    VIEW_X, VIEW_Y, VIEW_W, VIEW_H,
                    session.revision(), liveCfg, session.isPreviewAcCutout(),
                    session.isShowGrid(), zone, lastHoverHit, hideViewportBody,
                    session::slotPixels);
            if (!hideViewportBody && (viewportCtrlDragMode != 0
                    || ((draggingWallHeightSlider || draggingVOffsetSlider) && hasControlDown()))) {
                boolean isPos = viewportCtrlDragMode == 1 || (viewportCtrlDragMode == 0 && draggingVOffsetSlider);
                String ctrlHud = isPos
                        ? tr("gui.hexie.free_paint_roof.ctrl_offset_hud", PaintLimits.formatSignedTenth(session.verticalOffset()))
                        : tr("gui.hexie.free_paint_roof.ctrl_wall_hud", PaintLimits.formatTenth(session.wallHeight()));
                gui.fill(VIEW_X + 3, VIEW_Y + 3, VIEW_X + VIEW_W - 3, VIEW_Y + 15, 0xCC164A8A);
                gui.renderOutline(VIEW_X + 3, VIEW_Y + 3, VIEW_W - 6, 12, 0xFF6AB3FF);
                AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, ctrlHud, VIEW_W - 12),
                        VIEW_X + VIEW_W / 2, VIEW_Y + 5, 0xFFFFFFFF);
            }
            if (hideViewportBody) {
                String hud = tr(entranceAnimator.currentStyle().langKey());
                gui.fill(VIEW_X + 3, VIEW_Y + VIEW_H - 13, VIEW_X + VIEW_W - 3, VIEW_Y + VIEW_H - 2, 0x9910141C);
                AquaTheme.drawText(gui, font, AquaTheme.trimText(font, hud, VIEW_W - 10),
                        VIEW_X + 6, VIEW_Y + VIEW_H - 11, 0xFFDCE7F5);
            }
        }
    }

    private void render2DStitchedCanvas(GuiGraphics gui, int lmx, int lmy) {
        gui.fill(VIEW_X, VIEW_Y, VIEW_X + VIEW_W, VIEW_Y + VIEW_H, 0xFF1A202B);
        SurfaceGroup active = session.activeSurface();
        FreePaintRoofCanvasSession.Canvas2DRect cr = session.compute2DCanvasRect(VIEW_X, VIEW_Y, VIEW_W, VIEW_H);
        int cell = cr.cellSize();

        for (int y = 0; y < cr.stitchedH(); y++) {
            for (int x = 0; x < cr.stitchedW(); x++) {
                int argb = session.getStitchedPixel(active, x, y);
                int a = (argb >>> 24) & 0xFF;
                int px0 = cr.x() + x * cell;
                int py0 = cr.y() + y * cell;
                if (a < 255) {
                    int bg = ((x + y) & 1) == 0 ? 0xFFC4C8D0 : 0xFFA4A8B2;
                    gui.fill(px0, py0, px0 + cell, py0 + cell, bg);
                }
                if (a > 0) {
                    gui.fill(px0, py0, px0 + cell, py0 + cell, argb);
                }
            }
        }
        if (session.isShowGrid() && cell >= 4) {
            for (int x = 0; x <= cr.stitchedW(); x++) {
                gui.vLine(cr.x() + x * cell, cr.y(), cr.y() + cr.height(), 0x33000000);
            }
            for (int y = 0; y <= cr.stitchedH(); y++) {
                gui.hLine(cr.x(), cr.x() + cr.width(), cr.y() + y * cell, 0x33000000);
            }
        }
        if (cr.seamRowY() > 0) {
            int seamY = cr.y() + cr.seamRowY() * cell;
            gui.hLine(cr.x(), cr.x() + cr.width(), seamY, 0xCC58B9FF);
        }
        gui.renderOutline(cr.x() - 1, cr.y() - 1, cr.width() + 2, cr.height() + 2, 0xFFE0E6F0);

        int[] hover = session.pick2DStitchedPixel(lmx, lmy, cr);
        if (hover != null) {
            gui.renderOutline(cr.x() + hover[0] * cell, cr.y() + hover[1] * cell, cell, cell, 0xFFFFFFFF);
        }
    }

    private void renderGeometryBar(GuiGraphics gui, int lmx, int lmy) {
        int gx = VIEW_X, gy = 234, gw = VIEW_W, gh = 54;
        AquaTheme.drawGroupBox(gui, gx, gy, gw, gh);

        float wallHeight = session.wallHeight();
        float verticalOffset = session.verticalOffset();

        // Row 1 (y=237): Red Wall Height (0..16) Aqua Slider + Steppers
        int ry1 = gy + 3;
        boolean wFine = draggingWallHeightSlider && hasControlDown();
        gui.fill(gx + 5, ry1 + 5, gx + 9, ry1 + 9, 0xFFE04842);
        AquaTheme.drawText(gui, font,
                AquaTheme.trimText(font, tr("gui.hexie.free_paint_roof.wall_height") + " " + PaintLimits.formatTenth(wallHeight), 44),
                gx + 12, ry1 + 3, wFine ? AquaTheme.TEXT_HEADER_NAVY : AquaTheme.TEXT_PRIMARY);
        drawPill(gui, gx + 58, ry1, 14, 14, "-", hit(lmx, lmy, gx + 58, ry1, 14, 14), false);
        float wNorm = (wallHeight - RoofConfig.MIN_WALL_HEIGHT)
                / Math.max(1.0f, RoofConfig.MAX_WALL_HEIGHT - RoofConfig.MIN_WALL_HEIGHT);
        boolean wSliderHov = draggingWallHeightSlider || hit(lmx, lmy, gx + 75, ry1, 148, 14);
        AquaTheme.drawAquaSlider(gui, gx + 75, ry1, 148, wNorm, wSliderHov);
        drawPill(gui, gx + 226, ry1, 14, 14, "+", hit(lmx, lmy, gx + 226, ry1, 14, 14), false);

        // Row 2 (y=253): Vertical Offset (-8..+8) Aqua Slider + Steppers + Reset 0
        int ry2 = gy + 19;
        boolean oFine = draggingVOffsetSlider && hasControlDown();
        gui.fill(gx + 5, ry2 + 5, gx + 9, ry2 + 9, 0xFF30A46C);
        AquaTheme.drawText(gui, font,
                AquaTheme.trimText(font, tr("gui.hexie.free_paint_roof.v_offset") + " " + PaintLimits.formatSignedTenth(verticalOffset), 44),
                gx + 12, ry2 + 3, oFine ? AquaTheme.TEXT_HEADER_NAVY : AquaTheme.TEXT_PRIMARY);
        drawPill(gui, gx + 58, ry2, 14, 14, "-", hit(lmx, lmy, gx + 58, ry2, 14, 14), false);
        float oNorm = (verticalOffset - RoofConfig.MIN_VERTICAL_OFFSET)
                / Math.max(1.0f, RoofConfig.MAX_VERTICAL_OFFSET - RoofConfig.MIN_VERTICAL_OFFSET);
        boolean oSliderHov = draggingVOffsetSlider || hit(lmx, lmy, gx + 75, ry2, 126, 14);
        AquaTheme.drawAquaSlider(gui, gx + 75, ry2, 126, oNorm, oSliderHov);
        drawPill(gui, gx + 204, ry2, 14, 14, "+", hit(lmx, lmy, gx + 204, ry2, 14, 14), false);
        drawPill(gui, gx + 220, ry2, 20, 14, "0", hit(lmx, lmy, gx + 220, ry2, 20, 14), false);

        // Row 3 (y=269): Rain Gutter toggle + color swatch + Edge Trim color swatch
        int ry3 = gy + 35;
        drawPill(gui, gx + 5, ry3, 52, 15,
                session.isGutterEnabled()
                        ? tr("gui.hexie.free_paint_roof.gutter_on")
                        : tr("gui.hexie.free_paint_roof.gutter_off"),
                hit(lmx, lmy, gx + 5, ry3, 52, 15), session.isGutterEnabled());
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.gutter_col"), gx + 62, ry3 + 4, AquaTheme.TEXT_SECONDARY);
        AquaTheme.drawClickableSwatch(gui, gx + 98, ry3 + 1, 20, 14, session.gutterColorRgb(),
                hit(lmx, lmy, gx + 98, ry3 + 1, 20, 14));

        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.edge_col"), gx + 128, ry3 + 4, AquaTheme.TEXT_SECONDARY);
        AquaTheme.drawClickableSwatch(gui, gx + 164, ry3 + 1, 20, 14, session.edgeColorRgb(),
                hit(lmx, lmy, gx + 164, ry3 + 1, 20, 14));

        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.wrench_badge"),
                gx + 190, ry3 + 4, AquaTheme.TEXT_SECONDARY);
    }

    private void applyWallHeightFromSliderX(double mx) {
        double sliderX = VIEW_X + 75.0;
        double sliderW = 148.0;
        double norm = Mth.clamp((mx - sliderX - 7.0) / (sliderW - 14.0), 0.0, 1.0);
        float next = Math.round(RoofConfig.MIN_WALL_HEIGHT
                + norm * (RoofConfig.MAX_WALL_HEIGHT - RoofConfig.MIN_WALL_HEIGHT));
        session.setWallHeight(next);
    }

    private void applyVOffsetFromSliderX(double mx) {
        double sliderX = VIEW_X + 75.0;
        double sliderW = 126.0;
        double norm = Mth.clamp((mx - sliderX - 7.0) / (sliderW - 14.0), 0.0, 1.0);
        float next = Math.round(RoofConfig.MIN_VERTICAL_OFFSET
                + norm * (RoofConfig.MAX_VERTICAL_OFFSET - RoofConfig.MIN_VERTICAL_OFFSET));
        session.setVerticalOffset(next);
    }

    private void renderFooter(GuiGraphics gui, int lmx, int lmy) {
        int fy = WIN_H - FOOTER_H;
        String footerInfo;
        if (!statusMsg.isEmpty() && System.currentTimeMillis() < statusUntilMs) {
            footerInfo = statusMsg;
        } else if (lastHoverHit != null && !session.isView2DMode()) {
            footerInfo = tr(SurfaceGroup.ofSlot(lastHoverHit.slot()).langKey())
                    + " (" + lastHoverHit.px() + ", " + lastHoverHit.py() + ") · "
                    + tr("gui.hexie.free_paint.viewport_hint");
        } else {
            footerInfo = tr("gui.hexie.free_paint_roof.footer_hint");
        }
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, footerInfo, 370), 10, fy + 9, AquaTheme.TEXT_SECONDARY);

        AquaTheme.drawAquaPill(gui, font, WIN_W - 134, fy + 4, 56, 18, tr("gui.hexie.free_paint_roof.cancel"),
                hit(lmx, lmy, WIN_W - 134, fy + 4, 56, 18), false, false);
        AquaTheme.drawAquaPill(gui, font, WIN_W - 72, fy + 4, 64, 18, tr("gui.hexie.free_paint.apply"),
                hit(lmx, lmy, WIN_W - 72, fy + 4, 64, 18), true, true);
    }

    private void drawPill(GuiGraphics gui, int x, int y, int w, int h, String label, boolean hovered, boolean active) {
        int state = active ? 2 : (hovered ? 1 : 0);
        AquaTheme.drawCompactPill(gui, x, y, w, h, state);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, label, w - 6),
                x + w / 2, y + (h - 8) / 2f, active ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
    }

    private void drawZoneTab(GuiGraphics gui, int x, int y, int w, int h, int dotArgb,
                             String label, boolean hovered, boolean active) {
        int state = active ? 2 : (hovered ? 1 : 0);
        AquaTheme.drawCompactPill(gui, x, y, w, h, state);
        gui.fill(x + 6, y + (h - 5) / 2, x + 11, y + (h - 5) / 2 + 5, dotArgb);
        gui.renderOutline(x + 6, y + (h - 5) / 2, 5, 5, 0x55000000);
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, label, w - 16),
                x + 14, y + (h - 8) / 2f, active ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
    }

    @Override
    boolean clickStudio(double mouseX, double mouseY, int button, double lmx, double lmy) {
        if (clickViewport(mouseX, mouseY, button, lmx, lmy)) return true;
        if (button != 0) return false;
        return clickTitle(lmx, lmy)
                || clickTools(mouseX, mouseY, lmx, lmy)
                || clickSurface(lmx, lmy)
                || clickGeometry(mouseX, mouseY, lmx, lmy)
                || clickFooter(lmx, lmy);
    }

    private boolean clickViewport(double mouseX, double mouseY, int button, double lmx, double lmy) {
        if (hit(lmx, lmy, VIEW_X, VIEW_Y, VIEW_W, VIEW_H)) {
            if (session.isView2DMode()) {
                FreePaintRoofCanvasSession.Canvas2DRect cr = session.compute2DCanvasRect(VIEW_X, VIEW_Y, VIEW_W, VIEW_H);
                int[] hit2D = session.pick2DStitchedPixel(lmx, lmy, cr);
                if (hit2D != null) {
                    if (button == 1 || (button == 0 && hasAltDown())) {
                        session.pickColorStitched(session.activeSurface(), hit2D[0], hit2D[1], false);
                        return true;
                    }
                    if (button == 0) {
                        session.beginStitchedStroke(session.activeSurface(), hit2D[0], hit2D[1]);
                        return true;
                    }
                }
            } else {
                if (hasControlDown() && (button == 0 || button == 1)) {
                    viewportCtrlDragMode = button == 0 ? 1 : 2;
                    viewportCtrlAccum = 0.0;
                    return true;
                }
                if (button == 1) {
                    if (hasShiftDown()) panning3D = true;
                    else orbiting3D = true;
                    return true;
                }
                if (button == 2) {
                    panning3D = true;
                    return true;
                }
                if (button == 0) {
                    var hit = viewport3D.pick(mouseX, mouseY, livePreviewConfig(), session.isPreviewAcCutout());
                    if (hit != null) {
                        if (hasAltDown()) {
                            session.pickColorSlot(hit.slot(), hit.px(), hit.py(), false);
                            return true;
                        }
                        session.begin3DStroke(hit.slot(), hit.px(), hit.py());
                        return true;
                    } else {
                        orbiting3D = true;
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean clickTitle(double lmx, double lmy) {
        if (hit(lmx, lmy, 8, 8, 8, 8)) { onClose(); return true; }
        if (hit(lmx, lmy, 352, 4, 36, 16)) { session.toggleView2DMode(); return true; }
        if (hit(lmx, lmy, 391, 4, 52, 16)) { session.togglePreviewAcCutout(); return true; }
        if (hit(lmx, lmy, 446, 4, 36, 16)) { viewport3D.toggleShading(); return true; }
        if (hit(lmx, lmy, 485, 4, 32, 16)) {
            viewport3D.snapIsoReset();
            if (hasShiftDown() && !session.isView2DMode()) {
                entranceAnimator.startRandom(worldAnchor);
                setStatus(tr(entranceAnimator.currentStyle().langKey()));
            }
            return true;
        }
        return false;
    }

    private boolean clickTools(double mouseX, double mouseY, double lmx, double lmy) {
        FreePaintRoofCanvasSession.Tool[] tools = FreePaintRoofCanvasSession.Tool.values();
        for (int i = 0; i < tools.length; i++) {
            int bx = 6 + (i % 2) * 47;
            int by = 42 + (i / 2) * 18;
            if (hit(lmx, lmy, bx, by, 45, 16)) {
                session.setTool(tools[i]);
                return true;
            }
        }
        if (hit(lmx, lmy, 6, 99, 30, 15)) { session.undo(); return true; }
        if (hit(lmx, lmy, 38, 99, 30, 15)) { session.redo(); return true; }
        if (hit(lmx, lmy, 70, 99, 28, 15)) { session.toggleShowGrid(); return true; }
        if (hit(lmx, lmy, 6, 131, 45, 15)) { session.changeResolution(PaintResolution.RES_16); return true; }
        if (hit(lmx, lmy, 53, 131, 45, 15)) { session.changeResolution(PaintResolution.RES_32); return true; }

        // Active color swatch -> AquaColorPicker
        if (hit(lmx, lmy, 6, 163, 28, 16)) {
            colorPicker = new AquaColorPicker((int) mouseX, (int) mouseY, width, height, session.currentColorRgb(),
                    session::setCurrentColorRgb, () -> colorPicker = null);
            return true;
        }
        int swCount = FreePaintRoofCanvasSession.swatchCount();
        for (int i = 0; i < swCount; i++) {
            int sx = 6 + (i % 6) * 15;
            int sy = 183 + (i / 6) * 14;
            if (hit(lmx, lmy, sx, sy, 13, 12)) {
                session.selectSwatch(i);
                return true;
            }
        }

        // Extract carriage texture / Import local image / Reset 25G default
        if (hit(lmx, lmy, 6, 217, 92, 16)) {
            final SurfaceGroup targetGroup = session.activeSurface();
            extractTexture(pixels -> session.applyExtractedTexture(targetGroup, pixels));
            return true;
        }
        if (hit(lmx, lmy, 6, 236, 92, 16)) {
            final SurfaceGroup targetGroup = session.activeSurface();
            final int tw = session.stitchedWidth();
            final int th = session.stitchedHeight(targetGroup);
            importImage(tw, th, result -> session.applyImportedCrop(targetGroup, result));
            return true;
        }
        if (hit(lmx, lmy, 6, 255, 92, 16)) {
            session.resetActiveGroupToDefault();
            flushSessionStatus();
            return true;
        }
        return false;
    }

    private boolean clickSurface(double lmx, double lmy) {
        if (hit(lmx, lmy, 110, 28, 80, 16)) { selectSurface(SurfaceGroup.WALL_OUTER); return true; }
        if (hit(lmx, lmy, 193, 28, 86, 16)) { selectSurface(SurfaceGroup.EAVE_OUTER); return true; }
        if (hit(lmx, lmy, 282, 28, 74, 16)) { selectSurface(SurfaceGroup.CROWN); return true; }

        // Sub-surface buttons
        RoofPaintSlot.Zone zone = session.activeZone();
        if (zone == RoofPaintSlot.Zone.WALL) {
            if (hit(lmx, lmy, 110, 47, 74, 15)) { selectSurface(SurfaceGroup.WALL_OUTER); return true; }
            if (hit(lmx, lmy, 187, 47, 74, 15)) { selectSurface(SurfaceGroup.WALL_INNER); return true; }
        } else if (zone == RoofPaintSlot.Zone.EAVE) {
            if (hit(lmx, lmy, 110, 47, 78, 15)) { selectSurface(SurfaceGroup.EAVE_OUTER); return true; }
            if (hit(lmx, lmy, 191, 47, 82, 15)) { selectSurface(SurfaceGroup.CEILING); return true; }
            if (hit(lmx, lmy, 276, 47, 80, 15)) { selectSurface(SurfaceGroup.AC_DECK); return true; }
        } else {
            if (hit(lmx, lmy, 110, 47, 118, 15)) { selectSurface(SurfaceGroup.CROWN); return true; }
        }
        return false;
    }

    private boolean clickGeometry(double mouseX, double mouseY, double lmx, double lmy) {
        int gx = VIEW_X, gy = 234;
        int ry1 = gy + 3, ry2 = gy + 19, ry3 = gy + 35;
        float stepDelta = hasControlDown() ? 0.1f : 1.0f;
        if (hit(lmx, lmy, gx + 58, ry1, 14, 14)) {
            session.stepWallHeight(-stepDelta);
            return true;
        }
        if (hit(lmx, lmy, gx + 75, ry1, 148, 14)) {
            draggingWallHeightSlider = true;
            sliderFineAccum = 0.0;
            sliderFineMode = hasControlDown();
            if (!sliderFineMode) {
                applyWallHeightFromSliderX(lmx);
            }
            return true;
        }
        if (hit(lmx, lmy, gx + 226, ry1, 14, 14)) {
            session.stepWallHeight(stepDelta);
            return true;
        }
        if (hit(lmx, lmy, gx + 58, ry2, 14, 14)) {
            session.stepVerticalOffset(-stepDelta);
            return true;
        }
        if (hit(lmx, lmy, gx + 75, ry2, 126, 14)) {
            draggingVOffsetSlider = true;
            sliderFineAccum = 0.0;
            sliderFineMode = hasControlDown();
            if (!sliderFineMode) {
                applyVOffsetFromSliderX(lmx);
            }
            return true;
        }
        if (hit(lmx, lmy, gx + 204, ry2, 14, 14)) {
            session.stepVerticalOffset(stepDelta);
            return true;
        }
        if (hit(lmx, lmy, gx + 220, ry2, 20, 14)) {
            session.resetVerticalOffset();
            return true;
        }
        if (hit(lmx, lmy, gx + 5, ry3, 52, 15)) {
            session.toggleGutterEnabled();
            return true;
        }
        if (hit(lmx, lmy, gx + 98, ry3 + 1, 20, 14)) {
            colorPicker = new AquaColorPicker((int) mouseX, (int) mouseY, width, height, session.gutterColorRgb(),
                    session::setGutterColorRgb, () -> colorPicker = null);
            return true;
        }
        if (hit(lmx, lmy, gx + 164, ry3 + 1, 20, 14)) {
            colorPicker = new AquaColorPicker((int) mouseX, (int) mouseY, width, height, session.edgeColorRgb(),
                    session::setEdgeColorRgb, () -> colorPicker = null);
            return true;
        }
        return false;
    }

    private boolean clickFooter(double lmx, double lmy) {
        int fy = WIN_H - FOOTER_H;
        if (hit(lmx, lmy, WIN_W - 134, fy + 4, 56, 18)) { onClose(); return true; }
        if (hit(lmx, lmy, WIN_W - 72, fy + 4, 64, 18)) { commitApplyAndClose(); return true; }
        return false;
    }

    @Override
    boolean dragStudio(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingWallHeightSlider) {
            if (hasControlDown()) {
                if (!sliderFineMode) { sliderFineMode = true; sliderFineAccum = 0.0; }
                sliderFineAccum += (dragX / uiScale);
                int tenths = (int) (sliderFineAccum / SLIDER_FINE_PX_PER_TENTH);
                if (tenths != 0) {
                    session.stepWallHeight(tenths * 0.1f);
                    sliderFineAccum -= tenths * SLIDER_FINE_PX_PER_TENTH;
                }
            } else {
                sliderFineMode = false;
                sliderFineAccum = 0.0;
                applyWallHeightFromSliderX(toLocalX(mouseX));
            }
            return true;
        }
        if (draggingVOffsetSlider) {
            if (hasControlDown()) {
                if (!sliderFineMode) { sliderFineMode = true; sliderFineAccum = 0.0; }
                sliderFineAccum += (dragX / uiScale);
                int tenths = (int) (sliderFineAccum / SLIDER_FINE_PX_PER_TENTH);
                if (tenths != 0) {
                    session.stepVerticalOffset(tenths * 0.1f);
                    sliderFineAccum -= tenths * SLIDER_FINE_PX_PER_TENTH;
                }
            } else {
                sliderFineMode = false;
                sliderFineAccum = 0.0;
                applyVOffsetFromSliderX(toLocalX(mouseX));
            }
            return true;
        }
        if (viewportCtrlDragMode != 0) {
            float[] yDir = viewport3D.projectAxisScreenDir(0f, 1f, 0f);
            double proj = (Math.hypot(yDir[0], yDir[1]) > 0.2f)
                    ? ((dragX * yDir[0] + dragY * yDir[1]) / uiScale)
                    : (-dragY / uiScale);
            viewportCtrlAccum += proj;
            int tenths = (int) (viewportCtrlAccum / VIEWPORT_FINE_PX_PER_TENTH);
            if (tenths != 0) {
                if (viewportCtrlDragMode == 1) {
                    session.stepVerticalOffset(tenths * 0.1f);
                } else {
                    session.stepWallHeight(tenths * 0.1f);
                }
                viewportCtrlAccum -= tenths * VIEWPORT_FINE_PX_PER_TENTH;
            }
            return true;
        }

        if (orbiting3D) {
            viewport3D.orbit(dragX / uiScale, dragY / uiScale);
            return true;
        }
        if (panning3D) {
            viewport3D.pan(dragX / uiScale, dragY / uiScale);
            return true;
        }
        if (session.isStrokeActive() && button == 0) {
            if (session.isView2DMode()) {
                FreePaintRoofCanvasSession.Canvas2DRect cr = session.compute2DCanvasRect(VIEW_X, VIEW_Y, VIEW_W, VIEW_H);
                int[] hit2D = session.pick2DStitchedPixel(toLocalX(mouseX), toLocalY(mouseY), cr);
                if (hit2D != null) {
                    session.continueStitchedStroke(session.activeSurface(), hit2D[0], hit2D[1]);
                }
            } else {
                var hit = viewport3D.pick(mouseX, mouseY, livePreviewConfig(), session.isPreviewAcCutout());
                if (hit != null) {
                    session.continue3DStroke(hit.slot(), hit.px(), hit.py());
                }
            }
            return true;
        }
        return false;
    }
}
