package willow.train.hexie.mc.neoforge1211.custom.client;

import java.io.IOException;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import willow.train.hexie.custom.paint.CrhPanelBinaryCodec;
import willow.train.hexie.custom.paint.FreePaintCanvasSession;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.PaintCanvasSession.PixelGrid;
import willow.train.hexie.custom.paint.PaintTypes.PaintBackMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintSideMode;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/** Panel paint controls and preview layout. */
public final class FreePaintStudioScreen
        extends FacePaintStudioScreen<PanelConfig, FreePaintCanvasSession, FreePaint3DViewportV3> {
    // Mac OS X 10.4 Tiger Graphics Studio layout
    private static final int WIN_W = 528;
    private static final int WIN_H = 324;
    private static final int RIGHT_X = 332;
    private static final int VIEW_W = 212;
    private static final int VIEW_H = 178;

    private static final Layout LAYOUT = new Layout(WIN_W, WIN_H,
            new Rect(VIEW_X, VIEW_Y, VIEW_W, VIEW_H),
            new PaintPresetList(PaintPresetList.Style.PANEL,
                    new Rect(RIGHT_X + 6, 76, WIN_W - RIGHT_X - 12, 154),
                    new Rect(RIGHT_X + 6, 236, 114, 18),
                    new Rect(RIGHT_X + 124, 236, 64, 18),
                    new Rect(RIGHT_X + 6, 260, WIN_W - RIGHT_X - 12, 18)));

    private boolean draggingThicknessSlider = false;
    private boolean draggingOffsetSlider = false;
    private double viewportCtrlAccum = 0.0;
    private FreePaint3DViewportV3.PickHit lastHoverHit = null;

    public FreePaintStudioScreen(PanelConfig initial, Consumer<PanelConfig> onApply) {
        this(initial, "", FreePaintEntranceAnimator.WorldAnchor.NONE, onApply);
    }

    public FreePaintStudioScreen(PanelConfig initial,
                                 FreePaintEntranceAnimator.WorldAnchor worldAnchor,
                                 Consumer<PanelConfig> onApply) {
        this(initial, "", worldAnchor, onApply);
    }

    public FreePaintStudioScreen(PanelConfig initial,
                                 String titleSuffix,
                                 FreePaintEntranceAnimator.WorldAnchor worldAnchor,
                                 Consumer<PanelConfig> onApply) {
        super("gui.hexie.free_paint", titleSuffix, LAYOUT,
                new FreePaintCanvasSession(initial, CustomClientAssetCache::getRawBlob),
                new FreePaint3DViewportV3(), worldAnchor, CustomClientAssetCache::savedPanelPresets, onApply);
    }

    @Override
    void exportPresetToFile(PaintPresetEntry entry) {
        if (entry == null || !entry.isFlatPanel()) return;
        try {
            CrhPanelBinaryCodec.PanelData data = FreePaintCanvasSession.buildCrhPanelDataFromPreset(
                    entry, CustomClientAssetCache::getRawBlob, CrhPanelStorage.currentAuthorName());
            CrhPanelStorage.SaveOutcome out = CrhPanelStorage.saveToLibrary(data, entry.name());
            setStatus(tr("gui.hexie.free_paint.share_exported_ok",
                    out.file().getFileName().toString(),
                    CrhPanelStorage.formatBytes(out.byteSize()),
                    CrhPanelStorage.formatCodecSummary(out.chosenCodecs())));
        } catch (IOException | RuntimeException ex) {
            setStatus(tr("gui.hexie.free_paint.share_export_fail", ex.getMessage()));
        }
    }

    @Override
    void openSharePopup() {
        sharePopup = new CrhPanelSharePopup(width, height, currentPresetName(),
                () -> session.toCrhPanelData(currentPresetName(), CrhPanelStorage.currentAuthorName()),
                imported -> {
                    session.importCrhPanelData(imported);
                    sharePopup = null;
                    syncNameBoxFromSession();
                    flushSessionStatus();
                }, () -> sharePopup = null);
    }

    @Override
    void resetGeometryDrag() {
        draggingThicknessSlider = false;
        draggingOffsetSlider = false;
        viewportCtrlAccum = 0.0;
    }

    @Override
    void selectSurfaceByIndex(int index) {
        PaintFace face = PaintFace.values()[index];
        session.setActiveFace(face);
        if (!session.isView2DMode()) viewport3D.snapToFace(face);
    }

    @Override
    void prepareEntrance() {
        viewport3D.prepareTargetForEntrance(
                screenWinX, screenWinY, uiScale,
                VIEW_X, VIEW_Y, VIEW_W, VIEW_H,
                session.revision(), session.resolutionSize(), session::displayPixelsFor);
    }

    @Override
    void renderEntrance(GuiGraphics gui, float progress, boolean landed) {
        if (landed) {
            entranceAnimator.renderLandedOverlay(gui, width, height, viewport3D,
                    session.thickness(), session.depthOffset());
        } else {
            entranceAnimator.renderOverlay(gui, width, height, viewport3D,
                    session.thickness(), session.depthOffset(), progress);
        }
    }

    @Override
    void renderWindowLocal(GuiGraphics gui, int mouseX, int mouseY,
                                   int screenMouseX, int screenMouseY, float partialTick,
                                   boolean hideViewportBody) {
        boolean modalOpen = hasModalPopup();
        renderFrame(gui, mouseX, mouseY, RIGHT_X);
        AquaTheme.drawPopupButton(gui, font, 281, PRIMARY_ROW, 118, 16, backModeLabel(),
                hit(mouseX, mouseY, 281, PRIMARY_ROW, 118, 16), session.backMode() != PaintBackMode.INDEPENDENT);
        AquaTheme.drawPopupButton(gui, font, 403, PRIMARY_ROW, 117, 16, sideModeLabel(),
                hit(mouseX, mouseY, 403, PRIMARY_ROW, 117, 16), session.sideMode() != PaintSideMode.AUTO_EDGE);

        AquaTheme.drawSegmentedControl(gui, font, 244, FACE_ROW, 16,
                new String[]{tr("gui.hexie.free_paint.cam_reset")}, new int[]{48}, -1, mouseX, mouseY);
        AquaTheme.drawSegmentedControl(gui, font, 298, FACE_ROW, 16,
                new String[]{viewport3D.isShadingEnabled()
                        ? tr("gui.hexie.free_paint.lit") : tr("gui.hexie.free_paint.unlit")},
                new int[]{54}, viewport3D.isShadingEnabled() ? -1 : 0, mouseX, mouseY);
        AquaTheme.drawSegmentedControl(gui, font, 358, FACE_ROW, 16,
                new String[]{tr("gui.hexie.free_paint.wrap_sides")}, new int[]{162}, -1, mouseX, mouseY);

        PixelGrid grid = faceGrid();
        renderPalette(gui, mouseX, mouseY, grid, 274, 107);

        gui.fill(VIEW_X - 1, VIEW_Y - 1, VIEW_X + VIEW_W + 1, VIEW_Y + VIEW_H + 1, 0xFF6B7482);
        gui.hLine(VIEW_X - 1, VIEW_X + VIEW_W, VIEW_Y + VIEW_H + 1, 0xCCFFFFFF);
        if (!session.isView2DMode()) {
            lastHoverHit = (modalOpen || hideViewportBody)
                    ? null
                    : viewport3D.pick(screenMouseX, screenMouseY,
                            session.resolutionSize(), session.thickness(), session.depthOffset());
            viewport3D.render(
                    gui, screenWinX, screenWinY, uiScale,
                    VIEW_X, VIEW_Y, VIEW_W, VIEW_H,
                    session.revision(), session.resolutionSize(), session.thickness(), session.depthOffset(),
                    session.isShowGrid(), session.activeFace(), lastHoverHit, hideViewportBody,
                    session::displayPixelsFor);
            if (!hideViewportBody && (viewportCtrlDragMode != 0
                    || ((draggingThicknessSlider || draggingOffsetSlider) && hasControlDown()))) {
                boolean isPos = viewportCtrlDragMode == 1 || (viewportCtrlDragMode == 0 && draggingOffsetSlider);
                String ctrlHud = isPos
                        ? tr("gui.hexie.free_paint.ctrl_offset_hud", PaintLimits.formatSignedTenth(session.depthOffset()))
                        : tr("gui.hexie.free_paint.ctrl_thickness_hud", PaintLimits.formatTenth(session.thickness()));
                gui.fill(VIEW_X + 3, VIEW_Y + 3, VIEW_X + VIEW_W - 3, VIEW_Y + 15, 0xCC164A8A);
                gui.renderOutline(VIEW_X + 3, VIEW_Y + 3, VIEW_W - 6, 12, 0xFF6AB3FF);
                AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, ctrlHud, VIEW_W - 12),
                        VIEW_X + VIEW_W / 2, VIEW_Y + 5, 0xFFFFFFFF);
            }
            String hud = hideViewportBody
                    ? tr(entranceAnimator.currentStyle().langKey())
                    : lastHoverHit != null
                            ? faceShortLabel(lastHoverHit.face()) + " (" + lastHoverHit.px() + "," + lastHoverHit.py() + ")"
                            : tr("gui.hexie.free_paint.viewport_hint");
            gui.fill(VIEW_X + 3, VIEW_Y + VIEW_H - 13, VIEW_X + VIEW_W - 3, VIEW_Y + VIEW_H - 2, 0xA8121720);
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, hud, VIEW_W - 10),
                    VIEW_X + 6, VIEW_Y + VIEW_H - 11, 0xFFE3ECF8);
        } else {
            lastHoverHit = null;
            render2DCanvas(gui, mouseX, mouseY, grid);
        }

        renderGeometryControls(gui, mouseX, mouseY);

        renderPresets(gui, mouseX, mouseY, partialTick);
        renderFooter(gui, mouseX, mouseY, "gui.hexie.free_paint.footer_hint_3d");
    }

    @Override
    PixelGrid faceGrid() {
        return session.compute2DCanvasRect(VIEW_X, VIEW_Y, VIEW_W, VIEW_H);
    }

    @Override
    FreePaint3DViewportV3.PickHit pickFace(double screenX, double screenY) {
        return viewport3D.pick(screenX, screenY, session.resolutionSize(), session.thickness(), session.depthOffset());
    }

    @Override
    void startGeometryDrag(int mode, double screenX, double screenY) {
        viewportCtrlDragMode = mode;
        viewportCtrlAccum = 0.0;
    }

    /** Keynote / Preview Metrics Inspector NSBox with interactive Aqua Crystal-Orb Sliders + fine steppers. */
    private void renderGeometryControls(GuiGraphics gui, int mouseX, int mouseY) {
        int bx = VIEW_X;
        int by = 244;
        int bw = VIEW_W;
        int bh = 49;
        AquaTheme.drawGroupBox(gui, bx, by, bw, bh);

        float thickness = session.thickness();
        float depthOffset = session.depthOffset();

        // Row 1: Thickness (1..16)
        int r1y = by + 4;
        boolean tFine = draggingThicknessSlider && hasControlDown();
        AquaTheme.drawText(gui, font,
                AquaTheme.trimText(font, tr("gui.hexie.free_paint.thickness", PaintLimits.formatTenth(thickness)), 58),
                bx + 6, r1y + 3, tFine ? AquaTheme.TEXT_HEADER_NAVY : AquaTheme.TEXT_PRIMARY);
        drawBtn(gui, bx + 64, r1y, 15, 14, "-", mouseX, mouseY, false);
        float tNorm = (thickness - PaintLimits.MIN_THICKNESS)
                / Math.max(1.0f, PaintLimits.MAX_THICKNESS - PaintLimits.MIN_THICKNESS);
        boolean tSliderHov = draggingThicknessSlider || hit(mouseX, mouseY, bx + 82, r1y, 106, 14);
        AquaTheme.drawAquaSlider(gui, bx + 82, r1y, 106, tNorm, tSliderHov);
        drawBtn(gui, bx + 191, r1y, 15, 14, "+", mouseX, mouseY, false);

        // Row 2: Depth Offset (-8 .. +(16 - thickness))
        int r2y = by + 20;
        float maxOff = Math.max(0.0f, 16.0f - thickness);
        float minOff = PaintLimits.MIN_DEPTH_OFFSET;
        boolean oFine = draggingOffsetSlider && hasControlDown();
        AquaTheme.drawText(gui, font,
                AquaTheme.trimText(font, tr("gui.hexie.free_paint.offset", PaintLimits.formatSignedTenth(depthOffset)), 58),
                bx + 6, r2y + 3, oFine ? AquaTheme.TEXT_HEADER_NAVY : AquaTheme.TEXT_PRIMARY);
        drawBtn(gui, bx + 64, r2y, 15, 14, "-", mouseX, mouseY, false);
        float oNorm = (depthOffset - minOff) / Math.max(1.0f, maxOff - minOff);
        boolean oSliderHov = draggingOffsetSlider || hit(mouseX, mouseY, bx + 82, r2y, 106, 14);
        AquaTheme.drawAquaSlider(gui, bx + 82, r2y, 106, oNorm, oSliderHov);
        drawBtn(gui, bx + 191, r2y, 15, 14, "+", mouseX, mouseY, false);

        AquaTheme.drawTextCentered(gui, font,
                AquaTheme.trimText(font, tr("gui.hexie.free_paint.geom_live_hint"), bw - 8),
                bx + bw / 2, by + 37, AquaTheme.TEXT_SECONDARY);
    }

    private void applyThicknessFromSliderX(double mx) {
        double sliderX = VIEW_X + 82.0;
        double sliderW = 106.0;
        double norm = Mth.clamp((mx - sliderX - 7.0) / (sliderW - 14.0), 0.0, 1.0);
        float next = Math.round(PaintLimits.MIN_THICKNESS
                + norm * (PaintLimits.MAX_THICKNESS - PaintLimits.MIN_THICKNESS));
        session.setThickness(next);
    }

    private void applyOffsetFromSliderX(double mx) {
        double sliderX = VIEW_X + 82.0;
        double sliderW = 106.0;
        float minOff = PaintLimits.MIN_DEPTH_OFFSET;
        float maxOff = Math.max(0.0f, 16.0f - session.thickness());
        double norm = Mth.clamp((mx - sliderX - 7.0) / (sliderW - 14.0), 0.0, 1.0);
        float next = Math.round(minOff + norm * (maxOff - minOff));
        session.setDepthOffset(next);
    }

    private String backModeLabel() {
        return switch (session.backMode()) {
            case INDEPENDENT -> tr("gui.hexie.free_paint.back_independent");
            case MIRROR_FRONT -> tr("gui.hexie.free_paint.back_mirror");
            case DEFAULT_25G_BACK -> tr("gui.hexie.free_paint.back_25g");
        };
    }

    private String sideModeLabel() {
        return switch (session.sideMode()) {
            case AUTO_EDGE -> tr("gui.hexie.free_paint.side_auto");
            case UNIFIED_SIDE -> tr("gui.hexie.free_paint.side_unified");
            case INDEPENDENT_SIDES -> tr("gui.hexie.free_paint.side_independent");
        };
    }

    @Override
    boolean clickFaceOptions(double mx, double my) {
        if (hit(mx, my, 281, PRIMARY_ROW, 118, 16)) {
            session.cycleBackMode();
            return true;
        }
        if (hit(mx, my, 403, PRIMARY_ROW, 117, 16)) {
            session.cycleSideMode();
            return true;
        }
        if (hit(mx, my, 244, FACE_ROW, 48, 16)) {
            resetCamera();
            return true;
        }
        if (hit(mx, my, 298, FACE_ROW, 54, 16)) {
            viewport3D.toggleShading();
            return true;
        }
        if (hit(mx, my, 358, FACE_ROW, 162, 16)) {
            session.wrapFrontEdgesToSides();
            flushSessionStatus();
            return true;
        }
        return false;
    }

    @Override
    boolean clickGeometry(double mx, double my) {
        int r1y = 248;
        float stepDelta = hasControlDown() ? 0.1f : 1.0f;
        if (hit(mx, my, VIEW_X + 64, r1y, 15, 14)) {
            session.stepThickness(-stepDelta);
            return true;
        }
        if (hit(mx, my, VIEW_X + 82, r1y, 106, 14)) {
            draggingThicknessSlider = true;
            sliderFineAccum = 0.0;
            sliderFineMode = hasControlDown();
            if (!sliderFineMode) {
                applyThicknessFromSliderX(mx);
            }
            return true;
        }
        if (hit(mx, my, VIEW_X + 191, r1y, 15, 14)) {
            session.stepThickness(stepDelta);
            return true;
        }
        int r2y = 264;
        if (hit(mx, my, VIEW_X + 64, r2y, 15, 14)) {
            session.stepDepthOffset(-stepDelta);
            return true;
        }
        if (hit(mx, my, VIEW_X + 82, r2y, 106, 14)) {
            draggingOffsetSlider = true;
            sliderFineAccum = 0.0;
            sliderFineMode = hasControlDown();
            if (!sliderFineMode) {
                applyOffsetFromSliderX(mx);
            }
            return true;
        }
        if (hit(mx, my, VIEW_X + 191, r2y, 15, 14)) {
            session.stepDepthOffset(stepDelta);
            return true;
        }
        return false;
    }

    @Override
    boolean dragStudio(double screenMx, double screenMy, int button, double dx, double dy) {
        if (draggingThicknessSlider) {
            if (hasControlDown()) {
                if (!sliderFineMode) { sliderFineMode = true; sliderFineAccum = 0.0; }
                sliderFineAccum += (dx / uiScale);
                int tenths = (int) (sliderFineAccum / SLIDER_FINE_PX_PER_TENTH);
                if (tenths != 0) {
                    session.stepThickness(tenths * 0.1f);
                    sliderFineAccum -= tenths * SLIDER_FINE_PX_PER_TENTH;
                }
            } else {
                sliderFineMode = false;
                sliderFineAccum = 0.0;
                applyThicknessFromSliderX(toLocalX(screenMx));
            }
            return true;
        }
        if (draggingOffsetSlider) {
            if (hasControlDown()) {
                if (!sliderFineMode) { sliderFineMode = true; sliderFineAccum = 0.0; }
                sliderFineAccum += (dx / uiScale);
                int tenths = (int) (sliderFineAccum / SLIDER_FINE_PX_PER_TENTH);
                if (tenths != 0) {
                    session.stepDepthOffset(tenths * 0.1f);
                    sliderFineAccum -= tenths * SLIDER_FINE_PX_PER_TENTH;
                }
            } else {
                sliderFineMode = false;
                sliderFineAccum = 0.0;
                applyOffsetFromSliderX(toLocalX(screenMx));
            }
            return true;
        }
        if (viewportCtrlDragMode != 0) {
            float[] nDir = viewport3D.projectAxisScreenDir(0f, 0f, 1f);
            double proj = (Math.hypot(nDir[0], nDir[1]) > 0.2f)
                    ? ((dx * nDir[0] + dy * nDir[1]) / uiScale)
                    : (dx / uiScale);
            viewportCtrlAccum += proj;
            int tenths = (int) (viewportCtrlAccum / VIEWPORT_FINE_PX_PER_TENTH);
            if (tenths != 0) {
                if (viewportCtrlDragMode == 1) {
                    session.stepDepthOffset(tenths * 0.1f);
                } else {
                    session.stepThickness(tenths * 0.1f);
                }
                viewportCtrlAccum -= tenths * VIEWPORT_FINE_PX_PER_TENTH;
            }
            return true;
        }

        return dragCanvas(screenMx, screenMy, button, dx, dy);
    }
}
