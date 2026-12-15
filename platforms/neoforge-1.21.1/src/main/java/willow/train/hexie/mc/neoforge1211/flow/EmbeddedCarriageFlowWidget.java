package willow.train.hexie.mc.neoforge1211.flow;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.HexieCore;
import willow.train.hexie.flow.CarriageFlowLayout;
import willow.train.hexie.flow.CarriageFlowMotion;
import willow.train.hexie.mc.neoforge1211.HexieNeoForgeMod;

/**
 * Viewport-parameterized, Mac OS 7 styled embeddable 3D CarriageFlow viewer for {@code .crh}
 * blueprints, usable inside any {@link Screen} (such as {@code McIntosh128KScreen}) at arbitrary
 * screen coordinates {@code (x, y, width, height)}.
 *
 * <p>All coordinates passed to {@link #setBounds}, {@link #render}, and mouse event handlers are
 * in screen-space GUI coordinates (matching {@link Screen#render} and {@link Screen#mouseClicked}).
 */
public final class EmbeddedCarriageFlowWidget implements AutoCloseable {
    /** Compact top 2D side-view carriage strip height in GUI pixels. */
    public static final int STRIP_H = 14;
    /** Alias for {@link #STRIP_H}. */
    public static final int STRIP_HEIGHT = STRIP_H;
    public static final int STATUS_H = 13;

    /** Callback fired on a clean left-click of a hovered block in the 3D CarriageFlow viewport. */
    @FunctionalInterface
    public interface BlockClickListener {
        void onBlockClicked(BlockState state, List<ItemStack> variants, int screenClickX, int screenClickY);
    }
    private static final int CONTROL_SIZE = 14;
    private static final int CONTROL_GUTTER_W = 19; // 1px divider + 2px pad + 14px button + 2px pad
    private static final int CONTROL_COUNT = 5;

    private static final int PAN_DRAG_SLOP = 3;
    private static final int STRIP_CLICK_SLOP = 3;
    private static final float FRONT_YAW = 142f;
    private static final float CAMERA_PITCH = 44f;
    private static final double PAN_INERTIA_DAMPING = 6.5;
    private static final double PAN_MAX_SPEED = 18.0;
    private static final double PAN_STOP_SPEED = 0.08;
    private static final double PAN_RESTRICTED_SNAP_DISTANCE = 9.0;
    private static final double FOCUS_FADE_SECONDS = 0.35;

    // Texture-backed Mac OS 7 widget sprite atlas (256x256)
    static final ResourceLocation WIDGETS_TEX = ResourceLocation.fromNamespaceAndPath(
            HexieCore.MOD_ID, "textures/gui/builder/mcintosh128k_widgets.png");
    static final int WIDGETS_TEX_W = 256;
    static final int WIDGETS_TEX_H = 256;

    static final int FLOW_FRAME_U = 134, FLOW_FRAME_V = 114, FLOW_FRAME_W = 24, FLOW_FRAME_H = 24;
    static final int FLOW_STRIP_U = 162, FLOW_STRIP_V = 114, FLOW_STRIP_W = 24, FLOW_STRIP_H = 22;
    static final int FLOW_STATUS_U = 190, FLOW_STATUS_V = 114, FLOW_STATUS_W = 24, FLOW_STATUS_H = 13;
    static final int FLOW_GUTTER_U = 218, FLOW_GUTTER_V = 114, FLOW_GUTTER_W = 19, FLOW_GUTTER_H = 24;
    static final int FLOW_MARKER_U = 240, FLOW_MARKER_V = 114, FLOW_MARKER_W = 7, FLOW_MARKER_H = 4;
    static final int DIVIDER_V_U = 192, DIVIDER_V_V = 160, DIVIDER_V_W = 1, DIVIDER_V_H = 16;

    static final int CTRL_ROW_NORMAL_V = 160;
    static final int CTRL_ROW_HOVER_V = 176;
    static final int CTRL_ROW_DISABLED_V = 192;
    static final int CTRL_COL_PITCH = 16;

    // Semantic text & 3D selection highlight colors (Mac OS 9 Platinum)
    private static final int COL_INK = 0xFF1A1A1A;
    private static final int COL_MUTED_INK = 0xFF555566;
    private static final int COL_OUTLINE_GOLD = 0xFFFFD36B;

    private record StripEntry(long index, double left, double right) {}
    private record CarriagePress(double mouseX, double mouseY, double pressedAt, long index,
                                 CarriageFlowPreview.Hit hit) {}
    private record StripPress(double mouseX, double mouseY, double position, double clickSlopX,
                              @Nullable StripEntry entry) {
        boolean withinClickSlop(double mx, double my) {
            return Math.abs(mx - mouseX) <= clickSlopX && Math.abs(my - mouseY) <= STRIP_CLICK_SLOP;
        }
    }

    // Outer bounds in screen coordinates
    private int x;
    private int y;
    private int width = 262;
    private int height = 122;

    // Derived layout rectangles
    private int stripLeft, stripTop, stripRight, stripBottom;
    private int sceneLeft, sceneTop, sceneRight, sceneBottom;
    private int statusLeft, statusTop, statusRight, statusBottom;
    private int gutterDividerX;
    private int controlX, controlStartY, controlPitch;
    private float sceneCenterX, trackOriginY;
    private float sceneScale = 12f;
    private float stripScale = 2f;
    private float maxWidth = 5f, maxHeight = 6f, maxLength = 19f;
    private float visibleRadius = 40f;

    // Loaded models & leased GPU previews
    private List<CarriageFlowAssets.Model> sourceModels = List.of();
    private final List<CarriageFlowAssets.Model> activeModels = new ArrayList<>();
    private final List<CrhBlueprintFlowAdapter.CarriagePlacementMetrics> activeMetrics = new ArrayList<>();
    private final List<CrhBlueprintFlowAdapter.PreviewLease> leases = new ArrayList<>();
    private @Nullable CarriageFlowLayout layout;
    private int acquiredCacheEpoch = -1;
    private int acquiredResourceGen = -1;

    // Navigation & animation state
    private long selected;
    private double position, targetPosition;
    private double lastFrame = now(), lastInput = -100.0;
    private final CarriageFlowMotion motion = new CarriageFlowMotion();
    private float neighborVisibility = 0.25f;

    private long phase;
    private double yaw = FRONT_YAW, fromYaw = FRONT_YAW, targetYaw = FRONT_YAW, viewStarted;
    private float shell = 1f, fromShell = 1f, targetShell = 1f;
    private double currentFocusZ;

    private double panZ, panTarget, panVelocity, lastPanInputTime;
    private double panDragStartX, panDragStartY, panDragStartPosition, panDirectionY;
    private int panScreenDirection;
    private boolean panDraggedRight, manualPan;
    private @Nullable CarriageFlowMotion settlingPan;
    private long previousFocus;
    private double focusStarted = Double.NEGATIVE_INFINITY;
    private boolean draggingPan, panSnapPending, panSnapCaptured;

    // Gesture & hover state
    private @Nullable CarriagePress carriagePress;
    private @Nullable StripPress stripPress;
    private boolean draggingStrip;
    private long stripSelection;
    private final List<StripEntry> stripEntries = new ArrayList<>();
    private @Nullable Matrix4f selectedTransform;
    private @Nullable CarriageFlowPreview.Hit hovered;
    private @Nullable Matrix4f hoveredTransform;

    // Callbacks & empty-state label
    private @Nullable BlockClickListener onBlockClicked;
    private @Nullable BiConsumer<BlockState, Boolean> onBlockPicked;
    private Component emptyMessage = Component.translatable("gui.hexie.mcintosh128k.no_pack_selected");

    public EmbeddedCarriageFlowWidget() {
        recomputeGeometry();
    }

    public EmbeddedCarriageFlowWidget(int x, int y, int width, int height) {
        setBounds(x, y, width, height);
    }

    /** Updates the widget's screen-space viewport bounds. */
    public void setBounds(int x, int y, int width, int height) {
        this.x = x;
        this.y = y;
        this.width = Math.max(64, width);
        this.height = Math.max(64, height);
        recomputeGeometry();
    }

    public int getX() { return x; }
    public int getY() { return y; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }

    /**
     * Registers a callback invoked on clean left-click of a hovered 3D carriage block, supplying
     * the clicked block state, its resolved selectable variant stacks, and screen click coordinates
     * (used to anchor a floating variant picker popup). When set, takes precedence over
     * {@link #setOnBlockPicked}.
     */
    public void setOnBlockClicked(@Nullable BlockClickListener listener) {
        this.onBlockClicked = listener;
    }

    /**
     * Registers a legacy direct-pick callback invoked when the user left-clicks (without dragging)
     * a hovered block in the 3D carriage view and no {@link #setOnBlockClicked} listener is set.
     * The {@code Boolean} argument is {@code true} when Shift is held.
     */
    public void setOnBlockPicked(@Nullable BiConsumer<BlockState, Boolean> listener) {
        this.onBlockPicked = listener;
    }

    /** Sets the placeholder message shown when no blueprint models are loaded. */
    public void setEmptyMessage(@Nullable Component message) {
        this.emptyMessage = message != null
                ? message
                : Component.translatable("gui.hexie.mcintosh128k.no_pack_selected");
    }

    /**
     * Replaces the displayed models, acquiring cached or owned GPU previews via
     * {@link CrhBlueprintFlowAdapter} and resetting camera/navigation smoothly.
     */
    public void setModels(@Nullable List<CarriageFlowAssets.Model> models) {
        releaseLeases();
        if (models == null || models.isEmpty()) {
            sourceModels = List.of();
            activeModels.clear();
            activeMetrics.clear();
            layout = null;
            resetNavigationState();
            recomputeGeometry();
            return;
        }
        sourceModels = List.copyOf(models);
        rebuildLeases();
        resetNavigationForLoadedModels();
        recomputeGeometry();
    }

    /** Convenience method: decodes and displays a single {@code .crh} blueprint file. */
    public void loadFile(@Nullable Path crhFile) {
        if (crhFile == null) {
            clearModels();
            return;
        }
        try {
            List<CarriageFlowAssets.Model> models = CrhBlueprintFlowAdapter.loadFile(crhFile);
            setModels(models);
        } catch (IOException | RuntimeException ex) {
            HexieNeoForgeMod.LOGGER.warn("Failed to load .crh file into EmbeddedCarriageFlowWidget: {}", crhFile, ex);
            clearModels();
        }
    }

    /** Convenience method: loads and displays multiple {@code .crh} files (e.g. "All Blueprints"). */
    public void loadFiles(@Nullable Collection<Path> crhFiles) {
        if (crhFiles == null || crhFiles.isEmpty()) {
            clearModels();
            return;
        }
        setModels(CrhBlueprintFlowAdapter.loadFiles(crhFiles));
    }

    /** Convenience method: scans and displays every {@code .crh} file inside {@code directory}. */
    public void loadDirectory(@Nullable Path directory) {
        if (directory == null) {
            clearModels();
            return;
        }
        setModels(CrhBlueprintFlowAdapter.loadDirectory(directory));
    }

    /** Clears all displayed models and releases any active preview leases cleanly. */
    public void clearModels() {
        setModels(List.of());
    }

    /** Returns the currently hovered block state in the 3D scene, or {@code null}. */
    public @Nullable BlockState hoveredBlockState() {
        return hovered != null ? hovered.cell().state() : null;
    }

    /** Returns the number of active carriages currently loaded in the flow. */
    public int modelCount() {
        return activeModels.size();
    }

    /** Returns the 0-based index of the currently selected carriage, or {@code -1} if empty. */
    public int selectedIndex() {
        if (layout == null || activeModels.isEmpty()) {
            return -1;
        }
        return clampModelIndex(selected);
    }

    /** Returns the currently selected carriage model, or {@code null} if empty. */
    public @Nullable CarriageFlowAssets.Model selectedModel() {
        int idx = selectedIndex();
        return idx >= 0 && idx < activeModels.size() ? activeModels.get(idx) : null;
    }

    /** Returns {@code true} if {@code (mouseX, mouseY)} falls within this widget's outer bounds. */
    public boolean contains(double mouseX, double mouseY) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    /**
     * Returns {@code true} when {@code (mouseX, mouseY)} lies inside the interactive CarriageFlow
     * strip or 3D viewport area, strictly excluding the right-side control gutter and bottom status bar.
     */
    public boolean isOverCarriageFlowArea(double mouseX, double mouseY) {
        if (overStrip(mouseX, mouseY)) {
            return true;
        }
        return mouseX >= sceneLeft && mouseX < sceneRight
                && mouseY >= stripTop && mouseY < sceneBottom;
    }

    /**
     * Releases all active preview leases. Shared cached previews remain warm in
     * {@link CrhBlueprintFlowAdapter}'s LRU cache; any uncached or evicted previews dispose immediately.
     */
    @Override
    public void close() {
        releaseLeases();
        hovered = null;
        selectedTransform = null;
        carriagePress = null;
        stripPress = null;
        draggingStrip = false;
        draggingPan = false;
        panSnapPending = false;
        panSnapCaptured = false;
    }

    // -------------------------------------------------------------------------
    // Rendering
    // -------------------------------------------------------------------------

    public void render(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        ensurePreviewsCurrent();
        animate();

        // Texture-backed Mac OS 7 frame, top strip, right control gutter, and bottom status bar
        blitNineSlice(gui, x, y, width, height,
                FLOW_FRAME_U, FLOW_FRAME_V, FLOW_FRAME_W, FLOW_FRAME_H, 3, 3);
        blitNineSlice(gui, stripLeft, stripTop, stripRight - stripLeft, (stripBottom - stripTop) + 1,
                FLOW_STRIP_U, FLOW_STRIP_V, FLOW_STRIP_W, FLOW_STRIP_H, 2, 2);
        blitNineSlice(gui, statusLeft, statusTop - 1, statusRight - statusLeft, (statusBottom - statusTop) + 1,
                FLOW_STATUS_U, FLOW_STATUS_V, FLOW_STATUS_W, FLOW_STATUS_H, 2, 2);
        blitNineSlice(gui, gutterDividerX, sceneTop, (x + width - 1) - gutterDividerX, sceneBottom - sceneTop,
                FLOW_GUTTER_U, FLOW_GUTTER_V, FLOW_GUTTER_W, FLOW_GUTTER_H, 2, 2);

        hovered = null;
        hoveredTransform = null;
        selectedTransform = null;
        stripEntries.clear();

        if (layout == null || activeModels.isEmpty() || leases.isEmpty()) {
            renderEmptyState(gui, font);
            renderControls(gui, mouseX, mouseY);
            renderStatusBar(gui, font, mouseX, mouseY);
            return;
        }

        long previewIndex = draggingStrip ? clampIndex(stripSelection) : clampIndex(selected);
        int previewModelIdx = clampModelIndex(previewIndex);

        // 1. Top miniature horizontal carriage strip
        renderTopStrip(gui, previewIndex, previewModelIdx);

        // 2. Main 3D CarriageFlow scene
        renderMainScene(gui, mouseX, mouseY, previewIndex, previewModelIdx);

        // 3. Right-side Mac OS 7 control buttons
        renderControls(gui, mouseX, mouseY);

        // 4. Bottom status/info bar
        renderStatusBar(gui, font, mouseX, mouseY);
    }

    private void renderEmptyState(GuiGraphics gui, Font font) {
        String msg = emptyMessage.getString();
        if (msg.isEmpty()) {
            return;
        }
        int availW = Math.max(16, (sceneRight - sceneLeft) - 12);
        String trimmed = font.plainSubstrByWidth(msg, availW);
        int tx = sceneLeft + ((sceneRight - sceneLeft) - font.width(trimmed)) / 2;
        int ty = sceneTop + ((sceneBottom - sceneTop) - 7) / 2;
        gui.drawString(font, trimmed, tx, ty, COL_MUTED_INK, false);
    }

    private void renderTopStrip(GuiGraphics gui, long previewIndex, int previewModelIdx) {
        if (stripRight <= stripLeft || stripBottom <= stripTop) {
            return;
        }
        int stripW = stripRight - stripLeft;
        float stripCenterX = (stripLeft + stripRight) / 2.0f;
        // Reserve the bottom FLOW_MARKER_H band for the amber focus triangle so it never covers rails or carriage bodies.
        float stripBaselineY = Math.max(stripTop + 2f, stripBottom - FLOW_MARKER_H);

        gui.flush();
        gui.enableScissor(stripLeft, stripTop, stripRight, stripBottom);
        try {
            Matrix4f sideTrack = new Matrix4f(gui.pose().last().pose())
                    .translate(stripCenterX, stripBaselineY, 200f)
                    .scale(stripScale, -stripScale, stripScale)
                    .rotateY((float) (Math.PI / 2.0));
            int railCopies = Math.max(1, (int) Math.ceil(stripW / (256.0f * stripScale)));
            leases.get(previewModelIdx).preview().renderRails(sideTrack, railCopies);

            double stripRadius = (stripW / 2.0) / stripScale + maxLength / 2.0;
            long stripFirst = Math.max(0L, layout.floorIndex(position - stripRadius));
            long stripLast = Math.min(activeModels.size() - 1L, layout.floorIndex(position + stripRadius) + 1L);
            for (long index = stripFirst; index <= stripLast; index++) {
                int mIdx = clampModelIndex(index);
                CrhBlueprintFlowAdapter.CarriagePlacementMetrics m = metricsAt(mIdx);
                double cx = stripCenterX + (layout.center(index) - position) * stripScale;
                double half = m.visualLength() * stripScale / 2.0;
                if (cx + half < stripLeft || cx - half > stripRight) {
                    continue;
                }
                Matrix4f pose = new Matrix4f(gui.pose().last().pose())
                        .translate((float) cx, stripBaselineY, 200f)
                        .scale(stripScale, -stripScale, stripScale)
                        .rotateY((float) (Math.PI / 2.0))
                        .translate((float) -m.alignX(), (float) m.alignY(), (float) -m.alignZ());
                leases.get(mIdx).preview().render(pose, 1f, 1f);
                stripEntries.add(new StripEntry(index, cx - half, cx + half));
            }

            // Texture-backed amber focus indicator triangle pointing cleanly up to the rail underside
            int markerX = Math.round(stripCenterX);
            if (draggingStrip) {
                markerX += (int) Math.round((layout.center(previewIndex) - position) * stripScale);
            }
            markerX = Mth.clamp(markerX, stripLeft + FLOW_MARKER_W / 2, stripRight - (FLOW_MARKER_W + 1) / 2);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            gui.blit(WIDGETS_TEX,
                    markerX - FLOW_MARKER_W / 2, stripBottom - FLOW_MARKER_H,
                    FLOW_MARKER_U, FLOW_MARKER_V, FLOW_MARKER_W, FLOW_MARKER_H,
                    WIDGETS_TEX_W, WIDGETS_TEX_H);
            gui.flush();
        } finally {
            gui.disableScissor();
        }
    }

    private void renderMainScene(GuiGraphics gui, int mouseX, int mouseY, long previewIndex, int previewModelIdx) {
        if (sceneRight <= sceneLeft || sceneBottom <= sceneTop) {
            return;
        }
        gui.flush();
        gui.enableScissor(sceneLeft, sceneTop, sceneRight, sceneBottom);
        try {
            double effectiveFocusZ = currentFocusZ + panZ;
            Matrix4f camera = new Matrix4f(gui.pose().last().pose()).mul(localCamera(panZ));
            int railCopies = Math.max(1, (int) Math.ceil(visibleRadius / 64.0f));
            leases.get(previewModelIdx).preview().renderRails(camera, railCopies);

            double sceneCenter = position + effectiveFocusZ + panZ;
            long first = Math.max(0L, layout.floorIndex(sceneCenter - visibleRadius - maxLength / 2.0));
            long last = Math.min(activeModels.size() - 1L, layout.floorIndex(sceneCenter + visibleRadius + maxLength / 2.0) + 1L);
            float focusBlend = draggingStrip
                    ? 1f
                    : (float) CarriageFlowLayout.ease((lastFrame - focusStarted) / FOCUS_FADE_SECONDS);

            boolean allowPick = !draggingPan
                    && stripPress == null
                    && mouseX >= sceneLeft && mouseX < sceneRight
                    && mouseY >= sceneTop && mouseY < sceneBottom
                    && Math.abs(position - targetPosition) < 0.02
                    && (shell > 0.995f || shell < 0.005f);

            for (long index = first; index <= last; index++) {
                int mIdx = clampModelIndex(index);
                CrhBlueprintFlowAdapter.CarriagePlacementMetrics m = metricsAt(mIdx);
                Matrix4f transform = new Matrix4f(camera).translate(
                        (float) -m.alignX(),
                        (float) m.alignY(),
                        (float) (layout.center(index) - position - m.alignZ()));
                boolean focused = index == previewIndex;
                if (focused) {
                    selectedTransform = new Matrix4f(transform);
                }
                float emphasis = focused ? focusBlend : (index == previousFocus ? 1f - focusBlend : 0f);
                leases.get(mIdx).preview().render(
                        transform,
                        Mth.lerp(emphasis, neighborVisibility, 1f),
                        Mth.lerp(emphasis, 1f, shell));
                if (focused && allowPick) {
                    hovered = leases.get(mIdx).preview().pick(transform, mouseX, mouseY, shell > 0.5f);
                    hoveredTransform = transform;
                }
            }
            if (hovered != null && hoveredTransform != null) {
                drawOutline(hoveredTransform, hovered.outline());
            }
            gui.flush();
        } finally {
            gui.disableScissor();
        }
    }

    private void renderControls(GuiGraphics gui, int mouseX, int mouseY) {
        boolean enabled = layout != null && !activeModels.isEmpty();
        boolean shellClosed = targetShell > 0.5f;
        int hoveredControl = controlAt(mouseX, mouseY);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        for (int i = 0; i < CONTROL_COUNT; i++) {
            int bx = controlX;
            int by = controlStartY + i * controlPitch;
            if (by + CONTROL_SIZE > sceneBottom) {
                break;
            }
            boolean hover = enabled && hoveredControl == i;
            int u = controlSpriteU(i, shellClosed);
            int v = controlSpriteV(enabled, hover);
            gui.blit(WIDGETS_TEX, bx, by, u, v, CONTROL_SIZE, CONTROL_SIZE, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }
    }

    private void renderStatusBar(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        if (statusBottom <= statusTop || statusRight <= statusLeft) {
            return;
        }
        int ty = statusTop + Math.max(1, (STATUS_H - 7) / 2);
        int cursorX = statusLeft + 4;
        int rightEdge = statusRight - 4;

        if (layout == null || activeModels.isEmpty()) {
            String emptyCount = "0/0";
            gui.drawString(font, emptyCount, cursorX, ty, COL_MUTED_INK, false);
            return;
        }

        long idx = draggingStrip ? clampIndex(stripSelection) : clampIndex(selected);
        int displayNum = clampModelIndex(idx) + 1;
        String indexBadge = displayNum + "/" + activeModels.size();
        gui.drawString(font, indexBadge, cursorX, ty, COL_INK, false);
        cursorX += font.width(indexBadge) + 5;

        // Texture-backed vertical hairline divider after index badge
        int divH = Math.max(1, (statusBottom - statusTop) - 4);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.blit(WIDGETS_TEX, cursorX - 3, statusTop + 2, 1, divH,
                DIVIDER_V_U, DIVIDER_V_V, DIVIDER_V_W, DIVIDER_V_H, WIDGETS_TEX_W, WIDGETS_TEX_H);

        int remainingW = Math.max(8, rightEdge - cursorX);
        if (hovered != null) {
            String blockName = hovered.cell().state().getBlock().getName().getString();
            String hint = Component.translatable("gui.hexie.mcintosh128k.pick_block_hint").getString();
            String shortHint = font.width(hint) <= remainingW / 2 ? hint : "";
            if (!shortHint.isEmpty() && font.width(blockName) + font.width(shortHint) + 8 <= remainingW) {
                gui.drawString(font, blockName, cursorX, ty, COL_INK, false);
                gui.drawString(font, shortHint, rightEdge - font.width(shortHint), ty, COL_MUTED_INK, false);
            } else {
                String trimmed = font.plainSubstrByWidth(blockName, remainingW);
                gui.drawString(font, trimmed, cursorX, ty, COL_INK, false);
            }
            return;
        }

        CarriageFlowAssets.Model current = activeModels.get(clampModelIndex(idx));
        String titleStr = current.title() != null ? current.title().getString() : "";
        String hintStr = Component.translatable("gui.hexie.mcintosh128k.pick_block_hint").getString();
        if (!titleStr.isEmpty()) {
            int hintW = font.width(hintStr);
            if (!hintStr.isEmpty() && font.width(titleStr) + hintW + 8 <= remainingW) {
                gui.drawString(font, titleStr, cursorX, ty, COL_INK, false);
                gui.drawString(font, hintStr, rightEdge - hintW, ty, COL_MUTED_INK, false);
            } else {
                gui.drawString(font, font.plainSubstrByWidth(titleStr, remainingW), cursorX, ty, COL_INK, false);
            }
        } else if (!hintStr.isEmpty()) {
            gui.drawString(font, font.plainSubstrByWidth(hintStr, remainingW), cursorX, ty, COL_MUTED_INK, false);
        }
    }

    static int controlSpriteU(int controlIndex, boolean shellClosed) {
        return switch (controlIndex) {
            case 0 -> shellClosed ? 0 : CTRL_COL_PITCH;
            case 1 -> 2 * CTRL_COL_PITCH;
            case 2 -> 3 * CTRL_COL_PITCH;
            case 3 -> 4 * CTRL_COL_PITCH;
            default -> 5 * CTRL_COL_PITCH;
        };
    }

    static int controlSpriteV(boolean enabled, boolean hovered) {
        if (!enabled) {
            return CTRL_ROW_DISABLED_V;
        }
        return hovered ? CTRL_ROW_HOVER_V : CTRL_ROW_NORMAL_V;
    }

    private static void blitNineSlice(GuiGraphics gui, int dstX, int dstY, int dstW, int dstH,
                                      int u, int v, int srcW, int srcH, int borderX, int borderY) {
        if (dstW <= 0 || dstH <= 0) {
            return;
        }
        int bx = Math.min(borderX, Math.min(dstW / 2, srcW / 2));
        int by = Math.min(borderY, Math.min(dstH / 2, srcH / 2));
        int dstMidW = dstW - bx * 2;
        int dstMidH = dstH - by * 2;
        int srcMidW = srcW - bx * 2;
        int srcMidH = srcH - by * 2;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();

        if (bx > 0 && by > 0) {
            gui.blit(WIDGETS_TEX, dstX, dstY, u, v, bx, by, WIDGETS_TEX_W, WIDGETS_TEX_H);
            gui.blit(WIDGETS_TEX, dstX + dstW - bx, dstY, u + srcW - bx, v, bx, by, WIDGETS_TEX_W, WIDGETS_TEX_H);
            gui.blit(WIDGETS_TEX, dstX, dstY + dstH - by, u, v + srcH - by, bx, by, WIDGETS_TEX_W, WIDGETS_TEX_H);
            gui.blit(WIDGETS_TEX, dstX + dstW - bx, dstY + dstH - by, u + srcW - bx, v + srcH - by, bx, by, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }
        if (dstMidW > 0 && by > 0) {
            gui.blit(WIDGETS_TEX, dstX + bx, dstY, dstMidW, by, u + bx, v, srcMidW, by, WIDGETS_TEX_W, WIDGETS_TEX_H);
            gui.blit(WIDGETS_TEX, dstX + bx, dstY + dstH - by, dstMidW, by, u + bx, v + srcH - by, srcMidW, by, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }
        if (bx > 0 && dstMidH > 0) {
            gui.blit(WIDGETS_TEX, dstX, dstY + by, bx, dstMidH, u, v + by, bx, srcMidH, WIDGETS_TEX_W, WIDGETS_TEX_H);
            gui.blit(WIDGETS_TEX, dstX + dstW - bx, dstY + by, bx, dstMidH, u + srcW - bx, v + by, bx, srcMidH, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }
        if (dstMidW > 0 && dstMidH > 0) {
            gui.blit(WIDGETS_TEX, dstX + bx, dstY + by, dstMidW, dstMidH, u + bx, v + by, srcMidW, srcMidH, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }
    }

    private static void drawOutline(Matrix4f matrix, VoxelShape shape) {
        try (ByteBufferBuilder memory = new ByteBufferBuilder(2048)) {
            BufferBuilder lines = new BufferBuilder(memory, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            shape.forAllEdges((x1, y1, z1, x2, y2, z2) -> {
                lines.addVertex(matrix, (float) x1, (float) y1, (float) z1).setColor(COL_OUTLINE_GOLD);
                lines.addVertex(matrix, (float) x2, (float) y2, (float) z2).setColor(COL_OUTLINE_GOLD);
            });
            RenderSystem.disableDepthTest();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            BufferUploader.drawWithShader(lines.buildOrThrow());
        }
    }

    // -------------------------------------------------------------------------
    // Input Handling
    // -------------------------------------------------------------------------

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            panSnapCaptured = false;
        }
        int control = controlAt(mouseX, mouseY);
        if (control >= 0) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && layout != null) {
                activateControl(control);
            }
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && layout != null && overStrip(mouseX, mouseY)) {
            StripEntry clicked = null;
            for (StripEntry entry : stripEntries) {
                if (mouseX >= entry.left() && mouseX <= entry.right()) {
                    clicked = entry;
                    break;
                }
            }
            double center = layout.center(selected);
            double spacing = activeModels.size() > 1
                    ? Math.min(
                            selected > 0 ? center - layout.center(selected - 1) : Double.POSITIVE_INFINITY,
                            selected < activeModels.size() - 1 ? layout.center(selected + 1) - center : Double.POSITIVE_INFINITY)
                    : metricsAt(0).visualLength();
            double clickSlopX = Math.min(STRIP_CLICK_SLOP, spacing * stripScale / 2.0);
            panSnapPending = false;
            carriagePress = null;
            animate();
            holdPan();
            manualPan = false;
            stripPress = new StripPress(mouseX, mouseY, position, clickSlopX, clicked);
            stripSelection = selected;
            draggingStrip = false;
            draggingPan = false;
            hovered = null;
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && layout != null && overScene(mouseX, mouseY)) {
            panSnapPending = false;
            double pressedAt = now();
            if (hovered != null) {
                animate();
                holdPan();
                carriagePress = new CarriagePress(mouseX, mouseY, pressedAt, selected, hovered);
            } else {
                carriagePress = null;
                startPan(mouseX, mouseY, pressedAt);
            }
            return true;
        }
        return false;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return false;
        }
        if (panSnapCaptured) {
            return true;
        }
        if (layout == null) {
            return false;
        }
        if (stripPress != null) {
            dragStrip(mouseX, mouseY);
            return true;
        }
        if (carriagePress != null) {
            double dx = mouseX - carriagePress.mouseX();
            double dy = mouseY - carriagePress.mouseY();
            if (!draggingPan) {
                if (Math.abs(dx) <= PAN_DRAG_SLOP && Math.abs(dy) <= PAN_DRAG_SLOP) {
                    return true;
                }
                startPan(carriagePress.mouseX(), carriagePress.mouseY(), carriagePress.pressedAt());
            }
            updatePanDrag(mouseX, mouseY);
            return true;
        }
        if (!draggingPan) {
            return false;
        }
        updatePanDrag(mouseX, mouseY);
        return true;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return false;
        }
        if (panSnapCaptured) {
            panSnapCaptured = false;
            return true;
        }
        if (stripPress != null) {
            if (draggingStrip) {
                select(stripSelection);
            } else if (stripPress.entry() != null && overStrip(mouseX, mouseY) && stripPress.withinClickSlop(mouseX, mouseY)) {
                select(stripPress.entry().index());
            }
            stripPress = null;
            draggingStrip = false;
            return true;
        }
        if (carriagePress != null) {
            CarriagePress press = carriagePress;
            carriagePress = null;
            if (draggingPan) {
                draggingPan = false;
                panSnapPending = true;
            } else if (Math.abs(mouseX - press.mouseX()) <= PAN_DRAG_SLOP
                    && Math.abs(mouseY - press.mouseY()) <= PAN_DRAG_SLOP) {
                playUiClick();
                CarriageFlowAssets.Cell hitCell = press.hit().cell();
                BlockState hitState = hitCell.state();
                if (onBlockClicked != null) {
                    List<ItemStack> variants = CrhBlueprintFlowAdapter.resolveBlockVariants(hitCell);
                    onBlockClicked.onBlockClicked(
                            hitState, variants, (int) Math.round(mouseX), (int) Math.round(mouseY));
                } else if (onBlockPicked != null) {
                    onBlockPicked.accept(hitState, Screen.hasShiftDown());
                }
            }
            return true;
        }
        if (!draggingPan) {
            return false;
        }
        draggingPan = false;
        panSnapPending = true;
        return true;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (stripPress != null) {
            return true;
        }
        if (layout == null || activeModels.isEmpty()) {
            return false;
        }
        double delta = scrollY != 0.0 ? scrollY : scrollX;
        if (delta == 0.0) {
            return false;
        }
        int step = delta > 0.0 ? -1 : 1;
        if (overStrip(mouseX, mouseY)) {
            select(selected + step);
            return true;
        }
        if (overScene(mouseX, mouseY)) {
            if (overCarriage(mouseX, mouseY)) {
                orbitBy(step);
            } else {
                panSnapPending = false;
                panVelocity = 0.0;
                panTarget = clampPan(panTarget + step * 0.5);
            }
            return true;
        }
        return false;
    }

    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (layout == null || activeModels.isEmpty()) {
            return false;
        }
        if (keyCode == GLFW.GLFW_KEY_LEFT || keyCode == GLFW.GLFW_KEY_RIGHT) {
            if (stripPress == null) {
                select(selected + (keyCode == GLFW.GLFW_KEY_LEFT ? -1 : 1));
            }
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_SPACE) {
            toggleShell();
            playUiClick();
            return true;
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // Navigation, Animation & Viewport-Parameterized Camera Math
    // -------------------------------------------------------------------------

    private void animate() {
        double time = now();
        double elapsed = Math.min(0.1, Math.max(0.0, time - lastFrame));
        lastFrame = time;
        if (stripPress == null) {
            double previousPosition = position;
            motion.advance(elapsed);
            position = motion.position();
            if (manualPan) {
                double shift = previousPosition - position;
                panZ += shift;
                panTarget += shift;
            }
        }
        double t = CarriageFlowLayout.ease((time - viewStarted) / 0.8);
        yaw = fromYaw + (targetYaw - fromYaw) * t;
        shell = (float) (fromShell + (targetShell - fromShell) * t);

        double desiredFocusZ = targetFocusZFor(selected);
        currentFocusZ += (desiredFocusZ - currentFocusZ) * (1.0 - Math.exp(-elapsed * 10.0));
        if (Math.abs(desiredFocusZ - currentFocusZ) < 0.0005) {
            currentFocusZ = desiredFocusZ;
        }

        if (settlingPan != null) {
            settlingPan.target(panTarget);
            settlingPan.advance(elapsed);
            panZ = settlingPan.position();
            if (panZ == panTarget && settlingPan.velocity() == 0.0) {
                settlingPan = null;
            }
        } else if (panSnapPending && Math.abs(panVelocity) >= PAN_STOP_SPEED) {
            double decay = Math.exp(-PAN_INERTIA_DAMPING * elapsed);
            double requested = panZ + panVelocity * (1.0 - decay) / PAN_INERTIA_DAMPING;
            panVelocity *= decay;
            if (Math.abs(panVelocity) < PAN_STOP_SPEED) {
                panVelocity = 0.0;
            }
            movePan(requested);
        } else if (!draggingPan) {
            panVelocity = 0.0;
            panZ += (panTarget - panZ) * (1.0 - Math.exp(-elapsed * 12.0));
            if (Math.abs(panTarget - panZ) < 0.0001) {
                panZ = panTarget;
            }
        }
        if (panSnapPending && !draggingPan && panVelocity == 0.0) {
            panSnapPending = false;
        }
        boolean scrolling = draggingStrip || time - lastInput < 0.16;
        float opacity = scrolling ? 1f : 0.25f + 0.75f * (float) Math.min(1.0, Math.abs(motion.velocity()) / 12.0);
        neighborVisibility += (opacity - neighborVisibility) * (float) (1.0 - Math.exp(-elapsed * 12.0));
    }

    private void select(long index) {
        if (layout == null || activeModels.isEmpty()) {
            return;
        }
        long clamped = clampIndex(index);
        panSnapPending = false;
        carriagePress = null;
        animate();
        draggingPan = false;
        focusCarriage(clamped);
    }

    private void focusCarriage(long index) {
        long clamped = clampIndex(index);
        if (clamped != selected) {
            manualPan = false;
            previousFocus = selected;
            focusStarted = draggingStrip ? Double.NEGATIVE_INFINITY : lastFrame;
            if (settlingPan == null && (panZ != 0.0 || panVelocity != 0.0)) {
                settlingPan = new CarriageFlowMotion();
                settlingPan.restore(panZ, panVelocity, 0.0);
            }
            panTarget = 0.0;
            selected = clamped;
        }
        panVelocity = 0.0;
        targetPosition = layout.center(selected);
        motion.target(targetPosition);
        lastInput = now();
        selectedTransform = null;
        hovered = null;
    }

    private void toggleShell() {
        panSnapPending = false;
        animate();
        fromYaw = yaw;
        fromShell = shell;
        panVelocity = 0.0;
        targetShell = targetShell > 0.5f ? 0f : 1f;
        targetYaw = FRONT_YAW + phase * 90.0;
        viewStarted = now();
        hovered = null;
    }

    private void orbitBy(int delta) {
        panSnapPending = false;
        animate();
        fromYaw = yaw;
        fromShell = shell;
        panVelocity = 0.0;
        phase += delta < 0 ? -1 : 1;
        targetYaw = FRONT_YAW + phase * 90.0;
        viewStarted = now();
        hovered = null;
    }

    private void activateControl(int control) {
        if (layout == null || activeModels.isEmpty()) {
            return;
        }
        animate();
        if (control >= 3) {
            double screenX = localCamera(0.0).transformDirection(new Vector3f(0f, 0f, -1f)).x;
            if (Math.abs(screenX) < 0.0001) {
                screenX = -Math.sin(Math.toRadians(targetYaw));
            }
            double step = (control == 3 ? -1.0 : 1.0) * (screenX >= 0.0 ? 1.0 : -1.0);
            if ((panTarget - panZ) * step < 0.0) {
                panTarget = panZ;
            }
            panTarget = clampPan(panTarget + step);
        } else if (control == 0) {
            fromYaw = yaw;
            fromShell = shell;
            targetShell = targetShell > 0.5f ? 0f : 1f;
            targetYaw = FRONT_YAW + phase * 90.0;
            viewStarted = now();
        } else {
            fromYaw = yaw;
            fromShell = shell;
            phase += control == 1 ? -1 : 1;
            targetYaw = FRONT_YAW + phase * 90.0;
            viewStarted = now();
        }
        hovered = null;
        playUiClick();
    }

    private void dragStrip(double mx, double my) {
        if (stripPress == null || layout == null || activeModels.isEmpty()) {
            return;
        }
        if (!draggingStrip && stripPress.withinClickSlop(mx, my)) {
            return;
        }
        draggingStrip = true;
        double minPos = layout.center(0);
        double maxPos = layout.center(activeModels.size() - 1L);
        double nextPosition = Mth.clamp(stripPress.position() - (mx - stripPress.mouseX()) / stripScale, minPos, maxPos);
        if (nextPosition != position) {
            position = nextPosition;
            stripSelection = clampIndex(layout.selectDuringDrag(stripSelection, position));
            motion.restore(position, 0.0, targetPosition);
        }
        hovered = null;
    }

    private void holdPan() {
        settlingPan = null;
        panTarget = panZ;
        panVelocity = 0.0;
    }

    private void startPan(double mx, double my, double startedAt) {
        panSnapPending = false;
        animate();
        holdPan();
        panDragStartX = mx;
        panDragStartY = panDirectionY = my;
        panScreenDirection = 0;
        panDraggedRight = false;
        panDragStartPosition = position + panZ;
        manualPan = true;
        lastPanInputTime = startedAt;
        draggingPan = true;
    }

    private void updatePanDrag(double mx, double my) {
        animate();
        double dy = my - panDirectionY;
        panDraggedRight = mx - panDragStartX > PAN_DRAG_SLOP;
        if (Math.abs(dy) >= 1.0 || (panScreenDirection == 0 && dy != 0.0)) {
            panScreenDirection = dy < 0.0 ? -1 : 1;
            panDirectionY = my;
        }
        Vector3f direction = localCamera(0.0).transformDirection(new Vector3f(0f, 0f, -1f));
        double lengthSq = (double) direction.x * direction.x + (double) direction.y * direction.y;
        double delta = lengthSq > 1e-8
                ? ((mx - panDragStartX) * direction.x + (my - panDragStartY) * direction.y) / lengthSq
                : 0.0;
        double requested = panDragStartPosition + delta - position;
        double time = now();
        double elapsed = time - lastPanInputTime;
        if (elapsed > 1e-4) {
            double sampledVelocity = Math.clamp((requested - panZ) / elapsed, -PAN_MAX_SPEED, PAN_MAX_SPEED);
            panVelocity += (sampledVelocity - panVelocity) * (1.0 - Math.exp(-elapsed * 18.0));
        }
        lastPanInputTime = time;
        hovered = null;
        movePan(requested);
    }

    private void movePan(double requested) {
        if (layout == null || activeModels.isEmpty() || requested == panZ) {
            return;
        }
        int direction = requested < panZ ? -1 : 1;
        long neighborIndex = selected + direction;
        if (neighborIndex < 0L || neighborIndex >= activeModels.size()) {
            double clamped = clampPan(requested);
            panZ = panTarget = clamped;
            if (clamped == requested) {
                return;
            }
            panVelocity = 0.0;
            return;
        }
        double threshold = panSnapPosition(direction) - position;
        if (direction * (requested - threshold) < 0.0) {
            panZ = panTarget = requested;
            return;
        }
        panZ = Math.clamp(threshold, Math.min(panZ, requested), Math.max(panZ, requested));
        if (draggingPan) {
            draggingPan = false;
            panSnapCaptured = true;
            carriagePress = null;
        }
        panSnapPending = false;
        focusCarriage(neighborIndex);
    }

    private double panSnapPosition(int direction) {
        if (panScreenDirection < 0) {
            if (direction < 0 && panDraggedRight && Math.abs(Math.IEEEremainder(yaw - FRONT_YAW, 360.0)) < 1e-4) {
                return halfVisiblePanPosition(direction);
            }
            double len = metricsAt(clampModelIndex(selected)).visualLength();
            return panDragStartPosition + direction * len;
        }
        if (panScreenDirection == 0) {
            double center = layout.center(selected);
            double midpoint = center + (layout.center(selected + direction) - center) / 2.0;
            double bound = position + clampPan(direction < 0 ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY);
            if (direction * (bound - midpoint) >= 0.0) {
                return midpoint;
            }
        }
        return halfVisiblePanPosition(direction);
    }

    private double halfVisiblePanPosition(int direction) {
        double center = layout.center(selected);
        long neighborIdx = clampIndex(selected + direction);
        double neighborCenter = layout.center(neighborIdx);
        CrhBlueprintFlowAdapter.CarriagePlacementMetrics neighborMetrics = metricsAt(clampModelIndex(neighborIdx));
        double pan = panForHalfVisibleInViewport(
                localCamera(0.0),
                (neighborMetrics.visualMinX() + neighborMetrics.visualMaxX()) * 0.5 - neighborMetrics.alignX(),
                (neighborMetrics.visualBottomY() + neighborMetrics.visualTopY()) * 0.5,
                neighborCenter - position,
                neighborMetrics.visualWidth(),
                neighborMetrics.visualHeight(),
                neighborMetrics.visualLength(),
                direction,
                sceneLeft, sceneRight, sceneTop, sceneBottom);
        if (Double.isFinite(pan)) {
            double visiblePos = position + pan;
            return direction < 0 ? Math.min(center, visiblePos) : Math.max(center, visiblePos);
        }
        return center + direction * Math.min(PAN_RESTRICTED_SNAP_DISTANCE, Math.abs(neighborCenter - center) / 2.0);
    }

    private Matrix4f localCamera(double pan) {
        return new Matrix4f()
                .translate(sceneCenterX, trackOriginY, 200f)
                .scale(sceneScale, -sceneScale, sceneScale)
                .rotateX((float) Math.toRadians(CAMERA_PITCH))
                .rotateY((float) Math.toRadians(yaw))
                .translate(0f, 0f, (float) -(currentFocusZ + pan));
    }

    private double clampPan(double requested) {
        if (layout == null || activeModels.isEmpty()) {
            return 0.0;
        }
        CrhBlueprintFlowAdapter.CarriagePlacementMetrics m = metricsAt(clampModelIndex(selected));
        Matrix4f camera = localCamera(0.0);
        float[] xs = {(float) (m.visualMinX() - m.alignX()), (float) (m.visualMaxX() - m.alignX())};
        float[] ys = {(float) (m.visualMinY() + m.alignY()), (float) (m.visualMaxY() + m.alignY())};
        float[] zs = {(float) (m.visualMinZ() - m.alignZ()), (float) (m.visualMaxZ() - m.alignZ())};
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        for (int ix = 0; ix < 2; ix++) {
            for (int iy = 0; iy < 2; iy++) {
                for (int iz = 0; iz < 2; iz++) {
                    Vector3f corner = camera.transformPosition(new Vector3f(xs[ix], ys[iy], zs[iz]));
                    minX = Math.min(minX, corner.x);
                    maxX = Math.max(maxX, corner.x);
                    minY = Math.min(minY, corner.y);
                    maxY = Math.max(maxY, corner.y);
                }
            }
        }
        Vector3f direction = camera.transformDirection(new Vector3f(0f, 0f, -1f));
        return clampPanToViewport(
                requested, minX, maxX, minY, maxY, direction.x, direction.y,
                sceneLeft, sceneRight, sceneTop, sceneBottom, sceneScale);
    }

    private boolean overCarriage(double mx, double my) {
        if (layout == null || selectedTransform == null || leases.isEmpty()) {
            return false;
        }
        return leases.get(clampModelIndex(selected)).preview()
                .pick(selectedTransform, mx, my, shell > 0.5f) != null;
    }

    private boolean overStrip(double mx, double my) {
        return mx >= stripLeft && mx < stripRight && my >= stripTop && my < stripBottom;
    }

    private boolean overScene(double mx, double my) {
        return mx >= sceneLeft && mx < sceneRight && my >= sceneTop && my < sceneBottom;
    }

    int controlAt(double mx, double my) {
        if (mx < controlX || mx >= controlX + CONTROL_SIZE || my < controlStartY || controlPitch <= 0) {
            return -1;
        }
        int index = (int) Math.floor((my - controlStartY) / controlPitch);
        if (index < 0 || index >= CONTROL_COUNT) {
            return -1;
        }
        int top = controlStartY + index * controlPitch;
        if (top + CONTROL_SIZE > sceneBottom) {
            return -1;
        }
        return my < top + CONTROL_SIZE ? index : -1;
    }

    // -------------------------------------------------------------------------
    // Geometry & Preview Lifecycle Helpers
    // -------------------------------------------------------------------------

    private void recomputeGeometry() {
        stripLeft = x + 1;
        stripTop = y + 1;
        stripRight = x + width - 1;
        stripBottom = Math.min(y + height - 2, stripTop + STRIP_H);

        statusLeft = x + 1;
        statusRight = x + width - 1;
        statusBottom = y + height - 1;
        statusTop = Math.max(stripBottom + 2, statusBottom - STATUS_H);

        sceneLeft = x + 1;
        sceneTop = stripBottom + 1;
        sceneBottom = statusTop - 1;
        gutterDividerX = Math.max(sceneLeft + 1, x + width - 1 - CONTROL_GUTTER_W);
        sceneRight = gutterDividerX;

        int sceneW = Math.max(1, sceneRight - sceneLeft);
        int sceneH = Math.max(1, sceneBottom - sceneTop);
        sceneCenterX = (sceneLeft + sceneRight) / 2.0f;
        trackOriginY = sceneTop + sceneH * 0.68f;

        controlX = gutterDividerX + 3;
        controlPitch = sceneH >= 78 ? 16 : Math.max(CONTROL_SIZE, (sceneH - CONTROL_SIZE) / 4);
        int totalControlH = controlPitch * (CONTROL_COUNT - 1) + CONTROL_SIZE;
        controlStartY = sceneTop + Math.max(0, (sceneH - totalControlH) / 2);

        float maxTopY = 6f;
        if (!activeMetrics.isEmpty()) {
            maxWidth = activeMetrics.stream().map(m -> (float) m.visualWidth()).max(Float::compare).orElse(5f);
            maxHeight = activeMetrics.stream().map(m -> (float) m.visualHeight()).max(Float::compare).orElse(6f);
            maxTopY = activeMetrics.stream().map(m -> (float) m.visualTopY()).max(Float::compare).orElse(6f);
            maxLength = activeMetrics.stream().map(m -> (float) m.visualLength()).max(Float::compare).orElse(19f);
        } else {
            maxWidth = 5f;
            maxHeight = 6f;
            maxLength = 19f;
        }
        sceneScale = computeSceneScale(sceneW, sceneH, maxWidth, Math.max(maxHeight, maxTopY));
        stripScale = computeStripScale(Math.max(1, stripBottom - stripTop), Math.max(maxHeight, maxTopY));
        visibleRadius = sceneW / sceneScale + maxWidth + maxTopY + maxLength * 0.5f;
    }

    private void ensurePreviewsCurrent() {
        if (sourceModels.isEmpty()) {
            return;
        }
        int currentEpoch = CrhBlueprintFlowAdapter.cacheEpoch();
        int currentGen = CarriageFlowClient.resourceGeneration;
        if (acquiredCacheEpoch != currentEpoch || acquiredResourceGen != currentGen || leases.isEmpty()) {
            long prevSelected = selected;
            rebuildLeases();
            recomputeGeometry();
            if (layout != null && !activeModels.isEmpty()) {
                selected = clampIndex(prevSelected);
                targetPosition = layout.center(selected);
                position = targetPosition;
                motion.restore(position, 0.0, targetPosition);
                currentFocusZ = targetFocusZFor(selected);
            }
        }
    }

    private void rebuildLeases() {
        releaseLeases();
        activeModels.clear();
        activeMetrics.clear();
        acquiredCacheEpoch = CrhBlueprintFlowAdapter.cacheEpoch();
        acquiredResourceGen = CarriageFlowClient.resourceGeneration;

        var geometry = new CarriageFlowPreview.PickGeometryPool();
        for (CarriageFlowAssets.Model model : sourceModels) {
            CrhBlueprintFlowAdapter.PreviewLease lease = CrhBlueprintFlowAdapter.acquirePreview(model, geometry);
            if (lease != null) {
                activeModels.add(model);
                activeMetrics.add(CrhBlueprintFlowAdapter.metricsFor(model));
                leases.add(lease);
            }
        }
        if (!activeModels.isEmpty()) {
            layout = new CarriageFlowLayout(
                    activeMetrics.stream().mapToDouble(CrhBlueprintFlowAdapter.CarriagePlacementMetrics::visualLength).toArray(),
                    activeModels.stream().mapToDouble(CarriageFlowAssets.Model::frontGap).toArray(),
                    activeModels.stream().mapToDouble(CarriageFlowAssets.Model::rearGap).toArray());
        } else {
            layout = null;
        }
    }

    private CrhBlueprintFlowAdapter.CarriagePlacementMetrics metricsAt(int modelIdx) {
        if (modelIdx >= 0 && modelIdx < activeMetrics.size()) {
            return activeMetrics.get(modelIdx);
        }
        return CrhBlueprintFlowAdapter.metricsFor(activeModels.get(modelIdx));
    }

    private void releaseLeases() {
        for (CrhBlueprintFlowAdapter.PreviewLease lease : leases) {
            lease.close();
        }
        leases.clear();
    }

    private void resetNavigationState() {
        selected = 0L;
        previousFocus = 0L;
        position = 0.0;
        targetPosition = 0.0;
        motion.reset();
        phase = 0L;
        yaw = fromYaw = targetYaw = FRONT_YAW;
        shell = fromShell = targetShell = 1f;
        currentFocusZ = 0.0;
        panZ = panTarget = panVelocity = lastPanInputTime = 0.0;
        settlingPan = null;
        focusStarted = Double.NEGATIVE_INFINITY;
        manualPan = false;
        draggingPan = false;
        panSnapPending = false;
        panSnapCaptured = false;
        carriagePress = null;
        stripPress = null;
        draggingStrip = false;
        hovered = null;
        selectedTransform = null;
        lastFrame = now();
        lastInput = -100.0;
    }

    private void resetNavigationForLoadedModels() {
        resetNavigationState();
        if (layout != null && !activeModels.isEmpty()) {
            selected = 0L;
            targetPosition = layout.center(0L);
            position = targetPosition - 1.2;
            motion.restore(position, 6.0, targetPosition);
            currentFocusZ = targetFocusZFor(0L);
            neighborVisibility = 1f;
            lastInput = now();
        }
    }

    private double targetFocusZFor(long index) {
        if (activeModels.isEmpty()) {
            return 0.0;
        }
        double len = metricsAt(clampModelIndex(index)).visualLength();
        return -Math.max(0.0, len / 2.0 - 3.0);
    }

    private long clampIndex(long index) {
        if (activeModels.isEmpty()) {
            return 0L;
        }
        return Math.max(0L, Math.min(activeModels.size() - 1L, index));
    }

    private int clampModelIndex(long index) {
        return (int) clampIndex(index);
    }

    private static double now() {
        return System.nanoTime() / 1_000_000_000.0;
    }

    private static void playUiClick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getSoundManager() != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1f));
        }
    }

    // -------------------------------------------------------------------------
    // Viewport-Parameterized Pure Math Helpers (Package-Private for Tests)
    // -------------------------------------------------------------------------

    static float computeSceneScale(int sceneWidth, int sceneHeight, float maxWidth, float maxHeight) {
        float h = Math.max(24f, sceneHeight);
        float w = Math.max(40f, sceneWidth);
        float baseScale = h * (12f / 69f);
        float heightFit = (h * 0.56f) / Math.max(3.5f, maxHeight * 0.72f);
        float widthFit = (w * 0.62f) / Math.max(4.0f, maxWidth + 4.0f);
        return Mth.clamp(Math.min(baseScale, Math.min(heightFit, widthFit)), 4.5f, 15.0f);
    }

    static float computeStripScale(int stripHeight, float maxHeight) {
        float compact = stripHeight / 11.5f;
        float availH = Math.max(4f, stripHeight - FLOW_MARKER_H - 1f);
        float heightFit = availH / Math.max(5.5f, maxHeight + 1.5f);
        return Mth.clamp(Math.min(compact, heightFit), 0.75f, 1.45f);
    }

    /** Keeps at least one block of the selected carriage's projected bounds inside the given viewport. */
    static double clampPanToViewport(
            double value, double minX, double maxX, double minY, double maxY,
            double dx, double dy, double left, double right, double top, double bottom, double margin) {
        double low = Double.NEGATIVE_INFINITY;
        double high = Double.POSITIVE_INFINITY;
        double marginX = Math.min(margin, Math.max(0.0, (right - left) * 0.4));
        double marginY = Math.min(margin, Math.max(0.0, (bottom - top) * 0.4));
        double[][] axes = {
                {minX, maxX, left, right, dx, marginX},
                {minY, maxY, top, bottom, dy, marginY}
        };
        for (double[] axis : axes) {
            if (Math.abs(axis[4]) < 1e-8) {
                continue;
            }
            double a = (axis[2] + axis[5] - axis[1]) / axis[4];
            double b = (axis[3] - axis[5] - axis[0]) / axis[4];
            low = Math.max(low, Math.min(a, b));
            high = Math.min(high, Math.max(a, b));
        }
        return low <= high ? Math.max(low, Math.min(high, value)) : 0.0;
    }

    /** Computes the pan offset at which half of a neighbor carriage intersects the given viewport. */
    static double panForHalfVisibleInViewport(
            Matrix4f camera, double centerZ, double width, double height, double length,
            int direction, double left, double right, double top, double bottom) {
        return panForHalfVisibleInViewport(
                camera, 0.0, height / 2.0, centerZ, width, height, length, direction, left, right, top, bottom);
    }

    static double panForHalfVisibleInViewport(
            Matrix4f camera, double centerX, double centerY, double centerZ, double width, double height, double length,
            int direction, double left, double right, double top, double bottom) {
        Vector3f center = camera.transformPosition(new Vector3f((float) centerX, (float) centerY, (float) centerZ));
        Vector3f across = camera.transformDirection(new Vector3f((float) (width / 2.0), 0f, 0f));
        Vector3f up = camera.transformDirection(new Vector3f(0f, (float) (height / 2.0), 0f));
        Vector3f along = camera.transformDirection(new Vector3f(0f, 0f, 1f));
        double[][] axes = {{1, 0}, {0, 1}, {-across.y, across.x}, {-up.y, up.x}};
        double low = Double.NEGATIVE_INFINITY;
        double high = Double.POSITIVE_INFINITY;
        for (double[] axis : axes) {
            double ax = axis[0];
            double ay = axis[1];
            if (ax * ax + ay * ay < 1e-12) {
                continue;
            }
            double viewportCenter = ax * (left + right) / 2.0 + ay * (top + bottom) / 2.0;
            double radius = Math.abs(ax) * (right - left) / 2.0 + Math.abs(ay) * (bottom - top) / 2.0
                    + Math.abs(ax * across.x + ay * across.y) + Math.abs(ax * up.x + ay * up.y);
            double offset = ax * center.x + ay * center.y - viewportCenter;
            double rate = ax * along.x + ay * along.y;
            if (Math.abs(rate) < 1e-8) {
                if (Math.abs(offset) > radius) {
                    return Double.NaN;
                }
                continue;
            }
            double a = (-radius - offset) / rate;
            double b = (radius - offset) / rate;
            low = Math.max(low, Math.min(a, b));
            high = Math.min(high, Math.max(a, b));
        }
        if (high <= low) {
            return Double.NaN;
        }
        double required = Math.min(length / 2.0, high - low);
        if (direction < 0) {
            return length / 2.0 - required - low;
        }
        return -length / 2.0 + required - high;
    }
}
