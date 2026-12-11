package willow.train.hexie.mc.neoforge1211.itrains.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.collision.CarriageCollisionVolume;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.PartCatalog;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg;
import willow.train.hexie.consist.sync.TrainComposition;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.itrains.ITrains3DStageState;
import willow.train.hexie.itrains.ITrains3DStageState.DragCommit;
import willow.train.hexie.itrains.ITrains3DStageState.PickResult;
import willow.train.hexie.itrains.ITrains3DStageState.Ray;
import willow.train.hexie.itrains.ITrains3DStageState.StageCell;
import willow.train.hexie.itrains.ITrains3DStageState.StageFrame;
import willow.train.hexie.itrains.ITrains3DStageState.StageScene;
import willow.train.hexie.itrains.ITrains3DStageState.StageSticker;
import willow.train.hexie.itrains.ITrains3DStageState.TooltipSpec;
import willow.train.hexie.itrains.ITrains3DStageState.VehicleMarkingGeometry;
import willow.train.hexie.itrains.ITrainsCategory;
import willow.train.hexie.itrains.ITrainsDraftState;
import willow.train.hexie.itrains.ITrainsSnapshot;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.custom.client.StickerClientController;
import willow.train.hexie.mc.neoforge1211.itrains.NeoForgeITrainsBridge;
import willow.train.hexie.mc.neoforge1211.itrains.StaticCarriageDiscovery;
import willow.train.hexie.mc.neoforge1211.itrains.client.pane.ITrainsPaneContext;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore;
import willow.train.hexie.mc.neoforge1211.signage.PassengerDisplayPanel.PassengerDisplayHost;
import willow.train.hexie.mc.neoforge1211.signage.VehicleMarkingSurface;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.RenderSubmission;

/**
 * Thin NeoForge 1.21.1 GUI adapter for the interactive 3D Overview stage inside {@code iTrains}.
 *
 * <p>Delegates 100% of camera orbit/pan/zoom, cutaway shell lift/fade, dual-carriage track slide,
 * exact-shape ray picking, planar Sticker ({@code WINDOW} + {@code DECAL}) &amp; FreePlace dragging,
 * decorative procedural rail-bed generation, and Channel D/E/B/C render emission to pure
 * {@code :core} {@link ITrains3DStageState}. Supports BOTH running carriages (via
 * {@link NeoForgeConsistClientBridge}) and static world carriages (via {@link StaticCarriageDiscovery},
 * {@link NeoForgeLevelBlockSpace}, and {@link StickerClientController#allEntries()}).
 */
public final class ITrainsOverview3DStageAdapter implements AutoCloseable {
    private static final int MAX_PREVIEW_BLOCKS = 32_768;
    private static final int CTRL_SIZE = 16;
    private static final int CTRL_GAP = 3;
    private static final String TEX_SOURCE_ID = "itrains_stage_textures";

    private static final String[] ICON_SHELL_HIDE = {
            "...#...", "..###..", ".#####.", "#######", ".......", ".......", ".#####."};
    private static final String[] ICON_SHELL_SHOW = {
            ".......", "#######", ".#####.", "..###..", "...#...", ".......", ".#####."};
    private static final String[] ICON_RESET = {
            "..###..", ".#...#.", "#....#.", "#...###", "#....#.", ".#.....", "..###.."};

    private record RawCell(
            Cell cell,
            BlockStateData data,
            BlockState mcState,
            Cell rootCell,
            boolean markingSurface,
            boolean passengerDisplay,
            @Nullable VehicleMarkingGeometry markingGeo,
            List<AABB> shapeBoxes
    ) {}

    private final ITrains3DStageState stageState = new ITrains3DStageState();

    private @Nullable Object loadedSceneKey;
    private int loadedCarriageIndex = -1;
    private long loadedFingerprint = 0L;
    private long lastPollMs = 0L;
    private long lastUploadedAssetGen = Long.MIN_VALUE;
    private long texSubmissionFrameId = 0L;
    private boolean forceReload = false;

    private Map<Cell, BlockId> rootBlockByCell = Map.of();
    private Map<Cell, String> rootNameByCell = Map.of();

    private boolean draggingRotate = false;
    private boolean draggingPanTrack = false;
    private double dragPressMouseX = 0.0;
    private double dragPressMouseY = 0.0;
    private boolean dragMovedPastSlop = false;

    private int viewX, viewY, viewW, viewH;
    private int innerX, innerY, innerW, innerH;
    private boolean visibleThisFrame = false;
    private @Nullable ITrainsCarriageFlowEditPopup activePopup;

    public ITrainsOverview3DStageAdapter() {
        installAssetResolvers();
    }

    public ITrains3DStageState stageState() {
        return stageState;
    }

    /**
     * Ensures the active carriage's 3D {@link StageScene} (running or static) is loaded and
     * synchronized with live cell/sticker/asset revisions.
     */
    public boolean ensureLoaded(ITrainsPaneContext ctx) {
        if (ctx == null) {
            unload();
            return false;
        }
        ITrainsSnapshot.CarriageSnapshot snap = ctx.draft().initial;
        stageState.setVisibleCategoryMask(ctx.draft().visibleCategoryMask);

        Object sceneKey = resolveSceneKey(snap);
        if (sceneKey == null) {
            unload();
            return false;
        }

        boolean keyChanged = !Objects.equals(sceneKey, loadedSceneKey);
        boolean shouldRebuild = keyChanged || stageState.currentScene() == null
                || (forceReload && !stageState.isDragging());

        long nowMs = System.currentTimeMillis();
        if (!shouldRebuild && !stageState.isDragging()
                && nowMs - lastPollMs >= ITrains3DStageState.FINGERPRINT_POLL_MS) {
            lastPollMs = nowMs;
            long fp = computeLiveFingerprint(ctx, snap);
            if (fp == 0L) {
                unload();
                return false;
            }
            if (fp != loadedFingerprint) {
                shouldRebuild = true;
            }
        }

        if (shouldRebuild) {
            forceReload = false;
            lastPollMs = nowMs;
            int carriageIdx = ctx.activeCarriageIndex();
            CapturedScene captured = captureScene(ctx, snap);
            if (captured == null || captured.scene().isEmpty()) {
                unload();
                return false;
            }

            boolean isCarriageSwitch = keyChanged
                    && stageState.currentScene() != null
                    && loadedCarriageIndex >= 0
                    && carriageIdx != loadedCarriageIndex;
            int switchDir = isCarriageSwitch ? Integer.compare(carriageIdx, loadedCarriageIndex) : 0;
            if (isCarriageSwitch && switchDir == 0) {
                switchDir = 1;
            }

            uploadDynamicTextures(captured.scene());
            stageState.setScene(captured.scene(), switchDir, nowSeconds());
            stageState.setVisibleCategoryMask(ctx.draft().visibleCategoryMask);

            this.rootBlockByCell = captured.rootBlockByCell();
            this.rootNameByCell = captured.rootNameByCell();
            this.loadedSceneKey = sceneKey;
            this.loadedCarriageIndex = carriageIdx;
            this.loadedFingerprint = captured.fingerprint();
            this.activePopup = null;
            this.dragMovedPastSlop = false;
            this.lastUploadedAssetGen = CustomClientAssetCache.generation();
        } else if (stageState.currentScene() != null) {
            long assetGen = CustomClientAssetCache.generation();
            if (assetGen != lastUploadedAssetGen) {
                uploadDynamicTextures(stageState.currentScene());
                installAssetResolvers();
                this.lastUploadedAssetGen = assetGen;
            }
        }

        return stageState.currentScene() != null && !stageState.currentScene().isEmpty();
    }

    public void markDirty() {
        this.forceReload = true;
        this.lastPollMs = 0L;
    }

    public boolean hasOpenPopup() {
        return activePopup != null;
    }

    public void dismissPopup() {
        this.activePopup = null;
    }

    public void onWindowMoved(int dx, int dy) {
        if (activePopup != null) {
            activePopup.translate(dx, dy);
        }
    }

    public void clearFrameState() {
        this.visibleThisFrame = false;
        this.stageState.clearHover();
    }

    public boolean isInsideViewport(double mouseX, double mouseY) {
        return visibleThisFrame
                && mouseX >= viewX && mouseX < viewX + viewW
                && mouseY >= viewY && mouseY < viewY + viewH;
    }

    public void render(GuiGraphics gui, ITrainsPaneContext ctx, int x, int y, int w, int h, int mouseX, int mouseY) {
        this.viewX = x;
        this.viewY = y;
        this.viewW = w;
        this.viewH = h;
        this.innerX = x + 1;
        this.innerY = y + 1;
        this.innerW = Math.max(1, w - 2);
        this.innerH = Math.max(1, h - 2);
        this.visibleThisFrame = stageState.currentScene() != null && !stageState.currentScene().isEmpty()
                && w > 24 && h > 24;
        if (!visibleThisFrame) {
            stageState.clearHover();
            return;
        }

        stageState.setVisibleCategoryMask(ctx.draft().visibleCategoryMask);

        boolean pointerInView = mouseX >= innerX && mouseX < innerX + innerW
                && mouseY >= innerY && mouseY < innerY + innerH;
        if (!stageState.isDragging()) {
            if (!stageState.isSwitching() && pointerInView && !draggingRotate && !draggingPanTrack
                    && !ctx.isColorPickerOpen() && activePopup == null
                    && controlAt(mouseX, mouseY) < 0 && stageState.isShellSettled()) {
                Ray ray = stageState.screenToRay(mouseX - innerX, mouseY - innerY, innerW, innerH);
                stageState.updateHover(ray.origin(), ray.dir(), ctx.draft().visibleCategoryMask);
            } else {
                stageState.clearHover();
            }
        }

        StageFrame frame = stageState.buildFrame(nowSeconds(), innerW, innerH, null);

        gui.fill(x + 1, y + 1, x + w + 1, y + h + 1, 0x22000000);
        gui.fillGradient(x, y, x + w, y + h, 0xFF1C2736, 0xFF2B3D54);
        gui.fillGradient(x + 1, y + (h * 2) / 3, x + w - 1, y + h - 1, 0x00121C29, 0x44101925);
        gui.flush();

        HexieCore.renderer().renderGuiViewport(frame.viewportRequest(), innerX, innerY, innerW, innerH);

        gui.renderOutline(x, y, w, h, 0xFF6B819E);
        gui.hLine(x + 1, x + w - 2, y + 1, 0x33FFFFFF);
        gui.flush();

        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        renderOverlayControls(gui, ctx.font(), frame, mouseX, mouseY);
    }

    public void renderOverlay(GuiGraphics gui, ITrainsPaneContext ctx, int mouseX, int mouseY) {
        if (activePopup != null) {
            activePopup.render(gui, ctx.font(), mouseX, mouseY);
            return;
        }
        if (!visibleThisFrame || ctx.isColorPickerOpen()
                || draggingRotate || draggingPanTrack || stageState.isDragging()) {
            return;
        }

        int ctrl = controlAt(mouseX, mouseY);
        if (ctrl == 0) {
            Component tip = Component.translatable(stageState.isShellHidden()
                    ? ITrains3DStageState.HINT_SHOW_SHELL
                    : ITrains3DStageState.HINT_HIDE_SHELL);
            gui.renderTooltip(ctx.font(), tip, mouseX, mouseY);
            return;
        }
        if (ctrl == 1) {
            gui.renderTooltip(ctx.font(), Component.translatable(ITrains3DStageState.HINT_RESET_VIEW), mouseX, mouseY);
            return;
        }

        Optional<TooltipSpec> tipSpec = stageState.hoverTooltip();
        if (tipSpec.isPresent()) {
            TooltipSpec spec = tipSpec.get();
            Component tip = spec.args().length == 0
                    ? Component.translatable(spec.langKey())
                    : Component.translatable(spec.langKey(), spec.args());
            gui.renderTooltip(ctx.font(), tip, mouseX, mouseY);
        }
    }

    public boolean mouseClicked(ITrainsPaneContext ctx, double mouseX, double mouseY, int button) {
        if (activePopup != null) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && activePopup.contains(mouseX, mouseY)) {
                ITrainsCategory chosen = activePopup.clickAt(mouseX, mouseY);
                if (chosen != null) {
                    activePopup = null;
                    playClickSound();
                    ctx.jumpToCategory(chosen);
                }
                return true;
            }
            activePopup = null;
            if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && isInsideViewport(mouseX, mouseY)) {
                startRotateDrag();
                return true;
            }
            if (button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE && isInsideViewport(mouseX, mouseY)) {
                startTrackPanDrag();
                return true;
            }
            return true;
        }

        if (!visibleThisFrame || !isInsideViewport(mouseX, mouseY)) {
            return false;
        }

        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            startRotateDrag();
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE) {
            startTrackPanDrag();
            return true;
        }
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return false;
        }

        int ctrl = controlAt(mouseX, mouseY);
        if (ctrl == 0) {
            if (stageState.hasShellBlocks()) {
                stageState.toggleShellCutaway(nowSeconds());
                activePopup = null;
                dragMovedPastSlop = false;
                playClickSound();
            }
            return true;
        }
        if (ctrl == 1) {
            stageState.startResetCamera(nowSeconds());
            playClickSound();
            return true;
        }

        if (!stageState.isSwitching() && stageState.isShellSettled()) {
            stageState.setVisibleCategoryMask(ctx.draft().visibleCategoryMask);
            Ray ray = stageState.screenToRay(mouseX - innerX, mouseY - innerY, innerW, innerH);
            PickResult hit = stageState.updateHover(ray.origin(), ray.dir(), ctx.draft().visibleCategoryMask);
            if (hit.isEmpty()) {
                return false;
            }
            if (hit.isDragTarget()) {
                if (stageState.beginDrag(ray.origin(), ray.dir())) {
                    this.dragPressMouseX = mouseX;
                    this.dragPressMouseY = mouseY;
                    this.dragMovedPastSlop = false;
                    return true;
                }
                return false;
            }
            StageCell clicked = hit.hoveredCell();
            if (clicked != null) {
                List<ITrainsCategory> cats = stageState.visibleEditableCategories(clicked);
                if (!cats.isEmpty()) {
                    BlockId rootId = rootBlockByCell.getOrDefault(clicked.localCell(), clicked.blockId());
                    String fallbackName = rootNameByCell.getOrDefault(clicked.localCell(), clicked.displayName());
                    Minecraft mc = Minecraft.getInstance();
                    int sw = mc.screen != null ? mc.screen.width : (ctx.leftPos() + ctx.contentW() + 140);
                    int sh = mc.screen != null ? mc.screen.height : (ctx.topPos() + ctx.contentH() + 100);
                    this.activePopup = new ITrainsCarriageFlowEditPopup(
                            ctx.font(), ctx.draft(), rootId, fallbackName, cats,
                            (int) Math.round(mouseX), (int) Math.round(mouseY), sw, sh);
                    playClickSound();
                    return true;
                }
            }
        }
        return false;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && draggingRotate) {
            stageState.orbit(dragX, dragY);
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE && draggingPanTrack) {
            stageState.panAlongTrack(dragX, dragY);
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && stageState.isDragging()) {
            if (!dragMovedPastSlop) {
                double dx = mouseX - dragPressMouseX;
                double dy = mouseY - dragPressMouseY;
                double slop = ITrains3DStageState.DRAG_START_SLOP_PX;
                if (dx * dx + dy * dy < slop * slop) {
                    return true;
                }
                dragMovedPastSlop = true;
            }
            Ray ray = stageState.screenToRay(mouseX - innerX, mouseY - innerY, innerW, innerH);
            stageState.updateDrag(ray.origin(), ray.dir(), isCtrlHeld());
            return true;
        }
        return false;
    }

    public boolean mouseReleased(ITrainsPaneContext ctx, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && draggingRotate) {
            draggingRotate = false;
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE && draggingPanTrack) {
            draggingPanTrack = false;
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && stageState.isDragging()) {
            boolean moved = dragMovedPastSlop;
            dragMovedPastSlop = false;
            if (!moved) {
                stageState.cancelDrag();
                return true;
            }
            Optional<DragCommit> commit = stageState.endDrag();
            if (commit.isPresent()) {
                NeoForgeITrainsBridge.sendDrag(ctx.menuContainerId(), commit.get().op());
                playClickSound();
            }
            return true;
        }
        return false;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (activePopup != null) return true;
        if (!visibleThisFrame || scrollY == 0.0 || !isInsideViewport(mouseX, mouseY)) return false;
        stageState.zoom(scrollY);
        return true;
    }

    public boolean keyPressed(int keyCode) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (stageState.isDragging()) {
                stageState.cancelDrag();
                dragMovedPastSlop = false;
                return true;
            }
            if (activePopup != null) {
                activePopup = null;
                return true;
            }
        }
        return false;
    }

    @Override
    public void close() {
        unload();
    }

    // =========================================================================
    // Scene Extraction (Running Consist + Static World)
    // =========================================================================

    private record CapturedScene(
            StageScene scene,
            long fingerprint,
            Map<Cell, BlockId> rootBlockByCell,
            Map<Cell, String> rootNameByCell
    ) {}

    private static @Nullable Object resolveSceneKey(ITrainsSnapshot.CarriageSnapshot snap) {
        if (snap == null) return null;
        if (snap.running()) {
            return snap.carriageId();
        }
        return snap.staticOrigin();
    }

    private static boolean resolveDisplayReversed(ITrainsPaneContext ctx, ITrainsSnapshot.CarriageSnapshot snap) {
        if (snap == null || !snap.running() || snap.carriageId() == null) {
            return false;
        }
        UUID cid = snap.carriageId();
        boolean carriageReversed = NeoForgeConsistClientBridge.isCarriageReversed(snap.trainId(), cid);
        boolean uiOrderReversed = false;
        if (ctx != null) {
            ITrainsDraftState[] drafts = ctx.allDrafts();
            if (drafts != null && drafts.length >= 2) {
                Optional<TrainComposition> compOpt = NeoForgeConsistClientBridge.compositionForCarriage(cid);
                if (compOpt.isPresent()) {
                    List<UUID> ordered = compOpt.get().orderedCarriages();
                    UUID firstId = drafts[0] != null && drafts[0].initial != null ? drafts[0].initial.carriageId() : null;
                    UUID secondId = drafts[1] != null && drafts[1].initial != null ? drafts[1].initial.carriageId() : null;
                    int i0 = firstId != null ? ordered.indexOf(firstId) : -1;
                    int i1 = secondId != null ? ordered.indexOf(secondId) : -1;
                    if (i0 >= 0 && i1 >= 0) {
                        uiOrderReversed = i0 > i1;
                    }
                }
            }
        }
        return carriageReversed ^ uiOrderReversed;
    }

    private long computeLiveFingerprint(ITrainsPaneContext ctx, ITrainsSnapshot.CarriageSnapshot snap) {
        if (snap.running()) {
            UUID cid = snap.carriageId();
            if (cid == null) return 0L;
            Optional<CarriageBody<CarriageCollisionVolume>> bodyOpt = NeoForgeConsistClientBridge.clientBody(cid);
            if (bodyOpt.isEmpty() || bodyOpt.get().cells().isEmpty()) return 0L;
            Optional<CarriageAttachmentsMsg> attOpt = NeoForgeConsistClientBridge.attachmentsFor(cid);
            boolean displayReversed = resolveDisplayReversed(ctx, snap);
            long h = 17L;
            h = h * 31L + bodyOpt.get().contentRevision();
            h = h * 31L + bodyOpt.get().cells().size();
            h = h * 31L + (displayReversed ? 1231L : 1237L);
            if (attOpt.isPresent()) {
                h = h * 31L + attOpt.get().revision();
                h = h * 31L + attOpt.get().attachments().size();
            }
            return h == 0L ? 1L : h;
        }

        Level level = Minecraft.getInstance().level;
        if (level == null || snap.staticOrigin() == null) return 0L;
        BlockPos origin = NeoForgeLevelBlockSpace.toBlockPos(snap.staticOrigin());
        if (!level.isLoaded(origin)) return 0L;
        StaticCarriageDiscovery.Result discovered = StaticCarriageDiscovery.discover(level, origin);
        if (discovered.isEmpty()) return 0L;

        NeoForgeLevelBlockSpace space = new NeoForgeLevelBlockSpace(level);
        long h = discovered.blocks().size() * 31L;
        for (BlockPos pos : discovered.blocks()) {
            if (!level.isLoaded(pos)) continue;
            BlockStateData data = space.getBlock(NeoForgeLevelBlockSpace.toCell(pos));
            if (data == null || data.isAir()) continue;
            long itemHash = pos.hashCode() * 31L + data.hashCode();
            h ^= Long.rotateLeft(itemHash, pos.hashCode() & 63);
        }
        h = h * 31L + StickerClientController.decalRevision();
        h = h * 31L + StickerClientController.cutoutEpoch();
        h = h * 31L + BogeyAttachmentStore.clientRevision();
        return h == 0L ? 1L : h;
    }

    private @Nullable CapturedScene captureScene(ITrainsPaneContext ctx, ITrainsSnapshot.CarriageSnapshot snap) {
        return snap.running() ? captureRunningScene(ctx, snap) : captureStaticScene(snap);
    }

    private @Nullable CapturedScene captureRunningScene(ITrainsPaneContext ctx, ITrainsSnapshot.CarriageSnapshot snap) {
        UUID cid = snap.carriageId();
        if (cid == null) return null;
        Optional<CarriageBody<CarriageCollisionVolume>> bodyOpt = NeoForgeConsistClientBridge.clientBody(cid);
        if (bodyOpt.isEmpty()) return null;
        CarriageBody<CarriageCollisionVolume> body = bodyOpt.get();
        Map<Cell, BlockStateData> cellMap = body.cells();
        if (cellMap.isEmpty() || cellMap.size() > MAX_PREVIEW_BLOCKS) return null;

        List<RawCell> raws = new ArrayList<>(cellMap.size());
        for (Map.Entry<Cell, BlockStateData> e : cellMap.entrySet()) {
            Cell cell = e.getKey();
            BlockStateData data = e.getValue();
            if (cell == null || data == null || data.isAir()) continue;
            BlockState mcState = reconstructBlockState(data);
            Cell rootCell = resolveRootCellFromProperties(cell, data.properties());
            boolean markingSurface = mcState.getBlock() instanceof VehicleMarkingSurface;
            boolean passengerDisplay = markingSurface || "passenger_panel".equals(data.blockId().path());
            VehicleMarkingGeometry markingGeo = extractMarkingGeometry(mcState);
            List<AABB> shapeBoxes = extractShapeBoxes(mcState, null, null);
            raws.add(new RawCell(cell, data, mcState, rootCell, markingSurface, passengerDisplay, markingGeo, shapeBoxes));
        }
        if (raws.isEmpty()) return null;

        List<StageSticker> stickers = new ArrayList<>();
        List<BogeyAttachmentPayload> attachedBogeys = new ArrayList<>();
        Optional<CarriageAttachmentsMsg> attOpt = NeoForgeConsistClientBridge.attachmentsFor(cid);
        if (attOpt.isPresent()) {
            Set<UUID> seen = new LinkedHashSet<>();
            for (CarriageAttachmentsMsg.AttachmentEntry ae : attOpt.get().attachments()) {
                if (ae.data().payload() instanceof StickerAttachmentPayload sp) {
                    StickerEntry entry = StickerEntry.fromAttachmentPayload(sp);
                    if (seen.add(entry.id())) {
                        stickers.add(new StageSticker(entry, true));
                    }
                } else if (ae.data().payload() instanceof BogeyAttachmentPayload bp) {
                    attachedBogeys.add(bp);
                }
            }
        }

        boolean displayReversed = resolveDisplayReversed(ctx, snap);
        long fp = 17L;
        fp = fp * 31L + body.contentRevision();
        fp = fp * 31L + cellMap.size();
        fp = fp * 31L + (displayReversed ? 1231L : 1237L);
        if (attOpt.isPresent()) {
            fp = fp * 31L + attOpt.get().revision();
            fp = fp * 31L + attOpt.get().attachments().size();
        }
        return finalizeScene(snap, raws, stickers, attachedBogeys, displayReversed, fp == 0L ? 1L : fp);
    }

    private @Nullable CapturedScene captureStaticScene(ITrainsSnapshot.CarriageSnapshot snap) {
        Level level = Minecraft.getInstance().level;
        if (level == null || snap.staticOrigin() == null) return null;
        BlockPos origin = NeoForgeLevelBlockSpace.toBlockPos(snap.staticOrigin());
        if (!level.isLoaded(origin)) return null;
        StaticCarriageDiscovery.Result discovered = StaticCarriageDiscovery.discover(level, origin);
        if (discovered.isEmpty() || discovered.blocks().size() > MAX_PREVIEW_BLOCKS) return null;

        NeoForgeLevelBlockSpace space = new NeoForgeLevelBlockSpace(level);
        List<RawCell> raws = new ArrayList<>(discovered.blocks().size());
        Set<Cell> cellSet = new LinkedHashSet<>(discovered.blocks().size() * 2);
        long fp = discovered.blocks().size() * 31L;

        List<BogeyAttachmentPayload> attachedBogeys = new ArrayList<>();
        for (BlockPos pos : discovered.blocks()) {
            if (!level.isLoaded(pos)) continue;
            Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
            BlockStateData data = space.getBlock(cell);
            if (data == null || data.isAir()) continue;
            BlockState mcState = level.getBlockState(pos);
            Cell rootCell = resolveStaticRootCell(level, pos, mcState, cell, data.properties());
            boolean markingSurface = mcState.getBlock() instanceof VehicleMarkingSurface;
            boolean passengerDisplay = level.getBlockEntity(pos) instanceof PassengerDisplayHost;
            VehicleMarkingGeometry markingGeo = extractMarkingGeometry(mcState);
            List<AABB> shapeBoxes = extractShapeBoxes(mcState, level, pos);
            raws.add(new RawCell(cell, data, mcState, rootCell, markingSurface, passengerDisplay, markingGeo, shapeBoxes));
            cellSet.add(cell);
            BogeyAttachmentStore.find(level, pos).ifPresent(attachedBogeys::add);
            long itemHash = pos.hashCode() * 31L + data.hashCode();
            fp ^= Long.rotateLeft(itemHash, pos.hashCode() & 63);
        }
        if (raws.isEmpty()) return null;

        // Collect BOTH WINDOW and DECAL static stickers via StickerClientController.allEntries()
        List<StageSticker> stickers = new ArrayList<>();
        Set<UUID> seenStickers = new LinkedHashSet<>();
        for (StickerEntry entry : StickerClientController.allEntries()) {
            if (entry == null || !seenStickers.add(entry.id())) continue;
            boolean touches = cellSet.contains(entry.anchorCell());
            if (!touches) {
                for (Cell affected : entry.affectedCells()) {
                    if (cellSet.contains(affected)) {
                        touches = true;
                        break;
                    }
                }
            }
            if (touches) {
                stickers.add(new StageSticker(entry, false));
            }
        }
        fp = fp * 31L + StickerClientController.decalRevision();
        fp = fp * 31L + StickerClientController.cutoutEpoch();
        fp = fp * 31L + BogeyAttachmentStore.clientRevision();
        return finalizeScene(snap, raws, stickers, attachedBogeys, false, fp == 0L ? 1L : fp);
    }

    private static CapturedScene finalizeScene(
            ITrainsSnapshot.CarriageSnapshot snap,
            List<RawCell> raws,
            List<StageSticker> stickers,
            List<BogeyAttachmentPayload> attachedBogeys,
            boolean displayReversed,
            long fingerprint) {
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;

        Map<Cell, RawCell> byCell = new HashMap<>(raws.size() * 2);
        for (RawCell rc : raws) {
            Cell c = rc.cell();
            if (c.x() < minX) minX = c.x();
            if (c.x() > maxX) maxX = c.x();
            if (c.y() < minY) minY = c.y();
            if (c.y() > maxY) maxY = c.y();
            if (c.z() < minZ) minZ = c.z();
            if (c.z() > maxZ) maxZ = c.z();
            byCell.put(c, rc);
        }
        int spanX = Math.max(1, maxX - minX + 1);
        int spanY = Math.max(1, maxY - minY + 1);
        int spanZ = Math.max(1, maxZ - minZ + 1);

        // Pass 1: resolve root editable categories & construct preliminary StageCells for :core estimateFloorY
        Map<Cell, List<ITrainsCategory>> rootCategories = new HashMap<>();
        List<StageCell> preliminary = new ArrayList<>(raws.size());
        for (RawCell rc : raws) {
            RawCell root = byCell.getOrDefault(rc.rootCell(), rc);
            List<ITrainsCategory> rootCats = rootCategories.computeIfAbsent(root.cell(), k -> {
                int slots = root.markingGeo() != null ? root.markingGeo().slots() : 2;
                return ITrains3DStageState.resolveEditableCategories(
                        root.data().blockId(), root.data().properties(), root.data().payload().orElse(null),
                        root.markingSurface(), root.passengerDisplay(), slots);
            });
            List<ITrainsCategory> ownCats = root == rc
                    ? rootCats
                    : combineCategories(rootCats, ITrains3DStageState.resolveEditableCategories(
                            rc.data().blockId(), rc.data().properties(), rc.data().payload().orElse(null),
                            rc.markingSurface(), rc.passengerDisplay(),
                            rc.markingGeo() != null ? rc.markingGeo().slots() : 2));
            String displayName = root.mcState().getBlock().getName().getString();
            String geomId = ITrains3DStageState.blockStateGeometryId(rc.data().blockId(), rc.data().properties());
            preliminary.add(new StageCell(
                    rc.cell(), rc.data().blockId(), rc.data().properties(), geomId,
                    rc.data().payload().orElse(null), false, rc.shapeBoxes(), ownCats, displayName, rc.markingGeo()));
        }

        StageScene prelimScene = StageScene.of(snap, preliminary, stickers);
        boolean alongX = prelimScene.alongX();
        int floorY = ITrains3DStageState.estimateFloorY(preliminary);

        // Pass 2: classify shell per root cell via :core ITrains3DStageState.classifyShell & finalize
        Map<Cell, StageCell> prelimByCell = new HashMap<>(preliminary.size() * 2);
        for (StageCell sc : preliminary) {
            prelimByCell.put(sc.localCell(), sc);
        }
        Map<Cell, Boolean> rootShell = new HashMap<>();
        List<StageCell> finalCells = new ArrayList<>(raws.size());
        Map<Cell, BlockId> rootBlockByCell = new HashMap<>(raws.size() * 2);
        Map<Cell, String> rootNameByCell = new HashMap<>(raws.size() * 2);

        final int originX = minX, originY = minY, originZ = minZ;
        for (int i = 0; i < raws.size(); i++) {
            RawCell rc = raws.get(i);
            StageCell pre = preliminary.get(i);
            RawCell root = byCell.getOrDefault(rc.rootCell(), rc);
            StageCell rootPre = prelimByCell.getOrDefault(root.cell(), pre);

            boolean shell = rootShell.computeIfAbsent(root.cell(), k -> {
                PartCatalog.Extension ext = PanelExtensionBridge.definitionOf(root.mcState()).extension();
                return ITrains3DStageState.classifyShell(
                        root.data().blockId(), root.cell(),
                        originX, originY, originZ, spanX, spanY, spanZ,
                        floorY, alongX, rootPre.isBogey(), rootPre.isFreePlace(), ext);
            });
            finalCells.add(new StageCell(
                    pre.localCell(), pre.blockId(), pre.properties(), pre.geometryId(),
                    pre.payload(), shell, pre.localShapeBoxes(), pre.editableCategories(),
                    pre.displayName(), pre.markingGeo()));
            rootBlockByCell.put(rc.cell(), root.data().blockId());
            rootNameByCell.put(rc.cell(), root.mcState().getBlock().getName().getString());
        }

        StageScene finalScene = StageScene.of(snap, finalCells, stickers, alongX, displayReversed, attachedBogeys);
        return new CapturedScene(finalScene, fingerprint, Map.copyOf(rootBlockByCell), Map.copyOf(rootNameByCell));
    }

    private static List<ITrainsCategory> combineCategories(
            List<ITrainsCategory> rootCats, List<ITrainsCategory> ownCats) {
        if (rootCats.isEmpty()) return ownCats;
        if (ownCats.isEmpty()) return rootCats;
        EnumSet<ITrainsCategory> merged = EnumSet.noneOf(ITrainsCategory.class);
        merged.addAll(rootCats);
        merged.addAll(ownCats);
        return List.copyOf(merged);
    }

    // =========================================================================
    // Dynamic Texture Upload (Channel B: FreePaint, ModelWorkbench, Decal)
    // =========================================================================

    private void installAssetResolvers() {
        stageState.setAssetResolvers(
                hash -> hash != null && !hash.isBlank() && CustomClientAssetCache.rgbaForHash(hash) != null,
                CustomClientAssetCache::meshForHash);
    }

    private void uploadDynamicTextures(StageScene scene) {
        if (scene == null || scene.isEmpty()) return;

        boolean hasFreePaintPanel = false;
        boolean hasFreePaintRoof = false;
        boolean hasFreePaintOmni = false;
        Set<String> paintHashes = new LinkedHashSet<>();
        Set<String> workbenchTexHashes = new LinkedHashSet<>();
        Set<String> decalHashes = new LinkedHashSet<>();

        for (StageCell cell : scene.cells()) {
            CellPayload payload = cell.payload();
            if (payload instanceof FreePaintPanelCellData fp) {
                hasFreePaintPanel = true;
                for (AssetHash ah : fp.referencedAssets()) {
                    paintHashes.add(ah.hex());
                }
            } else if (payload instanceof FreePaintRoofCellData fr) {
                hasFreePaintRoof = true;
                for (AssetHash ah : fr.referencedAssets()) {
                    paintHashes.add(ah.hex());
                }
            } else if (payload instanceof FreePaintOmniCellData fo) {
                hasFreePaintOmni = true;
                for (AssetHash ah : fo.referencedAssets()) {
                    paintHashes.add(ah.hex());
                }
            } else if (payload instanceof ModelWorkbenchCellData wb) {
                for (ModelWorkbenchCellData.WorkbenchNode root : wb.roots()) {
                    collectWorkbenchTextures(root, workbenchTexHashes, 0);
                }
            }
        }
        for (StageSticker st : scene.stickers()) {
            StickerEntry e = st.entry();
            if (e.mode() == StickerMode.DECAL) {
                DecalParams d = e.decal();
                if (d.hasImage()) {
                    decalHashes.add(d.imageHash());
                }
            }
        }

        if (!hasFreePaintPanel && !hasFreePaintRoof && !hasFreePaintOmni
                && paintHashes.isEmpty() && workbenchTexHashes.isEmpty() && decalHashes.isEmpty()) {
            return;
        }

        RenderSubmission.Builder sub = RenderSubmission.builder(TEX_SOURCE_ID, ++texSubmissionFrameId, 0.0f);
        boolean added = false;

        if (hasFreePaintPanel) {
            CustomClientAssetCache.DecodedRgba front = CustomClientAssetCache.default25GFrontRgba();
            if (front != null) {
                sub.addDynamicTexture(CustomClientAssetCache.toTextureSpec(CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID, front));
                added = true;
            }
            CustomClientAssetCache.DecodedRgba back = CustomClientAssetCache.default25GBackRgba();
            if (back != null) {
                sub.addDynamicTexture(CustomClientAssetCache.toTextureSpec(CustomSceneEmitter.DEFAULT_FP_BACK_TEX_ID, back));
                added = true;
            }
        }
        if (hasFreePaintRoof) {
            for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                CustomClientAssetCache.DecodedRgba img = CustomClientAssetCache.defaultRoofSlotRgba(slot);
                if (img != null) {
                    sub.addDynamicTexture(CustomClientAssetCache.toTextureSpec(
                            CustomSceneEmitter.defaultRoofSlotTexId(slot), img));
                    added = true;
                }
            }
        }
        if (hasFreePaintOmni) {
            for (PaintFace pf : PaintFace.values()) {
                CustomClientAssetCache.DecodedRgba img = CustomClientAssetCache.defaultOmniFaceRgba(pf);
                if (img != null) {
                    sub.addDynamicTexture(CustomClientAssetCache.toTextureSpec(
                            CustomSceneEmitter.defaultOmniFaceTexId(pf), img));
                    added = true;
                }
            }
        }
        for (String hash : paintHashes) {
            CustomClientAssetCache.DecodedRgba rgba = CustomClientAssetCache.rgbaForHash(hash);
            if (rgba != null) {
                sub.addDynamicTexture(CustomClientAssetCache.toTextureSpec("paint:" + hash, rgba));
                added = true;
            }
        }
        for (String hash : workbenchTexHashes) {
            CustomClientAssetCache.DecodedRgba rgba = CustomClientAssetCache.rgbaForHash(hash);
            if (rgba != null) {
                DynamicTextureSpec opaque = CustomSceneEmitter.buildWorkbenchSmoothTextureSpec(
                        hash, rgba.revision(), rgba.width(), rgba.height(), rgba.rgbaTopDown(), false);
                DynamicTextureSpec trans = CustomSceneEmitter.buildWorkbenchSmoothTextureSpec(
                        hash, rgba.revision(), rgba.width(), rgba.height(), rgba.rgbaTopDown(), true);
                sub.addDynamicTexture(opaque);
                sub.addDynamicTexture(trans);
                added = true;
            }
        }
        for (String hash : decalHashes) {
            CustomClientAssetCache.DecodedRgba rgba = CustomClientAssetCache.rgbaForHash(hash);
            if (rgba != null) {
                sub.addDynamicTexture(CustomClientAssetCache.toTextureSpec("decal:" + hash, rgba));
                added = true;
            }
        }

        if (added) {
            HexieCore.renderer().submit(sub.build());
        }
    }

    private static void collectWorkbenchTextures(
            ModelWorkbenchCellData.WorkbenchNode node, Set<String> out, int depth) {
        if (node == null || !node.visible() || depth > ModelWorkbenchCellData.WorkbenchNode.MAX_DEPTH) {
            return;
        }
        if (!node.textureHash().isEmpty()) {
            out.add(node.textureHash());
        }
        if (!node.group() && !node.meshHash().isEmpty()
                && !ModelWorkbenchCellData.WorkbenchNode.BUILTIN_CUBE_HASH.equals(node.meshHash())) {
            WorkbenchMeshData mesh = CustomClientAssetCache.meshForHash(node.meshHash());
            if (mesh != null && !mesh.isEmpty()) {
                for (WorkbenchMeshData.MaterialGroup mg : mesh.materials()) {
                    if (mg != null && mg.textureHash() != null && !mg.textureHash().isEmpty()) {
                        out.add(mg.textureHash());
                    }
                }
            }
        }
        for (ModelWorkbenchCellData.WorkbenchNode child : node.children()) {
            collectWorkbenchTextures(child, out, depth + 1);
        }
    }

    // =========================================================================
    // 2D Overlay Controls & Pixel Icons
    // =========================================================================

    private void renderOverlayControls(GuiGraphics gui, Font font, StageFrame frame, int mouseX, int mouseY) {
        int hoveredCtrl = (activePopup == null && !stageState.isDragging()) ? controlAt(mouseX, mouseY) : -1;

        int shellBtnX = shellButtonX();
        int btnY = controlButtonY();
        boolean shellHidden = stageState.isShellHidden();
        drawMiniControl(gui, shellBtnX, btnY, hoveredCtrl == 0, shellHidden,
                stageState.hasShellBlocks(),
                shellHidden ? ICON_SHELL_SHOW : ICON_SHELL_HIDE);

        int resetBtnX = resetButtonX();
        drawMiniControl(gui, resetBtnX, btnY, hoveredCtrl == 1, false, true, ICON_RESET);

        String hudStr;
        int hudBg;
        int hudTextColor;
        if (frame.dragging()) {
            boolean fine = isCtrlHeld();
            String unitStr = Component.translatable(
                    fine ? ITrains3DStageState.HUD_STEP_FINE : ITrains3DStageState.HUD_STEP_COARSE).getString();
            String deltaStr = fine
                    ? String.format(Locale.ROOT, "\u0394 %.1fmm, %.1fmm",
                            frame.deltaU() * 1000.0f, frame.deltaV() * 1000.0f)
                    : String.format(Locale.ROOT, "\u0394 %.2fm, %.2fm",
                            frame.deltaU(), frame.deltaV());
            hudStr = unitStr + " \u00B7 " + deltaStr;
            hudBg = 0xCC102A24;
            hudTextColor = 0xFF8CFFB8;
        } else {
            hudStr = (frame.hudArgs().length == 0
                    ? Component.translatable(frame.hudKey())
                    : Component.translatable(frame.hudKey(), frame.hudArgs())).getString();
            hudBg = 0x80101A28;
            hudTextColor = 0xD8DCEBFF;
        }
        int maxHintW = Math.max(30, viewW - 10);
        String clipped = AquaTheme.trimText(font, hudStr, maxHintW);
        int hintW = AquaTheme.textWidth(font, clipped) + 8;
        int hx = viewX + 4;
        int hy = viewY + viewH - 13;
        gui.fill(hx, hy, hx + hintW, hy + 10, hudBg);
        AquaTheme.drawText(gui, font, clipped, hx + 4, hy + 1, hudTextColor);
    }

    private static void drawMiniControl(
            GuiGraphics gui,
            int x,
            int y,
            boolean hovered,
            boolean activeToggle,
            boolean enabled,
            String[] icon) {
        int topColor;
        int botColor;
        int borderColor;
        int iconColor;
        if (!enabled) {
            topColor = 0x99354354;
            botColor = 0x99273240;
            borderColor = 0xAA56667A;
            iconColor = 0xFF7B8B9E;
        } else if (activeToggle) {
            topColor = hovered ? 0xEE6AC0FF : 0xEE4FA9F5;
            botColor = hovered ? 0xEE2C7DE5 : 0xEE1D68CE;
            borderColor = 0xFF9AD4FF;
            iconColor = 0xFFFFFFFF;
        } else {
            topColor = hovered ? 0xF2F7FBFF : 0xDCE8EFF8;
            botColor = hovered ? 0xF2DAE6F5 : 0xDCCCD8E8;
            borderColor = hovered ? AquaTheme.AQUA_BLUE : 0xFF758AA6;
            iconColor = hovered ? AquaTheme.TEXT_HEADER_NAVY : 0xFF2C3B50;
        }
        gui.fillGradient(x, y, x + CTRL_SIZE, y + CTRL_SIZE, topColor, botColor);
        gui.renderOutline(x, y, CTRL_SIZE, CTRL_SIZE, borderColor);
        gui.hLine(x + 1, x + CTRL_SIZE - 2, y + 1, 0x55FFFFFF);
        drawPixelIcon(gui, icon, x + 4, y + 4, iconColor);
    }

    private static void drawPixelIcon(GuiGraphics gui, String[] icon, int x, int y, int color) {
        for (int row = 0; row < icon.length; row++) {
            String line = icon[row];
            for (int col = 0; col < line.length(); col++) {
                if (line.charAt(col) == '#') {
                    gui.fill(x + col, y + row, x + col + 1, y + row + 1, color);
                }
            }
        }
    }

    // =========================================================================
    // BlockState / Geometry Helpers
    // =========================================================================

    private static BlockState reconstructBlockState(BlockStateData data) {
        if (data == null || data.isAir()) return Blocks.AIR.defaultBlockState();
        ResourceLocation rl = ResourceLocation.tryBuild(data.blockId().namespace(), data.blockId().path());
        if (rl == null) return Blocks.AIR.defaultBlockState();
        Block block = BuiltInRegistries.BLOCK.getOptional(rl).orElse(Blocks.AIR);
        BlockState state = block.defaultBlockState();
        if (data.properties().isEmpty()) return state;
        var def = block.getStateDefinition();
        for (Map.Entry<String, String> e : data.properties().entrySet()) {
            Property<?> prop = def.getProperty(e.getKey());
            if (prop != null) {
                state = applyProperty(state, prop, e.getValue());
            }
        }
        return state;
    }

    private static <T extends Comparable<T>> BlockState applyProperty(BlockState state, Property<T> prop, String raw) {
        return prop.getValue(raw).map(v -> state.setValue(prop, v)).orElse(state);
    }

    private static Cell resolveRootCellFromProperties(Cell cell, Map<String, String> properties) {
        String oxRaw = properties.get("owner_x");
        String oyRaw = properties.get("owner_y");
        String ozRaw = properties.get("owner_z");
        if (oxRaw == null || oyRaw == null || ozRaw == null) {
            return cell;
        }
        try {
            int ox = Integer.parseInt(oxRaw);
            int oy = Integer.parseInt(oyRaw);
            int oz = Integer.parseInt(ozRaw);
            int max = BlockStateData.MAX_OWNER_PROPERTY_VALUE;
            if (ox < 0 || ox > max || oy < 0 || oy > max || oz < 0 || oz > max) {
                return cell;
            }
            int bias = BlockStateData.OWNER_OFFSET_BIAS;
            return new Cell(cell.x() + (ox - bias), cell.y() + (oy - bias), cell.z() + (oz - bias));
        } catch (NumberFormatException ignored) {
            return cell;
        }
    }

    private static Cell resolveStaticRootCell(
            Level level, BlockPos pos, BlockState state, Cell cell, Map<String, String> properties) {
        PartStructures.Root root = PartStructures.resolve(level, pos, state);
        if (root != null) {
            return NeoForgeLevelBlockSpace.toCell(root.pos());
        }
        return resolveRootCellFromProperties(cell, properties);
    }

    private static @Nullable VehicleMarkingGeometry extractMarkingGeometry(BlockState state) {
        if (!(state.getBlock() instanceof VehicleMarkingSurface vms)) {
            return null;
        }
        net.minecraft.world.phys.AABB b = vms.markingRenderBounds(state);
        if (b == null) {
            b = vms.markingBounds(state);
        }
        AABB coreBounds = b != null
                ? new AABB(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ)
                : VehicleMarkingGeometry.DEFAULT_BOUNDS;
        int slots = vms.markingSlots(state);
        double midY = (coreBounds.minY() + coreBounds.maxY()) * 0.5;
        double depth = vms.markingDepth(midY);
        double harmonyOffY = vms.harmonyMarkingOffsetY();
        Face facing = NeoForgeLevelBlockSpace.toFace(vms.markingFacing(state));
        return new VehicleMarkingGeometry(coreBounds, slots, depth, harmonyOffY, facing);
    }

    private static List<AABB> extractShapeBoxes(BlockState state, @Nullable Level level, @Nullable BlockPos pos) {
        if (state == null || state.isAir()) return List.of();
        VoxelShape shape;
        try {
            shape = (level != null && pos != null)
                    ? state.getShape(level, pos)
                    : state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        } catch (RuntimeException ignored) {
            shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        }
        if (shape == null || shape.isEmpty()) return List.of();
        List<net.minecraft.world.phys.AABB> mcBoxes = shape.toAabbs();
        if (mcBoxes.isEmpty()) return List.of();
        List<AABB> out = new ArrayList<>(mcBoxes.size());
        for (net.minecraft.world.phys.AABB box : mcBoxes) {
            out.add(new AABB(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ));
        }
        return List.copyOf(out);
    }

    // =========================================================================
    // Interaction & Lifecycle Helpers
    // =========================================================================

    private void startRotateDrag() {
        this.draggingRotate = true;
        this.draggingPanTrack = false;
        this.activePopup = null;
        this.stageState.clearHover();
    }

    private void startTrackPanDrag() {
        this.draggingPanTrack = true;
        this.draggingRotate = false;
        this.activePopup = null;
        this.stageState.clearHover();
    }

    private int controlButtonY() {
        return viewY + 4;
    }

    private int resetButtonX() {
        return viewX + viewW - CTRL_SIZE - 4;
    }

    private int shellButtonX() {
        return resetButtonX() - CTRL_SIZE - CTRL_GAP;
    }

    private int controlAt(double mx, double my) {
        int by = controlButtonY();
        if (my < by || my >= by + CTRL_SIZE) return -1;
        int sx = shellButtonX();
        if (mx >= sx && mx < sx + CTRL_SIZE) return 0;
        int rx = resetButtonX();
        if (mx >= rx && mx < rx + CTRL_SIZE) return 1;
        return -1;
    }

    private static boolean isCtrlHeld() {
        if (Screen.hasControlDown()) return true;
        long window = Minecraft.getInstance().getWindow().getWindow();
        return InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_CONTROL)
                || InputConstants.isKeyDown(window, GLFW.GLFW_KEY_RIGHT_CONTROL);
    }

    private static double nowSeconds() {
        return System.nanoTime() * 1.0e-9;
    }

    private static void playClickSound() {
        Minecraft.getInstance().getSoundManager().play(
                SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
    }

    private void unload() {
        stageState.clear();
        loadedSceneKey = null;
        loadedCarriageIndex = -1;
        loadedFingerprint = 0L;
        lastPollMs = 0L;
        lastUploadedAssetGen = Long.MIN_VALUE;
        rootBlockByCell = Map.of();
        rootNameByCell = Map.of();
        activePopup = null;
        draggingRotate = false;
        draggingPanTrack = false;
        dragMovedPastSlop = false;
        visibleThisFrame = false;
    }
}
