package willow.train.hexie.custom;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlacePlacementController;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.FreePaintOmniGeometry;
import willow.train.hexie.custom.paint.FreePaintRoofGeometry;
import willow.train.hexie.custom.paint.PaintFaceMath;
import willow.train.hexie.custom.paint.PaintTypes.PaintBackMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper;
import willow.train.hexie.custom.workbench.ExternalModelImporter;
import willow.train.hexie.custom.workbench.ModelWorkbenchSessionManager;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.OpeningCutoutSubmission;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;

/**
 * Z9-B pure-Java API-6 scene emitter covering all 4 HeXie custom systems:
 * <ul>
 *   <li><b>FreePaint</b>: 6-face flat panels, 9-slot 3-zone parametric roofs, translucent assist-extend
 *       ghost previews ({@code alpha=155}), coplanar ghost placement solver, and item framing poses.</li>
 *   <li><b>FreePlace</b>: 3-axis YXZ Euler furniture/equipment frames and translucent ghost frames.</li>
 *   <li><b>ModelWorkbench</b>: hierarchical Blockbench/OBJ/JSON/glTF scene meshes, legacy v1 non-glass
 *       guard, double-sided translucent back-face emission, {@code .TgPcDx.png} specular-alpha detection
 *       &amp; smooth Channel B texture normalization, empty anchor pedestal, split static/door root
 *       compilation, and shared moving-door {@link RenderPose}/{@link ActionGroupFrame} emission.</li>
 *   <li><b>FreeSticker</b>: Sutherland-Hodgman clipped parametric window previews (both 2D host rects and
 *       3D sloped/curved surface quads), clipped planar decals, 16×16 precision grid gizmo, 4-arrow edit
 *       gizmo, batch preview contour gizmo, and Channel F cutout submissions.</li>
 * </ul>
 *
 * <p>Zero Minecraft, loader, JOML, LWJGL, or renderer-internal dependencies; consumed identically by
 * static worlds, running carriages, and GUI viewports via API-6 Channels A–F.</p>
 */
public final class CustomSceneEmitter {

    // ==================== FreePaint Constants ====================

    public static final String DEFAULT_FP_FRONT_TEX_ID = "paint:builtin_25g_front";
    public static final String DEFAULT_FP_BACK_TEX_ID = "paint:builtin_25g_back";
    private static final String[] ROOF_TEXTURES = java.util.Arrays.stream(RoofPaintSlot.values())
            .map(slot -> "paint:builtin_roof_" + slot.name().toLowerCase(Locale.ROOT)).toArray(String[]::new);
    private static final String[] OMNI_TEXTURES = java.util.Arrays.stream(PaintFace.values())
            .map(face -> "paint:builtin_omni_" + face.name().toLowerCase(Locale.ROOT)).toArray(String[]::new);

    /** Translucent alpha matching {@code FreePaintGhostPreviewRenderer} (L159, L188). */
    public static final int GHOST_PREVIEW_ALPHA = 155;
    public static final int GHOST_PREVIEW_TINT_ARGB = (GHOST_PREVIEW_ALPHA << 24) | 0xFFFFFF;
    public static final double PANEL_STEP_EPS = 1e-6;
    public static final double CRH2_PANEL_STEP_EPS = 1.0 / 64.0;

    // ==================== ModelWorkbench Constants ====================

    /** Blockbench {@code alphaTest = 0.05} threshold ({@code round(0.05 * 255) = 13}), verbatim to {@code ModelWorkbenchGroups:615}. */
    public static final int CUTOUT_ALPHA_THRESHOLD_BYTE = 13;
    /** Continuous mid-alpha band used to detect {@code .TgPcDx.png} specular-in-alpha maps ({@code ModelWorkbenchGroups:641}). */
    public static final int SPECULAR_MID_ALPHA_MIN = 16;
    public static final int SPECULAR_MID_ALPHA_MAX = 235;
    public static final String WORKBENCH_SMOOTH_OPAQUE_PREFIX = "paint:sm_";
    public static final String WORKBENCH_SMOOTH_TRANSLUCENT_PREFIX = "paint:sm_tr_";
    /** Target cube extent inside the normalized {@code [0..1]^3} item slot (leaves clean padding under GUI isometric rotation). */
    public static final float WORKBENCH_ITEM_TARGET_FIT = 0.86f;
    private static final double WORKBENCH_ITEM_MIN_SPAN = 1e-4;

    // ==================== FreeSticker Constants ====================

    public static final double STICKER_DECAL_WORLD_BIAS = 0.003;
    public static final double STICKER_DECAL_PREVIEW_BIAS = 0.007;
    public static final int STICKER_DECAL_WORLD_TINT = 0xFFFFFFFF;
    public static final int STICKER_DECAL_PREVIEW_TINT = 0xCCFFFFFF;

    public static final double STICKER_GRID16_EXTRA_BIAS = 0.008;
    public static final int STICKER_GRID16_MAJOR_ARGB = 0xCC66D9FF;
    public static final int STICKER_GRID16_MINOR_ARGB = 0x55FFFFFF;

    public static final double STICKER_ARROW_EXTRA_BIAS = 0.025;
    public static final int STICKER_ARROW_ACTIVE_ARGB = 0xFFFFEE44;
    public static final int STICKER_ARROW_VERTICAL_ARGB = 0xEE44DD55;
    public static final int STICKER_ARROW_HORIZONTAL_ARGB = 0xEEEE4444;
    public static final double STICKER_ARROW_GAP = 0.06;
    public static final double STICKER_ARROW_SHAFT_LEN = 0.20;
    public static final double STICKER_ARROW_SHAFT_HALF = 0.035;
    public static final double STICKER_ARROW_HEAD_LEN = 0.14;
    public static final double STICKER_ARROW_HEAD_HALF = 0.09;

    public static final int ARROW_AXIS_NONE = 0;
    public static final int ARROW_AXIS_UP = 1;
    public static final int ARROW_AXIS_DOWN = 2;
    public static final int ARROW_AXIS_LEFT = 3;
    public static final int ARROW_AXIS_RIGHT = 4;

    private static final double DECAL_CLIP_EPSILON = 1e-7;

    /** Solved coplanar assist-extend target matching {@code FreePaintGhostPreviewRenderer} (L91-139). */
    public record FreePaintGhostPlacement(Cell targetCell, Face direction, int step) {
        public FreePaintGhostPlacement {
            Objects.requireNonNull(targetCell, "targetCell");
            Objects.requireNonNull(direction, "direction");
            if (step < 1) {
                throw new IllegalArgumentException("step must be >= 1: " + step);
            }
        }
    }

    /**
     * Pure-Java uniform scale + centering transform fitting a ModelWorkbench scene's combined bounds
     * strictly inside {@code [0..1]^3} centered at {@code (0.5, 0.5, 0.5)}.
     */
    public record WorkbenchItemFitTransform(
            float scale,
            float offsetX,
            float offsetY,
            float offsetZ,
            AABB sourceBounds
    ) {
        public WorkbenchItemFitTransform {
            Objects.requireNonNull(sourceBounds, "sourceBounds");
        }

        /** Converts this fit transform to a {@link RenderPose} representing {@code p' = p * scale + offset}. */
        public RenderPose toRenderPose() {
            return RenderPose.scaled(
                    new Vec(offsetX, offsetY, offsetZ),
                    Quat.IDENTITY,
                    new Vec(scale, scale, scale));
        }

        /** Converts this fit transform to a {@link Mat4} representing {@code T(offset) * S(scale)}. */
        public Mat4 toMatrix() {
            return Mat4.translation(offsetX, offsetY, offsetZ).mul(Mat4.scale(scale, scale, scale));
        }

        /** Transforms a point from workbench local space into auto-fitted {@code [0..1]^3} item-slot space. */
        public Vec apply(Vec point) {
            Objects.requireNonNull(point, "point");
            return new Vec(
                    point.x() * scale + offsetX,
                    point.y() * scale + offsetY,
                    point.z() * scale + offsetZ);
        }
    }

    private CustomSceneEmitter() {}

    // =========================================================================
    // 1. FreePaint: Panels, Roofs, Ghost Previews, and Item Framing
    // =========================================================================

    public static String defaultRoofSlotTexId(RoofPaintSlot slot) {
        return ROOF_TEXTURES[slot.ordinal()];
    }

    public static String defaultOmniFaceTexId(PaintFace face) {
        PaintFace f = face != null ? face : PaintFace.FRONT;
        return OMNI_TEXTURES[f.ordinal()];
    }

    /** Shared ordering for the carriage, world, plot and preview texture submissions. */
    public static void forEachPaintDefault(Map<String, DynamicTextureSpec> textures, boolean roof, boolean omni,
                                           BiConsumer<String, DynamicTextureSpec> sink) {
        if (textures == null || textures.isEmpty()) return;
        emitDefault(textures, DEFAULT_FP_FRONT_TEX_ID, sink);
        emitDefault(textures, DEFAULT_FP_BACK_TEX_ID, sink);
        if (roof) for (String id : ROOF_TEXTURES) emitDefault(textures, id, sink);
        if (omni) for (String id : OMNI_TEXTURES) emitDefault(textures, id, sink);
    }

    private static void emitDefault(Map<String, DynamicTextureSpec> textures, String id,
                                    BiConsumer<String, DynamicTextureSpec> sink) {
        DynamicTextureSpec spec = textures.get(id);
        if (spec != null) sink.accept(id, spec);
    }

    public static ProceduralMeshSpec buildFreePaintPanelMesh(String geometryId, long revision,
                                                             double ox, double oy, double oz,
                                                             Face facing, PanelConfig cfg,
                                                             Predicate<String> hasTexture) {
        PanelConfig safe = cfg != null ? cfg : PanelConfig.DEFAULT;
        return buildFreePaintPanelMesh(geometryId, revision, ox, oy, oz, facing, safe,
                safe.minAlongNormal(), safe.maxAlongNormal(), hasTexture);
    }

    public static ProceduralMeshSpec buildFreePaintPanelMesh(String geometryId, long revision,
                                                             double ox, double oy, double oz,
                                                             Face facing, FreePaintPanelCellData cellData,
                                                             Predicate<String> hasTexture) {
        return buildFreePaintPanelMesh(geometryId, revision, ox, oy, oz, facing,
                PanelConfig.fromCellData(cellData), hasTexture);
    }

    public static ProceduralMeshSpec buildFreePaintPanelMesh(String geometryId, long revision,
                                                             double ox, double oy, double oz,
                                                             Face facing, PanelConfig cfg,
                                                             double minN, double maxN,
                                                             Predicate<String> hasTexture) {
        return buildFreePaintPanelMeshInternal(
                geometryId, revision, ox, oy, oz, facing, cfg, minN, maxN, hasTexture, 255, false);
    }

    /** Translucent assist-extend ghost preview mesh for a FreePaint panel (default {@code alpha=155}). */
    public static ProceduralMeshSpec buildFreePaintPanelGhostMesh(String geometryId, long revision,
                                                                  double ox, double oy, double oz,
                                                                  Face facing, PanelConfig cfg,
                                                                  Predicate<String> hasTexture) {
        PanelConfig safe = cfg != null ? cfg : PanelConfig.DEFAULT;
        return buildFreePaintPanelGhostMesh(geometryId, revision, ox, oy, oz, facing, safe,
                safe.minAlongNormal(), safe.maxAlongNormal(), GHOST_PREVIEW_ALPHA, hasTexture);
    }

    public static ProceduralMeshSpec buildFreePaintPanelGhostMesh(String geometryId, long revision,
                                                                  double ox, double oy, double oz,
                                                                  Face facing, PanelConfig cfg,
                                                                  double minN, double maxN, int alpha,
                                                                  Predicate<String> hasTexture) {
        return buildFreePaintPanelMeshInternal(
                geometryId, revision, ox, oy, oz, facing, cfg, minN, maxN, hasTexture, alpha, true);
    }

    /**
     * Pure-Java item mesh for {@code hexie:free_paint_panel} verbatim to {@code FreePaintPanelItemRenderer}:
     * rendered facing {@code NORTH}, centering slab depth around {@code 0.5} when {@code guiSlot == true}
     * so extreme {@code depthOffset} never shifts inventory icons out of their slot.
     */
    public static ProceduralMeshSpec buildFreePaintPanelItemMesh(String geometryId, long revision,
                                                                 PanelConfig cfg, boolean guiSlot,
                                                                 Predicate<String> hasTexture) {
        PanelConfig safe = cfg != null ? cfg : PanelConfig.DEFAULT;
        double minN = safe.minAlongNormal();
        double maxN = safe.maxAlongNormal();
        if (guiSlot) {
            double half = (maxN - minN) * 0.5;
            minN = 0.5 - half;
            maxN = 0.5 + half;
        }
        return buildFreePaintPanelMesh(geometryId, revision, 0.0, 0.0, 0.0, Face.NORTH, safe, minN, maxN, hasTexture);
    }

    public static ActionGroupFrame buildFreePaintPanelGhostFrame(long groupId, long revision,
                                                                 Cell targetCell, String geometryId) {
        Objects.requireNonNull(targetCell, "targetCell");
        return new ActionGroupFrame(
                groupId, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                revision, RenderPose.translated(targetCell.x(), targetCell.y(), targetCell.z()), Optional.empty(),
                List.of(ModelPartRef.of(geometryId, "procedural")),
                InstanceParams.DEFAULT);
    }

    public static long panelSignature(PanelConfig cfg) {
        return cfg == null ? 0L : cfg.renderSignature();
    }

    public static ProceduralMeshSpec buildFreePaintRoofMesh(String geometryId, long revision,
                                                            Face facing, RoofConfig cfg, boolean acOpen,
                                                            Predicate<String> hasTexture) {
        return buildFreePaintRoofMesh(geometryId, revision, 0.0, 0.0, 0.0, facing, cfg, acOpen, hasTexture);
    }

    public static ProceduralMeshSpec buildFreePaintRoofMesh(String geometryId, long revision,
                                                            double ox, double oy, double oz,
                                                            Face facing, RoofConfig cfg, boolean acOpen,
                                                            Predicate<String> hasTexture) {
        return buildFreePaintRoofMeshInternal(
                geometryId, revision, ox, oy, oz, facing, cfg, acOpen, hasTexture, 255, false);
    }

    public static ProceduralMeshSpec buildFreePaintRoofMesh(String geometryId, long revision,
                                                            Face facing, FreePaintRoofCellData cellData,
                                                            boolean acOpen, Predicate<String> hasTexture) {
        return buildFreePaintRoofMesh(geometryId, revision, facing,
                RoofConfig.fromCellData(cellData), acOpen, hasTexture);
    }

    /** Translucent assist-extend ghost preview mesh for a FreePaint roof (default {@code alpha=155}). */
    public static ProceduralMeshSpec buildFreePaintRoofGhostMesh(String geometryId, long revision,
                                                                 Face facing, RoofConfig cfg, boolean acOpen,
                                                                 Predicate<String> hasTexture) {
        return buildFreePaintRoofGhostMesh(geometryId, revision, 0.0, 0.0, 0.0,
                facing, cfg, acOpen, GHOST_PREVIEW_ALPHA, hasTexture);
    }

    public static ProceduralMeshSpec buildFreePaintRoofGhostMesh(String geometryId, long revision,
                                                                 double ox, double oy, double oz,
                                                                 Face facing, RoofConfig cfg, boolean acOpen,
                                                                 int alpha, Predicate<String> hasTexture) {
        return buildFreePaintRoofMeshInternal(
                geometryId, revision, ox, oy, oz, facing, cfg, acOpen, hasTexture, alpha, true);
    }

    /** Pure-Java item mesh for {@code hexie:free_paint_roof} facing {@code SOUTH} with closed AC cutout. */
    public static ProceduralMeshSpec buildFreePaintRoofItemMesh(String geometryId, long revision,
                                                                RoofConfig cfg, Predicate<String> hasTexture) {
        return buildFreePaintRoofMesh(geometryId, revision, Face.SOUTH, cfg, false, hasTexture);
    }

    /**
     * Pure-Java item framing pose verbatim to {@code FreePaintRoofItemRenderer.renderByItem} (L78-89):
     * fits the 1.56-wide roof cleanly inside the 16×16 GUI slot regardless of {@code wallHeight}/{@code verticalOffset}.
     */
    public static RenderPose buildFreePaintRoofItemPose(RoofConfig cfg, boolean guiSlot) {
        RoofConfig safe = cfg != null ? cfg : RoofConfig.DEFAULT;
        if (guiSlot) {
            double totalH = (18.2 + (safe.wallHeight() - 5.0)) / 16.0;
            double scale = Math.min(0.62, 0.92 / Math.max(1.0, totalH));
            double centerY = (totalH * 0.5) + (safe.verticalOffset() / 16.0);
            Vec translation = new Vec(
                    0.5 - 0.30 * scale,
                    0.5 - centerY * scale,
                    0.5 - 0.50 * scale);
            return RenderPose.scaled(translation, Quat.IDENTITY, new Vec(scale, scale, scale));
        }
        return RenderPose.scaled(
                new Vec(0.18, -safe.verticalOffset() / 16.0, 0.0),
                Quat.IDENTITY,
                new Vec(0.68, 0.68, 0.68));
    }

    public static ActionGroupFrame buildFreePaintRoofGhostFrame(long groupId, long revision,
                                                                Cell targetCell, String geometryId) {
        Objects.requireNonNull(targetCell, "targetCell");
        return new ActionGroupFrame(
                groupId, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                revision, RenderPose.translated(targetCell.x(), targetCell.y(), targetCell.z()), Optional.empty(),
                List.of(ModelPartRef.of(geometryId, "procedural")),
                InstanceParams.DEFAULT);
    }

    /**
     * Pure-Java coplanar assist-extend placement solver verbatim to {@code FreePaintGhostPreviewRenderer} (L91-139).
     * Orders candidate directions in the panel/roof's plane by proximity of {@code worldHitLocation} to the
     * corresponding {@code sourceBounds} edge, computes exact multi-block step separation using
     * {@value #CRH2_PANEL_STEP_EPS} or {@value #PANEL_STEP_EPS}, and returns the first replaceable cell.
     */
    public static Optional<FreePaintGhostPlacement> resolveFreePaintGhostPlacement(
            Cell sourceRoot,
            Face sourceFacing,
            AABB sourceBounds,
            AABB targetBounds,
            Vec worldHitLocation,
            boolean isRoof,
            boolean crh2PanelTolerance,
            Predicate<Cell> isReplaceable) {
        if (sourceRoot == null || sourceFacing == null || sourceBounds == null || targetBounds == null
                || worldHitLocation == null || isReplaceable == null) {
            return Optional.empty();
        }
        double lx = worldHitLocation.x() - sourceRoot.x();
        double ly = worldHitLocation.y() - sourceRoot.y();
        double lz = worldHitLocation.z() - sourceRoot.z();
        if (!Double.isFinite(lx) || !Double.isFinite(ly) || !Double.isFinite(lz)) {
            return Optional.empty();
        }

        List<Face> candidates = new ArrayList<>(4);
        for (Face d : Face.values()) {
            if (sameAxis(d, sourceFacing)) {
                continue;
            }
            if (isRoof && (d == Face.UP || d == Face.DOWN)) {
                continue;
            }
            candidates.add(d);
        }
        candidates.sort(Comparator.comparingDouble(d -> {
            double coord = axisCoord(d, lx, ly, lz);
            double edge = isPositiveFace(d) ? maxOnAxis(sourceBounds, d) : minOnAxis(sourceBounds, d);
            return Math.abs(coord - edge);
        }));

        double eps = crh2PanelTolerance ? CRH2_PANEL_STEP_EPS : PANEL_STEP_EPS;
        for (Face d : candidates) {
            double separation = isPositiveFace(d)
                    ? (maxOnAxis(sourceBounds, d) - minOnAxis(targetBounds, d))
                    : (maxOnAxis(targetBounds, d) - minOnAxis(sourceBounds, d));
            int step = Math.max(1, (int) Math.ceil(separation - eps));
            Cell cand = new Cell(
                    sourceRoot.x() + d.dx() * step,
                    sourceRoot.y() + d.dy() * step,
                    sourceRoot.z() + d.dz() * step);
            if (isReplaceable.test(cand)) {
                return Optional.of(new FreePaintGhostPlacement(cand, d, step));
            }
        }
        return Optional.empty();
    }

    public static long roofSignature(RoofConfig cfg) {
        return cfg == null ? 0L : cfg.renderSignature();
    }

    public static long omniSignature(OmniConfig cfg) {
        return cfg == null ? 0L : cfg.renderSignature();
    }

    public static ProceduralMeshSpec buildFreePaintOmniMesh(String geometryId, long revision,
                                                            Face facing, OmniConfig cfg,
                                                            Predicate<String> hasTexture) {
        return buildFreePaintOmniMesh(geometryId, revision, 0.0, 0.0, 0.0, facing, cfg, hasTexture);
    }

    public static ProceduralMeshSpec buildFreePaintOmniMesh(String geometryId, long revision,
                                                            double ox, double oy, double oz,
                                                            Face facing, OmniConfig cfg,
                                                            Predicate<String> hasTexture) {
        return buildFreePaintOmniMeshInternal(geometryId, revision, ox, oy, oz, facing, cfg, hasTexture, 255, false);
    }

    public static ProceduralMeshSpec buildFreePaintOmniMesh(String geometryId, long revision,
                                                            Face facing, FreePaintOmniCellData cellData,
                                                            Predicate<String> hasTexture) {
        return buildFreePaintOmniMesh(geometryId, revision, facing, OmniConfig.fromCellData(cellData), hasTexture);
    }

    public static ProceduralMeshSpec buildFreePaintOmniGhostMesh(String geometryId, long revision,
                                                                 Face facing, OmniConfig cfg,
                                                                 Predicate<String> hasTexture) {
        return buildFreePaintOmniGhostMesh(geometryId, revision, 0.0, 0.0, 0.0, facing, cfg, GHOST_PREVIEW_ALPHA, hasTexture);
    }

    public static ProceduralMeshSpec buildFreePaintOmniGhostMesh(String geometryId, long revision,
                                                                 double ox, double oy, double oz,
                                                                 Face facing, OmniConfig cfg, int alpha,
                                                                 Predicate<String> hasTexture) {
        return buildFreePaintOmniMeshInternal(geometryId, revision, ox, oy, oz, facing, cfg, hasTexture, alpha, true);
    }

    public static ProceduralMeshSpec buildFreePaintOmniItemMesh(String geometryId, long revision,
                                                                OmniConfig cfg, boolean guiSlot,
                                                                Predicate<String> hasTexture) {
        OmniConfig safe = cfg != null ? cfg : OmniConfig.DEFAULT;
        OmniConfig itemCfg = guiSlot ? safe.alignCenter() : safe;
        return buildFreePaintOmniMesh(geometryId, revision, Face.SOUTH, itemCfg, hasTexture);
    }

    public static RenderPose buildFreePaintOmniItemPose(OmniConfig cfg, boolean guiSlot) {
        OmniConfig safe = cfg != null ? cfg : OmniConfig.DEFAULT;
        double maxSpan = Math.max(16.0, Math.max(safe.sizeX(), Math.max(safe.sizeY(), safe.sizeZ()))) / 16.0;
        if (guiSlot) {
            double scale = Math.min(1.0, 1.0 / maxSpan);
            Vec t = new Vec(0.5 - 0.5 * scale, 0.5 - 0.5 * scale, 0.5 - 0.5 * scale);
            return RenderPose.scaled(t, Quat.IDENTITY, new Vec(scale, scale, scale));
        }
        double scale = Math.min(1.0, 1.15 / maxSpan);
        double offScale = scale;
        Vec t = new Vec(
                0.5 - (0.5 + safe.offsetX() / 16.0) * offScale,
                0.5 - (0.5 + safe.offsetY() / 16.0) * offScale,
                0.5 - (0.5 + safe.offsetZ() / 16.0) * offScale);
        return RenderPose.scaled(t, Quat.IDENTITY, new Vec(scale, scale, scale));
    }

    public static ActionGroupFrame buildFreePaintOmniGhostFrame(long groupId, long revision,
                                                                Cell targetCell, String geometryId) {
        Objects.requireNonNull(targetCell, "targetCell");
        return new ActionGroupFrame(
                groupId, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                revision, RenderPose.translated(targetCell.x(), targetCell.y(), targetCell.z()), Optional.empty(),
                List.of(ModelPartRef.of(geometryId, "procedural")),
                InstanceParams.DEFAULT);
    }

    private static ProceduralMeshSpec buildFreePaintOmniMeshInternal(
            String geometryId, long revision,
            double ox, double oy, double oz,
            Face facing, OmniConfig cfg,
            Predicate<String> hasTexture,
            int alpha, boolean translucent) {
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(12);
        appendFreePaintOmniTrianglesInternal(ox, oy, oz, facing, cfg, hasTexture, alpha, translucent, tris);
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    private static void appendFreePaintOmniTrianglesInternal(
            double ox, double oy, double oz,
            Face facing, OmniConfig cfg,
            Predicate<String> hasTexture,
            int alpha, boolean translucent,
            List<ProceduralMeshSpec.Tri> tris) {
        OmniConfig safe = cfg != null ? cfg : OmniConfig.DEFAULT;
        Predicate<String> texPred = hasTexture != null ? hasTexture : h -> false;
        int clampedAlpha = Math.max(0, Math.min(255, alpha));
        int texArgb = (clampedAlpha << 24) | 0xFFFFFF;
        String passSuffix = translucent ? ":translucent" : ":cutout";

        List<FreePaintOmniGeometry.Quad> quads = FreePaintOmniGeometry.buildQuads(facing, safe);
        int fid = tris.size() >> 1;
        for (FreePaintOmniGeometry.Quad q : quads) {
            PaintFace face = q.face();
            String hash = safe.effectiveHash(face);
            String mat;
            if (!hash.isEmpty() && texPred.test(hash)) {
                mat = "paint:" + hash + passSuffix;
            } else {
                String defId = defaultOmniFaceTexId(face);
                mat = translucent ? (defId + ":translucent") : defId;
            }
            tris.add(new ProceduralMeshSpec.Tri(fid,
                    ox + q.x0(), oy + q.y0(), oz + q.z0(), q.nx(), q.ny(), q.nz(), q.u0(), q.v0(),
                    ox + q.x1(), oy + q.y1(), oz + q.z1(), q.nx(), q.ny(), q.nz(), q.u1(), q.v1(),
                    ox + q.x2(), oy + q.y2(), oz + q.z2(), q.nx(), q.ny(), q.nz(), q.u2(), q.v2(),
                    mat, texArgb, translucent));
            tris.add(new ProceduralMeshSpec.Tri(fid++,
                    ox + q.x0(), oy + q.y0(), oz + q.z0(), q.nx(), q.ny(), q.nz(), q.u0(), q.v0(),
                    ox + q.x2(), oy + q.y2(), oz + q.z2(), q.nx(), q.ny(), q.nz(), q.u2(), q.v2(),
                    ox + q.x3(), oy + q.y3(), oz + q.z3(), q.nx(), q.ny(), q.nz(), q.u3(), q.v3(),
                    mat, texArgb, translucent));
        }
    }

    private static ProceduralMeshSpec buildFreePaintPanelMeshInternal(
            String geometryId, long revision,
            double ox, double oy, double oz,
            Face facing, PanelConfig cfg,
            double minN, double maxN,
            Predicate<String> hasTexture,
            int alpha, boolean translucent) {
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(12);
        appendFreePaintPanelTrianglesInternal(
                ox, oy, oz, facing, cfg, minN, maxN, hasTexture, alpha, translucent, tris);
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    private static void appendFreePaintPanelTrianglesInternal(
            double ox, double oy, double oz,
            Face facing, PanelConfig cfg,
            double minN, double maxN,
            Predicate<String> hasTexture,
            int alpha, boolean translucent,
            List<ProceduralMeshSpec.Tri> tris) {
        PanelConfig safe = cfg != null ? cfg : PanelConfig.DEFAULT;
        Face dir = facing != null ? facing : Face.NORTH;
        Predicate<String> texPred = hasTexture != null ? hasTexture : h -> false;

        int clampedAlpha = Math.max(0, Math.min(255, alpha));
        int texArgb = (clampedAlpha << 24) | 0xFFFFFF;
        int edgeArgb = (clampedAlpha << 24) | (safe.edgeColorRgb() & 0xFFFFFF);
        String passSuffix = translucent ? ":translucent" : ":cutout";

        int faceId = tris.size() >> 1;
        boolean mirrorBackU = safe.backMode() == PaintBackMode.MIRROR_FRONT;

        for (PaintFace pf : PaintFace.values()) {
            String hash = safe.effectiveHash(pf);
            String mat;
            int argb = texArgb;
            double u0 = 0.0;
            double u1 = pf.maxU(safe.thickness());
            double v0 = 0.0;
            double v1 = pf.maxV(safe.thickness());

            if (!hash.isEmpty() && texPred.test(hash)) {
                mat = "paint:" + hash + passSuffix;
            } else if (pf == PaintFace.FRONT) {
                mat = translucent ? (DEFAULT_FP_FRONT_TEX_ID + ":translucent") : DEFAULT_FP_FRONT_TEX_ID;
            } else if (pf == PaintFace.BACK) {
                mat = translucent ? (DEFAULT_FP_BACK_TEX_ID + ":translucent") : DEFAULT_FP_BACK_TEX_ID;
            } else {
                mat = "solid";
                argb = edgeArgb;
                u1 = 1.0;
                v1 = 1.0;
            }
            if (pf == PaintFace.BACK && mirrorBackU) {
                double tmp = u0;
                u0 = u1;
                u1 = tmp;
            }
            double[] c = PaintFaceMath.localQuadCorners(dir, pf, minN, maxN);
            Face wf = PaintFaceMath.worldFace(dir, pf);
            double nx = wf.dx(), ny = wf.dy(), nz = wf.dz();
            tris.add(new ProceduralMeshSpec.Tri(faceId,
                    ox + c[0], oy + c[1], oz + c[2], nx, ny, nz, u0, v0,
                    ox + c[3], oy + c[4], oz + c[5], nx, ny, nz, u0, v1,
                    ox + c[6], oy + c[7], oz + c[8], nx, ny, nz, u1, v1,
                    mat, argb, translucent));
            tris.add(new ProceduralMeshSpec.Tri(faceId++,
                    ox + c[0], oy + c[1], oz + c[2], nx, ny, nz, u0, v0,
                    ox + c[6], oy + c[7], oz + c[8], nx, ny, nz, u1, v1,
                    ox + c[9], oy + c[10], oz + c[11], nx, ny, nz, u1, v0,
                    mat, argb, translucent));
        }
    }

    private static ProceduralMeshSpec buildFreePaintRoofMeshInternal(
            String geometryId, long revision,
            double ox, double oy, double oz,
            Face facing, RoofConfig cfg, boolean acOpen,
            Predicate<String> hasTexture,
            int alpha, boolean translucent) {
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(16);
        appendFreePaintRoofTrianglesInternal(ox, oy, oz, facing, cfg, acOpen, hasTexture, alpha, translucent, tris);
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    private static void appendFreePaintRoofTrianglesInternal(
            double ox, double oy, double oz,
            Face facing, RoofConfig cfg, boolean acOpen,
            Predicate<String> hasTexture,
            int alpha, boolean translucent,
            List<ProceduralMeshSpec.Tri> tris) {
        RoofConfig safe = cfg != null ? cfg : RoofConfig.DEFAULT;
        Predicate<String> texPred = hasTexture != null ? hasTexture : h -> false;

        int clampedAlpha = Math.max(0, Math.min(255, alpha));
        int texArgb = (clampedAlpha << 24) | 0xFFFFFF;
        int gutterArgb = (clampedAlpha << 24) | (safe.gutterColorRgb() & 0xFFFFFF);
        int edgeArgb = (clampedAlpha << 24) | (safe.edgeColorRgb() & 0xFFFFFF);
        String passSuffix = translucent ? ":translucent" : ":cutout";

        List<FreePaintRoofGeometry.Quad> quads = FreePaintRoofGeometry.buildQuads(facing, safe, acOpen);
        int fid = tris.size() >> 1;
        for (FreePaintRoofGeometry.Quad q : quads) {
            RoofPaintSlot slot = q.slot();
            String hash = slot != null ? safe.hash(slot) : "";
            String mat;
            int argb = texArgb;
            if (q.kind() == FreePaintRoofGeometry.QuadKind.SLOT_TEXTURE && slot != null) {
                if (!hash.isEmpty() && texPred.test(hash)) {
                    mat = "paint:" + hash + passSuffix;
                } else {
                    String defId = defaultRoofSlotTexId(slot);
                    mat = translucent ? (defId + ":translucent") : defId;
                }
            } else if (q.kind() == FreePaintRoofGeometry.QuadKind.GUTTER_SOLID) {
                mat = "solid";
                argb = gutterArgb;
            } else {
                mat = "solid";
                argb = edgeArgb;
            }
            tris.add(new ProceduralMeshSpec.Tri(fid,
                    ox + q.x0(), oy + q.y0(), oz + q.z0(), q.nx(), q.ny(), q.nz(), q.u0(), q.v0(),
                    ox + q.x1(), oy + q.y1(), oz + q.z1(), q.nx(), q.ny(), q.nz(), q.u1(), q.v1(),
                    ox + q.x2(), oy + q.y2(), oz + q.z2(), q.nx(), q.ny(), q.nz(), q.u2(), q.v2(),
                    mat, argb, translucent));
            tris.add(new ProceduralMeshSpec.Tri(fid++,
                    ox + q.x0(), oy + q.y0(), oz + q.z0(), q.nx(), q.ny(), q.nz(), q.u0(), q.v0(),
                    ox + q.x2(), oy + q.y2(), oz + q.z2(), q.nx(), q.ny(), q.nz(), q.u2(), q.v2(),
                    ox + q.x3(), oy + q.y3(), oz + q.z3(), q.nx(), q.ny(), q.nz(), q.u3(), q.v3(),
                    mat, argb, translucent));
        }
    }

    // =========================================================================
    // 2. FreePlace: Rigid Pose & ActionGroupFrame Emitters
    // =========================================================================

    /** Computes the exact FreePlace rigid {@link RenderPose} around cell center {@code (0.5, 0.5, 0.5)}. */
    public static RenderPose computeFreePlacePose(Cell cell, FreePlaceConfig cfg) {
        Objects.requireNonNull(cell, "cell");
        FreePlaceConfig safe = cfg != null ? cfg : FreePlaceConfig.DEFAULT;
        Quat rot = Quat.fromEulerYXZ(
                Math.toRadians(-safe.yaw()),
                Math.toRadians(safe.pitch()),
                Math.toRadians(safe.roll()));
        Vec rotCenter = rot.rotate(new Vec(-0.5, -0.5, -0.5));
        Vec t = new Vec(
                cell.x() + 0.5 + safe.offsetX() + rotCenter.x(),
                cell.y() + 0.5 + safe.offsetY() + rotCenter.y(),
                cell.z() + 0.5 + safe.offsetZ() + rotCenter.z());
        return RenderPose.rigid(t, rot);
    }

    public static ActionGroupFrame buildFreePlaceFrame(long groupId, long revision, Cell cell,
                                                       FreePlaceConfig cfg, String blockGeometryId) {
        return buildFreePlaceFrame(
                groupId, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                revision, cell, cfg, blockGeometryId, InstanceParams.DEFAULT);
    }

    public static ActionGroupFrame buildFreePlaceFrame(long groupId, long revision, Cell cell,
                                                       FreePlaceCellData cellData, String blockGeometryId) {
        return buildFreePlaceFrame(groupId, revision, cell, FreePlaceConfig.fromCellData(cellData), blockGeometryId);
    }

    public static ActionGroupFrame buildFreePlaceFrame(long groupId, long parentGroupId,
                                                       ActionGroupFrame.GroupKind kind, long revision,
                                                       Cell cell, FreePlaceConfig cfg,
                                                       String blockGeometryId, InstanceParams params) {
        Objects.requireNonNull(kind, "kind");
        InstanceParams effectiveParams = params != null ? params : InstanceParams.DEFAULT;
        return new ActionGroupFrame(
                groupId, parentGroupId, kind,
                revision, computeFreePlacePose(cell, cfg), Optional.empty(),
                List.of(ModelPartRef.of(blockGeometryId, "atlas:blocks")), effectiveParams);
    }

    /** Translucent ghost placement frame matching {@link FreePlacePlacementController#GHOST_TINT_ARGB}. */
    public static ActionGroupFrame buildFreePlaceGhostFrame(long groupId, long revision, Cell cell,
                                                            FreePlaceConfig cfg, String blockGeometryId) {
        return buildFreePlaceFrame(
                groupId, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                revision, cell, cfg, blockGeometryId,
                InstanceParams.DEFAULT.withTint(FreePlacePlacementController.GHOST_TINT_ARGB));
    }

    // =========================================================================
    // 3. ModelWorkbench: Meshes, Specular-Alpha Smooth Textures, and Door Poses
    // =========================================================================

    /**
     * Detects textures whose alpha channel encodes a continuous specular/glossiness map (e.g. RailWorks /
     * Train Simulator {@code .TgPcDx.png} files) rather than binary cutout transparency, verbatim to
     * {@code ModelWorkbenchGroups.isSpecularAlphaMap} (L633-645).
     */
    public static boolean isSpecularAlphaMapRgba(byte[] rgba, int width, int height) {
        if (rgba == null || width <= 0 || height <= 0) {
            return false;
        }
        long required = (long) width * (long) height * 4L;
        if (rgba.length < required) {
            return false;
        }
        int step = Math.max(1, Math.min(width, height) / 64);
        int total = 0;
        int midAlpha = 0;
        for (int y = 0; y < height; y += step) {
            int rowOff = y * width;
            for (int x = 0; x < width; x += step) {
                int a = rgba[(rowOff + x) * 4 + 3] & 0xFF;
                total++;
                if (a >= SPECULAR_MID_ALPHA_MIN && a <= SPECULAR_MID_ALPHA_MAX) {
                    midAlpha++;
                }
            }
        }
        return total > 0 && midAlpha * 4 >= total;
    }

    /** ARGB {@code int[]} overload of {@link #isSpecularAlphaMapRgba(byte[], int, int)}. */
    public static boolean isSpecularAlphaMapArgb(int[] argb, int width, int height) {
        if (argb == null || width <= 0 || height <= 0) {
            return false;
        }
        long required = (long) width * (long) height;
        if (argb.length < required) {
            return false;
        }
        int step = Math.max(1, Math.min(width, height) / 64);
        int total = 0;
        int midAlpha = 0;
        for (int y = 0; y < height; y += step) {
            int rowOff = y * width;
            for (int x = 0; x < width; x += step) {
                int a = (argb[rowOff + x] >>> 24) & 0xFF;
                total++;
                if (a >= SPECULAR_MID_ALPHA_MIN && a <= SPECULAR_MID_ALPHA_MAX) {
                    midAlpha++;
                }
            }
        }
        return total > 0 && midAlpha * 4 >= total;
    }

    /** A specular map uses its alpha channel for highlights, so every pixel must pass the cutout test. */
    public static int workbenchCutoutThreshold(byte[] rgba, int width, int height) {
        return isSpecularAlphaMapRgba(rgba, width, height) ? 0 : CUTOUT_ALPHA_THRESHOLD_BYTE;
    }

    /**
     * Normalizes raw RGBA8 pixels for ModelWorkbench smooth texture upload verbatim to
     * {@code ModelWorkbenchGroups.ensureSmoothTextureUploaded} (L600-622):
     * <ul>
     *   <li>{@code translucent == true}: preserves original continuous alpha.</li>
     *   <li>{@code translucent == false} &amp; {@code isSpecularAlphaMapRgba}: forces full opacity ({@code 255})
     *       so cutout discard never punches holes in Train Simulator {@code .TgPcDx.png} liveries.</li>
     *   <li>{@code translucent == false} normal cutout PNG: applies Blockbench {@code alphaTest = 0.05}
     *       ({@code a < 13 ? 0 : 255}).</li>
     * </ul>
     */
    public static byte[] normalizeWorkbenchSmoothRgba(byte[] rawRgba, int width, int height, boolean translucent) {
        Objects.requireNonNull(rawRgba, "rawRgba");
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Invalid texture dimensions: " + width + "x" + height);
        }
        long byteCountLong = (long) width * (long) height * 4L;
        if (byteCountLong > Integer.MAX_VALUE || rawRgba.length < byteCountLong) {
            throw new IllegalArgumentException("rawRgba too small for " + width + "x" + height);
        }
        int byteCount = (int) byteCountLong;
        byte[] out = new byte[byteCount];
        if (translucent) {
            System.arraycopy(rawRgba, 0, out, 0, byteCount);
            return out;
        }
        int threshold = workbenchCutoutThreshold(rawRgba, width, height);
        for (int i = 0; i < byteCount; i += 4) {
            out[i] = rawRgba[i];
            out[i + 1] = rawRgba[i + 1];
            out[i + 2] = rawRgba[i + 2];
            int a = rawRgba[i + 3] & 0xFF;
            out[i + 3] = (byte) (a < threshold ? 0 : 255);
        }
        return out;
    }

    /** Default translucent alpha applied to untextured meshes tagged as {@link WorkbenchModels.RenderLayer#GLASS}. */
    public static final int DEFAULT_GLASS_ALPHA = 135;

    /** Channel B texture ID for a ModelWorkbench smooth texture ({@code "paint:sm_<hash>"} / {@code "paint:sm_tr_<hash>"}). */
    public static String workbenchSmoothTextureId(String texHash, boolean translucent) {
        Objects.requireNonNull(texHash, "texHash");
        return (translucent ? WORKBENCH_SMOOTH_TRANSLUCENT_PREFIX : WORKBENCH_SMOOTH_OPAQUE_PREFIX) + texHash;
    }

    /** Channel C material ID for a ModelWorkbench smooth texture ({@code ":cutout"} or {@code ":translucent"}). */
    public static String workbenchSmoothMaterialId(String texHash, boolean translucent) {
        return workbenchSmoothTextureId(texHash, translucent) + (translucent ? ":translucent" : ":cutout");
    }

    /**
     * Channel C material ID for a ModelWorkbench smooth texture routed explicitly to Hexie Renderer's
     * opaque ({@code Pass.SOLID}), transparent cutout ({@code Pass.CUTOUT}), or translucent glass ({@code Pass.TRANSLUCENT}) module.
     */
    public static String workbenchSmoothMaterialId(String texHash, WorkbenchModels.RenderLayer layer, boolean autoTranslucent) {
        WorkbenchModels.RenderLayer effective = layer != null ? layer : WorkbenchModels.RenderLayer.AUTO;
        return switch (effective) {
            case OPAQUE -> workbenchSmoothTextureId(texHash, false);
            case CUTOUT -> workbenchSmoothTextureId(texHash, false) + ":cutout";
            case GLASS -> workbenchSmoothTextureId(texHash, true) + ":translucent";
            case AUTO -> workbenchSmoothMaterialId(texHash, autoTranslucent);
        };
    }

    /** Emits an API-6 Channel B {@link DynamicTextureSpec} with specular-alpha &amp; cutout normalization applied. */
    public static DynamicTextureSpec buildWorkbenchSmoothTextureSpec(String texHash, long revision,
                                                                     int width, int height,
                                                                     byte[] rawRgba, boolean translucent) {
        String id = workbenchSmoothTextureId(texHash, translucent);
        // Decoded images are tightly packed. Let the spec take the only defensive copy, including for cutouts.
        if (rawRgba != null && width > 0 && height > 0 && rawRgba.length == 4L * width * height) {
            if (translucent) return DynamicTextureSpec.tightTopDown(id, revision, width, height, rawRgba);
            int threshold = workbenchCutoutThreshold(rawRgba, width, height);
            return DynamicTextureSpec.tightTopDownCutout(id, revision, width, height, rawRgba, threshold);
        }
        // Preserve validation and trimming for callers supplying a padded buffer.
        return DynamicTextureSpec.tightTopDown(id, revision, width, height,
                normalizeWorkbenchSmoothRgba(rawRgba, width, height, translucent));
    }

    private record LampBucketKey(WorkbenchModels.LampMode mode, int quantizedIntensity)
            implements Comparable<LampBucketKey> {
        @Override
        public int compareTo(LampBucketKey other) {
            int c = Integer.compare(this.mode.ordinal(), other.mode.ordinal());
            return c != 0 ? c : Integer.compare(this.quantizedIntensity, other.quantizedIntensity);
        }
    }

    /** Emissive lamp triangle bucket grouped by {@link WorkbenchModels.LampMode} and quantized HDR intensity. */
    public record WorkbenchLampBucket(
            WorkbenchModels.LampMode mode,
            float intensity,
            ProceduralMeshSpec mesh
    ) {
        public WorkbenchLampBucket {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(mesh, "mesh");
            intensity = Float.isFinite(intensity)
                    ? Math.max(WorkbenchModels.LampSpec.MIN_INTENSITY,
                            Math.min(WorkbenchModels.LampSpec.MAX_INTENSITY, intensity))
                    : WorkbenchModels.LampSpec.DEFAULT_INTENSITY;
        }

        public int quantizedIntensity() {
            return quantizeLampIntensity(intensity);
        }

        /** Builds the Hexie Renderer HDR emissive {@link InstanceParams} for this bucket when lit. */
        public InstanceParams litParams() {
            return InstanceParams.DEFAULT
                    .withEmissive(true)
                    .withLightOverrides(15, 15)
                    .withShaderParams(Map.of("emissive", intensity));
        }
    }

    /** Split normal + optional HDR emissive lamp meshes for a workbench scene, static subset, or single root. */
    public record WorkbenchSplitMeshes(
            ProceduralMeshSpec normalMesh,
            List<WorkbenchLampBucket> lampBuckets
    ) {
        public WorkbenchSplitMeshes {
            lampBuckets = lampBuckets == null ? List.of() : List.copyOf(lampBuckets);
        }

        public boolean isEmpty() {
            if (normalMesh != null && !normalMesh.isEmpty()) return false;
            for (WorkbenchLampBucket b : lampBuckets) {
                if (b != null && !b.mesh().isEmpty()) return false;
            }
            return true;
        }

        public boolean hasLamps() {
            return !lampBuckets.isEmpty();
        }
    }

    public static int quantizeLampIntensity(float intensity) {
        float clamped = Float.isFinite(intensity)
                ? Math.max(WorkbenchModels.LampSpec.MIN_INTENSITY,
                        Math.min(WorkbenchModels.LampSpec.MAX_INTENSITY, intensity))
                : WorkbenchModels.LampSpec.DEFAULT_INTENSITY;
        return Math.round(clamped * 100.0f);
    }

    public static String lampBucketGeometryId(String baseGeomId, WorkbenchModels.LampMode mode, int quantizedIntensity) {
        return baseGeomId + "#lamp_" + mode.id() + "_" + quantizedIntensity;
    }

    /** Returns {@code true} if any visible node in {@code cfg} has an enabled lamp tag. */
    public static boolean hasAnyLampNode(WorkbenchModels.SceneConfig cfg) {
        if (cfg == null || cfg.roots().isEmpty()) return false;
        for (WorkbenchModels.Node root : cfg.roots()) {
            if (hasAnyLampNode(root, 0)) return true;
        }
        return false;
    }

    /** Returns {@code true} if {@code root} or any visible descendant has an enabled lamp tag. */
    public static boolean hasAnyLampNode(WorkbenchModels.Node root) {
        return hasAnyLampNode(root, 0);
    }

    private static boolean hasAnyLampNode(WorkbenchModels.Node node, int depth) {
        if (node == null || !node.visible() || depth > WorkbenchModels.Node.MAX_DEPTH) return false;
        if (node.lampSpec() != null && node.lampSpec().isEnabled()) return true;
        for (WorkbenchModels.Node child : node.children()) {
            if (hasAnyLampNode(child, depth + 1)) return true;
        }
        return false;
    }

    /** Returns {@code true} if any visible node in {@code cfg} has a directional lamp ({@code HEADLIGHT}/{@code TAILLIGHT}). */
    public static boolean hasAnyDirectionalLampNode(WorkbenchModels.SceneConfig cfg) {
        if (cfg == null || cfg.roots().isEmpty()) return false;
        for (WorkbenchModels.Node root : cfg.roots()) {
            if (hasAnyDirectionalLampNode(root, 0)) return true;
        }
        return false;
    }

    private static boolean hasAnyDirectionalLampNode(WorkbenchModels.Node node, int depth) {
        if (node == null || !node.visible() || depth > WorkbenchModels.Node.MAX_DEPTH) return false;
        WorkbenchModels.LampSpec ls = node.lampSpec();
        if (ls != null && (ls.mode() == WorkbenchModels.LampMode.HEADLIGHT
                || ls.mode() == WorkbenchModels.LampMode.TAILLIGHT)) {
            return true;
        }
        for (WorkbenchModels.Node child : node.children()) {
            if (hasAnyDirectionalLampNode(child, depth + 1)) return true;
        }
        return false;
    }

    private static WorkbenchSplitMeshes assembleSplitMeshes(
            String baseGeomId, long revision,
            List<ProceduralMeshSpec.Tri> normalTris,
            Map<LampBucketKey, List<ProceduralMeshSpec.Tri>> lampSinks) {
        ProceduralMeshSpec normalMesh = new ProceduralMeshSpec(baseGeomId, revision, normalTris);
        if (lampSinks == null || lampSinks.isEmpty()) {
            return new WorkbenchSplitMeshes(normalMesh, List.of());
        }
        List<LampBucketKey> sortedKeys = new ArrayList<>(lampSinks.keySet());
        Collections.sort(sortedKeys);
        List<WorkbenchLampBucket> buckets = new ArrayList<>(sortedKeys.size());
        for (LampBucketKey key : sortedKeys) {
            List<ProceduralMeshSpec.Tri> bTris = lampSinks.get(key);
            if (bTris == null || bTris.isEmpty()) continue;
            float intensity = key.quantizedIntensity() / 100.0f;
            String bucketGeomId = lampBucketGeometryId(baseGeomId, key.mode(), key.quantizedIntensity());
            buckets.add(new WorkbenchLampBucket(key.mode(), intensity, new ProceduralMeshSpec(bucketGeomId, revision, bTris)));
        }
        return new WorkbenchSplitMeshes(normalMesh, buckets);
    }

    public static ProceduralMeshSpec buildWorkbenchMesh(String geometryId, long revision,
                                                        WorkbenchModels.SceneConfig cfg, float doorProgress,
                                                        Function<String, WorkbenchMeshData> meshLookup,
                                                        Predicate<String> hasTexture) {
        return buildWorkbenchMesh(geometryId, revision, cfg, doorProgress, meshLookup, hasTexture, null, 1.0f);
    }

    /**
     * Editor preview overload supporting per-node dimming of unselected parts via {@code unselectedOpacity}
     * ({@code 0.0..1.0}). When {@code selectedNodeIds} is null/empty or {@code unselectedOpacity >= 0.995f},
     * emits identical opaque/translucent triangles to normal world rendering.
     */
    public static ProceduralMeshSpec buildWorkbenchMesh(String geometryId, long revision,
                                                        WorkbenchModels.SceneConfig cfg, float doorProgress,
                                                        Function<String, WorkbenchMeshData> meshLookup,
                                                        Predicate<String> hasTexture,
                                                        Set<String> selectedNodeIds, float unselectedOpacity) {
        if (cfg == null || cfg.roots().isEmpty()) {
            return buildEmptyWorkbenchAnchorMesh(geometryId, revision);
        }
        Function<String, WorkbenchMeshData> safeLookup = meshLookup != null ? meshLookup : h -> null;
        Predicate<String> safeHasTex = hasTexture != null ? hasTexture : h -> false;
        boolean dimUnselected = selectedNodeIds != null && !selectedNodeIds.isEmpty()
                && Float.isFinite(unselectedOpacity) && unselectedOpacity < 0.995f;
        float clampedUnselected = dimUnselected ? Math.max(0.0f, Math.min(1.0f, unselectedOpacity)) : 1.0f;

        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>();
        int[] faceId = {0};
        // Matches original ModelWorkbenchGroups.java:264-265: workbench local origin is block center (0.5, 0, 0.5)
        Mat4 rootOrigin = Mat4.translation(0.5, 0.0, 0.5);
        for (WorkbenchModels.Node root : cfg.roots()) {
            collectWorkbenchNode(root, rootOrigin, doorProgress, true, 0, safeLookup, safeHasTex,
                    dimUnselected ? selectedNodeIds : null, false, clampedUnselected,
                    WorkbenchModels.RenderLayer.AUTO, WorkbenchModels.Node.DEFAULT_GLASS_OPACITY,
                    WorkbenchModels.LampSpec.NONE, tris, null, faceId);
        }
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /** Split normal + HDR emissive lamp mesh builder for full workbench scenes (world/carriage/preview). */
    public static WorkbenchSplitMeshes buildWorkbenchSplitMeshes(
            String baseGeometryId, long revision,
            WorkbenchModels.SceneConfig cfg, float doorProgress,
            Function<String, WorkbenchMeshData> meshLookup,
            Predicate<String> hasTexture) {
        return buildWorkbenchSplitMeshes(baseGeometryId, revision, cfg, doorProgress,
                meshLookup, hasTexture, null, 1.0f);
    }

    /** Editor-preview split normal + HDR emissive lamp mesh builder with unselected opacity dimming. */
    public static WorkbenchSplitMeshes buildWorkbenchSplitMeshes(
            String baseGeometryId, long revision,
            WorkbenchModels.SceneConfig cfg, float doorProgress,
            Function<String, WorkbenchMeshData> meshLookup,
            Predicate<String> hasTexture,
            Set<String> selectedNodeIds, float unselectedOpacity) {
        if (cfg == null || cfg.roots().isEmpty()) {
            return new WorkbenchSplitMeshes(buildEmptyWorkbenchAnchorMesh(baseGeometryId, revision), List.of());
        }
        Function<String, WorkbenchMeshData> safeLookup = meshLookup != null ? meshLookup : h -> null;
        Predicate<String> safeHasTex = hasTexture != null ? hasTexture : h -> false;
        boolean dimUnselected = selectedNodeIds != null && !selectedNodeIds.isEmpty()
                && Float.isFinite(unselectedOpacity) && unselectedOpacity < 0.995f;
        float clampedUnselected = dimUnselected ? Math.max(0.0f, Math.min(1.0f, unselectedOpacity)) : 1.0f;

        List<ProceduralMeshSpec.Tri> normalTris = new ArrayList<>();
        Map<LampBucketKey, List<ProceduralMeshSpec.Tri>> lampSinks = hasAnyLampNode(cfg) ? new LinkedHashMap<>() : null;
        int[] faceId = {0};
        Mat4 rootOrigin = Mat4.translation(0.5, 0.0, 0.5);
        for (WorkbenchModels.Node root : cfg.roots()) {
            collectWorkbenchNode(root, rootOrigin, doorProgress, true, 0, safeLookup, safeHasTex,
                    dimUnselected ? selectedNodeIds : null, false, clampedUnselected,
                    WorkbenchModels.RenderLayer.AUTO, WorkbenchModels.Node.DEFAULT_GLASS_OPACITY,
                    WorkbenchModels.LampSpec.NONE, normalTris, lampSinks, faceId);
        }
        return assembleSplitMeshes(baseGeometryId, revision, normalTris, lampSinks);
    }

    /** Z0 {@link ModelWorkbenchCellData} overload of {@link #buildWorkbenchMesh}. */
    public static ProceduralMeshSpec buildWorkbenchMesh(String geometryId, long revision,
                                                        ModelWorkbenchCellData cellData, float doorProgress,
                                                        Function<String, WorkbenchMeshData> meshLookup,
                                                        Predicate<String> hasTexture) {
        return buildWorkbenchMesh(geometryId, revision, WorkbenchModels.fromCellData(cellData),
                doorProgress, meshLookup, hasTexture);
    }

    /**
     * Computes the exact combined 3D bounds of all visible loaded leaf meshes in {@code cfg}
     * (in closed-door workbench local space rooted at {@code (0.5, 0, 0.5)}).
     * Returns {@link Optional#empty()} when no visible loaded geometry is present.
     */
    public static Optional<AABB> computeWorkbenchSceneBounds(
            WorkbenchModels.SceneConfig cfg,
            Function<String, WorkbenchMeshData> meshLookup) {
        if (cfg == null || cfg.roots().isEmpty()) {
            return Optional.empty();
        }
        Function<String, WorkbenchMeshData> safeLookup = meshLookup != null ? meshLookup : h -> null;
        double[] acc = {
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY
        };
        Mat4 rootOrigin = Mat4.translation(0.5, 0.0, 0.5);
        for (WorkbenchModels.Node root : cfg.roots()) {
            collectWorkbenchBounds(root, rootOrigin, 0, safeLookup, acc);
        }
        if (!(Double.isFinite(acc[0]) && Double.isFinite(acc[1]) && Double.isFinite(acc[2])
                && Double.isFinite(acc[3]) && Double.isFinite(acc[4]) && Double.isFinite(acc[5]))) {
            return Optional.empty();
        }
        return Optional.of(new AABB(acc[0], acc[1], acc[2], acc[3], acc[4], acc[5]));
    }

    /**
     * Computes the exact uniform-scale &amp; centering {@link WorkbenchItemFitTransform} mapping {@code bounds}
     * into {@code [0.5 - TARGET_FIT/2, 0.5 + TARGET_FIT/2]^3 ⊂ [0..1]^3} centered at {@code (0.5, 0.5, 0.5)}.
     * Degenerate zero-size bounds ({@code span <= 1e-4}) keep {@code scale = 1.0f} instead of blowing up.
     */
    public static WorkbenchItemFitTransform computeWorkbenchItemFitTransform(AABB bounds) {
        Objects.requireNonNull(bounds, "bounds");
        double sizeX = bounds.maxX() - bounds.minX();
        double sizeY = bounds.maxY() - bounds.minY();
        double sizeZ = bounds.maxZ() - bounds.minZ();
        double span = Math.max(sizeX, Math.max(sizeY, sizeZ));
        double scale = (Double.isFinite(span) && span > WORKBENCH_ITEM_MIN_SPAN)
                ? ((double) WORKBENCH_ITEM_TARGET_FIT / span)
                : 1.0;
        double midX = (bounds.minX() + bounds.maxX()) * 0.5;
        double midY = (bounds.minY() + bounds.maxY()) * 0.5;
        double midZ = (bounds.minZ() + bounds.maxZ()) * 0.5;
        double offsetX = 0.5 - midX * scale;
        double offsetY = 0.5 - midY * scale;
        double offsetZ = 0.5 - midZ * scale;
        return new WorkbenchItemFitTransform(
                (float) scale, (float) offsetX, (float) offsetY, (float) offsetZ, bounds);
    }

    /** Computes {@link #computeWorkbenchItemFitTransform(AABB)} directly from a {@link WorkbenchModels.SceneConfig}. */
    public static Optional<WorkbenchItemFitTransform> computeWorkbenchItemFitTransform(
            WorkbenchModels.SceneConfig cfg,
            Function<String, WorkbenchMeshData> meshLookup) {
        return computeWorkbenchSceneBounds(cfg, meshLookup)
                .map(CustomSceneEmitter::computeWorkbenchItemFitTransform);
    }

    /**
     * Pure-Java item mesh for {@code hexie:model_workbench} carrying a loaded {@link WorkbenchModels.SceneConfig}:
     * uniformly scales and centers all visible loaded geometry to fit cleanly inside {@code [0..1]^3}
     * ({@value #WORKBENCH_ITEM_TARGET_FIT} max span centered at {@code (0.5, 0.5, 0.5)}) so models of any size
     * never clip or overflow inventory slots. Returns an empty {@link ProceduralMeshSpec} when no visible
     * loaded meshes exist so callers can fall back cleanly to the default item model.
     */
    public static ProceduralMeshSpec buildWorkbenchItemMesh(
            String geometryId, long revision,
            WorkbenchModels.SceneConfig cfg,
            Function<String, WorkbenchMeshData> meshLookup,
            Predicate<String> hasTexture) {
        if (cfg == null || cfg.roots().isEmpty()) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        Function<String, WorkbenchMeshData> safeLookup = meshLookup != null ? meshLookup : h -> null;
        Predicate<String> safeHasTex = hasTexture != null ? hasTexture : h -> false;
        Optional<WorkbenchItemFitTransform> fitOpt = computeWorkbenchItemFitTransform(cfg, safeLookup);
        if (fitOpt.isEmpty()) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>();
        int[] faceId = {0};
        Mat4 fittedRoot = fitOpt.get().toMatrix().mul(Mat4.translation(0.5, 0.0, 0.5));
        for (WorkbenchModels.Node root : cfg.roots()) {
            collectWorkbenchNode(root, fittedRoot, 0f, true, 0, safeLookup, safeHasTex, tris, faceId);
        }
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /** Split normal + HDR emissive item mesh builder for {@code hexie:model_workbench} held/GUI rendering. */
    public static WorkbenchSplitMeshes buildWorkbenchItemSplitMeshes(
            String baseGeometryId, long revision,
            WorkbenchModels.SceneConfig cfg,
            Function<String, WorkbenchMeshData> meshLookup,
            Predicate<String> hasTexture) {
        if (cfg == null || cfg.roots().isEmpty()) {
            return new WorkbenchSplitMeshes(new ProceduralMeshSpec(baseGeometryId, revision, List.of()), List.of());
        }
        Function<String, WorkbenchMeshData> safeLookup = meshLookup != null ? meshLookup : h -> null;
        Predicate<String> safeHasTex = hasTexture != null ? hasTexture : h -> false;
        Optional<WorkbenchItemFitTransform> fitOpt = computeWorkbenchItemFitTransform(cfg, safeLookup);
        if (fitOpt.isEmpty()) {
            return new WorkbenchSplitMeshes(new ProceduralMeshSpec(baseGeometryId, revision, List.of()), List.of());
        }
        List<ProceduralMeshSpec.Tri> normalTris = new ArrayList<>();
        Map<LampBucketKey, List<ProceduralMeshSpec.Tri>> lampSinks = hasAnyLampNode(cfg) ? new LinkedHashMap<>() : null;
        int[] faceId = {0};
        Mat4 fittedRoot = fitOpt.get().toMatrix().mul(Mat4.translation(0.5, 0.0, 0.5));
        for (WorkbenchModels.Node root : cfg.roots()) {
            collectWorkbenchNode(root, fittedRoot, 0f, true, 0, safeLookup, safeHasTex,
                    null, true, 1.0f,
                    WorkbenchModels.RenderLayer.AUTO, WorkbenchModels.Node.DEFAULT_GLASS_OPACITY,
                    WorkbenchModels.LampSpec.NONE, normalTris, lampSinks, faceId);
        }
        return assembleSplitMeshes(baseGeometryId, revision, normalTris, lampSinks);
    }

    /**
     * Compiles selected root categories ({@code STATIC} and/or {@code DOOR}) in bind pose at {@code (offsetX, offsetY, offsetZ)},
     * matching {@code ModelWorkbenchGroups.compileSceneRoots} (L460-479).
     */
    public static ProceduralMeshSpec buildWorkbenchStaticMesh(String geometryId, long revision,
                                                              WorkbenchModels.SceneConfig cfg,
                                                              boolean includeStatic, boolean includeDoors,
                                                              double offsetX, double offsetY, double offsetZ,
                                                              Function<String, WorkbenchMeshData> meshLookup,
                                                              Predicate<String> hasTexture) {
        return buildWorkbenchStaticMesh(geometryId, revision, cfg, includeStatic, includeDoors, includeStatic,
                offsetX, offsetY, offsetZ, meshLookup, hasTexture);
    }

    /** Root-category-filtered static mesh builder supporting separate {@code COUPLER} exclusion. */
    public static ProceduralMeshSpec buildWorkbenchStaticMesh(String geometryId, long revision,
                                                              WorkbenchModels.SceneConfig cfg,
                                                              boolean includeStatic, boolean includeDoors,
                                                              boolean includeCouplers,
                                                              double offsetX, double offsetY, double offsetZ,
                                                              Function<String, WorkbenchMeshData> meshLookup,
                                                              Predicate<String> hasTexture) {
        if (cfg == null || cfg.roots().isEmpty()) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        Function<String, WorkbenchMeshData> safeLookup = meshLookup != null ? meshLookup : h -> null;
        Predicate<String> safeHasTex = hasTexture != null ? hasTexture : h -> false;

        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>();
        int[] faceId = {0};
        Mat4 base = Mat4.translation(offsetX, offsetY, offsetZ);
        for (WorkbenchModels.Node root : cfg.roots()) {
            if (!matchesRootFilter(root.nodeType(), includeStatic, includeDoors, includeCouplers)) {
                continue;
            }
            collectWorkbenchNode(root, base, 0f, false, 0, safeLookup, safeHasTex, tris, faceId);
        }
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /** Split normal + HDR emissive root-category-filtered static mesh builder. */
    public static WorkbenchSplitMeshes buildWorkbenchStaticSplitMeshes(
            String baseGeometryId, long revision,
            WorkbenchModels.SceneConfig cfg,
            boolean includeStatic, boolean includeDoors, boolean includeCouplers,
            double offsetX, double offsetY, double offsetZ,
            Function<String, WorkbenchMeshData> meshLookup,
            Predicate<String> hasTexture) {
        if (cfg == null || cfg.roots().isEmpty()) {
            return new WorkbenchSplitMeshes(new ProceduralMeshSpec(baseGeometryId, revision, List.of()), List.of());
        }
        Function<String, WorkbenchMeshData> safeLookup = meshLookup != null ? meshLookup : h -> null;
        Predicate<String> safeHasTex = hasTexture != null ? hasTexture : h -> false;

        List<ProceduralMeshSpec.Tri> normalTris = new ArrayList<>();
        Map<LampBucketKey, List<ProceduralMeshSpec.Tri>> lampSinks = hasAnyLampNode(cfg) ? new LinkedHashMap<>() : null;
        int[] faceId = {0};
        Mat4 base = Mat4.translation(offsetX, offsetY, offsetZ);
        for (WorkbenchModels.Node root : cfg.roots()) {
            if (!matchesRootFilter(root.nodeType(), includeStatic, includeDoors, includeCouplers)) {
                continue;
            }
            collectWorkbenchNode(root, base, 0f, false, 0, safeLookup, safeHasTex,
                    null, true, 1.0f,
                    WorkbenchModels.RenderLayer.AUTO, WorkbenchModels.Node.DEFAULT_GLASS_OPACITY,
                    WorkbenchModels.LampSpec.NONE, normalTris, lampSinks, faceId);
        }
        return assembleSplitMeshes(baseGeometryId, revision, normalTris, lampSinks);
    }

    private static boolean matchesRootFilter(WorkbenchModels.NodeType type,
                                             boolean includeStatic, boolean includeDoors, boolean includeCouplers) {
        if (type == WorkbenchModels.NodeType.DOOR) return includeDoors;
        if (type == WorkbenchModels.NodeType.COUPLER) return includeCouplers;
        return includeStatic;
    }

    /**
     * Compiles a single top-level {@code DOOR} root in its bind pose at {@code (offsetX, offsetY, offsetZ)}
     * so its moving {@link ActionGroupFrame} can be animated cleanly via {@link #emitWorkbenchDoorPose}
     * without re-tessellating triangles every frame (verbatim to {@code ModelWorkbenchGroups.compileSingleRoot} L482-489).
     */
    public static ProceduralMeshSpec buildWorkbenchDoorRootMesh(String geometryId, long revision,
                                                                WorkbenchModels.Node doorRoot,
                                                                double offsetX, double offsetY, double offsetZ,
                                                                Function<String, WorkbenchMeshData> meshLookup,
                                                                Predicate<String> hasTexture) {
        if (doorRoot == null || !doorRoot.visible()) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        Function<String, WorkbenchMeshData> safeLookup = meshLookup != null ? meshLookup : h -> null;
        Predicate<String> safeHasTex = hasTexture != null ? hasTexture : h -> false;

        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>();
        int[] faceId = {0};
        Mat4 base = Mat4.translation(offsetX, offsetY, offsetZ);
        collectWorkbenchNode(doorRoot, base, 0f, false, 0, safeLookup, safeHasTex, tris, faceId);
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /**
     * Split normal + HDR emissive single-root mesh builder for moving {@code DOOR} or {@code COUPLER} roots
     * (e.g. offset by {@code (-pivotX, -pivotY, -pivotZ)} for coupler swing around the user-defined {@code 车钩轴}).
     */
    public static WorkbenchSplitMeshes buildWorkbenchRootSplitMeshes(
            String baseGeometryId, long revision,
            WorkbenchModels.Node root,
            double offsetX, double offsetY, double offsetZ,
            Function<String, WorkbenchMeshData> meshLookup,
            Predicate<String> hasTexture) {
        if (root == null || !root.visible()) {
            return new WorkbenchSplitMeshes(new ProceduralMeshSpec(baseGeometryId, revision, List.of()), List.of());
        }
        Function<String, WorkbenchMeshData> safeLookup = meshLookup != null ? meshLookup : h -> null;
        Predicate<String> safeHasTex = hasTexture != null ? hasTexture : h -> false;

        List<ProceduralMeshSpec.Tri> normalTris = new ArrayList<>();
        Map<LampBucketKey, List<ProceduralMeshSpec.Tri>> lampSinks = hasAnyLampNode(root) ? new LinkedHashMap<>() : null;
        int[] faceId = {0};
        Mat4 base = Mat4.translation(offsetX, offsetY, offsetZ);
        collectWorkbenchNode(root, base, 0f, false, 0, safeLookup, safeHasTex,
                null, true, 1.0f,
                WorkbenchModels.RenderLayer.AUTO, WorkbenchModels.Node.DEFAULT_GLASS_OPACITY,
                WorkbenchModels.LampSpec.NONE, normalTris, lampSinks, faceId);
        return assembleSplitMeshes(baseGeometryId, revision, normalTris, lampSinks);
    }

    /**
     * Compiles a single leaf mesh scaled by {@code (scaleX, scaleY, scaleZ)} for zero-stutter per-leaf
     * live editor {@link ActionGroupFrame} rendering (verbatim to {@code ModelWorkbenchGroups.ensureCachedLeafMesh} L343-363).
     */
    public static ProceduralMeshSpec buildWorkbenchLeafMesh(String geometryId, long revision,
                                                            String nodeName, String meshHash, String textureOverrideHash,
                                                            double scaleX, double scaleY, double scaleZ,
                                                            Function<String, WorkbenchMeshData> meshLookup,
                                                            Predicate<String> hasTexture) {
        return buildWorkbenchLeafMesh(geometryId, revision, nodeName, meshHash, textureOverrideHash,
                scaleX, scaleY, scaleZ, WorkbenchModels.RenderLayer.AUTO,
                WorkbenchModels.Node.DEFAULT_GLASS_OPACITY, meshLookup, hasTexture);
    }

    /** Leaf mesh overload supporting explicit {@link WorkbenchModels.RenderLayer} override. */
    public static ProceduralMeshSpec buildWorkbenchLeafMesh(String geometryId, long revision,
                                                            String nodeName, String meshHash, String textureOverrideHash,
                                                            double scaleX, double scaleY, double scaleZ,
                                                            WorkbenchModels.RenderLayer renderLayer,
                                                            Function<String, WorkbenchMeshData> meshLookup,
                                                            Predicate<String> hasTexture) {
        return buildWorkbenchLeafMesh(geometryId, revision, nodeName, meshHash, textureOverrideHash,
                scaleX, scaleY, scaleZ, renderLayer, WorkbenchModels.Node.DEFAULT_GLASS_OPACITY,
                meshLookup, hasTexture);
    }

    /** Leaf mesh overload supporting explicit {@link WorkbenchModels.RenderLayer} and glass opacity override. */
    public static ProceduralMeshSpec buildWorkbenchLeafMesh(String geometryId, long revision,
                                                            String nodeName, String meshHash, String textureOverrideHash,
                                                            double scaleX, double scaleY, double scaleZ,
                                                            WorkbenchModels.RenderLayer renderLayer,
                                                            float glassOpacity,
                                                            Function<String, WorkbenchMeshData> meshLookup,
                                                            Predicate<String> hasTexture) {
        if (meshHash == null || meshHash.isEmpty()
                || !Double.isFinite(scaleX) || !Double.isFinite(scaleY) || !Double.isFinite(scaleZ)) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        Function<String, WorkbenchMeshData> safeLookup = meshLookup != null ? meshLookup : h -> null;
        Predicate<String> safeHasTex = hasTexture != null ? hasTexture : h -> false;
        WorkbenchMeshData mesh = WorkbenchModels.Node.BUILTIN_CUBE_HASH.equals(meshHash)
                ? WorkbenchMeshData.BUILTIN_CUBE
                : safeLookup.apply(meshHash);
        if (mesh == null || mesh.isEmpty()) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(mesh.triangles().size());
        int[] faceId = {0};
        appendWorkbenchMeshTriangles(mesh, nodeName, textureOverrideHash,
                Mat4.scale(scaleX, scaleY, scaleZ), safeHasTex, 1.0f, renderLayer, glassOpacity, tris, faceId);
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /** Clean subtle anchor pedestal shown when a newly placed workbench block has no models yet (block-origin [0..1]). */
    public static ProceduralMeshSpec buildEmptyWorkbenchAnchorMesh(String geometryId, long revision) {
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(24);
        int[] fid = {0};
        addColoredBox(tris, fid, 0.5 - 0.35, 0.0, 0.5 - 0.35, 0.5 + 0.35, 0.08, 0.5 + 0.35, 0xFFD0D8E4);
        addColoredBox(tris, fid, 0.5 - 0.18, 0.08, 0.5 - 0.18, 0.5 + 0.18, 0.44, 0.5 + 0.18, 0xFF579EFF);
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /** Centered empty anchor pedestal around {@code (0, 0, 0)} matching {@code ModelWorkbenchGroups.buildEmptyAnchorMesh} (L648-655). */
    public static ProceduralMeshSpec buildWorkbenchEmptyAnchorCenteredMesh(String geometryId, long revision) {
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(24);
        int[] fid = {0};
        addColoredBox(tris, fid, -0.35, 0.0, -0.35, 0.35, 0.08, 0.35, 0xFFD0D8E4);
        addColoredBox(tris, fid, -0.18, 0.08, -0.18, 0.18, 0.44, 0.18, 0xFF579EFF);
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /**
     * Evaluates the shared rigid door {@link RenderPose} for a top-level {@code DOOR} root at {@code doorProgress}
     * around base origin {@code (baseX, baseY, baseZ)}, delegating to {@link ModelWorkbenchSessionManager#computeDoorPose}.
     */
    public static RenderPose emitWorkbenchDoorPose(double baseX, double baseY, double baseZ,
                                                   WorkbenchModels.Node doorRoot, float doorProgress) {
        return ModelWorkbenchSessionManager.computeDoorPose(baseX, baseY, baseZ, doorRoot, doorProgress);
    }

    /** World-block overload evaluating {@link #emitWorkbenchDoorPose} at anchor horizontal center {@code (x+0.5, y, z+0.5)}. */
    public static RenderPose emitWorkbenchDoorPose(Cell anchorCell, WorkbenchModels.Node doorRoot, float doorProgress) {
        return ModelWorkbenchSessionManager.computeWorldDoorPose(anchorCell, doorRoot, doorProgress);
    }

    /** Evaluates rigid door {@link RenderPose}s keyed by root node {@code id} for every visible {@code DOOR} root in {@code scene}. */
    public static Map<String, RenderPose> emitWorkbenchDoorPoses(WorkbenchModels.SceneConfig scene,
                                                                 double baseX, double baseY, double baseZ,
                                                                 float doorProgress) {
        if (scene == null || scene.roots().isEmpty()) {
            return Map.of();
        }
        Map<String, RenderPose> out = new LinkedHashMap<>();
        for (WorkbenchModels.Node root : scene.roots()) {
            if (root.visible() && root.nodeType() == WorkbenchModels.NodeType.DOOR) {
                out.put(root.id(), emitWorkbenchDoorPose(baseX, baseY, baseZ, root, doorProgress));
            }
        }
        return out.isEmpty() ? Map.of() : Collections.unmodifiableMap(out);
    }

    /** World-block overload of {@link #emitWorkbenchDoorPoses(WorkbenchModels.SceneConfig, double, double, double, float)}. */
    public static Map<String, RenderPose> emitWorkbenchDoorPoses(WorkbenchModels.SceneConfig scene,
                                                                 Cell anchorCell, float doorProgress) {
        Objects.requireNonNull(anchorCell, "anchorCell");
        return emitWorkbenchDoorPoses(scene, anchorCell.x() + 0.5, anchorCell.y(), anchorCell.z() + 0.5, doorProgress);
    }

    /**
     * Emits an API-6 Channel C {@link ActionGroupFrame} for a moving ModelWorkbench door root.
     * Strictly passes {@link Optional#empty()} for {@code previousMotionPose} (V3 non-motion invariant).
     */
    public static ActionGroupFrame buildWorkbenchDoorFrame(long groupId, long parentGroupId, long revision,
                                                           double baseX, double baseY, double baseZ,
                                                           WorkbenchModels.Node doorRoot, float doorProgress,
                                                           String doorGeometryId, InstanceParams params) {
        RenderPose pose = emitWorkbenchDoorPose(baseX, baseY, baseZ, doorRoot, doorProgress);
        InstanceParams effectiveParams = params != null ? params : InstanceParams.DEFAULT;
        return new ActionGroupFrame(
                groupId, parentGroupId, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART,
                revision, pose, Optional.empty(),
                List.of(ModelPartRef.of(doorGeometryId, "procedural")), effectiveParams);
    }

    private static void addColoredBox(List<ProceduralMeshSpec.Tri> out, int[] fid,
                                      double x0, double y0, double z0, double x1, double y1, double z1, int argb) {
        List<WorkbenchMeshData.Tri> box = new ArrayList<>(12);
        WorkbenchMeshData.addBoxQuads(box, 0, (float) x0, (float) y0, (float) z0, (float) x1, (float) y1, (float) z1);
        for (WorkbenchMeshData.Tri t : box) {
            out.add(new ProceduralMeshSpec.Tri(fid[0]++,
                    t.ax(), t.ay(), t.az(), t.anx(), t.any(), t.anz(), t.au(), t.av(),
                    t.bx(), t.by(), t.bz(), t.bnx(), t.bny(), t.bnz(), t.bu(), t.bv(),
                    t.cx(), t.cy(), t.cz(), t.cnx(), t.cny(), t.cnz(), t.cu(), t.cv(),
                    "solid", argb, false));
        }
    }

    private static void collectWorkbenchBounds(WorkbenchModels.Node node, Mat4 parentMat, int depth,
                                               Function<String, WorkbenchMeshData> meshLookup,
                                               double[] acc) {
        if (node == null || !node.visible() || depth > WorkbenchModels.Node.MAX_DEPTH) {
            return;
        }
        Mat4 anim = node.nodeType() == WorkbenchModels.NodeType.DOOR
                ? node.doorAnimationMatrix(0f)
                : Mat4.IDENTITY;
        Mat4 world = parentMat.mul(anim).mul(node.localMatrix());

        if (!node.group() && !node.meshHash().isEmpty()) {
            WorkbenchMeshData mesh = WorkbenchModels.Node.BUILTIN_CUBE_HASH.equals(node.meshHash())
                    ? WorkbenchMeshData.BUILTIN_CUBE
                    : meshLookup.apply(node.meshHash());
            if (mesh != null && !mesh.isEmpty()) {
                for (WorkbenchMeshData.Tri t : mesh.triangles()) {
                    expandBounds(world, t.ax(), t.ay(), t.az(), acc);
                    expandBounds(world, t.bx(), t.by(), t.bz(), acc);
                    expandBounds(world, t.cx(), t.cy(), t.cz(), acc);
                }
            }
        }
        if (depth < WorkbenchModels.Node.MAX_DEPTH) {
            for (WorkbenchModels.Node child : node.children()) {
                collectWorkbenchBounds(child, world, depth + 1, meshLookup, acc);
            }
        }
    }

    private static void expandBounds(Mat4 world, float x, float y, float z, double[] acc) {
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
            return;
        }
        Vec p = world.transformPosition(new Vec(x, y, z));
        double px = p.x(), py = p.y(), pz = p.z();
        if (!Double.isFinite(px) || !Double.isFinite(py) || !Double.isFinite(pz)) {
            return;
        }
        if (px < acc[0]) acc[0] = px;
        if (py < acc[1]) acc[1] = py;
        if (pz < acc[2]) acc[2] = pz;
        if (px > acc[3]) acc[3] = px;
        if (py > acc[4]) acc[4] = py;
        if (pz > acc[5]) acc[5] = pz;
    }

    private static void collectWorkbenchNode(WorkbenchModels.Node node, Mat4 parentMat,
                                             float doorProg, boolean applyDoorAnimation, int depth,
                                             Function<String, WorkbenchMeshData> meshLookup,
                                             Predicate<String> hasTexture,
                                             List<ProceduralMeshSpec.Tri> out, int[] faceId) {
        collectWorkbenchNode(node, parentMat, doorProg, applyDoorAnimation, depth, meshLookup, hasTexture,
                null, true, 1.0f, WorkbenchModels.RenderLayer.AUTO, WorkbenchModels.Node.DEFAULT_GLASS_OPACITY,
                WorkbenchModels.LampSpec.NONE, out, null, faceId);
    }

    private static void collectWorkbenchNode(WorkbenchModels.Node node, Mat4 parentMat,
                                             float doorProg, boolean applyDoorAnimation, int depth,
                                             Function<String, WorkbenchMeshData> meshLookup,
                                             Predicate<String> hasTexture,
                                             Set<String> selectedNodeIds, boolean parentSelected,
                                             float unselectedOpacity,
                                             WorkbenchModels.RenderLayer inheritedLayer,
                                             float inheritedGlassOpacity,
                                             WorkbenchModels.LampSpec inheritedLamp,
                                             List<ProceduralMeshSpec.Tri> out,
                                             Map<LampBucketKey, List<ProceduralMeshSpec.Tri>> lampSinks,
                                             int[] faceId) {
        if (node == null || !node.visible() || depth > WorkbenchModels.Node.MAX_DEPTH) {
            return;
        }
        boolean isSelected = selectedNodeIds == null || parentSelected || selectedNodeIds.contains(node.id());
        float opacityMul = isSelected ? 1.0f : unselectedOpacity;
        WorkbenchModels.RenderLayer effectiveLayer;
        float effectiveGlassOpacity;
        if (node.renderLayer() != WorkbenchModels.RenderLayer.AUTO) {
            effectiveLayer = node.renderLayer();
            effectiveGlassOpacity = node.renderLayer() == WorkbenchModels.RenderLayer.GLASS
                    ? node.glassOpacity()
                    : 1.0f;
        } else {
            effectiveLayer = inheritedLayer != null ? inheritedLayer : WorkbenchModels.RenderLayer.AUTO;
            effectiveGlassOpacity = inheritedGlassOpacity;
        }
        WorkbenchModels.LampSpec nodeLamp = node.lampSpec();
        WorkbenchModels.LampSpec effectiveLamp = (nodeLamp != null && nodeLamp.isEnabled())
                ? nodeLamp
                : (inheritedLamp != null ? inheritedLamp : WorkbenchModels.LampSpec.NONE);
        Mat4 anim = (applyDoorAnimation && node.nodeType() == WorkbenchModels.NodeType.DOOR)
                ? node.doorAnimationMatrix(doorProg)
                : Mat4.IDENTITY;
        Mat4 world = parentMat.mul(anim).mul(node.localMatrix());

        if (!node.group() && !node.meshHash().isEmpty() && opacityMul > 0.005f) {
            WorkbenchMeshData mesh = WorkbenchModels.Node.BUILTIN_CUBE_HASH.equals(node.meshHash())
                    ? WorkbenchMeshData.BUILTIN_CUBE
                    : meshLookup.apply(node.meshHash());
            if (mesh != null && !mesh.isEmpty()) {
                List<ProceduralMeshSpec.Tri> targetOut = out;
                if (lampSinks != null && effectiveLamp.isEnabled()) {
                    LampBucketKey key = new LampBucketKey(
                            effectiveLamp.mode(), quantizeLampIntensity(effectiveLamp.intensity()));
                    targetOut = lampSinks.computeIfAbsent(key, k -> new ArrayList<>());
                }
                appendWorkbenchMeshTriangles(mesh, node.name(), node.textureHash(), world, hasTexture,
                        opacityMul, effectiveLayer, effectiveGlassOpacity, targetOut, faceId);
            }
        }
        if (depth < WorkbenchModels.Node.MAX_DEPTH) {
            for (WorkbenchModels.Node child : node.children()) {
                collectWorkbenchNode(child, world, doorProg, applyDoorAnimation, depth + 1,
                        meshLookup, hasTexture, selectedNodeIds, isSelected, unselectedOpacity,
                        effectiveLayer, effectiveGlassOpacity, effectiveLamp, out, lampSinks, faceId);
            }
        }
    }

    private static void appendWorkbenchMeshTriangles(WorkbenchMeshData mesh, String nodeName,
                                                     String textureOverrideHash, Mat4 world,
                                                     Predicate<String> hasTexture,
                                                     float opacityMul,
                                                     WorkbenchModels.RenderLayer renderLayer,
                                                     float glassOpacity,
                                                     List<ProceduralMeshSpec.Tri> out, int[] faceId) {
        boolean hasOverride = textureOverrideHash != null && !textureOverrideHash.isEmpty();
        boolean flips = world.determinant3x3() < 0.0;
        boolean forceFade = opacityMul < 0.995f;
        WorkbenchModels.RenderLayer layer = renderLayer != null ? renderLayer : WorkbenchModels.RenderLayer.AUTO;
        float clampedGlass = Float.isFinite(glassOpacity)
                ? Math.max(WorkbenchModels.Node.MIN_GLASS_OPACITY,
                        Math.min(WorkbenchModels.Node.MAX_GLASS_OPACITY, glassOpacity))
                : WorkbenchModels.Node.DEFAULT_GLASS_OPACITY;
        // Verbatim to ModelWorkbenchGroups.java:536: protect legacy v1 non-glass meshes from accidental translucency.
        boolean legacyV1NonGlass = mesh.formatVersion() <= 1 && !ExternalModelImporter.isGlassName(nodeName);
        List<WorkbenchMeshData.MaterialGroup> mats = mesh.materials();
        // The layer, opacity and texture override are fixed for this node. Share the resolved
        // material (including its ID string) across consecutive faces of the same group.
        WorkbenchMeshData.MaterialGroup previous = null;
        String matId = null;
        int argb = 0;
        boolean trans = false;
        for (WorkbenchMeshData.Tri t : mesh.triangles()) {
            WorkbenchMeshData.MaterialGroup mg = (t.materialIndex() >= 0 && t.materialIndex() < mats.size())
                    ? mats.get(t.materialIndex()) : null;
            if (matId == null || mg != previous) {
                previous = mg;
                // Exact Ref ModelWorkbenchGroups:544: explicit node textureHash ALWAYS overrides mesh material texture!
                String chosenHash = hasOverride
                        ? textureOverrideHash
                        : (mg != null && mg.textureHash() != null ? mg.textureHash() : "");
                String effectiveHash = (!chosenHash.isEmpty() && hasTexture.test(chosenHash)) ? chosenHash : "";
                argb = mg != null ? mg.argb() : 0xFFFFFFFF;
                boolean autoTrans = mg != null && mg.translucent() && !legacyV1NonGlass;
                if (forceFade) {
                    trans = true;
                    int baseAlpha = (argb >>> 24) & 0xFF;
                    if (layer == WorkbenchModels.RenderLayer.OPAQUE) {
                        baseAlpha = 255;
                    } else if (layer == WorkbenchModels.RenderLayer.GLASS) {
                        baseAlpha = Math.max(1, Math.min(255, Math.round(baseAlpha * clampedGlass)));
                    }
                    int fadedAlpha = Math.max(1, Math.min(255, Math.round(baseAlpha * opacityMul)));
                    argb = (fadedAlpha << 24) | (argb & 0x00FFFFFF);
                    matId = !effectiveHash.isEmpty()
                            ? workbenchSmoothMaterialId(effectiveHash, true)
                            : "hexie:window_glass";
                } else {
                    switch (layer) {
                        case OPAQUE -> {
                            trans = false;
                            argb = 0xFF000000 | (argb & 0x00FFFFFF);
                            matId = !effectiveHash.isEmpty()
                                    ? workbenchSmoothTextureId(effectiveHash, false)
                                    : "solid";
                        }
                        case CUTOUT -> {
                            trans = false;
                            matId = !effectiveHash.isEmpty()
                                    ? workbenchSmoothMaterialId(effectiveHash, false)
                                    : "cutout";
                        }
                        case GLASS -> {
                            trans = true;
                            int baseAlpha = (argb >>> 24) & 0xFF;
                            int modulated = Math.max(1, Math.min(255, Math.round(baseAlpha * clampedGlass)));
                            argb = (modulated << 24) | (argb & 0x00FFFFFF);
                            matId = !effectiveHash.isEmpty()
                                    ? workbenchSmoothMaterialId(effectiveHash, true)
                                    : "hexie:window_glass";
                        }
                        default -> {
                            trans = autoTrans;
                            matId = !effectiveHash.isEmpty()
                                    ? workbenchSmoothMaterialId(effectiveHash, trans)
                                    : (trans ? "hexie:window_glass" : "solid");
                        }
                    }
                }
            }

            Vec pa = world.transformPosition(new Vec(t.ax(), t.ay(), t.az()));
            Vec na = safeTransformNormal(world, t.anx(), t.any(), t.anz());
            Vec pb = world.transformPosition(new Vec(t.bx(), t.by(), t.bz()));
            Vec nb = safeTransformNormal(world, t.bnx(), t.bny(), t.bnz());
            Vec pc = world.transformPosition(new Vec(t.cx(), t.cy(), t.cz()));
            Vec nc = safeTransformNormal(world, t.cnx(), t.cny(), t.cnz());
            if (flips) {
                out.add(new ProceduralMeshSpec.Tri(faceId[0]++,
                        pa.x(), pa.y(), pa.z(), na.x(), na.y(), na.z(), t.au(), t.av(),
                        pc.x(), pc.y(), pc.z(), nc.x(), nc.y(), nc.z(), t.cu(), t.cv(),
                        pb.x(), pb.y(), pb.z(), nb.x(), nb.y(), nb.z(), t.bu(), t.bv(),
                        matId, argb, trans));
            } else {
                out.add(new ProceduralMeshSpec.Tri(faceId[0]++,
                        pa.x(), pa.y(), pa.z(), na.x(), na.y(), na.z(), t.au(), t.av(),
                        pb.x(), pb.y(), pb.z(), nb.x(), nb.y(), nb.z(), t.bu(), t.bv(),
                        pc.x(), pc.y(), pc.z(), nc.x(), nc.y(), nc.z(), t.cu(), t.cv(),
                        matId, argb, trans));
            }
            // Translucent pass enables backface culling -> emit reverse-wound backface for single-sheet glass!
            if (trans) {
                if (flips) {
                    out.add(new ProceduralMeshSpec.Tri(faceId[0]++,
                            pa.x(), pa.y(), pa.z(), -na.x(), -na.y(), -na.z(), t.au(), t.av(),
                            pb.x(), pb.y(), pb.z(), -nb.x(), -nb.y(), -nb.z(), t.bu(), t.bv(),
                            pc.x(), pc.y(), pc.z(), -nc.x(), -nc.y(), -nc.z(), t.cu(), t.cv(),
                            matId, argb, true));
                } else {
                    out.add(new ProceduralMeshSpec.Tri(faceId[0]++,
                            pa.x(), pa.y(), pa.z(), -na.x(), -na.y(), -na.z(), t.au(), t.av(),
                            pc.x(), pc.y(), pc.z(), -nc.x(), -nc.y(), -nc.z(), t.cu(), t.cv(),
                            pb.x(), pb.y(), pb.z(), -nb.x(), -nb.y(), -nb.z(), t.bu(), t.bv(),
                            matId, argb, true));
                }
            }
        }
    }

    /** Transforms a triangle normal with exact {@code ModelWorkbenchGroups:554} degenerate fallback to {@code (0, 1, 0)}. */
    private static Vec safeTransformNormal(Mat4 world, double nx, double ny, double nz) {
        if (!Double.isFinite(nx) || !Double.isFinite(ny) || !Double.isFinite(nz)) {
            return new Vec(0.0, 1.0, 0.0);
        }
        Vec transformed = world.transformNormal(new Vec(nx, ny, nz));
        double lenSq = transformed.lengthSquared();
        if (!Double.isFinite(lenSq) || lenSq <= 1e-10) {
            return new Vec(0.0, 1.0, 0.0);
        }
        return transformed;
    }

    // =========================================================================
    // 4. FreeSticker: Clipped Window Previews, Clipped Decals, Gizmos & Channel F
    // =========================================================================

    public static ProceduralMeshSpec buildWorldDecalsMesh(String geometryId, long revision,
                                                          List<StickerEntry> decals,
                                                          Predicate<String> hasTexture) {
        if (decals == null || decals.isEmpty()) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        Predicate<String> texPred = hasTexture != null ? hasTexture : h -> false;
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(decals.size() * 2);
        int fid = 0;
        for (StickerEntry entry : decals) {
            if (entry == null || entry.mode() != StickerMode.DECAL) continue;
            DecalParams d = entry.decal();
            if (!d.hasImage() || !texPred.test(d.imageHash())) continue;
            Vec n = StickerPlaneMath.outward(entry.facing());
            double hw = d.width() * 0.5, hh = d.height() * 0.5;
            double rad = Math.toRadians(d.rotationDegrees());
            double cs = Math.cos(rad), sn = Math.sin(rad);
            double[][] local = {{-hw, hh}, {-hw, -hh}, {hw, -hh}, {hw, hh}};
            Vec[] pts = new Vec[4];
            for (int i = 0; i < 4; i++) {
                double ru = local[i][0] * cs - local[i][1] * sn + d.offsetU();
                double rv = local[i][0] * sn + local[i][1] * cs + d.offsetV();
                pts[i] = StickerPlaneMath.unproject(entry.anchorCell(), entry.facing(), ru, rv, 0.004);
            }
            String mat = "decal:" + d.imageHash();
            tris.add(new ProceduralMeshSpec.Tri(fid,
                    pts[0].x(), pts[0].y(), pts[0].z(), n.x(), n.y(), n.z(), 0.0, 0.0,
                    pts[1].x(), pts[1].y(), pts[1].z(), n.x(), n.y(), n.z(), 0.0, 1.0,
                    pts[2].x(), pts[2].y(), pts[2].z(), n.x(), n.y(), n.z(), 1.0, 1.0,
                    mat, 0xFFFFFFFF, true));
            tris.add(new ProceduralMeshSpec.Tri(fid++,
                    pts[0].x(), pts[0].y(), pts[0].z(), n.x(), n.y(), n.z(), 0.0, 0.0,
                    pts[2].x(), pts[2].y(), pts[2].z(), n.x(), n.y(), n.z(), 1.0, 1.0,
                    pts[3].x(), pts[3].y(), pts[3].z(), n.x(), n.y(), n.z(), 1.0, 0.0,
                    mat, 0xFFFFFFFF, true));
        }
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /**
     * Clips a rotated/scaled decal strictly onto sampled frontmost 3D host {@link StickerWindowPreviewClipper.SurfaceQuad}s
     * via 4-plane UV Sutherland-Hodgman clipping verbatim to {@code StickerWorldRenderer.tesselateDecal} (L225-269),
     * ensuring overhanging decals never float into empty air.
     */
    public static ProceduralMeshSpec buildClippedDecalMesh(String geometryId, long revision,
                                                           StickerEntry entry,
                                                           List<StickerWindowPreviewClipper.SurfaceQuad> surfaceQuads,
                                                           boolean preview,
                                                           Predicate<String> hasTexture) {
        if (entry == null || entry.mode() != StickerMode.DECAL || surfaceQuads == null || surfaceQuads.isEmpty()) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        DecalParams d = entry.decal();
        Predicate<String> texPred = hasTexture != null ? hasTexture : h -> false;
        if (!d.hasImage() || !texPred.test(d.imageHash())) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        Face facing = entry.facing();
        Vec uAxis = StickerPlaneMath.axisU(facing);
        Vec vAxis = StickerPlaneMath.axisV(facing);
        Vec planeOrigin = StickerPlaneMath.faceCenter(entry.anchorCell(), facing);
        double rad = Math.toRadians(d.rotationDegrees());
        double cos = Math.cos(rad);
        double sin = Math.sin(rad);
        double hw = d.width() * 0.5;
        double hh = d.height() * 0.5;
        double bias = preview ? STICKER_DECAL_PREVIEW_BIAS : STICKER_DECAL_WORLD_BIAS;
        int tint = preview ? STICKER_DECAL_PREVIEW_TINT : STICKER_DECAL_WORLD_TINT;
        String mat = "decal:" + d.imageHash();

        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(surfaceQuads.size() * 4);
        int fid = 0;

        for (StickerWindowPreviewClipper.SurfaceQuad sq : surfaceQuads) {
            if (!isFiniteSurfaceQuad(sq)) continue;
            Vec[] p = {sq.p0(), sq.p1(), sq.p2(), sq.p3()};
            Vec qn = sq.normal();
            List<DecalClipVtx> poly = new ArrayList<>(4);
            for (int i = 0; i < 4; i++) {
                Vec rel = p[i].sub(planeOrigin);
                double du = rel.dot(uAxis) - d.offsetU();
                double dv = rel.dot(vAxis) - d.offsetV();
                double lu = du * cos + dv * sin;
                double lv = -du * sin + dv * cos;
                double tu = (lu + hw) / (2.0 * hw);
                double tv = 1.0 - (lv + hh) / (2.0 * hh);
                poly.add(new DecalClipVtx(p[i].add(qn.scale(bias)), tu, tv));
            }
            poly = clipDecalPlane(poly, v -> v.u);
            poly = clipDecalPlane(poly, v -> 1.0 - v.u);
            poly = clipDecalPlane(poly, v -> v.v);
            poly = clipDecalPlane(poly, v -> 1.0 - v.v);
            if (poly.size() < 3) {
                continue;
            }
            DecalClipVtx v0 = poly.get(0);
            for (int i = 1; i + 1 < poly.size(); i++) {
                DecalClipVtx v1 = poly.get(i);
                DecalClipVtx v2 = poly.get(i + 1);
                tris.add(new ProceduralMeshSpec.Tri(fid++,
                        v0.pos.x(), v0.pos.y(), v0.pos.z(), qn.x(), qn.y(), qn.z(), v0.u, v0.v,
                        v1.pos.x(), v1.pos.y(), v1.pos.z(), qn.x(), qn.y(), qn.z(), v1.u, v1.v,
                        v2.pos.x(), v2.pos.y(), v2.pos.z(), qn.x(), qn.y(), qn.z(), v2.u, v2.v,
                        mat, tint, true));
            }
        }
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /**
     * Clipped translucent rounded-rect window frame + glass placement preview mesh strictly clipped against
     * 2D {@code hostSurfaces} via {@link StickerWindowPreviewClipper} ({@code [P3-5.3]}) at default
     * {@link StickerWindowPreviewClipper#DEFAULT_SURFACE_BIAS}.
     */
    public static ProceduralMeshSpec buildWindowPreviewMesh(
            String geometryId, long revision,
            Cell anchor, Face facing, WindowParams params,
            List<StickerWindowPreviewClipper.Rect2D> hostSurfaces) {
        return buildWindowPreviewMesh(
                geometryId, revision, anchor, facing, params, hostSurfaces,
                StickerWindowPreviewClipper.DEFAULT_SURFACE_BIAS);
    }

    /** Clipped 2D-host-surface window preview mesh at an explicit {@code outwardOffset}. */
    public static ProceduralMeshSpec buildWindowPreviewMesh(
            String geometryId, long revision,
            Cell anchor, Face facing, WindowParams params,
            List<StickerWindowPreviewClipper.Rect2D> hostSurfaces,
            double outwardOffset) {
        if (anchor == null || facing == null || params == null
                || hostSurfaces == null || hostSurfaces.isEmpty() || !Double.isFinite(outwardOffset)) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        StickerWindowPreviewClipper.ClippedWindow clipped =
                StickerWindowPreviewClipper.clipWindow(params, hostSurfaces);
        if (clipped.framePolys().isEmpty() && clipped.glassPolys().isEmpty()) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        Vec n = StickerPlaneMath.outward(facing);
        int frameArgb = StickerWindowPreviewClipper.framePreviewArgb(params);
        int glassArgb = StickerWindowPreviewClipper.glassPreviewArgb(params);

        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(
                (clipped.framePolys().size() + clipped.glassPolys().size()) * 4);
        int[] fid = {0};
        for (StickerWindowPreviewClipper.Poly2D poly : clipped.framePolys()) {
            emitClippedPoly2DFan(tris, fid, anchor, facing, outwardOffset, n, poly, frameArgb);
        }
        for (StickerWindowPreviewClipper.Poly2D poly : clipped.glassPolys()) {
            emitClippedPoly2DFan(tris, fid, anchor, facing, outwardOffset, n, poly, glassArgb);
        }
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /** Convenience {@link StickerEntry} overload clipping strictly through {@link StickerWindowPreviewClipper}. */
    public static ProceduralMeshSpec buildWindowPreviewMesh(
            String geometryId, long revision,
            StickerEntry entry,
            List<StickerWindowPreviewClipper.Rect2D> hostSurfaces,
            double outwardOffset) {
        if (entry == null) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        return buildWindowPreviewMesh(
                geometryId, revision, entry.anchorCell(), entry.facing(), entry.window(),
                hostSurfaces, outwardOffset);
    }

    /**
     * Clipped 3D surface-quad window preview mesh verbatim to {@code StickerWorldRenderer.drawClippedWindowPreview}
     * (L275-395), supporting sloped/curved roofs and multi-depth walls with zero floating overhang.
     */
    public static ProceduralMeshSpec buildClippedWindowPreviewMesh(
            String geometryId, long revision,
            StickerEntry entry,
            List<StickerWindowPreviewClipper.SurfaceQuad> surfaceQuads) {
        if (entry == null) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        return buildClippedWindowPreviewMesh(
                geometryId, revision, entry.anchorCell(), entry.facing(), entry.window(),
                surfaceQuads, StickerWindowPreviewClipper.DEFAULT_SURFACE_BIAS);
    }

    public static ProceduralMeshSpec buildClippedWindowPreviewMesh(
            String geometryId, long revision,
            Cell anchor, Face facing, WindowParams params,
            List<StickerWindowPreviewClipper.SurfaceQuad> surfaceQuads,
            double outwardBias) {
        if (anchor == null || facing == null || params == null
                || surfaceQuads == null || surfaceQuads.isEmpty() || !Double.isFinite(outwardBias)) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        StickerWindowPreviewClipper.ClippedSurfaceWindow clipped =
                StickerWindowPreviewClipper.clipToSurfaceQuads(
                        params, anchor, facing, surfaceQuads, outwardBias,
                        StickerWindowPreviewClipper.defaultCornerSteps(params));
        if (clipped.framePolys().isEmpty() && clipped.glassPolys().isEmpty()) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        int frameArgb = StickerWindowPreviewClipper.framePreviewArgb(params);
        int glassArgb = StickerWindowPreviewClipper.glassPreviewArgb(params);

        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(
                (clipped.framePolys().size() + clipped.glassPolys().size()) * 4);
        int[] fid = {0};
        for (StickerWindowPreviewClipper.ClippedPoly3D poly : clipped.framePolys()) {
            emitClippedPoly3DFan(tris, fid, poly, frameArgb);
        }
        for (StickerWindowPreviewClipper.ClippedPoly3D poly : clipped.glassPolys()) {
            emitClippedPoly3DFan(tris, fid, poly, glassArgb);
        }
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /** Translucent unclipped rounded-rect window frame + glass placement preview mesh at {@code outwardOffset}. */
    public static ProceduralMeshSpec buildWindowPreviewMesh(String geometryId, long revision,
                                                            StickerEntry entry, double outwardOffset) {
        if (entry == null) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        WindowParams w = entry.window();
        Face facing = entry.facing();
        Cell anchor = entry.anchorCell();
        Vec n = StickerPlaneMath.outward(facing);
        double cx = w.offsetU(), cy = w.offsetV();
        double hw = w.width() * 0.5, hh = w.height() * 0.5;
        double thick = Math.min(w.frameThickness(), Math.min(hw, hh));
        double rOut = Math.min(w.cornerRadius(), Math.min(hw, hh));
        double ihw = Math.max(0.0, hw - thick), ihh = Math.max(0.0, hh - thick);
        double rIn = Math.max(0.0, Math.min(rOut - thick, Math.min(ihw, ihh)));
        int steps = rOut > 1e-4 ? 6 : 1;

        List<StickerPlaneMath.UV> outerLoop = StickerPlaneMath.sampleRoundedRect(cx, cy, hw, hh, rOut, steps);
        List<StickerPlaneMath.UV> innerLoop = (ihw > 1e-3 && ihh > 1e-3)
                ? StickerPlaneMath.sampleRoundedRect(cx, cy, ihw, ihh, rIn, steps) : null;

        int frameArgb = StickerWindowPreviewClipper.framePreviewArgb(w);
        int glassArgb = StickerWindowPreviewClipper.glassPreviewArgb(w);
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(outerLoop.size() * 4);
        int fid = 0;

        if (innerLoop == null || innerLoop.size() != outerLoop.size()) {
            if (thick > 1e-4) {
                Vec centerPt = StickerPlaneMath.unproject(anchor, facing, cx, cy, outwardOffset);
                for (int i = 0; i < outerLoop.size(); i++) {
                    StickerPlaneMath.UV a = outerLoop.get(i);
                    StickerPlaneMath.UV b = outerLoop.get((i + 1) % outerLoop.size());
                    Vec pa = StickerPlaneMath.unproject(anchor, facing, a.u(), a.v(), outwardOffset);
                    Vec pb = StickerPlaneMath.unproject(anchor, facing, b.u(), b.v(), outwardOffset);
                    tris.add(new ProceduralMeshSpec.Tri(fid++,
                            centerPt.x(), centerPt.y(), centerPt.z(), n.x(), n.y(), n.z(), 0.5, 0.5,
                            pa.x(), pa.y(), pa.z(), n.x(), n.y(), n.z(), 0.0, 0.0,
                            pb.x(), pb.y(), pb.z(), n.x(), n.y(), n.z(), 1.0, 1.0,
                            "solid", frameArgb, true));
                }
            }
        } else {
            if (thick > 1e-4) {
                for (int i = 0; i < outerLoop.size(); i++) {
                    int ni = (i + 1) % outerLoop.size();
                    Vec o0 = StickerPlaneMath.unproject(anchor, facing, outerLoop.get(i).u(), outerLoop.get(i).v(), outwardOffset);
                    Vec o1 = StickerPlaneMath.unproject(anchor, facing, outerLoop.get(ni).u(), outerLoop.get(ni).v(), outwardOffset);
                    Vec i0 = StickerPlaneMath.unproject(anchor, facing, innerLoop.get(i).u(), innerLoop.get(i).v(), outwardOffset);
                    Vec i1 = StickerPlaneMath.unproject(anchor, facing, innerLoop.get(ni).u(), innerLoop.get(ni).v(), outwardOffset);
                    tris.add(new ProceduralMeshSpec.Tri(fid,
                            o0.x(), o0.y(), o0.z(), n.x(), n.y(), n.z(), 0.0, 0.0,
                            o1.x(), o1.y(), o1.z(), n.x(), n.y(), n.z(), 1.0, 0.0,
                            i1.x(), i1.y(), i1.z(), n.x(), n.y(), n.z(), 1.0, 1.0,
                            "solid", frameArgb, true));
                    tris.add(new ProceduralMeshSpec.Tri(fid++,
                            o0.x(), o0.y(), o0.z(), n.x(), n.y(), n.z(), 0.0, 0.0,
                            i1.x(), i1.y(), i1.z(), n.x(), n.y(), n.z(), 1.0, 1.0,
                            i0.x(), i0.y(), i0.z(), n.x(), n.y(), n.z(), 0.0, 1.0,
                            "solid", frameArgb, true));
                }
            }
            if (StickerWindowPreviewClipper.hasVisibleGlass(w)) {
                Vec centerPt = StickerPlaneMath.unproject(anchor, facing, cx, cy, outwardOffset);
                for (int i = 0; i < innerLoop.size(); i++) {
                    StickerPlaneMath.UV a = innerLoop.get(i);
                    StickerPlaneMath.UV b = innerLoop.get((i + 1) % innerLoop.size());
                    Vec pa = StickerPlaneMath.unproject(anchor, facing, a.u(), a.v(), outwardOffset);
                    Vec pb = StickerPlaneMath.unproject(anchor, facing, b.u(), b.v(), outwardOffset);
                    tris.add(new ProceduralMeshSpec.Tri(fid++,
                            centerPt.x(), centerPt.y(), centerPt.z(), n.x(), n.y(), n.z(), 0.5, 0.5,
                            pa.x(), pa.y(), pa.z(), n.x(), n.y(), n.z(), 0.0, 0.0,
                            pb.x(), pb.y(), pb.z(), n.x(), n.y(), n.z(), 1.0, 1.0,
                            "solid", glassArgb, true));
                }
            }
        }
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /**
     * Channel E cyan outer contour outline for a parametric window preview at {@code outlineOutwardOffset}
     * (verbatim to {@code StickerWorldRenderer.drawClippedWindowPreview} L336-346).
     */
    public static GizmoOverlaySubmission buildWindowPreviewOutlineGizmo(
            String channelId, long ownerGroupId,
            Cell anchor, Face facing, WindowParams params, double outlineOutwardOffset) {
        if (anchor == null || facing == null || params == null || !Double.isFinite(outlineOutwardOffset)) {
            return new GizmoOverlaySubmission(channelId, ownerGroupId, RenderPose.IDENTITY, List.of());
        }
        List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>();
        appendWindowOutlinePrimitives(prims, anchor, facing, params, outlineOutwardOffset,
                StickerWindowPreviewClipper.OUTLINE_PREVIEW_ARGB);
        return new GizmoOverlaySubmission(channelId, ownerGroupId, RenderPose.IDENTITY, prims);
    }

    /**
     * Channel E 16×16 precision snap grid overlay verbatim to {@code StickerWorldRenderer.drawGrid16Overlay} (L464-479).
     */
    public static GizmoOverlaySubmission buildStickerGrid16Gizmo(
            String channelId, long ownerGroupId, Cell anchor, Face facing, double surfOffset) {
        if (anchor == null || facing == null || !Double.isFinite(surfOffset)) {
            return new GizmoOverlaySubmission(channelId, ownerGroupId, RenderPose.IDENTITY, List.of());
        }
        double bias = surfOffset + STICKER_GRID16_EXTRA_BIAS;
        List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>(34);
        for (int i = 0; i <= 16; i++) {
            double c = i / 16.0 - 0.5;
            int col = (i == 0 || i == 8 || i == 16) ? STICKER_GRID16_MAJOR_ARGB : STICKER_GRID16_MINOR_ARGB;
            Vec a = StickerPlaneMath.unproject(anchor, facing, c, -0.5, bias);
            Vec b = StickerPlaneMath.unproject(anchor, facing, c, 0.5, bias);
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(a, b, col, 1.5f, true));
            Vec c0 = StickerPlaneMath.unproject(anchor, facing, -0.5, c, bias);
            Vec c1 = StickerPlaneMath.unproject(anchor, facing, 0.5, c, bias);
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(c0, c1, col, 1.5f, true));
        }
        return new GizmoOverlaySubmission(channelId, ownerGroupId, RenderPose.IDENTITY, prims);
    }

    /**
     * Channel C 4-arrow edit gizmo mesh verbatim to {@code StickerWorldRenderer.drawArrowGizmos} (L427-462):
     * UP (1), DOWN (2), LEFT (3), RIGHT (4) solid arrows with exact shaft/head dimensions and active yellow highlight.
     */
    public static ProceduralMeshSpec buildStickerArrowGizmoMesh(
            String geometryId, long revision, StickerEntry entry, double surfOffset, int activeAxis) {
        if (entry == null || !Double.isFinite(surfOffset)) {
            return new ProceduralMeshSpec(geometryId, revision, List.of());
        }
        WindowParams w = entry.window();
        double cx = w.offsetU(), cy = w.offsetV();
        double hw = w.width() * 0.5, hh = w.height() * 0.5;
        double bias = surfOffset + STICKER_ARROW_EXTRA_BIAS;
        Vec n = StickerPlaneMath.outward(entry.facing());

        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(12);
        int[] fid = {0};
        appendArrowTriangles(tris, fid, entry.anchorCell(), entry.facing(),
                cx, cy + hh + STICKER_ARROW_GAP, 0.0, 1.0, n,
                activeAxis == ARROW_AXIS_UP ? STICKER_ARROW_ACTIVE_ARGB : STICKER_ARROW_VERTICAL_ARGB, bias);
        appendArrowTriangles(tris, fid, entry.anchorCell(), entry.facing(),
                cx, cy - hh - STICKER_ARROW_GAP, 0.0, -1.0, n,
                activeAxis == ARROW_AXIS_DOWN ? STICKER_ARROW_ACTIVE_ARGB : STICKER_ARROW_VERTICAL_ARGB, bias);
        appendArrowTriangles(tris, fid, entry.anchorCell(), entry.facing(),
                cx - hw - STICKER_ARROW_GAP, cy, -1.0, 0.0, n,
                activeAxis == ARROW_AXIS_LEFT ? STICKER_ARROW_ACTIVE_ARGB : STICKER_ARROW_HORIZONTAL_ARGB, bias);
        appendArrowTriangles(tris, fid, entry.anchorCell(), entry.facing(),
                cx + hw + STICKER_ARROW_GAP, cy, 1.0, 0.0, n,
                activeAxis == ARROW_AXIS_RIGHT ? STICKER_ARROW_ACTIVE_ARGB : STICKER_ARROW_HORIZONTAL_ARGB, bias);
        return new ProceduralMeshSpec(geometryId, revision, tris);
    }

    /** Channel E 4-arrow edit gizmo submission ({@link GizmoOverlaySubmission.Kind#ARROW}) matching {@link #buildStickerArrowGizmoMesh}. */
    public static GizmoOverlaySubmission buildStickerArrowGizmo(
            String channelId, long ownerGroupId, StickerEntry entry, double surfOffset, int activeAxis) {
        if (entry == null || !Double.isFinite(surfOffset)) {
            return new GizmoOverlaySubmission(channelId, ownerGroupId, RenderPose.IDENTITY, List.of());
        }
        WindowParams w = entry.window();
        double cx = w.offsetU(), cy = w.offsetV();
        double hw = w.width() * 0.5, hh = w.height() * 0.5;
        double bias = surfOffset + STICKER_ARROW_EXTRA_BIAS;
        double totalLen = STICKER_ARROW_SHAFT_LEN + STICKER_ARROW_HEAD_LEN;
        Vec n = StickerPlaneMath.outward(entry.facing());

        List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>(4);
        prims.add(arrowPrimitive(entry.anchorCell(), entry.facing(), cx, cy + hh + STICKER_ARROW_GAP, 0.0, 1.0, totalLen, bias, n,
                activeAxis == ARROW_AXIS_UP ? STICKER_ARROW_ACTIVE_ARGB : STICKER_ARROW_VERTICAL_ARGB));
        prims.add(arrowPrimitive(entry.anchorCell(), entry.facing(), cx, cy - hh - STICKER_ARROW_GAP, 0.0, -1.0, totalLen, bias, n,
                activeAxis == ARROW_AXIS_DOWN ? STICKER_ARROW_ACTIVE_ARGB : STICKER_ARROW_VERTICAL_ARGB));
        prims.add(arrowPrimitive(entry.anchorCell(), entry.facing(), cx - hw - STICKER_ARROW_GAP, cy, -1.0, 0.0, totalLen, bias, n,
                activeAxis == ARROW_AXIS_LEFT ? STICKER_ARROW_ACTIVE_ARGB : STICKER_ARROW_HORIZONTAL_ARGB));
        prims.add(arrowPrimitive(entry.anchorCell(), entry.facing(), cx + hw + STICKER_ARROW_GAP, cy, 1.0, 0.0, totalLen, bias, n,
                activeAxis == ARROW_AXIS_RIGHT ? STICKER_ARROW_ACTIVE_ARGB : STICKER_ARROW_HORIZONTAL_ARGB));
        return new GizmoOverlaySubmission(channelId, ownerGroupId, RenderPose.IDENTITY, prims);
    }

    /**
     * Pure API-6 Channel E batch preview contour submission replacing legacy heap {@code StickerPreviewMesh} (Dir #6):
     * emits closed rounded-rect contours for {@code WINDOW} stickers and rotated rectangle outlines for {@code DECAL} stickers.
     */
    public static GizmoOverlaySubmission buildStickerBatchPreviewGizmo(
            String channelId, long ownerGroupId, List<StickerEntry> entries, double outwardOffset) {
        if (entries == null || entries.isEmpty() || !Double.isFinite(outwardOffset)) {
            return new GizmoOverlaySubmission(channelId, ownerGroupId, RenderPose.IDENTITY, List.of());
        }
        List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>(entries.size() * 8);
        for (StickerEntry entry : entries) {
            if (entry == null) continue;
            if (entry.mode() == StickerMode.WINDOW) {
                appendWindowOutlinePrimitives(prims, entry.anchorCell(), entry.facing(), entry.window(),
                        outwardOffset, StickerWindowPreviewClipper.OUTLINE_PREVIEW_ARGB);
            } else {
                appendDecalOutlinePrimitives(prims, entry.anchorCell(), entry.facing(), entry.decal(),
                        outwardOffset, StickerWindowPreviewClipper.OUTLINE_PREVIEW_ARGB);
            }
        }
        return new GizmoOverlaySubmission(channelId, ownerGroupId, RenderPose.IDENTITY, prims);
    }

    /**
     * Batch helper mapping a list of {@link StickerEntry} instances directly into API-6 Channel F
     * {@link OpeningCutoutSubmission}s with deterministic {@code openingId}s and optional transient drag flag.
     */
    public static List<OpeningCutoutSubmission> buildStickerCutoutSubmissions(
            long ownerGroupId, List<StickerEntry> entries, boolean decalOverlayOnly, boolean transientPreview) {
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        List<OpeningCutoutSubmission> out = new ArrayList<>(entries.size());
        for (StickerEntry entry : entries) {
            if (entry == null) continue;
            long openingId = openingIdFor(entry.id());
            OpeningCutoutSubmission sub = entry.toChannelFSubmission(ownerGroupId, openingId, decalOverlayOnly);
            if (transientPreview) {
                sub = sub.withTransient(true);
            }
            out.add(sub);
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    // =========================================================================
    // Internal Geometry & Clipping Helpers
    // =========================================================================

    private record DecalClipVtx(Vec pos, double u, double v) {
        DecalClipVtx lerp(DecalClipVtx o, double t) {
            if (!Double.isFinite(t) || t <= 0.0) return this;
            if (t >= 1.0) return o;
            return new DecalClipVtx(
                    pos.add(o.pos.sub(pos).scale(t)),
                    u + (o.u - u) * t,
                    v + (o.v - v) * t);
        }
    }

    private static List<DecalClipVtx> clipDecalPlane(List<DecalClipVtx> in, ToDoubleFunction<DecalClipVtx> fn) {
        if (in.isEmpty()) return in;
        List<DecalClipVtx> out = new ArrayList<>(in.size() + 2);
        DecalClipVtx prev = in.get(in.size() - 1);
        double dp = fn.applyAsDouble(prev);
        for (int i = 0; i < in.size(); i++) {
            DecalClipVtx cur = in.get(i);
            double dc = fn.applyAsDouble(cur);
            if (dc >= -DECAL_CLIP_EPSILON) {
                if (dp < -DECAL_CLIP_EPSILON) {
                    out.add(prev.lerp(cur, clamp01(dp / (dp - dc))));
                }
                out.add(cur);
            } else if (dp >= -DECAL_CLIP_EPSILON) {
                out.add(prev.lerp(cur, clamp01(dp / (dp - dc))));
            }
            prev = cur;
            dp = dc;
        }
        return out;
    }

    private static void emitClippedPoly2DFan(List<ProceduralMeshSpec.Tri> out, int[] fid,
                                             Cell anchor, Face facing, double outwardOffset,
                                             Vec normal, StickerWindowPreviewClipper.Poly2D poly, int argb) {
        int n = poly.vertexCount();
        if (n < 3) return;
        Vec v0 = StickerPlaneMath.unproject(anchor, facing, poly.u(0), poly.v(0), outwardOffset);
        for (int i = 1; i + 1 < n; i++) {
            Vec v1 = StickerPlaneMath.unproject(anchor, facing, poly.u(i), poly.v(i), outwardOffset);
            Vec v2 = StickerPlaneMath.unproject(anchor, facing, poly.u(i + 1), poly.v(i + 1), outwardOffset);
            out.add(new ProceduralMeshSpec.Tri(fid[0]++,
                    v0.x(), v0.y(), v0.z(), normal.x(), normal.y(), normal.z(), 0.0, 0.0,
                    v1.x(), v1.y(), v1.z(), normal.x(), normal.y(), normal.z(), 1.0, 0.0,
                    v2.x(), v2.y(), v2.z(), normal.x(), normal.y(), normal.z(), 1.0, 1.0,
                    "solid", argb, true));
        }
    }

    private static void emitClippedPoly3DFan(List<ProceduralMeshSpec.Tri> out, int[] fid,
                                             StickerWindowPreviewClipper.ClippedPoly3D poly, int argb) {
        List<Vec> verts = poly.vertices();
        int n = verts.size();
        if (n < 3) return;
        Vec normal = poly.normal();
        Vec v0 = verts.get(0);
        for (int i = 1; i + 1 < n; i++) {
            Vec v1 = verts.get(i);
            Vec v2 = verts.get(i + 1);
            out.add(new ProceduralMeshSpec.Tri(fid[0]++,
                    v0.x(), v0.y(), v0.z(), normal.x(), normal.y(), normal.z(), 0.0, 0.0,
                    v1.x(), v1.y(), v1.z(), normal.x(), normal.y(), normal.z(), 1.0, 0.0,
                    v2.x(), v2.y(), v2.z(), normal.x(), normal.y(), normal.z(), 1.0, 1.0,
                    "solid", argb, true));
        }
    }

    private static void appendWindowOutlinePrimitives(List<GizmoOverlaySubmission.GizmoPrimitive> out,
                                                      Cell anchor, Face facing, WindowParams params,
                                                      double outwardOffset, int argb) {
        double cx = params.offsetU();
        double cy = params.offsetV();
        double hw = params.width() * 0.5;
        double hh = params.height() * 0.5;
        double rOut = Math.min(params.cornerRadius(), Math.min(hw, hh));
        int steps = StickerWindowPreviewClipper.defaultCornerSteps(params);
        List<StickerPlaneMath.UV> loop = StickerPlaneMath.sampleRoundedRect(cx, cy, hw, hh, rOut, steps);
        int n = loop.size();
        for (int i = 0; i < n; i++) {
            StickerPlaneMath.UV a = loop.get(i);
            StickerPlaneMath.UV b = loop.get((i + 1) % n);
            Vec pa = StickerPlaneMath.unproject(anchor, facing, a.u(), a.v(), outwardOffset);
            Vec pb = StickerPlaneMath.unproject(anchor, facing, b.u(), b.v(), outwardOffset);
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(pa, pb, argb, 2.0f, true));
        }
    }

    private static void appendDecalOutlinePrimitives(List<GizmoOverlaySubmission.GizmoPrimitive> out,
                                                     Cell anchor, Face facing, DecalParams d,
                                                     double outwardOffset, int argb) {
        double hw = d.width() * 0.5;
        double hh = d.height() * 0.5;
        double rad = Math.toRadians(d.rotationDegrees());
        double cs = Math.cos(rad), sn = Math.sin(rad);
        double[][] local = {{-hw, hh}, {-hw, -hh}, {hw, -hh}, {hw, hh}};
        Vec[] pts = new Vec[4];
        for (int i = 0; i < 4; i++) {
            double ru = local[i][0] * cs - local[i][1] * sn + d.offsetU();
            double rv = local[i][0] * sn + local[i][1] * cs + d.offsetV();
            pts[i] = StickerPlaneMath.unproject(anchor, facing, ru, rv, outwardOffset);
        }
        for (int i = 0; i < 4; i++) {
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(pts[i], pts[(i + 1) & 3], argb, 2.0f, true));
        }
    }

    private static void appendArrowTriangles(List<ProceduralMeshSpec.Tri> out, int[] fid,
                                             Cell anchor, Face face,
                                             double sx, double sy, double dx, double dy,
                                             Vec n, int color, double bias) {
        double px = -dy, py = dx;
        Vec s0 = StickerPlaneMath.unproject(anchor, face, sx + px * STICKER_ARROW_SHAFT_HALF, sy + py * STICKER_ARROW_SHAFT_HALF, bias);
        Vec s1 = StickerPlaneMath.unproject(anchor, face, sx - px * STICKER_ARROW_SHAFT_HALF, sy - py * STICKER_ARROW_SHAFT_HALF, bias);
        Vec s2 = StickerPlaneMath.unproject(anchor, face, sx + dx * STICKER_ARROW_SHAFT_LEN - px * STICKER_ARROW_SHAFT_HALF,
                sy + dy * STICKER_ARROW_SHAFT_LEN - py * STICKER_ARROW_SHAFT_HALF, bias);
        Vec s3 = StickerPlaneMath.unproject(anchor, face, sx + dx * STICKER_ARROW_SHAFT_LEN + px * STICKER_ARROW_SHAFT_HALF,
                sy + dy * STICKER_ARROW_SHAFT_LEN + py * STICKER_ARROW_SHAFT_HALF, bias);
        out.add(new ProceduralMeshSpec.Tri(fid[0],
                s0.x(), s0.y(), s0.z(), n.x(), n.y(), n.z(), 0.0, 0.0,
                s1.x(), s1.y(), s1.z(), n.x(), n.y(), n.z(), 1.0, 0.0,
                s2.x(), s2.y(), s2.z(), n.x(), n.y(), n.z(), 1.0, 1.0,
                "solid", color, true));
        out.add(new ProceduralMeshSpec.Tri(fid[0]++,
                s0.x(), s0.y(), s0.z(), n.x(), n.y(), n.z(), 0.0, 0.0,
                s2.x(), s2.y(), s2.z(), n.x(), n.y(), n.z(), 1.0, 1.0,
                s3.x(), s3.y(), s3.z(), n.x(), n.y(), n.z(), 0.0, 1.0,
                "solid", color, true));

        Vec h0 = StickerPlaneMath.unproject(anchor, face, sx + dx * STICKER_ARROW_SHAFT_LEN + px * STICKER_ARROW_HEAD_HALF,
                sy + dy * STICKER_ARROW_SHAFT_LEN + py * STICKER_ARROW_HEAD_HALF, bias);
        Vec h1 = StickerPlaneMath.unproject(anchor, face, sx + dx * STICKER_ARROW_SHAFT_LEN - px * STICKER_ARROW_HEAD_HALF,
                sy + dy * STICKER_ARROW_SHAFT_LEN - py * STICKER_ARROW_HEAD_HALF, bias);
        Vec tip = StickerPlaneMath.unproject(anchor, face, sx + dx * (STICKER_ARROW_SHAFT_LEN + STICKER_ARROW_HEAD_LEN),
                sy + dy * (STICKER_ARROW_SHAFT_LEN + STICKER_ARROW_HEAD_LEN), bias);
        out.add(new ProceduralMeshSpec.Tri(fid[0]++,
                h0.x(), h0.y(), h0.z(), n.x(), n.y(), n.z(), 0.0, 0.0,
                h1.x(), h1.y(), h1.z(), n.x(), n.y(), n.z(), 1.0, 0.0,
                tip.x(), tip.y(), tip.z(), n.x(), n.y(), n.z(), 0.5, 1.0,
                "solid", color, true));
    }

    private static GizmoOverlaySubmission.GizmoPrimitive arrowPrimitive(
            Cell anchor, Face face, double sx, double sy, double dx, double dy,
            double totalLen, double bias, Vec outwardNormal, int argb) {
        Vec start = StickerPlaneMath.unproject(anchor, face, sx, sy, bias);
        Vec tip = StickerPlaneMath.unproject(anchor, face, sx + dx * totalLen, sy + dy * totalLen, bias);
        return new GizmoOverlaySubmission.GizmoPrimitive(
                GizmoOverlaySubmission.Kind.ARROW, start, tip, outwardNormal, argb, 2.0f, true);
    }

    private static long openingIdFor(UUID id) {
        long mixed = id.getMostSignificantBits() ^ Long.rotateLeft(id.getLeastSignificantBits(), 17);
        return mixed == 0L ? 1L : mixed;
    }

    private static boolean sameAxis(Face a, Face b) {
        return a == b || a == b.opposite();
    }

    private static boolean isPositiveFace(Face f) {
        return f == Face.EAST || f == Face.UP || f == Face.SOUTH;
    }

    private static double axisCoord(Face f, double x, double y, double z) {
        return switch (f) {
            case EAST, WEST -> x;
            case UP, DOWN -> y;
            case SOUTH, NORTH -> z;
        };
    }

    private static double minOnAxis(AABB b, Face f) {
        return switch (f) {
            case EAST, WEST -> b.minX();
            case UP, DOWN -> b.minY();
            case SOUTH, NORTH -> b.minZ();
        };
    }

    private static double maxOnAxis(AABB b, Face f) {
        return switch (f) {
            case EAST, WEST -> b.maxX();
            case UP, DOWN -> b.maxY();
            case SOUTH, NORTH -> b.maxZ();
        };
    }

    private static boolean isFiniteSurfaceQuad(StickerWindowPreviewClipper.SurfaceQuad sq) {
        return sq != null
                && isFiniteVec(sq.p0())
                && isFiniteVec(sq.p1())
                && isFiniteVec(sq.p2())
                && isFiniteVec(sq.p3())
                && isFiniteVec(sq.normal());
    }

    private static boolean isFiniteVec(Vec v) {
        return v != null && Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }

    private static double clamp01(double t) {
        if (!Double.isFinite(t)) return 0.0;
        return Math.max(0.0, Math.min(1.0, t));
    }
}
