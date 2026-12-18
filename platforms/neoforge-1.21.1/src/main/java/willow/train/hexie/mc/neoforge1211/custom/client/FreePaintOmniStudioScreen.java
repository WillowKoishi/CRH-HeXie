package willow.train.hexie.mc.neoforge1211.custom.client;

import java.io.IOException;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.custom.paint.CrhPanelBinaryCodec;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintOmniCanvasSession;
import willow.train.hexie.custom.paint.FreePaintOmniGeometry;
import willow.train.hexie.custom.paint.PaintCanvasSession.PixelGrid;
import willow.train.hexie.custom.paint.PaintTypes.OmniFaceMode;
import willow.train.hexie.custom.paint.PaintTypes.OmniUvMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/** Omni paint controls and preview layout. */
public final class FreePaintOmniStudioScreen
        extends FacePaintStudioScreen<OmniConfig, FreePaintOmniCanvasSession, FreePaintOmni3DViewportV3> {
    private static final int WIN_W = 540;
    private static final int WIN_H = 342;
    private static final int RIGHT_X = 344;
    private static final int VIEW_W = 224;
    private static final int VIEW_H = 170;

    private static final Layout LAYOUT = new Layout(WIN_W, WIN_H,
            new Rect(VIEW_X, VIEW_Y, VIEW_W, VIEW_H),
            new PaintPresetList(PaintPresetList.Style.OMNI,
                    new Rect(RIGHT_X + 6, 76, WIN_W - RIGHT_X - 12, 172),
                    new Rect(RIGHT_X + 6, 256, 116, 18),
                    new Rect(RIGHT_X + 126, 256, WIN_W - RIGHT_X - 132, 18),
                    new Rect(RIGHT_X + 6, 280, WIN_W - RIGHT_X - 12, 18)));

    private boolean metricsOffsetTab = false; // false = Size W/H/D, true = Offset X/Y/Z
    private int draggingAxisSlider = -1; // -1 none, 0=X, 1=Y, 2=Z
    private int viewportCtrlLockedAxis = -1;
    private float viewportCtrlNormX = 0f, viewportCtrlNormY = 0f, viewportCtrlNormZ = 0f;
    private int viewportCtrlHorizAxis = 0, viewportCtrlHorizSign = 1;
    private int viewportCtrlVertAxis = 1, viewportCtrlVertSign = -1;
    private double viewportCtrlAccumH = 0.0;
    private double viewportCtrlAccumV = 0.0;
    private FreePaintOmni3DViewportV3.PickHit lastHoverHit = null;

    public FreePaintOmniStudioScreen(OmniConfig initial, Consumer<OmniConfig> onApply) {
        this(initial, "", FreePaintEntranceAnimator.WorldAnchor.NONE, onApply);
    }

    public FreePaintOmniStudioScreen(OmniConfig initial,
                                     FreePaintEntranceAnimator.WorldAnchor worldAnchor,
                                     Consumer<OmniConfig> onApply) {
        this(initial, "", worldAnchor, onApply);
    }

    public FreePaintOmniStudioScreen(OmniConfig initial,
                                     String titleSuffix,
                                     FreePaintEntranceAnimator.WorldAnchor worldAnchor,
                                     Consumer<OmniConfig> onApply) {
        super("gui.hexie.free_paint_omni", titleSuffix, LAYOUT,
                new FreePaintOmniCanvasSession(initial, CustomClientAssetCache::getRawBlob),
                new FreePaintOmni3DViewportV3(), worldAnchor, CustomClientAssetCache::savedOmniPresets, onApply);
    }

    @Override
    void exportPresetToFile(PaintPresetEntry entry) {
        if (entry == null || !entry.isOmni() || entry.omniConfig() == null) return;
        try {
            CrhPanelBinaryCodec.OmniData data = FreePaintOmniCanvasSession.buildCrhOmniDataFromPreset(
                    entry, CustomClientAssetCache::getRawBlob, CrhPanelStorage.currentAuthorName());
            CrhPanelStorage.SaveOutcome out = CrhPanelStorage.saveOmniToLibrary(data, entry.name());
            setStatus(tr("gui.hexie.free_paint_roof.share_exported",
                    out.file().getFileName().toString(), out.byteSize()));
        } catch (IOException | RuntimeException ex) {
            setStatus(ex.getMessage());
        }
    }

    @Override
    void openSharePopup() {
        sharePopup = new CrhOmniSharePopup(width, height, currentPresetName(),
                () -> session.toCrhOmniData(currentPresetName(), CrhPanelStorage.currentAuthorName()),
                imported -> {
                    session.importCrhOmniData(imported);
                    sharePopup = null;
                    syncNameBoxFromSession();
                    flushSessionStatus();
                }, () -> sharePopup = null);
    }

    @Override
    void resetGeometryDrag() {
        draggingAxisSlider = -1;
        viewportCtrlLockedAxis = -1;
        viewportCtrlAccumH = 0.0;
        viewportCtrlAccumV = 0.0;
    }

    @Override
    void selectSurfaceByIndex(int index) {
        PaintFace face = PaintFace.values()[index];
        session.setActiveFace(face);
        if (!session.isView2DMode()) viewport3D.snapToFace(face);
    }

    @Override
    void prepareEntrance() {
        OmniConfig liveCfg = session.livePreviewConfig();
        viewport3D.prepareTargetForEntrance(
                screenWinX, screenWinY, uiScale,
                VIEW_X, VIEW_Y, VIEW_W, VIEW_H,
                session.revision(), liveCfg, session::displayPixelsFor);
    }

    @Override
    void renderEntrance(GuiGraphics gui, float progress, boolean landed) {
        OmniConfig liveCfg = session.livePreviewConfig();
        if (landed) {
            entranceAnimator.renderOmniLandedOverlay(gui, width, height, viewport3D, liveCfg);
        } else {
            entranceAnimator.renderOmniOverlay(gui, width, height, viewport3D, liveCfg, progress);
        }
    }

    @Override
    void renderWindowLocal(GuiGraphics gui, int mouseX, int mouseY,
                                   int screenMouseX, int screenMouseY, float partialTick,
                                   boolean hideViewportBody) {
        boolean modalOpen = hasModalPopup();
        renderFrame(gui, mouseX, mouseY, RIGHT_X);
        AquaTheme.drawPopupButton(gui, font, 281, PRIMARY_ROW, 122, 16, uvModeLabel(),
                hit(mouseX, mouseY, 281, PRIMARY_ROW, 122, 16), session.uvMode() == OmniUvMode.STRETCH_FIT);
        AquaTheme.drawPopupButton(gui, font, 407, PRIMARY_ROW, 125, 16, faceModeLabel(),
                hit(mouseX, mouseY, 407, PRIMARY_ROW, 125, 16), session.faceMode() != OmniFaceMode.INDEPENDENT_6);

        AquaTheme.drawSegmentedControl(gui, font, 242, FACE_ROW, 16,
                new String[]{tr("gui.hexie.free_paint.cam_reset")}, new int[]{44}, -1, mouseX, mouseY);
        AquaTheme.drawSegmentedControl(gui, font, 290, FACE_ROW, 16,
                new String[]{viewport3D.isShadingEnabled()
                        ? tr("gui.hexie.free_paint.lit") : tr("gui.hexie.free_paint.unlit")},
                new int[]{48}, viewport3D.isShadingEnabled() ? -1 : 0, mouseX, mouseY);
        AquaTheme.drawSegmentedControl(gui, font, 342, FACE_ROW, 16,
                new String[]{tr("gui.hexie.free_paint_omni.no_collision")},
                new int[]{52}, session.isNoCollision() ? 0 : -1, mouseX, mouseY);
        AquaTheme.drawSegmentedControl(gui, font, 398, FACE_ROW, 16,
                new String[]{tr("gui.hexie.free_paint.wrap_sides")}, new int[]{134}, -1, mouseX, mouseY);

        OmniConfig liveCfg = session.livePreviewConfig();
        PixelGrid grid = faceGrid(liveCfg);
        renderPalette(gui, mouseX, mouseY, grid, 275, 124);
        renderDimensions(gui);

        gui.fill(VIEW_X - 1, VIEW_Y - 1, VIEW_X + VIEW_W + 1, VIEW_Y + VIEW_H + 1, 0xFF6B7482);
        gui.hLine(VIEW_X - 1, VIEW_X + VIEW_W, VIEW_Y + VIEW_H + 1, 0xCCFFFFFF);
        if (!session.isView2DMode()) {
            lastHoverHit = (modalOpen || hideViewportBody)
                    ? null : viewport3D.pick(screenMouseX, screenMouseY, liveCfg);
            viewport3D.render(
                    gui, screenWinX, screenWinY, uiScale,
                    VIEW_X, VIEW_Y, VIEW_W, VIEW_H,
                    session.revision(), liveCfg, session.isShowGrid(),
                    session.activeFace(), lastHoverHit, hideViewportBody,
                    session::displayPixelsFor);
            if (!hideViewportBody && (viewportCtrlDragMode != 0 || (draggingAxisSlider >= 0 && hasControlDown()))) {
                String ctrlHud = buildCtrlFineHud();
                gui.fill(VIEW_X + 3, VIEW_Y + 3, VIEW_X + VIEW_W - 3, VIEW_Y + 15, 0xCC164A8A);
                gui.renderOutline(VIEW_X + 3, VIEW_Y + 3, VIEW_W - 6, 12, 0xFF6AB3FF);
                AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, ctrlHud, VIEW_W - 12),
                        VIEW_X + VIEW_W / 2, VIEW_Y + 5, 0xFFFFFFFF);
            }
            String hud = hideViewportBody
                    ? tr(entranceAnimator.currentStyle().langKey())
                    : lastHoverHit != null
                            ? faceShortLabel(lastHoverHit.face()) + " (" + lastHoverHit.px() + "," + lastHoverHit.py() + ") · "
                                    + PaintLimits.formatTenth(session.sizeX()) + "×" + PaintLimits.formatTenth(session.sizeY()) + "×" + PaintLimits.formatTenth(session.sizeZ())
                            : tr("gui.hexie.free_paint.viewport_hint");
            gui.fill(VIEW_X + 3, VIEW_Y + VIEW_H - 13, VIEW_X + VIEW_W - 3, VIEW_Y + VIEW_H - 2, 0xA8121720);
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, hud, VIEW_W - 10),
                    VIEW_X + 6, VIEW_Y + VIEW_H - 11, 0xFFE3ECF8);
        } else {
            lastHoverHit = null;
            render2DCanvas(gui, mouseX, mouseY, grid);
        }

        renderMetricsInspector(gui, mouseX, mouseY);

        renderPresets(gui, mouseX, mouseY, partialTick);
        renderFooter(gui, mouseX, mouseY, "gui.hexie.free_paint_omni.footer_hint");
    }

    private void renderDimensions(GuiGraphics gui) {
        String dimInfo = PaintLimits.formatTenth(session.sizeX()) + "×" + PaintLimits.formatTenth(session.sizeY()) + "×" + PaintLimits.formatTenth(session.sizeZ())
                + "  (" + PaintLimits.formatSignedTenth(session.offsetX()) + "," + PaintLimits.formatSignedTenth(session.offsetY())
                + "," + PaintLimits.formatSignedTenth(session.offsetZ()) + ")";
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, dimInfo, 90),
                54, 295, AquaTheme.TEXT_SECONDARY);
    }

    // A pixel-locked cuboid can show a cropped rectangle of its square backing texture.
    private record ProjectedGrid(int x, int y, int width, int height, int cellSize,
                                 int columns, int rows) implements PixelGrid {}

    @Override
    PixelGrid faceGrid() {
        return faceGrid(session.livePreviewConfig());
    }

    private PixelGrid faceGrid(OmniConfig config) {
        PaintFace active = session.activeFace();
        int cols = FreePaintOmniGeometry.effectivePixelWidth(active, config);
        int rows = FreePaintOmniGeometry.effectivePixelHeight(active, config);
        int cell = Math.max(4, Math.min((VIEW_W - 12) / cols, (VIEW_H - 18) / rows));
        int w = cols * cell;
        int h = rows * cell;
        return new ProjectedGrid(VIEW_X + (VIEW_W - w) / 2, VIEW_Y + (VIEW_H - h) / 2, w, h, cell, cols, rows);
    }

    @Override
    FreePaintOmni3DViewportV3.PickHit pickFace(double screenX, double screenY) {
        return viewport3D.pick(screenX, screenY, session.livePreviewConfig());
    }

    @Override
    void startGeometryDrag(int mode, double screenX, double screenY) {
        var hit = pickFace(screenX, screenY);
        beginViewportCtrlDrag(mode, hit == null ? null : hit.face());
    }

    private void renderMetricsInspector(GuiGraphics gui, int mouseX, int mouseY) {
        int bx = VIEW_X, by = 236, bw = VIEW_W, bh = 74;
        AquaTheme.drawGroupBox(gui, bx, by, bw, bh);

        // Top row: [尺寸 W/H/D | 位移 X/Y/Z] segmented tabs + 3 quick preset capsules
        AquaTheme.drawSegmentedControl(gui, font, bx + 4, by + 4, 15,
                new String[]{tr("gui.hexie.free_paint_omni.tab_size"), tr("gui.hexie.free_paint_omni.tab_offset")},
                new int[]{56, 56}, metricsOffsetTab ? 1 : 0, mouseX, mouseY);
        String[] quick = metricsOffsetTab
                ? new String[]{tr("gui.hexie.free_paint_omni.align_center"),
                        tr("gui.hexie.free_paint_omni.align_bottom"),
                        tr("gui.hexie.free_paint_omni.align_back")}
                : new String[]{tr("gui.hexie.free_paint_omni.preset_cube"),
                        tr("gui.hexie.free_paint_omni.preset_pillar"),
                        tr("gui.hexie.free_paint_omni.preset_box")};
        AquaTheme.drawSegmentedControl(gui, font, bx + 120, by + 4, 15,
                quick, new int[]{33, 33, 34}, -1, mouseX, mouseY);

        int[] dots = {0xFFE5484D, 0xFF30A46C, 0xFF3B82F6};
        float[] vals = metricsOffsetTab
                ? new float[]{session.offsetX(), session.offsetY(), session.offsetZ()}
                : new float[]{session.sizeX(), session.sizeY(), session.sizeZ()};
        float minV = metricsOffsetTab ? OmniConfig.MIN_OFFSET : OmniConfig.MIN_SIZE;
        float maxV = metricsOffsetTab ? OmniConfig.MAX_OFFSET : OmniConfig.MAX_SIZE;
        String[] axisNames = metricsOffsetTab
                ? new String[]{tr("gui.hexie.free_paint_omni.off_x", PaintLimits.formatSignedTenth(session.offsetX())),
                        tr("gui.hexie.free_paint_omni.off_y", PaintLimits.formatSignedTenth(session.offsetY())),
                        tr("gui.hexie.free_paint_omni.off_z", PaintLimits.formatSignedTenth(session.offsetZ()))}
                : new String[]{tr("gui.hexie.free_paint_omni.size_x", PaintLimits.formatTenth(session.sizeX())),
                        tr("gui.hexie.free_paint_omni.size_y", PaintLimits.formatTenth(session.sizeY())),
                        tr("gui.hexie.free_paint_omni.size_z", PaintLimits.formatTenth(session.sizeZ()))};

        for (int i = 0; i < 3; i++) {
            int ry = by + 22 + i * 16;
            gui.fill(bx + 6, ry + 5, bx + 10, ry + 9, dots[i]);
            boolean fineActive = draggingAxisSlider == i && hasControlDown();
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, axisNames[i], 42),
                    bx + 13, ry + 3, fineActive ? AquaTheme.TEXT_HEADER_NAVY : AquaTheme.TEXT_PRIMARY);
            drawBtn(gui, bx + 54, ry, 14, 14, "-", mouseX, mouseY, false);
            float norm = (vals[i] - minV) / Math.max(1.0f, maxV - minV);
            boolean hov = draggingAxisSlider == i || hit(mouseX, mouseY, bx + 71, ry, 130, 14);
            AquaTheme.drawAquaSlider(gui, bx + 71, ry, 130, norm, hov);
            drawBtn(gui, bx + 204, ry, 14, 14, "+", mouseX, mouseY, false);
        }
    }

    private void applyAxisFromSliderX(int axis, double mx) {
        double sliderX = VIEW_X + 71.0;
        double sliderW = 130.0;
        double norm = Mth.clamp((mx - sliderX - 7.0) / (sliderW - 14.0), 0.0, 1.0);
        if (metricsOffsetTab) {
            float v = Math.round(OmniConfig.MIN_OFFSET + norm * (OmniConfig.MAX_OFFSET - OmniConfig.MIN_OFFSET));
            setOffsetAxis(axis, v);
        } else {
            float v = Math.round(OmniConfig.MIN_SIZE + norm * (OmniConfig.MAX_SIZE - OmniConfig.MIN_SIZE));
            setSizeAxis(axis, v);
        }
    }

    private void setSizeAxis(int axis, float value) {
        if (axis == 0) session.setSizeX(value);
        else if (axis == 1) session.setSizeY(value);
        else session.setSizeZ(value);
    }

    private void setOffsetAxis(int axis, float value) {
        if (axis == 0) session.setOffsetX(value);
        else if (axis == 1) session.setOffsetY(value);
        else session.setOffsetZ(value);
    }

    private void stepSizeAxis(int axis, float delta) {
        if (axis == 0) session.stepSizeX(delta);
        else if (axis == 1) session.stepSizeY(delta);
        else session.stepSizeZ(delta);
    }

    private void stepOffsetAxis(int axis, float delta) {
        if (axis == 0) session.stepOffsetX(delta);
        else if (axis == 1) session.stepOffsetY(delta);
        else session.stepOffsetZ(delta);
    }

    private void stepAxis(int axis, float delta) {
        if (metricsOffsetTab) stepOffsetAxis(axis, delta);
        else stepSizeAxis(axis, delta);
    }

    private void beginViewportCtrlDrag(int mode, @Nullable PaintFace clickedFace) {
        viewportCtrlDragMode = mode;
        viewportCtrlAccumH = 0.0;
        viewportCtrlAccumV = 0.0;
        viewportCtrlLockedAxis = -1;
        metricsOffsetTab = (mode == 1);

        if (mode == 2 && clickedFace != null) {
            switch (clickedFace) {
                case RIGHT -> { viewportCtrlLockedAxis = 0; viewportCtrlNormX = 1f; viewportCtrlNormY = 0f; viewportCtrlNormZ = 0f; }
                case LEFT  -> { viewportCtrlLockedAxis = 0; viewportCtrlNormX = -1f; viewportCtrlNormY = 0f; viewportCtrlNormZ = 0f; }
                case TOP   -> { viewportCtrlLockedAxis = 1; viewportCtrlNormX = 0f; viewportCtrlNormY = 1f; viewportCtrlNormZ = 0f; }
                case BOTTOM -> { viewportCtrlLockedAxis = 1; viewportCtrlNormX = 0f; viewportCtrlNormY = -1f; viewportCtrlNormZ = 0f; }
                case FRONT -> { viewportCtrlLockedAxis = 2; viewportCtrlNormX = 0f; viewportCtrlNormY = 0f; viewportCtrlNormZ = 1f; }
                case BACK  -> { viewportCtrlLockedAxis = 2; viewportCtrlNormX = 0f; viewportCtrlNormY = 0f; viewportCtrlNormZ = -1f; }
            }
        }

        float[][] dirs = {
                viewport3D.projectAxisScreenDir(1f, 0f, 0f),
                viewport3D.projectAxisScreenDir(0f, 1f, 0f),
                viewport3D.projectAxisScreenDir(0f, 0f, 1f)
        };
        int hAxis = 0;
        float bestH = -1f;
        for (int a = 0; a < 3; a++) {
            float ax = Math.abs(dirs[a][0]);
            if (ax > bestH) { bestH = ax; hAxis = a; }
        }
        int vAxis = 1;
        float bestV = -1f;
        for (int a = 0; a < 3; a++) {
            if (a == hAxis) continue;
            float ay = Math.abs(dirs[a][1]);
            if (ay > bestV) { bestV = ay; vAxis = a; }
        }
        viewportCtrlHorizAxis = hAxis;
        viewportCtrlHorizSign = dirs[hAxis][0] >= 0f ? 1 : -1;
        viewportCtrlVertAxis = vAxis;
        viewportCtrlVertSign = dirs[vAxis][1] >= 0f ? 1 : -1;
    }

    private void handleViewportCtrlDrag(double dx, double dy) {
        if (viewportCtrlDragMode == 2 && viewportCtrlLockedAxis >= 0) {
            float[] dir = viewport3D.projectAxisScreenDir(viewportCtrlNormX, viewportCtrlNormY, viewportCtrlNormZ);
            double proj = (dx * dir[0] + dy * dir[1]) / uiScale;
            viewportCtrlAccumH += proj;
            int tenths = (int) (viewportCtrlAccumH / VIEWPORT_FINE_PX_PER_TENTH);
            if (tenths != 0) {
                stepSizeAxis(viewportCtrlLockedAxis, tenths * 0.1f);
                viewportCtrlAccumH -= tenths * VIEWPORT_FINE_PX_PER_TENTH;
            }
            return;
        }
        viewportCtrlAccumH += (dx / uiScale) * viewportCtrlHorizSign;
        viewportCtrlAccumV += (dy / uiScale) * viewportCtrlVertSign;
        int tenthsH = (int) (viewportCtrlAccumH / VIEWPORT_FINE_PX_PER_TENTH);
        int tenthsV = (int) (viewportCtrlAccumV / VIEWPORT_FINE_PX_PER_TENTH);
        if (tenthsH != 0) {
            if (viewportCtrlDragMode == 1) stepOffsetAxis(viewportCtrlHorizAxis, tenthsH * 0.1f);
            else stepSizeAxis(viewportCtrlHorizAxis, tenthsH * 0.1f);
            viewportCtrlAccumH -= tenthsH * VIEWPORT_FINE_PX_PER_TENTH;
        }
        if (tenthsV != 0) {
            if (viewportCtrlDragMode == 1) stepOffsetAxis(viewportCtrlVertAxis, tenthsV * 0.1f);
            else stepSizeAxis(viewportCtrlVertAxis, tenthsV * 0.1f);
            viewportCtrlAccumV -= tenthsV * VIEWPORT_FINE_PX_PER_TENTH;
        }
    }

    private String buildCtrlFineHud() {
        String[] axisNames = {"X", "Y", "Z"};
        if (viewportCtrlDragMode == 1) {
            return tr("gui.hexie.free_paint_omni.ctrl_pos_hud",
                    PaintLimits.formatSignedTenth(session.offsetX()), PaintLimits.formatSignedTenth(session.offsetY()), PaintLimits.formatSignedTenth(session.offsetZ()));
        }
        if (viewportCtrlDragMode == 2) {
            if (viewportCtrlLockedAxis >= 0) {
                return tr("gui.hexie.free_paint_omni.ctrl_size_axis_hud",
                        axisNames[viewportCtrlLockedAxis], PaintLimits.formatTenth(session.sizeX()), PaintLimits.formatTenth(session.sizeY()), PaintLimits.formatTenth(session.sizeZ()));
            }
            return tr("gui.hexie.free_paint_omni.ctrl_size_hud",
                    PaintLimits.formatTenth(session.sizeX()), PaintLimits.formatTenth(session.sizeY()), PaintLimits.formatTenth(session.sizeZ()));
        }
        return metricsOffsetTab
                ? tr("gui.hexie.free_paint_omni.ctrl_pos_hud",
                        PaintLimits.formatSignedTenth(session.offsetX()), PaintLimits.formatSignedTenth(session.offsetY()), PaintLimits.formatSignedTenth(session.offsetZ()))
                : tr("gui.hexie.free_paint_omni.ctrl_size_hud",
                        PaintLimits.formatTenth(session.sizeX()), PaintLimits.formatTenth(session.sizeY()), PaintLimits.formatTenth(session.sizeZ()));
    }

    private String uvModeLabel() {
        return session.uvMode() == OmniUvMode.STRETCH_FIT
                ? tr("gui.hexie.free_paint_omni.uv_stretch")
                : tr("gui.hexie.free_paint_omni.uv_pixel_lock");
    }

    private String faceModeLabel() {
        return switch (session.faceMode()) {
            case INDEPENDENT_6 -> tr("gui.hexie.free_paint_omni.face_independent");
            case ALL_SAME -> tr("gui.hexie.free_paint_omni.face_all_same");
            case TOP_BOTTOM_SIDES -> tr("gui.hexie.free_paint_omni.face_top_bot_sides");
        };
    }

    @Override
    boolean clickFaceOptions(double mx, double my) {
        if (hit(mx, my, 281, PRIMARY_ROW, 122, 16)) {
            session.cycleUvMode();
            return true;
        }
        if (hit(mx, my, 407, PRIMARY_ROW, 125, 16)) {
            session.cycleFaceMode();
            return true;
        }
        if (hit(mx, my, 242, FACE_ROW, 44, 16)) {
            resetCamera();
            return true;
        }
        if (hit(mx, my, 290, FACE_ROW, 48, 16)) {
            viewport3D.toggleShading();
            return true;
        }
        if (hit(mx, my, 342, FACE_ROW, 52, 16)) {
            session.toggleNoCollision();
            return true;
        }
        if (hit(mx, my, 398, FACE_ROW, 134, 16)) {
            session.copyActiveFaceToAll();
            flushSessionStatus();
            return true;
        }
        return false;
    }

    @Override
    boolean clickGeometry(double mx, double my) {
        int bx = VIEW_X, by = 236;
        if (hit(mx, my, bx + 4, by + 4, 56, 15)) { metricsOffsetTab = false; return true; }
        if (hit(mx, my, bx + 60, by + 4, 56, 15)) { metricsOffsetTab = true; return true; }
        if (hit(mx, my, bx + 120, by + 4, 33, 15)) {
            if (metricsOffsetTab) session.alignCenter(); else session.applyPresetCube();
            return true;
        }
        if (hit(mx, my, bx + 153, by + 4, 33, 15)) {
            if (metricsOffsetTab) session.alignBottom(); else session.applyPresetPillar();
            return true;
        }
        if (hit(mx, my, bx + 186, by + 4, 34, 15)) {
            if (metricsOffsetTab) session.alignBack(); else session.applyPresetBox();
            return true;
        }

        float stepDelta = hasControlDown() ? 0.1f : 1.0f;
        for (int i = 0; i < 3; i++) {
            int ry = by + 22 + i * 16;
            if (hit(mx, my, bx + 54, ry, 14, 14)) { stepAxis(i, -stepDelta); return true; }
            if (hit(mx, my, bx + 71, ry, 130, 14)) {
                draggingAxisSlider = i;
                sliderFineAccum = 0.0;
                sliderFineMode = hasControlDown();
                if (!sliderFineMode) applyAxisFromSliderX(i, mx);
                return true;
            }
            if (hit(mx, my, bx + 204, ry, 14, 14)) { stepAxis(i, stepDelta); return true; }
        }
        return false;
    }

    @Override
    boolean dragStudio(double screenMx, double screenMy, int button, double dx, double dy) {
        if (draggingAxisSlider >= 0) {
            if (hasControlDown()) {
                if (!sliderFineMode) { sliderFineMode = true; sliderFineAccum = 0.0; }
                sliderFineAccum += (dx / uiScale);
                int tenths = (int) (sliderFineAccum / SLIDER_FINE_PX_PER_TENTH);
                if (tenths != 0) {
                    stepAxis(draggingAxisSlider, tenths * 0.1f);
                    sliderFineAccum -= tenths * SLIDER_FINE_PX_PER_TENTH;
                }
            } else {
                sliderFineMode = false;
                sliderFineAccum = 0.0;
                applyAxisFromSliderX(draggingAxisSlider, toLocalX(screenMx));
            }
            return true;
        }
        if (viewportCtrlDragMode != 0) {
            handleViewportCtrlDrag(dx, dy);
            return true;
        }

        return dragCanvas(screenMx, screenMy, button, dx, dy);
    }
}
