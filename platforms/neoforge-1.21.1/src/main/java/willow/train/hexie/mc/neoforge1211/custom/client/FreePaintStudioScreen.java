package willow.train.hexie.mc.neoforge1211.custom.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.custom.paint.CrhPanelBinaryCodec;
import willow.train.hexie.custom.paint.FreePaintCanvasSession;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.ImageCropResampler;
import willow.train.hexie.custom.paint.PaintTypes.PaintBackMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.custom.paint.PaintTypes.PaintSideMode;
import willow.train.hexie.mc.neoforge1211.base.client.AquaColorPicker;
import willow.train.hexie.mc.neoforge1211.base.client.AquaEditBox;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeGenieEffectBridge;

/**
 * Thin NeoForge 1.21.1 Mac OS X 10.4 Tiger Aqua 3D+2D Free Paint Panel (随心画 / 随心涂) Pixel Studio shell.
 *
 * <p>Delegates 100% of 6-face pixel buffers, tools, 12 railway swatches, 48-step undo/redo,
 * transforms, front-edge side wrap, resolution resampling, 2D canvas layout/picking, PNG/SHA-256
 * export, and {@code .crhpanel} conversion to {@code :core} {@link FreePaintCanvasSession};
 * 3D viewport rendering to {@link FreePaint3DViewportV3}; 6-style world fly-in to
 * {@link FreePaintEntranceAnimator}; and Aqua Genie window transitions to
 * {@link NeoForgeGenieEffectBridge}.</p>
 */
public final class FreePaintStudioScreen extends Screen {
    // Mac OS X 10.4 Tiger Graphics Studio layout
    private static final int WIN_W = 528;
    private static final int WIN_H = 324;
    private static final int HEADER_H = 20;
    private static final int TOP_AREA_H = 56;
    private static final int LEFT_W = 108;
    private static final int RIGHT_X = 332;
    private static final int FOOTER_H = 26;
    private static final int VIEW_X = 114;
    private static final int VIEW_Y = 62;
    private static final int VIEW_W = 212;
    private static final int VIEW_H = 178;
    private static final int PRESET_VISIBLE_ROWS = 6;

    private static final double SLIDER_FINE_PX_PER_TENTH = 4.0;
    private static final double VIEWPORT_FINE_PX_PER_TENTH = 3.0;

    private final FreePaintCanvasSession session;
    private final String titleSuffix;
    private final Consumer<PanelConfig> onApply;
    private final FreePaintEntranceAnimator.WorldAnchor worldAnchor;

    private final NeoForgeGenieEffectBridge genieEffect = new NeoForgeGenieEffectBridge();
    private final FreePaint3DViewportV3 viewport3D = new FreePaint3DViewportV3();
    private final FreePaintEntranceAnimator entranceAnimator = new FreePaintEntranceAnimator();
    private final Runnable presetListener = this::clampPresetScroll;

    private boolean entranceStarted = false;
    private boolean genieOpenTriggered = false;

    // Screen-space origin and responsive scale factor
    private int screenWinX;
    private int screenWinY;
    private int scaledWinW = WIN_W;
    private int scaledWinH = WIN_H;
    private float uiScale = 1.0f;

    private boolean orbiting3D = false;
    private boolean panning3D = false;
    private boolean draggingThicknessSlider = false;
    private boolean draggingOffsetSlider = false;
    private boolean sliderFineMode = false;
    private double sliderFineAccum = 0.0;
    private int viewportCtrlDragMode = 0; // 0=none, 1=Ctrl+Left offset, 2=Ctrl+Right thickness
    private double viewportCtrlAccum = 0.0;
    private FreePaint3DViewportV3.PickHit lastHoverHit = null;

    private int presetScroll = 0;
    private String statusMsg = "";
    private long statusUntilMs = 0L;

    private AquaEditBox presetNameBox;
    private AquaColorPicker colorPicker;
    private CarriageTexturePickerPopup texturePicker;
    private ImageImportCropOverlay cropOverlay;
    private CrhPanelSharePopup sharePopup;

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
        super(Component.translatable("gui.hexie.free_paint.title"));
        this.session = new FreePaintCanvasSession(
                initial != null ? initial : PanelConfig.DEFAULT,
                CustomClientAssetCache::getRawBlob);
        this.titleSuffix = titleSuffix != null ? titleSuffix : "";
        this.worldAnchor = worldAnchor != null ? worldAnchor : FreePaintEntranceAnimator.WorldAnchor.NONE;
        this.onApply = onApply;
    }

    private boolean hasModal() {
        return colorPicker != null || texturePicker != null || cropOverlay != null || sharePopup != null;
    }

    private double toLocalX(double screenX) {
        return (screenX - screenWinX) / uiScale;
    }

    private double toLocalY(double screenY) {
        return (screenY - screenWinY) / uiScale;
    }

    private String currentPresetName() {
        return presetNameBox != null ? presetNameBox.getValue().trim() : session.presetName();
    }

    private void syncNameBoxFromSession() {
        if (presetNameBox != null) {
            presetNameBox.setValue(session.presetName());
        }
    }

    private void syncDirtyFaces() {
        Set<PaintFace> dirty = session.consumeDirtyFaces();
        if (dirty.isEmpty()) return;
        for (PaintFace face : dirty) {
            viewport3D.markFaceDirty(face);
        }
    }

    private void setStatus(String msg) {
        this.statusMsg = msg != null ? msg : "";
        this.statusUntilMs = System.currentTimeMillis() + 3500L;
    }

    private void flushSessionStatus() {
        FreePaintCanvasSession.StatusHint hint = session.consumeStatus();
        if (hint == null) return;
        if (hint.arg().isEmpty()) {
            if ("gui.hexie.free_paint.share_imported_ok".equals(hint.langKey())) {
                setStatus(tr(hint.langKey(), tr("gui.hexie.free_paint.default_preset_name")));
            } else {
                setStatus(tr(hint.langKey()));
            }
        } else {
            setStatus(tr(hint.langKey(), hint.arg()));
        }
    }

    private void clampPresetScroll() {
        int maxScroll = Math.max(0, CustomClientAssetCache.savedPanelPresets().size() - PRESET_VISIBLE_ROWS);
        presetScroll = Math.max(0, Math.min(presetScroll, maxScroll));
    }

    @Override
    protected void init() {
        String existingName = presetNameBox != null ? presetNameBox.getValue() : session.presetName();
        super.init();

        float sx = (width - 8.0f) / (float) WIN_W;
        float sy = (height - 8.0f) / (float) WIN_H;
        uiScale = Math.max(0.45f, Math.min(1.0f, Math.min(sx, sy)));
        scaledWinW = Math.round(WIN_W * uiScale);
        scaledWinH = Math.round(WIN_H * uiScale);
        screenWinX = Math.max(2, (width - scaledWinW) / 2);
        screenWinY = Math.max(2, (height - scaledWinH) / 2);

        // AquaEditBox lives in logical window coordinates and is rendered inside the scaled pose stack.
        presetNameBox = new AquaEditBox(font, RIGHT_X + 6, 236, 114, 18,
                Component.translatable("gui.hexie.free_paint.preset_name"));
        presetNameBox.setMaxLength(PaintLimits.MAX_PRESET_NAME_LENGTH);
        presetNameBox.setValue(existingName != null ? existingName : "");
        presetNameBox.setHint(Component.translatable("gui.hexie.free_paint.preset_name_hint"));
        addWidget(presetNameBox);

        if (!entranceStarted) {
            entranceStarted = true;
            CustomClientAssetCache.addPresetChangeListener(presetListener);
            if (!session.isView2DMode() && worldAnchor.valid()) {
                entranceAnimator.startRandom(worldAnchor);
            } else {
                genieOpenTriggered = true;
                genieEffect.startOpen();
                entranceAnimator.startRandom(worldAnchor);
            }
        } else if (genieEffect.isClosing()) {
            finishClosingNow();
        } else if (genieEffect.isOpening()) {
            genieEffect.finishImmediately();
        }
        clampPresetScroll();
    }

    @Override
    public void onClose() {
        entranceAnimator.finishImmediately();
        closePopups();
        if (genieEffect.isClosing()) {
            finishClosingNow();
            return;
        }
        endAllInteractions();
        setDragging(false);
        clearFocus();
        if (!genieOpenTriggered) {
            finishClosingNow();
            return;
        }
        genieEffect.startClose();
    }

    private void finishClosingNow() {
        genieEffect.finishImmediately();
        super.onClose();
    }

    private void closePopups() {
        if (cropOverlay != null) {
            cropOverlay.close();
            cropOverlay = null;
        }
        if (sharePopup != null) {
            sharePopup.close();
            sharePopup = null;
        }
        colorPicker = null;
        texturePicker = null;
    }

    private void endAllInteractions() {
        session.endStroke();
        orbiting3D = false;
        panning3D = false;
        draggingThicknessSlider = false;
        draggingOffsetSlider = false;
        sliderFineMode = false;
        sliderFineAccum = 0.0;
        viewportCtrlDragMode = 0;
        viewportCtrlAccum = 0.0;
    }

    @Override
    public void removed() {
        CustomClientAssetCache.removePresetChangeListener(presetListener);
        closePopups();
        endAllInteractions();
        genieEffect.close();
        super.removed();
    }

    // ---- Preset & Export Actions (Delegated to :core FreePaintCanvasSession) ----

    private void exportPresetQuick(PaintPresetEntry entry) {
        if (entry == null || !entry.isFlatPanel()) return;
        try {
            CrhPanelBinaryCodec.PanelData data = FreePaintCanvasSession.buildCrhPanelDataFromPreset(
                    entry, CustomClientAssetCache::getRawBlob, CrhPanelStorage.currentAuthorName());
            CrhPanelStorage.SaveOutcome out = CrhPanelStorage.saveToLibrary(data, entry.name());
            setStatus(tr("gui.hexie.free_paint.share_exported_ok",
                    out.file().getFileName().toString(),
                    CrhPanelStorage.formatBytes(out.byteSize()),
                    CrhPanelStorage.formatCodecSummary(out.chosenCodecs())));
        } catch (Throwable ex) {
            setStatus(tr("gui.hexie.free_paint.share_export_fail", ex.getMessage()));
        }
    }

    private void commitApplyAndClose() {
        try {
            session.setPresetName(currentPresetName());
            FreePaintCanvasSession.ExportedPanel exported = session.exportConfig(
                    CustomClientAssetCache::serverKnowsHash,
                    CustomClientAssetCache::putLocalBlob);
            for (Map.Entry<String, byte[]> entry : exported.dirtyPngBlobs().entrySet()) {
                CustomNetworkHandlers.sendAssetUpload(AssetKind.PAINT_PNG, entry.getKey(), entry.getValue());
                CustomClientAssetCache.markServerKnowsHash(entry.getKey());
            }
            PanelConfig result = exported.config();
            CustomClientAssetCache.setActiveBrushPanelConfig(result);
            if (onApply != null) {
                onApply.accept(result);
            }
            onClose();
        } catch (IOException ex) {
            setStatus(tr("gui.hexie.free_paint.encode_failed", ex.getMessage()));
        }
    }

    private void commitSavePreset() {
        try {
            FreePaintCanvasSession.ExportedPanel exported = session.exportForPresetSave(
                    currentPresetName(),
                    tr("gui.hexie.free_paint.default_preset_name"),
                    CustomClientAssetCache::serverKnowsHash,
                    CustomClientAssetCache::putLocalBlob);
            PanelConfig withPreset = exported.config();
            if (presetNameBox != null) {
                presetNameBox.setValue(withPreset.presetName());
            }
            CustomNetworkHandlers.sendPaintPresetSavePanel(
                    withPreset.presetId(),
                    withPreset.presetName(),
                    withPreset,
                    exported.dirtyPngBlobs());
            CustomClientAssetCache.setActiveBrushPanelConfig(withPreset);
            setStatus(tr("gui.hexie.free_paint.preset_saved", withPreset.presetName()));
        } catch (IOException ex) {
            setStatus(tr("gui.hexie.free_paint.encode_failed", ex.getMessage()));
        }
    }

    // ---- Rendering ----

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Rendered inside render() to preserve Aqua Genie capture & transition cleanly.
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        syncDirtyFaces();
        float entranceT = entranceAnimator.updateFrame();
        boolean entranceActiveThisFrame = entranceAnimator.isActive();

        // Phase 1: Wait until the 3D panel reaches 72% arrival before launching the Genie window.
        if (!genieOpenTriggered) {
            viewport3D.prepareTargetForEntrance(
                    screenWinX, screenWinY, uiScale,
                    VIEW_X, VIEW_Y, VIEW_W, VIEW_H,
                    session.revision(), session.resolutionSize(), session::displayPixelsFor);
            if (!entranceActiveThisFrame || entranceAnimator.shouldTriggerGenie(entranceT)) {
                genieOpenTriggered = true;
                genieEffect.startOpen();
            } else {
                entranceAnimator.renderOverlay(
                        gui, width, height, viewport3D, session.thickness(), session.depthOffset(), entranceT);
                return;
            }
        }

        if (genieEffect.isAnimating()) {
            boolean wasClosing = genieEffect.isClosing();
            boolean stillAnimating = genieEffect.renderFrame(
                    gui, width, height, screenWinX, screenWinY, scaledWinW, scaledWinH,
                    InteractionHand.MAIN_HAND,
                    () -> renderScaledWindow(gui, -1000, -1000, partialTick, !wasClosing));
            if (stillAnimating) {
                if (!wasClosing && !session.isView2DMode()) {
                    if (entranceActiveThisFrame) {
                        entranceAnimator.renderOverlay(
                                gui, width, height, viewport3D, session.thickness(), session.depthOffset(), entranceT);
                    } else {
                        entranceAnimator.renderLandedOverlay(
                                gui, width, height, viewport3D, session.thickness(), session.depthOffset());
                    }
                }
                return;
            }
            if (wasClosing) {
                finishClosingNow();
                return;
            }
        }

        renderTransparentBackground(gui);
        boolean hideViewportBody = !session.isView2DMode() && entranceActiveThisFrame;
        renderScaledWindow(gui, mouseX, mouseY, partialTick, hideViewportBody);

        if (hideViewportBody) {
            entranceAnimator.renderOverlay(
                    gui, width, height, viewport3D, session.thickness(), session.depthOffset(), entranceT);
        }

        if (hasModal()) {
            gui.pose().pushPose();
            gui.pose().translate(0.0f, 0.0f, 400.0f);
            if (colorPicker != null) colorPicker.render(gui, font, mouseX, mouseY);
            if (texturePicker != null) texturePicker.render(gui, font, mouseX, mouseY);
            if (cropOverlay != null) cropOverlay.render(gui, font, mouseX, mouseY);
            if (sharePopup != null) sharePopup.render(gui, font, mouseX, mouseY);
            gui.pose().popPose();
        }
    }

    private void renderScaledWindow(GuiGraphics gui, int screenMouseX, int screenMouseY, float partialTick,
                                    boolean hideViewportBody) {
        int localMouseX = hasModal() ? -1000 : (int) Math.floor(toLocalX(screenMouseX));
        int localMouseY = hasModal() ? -1000 : (int) Math.floor(toLocalY(screenMouseY));

        gui.pose().pushPose();
        gui.pose().translate(screenWinX, screenWinY, 0.0f);
        if (uiScale < 0.999f) {
            gui.pose().scale(uiScale, uiScale, 1.0f);
        }
        renderWindowLocal(gui, localMouseX, localMouseY, screenMouseX, screenMouseY, partialTick, hideViewportBody);
        gui.pose().popPose();
    }

    private void renderWindowLocal(GuiGraphics gui, int mouseX, int mouseY,
                                   int screenMouseX, int screenMouseY, float partialTick,
                                   boolean hideViewportBody) {
        boolean modalOpen = hasModal();
        int effMx = modalOpen ? -1000 : mouseX;
        int effMy = modalOpen ? -1000 : mouseY;

        // 1. Rounded Mac OS X 10.4 Tiger window frame with pinstripe canvas & unified brushed-aluminum toolbar
        AquaTheme.drawWindowFrame(gui, 0, 0, WIN_W, WIN_H, HEADER_H, TOP_AREA_H, 0, FOOTER_H, true);
        gui.fillGradient(1, 8, WIN_W - 1, TOP_AREA_H, 0xFFE3E7EE, 0xFFC2C9D4);
        gui.hLine(8, WIN_W - 9, 1, AquaTheme.BORDER_HIGHLIGHT);
        gui.hLine(1, WIN_W - 2, TOP_AREA_H, 0xFF838C9A);
        gui.hLine(1, WIN_W - 2, TOP_AREA_H + 1, 0xAAFFFFFF);

        // Right Finder blue-gray Inspector Source-List backdrop + crisp vertical metallic dividers
        gui.fill(RIGHT_X, TOP_AREA_H + 1, WIN_W - 1, WIN_H - FOOTER_H, AquaTheme.SIDEBAR_BG);
        gui.vLine(LEFT_W, TOP_AREA_H + 1, WIN_H - FOOTER_H - 1, AquaTheme.BORDER_INNER);
        gui.vLine(LEFT_W + 1, TOP_AREA_H + 1, WIN_H - FOOTER_H - 1, 0x99FFFFFF);
        gui.vLine(RIGHT_X, TOP_AREA_H + 1, WIN_H - FOOTER_H - 1, AquaTheme.BORDER_INNER);

        // 2. Titlebar: Traffic-Light Stoplights + Live Swatch Proxy Icon + Engraved Title
        AquaTheme.drawTrafficLights(gui, 8, 6,
                hit(effMx, effMy, 8, 6, 8, 8),
                hit(effMx, effMy, 20, 6, 8, 8),
                hit(effMx, effMy, 32, 6, 8, 8));

        String header = titleSuffix.isEmpty() ? title.getString() : (title.getString() + " — " + titleSuffix);
        int titleW = AquaTheme.textWidth(font, header);
        int titleCx = WIN_W / 2 + 5;
        int proxyX = titleCx - titleW / 2 - 14;
        gui.fill(proxyX, 5, proxyX + 10, 15, 0xFF000000 | session.currentColorRgb());
        gui.fill(proxyX + 1, 6, proxyX + 9, 9, 0x38FFFFFF);
        gui.renderOutline(proxyX, 5, 10, 10, 0xFF5D6775);
        AquaTheme.drawTextCentered(gui, font, header, titleCx, 6.8f, 0xB8FFFFFF);
        AquaTheme.drawTextCentered(gui, font, header, titleCx, 6.0f, AquaTheme.TEXT_PRIMARY);

        // 3. Toolbar Row 1 (y = 20, h = 16): Segmented Controls + Action Capsules + NSPopUpButtons
        int r1 = 20;
        boolean view2D = session.isView2DMode();
        AquaTheme.drawSegmentedControl(gui, font, 8, r1, 16,
                new String[]{tr("gui.hexie.free_paint.mode_3d"), tr("gui.hexie.free_paint.mode_2d")},
                new int[]{42, 42}, view2D ? 1 : 0, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 97, r1, 16,
                new String[]{"16px", "32px"},
                new int[]{32, 32}, session.resolution() == PaintResolution.RES_32 ? 1 : 0, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 166, r1, 16,
                new String[]{tr("gui.hexie.free_paint.extract_btn"), tr("gui.hexie.free_paint.import_btn")},
                new int[]{58, 52}, -1, effMx, effMy);
        AquaTheme.drawPopupButton(gui, font, 281, r1, 118, 16, backModeLabel(),
                hit(effMx, effMy, 281, r1, 118, 16), session.backMode() != PaintBackMode.INDEPENDENT);
        AquaTheme.drawPopupButton(gui, font, 403, r1, 117, 16, sideModeLabel(),
                hit(effMx, effMy, 403, r1, 117, 16), session.sideMode() != PaintSideMode.AUTO_EDGE);

        // 4. Toolbar Row 2 (y = 38, h = 16): 6-Face Joined Segmented Control + Studio Controls
        int r2 = 38;
        PaintFace[] faces = PaintFace.values();
        String[] faceLabels = new String[faces.length];
        int[] faceWidths = {38, 38, 38, 38, 38, 38};
        int activeFaceIdx = 0;
        for (int i = 0; i < faces.length; i++) {
            faceLabels[i] = faceShortLabel(faces[i]);
            if (faces[i] == session.activeFace()) activeFaceIdx = i;
        }
        AquaTheme.drawSegmentedControl(gui, font, 8, r2, 16, faceLabels, faceWidths, activeFaceIdx, effMx, effMy);

        AquaTheme.drawSegmentedControl(gui, font, 244, r2, 16,
                new String[]{tr("gui.hexie.free_paint.cam_reset")}, new int[]{48}, -1, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 298, r2, 16,
                new String[]{viewport3D.isShadingEnabled()
                        ? tr("gui.hexie.free_paint.lit") : tr("gui.hexie.free_paint.unlit")},
                new int[]{54}, viewport3D.isShadingEnabled() ? -1 : 0, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 358, r2, 16,
                new String[]{tr("gui.hexie.free_paint.wrap_sides")}, new int[]{162}, -1, effMx, effMy);

        // 5. Left Column: Classic Aqua NSBox Tool / Transform / Color Palette
        renderLeftPanel(gui, effMx, effMy);

        // 6. Center Stage: Recessed Mac OS X Studio Viewport (3D Direct Painting or 2D Flat View)
        gui.fill(VIEW_X - 1, VIEW_Y - 1, VIEW_X + VIEW_W + 1, VIEW_Y + VIEW_H + 1, 0xFF6B7482);
        gui.hLine(VIEW_X - 1, VIEW_X + VIEW_W, VIEW_Y + VIEW_H + 1, 0xCCFFFFFF);
        if (!view2D) {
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
            render2DCanvas(gui, effMx, effMy, modalOpen);
        }

        // 7. Metrics Inspector NSBox beneath viewport: Interactive Aqua Crystal-Orb Sliders + Steppers
        renderGeometryControls(gui, effMx, effMy);

        // 8. Right Column: Mac OS X Tiger Source-List Preset Inspector Drawer
        renderRightPresetsPanel(gui, effMx, effMy, partialTick);

        // 9. Brushed-Silver Dialog Footer: Status Hint + Silver [Cancel] + Pulsing Blue Gel [Apply]
        int fy = WIN_H - FOOTER_H;
        if (!statusMsg.isEmpty() && System.currentTimeMillis() < statusUntilMs) {
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, statusMsg, 356),
                    12, fy + 9, AquaTheme.TEXT_HEADER_NAVY);
        } else {
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, tr("gui.hexie.free_paint.footer_hint_3d"), 356),
                    12, fy + 9, AquaTheme.TEXT_SECONDARY);
        }
        AquaTheme.drawAquaPill(gui, font, WIN_W - 152, fy + 4, 68, 18,
                Component.translatable("gui.cancel").getString(),
                hit(effMx, effMy, WIN_W - 152, fy + 4, 68, 18), false, false);
        AquaTheme.drawAquaPill(gui, font, WIN_W - 78, fy + 4, 70, 18,
                tr("gui.hexie.free_paint.apply"),
                hit(effMx, effMy, WIN_W - 78, fy + 4, 70, 18), true, true);
    }

    private void renderLeftPanel(GuiGraphics gui, int mouseX, int mouseY) {
        // Group 1: Tools NSBox (x=6..102, y=62..130)
        AquaTheme.drawGroupBox(gui, 6, 62, 96, 68);
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.tools"), 11, 65, AquaTheme.TEXT_HEADER_NAVY);

        FreePaintCanvasSession.Tool[] tools = FreePaintCanvasSession.Tool.values();
        for (int i = 0; i < tools.length; i++) {
            int bx = 10 + (i % 2) * 45;
            int by = 77 + (i / 2) * 17;
            drawBtn(gui, bx, by, 43, 15, tr(tools[i].langKey()), mouseX, mouseY, session.tool() == tools[i]);
        }

        // Group 2: Transform & History NSBox (x=6..102, y=134..182)
        AquaTheme.drawGroupBox(gui, 6, 134, 96, 48);
        int uy = 149;
        AquaTheme.drawSegmentedControl(gui, font, 10, uy - 10, 15,
                new String[]{"H↔", "V↕", "90°"}, new int[]{29, 29, 30}, -1, mouseX, mouseY);
        drawBtn(gui, 10, uy + 10, 30, 15, tr("gui.hexie.free_paint.grid"), mouseX, mouseY, session.isShowGrid());
        AquaTheme.drawSegmentedControl(gui, font, 42, uy + 10, 15,
                new String[]{"↩", "↪"}, new int[]{28, 28}, -1, mouseX, mouseY);

        // Group 3: Mac OS X Color Well & Railway Swatches NSBox (x=6..102, y=186..293)
        AquaTheme.drawGroupBox(gui, 6, 186, 96, 107);
        int curRgb = session.currentColorRgb();
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint.color"), 11, 189, AquaTheme.TEXT_HEADER_NAVY);
        AquaTheme.drawText(gui, font, String.format("#%06X", curRgb), 54, 189, AquaTheme.TEXT_SECONDARY);

        AquaTheme.drawClickableSwatch(gui, 10, 201, 88, 16, curRgb,
                hit(mouseX, mouseY, 10, 201, 88, 16));

        int py = 221;
        int swCount = FreePaintCanvasSession.swatchCount();
        for (int i = 0; i < swCount; i++) {
            int sx = 11 + (i % 4) * 22;
            int sy = py + (i / 4) * 16;
            int rgb = FreePaintCanvasSession.swatchRgb(i);
            AquaTheme.drawClickableSwatch(gui, sx, sy, 20, 14, rgb, hit(mouseX, mouseY, sx, sy, 20, 14));
            if (rgb == curRgb) {
                gui.renderOutline(sx - 1, sy - 1, 22, 16, AquaTheme.AQUA_BLUE);
            }
        }

        // Active face resolution badge at bottom of Color Well
        PaintFace active = session.activeFace();
        String faceInfo = faceShortLabel(active) + " · " + session.effectiveWidth(active) + "×" + session.effectiveHeight(active);
        gui.fill(10, 274, 98, 288, 0xFFD9E3F0);
        gui.renderOutline(10, 274, 88, 14, 0xFF9FB0C6);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, faceInfo, 84),
                54, 277, AquaTheme.TEXT_HEADER_NAVY);
    }

    private void render2DCanvas(GuiGraphics gui, int mouseX, int mouseY, boolean modalOpen) {
        gui.fill(VIEW_X, VIEW_Y, VIEW_X + VIEW_W, VIEW_Y + VIEW_H, 0xFF20252E);
        FreePaintCanvasSession.Canvas2DRect cr = session.compute2DCanvasRect(VIEW_X, VIEW_Y, VIEW_W, VIEW_H);
        int sz = session.resolutionSize();
        int cell = cr.cellSize();
        int[] display = session.displayPixelsFor(session.activeFace());
        boolean grid = session.isShowGrid();

        for (int y = 0; y < cr.effH(); y++) {
            for (int x = 0; x < cr.effW(); x++) {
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
        if (!locked && !modalOpen) {
            int[] hover = session.pick2DPixel(mouseX, mouseY, cr);
            if (hover != null) {
                gui.renderOutline(cr.x() + hover[0] * cell, cr.y() + hover[1] * cell, cell, cell, 0xFFFFFFFF);
            }
        }
        if (locked) {
            gui.fill(VIEW_X + 4, VIEW_Y + VIEW_H - 18, VIEW_X + VIEW_W - 4, VIEW_Y + VIEW_H - 2, 0xCC181E28);
            AquaTheme.drawTextCentered(gui, font, tr("gui.hexie.free_paint.back_readonly"),
                    VIEW_X + VIEW_W / 2, VIEW_Y + VIEW_H - 14, 0xFFE6C229);
        }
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

    private void renderRightPresetsPanel(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        int rx = RIGHT_X + 6;
        int rw = WIN_W - RIGHT_X - 12;

        List<PaintPresetEntry> presets = CustomClientAssetCache.savedPanelPresets();

        // Source-List header + Finder pill count badge
        AquaTheme.drawText(gui, font, Component.translatable("gui.hexie.free_paint.presets_title"),
                rx + 1, 62, AquaTheme.TEXT_HEADER_NAVY);
        String countStr = String.valueOf(presets.size());
        int cw = Math.max(16, AquaTheme.textWidth(font, countStr) + 8);
        int cx = rx + rw - cw;
        gui.fill(cx + 1, 61, cx + cw - 1, 72, 0xFF8EA1BC);
        gui.fill(cx, 62, cx + cw, 71, 0xFF8EA1BC);
        AquaTheme.drawTextCentered(gui, font, countStr, cx + cw / 2, 62.5f, 0xFFFFFFFF);

        // Recessed white Mac OS X Source-List table well (y=76..230)
        int listY = 76;
        int listH = 154;
        gui.fill(rx, listY, rx + rw, listY + listH, 0xFFFFFFFF);
        gui.renderOutline(rx, listY, rw, listH, AquaTheme.BORDER_INNER);
        gui.hLine(rx, rx + rw - 1, listY + listH, 0xAAFFFFFF);

        boolean hasScroll = presets.size() > PRESET_VISIBLE_ROWS;
        int innerW = hasScroll ? (rw - 10) : (rw - 2);
        int maxScroll = Math.max(0, presets.size() - PRESET_VISIBLE_ROWS);
        presetScroll = Math.max(0, Math.min(presetScroll, maxScroll));

        int rowH = 25;
        for (int i = 0; i < PRESET_VISIBLE_ROWS; i++) {
            int idx = presetScroll + i;
            if (idx >= presets.size()) break;
            PaintPresetEntry entry = presets.get(idx);
            PanelConfig pc = entry.panelConfig();
            if (pc == null) continue;
            int y0 = listY + 2 + i * rowH;
            int delX = rx + innerW - 16;
            int expX = rx + innerW - 33;
            boolean selected = !session.presetId().isEmpty() && entry.id().equals(session.presetId());
            boolean hov = hit(mouseX, mouseY, rx + 1, y0, innerW, rowH);

            if (selected) {
                RenderSystem.enableBlend();
                gui.blit(AquaTheme.ATLAS, rx + 1, y0, innerW, rowH, 0, 142, 128, 20, AquaTheme.TEX_W, AquaTheme.TEX_H);
                RenderSystem.disableBlend();
            } else if (hov) {
                RenderSystem.enableBlend();
                gui.blit(AquaTheme.ATLAS, rx + 1, y0, innerW, rowH, 132, 142, 64, 20, AquaTheme.TEX_W, AquaTheme.TEX_H);
                RenderSystem.disableBlend();
            } else if ((i & 1) == 1) {
                gui.fill(rx + 1, y0, rx + 1 + innerW, y0 + rowH, 0xFFF3F6FB);
            }

            // Glossy beveled swatch thumbnail
            int swX = rx + 5, swY = y0 + 5;
            gui.fill(swX, swY, swX + 14, swY + 14, 0xFF000000 | pc.edgeColorRgb());
            gui.fill(swX + 1, swY + 1, swX + 13, swY + 5, 0x33FFFFFF);
            gui.renderOutline(swX, swY, 14, 14, selected ? 0xDDFFFFFF : 0xFF7D8796);

            String label = AquaTheme.trimText(font, entry.name(), innerW - 58);
            if (selected) {
                AquaTheme.drawText(gui, font, label, rx + 23, y0 + 4.5f, 0x550C2B5C);
                AquaTheme.drawText(gui, font, label, rx + 23, y0 + 3.5f, 0xFFFFFFFF);
            } else {
                AquaTheme.drawText(gui, font, label, rx + 23, y0 + 3.5f, AquaTheme.TEXT_PRIMARY);
            }
            String meta = pc.resolution().size() + "px · T:" + PaintLimits.formatTenth(pc.thickness());
            AquaTheme.drawText(gui, font, meta, rx + 23, y0 + 14,
                    selected ? 0xFFE3F0FF : AquaTheme.TEXT_SECONDARY);

            // Export (↑) & Delete (×) mini Aqua pills
            boolean expHov = hit(mouseX, mouseY, expX, y0 + 5, 14, 14);
            AquaTheme.drawCompactPill(gui, expX, y0 + 5, 14, 14, expHov ? 2 : 0);
            AquaTheme.drawTextCentered(gui, font, "↑", expX + 7, y0 + 8, expHov ? 0xFFFFFFFF : AquaTheme.TEXT_HEADER_NAVY);

            boolean delHov = hit(mouseX, mouseY, delX, y0 + 5, 14, 14);
            if (delHov) {
                gui.fill(delX + 1, y0 + 5, delX + 13, y0 + 19, 0xFFD94A4A);
                gui.renderOutline(delX, y0 + 5, 14, 14, 0xFFA62828);
            } else {
                AquaTheme.drawCompactPill(gui, delX, y0 + 5, 14, 14, 0);
            }
            AquaTheme.drawTextCentered(gui, font, "×", delX + 7, y0 + 8, delHov ? 0xFFFFFFFF : AquaTheme.TEXT_SECONDARY);
        }

        if (presets.isEmpty()) {
            AquaTheme.drawTextCentered(gui, font, tr("gui.hexie.free_paint.no_presets"),
                    rx + rw / 2, listY + 72, AquaTheme.TEXT_DISABLED);
        }
        if (hasScroll) {
            AquaTheme.drawVerticalScrollbar(gui, rx + rw - 8, listY + 2, listH - 4,
                    presetScroll, maxScroll, PRESET_VISIBLE_ROWS, presets.size());
        }

        // Crisp white recessed AquaEditBox + Save & Share pills
        if (presetNameBox != null) {
            if (!hasModal()) {
                presetNameBox.render(gui, mouseX, mouseY, partialTick);
            } else {
                AquaTheme.blitNineSlice(gui, rx, 236, 114, 18, 0, 120, 64, 18, 4, 4);
                String val = presetNameBox.getValue();
                if (!val.isEmpty()) {
                    AquaTheme.drawText(gui, font, AquaTheme.trimText(font, val, 106), rx + 5, 241, AquaTheme.TEXT_PRIMARY);
                }
            }
        }
        AquaTheme.drawAquaPill(gui, font, rx + 118, 236, 64, 18,
                tr("gui.hexie.free_paint.save_preset"),
                hit(mouseX, mouseY, rx + 118, 236, 64, 18), true, false);
        AquaTheme.drawAquaPill(gui, font, rx, 260, rw, 18,
                tr("gui.hexie.free_paint.share_btn"),
                hit(mouseX, mouseY, rx, 260, rw, 18), false, false);
    }

    private void drawBtn(GuiGraphics gui, int bx, int by, int bw, int bh, String label, int mx, int my, boolean active) {
        boolean hov = hit(mx, my, bx, by, bw, bh);
        AquaTheme.drawAquaPill(gui, font, bx, by, bw, bh, label, hov, active, false);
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

    private static String faceShortLabel(PaintFace f) {
        return switch (f) {
            case FRONT -> tr("gui.hexie.free_paint.front");
            case BACK -> tr("gui.hexie.free_paint.back");
            case TOP -> tr("gui.hexie.free_paint.face_top");
            case BOTTOM -> tr("gui.hexie.free_paint.face_bottom");
            case LEFT -> tr("gui.hexie.free_paint.face_left");
            case RIGHT -> tr("gui.hexie.free_paint.face_right");
        };
    }

    // ---- Input Handling ----

    @Override
    public boolean mouseClicked(double screenMx, double screenMy, int button) {
        if (genieEffect.isAnimating()) return true;
        if (entranceAnimator.isActive()) {
            entranceAnimator.finishImmediately();
            if (!genieOpenTriggered) {
                genieOpenTriggered = true;
                genieEffect.startOpen();
            }
            return true;
        }
        if (sharePopup != null) return sharePopup.mouseClicked(screenMx, screenMy, button);
        if (cropOverlay != null) return cropOverlay.mouseClicked(screenMx, screenMy, button);
        if (texturePicker != null) return texturePicker.mouseClicked(screenMx, screenMy, button);
        if (colorPicker != null) {
            if (colorPicker.mouseClicked(screenMx, screenMy, button)) return true;
            colorPicker = null;
            return true;
        }

        double mx = toLocalX(screenMx);
        double my = toLocalY(screenMy);

        if (presetNameBox != null) {
            if (presetNameBox.mouseClicked(mx, my, button)) {
                setFocused(presetNameBox);
                presetNameBox.setFocused(true);
                return true;
            } else if (getFocused() == presetNameBox || presetNameBox.isFocused()) {
                presetNameBox.setFocused(false);
                setFocused(null);
            }
        }

        // Viewport interactions (3D or 2D)
        if (hit(mx, my, VIEW_X, VIEW_Y, VIEW_W, VIEW_H)) {
            if (!session.isView2DMode()) {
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
                    var hit = viewport3D.pick(screenMx, screenMy,
                            session.resolutionSize(), session.thickness(), session.depthOffset());
                    if (hit != null) {
                        if (hasAltDown()) {
                            session.setActiveFace(hit.face());
                            session.pickColor(hit.face(), hit.px(), hit.py(), false);
                        } else {
                            session.beginStroke(hit.face(), hit.px(), hit.py());
                            flushSessionStatus();
                        }
                    } else {
                        orbiting3D = true;
                    }
                    return true;
                }
            } else {
                FreePaintCanvasSession.Canvas2DRect cr = session.compute2DCanvasRect(VIEW_X, VIEW_Y, VIEW_W, VIEW_H);
                int[] p2 = session.pick2DPixel(mx, my, cr);
                if (p2 != null) {
                    if (button == 1 || (button == 0 && hasAltDown())) {
                        session.pickColor(session.activeFace(), p2[0], p2[1], false);
                        return true;
                    }
                    if (button == 0) {
                        session.beginStroke(session.activeFace(), p2[0], p2[1]);
                        flushSessionStatus();
                        return true;
                    }
                }
            }
        }

        if (button != 0) return false;

        // Traffic Lights: Red=Close, Yellow=Toggle 3D/2D, Green=Iso Reset (Shift+Green=Replay Entrance)
        if (hit(mx, my, 8, 6, 8, 8)) {
            onClose();
            return true;
        }
        if (hit(mx, my, 20, 6, 8, 8)) {
            session.toggleView2DMode();
            return true;
        }
        if (hit(mx, my, 32, 6, 8, 8)) {
            viewport3D.snapIsoReset();
            if (hasShiftDown() && !session.isView2DMode()) {
                entranceAnimator.startRandom(worldAnchor);
                setStatus(tr(entranceAnimator.currentStyle().langKey()));
            }
            return true;
        }

        // Toolbar Row 1 (y = 20, h = 16)
        int r1 = 20;
        if (hit(mx, my, 8, r1, 42, 16)) {
            if (session.isView2DMode()) session.toggleView2DMode();
            return true;
        }
        if (hit(mx, my, 50, r1, 42, 16)) {
            if (!session.isView2DMode()) session.toggleView2DMode();
            return true;
        }
        if (hit(mx, my, 97, r1, 32, 16)) {
            session.changeResolution(PaintResolution.RES_16);
            return true;
        }
        if (hit(mx, my, 129, r1, 32, 16)) {
            session.changeResolution(PaintResolution.RES_32);
            return true;
        }
        if (hit(mx, my, 166, r1, 58, 16)) {
            if (session.isFaceReadOnly(session.activeFace())) {
                setStatus(tr("gui.hexie.free_paint.back_readonly"));
                return true;
            }
            final PaintFace targetFace = session.activeFace();
            texturePicker = new CarriageTexturePickerPopup(width, height, session.resolutionSize(), pixels -> {
                session.applyExtractedTexture(targetFace, pixels);
                flushSessionStatus();
            }, () -> texturePicker = null);
            return true;
        }
        if (hit(mx, my, 224, r1, 52, 16)) {
            if (session.isFaceReadOnly(session.activeFace())) {
                setStatus(tr("gui.hexie.free_paint.back_readonly"));
                return true;
            }
            final PaintFace targetFace = session.activeFace();
            final int effW = session.effectiveWidth(targetFace);
            final int effH = session.effectiveHeight(targetFace);
            ImageImportCropOverlay.openFilePickerAsync(img -> {
                if (cropOverlay != null) cropOverlay.close();
                cropOverlay = new ImageImportCropOverlay(width, height, effW, effH, img, res -> {
                    session.applyImportedCrop(targetFace, new ImageCropResampler.CropResult(
                            res.width(), res.height(), res.argbPixels(), res.compositeAlpha()));
                    cropOverlay = null;
                    flushSessionStatus();
                }, () -> cropOverlay = null);
            }, this::setStatus);
            return true;
        }
        if (hit(mx, my, 281, r1, 118, 16)) {
            session.cycleBackMode();
            return true;
        }
        if (hit(mx, my, 403, r1, 117, 16)) {
            session.cycleSideMode();
            return true;
        }

        // Toolbar Row 2 (y = 38, h = 16): 6-Face Segmented Control + Cam Reset + Lit/Unlit + Wrap Sides
        int r2 = 38;
        int fx = 8;
        for (PaintFace f : PaintFace.values()) {
            if (hit(mx, my, fx, r2, 38, 16)) {
                session.setActiveFace(f);
                if (!session.isView2DMode()) viewport3D.snapToFace(f);
                return true;
            }
            fx += 38;
        }
        if (hit(mx, my, 244, r2, 48, 16)) {
            viewport3D.snapIsoReset();
            if (hasShiftDown() && !session.isView2DMode()) {
                entranceAnimator.startRandom(worldAnchor);
                setStatus(tr(entranceAnimator.currentStyle().langKey()));
            }
            return true;
        }
        if (hit(mx, my, 298, r2, 54, 16)) {
            viewport3D.toggleShading();
            return true;
        }
        if (hit(mx, my, 358, r2, 162, 16)) {
            session.wrapFrontEdgesToSides();
            flushSessionStatus();
            return true;
        }

        // Left tool panel (Tools NSBox + Transform/History NSBox + Color Well NSBox)
        FreePaintCanvasSession.Tool[] tools = FreePaintCanvasSession.Tool.values();
        for (int i = 0; i < tools.length; i++) {
            int bx = 10 + (i % 2) * 45;
            int by = 77 + (i / 2) * 17;
            if (hit(mx, my, bx, by, 43, 15)) {
                session.setTool(tools[i]);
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
        int swCount = FreePaintCanvasSession.swatchCount();
        for (int i = 0; i < swCount; i++) {
            int sx = 11 + (i % 4) * 22;
            int sy = py + (i / 4) * 16;
            if (hit(mx, my, sx, sy, 20, 14)) {
                session.selectSwatch(i);
                return true;
            }
        }

        // Center Metrics Inspector NSBox (y = 244..293): Interactive Aqua Sliders + Steppers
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

        // Right presets list
        int rx = RIGHT_X + 6;
        int rw = WIN_W - RIGHT_X - 12;
        List<PaintPresetEntry> presets = CustomClientAssetCache.savedPanelPresets();
        boolean hasScroll = presets.size() > PRESET_VISIBLE_ROWS;
        int innerW = hasScroll ? (rw - 10) : (rw - 2);
        int listY = 76;
        int rowH = 25;
        for (int i = 0; i < PRESET_VISIBLE_ROWS; i++) {
            int idx = presetScroll + i;
            if (idx >= presets.size()) break;
            PaintPresetEntry entry = presets.get(idx);
            int y0 = listY + 2 + i * rowH;
            int delX = rx + innerW - 16;
            int expX = rx + innerW - 33;
            if (hit(mx, my, delX, y0 + 5, 14, 14)) {
                CustomNetworkHandlers.sendPaintPresetDelete(entry.id());
                if (entry.id().equals(session.presetId())) {
                    session.setPresetId("");
                }
                return true;
            }
            if (hit(mx, my, expX, y0 + 5, 14, 14)) {
                exportPresetQuick(entry);
                return true;
            }
            if (hit(mx, my, rx + 1, y0, innerW - 36, rowH)) {
                if (session.loadPreset(entry, CustomClientAssetCache::getRawBlob)) {
                    syncNameBoxFromSession();
                    flushSessionStatus();
                }
                return true;
            }
        }

        if (hit(mx, my, rx + 118, 236, 64, 18)) {
            commitSavePreset();
            return true;
        }
        if (hit(mx, my, rx, 260, rw, 18)) {
            if (sharePopup != null) sharePopup.close();
            sharePopup = new CrhPanelSharePopup(
                    width, height, currentPresetName(),
                    () -> session.toCrhPanelData(currentPresetName(), CrhPanelStorage.currentAuthorName()),
                    imported -> {
                        sharePopup = null;
                        session.importCrhPanelData(imported);
                        syncNameBoxFromSession();
                        flushSessionStatus();
                    },
                    () -> sharePopup = null);
            return true;
        }

        int fy = WIN_H - FOOTER_H;
        if (hit(mx, my, WIN_W - 152, fy + 4, 68, 18)) {
            onClose();
            return true;
        }
        if (hit(mx, my, WIN_W - 78, fy + 4, 70, 18)) {
            commitApplyAndClose();
            return true;
        }

        return false;
    }

    @Override
    public boolean mouseDragged(double screenMx, double screenMy, int button, double dx, double dy) {
        if (genieEffect.isAnimating() || entranceAnimator.isActive()) return true;
        if (sharePopup != null) return true;
        if (cropOverlay != null) return cropOverlay.mouseDragged(screenMx, screenMy, button);
        if (colorPicker != null) return colorPicker.mouseDragged(screenMx, screenMy);
        if (texturePicker != null) return true;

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

        if (!session.isView2DMode()) {
            if (orbiting3D) {
                viewport3D.orbit(dx / uiScale, dy / uiScale);
                return true;
            }
            if (panning3D) {
                viewport3D.pan(dx / uiScale, dy / uiScale);
                return true;
            }
            if (session.isStrokeActive() && button == 0) {
                var hit = viewport3D.pick(screenMx, screenMy,
                        session.resolutionSize(), session.thickness(), session.depthOffset());
                if (hit != null) {
                    session.continueStroke(hit.face(), hit.px(), hit.py());
                    flushSessionStatus();
                }
                return true;
            }
        } else if (session.isStrokeActive() && button == 0) {
            FreePaintCanvasSession.Canvas2DRect cr = session.compute2DCanvasRect(VIEW_X, VIEW_Y, VIEW_W, VIEW_H);
            int[] p2 = session.pick2DPixel(toLocalX(screenMx), toLocalY(screenMy), cr);
            if (p2 != null) {
                session.continueStroke(session.activeFace(), p2[0], p2[1]);
                flushSessionStatus();
            }
            return true;
        }
        return super.mouseDragged(toLocalX(screenMx), toLocalY(screenMy), button, dx / uiScale, dy / uiScale);
    }

    @Override
    public boolean mouseReleased(double screenMx, double screenMy, int button) {
        if (genieEffect.isAnimating()) return true;
        if (sharePopup != null) return true;
        if (cropOverlay != null) return cropOverlay.mouseReleased();
        if (colorPicker != null) return colorPicker.mouseReleased();
        endAllInteractions();
        return super.mouseReleased(toLocalX(screenMx), toLocalY(screenMy), button);
    }

    @Override
    public boolean mouseScrolled(double screenMx, double screenMy, double scrollX, double scrollY) {
        if (genieEffect.isAnimating() || entranceAnimator.isActive()) return true;
        if (sharePopup != null) return sharePopup.mouseScrolled(scrollY);
        if (cropOverlay != null) return cropOverlay.mouseScrolled(scrollY);
        if (texturePicker != null) return texturePicker.mouseScrolled(scrollY);
        if (colorPicker != null) return true;

        double mx = toLocalX(screenMx);
        double my = toLocalY(screenMy);
        if (!session.isView2DMode() && hit(mx, my, VIEW_X, VIEW_Y, VIEW_W, VIEW_H)) {
            viewport3D.zoom(scrollY);
            return true;
        }
        int rx = RIGHT_X + 6, ry = 76, rw = WIN_W - RIGHT_X - 12;
        if (hit(mx, my, rx, ry, rw, 154)) {
            int maxScroll = Math.max(0, CustomClientAssetCache.savedPanelPresets().size() - PRESET_VISIBLE_ROWS);
            presetScroll = Math.max(0, Math.min(maxScroll, presetScroll + (scrollY < 0 ? 1 : -1)));
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (genieEffect.isAnimating()) return true;
        if (sharePopup != null) return sharePopup.charTyped(codePoint);
        if (texturePicker != null) return texturePicker.charTyped(codePoint);
        if (cropOverlay != null || colorPicker != null) return true;
        if (presetNameBox != null && presetNameBox.isFocused()) {
            return presetNameBox.charTyped(codePoint, modifiers);
        }
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (genieEffect.isAnimating()) {
            if (keyCode == 256) onClose();
            return true;
        }
        if (sharePopup != null) return sharePopup.keyPressed(keyCode);
        if (cropOverlay != null) return cropOverlay.keyPressed(keyCode);
        if (texturePicker != null) return texturePicker.keyPressed(keyCode);
        if (colorPicker != null) {
            if (keyCode == 256) {
                colorPicker.cancelAndClose();
                return true;
            }
            return true;
        }
        if (presetNameBox != null && presetNameBox.isFocused()) {
            if (keyCode == 256) {
                presetNameBox.setFocused(false);
                setFocused(null);
                return true;
            }
            return presetNameBox.keyPressed(keyCode, scanCode, modifiers);
        }
        if (hasControlDown()) {
            if (keyCode == 90) {
                session.undo();
                return true;
            }
            if (keyCode == 89) {
                session.redo();
                return true;
            }
        }
        if (keyCode >= 49 && keyCode <= 54) {
            PaintFace f = PaintFace.values()[keyCode - 49];
            session.setActiveFace(f);
            if (!session.isView2DMode()) viewport3D.snapToFace(f);
            return true;
        }
        if (keyCode == 82) {
            viewport3D.snapIsoReset();
            if (hasShiftDown() && !session.isView2DMode()) {
                entranceAnimator.startRandom(worldAnchor);
                setStatus(tr(entranceAnimator.currentStyle().langKey()));
            }
            return true;
        }
        if (keyCode == 71) {
            session.toggleShowGrid();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static boolean hit(double mx, double my, int bx, int by, int bw, int bh) {
        return mx >= bx && mx < bx + bw && my >= by && my < by + bh;
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }
}
