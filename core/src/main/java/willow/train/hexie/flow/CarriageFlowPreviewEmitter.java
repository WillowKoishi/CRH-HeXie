package willow.train.hexie.flow;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;
import willow.train.hexie.signage.HeadPlateSurfaceEmitter;
import willow.train.hexie.signage.PanelDisplayGeometry;
import willow.train.hexie.signage.PanelDisplayLayout;
import willow.train.hexie.signage.PanelMarkingProfile;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignagePanelEnums;
import willow.train.hexie.signage.SignageSurfaceEmitter;

/**
 * Pure-Java API-6 preview emitter, ray-AABB block picker, and Channel E hover-outline builder
 * for CarriageFlow (replacing MC/BER-coupled {@code CarriageFlowPreview} and {@code CarriageFlowModels}).
 *
 * <p>Pre-builds immutable interior/shell {@link ModelPartRef} and {@link VectorTextSurface} batches
 * once per {@link CarriageFlowCatalog.ModelSpec} so per-frame carousel emission only positions and
 * fades the pre-baked batches:
 * <ul>
 *   <li>Bogeys emit exact authored {@link BogeyRenderEmitter} multi-part geometry with rest-pose Y
 *       offset ({@code WORLD_BOGEY_MODEL_Y + RAIL_HEIGHT_INCREASE}), longitudinal displacement,
 *       Z-mirror reversal, static south/east directional orientation parity, and bolster top blocks;</li>
 *   <li>{@code train_no_block} reads authoritative {@link SignageCellData.CarriageNoSign#leftSide()}
 *       (never blockstate {@code "open"});</li>
 *   <li>{@code VehicleMarkingSurface} panels compose the exact block facing rotation around cell
 *       center ({@code NORTH=0°, EAST=-90°, SOUTH=180°, WEST=90°}) and pass real
 *       {@link CarriageFlowCatalog.VehicleMarkingGeo} bounds, slots, depth, and Harmony offset;</li>
 *   <li>Ray picking performs pure-Java slab intersection against each visible cell's exact
 *       {@link CarriageFlowCatalog.ModelCell#shapeBoxes()} and returns all shifted boxes for
 *       Channel E golden wireframe highlighting ({@link #buildOutlineGizmo}).</li>
 * </ul>
 */
public final class CarriageFlowPreviewEmitter {
    /** Exact shell cutaway lift height in blocks matching original {@code CarriageFlowPreview.java:146}. */
    public static final double SHELL_LIFT_HEIGHT = 4.0;
    /** Exact shell visibility cutoff matching original {@code CarriageFlowPreview.java:145}. */
    public static final float SHELL_VISIBLE_EPSILON = 0.001f;
    /** Golden hover highlight color for picked CarriageFlow blocks. */
    public static final int OUTLINE_COLOR_ARGB = 0xFFFFD36B;
    public static final float OUTLINE_LINE_WIDTH = 1.0f;
    public static final String OUTLINE_CHANNEL_ID = "carriage_flow_hover_outline";
    public static final String DEFAULT_TRACK_GEOMETRY = CarriageFlowCatalog.DEFAULT_TRACK_GEOMETRY;

    private static final int MAX_RAIL_TILES = 1024;
    private static final BlockId ENDFACE_25G_ID = BlockId.hexie("carriage25g_endface_dc600");

    /** Exact 16 canonical standalone bogey block paths -> concrete built-in bogey models. */
    private static final Map<String, BuiltinBogeyModel> BUILTIN_BOGEY_BLOCKS = Map.ofEntries(
            Map.entry("hx_standard_bogey", BuiltinBogeyModel.CW2),
            Map.entry("pk209p_bogey", BuiltinBogeyModel.PK209P),
            Map.entry("pk209p_no_motor_bogey", BuiltinBogeyModel.PK209P_NO_MOTOR),
            Map.entry("pk209p_backward_bogey", BuiltinBogeyModel.PK209P_BACKWARD),
            Map.entry("sw220k_bogey", BuiltinBogeyModel.SW220K),
            Map.entry("sw220k_backward_bogey", BuiltinBogeyModel.SW220K_BACKWARD),
            Map.entry("sw160_bogey", BuiltinBogeyModel.SW160),
            Map.entry("df11g_bogey", BuiltinBogeyModel.DF11G),
            Map.entry("df11g_backward_bogey", BuiltinBogeyModel.DF11G_BACKWARD),
            Map.entry("ss7d_front_bogey", BuiltinBogeyModel.SS7D_FRONT),
            Map.entry("qj_bogey", BuiltinBogeyModel.QJ),
            Map.entry("qj_backward_bogey", BuiltinBogeyModel.QJ_BACKWARD),
            Map.entry("dt206_bogey", BuiltinBogeyModel.DT206),
            Map.entry("sktb200_bogey", BuiltinBogeyModel.SKTB200),
            Map.entry("crh1a_motor_bogey", BuiltinBogeyModel.CRH1A_MOTOR),
            Map.entry("crh1a_trailer_bogey", BuiltinBogeyModel.CRH1A_TRAILER)
    );

    /** Pure-Java ray-pick result capturing the hit cell, its world-space boxes, and squared ray distance. */
    public record PickHit(
            CarriageFlowCatalog.ModelCell cell,
            List<AABB> worldBoxes,
            double distSq
    ) {
        public PickHit {
            Objects.requireNonNull(cell, "cell");
            worldBoxes = worldBoxes == null ? List.of() : List.copyOf(worldBoxes);
        }
    }

    private final CarriageFlowCatalog.ModelSpec model;
    private final List<ModelPartRef> interiorParts;
    private final List<ModelPartRef> shellParts;
    private final List<VectorTextSurface> interiorSurfaces;
    private final List<VectorTextSurface> shellSurfaces;
    private final String trackGeometryId;

    public CarriageFlowPreviewEmitter(CarriageFlowCatalog.ModelSpec model) {
        this.model = Objects.requireNonNull(model, "model");
        this.trackGeometryId = (model.trackGeometryId() == null || model.trackGeometryId().isBlank())
                ? DEFAULT_TRACK_GEOMETRY
                : model.trackGeometryId();

        List<ModelPartRef> intParts = new ArrayList<>();
        List<ModelPartRef> extParts = new ArrayList<>();
        List<VectorTextSurface> intSurfs = new ArrayList<>();
        List<VectorTextSurface> extSurfs = new ArrayList<>();

        String modelTag = sanitizeId(model.id().toString());
        int cellIdx = 0;
        for (CarriageFlowCatalog.ModelCell cell : model.cells()) {
            List<ModelPartRef> targetParts = cell.shell() ? extParts : intParts;
            List<VectorTextSurface> targetSurfs = cell.shell() ? extSurfs : intSurfs;
            emitCell(modelTag, cellIdx++, cell, targetParts, targetSurfs);
        }

        this.interiorParts = List.copyOf(intParts);
        this.shellParts = List.copyOf(extParts);
        this.interiorSurfaces = List.copyOf(intSurfs);
        this.shellSurfaces = List.copyOf(extSurfs);
    }

    public CarriageFlowCatalog.ModelSpec model() {
        return model;
    }

    public List<ModelPartRef> interiorParts() {
        return interiorParts;
    }

    public List<ModelPartRef> shellParts() {
        return shellParts;
    }

    public List<VectorTextSurface> interiorSurfaces() {
        return interiorSurfaces;
    }

    public List<VectorTextSurface> shellSurfaces() {
        return shellSurfaces;
    }

    public String trackGeometryId() {
        return trackGeometryId;
    }

    // =========================================================================
    // API-6 Carousel Frame Emission (Interior + Lifted/Faded Shell + Rails)
    // =========================================================================

    /** Convenience overload emitting interior and shell {@link ActionGroupFrame}s without collecting surfaces. */
    public void appendCarriageGroups(
            List<ActionGroupFrame> outGroups,
            long baseGroupId,
            double wx,
            double wy,
            double wz,
            float opacity,
            float shellVis
    ) {
        appendCarriageGroups(outGroups, null, baseGroupId, wx, wy, wz, opacity, shellVis);
    }

    /**
     * Appends the pre-built interior and (when visible) lifted/faded shell {@link ActionGroupFrame}s
     * plus transformed dynamic signage {@link VectorTextSurface}s at world offset {@code (wx, wy, wz)}.
     *
     * <p>Shell cutaway matches original {@code CarriageFlowPreview.render}: when {@code shellVis > 0.001f},
     * shell lifts vertically by {@code (1 - shellVis) * 4.0} blocks with effective opacity
     * {@code opacity * shellVis}.
     */
    public void appendCarriageGroups(
            List<ActionGroupFrame> outGroups,
            List<VectorTextSurface> outSurfaces,
            long baseGroupId,
            double wx,
            double wy,
            double wz,
            float opacity,
            float shellVis
    ) {
        Objects.requireNonNull(outGroups, "outGroups");
        float safeOpacity = clampUnit(opacity);
        float safeShellVis = clampUnit(shellVis);
        if (safeOpacity <= SHELL_VISIBLE_EPSILON) {
            return;
        }
        if (!Double.isFinite(wx) || !Double.isFinite(wy) || !Double.isFinite(wz)) {
            return;
        }

        long interiorGroupId = baseGroupId == ActionGroupFrame.ROOT_PARENT ? 1L : baseGroupId;
        long shellGroupId = interiorGroupId + 1L;
        if (shellGroupId == ActionGroupFrame.ROOT_PARENT) {
            shellGroupId = 2L;
        }

        RenderPose interiorPose = RenderPose.translated(wx, wy, wz);
        InstanceParams interiorParams = InstanceParams.DEFAULT.withTint(argbWhiteWithAlpha(safeOpacity));
        if (!interiorParts.isEmpty() || !interiorSurfaces.isEmpty()) {
            outGroups.add(new ActionGroupFrame(
                    interiorGroupId,
                    ActionGroupFrame.ROOT_PARENT,
                    ActionGroupFrame.GroupKind.STATIC_WORLD,
                    1L,
                    interiorPose,
                    Optional.empty(),
                    interiorParts,
                    interiorParams
            ));
        }
        if (outSurfaces != null && !interiorSurfaces.isEmpty()) {
            for (VectorTextSurface surface : interiorSurfaces) {
                outSurfaces.add(rebindSurface(surface, interiorGroupId));
            }
        }

        if (safeShellVis > SHELL_VISIBLE_EPSILON) {
            double liftY = (1.0 - safeShellVis) * SHELL_LIFT_HEIGHT;
            RenderPose shellPose = RenderPose.translated(wx, wy + liftY, wz);
            float shellOpacity = safeOpacity * safeShellVis;
            InstanceParams shellParams = InstanceParams.DEFAULT.withTint(argbWhiteWithAlpha(shellOpacity));
            if (!shellParts.isEmpty() || !shellSurfaces.isEmpty()) {
                outGroups.add(new ActionGroupFrame(
                        shellGroupId,
                        ActionGroupFrame.ROOT_PARENT,
                        ActionGroupFrame.GroupKind.STATIC_WORLD,
                        1L,
                        shellPose,
                        Optional.empty(),
                        shellParts,
                        shellParams
                ));
            }
            if (outSurfaces != null && !shellSurfaces.isEmpty()) {
                for (VectorTextSurface surface : shellSurfaces) {
                    outSurfaces.add(rebindSurface(surface, shellGroupId));
                }
            }
        }
    }

    /**
     * Emits decorative standard-gauge preview rail tiles along {@code Z in [floor(minZ), ceil(maxZ)]}
     * centered at {@code X = -0.5, Y = 0.0} (matching original {@code CarriageFlowPreview.bakeRails}).
     */
    public void appendRailGroup(List<ActionGroupFrame> outGroups, long groupId, double minZ, double maxZ) {
        Objects.requireNonNull(outGroups, "outGroups");
        if (!Double.isFinite(minZ) || !Double.isFinite(maxZ) || maxZ < minZ) {
            return;
        }
        int startZ = (int) Math.floor(minZ);
        int endZ = (int) Math.ceil(maxZ);
        int count = endZ - startZ + 1;
        if (count > MAX_RAIL_TILES) {
            endZ = startZ + MAX_RAIL_TILES - 1;
            count = MAX_RAIL_TILES;
        }
        long safeGroupId = groupId == ActionGroupFrame.ROOT_PARENT ? 1L : groupId;
        List<ModelPartRef> parts = new ArrayList<>(count);
        for (int z = startZ; z <= endZ; z++) {
            parts.add(ModelPartRef.of(trackGeometryId, "cutout", RenderPose.translated(-0.5, 0.0, z)));
        }
        outGroups.add(new ActionGroupFrame(
                safeGroupId,
                ActionGroupFrame.ROOT_PARENT,
                ActionGroupFrame.GroupKind.STATIC_WORLD,
                1L,
                RenderPose.IDENTITY,
                Optional.empty(),
                parts,
                InstanceParams.DEFAULT
        ));
    }

    // =========================================================================
    // Pure-Java Ray-AABB Picking & Channel E Hover Outline
    // =========================================================================

    /**
     * Casts a ray from viewport pixel {@code (mouseX, mouseY)} through {@code invViewProj} and picks
     * the closest visible cell whose {@link CarriageFlowCatalog.ModelCell#shapeBoxes()} (shifted by
     * {@code (ox, oy, oz)}) intersects the ray segment.
     *
     * @return closest {@link PickHit} containing all world-shifted outline boxes of the winning cell,
     *         or {@code null} if no visible cell is hit
     */
    public PickHit pick(
            Mat4 invViewProj,
            int vpX,
            int vpY,
            int vpW,
            int vpH,
            double mouseX,
            double mouseY,
            double ox,
            double oy,
            double oz,
            boolean showShell
    ) {
        if (invViewProj == null || vpW <= 0 || vpH <= 0
                || !Double.isFinite(mouseX) || !Double.isFinite(mouseY)
                || !Double.isFinite(ox) || !Double.isFinite(oy) || !Double.isFinite(oz)) {
            return null;
        }

        double ndcX = ((mouseX - vpX) / (double) vpW) * 2.0 - 1.0;
        double ndcY = 1.0 - ((mouseY - vpY) / (double) vpH) * 2.0;
        Vec nearPt = unproject(invViewProj, ndcX, ndcY, -1.0);
        Vec farPt = unproject(invViewProj, ndcX, ndcY, 1.0);
        if (nearPt == null || farPt == null) {
            return null;
        }
        Vec dir = farPt.subtract(nearPt);
        if (dir.lengthSquared() < 1e-18) {
            return null;
        }

        CarriageFlowCatalog.ModelCell bestCell = null;
        List<AABB> bestBoxes = null;
        double bestDistSq = Double.POSITIVE_INFINITY;

        for (CarriageFlowCatalog.ModelCell cell : model.cells()) {
            if (cell.shell() && !showShell) {
                continue;
            }
            List<AABB> locals = cell.shapeBoxes();
            if (locals.isEmpty()) {
                continue;
            }
            double bx = ox + cell.pos().x();
            double by = oy + cell.pos().y();
            double bz = oz + cell.pos().z();
            double cellBestDistSq = Double.POSITIVE_INFINITY;
            for (AABB local : locals) {
                AABB worldBox = new AABB(
                        bx + local.minX(), by + local.minY(), bz + local.minZ(),
                        bx + local.maxX(), by + local.maxY(), bz + local.maxZ());
                double t = intersectSegmentAabb(nearPt, dir, worldBox);
                if (Double.isFinite(t)) {
                    Vec hitPt = nearPt.add(dir.scale(t));
                    double distSq = hitPt.subtract(nearPt).lengthSquared();
                    if (distSq < cellBestDistSq) {
                        cellBestDistSq = distSq;
                    }
                }
            }
            if (cellBestDistSq < bestDistSq) {
                bestDistSq = cellBestDistSq;
                bestCell = cell;
                List<AABB> shifted = new ArrayList<>(locals.size());
                for (AABB local : locals) {
                    shifted.add(new AABB(
                            bx + local.minX(), by + local.minY(), bz + local.minZ(),
                            bx + local.maxX(), by + local.maxY(), bz + local.maxZ()));
                }
                bestBoxes = shifted;
            }
        }

        return bestCell == null ? null : new PickHit(bestCell, bestBoxes, bestDistSq);
    }

    /**
     * Builds an API-6 Channel E golden wireframe {@link GizmoOverlaySubmission} for {@code hit} at
     * world carriage offset {@code (ox, oy, oz)} with {@link RenderPose#IDENTITY} framePose (zero
     * double-translation).
     */
    public static GizmoOverlaySubmission buildOutlineGizmo(PickHit hit, double ox, double oy, double oz) {
        if (hit == null || !Double.isFinite(ox) || !Double.isFinite(oy) || !Double.isFinite(oz)) {
            return null;
        }
        List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>();
        List<AABB> locals = hit.cell().shapeBoxes();
        if (!locals.isEmpty()) {
            Cell pos = hit.cell().pos();
            double bx = ox + pos.x();
            double by = oy + pos.y();
            double bz = oz + pos.z();
            for (AABB local : locals) {
                Vec mn = new Vec(bx + local.minX(), by + local.minY(), bz + local.minZ());
                Vec mx = new Vec(bx + local.maxX(), by + local.maxY(), bz + local.maxZ());
                prims.add(GizmoOverlaySubmission.GizmoPrimitive.wireframeBox(
                        mn, mx, OUTLINE_COLOR_ARGB, OUTLINE_LINE_WIDTH, false));
            }
        } else {
            for (AABB worldBox : hit.worldBoxes()) {
                prims.add(GizmoOverlaySubmission.GizmoPrimitive.wireframeBox(
                        worldBox.min(), worldBox.max(), OUTLINE_COLOR_ARGB, OUTLINE_LINE_WIDTH, false));
            }
        }
        if (prims.isEmpty()) {
            return null;
        }
        return new GizmoOverlaySubmission(
                OUTLINE_CHANNEL_ID,
                ActionGroupFrame.ROOT_PARENT,
                RenderPose.IDENTITY,
                prims
        );
    }

    // =========================================================================
    // Cell Geometry, Bogey & Signage Surface Pre-Baking
    // =========================================================================

    private static void emitCell(
            String modelTag,
            int cellIdx,
            CarriageFlowCatalog.ModelCell cell,
            List<ModelPartRef> outParts,
            List<VectorTextSurface> outSurfaces
    ) {
        Cell pos = cell.pos();
        CellPayload payload = cell.payload();

        // 1. Standalone bogey block (explicit BogeyCellData OR built-in standalone bogey block ID)
        BuiltinBogeyModel builtinBogey = cell.blockId().isHexie()
                ? BUILTIN_BOGEY_BLOCKS.get(cell.blockId().path())
                : null;
        if (payload instanceof BogeyCellData || builtinBogey != null) {
            BogeyCellData bogey = payload instanceof BogeyCellData b ? b : BogeyCellData.DEFAULT;
            emitBogeyCell(cell, pos, bogey, builtinBogey, false, outParts);
            return;
        }

        // 2. FreePlace custom-posed interior/roof block
        if (payload instanceof FreePlaceCellData fpData) {
            FreePlaceConfig cfg = FreePlaceConfig.fromCellData(fpData);
            FreePlaceModel fpModel = cfg.model();
            BlockId targetBlock = fpModel.blockId();
            if (targetBlock == null || targetBlock.isAir()) {
                return;
            }
            RenderPose fpPose = RenderPose.rigid(
                            new Vec(pos.x() + 0.5 + cfg.offsetX(),
                                    pos.y() + 0.5 + cfg.offsetY(),
                                    pos.z() + 0.5 + cfg.offsetZ()),
                            cfg.rotationQuat())
                    .compose(RenderPose.translated(-0.5, -0.5, -0.5));
            outParts.add(new ModelPartRef(targetBlock.toString(), "cutout", fpPose, InstanceParams.DEFAULT));
            return;
        }

        // 3. Standard blockstate model
        String geomId = cell.effectiveGeometryId();
        if (!geomId.isEmpty() && !cell.blockId().isAir()) {
            outParts.add(new ModelPartRef(
                    geomId, "cutout", RenderPose.translated(pos.x(), pos.y(), pos.z()), InstanceParams.DEFAULT));
        }

        // 4. CRH2A integrated head bogey when enabled
        if (payload instanceof HeadCellData.Crh2Head crh2 && crh2.bogeyEnabled()) {
            Face headFacing = parseFacing(cell.properties().get("facing"), Face.NORTH);
            Cell off = HeadLayoutMath.offset45(HeadLayoutMath.CRH2A_BOGEY_PART, headFacing);
            Cell bogeyCell = new Cell(pos.x() + off.x(), pos.y() + off.y(), pos.z() + off.z());
            emitBogeyCell(cell, bogeyCell, crh2.bogey(), BuiltinBogeyModel.DT206, true, outParts);
        }

        // 5. Dynamic signage & head-plate surfaces
        emitCellSignageSurfaces(modelTag, cellIdx, cell, outSurfaces);
    }

    private static void emitBogeyCell(
            CarriageFlowCatalog.ModelCell cell,
            Cell mountPos,
            BogeyCellData bogey,
            BuiltinBogeyModel blockDefault,
            boolean headIntegrated,
            List<ModelPartRef> outParts
    ) {
        String bogeyId = resolveBogeyModelId(bogey, blockDefault, cell.blockId());
        boolean xAxis;
        if (headIntegrated) {
            Face headFacing = parseFacing(cell.properties().get("facing"), Face.NORTH);
            xAxis = headFacing == Face.EAST || headFacing == Face.WEST;
        } else {
            xAxis = "x".equalsIgnoreCase(cell.properties().get("axis"));
        }

        // Parity with CarriageFlowModels.java:61-64 (static directional bogey 180-deg orientation)
        String assemblyDir = cell.properties().getOrDefault(
                "assembly_direction", cell.properties().get("AssemblyDirection"));
        boolean isSouthOrEast = "south".equalsIgnoreCase(assemblyDir) || "east".equalsIgnoreCase(assemblyDir);

        Point3 disp = BogeyTuning.longitudinalDisplacement(xAxis, bogey.longitudinal());
        // Note: BogeyRenderEmitter.addPart already adds +RAIL_HEIGHT_INCREASE, so total Y equals
        // mountPos.y + 0.5 + WORLD_BOGEY_MODEL_Y + RAIL_HEIGHT_INCREASE verbatim to CarriageFlowModels.java:58.
        Mat4 bogeyBase = Mat4.translation(
                mountPos.x() + 0.5 + disp.x(),
                mountPos.y() + 0.5 + BogeyRenderEmitter.WORLD_BOGEY_MODEL_Y,
                mountPos.z() + 0.5 + disp.z());
        if (xAxis) {
            bogeyBase = bogeyBase.mul(Mat4.rotationY(Math.PI * 0.5));
        }
        RenderPose bogeyBasePose = RenderPose.fromMat4(bogeyBase);
        List<ModelPartRef> bogeyParts = BogeyRenderEmitter.emitParts(
                bogeyId, 0.0, bogey.reversed(), Mat4.IDENTITY, false, 0.0, 1.4, null, isSouthOrEast);
        for (ModelPartRef part : bogeyParts) {
            outParts.add(new ModelPartRef(
                    part.geometryId(),
                    part.materialId(),
                    bogeyBasePose.compose(part.localPose()),
                    part.params()));
        }

        // Standalone bogey top/bolster blockstate placement (verbatim to CarriageFlowPreview.java:96-106)
        if (!headIntegrated) {
            String topGeom = cell.effectiveGeometryId();
            if (!topGeom.isEmpty()) {
                BogeyRenderEmitter.BogeyTopPlacement tp = BogeyRenderEmitter.computeTopPlacement(
                        bogeyId, bogey.floorHeight(), bogey.longitudinal(), bogey.headMounted(),
                        xAxis, false, bogey.reversed());
                Mat4 topMat;
                if (tp.mirrorAlongAxis()) {
                    Mat4 mirror = xAxis ? Mat4.scale(-1.0, 1.0, 1.0) : Mat4.scale(1.0, 1.0, -1.0);
                    topMat = Mat4.translation(
                                    mountPos.x() + 0.5 + tp.bolsterOffset().x(),
                                    mountPos.y() + tp.bolsterOffset().y(),
                                    mountPos.z() + 0.5 + tp.bolsterOffset().z())
                            .mul(mirror)
                            .mul(Mat4.translation(-0.5, 0.0, -0.5));
                } else {
                    topMat = Mat4.translation(
                            mountPos.x() + tp.bolsterOffset().x(),
                            mountPos.y() + tp.bolsterOffset().y(),
                            mountPos.z() + tp.bolsterOffset().z());
                }
                outParts.add(new ModelPartRef(topGeom, "cutout", RenderPose.fromMat4(topMat), InstanceParams.DEFAULT));
            }
        }
    }

    private static void emitCellSignageSurfaces(
            String modelTag,
            int cellIdx,
            CarriageFlowCatalog.ModelCell cell,
            List<VectorTextSurface> outSurfaces
    ) {
        Cell pos = cell.pos();
        CellPayload payload = cell.payload();
        Face facing = parseFacing(cell.properties().get("facing"), Face.NORTH);
        String idBase = "cflow_" + modelTag + "_" + cellIdx;

        if (payload instanceof SignageCellData.CarriageNoSign cn) {
            // Authoritative BE leftSide boolean (NEVER reads blockstate "open"!)
            outSurfaces.add(SignageSurfaceEmitter.buildCarriageNoSignSurface(
                    idBase + "_cn", 0L, 1L, pos, facing, cn));
        } else if (payload instanceof SignageCellData.CarriageTypeSign ct) {
            boolean reversed = "true".equals(cell.properties().get("open"));
            outSurfaces.add(SignageSurfaceEmitter.buildCarriageTypeSignSurface(
                    idBase + "_ct", 0L, 1L, pos, facing, reversed, ct));
        } else if (payload instanceof SignageCellData.LacqueredBoard lb) {
            outSurfaces.add(SignageSurfaceEmitter.buildLacqueredBoardSurface(
                    idBase + "_lb", 0L, 1L, pos, facing, lb));
        } else if (payload instanceof SignageCellData.TrainSpeedSign ts) {
            String slabRaw = cell.properties().getOrDefault("slab_type", cell.properties().get("type"));
            SignagePanelEnums.SlabTypes slabType = SignagePanelEnums.SlabTypes.fromName(
                    slabRaw, SignagePanelEnums.SlabTypes.S25B);
            outSurfaces.add(SignageSurfaceEmitter.buildTrainSpeedSignSurface(
                    idBase + "_ts", 0L, 1L, pos, facing, slabType.usesUpperSpeedSignHeight(), ts));
        } else if (payload instanceof SignageCellData.VehicleMarkingPanel vmp) {
            CarriageFlowCatalog.VehicleMarkingGeo geo = cell.markingGeo();
            Face geoFacing = geo != null ? geo.facing() : facing;
            AABB bounds = geo != null ? geo.bounds() : CarriageFlowCatalog.VehicleMarkingGeo.DEFAULT_BOUNDS;
            int slots = geo != null ? geo.slots() : 1;
            RenderPose panelRootPose = SignageSurfaceEmitter.blockFacingPose(pos, geoFacing);

            if (vmp.hasMarkings()) {
                PanelMarkingProfile profile = PanelMarkingProfile.inferFromModelName(cell.blockId().path());
                double depth = geo != null ? geo.depth() : profile.markingDepth();
                double harmonyOffsetY = geo != null ? geo.harmonyOffsetY() : profile.harmonyOffsetY();
                outSurfaces.add(SignageSurfaceEmitter.buildVehicleMarkingSurface(
                        idBase + "_vm", 0L, 1L, panelRootPose,
                        bounds, slots, depth, harmonyOffsetY, profile, vmp));
            }

            if (!vmp.carriageNumber().isBlank()) {
                PanelDisplayLayout mount = resolveDisplayMount(cell.properties());
                if (mount.hasNumber()) {
                    double depth = geo != null ? geo.depth() : CarriageFlowCatalog.VehicleMarkingGeo.DEFAULT_DEPTH;
                    outSurfaces.add(buildElectronicNumberSurface(
                            idBase + "_en", pos, geoFacing, bounds, depth,
                            mount, cell.properties(), vmp.carriageNumber()));
                }
            }
        } else if (payload instanceof SignageCellData.PassengerPanel pp) {
            if (!pp.carriageNumber().isBlank()) {
                PanelDisplayLayout mount = resolveDisplayMount(cell.properties());
                CarriageFlowCatalog.VehicleMarkingGeo geo = cell.markingGeo();
                Face geoFacing = geo != null ? geo.facing() : facing;
                AABB bounds = geo != null ? geo.bounds() : CarriageFlowCatalog.VehicleMarkingGeo.DEFAULT_BOUNDS;
                double depth = geo != null ? geo.depth() : CarriageFlowCatalog.VehicleMarkingGeo.DEFAULT_DEPTH;
                outSurfaces.add(buildElectronicNumberSurface(
                        idBase + "_en", pos, geoFacing, bounds, depth,
                        mount == PanelDisplayLayout.NONE ? PanelDisplayLayout.NUMBER_LEFT : mount,
                        cell.properties(), pp.carriageNumber()));
            }
        } else if (payload instanceof HeadCellData.Crh2Head crh2) {
            if (!crh2.number().isBlank()) {
                outSurfaces.addAll(HeadPlateSurfaceEmitter.buildCrh2aHeadNumberSurfaces(
                        idBase + "_crh2", 0L, 1L, pos, facing, crh2.number()));
            }
        } else if (payload instanceof HeadCellData.Ss7dHead ss7d) {
            outSurfaces.addAll(HeadPlateSurfaceEmitter.buildSs7dNumberPlateSurfaces(
                    idBase + "_ss7d", 0L, 1L, pos, facing,
                    ss7d.digits(), ss7d.depotLabel(), ss7d.endLabel(),
                    ss7d.depotVisible(), ss7d.hasSidePlates()));
        } else if (payload instanceof CouplerCellData coupler && coupler.endFace25g().isPresent()) {
            CouplerCellData.EndFace25gMarkingsData m = coupler.endFace25g().get();
            SignDataModels.EndFace25gMarkings converted = new SignDataModels.EndFace25gMarkings(
                    m.depot(), m.capacity(), m.tareWeight(), m.loadWeight(),
                    m.totalLength(), m.conversionLength(), m.endNumber(),
                    m.repairDates(), m.repairUnits(), m.emblemColor());
            outSurfaces.addAll(HeadPlateSurfaceEmitter.buildCarriage25gEndFaceSurfaces(
                    idBase + "_ef25g", 0L, 1L, pos, facing, converted));
        } else if (ENDFACE_25G_ID.equals(cell.blockId())) {
            outSurfaces.addAll(HeadPlateSurfaceEmitter.buildCarriage25gEndFaceSurfaces(
                    idBase + "_ef25g", 0L, 1L, pos, facing, SignDataModels.EndFace25gMarkings.DEFAULT));
        }
    }

    private static VectorTextSurface buildElectronicNumberSurface(
            String surfaceId,
            Cell pos,
            Face facing,
            AABB bounds,
            double depth,
            PanelDisplayLayout mount,
            Map<String, String> properties,
            String carriageNumber
    ) {
        SignagePanelEnums.PanelDisplayColumnKind col =
                SignagePanelEnums.PanelDisplayColumnKind.fromName(properties.get("display_column"));
        double handed = mount.numberLeft() ? 1.0 : -1.0;
        double localX = 0.5 + col.offset() - handed * PanelDisplayGeometry.NUMBER_OFFSET_X;
        double localY = bounds.maxY() - PanelDisplayGeometry.DISPLAY_TOP_INSET;
        double localZ = depth + PanelDisplayGeometry.SURFACE_THICKNESS + 0.002;
        RenderPose surfPose = SignageSurfaceEmitter.blockFacingPose(pos, facing)
                .compose(RenderPose.translated(localX, localY, localZ));
        SignDataModels.PassengerDisplayInfo info =
                new SignDataModels.PassengerDisplayInfo("", "", "", "", carriageNumber);
        return SignageSurfaceEmitter.buildPassengerDisplaySurface(
                surfaceId, 0L, 1L, surfPose, info, true, 0.0);
    }

    private static PanelDisplayLayout resolveDisplayMount(Map<String, String> properties) {
        String raw = properties.get("display_mount");
        if (raw != null) {
            return PanelDisplayLayout.fromName(raw);
        }
        return PanelDisplayLayout.NONE;
    }

    private static String resolveBogeyModelId(
            BogeyCellData bogey, BuiltinBogeyModel blockDefault, BlockId blockId) {
        String raw = bogey != null ? bogey.bogeyTypeId() : "";
        if (raw != null && !raw.isBlank()) {
            String trimmed = raw.trim();
            if (blockDefault == null || !isBogeyStyleFamilyId(trimmed, blockDefault)) {
                return trimmed;
            }
        }
        if (blockDefault != null) {
            return blockDefault.id().toString();
        }
        return blockId != null ? blockId.toString() : BuiltinBogeyModel.CW2.id().toString();
    }

    private static boolean isBogeyStyleFamilyId(String candidate, BuiltinBogeyModel blockDefault) {
        String lower = candidate.toLowerCase(Locale.ROOT);
        if (lower.equals(blockDefault.style().toString()) || lower.equals(blockDefault.style().path())) {
            return true;
        }
        return "hexie:crhbogey".equals(lower)
                || "crhbogey".equals(lower)
                || "hexie:hxstandardbogey".equals(lower)
                || "hxstandardbogey".equals(lower)
                || "hexie:loco".equals(lower)
                || "loco".equals(lower)
                || "hexie:steambogey".equals(lower)
                || "steambogey".equals(lower)
                || "hexie:df11gbogey".equals(lower)
                || "df11gbogey".equals(lower);
    }

    private static VectorTextSurface rebindSurface(VectorTextSurface base, long ownerGroupId) {
        return new VectorTextSurface(
                ownerGroupId + "_" + base.surfaceId(),
                ownerGroupId,
                base.revision(),
                base.localPose(),
                base.physicalWidthMeters(),
                base.physicalHeightMeters(),
                base.canvasWidthPx(),
                base.canvasHeightPx(),
                base.backgroundArgb(),
                base.emissive(),
                base.rects(),
                base.lines(),
                base.textRuns(),
                base.images(),
                base.quads(),
                base.doubleSided(),
                base.opaque(),
                base.verticalDepthProfile(),
                base.dynamicSurface()
        );
    }

    // =========================================================================
    // Ray & Math Helpers
    // =========================================================================

    private static Vec unproject(Mat4 inv, double x, double y, double z) {
        double ox = inv.get(0, 0) * x + inv.get(0, 1) * y + inv.get(0, 2) * z + inv.get(0, 3);
        double oy = inv.get(1, 0) * x + inv.get(1, 1) * y + inv.get(1, 2) * z + inv.get(1, 3);
        double oz = inv.get(2, 0) * x + inv.get(2, 1) * y + inv.get(2, 2) * z + inv.get(2, 3);
        double ow = inv.get(3, 0) * x + inv.get(3, 1) * y + inv.get(3, 2) * z + inv.get(3, 3);
        if (!Double.isFinite(ow) || Math.abs(ow) < 1e-12) {
            return null;
        }
        double rx = ox / ow;
        double ry = oy / ow;
        double rz = oz / ow;
        if (!Double.isFinite(rx) || !Double.isFinite(ry) || !Double.isFinite(rz)) {
            return null;
        }
        return new Vec(rx, ry, rz);
    }

    private static double intersectSegmentAabb(Vec origin, Vec dir, AABB box) {
        double tMin = 0.0;
        double tMax = 1.0;

        double[] o = {origin.x(), origin.y(), origin.z()};
        double[] d = {dir.x(), dir.y(), dir.z()};
        double[] bMin = {box.minX(), box.minY(), box.minZ()};
        double[] bMax = {box.maxX(), box.maxY(), box.maxZ()};

        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(d[axis]) < 1e-12) {
                if (o[axis] < bMin[axis] || o[axis] > bMax[axis]) {
                    return Double.NaN;
                }
            } else {
                double inv = 1.0 / d[axis];
                double t1 = (bMin[axis] - o[axis]) * inv;
                double t2 = (bMax[axis] - o[axis]) * inv;
                if (t1 > t2) {
                    double tmp = t1;
                    t1 = t2;
                    t2 = tmp;
                }
                tMin = Math.max(tMin, t1);
                tMax = Math.min(tMax, t2);
                if (tMin > tMax) {
                    return Double.NaN;
                }
            }
        }
        return tMin;
    }

    private static Face parseFacing(String raw, Face fallback) {
        Face parsed = BlockStateData.parseHorizontalFace(raw);
        return parsed != null ? parsed : fallback;
    }

    private static float clampUnit(float v) {
        if (!Float.isFinite(v) || v <= 0.0f) {
            return 0.0f;
        }
        return Math.min(1.0f, v);
    }

    private static int argbWhiteWithAlpha(float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(clampUnit(alpha) * 255.0f)));
        return (a << 24) | 0x00FFFFFF;
    }

    private static String sanitizeId(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        return sb.toString();
    }
}
