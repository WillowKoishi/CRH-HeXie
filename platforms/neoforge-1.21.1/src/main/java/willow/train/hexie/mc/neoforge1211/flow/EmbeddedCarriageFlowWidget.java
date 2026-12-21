package willow.train.hexie.mc.neoforge1211.flow;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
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
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.flow.CarriageFlowLayout;
import willow.train.hexie.flow.CarriageFlowNavigationState;
import willow.train.hexie.flow.CarriageFlowNavigationState.ModelDims;
import willow.train.hexie.flow.CarriageFlowPanBounds.Viewport;

import static willow.train.hexie.flow.CarriageFlowNavigationState.CAMERA_PITCH;
import static willow.train.hexie.flow.CarriageFlowNavigationState.PAN_DRAG_SLOP;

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

    private static final int STRIP_CLICK_SLOP = 3;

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
    private record CarriagePress(double mouseX, double mouseY, double pressedAt,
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

    private final CarriageFlowNavigationState nav = new CarriageFlowNavigationState(now());
    private final Projection projection = new Projection();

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

    // Publish the complete selection together. A scroll, a click or a shell toggle
    // must never have to schedule the next carriage.
    private static final long BUILD_SLICE_NS = 4_000_000L;
    private @Nullable CrhBlueprintFlowAdapter.FileLoad files;
    private @Nullable CrhBlueprintFlowAdapter.PreviewLoad pending;
    private long restoreIndex = -1;

    public boolean isLoading() {
        return files != null || pending != null;
    }

    /** Replaces the displayed models. Cached previews are ready on the next render. */
    public void setModels(@Nullable List<CarriageFlowAssets.Model> models) {
        List<CarriageFlowAssets.Model> next = models == null ? List.of() : List.copyOf(models);
        cancelLoad();
        sourceModels = next;
        nav.reset(now());
        if (next.isEmpty()) releasePreviews();
        else startPreviews(-1);
        recomputeGeometry();
    }

    public void loadFile(@Nullable Path crhFile) {
        loadFiles(crhFile == null ? List.of() : List.of(crhFile));
    }

    public void loadFiles(@Nullable Collection<Path> crhFiles) {
        clearModels();
        if (crhFiles != null && !crhFiles.isEmpty()) {
            files = new CrhBlueprintFlowAdapter.FileLoad(crhFiles);
        }
    }

    public void loadDirectory(@Nullable Path directory) {
        loadFiles(CrhBlueprintFlowAdapter.blueprintFiles(directory));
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
        return clampModelIndex(nav.selected());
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
        clearModels();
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

        long previewIndex = draggingStrip ? clampIndex(stripSelection) : clampIndex(nav.selected());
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
        String msg = pending != null ? pending.completed() + " / " + sourceModels.size() + " …"
                : files != null ? "…" : emptyMessage.getString();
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
            long stripFirst = Math.max(0L, layout.floorIndex(nav.position() - stripRadius));
            long stripLast = Math.min(activeModels.size() - 1L, layout.floorIndex(nav.position() + stripRadius) + 1L);
            for (long index = stripFirst; index <= stripLast; index++) {
                int mIdx = clampModelIndex(index);
                CrhBlueprintFlowAdapter.CarriagePlacementMetrics m = activeMetrics.get(mIdx);
                double cx = stripCenterX + (layout.center(index) - nav.position()) * stripScale;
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
                markerX += (int) Math.round((layout.center(previewIndex) - nav.position()) * stripScale);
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
            double effectiveFocusZ = nav.focusZ() + nav.panZ();
            Matrix4f camera = new Matrix4f(gui.pose().last().pose()).mul(localCamera(nav.panZ()));
            int railCopies = Math.max(1, (int) Math.ceil(visibleRadius / 64.0f));
            leases.get(previewModelIdx).preview().renderRails(camera, railCopies);

            double sceneCenter = nav.position() + effectiveFocusZ;
            long first = Math.max(0L, layout.floorIndex(sceneCenter - visibleRadius - maxLength / 2.0));
            long last = Math.min(activeModels.size() - 1L, layout.floorIndex(sceneCenter + visibleRadius + maxLength / 2.0) + 1L);
            float focusBlend = nav.focusBlend(draggingStrip);

            boolean allowPick = !nav.draggingPan()
                    && stripPress == null
                    && mouseX >= sceneLeft && mouseX < sceneRight
                    && mouseY >= sceneTop && mouseY < sceneBottom
                    && nav.isHoverPickReady();

            for (long index = first; index <= last; index++) {
                int mIdx = clampModelIndex(index);
                CrhBlueprintFlowAdapter.CarriagePlacementMetrics m = activeMetrics.get(mIdx);
                Matrix4f transform = new Matrix4f(camera).translate(
                        (float) -m.alignX(),
                        (float) m.alignY(),
                        (float) (layout.center(index) - nav.position() - m.alignZ()));
                boolean focused = index == previewIndex;
                if (focused) {
                    selectedTransform = new Matrix4f(transform);
                }
                float emphasis = focused ? focusBlend : (index == nav.previousFocus() ? 1f - focusBlend : 0f);
                leases.get(mIdx).preview().render(
                        transform,
                        Mth.lerp(emphasis, nav.neighborVisibility(), 1f),
                        Mth.lerp(emphasis, 1f, nav.shell()));
                if (focused && allowPick) {
                    hovered = leases.get(mIdx).preview().pick(transform, mouseX, mouseY, nav.shell() > 0.5f);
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
        boolean shellClosed = nav.targetShell() > 0.5f;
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

        long idx = draggingStrip ? clampIndex(stripSelection) : clampIndex(nav.selected());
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
            nav.clearPanSnapCaptured();
        }
        int control = controlAt(mouseX, mouseY);
        if (control >= 0) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && layout != null) {
                activateControl(control, true);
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
            double center = layout.center(nav.selected());
            double spacing = activeModels.size() > 1
                    ? Math.min(
                            nav.selected() > 0 ? center - layout.center(nav.selected() - 1) : Double.POSITIVE_INFINITY,
                            nav.selected() < activeModels.size() - 1 ? layout.center(nav.selected() + 1) - center : Double.POSITIVE_INFINITY)
                    : activeMetrics.get(0).visualLength();
            double clickSlopX = Math.min(STRIP_CLICK_SLOP, spacing * stripScale / 2.0);
            carriagePress = null;
            nav.beginStripPress(now());
            stripPress = new StripPress(mouseX, mouseY, nav.position(), clickSlopX, clicked);
            stripSelection = nav.selected();
            draggingStrip = false;
            hovered = null;
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && layout != null && overScene(mouseX, mouseY)) {
            nav.setPanSnapPending(false);
            double pressedAt = now();
            if (hovered != null) {
                animate();
                nav.holdPan();
                carriagePress = new CarriagePress(mouseX, mouseY, pressedAt, hovered);
            } else {
                carriagePress = null;
                nav.startPan(mouseX, mouseY, pressedAt);
            }
            return true;
        }
        return false;
    }

    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) return false;
        if (nav.panSnapCaptured()) return true;
        if (layout == null) return false;
        if (stripPress != null) {
            dragStrip(mouseX, mouseY);
            return true;
        }
        if (!nav.draggingPan()) {
            if (carriagePress == null) return false;
            if (Math.abs(mouseX - carriagePress.mouseX()) <= PAN_DRAG_SLOP
                    && Math.abs(mouseY - carriagePress.mouseY()) <= PAN_DRAG_SLOP) return true;
            nav.startPan(carriagePress.mouseX(), carriagePress.mouseY(), carriagePress.pressedAt(), now());
        }
        nav.updatePanDrag(mouseX, mouseY, now());
        hovered = null;
        if (nav.panSnapCaptured()) clearSelectionHit();
        return true;
    }

    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return false;
        }
        if (nav.panSnapCaptured()) {
            nav.clearPanSnapCaptured();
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
            if (nav.draggingPan()) {
                nav.releasePan();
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
        if (!nav.draggingPan()) return false;
        nav.releasePan();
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
            select(nav.selected() + step);
            return true;
        }
        if (overScene(mouseX, mouseY)) {
            if (overCarriage(mouseX, mouseY)) {
                nav.setPanSnapPending(false);
                activateControl(step < 0 ? 1 : 2, false);
            } else {
                nav.scrollPan(step);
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
                select(nav.selected() + (keyCode == GLFW.GLFW_KEY_LEFT ? -1 : 1));
            }
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_SPACE) {
            nav.setPanSnapPending(false);
            activateControl(0, true);
            return true;
        }
        return false;
    }

    private void animate() {
        long previous = nav.selected();
        nav.animate(now(), stripPress != null, draggingStrip);
        if (previous != nav.selected()) clearSelectionHit();
    }

    private void select(long index) {
        nav.select(index, layout, now(), stripPress != null, draggingStrip);
        clearSelectionHit();
    }

    private void clearSelectionHit() {
        carriagePress = null;
        selectedTransform = null;
        hovered = null;
        hoveredTransform = null;
    }

    private void activateControl(int control, boolean click) {
        long previous = nav.selected();
        if (!nav.activateControl(control, now())) return;
        if (previous != nav.selected()) clearSelectionHit();
        hovered = null;
        if (click) playUiClick();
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
        if (nextPosition != nav.position()) {
            nav.setStripDragPosition(nextPosition);
            stripSelection = clampIndex(layout.selectDuringDrag(stripSelection, nextPosition));
        }
        hovered = null;
    }

    /** Blueprint bounds can be off-center and extend above or below the position of the track. */
    private final class Projection implements CarriageFlowNavigationState.PreviewProjection {
        @Override public Vec panDirection() {
            Vector3f axis = localCamera(0).transformDirection(new Vector3f(0, 0, -1));
            return new Vec(axis.x, axis.y, axis.z);
        }

        @Override public double halfVisible(int model, double centerZ, int direction) {
            var m = activeMetrics.get(model);
            return panForHalfVisibleInViewport(localCamera(0),
                    (m.visualMinX() + m.visualMaxX()) * 0.5 - m.alignX(),
                    (m.visualBottomY() + m.visualTopY()) * 0.5,
                    centerZ, m.visualWidth(), m.visualHeight(), m.visualLength(),
                    direction, sceneLeft, sceneRight, sceneTop, sceneBottom);
        }

        @Override public double clampPan(double requested) {
            var m = activeMetrics.get(selectedIndex());
            Matrix4f camera = localCamera(0);
            double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
            double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
            Vector3f corner = new Vector3f();
            for (int i = 0; i < 8; i++) {
                float x = (float) (((i & 4) == 0 ? m.visualMinX() : m.visualMaxX()) - m.alignX());
                float y = (float) (((i & 2) == 0 ? m.visualMinY() : m.visualMaxY()) + m.alignY());
                float z = (float) (((i & 1) == 0 ? m.visualMinZ() : m.visualMaxZ()) - m.alignZ());
                camera.transformPosition(corner.set(x, y, z));
                minX = Math.min(minX, corner.x);
                maxX = Math.max(maxX, corner.x);
                minY = Math.min(minY, corner.y);
                maxY = Math.max(maxY, corner.y);
            }
            Vector3f direction = camera.transformDirection(corner.set(0, 0, -1));
            return clampPanToViewport(requested, minX, maxX, minY, maxY, direction.x, direction.y,
                    sceneLeft, sceneRight, sceneTop, sceneBottom, sceneScale);
        }
    }

    private Matrix4f localCamera(double pan) {
        return new Matrix4f()
                .translate(sceneCenterX, trackOriginY, 200f)
                .scale(sceneScale, -sceneScale, sceneScale)
                .rotateX((float) Math.toRadians(CAMERA_PITCH))
                .rotateY((float) Math.toRadians(nav.yaw()))
                .translate(0f, 0f, (float) -(nav.focusZ() + pan));
    }

    private boolean overCarriage(double mx, double my) {
        if (layout == null || selectedTransform == null || leases.isEmpty()) {
            return false;
        }
        return leases.get(clampModelIndex(nav.selected())).preview()
                .pick(selectedTransform, mx, my, nav.shell() > 0.5f) != null;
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

    private void cancelLoad() {
        if (files != null) files.close();
        if (pending != null) pending.close();
        files = null;
        pending = null;
    }

    private void startPreviews(long previous) {
        if (pending != null) pending.close();
        releasePreviews();
        acquiredCacheEpoch = CrhBlueprintFlowAdapter.cacheEpoch();
        acquiredResourceGen = CarriageFlowClient.resourceGeneration;
        restoreIndex = previous;
        pending = new CrhBlueprintFlowAdapter.PreviewLoad(sourceModels);
    }

    private void ensurePreviewsCurrent() {
        if (files == null && sourceModels.isEmpty()) return;
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        CrhBlueprintFlowAdapter.ensureCacheContext(level);
        if (files == null && (acquiredCacheEpoch != CrhBlueprintFlowAdapter.cacheEpoch()
                || acquiredResourceGen != CarriageFlowClient.resourceGeneration)) {
            startPreviews(pending != null ? restoreIndex : nav.selected());
        }
        if (!isLoading()) return;
        long deadline = System.nanoTime() + BUILD_SLICE_NS;
        if (files != null) {
            var models = files.poll(deadline);
            if (models == null) return;
            files.close();
            files = null;
            if (models.isEmpty()) return;
            sourceModels = models;
            startPreviews(-1);
            if (System.nanoTime() >= deadline) return;
        }

        var ready = pending.poll(deadline);
        if (ready == null) return;
        pending.close();
        pending = null;
        if (ready.isEmpty()) return;
        leases.addAll(ready);
        for (var lease : ready) {
            activeModels.add(lease.model());
            activeMetrics.add(CrhBlueprintFlowAdapter.metricsFor(lease.model()));
        }
        layout = new CarriageFlowLayout(
                activeMetrics.stream().mapToDouble(CrhBlueprintFlowAdapter.CarriagePlacementMetrics::visualLength).toArray(),
                activeModels.stream().mapToDouble(CarriageFlowAssets.Model::frontGap).toArray(),
                activeModels.stream().mapToDouble(CarriageFlowAssets.Model::rearGap).toArray());
        recomputeGeometry();
        var dimensions = activeMetrics.stream()
                .map(m -> new ModelDims(m.visualWidth(), m.visualHeight(), m.visualLength())).toList();
        nav.bindPreview(layout, dimensions, projection, restoreIndex, now());
    }

    private void releasePreviews() {
        // Presses, hover hits and strip entries refer to the old meshes.
        clearSelectionHit();
        stripPress = null;
        draggingStrip = false;
        stripEntries.clear();
        nav.cancelInteractions();
        nav.bindScene(null, List.of(), 0, sceneScale, trackOriginY);
        layout = null;
        for (var lease : leases) lease.close();
        leases.clear();
        activeModels.clear();
        activeMetrics.clear();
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
        return new Viewport(left, right, top, bottom).clamp(value, minX, maxX, minY, maxY, dx, dy, margin);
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
        return CarriageFlowPanBounds.panForHalfVisible(new Viewport(left, right, top, bottom),
                camera, centerX, centerY, centerZ, width, height, length, direction);
    }
}
