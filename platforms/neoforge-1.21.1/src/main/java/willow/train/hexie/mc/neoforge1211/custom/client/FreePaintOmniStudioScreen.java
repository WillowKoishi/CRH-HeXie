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
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.custom.paint.CrhPanelBinaryCodec;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintOmniCanvasSession;
import willow.train.hexie.custom.paint.FreePaintOmniGeometry;
import willow.train.hexie.custom.paint.ImageCropResampler;
import willow.train.hexie.custom.paint.PaintTypes.OmniFaceMode;
import willow.train.hexie.custom.paint.PaintTypes.OmniUvMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.mc.neoforge1211.base.client.AquaColorPicker;
import willow.train.hexie.mc.neoforge1211.base.client.AquaEditBox;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeGenieEffectBridge;

/**
 * Thin NeoForge 1.21.1 Mac OS X 10.4 Tiger Aqua 3D+2D Free Paint Omni Block (随心涂·万象方块) Studio shell.
 *
 * <p>Delegates 100% of 6-face pixel buffers, 3-axis size/offset geometry, UV/face modes, noCollision,
 * shape presets, alignments, tools, 48-step undo/redo, PNG/SHA-256 export, and {@code .crhpanel}
 * conversion to {@code :core} {@link FreePaintOmniCanvasSession}; 3D viewport rendering to
 * {@link FreePaintOmni3DViewportV3}; 6-style world fly-in to {@link FreePaintEntranceAnimator};
 * and Aqua Genie window transitions to {@link NeoForgeGenieEffectBridge}.</p>
 */
public final class FreePaintOmniStudioScreen extends Screen {
    private static final int WIN_W = 540;
    private static final int WIN_H = 342;
    private static final int HEADER_H = 20;
    private static final int TOP_AREA_H = 56;
    private static final int LEFT_W = 108;
    private static final int RIGHT_X = 344;
    private static final int FOOTER_H = 26;
    private static final int VIEW_X = 114;
    private static final int VIEW_Y = 62;
    private static final int VIEW_W = 224;
    private static final int VIEW_H = 170;
    private static final int PRESET_VISIBLE_ROWS = 6;

    private static final double SLIDER_FINE_PX_PER_TENTH = 4.0;
    private static final double VIEWPORT_FINE_PX_PER_TENTH = 3.0;

    private final FreePaintOmniCanvasSession session;
    private final String titleSuffix;
    private final Consumer<OmniConfig> onApply;
    private final FreePaintEntranceAnimator.WorldAnchor worldAnchor;

    private final NeoForgeGenieEffectBridge genieEffect = new NeoForgeGenieEffectBridge();
    private final FreePaintOmni3DViewportV3 viewport3D = new FreePaintOmni3DViewportV3();
    private final FreePaintEntranceAnimator entranceAnimator = new FreePaintEntranceAnimator();
    private final Runnable presetListener = this::clampPresetScroll;

    private boolean entranceStarted = false;
    private boolean genieOpenTriggered = false;

    private int screenWinX;
    private int screenWinY;
    private int scaledWinW = WIN_W;
    private int scaledWinH = WIN_H;
    private float uiScale = 1.0f;

    private boolean metricsOffsetTab = false; // false = Size W/H/D, true = Offset X/Y/Z
    private boolean orbiting3D = false;
    private boolean panning3D = false;
    private int draggingAxisSlider = -1; // -1 none, 0=X, 1=Y, 2=Z
    private boolean sliderFineMode = false;
    private double sliderFineAccum = 0.0;
    private int viewportCtrlDragMode = 0; // 0=none, 1=Ctrl+Left offset, 2=Ctrl+Right size
    private int viewportCtrlLockedAxis = -1;
    private float viewportCtrlNormX = 0f, viewportCtrlNormY = 0f, viewportCtrlNormZ = 0f;
    private int viewportCtrlHorizAxis = 0, viewportCtrlHorizSign = 1;
    private int viewportCtrlVertAxis = 1, viewportCtrlVertSign = -1;
    private double viewportCtrlAccumH = 0.0;
    private double viewportCtrlAccumV = 0.0;
    private FreePaintOmni3DViewportV3.PickHit lastHoverHit = null;

    private int presetScroll = 0;
    private String statusMsg = "";
    private long statusUntilMs = 0L;

    private AquaEditBox presetNameBox;
    private AquaColorPicker colorPicker;
    private CarriageTexturePickerPopup texturePicker;
    private ImageImportCropOverlay cropOverlay;
    private CrhOmniSharePopup sharePopup;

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
        super(Component.translatable("gui.hexie.free_paint_omni.title"));
        this.session = new FreePaintOmniCanvasSession(
                initial != null ? initial : OmniConfig.DEFAULT,
                CustomClientAssetCache::getRawBlob);
        this.titleSuffix = titleSuffix != null ? titleSuffix : "";
        this.worldAnchor = worldAnchor != null ? worldAnchor : FreePaintEntranceAnimator.WorldAnchor.NONE;
        this.onApply = onApply;
    }

    private boolean hasModalPopup() {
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
        FreePaintOmniCanvasSession.StatusHint hint = session.consumeStatus();
        if (hint == null) return;
        if (hint.arg().isEmpty()) {
            if ("gui.hexie.free_paint.share_imported_ok".equals(hint.langKey())) {
                setStatus(tr(hint.langKey(), tr("gui.hexie.free_paint_omni.default_preset_name")));
            } else {
                setStatus(tr(hint.langKey()));
            }
        } else {
            setStatus(tr(hint.langKey(), hint.arg()));
        }
    }

    private void clampPresetScroll() {
        int maxScroll = Math.max(0, CustomClientAssetCache.savedOmniPresets().size() - PRESET_VISIBLE_ROWS);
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

        presetNameBox = new AquaEditBox(font, RIGHT_X + 6, 256, 116, 18,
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
        draggingAxisSlider = -1;
        sliderFineMode = false;
        sliderFineAccum = 0.0;
        viewportCtrlDragMode = 0;
        viewportCtrlLockedAxis = -1;
        viewportCtrlAccumH = 0.0;
        viewportCtrlAccumV = 0.0;
    }

    @Override
    public void removed() {
        CustomClientAssetCache.removePresetChangeListener(presetListener);
        closePopups();
        endAllInteractions();
        genieEffect.close();
        super.removed();
    }

    // ---- Preset & Export Actions ----

    private void commitApplyAndClose() {
        try {
            session.setPresetName(currentPresetName());
            FreePaintOmniCanvasSession.ExportedOmni exported = session.exportConfig(
                    CustomClientAssetCache::serverKnowsHash,
                    CustomClientAssetCache::putLocalBlob);
            for (Map.Entry<String, byte[]> entry : exported.dirtyPngBlobs().entrySet()) {
                CustomNetworkHandlers.sendAssetUpload(AssetKind.PAINT_PNG, entry.getKey(), entry.getValue());
                CustomClientAssetCache.markServerKnowsHash(entry.getKey());
            }
            OmniConfig result = exported.config();
            CustomClientAssetCache.setActiveBrushOmniConfig(result);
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
            FreePaintOmniCanvasSession.ExportedOmni exported = session.exportForPresetSave(
                    currentPresetName(),
                    tr("gui.hexie.free_paint_omni.default_preset_name"),
                    CustomClientAssetCache::serverKnowsHash,
                    CustomClientAssetCache::putLocalBlob);
            OmniConfig withPreset = exported.config();
            if (presetNameBox != null) {
                presetNameBox.setValue(withPreset.presetName());
            }
            CustomNetworkHandlers.sendPaintPresetSaveOmni(
                    withPreset.presetId(),
                    withPreset.presetName(),
                    withPreset,
                    exported.dirtyPngBlobs());
            CustomClientAssetCache.setActiveBrushOmniConfig(withPreset);
            setStatus(tr("gui.hexie.free_paint.preset_saved", withPreset.presetName()));
        } catch (IOException ex) {
            setStatus(tr("gui.hexie.free_paint.encode_failed", ex.getMessage()));
        }
    }

    private void exportPresetToFile(PaintPresetEntry entry) {
        if (entry == null || !entry.isOmni() || entry.omniConfig() == null) return;
        try {
            CrhPanelBinaryCodec.OmniData data = FreePaintOmniCanvasSession.buildCrhOmniDataFromPreset(
                    entry, CustomClientAssetCache::getRawBlob, CrhPanelStorage.currentAuthorName());
            CrhPanelStorage.SaveOutcome out = CrhPanelStorage.saveOmniToLibrary(data, entry.name());
            setStatus(tr("gui.hexie.free_paint_roof.share_exported",
                    out.file().getFileName().toString(), out.byteSize()));
        } catch (Throwable ex) {
            setStatus(ex.getMessage());
        }
    }

    // ---- Rendering ----

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Rendered inside render() to preserve Aqua Genie & 6 entrance animations cleanly.
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        syncDirtyFaces();
        float entranceT = entranceAnimator.updateFrame();
        boolean entranceActiveThisFrame = entranceAnimator.isActive();
        OmniConfig liveCfg = session.livePreviewConfig();

        if (!genieOpenTriggered) {
            viewport3D.prepareTargetForEntrance(
                    screenWinX, screenWinY, uiScale,
                    VIEW_X, VIEW_Y, VIEW_W, VIEW_H,
                    session.revision(), liveCfg, session::displayPixelsFor);
            if (!entranceActiveThisFrame || entranceAnimator.shouldTriggerGenie(entranceT)) {
                genieOpenTriggered = true;
                genieEffect.startOpen();
            } else {
                entranceAnimator.renderOmniOverlay(gui, width, height, viewport3D, liveCfg, entranceT);
                return;
            }
        }

        if (genieEffect.isAnimating()) {
            boolean wasClosing = genieEffect.isClosing();
            boolean still = genieEffect.renderFrame(
                    gui, width, height, screenWinX, screenWinY, scaledWinW, scaledWinH,
                    InteractionHand.MAIN_HAND,
                    () -> renderScaledWindow(gui, -1000, -1000, partialTick, !wasClosing));
            if (still) {
                if (!wasClosing && !session.isView2DMode()) {
                    if (entranceActiveThisFrame) {
                        entranceAnimator.renderOmniOverlay(gui, width, height, viewport3D, liveCfg, entranceT);
                    } else {
                        entranceAnimator.renderOmniLandedOverlay(gui, width, height, viewport3D, liveCfg);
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
            entranceAnimator.renderOmniOverlay(gui, width, height, viewport3D, liveCfg, entranceT);
        }

        if (hasModalPopup()) {
            gui.pose().pushPose();
            gui.pose().translate(0.0f, 0.0f, 400.0f);
            if (colorPicker != null) colorPicker.render(gui, font, mouseX, mouseY);
            else if (texturePicker != null) texturePicker.render(gui, font, mouseX, mouseY);
            else if (cropOverlay != null) cropOverlay.render(gui, font, mouseX, mouseY);
            else if (sharePopup != null) sharePopup.render(gui, font, mouseX, mouseY);
            gui.pose().popPose();
        }
    }

    private void renderScaledWindow(GuiGraphics gui, int screenMouseX, int screenMouseY, float partialTick,
                                    boolean hideViewportBody) {
        int localMouseX = hasModalPopup() ? -1000 : (int) Math.floor(toLocalX(screenMouseX));
        int localMouseY = hasModalPopup() ? -1000 : (int) Math.floor(toLocalY(screenMouseY));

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
        boolean modalOpen = hasModalPopup();
        int effMx = modalOpen ? -1000 : mouseX;
        int effMy = modalOpen ? -1000 : mouseY;

        // 1. Rounded Mac OS X 10.4 Tiger window frame with pinstripe canvas & unified brushed-aluminum toolbar
        AquaTheme.drawWindowFrame(gui, 0, 0, WIN_W, WIN_H, HEADER_H, TOP_AREA_H, 0, FOOTER_H, true);
        gui.fillGradient(1, 8, WIN_W - 1, TOP_AREA_H, 0xFFE3E7EE, 0xFFC2C9D4);
        gui.hLine(8, WIN_W - 9, 1, AquaTheme.BORDER_HIGHLIGHT);
        gui.hLine(1, WIN_W - 2, TOP_AREA_H, 0xFF838C9A);
        gui.hLine(1, WIN_W - 2, TOP_AREA_H + 1, 0xAAFFFFFF);

        // Right Finder blue-gray Inspector Source-List backdrop + dividers
        gui.fill(RIGHT_X, TOP_AREA_H + 1, WIN_W - 1, WIN_H - FOOTER_H, AquaTheme.SIDEBAR_BG);
        gui.vLine(LEFT_W, TOP_AREA_H + 1, WIN_H - FOOTER_H - 1, AquaTheme.BORDER_INNER);
        gui.vLine(LEFT_W + 1, TOP_AREA_H + 1, WIN_H - FOOTER_H - 1, 0x99FFFFFF);
        gui.vLine(RIGHT_X, TOP_AREA_H + 1, WIN_H - FOOTER_H - 1, AquaTheme.BORDER_INNER);

        // 2. Titlebar: Traffic Lights + Live Swatch Proxy Icon + Engraved Title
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

        // 3. Toolbar Row 1 (y = 20, h = 16)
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
        AquaTheme.drawPopupButton(gui, font, 281, r1, 122, 16, uvModeLabel(),
                hit(effMx, effMy, 281, r1, 122, 16), session.uvMode() == OmniUvMode.STRETCH_FIT);
        AquaTheme.drawPopupButton(gui, font, 407, r1, 125, 16, faceModeLabel(),
                hit(effMx, effMy, 407, r1, 125, 16), session.faceMode() != OmniFaceMode.INDEPENDENT_6);

        // 4. Toolbar Row 2 (y = 38, h = 16)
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
        AquaTheme.drawSegmentedControl(gui, font, 242, r2, 16,
                new String[]{tr("gui.hexie.free_paint.cam_reset")}, new int[]{44}, -1, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 290, r2, 16,
                new String[]{viewport3D.isShadingEnabled()
                        ? tr("gui.hexie.free_paint.lit") : tr("gui.hexie.free_paint.unlit")},
                new int[]{48}, viewport3D.isShadingEnabled() ? -1 : 0, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 342, r2, 16,
                new String[]{tr("gui.hexie.free_paint_omni.no_collision")},
                new int[]{52}, session.isNoCollision() ? 0 : -1, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 398, r2, 16,
                new String[]{tr("gui.hexie.free_paint.wrap_sides")}, new int[]{134}, -1, effMx, effMy);

        // 5. Left Palette (Tools / Transform / Color Well)
        OmniConfig liveCfg = session.livePreviewConfig();
        renderLeftPanel(gui, effMx, effMy, liveCfg);

        // 6. Center Studio Viewport
        gui.fill(VIEW_X - 1, VIEW_Y - 1, VIEW_X + VIEW_W + 1, VIEW_Y + VIEW_H + 1, 0xFF6B7482);
        gui.hLine(VIEW_X - 1, VIEW_X + VIEW_W, VIEW_Y + VIEW_H + 1, 0xCCFFFFFF);
        if (!view2D) {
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
            render2DCanvas(gui, effMx, effMy, modalOpen, liveCfg);
        }

        // 7. Center Metrics Inspector NSBox (Size W/H/D <-> Offset X/Y/Z with 3 Aqua Crystal-Orb Sliders)
        renderMetricsInspector(gui, effMx, effMy);

        // 8. Right Source-List Preset Inspector Drawer
        renderRightPresetsPanel(gui, effMx, effMy, partialTick);

        // 9. Brushed-Silver Dialog Footer
        int fy = WIN_H - FOOTER_H;
        if (!statusMsg.isEmpty() && System.currentTimeMillis() < statusUntilMs) {
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, statusMsg, 368), 12, fy + 9, AquaTheme.TEXT_HEADER_NAVY);
        } else {
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, tr("gui.hexie.free_paint_omni.footer_hint"), 368),
                    12, fy + 9, AquaTheme.TEXT_SECONDARY);
        }
        AquaTheme.drawAquaPill(gui, font, WIN_W - 152, fy + 4, 68, 18,
                Component.translatable("gui.cancel").getString(),
                hit(effMx, effMy, WIN_W - 152, fy + 4, 68, 18), false, false);
        AquaTheme.drawAquaPill(gui, font, WIN_W - 78, fy + 4, 70, 18,
                tr("gui.hexie.free_paint.apply"),
                hit(effMx, effMy, WIN_W - 78, fy + 4, 70, 18), true, true);
    }

    private void renderLeftPanel(GuiGraphics gui, int mouseX, int mouseY, OmniConfig liveCfg) {
        AquaTheme.drawGroupBox(gui, 6, 62, 96, 68);
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.tools"), 11, 65, AquaTheme.TEXT_HEADER_NAVY);

        FreePaintOmniCanvasSession.Tool[] tools = FreePaintOmniCanvasSession.Tool.values();
        for (int i = 0; i < tools.length; i++) {
            int bx = 10 + (i % 2) * 45;
            int by = 77 + (i / 2) * 17;
            drawBtn(gui, bx, by, 43, 15, tr(tools[i].langKey()), mouseX, mouseY, session.tool() == tools[i]);
        }

        AquaTheme.drawGroupBox(gui, 6, 134, 96, 48);
        AquaTheme.drawSegmentedControl(gui, font, 10, 139, 15,
                new String[]{"H↔", "V↕", "90°"}, new int[]{29, 29, 30}, -1, mouseX, mouseY);
        drawBtn(gui, 10, 159, 30, 15, tr("gui.hexie.free_paint.grid"), mouseX, mouseY, session.isShowGrid());
        AquaTheme.drawSegmentedControl(gui, font, 42, 159, 15,
                new String[]{"↩", "↪"}, new int[]{28, 28}, -1, mouseX, mouseY);

        AquaTheme.drawGroupBox(gui, 6, 186, 96, 124);
        int curRgb = session.currentColorRgb();
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint.color"), 11, 189, AquaTheme.TEXT_HEADER_NAVY);
        AquaTheme.drawText(gui, font, String.format("#%06X", curRgb), 54, 189, AquaTheme.TEXT_SECONDARY);
        AquaTheme.drawClickableSwatch(gui, 10, 201, 88, 16, curRgb, hit(mouseX, mouseY, 10, 201, 88, 16));

        int swCount = FreePaintOmniCanvasSession.swatchCount();
        for (int i = 0; i < swCount; i++) {
            int sx = 11 + (i % 4) * 22;
            int sy = 221 + (i / 4) * 16;
            int rgb = FreePaintOmniCanvasSession.swatchRgb(i);
            AquaTheme.drawClickableSwatch(gui, sx, sy, 20, 14, rgb, hit(mouseX, mouseY, sx, sy, 20, 14));
            if (rgb == curRgb) {
                gui.renderOutline(sx - 1, sy - 1, 22, 16, AquaTheme.AQUA_BLUE);
            }
        }

        PaintFace active = session.activeFace();
        int effW = FreePaintOmniGeometry.effectivePixelWidth(active, liveCfg);
        int effH = FreePaintOmniGeometry.effectivePixelHeight(active, liveCfg);
        String faceInfo = faceShortLabel(active) + " · " + effW + "×" + effH;
        gui.fill(10, 275, 98, 289, 0xFFD9E3F0);
        gui.renderOutline(10, 275, 88, 14, 0xFF9FB0C6);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, faceInfo, 84),
                54, 278, AquaTheme.TEXT_HEADER_NAVY);

        String dimInfo = PaintLimits.formatTenth(session.sizeX()) + "×" + PaintLimits.formatTenth(session.sizeY()) + "×" + PaintLimits.formatTenth(session.sizeZ())
                + "  (" + PaintLimits.formatSignedTenth(session.offsetX()) + "," + PaintLimits.formatSignedTenth(session.offsetY())
                + "," + PaintLimits.formatSignedTenth(session.offsetZ()) + ")";
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, dimInfo, 90),
                54, 295, AquaTheme.TEXT_SECONDARY);
    }

    private void render2DCanvas(GuiGraphics gui, int mouseX, int mouseY, boolean modalOpen, OmniConfig cfg) {
        gui.fill(VIEW_X, VIEW_Y, VIEW_X + VIEW_W, VIEW_Y + VIEW_H, 0xFF20252E);
        int sz = session.resolutionSize();
        PaintFace active = session.activeFace();
        int effW = FreePaintOmniGeometry.effectivePixelWidth(active, cfg);
        int effH = FreePaintOmniGeometry.effectivePixelHeight(active, cfg);
        int cell = Math.max(4, Math.min((VIEW_W - 12) / effW, (VIEW_H - 18) / effH));
        int cw = effW * cell, ch = effH * cell;
        int cx = VIEW_X + (VIEW_W - cw) / 2;
        int cy = VIEW_Y + (VIEW_H - ch) / 2;

        int[] display = session.displayPixelsFor(active);
        boolean grid = session.isShowGrid();
        for (int y = 0; y < effH; y++) {
            for (int x = 0; x < effW; x++) {
                int rx = cx + x * cell, ry = cy + y * cell;
                int bg = ((x + y) & 1) == 0 ? 0xFFD0D4DA : 0xFFB4B9C2;
                gui.fill(rx, ry, rx + cell, ry + cell, bg);
                int argb = display[y * sz + x];
                if (((argb >>> 24) & 0xFF) > 0) gui.fill(rx, ry, rx + cell, ry + cell, argb);
                if (grid && cell >= 5) {
                    gui.fill(rx, ry, rx + cell, ry + 1, 0x22000000);
                    gui.fill(rx, ry, rx + 1, ry + cell, 0x22000000);
                }
            }
        }
        gui.renderOutline(cx - 1, cy - 1, cw + 2, ch + 2, AquaTheme.AQUA_BLUE);
        if (!modalOpen && mouseX >= cx && mouseX < cx + cw && mouseY >= cy && mouseY < cy + ch) {
            int px = (mouseX - cx) / cell;
            int py = (mouseY - cy) / cell;
            gui.renderOutline(cx + px * cell, cy + py * cell, cell, cell, 0xFFFFFFFF);
        }
    }

    @Nullable
    private int[] pick2DPixel(double mx, double my, OmniConfig cfg) {
        PaintFace active = session.activeFace();
        int effW = FreePaintOmniGeometry.effectivePixelWidth(active, cfg);
        int effH = FreePaintOmniGeometry.effectivePixelHeight(active, cfg);
        int cell = Math.max(4, Math.min((VIEW_W - 12) / effW, (VIEW_H - 18) / effH));
        int cw = effW * cell, ch = effH * cell;
        int cx = VIEW_X + (VIEW_W - cw) / 2;
        int cy = VIEW_Y + (VIEW_H - ch) / 2;
        if (mx < cx || mx >= cx + cw || my < cy || my >= cy + ch) return null;
        int px = Mth.clamp((int) ((mx - cx) / cell), 0, effW - 1);
        int py = Mth.clamp((int) ((my - cy) / cell), 0, effH - 1);
        return new int[]{px, py};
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

    private void renderRightPresetsPanel(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        int rx = RIGHT_X + 6;
        int rw = WIN_W - RIGHT_X - 12;

        List<PaintPresetEntry> presets = CustomClientAssetCache.savedOmniPresets();
        AquaTheme.drawText(gui, font, Component.translatable("gui.hexie.free_paint_omni.presets_title"),
                rx + 1, 62, AquaTheme.TEXT_HEADER_NAVY);
        String countStr = String.valueOf(presets.size());
        int cw = Math.max(16, AquaTheme.textWidth(font, countStr) + 8);
        int cx = rx + rw - cw;
        gui.fill(cx + 1, 61, cx + cw - 1, 72, 0xFF8EA1BC);
        gui.fill(cx, 62, cx + cw, 71, 0xFF8EA1BC);
        AquaTheme.drawTextCentered(gui, font, countStr, cx + cw / 2, 62.5f, 0xFFFFFFFF);

        int listY = 76, listH = 172;
        gui.fill(rx, listY, rx + rw, listY + listH, 0xFFFFFFFF);
        gui.renderOutline(rx, listY, rw, listH, AquaTheme.BORDER_INNER);
        gui.hLine(rx, rx + rw - 1, listY + listH, 0xAAFFFFFF);

        boolean hasScroll = presets.size() > PRESET_VISIBLE_ROWS;
        int innerW = hasScroll ? (rw - 10) : (rw - 2);
        int rowH = 28;
        int maxScroll = Math.max(0, presets.size() - PRESET_VISIBLE_ROWS);
        presetScroll = Mth.clamp(presetScroll, 0, maxScroll);

        for (int i = 0; i < PRESET_VISIBLE_ROWS; i++) {
            int idx = presetScroll + i;
            if (idx >= presets.size()) break;
            PaintPresetEntry entry = presets.get(idx);
            OmniConfig oc = entry.omniConfig();
            if (oc == null) continue;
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

            int swX = rx + 5, swY = y0 + 6;
            gui.fill(swX, swY, swX + 15, swY + 15, 0xFF000000 | oc.edgeColorRgb());
            gui.fill(swX + 1, swY + 1, swX + 14, swY + 5, 0x33FFFFFF);
            gui.renderOutline(swX, swY, 15, 15, selected ? 0xDDFFFFFF : 0xFF7D8796);

            String label = AquaTheme.trimText(font, entry.name(), innerW - 60);
            if (selected) {
                AquaTheme.drawText(gui, font, label, rx + 24, y0 + 5.5f, 0x550C2B5C);
                AquaTheme.drawText(gui, font, label, rx + 24, y0 + 4.5f, 0xFFFFFFFF);
            } else {
                AquaTheme.drawText(gui, font, label, rx + 24, y0 + 4.5f, AquaTheme.TEXT_PRIMARY);
            }
            String meta = oc.resolution().size() + "px · " + PaintLimits.formatTenth(oc.sizeX()) + "×" + PaintLimits.formatTenth(oc.sizeY()) + "×" + PaintLimits.formatTenth(oc.sizeZ());
            AquaTheme.drawText(gui, font, meta, rx + 24, y0 + 16,
                    selected ? 0xFFE3F0FF : AquaTheme.TEXT_SECONDARY);

            boolean expHov = hit(mouseX, mouseY, expX, y0 + 7, 14, 14);
            AquaTheme.drawCompactPill(gui, expX, y0 + 7, 14, 14, expHov ? 2 : 0);
            AquaTheme.drawTextCentered(gui, font, "↑", expX + 7, y0 + 10, expHov ? 0xFFFFFFFF : AquaTheme.TEXT_HEADER_NAVY);

            boolean delHov = hit(mouseX, mouseY, delX, y0 + 7, 14, 14);
            if (delHov) {
                gui.fill(delX + 1, y0 + 7, delX + 13, y0 + 21, 0xFFD94A4A);
                gui.renderOutline(delX, y0 + 7, 14, 14, 0xFFA62828);
            } else {
                AquaTheme.drawCompactPill(gui, delX, y0 + 7, 14, 14, 0);
            }
            AquaTheme.drawTextCentered(gui, font, "×", delX + 7, y0 + 10, delHov ? 0xFFFFFFFF : AquaTheme.TEXT_SECONDARY);
        }

        if (presets.isEmpty()) {
            AquaTheme.drawTextCentered(gui, font, tr("gui.hexie.free_paint.no_presets"),
                    rx + rw / 2, listY + 80, AquaTheme.TEXT_DISABLED);
        }
        if (hasScroll) {
            AquaTheme.drawVerticalScrollbar(gui, rx + rw - 8, listY + 2, listH - 4,
                    presetScroll, maxScroll, PRESET_VISIBLE_ROWS, presets.size());
        }

        if (presetNameBox != null) {
            if (!hasModalPopup()) {
                presetNameBox.render(gui, mouseX, mouseY, partialTick);
            } else {
                AquaTheme.blitNineSlice(gui, rx, 256, 116, 18, 0, 120, 64, 18, 4, 4);
                String val = presetNameBox.getValue();
                if (!val.isEmpty()) {
                    AquaTheme.drawText(gui, font, AquaTheme.trimText(font, val, 108), rx + 5, 261, AquaTheme.TEXT_PRIMARY);
                }
            }
        }
        AquaTheme.drawAquaPill(gui, font, rx + 120, 256, rw - 120, 18,
                tr("gui.hexie.free_paint.save_preset"),
                hit(mouseX, mouseY, rx + 120, 256, rw - 120, 18), true, false);
        AquaTheme.drawAquaPill(gui, font, rx, 280, rw, 18,
                tr("gui.hexie.free_paint.share_btn"),
                hit(mouseX, mouseY, rx, 280, rw, 18), false, false);
    }

    private void drawBtn(GuiGraphics gui, int bx, int by, int bw, int bh, String label, int mx, int my, boolean active) {
        boolean hov = hit(mx, my, bx, by, bw, bh);
        AquaTheme.drawAquaPill(gui, font, bx, by, bw, bh, label, hov, active, false);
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

        // Viewport interactions
        if (hit(mx, my, VIEW_X, VIEW_Y, VIEW_W, VIEW_H)) {
            OmniConfig liveCfg = session.livePreviewConfig();
            if (!session.isView2DMode()) {
                if (hasControlDown() && (button == 0 || button == 1)) {
                    var h = viewport3D.pick(screenMx, screenMy, liveCfg);
                    beginViewportCtrlDrag(button == 0 ? 1 : 2, h != null ? h.face() : null);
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
                    var h = viewport3D.pick(screenMx, screenMy, liveCfg);
                    if (h != null) {
                        if (hasAltDown()) {
                            session.setActiveFace(h.face());
                            session.pickColor(h.face(), h.px(), h.py(), false);
                        } else {
                            session.beginStroke(h.face(), h.px(), h.py());
                            flushSessionStatus();
                        }
                    } else {
                        orbiting3D = true;
                    }
                    return true;
                }
            } else {
                int[] p2 = pick2DPixel(mx, my, liveCfg);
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

        // Traffic Lights
        if (hit(mx, my, 8, 6, 8, 8)) { onClose(); return true; }
        if (hit(mx, my, 20, 6, 8, 8)) { session.toggleView2DMode(); return true; }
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
        if (hit(mx, my, 8, r1, 42, 16)) { session.setView2DMode(false); return true; }
        if (hit(mx, my, 50, r1, 42, 16)) { session.setView2DMode(true); return true; }
        if (hit(mx, my, 97, r1, 32, 16)) { session.changeResolution(PaintResolution.RES_16); return true; }
        if (hit(mx, my, 129, r1, 32, 16)) { session.changeResolution(PaintResolution.RES_32); return true; }
        if (hit(mx, my, 166, r1, 58, 16)) {
            final PaintFace targetFace = session.activeFace();
            texturePicker = new CarriageTexturePickerPopup(width, height, session.resolutionSize(), pixels -> {
                session.applyExtractedTexture(targetFace, pixels);
                flushSessionStatus();
            }, () -> texturePicker = null);
            return true;
        }
        if (hit(mx, my, 224, r1, 52, 16)) {
            final PaintFace targetFace = session.activeFace();
            OmniConfig liveCfg = session.livePreviewConfig();
            final int effW = FreePaintOmniGeometry.effectivePixelWidth(targetFace, liveCfg);
            final int effH = FreePaintOmniGeometry.effectivePixelHeight(targetFace, liveCfg);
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
        if (hit(mx, my, 281, r1, 122, 16)) { session.cycleUvMode(); return true; }
        if (hit(mx, my, 407, r1, 125, 16)) { session.cycleFaceMode(); return true; }

        // Toolbar Row 2 (y = 38, h = 16)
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
        if (hit(mx, my, 242, r2, 44, 16)) {
            viewport3D.snapIsoReset();
            if (hasShiftDown() && !session.isView2DMode()) {
                entranceAnimator.startRandom(worldAnchor);
                setStatus(tr(entranceAnimator.currentStyle().langKey()));
            }
            return true;
        }
        if (hit(mx, my, 290, r2, 48, 16)) { viewport3D.toggleShading(); return true; }
        if (hit(mx, my, 342, r2, 52, 16)) { session.toggleNoCollision(); return true; }
        if (hit(mx, my, 398, r2, 134, 16)) {
            session.copyActiveFaceToAll();
            flushSessionStatus();
            return true;
        }

        // Left tool panel
        FreePaintOmniCanvasSession.Tool[] tools = FreePaintOmniCanvasSession.Tool.values();
        for (int i = 0; i < tools.length; i++) {
            int bx = 10 + (i % 2) * 45;
            int by = 77 + (i / 2) * 17;
            if (hit(mx, my, bx, by, 43, 15)) { session.setTool(tools[i]); return true; }
        }
        if (hit(mx, my, 10, 139, 29, 15)) { session.flipHorizontal(); flushSessionStatus(); return true; }
        if (hit(mx, my, 39, 139, 29, 15)) { session.flipVertical(); flushSessionStatus(); return true; }
        if (hit(mx, my, 68, 139, 30, 15)) { session.rotate90CW(); flushSessionStatus(); return true; }
        if (hit(mx, my, 10, 159, 30, 15)) { session.toggleShowGrid(); return true; }
        if (hit(mx, my, 42, 159, 28, 15)) { session.undo(); return true; }
        if (hit(mx, my, 70, 159, 28, 15)) { session.redo(); return true; }

        if (hit(mx, my, 10, 201, 88, 16)) {
            int pickerX = screenWinX + Math.round(108 * uiScale);
            int pickerY = screenWinY + Math.round(186 * uiScale);
            colorPicker = new AquaColorPicker(pickerX, pickerY, width, height, session.currentColorRgb(),
                    session::setCurrentColorRgb, () -> colorPicker = null);
            return true;
        }
        int swCount = FreePaintOmniCanvasSession.swatchCount();
        for (int i = 0; i < swCount; i++) {
            int sx = 11 + (i % 4) * 22;
            int sy = 221 + (i / 4) * 16;
            if (hit(mx, my, sx, sy, 20, 14)) { session.selectSwatch(i); return true; }
        }

        // Center Metrics Inspector NSBox (y = 236..310)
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

        // Right presets list
        int rx = RIGHT_X + 6;
        int rw = WIN_W - RIGHT_X - 12;
        List<PaintPresetEntry> presets = CustomClientAssetCache.savedOmniPresets();
        boolean hasScroll = presets.size() > PRESET_VISIBLE_ROWS;
        int innerW = hasScroll ? (rw - 10) : (rw - 2);
        int listY = 76, rowH = 28;
        for (int i = 0; i < PRESET_VISIBLE_ROWS; i++) {
            int idx = presetScroll + i;
            if (idx >= presets.size()) break;
            PaintPresetEntry entry = presets.get(idx);
            int y0 = listY + 2 + i * rowH;
            int delX = rx + innerW - 16;
            int expX = rx + innerW - 33;
            if (hit(mx, my, delX, y0 + 7, 14, 14)) {
                CustomNetworkHandlers.sendPaintPresetDelete(entry.id());
                if (entry.id().equals(session.presetId())) session.setPresetId("");
                return true;
            }
            if (hit(mx, my, expX, y0 + 7, 14, 14)) {
                exportPresetToFile(entry);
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

        if (hit(mx, my, rx + 120, 256, rw - 120, 18)) { commitSavePreset(); return true; }
        if (hit(mx, my, rx, 280, rw, 18)) {
            if (sharePopup != null) sharePopup.close();
            sharePopup = new CrhOmniSharePopup(
                    width, height, currentPresetName(),
                    () -> session.toCrhOmniData(currentPresetName(), CrhPanelStorage.currentAuthorName()),
                    imported -> {
                        sharePopup = null;
                        session.importCrhOmniData(imported);
                        syncNameBoxFromSession();
                        flushSessionStatus();
                    },
                    () -> { if (sharePopup != null) { sharePopup.close(); sharePopup = null; } });
            return true;
        }

        int fy = WIN_H - FOOTER_H;
        if (hit(mx, my, WIN_W - 152, fy + 4, 68, 18)) { onClose(); return true; }
        if (hit(mx, my, WIN_W - 78, fy + 4, 70, 18)) { commitApplyAndClose(); return true; }

        return false;
    }

    @Override
    public boolean mouseDragged(double screenMx, double screenMy, int button, double dx, double dy) {
        if (genieEffect.isAnimating() || entranceAnimator.isActive()) return true;
        if (sharePopup != null) return true;
        if (cropOverlay != null) return cropOverlay.mouseDragged(screenMx, screenMy, button);
        if (colorPicker != null) return colorPicker.mouseDragged(screenMx, screenMy);
        if (texturePicker != null) return true;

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

        if (!session.isView2DMode()) {
            if (orbiting3D) { viewport3D.orbit(dx / uiScale, dy / uiScale); return true; }
            if (panning3D) { viewport3D.pan(dx / uiScale, dy / uiScale); return true; }
            if (session.isStrokeActive() && button == 0) {
                var h = viewport3D.pick(screenMx, screenMy, session.livePreviewConfig());
                if (h != null) {
                    session.continueStroke(h.face(), h.px(), h.py());
                    flushSessionStatus();
                }
                return true;
            }
        } else if (session.isStrokeActive() && button == 0) {
            int[] p2 = pick2DPixel(toLocalX(screenMx), toLocalY(screenMy), session.livePreviewConfig());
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
        if (hit(mx, my, rx, ry, rw, 172)) {
            int maxScroll = Math.max(0, CustomClientAssetCache.savedOmniPresets().size() - PRESET_VISIBLE_ROWS);
            presetScroll = Math.max(0, Math.min(maxScroll, presetScroll + (scrollY < 0 ? 1 : -1)));
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (genieEffect.isAnimating()) return true;
        if (texturePicker != null) return texturePicker.charTyped(codePoint);
        if (hasModalPopup()) return true;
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
            if (keyCode == 90) { session.undo(); return true; }
            if (keyCode == 89) { session.redo(); return true; }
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
