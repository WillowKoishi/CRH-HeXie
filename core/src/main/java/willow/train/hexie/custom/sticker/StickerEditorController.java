package willow.train.hexie.custom.sticker;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerData.AnchorKey;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerPlaneMath.PrecisionSnap;
import willow.train.hexie.custom.sticker.StickerPlaneMath.UV;
import willow.train.hexie.custom.sticker.StickerToolState.GizmoAxis;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.GizmoOverlaySubmission.GizmoPrimitive;
import willow.train.hexie.render.OpeningCutoutSubmission;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;

/**
 * Pure-Java unified Free Sticker (随心贴) client interaction, settings, Free-Camera editor,
 * 4-arrow gizmo geometry, and API-6 Channel E/F controller.
 *
 * <p>Consolidates the pure domain logic of {@code StickerClientController}, {@code StickerModeScreen},
 * {@code StickerEditorScreen}, and {@code StickerWorldRenderer} (gizmo &amp; 16x16 grid overlays)
 * with zero Minecraft, NeoForge, JOML, or LWJGL dependencies:
 * <ul>
 *   <li>The white brush ({@code hexie:brush}) removes stickers.
 *       {@code window_sticker} places and edits parametric windows.
 *       {@code custom_sticker} uploads the decal on confirmation.</li>
 *   <li><strong>9 Window Fields &amp; Exact Steps</strong>: frame/glass hex colors, glass opacity ({@code 0.05}),
 *       frame thickness ({@code 0.015625}), corner radius ({@code 0.03125}), width/height/offsetU/offsetV ({@code 0.0625});</li>
 *   <li><strong>Free-Camera Editor</strong>: WASD + Space/Shift free-cam at {@code 0.22} blocks/tick,
 *       right-click cursor lock toggle, mouse look ({@code 0.25} deg/px), ray-plane picking, and
 *       axis-constrained 4-arrow gizmo dragging;</li>
 *   <li><strong>API-6 Channel E Gizmos</strong>: exact 4-arrow gizmo geometry/colors ({@code 0xFFFFEE44} active,
 *       {@code 0xEE44DD55} UP/DOWN, {@code 0xEEEE4444} LEFT/RIGHT), window border, rounded-rect outline,
 *       and Ctrl 16x16 precision grid.</li>
 * </ul>
 */
public final class StickerEditorController {
    // ---- Panel layout constants verbatim to StickerModeScreen & StickerEditorScreen ----
    public static final int MODE_PANEL_W = 290;
    public static final int MODE_PANEL_H = 236;
    public static final int EDITOR_PANEL_W = 322;
    public static final int EDITOR_PANEL_H = 232;
    public static final int EDITOR_TITLE_H = 26;
    public static final int DEFAULT_EDITOR_PANEL_X = 16;
    public static final int DEFAULT_EDITOR_PANEL_Y = 24;

    // ---- Exact numeric step sizes for the 9 window fields ----
    public static final float STEP_GLASS_ALPHA = 0.05f;
    public static final float STEP_FRAME_THICKNESS = 0.015625f; // 1/64
    public static final float STEP_CORNER_RADIUS = 0.03125f;    // 1/32
    public static final float STEP_WIDTH = 0.0625f;             // 1/16
    public static final float STEP_HEIGHT = 0.0625f;            // 1/16
    public static final float STEP_OFFSET_U = 0.0625f;          // 1/16
    public static final float STEP_OFFSET_V = 0.0625f;          // 1/16

    // ---- Exact Free-Camera movement & mouse-look constants ----
    public static final double FREE_CAM_MOVE_SPEED = 0.22;
    public static final double MOUSE_LOOK_SENSITIVITY = 0.25;

    // ---- Exact 4-arrow gizmo hit-test constants (StickerEditorScreen.pickGizmo) ----
    public static final double GIZMO_PICK_ARROW_LEN = 0.35;
    public static final double GIZMO_PICK_HIT_RADIUS = 0.16;

    // ---- Exact 4-arrow gizmo geometry & colors (StickerWorldRenderer.drawArrowGizmos / drawArrow) ----
    public static final double GIZMO_SURFACE_BIAS = 0.025;
    public static final double GIZMO_ARROW_GAP = 0.06;
    public static final double GIZMO_SHAFT_LEN = 0.20;
    public static final double GIZMO_SHAFT_HALF_WIDTH = 0.035;
    public static final double GIZMO_HEAD_LEN = 0.14;
    public static final double GIZMO_HEAD_HALF_WIDTH = 0.09;
    public static final double GIZMO_TOTAL_ARROW_LEN = GIZMO_SHAFT_LEN + GIZMO_HEAD_LEN; // 0.34
    public static final double OUTLINE_SURFACE_BIAS = 0.008;
    public static final double GRID16_SURFACE_BIAS = 0.008;

    public static final int COLOR_GIZMO_ACTIVE = 0xFFFFEE44;
    public static final int COLOR_GIZMO_VERTICAL = 0xEE44DD55;
    public static final int COLOR_GIZMO_HORIZONTAL = 0xEEEE4444;
    public static final int COLOR_EDITOR_BORDER = 0xFF33CCFF;
    public static final int COLOR_WINDOW_OUTLINE = 0xCC7CE6FF;
    public static final int COLOR_GRID16_MAJOR = 0xCC66D9FF;
    public static final int COLOR_GRID16_MINOR = 0x55FFFFFF;
    public static final int COLOR_HUD_BG = 0xBB12161E;
    public static final int COLOR_HUD_PRECISION_TEXT = 0xFF8CE6FF;
    public static final int COLOR_HUD_DECAL_TEXT = 0xFFA8F0B8;

    // ---- API-6 Channel E identifiers & preview sentinel ID ----
    public static final String GIZMO_CHANNEL_EDITOR = "sticker_editor_gizmo";
    public static final String GIZMO_CHANNEL_PREVIEW = "sticker_preview_gizmo";
    public static final String SOURCE_EDITOR_GIZMO = "hexie:sticker_editor_gizmo";
    public static final UUID PREVIEW_ID = new UUID(0L, 0L);

    // ---- Legacy HeXie localization keys ----
    public static final String KEY_WINDOW_TITLE = "gui.hexie.sticker.window_title";
    public static final String KEY_DECAL_TITLE = "gui.hexie.sticker.decal_title";
    public static final String KEY_CONFIRM = "gui.hexie.sticker.confirm";
    public static final String KEY_SELECT_IMAGE_FIRST = "gui.hexie.sticker.select_image_first";
    public static final String KEY_PRECISION_HUD = "gui.hexie.sticker.precision_hud";
    public static final String KEY_DECAL_HUD = "gui.hexie.sticker.decal_hud";
    public static final String KEY_EDITOR_TITLE = "gui.hexie.sticker.editor_title";
    public static final String KEY_EDITOR_PANEL_TITLE = "gui.hexie.sticker.editor_panel_title";
    public static final String KEY_EDITOR_HINT_UNLOCKED = "gui.hexie.sticker.editor_hint_unlocked";
    public static final String KEY_EDITOR_HINT_LOCKED = "gui.hexie.sticker.editor_hint_locked";
    public static final String KEY_APPLY_VALUES = "gui.hexie.sticker.apply_values";
    public static final String KEY_DONE_ESC = "gui.hexie.sticker.done_esc";

    /**
     * Maps brushes to sticker editing actions.
     * <ul>
     *   <li>{@link #WHITE_BRUSH} ({@code hexie:brush}): REMOVES stickers ONLY;</li>
     *   <li>{@link #WINDOW_STICKER} ({@code hexie:window_sticker}): places &amp; edits parametric windows;</li>
     *   <li>{@link #DECAL_STICKER} ({@code hexie:custom_sticker}): places image decals (scroll scale/rotate);</li>
     *   <li>{@link #NONE}: all other items (including {@code colored_brush}, {@code green_brush},
     *       {@code free_paint_brush}) perform NO sticker action.</li>
     * </ul>
     */
    public enum ToolKind {
        NONE(null),
        WINDOW_STICKER(StickerMode.WINDOW),
        DECAL_STICKER(StickerMode.DECAL),
        WHITE_BRUSH(null);

        private final StickerMode mode;

        ToolKind(StickerMode mode) {
            this.mode = mode;
        }

        public StickerMode stickerMode() {
            return mode;
        }

        /** True ONLY for the white brush ({@code hexie:brush}), which removes stickers and NEVER opens editors. */
        public boolean isRemoveOnly() {
            return this == WHITE_BRUSH;
        }

        /** True for the dedicated window and decal tools. */
        public boolean canPlaceOrEdit() {
            return this == WINDOW_STICKER || this == DECAL_STICKER;
        }

        /** Classifies a bare path or namespaced item ID (e.g. {@code "hexie:brush"}, {@code "window_sticker"}). */
        public static ToolKind fromItemId(String itemId) {
            if (itemId == null || itemId.isBlank()) return NONE;
            String trimmed = itemId.trim();
            int colon = trimmed.indexOf(':');
            String path;
            if (colon >= 0) {
                String namespace = trimmed.substring(0, colon);
                if (!"hexie".equals(namespace)) {
                    return NONE;
                }
                path = trimmed.substring(colon + 1);
            } else {
                path = trimmed;
            }
            if (WindowMechanics.style(path) != null) return WINDOW_STICKER;
            return switch (path) {
                case "custom_sticker" -> DECAL_STICKER;
                case "brush" -> WHITE_BRUSH;
                default -> NONE;
            };
        }
    }

    /**
     * All 9 editable parametric window fields with exact labels, visibility in {@code StickerModeScreen} (7 fields)
     * vs {@code StickerEditorScreen} (all 9 fields), legacy numeric indices ({@code 0..6}), and exact steps.
     */
    public enum WindowField {
        FRAME_COLOR("gui.hexie.sticker.frame_color", "gui.hexie.sticker.frame_color", false, true, -1, 0f),
        GLASS_COLOR("gui.hexie.sticker.glass_color", "gui.hexie.sticker.glass_color", false, true, -1, 0f),
        GLASS_ALPHA("gui.hexie.sticker.glass_opacity", "gui.hexie.sticker.glass_opacity", true, true, 0, STEP_GLASS_ALPHA),
        FRAME_THICKNESS("gui.hexie.sticker.frame_thickness", "gui.hexie.sticker.frame_thickness", true, true, 1, STEP_FRAME_THICKNESS),
        CORNER_RADIUS("gui.hexie.sticker.corner_radius", "gui.hexie.sticker.corner_radius", true, true, 2, STEP_CORNER_RADIUS),
        WIDTH("gui.hexie.sticker.width_blocks", "gui.hexie.sticker.width", true, true, 3, STEP_WIDTH),
        HEIGHT("gui.hexie.sticker.height_blocks", "gui.hexie.sticker.height", true, true, 4, STEP_HEIGHT),
        OFFSET_U("gui.hexie.sticker.offset_horizontal", "gui.hexie.sticker.offset_horizontal", true, false, 5, STEP_OFFSET_U),
        OFFSET_V("gui.hexie.sticker.offset_vertical", "gui.hexie.sticker.offset_vertical", true, false, 6, STEP_OFFSET_V);

        private static final List<WindowField> MODE_FIELDS = List.of(
                FRAME_COLOR, GLASS_COLOR, GLASS_ALPHA, FRAME_THICKNESS, CORNER_RADIUS, WIDTH, HEIGHT);
        private static final List<WindowField> EDITOR_FIELDS = List.of(values());

        private final String modeLabelKey;
        private final String editorLabelKey;
        private final boolean numeric;
        private final boolean shownInModeScreen;
        private final int numericIndex;
        private final float step;

        WindowField(String modeLabelKey, String editorLabelKey, boolean numeric,
                    boolean shownInModeScreen, int numericIndex, float step) {
            this.modeLabelKey = modeLabelKey;
            this.editorLabelKey = editorLabelKey;
            this.numeric = numeric;
            this.shownInModeScreen = shownInModeScreen;
            this.numericIndex = numericIndex;
            this.step = step;
        }

        public String modeLabelKey() { return modeLabelKey; }
        public String editorLabelKey() { return editorLabelKey; }
        public boolean isNumeric() { return numeric; }
        public boolean isColor() { return !numeric; }
        public boolean shownInModeScreen() { return shownInModeScreen; }
        public int numericIndex() { return numericIndex; }
        public float step() { return step; }

        public String formatValue(WindowParams p) {
            Objects.requireNonNull(p, "p");
            return switch (this) {
                case FRAME_COLOR -> formatColor(p.frameColorRgb());
                case GLASS_COLOR -> formatColor(p.glassColorRgb());
                case GLASS_ALPHA -> formatFloat(p.glassAlpha());
                case FRAME_THICKNESS -> formatFloat(p.frameThickness());
                case CORNER_RADIUS -> formatFloat(p.cornerRadius());
                case WIDTH -> formatFloat(p.width());
                case HEIGHT -> formatFloat(p.height());
                case OFFSET_U -> formatFloat(p.offsetU());
                case OFFSET_V -> formatFloat(p.offsetV());
            };
        }

        public static WindowField fromNumericIndex(int idx) {
            return switch (idx) {
                case 0 -> GLASS_ALPHA;
                case 1 -> FRAME_THICKNESS;
                case 2 -> CORNER_RADIUS;
                case 3 -> WIDTH;
                case 4 -> HEIGHT;
                case 5 -> OFFSET_U;
                case 6 -> OFFSET_V;
                default -> null;
            };
        }

        /** The 7 fields shown in {@code StickerModeScreen} (WINDOW settings). */
        public static List<WindowField> modeScreenFields() {
            return MODE_FIELDS;
        }

        /** All 9 fields shown in {@code StickerEditorScreen} (Free-Camera editor). */
        public static List<WindowField> editorScreenFields() {
            return EDITOR_FIELDS;
        }
    }

    /** Pure-Java tool interaction result returned to thin platform adapters. */
    public sealed interface InteractionOutcome permits
            InteractionOutcome.Pass,
            InteractionOutcome.OpenSettings,
            InteractionOutcome.StartFreeCamEdit,
            InteractionOutcome.PlaceWindow,
            InteractionOutcome.PlaceDecal,
            InteractionOutcome.RequireLocalImage,
            InteractionOutcome.RemoveSticker {

        default boolean isConsumed() {
            return !(this instanceof Pass);
        }

        record Pass() implements InteractionOutcome {
            public static final Pass INSTANCE = new Pass();
        }

        record OpenSettings(StickerMode mode) implements InteractionOutcome {
            public OpenSettings { Objects.requireNonNull(mode, "mode"); }
        }

        record StartFreeCamEdit(StickerEntry entry) implements InteractionOutcome {
            public StartFreeCamEdit { Objects.requireNonNull(entry, "entry"); }
        }

        record PlaceWindow(StickerEntry entry) implements InteractionOutcome {
            public PlaceWindow { Objects.requireNonNull(entry, "entry"); }
        }

        record PlaceDecal(StickerEntry entry, byte[] pngBytes, String imageHash, boolean alreadyUploadedInSession)
                implements InteractionOutcome {
            public PlaceDecal {
                Objects.requireNonNull(entry, "entry");
                Objects.requireNonNull(pngBytes, "pngBytes");
                pngBytes = pngBytes.clone();
                imageHash = imageHash == null ? "" : imageHash;
            }

            @Override
            public byte[] pngBytes() {
                return pngBytes.clone();
            }
        }

        record RequireLocalImage(String messageKey) implements InteractionOutcome {
            public RequireLocalImage { Objects.requireNonNull(messageKey, "messageKey"); }
        }

        record RemoveSticker(Cell pos, Face facing) implements InteractionOutcome {
            public RemoveSticker {
                Objects.requireNonNull(pos, "pos");
                Objects.requireNonNull(facing, "facing");
            }
        }
    }

    /** Pure-Java crosshair HUD pill specification (precision 16x16 margins or decal scale/rotation). */
    public record HudOverlayInfo(String messageKey, List<String> args, int backgroundArgb, int textArgb) {
        public HudOverlayInfo {
            Objects.requireNonNull(messageKey, "messageKey");
            args = args == null ? List.of() : List.copyOf(args);
        }
    }

    /**
     * Exact world-space geometry of one directional editor arrow gizmo (shaft quad + arrowhead triangle),
     * verbatim to {@code StickerWorldRenderer.drawArrow}.
     */
    public record ArrowGeometry(
            GizmoAxis axis,
            int argbColor,
            Vec shaft0,
            Vec shaft1,
            Vec shaft2,
            Vec shaft3,
            Vec head0,
            Vec head1,
            Vec tip,
            Vec baseCenter,
            Vec normal
    ) {
        public ArrowGeometry {
            Objects.requireNonNull(axis, "axis");
            Objects.requireNonNull(shaft0, "shaft0");
            Objects.requireNonNull(shaft1, "shaft1");
            Objects.requireNonNull(shaft2, "shaft2");
            Objects.requireNonNull(shaft3, "shaft3");
            Objects.requireNonNull(head0, "head0");
            Objects.requireNonNull(head1, "head1");
            Objects.requireNonNull(tip, "tip");
            Objects.requireNonNull(baseCenter, "baseCenter");
            Objects.requireNonNull(normal, "normal");
        }
    }

    private final StickerToolState state;
    private final StickerChunkIndex index;
    private final AtomicLong decalRevision = new AtomicLong(1L);
    private final AtomicLong cutoutEpoch = new AtomicLong(1L);
    private final AtomicLong gizmoFrameSeq = new AtomicLong(0L);

    private volatile StickerEntry liveOverride;

    // Editor floating panel & 3D arrow drag state
    private int panelX = DEFAULT_EDITOR_PANEL_X;
    private int panelY = DEFAULT_EDITOR_PANEL_Y;
    private int panelWidth = EDITOR_PANEL_W;
    private int panelHeight = EDITOR_PANEL_H;
    private boolean draggingPanel;
    private int dragOffX;
    private int dragOffY;
    private UV gizmoDragStartUv;
    private float gizmoStartOffU;
    private float gizmoStartOffV;
    private double cachedSurfaceOffset = 0.0;

    public StickerEditorController() {
        this(new StickerToolState(), new StickerChunkIndex());
    }

    public StickerEditorController(StickerToolState state, StickerChunkIndex index) {
        this.state = Objects.requireNonNull(state, "state");
        this.index = Objects.requireNonNull(index, "index");
        this.state.setLiveOverrideListener(this::setLiveOverride);
    }

    public StickerToolState state() {
        return state;
    }

    public StickerChunkIndex index() {
        return index;
    }

    public long decalRevision() {
        return decalRevision.get();
    }

    public long cutoutEpoch() {
        return cutoutEpoch.get();
    }

    // Tool interactions

    /**
     * Dispatches a block right-click by held item identifier, enforcing strict tool behavior parity:
     * <ul>
     *   <li>White brush ({@code hexie:brush}) REMOVES ONLY (never opens settings/editor or places);</li>
     *   <li>{@code window_sticker} opens settings when sneaking, edits existing exact window, or places new window;</li>
     *   <li>{@code custom_sticker} opens settings when sneaking, or confirms decal upload + placement;</li>
     *   <li>Any other item (including {@code colored_brush}, {@code green_brush}, {@code free_paint_brush}) passes.</li>
     * </ul>
     */
    public InteractionOutcome handleToolUseOnBlock(String itemId, Cell pos, Face facing, Vec hitLocation,
                                                   boolean sneaking, boolean ctrlDown) {
        ToolKind tool = ToolKind.fromItemId(itemId);
        if (tool == ToolKind.WINDOW_STICKER) selectWindowTool(itemId);
        return switch (tool) {
            case WHITE_BRUSH -> handleBrushRemove(pos, facing);
            case WINDOW_STICKER, DECAL_STICKER ->
                    handleRightClickBlock(pos, facing, hitLocation, tool.stickerMode(), sneaking, ctrlDown);
            case NONE -> InteractionOutcome.Pass.INSTANCE;
        };
    }

    /**
     * Dispatches an air right-click by held item identifier:
     * sticker tools open their fixed-mode settings dialog; white brush and all other tools pass.
     */
    public InteractionOutcome handleToolUseAir(String itemId) {
        ToolKind tool = ToolKind.fromItemId(itemId);
        if (tool == ToolKind.WINDOW_STICKER) selectWindowTool(itemId);
        if (tool.canPlaceOrEdit()) {
            return handleRightClickAir(tool.stickerMode());
        }
        return InteractionOutcome.Pass.INSTANCE;
    }

    private void selectWindowTool(String itemId) {
        WindowParams current = state.windowParams();
        state.setWindowParams(WindowMechanics.forTool(current, WindowMechanics.style(itemId.trim())));
    }

    /** Opens fixed-mode settings for {@code window_sticker} or {@code custom_sticker}. */
    public InteractionOutcome handleRightClickAir(StickerMode mode) {
        return mode == null ? InteractionOutcome.Pass.INSTANCE : new InteractionOutcome.OpenSettings(mode);
    }

    /** Right-click block with dedicated sticker tool ({@code sneaking == true} opens settings). */
    public InteractionOutcome handleRightClickBlock(Cell pos, Face facing, Vec hitLocation,
                                                    StickerMode mode, boolean sneaking, boolean ctrlDown) {
        if (mode == null) return InteractionOutcome.Pass.INSTANCE;
        if (sneaking) {
            return new InteractionOutcome.OpenSettings(mode);
        }
        return handleRightClickBlock(pos, facing, hitLocation, mode, ctrlDown);
    }

    /** Only an exact world anchor starts a free-camera edit. Carriage cells live in a separate space. */
    public InteractionOutcome handleRightClickBlock(Cell pos, Face facing, Vec hitLocation,
                                                     StickerMode mode, boolean ctrlDown) {
        if (pos == null || facing == null || mode == null) return InteractionOutcome.Pass.INSTANCE;
        if (mode == StickerMode.WINDOW) {
            var existing = index.findExact(pos, facing).orElse(null);
            if (existing != null && existing.mode() == StickerMode.WINDOW) {
                startFreeCam(existing);
                return new InteractionOutcome.StartFreeCamEdit(existing);
            }
        }
        return preparePlacement(pos, facing, hitLocation, mode, ctrlDown, 1L);
    }

    /** Shared placement for a world block or a carriage-local hit. The caller chooses its revision. */
    public InteractionOutcome preparePlacement(Cell cell, Face face, Vec hit, StickerMode mode,
                                               boolean snap, long revision) {
        if (cell == null || face == null || mode == null) return InteractionOutcome.Pass.INSTANCE;
        if (mode == StickerMode.WINDOW) {
            return new InteractionOutcome.PlaceWindow(window(UUID.randomUUID(), cell, face, hit, snap, revision));
        }
        var image = state.snapshotLocalDecal().orElse(null);
        if (image == null) return new InteractionOutcome.RequireLocalImage(KEY_SELECT_IMAGE_FIRST);
        var entry = decal(UUID.randomUUID(), cell, face, hit, snap, revision, image.decalParams());
        return new InteractionOutcome.PlaceDecal(entry, image.pngBytes(), image.hash(), image.alreadyUploadedInSession());
    }

    private StickerEntry window(UUID id, Cell cell, Face face, Vec hit, boolean snap, long revision) {
        WindowParams params = state.windowParams();
        if (snap) {
            var offset = precisionSnap(cell, face, hit, params.width(), params.height());
            params = params.withOffset(offset.snappedOffsetU(), offset.snappedOffsetV());
        }
        return new StickerEntry(id, cell, face, StickerMode.WINDOW, params, DecalParams.DEFAULT, revision);
    }

    private static StickerEntry decal(UUID id, Cell cell, Face face, Vec hit, boolean snap,
                                      long revision, DecalParams params) {
        // Unsnapped decals centre on the face. Windows retain their configured offset.
        if (snap) {
            var offset = precisionSnap(cell, face, hit, params.width(), params.height());
            params = params.withOffset(offset.snappedOffsetU(), offset.snappedOffsetV());
        } else {
            params = params.withOffset(0f, 0f);
        }
        return new StickerEntry(id, cell, face, StickerMode.DECAL, WindowParams.DEFAULT, params, revision);
    }

    private static PrecisionSnap precisionSnap(Cell cell, Face face, Vec hit, float width, float height) {
        Vec point = isFiniteVec(hit) ? hit : StickerPlaneMath.faceCenter(cell, face);
        return StickerPlaneMath.snap16(cell, face, point, width, height);
    }

    /**
     * White Brush ({@code hexie:brush}) removal check verbatim to {@code StickerClientController.handleBrushRemove}:
     * removes ANY window or decal anchored on or touching {@code (pos, facing)}, NEVER opens any editor or settings.
     */
    public InteractionOutcome handleBrushRemove(Cell pos, Face facing) {
        if (pos == null || facing == null) {
            return InteractionOutcome.Pass.INSTANCE;
        }
        if (!index.hasStickerTouching(pos, facing)) {
            return InteractionOutcome.Pass.INSTANCE;
        }
        return new InteractionOutcome.RemoveSticker(pos, facing);
    }

    /**
     * Mouse-scroll handler verbatim to {@code StickerClientController.onMouseScroll}:
     * active ONLY when no screen is open and player holds {@code custom_sticker} ({@link StickerMode#DECAL}).
     * Plain scroll scales {@code 1.1x} (aspect-locked); Ctrl+scroll rotates {@code ±5°}.
     */
    public boolean handleMouseScroll(StickerMode heldMode, double scrollDelta, boolean ctrlDown, boolean screenOpen) {
        if (screenOpen || heldMode != StickerMode.DECAL) {
            return false;
        }
        return state.handleDecalScroll(scrollDelta, ctrlDown);
    }

    // ==================== Live Placement Preview, Precision Snap & HUD ====================

    public StickerEntry activePreviewOrEditing(StickerMode heldMode, Cell hitCell, Face hitFace,
                                               Vec hitLocation, boolean ctrlDown) {
        return activePreviewOrEditing(heldMode, hitCell, hitFace, hitLocation, ctrlDown, false);
    }

    /**
     * Returns the active Free-Camera editing entry or live placement preview entry,
     * verbatim to {@code StickerClientController.activePreviewOrEditing}.
     */
    public StickerEntry activePreviewOrEditing(StickerMode heldMode, Cell hitCell, Face hitFace,
                                               Vec hitLocation, boolean ctrlDown, boolean screenOpen) {
        if (state.isFreeCamActive()) {
            return state.editingEntry();
        }
        if (screenOpen || heldMode == null || hitCell == null || hitFace == null) {
            return null;
        }
        if (heldMode == StickerMode.WINDOW) return window(PREVIEW_ID, hitCell, hitFace, hitLocation, ctrlDown, 0L);
        var params = state.localDecalParams();
        return params == null ? null : decal(PREVIEW_ID, hitCell, hitFace, hitLocation, ctrlDown, 0L, params);
    }

    /**
     * Computes the active Ctrl 16x16 precision snap for {@link StickerMode#WINDOW} placement preview,
     * verbatim to {@code StickerClientController.activePrecisionSnap}.
     */
    public PrecisionSnap activePrecisionSnap(StickerMode heldMode, Cell hitCell, Face hitFace,
                                             Vec hitLocation, boolean ctrlDown) {
        if (state.isFreeCamActive() || !ctrlDown || heldMode != StickerMode.WINDOW
                || hitCell == null || hitFace == null) {
            return null;
        }
        WindowParams w = state.windowParams();
        return precisionSnap(hitCell, hitFace, hitLocation, w.width(), w.height());
    }

    /** Computes the crosshair HUD status pill specification verbatim to {@code StickerWorldRenderer.onRenderGui}. */
    public HudOverlayInfo activeHudInfo(StickerMode heldMode, Cell hitCell, Face hitFace,
                                        Vec hitLocation, boolean ctrlDown, boolean screenOpen) {
        if (screenOpen) {
            return null;
        }
        PrecisionSnap snap = activePrecisionSnap(heldMode, hitCell, hitFace, hitLocation, ctrlDown);
        if (snap != null) {
            return new HudOverlayInfo(
                    KEY_PRECISION_HUD,
                    List.of(
                            Integer.toString(snap.topPx()),
                            Integer.toString(snap.bottomPx()),
                            Integer.toString(snap.leftPx()),
                            Integer.toString(snap.rightPx())),
                    COLOR_HUD_BG,
                    COLOR_HUD_PRECISION_TEXT);
        }
        return heldMode == StickerMode.DECAL && hitCell != null && hitFace != null ? imageHudInfo() : null;
    }

    public HudOverlayInfo imageHudInfo() {
        DecalParams d = state.localDecalParams();
        if (d != null && !state.isFreeCamActive()) {
            return new HudOverlayInfo(
                    KEY_DECAL_HUD,
                    List.of(
                            String.format(Locale.ROOT, "%.2f", d.width()),
                            String.format(Locale.ROOT, "%.2f", d.height()),
                            String.format(Locale.ROOT, "%.0f", d.rotationDegrees())),
                    COLOR_HUD_BG,
                    COLOR_HUD_DECAL_TEXT);
        }
        return null;
    }

    // ==================== 9 Window Parameter Fields & Parsing ====================

    /** Steps a single numeric {@link WindowField} by {@code sign * field.step()} (e.g. {@code -1} or {@code +1}). */
    public static WindowParams stepWindowParam(WindowParams base, WindowField field, int directionSign) {
        Objects.requireNonNull(base, "base");
        if (field == null || !field.isNumeric() || directionSign == 0) {
            return base;
        }
        return stepWindowParam(base, field, field.step() * directionSign);
    }

    /** Steps a single numeric {@link WindowField} by an explicit {@code delta}. */
    public static WindowParams stepWindowParam(WindowParams base, WindowField field, float delta) {
        Objects.requireNonNull(base, "base");
        if (field == null || !field.isNumeric() || !Float.isFinite(delta) || delta == 0f) {
            return base;
        }
        return switch (field) {
            case GLASS_ALPHA -> new WindowParams(base.frameColorRgb(), base.glassColorRgb(), base.glassAlpha() + delta,
                    base.frameThickness(), base.cornerRadius(), base.width(), base.height(), base.offsetU(), base.offsetV(), base.motion());
            case FRAME_THICKNESS -> new WindowParams(base.frameColorRgb(), base.glassColorRgb(), base.glassAlpha(),
                    base.frameThickness() + delta, base.cornerRadius(), base.width(), base.height(), base.offsetU(), base.offsetV(), base.motion());
            case CORNER_RADIUS -> new WindowParams(base.frameColorRgb(), base.glassColorRgb(), base.glassAlpha(),
                    base.frameThickness(), base.cornerRadius() + delta, base.width(), base.height(), base.offsetU(), base.offsetV(), base.motion());
            case WIDTH -> base.withSize(base.width() + delta, base.height());
            case HEIGHT -> base.withSize(base.width(), base.height() + delta);
            case OFFSET_U -> base.withOffset(base.offsetU() + delta, base.offsetV());
            case OFFSET_V -> base.withOffset(base.offsetU(), base.offsetV() + delta);
            default -> base;
        };
    }

    /** Legacy numeric-index step helper ({@code 0..4} for ModeScreen, {@code 0..6} for EditorScreen). */
    public static WindowParams stepWindowParamByIndex(WindowParams base, int numericIndex, float delta) {
        WindowField field = WindowField.fromNumericIndex(numericIndex);
        return field == null ? base : stepWindowParam(base, field, delta);
    }

    /**
     * A live numeric form can briefly pass through a very small width or height while typing.
     * Keep the requested trim dimensions separate from the clamped preview until the next sync.
     */
    public static final class WindowNumberInput {
        private float thickness;
        private float radius;

        public WindowNumberInput(WindowParams initial) {
            thickness = initial.frameThickness();
            radius = initial.cornerRadius();
        }

        public Optional<WindowParams> edit(WindowParams current, WindowField field, String text) {
            if (!field.isNumeric()) throw new IllegalArgumentException("Expected numeric field");
            float value = parseFloat(text.replace(',', '.'), Float.NaN);
            if (!Float.isFinite(value)) return Optional.empty();
            if (field == WindowField.WIDTH || field == WindowField.HEIGHT) {
                if (value < WindowParams.MIN_SIZE || value > WindowParams.MAX_SIZE) return Optional.empty();
                return Optional.of(new WindowParams(current.frameColorRgb(), current.glassColorRgb(),
                        current.glassAlpha(), thickness, radius,
                        field == WindowField.WIDTH ? value : current.width(),
                        field == WindowField.HEIGHT ? value : current.height(),
                        current.offsetU(), current.offsetV(), current.motion()));
            }
            if (field == WindowField.FRAME_THICKNESS) thickness = value;
            if (field == WindowField.CORNER_RADIUS) radius = value;
            return Optional.of(parseWindowField(current, field, Float.toString(value)));
        }
    }

    /** Preserve untouched fields at full precision even if a text box displays a rounded value. */
    public static WindowParams parseWindowField(WindowParams current, WindowField field, String value) {
        return parseEditorWindowParams(current,
                field == WindowField.FRAME_COLOR ? value : null,
                field == WindowField.GLASS_COLOR ? value : null,
                field == WindowField.GLASS_ALPHA ? value : null,
                field == WindowField.FRAME_THICKNESS ? value : null,
                field == WindowField.CORNER_RADIUS ? value : null,
                field == WindowField.WIDTH ? value : null,
                field == WindowField.HEIGHT ? value : null,
                field == WindowField.OFFSET_U ? value : null,
                field == WindowField.OFFSET_V ? value : null);
    }

    /** Parses the 7 {@code StickerModeScreen} inputs while preserving {@code fallback.offsetU()/offsetV()}. */
    public static WindowParams parseModeWindowParams(WindowParams fallback,
                                                     String frameColor, String glassColor,
                                                     String glassAlpha, String frameThickness, String cornerRadius,
                                                     String width, String height) {
        WindowParams cur = fallback == null ? WindowParams.DEFAULT : fallback;
        return new WindowParams(
                parseColor(frameColor, cur.frameColorRgb()),
                parseColor(glassColor, cur.glassColorRgb()),
                parseFloat(glassAlpha, cur.glassAlpha()),
                parseFloat(frameThickness, cur.frameThickness()),
                parseFloat(cornerRadius, cur.cornerRadius()),
                parseFloat(width, cur.width()),
                parseFloat(height, cur.height()),
                cur.offsetU(),
                cur.offsetV(), cur.motion());
    }

    /** Parses all 9 {@code StickerEditorScreen} inputs verbatim to {@code StickerEditorScreen.applyFieldsLive}. */
    public static WindowParams parseEditorWindowParams(WindowParams fallback,
                                                       String frameColor, String glassColor,
                                                       String glassAlpha, String frameThickness, String cornerRadius,
                                                       String width, String height,
                                                       String offsetU, String offsetV) {
        WindowParams cur = fallback == null ? WindowParams.DEFAULT : fallback;
        return new WindowParams(
                parseColor(frameColor, cur.frameColorRgb()),
                parseColor(glassColor, cur.glassColorRgb()),
                parseFloat(glassAlpha, cur.glassAlpha()),
                parseFloat(frameThickness, cur.frameThickness()),
                parseFloat(cornerRadius, cur.cornerRadius()),
                parseFloat(width, cur.width()),
                parseFloat(height, cur.height()),
                parseFloat(offsetU, cur.offsetU()),
                parseFloat(offsetV, cur.offsetV()), cur.motion());
    }

    public static String formatColor(int rgb) {
        return String.format(Locale.ROOT, "#%06X", rgb & 0x00FFFFFF);
    }

    public static String formatFloat(float value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    public static int parseColor(String raw, int fallback) {
        if (raw == null) return fallback & 0x00FFFFFF;
        try {
            String t = raw.trim();
            if (t.startsWith("#")) t = t.substring(1);
            return Integer.parseInt(t, 16) & 0x00FFFFFF;
        } catch (Exception e) {
            return fallback & 0x00FFFFFF;
        }
    }

    public static float parseFloat(String raw, float fallback) {
        if (raw == null) return fallback;
        try {
            float v = Float.parseFloat(raw.trim());
            return Float.isFinite(v) ? v : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    /** Applies the 7 {@code StickerModeScreen} window inputs into {@link #state()}. */
    public WindowParams applyModeWindowInputs(String frameColor, String glassColor,
                                              String glassAlpha, String frameThickness, String cornerRadius,
                                              String width, String height) {
        WindowParams next = parseModeWindowParams(state.windowParams(),
                frameColor, glassColor, glassAlpha, frameThickness, cornerRadius, width, height);
        state.setWindowParams(next);
        return next;
    }

    /** Steps a {@code StickerModeScreen} numeric field by {@code directionSign * field.step()}. */
    public WindowParams stepModeWindowField(WindowField field, int directionSign) {
        WindowParams next = stepWindowParam(state.windowParams(), field, directionSign);
        state.setWindowParams(next);
        return next;
    }

    public WindowParams stepModeWindowFieldByIndex(int numericIndex, float delta) {
        WindowParams next = stepWindowParamByIndex(state.windowParams(), numericIndex, delta);
        state.setWindowParams(next);
        return next;
    }

    /**
     * Parses all 9 {@code StickerEditorScreen} fields and updates the active Free-Camera entry when changed.
     * Returns {@link Optional#empty()} if no Free-Camera session is active or values are unchanged.
     */
    public Optional<StickerEntry> applyEditorWindowInputs(String frameColor, String glassColor,
                                                          String glassAlpha, String frameThickness, String cornerRadius,
                                                          String width, String height,
                                                          String offsetU, String offsetV) {
        StickerEntry entry = state.editingEntry();
        if (entry == null) return Optional.empty();
        WindowParams cur = entry.window();
        WindowParams next = parseEditorWindowParams(cur,
                frameColor, glassColor, glassAlpha, frameThickness, cornerRadius, width, height, offsetU, offsetV);
        if (next.equals(cur)) {
            return Optional.empty();
        }
        return Optional.ofNullable(updateEditingWindow(next));
    }

    /** Steps any numeric field of the actively edited Free-Camera window by {@code directionSign * field.step()}. */
    public Optional<StickerEntry> stepEditingWindowField(WindowField field, int directionSign) {
        StickerEntry entry = state.editingEntry();
        if (entry == null) return Optional.empty();
        WindowParams next = stepWindowParam(entry.window(), field, directionSign);
        return Optional.ofNullable(updateEditingWindow(next));
    }

    public Optional<StickerEntry> stepEditingWindowFieldByIndex(int numericIndex, float delta) {
        StickerEntry entry = state.editingEntry();
        if (entry == null) return Optional.empty();
        WindowParams next = stepWindowParamByIndex(entry.window(), numericIndex, delta);
        return Optional.ofNullable(updateEditingWindow(next));
    }

    // ==================== Free-Camera Session, WASD, Mouse Look, Panel Drag & 4-Arrow Gizmo ====================

    public synchronized void startFreeCam(StickerEntry entry) {
        gizmoDragStartUv = null;
        draggingPanel = false;
        cachedSurfaceOffset = 0.0;
        state.startFreeCam(entry);
    }

    public StickerEntry updateEditingWindow(WindowParams next) {
        return state.updateEditingEntry(next);
    }

    /**
     * Stops the active Free-Camera session, optionally applying the final entry optimistically into the
     * local chunk index, and returns the saved entry so the caller can commit it to the server.
     */
    public synchronized StickerEntry stopFreeCam(boolean commitOptimistically) {
        gizmoDragStartUv = null;
        draggingPanel = false;
        StickerEntry saved = state.stopFreeCam();
        if (commitOptimistically && saved != null) {
            applyOptimisticLocalEntry(saved);
        }
        return saved;
    }

    /**
     * Advances Free-Camera position by one tick using WASD + Space/Left-Shift at {@value #FREE_CAM_MOVE_SPEED}
     * blocks/tick, verbatim to {@code StickerEditorScreen.tick} (L164-177).
     */
    public boolean tickFreeCamMovement(boolean forward, boolean backward,
                                       boolean right, boolean left,
                                       boolean up, boolean down,
                                       boolean textInputFocused) {
        if (!state.isFreeCamActive() || textInputFocused) {
            return false;
        }
        double fwd = (forward ? 1.0 : 0.0) - (backward ? 1.0 : 0.0);
        double strafe = (right ? 1.0 : 0.0) - (left ? 1.0 : 0.0);
        double vert = (up ? 1.0 : 0.0) - (down ? 1.0 : 0.0);
        if (fwd == 0.0 && strafe == 0.0 && vert == 0.0) {
            return false;
        }
        double yawRad = Math.toRadians(state.camYaw());
        double pitchRad = Math.toRadians(state.camPitch());
        Vec look = new Vec(
                -Math.sin(yawRad) * Math.cos(pitchRad),
                -Math.sin(pitchRad),
                Math.cos(yawRad) * Math.cos(pitchRad));
        Vec rightVec = new Vec(-Math.cos(yawRad), 0.0, -Math.sin(yawRad));
        Vec delta = look.scale(fwd * FREE_CAM_MOVE_SPEED)
                .add(rightVec.scale(strafe * FREE_CAM_MOVE_SPEED))
                .add(new Vec(0.0, vert * FREE_CAM_MOVE_SPEED, 0.0));
        state.setCamPos(state.camPos().add(delta));
        return true;
    }

    /** Toggles pointer liberation vs camera-look lock (right-click in {@code StickerEditorScreen}). */
    public boolean toggleCursorUnlocked() {
        return state.toggleCursorUnlocked();
    }

    /** Applies mouse-look deltas ({@value #MOUSE_LOOK_SENSITIVITY} deg/px) when camera look is locked. */
    public boolean applyMouseLookDelta(double dx, double dy) {
        if (!state.isFreeCamActive() || state.isCursorUnlocked()) {
            return false;
        }
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) {
            return false;
        }
        state.setCamAngles(
                state.camYaw() + (float) (dx * MOUSE_LOOK_SENSITIVITY),
                state.camPitch() + (float) (dy * MOUSE_LOOK_SENSITIVITY));
        return true;
    }

    public synchronized double cachedSurfaceOffset() {
        return cachedSurfaceOffset;
    }

    public synchronized void setCachedSurfaceOffset(double surfaceOffset) {
        if (Double.isFinite(surfaceOffset)) {
            this.cachedSurfaceOffset = surfaceOffset;
        }
    }

    // ---- Draggable Floating Panel State ----

    public synchronized int panelX() { return panelX; }
    public synchronized int panelY() { return panelY; }
    public synchronized boolean isDraggingPanel() { return draggingPanel; }

    public synchronized void setPanelPosition(int x, int y) {
        this.panelX = x;
        this.panelY = y;
    }

    public synchronized void setPanelSize(int width, int height) {
        panelWidth = Math.max(1, width);
        panelHeight = Math.max(EDITOR_TITLE_H, height);
    }

    public synchronized boolean isPointInPanelTitleBar(double mouseX, double mouseY) {
        return mouseX >= panelX && mouseX <= panelX + panelWidth
                && mouseY >= panelY && mouseY <= panelY + EDITOR_TITLE_H;
    }

    public synchronized boolean isPointInPanel(double mouseX, double mouseY) {
        return mouseX >= panelX && mouseX <= panelX + panelWidth
                && mouseY >= panelY && mouseY <= panelY + panelHeight;
    }

    public synchronized boolean beginPanelDrag(double mouseX, double mouseY) {
        if (!Double.isFinite(mouseX) || !Double.isFinite(mouseY) || !isPointInPanelTitleBar(mouseX, mouseY)) {
            return false;
        }
        draggingPanel = true;
        dragOffX = (int) mouseX - panelX;
        dragOffY = (int) mouseY - panelY;
        return true;
    }

    public synchronized boolean dragPanel(double mouseX, double mouseY, int screenWidth, int screenHeight) {
        if (!draggingPanel || !Double.isFinite(mouseX) || !Double.isFinite(mouseY)) {
            return false;
        }
        int maxX = Math.max(0, screenWidth - panelWidth);
        int maxY = Math.max(0, screenHeight - panelHeight);
        panelX = Math.max(0, Math.min(maxX, (int) mouseX - dragOffX));
        panelY = Math.max(0, Math.min(maxY, (int) mouseY - dragOffY));
        return true;
    }

    public synchronized boolean endPanelDrag() {
        if (!draggingPanel) {
            return false;
        }
        draggingPanel = false;
        return true;
    }

    // ---- Ray-to-Window-Plane & 4-Arrow Gizmo Picking / Axis-Constrained Drag ----

    public UV rayToWindowPlane(double mouseX, double mouseY, int viewportWidth, int viewportHeight, double fovDegrees) {
        return rayToWindowPlane(mouseX, mouseY, viewportWidth, viewportHeight, fovDegrees, cachedSurfaceOffset);
    }

    /**
     * Casts a perspective ray from the active Free-Camera through screen pixel {@code (mouseX, mouseY)}
     * and intersects it with the edited window's facing plane at {@code surfaceOutwardOffset},
     * verbatim to {@code StickerEditorScreen.rayToWindowPlane}.
     */
    public UV rayToWindowPlane(double mouseX, double mouseY, int viewportWidth, int viewportHeight,
                               double fovDegrees, double surfaceOutwardOffset) {
        StickerEntry entry = state.editingEntry();
        if (entry == null
                || !Double.isFinite(mouseX) || !Double.isFinite(mouseY)
                || !Double.isFinite(fovDegrees) || fovDegrees <= 0.0 || fovDegrees >= 180.0) {
            return null;
        }
        double safeOffset = Double.isFinite(surfaceOutwardOffset) ? surfaceOutwardOffset : 0.0;
        double w = Math.max(1, viewportWidth);
        double h = Math.max(1, viewportHeight);
        double fov = Math.toRadians(fovDegrees);
        double aspect = w / h;
        double ndcX = (mouseX / w) * 2.0 - 1.0;
        double ndcY = 1.0 - (mouseY / h) * 2.0;
        double tanHalf = Math.tan(fov * 0.5);
        double yawRad = Math.toRadians(state.camYaw());
        double pitchRad = Math.toRadians(state.camPitch());
        Vec forward = normalize(new Vec(
                -Math.sin(yawRad) * Math.cos(pitchRad),
                -Math.sin(pitchRad),
                Math.cos(yawRad) * Math.cos(pitchRad)));
        Vec worldUp = new Vec(0.0, 1.0, 0.0);
        Vec rawRight = forward.cross(worldUp);
        Vec right = rawRight.lengthSquared() > 1e-12
                ? rawRight.scale(1.0 / rawRight.length())
                : new Vec(-Math.cos(yawRad), 0.0, -Math.sin(yawRad));
        Vec up = normalize(right.cross(forward));
        Vec dir = normalize(forward
                .add(right.scale(ndcX * tanHalf * aspect))
                .add(up.scale(ndcY * tanHalf)));
        return StickerPlaneMath.intersectPlane(
                entry.anchorCell(), entry.facing(), safeOffset, state.camPos(), dir);
    }

    /**
     * Hit-tests a plane UV point against the 4 directional arrow gizmos ({@code arrowLen=0.35, hitR=0.16}),
     * verbatim to {@code StickerEditorScreen.pickGizmo}.
     */
    public static GizmoAxis pickGizmoAtUv(WindowParams w, UV uv) {
        if (w == null || uv == null) return GizmoAxis.NONE;
        double cx = w.offsetU();
        double cy = w.offsetV();
        double hw = w.width() * 0.5;
        double hh = w.height() * 0.5;
        double halfLen = GIZMO_PICK_ARROW_LEN * 0.5;
        if (near(uv, cx, cy + hh + halfLen, GIZMO_PICK_HIT_RADIUS)) return GizmoAxis.UP;
        if (near(uv, cx, cy - hh - halfLen, GIZMO_PICK_HIT_RADIUS)) return GizmoAxis.DOWN;
        if (near(uv, cx - hw - halfLen, cy, GIZMO_PICK_HIT_RADIUS)) return GizmoAxis.LEFT;
        if (near(uv, cx + hw + halfLen, cy, GIZMO_PICK_HIT_RADIUS)) return GizmoAxis.RIGHT;
        return GizmoAxis.NONE;
    }

    public GizmoAxis pickGizmo(double mouseX, double mouseY, int viewportWidth, int viewportHeight, double fovDegrees) {
        return pickGizmo(mouseX, mouseY, viewportWidth, viewportHeight, fovDegrees, cachedSurfaceOffset);
    }

    public GizmoAxis pickGizmo(double mouseX, double mouseY, int viewportWidth, int viewportHeight,
                               double fovDegrees, double surfaceOutwardOffset) {
        StickerEntry entry = state.editingEntry();
        if (entry == null) return GizmoAxis.NONE;
        UV uv = rayToWindowPlane(mouseX, mouseY, viewportWidth, viewportHeight, fovDegrees, surfaceOutwardOffset);
        return pickGizmoAtUv(entry.window(), uv);
    }

    /** Updates hovered gizmo axis when cursor is unlocked and not currently dragging; returns {@code true} if changed. */
    public synchronized boolean updateGizmoHover(double mouseX, double mouseY,
                                                 int viewportWidth, int viewportHeight, double fovDegrees) {
        if (!state.isCursorUnlocked() || state.draggingAxis() != GizmoAxis.NONE || draggingPanel) {
            return false;
        }
        GizmoAxis prev = state.hoveredAxis();
        GizmoAxis next = pickGizmo(mouseX, mouseY, viewportWidth, viewportHeight, fovDegrees);
        if (prev != next) {
            state.setHoveredAxis(next);
            return true;
        }
        return false;
    }

    /** Begins an axis-constrained 3D arrow gizmo drag on left-click; returns {@code true} if an arrow was hit. */
    public synchronized boolean beginGizmoDrag(double mouseX, double mouseY,
                                               int viewportWidth, int viewportHeight, double fovDegrees) {
        if (!state.isFreeCamActive() || !state.isCursorUnlocked()) {
            return false;
        }
        StickerEntry entry = state.editingEntry();
        UV uv = rayToWindowPlane(mouseX, mouseY, viewportWidth, viewportHeight, fovDegrees);
        if (entry == null || uv == null) {
            return false;
        }
        GizmoAxis hit = pickGizmoAtUv(entry.window(), uv);
        if (hit == GizmoAxis.NONE) {
            return false;
        }
        state.setDraggingAxis(hit);
        gizmoDragStartUv = uv;
        gizmoStartOffU = entry.window().offsetU();
        gizmoStartOffV = entry.window().offsetV();
        return true;
    }

    /**
     * Continues an active 3D arrow gizmo drag constrained strictly to the dragged axis
     * (LEFT/RIGHT -> {@code offsetU}, UP/DOWN -> {@code offsetV}), verbatim to {@code StickerEditorScreen.mouseDragged}.
     */
    public synchronized boolean updateGizmoDrag(double mouseX, double mouseY,
                                                int viewportWidth, int viewportHeight, double fovDegrees) {
        GizmoAxis axis = state.draggingAxis();
        if (axis == GizmoAxis.NONE || gizmoDragStartUv == null) {
            return false;
        }
        StickerEntry entry = state.editingEntry();
        UV uv = rayToWindowPlane(mouseX, mouseY, viewportWidth, viewportHeight, fovDegrees);
        if (entry == null || uv == null) {
            return false;
        }
        float du = (float) (uv.u() - gizmoDragStartUv.u());
        float dv = (float) (uv.v() - gizmoDragStartUv.v());
        float nextU = axis.isHorizontal() ? gizmoStartOffU + du : gizmoStartOffU;
        float nextV = axis.isVertical() ? gizmoStartOffV + dv : gizmoStartOffV;
        state.updateEditingEntry(entry.window().withOffset(nextU, nextV));
        return true;
    }

    /** Ends an active gizmo drag and returns the updated entry ready for immediate commit. */
    public synchronized Optional<StickerEntry> endGizmoDrag() {
        if (state.draggingAxis() == GizmoAxis.NONE) {
            return Optional.empty();
        }
        state.setDraggingAxis(GizmoAxis.NONE);
        gizmoDragStartUv = null;
        return Optional.ofNullable(state.editingEntry());
    }

    // ==================== 4-Arrow Gizmo Geometry & API-6 Channel E Overlays ====================

    /** Exact gizmo arrow ARGB color verbatim to {@code StickerWorldRenderer.drawArrowGizmos}. */
    public static int arrowColor(GizmoAxis axis, GizmoAxis activeAxis) {
        if (axis == null || axis == GizmoAxis.NONE) return 0;
        if (axis == activeAxis) return COLOR_GIZMO_ACTIVE;
        return axis.isVertical() ? COLOR_GIZMO_VERTICAL : COLOR_GIZMO_HORIZONTAL;
    }

    /**
     * Builds the exact world-space shaft quads and arrowhead triangles for all 4 directional editor arrows
     * (UP, DOWN, LEFT, RIGHT), verbatim to {@code StickerWorldRenderer.drawArrowGizmos} + {@code drawArrow}.
     */
    public static List<ArrowGeometry> buildArrowGeometries(StickerEntry entry, GizmoAxis activeAxis,
                                                           double surfaceOutwardOffset) {
        if (entry == null || entry.mode() != StickerMode.WINDOW) return List.of();
        double safeOffset = Double.isFinite(surfaceOutwardOffset) ? surfaceOutwardOffset : 0.0;
        Cell pos = entry.anchorCell();
        Face face = entry.facing();
        WindowParams w = entry.window();
        double cx = w.offsetU();
        double cy = w.offsetV();
        double hw = w.width() * 0.5;
        double hh = w.height() * 0.5;
        double bias = safeOffset + GIZMO_SURFACE_BIAS;
        Vec normal = StickerPlaneMath.outward(face);

        List<ArrowGeometry> arrows = new ArrayList<>(4);
        arrows.add(buildSingleArrow(GizmoAxis.UP, arrowColor(GizmoAxis.UP, activeAxis),
                pos, face, cx, cy + hh + GIZMO_ARROW_GAP, 0.0, 1.0, normal, bias));
        arrows.add(buildSingleArrow(GizmoAxis.DOWN, arrowColor(GizmoAxis.DOWN, activeAxis),
                pos, face, cx, cy - hh - GIZMO_ARROW_GAP, 0.0, -1.0, normal, bias));
        arrows.add(buildSingleArrow(GizmoAxis.LEFT, arrowColor(GizmoAxis.LEFT, activeAxis),
                pos, face, cx - hw - GIZMO_ARROW_GAP, cy, -1.0, 0.0, normal, bias));
        arrows.add(buildSingleArrow(GizmoAxis.RIGHT, arrowColor(GizmoAxis.RIGHT, activeAxis),
                pos, face, cx + hw + GIZMO_ARROW_GAP, cy, 1.0, 0.0, normal, bias));
        return List.copyOf(arrows);
    }

    private static ArrowGeometry buildSingleArrow(GizmoAxis axis, int color, Cell pos, Face face,
                                                  double sx, double sy, double dx, double dy,
                                                  Vec normal, double bias) {
        double px = -dy;
        double py = dx;
        Vec s0 = StickerPlaneMath.unproject(pos, face, sx + px * GIZMO_SHAFT_HALF_WIDTH, sy + py * GIZMO_SHAFT_HALF_WIDTH, bias);
        Vec s1 = StickerPlaneMath.unproject(pos, face, sx - px * GIZMO_SHAFT_HALF_WIDTH, sy - py * GIZMO_SHAFT_HALF_WIDTH, bias);
        Vec s2 = StickerPlaneMath.unproject(pos, face, sx + dx * GIZMO_SHAFT_LEN - px * GIZMO_SHAFT_HALF_WIDTH,
                sy + dy * GIZMO_SHAFT_LEN - py * GIZMO_SHAFT_HALF_WIDTH, bias);
        Vec s3 = StickerPlaneMath.unproject(pos, face, sx + dx * GIZMO_SHAFT_LEN + px * GIZMO_SHAFT_HALF_WIDTH,
                sy + dy * GIZMO_SHAFT_LEN + py * GIZMO_SHAFT_HALF_WIDTH, bias);

        Vec h0 = StickerPlaneMath.unproject(pos, face, sx + dx * GIZMO_SHAFT_LEN + px * GIZMO_HEAD_HALF_WIDTH,
                sy + dy * GIZMO_SHAFT_LEN + py * GIZMO_HEAD_HALF_WIDTH, bias);
        Vec h1 = StickerPlaneMath.unproject(pos, face, sx + dx * GIZMO_SHAFT_LEN - px * GIZMO_HEAD_HALF_WIDTH,
                sy + dy * GIZMO_SHAFT_LEN - py * GIZMO_HEAD_HALF_WIDTH, bias);
        Vec tip = StickerPlaneMath.unproject(pos, face, sx + dx * GIZMO_TOTAL_ARROW_LEN,
                sy + dy * GIZMO_TOTAL_ARROW_LEN, bias);
        Vec baseCenter = StickerPlaneMath.unproject(pos, face, sx, sy, bias);
        return new ArrowGeometry(axis, color, s0, s1, s2, s3, h0, h1, tip, baseCenter, normal);
    }

    /** Triangulates the 4 exact directional arrow gizmos into an API-6 {@link ProceduralMeshSpec}. */
    public static ProceduralMeshSpec buildArrowGizmoMesh(String geometryId, long revision,
                                                         StickerEntry entry, GizmoAxis activeAxis,
                                                         double surfaceOutwardOffset) {
        List<ArrowGeometry> arrows = buildArrowGeometries(entry, activeAxis, surfaceOutwardOffset);
        if (arrows.isEmpty()) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(arrows.size() * 3);
        int fid = 0;
        for (ArrowGeometry a : arrows) {
            Vec n = a.normal();
            tris.add(new ProceduralMeshSpec.Tri(fid++,
                    a.shaft0().x(), a.shaft0().y(), a.shaft0().z(), n.x(), n.y(), n.z(), 0.0, 0.0,
                    a.shaft1().x(), a.shaft1().y(), a.shaft1().z(), n.x(), n.y(), n.z(), 1.0, 0.0,
                    a.shaft2().x(), a.shaft2().y(), a.shaft2().z(), n.x(), n.y(), n.z(), 1.0, 1.0,
                    "solid", a.argbColor(), true));
            tris.add(new ProceduralMeshSpec.Tri(fid++,
                    a.shaft0().x(), a.shaft0().y(), a.shaft0().z(), n.x(), n.y(), n.z(), 0.0, 0.0,
                    a.shaft2().x(), a.shaft2().y(), a.shaft2().z(), n.x(), n.y(), n.z(), 1.0, 1.0,
                    a.shaft3().x(), a.shaft3().y(), a.shaft3().z(), n.x(), n.y(), n.z(), 0.0, 1.0,
                    "solid", a.argbColor(), true));
            tris.add(new ProceduralMeshSpec.Tri(fid++,
                    a.head0().x(), a.head0().y(), a.head0().z(), n.x(), n.y(), n.z(), 0.0, 0.0,
                    a.head1().x(), a.head1().y(), a.head1().z(), n.x(), n.y(), n.z(), 1.0, 0.0,
                    a.tip().x(), a.tip().y(), a.tip().z(), n.x(), n.y(), n.z(), 0.5, 1.0,
                    "solid", a.argbColor(), true));
        }
        return ProceduralMeshSpec.temporary(geometryId, revision, tris);
    }

    /**
     * Builds the API-6 Channel E {@link GizmoOverlaySubmission} for the Free-Camera window editor:
     * 4 cyan border line segments + 4 directional {@link GizmoOverlaySubmission.Kind#ARROW} gizmos.
     */
    public static GizmoOverlaySubmission buildEditorGizmoOverlay(StickerEntry entry, GizmoAxis activeAxis,
                                                                 double surfaceOutwardOffset) {
        if (entry == null || entry.mode() != StickerMode.WINDOW) {
            return buildClearEditorGizmoOverlay();
        }
        double safeOffset = Double.isFinite(surfaceOutwardOffset) ? surfaceOutwardOffset : 0.0;
        Cell cell = entry.anchorCell();
        Face face = entry.facing();
        WindowParams w = entry.window();
        double cx = w.offsetU();
        double cy = w.offsetV();
        double hw = w.width() * 0.5;
        double hh = w.height() * 0.5;
        double off = safeOffset + GIZMO_SURFACE_BIAS;

        List<GizmoPrimitive> prims = new ArrayList<>(8);
        Vec p0 = StickerPlaneMath.unproject(cell, face, cx - hw, cy - hh, off);
        Vec p1 = StickerPlaneMath.unproject(cell, face, cx + hw, cy - hh, off);
        Vec p2 = StickerPlaneMath.unproject(cell, face, cx + hw, cy + hh, off);
        Vec p3 = StickerPlaneMath.unproject(cell, face, cx - hw, cy + hh, off);
        prims.add(GizmoPrimitive.line(p0, p1, COLOR_EDITOR_BORDER, 2.5f, false));
        prims.add(GizmoPrimitive.line(p1, p2, COLOR_EDITOR_BORDER, 2.5f, false));
        prims.add(GizmoPrimitive.line(p2, p3, COLOR_EDITOR_BORDER, 2.5f, false));
        prims.add(GizmoPrimitive.line(p3, p0, COLOR_EDITOR_BORDER, 2.5f, false));

        for (ArrowGeometry a : buildArrowGeometries(entry, activeAxis, safeOffset)) {
            prims.add(new GizmoPrimitive(
                    GizmoOverlaySubmission.Kind.ARROW,
                    a.baseCenter(),
                    a.tip(),
                    a.normal(),
                    a.argbColor(),
                    3.0f,
                    false));
        }
        return new GizmoOverlaySubmission(GIZMO_CHANNEL_EDITOR, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, prims);
    }

    /** Clears the Free-Camera editor gizmo channel in API-6 Channel E. */
    public static GizmoOverlaySubmission buildClearEditorGizmoOverlay() {
        return new GizmoOverlaySubmission(GIZMO_CHANNEL_EDITOR, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of());
    }

    /**
     * Builds the API-6 Channel E overlay for WINDOW placement preview (rounded-rectangle outline +
     * optional Ctrl 16x16 precision grid), verbatim to {@code StickerWorldRenderer.drawClippedWindowPreview}
     * and {@code drawGrid16Overlay}.
     */
    public static GizmoOverlaySubmission buildPlacementPreviewOverlay(StickerEntry preview, boolean showGrid16,
                                                                      double surfaceOutwardOffset) {
        return buildPlacementPreviewOverlay(GIZMO_CHANNEL_PREVIEW, preview, showGrid16, surfaceOutwardOffset);
    }

    public static GizmoOverlaySubmission buildPlacementPreviewOverlay(String channelId, StickerEntry preview,
                                                                      boolean showGrid16, double surfaceOutwardOffset) {
        String channel = (channelId == null || channelId.isBlank()) ? GIZMO_CHANNEL_PREVIEW : channelId;
        if (preview == null || preview.mode() != StickerMode.WINDOW) {
            return new GizmoOverlaySubmission(channel, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of());
        }
        Cell anchor = preview.anchorCell();
        Face face = preview.facing();
        WindowParams w = preview.window();
        double hw = w.width() * 0.5;
        double hh = w.height() * 0.5;
        double rOut = Math.min(w.effectiveCornerRadius(), Math.min(hw, hh));
        int steps = StickerWindowPreviewClipper.defaultCornerSteps(w);
        List<UV> loop = StickerPlaneMath.sampleRoundedRect(w.offsetU(), w.offsetV(), hw, hh, rOut, steps);

        double safeOffset = Double.isFinite(surfaceOutwardOffset) ? surfaceOutwardOffset : 0.0;
        List<GizmoPrimitive> prims = new ArrayList<>(loop.size() + (showGrid16 ? 34 : 0));
        double outlineBias = safeOffset + OUTLINE_SURFACE_BIAS;
        for (int i = 0; i < loop.size(); i++) {
            UV a = loop.get(i);
            UV b = loop.get((i + 1) % loop.size());
            Vec pa = StickerPlaneMath.unproject(anchor, face, a.u(), a.v(), outlineBias);
            Vec pb = StickerPlaneMath.unproject(anchor, face, b.u(), b.v(), outlineBias);
            prims.add(GizmoPrimitive.line(pa, pb, COLOR_WINDOW_OUTLINE, 2.0f, true));
        }

        if (showGrid16) {
            double gridBias = safeOffset + GRID16_SURFACE_BIAS;
            for (int i = 0; i <= 16; i++) {
                double c = i / 16.0 - 0.5;
                int col = (i == 0 || i == 8 || i == 16) ? COLOR_GRID16_MAJOR : COLOR_GRID16_MINOR;
                Vec va = StickerPlaneMath.unproject(anchor, face, c, -0.5, gridBias);
                Vec vb = StickerPlaneMath.unproject(anchor, face, c, 0.5, gridBias);
                prims.add(GizmoPrimitive.line(va, vb, col, 1.5f, true));
                Vec ha = StickerPlaneMath.unproject(anchor, face, -0.5, c, gridBias);
                Vec hb = StickerPlaneMath.unproject(anchor, face, 0.5, c, gridBias);
                prims.add(GizmoPrimitive.line(ha, hb, col, 1.5f, true));
            }
        }
        return new GizmoOverlaySubmission(channel, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, prims);
    }

    public static GizmoOverlaySubmission buildClearPlacementPreviewOverlay(String channelId) {
        String channel = (channelId == null || channelId.isBlank()) ? GIZMO_CHANNEL_PREVIEW : channelId;
        return new GizmoOverlaySubmission(channel, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of());
    }

    /** Builds a ready-to-submit API-6 {@link RenderSubmission} for the active Free-Camera editor gizmos. */
    public RenderSubmission buildEditorGizmoSubmission(double surfaceOutwardOffset) {
        GizmoOverlaySubmission overlay = state.isFreeCamActive()
                ? buildEditorGizmoOverlay(state.editingEntry(), state.activeGizmoAxis(), surfaceOutwardOffset)
                : buildClearEditorGizmoOverlay();
        return RenderSubmission.builder(SOURCE_EDITOR_GIZMO, gizmoFrameSeq.incrementAndGet(), 0.0f)
                .addGizmoOverlay(overlay)
                .build();
    }

    /** Builds a ready-to-submit API-6 {@link RenderSubmission} clearing the editor gizmo channel. */
    public RenderSubmission buildClearEditorGizmoSubmission() {
        return RenderSubmission.builder(SOURCE_EDITOR_GIZMO, gizmoFrameSeq.incrementAndGet(), 0.0f)
                .addGizmoOverlay(buildClearEditorGizmoOverlay())
                .build();
    }

    // ==================== Client Chunk Index & Channel F State ====================

    public void onChunkSync(int chunkX, int chunkZ, Collection<StickerEntry> entries) {
        index.replaceChunk(chunkX, chunkZ, entries);
        decalRevision.incrementAndGet();
        cutoutEpoch.incrementAndGet();
    }

    public boolean onChunkUnload(int chunkX, int chunkZ) {
        List<StickerEntry> removed = index.removeChunk(chunkX, chunkZ);
        if (removed.isEmpty()) {
            return false;
        }
        decalRevision.incrementAndGet();
        cutoutEpoch.incrementAndGet();
        return true;
    }

    public void applyOptimisticLocalEntry(StickerEntry entry) {
        if (entry == null) return;
        index.upsert(entry);
        decalRevision.incrementAndGet();
        if (entry.mode() == StickerMode.WINDOW) {
            cutoutEpoch.incrementAndGet();
        }
    }

    public List<StickerEntry> applyOptimisticLocalRemoval(Cell pos, Face facing) {
        List<StickerEntry> removed = index.removeTouching(pos, facing);
        if (!removed.isEmpty()) {
            decalRevision.incrementAndGet();
            cutoutEpoch.incrementAndGet();
        }
        return removed;
    }

    public StickerEntry liveOverride() {
        return liveOverride;
    }

    public void setLiveOverride(StickerEntry entry) {
        liveOverride = (entry != null && entry.mode() == StickerMode.WINDOW) ? entry : null;
        cutoutEpoch.incrementAndGet();
    }

    public boolean invalidateWorldCutouts() {
        if (!hasAnyWorldWindows()) {
            return false;
        }
        cutoutEpoch.incrementAndGet();
        return true;
    }

    /** Clears all per-world/session chunk data and active Free-Camera session (on world unload / disconnect). */
    public synchronized void clearAll() {
        index.clear();
        gizmoDragStartUv = null;
        draggingPanel = false;
        state.stopFreeCam();
        liveOverride = null;
        decalRevision.incrementAndGet();
        cutoutEpoch.incrementAndGet();
    }

    /** Returns all client-cached stickers — BOTH {@link StickerMode#WINDOW} and {@link StickerMode#DECAL}. */
    public List<StickerEntry> allEntries() {
        return index.allEntries();
    }

    /** Returns all stickers (BOTH WINDOW and DECAL) overlapping inclusive bounds {@code [min, max]}. */
    public List<StickerEntry> entriesInRegion(Cell min, Cell max) {
        return index.entriesInRegion(min, max);
    }

    public List<StickerEntry> allWindows() {
        return index.allWindows();
    }

    public List<StickerEntry> allDecals() {
        return index.allDecals();
    }

    public boolean hasAnyWorldWindows() {
        return liveOverride != null || index.hasAnyWindows();
    }

    public Optional<StickerEntry> findExact(Cell pos, Face facing) {
        return index.findExact(pos, facing);
    }

    public Optional<StickerEntry> findTouching(Cell pos, Face facing, StickerMode filterMode) {
        return index.findTouching(pos, facing, filterMode);
    }

    public boolean hasStickerTouching(Cell pos, Face facing) {
        return index.hasStickerTouching(pos, facing);
    }

    /** Returns all world WINDOW stickers affecting {@code pos}, seamlessly applying any active live override. */
    public List<StickerEntry> worldWindowStickersTouching(Cell pos) {
        return index.entriesAffecting(pos, liveOverride, StickerMode.WINDOW);
    }

    /**
     * Builds the complete Channel F {@link OpeningCutoutSubmission} list for all world WINDOW stickers
     * plus the active transient Free-Camera override (if any).
     */
    public List<OpeningCutoutSubmission> buildWorldChannelFOpenings() {
        StickerEntry ov = liveOverride;
        AnchorKey ovKey = ov != null ? ov.anchorKey() : null;
        List<StickerEntry> windows = index.allWindows();
        if (windows.isEmpty() && ov == null) {
            return List.of();
        }
        List<OpeningCutoutSubmission> openings = new ArrayList<>(windows.size() + (ov != null ? 1 : 0));
        long baseId = cutoutEpoch.get() << 20;
        long seq = 1L;
        for (StickerEntry entry : windows) {
            if (ovKey != null && ovKey.equals(entry.anchorKey())) {
                continue;
            }
            openings.add(entry.toChannelFSubmission(0L, baseId | (seq++)));
        }
        if (ov != null) {
            openings.add(ov.toChannelFSubmission(0L, baseId | (seq++)).withTransient(true));
        }
        return List.copyOf(openings);
    }

    // ==================== Internal Helpers ====================

    private static boolean near(UV p, double tx, double ty, double r) {
        double dx = p.u() - tx;
        double dy = p.v() - ty;
        return dx * dx + dy * dy <= r * r;
    }

    private static boolean isFiniteVec(Vec v) {
        return v != null && Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }

    private static Vec normalize(Vec v) {
        double len = v.length();
        return len > 1e-12 ? v.scale(1.0 / len) : Vec.ZERO;
    }
}
