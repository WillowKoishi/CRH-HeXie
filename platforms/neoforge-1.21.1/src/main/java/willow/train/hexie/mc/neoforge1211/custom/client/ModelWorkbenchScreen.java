package willow.train.hexie.mc.neoforge1211.custom.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.awt.FileDialog;
import java.awt.Frame;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.custom.workbench.CouplerTypeDirectory;
import willow.train.hexie.custom.workbench.ExternalModelImporter;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.DragKind;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.FloatingToolAction;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.LayoutMetrics;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.OrientationBallAxis;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.OutlinerAction;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.OutlinerDropPlacement;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.OutlinerDropTarget;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.OutlinerRow;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.ToolMode;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.TransformSpace;
import willow.train.hexie.custom.workbench.ModelWorkbenchGizmoEngine;
import willow.train.hexie.custom.workbench.ModelWorkbenchSessionManager;
import willow.train.hexie.custom.workbench.ModelWorkbenchSessionManager.WorkbenchTarget;
import willow.train.hexie.custom.workbench.WorkbenchModels.AnchorProperty;
import willow.train.hexie.custom.workbench.WorkbenchModels.CouplerSpec;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorDirection;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorMotionType;
import willow.train.hexie.custom.workbench.WorkbenchModels.Keyframe;
import willow.train.hexie.custom.workbench.WorkbenchModels.LampMode;
import willow.train.hexie.custom.workbench.WorkbenchModels.LampSpec;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.RenderLayer;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.custom.client.WorkbenchSidebarLayout.Control;
import willow.train.hexie.mc.neoforge1211.custom.client.WorkbenchSidebarLayout.Outline;
import willow.train.hexie.mc.neoforge1211.custom.client.WorkbenchSidebarLayout.RowAction;
import willow.train.hexie.mc.neoforge1211.custom.client.WorkbenchSidebarLayout.Offset;
import willow.train.hexie.mc.neoforge1211.custom.client.WorkbenchSidebarLayout.Row;
import willow.train.hexie.mc.neoforge1211.custom.client.WorkbenchSidebarLayout.VectorField;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlock;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;
import willow.train.hexie.render.DynamicTextureSpec;

/**
 * Thin NeoForge 1.21.1 Blockbench Light-Theme ({@code themes/light.bbtheme}) 3D Model Workbench ("忘了")
 * {@link Screen} shell delegating ALL outliner/CRUD/64-undo/timeline/camera/orientation-ball/gizmo logic
 * to {@code :core} {@link ModelWorkbenchEditorState}, {@link ModelWorkbenchGizmoEngine},
 * {@link ModelWorkbenchSessionManager}, and {@link ExternalModelImporter}.
 *
 * <p>Uses HeXie's anti-aliased Heiti typography ({@link AquaTheme}), high-DPI vector icon atlas
 * ({@code workbench_icons.png}), native TinyFD/AWT file dialogs, live world camera orbit via
 * {@code MixinWorkbenchCamera}, and API-6 Channel E gizmo submission via {@link ModelWorkbenchOverlay}.
 * ZERO {@code dev.hexie.renderer.*}, ZERO {@code VertexConsumer}/{@code BufferBuilder}/{@code Tesselator}.</p>
 */
public final class ModelWorkbenchScreen extends Screen {

    private static final ResourceLocation ICONS =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "textures/gui/workbench_icons.png");
    private static final int ICON_TEX_W = 256;
    private static final int ICON_TEX_H = 128;

    private static final ResourceLocation WIDGETS =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "textures/gui/workbench_widgets.png");
    private static final int WIDGET_TEX_W = 256;
    private static final int WIDGET_TEX_H = 128;

    private record WidgetPatch(int u, int v, int w, int h, int border) {}

    // Exact 9-slice widget coordinates in workbench_widgets.png (256x128)
    private static final WidgetPatch W_BTN_NORMAL          = new WidgetPatch(0, 0, 24, 16, 3);
    private static final WidgetPatch W_BTN_HOVER           = new WidgetPatch(28, 0, 24, 16, 3);
    private static final WidgetPatch W_BTN_ACTIVE_CYAN     = new WidgetPatch(56, 0, 24, 16, 3);
    private static final WidgetPatch W_BTN_ACTIVE_BLUE     = new WidgetPatch(84, 0, 24, 16, 3);
    private static final WidgetPatch W_BTN_KEYFRAME_ACTIVE = new WidgetPatch(112, 0, 24, 16, 3);
    private static final WidgetPatch W_BTN_OUTLINE_CYAN    = new WidgetPatch(140, 0, 24, 16, 3);
    private static final WidgetPatch W_BTN_DIMMED          = new WidgetPatch(168, 0, 24, 16, 3);
    private static final WidgetPatch W_BTN_DANGER_HOVER    = new WidgetPatch(196, 0, 24, 16, 3);
    private static final WidgetPatch W_BTN_AXIS_X          = new WidgetPatch(0, 20, 24, 16, 3);
    private static final WidgetPatch W_BTN_AXIS_Y          = new WidgetPatch(28, 20, 24, 16, 3);
    private static final WidgetPatch W_BTN_AXIS_Z          = new WidgetPatch(56, 20, 24, 16, 3);
    private static final WidgetPatch W_PANEL_HEADER        = new WidgetPatch(84, 20, 24, 16, 3);
    private static final WidgetPatch W_SLIDER_TRACK        = new WidgetPatch(0, 40, 24, 6, 2);
    private static final WidgetPatch W_SLIDER_FILL         = new WidgetPatch(28, 40, 24, 6, 2);
    private static final int SLIDER_KNOB_U = 56, SLIDER_KNOB_V = 40, SLIDER_KNOB_W = 8, SLIDER_KNOB_H = 12;

    // 32x32 anti-aliased icons in workbench_widgets.png (y = 64..95)
    private static final int ICON_DOOR_PLUG_U     = 0,   ICON_ROW_V = 64;
    private static final int ICON_DOOR_SLIDING_U  = 32;
    private static final int ICON_DOOR_FOLDING_U  = 64;
    private static final int ICON_FRAME_START_U   = 96;
    private static final int ICON_FRAME_END_U     = 128;
    private static final int ICON_DOOR_INTERACT_U = 160;

    // Exact Blockbench official Light Theme (themes/light.bbtheme) palette
    private static final int BB_UI           = 0xF8FFFFFF; // --color-ui
    private static final int BB_BACK         = 0xF5F2F2F2; // --color-back
    private static final int BB_DARK         = 0xFFE6E6E6; // --color-dark
    private static final int BB_BORDER       = 0xFFC8C8C8; // --color-border
    private static final int BB_SELECTED_HOV = 0xFFECECEC; // --color-selected
    private static final int BB_ROW_ACTIVE   = 0xFFDCEBFF; // selected outliner row
    private static final int BB_BUTTON_HOV   = 0xFFD4D8DF;
    private static final int BB_ACCENT       = 0xFF3E88F5; // Crisp Blockbench accent blue
    private static final int BB_ACCENT_DARK  = 0xFF2B73DE;
    private static final int BB_TEXT         = 0xFF343437; // --color-text
    private static final int BB_TEXT_STRONG  = 0xFF111111; // --color-light
    private static final int BB_TEXT_SUBTLE  = 0xFF6B6D72; // --color-subtle_text
    private static final int BB_DOOR_CYAN    = 0xFF1593B0;
    private static final int BB_COLLIDER_ORG = 0xFFDA8C1C;
    private static final int BB_SAVE_GREEN   = 0xFF289652;
    private static final int[] AXIS_COLORS = {
            ModelWorkbenchEditorState.BB_AXIS_X, ModelWorkbenchEditorState.BB_AXIS_Y, ModelWorkbenchEditorState.BB_AXIS_Z
    };

    private static final int FLOAT_BAR_X = 6;
    private static final int FLOAT_BAR_Y = 6;
    private static final int FLOAT_BTN = 18;
    private static final int FLOAT_GAP = 2;
    private static final int FLOAT_BAR_W = FLOAT_BTN * 6 + FLOAT_GAP * 5 + 14;
    private static final int FLOAT_BAR_H = FLOAT_BTN + 4;
    private static final int SPACE_BAR_X = FLOAT_BAR_X + FLOAT_BAR_W + 6;
    private static final int SPACE_BAR_Y = FLOAT_BAR_Y;
    private static final int SPACE_BAR_W = 40;
    private static final int SPACE_BAR_H = FLOAT_BAR_H;
    private static final int OPACITY_BAR_X = SPACE_BAR_X + SPACE_BAR_W + 6;
    private static final int OPACITY_BAR_Y = FLOAT_BAR_Y;
    private static final int OPACITY_BAR_W = 114;
    private static final int OPACITY_BAR_H = FLOAT_BAR_H;
    private static final int BB_ANCHOR_PURPLE = 0xFF7B42BC;
    private static final int CONFIRM_W = 196;
    private static final int CONFIRM_H = 78;
    private static final int CONFIRM_BTN_GAP = 6;
    private static final int CONFIRM_BTN_H = 16;
    private static final int CTX_MENU_W = 104;
    private static final int CTX_MENU_H = 22;
    private static final int CTX_ITEM_PAD = 3;
    private static final long OUTLINER_AUTO_SCROLL_MS = 140L;

    private static final FloatingToolAction[] FLOATING_TOOLS = FloatingToolAction.values();
    private static final OutlinerAction[] OUTLINER_ACTIONS = OutlinerAction.values();
    private static final NodeType[] ROOT_TYPES = {NodeType.STATIC, NodeType.DOOR, NodeType.COUPLER};
    private static final DoorMotionType[] DOOR_MOTION_TYPES = DoorMotionType.values();
    private static final DoorDirection[] DOOR_DIRECTIONS = DoorDirection.values();
    private static final RenderLayer[] RENDER_LAYERS = RenderLayer.values();
    private static final LampMode[] LAMP_MODES = LampMode.values();
    private static final AnchorProperty[] ANCHOR_PROPERTIES = AnchorProperty.values();
    private static final int KF_TIME_W = 34;
    private static final int[][] OUTLINER_ACTION_ICONS = {
            {0, 1}, {2, 1}, {3, 1}, {7, 0}, {4, 2}, {2, 2}, {3, 2}
    };

    private static final ModelWorkbenchSessionManager SESSION = new ModelWorkbenchSessionManager();
    private static volatile ModelWorkbenchScreen activeInstance;
    private static volatile boolean clientHooksInstalled = false;
    private static int rememberedSidebarW = -1;

    private final BlockPos anchorPos;
    private boolean worldOverlaySubmitted;
    private final WorkbenchTarget target;
    private final ModelWorkbenchEditorState state;

    private String hoverTooltip = null;
    private volatile boolean fileDialogBusy = false;
    private float uiScale = 1.0f;
    private long hResizeCursor = 0L;
    private boolean hResizeCursorApplied = false;
    private long lastAutoScrollMs = 0L;
    private String editingCouplerRootId = null;
    private String couplerIdText = "";

    public ModelWorkbenchScreen(BlockPos anchorPos, SceneConfig initial) {
        super(Component.translatable("gui.hexie.model_workbench.title"));
        this.anchorPos = anchorPos.immutable();
        Cell cell = new Cell(this.anchorPos.getX(), this.anchorPos.getY(), this.anchorPos.getZ());
        Minecraft mc = Minecraft.getInstance();
        String dimId = (mc != null && mc.level != null)
                ? mc.level.dimension().location().toString()
                : ModelWorkbenchSessionManager.DEFAULT_DIMENSION;
        this.target = WorkbenchTarget.world(dimId, cell);
        this.state = new ModelWorkbenchEditorState(cell, initial, ModelWorkbenchBlock.orientation(
                mc != null && mc.level != null ? mc.level.getBlockState(this.anchorPos) : null));
    }

    public static ModelWorkbenchSessionManager sessionManager() {
        return SESSION;
    }

    public BlockPos anchorPos() { return anchorPos; }

    public ModelWorkbenchEditorState editorState() {
        return state;
    }

    private static ModelWorkbenchScreen activeScreen() {
        ModelWorkbenchScreen s = activeInstance;
        Minecraft mc = Minecraft.getInstance();
        return (s != null && mc != null && mc.screen == s) ? s : null;
    }

    public static synchronized void installClientHooks() {
        if (clientHooksInstalled) return;
        clientHooksInstalled = true;
        NeoForge.EVENT_BUS.addListener((RenderHandEvent ev) -> {
            if (isWorldCameraActive()) {
                ev.setCanceled(true);
            }
        });
        NeoForge.EVENT_BUS.addListener((RenderGuiLayerEvent.Pre ev) -> {
            if (isWorldCameraActive()) {
                ev.setCanceled(true);
            }
        });
        NeoForge.EVENT_BUS.addListener((ViewportEvent.ComputeFov ev) -> {
            if (activeScreen() != null) {
                SESSION.cameraFovOverride().ifPresent(ev::setFOV);
            }
        });
        NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent ev) -> {
            ModelWorkbenchScreen s = activeScreen();
            if (s == null) return;
            if (ev.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) {
                ModelWorkbenchOverlay.captureWorldCamera(ev, SESSION.gizmoEngine(), s.anchorPos);
                ModelWorkbenchOverlay.submitWorldOverlay(s.state, SESSION.gizmoEngine(), s.anchorPos);
                s.worldOverlaySubmitted = true;
            } else if (!s.worldOverlaySubmitted && ev.getStage() == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
                ModelWorkbenchOverlay.captureWorldCamera(ev, SESSION.gizmoEngine(), s.anchorPos);
            }
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ev) -> {
            activeInstance = null;
            SESSION.onServerDisconnect();
            ModelWorkbenchOverlay.clearWorldOverlay();
        });
    }

    public static boolean isWorldCameraActive() {
        return activeScreen() != null && SESSION.shouldSuppressHandAndHud();
    }

    public static SceneConfig activeEditorDraft(BlockPos pos) {
        if (activeScreen() == null || pos == null) return null;
        return SESSION.activeEditorDraft(new Cell(pos.getX(), pos.getY(), pos.getZ()));
    }

    public static float activeEditorDoorPreview(BlockPos pos) {
        if (activeScreen() == null || pos == null) return Float.NaN;
        return SESSION.activeEditorDoorPreview(new Cell(pos.getX(), pos.getY(), pos.getZ()));
    }

    public static float activeEditorUnselectedOpacity(BlockPos pos) {
        ModelWorkbenchScreen s = activeScreen();
        if (s == null || pos == null || !pos.equals(s.anchorPos)) return 1.0f;
        return s.state.unselectedOpacity();
    }

    public static java.util.Set<String> activeEditorSelectedNodeIds(BlockPos pos) {
        ModelWorkbenchScreen s = activeScreen();
        if (s == null || pos == null || !pos.equals(s.anchorPos)) return java.util.Set.of();
        return s.state.selectedNodeSubtreeIds();
    }

    /** Supplies live world-camera orbit coordinates to {@code MixinWorkbenchCamera}. */
    public static boolean fillCameraOverride(double[] out) {
        if (activeScreen() == null) return false;
        return SESSION.fillCameraOverride(out);
    }

    private float computeUiScale() {
        Minecraft mc = Minecraft.getInstance();
        double guiScale = (mc != null && mc.getWindow() != null) ? mc.getWindow().getGuiScale() : 2.0;
        float preferred = guiScale <= 1 ? 1f : guiScale <= 2 ? 0.78f : guiScale <= 3 ? 0.74f : 0.70f;
        // Keep two outliner rows reachable even with all door, glass, lamp and anchor controls open.
        return Math.min(preferred, Math.max(1, height) / 420f);
    }

    private int uiWidth() {
        return Math.max(1, (int) Math.ceil(this.width / this.uiScale));
    }

    private int uiHeight() {
        return Math.max(1, (int) Math.ceil(this.height / this.uiScale));
    }

    private double toUiX(double screenX) {
        return screenX / this.uiScale;
    }

    private double toUiY(double screenY) {
        return screenY / this.uiScale;
    }

    private void updateResizeCursor(boolean active) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null) return;
        long win = mc.getWindow().getWindow();
        if (win == 0L) return;
        try {
            if (active && !hResizeCursorApplied) {
                if (hResizeCursor == 0L) {
                    hResizeCursor = GLFW.glfwCreateStandardCursor(GLFW.GLFW_HRESIZE_CURSOR);
                }
                if (hResizeCursor != 0L) {
                    GLFW.glfwSetCursor(win, hResizeCursor);
                    hResizeCursorApplied = true;
                }
            } else if (!active && hResizeCursorApplied) {
                GLFW.glfwSetCursor(win, 0L);
                hResizeCursorApplied = false;
            }
        } catch (Throwable ignored) {
            hResizeCursorApplied = false;
        }
    }

    private void releaseResizeCursor() {
        updateResizeCursor(false);
        if (hResizeCursor != 0L) {
            try {
                GLFW.glfwDestroyCursor(hResizeCursor);
            } catch (Throwable ignored) {}
            hResizeCursor = 0L;
        }
    }

    @Override
    protected void init() {
        activeInstance = this;
        SESSION.attachSession(target, state);
        this.uiScale = computeUiScale();
        if (rememberedSidebarW > 0 && state.customSidebarWidth() <= 0) {
            state.setCustomSidebarWidth(rememberedSidebarW);
        }
        state.updateLayoutMetrics(uiWidth(), uiHeight());
    }

    @Override
    public void removed() {
        releaseResizeCursor();
        if (activeInstance == this) {
            activeInstance = null;
            SESSION.closeActiveSession();
            ModelWorkbenchOverlay.clearWorldOverlay();
            NeoForgeWorldRenderBridge.onWorkbenchEditorClosed(this.anchorPos);
        }
        super.removed();
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Keep the live 3D Minecraft world crystal clear behind the Blockbench Light UI
    }

    // ==================== Main Render ====================

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        this.uiScale = computeUiScale();
        int uiW = uiWidth();
        int uiH = uiHeight();
        int uiMx = (int) Math.floor(toUiX(mouseX));
        int uiMy = (int) Math.floor(toUiY(mouseY));

        state.updateDoorPreviewFrame();
        LayoutMetrics metrics = state.updateLayoutMetrics(uiW, uiH);
        this.hoverTooltip = null;
        boolean modalOpen = state.isCloseConfirmOpen();
        boolean ctxOpen = !modalOpen && state.isOutlinerContextMenuOpen();

        boolean onResizeHandle = !modalOpen && !ctxOpen && (state.dragKind() == DragKind.SIDEBAR_RESIZE
                || (state.dragKind() == DragKind.NONE && state.isOnSidebarResizeHandle(uiMx, uiMy)));
        updateResizeCursor(onResizeHandle);

        ModelWorkbenchGizmoEngine gizmoEngine = SESSION.gizmoEngine();
        if (!modalOpen
                && !ctxOpen
                && state.dragKind() == DragKind.NONE
                && !onResizeHandle
                && uiMx < metrics.sidebarX()
                && !state.isInOrientationBall(uiMx, uiMy)
                && !isInFloatingToolBar(uiMx, uiMy)) {
            state.setHoveredGizmoAxis(gizmoEngine.pickGizmoAxis(
                    uiMx, uiMy, uiW, uiH,
                    state.activeGizmoWorldOrigin(CustomClientAssetCache::meshForHash),
                    state.activeGizmoBasis(),
                    state.activeGizmoToolMode()));
        } else if (state.dragKind() == DragKind.NONE) {
            state.setHoveredGizmoAxis(ModelWorkbenchGizmoEngine.AXIS_NONE);
        }

        // Some render paths skip the sky stage. Submit once per frame on either path.
        if (!worldOverlaySubmitted) ModelWorkbenchOverlay.submitWorldOverlay(state, gizmoEngine, anchorPos);
        worldOverlaySubmitted = false;

        // Gentle auto-scroll when dragging an outliner item near top/bottom edge of list
        if (!modalOpen && !ctxOpen && state.isOutlinerDragActive()) {
            long now = System.currentTimeMillis();
            if (now - lastAutoScrollMs >= OUTLINER_AUTO_SCROLL_MS) {
                int topY = metrics.outlinerTopY();
                int botY = metrics.outlinerBottomY();
                if (uiMy >= topY && uiMy < topY + 10 && state.outlinerScroll() > 0) {
                    state.setOutlinerScroll(state.outlinerScroll() - 1);
                    state.refreshOutlinerDropTarget();
                    lastAutoScrollMs = now;
                } else if (uiMy <= botY && uiMy > botY - 10) {
                    int maxScroll = state.clampOutlinerScroll();
                    if (state.outlinerScroll() < maxScroll) {
                        state.setOutlinerScroll(state.outlinerScroll() + 1);
                        state.refreshOutlinerDropTarget();
                        lastAutoScrollMs = now;
                    }
                }
            }
        }

        gui.pose().pushPose();
        if (this.uiScale < 0.999f) {
            gui.pose().scale(this.uiScale, this.uiScale, 1.0f);
        }

        int bgMx = (modalOpen || ctxOpen) ? -10000 : uiMx;
        int bgMy = (modalOpen || ctxOpen) ? -10000 : uiMy;

        // 1. Compact floating Blockbench Light toolbar (Move / Rotate / Scale | Undo / Redo | Grid) + Transform Space + Unselected Opacity Slider
        renderFloatingToolBar(gui, bgMx, bgMy);
        renderTransformSpaceBar(gui, bgMx, bgMy);
        renderUnselectedOpacityBar(gui, bgMx, bgMy);

        // 2. Blockbench 3D Orientation Ball at bottom-right of viewport
        renderOrientationBall(gui, bgMx, bgMy);

        // 3. Blockbench Light-Theme Right Sidebar (with live resize handle & outliner DnD)
        renderRightSidebar(gui, bgMx, bgMy, uiH, onResizeHandle);

        // 4. Floating outliner drag ghost card
        if (!modalOpen && !ctxOpen && state.isOutlinerDragActive()) {
            renderOutlinerDragGhost(gui, uiMx, uiMy, uiW, uiH);
        }

        // 5. Status toast (bottom-left, cleanly kept clear of the orientation ball)
        String toast = state.statusMessage();
        if (!toast.isEmpty()) {
            int maxTw = Math.max(80, metrics.ballCx() - metrics.ballRadius() - 16);
            String clipped = AquaTheme.trimText(this.font, toast, maxTw - 12);
            int tw = AquaTheme.textWidth(this.font, clipped) + 12;
            int tx = 6, ty = uiH - 22;
            gui.fill(tx + 1, ty + 1, tx + tw + 1, ty + 16, 0x26000000);
            gui.fill(tx, ty, tx + tw, ty + 15, BB_UI);
            drawBorder(gui, tx, ty, tw, 15, BB_ACCENT);
            AquaTheme.drawText(gui, this.font, clipped, tx + 6, ty + 3.5f, BB_TEXT);
        }

        // 6. Close-confirmation modal (topmost) or Outliner right-click context menu (textured workbench_widgets.png 9-slice)
        if (modalOpen) {
            renderCloseConfirmModal(gui, uiMx, uiMy, uiW, uiH);
        } else {
            if (ctxOpen) {
                renderOutlinerContextMenu(gui, uiMx, uiMy, uiW, uiH);
            }
            if (!state.isOutlinerDragActive() && hoverTooltip != null && !hoverTooltip.isEmpty()) {
                // 7. Crisp floating hover tooltip (suppressed while modal is open or dragging outliner item)
                int tw = AquaTheme.textWidth(this.font, hoverTooltip) + 10;
                int tx = Math.max(4, Math.min(uiW - tw - 4, uiMx + 10));
                int ty = Math.max(4, uiMy - 17);
                gui.fill(tx + 1, ty + 1, tx + tw + 1, ty + 15, 0x28000000);
                gui.fill(tx, ty, tx + tw, ty + 14, 0xF8FFFFFF);
                drawBorder(gui, tx, ty, tw, 14, BB_BORDER);
                AquaTheme.drawText(gui, this.font, hoverTooltip, tx + 5, ty + 3f, BB_TEXT);
            }
        }

        gui.pose().popPose();
    }

    private void renderFloatingToolBar(GuiGraphics gui, int mx, int my) {
        int x = FLOAT_BAR_X, y = FLOAT_BAR_Y, btn = FLOAT_BTN, gap = FLOAT_GAP;
        gui.fill(x + 1, y + 2, x + FLOAT_BAR_W + 1, y + FLOAT_BAR_H + 1, 0x24000000);
        gui.fill(x, y, x + FLOAT_BAR_W, y + FLOAT_BAR_H, BB_UI);
        drawBorder(gui, x, y, FLOAT_BAR_W, FLOAT_BAR_H, BB_BORDER);

        int cx = x + 3;
        for (int i = 0; i < FLOATING_TOOLS.length; i++) {
            if (i == 3 || i == 5) {
                gui.fill(cx + 1, y + 4, cx + 2, y + btn, BB_BORDER);
                cx += 4;
            }
            FloatingToolAction action = FLOATING_TOOLS[i];
            boolean active = (action == FloatingToolAction.MOVE && state.toolMode() == ToolMode.MOVE)
                    || (action == FloatingToolAction.ROTATE && state.toolMode() == ToolMode.ROTATE)
                    || (action == FloatingToolAction.SCALE && state.toolMode() == ToolMode.SCALE)
                    || (action == FloatingToolAction.TOGGLE_GRID && state.showGrid());
            boolean hov = hit(mx, my, cx, y + 2, btn, btn);
            if (active) {
                gui.fill(cx, y + 2, cx + btn, y + 2 + btn, BB_ROW_ACTIVE);
                drawBorder(gui, cx, y + 2, btn, btn, BB_ACCENT);
            } else if (hov) {
                gui.fill(cx, y + 2, cx + btn, y + 2 + btn, BB_SELECTED_HOV);
            }
            drawIcon(gui, i, 0, cx + 3, y + 5, 12);
            if (hov) hoverTooltip = action.tooltip();
            cx += btn + gap;
        }
    }

    private void renderTransformSpaceBar(GuiGraphics gui, int mx, int my) {
        int x = SPACE_BAR_X, y = SPACE_BAR_Y, w = SPACE_BAR_W, h = SPACE_BAR_H;
        boolean isLocal = state.transformSpace() == TransformSpace.LOCAL;
        boolean hov = hit(mx, my, x, y, w, h);
        gui.fill(x + 1, y + 2, x + w + 1, y + h + 1, 0x24000000);
        WidgetPatch patch = isLocal
                ? (hov ? W_BTN_HOVER : W_BTN_KEYFRAME_ACTIVE)
                : W_BTN_ACTIVE_CYAN;
        drawWidgetNineSlice(gui, x, y, w, h, patch);
        String lbl = state.transformSpace().label();
        if (isLocal) {
            AquaTheme.drawTextCentered(gui, this.font, lbl, x + w / 2, y + 6.5f, BB_TEXT_STRONG);
        } else {
            drawWhiteButtonTextCentered(gui, lbl, x + w / 2, y + 6.5f);
        }
        if (hov) {
            hoverTooltip = "切换旋转轴坐标系：自身轴 / 世界轴 (G)";
        }
    }

    private void renderUnselectedOpacityBar(GuiGraphics gui, int mx, int my) {
        int x = OPACITY_BAR_X, y = OPACITY_BAR_Y, w = OPACITY_BAR_W, h = OPACITY_BAR_H;
        gui.fill(x + 1, y + 2, x + w + 1, y + h + 1, 0x24000000);
        gui.fill(x, y, x + w, y + h, BB_UI);
        drawBorder(gui, x, y, w, h, BB_BORDER);

        AquaTheme.drawText(gui, this.font, "未选", x + 5, y + 6.5f, BB_TEXT_SUBTLE);
        int sx = x + 27;
        int sw = 54;
        state.setOpacitySliderBounds(sx, sw);
        float op = state.unselectedOpacity();
        gui.fill(sx, y + 9, sx + sw, y + 13, BB_DARK);
        int knobX = sx + Math.round(op * (sw - 7));
        gui.fill(sx, y + 9, knobX + 3, y + 13, BB_ACCENT);
        gui.fill(knobX, y + 6, knobX + 7, y + 16, BB_UI);
        drawBorder(gui, knobX, y + 6, 7, 10, BB_ACCENT);

        String pct = Math.round(op * 100f) + "%";
        AquaTheme.drawText(gui, this.font, pct, sx + sw + 4, y + 6.5f, BB_TEXT_STRONG);
        if (hit(mx, my, x, y, w, h)) {
            hoverTooltip = "未选中部件不透明度 (" + pct + ")";
        }
    }

    private void renderOrientationBall(GuiGraphics gui, int mx, int my) {
        LayoutMetrics m = state.layoutMetrics();
        int cx = m.ballCx(), cy = m.ballCy(), r = m.ballRadius();
        if (state.isInOrientationBall(mx, my)) {
            drawSmoothCircle(gui, cx, cy, r + 3, 0x28FFFFFF, false);
        }

        OrientationBallAxis hovered = state.orientationBallAxisAt(mx, my);
        for (OrientationBallAxis a : state.computeOrientationBallAxes()) {
            if (a.positive()) {
                drawLine2D(gui, cx, cy, Math.round(a.sx()), Math.round(a.sy()), a.colorArgb());
            }
            int dotR = a.positive() ? 6 : 4;
            boolean dotHov = a == hovered;
            if (dotHov) {
                drawSmoothCircle(gui, Math.round(a.sx()), Math.round(a.sy()), dotR + 1, BB_TEXT_STRONG, false);
            }
            drawSmoothCircle(gui, Math.round(a.sx()), Math.round(a.sy()), dotR, a.colorArgb(), !a.positive());
            if (a.positive() || dotHov) {
                AquaTheme.drawTextCentered(gui, this.font, a.label(), Math.round(a.sx()), Math.round(a.sy()) - 4.5f, 0xFFFFFFFF);
            }
        }

        // Clean Perspective / Ortho pill below the ball
        int px = cx - 18, py = cy + r + 3;
        boolean pHov = hit(mx, my, px, py, 36, 12);
        gui.fill(px, py, px + 36, py + 12, pHov ? BB_UI : BB_BACK);
        drawBorder(gui, px, py, 36, 12, BB_BORDER);
        AquaTheme.drawTextCentered(gui, this.font, state.isOrthoLikeFov() ? "正交" : "透视", cx, py + 2f, BB_TEXT);
        if (pHov) hoverTooltip = "切换透视 / 准正交视角";
    }

    private void renderRightSidebar(GuiGraphics gui, int mx, int my, int uiH, boolean resizeHandleActive) {
        var layout = new WorkbenchSidebarLayout(state, uiH);
        int x = layout.x, w = layout.w;
        gui.fill(x - 3, 0, x, uiH, 0x18000000);
        gui.fill(x, 0, x + w, uiH, BB_UI);
        gui.fill(x, 0, x + 1, uiH, BB_BORDER);
        renderSelectionHeader(gui, x, w);
        for (var field : layout.fields) renderVector(gui, mx, my, layout, field);
        for (var row : layout.rows) renderSidebarRow(gui, mx, my, layout, row);
        renderOutliner(gui, mx, my, layout);
        renderFooter(gui, mx, my, layout, uiH);
        renderSidebarGrip(gui, x, uiH, resizeHandleActive);
    }

    private void renderSelectionHeader(GuiGraphics gui, int x, int w) {
        int y = 0;
        drawWidgetNineSlice(gui, x + 1, y, w - 1, 15, W_PANEL_HEADER);
        String headerTitle = "变换";
        int headerCol = BB_TEXT_STRONG;
        String selBoxId = state.selectedCollisionBoxId();
        String selNodeId = state.selectedNodeId();
        int selKfIdx = state.selectedKeyframeIndex();
        if (selBoxId != null) {
            if (state.isSelectedBoxDoorInteract()) {
                headerTitle = "变换 · 车门碰撞/交互箱";
                headerCol = BB_DOOR_CYAN;
            } else {
                headerTitle = "变换 · 碰撞箱";
                headerCol = BB_COLLIDER_ORG;
            }
        } else if (state.isEditingDoorHinge()) {
            headerTitle = "变换 · 折页门轴";
            headerCol = BB_DOOR_CYAN;
        } else if (state.isEditingCouplerPivot()) {
            headerTitle = "变换 · 车钩轴";
            headerCol = BB_ANCHOR_PURPLE;
        } else if (state.isEditingCouplerContact()) {
            headerTitle = "变换 · 车钩接触面";
            headerCol = BB_DOOR_CYAN;
        } else if (selKfIdx >= 0) {
            Node top = state.findTopRoot(selNodeId);
            if (top != null && selKfIdx < top.doorKeyframes().size()) {
                List<Keyframe> kfs = top.doorKeyframes();
                int pct = Math.round(kfs.get(selKfIdx).time() * 100f);
                if (selKfIdx == 0) {
                    headerTitle = "车门起始帧 · " + pct + "%";
                } else if (selKfIdx == kfs.size() - 1) {
                    headerTitle = "车门结束帧 · " + pct + "%";
                } else {
                    headerTitle = "车门关键帧 · " + pct + "%";
                }
                headerCol = BB_DOOR_CYAN;
            }
        } else if (state.selectedNodeCount() > 1) {
            headerTitle = "变换 · 多选 (" + state.selectedNodeCount() + ")";
            headerCol = BB_ACCENT_DARK;
        }
        AquaTheme.drawText(gui, this.font, headerTitle, x + 6, y + 3.5f, headerCol);
    }

    private void renderVector(GuiGraphics gui, int mx, int my, WorkbenchSidebarLayout layout, VectorField field) {
        AquaTheme.drawText(gui, font, field.label(), layout.x + 5, field.y() + 2.5f, BB_TEXT_SUBTLE);
        for (int axis = 0; axis < 3; axis++) {
            renderNumericBox(gui, mx, my, layout.vectorX(axis), field.y(), layout.vectorWidth, 14,
                    field.field() + axis, field.value(axis), AXIS_COLORS[axis]);
        }
    }

    private void renderSidebarRow(GuiGraphics gui, int mx, int my, WorkbenchSidebarLayout layout, Row row) {
        int x = layout.x, w = layout.w, y = row.y();
        Node root = layout.root;
        switch (row.control()) {
            case EMPTY -> AquaTheme.drawText(gui, font, "未选中元素", x + 6, y + 2, BB_TEXT_SUBTLE);
            case HINGE_EDIT -> drawDoneButton(gui, mx, my, x + 5, y, w - 10, "完成门轴编辑", "退出折页门轴编辑");
            case COUPLER_EDIT -> renderCouplerEdit(gui, mx, my, x, y, w);
            case KEYFRAME_EDIT -> renderKeyframeEdit(gui, mx, my, x, y, w, root, layout.keyframeIndex);
            case LAYER -> renderNodeLayerRow(gui, mx, my, layout, y);
            case LAMP -> renderNodeLampRow(gui, mx, my, layout, y);
            case GLASS, INTENSITY, TIMELINE -> renderSlider(gui, mx, my, layout, row);
            case ROLE -> renderRole(gui, mx, my, x, y, w, root);
            case MOTION -> renderDoorMotion(gui, mx, my, x, y, w, layout.preset.motionType());
            case OUTWARD -> renderDoorDirectionRow(gui, mx, my, layout, y, "外移",
                    layout.preset.outwardDirection(), null, layout.preset.motionType(), true);
            case DIRECTION -> {
                var mode = layout.preset.motionType();
                String label = switch (mode) {
                    case PLUG -> "平移";
                    case FOLDING -> "旋转";
                    case SLIDING -> "方向";
                };
                renderDoorDirectionRow(gui, mx, my, layout, y, label, layout.preset.moveDirection(),
                        mode == DoorMotionType.PLUG ? layout.preset.outwardDirection() : null, mode, false);
            }
            case HINGE -> renderHingeButton(gui, mx, my, x, y, w, root);
            case KEYFRAMES -> renderKeyframes(gui, mx, my, x, y, w, root, layout.keyframeIndex);
            case INTERMEDIATE -> intermediateFrames(gui, mx, my, layout, y);
            case COUPLER_TYPE -> renderCouplerType(gui, mx, my, x, y, w, root);
            case COUPLER_HANDLES -> renderCouplerHandles(gui, mx, my, x, y, w, root);
            case ANCHOR -> renderAnchor(gui, mx, my, x, y, w, layout.anchorRoot);
            case OFFSET -> renderAnchorOffsetRow(gui, mx, my, layout, y);
            case ANCHOR_PROPERTIES, ANCHOR_ORIENTATION -> renderAnchorProperties(gui, mx, my, layout, row);
        }
    }

    private void drawDoneButton(GuiGraphics gui, int mx, int my, int x, int y, int w, String label, String tip) {
        boolean hovered = hit(mx, my, x, y, w, 14);
        drawWidgetNineSliceTinted(gui, x, y, w, 14, W_BTN_ACTIVE_BLUE,
                hovered ? 0.90f : 1f, hovered ? 0.93f : 1f, 1f, 1f);
        drawWhiteButtonTextCentered(gui, label, x + w / 2, y + 3f);
        if (hovered) hoverTooltip = tip;
    }

    private void renderCouplerEdit(GuiGraphics gui, int mx, int my, int x, int y, int w) {
        boolean isPivot = state.isEditingCouplerPivot();
        int swX = x + 5;
        int swW = (w - 13) / 2;
        int doneX = swX + swW + 3;
        int doneW = w - 10 - swW - 3;
        boolean swHov = hit(mx, my, swX, y, swW, 14);
        drawWidgetNineSlice(gui, swX, y, swW, 14, swHov ? W_BTN_HOVER : W_BTN_OUTLINE_CYAN);
        AquaTheme.drawTextCentered(gui, this.font, isPivot ? "接触面" : "车钩轴",
                swX + swW / 2, y + 3f, BB_DOOR_CYAN);
        if (swHov) hoverTooltip = isPivot ? "切换到车钩接触面编辑" : "切换到车钩轴编辑";
        drawDoneButton(gui, mx, my, doneX, y, doneW, "完成", "退出车钩控制点编辑");
    }

    private void renderKeyframeEdit(GuiGraphics gui, int mx, int my, int x, int y, int w, Node root, int selKfIdx) {
        Keyframe kf = root.doorKeyframes().get(selKfIdx);
        AquaTheme.drawText(gui, this.font, "时间", x + 5, y + 3f, BB_TEXT_SUBTLE);
        renderNumericBox(gui, mx, my, x + 30, y, KF_TIME_W, 14,
                ModelWorkbenchEditorState.FIELD_KEYFRAME_TIME, kf.time(), BB_DOOR_CYAN);

        boolean editingStart = (selKfIdx == 0);
        String switchLbl = editingStart ? "结束帧" : "起始帧";
        int switchX = kfSwitchX(x);
        int switchW = kfSwitchW(x, w);
        boolean swHov = hit(mx, my, switchX, y, switchW, 14);
        drawWidgetNineSlice(gui, switchX, y, switchW, 14, swHov ? W_BTN_HOVER : W_BTN_OUTLINE_CYAN);
        drawCenteredIconAndLabel(gui,
                editingStart ? ICON_FRAME_END_U : ICON_FRAME_START_U, ICON_ROW_V,
                switchLbl, switchX, y, switchW, BB_DOOR_CYAN, false);
        if (swHov) {
            hoverTooltip = editingStart ? "切换到车门结束帧 (100%)" : "切换到车门起始帧 (0%)";
        }

        int doneX = switchX + switchW + 2;
        int doneW = kfDoneW(x, w);
        drawDoneButton(gui, mx, my, doneX, y, doneW, "完成", "退出关键帧编辑");
    }

    private void renderRole(GuiGraphics gui, int mx, int my, int x, int y, int w, Node topRoot) {
        gui.fill(x + 1, y - 1, x + w, y, BB_BORDER);
        drawWidgetNineSlice(gui, x + 1, y, w - 1, 16, W_PANEL_HEADER);
        AquaTheme.drawText(gui, this.font, "顶层类型", x + 6, y + 3.5f, BB_TEXT_STRONG);
        for (int i = 0; i < ROOT_TYPES.length; i++) {
            int bx = roleButtonX(x, w, i);
            NodeType type = ROOT_TYPES[i];
            boolean selected = topRoot.nodeType() == type;
            boolean hovered = hit(mx, my, bx, y + 2, 29, 12);
            String label = switch (type) {
                case STATIC -> "固定";
                case DOOR -> "车门";
                case COUPLER -> "车钩";
            };
            WidgetPatch active = type == NodeType.STATIC ? W_BTN_ACTIVE_BLUE : W_BTN_ACTIVE_CYAN;
            drawWidgetNineSlice(gui, bx, y + 2, 29, 12, selected ? active : hovered ? W_BTN_HOVER : W_BTN_NORMAL);
            if (selected) drawWhiteButtonTextCentered(gui, label, bx + 14, y + 3.5f);
            else AquaTheme.drawTextCentered(gui, font, label, bx + 14, y + 3.5f, BB_TEXT);
        }
    }

    private static int roleButtonX(int x, int w, int index) {
        return x + w - 95 + index * 31;
    }

    private void renderDoorMotion(GuiGraphics gui, int mx, int my, int x, int y, int w, DoorMotionType mode) {
        for (int i = 0; i < DOOR_MOTION_TYPES.length; i++) {
            DoorMotionType mt = DOOR_MOTION_TYPES[i];
            int px = doorModePillX(x, w, i);
            int pw = doorModePillW(w, i);
            boolean active = (mode == mt);
            boolean hov = hit(mx, my, px, y, pw, 14);
            drawWidgetNineSlice(gui, px, y, pw, 14,
                    active ? W_BTN_ACTIVE_CYAN : (hov ? W_BTN_HOVER : W_BTN_NORMAL));
            int iconU = switch (mt) {
                case PLUG -> ICON_DOOR_PLUG_U;
                case SLIDING -> ICON_DOOR_SLIDING_U;
                case FOLDING -> ICON_DOOR_FOLDING_U;
            };
            drawCenteredIconAndLabel(gui, iconU, ICON_ROW_V, mt.label(), px, y, pw, BB_TEXT, active);
            if (hov) {
                hoverTooltip = switch (mt) {
                    case PLUG -> "塞拉门：先外移 1 像素再沿平移方向滑开";
                    case SLIDING -> "滑动门：沿指定方向直线平移开关";
                    case FOLDING -> "折页门：绕枢轴轴向旋转开关";
                };
            }
        }
    }

    private void renderHingeButton(GuiGraphics gui, int mx, int my, int x, int y, int w, Node topRoot) {
        int hbX = x + 5, hbW = w - 10;
        boolean hingeActive = state.isEditingDoorHinge()
                && topRoot.id().equals(state.selectedDoorHingeRootId());
        boolean hbHov = hit(mx, my, hbX, y, hbW, 14);
        drawWidgetNineSlice(gui, hbX, y, hbW, 14,
                hingeActive ? W_BTN_KEYFRAME_ACTIVE : (hbHov ? W_BTN_HOVER : W_BTN_OUTLINE_CYAN));
        String hbLbl = hingeActive ? "门轴位置 · 编辑中" : "编辑门轴位置";
        int hbTextW = AquaTheme.textWidth(this.font, hbLbl);
        int hbIconSz = 10;
        if (hbIconSz + 2 + hbTextW + 4 <= hbW) {
            int sx = hbX + (hbW - (hbIconSz + 2 + hbTextW)) / 2;
            drawIconTinted(gui, 6, 0, sx, y + 2, hbIconSz,
                    hingeActive ? 0.08f : 0.85f,
                    hingeActive ? 0.58f : 0.55f,
                    hingeActive ? 0.69f : 0.11f, 1f);
            AquaTheme.drawText(gui, this.font, hbLbl, sx + hbIconSz + 2, y + 3f,
                    hingeActive ? BB_TEXT_STRONG : BB_DOOR_CYAN);
        } else {
            AquaTheme.drawTextCentered(gui, this.font, hbLbl, hbX + hbW / 2, y + 3f,
                    hingeActive ? BB_TEXT_STRONG : BB_DOOR_CYAN);
        }
        if (hbHov) hoverTooltip = "点击选中折页门轴，可在3D视图拖动箭头或输入坐标移动门轴";
    }

    private void renderKeyframes(GuiGraphics gui, int mx, int my, int x, int y, int w, Node topRoot, int selKfIdx) {
        List<Keyframe> kfs = topRoot.doorKeyframes();
        int startX = x + 5;
        int startW = kfStartBtnW(w);
        int endX = startX + startW + 2;
        int endW = kfEndBtnW(w);
        boolean startSel = !kfs.isEmpty() && selKfIdx == 0;
        boolean endSel = kfs.size() >= 2 && selKfIdx == kfs.size() - 1;

        boolean startHov = hit(mx, my, startX, y, startW, 14);
        drawWidgetNineSlice(gui, startX, y, startW, 14,
                startSel ? W_BTN_KEYFRAME_ACTIVE : (startHov ? W_BTN_HOVER : W_BTN_NORMAL));
        drawCenteredIconAndLabel(gui, ICON_FRAME_START_U, ICON_ROW_V, "起始帧",
                startX, y, startW, startSel ? BB_TEXT_STRONG : BB_TEXT, false);
        if (startHov) hoverTooltip = "编辑车门起始帧 (0%) 位置与旋转";

        boolean endHov = hit(mx, my, endX, y, endW, 14);
        drawWidgetNineSlice(gui, endX, y, endW, 14,
                endSel ? W_BTN_KEYFRAME_ACTIVE : (endHov ? W_BTN_HOVER : W_BTN_NORMAL));
        drawCenteredIconAndLabel(gui, ICON_FRAME_END_U, ICON_ROW_V, "结束帧",
                endX, y, endW, endSel ? BB_TEXT_STRONG : BB_TEXT, false);
        if (endHov) hoverTooltip = "编辑车门结束帧 (100%) 位置与旋转";

        int addX = x + w - 44;
        boolean addHov = hit(mx, my, addX, y, 22, 14);
        drawWidgetNineSlice(gui, addX, y, 22, 14, addHov ? W_BTN_HOVER : W_BTN_NORMAL);
        AquaTheme.drawTextCentered(gui, this.font, "+帧", addX + 11, y + 3f, BB_TEXT);
        if (addHov) hoverTooltip = "在当前进度添加关键帧";

        int delX = x + w - 20;
        boolean delHov = hit(mx, my, delX, y, 15, 14);
        drawWidgetNineSlice(gui, delX, y, 15, 14, delHov ? W_BTN_DANGER_HOVER : W_BTN_NORMAL);
        drawIcon(gui, 3, 2, delX + 2, y + 1, 11);
        if (delHov) hoverTooltip = "删除选中关键帧";
    }

    /** Text width determines which intermediate frames fit. Use the same bounds on a click. */
    private void intermediateFrames(GuiGraphics gui, double mx, double my, WorkbenchSidebarLayout layout, int y) {
        int x = layout.x, w = layout.w;
        var kfs = layout.root.doorKeyframes();
        if (gui != null) AquaTheme.drawText(gui, font, "中间帧", x + 5, y + 3f, BB_TEXT_SUBTLE);
        int kx = x + 36;
        int maxKx = x + w - 5;
        for (int i = 1; i < kfs.size() - 1; i++) {
            String lbl = Math.round(kfs.get(i).time() * 100f) + "%";
            int kw = Math.max(26, AquaTheme.textWidth(this.font, lbl) + 14);
            if (kx + kw > maxKx) break;
            if (gui == null) {
                if (hit(mx, my, kx, y, kw, 14)) {
                    state.selectKeyframe(layout.root.id(), i);
                    return;
                }
            } else {
                boolean kSel = (layout.keyframeIndex == i);
                boolean kHov = hit(mx, my, kx, y, kw, 14);
                drawWidgetNineSlice(gui, kx, y, kw, 14,
                        kSel ? W_BTN_KEYFRAME_ACTIVE : (kHov ? W_BTN_HOVER : W_BTN_NORMAL));
                drawIcon(gui, 7, 2, kx + 2, y + 2, 10);
                AquaTheme.drawText(gui, this.font, lbl, kx + 12, y + 3f, kSel ? BB_TEXT_STRONG : BB_TEXT);
                if (kHov) hoverTooltip = "编辑车门中间关键帧 (" + lbl + ")";
            }
            kx += kw + 2;
        }
    }

    private void renderCouplerType(GuiGraphics gui, int mx, int my, int x, int y, int w, Node topRoot) {
        CouplerSpec spec = state.couplerSpec(topRoot.id());
        boolean editingCustom = topRoot.id().equals(editingCouplerRootId);
        int customW = 28;
        int customX = x + w - 5 - customW;
        int typeX = x + 5;
        int typeW = Math.max(40, customX - typeX - 2);

        boolean typeHov = hit(mx, my, typeX, y, typeW, 14);
        if (editingCustom) {
            drawWidgetNineSlice(gui, typeX, y, typeW, 14, W_BTN_KEYFRAME_ACTIVE);
            AquaTheme.drawText(gui, this.font,
                    AquaTheme.trimText(this.font, couplerIdText + "|", typeW - 6),
                    typeX + 3, y + 3f, BB_TEXT_STRONG);
        } else {
            drawWidgetNineSlice(gui, typeX, y, typeW, 14, typeHov ? W_BTN_HOVER : W_BTN_NORMAL);
            String modelLbl = "类型:" + CouplerTypeDirectory.displayNameOf(spec.couplerModelId());
            AquaTheme.drawTextCentered(gui, this.font,
                    AquaTheme.trimText(this.font, modelLbl, typeW - 6),
                    typeX + typeW / 2, y + 3f, BB_TEXT_STRONG);
            if (typeHov) hoverTooltip = "点击切换车钩型号 (" + spec.couplerModelId() + ")";
        }

        boolean customHov = hit(mx, my, customX, y, customW, 14);
        drawWidgetNineSlice(gui, customX, y, customW, 14,
                editingCustom ? W_BTN_ACTIVE_BLUE : (customHov ? W_BTN_HOVER : W_BTN_OUTLINE_CYAN));
        if (editingCustom) {
            drawWhiteButtonTextCentered(gui, "确定", customX + customW / 2, y + 3f);
        } else {
            AquaTheme.drawTextCentered(gui, this.font, "自定", customX + customW / 2, y + 3f, BB_DOOR_CYAN);
        }
        if (customHov) hoverTooltip = editingCustom ? "确认自定义车钩型号 ID" : "输入自定义车钩型号 ID (如 custom:my_coupler)";
    }

    private void renderCouplerHandles(GuiGraphics gui, int mx, int my, int x, int y, int w, Node topRoot) {
        CouplerSpec spec = state.couplerSpec(topRoot.id());
        int p0x = doorModePillX(x, w, 0), p0w = doorModePillW(w, 0);
        boolean fHov = hit(mx, my, p0x, y, p0w, 14);
        drawWidgetNineSlice(gui, p0x, y, p0w, 14, fHov ? W_BTN_HOVER : W_BTN_NORMAL);
        AquaTheme.drawTextCentered(gui, this.font, "朝向:" + facingLabel(spec.facing()),
                p0x + p0w / 2, y + 3f, BB_TEXT);
        if (fHov) hoverTooltip = "点击切换车钩朝向 (北/东/南/西)";

        int p1x = doorModePillX(x, w, 1), p1w = doorModePillW(w, 1);
        boolean pivAct = state.isEditingCouplerPivot() && topRoot.id().equals(state.selectedCouplerHandleRootId());
        boolean pivHov = hit(mx, my, p1x, y, p1w, 14);
        drawWidgetNineSlice(gui, p1x, y, p1w, 14,
                pivAct ? W_BTN_KEYFRAME_ACTIVE : (pivHov ? W_BTN_HOVER : W_BTN_OUTLINE_CYAN));
        AquaTheme.drawTextCentered(gui, this.font, "车钩轴", p1x + p1w / 2, y + 3f,
                pivAct ? BB_TEXT_STRONG : BB_DOOR_CYAN);
        if (pivHov) hoverTooltip = "编辑车钩旋转轴心位置（可在3D视图拖动箭头）";

        int p2x = doorModePillX(x, w, 2), p2w = doorModePillW(w, 2);
        boolean conAct = state.isEditingCouplerContact() && topRoot.id().equals(state.selectedCouplerHandleRootId());
        boolean conHov = hit(mx, my, p2x, y, p2w, 14);
        drawWidgetNineSlice(gui, p2x, y, p2w, 14,
                conAct ? W_BTN_KEYFRAME_ACTIVE : (conHov ? W_BTN_HOVER : W_BTN_OUTLINE_CYAN));
        AquaTheme.drawTextCentered(gui, this.font, "接触面", p2x + p2w / 2, y + 3f,
                conAct ? BB_TEXT_STRONG : BB_DOOR_CYAN);
        if (conHov) hoverTooltip = "编辑车钩连挂接触面位置（可在3D视图拖动箭头）";
    }

    private void renderAnchor(GuiGraphics gui, int mx, int my, int x, int y, int w, Node group) {
        boolean enabled = group == null || group.anchorTag().enabled();
        gui.fill(x + 1, y - 1, x + w, y, BB_BORDER);
        gui.fill(x + 1, y, x + w, y + 16, BB_BACK);
        gui.fill(x + 1, y + 15, x + w, y + 16, BB_BORDER);
        AquaTheme.drawText(gui, this.font, "基准块标签", x + 6, y + 3.5f,
                enabled ? BB_ANCHOR_PURPLE : BB_TEXT_STRONG);
        int tbX = x + w - 52, tbW = 46;
        if (group == null) {
            AquaTheme.drawTextCentered(gui, font, "当前方块", tbX + tbW / 2, y + 3.5f, BB_TEXT_SUBTLE);
            if (hit(mx, my, x, y, w, 16)) hoverTooltip = "设置当前随心导方块的复制放置基准";
            return;
        }
        boolean tbHov = hit(mx, my, tbX, y + 2, tbW, 12);
        gui.fill(tbX, y + 2, tbX + tbW, y + 14, enabled ? BB_ANCHOR_PURPLE : (tbHov ? BB_SELECTED_HOV : BB_UI));
        drawBorder(gui, tbX, y + 2, tbW, 12, enabled ? 0xFF5D2D96 : BB_BORDER);
        if (enabled) drawWhiteButtonTextCentered(gui, "已启用", tbX + tbW / 2, y + 3.5f);
        else AquaTheme.drawTextCentered(gui, this.font, "未启用", tbX + tbW / 2, y + 3.5f, BB_TEXT);
        if (tbHov) hoverTooltip = "启用后，保存时按偏移为根组「" + group.name() + "」设置基准块";
    }

    private void renderAnchorProperties(GuiGraphics gui, int mx, int my, WorkbenchSidebarLayout layout, Row row) {
        var buttons = layout.anchorButtons();
        var orientation = layout.orientation;
        boolean switches = row.control() == Control.ANCHOR_PROPERTIES;
        int y = row.y();
        for (int i = 0; i < ANCHOR_PROPERTIES.length; i++) {
            AnchorProperty property = ANCHOR_PROPERTIES[i];
            String label = switch (property) {
                case FACING -> "朝向";
                case HALF -> "上下";
                case MIRROR -> "镜像";
            };
            int x = buttons.x(i), w = buttons.width(i);
            boolean hover = hit(mx, my, x, y, w, 14);
            boolean enabled = orientation.enabled(property);
            if (switches) {
                drawWidgetNineSlice(gui, x, y, w, 14, hover ? W_BTN_HOVER : W_BTN_NORMAL);
                int boxX = x + (w - AquaTheme.textWidth(font, label) - 11) / 2;
                drawBorder(gui, boxX, y + 3, 8, 8, enabled ? BB_ANCHOR_PURPLE : BB_TEXT_SUBTLE);
                if (enabled) gui.fill(boxX + 2, y + 5, boxX + 6, y + 9, BB_ANCHOR_PURPLE);
                AquaTheme.drawText(gui, font, label, boxX + 11, y + 3f, enabled ? BB_ANCHOR_PURPLE : BB_TEXT);
                if (hover) hoverTooltip = (enabled ? "禁用" : "启用") + label + "标签" + switch (property) {
                    case FACING -> "，启用后复制放置时随方向旋转";
                    case HALF -> "，启用后复制放置时按落点上下翻转";
                    case MIRROR -> "，启用后复制放置时按落点左右镜像";
                };
            } else {
                String value = switch (property) {
                    case FACING -> facingLabel(orientation.facing());
                    case HALF -> orientation.topHalf() ? "顶部" : "底部";
                    case MIRROR -> orientation.rightSide() ? "右侧" : "左侧";
                };
                gui.fill(x, y, x + w, y + 14, !enabled ? BB_DARK : hover ? BB_SELECTED_HOV : BB_UI);
                drawBorder(gui, x, y, w, 14, enabled ? BB_ANCHOR_PURPLE : BB_BORDER);
                AquaTheme.drawTextCentered(gui, font, value, x + w / 2, y + 3f, enabled ? BB_TEXT_STRONG : 0xFF94969B);
                if (hover) hoverTooltip = !enabled ? "请先启用上方的" + label + "标签" : switch (property) {
                    case FACING -> "切换基准朝向（北、东、南、西）";
                    case HALF -> "切换基准位置（顶部、底部）";
                    case MIRROR -> "切换镜像基准侧，复制放置在另一侧时左右翻转";
                };
            }
        }
    }

    private void renderSlider(GuiGraphics gui, int mx, int my, WorkbenchSidebarLayout layout, Row row) {
        int x = layout.x, y = row.y();
        var bounds = layout.slider(row.control());
        int sliderX = bounds.x(), sliderW = bounds.width();
        int valX = bounds.valueX(), valW = bounds.valueWidth();
        float frac;
        float value;
        int field, color;
        if (row.control() == Control.TIMELINE) {
            int playX = x + 5;
            boolean playHov = hit(mx, my, playX, y, 15, 14);
            drawWidgetNineSlice(gui, playX, y, 15, 14, playHov ? W_BTN_HOVER : W_BTN_NORMAL);
            boolean playing = state.isDoorPreviewPlaying();
            drawIcon(gui, playing ? 6 : 5, 2, playX + 2, y + 1, 11);
            if (playHov) hoverTooltip = playing ? "暂停预览" : "播放开关门预览";
            state.setDoorSliderBounds(sliderX, y, sliderW);
            frac = state.doorPreviewProgress();
            field = ModelWorkbenchEditorState.FIELD_DOOR_DURATION;
            color = BB_DOOR_CYAN;
            value = layout.root.doorDurationTicks();
        } else if (row.control() == Control.GLASS) {
            AquaTheme.drawText(gui, font, "透明", x + 5, y + 3f, BB_TEXT_SUBTLE);
            state.setGlassOpacitySliderBounds(sliderX, sliderW);
            value = layout.selected.glassOpacity();
            frac = (value - Node.MIN_GLASS_OPACITY) / (Node.MAX_GLASS_OPACITY - Node.MIN_GLASS_OPACITY);
            field = ModelWorkbenchEditorState.FIELD_GLASS_OPACITY;
            color = BB_DOOR_CYAN;
        } else {
            AquaTheme.drawText(gui, font, "亮度", x + 5, y + 3f, BB_TEXT_SUBTLE);
            state.setLampIntensitySliderBounds(sliderX, sliderW);
            value = layout.selected.lampSpec().intensity();
            frac = (value - LampSpec.MIN_INTENSITY) / (LampSpec.MAX_INTENSITY - LampSpec.MIN_INTENSITY);
            field = ModelWorkbenchEditorState.FIELD_LAMP_INTENSITY;
            color = BB_COLLIDER_ORG;
        }
        frac = Math.max(0f, Math.min(1f, frac));
        drawWidgetNineSlice(gui, sliderX, y + 4, sliderW, 6, W_SLIDER_TRACK);
        int knobX = sliderX + Math.round(frac * (sliderW - SLIDER_KNOB_W));
        int fillW = Math.max(0, Math.min(sliderW, knobX + SLIDER_KNOB_W / 2 - sliderX));
        if (fillW > 0) {
            drawWidgetNineSlice(gui, sliderX, y + 4, fillW, 6, W_SLIDER_FILL);
        }
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.blit(WIDGETS, knobX, y + 1, SLIDER_KNOB_U, SLIDER_KNOB_V,
                SLIDER_KNOB_W, SLIDER_KNOB_H, WIDGET_TEX_W, WIDGET_TEX_H);
        RenderSystem.disableBlend();
        renderNumericBox(gui, mx, my, valX, y, valW, 14, field, value, color);
        if (row.control() == Control.TIMELINE) {
            AquaTheme.drawText(gui, font, "t", valX + 32, y + 3f, BB_TEXT_SUBTLE);
        } else if (hit(mx, my, sliderX - 2, y, sliderW + 4, 14) || hit(mx, my, valX, y, valW, 14)) {
            hoverTooltip = row.control() == Control.GLASS
                    ? "玻璃不透明度 (" + Math.round(value * 100f) + "%) — 拖动滑块或输入 0.05~1.0"
                    : "车灯发光亮度 (" + ModelWorkbenchEditorState.formatNum(value) + ") — 1.0~2.5";
        }
    }

    private static int outlinerActionX(WorkbenchSidebarLayout layout, int index) {
        return layout.x + layout.w - (OUTLINER_ACTIONS.length - index) * 16 - 4;
    }

    private static int actionAt(WorkbenchSidebarLayout layout, double mx, double my) {
        for (int i = 0; i < OUTLINER_ACTIONS.length; i++) {
            if (hit(mx, my, outlinerActionX(layout, i), layout.outlinerHeader + 1, 15, 14)) return i;
        }
        return -1;
    }

    private void renderOutliner(GuiGraphics gui, int mx, int my, WorkbenchSidebarLayout layout) {
        int x = layout.x, w = layout.w, y = layout.outlinerHeader;
        gui.fill(x + 1, y - 1, x + w, y, BB_BORDER);
        gui.fill(x + 1, y, x + w, y + 16, BB_BACK);
        gui.fill(x + 1, y + 15, x + w, y + 16, BB_BORDER);
        AquaTheme.drawText(gui, this.font, "大纲", x + 6, y + 3.5f, BB_TEXT_STRONG);

        int hovered = actionAt(layout, mx, my);
        for (int i = 0; i < OUTLINER_ACTIONS.length; i++) {
            int ax = outlinerActionX(layout, i);
            if (hovered == i) {
                gui.fill(ax, y + 1, ax + 15, y + 15, i == 6 ? 0xFFFCE4E4 : BB_SELECTED_HOV);
                drawBorder(gui, ax, y + 1, 15, 14, BB_BORDER);
                hoverTooltip = OUTLINER_ACTIONS[i].tooltip();
            }
            drawIcon(gui, OUTLINER_ACTION_ICONS[i][0], OUTLINER_ACTION_ICONS[i][1], ax + 2, y + 2, 11);
        }
        Outline outline = layout.outline(state);
        int outlinerTopY = outline.top(), outlinerBottomY = outline.bottom();
        if (outlinerTopY >= outlinerBottomY) return;
        List<OutlinerRow> rows = state.outlinerRows();
        int rowH = ModelWorkbenchEditorState.ROW_H;
        int outlinerScroll = state.outlinerScroll();
        int listRight = outline.right();

        boolean draggingOutliner = state.isOutlinerDragActive();
        OutlinerRow draggedRow = draggingOutliner ? state.draggedOutlinerRow() : null;
        OutlinerDropTarget dropTarget = draggingOutliner ? state.outlinerDropTarget() : null;

        // GuiGraphics.enableScissor operates in raw Minecraft screen GUI coordinates (unscaled by pose())
        gui.enableScissor(
                (int) Math.floor((x + 1) * this.uiScale),
                (int) Math.floor(outlinerTopY * this.uiScale),
                (int) Math.ceil((x + w) * this.uiScale),
                (int) Math.ceil(outlinerBottomY * this.uiScale));
        try {
            int ry = outlinerTopY;
            for (int i = outlinerScroll; i < rows.size() && ry < outlinerBottomY; i++, ry += rowH) {
                var row = rows.get(i);
                boolean dragging = draggedRow != null && row.id().equals(draggedRow.id())
                        && row.isCollisionBox() == draggedRow.isCollisionBox();
                boolean dropInto = dropTarget != null && dropTarget.placement() == OutlinerDropPlacement.INTO_GROUP
                        && dropTarget.visualRowIndex() == i;
                renderOutlinerRow(gui, outline, row, ry, dragging, dropInto,
                        !draggingOutliner && hit(mx, my, x + 1, ry, listRight - x - 1, rowH) ? mx : -1);
            }
            // Draw crisp horizontal insertion bar for outliner drag-and-drop
            if (dropTarget != null && dropTarget.placement() != OutlinerDropPlacement.INTO_GROUP
                    && dropTarget.placement() != OutlinerDropPlacement.NONE) {
                int lineY;
                if (dropTarget.placement() == OutlinerDropPlacement.BEFORE_ROW) {
                    lineY = outlinerTopY + (dropTarget.visualRowIndex() - outlinerScroll) * rowH;
                } else if (dropTarget.placement() == OutlinerDropPlacement.AFTER_ROW) {
                    lineY = outlinerTopY + (dropTarget.visualRowIndex() - outlinerScroll + 1) * rowH;
                } else {
                    lineY = outlinerTopY + (rows.size() - outlinerScroll) * rowH;
                }
                lineY = Math.max(outlinerTopY + 1, Math.min(outlinerBottomY - 2, lineY));
                int lineStartX = outline.arrowX(dropTarget.targetDepth()) + 1;
                gui.fill(lineStartX, lineY - 1, listRight - 1, lineY + 1, BB_ACCENT);
                gui.fill(lineStartX - 2, lineY - 2, lineStartX + 2, lineY + 2, BB_ACCENT_DARK);
                if (dropTarget.placement() == OutlinerDropPlacement.TO_ROOT_END
                        && draggedRow != null && !draggedRow.isTopLevel()) {
                    int hintY = Math.min(outlinerBottomY - 13, lineY + 4);
                    AquaTheme.drawText(gui, this.font, "松开以移出到顶层", lineStartX + 2, hintY, BB_ACCENT_DARK);
                }
            }
        } finally {
            gui.disableScissor();
        }

        if (outline.scrolling()) {
            int trackTopY = outline.trackY(), trackH = outline.trackHeight();
            int[] thumb = state.computeOutlinerScrollbarThumb(trackTopY, trackH);
            if (thumb != null) {
                drawWidgetNineSlice(gui, x + w - 7, trackTopY, 5, trackH, W_SLIDER_TRACK);
                boolean sbDragging = state.dragKind() == DragKind.OUTLINER_SCROLLBAR;
                boolean sbHov = hit(mx, my, x + w - 9, thumb[0], 9, thumb[1]);
                drawWidgetNineSlice(gui, x + w - 7, thumb[0], 5, thumb[1],
                        sbDragging ? W_BTN_ACTIVE_CYAN : (sbHov ? W_BTN_ACTIVE_BLUE : W_BTN_DIMMED));
            }
        }

        if (rows.isEmpty()) {
            AquaTheme.drawTextCentered(gui, this.font, "点击右下角「导入模型」开始",
                    x + w / 2, outlinerTopY + 14, BB_TEXT_SUBTLE);
        }
    }

    private void renderOutlinerRow(GuiGraphics gui, Outline view, OutlinerRow row, int ry,
                                   boolean dragged, boolean dropInto, int mouseX) {
        int x = view.x(), listRight = view.right(), rowH = ModelWorkbenchEditorState.ROW_H;
        boolean selected = state.isOutlinerRowSelected(row);
        boolean hovered = mouseX >= 0;
        if (dropInto) {
            gui.fill(x + 1, ry, listRight, ry + rowH, 0x383E88F5);
            drawBorder(gui, x + 2, ry, Math.max(4, listRight - x - 3), rowH, BB_ACCENT);
        } else if (dragged) {
            gui.fill(x + 1, ry, listRight, ry + rowH, 0xFFF2F6FC);
            gui.fill(x + 1, ry, x + 3, ry + rowH, 0x803E88F5);
        } else if (selected) {
            gui.fill(x + 1, ry, listRight, ry + rowH, BB_ROW_ACTIVE);
            gui.fill(x + 1, ry, x + 3, ry + rowH,
                    row.isCouplerPivot() ? BB_ANCHOR_PURPLE : (row.isVirtualHandle() ? BB_DOOR_CYAN : BB_ACCENT));
        } else if (hovered) {
            gui.fill(x + 1, ry, listRight, ry + rowH, BB_SELECTED_HOV);
        }

        float alpha = dragged ? 0.45f : 1.0f;
        int labelX = drawRowIcons(gui, row, view.arrowX(row.depth()), ry, selected, hovered, alpha);
        int color = dragged ? 0xFF8C96A8 : !row.visible() ? 0xFFA2A6AE : selected ? BB_TEXT_STRONG : BB_TEXT;
        drawRowLabel(gui, row, labelX, ry, view.labelEnd(row), color);
        if (!row.isVirtualHandle()) {
            drawRowControls(gui, view, row, ry, alpha, hovered, view.action(row, mouseX));
        }
    }

    private int drawRowIcons(GuiGraphics gui, OutlinerRow row, int indent, int ry, boolean sel,
                             boolean hov, float rowAlpha) {
        if (row.hasChildren()) {
            boolean collapsed = state.isGroupCollapsed(row.id());
            drawIcon(gui, collapsed ? 1 : 0, 3, indent, ry + 3, 9);
        }
        indent += 10;

        if (row.isDoorHinge()) {
            drawIconTinted(gui, 6, 0, indent, ry + 2, 11,
                    sel ? 0.08f : 0.85f,
                    sel ? 0.58f : 0.55f,
                    sel ? 0.69f : 0.11f, rowAlpha);
            if (hov) hoverTooltip = "折页门轴（点击后拖动3D移动轴或输入坐标调整门轴位置）";
        } else if (row.isCouplerPivot()) {
            drawIconTinted(gui, 6, 0, indent, ry + 2, 11,
                    sel ? 0.68f : 0.55f, 0.22f, sel ? 0.88f : 0.75f, rowAlpha);
            if (hov) hoverTooltip = "车钩旋转轴心（拖动3D移动轴或输入坐标）";
        } else if (row.isCouplerContact()) {
            drawIconTinted(gui, 7, 0, indent, ry + 2, 11,
                    0.08f, sel ? 0.72f : 0.58f, sel ? 0.85f : 0.69f, rowAlpha);
            if (hov) hoverTooltip = "车钩连挂接触面（拖动3D移动轴或输入坐标）";
        } else if (row.isCollisionBox() && row.topType() == NodeType.DOOR) {
            drawWidgetIconTinted(gui, ICON_DOOR_INTERACT_U, ICON_ROW_V, indent, ry + 2, 11, 1f, 1f, 1f, rowAlpha);
            if (hov) hoverTooltip = "车门碰撞与交互箱（关门碰撞 / 开关门均可交互）";
        } else if (row.isCollisionBox()) drawIconTinted(gui, 3, 1, indent, ry + 2, 11, 1f, 1f, 1f, rowAlpha);
        else if (row.isGroup()) drawIconTinted(gui, 0, 1, indent, ry + 2, 11, 1f, 1f, 1f, rowAlpha);
        else if (row.isCube()) drawIconTinted(gui, 2, 1, indent, ry + 2, 11, 1f, 1f, 1f, rowAlpha);
        else drawIconTinted(gui, 1, 1, indent, ry + 2, 11, 1f, 1f, 1f, rowAlpha);
        indent += 13;

        if (row.isTopLevel() && row.topType() == NodeType.DOOR) {
            drawIconTinted(gui, 7, 1, indent, ry + 2, 11, 1f, 1f, 1f, rowAlpha);
            indent += 13;
        } else if (row.isTopLevel() && row.topType() == NodeType.COUPLER) {
            drawIconTinted(gui, 6, 0, indent, ry + 2, 11, 0.55f, 0.22f, 0.75f, rowAlpha);
            indent += 13;
        }
        if (row.isTopLevel() && row.isGroup()) {
            Node rn = state.findNode(row.id());
            if (rn != null && rn.anchorTag().enabled()) {
                gui.fill(indent, ry + 2, indent + 12, ry + 13, BB_ANCHOR_PURPLE);
                drawWhiteButtonTextCentered(gui, "基", indent + 6, ry + 3f);
                indent += 14;
            }
        }
        return indent;
    }

    private void drawRowLabel(GuiGraphics gui, OutlinerRow row, int x, int y, int end, int color) {
        boolean renaming = row.id().equals(state.renamingId());
        if (renaming) {
            int height = ModelWorkbenchEditorState.ROW_H;
            gui.fill(x - 2, y + 1, end - 2, y + height - 1, BB_UI);
            drawBorder(gui, x - 2, y + 1, end - x, height - 2, BB_ACCENT);
            color = BB_TEXT_STRONG;
        } else if (!row.isCollisionBox() && !row.isVirtualHandle()) {
            if (row.lampMode() != LampMode.OFF) {
                end = drawRowBadge(gui, "灯", x, y, end, W_BTN_HOVER, BB_COLLIDER_ORG);
            }
            RenderLayer layer = row.renderLayer();
            if (layer != RenderLayer.AUTO) {
                int textColor = switch (layer) {
                    case GLASS -> BB_DOOR_CYAN;
                    case CUTOUT -> BB_ACCENT_DARK;
                    default -> BB_TEXT_SUBTLE;
                };
                WidgetPatch badge = layer == RenderLayer.GLASS ? W_BTN_KEYFRAME_ACTIVE : W_BTN_HOVER;
                end = drawRowBadge(gui, layer.label(), x, y, end, badge, textColor);
            }
        }
        String label = renaming ? state.renameText() + "|" : row.label();
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, label, end - x - 3), x, y + 3f, color);
    }

    private int drawRowBadge(GuiGraphics gui, String text, int start, int y, int end, WidgetPatch badge, int color) {
        int width = AquaTheme.textWidth(font, text) + 6;
        int x = end - width - 2;
        if (x - start < 21) return end;
        drawWidgetNineSlice(gui, x, y + 2, width, 11, badge);
        AquaTheme.drawTextCentered(gui, font, text, x + width / 2, y + 3.5f, color);
        return x;
    }

    private void drawRowControls(GuiGraphics gui, Outline view, OutlinerRow row, int ry,
                                 float rowAlpha, boolean hovered, RowAction action) {
        if (!row.isCollisionBox() && (row.locked() || hovered)) {
            boolean lockHover = action == RowAction.LOCK;
            float alpha = (row.locked() ? 1.0f : lockHover ? 0.75f : 0.28f) * rowAlpha;
            drawIconTinted(gui, 6, 1, view.lockX() + 1, ry + 2, 11, 1f, 1f, 1f, alpha);
            if (lockHover) hoverTooltip = row.locked() ? "解锁" : "锁定";
        }
        drawIconTinted(gui, row.visible() ? 4 : 5, 1, view.eyeX() + 1, ry + 2, 11, 1f, 1f, 1f, rowAlpha);
        if (action == RowAction.VISIBILITY) hoverTooltip = row.visible() ? "隐藏" : "显示";
    }

    private void renderFooter(GuiGraphics gui, int mx, int my, WorkbenchSidebarLayout layout, int uiH) {
        var footer = layout.footer;
        int x = layout.x, w = layout.w, fy = footer.y();
        gui.fill(x + 1, fy - 1, x + w, fy, BB_BORDER);
        gui.fill(x + 1, fy, x + w, uiH, BB_BACK);

        int pad = 5, impW = footer.importWidth(), texX = footer.textureX(), texW = footer.textureWidth();
        int r1y = fy + 3;
        boolean impHov = hit(mx, my, x + pad, r1y, impW, 16);
        gui.fill(x + pad, r1y, x + pad + impW, r1y + 16, impHov ? BB_ACCENT_DARK : BB_ACCENT);
        drawBorder(gui, x + pad, r1y, impW, 16, 0xFF347AE0);
        String impLbl = fileDialogBusy ? "导入中..." : "导入模型";
        int impContentW = 13 + AquaTheme.textWidth(this.font, impLbl);
        int impIx = x + pad + (impW - impContentW) / 2;
        drawIcon(gui, 0, 2, impIx, r1y + 2, 11);
        drawWhiteButtonText(gui, impLbl, impIx + 14, r1y + 3.5f);
        if (impHov) hoverTooltip = "导入 .bbmodel / .obj / .json / .glb / .gltf";

        boolean texHov = hit(mx, my, texX, r1y, texW, 16);
        gui.fill(texX, r1y, texX + texW, r1y + 16, texHov ? BB_BUTTON_HOV : BB_UI);
        drawBorder(gui, texX, r1y, texW, 16, BB_BORDER);
        int texContentW = 13 + AquaTheme.textWidth(this.font, "贴图");
        int texIx = texX + (texW - texContentW) / 2;
        drawIcon(gui, 1, 2, texIx, r1y + 2, 11);
        AquaTheme.drawText(gui, this.font, "贴图", texIx + 13, r1y + 3.5f, BB_TEXT);
        if (texHov) hoverTooltip = "为选中模型或组更换 PNG/JPG 贴图";

        int r2y = fy + 22;
        int halfW = footer.halfWidth();
        boolean saveHov = hit(mx, my, x + pad, r2y, halfW, 15);
        gui.fill(x + pad, r2y, x + pad + halfW, r2y + 15, saveHov ? 0xFF288E51 : BB_SAVE_GREEN);
        int saveContentW = 13 + AquaTheme.textWidth(this.font, "保存");
        int saveIx = x + pad + (halfW - saveContentW) / 2;
        drawIcon(gui, 3, 3, saveIx, r2y + 2, 11);
        drawWhiteButtonText(gui, "保存", saveIx + 13, r2y + 3f);

        int closeX = x + pad + halfW + 4;
        boolean closeHov = hit(mx, my, closeX, r2y, halfW, 15);
        gui.fill(closeX, r2y, closeX + halfW, r2y + 15, closeHov ? BB_BUTTON_HOV : BB_UI);
        drawBorder(gui, closeX, r2y, halfW, 15, BB_BORDER);
        AquaTheme.drawTextCentered(gui, this.font, "关闭", closeX + halfW / 2, r2y + 3f, BB_TEXT);
    }

    private void renderSidebarGrip(GuiGraphics gui, int x, int uiH, boolean resizeHandleActive) {
        int gripCy = uiH / 2;
        if (resizeHandleActive) {
            gui.fill(x - 1, 0, x + 2, uiH, BB_ACCENT);
            gui.fill(x - 2, gripCy - 14, x + 3, gripCy + 14, BB_ACCENT);
            gui.fill(x, gripCy - 8, x + 1, gripCy + 8, 0xFFFFFFFF);
            if (state.dragKind() == DragKind.NONE) {
                hoverTooltip = "拖拽调整侧栏宽度 (双击重置)";
            }
        } else {
            // Subtle vertical grip dots indicating the left sidebar border is draggable
            for (int d = -6; d <= 6; d += 4) {
                gui.fill(x - 1, gripCy + d, x + 1, gripCy + d + 2, 0xFFA4AAB4);
            }
        }
    }

    private void renderOutlinerDragGhost(GuiGraphics gui, int mx, int my, int uiW, int uiH) {
        OutlinerRow dragged = state.draggedOutlinerRow();
        if (dragged == null) return;
        OutlinerDropTarget target = state.outlinerDropTarget();
        String suffix = "";
        if (target != null) {
            if (target.collisionBoxMove()) {
                Node dst = state.findNode(target.targetParentId());
                suffix = dst != null ? ("  → " + dst.name()) : "";
            } else if (target.placement() == OutlinerDropPlacement.INTO_GROUP) {
                Node dst = state.findNode(target.targetParentId());
                suffix = dst != null ? ("  → 放入 " + dst.name()) : "  → 放入文件夹";
            } else if (target.targetParentId() == null && !dragged.isTopLevel()) {
                suffix = "  → 移出到顶层";
            } else if (target.targetParentId() != null) {
                String oldParent = state.findParentId(dragged.id());
                if (!target.targetParentId().equals(oldParent)) {
                    Node dst = state.findNode(target.targetParentId());
                    suffix = dst != null ? ("  → 放入 " + dst.name()) : "";
                }
            }
        }
        String label = AquaTheme.trimText(this.font, dragged.label(), 110);
        String suffixTrim = suffix.isEmpty() ? "" : AquaTheme.trimText(this.font, suffix, 90);
        int labelW = AquaTheme.textWidth(this.font, label);
        int suffixW = suffixTrim.isEmpty() ? 0 : AquaTheme.textWidth(this.font, suffixTrim);
        int cardW = 19 + labelW + suffixW + 6;
        int cardH = 16;
        int gx = Math.max(4, Math.min(uiW - cardW - 4, mx + 10));
        int gy = Math.max(4, Math.min(uiH - cardH - 4, my - 8));

        gui.fill(gx + 1, gy + 2, gx + cardW + 1, gy + cardH + 2, 0x30000000);
        gui.fill(gx, gy, gx + cardW, gy + cardH, 0xF5FFFFFF);
        drawBorder(gui, gx, gy, cardW, cardH, target != null ? BB_ACCENT : BB_BORDER);
        if (dragged.isCollisionBox() && dragged.topType() == NodeType.DOOR) {
            drawWidgetIcon(gui, ICON_DOOR_INTERACT_U, ICON_ROW_V, gx + 4, gy + 2, 11);
        } else if (dragged.isCollisionBox()) drawIcon(gui, 3, 1, gx + 4, gy + 2, 11);
        else if (dragged.isGroup()) drawIcon(gui, 0, 1, gx + 4, gy + 2, 11);
        else if (dragged.isCube()) drawIcon(gui, 2, 1, gx + 4, gy + 2, 11);
        else drawIcon(gui, 1, 1, gx + 4, gy + 2, 11);
        AquaTheme.drawText(gui, this.font, label, gx + 17, gy + 3.5f, BB_TEXT_STRONG);
        if (!suffixTrim.isEmpty()) {
            AquaTheme.drawText(gui, this.font, suffixTrim, gx + 17 + labelW, gy + 3.5f, BB_ACCENT_DARK);
        }
    }

    private void renderNumericBox(GuiGraphics gui, int mx, int my, int x, int y, int w, int h,
                                  int fieldId, float val, int axisColor) {
        boolean focused = (state.activeFieldId() == fieldId);
        boolean hov = hit(mx, my, x, y, w, h);
        gui.fill(x, y, x + w, y + h, focused ? 0xFFF3F8FF : BB_UI);
        drawBorder(gui, x, y, w, h, focused ? BB_ACCENT : (hov ? 0xFFA5ABB5 : BB_BORDER));
        gui.fill(x + 1, y + 1, x + 3, y + h - 1, axisColor);
        String txt = focused ? (state.fieldText() + "|") : ModelWorkbenchEditorState.formatNum(val);
        AquaTheme.drawText(gui, this.font, AquaTheme.trimText(this.font, txt, w - 6), x + 5, y + 3f, BB_TEXT_STRONG);
    }

    // ==================== Mouse & Keyboard Input ====================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        this.uiScale = computeUiScale();
        int uiW = uiWidth();
        int uiH = uiHeight();
        state.updateLayoutMetrics(uiW, uiH);
        double uiMx = toUiX(mouseX);
        double uiMy = toUiY(mouseY);

        if (state.isCloseConfirmOpen()) {
            if (button == 0) {
                handleCloseConfirmClick(uiMx, uiMy, uiW, uiH);
            }
            return true;
        }
        if (state.isOutlinerContextMenuOpen()) {
            int cmx = contextMenuX(uiW);
            int cmy = contextMenuY(uiH);
            int ix = cmx + CTX_ITEM_PAD;
            int iy = cmy + CTX_ITEM_PAD;
            int iw = CTX_MENU_W - CTX_ITEM_PAD * 2;
            int ih = CTX_MENU_H - CTX_ITEM_PAD * 2;
            if (button == 0 && hit(uiMx, uiMy, ix, iy, iw, ih)) {
                if (state.canMoveContextTargetToRoot()) {
                    state.moveContextTargetToRoot();
                } else {
                    state.dismissOutlinerContextMenu();
                }
                return true;
            }
            state.dismissOutlinerContextMenu();
            if (button == 1 && uiMx >= state.layoutMetrics().sidebarX()) {
                return handleSidebarClick(uiMx, uiMy, button, uiH, false);
            }
            return true;
        }

        if (state.tryOutlinerRenameAt(uiMx, uiMy, button == 0 && !hasControlDown() && !hasShiftDown())) return true;
        state.beginPointerAt(uiMx, uiMy);
        if (state.activeFieldId() != -1) state.commitActiveField();
        if (state.isRenaming()) state.commitRename();
        boolean wasEditingCoupler = (editingCouplerRootId != null);
        if (wasEditingCoupler) commitCouplerIdEdit();

        if (button == 0 && handleFloatingToolClick(uiMx, uiMy)) return true;

        LayoutMetrics m = state.layoutMetrics();
        if (button == 0 && state.isOnSidebarResizeHandle(uiMx, uiMy)) {
            state.beginSidebarResizeDrag(uiMx, uiMy);
            return true;
        }
        if (uiMx >= m.sidebarX()) return handleSidebarClick(uiMx, uiMy, button, uiH, wasEditingCoupler);

        int px = m.ballCx() - 18, py = m.ballCy() + m.ballRadius() + 3;
        if (button == 0 && hit(uiMx, uiMy, px, py, 36, 12)) {
            state.toggleOrthoLikeFov();
            return true;
        }
        if (button == 0 && state.isInOrientationBall(uiMx, uiMy)) {
            if (state.tryClickOrientationBallAxis(uiMx, uiMy)) return true;
            state.beginBallOrbitDrag(uiMx, uiMy);
            return true;
        }

        if (button == 0) {
            int axis = SESSION.gizmoEngine().pickGizmoAxis(
                    uiMx, uiMy, uiW, uiH,
                    state.activeGizmoWorldOrigin(CustomClientAssetCache::meshForHash),
                    state.activeGizmoBasis(),
                    state.activeGizmoToolMode());
            if (axis != ModelWorkbenchGizmoEngine.AXIS_NONE) {
                state.beginGizmoDrag(uiMx, uiMy, axis, CustomClientAssetCache::meshForHash);
                return true;
            }
            state.beginOrbitDrag(uiMx, uiMy);
            return true;
        } else if (button == 1 || button == 2) {
            state.beginPanDrag(uiMx, uiMy);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        if (state.isCloseConfirmOpen()) return true;
        double uiMx = toUiX(mouseX);
        double uiMy = toUiY(mouseY);
        if (state.handleMouseDragged(uiMx, uiMy, hasControlDown(), hasShiftDown(),
                SESSION.gizmoEngine(), CustomClientAssetCache::meshForHash,
                0, 0, uiWidth(), uiHeight(), true)) {
            if (state.dragKind() == DragKind.SIDEBAR_RESIZE) {
                rememberedSidebarW = state.customSidebarWidth();
            }
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (state.isCloseConfirmOpen()) return true;
        boolean wasResize = state.dragKind() == DragKind.SIDEBAR_RESIZE;
        double uiMx = toUiX(mouseX);
        double uiMy = toUiY(mouseY);
        state.handleMouseReleased(uiMx, uiMy, button, hasControlDown(), hasShiftDown(),
                SESSION.gizmoEngine(), CustomClientAssetCache::meshForHash,
                0, 0, uiWidth(), uiHeight(), true);
        if (wasResize) {
            rememberedSidebarW = state.customSidebarWidth();
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (state.isCloseConfirmOpen()) return true;
        if (state.isOutlinerContextMenuOpen()) {
            state.dismissOutlinerContextMenu();
        }
        double uiMx = toUiX(mouseX);
        double uiMy = toUiY(mouseY);
        LayoutMetrics m = state.layoutMetrics();
        if (uiMx >= m.sidebarX()) {
            if (uiMy >= m.outlinerTopY() && uiMy < m.outlinerBottomY()) {
                state.scrollOutliner(scrollY);
                state.refreshOutlinerDropTarget();
            }
            return true;
        }
        state.zoomByScroll(scrollY);
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (state.isCloseConfirmOpen()) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                state.dismissCloseConfirm();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                saveAndClose();
                return true;
            }
            return true;
        }
        if (state.isOutlinerContextMenuOpen()) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                state.dismissOutlinerContextMenu();
                return true;
            }
            state.dismissOutlinerContextMenu();
        }
        if (editingCouplerRootId != null) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                commitCouplerIdEdit();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                editingCouplerRootId = null;
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE) {
                if (!couplerIdText.isEmpty()) {
                    couplerIdText = couplerIdText.substring(0, couplerIdText.length() - 1);
                }
                return true;
            }
            return true;
        }
        if (state.isRenaming()) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) { state.commitRename(); return true; }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) { state.cancelRename(); return true; }
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE) { state.backspaceRename(); return true; }
            return true;
        }
        if (state.activeFieldId() != -1) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) { state.commitActiveField(); return true; }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) { state.cancelActiveField(); return true; }
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE) { state.backspaceField(); return true; }
            return true;
        }

        boolean ctrl = hasControlDown();
        if (ctrl && keyCode == GLFW.GLFW_KEY_Z) { state.undo(); return true; }
        if (ctrl && keyCode == GLFW.GLFW_KEY_Y) { state.redo(); return true; }
        if (ctrl && keyCode == GLFW.GLFW_KEY_D) { state.duplicateSelected(); return true; }
        if (ctrl && keyCode == GLFW.GLFW_KEY_S) { saveAndClose(); return true; }

        if (keyCode == GLFW.GLFW_KEY_V) { state.setToolMode(ToolMode.MOVE); return true; }
        if (keyCode == GLFW.GLFW_KEY_R) { state.setToolMode(ToolMode.ROTATE); return true; }
        if (keyCode == GLFW.GLFW_KEY_S) { state.setToolMode(ToolMode.SCALE); return true; }
        if (keyCode == GLFW.GLFW_KEY_G) { state.toggleTransformSpace(); return true; }
        if (keyCode == GLFW.GLFW_KEY_F) { state.focusOnSelected(CustomClientAssetCache::meshForHash); return true; }
        if (keyCode == GLFW.GLFW_KEY_DELETE || keyCode == GLFW.GLFW_KEY_BACKSPACE) { state.deleteSelected(); return true; }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) { state.openCloseConfirm(); return true; }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char ch, int modifiers) {
        if (state.isCloseConfirmOpen()) return true;
        if (editingCouplerRootId != null) {
            if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9')
                    || ch == '_' || ch == '-' || ch == ':' || ch == '/' || ch == '.') {
                if (couplerIdText.length() < 48) {
                    couplerIdText += Character.toLowerCase(ch);
                }
            }
            return true;
        }
        if (state.appendRenameChar(ch)) return true;
        if (state.appendFieldChar(ch)) return true;
        return super.charTyped(ch, modifiers);
    }

    // ==================== Door Preset & Keyframe Row Layout Helpers ====================

    private static int kfSwitchX(int x) {
        return x + 30 + KF_TIME_W + 3;
    }

    private static int kfDoneW(int x, int w) {
        int availW = Math.max(40, (x + w - 5) - kfSwitchX(x));
        return Math.max(26, (availW - 2) * 2 / 5);
    }

    private static int kfSwitchW(int x, int w) {
        int availW = Math.max(40, (x + w - 5) - kfSwitchX(x));
        return Math.max(26, availW - 2 - kfDoneW(x, w));
    }

    private static int doorModePillX(int x, int w, int index) {
        int rowX = x + 5;
        int rowW = w - 10;
        int baseW = (rowW - 4) / 3;
        return rowX + index * (baseW + 2);
    }

    private static int doorModePillW(int w, int index) {
        int rowW = w - 10;
        int baseW = (rowW - 4) / 3;
        return index == 2 ? (rowW - (baseW + 2) * 2) : baseW;
    }

    private boolean renderChoice(GuiGraphics gui, int mx, int my, WorkbenchSidebarLayout.Buttons buttons,
                                 int index, int y, String label, WidgetPatch active, boolean dimmed) {
        int bx = buttons.x(index), bw = buttons.width(index);
        boolean hover = hit(mx, my, bx, y, bw, 14);
        if (active != null) {
            drawWidgetNineSlice(gui, bx, y, bw, 14, active);
            drawWhiteButtonTextCentered(gui, label, bx + bw / 2, y + 3f);
        } else {
            drawWidgetNineSlice(gui, bx, y, bw, 14, hover ? W_BTN_HOVER : dimmed ? W_BTN_DIMMED : W_BTN_NORMAL);
            AquaTheme.drawTextCentered(gui, font, label, bx + bw / 2, y + 3f, dimmed ? 0xFFA2A6AE : BB_TEXT);
        }
        return hover;
    }

    private void renderNodeLayerRow(GuiGraphics gui, int mx, int my, WorkbenchSidebarLayout layout, int y) {
        AquaTheme.drawText(gui, font, "材质", layout.x + 5, y + 3f, BB_TEXT_SUBTLE);
        var buttons = layout.choices(RENDER_LAYERS.length);
        for (int i = 0; i < RENDER_LAYERS.length; i++) {
            RenderLayer rl = RENDER_LAYERS[i];
            WidgetPatch active = rl == RenderLayer.GLASS ? W_BTN_ACTIVE_CYAN : W_BTN_ACTIVE_BLUE;
            if (renderChoice(gui, mx, my, buttons, i, y, rl.label(),
                    rl == layout.selected.renderLayer() ? active : null, false)) {
                hoverTooltip = switch (rl) {
                    case AUTO -> "默认材质层：按模型自身材质自动选择渲染通道（组内子部件默认继承）";
                    case OPAQUE -> "不透明面通道：强制按和谐渲染器不透明面渲染（对组标记将作用于组内所有部件）";
                    case CUTOUT -> "透明镂空通道：强制按和谐渲染器透明面渲染（对组标记将作用于组内所有部件）";
                    case GLASS -> "玻璃半透明通道：标记为玻璃，使用和谐渲染器半透明面双面渲染（对组标记将作用于组内所有部件）";
                };
            }
        }
    }

    private static String compactLampLabel(LampMode mode) {
        return mode == LampMode.HEADLIGHT ? "前灯" : mode.label();
    }

    private void renderNodeLampRow(GuiGraphics gui, int mx, int my, WorkbenchSidebarLayout layout, int y) {
        AquaTheme.drawText(gui, font, "车灯", layout.x + 5, y + 3f, BB_TEXT_SUBTLE);
        var buttons = layout.choices(LAMP_MODES.length);
        for (int i = 0; i < LAMP_MODES.length; i++) {
            LampMode lm = LAMP_MODES[i];
            WidgetPatch patch = switch (lm) {
                case OFF -> W_BTN_ACTIVE_BLUE;
                case TAILLIGHT -> W_BTN_AXIS_X;
                default -> W_BTN_ACTIVE_CYAN;
            };
            if (renderChoice(gui, mx, my, buttons, i, y, compactLampLabel(lm),
                    lm == layout.selected.lampSpec().mode() ? patch : null, false)) {
                hoverTooltip = switch (lm) {
                    case OFF -> "关闭车灯自发光";
                    case ALWAYS -> "常亮车灯：始终按发光通道渲染（对组标记作用于组内所有部件）";
                    case HEADLIGHT -> "前照灯：列车向前/当前端行驶时亮起";
                    case TAILLIGHT -> "尾灯：列车尾部/反向端亮起红色提示";
                };
            }
        }
    }

    private void commitCouplerIdEdit() {
        String rootId = editingCouplerRootId;
        editingCouplerRootId = null;
        if (rootId == null) return;
        String trimmed = couplerIdText == null ? "" : couplerIdText.trim();
        if (!trimmed.isEmpty()) {
            state.setCouplerModelId(rootId, trimmed);
        }
    }

    private static int kfStartBtnW(int w) {
        int areaW = Math.max(40, w - 52);
        return (areaW - 2) / 2;
    }

    private static int kfEndBtnW(int w) {
        int areaW = Math.max(40, w - 52);
        return areaW - 2 - (areaW - 2) / 2;
    }

    private static WidgetPatch doorAxisWidget(DoorDirection dir) {
        return switch (dir.axisIndex()) {
            case 0 -> W_BTN_AXIS_X;
            case 1 -> W_BTN_AXIS_Y;
            default -> W_BTN_AXIS_Z;
        };
    }

    private void renderDoorDirectionRow(GuiGraphics gui, int mx, int my, WorkbenchSidebarLayout layout, int y,
                                       String label, DoorDirection activeDir, DoorDirection dimParallelTo,
                                       DoorMotionType mode, boolean isOutward) {
        AquaTheme.drawText(gui, font, label, layout.x + 5, y + 3f, BB_TEXT_SUBTLE);
        var buttons = layout.choices(DOOR_DIRECTIONS.length);
        for (int i = 0; i < DOOR_DIRECTIONS.length; i++) {
            DoorDirection dir = DOOR_DIRECTIONS[i];
            boolean active = (dir == activeDir);
            boolean parallelDim = !active && dimParallelTo != null && dir.isParallelTo(dimParallelTo);
            if (renderChoice(gui, mx, my, buttons, i, y, dir.label(), active ? doorAxisWidget(dir) : null, parallelDim)) {
                if (isOutward) {
                    hoverTooltip = "塞拉门外移 1 像素方向: " + dir.label();
                } else if (mode == DoorMotionType.PLUG) {
                    hoverTooltip = parallelDim
                            ? ("塞拉门平移方向: " + dir.label() + "（与外移同轴，点击将自动调整外移轴）")
                            : ("塞拉门平移滑开方向: " + dir.label());
                } else if (mode == DoorMotionType.FOLDING) {
                    hoverTooltip = "折页门绕 " + dir.label() + " 轴旋转 " + (dir.sign() > 0f ? "+90°" : "-90°");
                } else {
                    hoverTooltip = "滑动门平移方向: " + dir.label();
                }
            }
        }
    }

    private void renderAnchorOffsetRow(GuiGraphics gui, int mx, int my, WorkbenchSidebarLayout layout, int y) {
        for (int axis = 0; axis < 3; axis++) {
            var offset = layout.offset(axis);
            drawOffsetButton(gui, mx, my, offset.x(), y, "-");
            renderNumericBox(gui, mx, my, offset.valueX(), y, offset.valueWidth(), 14,
                    offset.field(), offset.value(), AXIS_COLORS[axis]);
            drawOffsetButton(gui, mx, my, offset.plusX(), y, "+");
        }
    }

    private void drawOffsetButton(GuiGraphics gui, int mx, int my, int x, int y, String label) {
        int w = Offset.BUTTON_WIDTH;
        boolean hover = hit(mx, my, x, y, w, 14);
        gui.fill(x, y, x + w, y + 14, hover ? BB_SELECTED_HOV : BB_BACK);
        drawBorder(gui, x, y, w, 14, BB_BORDER);
        AquaTheme.drawTextCentered(gui, font, label, x + w / 2, y + 3f, BB_TEXT_STRONG);
    }

    private void clickAnchorOffset(double mx, WorkbenchSidebarLayout layout) {
        for (int axis = 0; axis < 3; axis++) {
            var offset = layout.offset(axis);
            if (mx < offset.x() || mx >= offset.plusX() + Offset.BUTTON_WIDTH) continue;
            if (mx >= offset.valueX() && mx < offset.plusX()) {
                state.beginScrubField(offset.field(), offset.value());
            } else {
                int delta = mx < offset.valueX() ? -1 : 1;
                state.nudgeRootAnchorOffset(layout.anchorRoot.id(), axis == 0 ? delta : 0,
                        axis == 1 ? delta : 0, axis == 2 ? delta : 0);
            }
            return;
        }
    }

    private static String facingLabel(willow.train.hexie.base.spatial.model.Face f) {
        if (f == null) return "北";
        return switch (f) {
            case EAST -> "东";
            case SOUTH -> "南";
            case WEST -> "西";
            default -> "北";
        };
    }

    private boolean isInFloatingToolBar(double mx, double my) {
        return hit(mx, my, FLOAT_BAR_X, FLOAT_BAR_Y, FLOAT_BAR_W, FLOAT_BAR_H)
                || hit(mx, my, SPACE_BAR_X, SPACE_BAR_Y, SPACE_BAR_W, SPACE_BAR_H)
                || hit(mx, my, OPACITY_BAR_X, OPACITY_BAR_Y, OPACITY_BAR_W, OPACITY_BAR_H);
    }

    private boolean handleFloatingToolClick(double mx, double my) {
        int cx = FLOAT_BAR_X + 3;
        for (int i = 0; i < FLOATING_TOOLS.length; i++) {
            if (i == 3 || i == 5) cx += 4;
            if (hit(mx, my, cx, FLOAT_BAR_Y + 2, FLOAT_BTN, FLOAT_BTN)) {
                state.executeFloatingTool(FLOATING_TOOLS[i]);
                return true;
            }
            cx += FLOAT_BTN + FLOAT_GAP;
        }
        if (hit(mx, my, SPACE_BAR_X, SPACE_BAR_Y, SPACE_BAR_W, SPACE_BAR_H)) {
            state.toggleTransformSpace();
            return true;
        }
        if (hit(mx, my, OPACITY_BAR_X, OPACITY_BAR_Y, OPACITY_BAR_W, OPACITY_BAR_H)) {
            int sx = OPACITY_BAR_X + 27;
            int sw = 54;
            state.setOpacitySliderBounds(sx, sw);
            if (hit(mx, my, sx - 3, OPACITY_BAR_Y, sw + 6, OPACITY_BAR_H)) {
                state.beginOpacitySliderDrag(mx, my);
            }
            return true;
        }
        return false;
    }

    private boolean handleSidebarClick(double mx, double my, int button, int uiH, boolean wasEditingCoupler) {
        var layout = new WorkbenchSidebarLayout(state, uiH);
        if (button == 0) {
            if (my >= layout.footer.y()) {
                clickFooter(mx, my, layout);
                return true;
            }
            for (var field : layout.fields) {
                if (my >= field.y() && my < field.y() + 14) {
                    clickVector(mx, my, layout, field);
                    return true;
                }
            }
            for (var row : layout.rows) {
                if (my >= row.y() && my < row.y() + 14) {
                    clickSidebarRow(mx, my, layout, row, wasEditingCoupler);
                    return true;
                }
            }
            int action = actionAt(layout, mx, my);
            if (action >= 0) {
                state.executeOutlinerAction(OUTLINER_ACTIONS[action], hasShiftDown(), CustomClientAssetCache::meshForHash);
                return true;
            }
        }
        return clickOutliner(mx, my, button, layout);
    }

    private void clickVector(double mx, double my, WorkbenchSidebarLayout layout, VectorField field) {
        for (int axis = 0; axis < 3; axis++) {
            if (hit(mx, my, layout.vectorX(axis), field.y(), layout.vectorWidth, 14)) {
                state.beginScrubField(field.field() + axis, field.value(axis));
                return;
            }
        }
    }

    private void clickSidebarRow(double mx, double my, WorkbenchSidebarLayout layout, Row row, boolean wasEditingCoupler) {
        int x = layout.x, w = layout.w, y = row.y();
        Node root = layout.root;
        switch (row.control()) {
            case EMPTY -> {}
            case HINGE_EDIT -> {
                if (hit(mx, my, x + 5, y, w - 10, 14)) state.exitDoorHingeEdit();
            }
            case COUPLER_EDIT -> {
                int swW = (w - 13) / 2;
                if (hit(mx, my, x + 5, y, swW, 14)) {
                    if (state.isEditingCouplerPivot()) state.selectCouplerContact(root.id());
                    else state.selectCouplerPivot(root.id());
                } else if (hit(mx, my, x + 8 + swW, y, w - 13 - swW, 14)) state.exitCouplerHandleEdit();
            }
            case KEYFRAME_EDIT -> {
                int switchX = kfSwitchX(x), switchW = kfSwitchW(x, w);
                var frames = root.doorKeyframes();
                if (hit(mx, my, x + 30, y, KF_TIME_W, 14)) {
                    state.beginScrubField(ModelWorkbenchEditorState.FIELD_KEYFRAME_TIME, frames.get(layout.keyframeIndex).time());
                } else if (hit(mx, my, switchX, y, switchW, 14)) {
                    state.editKeyframe(root.id(), layout.keyframeIndex == 0 ? frames.size() - 1 : 0);
                } else if (hit(mx, my, switchX + switchW + 2, y, kfDoneW(x, w), 14)) state.exitKeyframeEdit();
            }
            case LAYER -> {
                int index = layout.choices(RENDER_LAYERS.length).indexAt(mx);
                if (index >= 0) state.setNodeRenderLayer(layout.selected.id(), RENDER_LAYERS[index]);
            }
            case LAMP -> {
                int index = layout.choices(LAMP_MODES.length).indexAt(mx);
                if (index >= 0) state.setNodeLampMode(layout.selected.id(), LAMP_MODES[index]);
            }
            case GLASS, INTENSITY, TIMELINE -> clickSlider(mx, my, layout, row);
            case ROLE -> {
                for (int i = 0; i < ROOT_TYPES.length; i++) {
                    if (hit(mx, my, roleButtonX(x, w, i), y + 2, 29, 12)) {
                        state.setTopRootType(root.id(), ROOT_TYPES[i], CustomClientAssetCache::meshForHash);
                        return;
                    }
                }
            }
            case MOTION -> {
                for (int i = 0; i < DOOR_MOTION_TYPES.length; i++) {
                    if (hit(mx, my, doorModePillX(x, w, i), y, doorModePillW(w, i), 14)) {
                        state.setDoorMotionType(root.id(), DOOR_MOTION_TYPES[i], CustomClientAssetCache::meshForHash);
                        return;
                    }
                }
            }
            case OUTWARD, DIRECTION -> {
                int index = layout.choices(DOOR_DIRECTIONS.length).indexAt(mx);
                if (index < 0) return;
                if (row.control() == Control.OUTWARD) state.setDoorOutwardDirection(root.id(), DOOR_DIRECTIONS[index]);
                else state.setDoorMoveDirection(root.id(), DOOR_DIRECTIONS[index]);
            }
            case HINGE -> {
                if (hit(mx, my, x + 5, y, w - 10, 14)) state.selectDoorHinge(root.id());
            }
            case KEYFRAMES -> {
                int startX = x + 5, startW = kfStartBtnW(w);
                if (hit(mx, my, startX, y, startW, 14)) state.selectStartKeyframe(root.id());
                else if (hit(mx, my, startX + startW + 2, y, kfEndBtnW(w), 14)) state.selectEndKeyframe(root.id());
                else if (hit(mx, my, x + w - 44, y, 22, 14)) state.addDoorKeyframe(root.id());
                else if (hit(mx, my, x + w - 20, y, 15, 14)) state.deleteSelectedDoorKeyframe(root.id());
            }
            case INTERMEDIATE -> intermediateFrames(null, mx, my, layout, y);
            case COUPLER_TYPE -> {
                if (wasEditingCoupler) return;
                int customX = x + w - 33;
                if (hit(mx, my, x + 5, y, Math.max(40, customX - x - 7), 14)) {
                    state.cycleCouplerModelId(root.id());
                } else if (hit(mx, my, customX, y, 28, 14)) {
                    editingCouplerRootId = root.id();
                    couplerIdText = state.couplerSpec(root.id()).couplerModelId();
                }
            }
            case COUPLER_HANDLES -> {
                if (hit(mx, my, doorModePillX(x, w, 0), y, doorModePillW(w, 0), 14)) state.cycleCouplerFacing(root.id());
                else if (hit(mx, my, doorModePillX(x, w, 1), y, doorModePillW(w, 1), 14)) state.selectCouplerPivot(root.id());
                else if (hit(mx, my, doorModePillX(x, w, 2), y, doorModePillW(w, 2), 14)) state.selectCouplerContact(root.id());
            }
            case ANCHOR -> {
                if (layout.anchorRoot != null && hit(mx, my, x + w - 52, y + 2, 46, 12)) {
                    state.toggleRootAnchorTag(layout.anchorRoot.id());
                }
            }
            case OFFSET -> clickAnchorOffset(mx, layout);
            case ANCHOR_PROPERTIES, ANCHOR_ORIENTATION -> {
                int index = layout.anchorButtons().indexAt(mx);
                if (index < 0) return;
                String id = layout.anchorRoot == null ? null : layout.anchorRoot.id();
                AnchorProperty property = ANCHOR_PROPERTIES[index];
                if (row.control() == Control.ANCHOR_PROPERTIES) state.toggleAnchorProperty(id, property);
                else if (layout.orientation.enabled(property)) state.cycleAnchorProperty(id, property);
            }
        }
    }

    private void clickSlider(double mx, double my, WorkbenchSidebarLayout layout, Row row) {
        int y = row.y();
        var bounds = layout.slider(row.control());
        int x = bounds.x(), w = bounds.width();
        boolean drag = hit(mx, my, x - 2, y, w + 4, 14);
        boolean numeric = hit(mx, my, bounds.valueX(), y, bounds.valueWidth(), 14);
        if (row.control() == Control.TIMELINE) {
            state.setDoorSliderBounds(x, y, w);
            if (hit(mx, my, layout.x + 5, y, 15, 14)) state.toggleDoorPreviewPlaying();
            else if (drag) state.beginDoorSliderDrag(mx, my);
            else if (numeric) state.beginScrubField(ModelWorkbenchEditorState.FIELD_DOOR_DURATION, layout.root.doorDurationTicks());
        } else if (row.control() == Control.GLASS) {
            state.setGlassOpacitySliderBounds(x, w);
            if (drag) state.beginGlassOpacitySliderDrag(mx, my);
            else if (numeric) state.beginScrubField(ModelWorkbenchEditorState.FIELD_GLASS_OPACITY, layout.selected.glassOpacity());
        } else {
            state.setLampIntensitySliderBounds(x, w);
            if (drag) state.beginLampIntensitySliderDrag(mx, my);
            else if (numeric) state.beginScrubField(ModelWorkbenchEditorState.FIELD_LAMP_INTENSITY, layout.selected.lampSpec().intensity());
        }
    }

    private void clickFooter(double mx, double my, WorkbenchSidebarLayout layout) {
        var footer = layout.footer;
        int x = layout.x + 5, y = footer.y() + 3;
        int halfW = footer.halfWidth();
        if (hit(mx, my, x, y, footer.importWidth(), 16)) openImportModelDialog();
        else if (hit(mx, my, footer.textureX(), y, footer.textureWidth(), 16)) openImportTextureDialog();
        else if (hit(mx, my, x, y + 19, halfW, 15)) saveAndClose();
        else if (hit(mx, my, x + halfW + 4, y + 19, halfW, 15)) {
            if (state.hasUnsavedChanges()) state.openCloseConfirm();
            else closeWithoutSaving();
        }
    }

    private boolean clickOutliner(double mx, double my, int button, WorkbenchSidebarLayout layout) {
        Outline outline = layout.outline(state);
        if (my < outline.top() || my >= outline.bottom()) return true;
        if (mx >= outline.right()) {
            if (button == 0 && outline.scrolling()) {
                state.beginOutlinerScrollbarDrag(my, outline.trackY(), outline.trackHeight());
            }
            return true;
        }
        int index = state.outlinerScroll() + (int) ((my - outline.top()) / ModelWorkbenchEditorState.ROW_H);
        var rows = state.outlinerRows();
        if (index >= rows.size()) return true;
        var row = rows.get(index);
        if (button == 0) {
            switch (outline.action(row, mx)) {
                case EXPAND -> state.toggleGroupCollapsed(row.id());
                case LOCK -> state.toggleNodeLocked(row.id());
                case VISIBILITY -> state.toggleRowVisibility(row);
                case SELECT -> state.pressOutlinerRow(row, mx, my, hasControlDown(), hasShiftDown());
            }
        } else if (row.isVirtualHandle() || row.isCollisionBox()) {
            state.dismissOutlinerContextMenu();
            if (row.isDoorHinge()) state.editDoorHinge(row.ownerRootId());
            else if (row.isCouplerPivot()) state.selectCouplerPivot(row.ownerRootId());
            else if (row.isCouplerContact()) state.selectCouplerContact(row.ownerRootId());
            else state.selectCollisionBox(row.ownerRootId(), row.id());
        } else if (button == 1) {
            state.openOutlinerContextMenu(row.id(), mx, my);
        } else {
            state.selectNode(row.id(), row.isTopLevel());
        }
        return true;
    }

    // ==================== External Import & Native File Dialogs ====================

    private void openImportModelDialog() {
        if (fileDialogBusy) return;
        fileDialogBusy = true;
        state.showToast("正在打开模型文件选择器...");
        Thread t = new Thread(() -> {
            try {
                String picked = pickFileNative(
                        "导入外部3D模型 (.bbmodel / .obj / .json / .glb / .gltf)",
                        new String[]{"*.bbmodel", "*.obj", "*.json", "*.glb", "*.gltf"},
                        "3D Models");
                if (picked == null || picked.isBlank()) {
                    Minecraft.getInstance().execute(() -> fileDialogBusy = false);
                    return;
                }
                ExternalModelImporter.ImportResult res = ExternalModelImporter.importFile(Path.of(picked));
                Minecraft.getInstance().execute(() -> {
                    fileDialogBusy = false;
                    if (!state.checkImportTarget(res) || !storeAndUploadBlobs(res.assetBlobs())) return;
                    state.applyImportedModel(res, CustomClientAssetCache::meshForHash);
                });
            } catch (Throwable ex) {
                Minecraft.getInstance().execute(() -> {
                    fileDialogBusy = false;
                    state.showToast("导入失败: " + ex.getMessage());
                });
            }
        }, "hexie-wb-import-model");
        t.setDaemon(true);
        t.start();
    }

    private void openImportTextureDialog() {
        Node sel = state.findNode(state.selectedNodeId());
        if (sel == null) {
            state.showToast("请先在右侧大纲选中一个模型或组");
            return;
        }
        if (fileDialogBusy) return;
        fileDialogBusy = true;
        state.showToast("正在打开贴图选择器...");
        String targetNodeId = sel.id();
        Thread t = new Thread(() -> {
            try {
                String picked = pickFileNative(
                        "选择贴图文件 (.png / .jpg)",
                        new String[]{"*.png", "*.jpg", "*.jpeg", "*.bmp"},
                        "Images");
                if (picked == null || picked.isBlank()) {
                    Minecraft.getInstance().execute(() -> fileDialogBusy = false);
                    return;
                }
                Map.Entry<String, byte[]> entry = ExternalModelImporter.loadImageAsPngBlob(Path.of(picked));
                Minecraft.getInstance().execute(() -> {
                    fileDialogBusy = false;
                    if (!storeAndUploadBlobs(Map.of(entry.getKey(), entry.getValue()))) return;
                    state.applyTextureToNode(targetNodeId, entry.getKey());
                });
            } catch (Throwable ex) {
                Minecraft.getInstance().execute(() -> {
                    fileDialogBusy = false;
                    state.showToast("贴图导入失败: " + ex.getMessage());
                });
            }
        }, "hexie-wb-import-tex");
        t.setDaemon(true);
        t.start();
    }

    private static boolean storeAndUploadBlobs(Map<String, byte[]> blobs) {
        if (blobs == null || blobs.isEmpty()) return true;
        List<DynamicTextureSpec> dynamicTextures = new ArrayList<>();
        for (Map.Entry<String, byte[]> e : blobs.entrySet()) {
            String hash = e.getKey();
            byte[] bytes = e.getValue();
            if (hash == null || hash.isEmpty() || bytes == null || bytes.length == 0) continue;
            AssetKind kind = AssetKind.workbenchKind(bytes);
            CustomClientAssetCache.putLocalBlob(hash, bytes);
            SESSION.receiveBlob(hash, bytes);
            if (!CustomNetworkHandlers.sendAssetUpload(kind, hash, bytes)) return false;
            if (kind == AssetKind.WORKBENCH_PNG) {
                CustomClientAssetCache.DecodedRgba rgba = CustomClientAssetCache.rgbaForHash(hash);
                if (rgba != null) {
                    dynamicTextures.add(CustomClientAssetCache.toWorkbenchSmoothTextureSpec(
                            "paint:sm_" + hash, hash, rgba, false));
                    dynamicTextures.add(CustomClientAssetCache.toWorkbenchSmoothTextureSpec(
                            "paint:sm_tr_" + hash, hash, rgba, true));
                }
            }
        }
        ModelWorkbenchOverlay.submitDynamicTextures(dynamicTextures);
        return true;
    }

    private static String pickFileNative(String title, String[] patterns, String filterDesc) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer fb = stack.mallocPointer(patterns.length);
            for (String p : patterns) fb.put(stack.UTF8(p));
            fb.flip();
            return TinyFileDialogs.tinyfd_openFileDialog(title, "", fb, filterDesc, false);
        } catch (Throwable ignored) {
            // Fall through to AWT FileDialog on platforms lacking TinyFD native bindings
        }
        try {
            FileDialog fd = new FileDialog((Frame) null, title, FileDialog.LOAD);
            fd.setVisible(true);
            String dir = fd.getDirectory(), file = fd.getFile();
            fd.dispose();
            if (dir != null && file != null) return Path.of(dir, file).toString();
        } catch (Throwable ignored) {}
        return null;
    }

    private void saveAndClose() {
        state.dismissCloseConfirm();
        commitCouplerIdEdit();
        state.commitActiveField();
        state.commitRename();
        if (!SESSION.planWorldApplyMessage().map(CustomNetworkHandlers::sendWorkbenchApply).orElse(false)) return;
        super.onClose();
    }

    private void closeWithoutSaving() {
        state.dismissCloseConfirm();
        editingCouplerRootId = null;
        state.cancelActiveField();
        state.cancelRename();
        NeoForgeWorldRenderBridge.onWorkbenchEditorClosed(this.anchorPos);
        super.onClose();
    }

    // ==================== Close Confirmation Modal (Textured 9-Slice) ====================

    private static int confirmBoxX(int uiW) {
        return (uiW - CONFIRM_W) / 2;
    }

    private static int confirmBoxY(int uiH) {
        return (uiH - CONFIRM_H) / 2;
    }

    private static int confirmBtnY(int uiH) {
        return confirmBoxY(uiH) + CONFIRM_H - CONFIRM_BTN_H - 10;
    }

    private static int confirmBtnW() {
        return (CONFIRM_W - 20 - CONFIRM_BTN_GAP * 2) / 3;
    }

    private static int confirmBtnX(int uiW, int index) {
        int bw = confirmBtnW();
        int totalW = bw * 3 + CONFIRM_BTN_GAP * 2;
        return confirmBoxX(uiW) + (CONFIRM_W - totalW) / 2 + index * (bw + CONFIRM_BTN_GAP);
    }

    private void renderCloseConfirmModal(GuiGraphics gui, int mx, int my, int uiW, int uiH) {
        gui.fill(0, 0, uiW, uiH, 0x80000000);

        int bx = confirmBoxX(uiW);
        int by = confirmBoxY(uiH);
        drawWidgetNineSlice(gui, bx, by, CONFIRM_W, CONFIRM_H, W_BTN_NORMAL);
        drawWidgetNineSlice(gui, bx + 1, by + 1, CONFIRM_W - 2, 16, W_PANEL_HEADER);
        AquaTheme.drawTextCentered(gui, this.font, "关闭模型工作台", bx + CONFIRM_W / 2, by + 4.5f, BB_TEXT_STRONG);

        AquaTheme.drawTextCentered(gui, this.font, "是否保存当前修改？", bx + CONFIRM_W / 2, by + 24f, BB_TEXT_STRONG);
        boolean dirty = state.hasUnsavedChanges();
        AquaTheme.drawTextCentered(gui, this.font,
                dirty ? "检测到未保存的更改" : "当前无未保存更改",
                bx + CONFIRM_W / 2, by + 36.5f,
                dirty ? BB_DOOR_CYAN : BB_TEXT_SUBTLE);

        int btnY = confirmBtnY(uiH);
        int bw = confirmBtnW();

        int saveX = confirmBtnX(uiW, 0);
        boolean saveHov = hit(mx, my, saveX, btnY, bw, CONFIRM_BTN_H);
        drawWidgetNineSliceTinted(gui, saveX, btnY, bw, CONFIRM_BTN_H, W_BTN_ACTIVE_BLUE,
                saveHov ? 0.90f : 1f, saveHov ? 0.93f : 1f, 1f, 1f);
        drawWhiteButtonTextCentered(gui, "保存", saveX + bw / 2, btnY + 4f);

        int discardX = confirmBtnX(uiW, 1);
        boolean discardHov = hit(mx, my, discardX, btnY, bw, CONFIRM_BTN_H);
        drawWidgetNineSlice(gui, discardX, btnY, bw, CONFIRM_BTN_H, discardHov ? W_BTN_DANGER_HOVER : W_BTN_NORMAL);
        AquaTheme.drawTextCentered(gui, this.font, "不保存", discardX + bw / 2, btnY + 4f,
                discardHov ? 0xFFB82828 : BB_TEXT);

        int cancelX = confirmBtnX(uiW, 2);
        boolean cancelHov = hit(mx, my, cancelX, btnY, bw, CONFIRM_BTN_H);
        drawWidgetNineSlice(gui, cancelX, btnY, bw, CONFIRM_BTN_H, cancelHov ? W_BTN_HOVER : W_BTN_NORMAL);
        AquaTheme.drawTextCentered(gui, this.font, "取消", cancelX + bw / 2, btnY + 4f, BB_TEXT);
    }

    private void handleCloseConfirmClick(double mx, double my, int uiW, int uiH) {
        int btnY = confirmBtnY(uiH);
        int bw = confirmBtnW();
        if (hit(mx, my, confirmBtnX(uiW, 0), btnY, bw, CONFIRM_BTN_H)) {
            saveAndClose();
            return;
        }
        if (hit(mx, my, confirmBtnX(uiW, 1), btnY, bw, CONFIRM_BTN_H)) {
            closeWithoutSaving();
            return;
        }
        if (hit(mx, my, confirmBtnX(uiW, 2), btnY, bw, CONFIRM_BTN_H)) {
            state.dismissCloseConfirm();
        }
    }

    // ==================== Outliner Context Menu (Textured 9-Slice) ====================

    private int contextMenuX(int uiW) {
        int rawX = (int) Math.round(state.outlinerContextMenuX());
        return Math.max(4, Math.min(uiW - CTX_MENU_W - 4, rawX));
    }

    private int contextMenuY(int uiH) {
        int rawY = (int) Math.round(state.outlinerContextMenuY());
        return Math.max(4, Math.min(uiH - CTX_MENU_H - 4, rawY));
    }

    private void renderOutlinerContextMenu(GuiGraphics gui, int mx, int my, int uiW, int uiH) {
        int x = contextMenuX(uiW);
        int y = contextMenuY(uiH);
        gui.fill(x + 2, y + 2, x + CTX_MENU_W + 2, y + CTX_MENU_H + 2, 0x36000000);
        drawWidgetNineSlice(gui, x, y, CTX_MENU_W, CTX_MENU_H, W_BTN_NORMAL);

        int ix = x + CTX_ITEM_PAD;
        int iy = y + CTX_ITEM_PAD;
        int iw = CTX_MENU_W - CTX_ITEM_PAD * 2;
        int ih = CTX_MENU_H - CTX_ITEM_PAD * 2;
        boolean enabled = state.canMoveContextTargetToRoot();
        boolean hov = hit(mx, my, ix, iy, iw, ih);
        if (enabled && hov) {
            drawWidgetNineSlice(gui, ix, iy, iw, ih, W_BTN_HOVER);
        }
        drawIconTinted(gui, 4, 2, ix + 3, iy + 2, 11, 1f, 1f, 1f, enabled ? 1.0f : 0.42f);
        AquaTheme.drawText(gui, this.font, "移动到根目录组", ix + 17, iy + 3.5f,
                enabled ? BB_TEXT_STRONG : BB_TEXT_SUBTLE);
        if (hov && !enabled) {
            hoverTooltip = "已在根目录组";
        }
    }

    // ==================== 2D GUI Drawing Primitives ====================

    private void drawWhiteButtonText(GuiGraphics gui, String text, float x, float y) {
        AquaTheme.drawText(gui, this.font, text, x, y, 0xFFFFFFFF);
    }

    private void drawWhiteButtonTextCentered(GuiGraphics gui, String text, int cx, float y) {
        AquaTheme.drawTextCentered(gui, this.font, text, cx, y, 0xFFFFFFFF);
    }

    private void drawCenteredIconAndLabel(GuiGraphics gui, int iconU, int iconV,
                                          String label, int x, int y, int w, int textCol, boolean whiteText) {
        int textW = AquaTheme.textWidth(this.font, label);
        int iconSz = 10;
        int gap = 2;
        if (iconSz + gap + textW + 4 <= w) {
            int startX = x + (w - (iconSz + gap + textW)) / 2;
            drawWidgetIcon(gui, iconU, iconV, startX, y + 2, iconSz);
            if (whiteText) {
                drawWhiteButtonText(gui, label, startX + iconSz + gap, y + 3f);
            } else {
                AquaTheme.drawText(gui, this.font, label, startX + iconSz + gap, y + 3f, textCol);
            }
        } else if (whiteText) {
            drawWhiteButtonTextCentered(gui, label, x + w / 2, y + 3f);
        } else {
            AquaTheme.drawTextCentered(gui, this.font, label, x + w / 2, y + 3f, textCol);
        }
    }

    private static void drawWidgetNineSlice(GuiGraphics gui, int x, int y, int w, int h, WidgetPatch p) {
        drawWidgetNineSliceTinted(gui, x, y, w, h, p, 1f, 1f, 1f, 1f);
    }

    private static void drawWidgetNineSliceTinted(GuiGraphics gui, int x, int y, int w, int h,
                                                  WidgetPatch p, float r, float g, float b, float a) {
        if (w <= 0 || h <= 0) return;
        int bx = Math.min(p.border(), Math.min(w / 2, p.w() / 2));
        int by = Math.min(p.border(), Math.min(h / 2, p.h() / 2));
        int dstMidW = w - bx * 2;
        int dstMidH = h - by * 2;
        int srcMidW = p.w() - bx * 2;
        int srcMidH = p.h() - by * 2;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(r, g, b, a);
        if (bx > 0 && by > 0) {
            gui.blit(WIDGETS, x, y, p.u(), p.v(), bx, by, WIDGET_TEX_W, WIDGET_TEX_H);
            gui.blit(WIDGETS, x + w - bx, y, p.u() + p.w() - bx, p.v(), bx, by, WIDGET_TEX_W, WIDGET_TEX_H);
            gui.blit(WIDGETS, x, y + h - by, p.u(), p.v() + p.h() - by, bx, by, WIDGET_TEX_W, WIDGET_TEX_H);
            gui.blit(WIDGETS, x + w - bx, y + h - by, p.u() + p.w() - bx, p.v() + p.h() - by, bx, by, WIDGET_TEX_W, WIDGET_TEX_H);
        }
        if (dstMidW > 0 && by > 0) {
            gui.blit(WIDGETS, x + bx, y, dstMidW, by, (float) (p.u() + bx), (float) p.v(), srcMidW, by, WIDGET_TEX_W, WIDGET_TEX_H);
            gui.blit(WIDGETS, x + bx, y + h - by, dstMidW, by, (float) (p.u() + bx), (float) (p.v() + p.h() - by), srcMidW, by, WIDGET_TEX_W, WIDGET_TEX_H);
        }
        if (bx > 0 && dstMidH > 0) {
            gui.blit(WIDGETS, x, y + by, bx, dstMidH, (float) p.u(), (float) (p.v() + by), bx, srcMidH, WIDGET_TEX_W, WIDGET_TEX_H);
            gui.blit(WIDGETS, x + w - bx, y + by, bx, dstMidH, (float) (p.u() + p.w() - bx), (float) (p.v() + by), bx, srcMidH, WIDGET_TEX_W, WIDGET_TEX_H);
        }
        if (dstMidW > 0 && dstMidH > 0) {
            gui.blit(WIDGETS, x + bx, y + by, dstMidW, dstMidH, (float) (p.u() + bx), (float) (p.v() + by), srcMidW, srcMidH, WIDGET_TEX_W, WIDGET_TEX_H);
        }
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.disableBlend();
    }

    private static void drawWidgetIcon(GuiGraphics gui, int u, int v, int x, int y, int size) {
        drawWidgetIconTinted(gui, u, v, x, y, size, 1f, 1f, 1f, 1f);
    }

    private static void drawWidgetIconTinted(GuiGraphics gui, int u, int v, int x, int y, int size,
                                             float r, float g, float b, float a) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(r, g, b, a);
        gui.blit(WIDGETS, x, y, size, size, (float) u, (float) v, 32, 32, WIDGET_TEX_W, WIDGET_TEX_H);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.disableBlend();
    }

    private static void drawIcon(GuiGraphics gui, int col, int row, int x, int y, int size) {
        RenderSystem.enableBlend();
        gui.blit(ICONS, x, y, size, size, col * 32f, row * 32f, 32, 32, ICON_TEX_W, ICON_TEX_H);
        RenderSystem.disableBlend();
    }

    private static void drawIconTinted(GuiGraphics gui, int col, int row, int x, int y, int size,
                                       float r, float g, float b, float a) {
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(r, g, b, a);
        gui.blit(ICONS, x, y, size, size, col * 32f, row * 32f, 32, 32, ICON_TEX_W, ICON_TEX_H);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.disableBlend();
    }

    private static void drawSmoothCircle(GuiGraphics gui, int cx, int cy, int r, int argb, boolean ring) {
        float a = ((argb >>> 24) & 0xFF) / 255f;
        float cr = ((argb >>> 16) & 0xFF) / 255f;
        float cg = ((argb >>> 8) & 0xFF) / 255f;
        float cb = (argb & 0xFF) / 255f;
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(cr, cg, cb, a);
        int d = r * 2;
        gui.blit(ICONS, cx - r, cy - r, d, d, (ring ? 5 : 4) * 32f, 3 * 32f, 32, 32, ICON_TEX_W, ICON_TEX_H);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.disableBlend();
    }

    private static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static void drawBorder(GuiGraphics gui, int x, int y, int w, int h, int col) {
        gui.fill(x, y, x + w, y + 1, col);
        gui.fill(x, y + h - 1, x + w, y + h, col);
        gui.fill(x, y, x + 1, y + h, col);
        gui.fill(x + w - 1, y, x + w, y + h, col);
    }

    private static void drawLine2D(GuiGraphics gui, int x0, int y0, int x1, int y1, int col) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        if (steps == 0) {
            gui.fill(x0, y0, x0 + 2, y0 + 2, col);
            return;
        }
        for (int i = 0; i <= steps; i++) {
            int px = x0 + (x1 - x0) * i / steps;
            int py = y0 + (y1 - y0) * i / steps;
            gui.fill(px, py, px + 2, py + 2, col);
        }
    }
}
