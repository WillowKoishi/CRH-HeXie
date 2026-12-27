package willow.train.hexie.mc.neoforge1211.omniconsole.client;

import java.awt.FileDialog;
import java.awt.Frame;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.payload.ConsoleCellData;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.workbench.ExternalModelImporter;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.mc.neoforge1211.compat.OmniConsoleCompatHooks;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.omniconsole.OmniConsoleNetwork;
import willow.train.hexie.mc.neoforge1211.omniconsole.OmniConsoleBlockEntity;
import willow.train.hexie.mc.neoforge1211.omniconsole.client.OmniConsoleStudioViewport.DeskBounds;
import willow.train.hexie.mc.neoforge1211.omniconsole.client.KoikatsuTheme.SliderTone;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCatalog;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCatalog.ControlPartDef;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCatalog.DeskStyleDef;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleCatalog.SeatStyleDef;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleClassicalCodec;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleConfig;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleConfig.*;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleMeshLibrary;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleMeshLibrary.DeskTriangle;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleMeshRaycaster;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleMeshRaycaster.MeshHit;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleMeshRaycaster.SurfaceFrame;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleRuntime;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleRuntime.RedstoneSnapshot;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleRuntime.TrainOutputSnapshot;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleShareCode;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleVisualEmitter;

/**
 * Koikatsu CharaMaker-aligned 3D Studio Editor for {@code hexie:omni_console}.
 *
 * <p>Follows Koikatsu's authentic two-tier left docking hierarchy:
 * <ol>
 *   <li>Top-Left horizontal row of glossy square Main Category tabs ({@code 台体/控件/属性/座椅/信道/分享})
 *       with downward active pointer.</li>
 *   <li>Two-column left body below it: a narrow sakura-stripe vertical Sub-Menu tab sidebar with
 *       right-pointing active arrow, paired with a cherry-blossom {@code CvsHeader} Parameter / Asset
 *       window using vertical sliders, real 3D model cards, and floating Layer-3 dropdowns.</li>
 *   <li>Full-height unobstructed right 3D studio stage with Koikatsu floating top-right mode/system
 *       bar, collapsible right-edge control list, bottom camera/hide-UI dock, and ESC unsaved-changes
 *       confirmation dialog.</li>
 * </ol></p>
 */
public final class OmniConsoleEditorScreen extends Screen {
    // Exact Vanilla Koikatsu! CharaMaker Layout Proportions (Integer 1:1 HiDPI canvas ~960x504..540 at 1080p)
    private static final int DOCK_PAD = 5;
    private static final int CAT_TAB_SIZE = 34;
    private static final int CAT_GAP = 3;
    private static final int SUB_COL_W = 70;
    private static final int COL_GAP = 5;
    private static final int PARAM_HDR_H = 22;
    private static final int BODY_PANEL_Y = DOCK_PAD + CAT_TAB_SIZE + 8;
    private static final int BODY_TOP = BODY_PANEL_Y + PARAM_HDR_H;
    private static final int OP_PANEL_W = 148;

    private enum Nav {
        DESK(0, "台体", "台体样式", new String[]{"全部", "内置台体", "自定义"}),
        WIDGETS(1, "控件", "驾驶控件", new String[]{"全部", "手柄开关", "按钮", "DMI"}),
        INSPECTOR(2, "属性", "控件属性", new String[]{"行为配置", "姿态重放"}),
        SEATS(5, "座椅", "驾驶座椅", new String[]{"座椅配置"}),
        LINKS(3, "信道", "红石信道", new String[]{"16 信道", "无线红石"}),
        SHARE(4, "分享", "分享预设", new String[]{"分享码", "内置预设"});

        final int iconIdx;
        final String railLabel;
        final String panelTitle;
        final String[] subtabs;

        Nav(int iconIdx, String railLabel, String panelTitle, String[] subtabs) {
            this.iconIdx = iconIdx;
            this.railLabel = railLabel;
            this.panelTitle = panelTitle;
            this.subtabs = subtabs;
        }
    }

    private enum EditorMode { EDIT, TEST }
    private enum CamPreset { DRIVER, TOP, LEFT, RIGHT }
    private enum KeyCaptureTarget { NONE, HANDLE_UP, HANDLE_DOWN, BUTTON_KEY }
    private enum TextEditTarget { NONE, CONTROL_NAME, NOTCH_NAME, SHARE_IMPORT, CONSOLE_NAME }

    private record ConfirmModal(String title, String message, String confirmLabel, Runnable onConfirm) {}

    private record HitRect(int x, int y, int w, int h, Runnable onClick, Runnable onPressDown) {
        HitRect(int x, int y, int w, int h, Runnable onClick) {
            this(x, y, w, h, onClick, null);
        }
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    /** Authentic Koikatsu horizontal (left-right) slider hit region: left = min, right = max. */
    private record SliderZone(int x, int y, int w, int h, double min, double max, DoubleConsumer onChange) {
        boolean contains(double mx, double my) {
            return mx >= x - 4 && mx <= x + w + 4 && my >= y - 4 && my <= y + h + 4;
        }
        void applyAt(double mx) {
            double norm = Mth.clamp((mx - x) / Math.max(1.0, (double) w), 0.0, 1.0);
            onChange.accept(min + norm * (max - min));
        }
    }

    private enum ScrollbarId { DRAWER, LIST, DROPDOWN }

    /** Vertical scrollbar hit/drag region supporting thumb dragging and track jumping. */
    private record ScrollbarZone(ScrollbarId id, int x, int y, int w, int trackH, int scroll, int maxScroll, IntConsumer onScroll) {
        boolean contains(double mx, double my) {
            return maxScroll > 0 && trackH > 20
                    && mx >= x - 2 && mx <= x + w + 2
                    && my >= y && my <= y + trackH;
        }
        int thumbHeight() {
            return KoikatsuTheme.scrollbarThumbHeight(trackH, maxScroll);
        }
        int thumbY() {
            return KoikatsuTheme.scrollbarThumbY(y, trackH, scroll, maxScroll);
        }
        int scrollForThumbTop(double thumbTop) {
            int travel = Math.max(1, trackH - thumbHeight() - 2);
            double t = MathClamp.clamp((thumbTop - (y + 1)) / (double) travel, 0.0, 1.0);
            return MathClamp.clamp((int) Math.round(t * maxScroll), 0, maxScroll);
        }
    }

    private record DropdownOption(String key, String label, Runnable onSelect) {}

    private static final class DropdownState {
        final String id;
        final int triggerX, triggerY, triggerW, triggerH;
        final List<DropdownOption> options;
        final String selectedKey;
        int scroll = 0;
        int popX, popY, popW, popH, maxScroll;

        DropdownState(String id, int triggerX, int triggerY, int triggerW, int triggerH,
                      List<DropdownOption> options, String selectedKey) {
            this.id = id;
            this.triggerX = triggerX;
            this.triggerY = triggerY;
            this.triggerW = triggerW;
            this.triggerH = triggerH;
            this.options = options;
            this.selectedKey = selectedKey;
        }

        boolean containsPopup(double mx, double my) {
            return mx >= popX && mx < popX + popW && my >= popY && my < popY + popH;
        }
    }

    private record SignalLogEntry(String text, int color) {}
    private record Card3DJob(int vx, int vy, int vw, int vh, Runnable renderTask) {}

    private static volatile boolean clientHooksInstalled;
    private static volatile boolean classicalWarmupStarted;

    private final BlockPos anchorPos;
    private final OmniConsoleConfig initialConfig;
    private OmniConsoleConfig draft;
    private final OmniConsoleStudioViewport studioViewport = new OmniConsoleStudioViewport();
    private DeskBounds deskBounds = DeskBounds.FALLBACK;

    // Virtual resolution-independent metrics (exact integer physical pixel multiple for 1:1 crisp 16x16 CJK text!)
    private float uiScale = 1.0f;
    private int vw = 960;
    private int vh = 540;
    private int paramW = 296;
    private int dockW = SUB_COL_W + COL_GAP + 296;
    private int lastContentH = 240;

    // Navigation & Editor state
    private Nav activeNav = Nav.DESK;
    private int activeSubtab = 0;
    private EditorMode mode = EditorMode.EDIT;
    private String selectedUid;
    private String selectedSeatUid;
    private String hoveredControlUid;
    private int expandedNotchIdx = 0;
    private int drawerScroll = 0;
    private int maxDrawerScroll = 0;
    private int listScroll = 0;
    private int maxListScroll = 0;
    private boolean listCollapsed = false;
    private boolean uiHidden = false;

    // Placement, Relocate & Direct Surface-Drag state
    private static final double CONTROL_DRAG_THRESHOLD_VX = 4.0;
    private String placingPartId = null;
    private String relocatingUid = null;
    private String draggingControlUid = null;
    private boolean draggingControlActive = false;
    private double dragControlStartVX = 0.0;
    private double dragControlStartVY = 0.0;
    private Vec dragControlOrigPos = null;
    private Vec dragControlOrigNormal = null;
    private boolean snapGrid = true;
    private MeshHit activeDragHit = null;
    private SliderZone activeSliderDrag = null;
    private ScrollbarZone activeScrollbarDrag = null;
    private double scrollbarDragGrabOffset = 0.0;

    // Floating Layer-3 Dropdown Menu & Confirmation Modals
    private DropdownState openDropdown = null;
    private boolean exitConfirmOpen = false;
    private ConfirmModal activeConfirmModal = null;

    private boolean hasModalOpen() {
        return exitConfirmOpen || activeConfirmModal != null;
    }

    // Live Test Mode simulation state
    private Map<String, Integer> testValues = new LinkedHashMap<>();
    private String testHeldMomentaryUid = null;
    private String testDragHandleUid = null;
    private double testDragStartX = 0;
    private double testDragStartY = 0;
    /** Unit 2D virtual-screen vector pointing from sliderPos=0 (maxNotch) toward sliderPos=1 (minNotch=0). */
    private double testDragDirX = 0;
    private double testDragDirY = 1;
    private int testDragStartNotch = 0;
    private final Deque<SignalLogEntry> signalLog = new ArrayDeque<>();

    // Studio 3D Orbit Camera state (NORTH-local console space, auto-framed per desk bounds)
    private CamPreset activeCamPreset = CamPreset.DRIVER;
    private double camYawDeg = -14.0;
    private double camPitchDeg = 25.0;
    private double camDist = 3.6;
    private double panX = 0.0, panY = 0.0, panZ = 0.0;
    private boolean orbiting = false;
    private boolean panning = false;
    private double panPlaneY = 0.0;
    private double lastMouseVX, lastMouseVY;

    // Inline editing & keybind capture
    private KeyCaptureTarget keyCapture = KeyCaptureTarget.NONE;
    private TextEditTarget textEdit = TextEditTarget.NONE;
    private String editBuffer = "";
    private String shareImportText = "";
    private OmniConsoleConfig cachedShareConfig = null;
    private boolean cachedShareUseClassical = false;
    private String cachedShareCode = "";
    private String toastMessage = "";
    private long toastExpireMs = 0L;
    private volatile boolean fileDialogBusy = false;

    private final List<HitRect> clickTargets = new ArrayList<>();
    private final List<HitRect> modalTargets = new ArrayList<>();
    private final List<SliderZone> sliderZones = new ArrayList<>();
    private final List<ScrollbarZone> scrollbarZones = new ArrayList<>();
    private final List<Card3DJob> pending3DCards = new ArrayList<>();
    private final List<Runnable> pendingCardOverlays = new ArrayList<>();
    private int lastListX, lastListY, lastListW, lastListH;

    public OmniConsoleEditorScreen(BlockPos anchorPos, String initialSelectedUid) {
        super(Component.translatable("gui.hexie.omni_console.title"));
        this.anchorPos = anchorPos.immutable();
        Minecraft mc = Minecraft.getInstance();
        OmniConsoleConfig initial = OmniConsoleConfig.DEFAULT;
        ConsoleCellData initCab = ConsoleCellData.NEUTRAL;
        if (mc != null && mc.level != null
                && mc.level.getBlockEntity(this.anchorPos) instanceof OmniConsoleBlockEntity be) {
            initial = be.config();
            initCab = be.cabState();
        }
        this.initialConfig = initial;
        this.draft = initial;
        this.deskBounds = OmniConsoleStudioViewport.computeDeskBounds(initial);
        this.testValues = new LinkedHashMap<>(OmniConsoleRuntime.normalizeValues(initial, initCab.controlValues()));
        this.selectedUid = initialSelectedUid != null ? initialSelectedUid
                : (initial.controls().isEmpty() ? null : initial.controls().get(0).uid());
        this.selectedSeatUid = initial.seats().isEmpty() ? null : initial.seats().get(0).uid();
        if (initialSelectedUid != null && initial.findControl(initialSelectedUid) != null) {
            this.activeNav = Nav.INSPECTOR;
        }
    }

    public BlockPos anchorPos() { return anchorPos; }

    public static synchronized void installClientHooks() {
        if (clientHooksInstalled) return;
        clientHooksInstalled = true;
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ev) -> OmniConsoleCard3DRenderer.clearCache());
    }

    @Override
    protected void init() {
        super.init();
        if (!classicalWarmupStarted && useChineseShareCode()) {
            classicalWarmupStarted = true;
            Thread warm = new Thread(OmniConsoleClassicalCodec::warmUp, "hexie-omni-share-warmup");
            warm.setDaemon(true);
            warm.start();
        }
        computeVirtualMetrics();
        deskBounds = OmniConsoleStudioViewport.computeDeskBounds(draft);
        applyCamPreset(activeCamPreset != null ? activeCamPreset : CamPreset.DRIVER);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Dedicated full-screen Koikatsu studio backdrop is rendered directly in render().
    }

    private boolean hasUnsavedChanges() {
        return !draft.equals(initialConfig);
    }

    private void requestCloseWithConfirm() {
        commitActiveTextEdit();
        openDropdown = null;
        if (hasUnsavedChanges()) {
            exitConfirmOpen = true;
        } else {
            discardAndClose();
        }
    }

    private void discardAndClose() {
        exitConfirmOpen = false;
        studioViewport.invalidateCache();
        super.onClose();
    }

    @Override
    public void onClose() {
        requestCloseWithConfirm();
    }

    private void saveAndClose() {
        commitActiveTextEdit();
        exitConfirmOpen = false;
        OmniConsoleNetwork.sendSaveConfig(anchorPos, draft);
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.level != null) {
            if (mc.level.getBlockEntity(anchorPos) instanceof OmniConsoleBlockEntity be) {
                be.applyConfig(draft);
                be.applyCabState(be.cabState().withControlValues(
                        OmniConsoleRuntime.normalizeValues(draft, testValues)));
            }
            NeoForgeWorldRenderBridge.onClientBlockEntityPacket(mc.level, anchorPos);
        }
        studioViewport.invalidateCache();
        super.onClose();
    }

    private void updateDraft(OmniConsoleConfig next) {
        boolean deskChanged = !next.deskStyleId().equals(draft.deskStyleId())
                || (next.customDesk() != null && !next.customDesk().equals(draft.customDesk()));
        this.draft = next;
        this.testValues = new LinkedHashMap<>(OmniConsoleRuntime.normalizeValues(next, testValues));
        if (deskChanged) {
            this.deskBounds = OmniConsoleStudioViewport.computeDeskBounds(next);
            this.studioViewport.invalidateCache();
        }
    }

    private void toast(String msg) {
        this.toastMessage = msg != null ? msg : "";
        this.toastExpireMs = System.currentTimeMillis() + 2200L;
    }

    private void pushLog(String msg, int color) {
        signalLog.addFirst(new SignalLogEntry(msg, color));
        while (signalLog.size() > 6) signalLog.removeLast();
    }

    private void setNav(Nav nav, int subtab) {
        commitActiveTextEdit();
        keyCapture = KeyCaptureTarget.NONE;
        openDropdown = null;
        relocatingUid = null;
        activeNav = nav;
        activeSubtab = Mth.clamp(subtab, 0, nav.subtabs.length - 1);
        drawerScroll = 0;
        if (nav == Nav.SEATS && (selectedSeatUid == null || draft.findSeat(selectedSeatUid) == null) && !draft.seats().isEmpty()) {
            selectedSeatUid = draft.seats().get(0).uid();
        }
    }

    // ==================== Scale-Invariant Virtual Studio Coordinates ====================

    private void computeVirtualMetrics() {
        Minecraft mc = Minecraft.getInstance();
        int sw = Math.max(1, width);
        int sh = Math.max(1, height);
        int physW = mc != null ? Math.max(1, mc.getWindow().getScreenWidth()) : sw;
        int physH = mc != null ? Math.max(1, mc.getWindow().getScreenHeight()) : sh;
        double mcGuiScale = mc != null ? Math.max(1.0, mc.getWindow().getGuiScale()) : 1.0;

        // Lock virtual pixel size to an EXACT INTEGER multiple of physical screen pixels (2x at 1080p,
        // 3x at 1440p, 4x at 4K) so Minecraft's 16x16 Unihex CJK font renders 1:1 pixel-perfect with ZERO blur!
        int physPerVirt = Math.max(1, Math.min(physW / 800, physH / 450));
        if (physPerVirt >= 2) {
            uiScale = (float) (physPerVirt / mcGuiScale);
            vw = Math.max(760, Math.round(sw / uiScale));
            vh = Math.max(430, Math.round(sh / uiScale));
        } else {
            float scaleByW = sw / 820.0f;
            float scaleByH = sh / 460.0f;
            uiScale = Math.max(0.1f, Math.min(scaleByW, scaleByH));
            vw = Math.max(760, Math.round(sw / uiScale));
            vh = Math.max(430, Math.round(sh / uiScale));
        }
        paramW = Mth.clamp((int) (vw * 0.305f), 268, 326);
        dockW = SUB_COL_W + COL_GAP + paramW;
    }

    private int subX() { return DOCK_PAD; }
    private int paramX() { return DOCK_PAD + SUB_COL_W + COL_GAP; }
    private int dockRight() { return DOCK_PAD + dockW; }
    private int maxBodyBot() { return vh - 10; }
    private int bodyBot() {
        int maxBot = maxBodyBot();
        int desired = BODY_TOP + Math.max(112, lastContentH + 8);
        return Math.min(maxBot, desired);
    }
    private int opPanelX() { return vw - OP_PANEL_W - 4; }
    private int openStageLeft() { return uiHidden ? 0 : dockRight() + 8; }
    private int openStageRight() { return uiHidden ? vw : (listCollapsed ? vw - 8 : opPanelX() - 6); }
    private int viewportX() { return 0; }
    private int viewportW() { return vw; }

    /** Shifts the 3D camera target horizontally so the console centers cleanly in the open stage between Left & Right Koikatsu panels. */
    private Vec computeFramedLookAt() {
        Vec base = new Vec(
                deskBounds.center().x() + panX,
                deskBounds.center().y() + panY,
                deskBounds.center().z() + panZ);
        if (uiHidden) return base;
        double openCenterNorm = ((openStageLeft() + openStageRight()) * 0.5) / Math.max(1.0, (double) vw);
        double ndcTargetX = openCenterNorm * 2.0 - 1.0;
        double halfH = camDist * Math.tan(Math.toRadians(OmniConsoleStudioViewport.STUDIO_FOV_DEG * 0.5));
        double halfW = halfH * ((double) vw / Math.max(1.0, (double) vh));
        double shift = -ndcTargetX * halfW;
        double yr = Math.toRadians(camYawDeg);
        // World +right vector mapping to camera view +X under rotateY(+yaw) is (cos(yaw), 0, sin(yaw))
        return new Vec(base.x() + Math.cos(yr) * shift, base.y(), base.z() + Math.sin(yr) * shift);
    }

    private boolean isOverUiChrome(double mx, double my) {
        if (uiHidden) return false;
        // Top-left category tabs + mode pill + outfit box
        if (mx <= dockRight() + 18 && my <= BODY_PANEL_Y - 2) return true;
        // Left sub-menu column & main parameter window
        if (mx >= DOCK_PAD && mx <= dockRight() && my >= BODY_PANEL_Y && my <= bodyBot()) return true;
        // Bottom-left orange return button
        if (mx <= 52 && my >= vh - 52) return true;
        // Right-edge Koikatsu Operation Panel
        int opH = listCollapsed ? 24 : (vh - 8);
        if (mx >= opPanelX() && mx <= vw && my >= 4 && my <= 4 + opH) return true;
        // Bottom nameplate bar
        if (my >= vh - 40 && mx >= openStageLeft() && mx <= openStageRight()) return true;
        return false;
    }

    private double toVX(double screenX) { return screenX / uiScale; }
    private double toVY(double screenY) { return screenY / uiScale; }

    private void enableVirtualScissor(GuiGraphics gui, int vx0, int vy0, int vx1, int vy1) {
        int sx0 = Mth.clamp((int) Math.floor(vx0 * uiScale), 0, width);
        int sy0 = Mth.clamp((int) Math.floor(vy0 * uiScale), 0, height);
        int sx1 = Mth.clamp((int) Math.ceil(vx1 * uiScale), sx0, width);
        int sy1 = Mth.clamp((int) Math.ceil(vy1 * uiScale), sy0, height);
        gui.enableScissor(sx0, sy0, sx1, sy1);
    }

    private int toSX(int vx) { return Math.round(vx * uiScale); }
    private int toSY(int vy) { return Math.round(vy * uiScale); }
    private int toSW(int vx, int rw) { return Math.max(1, Math.round((vx + rw) * uiScale) - Math.round(vx * uiScale)); }
    private int toSH(int vy, int rh) { return Math.max(1, Math.round((vy + rh) * uiScale) - Math.round(vy * uiScale)); }

    // ==================== Master 3-Layer Koikatsu Studio Render ====================

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        computeVirtualMetrics();
        int mx = (int) Math.round(toVX(mouseX));
        int my = (int) Math.round(toVY(mouseY));

        clickTargets.clear();
        modalTargets.clear();
        sliderZones.clear();
        scrollbarZones.clear();
        pending3DCards.clear();
        pendingCardOverlays.clear();

        updateViewportHoverState(mx, my);

        // ------------------------------------------------------------------
        // PASS 1: Full-Screen Koikatsu Daylight Sky-Blue Studio Backdrop
        // ------------------------------------------------------------------
        var pose = gui.pose();
        pose.pushPose();
        pose.scale(uiScale, uiScale, 1.0f);
        OmniConsoleStudioViewport.drawStudioBackdrop(gui, 0, 0, vw, vh);
        pose.popPose();
        gui.flush();

        // ------------------------------------------------------------------
        // PASS 2: Full-Screen 3D Studio Viewport (Console Framed Center-Right!)
        // ------------------------------------------------------------------
        String activeGhostPart = null;
        if (mode == EditorMode.EDIT) {
            if (placingPartId != null) {
                activeGhostPart = placingPartId;
            } else if (relocatingUid != null) {
                PlacedControl rc = draft.findControl(relocatingUid);
                if (rc != null) activeGhostPart = rc.partId();
            }
        }
        boolean deferDmiCutout = draggingControlActive
                && draggingControlUid != null
                && draft.findControl(draggingControlUid) instanceof PlacedControl dc
                && dc.kind() == ControlKind.DMI;
        studioViewport.renderScene(
                0, 0, width, height,
                draft, testValues,
                computeFramedLookAt(), camYawDeg, camPitchDeg, camDist,
                selectedUid, hoveredControlUid,
                selectedSeatUid, activeNav == Nav.SEATS && !uiHidden,
                activeGhostPart, activeDragHit, deskBounds, deferDmiCutout);

        // ------------------------------------------------------------------
        // PASS 3: Translucent Koikatsu Left Scrim & Floating Parameter Window Body
        // ------------------------------------------------------------------
        pose.pushPose();
        pose.scale(uiScale, uiScale, 1.0f);
        if (!uiHidden) {
            // Subtle Koikatsu left ambient scrim so dark translucent menus & white labels pop cleanly
            gui.fill(0, 0, dockRight() + 12, vh, KoikatsuTheme.LEFT_SCRIM);
            renderParameterWindowBody(gui, mx, my);
        }
        pose.popPose();
        gui.flush();

        // ------------------------------------------------------------------
        // PASS 4: Hardware 3D Thumbnail Cards Rendered Inside Ice-Blue Tiles
        // ------------------------------------------------------------------
        if (!uiHidden) {
            for (Card3DJob job : pending3DCards) {
                job.renderTask().run();
            }
        }

        // ------------------------------------------------------------------
        // PASS 5: Foreground Koikatsu Chrome (Card Captions, Crimson Headers,
        //         Top Cyan/Pink Tabs, Left Blue/Pink Sub-Menus, Bottom-Left
        //         Orange Return, Nameplate, Right Operation Panel, Popups & Modal)
        // ------------------------------------------------------------------
        pose.pushPose();
        pose.scale(uiScale, uiScale, 1.0f);

        if (uiHidden) {
            int btnW = 92, btnH = 26;
            int bx = vw - btnW - 12, by = vh - btnH - 12;
            KoikatsuTheme.drawRoyalBlueButton(gui, font, bx, by, btnW, btnH, "显示界面", isHover(bx, by, btnW, btnH, mx, my));
            clickTargets.add(new HitRect(bx, by, btnW, btnH, () -> uiHidden = false));
        } else {
            // Card captions & bold coral-red selected rims over rendered 3D cards (clipped cleanly to parameter body)
            enableVirtualScissor(gui, paramX() + 2, BODY_TOP, paramX() + paramW - 2, bodyBot());
            for (Runnable overlay : pendingCardOverlays) {
                overlay.run();
            }
            gui.disableScissor();

            renderParameterWindowChrome(gui, mx, my);
            renderVerticalSubMenuSidebar(gui, mx, my);
            renderTopLeftCategoryBar(gui, mx, my);
            renderBottomLeftBackButton(gui, mx, my);
            renderStageNameplateAndBanners(gui, mx, my);
            renderRightOperationPanel(gui, mx, my);

            // Hover tooltip in 3D stage (or active angled drag indicator during Test Mode handle drag)
            if (mode == EditorMode.TEST && testDragHandleUid != null) {
                PlacedControl dc = draft.findControl(testDragHandleUid);
                if (dc != null && dc.kind() == ControlKind.HANDLE) {
                    renderTestDragOverlay(gui, dc);
                }
            } else if (hoveredControlUid != null && placingPartId == null && relocatingUid == null
                    && !draggingControlActive
                    && openDropdown == null && !hasModalOpen()
                    && !orbiting && !panning && !isOverUiChrome(mx, my)) {
                PlacedControl hc = draft.findControl(hoveredControlUid);
                if (hc != null) {
                    render3DHoverTooltip(gui, hc, mx, my);
                }
            }

            if (keyCapture != KeyCaptureTarget.NONE) {
                String msg = "请按下键盘按键 (ESC 取消)";
                int bw = Math.max(210, KoikatsuTheme.textWidth(font, msg, KoikatsuTheme.FONT_BODY) + 32);
                int bx = (openStageLeft() + openStageRight() - bw) / 2;
                KoikatsuTheme.drawPinkButton(gui, font, bx, 56, bw, 26, msg, false);
            }

            if (!toastMessage.isEmpty() && System.currentTimeMillis() < toastExpireMs) {
                int tw = Math.min(vw - 80, Math.max(120, KoikatsuTheme.textWidth(font, toastMessage, KoikatsuTheme.FONT_BODY) + 32));
                int tx = (openStageLeft() + openStageRight() - tw) / 2;
                KoikatsuTheme.drawRoyalBlueButton(gui, font, tx, vh - 72, tw, 24, toastMessage, false);
            }

            if (openDropdown != null) {
                renderOpenDropdownPopup(gui, openDropdown, mx, my);
            }
        }

        if (exitConfirmOpen) {
            renderExitConfirmModal(gui, mx, my);
        } else if (activeConfirmModal != null) {
            renderConfirmModal(gui, activeConfirmModal, mx, my);
        }

        pose.popPose();
    }

    private void updateViewportHoverState(int mx, int my) {
        if (draggingControlActive) {
            hoveredControlUid = null;
            return;
        }
        if (openDropdown != null || hasModalOpen() || isOverUiChrome(mx, my)) {
            hoveredControlUid = null;
            activeDragHit = null;
            return;
        }
        SurfaceRay ray = viewportRay(mx, my);
        if (ray == null) {
            hoveredControlUid = null;
            return;
        }
        if ((placingPartId != null || relocatingUid != null) && mode == EditorMode.EDIT) {
            activeDragHit = raycastRawDesk(ray);
            hoveredControlUid = null;
        } else {
            activeDragHit = null;
            var picked = OmniConsoleRuntime.pickLocalNorth(draft, ray.origin(), ray.direction(), 32.0);
            hoveredControlUid = picked.map(p -> p.control().uid()).orElse(null);
        }
    }

    private void render3DHoverTooltip(GuiGraphics gui, PlacedControl ctrl, int mx, int my) {
        String label = displayControlName(ctrl);
        if (ctrl.kind() == ControlKind.HANDLE && !ctrl.notches().isEmpty()) {
            int idx = Mth.clamp(testValues.getOrDefault(ctrl.uid(), ctrl.defaultNotch()), 0, ctrl.notches().size() - 1);
            label += " · " + ctrl.notches().get(idx).name();
        } else if (ctrl.kind() == ControlKind.BUTTON) {
            boolean on = testValues.getOrDefault(ctrl.uid(), 0) != 0;
            label += " · " + (on ? "开" : ctrl.pressMode().displayName());
        }
        int tw = KoikatsuTheme.textWidth(font, label, KoikatsuTheme.FONT_BODY) + 18;
        int th = 22;
        int tx = Mth.clamp(mx + 14, openStageLeft() + 4, openStageRight() - tw - 4);
        int ty = Mth.clamp(my - 28, 12, vh - th - 12);
        gui.fill(tx, ty, tx + tw, ty + th, 0xDC080A0D);
        gui.renderOutline(tx, ty, tw, th, 0xFFD0D6DE);
        KoikatsuTheme.drawCenteredLabel(gui, font, label, tx, ty, tw, th, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_WHITE, true);
    }

    /** Renders a sleek screen-angle-aligned drag guide line and live detent caption in Editor Test Mode. */
    private void renderTestDragOverlay(GuiGraphics gui, PlacedControl ctrl) {
        int count = Math.max(2, ctrl.notches().size());
        int cur = Mth.clamp(testValues.getOrDefault(ctrl.uid(), ctrl.defaultNotch()), 0, count - 1);
        double trackLen = Math.min(140.0, Math.max(64.0, (count - 1) * 18.0));
        double initSlider = 1.0 - (double) testDragStartNotch / (count - 1);
        double ox = testDragStartX - initSlider * trackLen * testDragDirX;
        double oy = testDragStartY - initSlider * trackLen * testDragDirY;
        double curSlider = 1.0 - (double) cur / (count - 1);
        double angle = Math.atan2(testDragDirY, testDragDirX);

        var pose = gui.pose();
        pose.pushPose();
        pose.translate((float) ox, (float) oy, 0f);
        pose.mulPose(com.mojang.math.Axis.ZP.rotation((float) angle));
        gui.fill(-3, -4, (int) Math.round(trackLen) + 3, 4, 0xCC12161E);
        gui.renderOutline(-3, -4, (int) Math.round(trackLen) + 6, 8, 0xFFE6ECF5);
        int thumbX = (int) Math.round(curSlider * trackLen);
        gui.fill(thumbX - 3, -5, thumbX + 3, 5, KoikatsuTheme.TILE_SEL_BORDER);
        pose.popPose();

        String label = displayControlName(ctrl) + " · " + ctrl.notches().get(cur).name();
        int tw = KoikatsuTheme.textWidth(font, label, KoikatsuTheme.FONT_BODY) + 16;
        int th = 20;
        int tx = Mth.clamp((int) Math.round(ox + 0.5 * trackLen * testDragDirX - tw * 0.5), openStageLeft() + 4, openStageRight() - tw - 4);
        int ty = Mth.clamp((int) Math.round(oy + 0.5 * trackLen * testDragDirY - th - 14), 12, vh - th - 12);
        gui.fill(tx, ty, tx + tw, ty + th, 0xDC080A0D);
        gui.renderOutline(tx, ty, tw, th, 0xFFD0D6DE);
        KoikatsuTheme.drawCenteredLabel(gui, font, label, tx, ty, tw, th, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_WHITE, true);
    }

    // ==================== 1. Top-Left Koikatsu Main Category Bar + Mode Pill + Outfit Box ====================

    private void renderTopLeftCategoryBar(GuiGraphics gui, int mx, int my) {
        Nav[] navs = Nav.values();
        int tx = DOCK_PAD;
        int ty = DOCK_PAD;

        for (Nav nav : navs) {
            boolean active = nav == activeNav;
            boolean hov = isHover(tx, ty, CAT_TAB_SIZE, CAT_TAB_SIZE, mx, my);
            int badge = nav == Nav.WIDGETS ? draft.controls().size()
                    : (nav == Nav.SEATS ? draft.seats().size() : 0);
            KoikatsuTheme.drawMainCategoryTab(gui, font, tx, ty, CAT_TAB_SIZE, CAT_TAB_SIZE,
                    nav.iconIdx, nav.railLabel, badge, active, hov);
            clickTargets.add(new HitRect(tx, ty, CAT_TAB_SIZE, CAT_TAB_SIZE, () -> setNav(nav, 0)));
            tx += CAT_TAB_SIZE + CAT_GAP;
        }

        // Iconic subtle gold bracket under 控件 & 属性 (nodding directly to Koikatsu's ┗━ コーデタイプ別 ━┛)
        int brX0 = DOCK_PAD + (CAT_TAB_SIZE + CAT_GAP);
        int brX1 = brX0 + CAT_TAB_SIZE * 2 + CAT_GAP;
        int brY = ty + CAT_TAB_SIZE + 3;
        gui.vLine(brX0 + 4, ty + CAT_TAB_SIZE + 1, brY, KoikatsuTheme.GOLD_DIVIDER);
        gui.vLine(brX1 - 5, ty + CAT_TAB_SIZE + 1, brY, KoikatsuTheme.GOLD_DIVIDER);
        gui.hLine(brX0 + 4, brX1 - 5, brY, KoikatsuTheme.GOLD_DIVIDER);

        // Koikatsu BGM-style glossy stadium pill for exclusive Output Mode (列车输出 pink / 红石输出 cyan)
        int pillX = tx + 4;
        int pillY = ty + 5;
        int pillW = 64;
        int pillH = 24;
        boolean trainMode = draft.isTrainMode();
        boolean pillHov = isHover(pillX, pillY, pillW, pillH, mx, my);
        KoikatsuTheme.drawModePill(gui, font, pillX, pillY, pillW, pillH,
                trainMode ? "列车输出" : "红石输出", trainMode, pillHov);
        clickTargets.add(new HitRect(pillX, pillY, pillW, pillH,
                () -> setConsoleOutputMode(trainMode ? OutputMode.REDSTONE : OutputMode.TRAIN)));

        // Koikatsu Outfit-style two-row selector box (Crimson header + Sky-Blue dropdown for 编辑/试驾)
        int boxX = pillX + pillW + 6;
        int boxY = ty;
        int boxW = 94;
        int boxH = CAT_TAB_SIZE;
        boolean boxHov = isHover(boxX, boxY, boxW, boxH, mx, my);
        KoikatsuTheme.drawOutfitSelectorBox(gui, font, boxX, boxY, boxW, boxH,
                "工作模式", mode == EditorMode.EDIT ? "编辑台面" : "实时试驾", boxHov);
        clickTargets.add(new HitRect(boxX, boxY, boxW, boxH,
                () -> setEditorMode(mode == EditorMode.EDIT ? EditorMode.TEST : EditorMode.EDIT)));
    }

    // ==================== 2. Left Vertical Royal-Blue / Rose-Pink Sub-Menu Pills ====================

    private void renderVerticalSubMenuSidebar(GuiGraphics gui, int mx, int my) {
        int bx = subX();
        int by = BODY_PANEL_Y;
        int bw = SUB_COL_W;
        for (int i = 0; i < activeNav.subtabs.length; i++) {
            String lbl = activeNav.subtabs[i];
            boolean active = i == activeSubtab;
            boolean hov = isHover(bx, by, bw, 22, mx, my);
            KoikatsuTheme.drawVerticalSubtab(gui, font, bx, by, bw, 22, lbl, active, hov);
            int idx = i;
            clickTargets.add(new HitRect(bx, by, bw, 22, () -> {
                commitActiveTextEdit();
                openDropdown = null;
                activeSubtab = idx;
                drawerScroll = 0;
            }));
            by += 26;
        }
    }

    private void renderBottomLeftBackButton(GuiGraphics gui, int mx, int my) {
        int size = 34;
        int bx = DOCK_PAD + 2;
        int by = vh - size - 8;
        KoikatsuTheme.drawOrangeBackButton(gui, bx, by, size, isHover(bx, by, size, size, mx, my));
        clickTargets.add(new HitRect(bx, by, size, size, this::requestCloseWithConfirm));
    }

    // ==================== 3. Main Translucent Dark Koikatsu Parameter / Asset Window ====================

    private void renderParameterWindowBody(GuiGraphics gui, int mx, int my) {
        int px = paramX();
        int py = BODY_PANEL_Y;
        int bot = bodyBot();
        int ph = bot - py;

        // Floating translucent charcoal Koikatsu window hugging its content cleanly over the live 3D scene
        KoikatsuTheme.drawKoikatsuWindow(gui, px, py, paramW, ph);
        clickTargets.add(new HitRect(px, py, paramW, ph, () -> {}));

        int innerX = px + 7;
        int innerW = paramW - 22; // leave room for right 7px Koikatsu black/silver scrollbar

        enableVirtualScissor(gui, px + 2, BODY_TOP, px + paramW - 2, bot);
        int startY = BODY_TOP + 6 - drawerScroll;
        int endY = switch (activeNav) {
            case DESK      -> renderDeskPanel(gui, innerX, startY, innerW, mx, my);
            case WIDGETS   -> renderWidgetsPanel(gui, innerX, startY, innerW, mx, my);
            case INSPECTOR -> renderInspectorPanel(gui, innerX, startY, innerW, mx, my);
            case SEATS     -> renderSeatsPanel(gui, innerX, startY, innerW, mx, my);
            case LINKS     -> renderLinksPanel(gui, innerX, startY, innerW, mx, my);
            case SHARE     -> renderSharePanel(gui, innerX, startY, innerW, mx, my);
        };
        gui.disableScissor();

        lastContentH = Math.max(96, (endY + drawerScroll) - BODY_TOP);
        int maxViewH = Math.max(40, maxBodyBot() - BODY_TOP - 4);
        maxDrawerScroll = Math.max(0, lastContentH - maxViewH);
        drawerScroll = MathClamp.clamp(drawerScroll, 0, maxDrawerScroll);
    }

    private void renderParameterWindowChrome(GuiGraphics gui, int mx, int my) {
        int px = paramX();
        int py = BODY_PANEL_Y;
        int bot = bodyBot();

        // Opaque Crimson-Red Koikatsu title bar cleanly caps the top of the parameter window
        clickTargets.add(new HitRect(px, py, paramW, PARAM_HDR_H, () -> {}));
        String subLabel = activeSubtab >= 0 && activeSubtab < activeNav.subtabs.length
                ? activeNav.subtabs[activeSubtab] : "";
        String fullTitle = subLabel.isEmpty() ? activeNav.panelTitle : (activeNav.panelTitle + " · " + subLabel);
        KoikatsuTheme.drawCrimsonHeader(gui, font, px, py, paramW, PARAM_HDR_H, fullTitle);

        if (selectedUid != null && activeNav == Nav.INSPECTOR) {
            int clrW = 50, clrX = px + paramW - clrW - 4, clrY = py + 2;
            KoikatsuTheme.drawSilverButton(gui, font, clrX, clrY, clrW, 18, "取消",
                    isHover(clrX, clrY, clrW, 18, mx, my));
            clickTargets.add(new HitRect(clrX, clrY, clrW, 18, () -> {
                commitActiveTextEdit();
                selectedUid = null;
                relocatingUid = null;
            }));
        }

        int sbX = px + paramW - 10;
        int sbY = BODY_TOP + 4;
        int sbH = Math.max(20, bot - BODY_TOP - 8);
        if (maxDrawerScroll > 0 && sbH > 20) {
            ScrollbarZone sb = new ScrollbarZone(ScrollbarId.DRAWER, sbX, sbY, KoikatsuTheme.SCROLLBAR_W, sbH,
                    drawerScroll, maxDrawerScroll, v -> drawerScroll = MathClamp.clamp(v, 0, maxDrawerScroll));
            scrollbarZones.add(sb);
            boolean hl = (activeScrollbarDrag != null && activeScrollbarDrag.id() == ScrollbarId.DRAWER)
                    || (openDropdown == null && sb.contains(mx, my));
            KoikatsuTheme.drawScrollbar(gui, sbX, sbY, sbH, drawerScroll, maxDrawerScroll, hl);
        }
    }

    private void addDrawerHitRect(int x, int y, int w, int h, Runnable onClick, Runnable onPressDown) {
        int y0 = Math.max(BODY_TOP, y);
        int y1 = Math.min(bodyBot(), y + h);
        if (y1 > y0) {
            clickTargets.add(new HitRect(x, y0, w, y1 - y0, onClick, onPressDown));
        }
    }

    private void addDrawerHitRect(int x, int y, int w, int h, Runnable onClick) {
        addDrawerHitRect(x, y, w, h, onClick, null);
    }

    // ==================== Tab 1: 台体 (3-Col Koikatsu Ice-Blue 3D Desk Grid + Custom Model) ====================

    private int renderDeskPanel(GuiGraphics gui, int x, int y, int w, int mx, int my) {
        List<DeskStyleDef> filtered = new ArrayList<>();
        for (DeskStyleDef d : OmniConsoleCatalog.deskStyles()) {
            if (activeSubtab == 1 && d.customModel()) continue;
            if (activeSubtab == 2 && !d.customModel()) continue;
            filtered.add(d);
        }

        // Koikatsu black ◀ Current Desk ▶ selector bar
        int selIdx = -1;
        for (int i = 0; i < filtered.size(); i++) {
            if (filtered.get(i).id().equals(draft.deskStyleId())) { selIdx = i; break; }
        }
        String curTitle = OmniConsoleCatalog.deskStyle(draft.deskStyleId()).displayName();
        KoikatsuTheme.drawPrevNextHeaderBar(gui, font, x, y, w, 20, curTitle);
        if (filtered.size() > 1) {
            final int curI = selIdx < 0 ? 0 : selIdx;
            addDrawerHitRect(x, y, 20, 20, () -> selectDeskStyle(filtered.get((curI - 1 + filtered.size()) % filtered.size())));
            addDrawerHitRect(x + w - 20, y, 20, 20, () -> selectDeskStyle(filtered.get((curI + 1) % filtered.size())));
        }
        y += 25;

        int cols = 3;
        int gap = 6;
        int colW = (w - gap * (cols - 1)) / cols;
        int thumbH = 68;
        int cardH = thumbH + 18;

        for (int i = 0; i < filtered.size(); i++) {
            DeskStyleDef desk = filtered.get(i);
            int cx = x + (i % cols) * (colW + gap);
            int cy = y + (i / cols) * (cardH + gap);
            boolean sel = desk.id().equals(draft.deskStyleId());
            boolean hov = my >= BODY_TOP && my <= bodyBot() && isHover(cx, cy, colW, cardH, mx, my);
            KoikatsuTheme.drawThumbTile(gui, cx, cy, colW, cardH, sel, hov);

            if (cy >= BODY_TOP - 2 && cy + thumbH <= bodyBot() + 2) {
                CustomDeskMeshRef customRef = draft.customDesk();
                int rx = cx + 3, ry = cy + 3, rw = colW - 6, rh = thumbH - 4;
                pending3DCards.add(new Card3DJob(rx, ry, rw, rh, () ->
                        OmniConsoleCard3DRenderer.renderDeskCard(desk, customRef,
                                toSX(rx), toSY(ry), toSW(rx, rw), toSH(ry, rh), hov)));
            }

            final int fx = cx, fy = cy, fw = colW, fh = cardH, fth = thumbH;
            final boolean fsel = sel;
            pendingCardOverlays.add(() -> {
                gui.fill(fx + 2, fy + fth, fx + fw - 2, fy + fh - 2, fsel ? 0xE6C93658 : 0xD8151A22);
                String lbl = KoikatsuTheme.trimText(font, desk.displayName(), fw - 6, KoikatsuTheme.FONT_BADGE);
                KoikatsuTheme.drawCenteredLabel(gui, font, lbl, fx + 2, fy + fth, fw - 4, fh - fth - 2,
                        KoikatsuTheme.FONT_BADGE, KoikatsuTheme.TEXT_WHITE, false);
                if (fsel) {
                    gui.renderOutline(fx, fy, fw, fh, KoikatsuTheme.TILE_SEL_BORDER);
                    gui.renderOutline(fx + 1, fy + 1, fw - 2, fh - 2, KoikatsuTheme.TILE_SEL_BORDER);
                }
            });
            addDrawerHitRect(cx, cy, colW, cardH, () -> selectDeskStyle(desk));
        }
        y += ((filtered.size() + cols - 1) / cols) * (cardH + gap) + 6;

        if (draft.hasCustomModel()) {
            boolean impHov = my >= BODY_TOP && my <= bodyBot() && isHover(x, y, w, 24, mx, my);
            KoikatsuTheme.drawRoyalBlueButton(gui, font, x, y, w, 24,
                    fileDialogBusy ? "导入中..." : "导入自定义模型 (.bbmodel / .obj / .glb)", impHov);
            addDrawerHitRect(x, y, w, 24, this::openImportCustomDeskDialog);
            y += 30;
            CustomDeskMeshRef ref = draft.customDesk();
            if (ref != null) {
                KoikatsuTheme.drawSectionBar(gui, font, x, y, w, 20, "模型姿态微调");
                y += 24;
                y = renderHorizontalSlider(gui, x, y, w, "缩放", ref.scale(), 0.25, 3.0, 0.05, 1.0, "x", SliderTone.TEAL,
                        v -> updateCustomDesk(new CustomDeskMeshRef(ref.meshHash(), ref.textureHashes(), v, ref.offsetX(), ref.offsetY(), ref.offsetZ(), ref.yawDeg())), mx, my);
                y = renderHorizontalSlider(gui, x, y, w, "旋转", ref.yawDeg(), -180, 180, 5, 0.0, "°", SliderTone.TEAL,
                        v -> updateCustomDesk(new CustomDeskMeshRef(ref.meshHash(), ref.textureHashes(), ref.scale(), ref.offsetX(), ref.offsetY(), ref.offsetZ(), Math.round(v))), mx, my);
                y = renderHorizontalSlider(gui, x, y, w, "高度", ref.offsetY(), -0.5, 1.0, 0.02, 0.0, "m", SliderTone.TEAL,
                        v -> updateCustomDesk(new CustomDeskMeshRef(ref.meshHash(), ref.textureHashes(), ref.scale(), ref.offsetX(), v, ref.offsetZ(), ref.yawDeg())), mx, my);
                y += 6;
            }
        }
        return y + 10;
    }

    private void selectDeskStyle(DeskStyleDef desk) {
        if (desk.customModel()) {
            if (draft.customDesk() == null) {
                openImportCustomDeskDialog();
            } else {
                updateDraft(draft.withDeskStyle(OmniConsoleCatalog.DESK_CUSTOM_MODEL, draft.customDesk()));
                applyCamPreset(activeCamPreset != null ? activeCamPreset : CamPreset.DRIVER);
            }
            return;
        }
        DeskStyleDef prevStyle = OmniConsoleCatalog.deskStyle(draft.deskStyleId());
        OmniConsoleConfig next = draft.withDeskStyle(desk.id(), null);
        if (!next.controls().isEmpty() && !prevStyle.meshId().equals(desk.meshId())) {
            List<DeskTriangle> tris = OmniConsoleMeshLibrary.resolveDeskTriangles(next, CustomClientAssetCache::meshForHash);
            if (!tris.isEmpty()) {
                List<PlacedControl> snapped = new ArrayList<>(next.controls().size());
                for (PlacedControl c : next.controls()) {
                    MeshHit hit = OmniConsoleMeshRaycaster.nearestSurfacePoint(c.pos(), tris);
                    snapped.add(hit != null ? c.withPose(hit.pos(), hit.normal(), c.rotDeg(), c.scale()) : c);
                }
                next = next.withControls(snapped);
            }
        }
        updateDraft(next);
        applyCamPreset(activeCamPreset != null ? activeCamPreset : CamPreset.DRIVER);
    }

    private void updateCustomDesk(CustomDeskMeshRef ref) {
        updateDraft(draft.withDeskStyle(OmniConsoleCatalog.DESK_CUSTOM_MODEL, ref));
    }

    // ==================== Tab 2: 控件 (3-Col Koikatsu Ice-Blue 3D Control Grid, Click-to-Place) ====================

    private int renderWidgetsPanel(GuiGraphics gui, int x, int y, int w, int mx, int my) {
        List<ControlPartDef> filtered = new ArrayList<>();
        for (ControlPartDef p : OmniConsoleCatalog.controlParts()) {
            if (activeSubtab == 1 && p.kind() != ControlKind.HANDLE) continue;
            if (activeSubtab == 2 && p.kind() != ControlKind.BUTTON) continue;
            if (activeSubtab == 3 && p.kind() != ControlKind.DMI) continue;
            filtered.add(p);
        }

        String curPlaceTitle = placingPartId != null
                ? ("点击台面放置：" + OmniConsoleCatalog.controlPart(placingPartId).displayName())
                : "选择控件后点击右侧 3D 台面放置";
        KoikatsuTheme.drawPrevNextHeaderBar(gui, font, x, y, w, 20, curPlaceTitle);
        y += 25;

        int cols = 3;
        int gap = 6;
        int colW = (w - gap * (cols - 1)) / cols;
        int thumbH = 66;
        int cardH = thumbH + 18;

        for (int i = 0; i < filtered.size(); i++) {
            ControlPartDef part = filtered.get(i);
            int cx = x + (i % cols) * (colW + gap);
            int cy = y + (i / cols) * (cardH + gap);
            boolean placing = part.id().equals(placingPartId);
            boolean hov = my >= BODY_TOP && my <= bodyBot() && isHover(cx, cy, colW, cardH, mx, my);
            KoikatsuTheme.drawThumbTile(gui, cx, cy, colW, cardH, placing, hov);

            if (cy >= BODY_TOP - 2 && cy + thumbH <= bodyBot() + 2) {
                int rx = cx + 3, ry = cy + 3, rw = colW - 6, rh = thumbH - 4;
                pending3DCards.add(new Card3DJob(rx, ry, rw, rh, () ->
                        OmniConsoleCard3DRenderer.renderControlCard(part,
                                toSX(rx), toSY(ry), toSW(rx, rw), toSH(ry, rh), hov)));
            }

            final int fx = cx, fy = cy, fw = colW, fh = cardH, fth = thumbH;
            final boolean fpl = placing;
            pendingCardOverlays.add(() -> {
                gui.fill(fx + 2, fy + fth, fx + fw - 2, fy + fh - 2, fpl ? 0xE6C93658 : 0xD8151A22);
                String lbl = KoikatsuTheme.trimText(font, part.displayName(),
                        fw - (part.defaultButtonColor() != null ? 16 : 6), KoikatsuTheme.FONT_BADGE);
                KoikatsuTheme.drawCenteredLabel(gui, font, lbl, fx + 2, fy + fth,
                        fw - (part.defaultButtonColor() != null ? 14 : 4), fh - fth - 2,
                        KoikatsuTheme.FONT_BADGE, KoikatsuTheme.TEXT_WHITE, false);
                if (part.defaultButtonColor() != null) {
                    KoikatsuTheme.drawColorDot(gui, fx + fw - 12, fy + fth + 4, 8, part.defaultButtonColor().rgb());
                }
                if (fpl) {
                    gui.renderOutline(fx, fy, fw, fh, KoikatsuTheme.TILE_SEL_BORDER);
                    gui.renderOutline(fx + 1, fy + 1, fw - 2, fh - 2, KoikatsuTheme.TILE_SEL_BORDER);
                }
            });

            addDrawerHitRect(cx, cy, colW, cardH, () -> togglePlacingPart(part.id()));
        }
        return y + ((filtered.size() + cols - 1) / cols) * (cardH + gap) + 12;
    }

    private void togglePlacingPart(String partId) {
        if (mode != EditorMode.EDIT) setEditorMode(EditorMode.EDIT);
        relocatingUid = null;
        placingPartId = partId.equals(placingPartId) ? null : partId;
    }

    private PlacedControl spawnControlAtHit(String partId, MeshHit hit) {
        Vec pos = hit != null ? hit.pos() : deskBounds.center();
        Vec norm = hit != null ? hit.normal() : new Vec(0, 1, 0);
        String uid = "ctrl_" + UUID.randomUUID().toString().substring(0, 8);
        PlacedControl created = OmniConsoleConfig.createDefaultControl(uid, partId, pos, norm);
        List<PlacedControl> next = new ArrayList<>(draft.controls());
        next.add(created);
        selectedUid = uid;
        expandedNotchIdx = 0;
        updateDraft(draft.withControls(next));
        return created;
    }

    // ==================== Tab 3: 属性 (Inspector: 行为配置 / 姿态重放) ====================

    private int renderInspectorPanel(GuiGraphics gui, int x, int y, int w, int mx, int my) {
        PlacedControl ctrl = draft.findControl(selectedUid);
        if (ctrl == null) {
            KoikatsuTheme.drawCard(gui, x, y, w, 72, false, false);
            KoikatsuTheme.drawScaledTextCentered(gui, font, "请在右侧 3D 台面或控件列表中选中控件",
                    x + w / 2.0f, y + 30, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_MUTED);
            return y + 90;
        }

        // Header Card (inline white name input + 复制 + 删除; plus 6-color row for buttons)
        int hdrH = ctrl.kind() == ControlKind.BUTTON ? 80 : 38;
        KoikatsuTheme.drawCard(gui, x, y, w, hdrH, false, false);
        int btnW = 38;
        int delX = x + w - btnW - 6;
        int dupX = delX - btnW - 4;
        int nameW = dupX - (x + 6) - 4;
        renderInlineTextBox(gui, x + 6, y + 6, nameW, 24, ctrl.name(), TextEditTarget.CONTROL_NAME,
                ctrl.kind() == ControlKind.BUTTON ? "按钮名称" : "控件名称");
        boolean dupHov = my >= BODY_TOP && my <= bodyBot() && isHover(dupX, y + 6, btnW, 24, mx, my);
        KoikatsuTheme.drawSilverButton(gui, font, dupX, y + 6, btnW, 24, "复制", dupHov);
        addDrawerHitRect(dupX, y + 6, btnW, 24, () -> duplicateControl(ctrl));
        KoikatsuTheme.drawDangerButton(gui, font, delX, y + 6, btnW, 24, "删除");
        addDrawerHitRect(delX, y + 6, btnW, 24, () -> deleteControl(ctrl.uid()));

        if (ctrl.kind() == ControlKind.BUTTON) {
            int gap = 4;
            int cellW = (w - 12 - gap * 5) / 6;
            int cy = y + 36;
            ButtonColor[] cols = ButtonColor.values();
            for (int i = 0; i < cols.length; i++) {
                ButtonColor bc = cols[i];
                int bx = x + 6 + i * (cellW + gap);
                boolean active = bc == ctrl.buttonColor();
                boolean hov = my >= BODY_TOP && my <= bodyBot() && isHover(bx, cy, cellW, 36, mx, my);
                KoikatsuTheme.drawCard(gui, bx, cy, cellW, 36, active, hov);
                KoikatsuTheme.drawColorDot(gui, bx + (cellW - 12) / 2, cy + 5, 12, bc.rgb());
                KoikatsuTheme.drawScaledTextCentered(gui, font, bc.displayName().substring(0, 1),
                        bx + cellW / 2.0f, cy + 21.0f, KoikatsuTheme.FONT_SMALL,
                        active ? KoikatsuTheme.TEXT_WHITE : KoikatsuTheme.TEXT_SUB);
                addDrawerHitRect(bx, cy, cellW, 36, () -> changeButtonColor(ctrl, bc));
            }
        }
        y += hdrH + 8;

        // Subtab 1: 姿态重放 (Relocate button + 5 Koikatsu teal-mint horizontal sliders with Reset)
        if (activeSubtab == 1) {
            boolean isRelocating = ctrl.uid().equals(relocatingUid);
            String relocText = isRelocating ? "请点击 3D 台面新位置（点此取消）" : "重新放置控件位置";
            boolean relocHov = my >= BODY_TOP && my <= bodyBot() && isHover(x, y, w, 24, mx, my);
            if (isRelocating) {
                KoikatsuTheme.drawPinkButton(gui, font, x, y, w, 24, relocText, relocHov);
            } else {
                KoikatsuTheme.drawRoyalBlueButton(gui, font, x, y, w, 24, relocText, relocHov);
            }
            addDrawerHitRect(x, y, w, 24, () -> {
                if (mode != EditorMode.EDIT) setEditorMode(EditorMode.EDIT);
                placingPartId = null;
                if (ctrl.uid().equals(relocatingUid)) {
                    relocatingUid = null;
                    activeDragHit = null;
                } else {
                    relocatingUid = ctrl.uid();
                    toast("请点击右侧 3D 台面选择新位置");
                }
            });
            y += 30;

            KoikatsuTheme.drawSectionBar(gui, font, x, y, w, 20, "位置与姿态");
            y += 24;
            y = renderHorizontalSlider(gui, x, y, w, "X 偏移", ctrl.pos().x() - 0.5, -1.5, 1.5, 0.02, 0.0, "", SliderTone.TEAL,
                    v -> replaceSelected(ctrl.withPose(new Vec(v + 0.5, ctrl.pos().y(), ctrl.pos().z()), ctrl.normal(), ctrl.rotDeg(), ctrl.scale())), mx, my);
            y = renderHorizontalSlider(gui, x, y, w, "Y 高度", ctrl.pos().y(), 0.2, 1.8, 0.02, 1.0, "", SliderTone.TEAL,
                    v -> replaceSelected(ctrl.withPose(new Vec(ctrl.pos().x(), v, ctrl.pos().z()), ctrl.normal(), ctrl.rotDeg(), ctrl.scale())), mx, my);
            y = renderHorizontalSlider(gui, x, y, w, "Z 前后", ctrl.pos().z() - 0.5, -1.0, 2.5, 0.02, 0.2, "", SliderTone.TEAL,
                    v -> replaceSelected(ctrl.withPose(new Vec(ctrl.pos().x(), ctrl.pos().y(), v + 0.5), ctrl.normal(), ctrl.rotDeg(), ctrl.scale())), mx, my);
            y = renderHorizontalSlider(gui, x, y, w, "旋转", ctrl.rotDeg(), -180, 180, 5, 0.0, "°", SliderTone.TEAL,
                    v -> replaceSelected(ctrl.withPose(ctrl.pos(), ctrl.normal(), Math.round(v), ctrl.scale())), mx, my);
            y = renderHorizontalSlider(gui, x, y, w, "缩放", ctrl.scale(), 0.6, 1.5, 0.05, 1.0, "x", SliderTone.TEAL,
                    v -> replaceSelected(ctrl.withPose(ctrl.pos(), ctrl.normal(), ctrl.rotDeg(), v)), mx, my);
            return y + 12;
        }

        // Subtab 0: 行为配置 (governed strictly by console-wide OutputMode: TRAIN or REDSTONE)
        if (ctrl.kind() == ControlKind.DMI) {
            return renderDmiInspector(gui, x, y, w, ctrl, mx, my);
        }
        if (ctrl.kind() == ControlKind.HANDLE) {
            return renderHandleInspector(gui, x, y, w, ctrl, mx, my);
        }
        return renderButtonInspector(gui, x, y, w, ctrl, mx, my);
    }

    private int renderHandleInspector(GuiGraphics gui, int x, int y, int w, PlacedControl ctrl, int mx, int my) {
        int nCount = ctrl.notches().size();
        int curPreview = Mth.clamp(testValues.getOrDefault(ctrl.uid(), ctrl.defaultNotch()), 0, nCount - 1);
        boolean isRed = draft.isRedstoneMode();

        // Per-Handle Authentic 1A/2A Preset Dropdown (TRAIN mode)
        if (!isRed) {
            KoikatsuTheme.drawSectionBar(gui, font, x, y, w, 24, "手柄操作预设 (1A / 2A)");
            y += 28;
            HandlePreset matched = matchHandlePreset(ctrl);
            String presetLabel = matched != null ? matched.displayName() : "选择预设（CRH1A / CRH2A 手柄）...";
            renderDropdownField(gui, x, y, w, 28, "hpreset_" + ctrl.uid(), presetLabel,
                    matched != null ? matched.name() : "", () -> {
                        List<DropdownOption> opts = new ArrayList<>();
                        for (HandlePreset hp : HandlePreset.values()) {
                            opts.add(new DropdownOption(hp.name(), hp.displayName(), () -> {
                                PlacedControl applied = hp.applyTo(ctrl);
                                replaceSelected(applied);
                                testValues.put(ctrl.uid(), hp.defaultNotch());
                                expandedNotchIdx = Math.min(hp.defaultNotch(), applied.notches().size() - 1);
                                toast("已套用：" + hp.displayName());
                            }));
                        }
                        return opts;
                    }, mx, my);
            y += 36;
        }

        // Summary card: horizontal Koikatsu teal-mint sliders + 升档键/降档键
        KoikatsuTheme.drawSectionBar(gui, font, x, y, w, 20, "档位与按键");
        y += 24;
        y = renderHorizontalSlider(gui, x, y, w, "档位数", nCount,
                OmniConsoleConfig.MIN_NOTCHES, OmniConsoleConfig.MAX_NOTCHES, 1,
                OmniConsoleConfig.defaultNotchesForPart(ctrl.partId()).size(), "档", SliderTone.TEAL,
                v -> resizeNotches(ctrl, (int) Math.round(v)), mx, my);
        y = renderHorizontalSlider(gui, x, y, w, "档位预览", curPreview + 1,
                1, Math.max(2, nCount), 1, ctrl.defaultNotch() + 1, "", SliderTone.TEAL,
                v -> previewNotch(ctrl, (int) Math.round(v) - 1), mx, my);

        KoikatsuTheme.drawGoldDivider(gui, x, y + 2, w);
        y += 7;

        y = renderKeyCapRow(gui, x, y, w, "升档键 (+)", ctrl.keyUpCode(), KeyCaptureTarget.HANDLE_UP, mx, my,
                () -> replaceSelected(ctrl.withHandleKeys(0, ctrl.keyDownCode())));
        y = renderKeyCapRow(gui, x, y, w, "降档键 (−)", ctrl.keyDownCode(), KeyCaptureTarget.HANDLE_DOWN, mx, my,
                () -> replaceSelected(ctrl.withHandleKeys(ctrl.keyUpCode(), 0)));
        y += 6;

        // Collapsible Accordion Notch Cards
        KoikatsuTheme.drawSectionBar(gui, font, x, y, w, 24, "各档详情 (" + nCount + " 档)");
        y += 28;
        for (int i = 0; i < nCount; i++) {
            NotchSpec nt = ctrl.notches().get(i);
            boolean expanded = expandedNotchIdx == i;
            boolean isCur = curPreview == i;
            int idx = i;

            int bodyHeight = expanded ? measureNotchExpandedHeight(nt, isRed) : 0;
            int cardH = 34 + bodyHeight;
            boolean hdrHov = my >= BODY_TOP && my <= bodyBot() && !expanded && isHover(x, y, w, 34, mx, my);
            KoikatsuTheme.drawCard(gui, x, y, w, cardH, expanded, hdrHov);

            if (expanded) {
                gui.fill(x + 1, y + 1, x + w - 1, y + 33, 0xFF422238);
                gui.hLine(x + 2, x + w - 3, y + 33, 0xFF7A3B60);
            }
            KoikatsuTheme.drawNotchCircle(gui, font, x + 8, y + 7, 20, i + 1, isCur);
            String title = KoikatsuTheme.trimText(font, nt.name(), w - 138, KoikatsuTheme.FONT_BODY);
            KoikatsuTheme.drawText(gui, font, title, x + 34, y + 12, KoikatsuTheme.TEXT_WHITE, true);

            int rx = x + w - 14;
            KoikatsuTheme.drawChevron(gui, rx, y + 13, expanded, KoikatsuTheme.TEXT_WHITE);
            rx -= 6;
            String badgeTxt = isRed ? (nt.bindings().isEmpty() ? "" : nt.bindings().size() + "绑定")
                    : shortActionLabel(nt.action());
            if (!badgeTxt.isEmpty()) {
                int bw = Math.min(66, KoikatsuTheme.textWidth(font, badgeTxt, KoikatsuTheme.FONT_BADGE) + 12);
                rx -= bw;
                if (isRed) {
                    KoikatsuTheme.drawRedstoneCard(gui, rx, y + 8, bw, 18);
                    KoikatsuTheme.drawCenteredLabel(gui, font, badgeTxt, rx, y + 8, bw, 18, KoikatsuTheme.FONT_BADGE, KoikatsuTheme.TEXT_REDSTONE, true);
                } else {
                    gui.fill(rx, y + 8, rx + bw, y + 26, 0xCC1E3A5E);
                    gui.renderOutline(rx, y + 8, bw, 18, 0xFF66A8EE);
                    KoikatsuTheme.drawCenteredLabel(gui, font, badgeTxt, rx, y + 8, bw, 18, KoikatsuTheme.FONT_BADGE, KoikatsuTheme.TEXT_WHITE, true);
                }
                rx -= 4;
            }
            if (nt.returnTo() >= 0) {
                int rw = 30;
                rx -= rw;
                gui.fill(rx, y + 8, rx + rw, y + 26, 0xFF4A203A);
                gui.renderOutline(rx, y + 8, rw, 18, 0xFFCC4A88);
                KoikatsuTheme.drawCenteredLabel(gui, font, "回弹", rx, y + 8, rw, 18, KoikatsuTheme.FONT_BADGE, KoikatsuTheme.TEXT_WHITE, true);
            }

            addDrawerHitRect(x, y, w, 34, () -> {
                commitActiveTextEdit();
                openDropdown = null;
                expandedNotchIdx = expanded ? -1 : idx;
            });

            if (expanded) {
                int by = y + 40;
                int bx = x + 10;
                int bw = w - 20;
                int half = (bw - 8) / 2;

                KoikatsuTheme.drawScaledText(gui, font, "档位名称", bx, by, KoikatsuTheme.FONT_SMALL, KoikatsuTheme.TEXT_SUB);
                KoikatsuTheme.drawScaledText(gui, font, "松手停留", bx + half + 8, by, KoikatsuTheme.FONT_SMALL, KoikatsuTheme.TEXT_SUB);
                by += 14;
                renderInlineTextBox(gui, bx, by, half, 26, nt.name(), TextEditTarget.NOTCH_NAME, "档名");
                String retTxt = nt.returnTo() < 0 ? "保持当前档"
                        : ("#" + (nt.returnTo() + 1) + " " + ctrl.notches().get(nt.returnTo()).name());
                renderDropdownField(gui, bx + half + 8, by, half, 26,
                        "ret_" + ctrl.uid() + "_" + idx, retTxt, Integer.toString(nt.returnTo()), () -> {
                            List<DropdownOption> opts = new ArrayList<>();
                            opts.add(new DropdownOption("-1", "保持当前档", () -> setNotchReturn(ctrl, idx, -1)));
                            for (int k = 0; k < nCount; k++) {
                                int targetIdx = k;
                                String kLbl = "#" + (k + 1) + " " + ctrl.notches().get(k).name();
                                opts.add(new DropdownOption(Integer.toString(k), kLbl, () -> setNotchReturn(ctrl, idx, targetIdx)));
                            }
                            return opts;
                        }, mx, my);
                by += 34;

                if (!isRed) {
                    KoikatsuTheme.drawScaledText(gui, font, "列车行为", bx, by, KoikatsuTheme.FONT_SMALL, KoikatsuTheme.TEXT_SUB);
                    by += 14;
                    renderDropdownField(gui, bx, by, bw, 26,
                            "act_" + ctrl.uid() + "_" + idx, nt.action().displayName(), nt.action().name(), () -> {
                                List<DropdownOption> opts = new ArrayList<>();
                                for (TrainAction ta : TrainAction.allActions()) {
                                    opts.add(new DropdownOption(ta.name(), ta.displayName(),
                                            () -> setNotchAction(ctrl, idx, ta, nt.param())));
                                }
                                return opts;
                            }, mx, my);
                    by += 34;
                    if (nt.action().usesAnalogParam()) {
                        by = renderHorizontalSlider(gui, bx, by, bw, "输出强度", nt.param() * 100.0, 0, 100, 5, 100.0, "%",
                                SliderTone.TEAL,
                                v -> setNotchAction(ctrl, idx, nt.action(), Mth.clamp(v / 100.0, 0.0, 1.0)), mx, my);
                        by += 2;
                    }
                } else {
                    by = renderBindingsEditor(gui, bx, by, bw, ctrl, idx, nt.bindings(), mx, my);
                }

                KoikatsuTheme.drawGoldDivider(gui, bx, by, bw);
                by += 6;
                int prevW = 50;
                int prevX = bx + bw - prevW;
                KoikatsuTheme.drawSoftButton(gui, font, prevX, by, prevW, 22, "预览", false,
                        my >= BODY_TOP && my <= bodyBot() && isHover(prevX, by, prevW, 22, mx, my));
                addDrawerHitRect(prevX, by, prevW, 22, () -> previewNotch(ctrl, idx));
                if (isRed && !nt.bindings().isEmpty()) {
                    int syncW = 76;
                    int syncX = prevX - syncW - 6;
                    KoikatsuTheme.drawSoftButton(gui, font, syncX, by, syncW, 22, "同步至各档", false,
                            my >= BODY_TOP && my <= bodyBot() && isHover(syncX, by, syncW, 22, mx, my));
                    addDrawerHitRect(syncX, by, syncW, 22, () -> copyBindingsToAllNotches(ctrl, idx));
                }
            }
            y += cardH + 7;
        }
        return y + 12;
    }

    private static HandlePreset matchHandlePreset(PlacedControl ctrl) {
        if (ctrl == null || ctrl.kind() != ControlKind.HANDLE) return null;
        for (HandlePreset hp : HandlePreset.values()) {
            List<NotchSpec> ref = hp.notches();
            if (ctrl.notches().size() != ref.size()) continue;
            boolean ok = true;
            for (int i = 0; i < ref.size(); i++) {
                if (ctrl.notches().get(i).action() != ref.get(i).action()
                        || ctrl.notches().get(i).returnTo() != ref.get(i).returnTo()) {
                    ok = false;
                    break;
                }
            }
            if (ok) return hp;
        }
        return null;
    }

    private int measureNotchExpandedHeight(NotchSpec nt, boolean isRed) {
        int h = 6 + 48;
        if (!isRed) {
            h += 48 + (nt.action().usesAnalogParam() ? 30 : 0);
        } else {
            h += measureBindingsHeight(nt.bindings());
        }
        h += 34;
        return h;
    }

    private int measureBindingsHeight(List<RedstoneBinding> bindings) {
        int h = 0;
        for (RedstoneBinding b : bindings) {
            h += (b instanceof SableChannelBinding) ? 118 : 94;
        }
        h += 34;
        return h;
    }

    private int renderButtonInspector(GuiGraphics gui, int x, int y, int w, PlacedControl ctrl, int mx, int my) {
        boolean isRed = draft.isRedstoneMode();

        if (!isRed) {
            KoikatsuTheme.drawSectionBar(gui, font, x, y, w, 22, "按钮预设 (CRH1A)");
            y += 26;
            String curPresetLbl = "选择按钮预设...";
            String curPresetKey = "";
            for (ButtonPreset bp : ButtonPreset.values()) {
                if (bp.action() == ctrl.buttonAction() && bp.pressMode() == ctrl.pressMode()) {
                    curPresetLbl = bp.displayName();
                    curPresetKey = bp.name();
                    break;
                }
            }
            renderDropdownField(gui, x, y, w, 26, "bpreset_" + ctrl.uid(), curPresetLbl, curPresetKey, () -> {
                List<DropdownOption> opts = new ArrayList<>();
                for (ButtonPreset bp : ButtonPreset.values()) {
                    opts.add(new DropdownOption(bp.name(), bp.displayName(), () -> {
                        replaceSelected(bp.applyTo(ctrl));
                        toast("已套用：" + bp.displayName());
                    }));
                }
                return opts;
            }, mx, my);
            y += 34;
        }

        boolean showStrength = !isRed && ctrl.buttonAction().usesAnalogParam();
        int extraH = isRed ? measureBindingsHeight(ctrl.buttonBindings()) : (48 + (showStrength ? 30 : 0));
        int cardH = 114 + extraH;
        KoikatsuTheme.drawCard(gui, x, y, w, cardH, false, false);

        int bx = x + 10, bw = w - 20, iy = y + 10;

        // 按压方式: 按动 / 自锁
        KoikatsuTheme.drawText(gui, font, "按压方式", bx, iy + 8, KoikatsuTheme.TEXT_SUB, true);
        int mW = 58;
        int latchX = bx + bw - mW;
        int momX = latchX - mW - 6;
        boolean isMom = ctrl.pressMode() == ButtonPressMode.MOMENTARY;
        KoikatsuTheme.drawSoftButton(gui, font, momX, iy, mW, 24, "按动", isMom,
                my >= BODY_TOP && my <= bodyBot() && isHover(momX, iy, mW, 24, mx, my));
        KoikatsuTheme.drawSoftButton(gui, font, latchX, iy, mW, 24, "自锁", !isMom,
                my >= BODY_TOP && my <= bodyBot() && isHover(latchX, iy, mW, 24, mx, my));
        addDrawerHitRect(momX, iy, mW, 24, () -> replaceSelected(ctrl.withButtonProps(
                ctrl.buttonColor(), ButtonPressMode.MOMENTARY, ctrl.buttonAction(), ctrl.buttonBindings(), ctrl.keyCode())));
        addDrawerHitRect(latchX, iy, mW, 24, () -> replaceSelected(ctrl.withButtonProps(
                ctrl.buttonColor(), ButtonPressMode.LATCH, ctrl.buttonAction(), ctrl.buttonBindings(), ctrl.keyCode())));
        iy += 32;

        iy = renderKeyCapRow(gui, bx, iy, bw, "键盘按键", ctrl.keyCode(), KeyCaptureTarget.BUTTON_KEY, mx, my,
                () -> replaceSelected(ctrl.withButtonProps(ctrl.buttonColor(), ctrl.pressMode(),
                        ctrl.buttonAction(), ctrl.buttonBindings(), 0)));
        iy += 4;

        if (!isRed) {
            KoikatsuTheme.drawText(gui, font, "按钮行为", bx, iy, KoikatsuTheme.TEXT_SUB, true);
            iy += 13;
            renderDropdownField(gui, bx, iy, bw, 25, "btn_act_" + ctrl.uid(),
                    ctrl.buttonAction().displayName(), ctrl.buttonAction().name(), () -> {
                        List<DropdownOption> opts = new ArrayList<>();
                        for (TrainAction ta : TrainAction.allActions()) {
                            opts.add(new DropdownOption(ta.name(), ta.displayName(),
                                    () -> replaceSelected(ctrl.withButtonProps(
                                            ctrl.buttonColor(), ctrl.pressMode(), ta, ctrl.buttonBindings(), ctrl.keyCode()))));
                        }
                        return opts;
                    }, mx, my);
            iy += 33;
            if (showStrength) {
                iy = renderHorizontalSlider(gui, bx, iy, bw, "输出强度", ctrl.buttonParam() * 100.0,
                        0, 100, 5, 100.0, "%", SliderTone.TEAL,
                        v -> replaceSelected(ctrl.withButtonParam(Mth.clamp(v / 100.0, 0.0, 1.0))), mx, my);
                iy += 4;
            }
        } else {
            iy = renderBindingsEditor(gui, bx, iy, bw, ctrl, -1, ctrl.buttonBindings(), mx, my);
        }

        boolean active = testValues.getOrDefault(ctrl.uid(), 0) != 0;
        String testLbl = ctrl.pressMode() == ButtonPressMode.LATCH
                ? (active ? "已自锁（点击复位）" : "测试（点击自锁）")
                : (active ? "按下中..." : "按动测试");
        KoikatsuTheme.drawRoyalBlueButton(gui, font, bx, iy, bw, 24, testLbl,
                my >= BODY_TOP && my <= bodyBot() && isHover(bx, iy, bw, 24, mx, my));
        if (ctrl.pressMode() == ButtonPressMode.LATCH) {
            addDrawerHitRect(bx, iy, bw, 26, () -> triggerTestButtonLatch(ctrl));
        } else {
            addDrawerHitRect(bx, iy, bw, 26, () -> {}, () -> setTestButtonMomentary(ctrl, true));
        }
        return y + cardH + 12;
    }

    private int renderDmiInspector(GuiGraphics gui, int x, int y, int w, PlacedControl ctrl, int mx, int my) {
        int cardH = 94;
        KoikatsuTheme.drawCard(gui, x, y, w, cardH, false, false);
        int bx = x + 12, bw = w - 24, iy = y + 12;

        KoikatsuTheme.drawScaledText(gui, font, "外观", bx, iy + 6, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_SUB);
        int bW = 58;
        int darkX = bx + bw - bW;
        int greyX = darkX - bW - 6;
        KoikatsuTheme.drawSoftButton(gui, font, greyX, iy, bW, 26, "浅灰", !ctrl.darkShell(),
                my >= BODY_TOP && my <= bodyBot() && isHover(greyX, iy, bW, 26, mx, my));
        KoikatsuTheme.drawSoftButton(gui, font, darkX, iy, bW, 26, "深色", ctrl.darkShell(),
                my >= BODY_TOP && my <= bodyBot() && isHover(darkX, iy, bW, 26, mx, my));
        addDrawerHitRect(greyX, iy, bW, 26, () -> replaceSelected(ctrl.withDmiProps(false, ctrl.dmiSystem())));
        addDrawerHitRect(darkX, iy, bW, 26, () -> replaceSelected(ctrl.withDmiProps(true, ctrl.dmiSystem())));
        iy += 36;

        String[] sysIds = {"ctcs2_200h", "tcms_aux", "simple_gauge"};
        String[] sysNames = {"CTCS2-200H", "车辆信息", "基础仪表"};
        int cur = 0;
        for (int i = 0; i < sysIds.length; i++) if (sysIds[i].equals(ctrl.dmiSystem())) cur = i;
        KoikatsuTheme.drawScaledText(gui, font, "界面", bx, iy + 6, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_SUB);
        renderDropdownField(gui, bx + 48, iy, bw - 48, 26, "dmi_sys_" + ctrl.uid(),
                sysNames[cur], sysIds[cur], () -> {
                    List<DropdownOption> opts = new ArrayList<>();
                    for (int k = 0; k < sysIds.length; k++) {
                        String id = sysIds[k];
                        opts.add(new DropdownOption(id, sysNames[k],
                                () -> replaceSelected(ctrl.withDmiProps(ctrl.darkShell(), id))));
                    }
                    return opts;
                }, mx, my);
        return y + cardH + 12;
    }

    // ==================== Tab 4: 座椅 (Real 3D Seat Cards + Position / Yaw / Eye Height) ====================

    private int renderSeatsPanel(GuiGraphics gui, int x, int y, int w, int mx, int my) {
        if (selectedSeatUid != null && draft.findSeat(selectedSeatUid) == null) {
            selectedSeatUid = draft.seats().isEmpty() ? null : draft.seats().get(0).uid();
        }
        PlacedSeat curSeat = draft.findSeat(selectedSeatUid);

        KoikatsuTheme.drawSectionBar(gui, font, x, y, w, 24, "座椅形态");
        y += 30;

        List<SeatStyleDef> styles = OmniConsoleCatalog.seatStyles();
        int gap = 8;
        int colW = (w - gap) / 2;
        int thumbH = 74;
        int cardH = thumbH + 20;

        for (int i = 0; i < styles.size(); i++) {
            SeatStyleDef style = styles.get(i);
            int cx = x + (i % 2) * (colW + gap);
            int cy = y + (i / 2) * (cardH + gap);
            boolean sel = curSeat != null && style.id().equals(curSeat.seatStyleId());
            boolean hov = my >= BODY_TOP && my <= bodyBot() && isHover(cx, cy, colW, cardH, mx, my);
            KoikatsuTheme.drawThumbTile(gui, cx, cy, colW, cardH, sel, hov);

            if (cy >= BODY_TOP - 2 && cy + thumbH <= bodyBot() + 2) {
                int rx = cx + 3, ry = cy + 3, rw = colW - 6, rh = thumbH - 4;
                pending3DCards.add(new Card3DJob(rx, ry, rw, rh, () ->
                        OmniConsoleCard3DRenderer.renderSeatCard(style,
                                toSX(rx), toSY(ry), toSW(rx, rw), toSH(ry, rh), hov)));
            }
            final int fx = cx, fy = cy, fw = colW, fh = cardH, fth = thumbH;
            final boolean fsel = sel;
            pendingCardOverlays.add(() -> {
                gui.fill(fx + 2, fy + fth, fx + fw - 2, fy + fh - 2, fsel ? 0xE6C93658 : 0xD8151A22);
                String lbl = KoikatsuTheme.trimText(font, style.displayName(), fw - 8, KoikatsuTheme.FONT_SMALL);
                KoikatsuTheme.drawCenteredLabel(gui, font, lbl, fx + 2, fy + fth, fw - 4, fh - fth - 2,
                        KoikatsuTheme.FONT_SMALL, KoikatsuTheme.TEXT_WHITE, false);
                if (fsel) {
                    gui.renderOutline(fx, fy, fw, fh, KoikatsuTheme.TILE_SEL_BORDER);
                    gui.renderOutline(fx + 1, fy + 1, fw - 2, fh - 2, KoikatsuTheme.TILE_SEL_BORDER);
                }
            });
            addDrawerHitRect(cx, cy, colW, cardH, () -> {
                PlacedSeat active = draft.findSeat(selectedSeatUid);
                if (active != null) {
                    updateDraft(draft.replaceSeat(active.withStyle(style.id())));
                } else {
                    addNewSeat(style.id());
                }
            });
        }
        y += ((styles.size() + 1) / 2) * (cardH + gap) + 6;

        // Seat list bar + Add / Delete
        final PlacedSeat activeSeat = curSeat;
        boolean canAdd = draft.seats().size() < OmniConsoleConfig.MAX_SEATS;
        int addW = activeSeat != null ? w - 58 : w;
        if (canAdd) {
            KoikatsuTheme.drawRoyalBlueButton(gui, font, x, y, addW, 24, "+ 添加驾驶座",
                    my >= BODY_TOP && my <= bodyBot() && isHover(x, y, addW, 24, mx, my));
            addDrawerHitRect(x, y, addW, 24, () -> addNewSeat(
                    activeSeat != null ? activeSeat.seatStyleId() : OmniConsoleCatalog.SEAT_GENERIC_LOCO));
        } else {
            KoikatsuTheme.drawLockedPill(gui, font, x, y, addW, 24, "已达上限 (4)");
        }
        if (activeSeat != null) {
            int delW = 50;
            KoikatsuTheme.drawDangerButton(gui, font, x + w - delW, y, delW, 24, "删除");
            addDrawerHitRect(x + w - delW, y, delW, 24, () -> {
                OmniConsoleConfig next = draft.removeSeat(activeSeat.uid());
                selectedSeatUid = next.seats().isEmpty() ? null : next.seats().get(0).uid();
                updateDraft(next);
            });
        }
        y += 32;

        if (!draft.seats().isEmpty()) {
            int chipGap = 5;
            int chipW = (w - chipGap * 3) / 4;
            for (int i = 0; i < draft.seats().size(); i++) {
                PlacedSeat s = draft.seats().get(i);
                int sx = x + i * (chipW + chipGap);
                boolean sel = s.uid().equals(selectedSeatUid);
                boolean hov = my >= BODY_TOP && my <= bodyBot() && isHover(sx, y, chipW, 22, mx, my);
                KoikatsuTheme.drawSoftButton(gui, font, sx, y, chipW, 22, "座椅 " + (i + 1), sel, hov);
                String uid = s.uid();
                addDrawerHitRect(sx, y, chipW, 22, () -> selectedSeatUid = uid);
            }
            y += 28;
        }

        curSeat = draft.findSeat(selectedSeatUid);
        if (curSeat == null) {
            KoikatsuTheme.drawCard(gui, x, y, w, 60, false, false);
            KoikatsuTheme.drawScaledTextCentered(gui, font, "点击上方座椅样式或「+ 添加驾驶座」",
                    x + w / 2.0f, y + 16, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_SUB);
            KoikatsuTheme.drawScaledTextCentered(gui, font, "游戏中右键座椅即可上座",
                    x + w / 2.0f, y + 36, KoikatsuTheme.FONT_SMALL, KoikatsuTheme.TEXT_MUTED);
            return y + 72;
        }

        PlacedSeat target = curSeat;
        KoikatsuTheme.drawSectionBar(gui, font, x, y, w, 20, "位置 · 旋转 · 视角高度");
        y += 24;
        y = renderHorizontalSlider(gui, x, y, w, "X 偏移", target.pos().x() - 0.5, -2.0, 2.0, 0.05, 0.0, "", SliderTone.TEAL,
                v -> updateDraft(draft.replaceSeat(target.withPose(new Vec(v + 0.5, target.pos().y(), target.pos().z()), target.yawDeg()))), mx, my);
        y = renderHorizontalSlider(gui, x, y, w, "Y 高度", target.pos().y(), -0.5, 1.5, 0.02, 0.0, "", SliderTone.TEAL,
                v -> updateDraft(draft.replaceSeat(target.withPose(new Vec(target.pos().x(), v, target.pos().z()), target.yawDeg()))), mx, my);
        y = renderHorizontalSlider(gui, x, y, w, "Z 前后", target.pos().z(), -1.5, 3.0, 0.05, 1.45, "", SliderTone.TEAL,
                v -> updateDraft(draft.replaceSeat(target.withPose(new Vec(target.pos().x(), target.pos().y(), v), target.yawDeg()))), mx, my);
        y = renderHorizontalSlider(gui, x, y, w, "旋转", target.yawDeg(), -180, 180, 5, 0.0, "°", SliderTone.TEAL,
                v -> updateDraft(draft.replaceSeat(target.withPose(target.pos(), Math.round(v)))), mx, my);
        y = renderHorizontalSlider(gui, x, y, w, "视角高度", target.eyeHeight(), 1.0, 2.5, 0.05, 1.75, "m", SliderTone.TEAL,
                v -> updateDraft(draft.replaceSeat(target.withEyeHeight(v))), mx, my);
        return y + 14;
    }

    private void addNewSeat(String styleId) {
        if (draft.seats().size() >= OmniConsoleConfig.MAX_SEATS) {
            toast("座椅数量已达上限");
            return;
        }
        int idx = draft.seats().size();
        double offsetX = idx == 0 ? 0.0 : (idx == 1 ? 1.0 : (idx == 2 ? -1.0 : 0.5));
        double z = Math.max(1.42, deskBounds.center().z() + deskBounds.hz() + 0.42);
        String uid = "seat_" + UUID.randomUUID().toString().substring(0, 8);
        PlacedSeat created = OmniConsoleConfig.createDefaultSeat(uid, styleId,
                new Vec(deskBounds.center().x() + offsetX, 0.0, z));
        List<PlacedSeat> next = new ArrayList<>(draft.seats());
        next.add(created);
        selectedSeatUid = uid;
        updateDraft(draft.withSeats(next));
    }

    // ==================== Redstone Multi-Bindings Cards (Horizontal Strength Sliders) ====================

    private int renderBindingsEditor(GuiGraphics gui, int x, int y, int w, PlacedControl ctrl,
                                     int notchIdx, List<RedstoneBinding> bindings, int mx, int my) {
        for (int i = 0; i < bindings.size(); i++) {
            RedstoneBinding b = bindings.get(i);
            int bindIdx = i;
            if (b instanceof CreateLinkBinding cl) {
                int ch = 88;
                KoikatsuTheme.drawCreateCard(gui, x, y, w, ch);
                KoikatsuTheme.drawText(gui, font, "无线红石", x + 8, y + 7, KoikatsuTheme.TEXT_CREATE, true);
                int rmW = 36;
                KoikatsuTheme.drawSoftButton(gui, font, x + w - rmW - 6, y + 4, rmW, 18, "移除", false,
                        my >= BODY_TOP && my <= bodyBot() && isHover(x + w - rmW - 6, y + 4, rmW, 18, mx, my));
                addDrawerHitRect(x + w - rmW - 6, y + 4, rmW, 18, () -> removeBinding(ctrl, notchIdx, bindIdx));

                gui.fill(x + 6, y + 25, x + w - 6, y + 53, 0xCC161922);
                gui.renderOutline(x + 6, y + 25, w - 12, 28, 0xFF6B4F24);
                KoikatsuTheme.drawMcFreqSlot(gui, x + 9, y + 28, 22, cl.freqItem1());
                KoikatsuTheme.drawText(gui, font, "+", x + 33, y + 35, KoikatsuTheme.TEXT_CREATE, true);
                KoikatsuTheme.drawMcFreqSlot(gui, x + 42, y + 28, 22, cl.freqItem2());
                int freqBtnW = 46;
                int freqBtnX = x + w - freqBtnW - 9;
                String itemPair = KoikatsuTheme.displayItemName(cl.freqItem1()) + "+" + KoikatsuTheme.displayItemName(cl.freqItem2());
                String clipped = KoikatsuTheme.trimText(font, itemPair, Math.max(12, freqBtnX - (x + 68)), KoikatsuTheme.FONT_SMALL);
                KoikatsuTheme.drawText(gui, font, clipped, x + 68, y + 35, KoikatsuTheme.TEXT_WHITE, true);
                KoikatsuTheme.drawAmberButton(gui, font, freqBtnX, y + 28, freqBtnW, 22, "频率");
                addDrawerHitRect(freqBtnX, y + 28, freqBtnW, 22, () -> openCreateFrequencyMenu(ctrl, notchIdx, bindIdx, cl));

                renderHorizontalSlider(gui, x + 8, y + 58, w - 16, "红石强度", cl.strength(), 0, 15, 1, 15, "", SliderTone.RED,
                        v -> updateBinding(ctrl, notchIdx, bindIdx, new CreateLinkBinding(cl.freqItem1(), cl.freqItem2(), (int) Math.round(v))), mx, my);
                y += ch + 6;
            } else if (b instanceof SableChannelBinding sb) {
                int ch = 112;
                KoikatsuTheme.drawSableCard(gui, x, y, w, ch);
                KoikatsuTheme.drawText(gui, font, "SableWire · " + sb.channelName(),
                        x + 8, y + 7, KoikatsuTheme.TEXT_SABLE, true);
                int rmW = 36;
                KoikatsuTheme.drawSilverButton(gui, font, x + w - rmW - 6, y + 4, rmW, 18, "移除",
                        my >= BODY_TOP && my <= bodyBot() && isHover(x + w - rmW - 6, y + 4, rmW, 18, mx, my));
                addDrawerHitRect(x + w - rmW - 6, y + 4, rmW, 18, () -> removeBinding(ctrl, notchIdx, bindIdx));

                int gridX = x + 8, gridW = w - 16, gap = 3;
                int cellW = (gridW - gap * 7) / 8;
                for (int n = 1; n <= OmniConsoleConfig.SABLE_CHANNEL_COUNT; n++) {
                    int gx = gridX + ((n - 1) % 8) * (cellW + gap);
                    int gy = y + 26 + ((n - 1) / 8) * 26;
                    boolean sel = sb.channel() == n;
                    gui.fill(gx, gy, gx + cellW, gy + 22, sel ? KoikatsuTheme.ACT_BLUE_TOP : 0xFF101620);
                    gui.renderOutline(gx, gy, cellW, 22, sel ? 0xFF8CD4FF : 0xFF3A5A7D);
                    KoikatsuTheme.drawCenteredLabel(gui, font, Integer.toString(n), gx, gy, cellW, 22,
                            KoikatsuTheme.FONT_SMALL, sel ? KoikatsuTheme.TEXT_WHITE : KoikatsuTheme.TEXT_SABLE, true);
                    int chNum = n;
                    addDrawerHitRect(gx, gy, cellW, 22, () -> updateBinding(ctrl, notchIdx, bindIdx,
                            new SableChannelBinding(chNum, sb.strength())));
                }

                renderHorizontalSlider(gui, x + 8, y + 82, w - 16, "信道强度", sb.strength(), 0, 15, 1, 15, "", SliderTone.TEAL,
                        v -> updateBinding(ctrl, notchIdx, bindIdx, new SableChannelBinding(sb.channel(), (int) Math.round(v))), mx, my);
                y += ch + 6;
            }
        }

        int halfW = (w - 8) / 2;
        KoikatsuTheme.drawCreateCard(gui, x, y, halfW, 28);
        KoikatsuTheme.drawCenteredLabel(gui, font, "+ 机械动力", x, y, halfW, 28, KoikatsuTheme.TEXT_CREATE, false);
        addDrawerHitRect(x, y, halfW, 28, () -> {
            List<RedstoneBinding> next = new ArrayList<>(bindings);
            int newIdx = next.size();
            CreateLinkBinding nb = new CreateLinkBinding("", "", 15);
            next.add(nb);
            setBindings(ctrl, notchIdx, next);
            if (OmniConsoleCompatHooks.isCreateLoaded()) {
                PlacedControl refreshed = draft.findControl(ctrl.uid());
                if (refreshed != null) openCreateFrequencyMenu(refreshed, notchIdx, newIdx, nb);
            }
        });

        KoikatsuTheme.drawSableCard(gui, x + halfW + 8, y, halfW, 28);
        KoikatsuTheme.drawCenteredLabel(gui, font, "+ SableWire", x + halfW + 8, y, halfW, 28, KoikatsuTheme.TEXT_SABLE, false);
        addDrawerHitRect(x + halfW + 8, y, halfW, 28, () -> {
            List<RedstoneBinding> next = new ArrayList<>(bindings);
            next.add(new SableChannelBinding((next.size() % OmniConsoleConfig.SABLE_CHANNEL_COUNT) + 1, 15));
            setBindings(ctrl, notchIdx, next);
        });
        return y + 34;
    }

    private void openCreateFrequencyMenu(PlacedControl ctrl, int notchIdx, int bindIdx, CreateLinkBinding cl) {
        commitActiveTextEdit();
        OmniConsoleNetwork.sendSaveConfig(anchorPos, draft);
        studioViewport.invalidateCache();
        OmniConsoleNetwork.sendOpenCreateFreq(anchorPos, ctrl.uid(), notchIdx, bindIdx, cl.freqItem1(), cl.freqItem2());
    }

    // ==================== Tab 5: 信道 (16 信道 / 无线红石) ====================

    private int renderLinksPanel(GuiGraphics gui, int x, int y, int w, int mx, int my) {
        if (!draft.isRedstoneMode()) {
            KoikatsuTheme.drawCard(gui, x, y, w, 86, false, false);
            KoikatsuTheme.drawScaledTextCentered(gui, font, "当前操作台为列车输出模式", x + w / 2.0f, y + 18,
                    KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_SUB);
            KoikatsuTheme.drawDangerButton(gui, font, x + 18, y + 44, w - 36, 26, "切换至红石输出模式");
            addDrawerHitRect(x + 18, y + 44, w - 36, 28, () -> setConsoleOutputMode(OutputMode.REDSTONE));
            return y + 100;
        }

        RedstoneSnapshot liveSnap = OmniConsoleRuntime.evaluateRedstone(draft, testValues);
        if (activeSubtab == 0) {
            boolean connected = OmniConsoleCompatHooks.isSableWireLoaded();
            KoikatsuTheme.drawCenteredLabel(gui, font, connected
                            ? "用线缆右键操作台，滚轮选信道，再右键接收面"
                            : "未接入 Drive-By-Wire，当前仅预览信道",
                    x, y, w, 18, connected ? KoikatsuTheme.TEXT_SABLE : KoikatsuTheme.TEXT_WARN, false);
            y += 22;
            @SuppressWarnings("unchecked")
            List<String[]>[] byCh = new List[OmniConsoleConfig.SABLE_CHANNEL_COUNT];
            for (int i = 0; i < byCh.length; i++) byCh[i] = new ArrayList<>();
            for (PlacedControl c : draft.controls()) {
                String cname = displayControlName(c);
                if (c.kind() == ControlKind.HANDLE) {
                    for (NotchSpec nt : c.notches()) {
                        for (RedstoneBinding b : nt.bindings()) {
                            if (b instanceof SableChannelBinding sb) {
                                byCh[sb.channel() - 1].add(new String[]{c.uid(), cname + "·" + nt.name() + " (" + sb.strength() + ")"});
                            }
                        }
                    }
                } else if (c.kind() == ControlKind.BUTTON) {
                    for (RedstoneBinding b : c.buttonBindings()) {
                        if (b instanceof SableChannelBinding sb) {
                            byCh[sb.channel() - 1].add(new String[]{c.uid(), cname + " (" + sb.strength() + ")"});
                        }
                    }
                }
            }

            int gap = 8;
            int colW = (w - gap) / 2;
            for (int row = 0; row < 8; row++) {
                int c0 = row * 2, c1 = c0 + 1;
                int rowH = Math.max(36, 30 + Math.max(byCh[c0].size(), byCh[c1].size()) * 16);
                for (int col = 0; col < 2; col++) {
                    int idx = c0 + col;
                    int cx = x + col * (colW + gap);
                    int live = liveSnap.sableChannel(idx + 1);
                    boolean used = !byCh[idx].isEmpty();
                    if (live > 0) {
                        KoikatsuTheme.drawSableCard(gui, cx, y, colW, rowH);
                    } else {
                        KoikatsuTheme.drawCard(gui, cx, y, colW, rowH, false, false);
                    }
                    KoikatsuTheme.drawScaledText(gui, font, OmniConsoleConfig.SABLE_CHANNEL_NAMES.get(idx), cx + 8, y + 7,
                            KoikatsuTheme.FONT_SMALL, used ? KoikatsuTheme.TEXT_SABLE : KoikatsuTheme.TEXT_MUTED);
                    String valStr = live > 0 ? Integer.toString(live) : (used ? "待机" : "空");
                    int vwTxt = KoikatsuTheme.textWidth(font, valStr, KoikatsuTheme.FONT_SMALL);
                    KoikatsuTheme.drawScaledText(gui, font, valStr, cx + colW - vwTxt - 8, y + 7,
                            KoikatsuTheme.FONT_SMALL, live > 0 ? 0xFF1E7BD6 : KoikatsuTheme.TEXT_MUTED);
                    int iy = y + 22;
                    for (String[] entry : byCh[idx]) {
                        String uid = entry[0];
                        String txt = KoikatsuTheme.trimText(font, entry[1], colW - 14, KoikatsuTheme.FONT_BADGE);
                        KoikatsuTheme.drawScaledText(gui, font, txt, cx + 7, iy, KoikatsuTheme.FONT_BADGE, KoikatsuTheme.TEXT_MAIN);
                        addDrawerHitRect(cx + 6, iy - 2, colW - 12, 16, () -> selectControlAndInspect(uid));
                        iy += 16;
                    }
                }
                y += rowH + gap;
            }
            return y + 10;
        }

        // Subtab 1: 无线红石 overview
        record CreateRow(PlacedControl ctrl, int notchIdx, int bindIdx, String src, CreateLinkBinding cl) {}
        List<CreateRow> rows = new ArrayList<>();
        for (PlacedControl c : draft.controls()) {
            String cname = displayControlName(c);
            if (c.kind() == ControlKind.HANDLE) {
                for (int ni = 0; ni < c.notches().size(); ni++) {
                    NotchSpec nt = c.notches().get(ni);
                    for (int bi = 0; bi < nt.bindings().size(); bi++) {
                        if (nt.bindings().get(bi) instanceof CreateLinkBinding cl) {
                            rows.add(new CreateRow(c, ni, bi, cname + "·" + nt.name(), cl));
                        }
                    }
                }
            } else if (c.kind() == ControlKind.BUTTON) {
                for (int bi = 0; bi < c.buttonBindings().size(); bi++) {
                    if (c.buttonBindings().get(bi) instanceof CreateLinkBinding cl) {
                        rows.add(new CreateRow(c, -1, bi, cname, cl));
                    }
                }
            }
        }
        if (rows.isEmpty()) {
            KoikatsuTheme.drawScaledTextCentered(gui, font, "无无线红石绑定", x + w / 2.0f, y + 54,
                    KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_MUTED);
            return y + 100;
        }
        for (CreateRow r : rows) {
            int rh = 58;
            KoikatsuTheme.drawCreateCard(gui, x, y, w, rh);
            KoikatsuTheme.drawScaledText(gui, font, KoikatsuTheme.trimText(font, r.src(), w - 70, KoikatsuTheme.FONT_BODY),
                    x + 10, y + 8, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_CREATE);
            addDrawerHitRect(x + 6, y + 4, w - 68, 20, () -> selectControlAndInspect(r.ctrl().uid()));
            KoikatsuTheme.drawMcFreqSlot(gui, x + 10, y + 28, 22, r.cl().freqItem1());
            KoikatsuTheme.drawScaledText(gui, font, "+", x + 36, y + 34, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_CREATE);
            KoikatsuTheme.drawMcFreqSlot(gui, x + 46, y + 28, 22, r.cl().freqItem2());
            KoikatsuTheme.drawScaledText(gui, font, "强度 " + r.cl().strength(), x + 76, y + 34, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_CREATE);
            int fbW = 46;
            KoikatsuTheme.drawAmberButton(gui, font, x + w - fbW - 10, y + 18, fbW, 24, "频率");
            addDrawerHitRect(x + w - fbW - 10, y + 18, fbW, 24,
                    () -> openCreateFrequencyMenu(r.ctrl(), r.notchIdx(), r.bindIdx(), r.cl()));
            y += rh + 8;
        }
        return y + 10;
    }

    // ==================== Tab 6: 分享 (分享码 / 内置预设) ====================

    private int renderSharePanel(GuiGraphics gui, int x, int y, int w, int mx, int my) {
        if (activeSubtab == 1) {
            KoikatsuTheme.drawSectionBar(gui, font, x, y, w, 24, "整车操作台预设（含座椅与控件）");
            y += 30;
            String[][] presets = {
                    {"generic_a", "通用机车驾驶台 A", "手轮 · 大/小闸 · 换向 · DMI · 双驾驶座"},
                    {"mini_a", "迷你机车驾驶台 A", "紧凑单人机车台 · 全套手柄 · DMI · 座椅"},
                    {"crh1a", "CRH1A 动车组", "17档定速主控 · 换向/车门钮 · DMI · 座椅"},
                    {"crh2a", "CRH2A 非统型", "11档牵引 · 10档制动 · 换向 · DMI · 座椅"}
            };
            for (String[] p : presets) {
                int ch = 54;
                boolean hov = my >= BODY_TOP && my <= bodyBot() && isHover(x, y, w, ch, mx, my);
                KoikatsuTheme.drawCard(gui, x, y, w, ch, false, hov);
                KoikatsuTheme.drawScaledText(gui, font, p[1], x + 12, y + 10, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_TITLE);
                KoikatsuTheme.drawScaledText(gui, font, KoikatsuTheme.trimText(font, p[2], w - 82, KoikatsuTheme.FONT_BADGE),
                        x + 12, y + 30, KoikatsuTheme.FONT_BADGE, KoikatsuTheme.TEXT_MUTED);
                int bw = 54;
                KoikatsuTheme.drawRoyalBlueButton(gui, font, x + w - bw - 10, y + 14, bw, 24, "载入", hov);
                String key = p[0];
                addDrawerHitRect(x, y, w, ch, () -> loadQuickPreset(key, p[1]));
                y += ch + 8;
            }
            return y + 10;
        }

        boolean useClassical = useChineseShareCode();
        if (draft.hasCustomModel()) {
            KoikatsuTheme.drawWarnCard(gui, x, y, w, 72);
            KoikatsuTheme.drawScaledText(gui, font, "自定义模型不支持分享码", x + 12, y + 12, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_WARN);
            KoikatsuTheme.drawRoyalBlueButton(gui, font, x + 12, y + 36, w - 24, 24, "切换内置台体",
                    my >= BODY_TOP && my <= bodyBot() && isHover(x + 12, y + 36, w - 24, 24, mx, my));
            addDrawerHitRect(x + 12, y + 36, w - 24, 24, () ->
                    selectDeskStyle(OmniConsoleCatalog.deskStyle(OmniConsoleCatalog.DESK_GENERIC_NAVY)));
            y += 84;
        } else {
            String shareCode = resolvePrimaryShareCode(useClassical);
            int expH = useClassical ? 114 : 94;
            KoikatsuTheme.drawCard(gui, x, y, w, expH, false, false);
            KoikatsuTheme.drawScaledText(gui, font, "分享码", x + 10, y + 8, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_TITLE);
            if (!shareCode.isEmpty()) {
                String countTxt = useClassical ? (shareCode.length() + " 字") : (shareCode.length() + " chars");
                int cw = KoikatsuTheme.textWidth(font, countTxt, KoikatsuTheme.FONT_BADGE);
                KoikatsuTheme.drawScaledText(gui, font, countTxt, x + w - cw - 10, y + 10,
                        KoikatsuTheme.FONT_BADGE, KoikatsuTheme.TEXT_MUTED);
            }
            KoikatsuTheme.drawInputBox(gui, x + 10, y + 26, w - 20, 26, false);
            String preview = KoikatsuTheme.trimText(font, shareCode, w - 34, KoikatsuTheme.FONT_SMALL);
            KoikatsuTheme.drawText(gui, font, preview, x + 16, y + 35, KoikatsuTheme.TEXT_DARK, false);
            KoikatsuTheme.drawRoyalBlueButton(gui, font, x + 10, y + 58, w - 20, 26, "复制分享码",
                    my >= BODY_TOP && my <= bodyBot() && isHover(x + 10, y + 58, w - 20, 26, mx, my));
            addDrawerHitRect(x + 10, y + 58, w - 20, 26, this::copyShareCodeToClipboard);

            if (useClassical) {
                // Secondary backup option (Base64) intentionally much smaller than the primary share code
                int bakY = y + 92;
                KoikatsuTheme.drawScaledText(gui, font, "备用", x + 10, bakY + 4, KoikatsuTheme.FONT_BADGE, KoikatsuTheme.TEXT_MUTED);
                int bakBtnW = 42, bakBtnH = 15;
                int bakBtnX = x + w - 10 - bakBtnW;
                boolean bakHov = my >= BODY_TOP && my <= bodyBot() && isHover(bakBtnX, bakY, bakBtnW, bakBtnH, mx, my);
                KoikatsuTheme.drawSilverButton(gui, font, bakBtnX, bakY, bakBtnW, bakBtnH, "复制", bakHov);
                addDrawerHitRect(bakBtnX, bakY, bakBtnW, bakBtnH, this::copyBackupShareCodeToClipboard);
            }
            y += expH + 10;
        }

        int impH = 104;
        KoikatsuTheme.drawCard(gui, x, y, w, impH, false, false);
        KoikatsuTheme.drawScaledText(gui, font, "导入分享码", x + 10, y + 8, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_TITLE);
        String importHint = useClassical ? "格致和谐… 或备用码" : "HXCB1:...";
        renderInlineTextBox(gui, x + 10, y + 26, w - 20, 26, shareImportText, TextEditTarget.SHARE_IMPORT, importHint);
        int halfW = (w - 28) / 2;
        KoikatsuTheme.drawSilverButton(gui, font, x + 10, y + 64, halfW, 24, "粘贴剪贴板",
                my >= BODY_TOP && my <= bodyBot() && isHover(x + 10, y + 64, halfW, 24, mx, my));
        addDrawerHitRect(x + 10, y + 64, halfW, 24, () -> {
            shareImportText = Minecraft.getInstance().keyboardHandler.getClipboard();
            textEdit = TextEditTarget.NONE;
            toast("已粘贴");
        });
        KoikatsuTheme.drawRoyalBlueButton(gui, font, x + 18 + halfW, y + 64, halfW, 24, "导入",
                my >= BODY_TOP && my <= bodyBot() && isHover(x + 18 + halfW, y + 64, halfW, 24, mx, my));
        addDrawerHitRect(x + 18 + halfW, y + 64, halfW, 24, () -> {
            commitActiveTextEdit();
            String raw = shareImportText.isBlank() ? Minecraft.getInstance().keyboardHandler.getClipboard() : shareImportText;
            try {
                OmniConsoleShareCode.DecodedShareCode decoded = OmniConsoleShareCode.decodeWithFormat(raw);
                OmniConsoleConfig imported = decoded.config();
                selectedUid = imported.controls().isEmpty() ? null : imported.controls().get(0).uid();
                selectedSeatUid = imported.seats().isEmpty() ? null : imported.seats().get(0).uid();
                updateDraft(imported);
                applyCamPreset(CamPreset.DRIVER);
                String kindLabel = (useChineseShareCode() && decoded.format() == OmniConsoleShareCode.Format.BASE64_BACKUP)
                        ? "备用分享码" : "分享码";
                toast("已导入" + kindLabel + "（" + imported.controls().size() + " 个控件）");
            } catch (Exception e) {
                toast("导入失败: " + e.getMessage());
            }
        });
        return y + impH + 14;
    }

    private static boolean useChineseShareCode() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return false;
        String lang = mc.getLanguageManager() != null
                ? mc.getLanguageManager().getSelected()
                : (mc.options != null ? mc.options.languageCode : null);
        return OmniConsoleShareCode.isChineseLanguageCode(lang);
    }

    private String resolvePrimaryShareCode(boolean useClassical) {
        if (draft.hasCustomModel()) {
            cachedShareConfig = draft;
            cachedShareUseClassical = useClassical;
            cachedShareCode = "";
            return "";
        }
        if (cachedShareConfig != draft || cachedShareUseClassical != useClassical) {
            cachedShareConfig = draft;
            cachedShareUseClassical = useClassical;
            try {
                cachedShareCode = useClassical
                        ? OmniConsoleShareCode.encodeClassical(draft)
                        : OmniConsoleShareCode.encodeBase64Backup(draft);
            } catch (Exception ignored) {
                cachedShareCode = "";
            }
        }
        return cachedShareCode;
    }

    private void copyShareCodeToClipboard() {
        if (draft.hasCustomModel()) {
            toast("自定义模型不支持分享码");
            return;
        }
        try {
            boolean useClassical = useChineseShareCode();
            String code = resolvePrimaryShareCode(useClassical);
            if (code.isEmpty()) {
                code = useClassical
                        ? OmniConsoleShareCode.encodeClassical(draft)
                        : OmniConsoleShareCode.encodeBase64Backup(draft);
            }
            Minecraft.getInstance().keyboardHandler.setClipboard(code);
            toast("已复制分享码");
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    private void copyBackupShareCodeToClipboard() {
        if (draft.hasCustomModel()) {
            toast("自定义模型不支持分享码");
            return;
        }
        try {
            String code = OmniConsoleShareCode.encodeBase64Backup(draft);
            Minecraft.getInstance().keyboardHandler.setClipboard(code);
            toast("已复制备用分享码");
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    // ==================== 4. Bottom-Center-Right Koikatsu Nameplate & Right-Edge Operation Panel ====================

    private void renderStageNameplateAndBanners(GuiGraphics gui, int mx, int my) {
        int left = openStageLeft();
        int right = openStageRight();
        int availW = Math.max(180, right - left);

        // Vanilla Koikatsu black-bordered nameplate anchored bottom-center-right over the lower stage (clickable to rename)
        boolean editingName = textEdit == TextEditTarget.CONSOLE_NAME;
        DeskStyleDef desk = OmniConsoleCatalog.deskStyle(draft.deskStyleId());
        String displayTitle;
        boolean showPlaceholder = false;
        if (editingName) {
            if (editBuffer.isEmpty()) {
                displayTitle = desk.displayName() + " _";
                showPlaceholder = true;
            } else {
                displayTitle = editBuffer + "_";
            }
        } else {
            displayTitle = draft.displayName();
        }
        String badge = draft.hasCustomModel() ? "自定义模型" : "";
        int npW = Math.min(availW - 24, Math.max(240,
                KoikatsuTheme.textWidth(font, displayTitle, KoikatsuTheme.FONT_TITLE) + (badge.isEmpty() ? 40 : 100)));
        int npX = left + (availW - npW) / 2;
        int npY = vh - 36;
        boolean npHov = !hasModalOpen() && openDropdown == null && isHover(npX, npY, npW, 26, mx, my);
        KoikatsuTheme.drawNameplate(gui, font, npX, npY, npW, 26, displayTitle, badge, npHov, editingName, showPlaceholder);
        clickTargets.add(new HitRect(npX, npY, npW, 26, () -> {
            openDropdown = null;
            if (textEdit != TextEditTarget.CONSOLE_NAME) {
                commitActiveTextEdit();
                textEdit = TextEditTarget.CONSOLE_NAME;
                editBuffer = draft.consoleName();
            }
        }));

        // Active Placing, Relocating, or Direct Dragging banner cleanly floating above the nameplate
        if (mode == EditorMode.EDIT && draggingControlActive && draggingControlUid != null) {
            PlacedControl dc = draft.findControl(draggingControlUid);
            String labelTxt = "拖动中：" + (dc != null ? displayControlName(dc) : "") + "（松开确认 · 右键/ESC 取消）";
            int banW = Math.min(availW - 24, KoikatsuTheme.textWidth(font, labelTxt, KoikatsuTheme.FONT_BODY) + 20);
            int banX = left + (availW - banW) / 2;
            int banY = npY - 30;
            gui.fill(banX, banY, banX + banW, banY + 24, 0xD814181F);
            gui.renderOutline(banX, banY, banW, 24, KoikatsuTheme.TILE_SEL_BORDER);
            String clipped = KoikatsuTheme.trimText(font, labelTxt, Math.max(24, banW - 16), KoikatsuTheme.FONT_BODY);
            KoikatsuTheme.drawCenteredLabel(gui, font, clipped, banX, banY, banW, 24,
                    KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_PINK_DEEP, true);
        } else if (mode == EditorMode.EDIT && (placingPartId != null || relocatingUid != null)) {
            boolean isReloc = relocatingUid != null;
            String labelTxt;
            if (isReloc) {
                PlacedControl rc = draft.findControl(relocatingUid);
                labelTxt = "重新放置：" + (rc != null ? displayControlName(rc) : "");
            } else {
                labelTxt = "点击台面放置：" + OmniConsoleCatalog.controlPart(placingPartId).displayName();
            }
            int cancelW = 42;
            int banW = KoikatsuTheme.textWidth(font, labelTxt, KoikatsuTheme.FONT_BODY) + cancelW + 26;
            int banX = left + (availW - banW) / 2;
            int banY = npY - 30;
            gui.fill(banX, banY, banX + banW, banY + 24, 0xD814181F);
            gui.renderOutline(banX, banY, banW, 24, KoikatsuTheme.TILE_SEL_BORDER);
            KoikatsuTheme.drawText(gui, font, labelTxt, banX + 10, banY + 8, KoikatsuTheme.TEXT_PINK_DEEP, true);
            KoikatsuTheme.drawSilverButton(gui, font, banX + banW - cancelW - 4, banY + 3, cancelW, 18, "取消",
                    isHover(banX + banW - cancelW - 4, banY + 3, cancelW, 18, mx, my));
            clickTargets.add(new HitRect(banX + banW - cancelW - 4, banY + 3, cancelW, 18, () -> {
                placingPartId = null;
                relocatingUid = null;
                activeDragHit = null;
            }));
        }
    }

    /**
     * Exact replica of vanilla Koikatsu's right-edge docked {@code Operation Panel} ({@code 確認操作パネル}):
     * Crimson header with collapse arrow, near-opaque dark charcoal body, thin gold section dividers,
     * radio camera presets, orange-checkmark toggles, control list / live test monitor, and bottom actions.
     */
    private void renderRightOperationPanel(GuiGraphics gui, int mx, int my) {
        int px = opPanelX();
        int py = 4;
        int pw = OP_PANEL_W;
        int ph = listCollapsed ? 22 : (vh - 8);
        lastListX = px; lastListY = py; lastListW = pw; lastListH = ph;

        if (!listCollapsed) {
            KoikatsuTheme.drawKoikatsuWindow(gui, px, py, pw, ph);
        }
        clickTargets.add(new HitRect(px, py, pw, ph, this::commitActiveTextEdit));

        // Crimson-red header bar with collapse triangle
        KoikatsuTheme.drawCrimsonHeader(gui, font, px, py, pw, 22, "操作面板");
        int foldX = px + pw - 18;
        KoikatsuTheme.drawChevron(gui, foldX + 4, py + 8, !listCollapsed, KoikatsuTheme.TEXT_WHITE);
        clickTargets.add(new HitRect(px, py, pw, 22, () -> listCollapsed = !listCollapsed));

        if (listCollapsed) return;

        int ix = px + 8;
        int iw = pw - 16;
        int y = py + 28;

        // Section 1: 视角预设 (2x2 Koikatsu Radio Buttons + Royal-Blue 重置视角)
        KoikatsuTheme.drawScaledTextCentered(gui, font, "视角预设", px + pw / 2.0f, y, KoikatsuTheme.FONT_BADGE, KoikatsuTheme.TEXT_SUB);
        y += 13;
        String[] camLabels = {"司机", "俯视", "左视", "右视"};
        CamPreset[] camValues = {CamPreset.DRIVER, CamPreset.TOP, CamPreset.LEFT, CamPreset.RIGHT};
        int halfW = iw / 2;
        for (int i = 0; i < 4; i++) {
            int rx = ix + (i % 2) * halfW;
            int ry = y + (i / 2) * 16;
            boolean sel = activeCamPreset == camValues[i];
            boolean hov = isHover(rx, ry, halfW, 14, mx, my);
            KoikatsuTheme.drawRadio(gui, font, rx, ry, camLabels[i], sel, hov);
            CamPreset cp = camValues[i];
            clickTargets.add(new HitRect(rx, ry, halfW, 14, () -> applyCamPreset(cp)));
        }
        y += 35;
        KoikatsuTheme.drawRoyalBlueButton(gui, font, ix, y, iw, 20, "重置视角", isHover(ix, y, iw, 20, mx, my));
        clickTargets.add(new HitRect(ix, y, iw, 20, () -> applyCamPreset(CamPreset.DRIVER)));
        y += 26;
        KoikatsuTheme.drawGoldDivider(gui, ix, y, iw);
        y += 7;

        // Section 2: 编辑选项 (Koikatsu Orange-Checkmark Checkboxes)
        KoikatsuTheme.drawCheckbox(gui, font, ix, y, "网格吸附", snapGrid, isHover(ix, y, iw, 14, mx, my));
        clickTargets.add(new HitRect(ix, y, iw, 14, () -> {
            snapGrid = !snapGrid;
            toast(snapGrid ? "吸附：开" : "吸附：关");
        }));
        y += 18;
        KoikatsuTheme.drawCheckbox(gui, font, ix, y, "隐藏界面", false, isHover(ix, y, iw, 14, mx, my));
        clickTargets.add(new HitRect(ix, y, iw, 14, () -> {
            openDropdown = null;
            uiHidden = true;
        }));
        y += 18;
        KoikatsuTheme.drawGoldDivider(gui, ix, y, iw);
        y += 7;

        // Section 3: 联动模组状态 (Create / SableWire)
        boolean hasCreate = OmniConsoleCompatHooks.isCreateLoaded();
        boolean hasSable = OmniConsoleCompatHooks.isSableWireLoaded();
        int bW = (iw - 4) / 2;
        if (hasCreate) {
            KoikatsuTheme.drawCreateCard(gui, ix, y, bW, 18);
            KoikatsuTheme.drawCenteredLabel(gui, font, "Create", ix, y, bW, 18, KoikatsuTheme.FONT_BADGE, KoikatsuTheme.TEXT_CREATE, true);
        } else {
            KoikatsuTheme.drawLockedPill(gui, font, ix, y, bW, 18, "Create");
        }
        if (hasSable) {
            KoikatsuTheme.drawSableCard(gui, ix + bW + 4, y, bW, 18);
            KoikatsuTheme.drawCenteredLabel(gui, font, "SableWire", ix + bW + 4, y, bW, 18, KoikatsuTheme.FONT_BADGE, KoikatsuTheme.TEXT_SABLE, true);
        } else {
            KoikatsuTheme.drawLockedPill(gui, font, ix + bW + 4, y, bW, 18, "SableWire");
        }
        y += 24;
        KoikatsuTheme.drawGoldDivider(gui, ix, y, iw);
        y += 7;

        // Reserve bottom action dock inside Operation Panel
        int bottomReserve = 88;
        int bottomTop = py + ph - bottomReserve;

        // Optional Live Telemetry Section when in 试驾模式
        if (mode == EditorMode.TEST && bottomTop - y > 140) {
            y = renderEmbeddedSignalMonitor(gui, ix, y, iw);
            KoikatsuTheme.drawGoldDivider(gui, ix, y, iw);
            y += 7;
        }

        // Section 4: 控件列表 (Scrollable inside remaining vertical space)
        KoikatsuTheme.drawText(gui, font, "控件列表 (" + draft.controls().size() + ")", ix, y + 2, KoikatsuTheme.TEXT_WHITE, true);
        if (!draft.controls().isEmpty()) {
            int clrW = 34, clrX = ix + iw - clrW;
            KoikatsuTheme.drawSilverButton(gui, font, clrX, y, clrW, 16, "清空", isHover(clrX, y, clrW, 16, mx, my));
            clickTargets.add(new HitRect(clrX, y, clrW, 16, () -> {
                commitActiveTextEdit();
                openDropdown = null;
                int count = draft.controls().size();
                activeConfirmModal = new ConfirmModal(
                        "清空全部控件",
                        "确定要清空全部 " + count + " 个控件吗？",
                        "全部清空",
                        () -> {
                            selectedUid = null;
                            relocatingUid = null;
                            updateDraft(draft.withControls(List.of()));
                            toast("已清空全部控件");
                        });
            }));
        }
        y += 20;

        int listBoxH = Math.max(36, bottomTop - y - 8);
        gui.fill(ix, y, ix + iw, y + listBoxH, 0xCC0A0C10);
        gui.renderOutline(ix, y, iw, listBoxH, 0xFF444C58);

        enableVirtualScissor(gui, ix + 1, y + 1, ix + iw - 1, y + listBoxH - 1);
        if (draft.controls().isEmpty()) {
            KoikatsuTheme.drawCenteredLabel(gui, font, "空台面", ix, y, iw, listBoxH, KoikatsuTheme.FONT_SMALL, KoikatsuTheme.TEXT_MUTED, false);
            maxListScroll = 0;
        } else {
            int ry = y + 2 - listScroll;
            for (PlacedControl c : draft.controls()) {
                boolean sel = c.uid().equals(selectedUid);
                boolean hov = !hasModalOpen() && openDropdown == null
                        && my >= y && my < y + listBoxH
                        && isHover(ix + 2, ry, iw - 10, 21, mx, my);
                if (sel) {
                    gui.fill(ix + 2, ry, ix + iw - 8, ry + 21, 0xD8A82452);
                    gui.renderOutline(ix + 2, ry, iw - 10, 21, KoikatsuTheme.TILE_SEL_BORDER);
                } else if (hov) {
                    gui.fill(ix + 2, ry, ix + iw - 8, ry + 21, 0xCC243248);
                }
                int tx = ix + 6;
                int delX = ix + 4;
                int delY = ry + 3;
                int delSize = 15;
                if (hov) {
                    boolean delHov = isHover(delX, delY, delSize, delSize, mx, my);
                    gui.fill(delX, delY, delX + delSize, delY + delSize, delHov ? 0xE8D62839 : 0xB06A1B2A);
                    gui.renderOutline(delX, delY, delSize, delSize, delHov ? 0xFFFFB8C0 : 0xCCFF6B81);
                    KoikatsuTheme.drawCenteredLabel(gui, font, "×", delX, delY, delSize, delSize,
                            KoikatsuTheme.FONT_SMALL, KoikatsuTheme.TEXT_WHITE, true);
                    tx = delX + delSize + 4;
                }
                if (c.kind() == ControlKind.BUTTON) {
                    KoikatsuTheme.drawColorDot(gui, tx, ry + 6, 8, c.buttonColor().rgb());
                    tx += 11;
                }
                String tag = c.kind() == ControlKind.DMI
                        ? "DMI"
                        : (c.kind() == ControlKind.HANDLE ? c.notches().size() + "档" : c.pressMode().displayName());
                int tagW = Math.min(30, KoikatsuTheme.textWidth(font, tag, KoikatsuTheme.FONT_BADGE) + 6);
                int tagX = ix + iw - tagW - 10;
                KoikatsuTheme.drawScaledText(gui, font, tag, tagX, ry + 6.5f, KoikatsuTheme.FONT_BADGE,
                        sel ? KoikatsuTheme.TEXT_WHITE : KoikatsuTheme.TEXT_SUB);
                String itemName = displayControlName(c);
                String nm = KoikatsuTheme.trimText(font, itemName, Math.max(16, tagX - tx - 3), KoikatsuTheme.FONT_SMALL);
                KoikatsuTheme.drawText(gui, font, nm, tx, ry + 6, KoikatsuTheme.TEXT_WHITE, true);
                if (ry + 21 > y && ry < y + listBoxH) {
                    String uid = c.uid();
                    int hy0 = Math.max(y, ry);
                    int hy1 = Math.min(y + listBoxH, ry + 21);
                    clickTargets.add(new HitRect(ix + 2, hy0, iw - 10, hy1 - hy0, () -> selectControlAndInspect(uid)));
                    if (hov) {
                        int dy0 = Math.max(y, delY);
                        int dy1 = Math.min(y + listBoxH, delY + delSize);
                        if (dy1 > dy0) {
                            clickTargets.add(new HitRect(delX, dy0, delSize, dy1 - dy0, () -> {
                                commitActiveTextEdit();
                                openDropdown = null;
                                activeConfirmModal = new ConfirmModal(
                                        "删除控件",
                                        "确定要删除「" + itemName + "」吗？",
                                        "删除",
                                        () -> {
                                            deleteControl(uid);
                                            toast("已删除：" + itemName);
                                        });
                            }));
                        }
                    }
                }
                ry += 22;
            }
            maxListScroll = Math.max(0, (draft.controls().size() * 22 + 4) - listBoxH);
            listScroll = MathClamp.clamp(listScroll, 0, maxListScroll);
        }
        gui.disableScissor();
        int listSbX = ix + iw - 7;
        int listSbY = y + 1;
        int listSbH = listBoxH - 2;
        if (maxListScroll > 0 && listSbH > 20) {
            ScrollbarZone sb = new ScrollbarZone(ScrollbarId.LIST, listSbX, listSbY, KoikatsuTheme.SCROLLBAR_W, listSbH,
                    listScroll, maxListScroll, v -> listScroll = MathClamp.clamp(v, 0, maxListScroll));
            scrollbarZones.add(sb);
            boolean hl = (activeScrollbarDrag != null && activeScrollbarDrag.id() == ScrollbarId.LIST)
                    || (openDropdown == null && sb.contains(mx, my));
            KoikatsuTheme.drawScrollbar(gui, listSbX, listSbY, listSbH, listScroll, maxListScroll, hl);
        }

        // Section 5: Bottom Primary Actions (分享码 / 应用保存 / 取消)
        int ay = bottomTop;
        KoikatsuTheme.drawGoldDivider(gui, ix, ay, iw);
        ay += 7;
        if (draft.hasCustomModel()) {
            KoikatsuTheme.drawLockedPill(gui, font, ix, ay, iw, 20, "自定义不支持分享码");
            clickTargets.add(new HitRect(ix, ay, iw, 20, () -> setNav(Nav.SHARE, 0)));
        } else {
            KoikatsuTheme.drawRoyalBlueButton(gui, font, ix, ay, iw, 20, "复制分享码", isHover(ix, ay, iw, 20, mx, my));
            clickTargets.add(new HitRect(ix, ay, iw, 20, () -> {
                commitActiveTextEdit();
                copyShareCodeToClipboard();
                setNav(Nav.SHARE, 0);
            }));
        }
        ay += 24;
        KoikatsuTheme.drawPinkButton(gui, font, ix, ay, iw, 24, "应用保存", isHover(ix, ay, iw, 24, mx, my));
        clickTargets.add(new HitRect(ix, ay, iw, 24, this::saveAndClose));
        ay += 28;
        KoikatsuTheme.drawSilverButton(gui, font, ix, ay, iw, 20, "取消", isHover(ix, ay, iw, 20, mx, my));
        clickTargets.add(new HitRect(ix, ay, iw, 20, this::requestCloseWithConfirm));
    }

    private int renderEmbeddedSignalMonitor(GuiGraphics gui, int x, int y, int w) {
        KoikatsuTheme.drawScaledTextCentered(gui, font, draft.isTrainMode() ? "列车输出监视" : "红石输出监视",
                x + w / 2.0f, y, KoikatsuTheme.FONT_BADGE, KoikatsuTheme.TEXT_PINK_DEEP);
        y += 13;
        if (draft.isTrainMode()) {
            TrainOutputSnapshot tr = OmniConsoleRuntime.evaluateTrain(draft, testValues);
            int tw = (w - 6) / 3;
            drawTelemetryTile(gui, x, y, tw, 30, "牵引", Math.round(tr.power() * 100) + "%", 0xCC241520, 0xFFA6356A, 0xFFFF96C4);
            drawTelemetryTile(gui, x + tw + 3, y, tw, 30, "制动",
                    tr.emergencyBrake() ? "EB" : Math.round(tr.serviceBrake() * 100) + "%", 0xCC261E12, 0xFFB07222, 0xFFFFCA78);
            String revStr = tr.reverser() > 0 ? "前" : (tr.reverser() < 0 ? "后" : "零");
            drawTelemetryTile(gui, x + (tw + 3) * 2, y, tw, 30, "换向", revStr, 0xCC122030, 0xFF2E7BC2, 0xFF82D2FF);
            y += 34;
        } else {
            RedstoneSnapshot rs = OmniConsoleRuntime.evaluateRedstone(draft, testValues);
            int gw = (w - 14) / 8;
            for (int i = 0; i < 16; i++) {
                int val = rs.sableChannel(i + 1);
                int cx = x + (i % 8) * (gw + 2);
                int cy = y + (i / 8) * 16;
                gui.fill(cx, cy, cx + gw, cy + 14, val > 0 ? KoikatsuTheme.ACT_BLUE_TOP : 0xFF0E1218);
                gui.renderOutline(cx, cy, gw, 14, val > 0 ? 0xFF8CD4FF : 0xFF3E4652);
                KoikatsuTheme.drawCenteredLabel(gui, font, val > 0 ? Integer.toString(val) : Integer.toString(i + 1),
                        cx, cy, gw, 14, KoikatsuTheme.FONT_BADGE, val > 0 ? KoikatsuTheme.TEXT_WHITE : KoikatsuTheme.TEXT_MUTED, false);
            }
            y += 35;
        }
        int shown = 0;
        for (SignalLogEntry entry : signalLog) {
            if (shown >= 3) break;
            gui.fill(x, y, x + w, y + 13, 0xCC0A0C10);
            KoikatsuTheme.drawScaledText(gui, font, KoikatsuTheme.trimText(font, entry.text(), w - 6, KoikatsuTheme.FONT_BADGE),
                    x + 3, y + 2.5f, KoikatsuTheme.FONT_BADGE, entry.color());
            y += 14;
            shown++;
        }
        return y + 4;
    }

    private void drawTelemetryTile(GuiGraphics gui, int x, int y, int w, int h, String label, String value,
                                   int bg, int border, int valueCol) {
        gui.fill(x, y, x + w, y + h, bg);
        gui.renderOutline(x, y, w, h, border);
        KoikatsuTheme.drawScaledTextCentered(gui, font, label, x + w / 2.0f, y + 3, KoikatsuTheme.FONT_BADGE, KoikatsuTheme.TEXT_SUB);
        KoikatsuTheme.drawScaledTextCentered(gui, font, value, x + w / 2.0f, y + 15, KoikatsuTheme.FONT_SMALL, valueCol);
    }

    // ==================== 5. Layer-3 Floating Dropdown Popup & ESC Confirmation Modal ====================

    private void renderOpenDropdownPopup(GuiGraphics gui, DropdownState dd, int mx, int my) {
        int rowH = 22;
        int maxVisible = Math.min(Math.max(1, dd.options.size()), 9);
        int popH = maxVisible * rowH + 6;
        int popW = Math.max(dd.triggerW, 168);
        int popX = Mth.clamp(dd.triggerX, 8, vw - popW - 8);
        int popY = dd.triggerY + dd.triggerH + 2;
        if (popY + popH > vh - 10) {
            popY = Mth.clamp(dd.triggerY - popH - 2, 8, vh - popH - 8);
        }
        dd.popX = popX;
        dd.popY = popY;
        dd.popW = popW;
        dd.popH = popH;
        dd.maxScroll = Math.max(0, dd.options.size() * rowH - (popH - 6));
        dd.scroll = MathClamp.clamp(dd.scroll, 0, dd.maxScroll);

        // Crisp Koikatsu white dropdown list with warm-orange rim & bright blue hover/selection
        gui.fill(popX + 3, popY + 4, popX + popW + 3, popY + popH + 4, 0x66000000);
        gui.fill(popX, popY, popX + popW, popY + popH, 0xFFFFFFFF);
        gui.renderOutline(popX, popY, popW, popH, 0xFF4A5564);

        int innerTop = popY + 3;
        int innerBot = popY + popH - 3;
        int contentW = dd.maxScroll > 0 ? popW - 14 : popW - 6;

        enableVirtualScissor(gui, popX + 2, innerTop, popX + popW - 2, innerBot);
        int ry = innerTop - dd.scroll;
        for (DropdownOption opt : dd.options) {
            if (ry + rowH >= innerTop && ry <= innerBot) {
                boolean sel = opt.key().equals(dd.selectedKey);
                boolean hov = my >= innerTop && my < innerBot && isHover(popX + 3, ry, contentW, rowH, mx, my);
                if (sel) {
                    gui.fill(popX + 3, ry, popX + 3 + contentW, ry + rowH, KoikatsuTheme.SUB_PINK_BOT);
                } else if (hov) {
                    gui.fill(popX + 3, ry, popX + 3 + contentW, ry + rowH, KoikatsuTheme.ACT_BLUE_TOP);
                }
                String txt = KoikatsuTheme.trimText(font, opt.label(), Math.max(20, contentW - 16), KoikatsuTheme.FONT_SMALL);
                boolean lightText = sel || hov;
                KoikatsuTheme.drawText(gui, font, txt, popX + 8, ry + (rowH - font.lineHeight) / 2 + 1,
                        lightText ? KoikatsuTheme.TEXT_WHITE : KoikatsuTheme.TEXT_DARK, lightText);
            }
            ry += rowH;
        }
        gui.disableScissor();

        if (dd.maxScroll > 0) {
            int ddSbX = popX + popW - 9;
            int ddSbH = innerBot - innerTop;
            boolean hl = (activeScrollbarDrag != null && activeScrollbarDrag.id() == ScrollbarId.DROPDOWN)
                    || (mx >= ddSbX - 2 && mx <= ddSbX + KoikatsuTheme.SCROLLBAR_W + 2 && my >= innerTop && my <= innerBot);
            KoikatsuTheme.drawScrollbar(gui, ddSbX, innerTop, ddSbH, dd.scroll, dd.maxScroll, hl);
        }
    }

    private void renderExitConfirmModal(GuiGraphics gui, int mx, int my) {
        gui.fill(0, 0, vw, vh, 0xA0080A0E);

        int mw = 326, mh = 134;
        int mx0 = (vw - mw) / 2;
        int my0 = (vh - mh) / 2;

        gui.fill(mx0 + 4, my0 + 5, mx0 + mw + 4, my0 + mh + 5, 0x77000000);
        KoikatsuTheme.drawKoikatsuWindow(gui, mx0, my0, mw, mh);
        KoikatsuTheme.drawCrimsonHeader(gui, font, mx0, my0, mw, 26, "未保存的更改");

        KoikatsuTheme.drawScaledTextCentered(gui, font, "当前操作台有尚未保存的更改，是否保留？",
                mx0 + mw / 2.0f, my0 + 48.0f, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_WHITE);

        int btnY = my0 + mh - 38;
        int btnH = 26;
        int saveW = 86, discardW = 86, cancelW = 86;
        int gap = 12;
        int rowW = saveW + discardW + cancelW + gap * 2;
        int bx = mx0 + (mw - rowW) / 2;

        KoikatsuTheme.drawRoyalBlueButton(gui, font, bx, btnY, saveW, btnH, "保存", isHover(bx, btnY, saveW, btnH, mx, my));
        modalTargets.add(new HitRect(bx, btnY, saveW, btnH, this::saveAndClose));

        int dx = bx + saveW + gap;
        KoikatsuTheme.drawDangerButton(gui, font, dx, btnY, discardW, btnH, "不保存");
        modalTargets.add(new HitRect(dx, btnY, discardW, btnH, this::discardAndClose));

        int cx = dx + discardW + gap;
        KoikatsuTheme.drawSilverButton(gui, font, cx, btnY, cancelW, btnH, "取消", isHover(cx, btnY, cancelW, btnH, mx, my));
        modalTargets.add(new HitRect(cx, btnY, cancelW, btnH, () -> exitConfirmOpen = false));
    }

    private void renderConfirmModal(GuiGraphics gui, ConfirmModal modal, int mx, int my) {
        gui.fill(0, 0, vw, vh, 0xA0080A0E);

        int msgW = KoikatsuTheme.textWidth(font, modal.message(), KoikatsuTheme.FONT_BODY);
        int mw = Math.min(vw - 40, Math.max(300, msgW + 44));
        int mh = 132;
        int mx0 = (vw - mw) / 2;
        int my0 = (vh - mh) / 2;

        gui.fill(mx0 + 4, my0 + 5, mx0 + mw + 4, my0 + mh + 5, 0x77000000);
        KoikatsuTheme.drawKoikatsuWindow(gui, mx0, my0, mw, mh);
        KoikatsuTheme.drawCrimsonHeader(gui, font, mx0, my0, mw, 26, modal.title());

        String clippedMsg = KoikatsuTheme.trimText(font, modal.message(), mw - 28, KoikatsuTheme.FONT_BODY);
        KoikatsuTheme.drawScaledTextCentered(gui, font, clippedMsg,
                mx0 + mw / 2.0f, my0 + 48.0f, KoikatsuTheme.FONT_BODY, KoikatsuTheme.TEXT_WHITE);

        int btnY = my0 + mh - 38;
        int btnH = 26;
        int confirmW = 92, cancelW = 92, gap = 16;
        int rowW = confirmW + cancelW + gap;
        int bx = mx0 + (mw - rowW) / 2;

        KoikatsuTheme.drawDangerButton(gui, font, bx, btnY, confirmW, btnH, modal.confirmLabel());
        modalTargets.add(new HitRect(bx, btnY, confirmW, btnH, () -> {
            Runnable action = modal.onConfirm();
            activeConfirmModal = null;
            action.run();
        }));

        int cx = bx + confirmW + gap;
        KoikatsuTheme.drawSilverButton(gui, font, cx, btnY, cancelW, btnH, "取消", isHover(cx, btnY, cancelW, btnH, mx, my));
        modalTargets.add(new HitRect(cx, btnY, cancelW, btnH, () -> activeConfirmModal = null));
    }

    // ==================== Mouse, Drag & Keyboard Input (Virtual Coordinates) ====================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        computeVirtualMetrics();
        double mx = toVX(mouseX);
        double my = toVY(mouseY);

        // 0A. Active Confirmation Modal exclusively captures all clicks
        if (hasModalOpen()) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                for (int i = modalTargets.size() - 1; i >= 0; i--) {
                    HitRect hr = modalTargets.get(i);
                    if (hr.contains(mx, my)) {
                        hr.onClick().run();
                        return true;
                    }
                }
            }
            return true;
        }

        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && draggingControlUid != null && draggingControlActive) {
            cancelControlDrag();
            return true;
        }

        // 0B. Open Layer-3 Dropdown Popup captures clicks cleanly
        if (openDropdown != null) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && openDropdown.containsPopup(mx, my)) {
                int innerTop = openDropdown.popY + 3;
                int innerBot = openDropdown.popY + openDropdown.popH - 3;
                int ddSbX = openDropdown.popX + openDropdown.popW - 9;
                int ddSbH = innerBot - innerTop;
                if (openDropdown.maxScroll > 0 && ddSbH > 20) {
                    DropdownState dd = openDropdown;
                    ScrollbarZone ddSb = new ScrollbarZone(ScrollbarId.DROPDOWN, ddSbX, innerTop,
                            KoikatsuTheme.SCROLLBAR_W, ddSbH, dd.scroll, dd.maxScroll,
                            v -> dd.scroll = MathClamp.clamp(v, 0, dd.maxScroll));
                    if (ddSb.contains(mx, my)) {
                        beginScrollbarDrag(ddSb, my);
                        return true;
                    }
                }
                if (my >= innerTop && my < innerBot) {
                    int idx = (int) Math.floor((my - innerTop + openDropdown.scroll) / 22.0);
                    if (idx >= 0 && idx < openDropdown.options.size()) {
                        DropdownOption chosen = openDropdown.options.get(idx);
                        openDropdown = null;
                        chosen.onSelect().run();
                        return true;
                    }
                }
            }
            openDropdown = null;
            return true;
        }

        if (keyCapture != KeyCaptureTarget.NONE) {
            keyCapture = KeyCaptureTarget.NONE;
            return true;
        }

        // 1A. Vertical Scrollbars (parameter drawer & right control list)
        if (!uiHidden && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            for (int i = scrollbarZones.size() - 1; i >= 0; i--) {
                ScrollbarZone sb = scrollbarZones.get(i);
                if (sb.contains(mx, my)) {
                    commitActiveTextEdit();
                    beginScrollbarDrag(sb, my);
                    return true;
                }
            }
        }

        // 1B. Horizontal Sliders inside parameter window body
        if (!uiHidden && button == GLFW.GLFW_MOUSE_BUTTON_LEFT && my >= BODY_TOP && my <= bodyBot()) {
            for (int i = sliderZones.size() - 1; i >= 0; i--) {
                SliderZone sz = sliderZones.get(i);
                if (sz.contains(mx, my)) {
                    commitActiveTextEdit();
                    activeSliderDrag = sz;
                    sz.applyAt(mx);
                    return true;
                }
            }
        }

        // 2. UI click / press targets (reverse iteration so foreground chrome/HUDs always win)
        for (int i = clickTargets.size() - 1; i >= 0; i--) {
            HitRect hr = clickTargets.get(i);
            if (hr.contains(mx, my)) {
                if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && hr.onPressDown() != null) {
                    hr.onPressDown().run();
                } else {
                    hr.onClick().run();
                }
                return true;
            }
        }
        commitActiveTextEdit();

        if (isOverUiChrome(mx, my)) {
            return true;
        }

        // 3. Inside Dedicated Right-Hand 3D Studio Viewport
        lastMouseVX = mx;
        lastMouseVY = my;
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            SurfaceRay northRay = viewportRay(mx, my);
            if (northRay == null) return true;

            if (mode == EditorMode.TEST) {
                var picked = OmniConsoleRuntime.pickLocalNorth(draft, northRay.origin(), northRay.direction(), 32.0);
                if (picked.isPresent()) {
                    PlacedControl c = picked.get().control();
                    selectedUid = c.uid();
                    if (c.kind() == ControlKind.BUTTON) {
                        if (c.pressMode() == ButtonPressMode.LATCH) triggerTestButtonLatch(c);
                        else setTestButtonMomentary(c, true);
                    } else if (c.kind() == ControlKind.HANDLE) {
                        testDragHandleUid = c.uid();
                        testDragStartX = mx;
                        testDragStartY = my;
                        testDragStartNotch = testValues.getOrDefault(c.uid(), c.defaultNotch());
                        double rad = Math.toRadians(c.rotDeg());
                        testDragDirX = -Math.sin(rad);
                        testDragDirY = Math.cos(rad);
                    }
                }
                return true;
            }

            // Relocate existing control onto clicked face (ONLY via explicit 重新放置 button)
            if (relocatingUid != null) {
                MeshHit hit = raycastRawDesk(northRay);
                if (hit != null) {
                    PlacedControl rc = draft.findControl(relocatingUid);
                    if (rc != null) {
                        updateDraft(draft.replaceControl(rc.withPose(hit.pos(), hit.normal(), rc.rotDeg(), rc.scale())));
                        toast("已重新放置");
                    }
                    relocatingUid = null;
                    activeDragHit = null;
                }
                return true;
            }

            // Click-to-place new control onto clicked face
            if (placingPartId != null) {
                MeshHit hit = raycastRawDesk(northRay);
                if (hit != null) {
                    spawnControlAtHit(placingPartId, hit);
                    placingPartId = null;
                    activeDragHit = null;
                    setNav(Nav.INSPECTOR, 0);
                }
                return true;
            }

            // Normal EDIT click: select control (and arm direct surface drag) or select placed seat
            var picked = OmniConsoleRuntime.pickLocalNorth(draft, northRay.origin(), northRay.direction(), 32.0);
            if (picked.isPresent()) {
                PlacedControl hitCtrl = picked.get().control();
                selectedUid = hitCtrl.uid();
                expandedNotchIdx = 0;
                if (activeNav != Nav.INSPECTOR) setNav(Nav.INSPECTOR, 0);
                draggingControlUid = hitCtrl.uid();
                draggingControlActive = false;
                dragControlStartVX = mx;
                dragControlStartVY = my;
                dragControlOrigPos = hitCtrl.pos();
                dragControlOrigNormal = hitCtrl.normal();
                return true;
            }
            var pickedSeat = OmniConsoleRuntime.pickSeatLocalNorth(draft, northRay.origin(), northRay.direction(), 32.0);
            if (pickedSeat.isPresent()) {
                selectedSeatUid = pickedSeat.get().seat().uid();
                if (activeNav != Nav.SEATS) setNav(Nav.SEATS, 0);
            }
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            if (draggingControlUid != null && draggingControlActive) {
                cancelControlDrag();
                return true;
            }
            orbiting = true;
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE) {
            panning = true;
            panPlaneY = deskBounds.center().y() + panY;
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (hasModalOpen()) return true;
        double mx = toVX(mouseX);
        double my = toVY(mouseY);
        double prevMX = lastMouseVX;
        double prevMY = lastMouseVY;
        double dx = mx - prevMX;
        double dy = my - prevMY;
        lastMouseVX = mx;
        lastMouseVY = my;

        if (activeScrollbarDrag != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            activeScrollbarDrag.onScroll().accept(activeScrollbarDrag.scrollForThumbTop(my - scrollbarDragGrabOffset));
            return true;
        }

        if (activeSliderDrag != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            activeSliderDrag.applyAt(mx);
            return true;
        }

        if (mode == EditorMode.EDIT && draggingControlUid != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            PlacedControl ctrl = draft.findControl(draggingControlUid);
            if (ctrl == null) {
                clearControlDragState();
                return true;
            }
            if (!draggingControlActive) {
                if (Math.hypot(mx - dragControlStartVX, my - dragControlStartVY) < CONTROL_DRAG_THRESHOLD_VX) {
                    return true;
                }
                draggingControlActive = true;
                hoveredControlUid = null;
            }
            SurfaceRay northRay = viewportRay(mx, my);
            if (northRay != null) {
                MeshHit hit = raycastRawDesk(northRay);
                if (hit != null) {
                    activeDragHit = hit;
                    updateDraft(draft.replaceControl(ctrl.withPose(hit.pos(), hit.normal(), ctrl.rotDeg(), ctrl.scale())));
                }
            }
            return true;
        }

        if (mode == EditorMode.TEST && testDragHandleUid != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            PlacedControl c = draft.findControl(testDragHandleUid);
            if (c != null && c.kind() == ControlKind.HANDLE && c.notches().size() > 1) {
                // testDragDir points from sliderPos=0 (maxNotch) -> sliderPos=1 (minNotch=0),
                // so projecting along -testDragDir moves notch index from 0 -> maxNotch in exact 3D lever direction!
                double proj = (mx - testDragStartX) * (-testDragDirX) + (my - testDragStartY) * (-testDragDirY);
                double stepPx = Math.max(12.0, Math.min(24.0, 140.0 / (c.notches().size() - 1)));
                int delta = (int) Math.round(proj / stepPx);
                int next = Mth.clamp(testDragStartNotch + delta, 0, c.notches().size() - 1);
                if (next != testValues.getOrDefault(c.uid(), c.defaultNotch())) {
                    previewNotch(c, next);
                }
            }
            return true;
        }

        if (orbiting && button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            camYawDeg = (camYawDeg + dx * 0.45) % 360.0;
            camPitchDeg = MathClamp.clamp(camPitchDeg + dy * 0.38, -12.0, 84.0);
            activeCamPreset = null;
            return true;
        }
        if (panning && button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE) {
            double maxPanX = Math.max(3.5, deskBounds.hx() + 2.0);
            double maxPanZ = Math.max(3.5, deskBounds.hz() + 2.0);
            Vec prevHit = intersectHorizontalPlane(viewportRay(prevMX, prevMY), panPlaneY);
            Vec curHit = intersectHorizontalPlane(viewportRay(mx, my), panPlaneY);
            if (prevHit != null && curHit != null) {
                double moveX = curHit.x() - prevHit.x();
                double moveZ = curHit.z() - prevHit.z();
                double stepLimit = Math.max(1.5, camDist * 0.75);
                if (Math.hypot(moveX, moveZ) <= stepLimit) {
                    panX = MathClamp.clamp(panX - moveX, -maxPanX, maxPanX);
                    panZ = MathClamp.clamp(panZ - moveZ, -maxPanZ, maxPanZ);
                    activeCamPreset = null;
                    return true;
                }
            }
            // Fallback for low/grazing pitch angles: exact horizontal XZ camera basis vectors (panY unchanged)
            double yr = Math.toRadians(camYawDeg);
            double rightX = Math.cos(yr), rightZ = Math.sin(yr);
            double fwdX = Math.sin(yr), fwdZ = -Math.cos(yr);
            double scale = camDist * 0.0022;
            panX = MathClamp.clamp(panX - rightX * dx * scale + fwdX * dy * scale, -maxPanX, maxPanX);
            panZ = MathClamp.clamp(panZ - rightZ * dx * scale + fwdZ * dy * scale, -maxPanZ, maxPanZ);
            activeCamPreset = null;
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            activeScrollbarDrag = null;
            activeSliderDrag = null;
            if (draggingControlUid != null) {
                clearControlDragState();
            }
            if (testHeldMomentaryUid != null) {
                PlacedControl c = draft.findControl(testHeldMomentaryUid);
                if (c != null) setTestButtonMomentary(c, false);
                testHeldMomentaryUid = null;
            }
            if (testDragHandleUid != null) {
                PlacedControl c = draft.findControl(testDragHandleUid);
                if (c != null && c.kind() == ControlKind.HANDLE) {
                    int cur = testValues.getOrDefault(c.uid(), c.defaultNotch());
                    if (cur >= 0 && cur < c.notches().size() && c.notches().get(cur).returnTo() >= 0) {
                        previewNotch(c, c.notches().get(cur).returnTo());
                    }
                }
                testDragHandleUid = null;
            }
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) orbiting = false;
        if (button == GLFW.GLFW_MOUSE_BUTTON_MIDDLE) panning = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private void beginScrollbarDrag(ScrollbarZone sb, double my) {
        activeScrollbarDrag = sb;
        int thumbY = sb.thumbY();
        int thumbH = sb.thumbHeight();
        if (my >= thumbY && my <= thumbY + thumbH) {
            scrollbarDragGrabOffset = my - thumbY;
        } else {
            scrollbarDragGrabOffset = thumbH * 0.5;
            sb.onScroll().accept(sb.scrollForThumbTop(my - scrollbarDragGrabOffset));
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (hasModalOpen()) return true;
        double mx = toVX(mouseX);
        double my = toVY(mouseY);
        if (openDropdown != null && openDropdown.containsPopup(mx, my)) {
            openDropdown.scroll = MathClamp.clamp(openDropdown.scroll - (int) (scrollY * 24.0), 0, openDropdown.maxScroll);
            return true;
        }
        if (!uiHidden && !listCollapsed
                && mx >= lastListX && mx < lastListX + lastListW && my >= lastListY && my < lastListY + lastListH) {
            listScroll = MathClamp.clamp(listScroll - (int) (scrollY * 22.0), 0, maxListScroll);
            return true;
        }
        if (!uiHidden && mx >= paramX() && mx < dockRight() && my >= BODY_PANEL_Y && my <= bodyBot()) {
            drawerScroll = MathClamp.clamp(drawerScroll - (int) (scrollY * 34.0), 0, maxDrawerScroll);
            return true;
        }
        camDist = MathClamp.clamp(camDist * (scrollY > 0 ? 0.88 : 1.13), 0.75, 8.5);
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (hasModalOpen()) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                exitConfirmOpen = false;
                activeConfirmModal = null;
                return true;
            }
            return true;
        }
        if (keyCapture != KeyCaptureTarget.NONE) {
            if (keyCode != GLFW.GLFW_KEY_ESCAPE) {
                applyCapturedKey(keyCode);
            }
            keyCapture = KeyCaptureTarget.NONE;
            return true;
        }
        if (textEdit != TextEditTarget.NONE) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                commitActiveTextEdit();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                textEdit = TextEditTarget.NONE;
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_V && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
                String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
                if (clip != null) {
                    int limit = textEditLimit(textEdit);
                    String combined = editBuffer + clip;
                    editBuffer = combined.length() > limit ? combined.substring(0, limit) : combined;
                }
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE && !editBuffer.isEmpty()) {
                editBuffer = editBuffer.substring(0, editBuffer.length() - 1);
                return true;
            }
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (uiHidden) {
                uiHidden = false;
                return true;
            }
            if (openDropdown != null) {
                openDropdown = null;
                return true;
            }
            if (draggingControlUid != null) {
                cancelControlDrag();
                return true;
            }
            if (relocatingUid != null) {
                relocatingUid = null;
                activeDragHit = null;
                return true;
            }
            if (placingPartId != null) {
                placingPartId = null;
                activeDragHit = null;
                return true;
            }
            requestCloseWithConfirm();
            return true;
        }
        if (mode == EditorMode.TEST) {
            for (PlacedControl c : draft.controls()) {
                if (c.kind() == ControlKind.BUTTON && c.keyCode() == keyCode) {
                    if (c.pressMode() == ButtonPressMode.LATCH) triggerTestButtonLatch(c);
                    else setTestButtonMomentary(c, true);
                    return true;
                }
                if (c.kind() == ControlKind.HANDLE) {
                    int cur = testValues.getOrDefault(c.uid(), c.defaultNotch());
                    if (c.keyUpCode() == keyCode && cur + 1 < c.notches().size()) {
                        previewNotch(c, cur + 1);
                        return true;
                    }
                    if (c.keyDownCode() == keyCode && cur - 1 >= 0) {
                        previewNotch(c, cur - 1);
                        return true;
                    }
                }
            }
        }
        if (keyCode == GLFW.GLFW_KEY_DELETE && selectedUid != null && mode == EditorMode.EDIT) {
            deleteControl(selectedUid);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (mode == EditorMode.TEST) {
            for (PlacedControl c : draft.controls()) {
                if (c.kind() == ControlKind.BUTTON && c.pressMode() == ButtonPressMode.MOMENTARY && c.keyCode() == keyCode) {
                    setTestButtonMomentary(c, false);
                    return true;
                }
            }
        }
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (hasModalOpen()) return true;
        if (textEdit != TextEditTarget.NONE && !Character.isISOControl(codePoint)) {
            int limit = textEditLimit(textEdit);
            if (editBuffer.length() < limit) {
                editBuffer += codePoint;
            }
            return true;
        }
        return super.charTyped(codePoint, modifiers);
    }

    private static int textEditLimit(TextEditTarget target) {
        return switch (target) {
            case SHARE_IMPORT -> OmniConsoleClassicalCodec.MAX_TEXT_LENGTH;
            case CONSOLE_NAME -> OmniConsoleConfig.MAX_CONSOLE_NAME_LENGTH;
            default -> 32;
        };
    }

    // ==================== Raw-Mesh Raycasting, Snapping & Studio Camera ====================

    private SurfaceRay viewportRay(double vmx, double vmy) {
        return studioViewport.unprojectNorthLocalRay(vmx / Math.max(1.0, (double) vw), vmy / Math.max(1.0, (double) vh));
    }

    private Vec intersectHorizontalPlane(SurfaceRay ray, double planeY) {
        if (ray == null) return null;
        double dy = ray.direction().y();
        if (Math.abs(dy) < 0.18) return null;
        double t = (planeY - ray.origin().y()) / dy;
        if (!Double.isFinite(t) || t <= 0.05 || t > Math.max(16.0, camDist * 8.0)) return null;
        return ray.origin().add(ray.direction().scale(t));
    }

    private void clearControlDragState() {
        draggingControlUid = null;
        draggingControlActive = false;
        dragControlOrigPos = null;
        dragControlOrigNormal = null;
        activeDragHit = null;
    }

    private void cancelControlDrag() {
        if (draggingControlUid != null && draggingControlActive && dragControlOrigPos != null && dragControlOrigNormal != null) {
            PlacedControl ctrl = draft.findControl(draggingControlUid);
            if (ctrl != null) {
                updateDraft(draft.replaceControl(ctrl.withPose(dragControlOrigPos, dragControlOrigNormal, ctrl.rotDeg(), ctrl.scale())));
                toast("已取消拖动");
            }
        }
        clearControlDragState();
    }

    private MeshHit raycastRawDesk(SurfaceRay northRay) {
        List<DeskTriangle> tris = OmniConsoleMeshLibrary.resolveDeskTriangles(draft, CustomClientAssetCache::meshForHash);
        MeshHit hit = OmniConsoleMeshRaycaster.raycast(northRay.origin(), northRay.direction(), tris, 32.0);
        if (hit == null || !snapGrid) return hit;
        SurfaceFrame f = OmniConsoleMeshRaycaster.frameFromNormal(hit.pos(), hit.normal(), 0.0);
        double step = 0.04;
        Vec rel = hit.pos().subtract(new Vec(0.5, 0.0, 0.5));
        double su = Math.round(rel.dot(f.tangent()) / step) * step;
        double sv = Math.round(rel.dot(f.bitangent()) / step) * step;
        double sn = rel.dot(f.normal());
        Vec snapped = new Vec(0.5, 0.0, 0.5)
                .add(f.tangent().scale(su))
                .add(f.bitangent().scale(sv))
                .add(f.normal().scale(sn));
        MeshHit clamped = OmniConsoleMeshRaycaster.nearestSurfacePoint(snapped, tris);
        return clamped != null ? clamped : hit;
    }

    private void setConsoleOutputMode(OutputMode nextMode) {
        if (nextMode == null || draft.consoleMode() == nextMode) return;
        commitActiveTextEdit();
        openDropdown = null;
        updateDraft(draft.withConsoleMode(nextMode));
        toast(nextMode == OutputMode.TRAIN ? "已切换：列车输出模式" : "已切换：红石输出模式");
    }

    private void setEditorMode(EditorMode next) {
        if (mode == next) return;
        commitActiveTextEdit();
        openDropdown = null;
        mode = next;
        clearControlDragState();
        placingPartId = null;
        relocatingUid = null;
        activeDragHit = null;
        if (next == EditorMode.TEST) {
            testValues = new LinkedHashMap<>(OmniConsoleRuntime.defaultControlValues(draft));
        }
    }

    private void applyCamPreset(CamPreset preset) {
        activeCamPreset = preset;
        panX = 0.0; panY = 0.0; panZ = 0.0;
        double openW = Math.max(240.0, openStageRight() - openStageLeft());
        double idealDist = deskBounds.idealCameraDistance(openW / Math.max(160.0, (double) vh)) * 1.06;
        switch (preset) {
            case DRIVER -> { camYawDeg = -14.0; camPitchDeg = 25.0; camDist = idealDist; }
            case TOP    -> { camYawDeg = 0.0;   camPitchDeg = 72.0; camDist = idealDist * 1.04; }
            case LEFT   -> { camYawDeg = 46.0;  camPitchDeg = 22.0; camDist = idealDist * 1.02; }
            case RIGHT  -> { camYawDeg = -46.0; camPitchDeg = 22.0; camDist = idealDist * 1.02; }
        }
    }

    // ==================== Test Mode & Mutation Helpers ====================

    private void previewNotch(PlacedControl ctrl, int notchIdx) {
        int clamped = Mth.clamp(notchIdx, 0, Math.max(0, ctrl.notches().size() - 1));
        testValues.put(ctrl.uid(), clamped);
        NotchSpec nt = ctrl.notches().get(clamped);
        if (draft.isTrainMode()) {
            pushLog(displayControlName(ctrl) + " → " + nt.name(), KoikatsuTheme.TEXT_PINK);
        } else {
            for (RedstoneBinding b : nt.bindings()) {
                if (b instanceof CreateLinkBinding cl) {
                    pushLog("无线 [" + KoikatsuTheme.displayItemName(cl.freqItem1()) + "+"
                            + KoikatsuTheme.displayItemName(cl.freqItem2()) + "] = " + cl.strength(), KoikatsuTheme.TEXT_CREATE);
                } else if (b instanceof SableChannelBinding sb) {
                    pushLog(sb.channelName() + " = " + sb.strength(), KoikatsuTheme.TEXT_SABLE);
                }
            }
        }
    }

    private void setTestButtonMomentary(PlacedControl ctrl, boolean pressed) {
        int next = pressed ? 1 : 0;
        if (testValues.getOrDefault(ctrl.uid(), 0) == next) return;
        testValues.put(ctrl.uid(), next);
        if (pressed) testHeldMomentaryUid = ctrl.uid();
        logButtonEvent(ctrl, pressed);
    }

    private void triggerTestButtonLatch(PlacedControl ctrl) {
        boolean next = testValues.getOrDefault(ctrl.uid(), 0) == 0;
        testValues.put(ctrl.uid(), next ? 1 : 0);
        logButtonEvent(ctrl, next);
    }

    private void logButtonEvent(PlacedControl ctrl, boolean active) {
        if (draft.isTrainMode()) {
            String tag = ctrl.pressMode() == ButtonPressMode.LATCH ? (active ? " [开]" : " [关]") : (active ? " [按下]" : " [松开]");
            pushLog(displayControlName(ctrl) + " → " + ctrl.buttonAction().displayName() + tag, KoikatsuTheme.TEXT_PINK);
        } else {
            for (RedstoneBinding b : ctrl.buttonBindings()) {
                int str = active ? b.strength() : 0;
                if (b instanceof CreateLinkBinding cl) {
                    pushLog("无线 [" + KoikatsuTheme.displayItemName(cl.freqItem1()) + "+"
                            + KoikatsuTheme.displayItemName(cl.freqItem2()) + "] = " + str, KoikatsuTheme.TEXT_CREATE);
                } else if (b instanceof SableChannelBinding sb) {
                    pushLog(sb.channelName() + " = " + str, KoikatsuTheme.TEXT_SABLE);
                }
            }
        }
    }

    private void selectControlAndInspect(String uid) {
        selectedUid = uid;
        placingPartId = null;
        relocatingUid = null;
        activeDragHit = null;
        expandedNotchIdx = 0;
        setNav(Nav.INSPECTOR, activeNav == Nav.INSPECTOR ? activeSubtab : 0);
    }

    private void replaceSelected(PlacedControl updated) {
        updateDraft(draft.replaceControl(updated));
    }

    private void changeButtonColor(PlacedControl ctrl, ButtonColor bc) {
        String oldDefault = ctrl.buttonColor().displayName();
        String nextName = (ctrl.name().isEmpty() || ctrl.name().equals(oldDefault)) ? bc.displayName() : ctrl.name();
        replaceSelected(ctrl.withName(nextName).withButtonProps(
                bc, ctrl.pressMode(), ctrl.buttonAction(), ctrl.buttonBindings(), ctrl.keyCode()));
    }

    private void duplicateControl(PlacedControl ctrl) {
        SurfaceFrame f = OmniConsoleMeshRaycaster.frameFromNormal(ctrl.pos(), ctrl.normal(), 0.0);
        Vec shifted = ctrl.pos().add(f.tangent().scale(0.14));
        List<DeskTriangle> tris = OmniConsoleMeshLibrary.resolveDeskTriangles(draft, CustomClientAssetCache::meshForHash);
        MeshHit hit = !tris.isEmpty() ? OmniConsoleMeshRaycaster.nearestSurfacePoint(shifted, tris) : null;
        Vec pos = hit != null ? hit.pos() : shifted;
        Vec norm = hit != null ? hit.normal() : ctrl.normal();
        String uid = "ctrl_" + UUID.randomUUID().toString().substring(0, 8);
        PlacedControl copy = new PlacedControl(
                uid, ctrl.partId(), ctrl.kind(), ctrl.name(),
                pos, norm, ctrl.rotDeg(), ctrl.scale(), ctrl.outputMode(),
                ctrl.notches(), ctrl.defaultNotch(), ctrl.keyUpCode(), ctrl.keyDownCode(),
                ctrl.buttonColor(), ctrl.pressMode(), ctrl.buttonAction(), ctrl.buttonParam(),
                ctrl.buttonBindings(), ctrl.keyCode(),
                ctrl.darkShell(), ctrl.dmiSystem());
        List<PlacedControl> next = new ArrayList<>(draft.controls());
        next.add(copy);
        selectedUid = uid;
        updateDraft(draft.withControls(next));
    }

    private void deleteControl(String uid) {
        if (uid != null && uid.equals(relocatingUid)) relocatingUid = null;
        if (uid != null && uid.equals(draggingControlUid)) clearControlDragState();
        OmniConsoleConfig next = draft.removeControl(uid);
        selectedUid = next.controls().isEmpty() ? null : next.controls().get(0).uid();
        updateDraft(next);
    }

    private void resizeNotches(PlacedControl ctrl, int nextCount) {
        List<NotchSpec> cur = ctrl.notches();
        if (nextCount == cur.size()) return;
        List<NotchSpec> next = new ArrayList<>(nextCount);
        for (int i = 0; i < nextCount; i++) {
            if (i < cur.size()) {
                NotchSpec n = cur.get(i);
                next.add(n.returnTo() >= nextCount ? n.withReturnTo(-1) : n);
            } else {
                next.add(new NotchSpec("档 " + (i + 1), TrainAction.NONE, 0.0, -1, List.of()));
            }
        }
        expandedNotchIdx = Math.min(expandedNotchIdx, nextCount - 1);
        replaceSelected(ctrl.withNotches(next, Math.min(ctrl.defaultNotch(), nextCount - 1)));
    }

    private void setNotchReturn(PlacedControl ctrl, int idx, int ret) {
        List<NotchSpec> next = new ArrayList<>(ctrl.notches());
        next.set(idx, next.get(idx).withReturnTo(ret));
        replaceSelected(ctrl.withNotches(next, ctrl.defaultNotch()));
    }

    private void setNotchAction(PlacedControl ctrl, int idx, TrainAction action, double param) {
        List<NotchSpec> next = new ArrayList<>(ctrl.notches());
        next.set(idx, next.get(idx).withAction(action, param));
        replaceSelected(ctrl.withNotches(next, ctrl.defaultNotch()));
    }

    private void copyBindingsToAllNotches(PlacedControl ctrl, int srcIdx) {
        List<RedstoneBinding> src = ctrl.notches().get(srcIdx).bindings();
        int total = ctrl.notches().size();
        List<NotchSpec> next = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            if (i == srcIdx) {
                next.add(ctrl.notches().get(i));
                continue;
            }
            int ramped = i == 0 ? 0 : Math.max(1, (int) Math.round((i / (double) Math.max(1, total - 1)) * 15.0));
            List<RedstoneBinding> cloned = new ArrayList<>(src.size());
            for (RedstoneBinding b : src) {
                if (b instanceof CreateLinkBinding cl) {
                    cloned.add(new CreateLinkBinding(cl.freqItem1(), cl.freqItem2(), ramped));
                } else if (b instanceof SableChannelBinding sb) {
                    cloned.add(new SableChannelBinding(sb.channel(), ramped));
                }
            }
            next.add(ctrl.notches().get(i).withBindings(cloned));
        }
        replaceSelected(ctrl.withNotches(next, ctrl.defaultNotch()));
        toast("已同步至各档");
    }

    private void setBindings(PlacedControl ctrl, int notchIdx, List<RedstoneBinding> nextBindings) {
        if (ctrl.kind() == ControlKind.HANDLE && notchIdx >= 0 && notchIdx < ctrl.notches().size()) {
            List<NotchSpec> next = new ArrayList<>(ctrl.notches());
            next.set(notchIdx, next.get(notchIdx).withBindings(nextBindings));
            replaceSelected(ctrl.withNotches(next, ctrl.defaultNotch()));
        } else if (ctrl.kind() == ControlKind.BUTTON) {
            replaceSelected(ctrl.withButtonProps(ctrl.buttonColor(), ctrl.pressMode(),
                    ctrl.buttonAction(), nextBindings, ctrl.keyCode()));
        }
    }

    private void updateBinding(PlacedControl ctrl, int notchIdx, int bindIdx, RedstoneBinding updated) {
        List<RedstoneBinding> src = notchIdx >= 0 ? ctrl.notches().get(notchIdx).bindings() : ctrl.buttonBindings();
        if (bindIdx < 0 || bindIdx >= src.size()) return;
        List<RedstoneBinding> next = new ArrayList<>(src);
        next.set(bindIdx, updated);
        setBindings(ctrl, notchIdx, next);
    }

    private void removeBinding(PlacedControl ctrl, int notchIdx, int bindIdx) {
        List<RedstoneBinding> src = notchIdx >= 0 ? ctrl.notches().get(notchIdx).bindings() : ctrl.buttonBindings();
        if (bindIdx < 0 || bindIdx >= src.size()) return;
        List<RedstoneBinding> next = new ArrayList<>(src);
        next.remove(bindIdx);
        setBindings(ctrl, notchIdx, next);
    }

    /**
     * Loads complete, verified console presets with exact authored coordinates, outward normals,
     * authentic CRH1A/CRH2A handle &amp; button presets, and placed driver seats.
     */
    private void loadQuickPreset(String key, String title) {
        String deskId;
        List<PlacedControl> ctrls = new ArrayList<>();
        List<PlacedSeat> seats = new ArrayList<>();
        Vec up = new Vec(0.0, 1.0, 0.0);

        if ("mini_a".equals(key)) {
            deskId = OmniConsoleCatalog.DESK_MINI_LOCO_A;
            ctrls.add(HandlePreset.CRH2A_POWER.applyTo(
                    OmniConsoleConfig.createDefaultControl("p_hw", "handwheel", new Vec(0.750, 1.000, 0.688), up)));
            ctrls.add(HandlePreset.CRH2A_BRAKE.applyTo(
                    OmniConsoleConfig.createDefaultControl("p_lb", "large_brake", new Vec(0.125, 1.000, 0.750), up)));
            ctrls.add(OmniConsoleConfig.createDefaultControl("p_sb", "small_brake", new Vec(0.312, 1.000, 0.688), up));
            ctrls.add(HandlePreset.CRH2A_REVERSER.applyTo(
                    OmniConsoleConfig.createDefaultControl("p_rv", "loco_reverser", new Vec(0.875, 1.000, 0.812), up)));
            ctrls.add(OmniConsoleConfig.createDefaultControl("p_sw", "toggle_switch", new Vec(0.500, 1.000, 0.562), up));
            ctrls.add(OmniConsoleConfig.createDefaultControl("p_bt", "button_red", new Vec(0.375, 1.000, 0.562), up));
            Vec center = OmniConsoleCatalog.MINI_DMI_CENTER;
            Vec normal = OmniConsoleCatalog.MINI_DMI_NORMAL;
            ctrls.add(OmniConsoleConfig.createDefaultControl("p_dmi", "dmi_dark", center, normal)
                    .withPose(center, normal, 0.0, 0.75));
            seats.add(OmniConsoleConfig.createDefaultSeat("s_drv", OmniConsoleCatalog.SEAT_GENERIC_LOCO,
                    new Vec(0.500, 0.0, 1.47)));
        } else if ("crh1a".equals(key)) {
            deskId = OmniConsoleCatalog.DESK_CRH1A;
            ctrls.add(HandlePreset.CRH1A_MASTER.applyTo(
                    OmniConsoleConfig.createDefaultControl("p_m1", "crh1a_master", new Vec(0.8375, 0.875, 0.600), up)));
            ctrls.add(OmniConsoleConfig.createDefaultControl("p_dmi", "dmi_grey",
                    new Vec(0.500, 1.060, 0.266), new Vec(0.0, 0.321, 0.947))
                    .withPose(new Vec(0.500, 1.060, 0.266), new Vec(0.0, 0.321, 0.947), 0.0, 0.95));
            ctrls.add(ButtonPreset.CRH1A_DIRECTION.applyTo(
                    OmniConsoleConfig.createDefaultControl("p_dir", "button_yellow", new Vec(0.690, 0.875, 0.620), up)));
            ctrls.add(ButtonPreset.CRH1A_DOOR_LEFT.applyTo(
                    OmniConsoleConfig.createDefaultControl("p_dl", "button_blue", OmniConsoleCatalog.CRH1A_LEFT_DOOR_BUTTON, up)));
            ctrls.add(ButtonPreset.CRH1A_DOOR_RIGHT.applyTo(
                    OmniConsoleConfig.createDefaultControl("p_dr", "button_green", OmniConsoleCatalog.CRH1A_RIGHT_DOOR_BUTTON, up)));
            seats.add(OmniConsoleConfig.createDefaultSeat("s_drv", OmniConsoleCatalog.SEAT_CRH2A_DRIVER,
                    new Vec(0.500, 0.0, 1.42)));
        } else if ("crh2a".equals(key)) {
            deskId = OmniConsoleCatalog.DESK_CRH2A_NONSTD;
            ctrls.add(HandlePreset.CRH2A_BRAKE.applyTo(
                    OmniConsoleConfig.createDefaultControl("p_b2", "crh2a_brake", new Vec(-0.1875, 1.08125, 1.1875), up)));
            ctrls.add(HandlePreset.CRH2A_POWER.applyTo(
                    OmniConsoleConfig.createDefaultControl("p_p2", "crh2a_power", new Vec(0.41875, 1.0625, 1.20625), up)));
            ctrls.add(HandlePreset.CRH2A_REVERSER.applyTo(
                    OmniConsoleConfig.createDefaultControl("p_r2", "crh2a_reverser", new Vec(0.58125, 1.0625, 1.3125), up)));
            ctrls.add(OmniConsoleConfig.createDefaultControl("p_dmi", "dmi_grey",
                    new Vec(0.6686, 1.3014, 0.9238), new Vec(-0.362, 0.397, 0.843)));
            seats.add(OmniConsoleConfig.createDefaultSeat("s_drv", OmniConsoleCatalog.SEAT_CRH2A_DRIVER,
                    new Vec(0.250, 0.0, 1.85)));
        } else {
            deskId = OmniConsoleCatalog.DESK_GENERIC_NAVY;
            ctrls.add(HandlePreset.CRH2A_POWER.applyTo(
                    OmniConsoleConfig.createDefaultControl("p_hw", "handwheel", new Vec(0.125, 1.000, 0.750), up)));
            ctrls.add(HandlePreset.CRH2A_BRAKE.applyTo(
                    OmniConsoleConfig.createDefaultControl("p_lb", "large_brake", new Vec(-0.625, 1.000, 0.750), up)));
            ctrls.add(OmniConsoleConfig.createDefaultControl("p_sb", "small_brake", new Vec(-0.438, 1.000, 0.688), up));
            ctrls.add(HandlePreset.CRH2A_REVERSER.applyTo(
                    OmniConsoleConfig.createDefaultControl("p_rv", "loco_reverser", new Vec(0.312, 1.000, 0.750), up)));
            ctrls.add(OmniConsoleConfig.createDefaultControl("p_sw", "toggle_switch", new Vec(-0.188, 1.000, 0.688), up));
            ctrls.add(OmniConsoleConfig.createDefaultControl("p_bt", "button_red", new Vec(-0.312, 1.000, 0.562), up));
            ctrls.add(OmniConsoleConfig.createDefaultControl("p_dmi", "dmi_dark",
                    new Vec(-0.125, 1.094, 0.438), new Vec(0.0, 0.316, 0.949))
                    .withPose(new Vec(-0.125, 1.094, 0.438), new Vec(0.0, 0.316, 0.949), 0.0, 0.72));
            seats.add(OmniConsoleConfig.createDefaultSeat("s_drv", OmniConsoleCatalog.SEAT_GENERIC_LOCO,
                    new Vec(-0.125, 0.0, 1.47)));
            seats.add(OmniConsoleConfig.createDefaultSeat("s_codrv", OmniConsoleCatalog.SEAT_GENERIC_LOCO,
                    new Vec(1.125, 0.0, 1.47)));
        }

        OmniConsoleConfig next = new OmniConsoleConfig(deskId, draft.consoleMode(), null, ctrls, seats);
        selectedUid = ctrls.isEmpty() ? null : ctrls.get(0).uid();
        selectedSeatUid = seats.isEmpty() ? null : seats.get(0).uid();
        relocatingUid = null;
        placingPartId = null;
        openDropdown = null;
        updateDraft(next);
        applyCamPreset(CamPreset.DRIVER);
        toast("已载入：" + title);
    }

    private void applyCapturedKey(int keyCode) {
        PlacedControl ctrl = draft.findControl(selectedUid);
        if (ctrl == null) return;
        switch (keyCapture) {
            case HANDLE_UP   -> replaceSelected(ctrl.withHandleKeys(keyCode, ctrl.keyDownCode()));
            case HANDLE_DOWN -> replaceSelected(ctrl.withHandleKeys(ctrl.keyUpCode(), keyCode));
            case BUTTON_KEY  -> replaceSelected(ctrl.withButtonProps(
                    ctrl.buttonColor(), ctrl.pressMode(), ctrl.buttonAction(), ctrl.buttonBindings(), keyCode));
            default -> {}
        }
    }

    private void commitActiveTextEdit() {
        if (textEdit == TextEditTarget.NONE) return;
        if (textEdit == TextEditTarget.SHARE_IMPORT) {
            shareImportText = editBuffer;
            textEdit = TextEditTarget.NONE;
            return;
        }
        if (textEdit == TextEditTarget.CONSOLE_NAME) {
            updateDraft(draft.withConsoleName(editBuffer));
            textEdit = TextEditTarget.NONE;
            return;
        }
        PlacedControl ctrl = draft.findControl(selectedUid);
        if (ctrl != null) {
            if (textEdit == TextEditTarget.CONTROL_NAME) {
                replaceSelected(ctrl.withName(editBuffer));
            } else if (textEdit == TextEditTarget.NOTCH_NAME
                    && ctrl.kind() == ControlKind.HANDLE
                    && expandedNotchIdx >= 0 && expandedNotchIdx < ctrl.notches().size()) {
                List<NotchSpec> next = new ArrayList<>(ctrl.notches());
                next.set(expandedNotchIdx, next.get(expandedNotchIdx).withName(editBuffer));
                replaceSelected(ctrl.withNotches(next, ctrl.defaultNotch()));
            }
        }
        textEdit = TextEditTarget.NONE;
    }

    // ==================== Reusable Vanilla Koikatsu UI Primitives ====================

    private void renderInlineTextBox(GuiGraphics gui, int x, int y, int w, int h, String currentVal,
                                     TextEditTarget target, String placeholder) {
        boolean focused = textEdit == target;
        KoikatsuTheme.drawInputBox(gui, x, y, w, h, focused);
        String shown = focused ? (editBuffer + "_") : (currentVal != null && !currentVal.isEmpty() ? currentVal : placeholder);
        int col = focused || (currentVal != null && !currentVal.isEmpty()) ? KoikatsuTheme.TEXT_DARK : 0xFF7A8492;
        String clipped = KoikatsuTheme.trimText(font, shown, Math.max(12, w - 14), KoikatsuTheme.FONT_SMALL);
        KoikatsuTheme.drawText(gui, font, clipped, x + 7, y + (h - font.lineHeight) / 2 + 1, col, false);
        addDrawerHitRect(x, y, w, h, () -> {
            commitActiveTextEdit();
            openDropdown = null;
            textEdit = target;
            editBuffer = currentVal != null ? currentVal : "";
        });
    }

    private void renderDropdownField(GuiGraphics gui, int x, int y, int w, int h, String dropdownId,
                                     String currentText, String selectedKey,
                                     Supplier<List<DropdownOption>> optionsSupplier, int mx, int my) {
        boolean isOpen = openDropdown != null && dropdownId.equals(openDropdown.id);
        boolean hov = my >= BODY_TOP && my <= bodyBot() && isHover(x, y, w, h, mx, my);
        KoikatsuTheme.drawWhiteSelector(gui, font, x, y, w, h, currentText, isOpen, hov);
        addDrawerHitRect(x, y, w, h, () -> {
            commitActiveTextEdit();
            if (openDropdown != null && dropdownId.equals(openDropdown.id)) {
                openDropdown = null;
            } else {
                openDropdown = new DropdownState(dropdownId, x, y, w, h, optionsSupplier.get(), selectedKey);
            }
        });
    }

    /**
     * Exact vanilla Koikatsu horizontal slider row:
     * {@code [White Label]  [Teal Track + Mint Bead]  [Black Numeric Box]  [Metallic Silver "重置"]}.
     */
    private int renderHorizontalSlider(GuiGraphics gui, int x, int y, int w, String label,
                                       double val, double min, double max, double step, double defaultVal, String unit,
                                       SliderTone tone, DoubleConsumer onChange, int mx, int my) {
        int rowH = 22;
        int labelW = 48;
        int valW = 38;
        int resetW = 32;
        int gap = 3;

        String lbl = KoikatsuTheme.trimText(font, label, labelW - 2, KoikatsuTheme.FONT_SMALL);
        KoikatsuTheme.drawText(gui, font, lbl, x, y + (rowH - font.lineHeight) / 2 + 1, KoikatsuTheme.TEXT_WHITE, true);

        int resetX = x + w - resetW;
        int valX = resetX - gap - valW;
        int trackX = x + labelW;
        int trackW = Math.max(36, valX - gap - trackX);
        int sliderY = y + (rowH - 14) / 2;
        int boxY = y + (rowH - 16) / 2;

        float norm = max > min ? (float) ((val - min) / (max - min)) : 0.0f;
        KoikatsuTheme.drawSlider(gui, trackX, sliderY, trackW, norm, tone);
        if (sliderY + 14 > BODY_TOP && sliderY < bodyBot()) {
            sliderZones.add(new SliderZone(trackX, sliderY, trackW, 14, min, max, onChange));
        }

        String formatted = (step < 1.0 ? String.format("%.2f", val) : Long.toString(Math.round(val))) + unit;
        KoikatsuTheme.drawValuePill(gui, font, valX, boxY, valW, 16, formatted);

        boolean rstHov = my >= BODY_TOP && my <= bodyBot() && isHover(resetX, boxY, resetW, 16, mx, my);
        KoikatsuTheme.drawSilverButton(gui, font, resetX, boxY, resetW, 16, "重置", rstHov);
        addDrawerHitRect(resetX, boxY, resetW, 16, () -> onChange.accept(MathClamp.clamp(defaultVal, min, max)));
        return y + rowH;
    }

    private int renderKeyCapRow(GuiGraphics gui, int x, int y, int w, String label, int keyCode,
                                KeyCaptureTarget target, int mx, int my, Runnable onClear) {
        KoikatsuTheme.drawText(gui, font, label, x, y + 6, KoikatsuTheme.TEXT_WHITE, true);
        boolean active = keyCapture == target;
        String capText = active ? "请按键..." : (keyCode > 0 ? formatKeyName(keyCode) : "未绑定");
        int rx = x + w;
        if (keyCode > 0 && !active) {
            int cx = rx - 20;
            KoikatsuTheme.drawSilverButton(gui, font, cx, y + 1, 20, 20, "×",
                    my >= BODY_TOP && my <= bodyBot() && isHover(cx, y + 1, 20, 20, mx, my));
            addDrawerHitRect(cx, y + 1, 20, 20, onClear);
            rx = cx - 4;
        }
        int capW = Math.max(62, KoikatsuTheme.textWidth(font, capText, KoikatsuTheme.FONT_SMALL) + 16);
        int capX = rx - capW;
        if (active) {
            KoikatsuTheme.drawPinkButton(gui, font, capX, y, capW, 21, capText, false);
        } else {
            KoikatsuTheme.drawSilverButton(gui, font, capX, y, capW, 21, capText,
                    my >= BODY_TOP && my <= bodyBot() && isHover(capX, y, capW, 21, mx, my));
        }
        addDrawerHitRect(capX, y, capW, 21, () -> {
            commitActiveTextEdit();
            openDropdown = null;
            keyCapture = (keyCapture == target) ? KeyCaptureTarget.NONE : target;
        });
        return y + 26;
    }

    // ==================== Custom Model Desk Import ====================

    private void openImportCustomDeskDialog() {
        if (fileDialogBusy) return;
        fileDialogBusy = true;
        Thread t = new Thread(() -> {
            try {
                String picked = pickFileNative("导入万象操作台自定义模型",
                        new String[]{"*.bbmodel", "*.obj", "*.json", "*.glb", "*.gltf"},
                        "3D Models (*.bbmodel, *.obj, *.json, *.glb, *.gltf)");
                if (picked == null || picked.isBlank()) {
                    Minecraft.getInstance().execute(() -> fileDialogBusy = false);
                    return;
                }
                ExternalModelImporter.ImportResult res = ExternalModelImporter.importFile(Path.of(picked));
                WorkbenchMeshData merged = flattenImportedMesh(res.rootNode(), res.assetBlobs());
                if (merged.isEmpty()) throw new IllegalStateException("模型中未找到有效网格");
                byte[] hxmbBytes = merged.encodeGzip();
                String meshHash = AssetHash.ofBytes(hxmbBytes).hex();
                Map<String, byte[]> allBlobs = new LinkedHashMap<>(res.assetBlobs());
                allBlobs.put(meshHash, hxmbBytes);
                List<String> texHashes = new ArrayList<>(merged.referencedTextureHashes());

                Minecraft.getInstance().execute(() -> {
                    fileDialogBusy = false;
                    if (!storeAndUploadBlobs(allBlobs)) {
                        toast("上传模型资源失败");
                        return;
                    }
                    CustomDeskMeshRef ref = new CustomDeskMeshRef(meshHash, texHashes, 1.0, 0.0, 0.0, 0.0, 0.0);
                    updateDraft(draft.withDeskStyle(OmniConsoleCatalog.DESK_CUSTOM_MODEL, ref));
                    applyCamPreset(CamPreset.DRIVER);
                    toast("已导入自定义模型");
                });
            } catch (Throwable ex) {
                Minecraft.getInstance().execute(() -> {
                    fileDialogBusy = false;
                    toast("导入失败: " + ex.getMessage());
                });
            }
        }, "hexie-cc-import-desk");
        t.setDaemon(true);
        t.start();
    }

    private static WorkbenchMeshData flattenImportedMesh(WorkbenchModels.Node root, Map<String, byte[]> blobs) {
        List<WorkbenchMeshData.MaterialGroup> mats = new ArrayList<>();
        List<WorkbenchMeshData.Tri> tris = new ArrayList<>();
        collectNodeMeshes(root, blobs, mats, tris);
        return new WorkbenchMeshData(mats, tris);
    }

    private static void collectNodeMeshes(WorkbenchModels.Node node, Map<String, byte[]> blobs,
                                          List<WorkbenchMeshData.MaterialGroup> outMats,
                                          List<WorkbenchMeshData.Tri> outTris) {
        if (node == null) return;
        String mh = node.meshHash();
        if (mh != null && !mh.isEmpty() && blobs.containsKey(mh)) {
            try {
                WorkbenchMeshData part = WorkbenchMeshData.decodeGzip(blobs.get(mh));
                int matOffset = outMats.size();
                outMats.addAll(part.materials());
                for (WorkbenchMeshData.Tri t : part.triangles()) {
                    outTris.add(new WorkbenchMeshData.Tri(
                            t.materialIndex() + matOffset,
                            t.ax(), t.ay(), t.az(), t.anx(), t.any(), t.anz(), t.au(), t.av(),
                            t.bx(), t.by(), t.bz(), t.bnx(), t.bny(), t.bnz(), t.bu(), t.bv(),
                            t.cx(), t.cy(), t.cz(), t.cnx(), t.cny(), t.cnz(), t.cu(), t.cv()));
                }
            } catch (Exception ignored) {}
        }
        for (WorkbenchModels.Node child : node.children()) {
            collectNodeMeshes(child, blobs, outMats, outTris);
        }
    }

    private static boolean storeAndUploadBlobs(Map<String, byte[]> blobs) {
        List<DynamicTextureSpec> dynTextures = new ArrayList<>();
        for (var e : blobs.entrySet()) {
            String hash = e.getKey();
            byte[] bytes = e.getValue();
            if (hash == null || hash.isEmpty() || bytes == null || bytes.length == 0) continue;
            AssetKind kind = AssetKind.workbenchKind(bytes);
            CustomClientAssetCache.putLocalBlob(hash, bytes);
            if (!CustomNetworkHandlers.sendAssetUpload(kind, hash, bytes)) return false;
            if (kind == AssetKind.WORKBENCH_PNG) {
                CustomClientAssetCache.DecodedRgba rgba = CustomClientAssetCache.rgbaForHash(hash);
                if (rgba != null) {
                    dynTextures.add(CustomClientAssetCache.toWorkbenchSmoothTextureSpec("paint:sm_" + hash, hash, rgba, false));
                    dynTextures.add(CustomClientAssetCache.toWorkbenchSmoothTextureSpec("paint:sm_tr_" + hash, hash, rgba, true));
                }
            }
        }
        OmniConsoleEditorOverlay.submitDynamicTextures(dynTextures);
        return true;
    }

    private static String pickFileNative(String title, String[] patterns, String filterDesc) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer fb = stack.mallocPointer(patterns.length);
            for (String p : patterns) fb.put(stack.UTF8(p));
            fb.flip();
            return TinyFileDialogs.tinyfd_openFileDialog(title, "", fb, filterDesc, false);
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

    // ==================== Formatting Helpers ====================

    private static boolean isHover(int x, int y, int w, int h, int mx, int my) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static String displayControlName(PlacedControl c) {
        if (c.name() != null && !c.name().isBlank()) return c.name();
        if (c.kind() == ControlKind.BUTTON) return c.buttonColor().displayName();
        return OmniConsoleCatalog.controlPart(c.partId()).displayName();
    }

    private static String controlKeyBadge(PlacedControl c) {
        if (c.kind() == ControlKind.BUTTON) return c.keyCode() > 0 ? formatKeyName(c.keyCode()) : "";
        if (c.kind() == ControlKind.HANDLE) {
            String u = c.keyUpCode() > 0 ? formatKeyName(c.keyUpCode()) : "";
            String d = c.keyDownCode() > 0 ? formatKeyName(c.keyDownCode()) : "";
            if (!u.isEmpty() && !d.isEmpty()) return u.equals(d) ? u : u + "/" + d;
            return !u.isEmpty() ? u : d;
        }
        return "";
    }

    private static String shortActionLabel(TrainAction act) {
        String s = act.displayName();
        return s.length() > 4 ? s.substring(0, 4) : s;
    }

    private static String formatKeyName(int keyCode) {
        if (keyCode <= 0) return "未绑定";
        if (keyCode >= 'A' && keyCode <= 'Z') return Character.toString((char) keyCode);
        if (keyCode >= '0' && keyCode <= '9') return Character.toString((char) keyCode);
        String glfw = GLFW.glfwGetKeyName(keyCode, 0);
        if (glfw != null && !glfw.isBlank()) return glfw.toUpperCase();
        return switch (keyCode) {
            case GLFW.GLFW_KEY_SPACE -> "Space";
            case GLFW.GLFW_KEY_UP -> "↑";
            case GLFW.GLFW_KEY_DOWN -> "↓";
            case GLFW.GLFW_KEY_LEFT -> "←";
            case GLFW.GLFW_KEY_RIGHT -> "→";
            case GLFW.GLFW_KEY_BACKSPACE -> "Bksp";
            case GLFW.GLFW_KEY_LEFT_SHIFT, GLFW.GLFW_KEY_RIGHT_SHIFT -> "Shift";
            default -> "K" + keyCode;
        };
    }
}
