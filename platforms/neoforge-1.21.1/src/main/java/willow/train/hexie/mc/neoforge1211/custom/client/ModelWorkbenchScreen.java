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
import willow.train.hexie.custom.workbench.ExternalModelImporter;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.DragKind;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.FloatingToolAction;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.LayoutMetrics;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.OrientationBallAxis;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.OutlinerAction;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.OutlinerRow;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.ToolMode;
import willow.train.hexie.custom.workbench.ModelWorkbenchGizmoEngine;
import willow.train.hexie.custom.workbench.ModelWorkbenchSessionManager;
import willow.train.hexie.custom.workbench.ModelWorkbenchSessionManager.WorkbenchTarget;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.Keyframe;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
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
    private static final int BB_AXIS_X       = ModelWorkbenchEditorState.BB_AXIS_X;
    private static final int BB_AXIS_Y       = ModelWorkbenchEditorState.BB_AXIS_Y;
    private static final int BB_AXIS_Z       = ModelWorkbenchEditorState.BB_AXIS_Z;

    private static final int FLOAT_BAR_X = 8;
    private static final int FLOAT_BAR_Y = 8;
    private static final int FLOAT_BTN = 20;
    private static final int FLOAT_GAP = 2;
    private static final int FLOAT_BAR_W = FLOAT_BTN * 6 + FLOAT_GAP * 5 + 14;
    private static final int FLOAT_BAR_H = FLOAT_BTN + 4;
    private static final int FOOTER_H = 46;

    private static final FloatingToolAction[] FLOATING_TOOLS = FloatingToolAction.values();
    private static final OutlinerAction[] OUTLINER_ACTIONS = OutlinerAction.values();
    private static final int[][] OUTLINER_ACTION_ICONS = {
            {0, 1}, {2, 1}, {3, 1}, {7, 0}, {4, 2}, {2, 2}, {3, 2}
    };

    private static final ModelWorkbenchSessionManager SESSION = new ModelWorkbenchSessionManager();
    private static volatile ModelWorkbenchScreen activeInstance;
    private static volatile boolean clientHooksInstalled = false;

    private final BlockPos anchorPos;
    private final WorkbenchTarget target;
    private final ModelWorkbenchEditorState state;

    private String hoverTooltip = null;
    private volatile boolean fileDialogBusy = false;

    public ModelWorkbenchScreen(BlockPos anchorPos, SceneConfig initial) {
        super(Component.translatable("gui.hexie.model_workbench.title"));
        this.anchorPos = anchorPos.immutable();
        Cell cell = new Cell(this.anchorPos.getX(), this.anchorPos.getY(), this.anchorPos.getZ());
        Minecraft mc = Minecraft.getInstance();
        String dimId = (mc != null && mc.level != null)
                ? mc.level.dimension().location().toString()
                : ModelWorkbenchSessionManager.DEFAULT_DIMENSION;
        this.target = WorkbenchTarget.world(dimId, cell);
        this.state = new ModelWorkbenchEditorState(cell, initial);
    }

    public static ModelWorkbenchSessionManager sessionManager() {
        return SESSION;
    }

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
                ModelWorkbenchOverlay.captureWorldCamera(ev, SESSION.gizmoEngine());
                ModelWorkbenchOverlay.submitWorldOverlay(s.state, SESSION.gizmoEngine());
            } else if (ev.getStage() == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
                ModelWorkbenchOverlay.captureWorldCamera(ev, SESSION.gizmoEngine());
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

    /** Supplies live world-camera orbit coordinates to {@code MixinWorkbenchCamera}. */
    public static boolean fillCameraOverride(double[] out) {
        if (activeScreen() == null) return false;
        return SESSION.fillCameraOverride(out);
    }

    @Override
    protected void init() {
        activeInstance = this;
        SESSION.attachSession(target, state);
        state.updateLayoutMetrics(this.width, this.height);
    }

    @Override
    public void removed() {
        if (activeInstance == this) {
            activeInstance = null;
            SESSION.closeActiveSession();
            ModelWorkbenchOverlay.clearWorldOverlay();
        }
        super.removed();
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
        state.updateDoorPreviewFrame();
        LayoutMetrics metrics = state.updateLayoutMetrics(this.width, this.height);
        this.hoverTooltip = null;

        ModelWorkbenchGizmoEngine gizmoEngine = SESSION.gizmoEngine();
        if (state.dragKind() == DragKind.NONE
                && mouseX < metrics.sidebarX()
                && !state.isInOrientationBall(mouseX, mouseY)
                && !isInFloatingToolBar(mouseX, mouseY)) {
            state.setHoveredGizmoAxis(gizmoEngine.pickGizmoAxis(
                    mouseX, mouseY, this.width, this.height,
                    state.activeGizmoWorldOrigin(), state.toolMode()));
        } else if (state.dragKind() == DragKind.NONE) {
            state.setHoveredGizmoAxis(ModelWorkbenchGizmoEngine.AXIS_NONE);
        }

        // Keep API-6 Channel E gizmo overlay synchronized with hover highlight & interactive edits
        ModelWorkbenchOverlay.submitWorldOverlay(state, gizmoEngine);

        // 1. Compact floating Blockbench Light toolbar (Move / Rotate / Scale | Undo / Redo | Grid)
        renderFloatingToolBar(gui, mouseX, mouseY);

        // 2. Blockbench 3D Orientation Ball at bottom-right of viewport
        renderOrientationBall(gui, mouseX, mouseY);

        // 3. Blockbench Light-Theme Right Sidebar
        renderRightSidebar(gui, mouseX, mouseY);

        // 4. Status toast (bottom-left, cleanly kept clear of the orientation ball)
        String toast = state.statusMessage();
        if (!toast.isEmpty()) {
            int maxTw = Math.max(80, metrics.ballCx() - metrics.ballRadius() - 18);
            String clipped = AquaTheme.trimText(this.font, toast, maxTw - 12);
            int tw = AquaTheme.textWidth(this.font, clipped) + 14;
            int tx = 8, ty = this.height - 24;
            gui.fill(tx + 1, ty + 1, tx + tw + 1, ty + 17, 0x26000000);
            gui.fill(tx, ty, tx + tw, ty + 16, BB_UI);
            drawBorder(gui, tx, ty, tw, 16, BB_ACCENT);
            AquaTheme.drawText(gui, this.font, clipped, tx + 7, ty + 4, BB_TEXT);
        }

        // 5. Crisp floating hover tooltip
        if (hoverTooltip != null && !hoverTooltip.isEmpty()) {
            int tw = AquaTheme.textWidth(this.font, hoverTooltip) + 10;
            int tx = Math.min(this.width - tw - 4, mouseX + 10);
            int ty = Math.max(4, mouseY - 18);
            gui.fill(tx + 1, ty + 1, tx + tw + 1, ty + 16, 0x28000000);
            gui.fill(tx, ty, tx + tw, ty + 15, 0xF8FFFFFF);
            drawBorder(gui, tx, ty, tw, 15, BB_BORDER);
            AquaTheme.drawText(gui, this.font, hoverTooltip, tx + 5, ty + 3.5f, BB_TEXT);
        }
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
            drawIcon(gui, i, 0, cx + 3, y + 5, 14);
            if (hov) hoverTooltip = action.tooltip();
            cx += btn + gap;
        }
    }

    private void renderOrientationBall(GuiGraphics gui, int mx, int my) {
        LayoutMetrics m = state.layoutMetrics();
        int cx = m.ballCx(), cy = m.ballCy(), r = m.ballRadius();
        if (state.isInOrientationBall(mx, my)) {
            drawSmoothCircle(gui, cx, cy, r + 4, 0x28FFFFFF, false);
        }

        for (OrientationBallAxis a : state.computeOrientationBallAxes()) {
            if (a.positive()) {
                drawLine2D(gui, cx, cy, Math.round(a.sx()), Math.round(a.sy()), a.colorArgb());
            }
            int dotR = a.positive() ? 7 : 5;
            boolean dotHov = Math.hypot(mx - a.sx(), my - a.sy()) <= dotR + 2;
            if (dotHov) {
                drawSmoothCircle(gui, Math.round(a.sx()), Math.round(a.sy()), dotR + 1, BB_TEXT_STRONG, false);
            }
            drawSmoothCircle(gui, Math.round(a.sx()), Math.round(a.sy()), dotR, a.colorArgb(), !a.positive());
            if (a.positive() || dotHov) {
                AquaTheme.drawTextCentered(gui, this.font, a.label(), Math.round(a.sx()), Math.round(a.sy()) - 4.5f, 0xFFFFFFFF);
            }
        }

        // Clean Perspective / Ortho pill below the ball
        int px = cx - 20, py = cy + r + 3;
        boolean pHov = hit(mx, my, px, py, 40, 13);
        gui.fill(px, py, px + 40, py + 13, pHov ? BB_UI : BB_BACK);
        drawBorder(gui, px, py, 40, 13, BB_BORDER);
        AquaTheme.drawTextCentered(gui, this.font, state.isOrthoLikeFov() ? "正交" : "透视", cx, py + 2.5f, BB_TEXT);
        if (pHov) hoverTooltip = "切换透视 / 准正交视角";
    }

    private void renderRightSidebar(GuiGraphics gui, int mx, int my) {
        LayoutMetrics m = state.layoutMetrics();
        int x = m.sidebarX(), w = m.sidebarW();
        gui.fill(x - 3, 0, x, this.height, 0x18000000);
        gui.fill(x, 0, x + w, this.height, BB_UI);
        gui.fill(x, 0, x + 1, this.height, BB_BORDER);

        int y = 0;

        // ===== 1. Transform Section (变换) =====
        gui.fill(x + 1, y, x + w, y + 17, BB_BACK);
        gui.fill(x + 1, y + 16, x + w, y + 17, BB_BORDER);
        String headerTitle = "变换";
        int headerCol = BB_TEXT_STRONG;
        String selBoxId = state.selectedCollisionBoxId();
        String selBoxOwner = state.selectedCollisionOwnerRootId();
        String selNodeId = state.selectedNodeId();
        int selKfIdx = state.selectedKeyframeIndex();
        if (selBoxId != null) {
            headerTitle = "变换 · 碰撞箱";
            headerCol = BB_COLLIDER_ORG;
        } else if (selKfIdx >= 0) {
            Node top = state.findTopRoot(selNodeId);
            if (top != null && selKfIdx < top.doorKeyframes().size()) {
                int pct = Math.round(top.doorKeyframes().get(selKfIdx).time() * 100f);
                headerTitle = "车门关键帧 · " + pct + "%";
                headerCol = BB_DOOR_CYAN;
            }
        }
        AquaTheme.drawText(gui, this.font, headerTitle, x + 7, y + 4.5f, headerCol);
        y += 19;

        boolean hasTarget = selBoxId != null || state.findNode(selNodeId) != null;
        if (hasTarget) {
            if (selBoxId != null) {
                CollisionBox cb = state.findCollisionBox(selBoxOwner, selBoxId);
                if (cb != null) {
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "位置",
                            ModelWorkbenchEditorState.FIELD_POS_X, cb.centerX() - 0.5f, cb.centerY(), cb.centerZ() - 0.5f);
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "尺寸",
                            ModelWorkbenchEditorState.FIELD_SCALE_X, cb.sizeX(), cb.sizeY(), cb.sizeZ());
                }
            } else if (selKfIdx >= 0) {
                Node top = state.findTopRoot(selNodeId);
                if (top != null && selKfIdx < top.doorKeyframes().size()) {
                    Keyframe kf = top.doorKeyframes().get(selKfIdx);
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "位移",
                            ModelWorkbenchEditorState.FIELD_POS_X, kf.posX(), kf.posY(), kf.posZ());
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "旋转",
                            ModelWorkbenchEditorState.FIELD_ROT_X, kf.rotX(), kf.rotY(), kf.rotZ());
                    AquaTheme.drawText(gui, this.font, "时间", x + 7, y + 3.5f, BB_TEXT_SUBTLE);
                    renderNumericBox(gui, mx, my, x + 38, y, 48, 15,
                            ModelWorkbenchEditorState.FIELD_KEYFRAME_TIME, kf.time(), BB_DOOR_CYAN);
                    int doneX = x + 90, doneW = w - 96;
                    boolean exitHov = hit(mx, my, doneX, y, doneW, 15);
                    gui.fill(doneX, y, doneX + doneW, y + 15, exitHov ? BB_ACCENT_DARK : BB_ACCENT);
                    drawWhiteButtonTextCentered(gui, "完成帧编辑", doneX + doneW / 2, y + 3.5f);
                    y += 18;
                }
            } else {
                Node n = state.findNode(selNodeId);
                if (n != null) {
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "位置",
                            ModelWorkbenchEditorState.FIELD_POS_X, n.posX(), n.posY(), n.posZ());
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "缩放",
                            ModelWorkbenchEditorState.FIELD_SCALE_X, n.scaleX(), n.scaleY(), n.scaleZ());
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "枢轴",
                            ModelWorkbenchEditorState.FIELD_PIVOT_X, n.pivotX(), n.pivotY(), n.pivotZ());
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "旋转",
                            ModelWorkbenchEditorState.FIELD_ROT_X, n.rotX(), n.rotY(), n.rotZ());
                }
            }
        } else {
            AquaTheme.drawText(gui, this.font, "未选中元素", x + 8, y + 2, BB_TEXT_SUBTLE);
            y += 16;
        }

        // ===== 2. Top-Level Role & Moving Door Keyframes =====
        Node topRoot = state.findTopRoot(selBoxId != null ? selBoxOwner : selNodeId);
        if (topRoot != null) {
            gui.fill(x + 1, y, x + w, y + 1, BB_BORDER);
            y += 1;
            gui.fill(x + 1, y, x + w, y + 18, BB_BACK);
            gui.fill(x + 1, y + 17, x + w, y + 18, BB_BORDER);
            AquaTheme.drawText(gui, this.font, "顶层类型", x + 7, y + 4.5f, BB_TEXT_STRONG);

            int bx = x + w - 98;
            boolean isStatic = topRoot.nodeType() == NodeType.STATIC;
            gui.fill(bx, y + 2, bx + 40, y + 15, isStatic ? BB_ACCENT : BB_UI);
            drawBorder(gui, bx, y + 2, 40, 13, isStatic ? BB_ACCENT_DARK : BB_BORDER);
            if (isStatic) drawWhiteButtonTextCentered(gui, "固定", bx + 20, y + 4.5f);
            else AquaTheme.drawTextCentered(gui, this.font, "固定", bx + 20, y + 4.5f, BB_TEXT);

            gui.fill(bx + 42, y + 2, bx + 93, y + 15, !isStatic ? BB_DOOR_CYAN : BB_UI);
            drawBorder(gui, bx + 42, y + 2, 51, 13, !isStatic ? 0xFF15859E : BB_BORDER);
            if (!isStatic) drawWhiteButtonTextCentered(gui, "运动车门", bx + 67, y + 4.5f);
            else AquaTheme.drawTextCentered(gui, this.font, "运动车门", bx + 67, y + 4.5f, BB_TEXT);
            y += 20;

            if (topRoot.nodeType() == NodeType.DOOR) {
                int playX = x + 6;
                boolean playHov = hit(mx, my, playX, y, 16, 15);
                gui.fill(playX, y, playX + 16, y + 15, playHov ? BB_SELECTED_HOV : BB_BACK);
                drawBorder(gui, playX, y, 16, 15, BB_BORDER);
                boolean playing = state.isDoorPreviewPlaying();
                drawIcon(gui, playing ? 6 : 5, 2, playX + 2, y + 1, 12);
                if (playHov) hoverTooltip = playing ? "暂停预览" : "播放开关门预览";

                int sliderX = x + 26;
                int sliderW = Math.max(48, w - 94);
                state.setDoorSliderBounds(sliderX, y, sliderW);
                gui.fill(sliderX, y + 5, sliderX + sliderW, y + 9, BB_DARK);
                float curProg = state.doorPreviewProgress();
                int knobX = sliderX + Math.round(curProg * (sliderW - 7));
                gui.fill(sliderX, y + 5, knobX + 3, y + 9, BB_DOOR_CYAN);
                gui.fill(knobX, y + 2, knobX + 7, y + 12, BB_UI);
                drawBorder(gui, knobX, y + 2, 7, 10, BB_DOOR_CYAN);

                int durX = sliderX + sliderW + 6;
                renderNumericBox(gui, mx, my, durX, y, 38, 15,
                        ModelWorkbenchEditorState.FIELD_DOOR_DURATION, topRoot.doorDurationTicks(), BB_DOOR_CYAN);
                AquaTheme.drawText(gui, this.font, "t", durX + 41, y + 3.5f, BB_TEXT_SUBTLE);
                y += 17;

                int kx = x + 6;
                List<Keyframe> kfs = topRoot.doorKeyframes();
                for (int i = 0; i < kfs.size() && kx < x + w - 50; i++) {
                    String lbl = Math.round(kfs.get(i).time() * 100f) + "%";
                    int kw = Math.max(28, AquaTheme.textWidth(this.font, lbl) + 15);
                    boolean kSel = (selKfIdx == i);
                    boolean kHov = hit(mx, my, kx, y, kw, 15);
                    gui.fill(kx, y, kx + kw, y + 15, kSel ? BB_ROW_ACTIVE : (kHov ? BB_SELECTED_HOV : BB_BACK));
                    drawBorder(gui, kx, y, kw, 15, kSel ? BB_DOOR_CYAN : BB_BORDER);
                    drawIcon(gui, 7, 2, kx + 2, y + 2, 10);
                    AquaTheme.drawText(gui, this.font, lbl, kx + 12, y + 3.5f, kSel ? BB_TEXT_STRONG : BB_TEXT);
                    kx += kw + 3;
                }
                int addX = x + w - 48;
                boolean addHov = hit(mx, my, addX, y, 24, 15);
                gui.fill(addX, y, addX + 24, y + 15, addHov ? BB_SELECTED_HOV : BB_BACK);
                drawBorder(gui, addX, y, 24, 15, BB_BORDER);
                AquaTheme.drawTextCentered(gui, this.font, "+帧", addX + 12, y + 3.5f, BB_TEXT);
                if (addHov) hoverTooltip = "在当前进度添加关键帧";

                int delX = x + w - 22;
                boolean delHov = hit(mx, my, delX, y, 16, 15);
                gui.fill(delX, y, delX + 16, y + 15, delHov ? 0xFFFCE4E4 : BB_BACK);
                drawBorder(gui, delX, y, 16, 15, BB_BORDER);
                drawIcon(gui, 3, 2, delX + 2, y + 1, 12);
                if (delHov) hoverTooltip = "删除选中关键帧";
                y += 18;
            }
        }

        // ===== 3. Outliner Section (大纲) =====
        gui.fill(x + 1, y, x + w, y + 1, BB_BORDER);
        y += 1;
        gui.fill(x + 1, y, x + w, y + 18, BB_BACK);
        gui.fill(x + 1, y + 17, x + w, y + 18, BB_BORDER);
        AquaTheme.drawText(gui, this.font, "大纲", x + 7, y + 4.5f, BB_TEXT_STRONG);

        int ax = x + w - (OUTLINER_ACTIONS.length * 18) - 4;
        for (int i = 0; i < OUTLINER_ACTIONS.length; i++) {
            boolean hov = hit(mx, my, ax, y + 1, 16, 15);
            if (hov) {
                gui.fill(ax, y + 1, ax + 16, y + 16, i == 6 ? 0xFFFCE4E4 : BB_SELECTED_HOV);
                drawBorder(gui, ax, y + 1, 16, 15, BB_BORDER);
                hoverTooltip = OUTLINER_ACTIONS[i].tooltip();
            }
            drawIcon(gui, OUTLINER_ACTION_ICONS[i][0], OUTLINER_ACTION_ICONS[i][1], ax + 2, y + 3, 12);
            ax += 18;
        }
        y += 19;

        int outlinerTopY = y;
        int outlinerBottomY = this.height - FOOTER_H - 2;
        state.setOutlinerBounds(outlinerTopY, outlinerBottomY);

        List<OutlinerRow> rows = state.outlinerRows();
        int rowH = ModelWorkbenchEditorState.ROW_H;
        int visibleRows = Math.max(1, (outlinerBottomY - outlinerTopY) / rowH);
        int maxScroll = state.clampOutlinerScroll();
        int outlinerScroll = state.outlinerScroll();
        int listRight = maxScroll > 0 ? (x + w - 9) : (x + w - 2);

        gui.enableScissor(x + 1, outlinerTopY, x + w, outlinerBottomY);
        int ry = outlinerTopY;
        String renamingId = state.renamingId();
        for (int i = outlinerScroll; i < rows.size() && ry < outlinerBottomY; i++) {
            OutlinerRow row = rows.get(i);
            boolean sel = row.isCollisionBox()
                    ? row.id().equals(selBoxId)
                    : (selBoxId == null && row.id().equals(selNodeId));
            boolean hov = hit(mx, my, x + 1, ry, listRight - (x + 1), rowH);
            if (sel) {
                gui.fill(x + 1, ry, listRight, ry + rowH, BB_ROW_ACTIVE);
                gui.fill(x + 1, ry, x + 3, ry + rowH, BB_ACCENT);
            } else if (hov) {
                gui.fill(x + 1, ry, listRight, ry + rowH, BB_SELECTED_HOV);
            }

            int indent = x + 6 + row.depth() * 11;
            if (row.hasChildren()) {
                boolean collapsed = state.isGroupCollapsed(row.id());
                drawIcon(gui, collapsed ? 1 : 0, 3, indent, ry + 3, 10);
            }
            indent += 11;

            if (row.isCollisionBox()) drawIcon(gui, 3, 1, indent, ry + 2, 12);
            else if (row.isGroup()) drawIcon(gui, 0, 1, indent, ry + 2, 12);
            else if (row.isCube()) drawIcon(gui, 2, 1, indent, ry + 2, 12);
            else drawIcon(gui, 1, 1, indent, ry + 2, 12);
            indent += 14;

            if (row.isTopLevel() && row.topType() == NodeType.DOOR) {
                drawIcon(gui, 7, 1, indent, ry + 2, 12);
                indent += 14;
            }

            int eyeX = listRight - 16;
            int lockX = listRight - 30;
            int rightEdge = row.isCollisionBox() ? eyeX : lockX;
            int maxLabelW = Math.max(20, rightEdge - indent - 4);
            if (row.id().equals(renamingId)) {
                gui.fill(indent - 2, ry + 1, rightEdge - 2, ry + rowH - 1, BB_UI);
                drawBorder(gui, indent - 2, ry + 1, (rightEdge - 2) - (indent - 2), rowH - 2, BB_ACCENT);
                AquaTheme.drawText(gui, this.font, AquaTheme.trimText(this.font, state.renameText() + "|", maxLabelW),
                        indent, ry + 4f, BB_TEXT_STRONG);
            } else {
                int col = row.visible() ? (sel ? BB_TEXT_STRONG : BB_TEXT) : 0xFFA2A6AE;
                AquaTheme.drawText(gui, this.font, AquaTheme.trimText(this.font, row.label(), maxLabelW),
                        indent, ry + 4f, col);
            }

            if (!row.isCollisionBox()) {
                boolean lockHov = hit(mx, my, lockX, ry, 14, rowH);
                if (row.locked() || hov || lockHov) {
                    float alpha = row.locked() ? 1.0f : (lockHov ? 0.75f : 0.28f);
                    drawIconTinted(gui, 6, 1, lockX + 1, ry + 2, 12, 1f, 1f, 1f, alpha);
                }
                if (lockHov) hoverTooltip = row.locked() ? "解锁" : "锁定";
            }

            boolean eyeHov = hit(mx, my, eyeX, ry, 16, rowH);
            drawIcon(gui, row.visible() ? 4 : 5, 1, eyeX + 2, ry + 2, 12);
            if (eyeHov) hoverTooltip = row.visible() ? "隐藏" : "显示";
            ry += rowH;
        }
        gui.disableScissor();

        if (maxScroll > 0) {
            AquaTheme.drawVerticalScrollbar(gui, x + w - 7, outlinerTopY + 1,
                    outlinerBottomY - outlinerTopY - 2, outlinerScroll, maxScroll, visibleRows, rows.size());
        }

        if (rows.isEmpty()) {
            AquaTheme.drawTextCentered(gui, this.font, "点击右下角「导入模型」开始",
                    x + w / 2, outlinerTopY + 16, BB_TEXT_SUBTLE);
        }

        // ===== 4. Bottom-Right Action Footer =====
        int fy = this.height - FOOTER_H;
        gui.fill(x + 1, fy - 1, x + w, fy, BB_BORDER);
        gui.fill(x + 1, fy, x + w, this.height, BB_BACK);

        int pad = 6;
        int impW = (int) ((w - pad * 2 - 4) * 0.62f);
        int texX = x + pad + impW + 4;
        int texW = w - (texX - x) - pad;

        int r1y = fy + 4;
        boolean impHov = hit(mx, my, x + pad, r1y, impW, 18);
        gui.fill(x + pad, r1y, x + pad + impW, r1y + 18, impHov ? BB_ACCENT_DARK : BB_ACCENT);
        drawBorder(gui, x + pad, r1y, impW, 18, 0xFF347AE0);
        String impLbl = fileDialogBusy ? "导入中..." : "导入模型";
        int impContentW = 14 + AquaTheme.textWidth(this.font, impLbl);
        int impIx = x + pad + (impW - impContentW) / 2;
        drawIcon(gui, 0, 2, impIx, r1y + 3, 12);
        drawWhiteButtonText(gui, impLbl, impIx + 15, r1y + 4.5f);
        if (impHov) hoverTooltip = "导入 .bbmodel / .obj / .json / .glb / .gltf";

        boolean texHov = hit(mx, my, texX, r1y, texW, 18);
        gui.fill(texX, r1y, texX + texW, r1y + 18, texHov ? BB_BUTTON_HOV : BB_UI);
        drawBorder(gui, texX, r1y, texW, 18, BB_BORDER);
        int texContentW = 14 + AquaTheme.textWidth(this.font, "贴图");
        int texIx = texX + (texW - texContentW) / 2;
        drawIcon(gui, 1, 2, texIx, r1y + 3, 12);
        AquaTheme.drawText(gui, this.font, "贴图", texIx + 14, r1y + 4.5f, BB_TEXT);
        if (texHov) hoverTooltip = "为选中模型或组更换 PNG/JPG 贴图";

        int r2y = fy + 25;
        int halfW = (w - pad * 2 - 4) / 2;
        boolean saveHov = hit(mx, my, x + pad, r2y, halfW, 17);
        gui.fill(x + pad, r2y, x + pad + halfW, r2y + 17, saveHov ? 0xFF288E51 : BB_SAVE_GREEN);
        int saveContentW = 14 + AquaTheme.textWidth(this.font, "保存");
        int saveIx = x + pad + (halfW - saveContentW) / 2;
        drawIcon(gui, 3, 3, saveIx, r2y + 2, 12);
        drawWhiteButtonText(gui, "保存", saveIx + 14, r2y + 4f);

        int closeX = x + pad + halfW + 4;
        boolean closeHov = hit(mx, my, closeX, r2y, halfW, 17);
        gui.fill(closeX, r2y, closeX + halfW, r2y + 17, closeHov ? BB_BUTTON_HOV : BB_UI);
        drawBorder(gui, closeX, r2y, halfW, 17, BB_BORDER);
        AquaTheme.drawTextCentered(gui, this.font, "关闭", closeX + halfW / 2, r2y + 4f, BB_TEXT);
    }

    private int vecFieldWidth(int sidebarW) {
        return Math.max(40, (sidebarW - 44 - 6) / 3);
    }

    private int renderBlockbenchVec3Section(GuiGraphics gui, int mx, int my, int x, int y,
                                            String label, int baseFieldId, float vx, float vy, float vz) {
        AquaTheme.drawText(gui, this.font, label, x + 7, y + 3f, BB_TEXT_SUBTLE);
        int fx = x + 38;
        int fw = vecFieldWidth(state.layoutMetrics().sidebarW());
        renderNumericBox(gui, mx, my, fx, y, fw, 15, baseFieldId, vx, BB_AXIS_X);
        renderNumericBox(gui, mx, my, fx + fw + 3, y, fw, 15, baseFieldId + 1, vy, BB_AXIS_Y);
        renderNumericBox(gui, mx, my, fx + (fw + 3) * 2, y, fw, 15, baseFieldId + 2, vz, BB_AXIS_Z);
        return y + 17;
    }

    private void renderNumericBox(GuiGraphics gui, int mx, int my, int x, int y, int w, int h,
                                  int fieldId, float val, int axisColor) {
        boolean focused = (state.activeFieldId() == fieldId);
        boolean hov = hit(mx, my, x, y, w, h);
        gui.fill(x, y, x + w, y + h, focused ? 0xFFF3F8FF : BB_UI);
        drawBorder(gui, x, y, w, h, focused ? BB_ACCENT : (hov ? 0xFFA5ABB5 : BB_BORDER));
        gui.fill(x + 1, y + 1, x + 3, y + h - 1, axisColor);
        String txt = focused ? (state.fieldText() + "|") : ModelWorkbenchEditorState.formatNum(val);
        AquaTheme.drawText(gui, this.font, AquaTheme.trimText(this.font, txt, w - 7), x + 5, y + 3.5f, BB_TEXT_STRONG);
    }

    // ==================== Mouse & Keyboard Input ====================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        state.beginPointerAt(mouseX, mouseY);
        if (state.activeFieldId() != -1) state.commitActiveField();
        if (state.isRenaming()) state.commitRename();

        if (button == 0 && handleFloatingToolClick(mouseX, mouseY)) return true;

        LayoutMetrics m = state.layoutMetrics();
        if (mouseX >= m.sidebarX()) return handleSidebarClick(mouseX, mouseY, button);

        int px = m.ballCx() - 20, py = m.ballCy() + m.ballRadius() + 3;
        if (button == 0 && hit(mouseX, mouseY, px, py, 40, 13)) {
            state.toggleOrthoLikeFov();
            return true;
        }
        if (button == 0 && state.isInOrientationBall(mouseX, mouseY)) {
            if (state.tryClickOrientationBallAxis(mouseX, mouseY)) return true;
            state.beginBallOrbitDrag(mouseX, mouseY);
            return true;
        }

        if (button == 0) {
            int axis = SESSION.gizmoEngine().pickGizmoAxis(
                    mouseX, mouseY, this.width, this.height,
                    state.activeGizmoWorldOrigin(), state.toolMode());
            if (axis != ModelWorkbenchGizmoEngine.AXIS_NONE) {
                state.beginGizmoDrag(mouseX, mouseY, axis);
                return true;
            }
            state.beginOrbitDrag(mouseX, mouseY);
            return true;
        } else if (button == 1 || button == 2) {
            state.beginPanDrag(mouseX, mouseY);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        if (state.handleMouseDragged(mouseX, mouseY, hasShiftDown(), SESSION.gizmoEngine(),
                0, 0, this.width, this.height, true)) {
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        state.handleMouseReleased(mouseX, mouseY, button, SESSION.gizmoEngine(),
                CustomClientAssetCache::meshForHash, 0, 0, this.width, this.height, true);
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        LayoutMetrics m = state.layoutMetrics();
        if (mouseX >= m.sidebarX()) {
            if (mouseY >= m.outlinerTopY() && mouseY <= m.outlinerBottomY()) {
                state.scrollOutliner(scrollY);
            }
            return true;
        }
        state.zoomByScroll(scrollY);
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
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
        if (keyCode == GLFW.GLFW_KEY_F) { state.focusOnSelected(CustomClientAssetCache::meshForHash); return true; }
        if (keyCode == GLFW.GLFW_KEY_DELETE || keyCode == GLFW.GLFW_KEY_BACKSPACE) { state.deleteSelected(); return true; }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) { onClose(); return true; }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char ch, int modifiers) {
        if (state.appendRenameChar(ch)) return true;
        if (state.appendFieldChar(ch)) return true;
        return super.charTyped(ch, modifiers);
    }

    // ==================== Click Dispatch ====================

    private boolean isInFloatingToolBar(double mx, double my) {
        return hit(mx, my, FLOAT_BAR_X, FLOAT_BAR_Y, FLOAT_BAR_W, FLOAT_BAR_H);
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
        return false;
    }

    private boolean handleSidebarClick(double mx, double my, int button) {
        LayoutMetrics m = state.layoutMetrics();
        int x = m.sidebarX(), w = m.sidebarW();

        // 1. Bottom-right footer
        int fy = this.height - FOOTER_H;
        int pad = 6, impW = (int) ((w - pad * 2 - 4) * 0.62f);
        int texX = x + pad + impW + 4;
        int texW = w - (texX - x) - pad;
        int r1y = fy + 4;
        if (button == 0 && hit(mx, my, x + pad, r1y, impW, 18)) { openImportModelDialog(); return true; }
        if (button == 0 && hit(mx, my, texX, r1y, texW, 18)) { openImportTextureDialog(); return true; }
        int r2y = fy + 25;
        int halfW = (w - pad * 2 - 4) / 2;
        if (button == 0 && hit(mx, my, x + pad, r2y, halfW, 17)) { saveAndClose(); return true; }
        if (button == 0 && hit(mx, my, x + pad + halfW + 4, r2y, halfW, 17)) { onClose(); return true; }

        // 2. Transform fields
        int y = 19;
        String selBoxId = state.selectedCollisionBoxId();
        String selBoxOwner = state.selectedCollisionOwnerRootId();
        String selNodeId = state.selectedNodeId();
        int selKfIdx = state.selectedKeyframeIndex();
        boolean hasTarget = selBoxId != null || state.findNode(selNodeId) != null;
        if (hasTarget) {
            if (selBoxId != null) {
                CollisionBox cb = state.findCollisionBox(selBoxOwner, selBoxId);
                if (cb != null) {
                    if (button == 0 && tryHitVec3Row(mx, my, x, y, w, ModelWorkbenchEditorState.FIELD_POS_X,
                            cb.centerX() - 0.5f, cb.centerY(), cb.centerZ() - 0.5f)) return true;
                    y += 17;
                    if (button == 0 && tryHitVec3Row(mx, my, x, y, w, ModelWorkbenchEditorState.FIELD_SCALE_X,
                            cb.sizeX(), cb.sizeY(), cb.sizeZ())) return true;
                    y += 17;
                }
            } else if (selKfIdx >= 0) {
                Node top = state.findTopRoot(selNodeId);
                if (top != null && selKfIdx < top.doorKeyframes().size()) {
                    Keyframe kf = top.doorKeyframes().get(selKfIdx);
                    if (button == 0 && tryHitVec3Row(mx, my, x, y, w, ModelWorkbenchEditorState.FIELD_POS_X,
                            kf.posX(), kf.posY(), kf.posZ())) return true;
                    y += 17;
                    if (button == 0 && tryHitVec3Row(mx, my, x, y, w, ModelWorkbenchEditorState.FIELD_ROT_X,
                            kf.rotX(), kf.rotY(), kf.rotZ())) return true;
                    y += 17;
                    if (button == 0 && hit(mx, my, x + 38, y, 48, 15)) {
                        state.beginScrubField(ModelWorkbenchEditorState.FIELD_KEYFRAME_TIME, kf.time());
                        return true;
                    }
                    if (button == 0 && hit(mx, my, x + 90, y, w - 96, 15)) {
                        state.exitKeyframeEdit();
                        return true;
                    }
                    y += 18;
                }
            } else {
                Node n = state.findNode(selNodeId);
                if (n != null) {
                    if (button == 0 && tryHitVec3Row(mx, my, x, y, w, ModelWorkbenchEditorState.FIELD_POS_X,
                            n.posX(), n.posY(), n.posZ())) return true;
                    y += 17;
                    if (button == 0 && tryHitVec3Row(mx, my, x, y, w, ModelWorkbenchEditorState.FIELD_SCALE_X,
                            n.scaleX(), n.scaleY(), n.scaleZ())) return true;
                    y += 17;
                    if (button == 0 && tryHitVec3Row(mx, my, x, y, w, ModelWorkbenchEditorState.FIELD_PIVOT_X,
                            n.pivotX(), n.pivotY(), n.pivotZ())) return true;
                    y += 17;
                    if (button == 0 && tryHitVec3Row(mx, my, x, y, w, ModelWorkbenchEditorState.FIELD_ROT_X,
                            n.rotX(), n.rotY(), n.rotZ())) return true;
                    y += 17;
                }
            }
        } else {
            y += 16;
        }

        // 3. Top-level type & Door keyframes
        Node topRoot = state.findTopRoot(selBoxId != null ? selBoxOwner : selNodeId);
        if (topRoot != null) {
            y += 1;
            int bx = x + w - 98;
            if (button == 0 && hit(mx, my, bx, y + 2, 40, 13)) {
                state.setTopRootType(topRoot.id(), NodeType.STATIC);
                return true;
            }
            if (button == 0 && hit(mx, my, bx + 42, y + 2, 51, 13)) {
                state.setTopRootType(topRoot.id(), NodeType.DOOR);
                return true;
            }
            y += 20;

            if (topRoot.nodeType() == NodeType.DOOR) {
                int sliderX = x + 26;
                int sliderW = Math.max(48, w - 94);
                state.setDoorSliderBounds(sliderX, y, sliderW);

                if (button == 0 && hit(mx, my, x + 6, y, 16, 15)) {
                    state.toggleDoorPreviewPlaying();
                    return true;
                }
                if (button == 0 && hit(mx, my, sliderX - 2, y, sliderW + 4, 15)) {
                    state.beginDoorSliderDrag(mx, my);
                    return true;
                }
                int durX = sliderX + sliderW + 6;
                if (button == 0 && hit(mx, my, durX, y, 38, 15)) {
                    state.beginScrubField(ModelWorkbenchEditorState.FIELD_DOOR_DURATION, topRoot.doorDurationTicks());
                    return true;
                }
                y += 17;

                int kx = x + 6;
                List<Keyframe> kfs = topRoot.doorKeyframes();
                for (int i = 0; i < kfs.size() && kx < x + w - 50; i++) {
                    String lbl = Math.round(kfs.get(i).time() * 100f) + "%";
                    int kw = Math.max(28, AquaTheme.textWidth(this.font, lbl) + 15);
                    if (button == 0 && hit(mx, my, kx, y, kw, 15)) {
                        state.selectKeyframe(topRoot.id(), i);
                        return true;
                    }
                    kx += kw + 3;
                }
                int addX = x + w - 48;
                if (button == 0 && hit(mx, my, addX, y, 24, 15)) {
                    state.addDoorKeyframe(topRoot.id());
                    return true;
                }
                int delX = x + w - 22;
                if (button == 0 && hit(mx, my, delX, y, 16, 15)) {
                    state.deleteSelectedDoorKeyframe(topRoot.id());
                    return true;
                }
                y += 18;
            }
        }

        // 4. Outliner icon bar
        y += 1;
        int ax = x + w - (OUTLINER_ACTIONS.length * 18) - 4;
        for (int i = 0; i < OUTLINER_ACTIONS.length; i++) {
            if (button == 0 && hit(mx, my, ax, y + 1, 16, 15)) {
                state.executeOutlinerAction(OUTLINER_ACTIONS[i], hasShiftDown(), CustomClientAssetCache::meshForHash);
                return true;
            }
            ax += 18;
        }

        // 5. Outliner rows
        int outlinerTopY = y + 19;
        int outlinerBottomY = this.height - FOOTER_H - 2;
        state.setOutlinerBounds(outlinerTopY, outlinerBottomY);
        if (my >= outlinerTopY && my <= outlinerBottomY) {
            List<OutlinerRow> rows = state.outlinerRows();
            int rowH = ModelWorkbenchEditorState.ROW_H;
            int maxScroll = state.clampOutlinerScroll();
            int rowIdx = state.outlinerScroll() + (int) ((my - outlinerTopY) / rowH);
            if (rowIdx >= 0 && rowIdx < rows.size()) {
                OutlinerRow row = rows.get(rowIdx);
                int listRight = maxScroll > 0 ? (x + w - 9) : (x + w - 2);
                int eyeX = listRight - 16;
                int lockX = listRight - 30;
                if (button == 0 && mx >= eyeX && mx <= listRight) {
                    state.toggleRowVisibility(row);
                    return true;
                }
                if (button == 0 && !row.isCollisionBox() && mx >= lockX && mx < eyeX) {
                    state.toggleNodeLocked(row.id());
                    return true;
                }
                int chevX = x + 6 + row.depth() * 11;
                if (button == 0 && row.hasChildren() && mx >= chevX && mx <= chevX + 11) {
                    state.toggleGroupCollapsed(row.id());
                    return true;
                }
                if (button == 0) {
                    state.clickOutlinerRow(row);
                } else if (row.isCollisionBox()) {
                    state.selectCollisionBox(row.ownerRootId(), row.id());
                } else {
                    state.selectNode(row.id(), row.isTopLevel());
                }
                return true;
            }
        }
        return true;
    }

    private boolean tryHitVec3Row(double mx, double my, int x, int y, int sidebarW,
                                  int baseId, float vx, float vy, float vz) {
        int fx = x + 38, fw = vecFieldWidth(sidebarW);
        if (hit(mx, my, fx, y, fw, 15)) { state.beginScrubField(baseId, vx); return true; }
        if (hit(mx, my, fx + fw + 3, y, fw, 15)) { state.beginScrubField(baseId + 1, vy); return true; }
        if (hit(mx, my, fx + (fw + 3) * 2, y, fw, 15)) { state.beginScrubField(baseId + 2, vz); return true; }
        return false;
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
                    storeAndUploadBlobs(res.assetBlobs());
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
                    storeAndUploadBlobs(Map.of(entry.getKey(), entry.getValue()));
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

    private static void storeAndUploadBlobs(Map<String, byte[]> blobs) {
        if (blobs == null || blobs.isEmpty()) return;
        List<DynamicTextureSpec> dynamicTextures = new ArrayList<>();
        for (Map.Entry<String, byte[]> e : blobs.entrySet()) {
            String hash = e.getKey();
            byte[] bytes = e.getValue();
            if (hash == null || hash.isEmpty() || bytes == null || bytes.length == 0) continue;
            boolean isPng = bytes.length >= 8
                    && (bytes[0] & 0xFF) == 0x89
                    && bytes[1] == 'P'
                    && bytes[2] == 'N'
                    && bytes[3] == 'G';
            CustomClientAssetCache.putLocalBlob(hash, bytes);
            SESSION.receiveBlob(hash, bytes);
            CustomNetworkHandlers.sendAssetUpload(
                    isPng ? AssetKind.WORKBENCH_PNG : AssetKind.WORKBENCH_MESH, hash, bytes);
            if (isPng) {
                CustomClientAssetCache.DecodedRgba rgba = CustomClientAssetCache.rgbaForHash(hash);
                if (rgba != null) {
                    dynamicTextures.add(CustomClientAssetCache.toTextureSpec("paint:sm_" + hash, rgba));
                    dynamicTextures.add(CustomClientAssetCache.toTextureSpec("paint:sm_tr_" + hash, rgba));
                }
            }
        }
        ModelWorkbenchOverlay.submitDynamicTextures(dynamicTextures);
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
        state.commitActiveField();
        state.commitRename();
        CustomNetworkHandlers.sendWorkbenchApply(anchorPos, state.currentDraft());
        onClose();
    }

    // ==================== 2D GUI Drawing Primitives ====================

    private void drawWhiteButtonText(GuiGraphics gui, String text, float x, float y) {
        AquaTheme.drawText(gui, this.font, text, x, y, 0xFFFFFFFF);
    }

    private void drawWhiteButtonTextCentered(GuiGraphics gui, String text, int cx, float y) {
        AquaTheme.drawTextCentered(gui, this.font, text, cx, y, 0xFFFFFFFF);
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
