package willow.train.hexie.mc.neoforge1211.custom.client;

import java.io.IOException;
import java.util.Collections;
import java.util.EnumMap;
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
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.FreePaintRoofCanvasSession;
import willow.train.hexie.custom.paint.FreePaintRoofCanvasSession.SurfaceGroup;
import willow.train.hexie.custom.paint.ImageCropResampler;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.mc.neoforge1211.base.client.AquaColorPicker;
import willow.train.hexie.mc.neoforge1211.base.client.AquaEditBox;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeGenieEffectBridge;

/**
 * Thin NeoForge 1.21.1 Mac OS X Aqua (iTrains style) 3D+2D Free Paint Roof (随心涂·车棚)
 * 3-Zone / 9-Slot Parametric Studio shell.
 *
 * <p>Delegates 100% of 9-slot pixel buffers, stitched {@code SIDE+MID} {@link SurfaceGroup}
 * coordinate mapping, tools, 12 railway roof swatches, 36-step undo/redo, parametric geometry,
 * 2D stitched canvas layout/picking, PNG/SHA-256 export, and {@code .crhpanel} roof conversion
 * to {@code :core} {@link FreePaintRoofCanvasSession}; 3D viewport rendering to
 * {@link FreePaintRoof3DViewportV3}; 6-style world fly-in to {@link FreePaintEntranceAnimator};
 * and Aqua Genie window transitions to {@link NeoForgeGenieEffectBridge}.</p>
 */
public final class FreePaintRoofStudioScreen extends Screen {
    // Logical window design dimensions verbatim from original FreePaintRoofScreen
    private static final int WIN_W = 524;
    private static final int WIN_H = 316;
    private static final int SIDEBAR_W = 104;
    private static final int HEADER_H = 24;
    private static final int FOOTER_H = 26;

    private static final int VIEW_X = 110;
    private static final int VIEW_Y = 66;
    private static final int VIEW_W = 246;
    private static final int VIEW_H = 166;

    private static final int RIGHT_X = 362;
    private static final int RIGHT_W = 154;
    private static final int PRESET_VISIBLE_ROWS = 6;

    private static final Map<RoofPaintSlot, String> PREVIEW_SLOT_HASHES = buildPreviewSlotHashes();

    private static Map<RoofPaintSlot, String> buildPreviewSlotHashes() {
        EnumMap<RoofPaintSlot, String> map = new EnumMap<>(RoofPaintSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            map.put(slot, FreePaintRoof3DViewportV3.roofPreviewHash(slot));
        }
        return Collections.unmodifiableMap(map);
    }

    private final FreePaintRoofCanvasSession session;
    private final String titleSuffix;
    private final Consumer<RoofConfig> onApply;
    private final FreePaintEntranceAnimator.WorldAnchor worldAnchor;

    private final NeoForgeGenieEffectBridge genieEffect = new NeoForgeGenieEffectBridge();
    private final FreePaintRoof3DViewportV3 viewport3D = new FreePaintRoof3DViewportV3();
    private final FreePaintEntranceAnimator entranceAnimator = new FreePaintEntranceAnimator();
    private final Runnable presetListener = this::clampPresetScroll;

    private boolean entranceStarted = false;
    private boolean genieOpenTriggered = false;

    private int screenWinX;
    private int screenWinY;
    private int scaledWinW = WIN_W;
    private int scaledWinH = WIN_H;
    private float uiScale = 1.0f;

    private static final double SLIDER_FINE_PX_PER_TENTH = 4.0;
    private static final double VIEWPORT_FINE_PX_PER_TENTH = 3.0;

    private boolean orbiting3D = false;
    private boolean panning3D = false;
    private boolean draggingWallHeightSlider = false;
    private boolean draggingVOffsetSlider = false;
    private boolean sliderFineMode = false;
    private double sliderFineAccum = 0.0;
    private int viewportCtrlDragMode = 0; // 0=none, 1=Ctrl+Left verticalOffset, 2=Ctrl+Right wallHeight
    private double viewportCtrlAccum = 0.0;
    private FreePaintRoof3DViewportV3.PickHit lastHoverHit = null;

    private int presetScroll = 0;
    private String statusMsg = "";
    private long statusUntilMs = 0L;

    private AquaEditBox presetNameBox;
    private AquaColorPicker colorPicker;
    private CarriageTexturePickerPopup texturePicker;
    private ImageImportCropOverlay cropOverlay;
    private CrhRoofSharePopup sharePopup;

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
        super(Component.translatable("gui.hexie.free_paint_roof.title"));
        this.session = new FreePaintRoofCanvasSession(
                initial != null ? initial : RoofConfig.DEFAULT,
                initialAcCutout,
                CustomClientAssetCache::getRawBlob);
        this.titleSuffix = titleSuffix != null ? titleSuffix : "";
        this.worldAnchor = worldAnchor != null ? worldAnchor : FreePaintEntranceAnimator.WorldAnchor.NONE;
        this.onApply = onApply;
    }

    private RoofConfig livePreviewConfig() {
        return session.livePreviewConfig(PREVIEW_SLOT_HASHES);
    }

    private double toLocalX(double screenX) {
        return (screenX - screenWinX) / uiScale;
    }

    private double toLocalY(double screenY) {
        return (screenY - screenWinY) / uiScale;
    }

    private boolean hasModalPopup() {
        return colorPicker != null || texturePicker != null || cropOverlay != null || sharePopup != null;
    }

    private String currentPresetName() {
        return presetNameBox != null ? presetNameBox.getValue().trim() : session.presetName();
    }

    private void syncNameBoxFromSession() {
        if (presetNameBox != null) {
            presetNameBox.setValue(session.presetName());
        }
    }

    private void syncDirtySlots() {
        Set<RoofPaintSlot> dirty = session.consumeDirtySlots();
        if (dirty.isEmpty()) return;
        for (RoofPaintSlot slot : dirty) {
            viewport3D.markSlotDirty(slot);
        }
    }

    private void setStatus(String msg) {
        this.statusMsg = msg != null ? msg : "";
        this.statusUntilMs = System.currentTimeMillis() + 3500L;
    }

    private void flushSessionStatus() {
        FreePaintRoofCanvasSession.StatusHint hint = session.consumeStatus();
        if (hint == null) return;
        if (hint.arg().isEmpty()) {
            setStatus(tr(hint.langKey()));
        } else {
            setStatus(tr(hint.langKey(), hint.arg()));
        }
    }

    private void clampPresetScroll() {
        int maxScroll = Math.max(0, CustomClientAssetCache.savedRoofPresets().size() - PRESET_VISIBLE_ROWS);
        presetScroll = Math.max(0, Math.min(presetScroll, maxScroll));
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

        presetNameBox = new AquaEditBox(font, RIGHT_X + 4, 239, 96, 18,
                Component.translatable("gui.hexie.free_paint.preset_name"));
        presetNameBox.setMaxLength(PaintLimits.MAX_PRESET_NAME_LENGTH);
        presetNameBox.setValue(existingName != null ? existingName : "");
        presetNameBox.setHint(Component.translatable("gui.hexie.free_paint.preset_name_hint"));
        addWidget(presetNameBox);

        if (!entranceStarted) {
            entranceStarted = true;
            CustomClientAssetCache.addPresetChangeListener(presetListener);
            if (!session.isView2DMode()) {
                // Start the 3D fly-in first; Genie opens once entrance hits 0.72f.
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
        closePopups();
        entranceAnimator.finishImmediately();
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
        draggingWallHeightSlider = false;
        draggingVOffsetSlider = false;
        sliderFineMode = false;
        sliderFineAccum = 0.0;
        viewportCtrlDragMode = 0;
        viewportCtrlAccum = 0.0;
    }

    private void finishClosingNow() {
        genieEffect.finishImmediately();
        super.onClose();
    }

    @Override
    public void removed() {
        CustomClientAssetCache.removePresetChangeListener(presetListener);
        closePopups();
        endAllInteractions();
        genieEffect.close();
        super.removed();
    }

    // ---- Preset & Export Actions (Delegated to :core FreePaintRoofCanvasSession) ----

    private void commitApply() {
        try {
            session.setPresetName(currentPresetName());
            FreePaintRoofCanvasSession.ExportedRoof exported = session.exportConfig(
                    CustomClientAssetCache::serverKnowsHash,
                    CustomClientAssetCache::putLocalBlob);
            for (Map.Entry<String, byte[]> entry : exported.dirtyPngBlobs().entrySet()) {
                CustomNetworkHandlers.sendAssetUpload(AssetKind.PAINT_PNG, entry.getKey(), entry.getValue());
                CustomClientAssetCache.markServerKnowsHash(entry.getKey());
            }
            RoofConfig result = exported.config();
            CustomClientAssetCache.setActiveBrushRoofConfig(result);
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
            FreePaintRoofCanvasSession.ExportedRoof exported = session.exportForPresetSave(
                    currentPresetName(),
                    tr("gui.hexie.free_paint_roof.default_preset_name"),
                    CustomClientAssetCache::serverKnowsHash,
                    CustomClientAssetCache::putLocalBlob);
            RoofConfig withPreset = exported.config();
            if (presetNameBox != null) {
                presetNameBox.setValue(withPreset.presetName());
            }
            CustomNetworkHandlers.sendPaintPresetSaveRoof(
                    withPreset.presetId(),
                    withPreset.presetName(),
                    withPreset,
                    exported.dirtyPngBlobs());
            CustomClientAssetCache.setActiveBrushRoofConfig(withPreset);
            setStatus(tr("gui.hexie.free_paint.preset_saved", withPreset.presetName()));
        } catch (IOException ex) {
            setStatus(tr("gui.hexie.free_paint.encode_failed", ex.getMessage()));
        }
    }

    private void exportPresetToFile(PaintPresetEntry entry) {
        if (entry == null || !entry.isRoof() || entry.roofConfig() == null) return;
        try {
            CrhPanelBinaryCodec.RoofData data = FreePaintRoofCanvasSession.buildCrhRoofDataFromPreset(
                    entry, CustomClientAssetCache::getRawBlob, CrhPanelStorage.currentAuthorName());
            CrhPanelStorage.SaveOutcome out = CrhPanelStorage.saveRoofToLibrary(data, entry.name());
            setStatus(tr("gui.hexie.free_paint_roof.share_exported",
                    out.file().getFileName().toString(), out.byteSize()));
        } catch (Throwable ex) {
            setStatus(ex.getMessage());
        }
    }

    // ---- Rendering (Strict Mac OS X Aqua + Heiti Typography) ----

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Rendered inside render() to preserve Aqua Genie capture & transition cleanly.
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        syncDirtySlots();
        float entranceT = entranceAnimator.updateFrame();
        boolean entranceActiveThisFrame = entranceAnimator.isActive();
        RoofConfig liveCfg = livePreviewConfig();

        // Phase 1: Wait until the 3D roof reaches 72% arrival before launching the Aqua Genie window.
        if (!genieOpenTriggered) {
            viewport3D.prepareTargetForEntrance(
                    screenWinX, screenWinY, uiScale,
                    VIEW_X, VIEW_Y, VIEW_W, VIEW_H,
                    session.revision(), liveCfg, session::slotPixels);
            if (!entranceActiveThisFrame || entranceAnimator.shouldTriggerGenie(entranceT)) {
                genieOpenTriggered = true;
                genieEffect.startOpen();
            } else {
                entranceAnimator.renderRoofOverlay(
                        gui, width, height, viewport3D, liveCfg, session.isPreviewAcCutout(), entranceT);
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
                        entranceAnimator.renderRoofOverlay(
                                gui, width, height, viewport3D, liveCfg, session.isPreviewAcCutout(), entranceT);
                    } else {
                        entranceAnimator.renderRoofLandedOverlay(
                                gui, width, height, viewport3D, liveCfg, session.isPreviewAcCutout());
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
            entranceAnimator.renderRoofOverlay(
                    gui, width, height, viewport3D, liveCfg, session.isPreviewAcCutout(), entranceT);
        }

        if (colorPicker != null) colorPicker.render(gui, font, mouseX, mouseY);
        if (texturePicker != null) texturePicker.render(gui, font, mouseX, mouseY);
        if (cropOverlay != null) cropOverlay.render(gui, font, mouseX, mouseY);
        if (sharePopup != null) sharePopup.render(gui, font, mouseX, mouseY);
    }

    private void renderScaledWindow(GuiGraphics gui, int mouseX, int mouseY, float partialTick,
                                    boolean hideViewportBody) {
        int lmx = hasModalPopup() ? -1000 : (int) Math.round(toLocalX(mouseX));
        int lmy = hasModalPopup() ? -1000 : (int) Math.round(toLocalY(mouseY));

        gui.pose().pushPose();
        gui.pose().translate(screenWinX, screenWinY, 0.0f);
        if (uiScale < 0.999f) {
            gui.pose().scale(uiScale, uiScale, 1.0f);
        }

        // Main Mac OS X Aqua brushed-silver + pinstripe + Finder blue-gray sidebar chrome
        AquaTheme.drawWindowFrame(gui, 0, 0, WIN_W, WIN_H, HEADER_H, HEADER_H, SIDEBAR_W, FOOTER_H, false);

        renderTitlebar(gui, lmx, lmy, hideViewportBody);
        renderLeftSidebar(gui, lmx, lmy);
        renderCenterStage(gui, lmx, lmy, mouseX, mouseY, hideViewportBody);
        renderGeometryBar(gui, lmx, lmy);
        renderRightSidebar(gui, lmx, lmy, partialTick);
        renderFooter(gui, lmx, lmy);

        gui.pose().popPose();
    }

    private void renderTitlebar(GuiGraphics gui, int lmx, int lmy, boolean hideViewportBody) {
        boolean closeHov = inRect(lmx, lmy, 8, 8, 8, 8);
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
                                PaintLimits.formatTenth(session.wallHeight()), formatSigned(session.verticalOffset()), acState);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, lcdText, lcdW - 10),
                lcdX + lcdW / 2, lcdY + 5, AquaTheme.TEXT_LCD_TITLE);

        // Right-side titlebar pills: [3D/2D] [AC Cutout] [Lit/Unlit] [Reset]
        drawPill(gui, 352, 4, 36, 16, session.isView2DMode() ? "2D" : "3D",
                inRect(lmx, lmy, 352, 4, 36, 16), session.isView2DMode());
        drawPill(gui, 391, 4, 52, 16, tr("gui.hexie.free_paint_roof.preview_ac"),
                inRect(lmx, lmy, 391, 4, 52, 16), session.isPreviewAcCutout());
        drawPill(gui, 446, 4, 36, 16,
                viewport3D.isShadingEnabled() ? tr("gui.hexie.free_paint.lit") : tr("gui.hexie.free_paint.unlit"),
                inRect(lmx, lmy, 446, 4, 36, 16), viewport3D.isShadingEnabled());
        drawPill(gui, 485, 4, 32, 16, tr("gui.hexie.free_paint.cam_reset"),
                inRect(lmx, lmy, 485, 4, 32, 16), false);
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
                    inRect(lmx, lmy, bx, by, 45, 16), session.tool() == tools[i]);
        }

        // Undo / Redo / Grid
        drawPill(gui, 6, 99, 30, 15, "↩", inRect(lmx, lmy, 6, 99, 30, 15), false);
        drawPill(gui, 38, 99, 30, 15, "↪", inRect(lmx, lmy, 38, 99, 30, 15), false);
        drawPill(gui, 70, 99, 28, 15, tr("gui.hexie.free_paint.grid"),
                inRect(lmx, lmy, 70, 99, 28, 15), session.isShowGrid());

        // Resolution toggle (16x16 / 32x32)
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.resolution"), 8, 120, AquaTheme.TEXT_HEADER_NAVY);
        drawPill(gui, 6, 131, 45, 15, "16×16",
                inRect(lmx, lmy, 6, 131, 45, 15), session.resolution() == PaintResolution.RES_16);
        drawPill(gui, 53, 131, 45, 15, "32×32",
                inRect(lmx, lmy, 53, 131, 45, 15), session.resolution() == PaintResolution.RES_32);

        // Active color + railway swatches
        int curRgb = session.currentColorRgb();
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint.color"), 8, 152, AquaTheme.TEXT_HEADER_NAVY);
        AquaTheme.drawClickableSwatch(gui, 6, 163, 28, 16, curRgb, inRect(lmx, lmy, 6, 163, 28, 16));
        AquaTheme.drawText(gui, font, String.format("#%06X", curRgb), 38, 167, AquaTheme.TEXT_SECONDARY);

        int swCount = FreePaintRoofCanvasSession.swatchCount();
        for (int i = 0; i < swCount; i++) {
            int col = i % 6;
            int row = i / 6;
            int sx = 6 + col * 15;
            int sy = 183 + row * 14;
            int sw = FreePaintRoofCanvasSession.swatchRgb(i);
            AquaTheme.drawClickableSwatch(gui, sx, sy, 13, 12, sw, inRect(lmx, lmy, sx, sy, 13, 12));
            if (sw == curRgb) {
                gui.renderOutline(sx - 1, sy - 1, 15, 14, AquaTheme.AQUA_BLUE);
            }
        }

        // Quick extract / import / reset buttons
        drawPill(gui, 6, 217, 92, 16, tr("gui.hexie.free_paint.extract_btn"),
                inRect(lmx, lmy, 6, 217, 92, 16), false);
        drawPill(gui, 6, 236, 92, 16, tr("gui.hexie.free_paint.import_btn"),
                inRect(lmx, lmy, 6, 236, 92, 16), false);
        drawPill(gui, 6, 255, 92, 16, tr("gui.hexie.free_paint_roof.reset_25g"),
                inRect(lmx, lmy, 6, 255, 92, 16), false);
    }

    private void renderCenterStage(GuiGraphics gui, int lmx, int lmy, int rawMouseX, int rawMouseY,
                                   boolean hideViewportBody) {
        SurfaceGroup active = session.activeSurface();
        RoofPaintSlot.Zone zone = session.activeZone();

        // Row 1 (y=28): 3-Zone selector bar with color-coded dots (Red=Wall, Yellow=Eave, Blue=Crown)
        drawZoneTab(gui, 110, 28, 80, 16, 0xFFE04842, tr("gui.hexie.free_paint_roof.zone.wall"),
                inRect(lmx, lmy, 110, 28, 80, 16), zone == RoofPaintSlot.Zone.WALL);
        drawZoneTab(gui, 193, 28, 86, 16, 0xFFE5A424, tr("gui.hexie.free_paint_roof.zone.eave"),
                inRect(lmx, lmy, 193, 28, 86, 16), zone == RoofPaintSlot.Zone.EAVE);
        drawZoneTab(gui, 282, 28, 74, 16, 0xFF2882EC, tr("gui.hexie.free_paint_roof.zone.crown"),
                inRect(lmx, lmy, 282, 28, 74, 16), zone == RoofPaintSlot.Zone.CROWN);

        // Row 2 (y=47): Sub-surface pills for the active zone
        if (zone == RoofPaintSlot.Zone.WALL) {
            drawPill(gui, 110, 47, 74, 15, tr(SurfaceGroup.WALL_OUTER.langKey()),
                    inRect(lmx, lmy, 110, 47, 74, 15), active == SurfaceGroup.WALL_OUTER);
            drawPill(gui, 187, 47, 74, 15, tr(SurfaceGroup.WALL_INNER.langKey()),
                    inRect(lmx, lmy, 187, 47, 74, 15), active == SurfaceGroup.WALL_INNER);
        } else if (zone == RoofPaintSlot.Zone.EAVE) {
            drawPill(gui, 110, 47, 78, 15, tr(SurfaceGroup.EAVE_OUTER.langKey()),
                    inRect(lmx, lmy, 110, 47, 78, 15), active == SurfaceGroup.EAVE_OUTER);
            drawPill(gui, 191, 47, 82, 15, tr(SurfaceGroup.CEILING.langKey()),
                    inRect(lmx, lmy, 191, 47, 82, 15), active == SurfaceGroup.CEILING);
            drawPill(gui, 276, 47, 80, 15, tr(SurfaceGroup.AC_DECK.langKey()),
                    inRect(lmx, lmy, 276, 47, 80, 15), active == SurfaceGroup.AC_DECK);
        } else {
            drawPill(gui, 110, 47, 118, 15, tr(SurfaceGroup.CROWN.langKey()),
                    inRect(lmx, lmy, 110, 47, 118, 15), active == SurfaceGroup.CROWN);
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
                        ? tr("gui.hexie.free_paint_roof.ctrl_offset_hud", formatSigned(session.verticalOffset()))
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
        drawPill(gui, gx + 58, ry1, 14, 14, "-", inRect(lmx, lmy, gx + 58, ry1, 14, 14), false);
        float wNorm = (wallHeight - RoofConfig.MIN_WALL_HEIGHT)
                / Math.max(1.0f, RoofConfig.MAX_WALL_HEIGHT - RoofConfig.MIN_WALL_HEIGHT);
        boolean wSliderHov = draggingWallHeightSlider || inRect(lmx, lmy, gx + 75, ry1, 148, 14);
        AquaTheme.drawAquaSlider(gui, gx + 75, ry1, 148, wNorm, wSliderHov);
        drawPill(gui, gx + 226, ry1, 14, 14, "+", inRect(lmx, lmy, gx + 226, ry1, 14, 14), false);

        // Row 2 (y=253): Vertical Offset (-8..+8) Aqua Slider + Steppers + Reset 0
        int ry2 = gy + 19;
        boolean oFine = draggingVOffsetSlider && hasControlDown();
        gui.fill(gx + 5, ry2 + 5, gx + 9, ry2 + 9, 0xFF30A46C);
        AquaTheme.drawText(gui, font,
                AquaTheme.trimText(font, tr("gui.hexie.free_paint_roof.v_offset") + " " + formatSigned(verticalOffset), 44),
                gx + 12, ry2 + 3, oFine ? AquaTheme.TEXT_HEADER_NAVY : AquaTheme.TEXT_PRIMARY);
        drawPill(gui, gx + 58, ry2, 14, 14, "-", inRect(lmx, lmy, gx + 58, ry2, 14, 14), false);
        float oNorm = (verticalOffset - RoofConfig.MIN_VERTICAL_OFFSET)
                / Math.max(1.0f, RoofConfig.MAX_VERTICAL_OFFSET - RoofConfig.MIN_VERTICAL_OFFSET);
        boolean oSliderHov = draggingVOffsetSlider || inRect(lmx, lmy, gx + 75, ry2, 126, 14);
        AquaTheme.drawAquaSlider(gui, gx + 75, ry2, 126, oNorm, oSliderHov);
        drawPill(gui, gx + 204, ry2, 14, 14, "+", inRect(lmx, lmy, gx + 204, ry2, 14, 14), false);
        drawPill(gui, gx + 220, ry2, 20, 14, "0", inRect(lmx, lmy, gx + 220, ry2, 20, 14), false);

        // Row 3 (y=269): Rain Gutter toggle + color swatch + Edge Trim color swatch
        int ry3 = gy + 35;
        drawPill(gui, gx + 5, ry3, 52, 15,
                session.isGutterEnabled()
                        ? tr("gui.hexie.free_paint_roof.gutter_on")
                        : tr("gui.hexie.free_paint_roof.gutter_off"),
                inRect(lmx, lmy, gx + 5, ry3, 52, 15), session.isGutterEnabled());
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.gutter_col"), gx + 62, ry3 + 4, AquaTheme.TEXT_SECONDARY);
        AquaTheme.drawClickableSwatch(gui, gx + 98, ry3 + 1, 20, 14, session.gutterColorRgb(),
                inRect(lmx, lmy, gx + 98, ry3 + 1, 20, 14));

        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.edge_col"), gx + 128, ry3 + 4, AquaTheme.TEXT_SECONDARY);
        AquaTheme.drawClickableSwatch(gui, gx + 164, ry3 + 1, 20, 14, session.edgeColorRgb(),
                inRect(lmx, lmy, gx + 164, ry3 + 1, 20, 14));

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

    private void renderRightSidebar(GuiGraphics gui, int lmx, int lmy, float partialTick) {
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.presets_title"),
                RIGHT_X + 2, 30, AquaTheme.TEXT_HEADER_NAVY);

        List<PaintPresetEntry> presets = CustomClientAssetCache.savedRoofPresets();
        int lx = RIGHT_X, ly = 42, lw = RIGHT_W - 8, lh = PRESET_VISIBLE_ROWS * 31 + 4;
        gui.fill(lx, ly, lx + lw, ly + lh, 0xFFF7F9FC);
        gui.renderOutline(lx, ly, lw, lh, AquaTheme.BORDER_INNER);

        if (presets.isEmpty()) {
            AquaTheme.drawTextCentered(gui, font, tr("gui.hexie.free_paint.no_presets"),
                    lx + lw / 2, ly + lh / 2 - 4, AquaTheme.TEXT_SECONDARY);
        } else {
            int maxScroll = Math.max(0, presets.size() - PRESET_VISIBLE_ROWS);
            presetScroll = Math.max(0, Math.min(presetScroll, maxScroll));
            for (int i = 0; i < PRESET_VISIBLE_ROWS; i++) {
                int idx = presetScroll + i;
                if (idx >= presets.size()) break;
                PaintPresetEntry entry = presets.get(idx);
                int ry = ly + 2 + i * 31;
                boolean hov = inRect(lmx, lmy, lx + 2, ry, lw - 4, 29);
                boolean active = !session.presetId().isEmpty() && entry.id().equals(session.presetId());
                gui.fill(lx + 2, ry, lx + lw - 2, ry + 29,
                        active ? 0xFFD5E8FC : (hov ? 0xFFE8F1FC : ((i & 1) == 0 ? 0xFFFFFFFF : 0xFFF2F5FA)));

                String trimmed = AquaTheme.trimText(font, entry.name(), lw - 44);
                AquaTheme.drawText(gui, font, trimmed, lx + 6, ry + 4, AquaTheme.TEXT_PRIMARY);
                RoofConfig rc = entry.roofConfig();
                String sub = rc != null ? (rc.resolution().size() + "px · H" + PaintLimits.formatTenth(rc.wallHeight())) : "";
                AquaTheme.drawText(gui, font, sub, lx + 6, ry + 16, AquaTheme.TEXT_SECONDARY);

                int expX = lx + lw - 38;
                int delX = lx + lw - 20;
                drawPill(gui, expX, ry + 7, 16, 14, "^", inRect(lmx, lmy, expX, ry + 7, 16, 14), false);
                drawPill(gui, delX, ry + 7, 16, 14, "×", inRect(lmx, lmy, delX, ry + 7, 16, 14), false);
            }
            AquaTheme.drawVerticalScrollbar(gui, lx + lw + 2, ly, lh,
                    presetScroll, maxScroll, PRESET_VISIBLE_ROWS, presets.size());
        }

        // Preset name box + Save to Creative Tab
        if (hasModalPopup()) {
            AquaTheme.blitNineSlice(gui, RIGHT_X + 4, 239, 96, 18, 0, 120, 64, 18, 4, 4);
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, currentPresetName(), 88),
                    RIGHT_X + 8, 244, AquaTheme.TEXT_SECONDARY);
        } else if (presetNameBox != null) {
            presetNameBox.render(gui, lmx, lmy, partialTick);
        }
        drawPill(gui, RIGHT_X + 103, 240, 51, 16, tr("gui.hexie.free_paint.save_preset"),
                inRect(lmx, lmy, RIGHT_X + 103, 240, 51, 16), true);

        // .crhpanel Share / Import button
        AquaTheme.drawAquaPill(gui, font, RIGHT_X + 4, 261, 150, 18, tr("gui.hexie.free_paint.share_btn"),
                inRect(lmx, lmy, RIGHT_X + 4, 261, 150, 18), false, false);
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
                inRect(lmx, lmy, WIN_W - 134, fy + 4, 56, 18), false, false);
        AquaTheme.drawAquaPill(gui, font, WIN_W - 72, fy + 4, 64, 18, tr("gui.hexie.free_paint.apply"),
                inRect(lmx, lmy, WIN_W - 72, fy + 4, 64, 18), true, true);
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

    // ---- Mouse & Keyboard Input ----

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (genieEffect.isAnimating()) return true;
        if (entranceAnimator.isActive()) {
            entranceAnimator.finishImmediately();
            if (!genieOpenTriggered) {
                genieOpenTriggered = true;
                genieEffect.startOpen();
            }
            return true;
        }

        if (colorPicker != null) return colorPicker.mouseClicked(mouseX, mouseY, button);
        if (texturePicker != null) return texturePicker.mouseClicked(mouseX, mouseY, button);
        if (cropOverlay != null) return cropOverlay.mouseClicked(mouseX, mouseY, button);
        if (sharePopup != null) return sharePopup.mouseClicked(mouseX, mouseY, button);

        double lmx = toLocalX(mouseX);
        double lmy = toLocalY(mouseY);

        if (presetNameBox != null) {
            if (inRect(lmx, lmy, RIGHT_X + 4, 239, 96, 18)) {
                setFocused(presetNameBox);
                presetNameBox.setFocused(true);
                return presetNameBox.mouseClicked(lmx, lmy, button);
            } else if (getFocused() == presetNameBox || presetNameBox.isFocused()) {
                presetNameBox.setFocused(false);
                setFocused(null);
            }
        }

        // Viewport interactions
        if (inRect(lmx, lmy, VIEW_X, VIEW_Y, VIEW_W, VIEW_H)) {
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

        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);

        // Titlebar buttons
        if (inRect(lmx, lmy, 8, 8, 8, 8)) { onClose(); return true; }
        if (inRect(lmx, lmy, 352, 4, 36, 16)) { session.toggleView2DMode(); return true; }
        if (inRect(lmx, lmy, 391, 4, 52, 16)) { session.togglePreviewAcCutout(); return true; }
        if (inRect(lmx, lmy, 446, 4, 36, 16)) { viewport3D.toggleShading(); return true; }
        if (inRect(lmx, lmy, 485, 4, 32, 16)) {
            viewport3D.snapIsoReset();
            if (hasShiftDown() && !session.isView2DMode()) {
                entranceAnimator.startRandom(worldAnchor);
                setStatus(tr(entranceAnimator.currentStyle().langKey()));
            }
            return true;
        }

        // Left sidebar tools
        FreePaintRoofCanvasSession.Tool[] tools = FreePaintRoofCanvasSession.Tool.values();
        for (int i = 0; i < tools.length; i++) {
            int bx = 6 + (i % 2) * 47;
            int by = 42 + (i / 2) * 18;
            if (inRect(lmx, lmy, bx, by, 45, 16)) {
                session.setTool(tools[i]);
                return true;
            }
        }
        if (inRect(lmx, lmy, 6, 99, 30, 15)) { session.undo(); return true; }
        if (inRect(lmx, lmy, 38, 99, 30, 15)) { session.redo(); return true; }
        if (inRect(lmx, lmy, 70, 99, 28, 15)) { session.toggleShowGrid(); return true; }
        if (inRect(lmx, lmy, 6, 131, 45, 15)) { session.changeResolution(PaintResolution.RES_16); return true; }
        if (inRect(lmx, lmy, 53, 131, 45, 15)) { session.changeResolution(PaintResolution.RES_32); return true; }

        // Active color swatch -> AquaColorPicker
        if (inRect(lmx, lmy, 6, 163, 28, 16)) {
            colorPicker = new AquaColorPicker((int) mouseX, (int) mouseY, width, height, session.currentColorRgb(),
                    session::setCurrentColorRgb, () -> colorPicker = null);
            return true;
        }
        int swCount = FreePaintRoofCanvasSession.swatchCount();
        for (int i = 0; i < swCount; i++) {
            int sx = 6 + (i % 6) * 15;
            int sy = 183 + (i / 6) * 14;
            if (inRect(lmx, lmy, sx, sy, 13, 12)) {
                session.selectSwatch(i);
                return true;
            }
        }

        // Extract carriage texture / Import local image / Reset 25G default
        if (inRect(lmx, lmy, 6, 217, 92, 16)) {
            final SurfaceGroup targetGroup = session.activeSurface();
            texturePicker = new CarriageTexturePickerPopup(width, height, session.resolutionSize(), pixels -> {
                session.applyExtractedTexture(targetGroup, pixels);
                flushSessionStatus();
            }, () -> texturePicker = null);
            return true;
        }
        if (inRect(lmx, lmy, 6, 236, 92, 16)) {
            final SurfaceGroup targetGroup = session.activeSurface();
            final int tw = session.stitchedWidth();
            final int th = session.stitchedHeight(targetGroup);
            ImageImportCropOverlay.openFilePickerAsync(img -> {
                if (cropOverlay != null) cropOverlay.close();
                cropOverlay = new ImageImportCropOverlay(width, height, tw, th, img, result -> {
                    session.applyImportedCrop(targetGroup, new ImageCropResampler.CropResult(
                            result.width(), result.height(), result.argbPixels(), result.compositeAlpha()));
                    cropOverlay = null;
                    flushSessionStatus();
                }, () -> cropOverlay = null);
            }, this::setStatus);
            return true;
        }
        if (inRect(lmx, lmy, 6, 255, 92, 16)) {
            session.resetActiveGroupToDefault();
            flushSessionStatus();
            return true;
        }

        // 3-Zone Tabs
        if (inRect(lmx, lmy, 110, 28, 80, 16)) { selectSurface(SurfaceGroup.WALL_OUTER); return true; }
        if (inRect(lmx, lmy, 193, 28, 86, 16)) { selectSurface(SurfaceGroup.EAVE_OUTER); return true; }
        if (inRect(lmx, lmy, 282, 28, 74, 16)) { selectSurface(SurfaceGroup.CROWN); return true; }

        // Sub-surface buttons
        RoofPaintSlot.Zone zone = session.activeZone();
        if (zone == RoofPaintSlot.Zone.WALL) {
            if (inRect(lmx, lmy, 110, 47, 74, 15)) { selectSurface(SurfaceGroup.WALL_OUTER); return true; }
            if (inRect(lmx, lmy, 187, 47, 74, 15)) { selectSurface(SurfaceGroup.WALL_INNER); return true; }
        } else if (zone == RoofPaintSlot.Zone.EAVE) {
            if (inRect(lmx, lmy, 110, 47, 78, 15)) { selectSurface(SurfaceGroup.EAVE_OUTER); return true; }
            if (inRect(lmx, lmy, 191, 47, 82, 15)) { selectSurface(SurfaceGroup.CEILING); return true; }
            if (inRect(lmx, lmy, 276, 47, 80, 15)) { selectSurface(SurfaceGroup.AC_DECK); return true; }
        } else {
            if (inRect(lmx, lmy, 110, 47, 118, 15)) { selectSurface(SurfaceGroup.CROWN); return true; }
        }

        // Geometry bar controls (gy = 234, rows at ry1 = 237, ry2 = 253, ry3 = 269)
        int gx = VIEW_X, gy = 234;
        int ry1 = gy + 3, ry2 = gy + 19, ry3 = gy + 35;
        float stepDelta = hasControlDown() ? 0.1f : 1.0f;
        if (inRect(lmx, lmy, gx + 58, ry1, 14, 14)) {
            session.stepWallHeight(-stepDelta);
            return true;
        }
        if (inRect(lmx, lmy, gx + 75, ry1, 148, 14)) {
            draggingWallHeightSlider = true;
            sliderFineAccum = 0.0;
            sliderFineMode = hasControlDown();
            if (!sliderFineMode) {
                applyWallHeightFromSliderX(lmx);
            }
            return true;
        }
        if (inRect(lmx, lmy, gx + 226, ry1, 14, 14)) {
            session.stepWallHeight(stepDelta);
            return true;
        }
        if (inRect(lmx, lmy, gx + 58, ry2, 14, 14)) {
            session.stepVerticalOffset(-stepDelta);
            return true;
        }
        if (inRect(lmx, lmy, gx + 75, ry2, 126, 14)) {
            draggingVOffsetSlider = true;
            sliderFineAccum = 0.0;
            sliderFineMode = hasControlDown();
            if (!sliderFineMode) {
                applyVOffsetFromSliderX(lmx);
            }
            return true;
        }
        if (inRect(lmx, lmy, gx + 204, ry2, 14, 14)) {
            session.stepVerticalOffset(stepDelta);
            return true;
        }
        if (inRect(lmx, lmy, gx + 220, ry2, 20, 14)) {
            session.resetVerticalOffset();
            return true;
        }
        if (inRect(lmx, lmy, gx + 5, ry3, 52, 15)) {
            session.toggleGutterEnabled();
            return true;
        }
        if (inRect(lmx, lmy, gx + 98, ry3 + 1, 20, 14)) {
            colorPicker = new AquaColorPicker((int) mouseX, (int) mouseY, width, height, session.gutterColorRgb(),
                    session::setGutterColorRgb, () -> colorPicker = null);
            return true;
        }
        if (inRect(lmx, lmy, gx + 164, ry3 + 1, 20, 14)) {
            colorPicker = new AquaColorPicker((int) mouseX, (int) mouseY, width, height, session.edgeColorRgb(),
                    session::setEdgeColorRgb, () -> colorPicker = null);
            return true;
        }

        // Right sidebar presets
        List<PaintPresetEntry> presets = CustomClientAssetCache.savedRoofPresets();
        int lx = RIGHT_X, ly = 42, lw = RIGHT_W - 8;
        for (int i = 0; i < PRESET_VISIBLE_ROWS; i++) {
            int idx = presetScroll + i;
            if (idx >= presets.size()) break;
            PaintPresetEntry entry = presets.get(idx);
            int ry = ly + 2 + i * 31;
            int expX = lx + lw - 38;
            int delX = lx + lw - 20;
            if (inRect(lmx, lmy, expX, ry + 7, 16, 14)) {
                exportPresetToFile(entry);
                return true;
            }
            if (inRect(lmx, lmy, delX, ry + 7, 16, 14)) {
                CustomNetworkHandlers.sendPaintPresetDelete(entry.id());
                if (entry.id().equals(session.presetId())) {
                    session.setPresetId("");
                }
                return true;
            }
            if (inRect(lmx, lmy, lx + 2, ry, lw - 4, 29)) {
                if (session.loadPreset(entry, CustomClientAssetCache::getRawBlob)) {
                    syncNameBoxFromSession();
                    flushSessionStatus();
                }
                return true;
            }
        }
        if (inRect(lmx, lmy, RIGHT_X + 103, 240, 51, 16)) {
            commitSavePreset();
            return true;
        }
        if (inRect(lmx, lmy, RIGHT_X + 4, 261, 150, 18)) {
            if (sharePopup != null) sharePopup.close();
            sharePopup = new CrhRoofSharePopup(
                    width, height, currentPresetName(),
                    () -> session.toCrhRoofData(currentPresetName(), CrhPanelStorage.currentAuthorName()),
                    imported -> {
                        sharePopup = null;
                        session.importCrhRoofData(imported);
                        syncNameBoxFromSession();
                        flushSessionStatus();
                    },
                    () -> {
                        if (sharePopup != null) {
                            sharePopup.close();
                            sharePopup = null;
                        }
                    });
            return true;
        }

        // Footer Cancel / Apply
        int fy = WIN_H - FOOTER_H;
        if (inRect(lmx, lmy, WIN_W - 134, fy + 4, 56, 18)) { onClose(); return true; }
        if (inRect(lmx, lmy, WIN_W - 72, fy + 4, 64, 18)) { commitApply(); return true; }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (genieEffect.isAnimating() || entranceAnimator.isActive()) return true;
        if (colorPicker != null) return colorPicker.mouseDragged(mouseX, mouseY);
        if (cropOverlay != null) return cropOverlay.mouseDragged(mouseX, mouseY, button);
        if (hasModalPopup()) return true;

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
        return super.mouseDragged(toLocalX(mouseX), toLocalY(mouseY), button, dragX / uiScale, dragY / uiScale);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (genieEffect.isAnimating()) return true;
        if (sharePopup != null) return true;
        if (colorPicker != null) return colorPicker.mouseReleased();
        if (cropOverlay != null) return cropOverlay.mouseReleased();
        endAllInteractions();
        return super.mouseReleased(toLocalX(mouseX), toLocalY(mouseY), button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (genieEffect.isAnimating() || entranceAnimator.isActive()) return true;
        if (texturePicker != null) return texturePicker.mouseScrolled(deltaY);
        if (cropOverlay != null) return cropOverlay.mouseScrolled(deltaY);
        if (sharePopup != null) return sharePopup.mouseScrolled(mouseX, mouseY, deltaY);
        if (hasModalPopup()) return true;

        double lmx = toLocalX(mouseX);
        double lmy = toLocalY(mouseY);
        if (!session.isView2DMode() && inRect(lmx, lmy, VIEW_X, VIEW_Y, VIEW_W, VIEW_H)) {
            viewport3D.zoom(deltaY);
            return true;
        }
        if (inRect(lmx, lmy, RIGHT_X, 42, RIGHT_W, PRESET_VISIBLE_ROWS * 31 + 4)) {
            int maxScroll = Math.max(0, CustomClientAssetCache.savedRoofPresets().size() - PRESET_VISIBLE_ROWS);
            presetScroll = Math.max(0, Math.min(maxScroll, presetScroll + (deltaY > 0 ? -1 : 1)));
            return true;
        }
        return super.mouseScrolled(lmx, lmy, deltaX, deltaY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256) {
            if (colorPicker != null) {
                colorPicker.cancelAndClose();
                return true;
            }
            if (hasModalPopup()) {
                closePopups();
                return true;
            }
            if (presetNameBox != null && presetNameBox.isFocused()) {
                presetNameBox.setFocused(false);
                setFocused(null);
                return true;
            }
            onClose();
            return true;
        }
        if (genieEffect.isAnimating()) return true;
        if (texturePicker != null) return texturePicker.keyPressed(keyCode);
        if (cropOverlay != null) return cropOverlay.keyPressed(keyCode);
        if (sharePopup != null) return sharePopup.keyPressed(keyCode);
        if (colorPicker != null) return true;

        if (presetNameBox != null && presetNameBox.isFocused()) {
            return presetNameBox.keyPressed(keyCode, scanCode, modifiers);
        }
        if (hasControlDown()) {
            if (keyCode == 90) { session.undo(); return true; }
            if (keyCode == 89) { session.redo(); return true; }
        }
        if (keyCode >= 49 && keyCode <= 54) {
            selectSurface(SurfaceGroup.values()[keyCode - 49]);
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
    public boolean charTyped(char codePoint, int modifiers) {
        if (genieEffect.isAnimating()) return true;
        if (texturePicker != null) return texturePicker.charTyped(codePoint);
        if (hasModalPopup()) return true;
        if (presetNameBox != null && presetNameBox.isFocused()) {
            return presetNameBox.charTyped(codePoint, modifiers);
        }
        return super.charTyped(codePoint, modifiers);
    }

    private static String formatSigned(float v) {
        return PaintLimits.formatSignedTenth(v);
    }

    private static boolean inRect(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
