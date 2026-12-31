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
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import willow.train.hexie.base.collision.CarriageCollisionVolume;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.PartCatalog;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg;
import willow.train.hexie.consist.sync.TrainComposition;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.WindowMechanics;
import willow.train.hexie.itrains.ITrains3DStageState.DragCommit;
import willow.train.hexie.itrains.ITrains3DStageState.PickResult;
import willow.train.hexie.itrains.ITrains3DStageState.Ray;
import willow.train.hexie.itrains.ITrains3DStageState.StageCell;
import willow.train.hexie.itrains.ITrains3DStageState.StageFrame;
import willow.train.hexie.itrains.ITrains3DStageState.StageScene;
import willow.train.hexie.itrains.ITrains3DStageState.StageSticker;
import willow.train.hexie.itrains.ITrains3DStageState.TooltipSpec;
import willow.train.hexie.itrains.ITrains3DStageState.VehicleMarkingGeometry;
import willow.train.hexie.itrains.ITrains3DStageState;
import willow.train.hexie.itrains.ITrainsCategory;
import willow.train.hexie.itrains.ITrainsDraftState;
import willow.train.hexie.itrains.ITrainsSnapshot;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.mc.neoforge1211.carbody.PartStructures;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.mc.neoforge1211.custom.client.StickerClientController;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowAssets;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowClient;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPreview;
import willow.train.hexie.mc.neoforge1211.flow.CarriagePreviewWorld;
import willow.train.hexie.mc.neoforge1211.itrains.NeoForgeITrainsBridge;
import willow.train.hexie.mc.neoforge1211.itrains.StaticCarriageDiscovery;
import willow.train.hexie.mc.neoforge1211.itrains.client.pane.ITrainsPaneContext;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore;
import willow.train.hexie.mc.neoforge1211.signage.PassengerDisplayPanel;
import willow.train.hexie.mc.neoforge1211.signage.VehicleMarkingSurface;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/** Connects the iTrains editing state to the native, layered CarriageFlow preview. */
public final class ITrainsOverview3DStageAdapter implements AutoCloseable {
    private static final int MAX_PREVIEW_BLOCKS = 32_768;
    private static final int CTRL_SIZE = 16;
    private static final int CTRL_GAP = 3;

    private static final String[] ICON_SHELL_HIDE = {
            "...#...", "..###..", ".#####.", "#######", ".......", ".......", ".#####."};
    private static final String[] ICON_SHELL_SHOW = {
            ".......", "#######", ".#####.", "..###..", "...#...", ".......", ".#####."};
    private static final String[] ICON_RESET = {
            "..###..", ".#...#.", "#....#.", "#...###", "#....#.", ".#.....", "..###.."};
    private static final String[] ICON_NEAR = {
            "...###.", ".....#.", "..#..#.", ".....#.", ".##..#.", ".##..#.", "#######"};
    private static final String[] ICON_OPPOSITE = {
            "..#....", ".#####.", "..#...#", "#.....#", "#...#..", ".#####.", "....#.."};
    private static final String[] ICON_RACK = {
            ".......", ".##.##.", ".##.##.", "#######", "#.....#", ".......", "......."};

    private record RawCell(
            Cell cell,
            BlockStateData data,
            BlockState mcState,
            @Nullable VehicleMarkingGeometry markingGeo
    ) {}

    private final ITrains3DStageState stageState = new ITrains3DStageState();
    private final ITrainsProStage pro = new ITrainsProStage(stageState);

    private @Nullable Object loadedSceneKey;
    private int loadedCarriageIndex = -1;
    private long loadedFingerprint = 0L;
    private long lastPollMs = 0L;
    private int loadedResourceGen = -1;
    private ITrainsCarriagePreview preview;
    private ITrainsCarriagePreview exitingPreview;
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

    public ITrains3DStageState stageState() {
        return stageState;
    }

    public ITrainsProStage pro() {
        return pro;
    }

    /** Capture a copy target without switching the camera or creating a second GPU preview. */
    public @Nullable StageScene snapshotFor(ITrainsPaneContext ctx, int index) {
        var drafts = ctx.allDrafts();
        if (index < 0 || index >= drafts.length || drafts[index] == null || Minecraft.getInstance().level == null) return null;
        var captured = captureScene(ctx, drafts[index].initial);
        if (captured == null) return null;
        captured.world().clear();
        return captured.scene();
    }

    /**
     * Ensures the active carriage's 3D {@link StageScene} (running or static) is loaded and
     * synchronized with live cell/sticker/asset revisions.
     */
    public boolean ensureLoaded(ITrainsPaneContext ctx) {
        if (ctx == null || Minecraft.getInstance().level == null || CarriageFlowPreview.shader == null) {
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
        boolean shouldRebuild = keyChanged || preview == null
                || loadedResourceGen != CarriageFlowClient.resourceGeneration
                || (!stageState.isDragging() && !pro.dragging() && forceReload);

        long nowMs = System.currentTimeMillis();
        if (!shouldRebuild && !stageState.isDragging() && !pro.dragging()
                && nowMs - lastPollMs >= ITrains3DStageState.FINGERPRINT_POLL_MS) {
            lastPollMs = nowMs;
            long fp = computeLiveFingerprint(ctx, snap);
            if (fp == 0L) {
                unload();
                return false;
            }
            if (fp != loadedFingerprint || (activePopup == null && !stageState.isSwitching()
                    && preview.checkDownloads())) {
                shouldRebuild = true;
            }
        }

        if (shouldRebuild) {
            forceReload = false;
            lastPollMs = nowMs;
            int carriageIdx = ctx.activeCarriageIndex();
            boolean switching = keyChanged && preview != null && loadedCarriageIndex >= 0 && carriageIdx != loadedCarriageIndex;
            int switchDir = switching ? Integer.compare(carriageIdx, loadedCarriageIndex) : 0;
            CapturedScene captured;
            ITrainsCarriagePreview next;
            try {
                captured = captureScene(ctx, snap);
                if (captured == null) {
                    unload();
                    return false;
                }
                try {
                    stageState.setScene(captured.scene(), switchDir, nowSeconds());
                    pro.sceneChanged();
                    next = new ITrainsCarriagePreview(captured.origin(), captured.world(), captured.cells(),
                            captured.bogeys(), stageState);
                } finally {
                    captured.world().clear();
                }
            } catch (RuntimeException ex) {
                HexieNeoForgeMod.LOGGER.warn("Could not bake iTrains carriage preview {}", sceneKey, ex);
                unload();
                return false;
            }
            closeExitingPreview();
            if (switching) exitingPreview = preview;
            else if (preview != null) preview.close();
            preview = next;
            stageState.setVisibleCategoryMask(ctx.draft().visibleCategoryMask);

            this.rootBlockByCell = captured.rootBlockByCell();
            this.rootNameByCell = captured.rootNameByCell();
            this.loadedSceneKey = sceneKey;
            this.loadedCarriageIndex = carriageIdx;
            this.loadedFingerprint = captured.fingerprint();
            this.activePopup = null;
            this.dragMovedPastSlop = false;
            this.loadedResourceGen = CarriageFlowClient.resourceGeneration;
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
        viewX += dx;
        viewY += dy;
        innerX += dx;
        innerY += dy;
        pro.viewport(innerX, innerY, innerW, innerH);
        if (activePopup != null) {
            activePopup.translate(dx, dy);
        }
    }

    public void clearFrameState() {
        this.visibleThisFrame = false;
        this.draggingRotate = false;
        this.draggingPanTrack = false;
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
        pro.viewport(innerX, innerY, innerW, innerH);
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
                    && !ctx.isColorPickerOpen() && activePopup == null && !pro.suppressHover()
                    && controlAt(mouseX, mouseY) < 0 && stageState.isShellSettled()) {
                Ray ray = stageState.screenToRay(mouseX - innerX, mouseY - innerY, innerW, innerH);
                stageState.updateHover(ray.origin(), ray.dir(), ctx.draft().visibleCategoryMask);
            } else {
                stageState.clearHover();
            }
        }

        StageFrame frame = stageState.buildFrame(nowSeconds(), innerW, innerH);
        if (frame.exiting() == null) closeExitingPreview();

        gui.fill(x + 1, y + 1, x + w + 1, y + h + 1, 0x22000000);
        gui.fillGradient(x, y, x + w, y + h, 0xFF1C2736, 0xFF2B3D54);
        gui.fillGradient(x + 1, y + (h * 2) / 3, x + w - 1, y + h - 1, 0x00121C29, 0x44101925);
        gui.flush();

        preview.render(gui, innerX, innerY, innerW, innerH, stageState, frame, exitingPreview, pro.draft());

        gui.renderOutline(x, y, w, h, 0xFF6B819E);
        gui.hLine(x + 1, x + w - 2, y + 1, 0x33FFFFFF);
        gui.flush();

        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        pro.drawHandles(gui, mouseX, mouseY);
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
        if (ctrl >= 2) {
            String key = switch (ctrl) {
                case 2 -> pro.near() ? "view.outside" : "view.near";
                case 3 -> "view.opposite";
                default -> "layer.racks";
            };
            gui.renderTooltip(ctx.font(), Component.translatable("gui.hexie.itrains.pro." + key), mouseX, mouseY);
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
                pro.toggleShell(nowSeconds());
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
        if (ctrl >= 2) {
            if (ctrl == 2) pro.view(pro.near() ? ITrainsProStage.View.OUTSIDE : ITrainsProStage.View.NEAR);
            else if (ctrl == 3) pro.view(ITrainsProStage.View.OPPOSITE);
            else pro.toggle(ITrainsProStage.Layer.RACKS);
            playClickSound();
            return true;
        }

        if (!stageState.isSwitching() && stageState.isShellSettled()) {
            if (pro.press(mouseX, mouseY)) return true;
            stageState.setVisibleCategoryMask(ctx.draft().visibleCategoryMask);
            Ray ray = stageState.screenToRay(mouseX - innerX, mouseY - innerY, innerW, innerH);
            PickResult hit = stageState.updateHover(ray.origin(), ray.dir(), ctx.draft().visibleCategoryMask);
            if (hit.isEmpty()) {
                return false;
            }
            if (hit.isDragTarget()) {
                // In Pro every manipulation must go through the pending layout, even on a missed handle.
                if (pro.enabled()) return true;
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
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && pro.dragging()) {
            pro.move(mouseX, mouseY, isCtrlHeld(), Screen.hasShiftDown());
            return true;
        }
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
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && pro.release()) return true;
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
            if (pro.cancelDrag()) return true;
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
            Map<Cell, String> rootNameByCell,
            Cell origin,
            CarriagePreviewWorld world,
            List<CarriageFlowAssets.Cell> cells,
            List<BogeyAttachmentPayload> bogeys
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
        StaticCarriageDiscovery area = NeoForgeITrainsBridge.benchArea(ctx.menuContainerId());
        if (area == null) return 0L;

        NeoForgeLevelBlockSpace space = new NeoForgeLevelBlockSpace(level);
        long h = area.hashCode();
        for (BlockPos pos : area.positions()) {
            if (!level.isLoaded(pos) || level.isEmptyBlock(pos)) continue;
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
        return snap.running() ? captureRunningScene(ctx, snap) : captureStaticScene(ctx, snap);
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
            raws.add(new RawCell(cell, data, mcState, extractMarkingGeometry(mcState)));
        }
        if (raws.isEmpty()) return null;

        List<StageSticker> stickers = new ArrayList<>();
        List<BogeyAttachmentPayload> attachedBogeys = new ArrayList<>();
        Optional<CarriageAttachmentsMsg> attOpt = NeoForgeConsistClientBridge.attachmentsFor(cid);
        if (attOpt.isPresent()) {
            Set<UUID> seen = new LinkedHashSet<>();
            for (CarriageAttachmentsMsg.AttachmentEntry ae : attOpt.get().attachments()) {
                if (ae.data().payload() instanceof StickerAttachmentPayload sp) {
                    StickerEntry entry = StickerEntry.fromAttachmentPayload(sp).withAnchorCell(ae.anchorCell());
                    if (seen.add(entry.id())) {
                        stickers.add(captureSticker(cid, entry));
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

    private @Nullable CapturedScene captureStaticScene(ITrainsPaneContext ctx, ITrainsSnapshot.CarriageSnapshot snap) {
        Level level = Minecraft.getInstance().level;
        if (level == null || snap.staticOrigin() == null) return null;
        StaticCarriageDiscovery area = NeoForgeITrainsBridge.benchArea(ctx.menuContainerId());
        if (area == null) return null;

        NeoForgeLevelBlockSpace space = new NeoForgeLevelBlockSpace(level);
        List<RawCell> raws = new ArrayList<>();
        long fp = area.hashCode();

        List<BogeyAttachmentPayload> attachedBogeys = new ArrayList<>();
        for (BlockPos pos : area.positions()) {
            if (!level.isLoaded(pos)) continue;
            BogeyAttachmentStore.find(level, pos).ifPresent(attachedBogeys::add);
            if (level.isEmptyBlock(pos)) continue;
            Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
            BlockStateData data = space.getBlock(cell);
            if (data == null || data.isAir()) continue;
            BlockState mcState = level.getBlockState(pos);
            raws.add(new RawCell(cell, data, mcState, extractMarkingGeometry(mcState)));
            long itemHash = pos.hashCode() * 31L + data.hashCode();
            fp ^= Long.rotateLeft(itemHash, pos.hashCode() & 63);
        }
        if (raws.isEmpty()) return null;

        // Match the server's anchor-only selection for both windows and decals.
        List<StageSticker> stickers = new ArrayList<>();
        Set<UUID> seenStickers = new LinkedHashSet<>();
        for (StickerEntry entry : StickerClientController.allEntries()) {
            if (entry != null && area.contains(NeoForgeLevelBlockSpace.toBlockPos(entry.anchorCell()))
                    && seenStickers.add(entry.id())) {
                stickers.add(captureSticker(null, entry));
            }
        }
        fp = fp * 31L + StickerClientController.decalRevision();
        fp = fp * 31L + StickerClientController.cutoutEpoch();
        fp = fp * 31L + BogeyAttachmentStore.clientRevision();
        return finalizeScene(snap, raws, stickers, attachedBogeys, false, fp == 0L ? 1L : fp);
    }

    private static StageSticker captureSticker(UUID carriage, StickerEntry entry) {
        if (entry.mode() == StickerMode.WINDOW) {
            entry = WindowMechanics.withMotion(entry, ITrainsDynamicLayer.travel(carriage, entry));
        }
        return new StageSticker(entry, carriage != null);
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

        // Install every block before loading its entity. Shapes and baked models must see the same neighbours.
        Cell origin = new Cell(minX, minY, minZ);
        CarriagePreviewWorld world = new CarriagePreviewWorld(Minecraft.getInstance().level, spanY);
        for (RawCell rc : raws) {
            world.setBlock(relativePos(rc.cell(), origin), rc.mcState(), 0);
        }
        Map<Cell, CompoundTag> tags = new HashMap<>();
        for (RawCell rc : raws) {
            if (!(rc.mcState().getBlock() instanceof EntityBlock factory)) continue;
            BlockPos pos = relativePos(rc.cell(), origin);
            BlockEntity entity = factory.newBlockEntity(pos, rc.mcState());
            if (entity == null) continue;
            entity.setLevel(world);
            rc.data().payload().ifPresent(payload -> {
                CompoundTag tag = BlockEntityPayloadCodec.toCompoundTag(rc.data().blockId(), payload, rc.mcState(), pos);
                if (!tag.isEmpty()) {
                    tags.put(rc.cell(), tag);
                    entity.loadWithComponents(tag, world.registryAccess());
                }
            });
            world.setBlockEntity(entity);
        }

        // Pass 1: resolve root editable categories & construct preliminary StageCells for :core estimateFloorY
        Set<Cell> mounts = new LinkedHashSet<>();
        for (BogeyAttachmentPayload bogey : attachedBogeys) mounts.add(bogey.anchorCell());
        Map<Cell, List<ITrainsCategory>> rootCategories = new HashMap<>();
        List<StageCell> preliminary = new ArrayList<>(raws.size());
        for (RawCell rc : raws) {
            BlockPos pos = relativePos(rc.cell(), origin);
            PartStructures.Root part = PartStructures.resolve(world, pos, rc.mcState());
            Cell owner = part == null ? resolveRootCellFromProperties(rc.cell(), rc.data().properties())
                    : new Cell(part.pos().getX() + minX, part.pos().getY() + minY, part.pos().getZ() + minZ);
            RawCell root = byCell.getOrDefault(owner, rc);
            List<ITrainsCategory> rootCats = rootCategories.computeIfAbsent(root.cell(), k -> {
                BlockPos rootPos = relativePos(k, origin);
                Block block = root.mcState().getBlock();
                boolean markingRoot = block instanceof VehicleMarkingSurface surface
                        && rootPos.equals(surface.markingRoot(world, rootPos, root.mcState()));
                return ITrains3DStageState.resolveEditableCategories(
                        root.data().blockId(), root.data().properties(), root.data().payload().orElse(null),
                        markingRoot, PassengerDisplayPanel.supports(block),
                        root.markingGeo() != null ? root.markingGeo().slots() : 0);
            });
            List<ITrainsCategory> ownCats = root == rc ? rootCats : memberCategories(rootCats, rc);
            if ((mounts.contains(root.cell()) || mounts.contains(rc.cell())) && !ownCats.contains(ITrainsCategory.BOGEY)) {
                EnumSet<ITrainsCategory> withBogey = EnumSet.of(ITrainsCategory.BOGEY);
                withBogey.addAll(ownCats);
                ownCats = List.copyOf(withBogey);
            }
            String displayName = root.mcState().getBlock().getName().getString();
            preliminary.add(new StageCell(
                    rc.cell(), rc.data().blockId(), rc.data().properties(), root.cell(),
                    rc.data().payload().orElse(null), false,
                    extractShapeBoxes(rc.mcState(), world, pos), ownCats, displayName, rc.markingGeo()));
        }

        int floorY = ITrains3DStageState.estimateFloorY(preliminary, cell ->
                PanelExtensionBridge.definitionOf(byCell.get(cell.localCell()).mcState()).extension() == PartCatalog.Extension.FLOOR);

        // Pass 2: classify shell per root cell via :core ITrains3DStageState.classifyShell & finalize
        Map<Cell, StageCell> prelimByCell = new HashMap<>(preliminary.size() * 2);
        for (StageCell sc : preliminary) {
            prelimByCell.put(sc.localCell(), sc);
        }
        Map<Cell, Boolean> rootShell = new HashMap<>();
        List<StageCell> finalCells = new ArrayList<>(raws.size());
        List<CarriageFlowAssets.Cell> bodyCells = new ArrayList<>(raws.size());
        Map<Cell, BlockId> rootBlockByCell = new HashMap<>(raws.size() * 2);
        Map<Cell, String> rootNameByCell = new HashMap<>(raws.size() * 2);

        final int originX = minX, originY = minY, originZ = minZ;
        for (int i = 0; i < raws.size(); i++) {
            RawCell rc = raws.get(i);
            StageCell pre = preliminary.get(i);
            RawCell root = byCell.get(pre.rootCell());
            StageCell rootPre = prelimByCell.getOrDefault(root.cell(), pre);

            boolean shell = rootShell.computeIfAbsent(root.cell(), k -> {
                PartCatalog.Extension ext = PanelExtensionBridge.definitionOf(root.mcState()).extension();
                return ITrains3DStageState.classifyShell(
                        root.data().blockId(), root.cell(),
                        originX, originY, originZ, spanX, spanY, spanZ,
                        floorY, spanX > spanZ, rootPre.isBogey() || mounts.contains(k), rootPre.isFreePlace(), ext);
            });
            finalCells.add(new StageCell(
                    pre.localCell(), pre.blockId(), pre.properties(), pre.rootCell(),
                    pre.payload(), shell, pre.localShapeBoxes(), pre.editableCategories(),
                    pre.displayName(), pre.markingGeo(), PanelExtensionBridge.definitionOf(root.mcState()).extension()));
            if (!pre.isFreePlace()) {
                bodyCells.add(new CarriageFlowAssets.Cell(relativePos(rc.cell(), origin), rc.mcState(), tags.get(rc.cell()), shell));
            }
            rootBlockByCell.put(rc.cell(), root.data().blockId());
            rootNameByCell.put(rc.cell(), root.mcState().getBlock().getName().getString());
        }

        StageScene finalScene = StageScene.of(snap, finalCells, stickers, null, displayReversed, attachedBogeys);
        List<BogeyAttachmentPayload> previewBogeys = attachedBogeys.stream()
                .map(bp -> bp.withAnchorCell(NeoForgeLevelBlockSpace.toCell(relativePos(bp.anchorCell(), origin))))
                .toList();
        return new CapturedScene(finalScene, fingerprint, Map.copyOf(rootBlockByCell), Map.copyOf(rootNameByCell),
                origin, world, bodyCells, previewBogeys);
    }

    private static BlockPos relativePos(Cell cell, Cell origin) {
        return new BlockPos(cell.x() - origin.x(), cell.y() - origin.y(), cell.z() - origin.z());
    }

    // As in 1.1.3, members inherit the part's editors, plus their own appearance and bogey controls.
    private static List<ITrainsCategory> memberCategories(List<ITrainsCategory> rootCats, RawCell member) {
        List<ITrainsCategory> own = ITrains3DStageState.resolveEditableCategories(
                member.data().blockId(), member.data().properties(), member.data().payload().orElse(null),
                false, false, 0);
        if (own.isEmpty()) return rootCats;
        EnumSet<ITrainsCategory> merged = EnumSet.noneOf(ITrainsCategory.class);
        merged.addAll(rootCats);
        if (own.contains(ITrainsCategory.APPEARANCE)) merged.add(ITrainsCategory.APPEARANCE);
        if (own.contains(ITrainsCategory.BOGEY)) merged.add(ITrainsCategory.BOGEY);
        return List.copyOf(merged);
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
        if (pro.enabled()) {
            if (hasControl(2)) drawMiniControl(gui, extraX(2), btnY, hoveredCtrl == 2, pro.near(), true, ICON_NEAR);
            if (hasControl(3)) drawMiniControl(gui, extraX(3), btnY, hoveredCtrl == 3, false, true, ICON_OPPOSITE);
            if (hasControl(4)) drawMiniControl(gui, extraX(4), btnY, hoveredCtrl == 4,
                    !pro.shown(ITrainsProStage.Layer.RACKS), true, ICON_RACK);
        }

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
            hudStr = Component.translatable(frame.hudKey()).getString();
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

    private static List<AABB> extractShapeBoxes(BlockState state, Level level, BlockPos pos) {
        return NeoForgeLevelBlockSpace.toCoreBoxes(state.getShape(level, pos));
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

    private int extraX(int ctrl) { return resetButtonX() - ctrl * (CTRL_SIZE + CTRL_GAP); }
    private boolean hasControl(int ctrl) { return extraX(ctrl) >= viewX + 4; }

    private int controlAt(double mx, double my) {
        int by = controlButtonY();
        if (my < by || my >= by + CTRL_SIZE) return -1;
        int sx = shellButtonX();
        if (mx >= sx && mx < sx + CTRL_SIZE) return 0;
        int rx = resetButtonX();
        if (mx >= rx && mx < rx + CTRL_SIZE) return 1;
        if (pro.enabled()) for (int i=2;i<=4;i++) {
            if (hasControl(i) && mx >= extraX(i) && mx < extraX(i)+CTRL_SIZE) return i;
        }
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

    private void closeExitingPreview() {
        if (exitingPreview != null) exitingPreview.close();
        exitingPreview = null;
    }

    private void unload() {
        pro.sceneChanged();
        closeExitingPreview();
        if (preview != null) preview.close();
        preview = null;
        stageState.clear();
        loadedSceneKey = null;
        loadedCarriageIndex = -1;
        loadedFingerprint = 0L;
        lastPollMs = 0L;
        loadedResourceGen = -1;
        rootBlockByCell = Map.of();
        rootNameByCell = Map.of();
        activePopup = null;
        draggingRotate = false;
        draggingPanTrack = false;
        dragMovedPastSlop = false;
        visibleThisFrame = false;
    }
}
