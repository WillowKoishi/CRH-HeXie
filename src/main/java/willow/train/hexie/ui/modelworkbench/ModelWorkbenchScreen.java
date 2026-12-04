package willow.train.hexie.ui.modelworkbench;

import com.mojang.blaze3d.systems.RenderSystem;
import java.awt.FileDialog;
import java.awt.Frame;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.modelworkbench.CollisionBoxEntry;
import willow.train.hexie.core.modelworkbench.DoorKeyframe;
import willow.train.hexie.core.modelworkbench.ExternalModelImporter;
import willow.train.hexie.core.modelworkbench.ModelWorkbenchConfig;
import willow.train.hexie.core.modelworkbench.WorkbenchMeshData;
import willow.train.hexie.core.modelworkbench.WorkbenchNode;
import willow.train.hexie.core.modelworkbench.WorkbenchNodeType;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;

/**
 * Native in-game Blockbench Light-Theme ({@code themes/light.bbtheme}) 3D Model Workbench ("忘了") screen.
 * Uses HeXie's anti-aliased Heiti typography ({@link AquaTheme}), crisp high-DPI vector icon atlas
 * ({@code workbench_icons.png}), and zero external windows or third-party browser dependencies.
 */
public final class ModelWorkbenchScreen extends Screen {

    enum ToolMode { MOVE, ROTATE, SCALE }

    private static final ResourceLocation ICONS = HexieConstants.asResource("textures/gui/workbench_icons.png");
    private static final int ICON_TEX_W = 256;
    private static final int ICON_TEX_H = 128;

    // Exact Blockbench official Light Theme (themes/light.bbtheme) palette
    private static final int BB_UI           = 0xF8FFFFFF; // --color-ui
    private static final int BB_BACK         = 0xF5F2F2F2; // --color-back
    private static final int BB_DARK         = 0xFFE6E6E6; // --color-dark
    private static final int BB_BORDER       = 0xFFC8C8C8; // --color-border
    private static final int BB_SELECTED_HOV = 0xFFECECEC; // --color-selected
    private static final int BB_ROW_ACTIVE   = 0xFFDCEBFF; // selected outliner row
    private static final int BB_BUTTON       = 0xFFE2E4E8; // --color-button (refined)
    private static final int BB_BUTTON_HOV   = 0xFFD4D8DF;
    private static final int BB_ACCENT       = 0xFF3E88F5; // Crisp Blockbench accent blue
    private static final int BB_ACCENT_DARK  = 0xFF2B73DE;
    private static final int BB_TEXT         = 0xFF343437; // --color-text
    private static final int BB_TEXT_STRONG  = 0xFF111111; // --color-light
    private static final int BB_TEXT_SUBTLE  = 0xFF6B6D72; // --color-subtle_text
    private static final int BB_DOOR_CYAN    = 0xFF1593B0;
    private static final int BB_COLLIDER_ORG = 0xFFDA8C1C;
    private static final int BB_SAVE_GREEN   = 0xFF289652;
    private static final int BB_AXIS_X       = 0xFFE84545;
    private static final int BB_AXIS_Y       = 0xFF47C45A;
    private static final int BB_AXIS_Z       = 0xFF3E90FF;

    private static final int SIDEBAR_MAX_W = 224;
    private static final int ROW_H = 17;

    private final BlockPos anchorPos;
    private ModelWorkbenchConfig draft;
    private final Deque<ModelWorkbenchConfig> undoStack = new ArrayDeque<>();
    private final Deque<ModelWorkbenchConfig> redoStack = new ArrayDeque<>();

    // Selection state
    private String selectedNodeId = null;
    private String selectedCollisionBoxId = null;
    private String selectedCollisionOwnerRootId = null;
    private int selectedKeyframeIndex = -1;
    private final Set<String> collapsedGroups = new HashSet<>();

    // Tool & view options
    private ToolMode toolMode = ToolMode.MOVE;
    private boolean showGrid = true;
    private boolean orthoLikeFov = false;

    // Door preview animation
    private float doorPreviewProgress = 0f;
    private boolean doorPreviewPlaying = false;
    private boolean doorPreviewDirectionOpen = true;
    private long lastFrameNanos = System.nanoTime();

    // Orbit camera state
    private double focusX, focusY, focusZ;
    private float camYawDeg = 225f;
    private float camPitchDeg = 24f;
    private double camDistance = 4.2;

    // Mouse drag state
    private enum DragKind { NONE, ORBIT, PAN, BALL_ORBIT, GIZMO, SCRUB_FIELD, DOOR_SLIDER }
    private DragKind dragKind = DragKind.NONE;
    private int hoveredGizmoAxis = ModelWorkbenchOverlayRenderer.AXIS_NONE;
    private int activeGizmoAxis = ModelWorkbenchOverlayRenderer.AXIS_NONE;
    private double dragStartX, dragStartY;
    private double lastMouseX, lastMouseY;
    private boolean draggedEnough = false;
    private ModelWorkbenchConfig dragStartDraft;

    // Numeric field editing / scrubbing
    private int activeFieldId = -1;
    private String fieldText = "";
    private int scrubFieldId = -1;
    private float scrubStartVal = 0f;

    // Inline renaming
    private String renamingId = null;
    private boolean renamingIsBox = false;
    private String renameText = "";
    private long lastClickMs = 0L;
    private String lastClickedRowId = null;

    // Scroll, tooltip, toast
    private int outlinerScroll = 0;
    private String hoverTooltip = null;
    private String statusMessage = "";
    private long statusExpireMs = 0L;
    private volatile boolean fileDialogBusy = false;

    // Layout geometry
    private int sidebarW = 216;
    private int sidebarX;
    private int outlinerTopY, outlinerBottomY;
    private int ballCx, ballCy, ballRadius = 26;
    private int doorSliderX, doorSliderY, doorSliderW;

    private record OutlinerRow(String id, String ownerRootId, String label, int depth,
                               boolean isGroup, boolean isCube, boolean isCollisionBox, boolean isTopLevel,
                               WorkbenchNodeType topType, boolean visible, boolean hasChildren) {}
    private List<OutlinerRow> cachedRows = List.of();

    public ModelWorkbenchScreen(BlockPos anchorPos, ModelWorkbenchConfig initial) {
        super(Component.translatable("gui.hexie.model_workbench.title"));
        this.anchorPos = anchorPos.immutable();
        this.draft = initial == null ? ModelWorkbenchConfig.EMPTY : initial;
        this.focusX = anchorPos.getX() + 0.5;
        this.focusY = anchorPos.getY() + 0.5;
        this.focusZ = anchorPos.getZ() + 0.5;
        if (!this.draft.roots().isEmpty()) {
            this.selectedNodeId = this.draft.roots().getFirst().id();
        }
    }

    private void updateLayoutMetrics() {
        this.sidebarW = Math.min(SIDEBAR_MAX_W, Math.max(178, Math.round(this.width * 0.38f)));
        this.sidebarX = this.width - this.sidebarW;
        this.ballCx = this.sidebarX - 36;
        this.ballCy = this.height - 42;
    }

    @Override
    protected void init() {
        ModelWorkbenchClientController.instance().setActiveScreen(this);
        updateLayoutMetrics();
    }

    @Override
    public void removed() {
        ModelWorkbenchClientController.instance().setActiveScreen(null);
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ==================== Accessors for Controller & Overlay Renderer ====================

    BlockPos anchorPos() { return anchorPos; }
    ModelWorkbenchConfig currentDraft() { return draft; }
    ToolMode transformTool() { return toolMode; }
    boolean showGrid() { return showGrid; }
    int hoveredGizmoAxis() { return hoveredGizmoAxis; }
    int activeGizmoAxis() { return activeGizmoAxis; }
    String selectedCollisionBoxId() { return selectedCollisionBoxId; }
    double cameraFov() { return orthoLikeFov ? 18.0 : 52.0; }

    float doorPreviewProgress() {
        if (selectedKeyframeIndex >= 0) {
            WorkbenchNode top = findTopRoot(selectedNodeId);
            if (top != null && top.nodeType() == WorkbenchNodeType.DOOR
                    && selectedKeyframeIndex < top.doorKeyframes().size()) {
                return top.doorKeyframes().get(selectedKeyframeIndex).time();
            }
        }
        return doorPreviewProgress;
    }

    void fillCameraState(double[] out6) {
        double effDist = orthoLikeFov ? camDistance * 2.8 : camDistance;
        double yawRad = Math.toRadians(camYawDeg);
        double pitchRad = Math.toRadians(camPitchDeg);
        double fx = -Math.sin(yawRad) * Math.cos(pitchRad);
        double fy = -Math.sin(pitchRad);
        double fz = Math.cos(yawRad) * Math.cos(pitchRad);
        // Shift camera slightly to the right so the focus point sits centered inside the visible viewport [0..sidebarX]!
        double rx = -fz, rz = fx;
        double rLen = Math.hypot(rx, rz);
        if (rLen > 1e-6) { rx /= rLen; rz /= rLen; } else { rx = -1; rz = 0; }
        double shiftFrac = this.width > 0 ? ((double) this.sidebarW / this.width) * 0.95 : 0.30;
        double aspect = this.height > 0 ? (double) this.width / this.height : 1.777;
        double halfViewW = effDist * Math.tan(Math.toRadians(cameraFov() * 0.5)) * aspect;
        double rightShift = halfViewW * shiftFrac;
        out6[0] = focusX - fx * effDist + rx * rightShift;
        out6[1] = focusY - fy * effDist;
        out6[2] = focusZ - fz * effDist + rz * rightShift;
        out6[3] = camYawDeg;
        out6[4] = camPitchDeg;
        out6[5] = cameraFov();
    }

    Vector3f activeGizmoWorldOrigin() {
        if (selectedCollisionBoxId != null) {
            CollisionBoxEntry cb = findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId);
            if (cb != null) {
                return new Vector3f(
                        anchorPos.getX() + cb.centerX(),
                        anchorPos.getY() + cb.centerY(),
                        anchorPos.getZ() + cb.centerZ());
            }
        }
        if (selectedNodeId == null) return null;
        Matrix4f m = worldMatrixOfNode(selectedNodeId);
        if (m == null) return null;
        WorkbenchNode n = findNode(selectedNodeId);
        if (n == null) return null;
        Vector3f p = new Vector3f(n.pivotX(), n.pivotY(), n.pivotZ());
        m.transformPosition(p);
        return p;
    }

    float[] selectedWorldBounds() {
        if (selectedCollisionBoxId != null || selectedNodeId == null) return null;
        WorkbenchNode node = findNode(selectedNodeId);
        if (node == null) return null;
        Matrix4f parentMat = parentWorldMatrixOfNode(selectedNodeId);
        if (parentMat == null) return null;
        float[] acc = new float[]{
                Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY
        };
        accumulateBounds(node, parentMat, acc);
        return Float.isFinite(acc[0]) ? acc : null;
    }

    // ==================== Main Render ====================

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Keep the live 3D Minecraft world crystal clear behind the Blockbench UI
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        updateDoorPreviewTick();
        updateLayoutMetrics();
        this.hoverTooltip = null;

        if (dragKind == DragKind.NONE && mouseX < sidebarX && !isInOrientationBall(mouseX, mouseY)) {
            hoveredGizmoAxis = ModelWorkbenchOverlayRenderer.pickGizmoAxis(
                    mouseX, mouseY, this.width, this.height, activeGizmoWorldOrigin(), toolMode);
        } else if (dragKind == DragKind.NONE) {
            hoveredGizmoAxis = ModelWorkbenchOverlayRenderer.AXIS_NONE;
        }

        // 1. Compact floating Blockbench Light toolbar (Move / Rotate / Scale | Undo / Redo | Grid)
        renderFloatingToolBar(gui, mouseX, mouseY);

        // 2. Blockbench 3D Orientation Ball at bottom-right of viewport
        renderOrientationBall(gui, mouseX, mouseY);

        // 3. Blockbench Light-Theme Right Sidebar
        renderRightSidebar(gui, mouseX, mouseY);

        // 4. Status toast (bottom-left, cleanly kept clear of the orientation ball!)
        if (!statusMessage.isEmpty() && System.currentTimeMillis() < statusExpireMs) {
            int maxTw = Math.max(80, ballCx - ballRadius - 18);
            String clipped = AquaTheme.trimText(this.font, statusMessage, maxTw - 12);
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

    private void updateDoorPreviewTick() {
        long now = System.nanoTime();
        float dt = Math.min(0.1f, (now - lastFrameNanos) / 1_000_000_000f);
        lastFrameNanos = now;
        if (doorPreviewPlaying) {
            WorkbenchNode top = findTopRoot(selectedNodeId);
            int durTicks = (top != null && top.nodeType() == WorkbenchNodeType.DOOR) ? top.doorDurationTicks() : 20;
            float speed = 20.0f / Math.max(2, durTicks);
            if (doorPreviewDirectionOpen) {
                doorPreviewProgress += dt * speed;
                if (doorPreviewProgress >= 1f) { doorPreviewProgress = 1f; doorPreviewDirectionOpen = false; }
            } else {
                doorPreviewProgress -= dt * speed;
                if (doorPreviewProgress <= 0f) { doorPreviewProgress = 0f; doorPreviewDirectionOpen = true; }
            }
        }
    }

    private void renderFloatingToolBar(GuiGraphics gui, int mx, int my) {
        int x = 8, y = 8, btn = 20, gap = 2;
        int totalW = btn * 6 + gap * 5 + 14;
        // Soft drop shadow + clean Blockbench light toolbar strip
        gui.fill(x + 1, y + 2, x + totalW + 1, y + btn + 5, 0x24000000);
        gui.fill(x, y, x + totalW, y + btn + 4, BB_UI);
        drawBorder(gui, x, y, totalW, btn + 4, BB_BORDER);

        int[] iconCols = {0, 1, 2, 3, 4, 5};
        String[] tips = {"移动工具 (V)", "旋转工具 (R)", "缩放工具 (S)", "撤销 (Ctrl+Z)", "重做 (Ctrl+Y)", "显示/隐藏参考网格"};

        int cx = x + 3;
        for (int i = 0; i < 6; i++) {
            if (i == 3 || i == 5) {
                gui.fill(cx + 1, y + 4, cx + 2, y + btn, BB_BORDER);
                cx += 4;
            }
            boolean active = (i == 0 && toolMode == ToolMode.MOVE)
                    || (i == 1 && toolMode == ToolMode.ROTATE)
                    || (i == 2 && toolMode == ToolMode.SCALE)
                    || (i == 5 && showGrid);
            boolean hov = hit(mx, my, cx, y + 2, btn, btn);
            if (active) {
                gui.fill(cx, y + 2, cx + btn, y + 2 + btn, BB_ROW_ACTIVE);
                drawBorder(gui, cx, y + 2, btn, btn, BB_ACCENT);
            } else if (hov) {
                gui.fill(cx, y + 2, cx + btn, y + 2 + btn, BB_SELECTED_HOV);
            }
            drawIcon(gui, iconCols[i], 0, cx + 3, y + 5, 14);
            if (hov) hoverTooltip = tips[i];
            cx += btn + gap;
        }
    }

    /** Renders the crisp anti-aliased Blockbench 3D Orientation Ball at bottom-right of viewport (no dark blocky disc!). */
    private void renderOrientationBall(GuiGraphics gui, int mx, int my) {
        int cx = ballCx, cy = ballCy, r = ballRadius;
        if (isInOrientationBall(mx, my)) {
            drawSmoothCircle(gui, cx, cy, r + 4, 0x28FFFFFF, false);
        }

        double yaw = Math.toRadians(camYawDeg);
        double pitch = Math.toRadians(camPitchDeg);
        double fx = -Math.sin(yaw) * Math.cos(pitch);
        double fy = -Math.sin(pitch);
        double fz = Math.cos(yaw) * Math.cos(pitch);
        double rx = -fz, rz = fx;
        double rLen = Math.hypot(rx, rz);
        if (rLen > 1e-6) { rx /= rLen; rz /= rLen; } else { rx = -1; rz = 0; }
        double ux = -rz * fy, uy = rz * fx - rx * fz, uz = rx * fy;

        record BallAxis(String label, int color, boolean positive, float sx, float sy, float depth) {}
        double[][] dirs = {{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        String[] names = {"X", "-X", "Y", "-Y", "Z", "-Z"};
        int[] cols = {BB_AXIS_X, 0xCCEA8B8B, BB_AXIS_Y, 0xCC8AD896, BB_AXIS_Z, 0xCC8BB8FA};
        var items = new ArrayList<BallAxis>(6);
        for (int i = 0; i < 6; i++) {
            double vx = dirs[i][0], vy = dirs[i][1], vz = dirs[i][2];
            float sx = (float) (cx + (vx * rx + vz * rz) * (r - 7));
            float sy = (float) (cy - (vx * ux + vy * uy + vz * uz) * (r - 7));
            float depth = (float) (vx * fx + vy * fy + vz * fz);
            items.add(new BallAxis(names[i], cols[i], (i % 2 == 0), sx, sy, depth));
        }
        items.sort((a, b) -> Float.compare(b.depth, a.depth));

        for (var a : items) {
            if (a.positive) drawLine2D(gui, cx, cy, Math.round(a.sx), Math.round(a.sy), a.color);
            int dotR = a.positive ? 7 : 5;
            boolean dotHov = Math.hypot(mx - a.sx, my - a.sy) <= dotR + 2;
            if (dotHov) drawSmoothCircle(gui, Math.round(a.sx), Math.round(a.sy), dotR + 1, BB_TEXT_STRONG, false);
            drawSmoothCircle(gui, Math.round(a.sx), Math.round(a.sy), dotR, a.color, !a.positive);
            if (a.positive || dotHov) {
                AquaTheme.drawTextCentered(gui, this.font, a.label, Math.round(a.sx), Math.round(a.sy) - 4.5f, 0xFFFFFFFF);
            }
        }

        // Clean Perspective / Ortho pill below the ball
        int px = cx - 20, py = cy + r + 3;
        boolean pHov = hit(mx, my, px, py, 40, 13);
        gui.fill(px, py, px + 40, py + 13, pHov ? BB_UI : BB_BACK);
        drawBorder(gui, px, py, 40, 13, BB_BORDER);
        AquaTheme.drawTextCentered(gui, this.font, orthoLikeFov ? "正交" : "透视", cx, py + 2.5f, BB_TEXT);
        if (pHov) hoverTooltip = "切换透视 / 准正交视角";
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

    private void renderRightSidebar(GuiGraphics gui, int mx, int my) {
        int x = sidebarX, w = this.sidebarW;
        // Soft left drop shadow + pure white Blockbench Light sidebar
        gui.fill(x - 3, 0, x, this.height, 0x18000000);
        gui.fill(x, 0, x + w, this.height, BB_UI);
        gui.fill(x, 0, x + 1, this.height, BB_BORDER);

        int y = 0;

        // ===== 1. Transform Section (变换) — exact Blockbench Light layout =====
        gui.fill(x + 1, y, x + w, y + 17, BB_BACK);
        gui.fill(x + 1, y + 16, x + w, y + 17, BB_BORDER);
        String headerTitle = "变换";
        int headerCol = BB_TEXT_STRONG;
        if (selectedCollisionBoxId != null) {
            headerTitle = "变换 · 碰撞箱";
            headerCol = BB_COLLIDER_ORG;
        } else if (selectedKeyframeIndex >= 0) {
            WorkbenchNode top = findTopRoot(selectedNodeId);
            if (top != null && selectedKeyframeIndex < top.doorKeyframes().size()) {
                int pct = Math.round(top.doorKeyframes().get(selectedKeyframeIndex).time() * 100f);
                headerTitle = "车门关键帧 · " + pct + "%";
                headerCol = BB_DOOR_CYAN;
            }
        }
        AquaTheme.drawText(gui, this.font, headerTitle, x + 7, y + 4.5f, headerCol);
        y += 19;

        boolean hasTarget = selectedCollisionBoxId != null || findNode(selectedNodeId) != null;
        if (hasTarget) {
            if (selectedCollisionBoxId != null) {
                CollisionBoxEntry cb = findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId);
                if (cb != null) {
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "位置", 0, cb.centerX() - 0.5f, cb.centerY(), cb.centerZ() - 0.5f);
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "尺寸", 3, cb.sizeX(), cb.sizeY(), cb.sizeZ());
                }
            } else if (selectedKeyframeIndex >= 0) {
                WorkbenchNode top = findTopRoot(selectedNodeId);
                if (top != null && selectedKeyframeIndex < top.doorKeyframes().size()) {
                    DoorKeyframe kf = top.doorKeyframes().get(selectedKeyframeIndex);
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "位移", 0, kf.posX(), kf.posY(), kf.posZ());
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "旋转", 9, kf.rotX(), kf.rotY(), kf.rotZ());
                    AquaTheme.drawText(gui, this.font, "时间", x + 7, y + 3.5f, BB_TEXT_SUBTLE);
                    renderNumericBox(gui, mx, my, x + 38, y, 48, 15, 13, kf.time(), BB_DOOR_CYAN);
                    int doneX = x + 90, doneW = w - 96;
                    boolean exitHov = hit(mx, my, doneX, y, doneW, 15);
                    gui.fill(doneX, y, doneX + doneW, y + 15, exitHov ? BB_ACCENT_DARK : BB_ACCENT);
                    drawWhiteButtonTextCentered(gui, "完成帧编辑", doneX + doneW / 2, y + 3.5f);
                    y += 18;
                }
            } else {
                WorkbenchNode n = findNode(selectedNodeId);
                if (n != null) {
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "位置", 0, n.posX(), n.posY(), n.posZ());
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "缩放", 3, n.scaleX(), n.scaleY(), n.scaleZ());
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "枢轴", 6, n.pivotX(), n.pivotY(), n.pivotZ());
                    y = renderBlockbenchVec3Section(gui, mx, my, x, y, "旋转", 9, n.rotX(), n.rotY(), n.rotZ());
                }
            }
        } else {
            AquaTheme.drawText(gui, this.font, "未选中元素", x + 8, y + 2, BB_TEXT_SUBTLE);
            y += 16;
        }

        // ===== 2. Top-Level Role & Moving Door Keyframes =====
        WorkbenchNode topRoot = findTopRoot(selectedCollisionBoxId != null ? selectedCollisionOwnerRootId : selectedNodeId);
        if (topRoot != null) {
            gui.fill(x + 1, y, x + w, y + 1, BB_BORDER);
            y += 1;
            gui.fill(x + 1, y, x + w, y + 18, BB_BACK);
            gui.fill(x + 1, y + 17, x + w, y + 18, BB_BORDER);
            AquaTheme.drawText(gui, this.font, "顶层类型", x + 7, y + 4.5f, BB_TEXT_STRONG);

            int bx = x + w - 98;
            boolean isStatic = topRoot.nodeType() == WorkbenchNodeType.STATIC;
            gui.fill(bx, y + 2, bx + 40, y + 15, isStatic ? BB_ACCENT : BB_UI);
            drawBorder(gui, bx, y + 2, 40, 13, isStatic ? BB_ACCENT_DARK : BB_BORDER);
            if (isStatic) drawWhiteButtonTextCentered(gui, "固定", bx + 20, y + 4.5f);
            else AquaTheme.drawTextCentered(gui, this.font, "固定", bx + 20, y + 4.5f, BB_TEXT);

            gui.fill(bx + 42, y + 2, bx + 93, y + 15, !isStatic ? BB_DOOR_CYAN : BB_UI);
            drawBorder(gui, bx + 42, y + 2, 51, 13, !isStatic ? 0xFF15859E : BB_BORDER);
            if (!isStatic) drawWhiteButtonTextCentered(gui, "运动车门", bx + 67, y + 4.5f);
            else AquaTheme.drawTextCentered(gui, this.font, "运动车门", bx + 67, y + 4.5f, BB_TEXT);
            y += 20;

            if (topRoot.nodeType() == WorkbenchNodeType.DOOR) {
                int playX = x + 6;
                boolean playHov = hit(mx, my, playX, y, 16, 15);
                gui.fill(playX, y, playX + 16, y + 15, playHov ? BB_SELECTED_HOV : BB_BACK);
                drawBorder(gui, playX, y, 16, 15, BB_BORDER);
                drawIcon(gui, doorPreviewPlaying ? 6 : 5, 2, playX + 2, y + 1, 12);
                if (playHov) hoverTooltip = doorPreviewPlaying ? "暂停预览" : "播放开关门预览";

                this.doorSliderX = x + 26;
                this.doorSliderY = y;
                this.doorSliderW = Math.max(48, w - 94);
                gui.fill(doorSliderX, y + 5, doorSliderX + doorSliderW, y + 9, BB_DARK);
                float curProg = doorPreviewProgress();
                int knobX = doorSliderX + Math.round(curProg * (doorSliderW - 7));
                gui.fill(doorSliderX, y + 5, knobX + 3, y + 9, BB_DOOR_CYAN);
                gui.fill(knobX, y + 2, knobX + 7, y + 12, BB_UI);
                drawBorder(gui, knobX, y + 2, 7, 10, BB_DOOR_CYAN);

                int durX = doorSliderX + doorSliderW + 6;
                renderNumericBox(gui, mx, my, durX, y, 38, 15, 12, topRoot.doorDurationTicks(), BB_DOOR_CYAN);
                AquaTheme.drawText(gui, this.font, "t", durX + 41, y + 3.5f, BB_TEXT_SUBTLE);
                y += 17;

                int kx = x + 6;
                var kfs = topRoot.doorKeyframes();
                for (int i = 0; i < kfs.size() && kx < x + w - 50; i++) {
                    String lbl = Math.round(kfs.get(i).time() * 100f) + "%";
                    int kw = Math.max(28, AquaTheme.textWidth(this.font, lbl) + 15);
                    boolean kSel = (selectedKeyframeIndex == i);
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

        int[][] actIcons = {{0,1},{2,1},{3,1},{7,0},{4,2},{2,2},{3,2}};
        String[] actTips = {
                "新建组 (Shift+点击嵌套子组)",
                "添加基础立方体",
                "为当前顶层组添加跨格碰撞箱",
                "按模型包围盒自动贴合生成碰撞箱",
                "移入组 / 移出到顶层",
                "复制选中项 (Ctrl+D)",
                "删除选中项 (Delete)"
        };
        int ax = x + w - (actIcons.length * 18) - 4;
        for (int i = 0; i < actIcons.length; i++) {
            boolean hov = hit(mx, my, ax, y + 1, 16, 15);
            if (hov) {
                gui.fill(ax, y + 1, ax + 16, y + 16, i == 6 ? 0xFFFCE4E4 : BB_SELECTED_HOV);
                drawBorder(gui, ax, y + 1, 16, 15, BB_BORDER);
                hoverTooltip = actTips[i];
            }
            drawIcon(gui, actIcons[i][0], actIcons[i][1], ax + 2, y + 3, 12);
            ax += 18;
        }
        y += 19;

        int footerH = 46;
        this.outlinerTopY = y;
        this.outlinerBottomY = this.height - footerH - 2;

        this.cachedRows = buildOutlinerRows();
        int visibleRows = Math.max(1, (outlinerBottomY - outlinerTopY) / ROW_H);
        int maxScroll = Math.max(0, cachedRows.size() - visibleRows);
        outlinerScroll = Math.max(0, Math.min(maxScroll, outlinerScroll));
        int listRight = maxScroll > 0 ? (x + w - 9) : (x + w - 2);

        gui.enableScissor(x + 1, outlinerTopY, x + w, outlinerBottomY);
        int ry = outlinerTopY;
        for (int i = outlinerScroll; i < cachedRows.size() && ry < outlinerBottomY; i++) {
            OutlinerRow row = cachedRows.get(i);
            boolean sel = row.isCollisionBox
                    ? row.id.equals(selectedCollisionBoxId)
                    : (selectedCollisionBoxId == null && row.id.equals(selectedNodeId));
            boolean hov = hit(mx, my, x + 1, ry, listRight - (x + 1), ROW_H);
            if (sel) {
                gui.fill(x + 1, ry, listRight, ry + ROW_H, BB_ROW_ACTIVE);
                gui.fill(x + 1, ry, x + 3, ry + ROW_H, BB_ACCENT);
            } else if (hov) {
                gui.fill(x + 1, ry, listRight, ry + ROW_H, BB_SELECTED_HOV);
            }

            int indent = x + 6 + row.depth * 11;
            if (row.hasChildren) {
                boolean collapsed = collapsedGroups.contains(row.id);
                drawIcon(gui, collapsed ? 1 : 0, 3, indent, ry + 3, 10);
            }
            indent += 11;

            if (row.isCollisionBox) drawIcon(gui, 3, 1, indent, ry + 2, 12);
            else if (row.isGroup) drawIcon(gui, 0, 1, indent, ry + 2, 12);
            else if (row.isCube) drawIcon(gui, 2, 1, indent, ry + 2, 12);
            else drawIcon(gui, 1, 1, indent, ry + 2, 12);
            indent += 14;

            if (row.isTopLevel && row.topType == WorkbenchNodeType.DOOR) {
                drawIcon(gui, 7, 1, indent, ry + 2, 12);
                indent += 14;
            }

            int eyeX = listRight - 16;
            int maxLabelW = Math.max(20, eyeX - indent - 4);
            if (row.id.equals(renamingId)) {
                gui.fill(indent - 2, ry + 1, eyeX - 2, ry + ROW_H - 1, BB_UI);
                drawBorder(gui, indent - 2, ry + 1, (eyeX - 2) - (indent - 2), ROW_H - 2, BB_ACCENT);
                AquaTheme.drawText(gui, this.font, AquaTheme.trimText(this.font, renameText + "|", maxLabelW),
                        indent, ry + 4f, BB_TEXT_STRONG);
            } else {
                int col = row.visible ? (sel ? BB_TEXT_STRONG : BB_TEXT) : 0xFFA2A6AE;
                AquaTheme.drawText(gui, this.font, AquaTheme.trimText(this.font, row.label, maxLabelW),
                        indent, ry + 4f, col);
            }

            boolean eyeHov = hit(mx, my, eyeX, ry, 16, ROW_H);
            drawIcon(gui, row.visible ? 4 : 5, 1, eyeX + 2, ry + 2, 12);
            if (eyeHov) hoverTooltip = row.visible ? "隐藏" : "显示";
            ry += ROW_H;
        }
        gui.disableScissor();

        if (maxScroll > 0) {
            AquaTheme.drawVerticalScrollbar(gui, x + w - 7, outlinerTopY + 1,
                    outlinerBottomY - outlinerTopY - 2, outlinerScroll, maxScroll, visibleRows, cachedRows.size());
        }

        if (cachedRows.isEmpty()) {
            AquaTheme.drawTextCentered(gui, this.font, "点击右下角「导入模型」开始",
                    x + w / 2, outlinerTopY + 16, BB_TEXT_SUBTLE);
        }

        // ===== 4. Bottom-Right Action Footer (导入模型设在右下角!) =====
        int fy = this.height - footerH;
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
        int impContentW = 14 + AquaTheme.textWidth(this.font, fileDialogBusy ? "导入中..." : "导入模型");
        int impIx = x + pad + (impW - impContentW) / 2;
        drawIcon(gui, 0, 2, impIx, r1y + 3, 12);
        drawWhiteButtonText(gui, fileDialogBusy ? "导入中..." : "导入模型", impIx + 15, r1y + 4.5f);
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

    private void drawWhiteButtonText(GuiGraphics gui, String text, float x, float y) {
        AquaTheme.drawText(gui, this.font, text, x, y, 0xFFFFFFFF);
    }

    private void drawWhiteButtonTextCentered(GuiGraphics gui, String text, int cx, float y) {
        AquaTheme.drawTextCentered(gui, this.font, text, cx, y, 0xFFFFFFFF);
    }

    private int vecFieldWidth() {
        return Math.max(40, (this.sidebarW - 44 - 6) / 3);
    }

    private int renderBlockbenchVec3Section(GuiGraphics gui, int mx, int my, int x, int y,
                                            String label, int baseFieldId, float vx, float vy, float vz) {
        AquaTheme.drawText(gui, this.font, label, x + 7, y + 3f, BB_TEXT_SUBTLE);
        int fx = x + 38;
        int fw = vecFieldWidth();
        renderNumericBox(gui, mx, my, fx, y, fw, 15, baseFieldId, vx, BB_AXIS_X);
        renderNumericBox(gui, mx, my, fx + fw + 3, y, fw, 15, baseFieldId + 1, vy, BB_AXIS_Y);
        renderNumericBox(gui, mx, my, fx + (fw + 3) * 2, y, fw, 15, baseFieldId + 2, vz, BB_AXIS_Z);
        return y + 17;
    }

    private void renderNumericBox(GuiGraphics gui, int mx, int my, int x, int y, int w, int h,
                                  int fieldId, float val, int axisColor) {
        boolean focused = (activeFieldId == fieldId);
        boolean hov = hit(mx, my, x, y, w, h);
        gui.fill(x, y, x + w, y + h, focused ? 0xFFF3F8FF : BB_UI);
        drawBorder(gui, x, y, w, h, focused ? BB_ACCENT : (hov ? 0xFFA5ABB5 : BB_BORDER));
        // Clean 2px RGB axis color indicator bar on left (matching Blockbench Light screenshot!)
        gui.fill(x + 1, y + 1, x + 3, y + h - 1, axisColor);
        String txt = focused ? (fieldText + "|") : formatNum(val);
        AquaTheme.drawText(gui, this.font, AquaTheme.trimText(this.font, txt, w - 7), x + 5, y + 3.5f, BB_TEXT_STRONG);
    }

    private static void drawIcon(GuiGraphics gui, int col, int row, int x, int y, int size) {
        RenderSystem.enableBlend();
        gui.blit(ICONS, x, y, size, size, col * 32f, row * 32f, 32, 32, ICON_TEX_W, ICON_TEX_H);
        RenderSystem.disableBlend();
    }

    // ==================== Mouse & Keyboard Input ====================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        this.lastMouseX = mouseX;
        this.lastMouseY = mouseY;
        this.dragStartX = mouseX;
        this.dragStartY = mouseY;
        this.draggedEnough = false;

        if (activeFieldId != -1) commitActiveField();
        if (renamingId != null) commitRename();

        if (button == 0 && handleFloatingToolClick(mouseX, mouseY)) return true;
        if (mouseX >= sidebarX) return handleSidebarClick(mouseX, mouseY, button);

        int px = ballCx - 20, py = ballCy + ballRadius + 3;
        if (button == 0 && hit(mouseX, mouseY, px, py, 40, 13)) {
            orthoLikeFov = !orthoLikeFov;
            return true;
        }
        if (button == 0 && isInOrientationBall(mouseX, mouseY)) {
            if (tryClickOrientationBallAxis(mouseX, mouseY)) return true;
            dragKind = DragKind.BALL_ORBIT;
            return true;
        }

        if (button == 0) {
            int axis = ModelWorkbenchOverlayRenderer.pickGizmoAxis(
                    mouseX, mouseY, this.width, this.height, activeGizmoWorldOrigin(), toolMode);
            if (axis != ModelWorkbenchOverlayRenderer.AXIS_NONE) {
                activeGizmoAxis = axis;
                dragStartDraft = draft;
                dragKind = DragKind.GIZMO;
                return true;
            }
            dragKind = DragKind.ORBIT;
            return true;
        } else if (button == 1 || button == 2) {
            dragKind = DragKind.PAN;
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        double moveX = mouseX - lastMouseX;
        double moveY = mouseY - lastMouseY;
        lastMouseX = mouseX;
        lastMouseY = mouseY;
        if (Math.hypot(mouseX - dragStartX, mouseY - dragStartY) > 3.0) draggedEnough = true;

        switch (dragKind) {
            case ORBIT, BALL_ORBIT -> {
                camYawDeg = wrapYaw(camYawDeg + (float) moveX * 0.45f);
                camPitchDeg = clampPitch(camPitchDeg + (float) moveY * 0.45f);
                return true;
            }
            case PAN -> { panCamera(moveX, moveY); return true; }
            case GIZMO -> { applyGizmoDrag(moveX, moveY); return true; }
            case SCRUB_FIELD -> {
                if (draggedEnough && scrubFieldId >= 0) {
                    boolean fine = hasShiftDown();
                    float rate = (scrubFieldId >= 9 && scrubFieldId <= 11) ? (fine ? 0.25f : 1.0f)
                            : (scrubFieldId == 12 ? 0.2f : (fine ? 0.005f : 0.02f));
                    applyFieldValue(scrubFieldId, scrubStartVal + (float) (mouseX - dragStartX) * rate, false);
                }
                return true;
            }
            case DOOR_SLIDER -> { updateDoorSliderFromMouse(mouseX); return true; }
            default -> {}
        }
        return super.mouseDragged(mouseX, mouseY, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (dragKind == DragKind.GIZMO) {
            if (dragStartDraft != null && dragStartDraft != draft) pushUndoSnapshot(dragStartDraft);
            activeGizmoAxis = ModelWorkbenchOverlayRenderer.AXIS_NONE;
            dragStartDraft = null;
        } else if (dragKind == DragKind.SCRUB_FIELD) {
            if (!draggedEnough && scrubFieldId >= 0) {
                activeFieldId = scrubFieldId;
                fieldText = formatNum(scrubStartVal);
            } else if (dragStartDraft != null && dragStartDraft != draft) {
                pushUndoSnapshot(dragStartDraft);
            }
            scrubFieldId = -1;
            dragStartDraft = null;
        } else if (dragKind == DragKind.ORBIT && !draggedEnough && button == 0 && mouseX < sidebarX) {
            pickObjectInViewport(mouseX, mouseY);
        }
        dragKind = DragKind.NONE;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX >= sidebarX) {
            if (mouseY >= outlinerTopY && mouseY <= outlinerBottomY) {
                outlinerScroll -= (int) Math.signum(scrollY) * 2;
            }
            return true;
        }
        double factor = scrollY > 0 ? 0.86 : 1.16;
        camDistance = Math.max(0.6, Math.min(64.0, camDistance * factor));
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (renamingId != null) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) { commitRename(); return true; }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) { renamingId = null; return true; }
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE && !renameText.isEmpty()) {
                renameText = renameText.substring(0, renameText.length() - 1);
            }
            return true;
        }
        if (activeFieldId != -1) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) { commitActiveField(); return true; }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) { activeFieldId = -1; return true; }
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE && !fieldText.isEmpty()) {
                fieldText = fieldText.substring(0, fieldText.length() - 1);
            }
            return true;
        }

        boolean ctrl = hasControlDown();
        if (ctrl && keyCode == GLFW.GLFW_KEY_Z) { undo(); return true; }
        if (ctrl && keyCode == GLFW.GLFW_KEY_Y) { redo(); return true; }
        if (ctrl && keyCode == GLFW.GLFW_KEY_D) { duplicateSelected(); return true; }
        if (ctrl && keyCode == GLFW.GLFW_KEY_S) { saveAndClose(); return true; }

        if (keyCode == GLFW.GLFW_KEY_V) { toolMode = ToolMode.MOVE; return true; }
        if (keyCode == GLFW.GLFW_KEY_R) { toolMode = ToolMode.ROTATE; return true; }
        if (keyCode == GLFW.GLFW_KEY_S) { toolMode = ToolMode.SCALE; return true; }
        if (keyCode == GLFW.GLFW_KEY_F) { focusOnSelected(); return true; }
        if (keyCode == GLFW.GLFW_KEY_DELETE || keyCode == GLFW.GLFW_KEY_BACKSPACE) { deleteSelected(); return true; }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) { onClose(); return true; }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char ch, int modifiers) {
        if (renamingId != null) {
            if (ch >= 32 && renameText.length() < 48) renameText += ch;
            return true;
        }
        if (activeFieldId != -1) {
            if ((ch >= '0' && ch <= '9') || ch == '-' || ch == '.' || ch == '+') {
                if (fieldText.length() < 16) fieldText += ch;
            }
            return true;
        }
        return super.charTyped(ch, modifiers);
    }

    // ==================== Click Dispatch ====================

    private boolean handleFloatingToolClick(double mx, double my) {
        int x = 8, y = 8, btn = 20, gap = 2;
        int cx = x + 3;
        for (int i = 0; i < 6; i++) {
            if (i == 3 || i == 5) cx += 4;
            if (hit(mx, my, cx, y + 2, btn, btn)) {
                switch (i) {
                    case 0 -> toolMode = ToolMode.MOVE;
                    case 1 -> toolMode = ToolMode.ROTATE;
                    case 2 -> toolMode = ToolMode.SCALE;
                    case 3 -> undo();
                    case 4 -> redo();
                    case 5 -> showGrid = !showGrid;
                }
                return true;
            }
            cx += btn + gap;
        }
        return false;
    }

    private boolean handleSidebarClick(double mx, double my, int button) {
        int x = sidebarX, w = this.sidebarW;

        // 1. Bottom-right footer
        int footerH = 46;
        int fy = this.height - footerH;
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
        boolean hasTarget = selectedCollisionBoxId != null || findNode(selectedNodeId) != null;
        if (hasTarget) {
            if (selectedCollisionBoxId != null) {
                CollisionBoxEntry cb = findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId);
                if (cb != null) {
                    if (tryHitVec3Row(mx, my, x, y, 0, cb.centerX() - 0.5f, cb.centerY(), cb.centerZ() - 0.5f)) return true;
                    y += 17;
                    if (tryHitVec3Row(mx, my, x, y, 3, cb.sizeX(), cb.sizeY(), cb.sizeZ())) return true;
                    y += 17;
                }
            } else if (selectedKeyframeIndex >= 0) {
                WorkbenchNode top = findTopRoot(selectedNodeId);
                if (top != null && selectedKeyframeIndex < top.doorKeyframes().size()) {
                    DoorKeyframe kf = top.doorKeyframes().get(selectedKeyframeIndex);
                    if (tryHitVec3Row(mx, my, x, y, 0, kf.posX(), kf.posY(), kf.posZ())) return true;
                    y += 17;
                    if (tryHitVec3Row(mx, my, x, y, 9, kf.rotX(), kf.rotY(), kf.rotZ())) return true;
                    y += 17;
                    if (hit(mx, my, x + 38, y, 48, 15)) { beginScrubField(13, kf.time()); return true; }
                    if (hit(mx, my, x + 90, y, w - 96, 15)) { selectedKeyframeIndex = -1; return true; }
                    y += 18;
                }
            } else {
                WorkbenchNode n = findNode(selectedNodeId);
                if (n != null) {
                    if (tryHitVec3Row(mx, my, x, y, 0, n.posX(), n.posY(), n.posZ())) return true;
                    y += 17;
                    if (tryHitVec3Row(mx, my, x, y, 3, n.scaleX(), n.scaleY(), n.scaleZ())) return true;
                    y += 17;
                    if (tryHitVec3Row(mx, my, x, y, 6, n.pivotX(), n.pivotY(), n.pivotZ())) return true;
                    y += 17;
                    if (tryHitVec3Row(mx, my, x, y, 9, n.rotX(), n.rotY(), n.rotZ())) return true;
                    y += 17;
                }
            }
        } else {
            y += 16;
        }

        // 3. Top-level type & Door keyframes
        WorkbenchNode topRoot = findTopRoot(selectedCollisionBoxId != null ? selectedCollisionOwnerRootId : selectedNodeId);
        if (topRoot != null) {
            y += 1;
            int bx = x + w - 98;
            if (button == 0 && hit(mx, my, bx, y + 2, 40, 13)) {
                setTopRootType(topRoot.id(), WorkbenchNodeType.STATIC);
                selectedKeyframeIndex = -1;
                return true;
            }
            if (button == 0 && hit(mx, my, bx + 42, y + 2, 51, 13)) {
                setTopRootType(topRoot.id(), WorkbenchNodeType.DOOR);
                return true;
            }
            y += 20;

            if (topRoot.nodeType() == WorkbenchNodeType.DOOR) {
                if (button == 0 && hit(mx, my, x + 6, y, 16, 15)) {
                    doorPreviewPlaying = !doorPreviewPlaying;
                    selectedKeyframeIndex = -1;
                    return true;
                }
                if (button == 0 && hit(mx, my, doorSliderX - 2, doorSliderY, doorSliderW + 4, 15)) {
                    doorPreviewPlaying = false;
                    selectedKeyframeIndex = -1;
                    dragKind = DragKind.DOOR_SLIDER;
                    updateDoorSliderFromMouse(mx);
                    return true;
                }
                int durX = doorSliderX + doorSliderW + 6;
                if (button == 0 && hit(mx, my, durX, y, 38, 15)) {
                    beginScrubField(12, topRoot.doorDurationTicks());
                    return true;
                }
                y += 17;

                int kx = x + 6;
                var kfs = topRoot.doorKeyframes();
                for (int i = 0; i < kfs.size() && kx < x + w - 50; i++) {
                    String lbl = Math.round(kfs.get(i).time() * 100f) + "%";
                    int kw = Math.max(28, AquaTheme.textWidth(this.font, lbl) + 15);
                    if (button == 0 && hit(mx, my, kx, y, kw, 15)) {
                        selectedCollisionBoxId = null;
                        selectedNodeId = topRoot.id();
                        selectedKeyframeIndex = (selectedKeyframeIndex == i) ? -1 : i;
                        doorPreviewPlaying = false;
                        doorPreviewProgress = kfs.get(i).time();
                        return true;
                    }
                    kx += kw + 3;
                }
                int addX = x + w - 48;
                if (button == 0 && hit(mx, my, addX, y, 24, 15)) { addDoorKeyframe(topRoot.id()); return true; }
                int delX = x + w - 22;
                if (button == 0 && hit(mx, my, delX, y, 16, 15)) { deleteSelectedDoorKeyframe(topRoot.id()); return true; }
                y += 18;
            }
        }

        // 4. Outliner icon bar
        y += 1;
        int ax = x + w - (7 * 18) - 4;
        for (int i = 0; i < 7; i++) {
            if (button == 0 && hit(mx, my, ax, y + 1, 16, 15)) {
                switch (i) {
                    case 0 -> addGroup();
                    case 1 -> addCube();
                    case 2 -> addCollisionBox(false);
                    case 3 -> addCollisionBox(true);
                    case 4 -> reparentSelectedIntoGroup();
                    case 5 -> duplicateSelected();
                    case 6 -> deleteSelected();
                }
                return true;
            }
            ax += 18;
        }

        // 5. Outliner rows
        if (my >= outlinerTopY && my <= outlinerBottomY) {
            int rowIdx = outlinerScroll + (int) ((my - outlinerTopY) / ROW_H);
            if (rowIdx >= 0 && rowIdx < cachedRows.size()) {
                OutlinerRow row = cachedRows.get(rowIdx);
                int visibleRows = Math.max(1, (outlinerBottomY - outlinerTopY) / ROW_H);
                int maxScroll = Math.max(0, cachedRows.size() - visibleRows);
                int listRight = maxScroll > 0 ? (x + w - 9) : (x + w - 2);
                int eyeX = listRight - 16;
                if (button == 0 && mx >= eyeX && mx <= listRight) {
                    toggleRowVisibility(row);
                    return true;
                }
                int chevX = x + 6 + row.depth * 11;
                if (button == 0 && row.hasChildren && mx >= chevX && mx <= chevX + 11) {
                    if (!collapsedGroups.remove(row.id)) collapsedGroups.add(row.id);
                    return true;
                }
                long now = System.currentTimeMillis();
                if (button == 0 && row.id.equals(lastClickedRowId) && (now - lastClickMs) < 350L) {
                    renamingId = row.id;
                    renamingIsBox = row.isCollisionBox;
                    renameText = row.label;
                } else {
                    if (row.isCollisionBox) {
                        selectedCollisionBoxId = row.id;
                        selectedCollisionOwnerRootId = row.ownerRootId;
                        selectedNodeId = row.ownerRootId;
                        selectedKeyframeIndex = -1;
                    } else {
                        selectedCollisionBoxId = null;
                        selectedCollisionOwnerRootId = null;
                        selectedNodeId = row.id;
                        if (!row.isTopLevel) selectedKeyframeIndex = -1;
                    }
                }
                lastClickMs = now;
                lastClickedRowId = row.id;
                return true;
            }
        }
        return true;
    }

    private boolean tryHitVec3Row(double mx, double my, int x, int y, int baseId, float vx, float vy, float vz) {
        int fx = x + 38, fw = vecFieldWidth();
        if (hit(mx, my, fx, y, fw, 15)) { beginScrubField(baseId, vx); return true; }
        if (hit(mx, my, fx + fw + 3, y, fw, 15)) { beginScrubField(baseId + 1, vy); return true; }
        if (hit(mx, my, fx + (fw + 3) * 2, y, fw, 15)) { beginScrubField(baseId + 2, vz); return true; }
        return false;
    }

    private void beginScrubField(int fieldId, float currentVal) {
        scrubFieldId = fieldId;
        scrubStartVal = currentVal;
        dragStartDraft = draft;
        dragKind = DragKind.SCRUB_FIELD;
    }

    // ==================== Gizmo, Camera, & Viewport Picking ====================

    private void applyGizmoDrag(double dx, double dy) {
        Vector3f origin = activeGizmoWorldOrigin();
        if (origin == null || activeGizmoAxis == ModelWorkbenchOverlayRenderer.AXIS_NONE) return;
        Vector3f axisDir = switch (activeGizmoAxis) {
            case ModelWorkbenchOverlayRenderer.AXIS_X -> new Vector3f(1, 0, 0);
            case ModelWorkbenchOverlayRenderer.AXIS_Y -> new Vector3f(0, 1, 0);
            default -> new Vector3f(0, 0, 1);
        };
        float delta = ModelWorkbenchOverlayRenderer.dragDeltaAlongAxis(dx, dy, this.width, this.height, origin, axisDir);
        if (Math.abs(delta) < 1e-6f && toolMode != ToolMode.ROTATE) return;
        if (hasShiftDown()) delta *= 0.25f;

        if (selectedCollisionBoxId != null) {
            CollisionBoxEntry cb = findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId);
            if (cb == null) return;
            if (toolMode == ToolMode.SCALE) {
                float sx = cb.sizeX() + (activeGizmoAxis == 1 ? delta * 2f : 0f);
                float sy = cb.sizeY() + (activeGizmoAxis == 2 ? delta * 2f : 0f);
                float sz = cb.sizeZ() + (activeGizmoAxis == 3 ? delta * 2f : 0f);
                updateCollisionBox(selectedCollisionOwnerRootId, cb.withSize(Math.max(0.0625f, sx), Math.max(0.0625f, sy), Math.max(0.0625f, sz)));
            } else {
                updateCollisionBox(selectedCollisionOwnerRootId,
                        cb.translated(activeGizmoAxis == 1 ? delta : 0f, activeGizmoAxis == 2 ? delta : 0f, activeGizmoAxis == 3 ? delta : 0f));
            }
            return;
        }

        if (selectedKeyframeIndex >= 0) {
            WorkbenchNode top = findTopRoot(selectedNodeId);
            if (top != null && top.nodeType() == WorkbenchNodeType.DOOR && selectedKeyframeIndex < top.doorKeyframes().size()) {
                DoorKeyframe kf = top.doorKeyframes().get(selectedKeyframeIndex);
                DoorKeyframe next = (toolMode == ToolMode.ROTATE)
                        ? kf.withRot(
                                kf.rotX() + (activeGizmoAxis == 1 ? (float) (dx * (hasShiftDown() ? 0.25 : 0.75)) : 0f),
                                kf.rotY() + (activeGizmoAxis == 2 ? (float) (dx * (hasShiftDown() ? 0.25 : 0.75)) : 0f),
                                kf.rotZ() + (activeGizmoAxis == 3 ? (float) (dx * (hasShiftDown() ? 0.25 : 0.75)) : 0f))
                        : kf.withPos(
                                kf.posX() + (activeGizmoAxis == 1 ? delta : 0f),
                                kf.posY() + (activeGizmoAxis == 2 ? delta : 0f),
                                kf.posZ() + (activeGizmoAxis == 3 ? delta : 0f));
                replaceDoorKeyframe(top.id(), selectedKeyframeIndex, next);
            }
            return;
        }

        WorkbenchNode n = findNode(selectedNodeId);
        if (n == null || n.locked()) return;
        WorkbenchNode next = switch (toolMode) {
            case MOVE -> n.withPos(
                    n.posX() + (activeGizmoAxis == 1 ? delta : 0f),
                    n.posY() + (activeGizmoAxis == 2 ? delta : 0f),
                    n.posZ() + (activeGizmoAxis == 3 ? delta : 0f));
            case SCALE -> n.withScale(
                    n.scaleX() + (activeGizmoAxis == 1 ? delta : 0f),
                    n.scaleY() + (activeGizmoAxis == 2 ? delta : 0f),
                    n.scaleZ() + (activeGizmoAxis == 3 ? delta : 0f));
            case ROTATE -> {
                float deg = (float) (dx * (hasShiftDown() ? 0.25 : 0.75));
                yield n.withRot(
                        n.rotX() + (activeGizmoAxis == 1 ? deg : 0f),
                        n.rotY() + (activeGizmoAxis == 2 ? deg : 0f),
                        n.rotZ() + (activeGizmoAxis == 3 ? deg : 0f));
            }
        };
        replaceNode(n.id(), next);
    }

    private void panCamera(double moveX, double moveY) {
        double yaw = Math.toRadians(camYawDeg);
        double pitch = Math.toRadians(camPitchDeg);
        double fx = -Math.sin(yaw) * Math.cos(pitch);
        double fy = -Math.sin(pitch);
        double fz = Math.cos(yaw) * Math.cos(pitch);
        double rx = -fz, rz = fx;
        double rLen = Math.hypot(rx, rz);
        if (rLen > 1e-6) { rx /= rLen; rz /= rLen; } else { rx = -1; rz = 0; }
        double ux = -rz * fy, uy = rz * fx - rx * fz, uz = rx * fy;
        double scale = camDistance * 0.0022;
        focusX -= (rx * moveX - ux * moveY) * scale;
        focusY -= (-uy * moveY) * scale;
        focusZ -= (rz * moveX - uz * moveY) * scale;
    }

    private boolean isInOrientationBall(double mx, double my) {
        return Math.hypot(mx - ballCx, my - ballCy) <= ballRadius + 5;
    }

    private boolean tryClickOrientationBallAxis(double mx, double my) {
        double yaw = Math.toRadians(camYawDeg);
        double pitch = Math.toRadians(camPitchDeg);
        double fx = -Math.sin(yaw) * Math.cos(pitch);
        double fy = -Math.sin(pitch);
        double fz = Math.cos(yaw) * Math.cos(pitch);
        double rx = -fz, rz = fx;
        double rLen = Math.hypot(rx, rz);
        if (rLen > 1e-6) { rx /= rLen; rz /= rLen; } else { rx = -1; rz = 0; }
        double ux = -rz * fy, uy = rz * fx - rx * fz, uz = rx * fy;

        double[][] dirs = {{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        float[][] snapAngles = {
                {90f, 0f}, {270f, 0f}, {camYawDeg, 89f}, {camYawDeg, -89f}, {180f, 0f}, {0f, 0f}
        };
        for (int i = 0; i < 6; i++) {
            float sx = (float) (ballCx + (dirs[i][0] * rx + dirs[i][2] * rz) * (ballRadius - 7));
            float sy = (float) (ballCy - (dirs[i][0] * ux + dirs[i][1] * uy + dirs[i][2] * uz) * (ballRadius - 7));
            if (Math.hypot(mx - sx, my - sy) <= 9.0) {
                camYawDeg = snapAngles[i][0];
                camPitchDeg = snapAngles[i][1];
                return true;
            }
        }
        return false;
    }

    private void pickObjectInViewport(double mx, double my) {
        double[][] ray = ModelWorkbenchOverlayRenderer.screenRay(mx, my, this.width, this.height);
        if (ray == null) return;
        String[] hitNode = {null};
        double[] hitT = {Double.POSITIVE_INFINITY};
        for (WorkbenchNode root : draft.roots()) {
            pickNodeRecursive(root, rootBaseWorldMatrix(root), ray[0], ray[1], hitT, hitNode);
        }
        double bestT = hitT[0];
        String bestNode = hitNode[0];
        String bestBox = null, bestBoxOwner = null;

        for (WorkbenchNode root : draft.roots()) {
            for (CollisionBoxEntry cb : root.collisionBoxes()) {
                if (!cb.enabled()) continue;
                float[] box = {
                        anchorPos.getX() + cb.minX(), anchorPos.getY() + cb.minY(), anchorPos.getZ() + cb.minZ(),
                        anchorPos.getX() + cb.maxX(), anchorPos.getY() + cb.maxY(), anchorPos.getZ() + cb.maxZ()
                };
                double t = ModelWorkbenchOverlayRenderer.intersectRayAabb(ray[0], ray[1], box);
                if (t >= 0 && t < bestT) {
                    bestT = t;
                    bestBox = cb.id();
                    bestBoxOwner = root.id();
                    bestNode = null;
                }
            }
        }

        if (bestBox != null) {
            selectedCollisionBoxId = bestBox;
            selectedCollisionOwnerRootId = bestBoxOwner;
            selectedNodeId = bestBoxOwner;
            selectedKeyframeIndex = -1;
        } else if (bestNode != null) {
            selectedCollisionBoxId = null;
            selectedCollisionOwnerRootId = null;
            selectedNodeId = bestNode;
            selectedKeyframeIndex = -1;
        }
    }

    private void pickNodeRecursive(WorkbenchNode node, Matrix4f parentMat, double[] orig, double[] dir,
                                   double[] bestT, String[] bestId) {
        if (!node.visible()) return;
        Matrix4f m = new Matrix4f(parentMat).mul(node.localMatrix());
        if (!node.group()) {
            float[] b = transformedMeshBounds(node, m);
            if (b != null) {
                double t = ModelWorkbenchOverlayRenderer.intersectRayAabb(orig, dir, b);
                if (t >= 0 && t < bestT[0]) { bestT[0] = t; bestId[0] = node.id(); }
            }
        }
        for (WorkbenchNode ch : node.children()) pickNodeRecursive(ch, m, orig, dir, bestT, bestId);
    }

    // ==================== External Import ====================

    private void openImportModelDialog() {
        if (fileDialogBusy) return;
        fileDialogBusy = true;
        showToast("正在打开模型文件选择器...");
        Thread t = new Thread(() -> {
            try {
                String picked = pickFileNative("导入外部3D模型 (.bbmodel / .obj / .json / .glb / .gltf)",
                        new String[]{"*.bbmodel", "*.obj", "*.json", "*.glb", "*.gltf"}, "3D Models");
                if (picked == null || picked.isBlank()) {
                    Minecraft.getInstance().execute(() -> fileDialogBusy = false);
                    return;
                }
                ExternalModelImporter.ImportResult res = ExternalModelImporter.importFile(Path.of(picked));
                Minecraft.getInstance().execute(() -> {
                    fileDialogBusy = false;
                    ModelWorkbenchClientController.instance().storeAndUploadBlobs(res.assetBlobs());
                    pushUndoSnapshot(draft);
                    WorkbenchNode imported = res.rootNode();
                    WorkbenchNode sel = findNode(selectedNodeId);
                    if (sel != null && sel.group() && selectedCollisionBoxId == null) {
                        var nextKids = new ArrayList<>(sel.children());
                        nextKids.add(imported);
                        replaceNode(sel.id(), sel.withChildren(nextKids));
                        collapsedGroups.remove(sel.id());
                    } else {
                        var nextRoots = new ArrayList<>(draft.roots());
                        nextRoots.add(imported);
                        draft = draft.withRoots(nextRoots);
                    }
                    selectedNodeId = imported.id();
                    selectedCollisionBoxId = null;
                    selectedKeyframeIndex = -1;
                    focusOnSelected();
                    showToast("已导入 " + imported.name() + " (" + res.meshCount() + "部件, " + res.textureCount() + "贴图)");
                });
            } catch (Exception ex) {
                Minecraft.getInstance().execute(() -> {
                    fileDialogBusy = false;
                    showToast("导入失败: " + ex.getMessage());
                });
            }
        }, "hexie-wb-import-model");
        t.setDaemon(true);
        t.start();
    }

    private void openImportTextureDialog() {
        WorkbenchNode sel = findNode(selectedNodeId);
        if (sel == null) { showToast("请先在右侧大纲选中一个模型或组"); return; }
        if (fileDialogBusy) return;
        fileDialogBusy = true;
        showToast("正在打开贴图选择器...");
        String targetNodeId = sel.id();
        Thread t = new Thread(() -> {
            try {
                String picked = pickFileNative("选择贴图文件 (.png / .jpg)",
                        new String[]{"*.png", "*.jpg", "*.jpeg", "*.bmp"}, "Images");
                if (picked == null || picked.isBlank()) {
                    Minecraft.getInstance().execute(() -> fileDialogBusy = false);
                    return;
                }
                var entry = ExternalModelImporter.loadImageAsPngBlob(Path.of(picked));
                Minecraft.getInstance().execute(() -> {
                    fileDialogBusy = false;
                    ModelWorkbenchClientController.instance().storeAndUploadBlobs(Map.of(entry.getKey(), entry.getValue()));
                    WorkbenchNode target = findNode(targetNodeId);
                    if (target != null) {
                        pushUndoSnapshot(draft);
                        replaceNode(target.id(), applyTextureRecursive(target, entry.getKey()));
                        showToast("已替换贴图: " + target.name());
                    }
                });
            } catch (Exception ex) {
                Minecraft.getInstance().execute(() -> {
                    fileDialogBusy = false;
                    showToast("贴图导入失败: " + ex.getMessage());
                });
            }
        }, "hexie-wb-import-tex");
        t.setDaemon(true);
        t.start();
    }

    private static WorkbenchNode applyTextureRecursive(WorkbenchNode node, String texHash) {
        if (!node.group()) return node.withTextureHash(texHash);
        var next = new ArrayList<WorkbenchNode>(node.children().size());
        for (var ch : node.children()) next.add(applyTextureRecursive(ch, texHash));
        return node.withChildren(next);
    }

    private static String pickFileNative(String title, String[] patterns, String filterDesc) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer fb = stack.mallocPointer(patterns.length);
            for (String p : patterns) fb.put(stack.UTF8(p));
            fb.flip();
            String picked = TinyFileDialogs.tinyfd_openFileDialog(title, "", fb, filterDesc, false);
            if (picked != null) return picked;
        } catch (Throwable ignored) {}
        try {
            FileDialog fd = new FileDialog((Frame) null, title, FileDialog.LOAD);
            fd.setVisible(true);
            String dir = fd.getDirectory(), file = fd.getFile();
            fd.dispose();
            if (dir != null && file != null) return Path.of(dir, file).toString();
        } catch (Throwable ignored) {}
        return null;
    }

    // ==================== Outliner & Scene Mutations ====================

    private void addGroup() {
        pushUndoSnapshot(draft);
        WorkbenchNode grp = WorkbenchNode.createGroup("新建组_" + (draft.roots().size() + 1));
        WorkbenchNode sel = findNode(selectedNodeId);
        if (sel != null && sel.group() && selectedCollisionBoxId == null && hasShiftDown()) {
            var kids = new ArrayList<>(sel.children());
            kids.add(grp);
            replaceNode(sel.id(), sel.withChildren(kids));
            collapsedGroups.remove(sel.id());
        } else {
            var next = new ArrayList<>(draft.roots());
            next.add(grp);
            draft = draft.withRoots(next);
        }
        selectedNodeId = grp.id();
        selectedCollisionBoxId = null;
        selectedKeyframeIndex = -1;
    }

    private void addCube() {
        pushUndoSnapshot(draft);
        WorkbenchNode cube = WorkbenchNode.createCube("立方体");
        WorkbenchNode sel = findNode(selectedNodeId);
        if (sel != null && sel.group() && selectedCollisionBoxId == null) {
            var kids = new ArrayList<>(sel.children());
            kids.add(cube);
            replaceNode(sel.id(), sel.withChildren(kids));
            collapsedGroups.remove(sel.id());
        } else {
            var next = new ArrayList<>(draft.roots());
            next.add(cube);
            draft = draft.withRoots(next);
        }
        selectedNodeId = cube.id();
        selectedCollisionBoxId = null;
        selectedKeyframeIndex = -1;
    }

    private void addCollisionBox(boolean autoFit) {
        WorkbenchNode top = findTopRoot(selectedCollisionBoxId != null ? selectedCollisionOwnerRootId : selectedNodeId);
        if (top == null) { showToast("请先选中一个顶层组或模型"); return; }
        pushUndoSnapshot(draft);
        CollisionBoxEntry box;
        if (autoFit) {
            float[] acc = new float[]{
                    Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                    Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY
            };
            accumulateBounds(top, new Matrix4f().translate(0.5f, 0f, 0.5f), acc);
            box = Float.isFinite(acc[0])
                    ? new CollisionBoxEntry("", top.name() + "_碰撞箱", acc[0], acc[1], acc[2], acc[3], acc[4], acc[5], true)
                    : CollisionBoxEntry.createDefault("碰撞箱_" + (top.collisionBoxes().size() + 1));
        } else {
            box = CollisionBoxEntry.createDefault("碰撞箱_" + (top.collisionBoxes().size() + 1));
        }
        var boxes = new ArrayList<>(top.collisionBoxes());
        boxes.add(box);
        replaceNode(top.id(), top.withCollisionBoxes(boxes));
        collapsedGroups.remove(top.id());
        selectedNodeId = top.id();
        selectedCollisionBoxId = box.id();
        selectedCollisionOwnerRootId = top.id();
        selectedKeyframeIndex = -1;
        showToast(autoFit ? "已按模型包围盒自动生成跨格碰撞箱" : "已添加碰撞箱（可用移动/缩放轴调整）");
    }

    private void reparentSelectedIntoGroup() {
        if (selectedCollisionBoxId != null || selectedNodeId == null) return;
        WorkbenchNode sel = findNode(selectedNodeId);
        if (sel == null) return;
        if (!isTopRoot(sel.id())) {
            pushUndoSnapshot(draft);
            draft = draft.withRoots(removeNodeFromList(draft.roots(), sel.id()));
            var nextRoots = new ArrayList<>(draft.roots());
            nextRoots.add(sel);
            draft = draft.withRoots(nextRoots);
            showToast("已移出到顶层目录: " + sel.name());
            return;
        }
        WorkbenchNode targetGroup = null;
        for (WorkbenchNode r : draft.roots()) {
            if (r.group() && !r.id().equals(sel.id())) { targetGroup = r; break; }
        }
        if (targetGroup == null) { showToast("请先新建一个组，再将模型移入组"); return; }
        pushUndoSnapshot(draft);
        draft = draft.withRoots(removeNodeFromList(draft.roots(), sel.id()));
        WorkbenchNode freshGrp = findNode(targetGroup.id());
        if (freshGrp != null) {
            var kids = new ArrayList<>(freshGrp.children());
            kids.add(sel);
            replaceNode(freshGrp.id(), freshGrp.withChildren(kids));
            collapsedGroups.remove(freshGrp.id());
            showToast("已移入组: " + freshGrp.name());
        }
    }

    private void duplicateSelected() {
        if (selectedCollisionBoxId != null) {
            WorkbenchNode owner = findTopRoot(selectedCollisionOwnerRootId);
            CollisionBoxEntry cb = findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId);
            if (owner != null && cb != null) {
                pushUndoSnapshot(draft);
                CollisionBoxEntry dup = cb.duplicate();
                var list = new ArrayList<>(owner.collisionBoxes());
                list.add(dup);
                replaceNode(owner.id(), owner.withCollisionBoxes(list));
                selectedCollisionBoxId = dup.id();
            }
            return;
        }
        WorkbenchNode sel = findNode(selectedNodeId);
        if (sel == null) return;
        pushUndoSnapshot(draft);
        WorkbenchNode dup = sel.duplicateWithNewIds();
        draft = draft.withRoots(insertSibling(draft.roots(), sel.id(), dup));
        selectedNodeId = dup.id();
    }

    private void deleteSelected() {
        if (selectedCollisionBoxId != null) {
            WorkbenchNode owner = findTopRoot(selectedCollisionOwnerRootId);
            if (owner != null) {
                pushUndoSnapshot(draft);
                var next = new ArrayList<>(owner.collisionBoxes());
                next.removeIf(b -> b.id().equals(selectedCollisionBoxId));
                replaceNode(owner.id(), owner.withCollisionBoxes(next));
                selectedCollisionBoxId = null;
                selectedCollisionOwnerRootId = null;
            }
            return;
        }
        if (selectedNodeId == null) return;
        pushUndoSnapshot(draft);
        draft = draft.withRoots(removeNodeFromList(draft.roots(), selectedNodeId));
        selectedNodeId = draft.roots().isEmpty() ? null : draft.roots().getFirst().id();
        selectedKeyframeIndex = -1;
    }

    private void setTopRootType(String rootId, WorkbenchNodeType nextType) {
        WorkbenchNode r = findNode(rootId);
        if (r == null || r.nodeType() == nextType) return;
        pushUndoSnapshot(draft);
        replaceNode(rootId, r.withNodeType(nextType));
    }

    private void addDoorKeyframe(String rootId) {
        WorkbenchNode r = findNode(rootId);
        if (r == null || r.nodeType() != WorkbenchNodeType.DOOR) return;
        pushUndoSnapshot(draft);
        var list = new ArrayList<>(r.doorKeyframes());
        float t = doorPreviewProgress();
        for (var k : list) {
            if (Math.abs(k.time() - t) < 0.02f) {
                t = Math.min(0.95f, Math.max(0.05f, t + 0.25f));
                if (t >= 0.95f) t = 0.5f;
                break;
            }
        }
        list.add(DoorKeyframe.sample(list, t).withTime(t));
        WorkbenchNode updated = r.withDoorKeyframes(list);
        replaceNode(rootId, updated);
        for (int i = 0; i < updated.doorKeyframes().size(); i++) {
            if (Math.abs(updated.doorKeyframes().get(i).time() - t) < 1e-4f) { selectedKeyframeIndex = i; break; }
        }
        doorPreviewPlaying = false;
        doorPreviewProgress = t;
    }

    private void deleteSelectedDoorKeyframe(String rootId) {
        WorkbenchNode r = findNode(rootId);
        if (r == null || r.nodeType() != WorkbenchNodeType.DOOR || r.doorKeyframes().size() <= 2) {
            showToast("运动车门至少保留 2 个关键帧");
            return;
        }
        int idx = selectedKeyframeIndex >= 0 ? selectedKeyframeIndex : (r.doorKeyframes().size() - 1);
        if (idx < 0 || idx >= r.doorKeyframes().size()) return;
        pushUndoSnapshot(draft);
        var list = new ArrayList<>(r.doorKeyframes());
        list.remove(idx);
        replaceNode(rootId, r.withDoorKeyframes(list));
        selectedKeyframeIndex = Math.min(selectedKeyframeIndex, list.size() - 1);
    }

    private void replaceDoorKeyframe(String rootId, int idx, DoorKeyframe nextKf) {
        WorkbenchNode r = findNode(rootId);
        if (r == null || idx < 0 || idx >= r.doorKeyframes().size()) return;
        var list = new ArrayList<>(r.doorKeyframes());
        list.set(idx, nextKf);
        replaceNode(rootId, r.withDoorKeyframes(list));
    }

    private void toggleRowVisibility(OutlinerRow row) {
        pushUndoSnapshot(draft);
        if (row.isCollisionBox) {
            CollisionBoxEntry cb = findCollisionBox(row.ownerRootId, row.id);
            if (cb != null) updateCollisionBox(row.ownerRootId, cb.withEnabled(!cb.enabled()));
        } else {
            WorkbenchNode n = findNode(row.id);
            if (n != null) replaceNode(n.id(), n.withVisible(!n.visible()));
        }
    }

    private void commitRename() {
        if (renamingId == null) return;
        String clean = renameText.trim();
        if (!clean.isEmpty()) {
            pushUndoSnapshot(draft);
            if (renamingIsBox) {
                CollisionBoxEntry cb = findCollisionBox(selectedCollisionOwnerRootId, renamingId);
                if (cb != null) updateCollisionBox(selectedCollisionOwnerRootId, cb.withName(clean));
            } else {
                WorkbenchNode n = findNode(renamingId);
                if (n != null) replaceNode(n.id(), n.withName(clean));
            }
        }
        renamingId = null;
    }

    private void commitActiveField() {
        int fid = activeFieldId;
        activeFieldId = -1;
        if (fid < 0) return;
        try { applyFieldValue(fid, Float.parseFloat(fieldText.trim()), true); } catch (NumberFormatException ignored) {}
    }

    private void applyFieldValue(int fid, float val, boolean pushUndo) {
        if (!Float.isFinite(val)) return;
        if (pushUndo) pushUndoSnapshot(draft);
        if (fid == 12) {
            WorkbenchNode top = findTopRoot(selectedNodeId);
            if (top != null) replaceNode(top.id(), top.withDoorDurationTicks(Math.round(val)));
            return;
        }
        if (selectedCollisionBoxId != null) {
            CollisionBoxEntry cb = findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId);
            if (cb == null) return;
            float cx = cb.centerX() - 0.5f, cy = cb.centerY(), cz = cb.centerZ() - 0.5f;
            float sx = cb.sizeX(), sy = cb.sizeY(), sz = cb.sizeZ();
            switch (fid) {
                case 0 -> cx = val; case 1 -> cy = val; case 2 -> cz = val;
                case 3 -> sx = Math.max(0.0625f, val); case 4 -> sy = Math.max(0.0625f, val); case 5 -> sz = Math.max(0.0625f, val);
            }
            updateCollisionBox(selectedCollisionOwnerRootId,
                    CollisionBoxEntry.fromCenterSize(cb.id(), cb.name(), cx + 0.5f, cy, cz + 0.5f, sx, sy, sz, cb.enabled()));
            return;
        }
        if (selectedKeyframeIndex >= 0) {
            WorkbenchNode top = findTopRoot(selectedNodeId);
            if (top == null || selectedKeyframeIndex >= top.doorKeyframes().size()) return;
            DoorKeyframe kf = top.doorKeyframes().get(selectedKeyframeIndex);
            DoorKeyframe next = switch (fid) {
                case 0 -> kf.withPos(val, kf.posY(), kf.posZ());
                case 1 -> kf.withPos(kf.posX(), val, kf.posZ());
                case 2 -> kf.withPos(kf.posX(), kf.posY(), val);
                case 9 -> kf.withRot(val, kf.rotY(), kf.rotZ());
                case 10 -> kf.withRot(kf.rotX(), val, kf.rotZ());
                case 11 -> kf.withRot(kf.rotX(), kf.rotY(), val);
                case 13 -> kf.withTime(val);
                default -> kf;
            };
            replaceDoorKeyframe(top.id(), selectedKeyframeIndex, next);
            if (fid == 13) doorPreviewProgress = next.time();
            return;
        }
        WorkbenchNode n = findNode(selectedNodeId);
        if (n == null) return;
        WorkbenchNode next = switch (fid) {
            case 0 -> n.withPos(val, n.posY(), n.posZ());
            case 1 -> n.withPos(n.posX(), val, n.posZ());
            case 2 -> n.withPos(n.posX(), n.posY(), val);
            case 3 -> n.withScale(val, n.scaleY(), n.scaleZ());
            case 4 -> n.withScale(n.scaleX(), val, n.scaleZ());
            case 5 -> n.withScale(n.scaleX(), n.scaleY(), val);
            case 6 -> n.withPivot(val, n.pivotY(), n.pivotZ());
            case 7 -> n.withPivot(n.pivotX(), val, n.pivotZ());
            case 8 -> n.withPivot(n.pivotX(), n.pivotY(), val);
            case 9 -> n.withRot(val, n.rotY(), n.rotZ());
            case 10 -> n.withRot(n.rotX(), val, n.rotZ());
            case 11 -> n.withRot(n.rotX(), n.rotY(), val);
            default -> n;
        };
        replaceNode(n.id(), next);
    }

    private void updateDoorSliderFromMouse(double mx) {
        if (doorSliderW <= 0) return;
        doorPreviewProgress = Math.max(0f, Math.min(1f, (float) ((mx - doorSliderX) / doorSliderW)));
    }

    private void focusOnSelected() {
        float[] b = selectedWorldBounds();
        if (b != null) {
            focusX = (b[0] + b[3]) * 0.5;
            focusY = (b[1] + b[4]) * 0.5;
            focusZ = (b[2] + b[5]) * 0.5;
            double diag = Math.sqrt(Math.pow(b[3] - b[0], 2) + Math.pow(b[4] - b[1], 2) + Math.pow(b[5] - b[2], 2));
            camDistance = Math.max(1.8, Math.min(48.0, diag * 1.25));
        } else {
            focusX = anchorPos.getX() + 0.5;
            focusY = anchorPos.getY() + 0.5;
            focusZ = anchorPos.getZ() + 0.5;
            camDistance = 4.2;
        }
    }

    private void saveAndClose() {
        HexieBridges.sync().sendModelWorkbenchApply(anchorPos, draft);
        onClose();
    }

    private void pushUndoSnapshot(ModelWorkbenchConfig snapshot) {
        undoStack.push(snapshot);
        if (undoStack.size() > 64) undoStack.removeLast();
        redoStack.clear();
    }

    private void undo() { if (!undoStack.isEmpty()) { redoStack.push(draft); draft = undoStack.pop(); } }
    private void redo() { if (!redoStack.isEmpty()) { undoStack.push(draft); draft = redoStack.pop(); } }
    private void showToast(String msg) { statusMessage = msg == null ? "" : msg; statusExpireMs = System.currentTimeMillis() + 4000L; }

    // ==================== Tree Helpers ====================

    private List<OutlinerRow> buildOutlinerRows() {
        var out = new ArrayList<OutlinerRow>();
        for (WorkbenchNode root : draft.roots()) {
            boolean hasKids = !root.children().isEmpty() || !root.collisionBoxes().isEmpty();
            boolean isCube = !root.group() && WorkbenchNode.BUILTIN_CUBE_HASH.equals(root.meshHash());
            out.add(new OutlinerRow(root.id(), root.id(), root.name(), 0,
                    root.group(), isCube, false, true, root.nodeType(), root.visible(), hasKids));
            if (!collapsedGroups.contains(root.id())) {
                for (WorkbenchNode ch : root.children()) appendOutlinerChildRows(ch, root.id(), 1, out);
                for (CollisionBoxEntry cb : root.collisionBoxes()) {
                    out.add(new OutlinerRow(cb.id(), root.id(), cb.name(), 1,
                            false, false, true, false, root.nodeType(), cb.enabled(), false));
                }
            }
        }
        return out;
    }

    private void appendOutlinerChildRows(WorkbenchNode node, String ownerRootId, int depth, List<OutlinerRow> out) {
        boolean hasKids = !node.children().isEmpty();
        boolean isCube = !node.group() && WorkbenchNode.BUILTIN_CUBE_HASH.equals(node.meshHash());
        out.add(new OutlinerRow(node.id(), ownerRootId, node.name(), depth,
                node.group(), isCube, false, false, WorkbenchNodeType.STATIC, node.visible(), hasKids));
        if (hasKids && !collapsedGroups.contains(node.id())) {
            for (WorkbenchNode ch : node.children()) appendOutlinerChildRows(ch, ownerRootId, depth + 1, out);
        }
    }

    private WorkbenchNode findNode(String id) { return id == null ? null : findNodeInList(draft.roots(), id); }

    private static WorkbenchNode findNodeInList(List<WorkbenchNode> list, String id) {
        for (WorkbenchNode n : list) {
            if (n.id().equals(id)) return n;
            WorkbenchNode hit = findNodeInList(n.children(), id);
            if (hit != null) return hit;
        }
        return null;
    }

    private WorkbenchNode findTopRoot(String nodeId) {
        if (nodeId == null) return null;
        for (WorkbenchNode r : draft.roots()) {
            if (r.id().equals(nodeId) || findNodeInList(r.children(), nodeId) != null) return r;
        }
        return null;
    }

    private boolean isTopRoot(String nodeId) {
        for (WorkbenchNode r : draft.roots()) if (r.id().equals(nodeId)) return true;
        return false;
    }

    private CollisionBoxEntry findCollisionBox(String rootId, String boxId) {
        if (rootId == null || boxId == null) return null;
        WorkbenchNode r = findNode(rootId);
        if (r == null) return null;
        for (var cb : r.collisionBoxes()) if (cb.id().equals(boxId)) return cb;
        return null;
    }

    private void updateCollisionBox(String rootId, CollisionBoxEntry updated) {
        WorkbenchNode r = findNode(rootId);
        if (r == null) return;
        var next = new ArrayList<CollisionBoxEntry>(r.collisionBoxes().size());
        for (var cb : r.collisionBoxes()) next.add(cb.id().equals(updated.id()) ? updated : cb);
        replaceNode(rootId, r.withCollisionBoxes(next));
    }

    private void replaceNode(String id, WorkbenchNode replacement) {
        draft = draft.withRoots(replaceInList(draft.roots(), id, replacement));
    }

    private static List<WorkbenchNode> replaceInList(List<WorkbenchNode> list, String id, WorkbenchNode rep) {
        var out = new ArrayList<WorkbenchNode>(list.size());
        for (WorkbenchNode n : list) {
            if (n.id().equals(id)) out.add(rep);
            else if (!n.children().isEmpty()) out.add(n.withChildren(replaceInList(n.children(), id, rep)));
            else out.add(n);
        }
        return out;
    }

    private static List<WorkbenchNode> removeNodeFromList(List<WorkbenchNode> list, String id) {
        var out = new ArrayList<WorkbenchNode>(list.size());
        for (WorkbenchNode n : list) {
            if (n.id().equals(id)) continue;
            if (!n.children().isEmpty()) out.add(n.withChildren(removeNodeFromList(n.children(), id)));
            else out.add(n);
        }
        return out;
    }

    private static List<WorkbenchNode> insertSibling(List<WorkbenchNode> list, String afterId, WorkbenchNode dup) {
        var out = new ArrayList<WorkbenchNode>(list.size() + 1);
        for (WorkbenchNode n : list) {
            out.add(n.children().isEmpty() ? n : n.withChildren(insertSibling(n.children(), afterId, dup)));
            if (n.id().equals(afterId)) out.add(dup);
        }
        return out;
    }

    private Matrix4f rootBaseWorldMatrix(WorkbenchNode root) {
        Matrix4f m = new Matrix4f().translate(anchorPos.getX() + 0.5f, anchorPos.getY(), anchorPos.getZ() + 0.5f);
        if (root.nodeType() == WorkbenchNodeType.DOOR) m.mul(root.doorAnimationMatrix(doorPreviewProgress()));
        return m;
    }

    private Matrix4f worldMatrixOfNode(String targetId) {
        for (WorkbenchNode r : draft.roots()) {
            Matrix4f res = findNodeMatrix(r, rootBaseWorldMatrix(r), targetId, false);
            if (res != null) return res;
        }
        return null;
    }

    private Matrix4f parentWorldMatrixOfNode(String targetId) {
        for (WorkbenchNode r : draft.roots()) {
            Matrix4f res = findNodeMatrix(r, rootBaseWorldMatrix(r), targetId, true);
            if (res != null) return res;
        }
        return null;
    }

    private static Matrix4f findNodeMatrix(WorkbenchNode cur, Matrix4f parent, String targetId, boolean wantParent) {
        Matrix4f self = new Matrix4f(parent).mul(cur.localMatrix());
        if (cur.id().equals(targetId)) return wantParent ? parent : self;
        for (WorkbenchNode ch : cur.children()) {
            Matrix4f hit = findNodeMatrix(ch, self, targetId, wantParent);
            if (hit != null) return hit;
        }
        return null;
    }

    private void accumulateBounds(WorkbenchNode node, Matrix4f parentMat, float[] acc) {
        Matrix4f m = new Matrix4f(parentMat).mul(node.localMatrix());
        if (!node.group()) {
            float[] b = transformedMeshBounds(node, m);
            if (b != null) {
                for (int i = 0; i < 3; i++) {
                    if (b[i] < acc[i]) acc[i] = b[i];
                    if (b[i + 3] > acc[i + 3]) acc[i + 3] = b[i + 3];
                }
            }
        }
        for (WorkbenchNode ch : node.children()) accumulateBounds(ch, m, acc);
    }

    private static float[] transformedMeshBounds(WorkbenchNode node, Matrix4f mat) {
        WorkbenchMeshData md = WorkbenchNode.BUILTIN_CUBE_HASH.equals(node.meshHash())
                ? WorkbenchMeshData.BUILTIN_CUBE
                : ModelWorkbenchClientController.instance().getOrRequestMesh(node.meshHash());
        if (md == null || md.isEmpty()) return null;
        float[] lb = md.bounds();
        if (lb == null) return null;
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        Vector3f v = new Vector3f();
        for (int ix = 0; ix < 2; ix++) {
            for (int iy = 0; iy < 2; iy++) {
                for (int iz = 0; iz < 2; iz++) {
                    v.set(ix == 0 ? lb[0] : lb[3], iy == 0 ? lb[1] : lb[4], iz == 0 ? lb[2] : lb[5]);
                    mat.transformPosition(v);
                    if (v.x < minX) minX = v.x; if (v.x > maxX) maxX = v.x;
                    if (v.y < minY) minY = v.y; if (v.y > maxY) maxY = v.y;
                    if (v.z < minZ) minZ = v.z; if (v.z > maxZ) maxZ = v.z;
                }
            }
        }
        return new float[]{minX, minY, minZ, maxX, maxY, maxZ};
    }

    // ==================== Drawing & Formatting ====================

    private static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static void drawBorder(GuiGraphics gui, int x, int y, int w, int h, int col) {
        gui.fill(x, y, x + w, y + 1, col);
        gui.fill(x, y + h - 1, x + w, y + h, col);
        gui.fill(x, y, x + 1, y + h, col);
        gui.fill(x + w - 1, y, x + w, y + h, col);
    }

    private static void fillCircle(GuiGraphics gui, int cx, int cy, int r, int col) {
        for (int dy = -r; dy <= r; dy++) {
            int dx = (int) Math.floor(Math.sqrt(r * r - dy * dy));
            gui.fill(cx - dx, cy + dy, cx + dx + 1, cy + dy + 1, col);
        }
    }

    private static void drawLine2D(GuiGraphics gui, int x0, int y0, int x1, int y1, int col) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        if (steps == 0) { gui.fill(x0, y0, x0 + 2, y0 + 2, col); return; }
        for (int i = 0; i <= steps; i++) {
            int px = x0 + (x1 - x0) * i / steps;
            int py = y0 + (y1 - y0) * i / steps;
            gui.fill(px, py, px + 2, py + 2, col);
        }
    }

    private static String formatNum(float v) {
        if (Math.abs(v) < 1e-4f) return "0";
        String s = String.format(Locale.ROOT, "%.3f", v);
        while (s.contains(".") && (s.endsWith("0") || s.endsWith("."))) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static float wrapYaw(float y) { y %= 360f; return y < 0f ? y + 360f : y; }
    private static float clampPitch(float p) { return Math.max(-89f, Math.min(89f, p)); }
}
