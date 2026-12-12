package willow.train.hexie.animation.coupler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongBinaryOperator;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.DeformedMeshSubmission;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.PartTriangleSource;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;

/**
 * Pure-Java Z7 emitter for authentic UV-mapped, textured end-face gangway bellows, outward-swinging
 * 25G DC600V end doors, and hanging inter-car electrical cables / brake air hoses via API-6 Channel C
 * {@link DeformedMeshSubmission} and {@link PartTriangleSource}.
 *
 * <p>Verbatim port of {@code CRH2EndFaceRenderer}, {@code CRH1EndFaceRenderer},
 * {@code Carriage25EndFaceRenderer}, {@code BellowsTriangles}, {@code BellowsVertices}, and
 * {@code CableTriangles} from {@code H:\hexie}. Each deformable part is uploaded once as a single-model
 * {@link ActionGroupFrame} so the platform renderer retains its canonical authored mesh (UVs, atlas
 * sprites, AO, submeshes) while updating deformed vertex positions and covector normals in-place.
 */
public final class EndFaceDeformEmitter {
    public static final String CRH2A_ENDFACE_PATH = "crh2a_endface";
    public static final String CRH1A_ENDFACE_PATH = "crh1a_endface";
    public static final String CARRIAGE25G_ENDFACE_PATH = "carriage25g_endface_dc600";

    // Exact original bellows geometry constants from CRH2EndFaceBlock / CRH1EndFaceBlock / Carriage25EndFaceRenderer
    public static final double CRH2_BASE_Z = -1.0 / 16.0;
    public static final double CRH2_FRONT_Z = -5.0 / 16.0;
    public static final double CRH2_MAX_THICK = 5.0 / 16.0;
    public static final BellowsDeformation.ContactSpan EMU_CONTACT_SPAN =
            new BellowsDeformation.ContactSpan(14.0 / 16.0, 51.0 / 16.0);

    public static final double CRH1_BASE_Z = -1.0 / 16.0;
    public static final double CRH1_FRONT_Z = -8.0 / 16.0;
    public static final double CRH1_MAX_THICK = 8.0 / 16.0;

    public static final double C25_SIDE_BASE_Z = -0.3125;
    public static final double C25_BOTTOM_BASE_Z = -0.0625;
    public static final double C25_FRONT_Z = -0.540625;
    public static final double C25_TOP_FRONT_Z = -0.546875;
    public static final double C25_MAX_REACH_Z = -0.665625;
    public static final double C25_SIDE_MAX = C25_SIDE_BASE_Z - C25_MAX_REACH_Z;
    public static final double C25_BOTTOM_MAX = C25_BOTTOM_BASE_Z - C25_MAX_REACH_Z;
    public static final BellowsDeformation.ContactSpan C25_CONTACT_SPAN =
            new BellowsDeformation.ContactSpan(1.0, 3.0);

    public static final double C25_DOOR_HINGE_X = 0.95;
    public static final double C25_DOOR_HINGE_Z = -0.1640625;
    public static final double C25_DOOR_OPEN_DEG = -90.0;

    // Exact original coupler pivots in block-corner NORTH space (ClientVisualRegistration / Carriage25EndFaceRenderer)
    public static final Vec PIVOT_CRH2 = CouplerRenderEmitter.CRH2_END_ARM_ORIGIN;
    public static final Vec PIVOT_CRH1 = CouplerRenderEmitter.CRH1_END_ARM_ORIGIN;
    public static final Vec PIVOT_C25 = CouplerRenderEmitter.CARRIAGE25_END_ARM_ORIGIN;

    public record BellowsSpec(String suffix, String modelId, double baseZ, double frontZ, double maxThickness) {
        public BellowsSpec {
            Objects.requireNonNull(suffix, "suffix");
            Objects.requireNonNull(modelId, "modelId");
            if (!(frontZ < baseZ)) {
                throw new IllegalArgumentException("Bellows must extend toward local north");
            }
            if (!(maxThickness >= baseZ - frontZ)) {
                throw new IllegalArgumentException("Maximum thickness must include the neutral bellows");
            }
        }
    }

    public static final List<BellowsSpec> CRH2_BELLOWS = List.of(
            new BellowsSpec("bl", CouplerRenderEmitter.CRH2_END_BELLOWS_LEFT, CRH2_BASE_Z, CRH2_FRONT_Z, CRH2_MAX_THICK),
            new BellowsSpec("br", CouplerRenderEmitter.CRH2_END_BELLOWS_RIGHT, CRH2_BASE_Z, CRH2_FRONT_Z, CRH2_MAX_THICK),
            new BellowsSpec("bt", CouplerRenderEmitter.CRH2_END_BELLOWS_TOP, CRH2_BASE_Z, CRH2_FRONT_Z, CRH2_MAX_THICK),
            new BellowsSpec("bb", CouplerRenderEmitter.CRH2_END_BELLOWS_BOTTOM, CRH2_BASE_Z, CRH2_FRONT_Z, CRH2_MAX_THICK));

    public static final List<BellowsSpec> CRH1_BELLOWS = List.of(
            new BellowsSpec("bl", CouplerRenderEmitter.CRH1_END_BELLOWS_LEFT, CRH1_BASE_Z, CRH1_FRONT_Z, CRH1_MAX_THICK),
            new BellowsSpec("br", CouplerRenderEmitter.CRH1_END_BELLOWS_RIGHT, CRH1_BASE_Z, CRH1_FRONT_Z, CRH1_MAX_THICK),
            new BellowsSpec("bt", CouplerRenderEmitter.CRH1_END_BELLOWS_TOP, CRH1_BASE_Z, CRH1_FRONT_Z, CRH1_MAX_THICK),
            new BellowsSpec("bb", CouplerRenderEmitter.CRH1_END_BELLOWS_BOTTOM, CRH1_BASE_Z, CRH1_FRONT_Z, CRH1_MAX_THICK));

    public static final List<BellowsSpec> C25_BELLOWS = List.of(
            new BellowsSpec("bl", CouplerRenderEmitter.CARRIAGE25_END_BELLOWS_LEFT, C25_SIDE_BASE_Z, C25_FRONT_Z, C25_SIDE_MAX),
            new BellowsSpec("br", CouplerRenderEmitter.CARRIAGE25_END_BELLOWS_RIGHT, C25_SIDE_BASE_Z, C25_FRONT_Z, C25_SIDE_MAX),
            new BellowsSpec("bt", CouplerRenderEmitter.CARRIAGE25_END_BELLOWS_TOP, C25_SIDE_BASE_Z, C25_TOP_FRONT_Z, C25_SIDE_MAX),
            new BellowsSpec("bb", CouplerRenderEmitter.CARRIAGE25_END_BELLOWS_BOTTOM, C25_BOTTOM_BASE_Z, C25_FRONT_Z, C25_BOTTOM_MAX));

    private EndFaceDeformEmitter() {}

    /** Normalizes either a bare block path or a namespaced block id (e.g. {@code "hexie:crh2a_endface"}). */
    public static String normalizeEndFacePath(String path) {
        if (path == null) return "";
        int colon = path.indexOf(':');
        return (colon >= 0 ? path.substring(colon + 1) : path).toLowerCase(Locale.ROOT);
    }

    /** Returns true if {@code path} identifies one of the 3 deformable end-face blocks (CRH2A, CRH1A, 25G). */
    public static boolean isSupportedEndFace(String path) {
        String p = normalizeEndFacePath(path);
        return CRH2A_ENDFACE_PATH.equals(p) || CRH1A_ENDFACE_PATH.equals(p) || CARRIAGE25G_ENDFACE_PATH.equals(p);
    }

    /**
     * Exact CRH2A black-cable variant compatibility verbatim to {@code CRH2EndFaceBlock.Type.blackCableCompatible}:
     * {@code original} never connects; {@code tilted} pairs with {@code tilted};
     * {@code horizontal_wired} and {@code horizontal_plain} are mutually compatible.
     */
    public static boolean blackCableCompatible(String ownVariant, String partnerVariant) {
        if (ownVariant == null || partnerVariant == null) return false;
        String own = ownVariant.trim().toLowerCase(Locale.ROOT);
        String other = partnerVariant.trim().toLowerCase(Locale.ROOT);
        if (!isKnownCrh2Variant(own) || !isKnownCrh2Variant(other)) return false;
        if ("original".equals(own) || "original".equals(other)) return false;
        return isCrh2HorizontalVariant(own) == isCrh2HorizontalVariant(other);
    }

    /** True for CRH2A horizontal cable connector variants ({@code horizontal_wired} or {@code horizontal_plain}). */
    public static boolean isCrh2HorizontalVariant(String variant) {
        if (variant == null) return false;
        String v = variant.trim().toLowerCase(Locale.ROOT);
        return "horizontal_wired".equals(v) || "horizontal_plain".equals(v);
    }

    private static boolean isKnownCrh2Variant(String normalizedVariant) {
        return "original".equals(normalizedVariant)
                || "tilted".equals(normalizedVariant)
                || "horizontal_wired".equals(normalizedVariant)
                || "horizontal_plain".equals(normalizedVariant);
    }

    /** Exact 25G DC600V outward-swinging end-door local hinge transform ({@code Carriage25EndFaceRenderer.java:137-143}). */
    public static Mat4 carriage25DoorLocalMatrix(float doorProgress) {
        float clamped = (float) MathClamp.clamp(Float.isFinite(doorProgress) ? doorProgress : 0.0f, 0.0, 1.0);
        float smooth = clamped * clamped * (3.0f - 2.0f * clamped);
        return Mat4.translation(C25_DOOR_HINGE_X, 0.0, C25_DOOR_HINGE_Z)
                .mul(Mat4.rotationY(Math.toRadians(C25_DOOR_OPEN_DEG * smooth)))
                .mul(Mat4.translation(-C25_DOOR_HINGE_X, 0.0, -C25_DOOR_HINGE_Z));
    }

    /** Exact 25G DC600V door pose in block/carriage coordinates for {@code (cell, facing, doorProgress)}. */
    public static RenderPose carriage25DoorPose(Cell cell, Face facing, float doorProgress) {
        RenderPose cellFacingPose = RenderPose.translated(cell.x(), cell.y(), cell.z())
                .compose(RenderPose.fromMat4(InterCarriageVisualEmitter.blockFacingTransform(facing)));
        return cellFacingPose.compose(RenderPose.fromMat4(carriage25DoorLocalMatrix(doorProgress)));
    }

    /** Emits textured bellows, optional swinging 25G end door, and coupled cables on a running carriage. */
    public static void emitCarriageEndFace(
            RenderSubmission.Builder builder,
            PartTriangleSource triangleSource,
            UUID carId,
            long bodyGid,
            Cell cell,
            String path,
            Face facing,
            String variant,
            float doorProgress,
            BellowsDeformation.PartnerMount partnerInBlockFrame,
            UUID partnerCarId,
            String partnerPath,
            String partnerVariant,
            Set<Long> liveChildren,
            LongBinaryOperator nextRevFn
    ) {
        emitCarriageEndFace(builder, triangleSource, carId, bodyGid, cell, path, facing, variant, doorProgress,
                partnerInBlockFrame, partnerCarId, partnerPath, partnerVariant, liveChildren, nextRevFn, true);
    }

    /** Emits textured bellows, coupled cables, and optionally the swinging 25G end door. */
    public static void emitCarriageEndFace(
            RenderSubmission.Builder builder,
            PartTriangleSource triangleSource,
            UUID carId,
            long bodyGid,
            Cell cell,
            String path,
            Face facing,
            String variant,
            float doorProgress,
            BellowsDeformation.PartnerMount partnerInBlockFrame,
            UUID partnerCarId,
            String partnerPath,
            String partnerVariant,
            Set<Long> liveChildren,
            LongBinaryOperator nextRevFn,
            boolean emitDoor
    ) {
        BellowsDeformation.Parameters bParams = partnerInBlockFrame != null
                ? new BellowsDeformation.Parameters(true, partnerInBlockFrame, 0.0, 0.0, 0.0)
                : new BellowsDeformation.Parameters(false, null, 0.0, 0.0, 0.0);
        emitCarriageEndFaceWithParameters(
                builder, triangleSource, carId, bodyGid, cell, path, facing, variant, doorProgress,
                bParams, partnerCarId, partnerPath, partnerVariant, liveChildren, nextRevFn, emitDoor);
    }

    /**
     * Emits textured bellows, optional swinging 25G end door, and coupled cables on a running carriage
     * using explicit {@link BellowsDeformation.Parameters} (preserving yaw/pitch/extension when {@code partnerMount == null}).
     */
    public static void emitCarriageEndFaceWithParameters(
            RenderSubmission.Builder builder,
            PartTriangleSource triangleSource,
            UUID carId,
            long bodyGid,
            Cell cell,
            String path,
            Face facing,
            String variant,
            float doorProgress,
            BellowsDeformation.Parameters bellowsParameters,
            UUID partnerCarId,
            String partnerPath,
            String partnerVariant,
            Set<Long> liveChildren,
            LongBinaryOperator nextRevFn
    ) {
        emitCarriageEndFaceWithParameters(builder, triangleSource, carId, bodyGid, cell, path, facing, variant,
                doorProgress, bellowsParameters, partnerCarId, partnerPath, partnerVariant, liveChildren, nextRevFn, true);
    }

    private static void emitCarriageEndFaceWithParameters(
            RenderSubmission.Builder builder,
            PartTriangleSource triangleSource,
            UUID carId,
            long bodyGid,
            Cell cell,
            String path,
            Face facing,
            String variant,
            float doorProgress,
            BellowsDeformation.Parameters bellowsParameters,
            UUID partnerCarId,
            String partnerPath,
            String partnerVariant,
            Set<Long> liveChildren,
            LongBinaryOperator nextRevFn,
            boolean emitDoor
    ) {
        Objects.requireNonNull(builder, "builder");
        Objects.requireNonNull(cell, "cell");
        PartTriangleSource source = triangleSource != null ? triangleSource : PartTriangleSource.EMPTY;
        LongBinaryOperator revFn = nextRevFn != null ? nextRevFn : (gid, sig) -> sig == 0L ? 1L : sig;
        Face safeFacing = facing != null ? facing : Face.NORTH;
        String normPath = normalizeEndFacePath(path);

        List<BellowsSpec> specs;
        BellowsDeformation.ContactSpan span;
        Vec pivot;
        if (CRH2A_ENDFACE_PATH.equals(normPath)) {
            specs = CRH2_BELLOWS;
            span = EMU_CONTACT_SPAN;
            pivot = PIVOT_CRH2;
        } else if (CRH1A_ENDFACE_PATH.equals(normPath)) {
            specs = CRH1_BELLOWS;
            span = EMU_CONTACT_SPAN;
            pivot = PIVOT_CRH1;
        } else if (CARRIAGE25G_ENDFACE_PATH.equals(normPath)) {
            specs = C25_BELLOWS;
            span = C25_CONTACT_SPAN;
            pivot = PIVOT_C25;
        } else {
            return;
        }

        RenderPose cellFacingPose = RenderPose.translated(cell.x(), cell.y(), cell.z())
                .compose(RenderPose.fromMat4(InterCarriageVisualEmitter.blockFacingTransform(safeFacing)));
        String cellKey = cell.x() + "," + cell.y() + "," + cell.z();

        BellowsDeformation.Parameters bParams = bellowsParameters != null
                ? bellowsParameters
                : new BellowsDeformation.Parameters(false, null, 0.0, 0.0, 0.0);
        BellowsDeformation.PartnerMount partnerInBlockFrame = bParams.partnerMount();

        for (BellowsSpec spec : specs) {
            long gid = endFaceGroupId(carId, "ef_" + spec.suffix() + ":" + cellKey);
            boolean restFree = !bParams.coupled()
                    && partnerInBlockFrame == null
                    && Math.abs(bParams.yawRad()) < 1e-6
                    && Math.abs(bParams.pitchRad()) < 1e-6
                    && Math.abs(bParams.extension()) < 1e-6;
            if (restFree) {
                ActionGroupFrame.GroupKind bellowsKind = bodyGid == ActionGroupFrame.ROOT_PARENT
                        ? ActionGroupFrame.GroupKind.STATIC_WORLD
                        : ActionGroupFrame.GroupKind.ATTACHMENT;
                if (emitDeformedBellowsPart(builder, source, gid, bodyGid, bellowsKind,
                        cellFacingPose, spec.modelId(),
                        () -> BellowsDeformation.free(spec.baseZ(), spec.frontZ(), spec.maxThickness()).withContactSpan(span),
                        1L) && liveChildren != null) {
                    liveChildren.add(gid);
                }
            } else {
                BellowsDeformation def = BellowsDeformation.of(
                        pivot, spec.baseZ(), spec.frontZ(), spec.maxThickness(), bParams, 0.5)
                        .withContactSpan(span);
                // Millimetre-scale movement matters here. Ignore only floating point noise
                // from converting world coordinates into the local mounting plane.
                long deformSig = mixPose(17L, def.deltaAtOrigin());
                deformSig = mixPose(deformSig, def.slopeX());
                deformSig = mixPose(deformSig, def.slopeY());
                long deformRev = canonicalDeformRev(deformSig);
                if (emitDeformedBellowsPart(builder, source, gid, bodyGid, ActionGroupFrame.GroupKind.ATTACHMENT,
                        cellFacingPose, spec.modelId(), () -> def, deformRev) && liveChildren != null) {
                    liveChildren.add(gid);
                }
            }
        }

        // 25G DC600V outward-swinging end door (Carriage25EndFaceRenderer.java:133-143)
        if (emitDoor && CARRIAGE25G_ENDFACE_PATH.equals(normPath)) {
            long dGid = endFaceGroupId(carId, "ef_door:" + cellKey);
            if (liveChildren != null) liveChildren.add(dGid);
            RenderPose doorPose = cellFacingPose.compose(RenderPose.fromMat4(carriage25DoorLocalMatrix(doorProgress)));
            builder.addGroup(new ActionGroupFrame(
                    dGid, bodyGid, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART, 1L,
                    doorPose, Optional.empty(),
                    List.of(ModelPartRef.of(CouplerRenderEmitter.CARRIAGE25_END_DOOR, "cutout")),
                    InstanceParams.DEFAULT));
        }

        // Inter-car textured cables & air hoses (strictly partner-block & variant validated per CRH2EndFaceRenderer / Carriage25EndFaceRenderer)
        if (partnerInBlockFrame == null) return;
        String normPartnerPath = normalizeEndFacePath(partnerPath);
        boolean primaryOwner = isPrimaryOwner(carId, partnerCarId);

        if (CRH2A_ENDFACE_PATH.equals(normPath)
                && primaryOwner
                && CRH2A_ENDFACE_PATH.equals(normPartnerPath)
                && blackCableCompatible(variant, partnerVariant)) {
            boolean horizontal = isCrh2HorizontalVariant(variant);
            String modelId = horizontal
                    ? CouplerRenderEmitter.CRH2_END_CABLE_HORIZONTAL
                    : CouplerRenderEmitter.CRH2_END_CABLE_TILTED;
            CableDeformation.RestShape rest = horizontal
                    ? BuiltinCableShapes.CRH2A_HORIZONTAL
                    : BuiltinCableShapes.CRH2A_TILTED;
            long cGid = endFaceGroupId(carId, "ef_cable:" + cellKey);
            long cSig = cablePoseSignature(partnerInBlockFrame) ^ (horizontal ? 0L : 1L);
            long cRev = canonicalDeformRev(cSig);
            if (emitDeformedCablePart(builder, source, cGid, bodyGid, cellFacingPose, modelId,
                    () -> solvePartnerCable(rest, partnerInBlockFrame, false), cRev) && liveChildren != null) {
                liveChildren.add(cGid);
            }
        } else if (CARRIAGE25G_ENDFACE_PATH.equals(normPath)
                && CARRIAGE25G_ENDFACE_PATH.equals(normPartnerPath)) {
            long pSig = cablePoseSignature(partnerInBlockFrame);
            emit25gCable(builder, source, carId, bodyGid, cellKey, cellFacingPose, liveChildren, revFn,
                    "c_empty", CouplerRenderEmitter.CARRIAGE25_END_CABLE_EMPTY, BuiltinCableShapes.CARRIAGE25_EMPTY, partnerInBlockFrame, pSig ^ 1L);
            emit25gCable(builder, source, carId, bodyGid, cellKey, cellFacingPose, liveChildren, revFn,
                    "c_dc600", CouplerRenderEmitter.CARRIAGE25_END_CABLE_DC600, BuiltinCableShapes.CARRIAGE25_DC600, partnerInBlockFrame, pSig ^ 2L);
            emit25gCable(builder, source, carId, bodyGid, cellKey, cellFacingPose, liveChildren, revFn,
                    "c_ctrl", CouplerRenderEmitter.CARRIAGE25_END_CABLE_CONTROL, BuiltinCableShapes.CARRIAGE25_CONTROL, partnerInBlockFrame, pSig ^ 3L);
            emit25gCable(builder, source, carId, bodyGid, cellKey, cellFacingPose, liveChildren, revFn,
                    "c_110v", CouplerRenderEmitter.CARRIAGE25_END_CABLE_110V, BuiltinCableShapes.CARRIAGE25_POWER_110V, partnerInBlockFrame, pSig ^ 4L);
            if (primaryOwner) {
                emit25gCable(builder, source, carId, bodyGid, cellKey, cellFacingPose, liveChildren, revFn,
                        "c_hose", CouplerRenderEmitter.CARRIAGE25_END_AIR_HOSE, BuiltinCableShapes.CARRIAGE25_AIR_HOSE, partnerInBlockFrame, pSig ^ 5L);
            }
        }
    }

    /** Emits free-resting textured bellows (and swinging door for 25G DC600V) for a static world end-face block. */
    public static void emitWorldEndFace(
            RenderSubmission.Builder builder,
            PartTriangleSource triangleSource,
            long baseGid,
            Cell cell,
            String path,
            Face facing,
            float doorProgress
    ) {
        Objects.requireNonNull(builder, "builder");
        Objects.requireNonNull(cell, "cell");
        PartTriangleSource source = triangleSource != null ? triangleSource : PartTriangleSource.EMPTY;
        Face safeFacing = facing != null ? facing : Face.NORTH;
        String normPath = normalizeEndFacePath(path);

        List<BellowsSpec> specs;
        BellowsDeformation.ContactSpan span;
        if (CRH2A_ENDFACE_PATH.equals(normPath)) {
            specs = CRH2_BELLOWS;
            span = EMU_CONTACT_SPAN;
        } else if (CRH1A_ENDFACE_PATH.equals(normPath)) {
            specs = CRH1_BELLOWS;
            span = EMU_CONTACT_SPAN;
        } else if (CARRIAGE25G_ENDFACE_PATH.equals(normPath)) {
            specs = C25_BELLOWS;
            span = C25_CONTACT_SPAN;
        } else {
            return;
        }

        RenderPose cellFacingPose = RenderPose.translated(cell.x(), cell.y(), cell.z())
                .compose(RenderPose.fromMat4(InterCarriageVisualEmitter.blockFacingTransform(safeFacing)));

        for (int i = 0; i < specs.size(); i++) {
            BellowsSpec spec = specs.get(i);
            long gid = baseGid ^ ((long) (i + 1) << 40);
            emitDeformedBellowsPart(builder, source, gid, ActionGroupFrame.ROOT_PARENT,
                    ActionGroupFrame.GroupKind.STATIC_WORLD, cellFacingPose, spec.modelId(),
                    () -> BellowsDeformation.free(spec.baseZ(), spec.frontZ(), spec.maxThickness()).withContactSpan(span),
                    1L);
        }

        if (CARRIAGE25G_ENDFACE_PATH.equals(normPath)) {
            long dGid = baseGid ^ (5L << 40);
            RenderPose doorPose = cellFacingPose.compose(RenderPose.fromMat4(carriage25DoorLocalMatrix(doorProgress)));
            builder.addGroup(new ActionGroupFrame(
                    dGid, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.DOOR_OR_MOVING_PART, 1L,
                    doorPose, Optional.empty(),
                    List.of(ModelPartRef.of(CouplerRenderEmitter.CARRIAGE25_END_DOOR, "cutout")),
                    InstanceParams.DEFAULT));
        }
    }

    /** Primary-owner tiebreaker matching {@code endpoint.compareTo(partner.endpoint()) < 0}. */
    public static boolean isPrimaryOwner(UUID ownId, UUID partnerId) {
        if (partnerId == null) return true;
        return ownId != null && ownId.compareTo(partnerId) < 0;
    }

    private static void emit25gCable(
            RenderSubmission.Builder builder, PartTriangleSource source,
            UUID carId, long bodyGid, String cellKey, RenderPose cellFacingPose,
            Set<Long> liveChildren, LongBinaryOperator revFn,
            String keySuffix, String modelId, CableDeformation.RestShape rest,
            BellowsDeformation.PartnerMount partner, long sig
    ) {
        long gid = endFaceGroupId(carId, "ef_" + keySuffix + ":" + cellKey);
        long cRev = canonicalDeformRev(sig);
        if (emitDeformedCablePart(builder, source, gid, bodyGid, cellFacingPose, modelId,
                () -> solvePartnerCable(rest, partner, true), cRev) && liveChildren != null) {
            liveChildren.add(gid);
        }
    }

    private record SharedDeformGeometry(List<Vec> vertices, List<Vec> normals) {}
    private record SharedDeformKey(String modelId, long deformRev) {}
    private record CachedDeform(String modelId, DeformedMeshSubmission mesh) {}

    private static final Map<Long, CachedDeform> DEFORM_SUBMISSION_CACHE = boundedCache(4096);
    private static final Map<SharedDeformKey, SharedDeformGeometry> SHARED_GEOMETRY_CACHE = boundedCache(512);

    // Continuously changing poses must not evict every stationary train at once.
    private static <K, V> Map<K, V> boundedCache(int limit) {
        return Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > limit;
            }
        });
    }

    public static void clearDeformCache() {
        DEFORM_SUBMISSION_CACHE.clear();
        SHARED_GEOMETRY_CACHE.clear();
    }

    private static long canonicalDeformRev(long sig) {
        long h = sig ^ (sig >>> 33);
        h *= 0xff51afd7ed558ccdL;
        h ^= (h >>> 33);
        h &= 0x7FFF_FFFF_FFFF_FFFFL;
        return (h <= 1L) ? 2L : h;
    }

    private static boolean emitDeformedBellowsPart(
            RenderSubmission.Builder builder, PartTriangleSource source,
            long gid, long parentGid, ActionGroupFrame.GroupKind kind,
            RenderPose groupPose, String modelId,
            java.util.function.Supplier<BellowsDeformation> defSupplier, long deformRev
    ) {
        List<PartTriangleSource.TriangleVertex> verts = source.trianglesFor(modelId, "cutout");
        if (verts == null || verts.isEmpty() || verts.size() % 3 != 0) return false;
        builder.addGroup(new ActionGroupFrame(
                gid, parentGid, kind, Integer.toUnsignedLong(modelId.hashCode()), groupPose, Optional.empty(),
                List.of(ModelPartRef.of(modelId, "cutout")), InstanceParams.DEFAULT));

        int n = verts.size();
        CachedDeform entry = DEFORM_SUBMISSION_CACHE.get(gid);
        DeformedMeshSubmission cached = entry != null && modelId.equals(entry.modelId()) ? entry.mesh() : null;
        if (cached != null && cached.poseRevision() == deformRev && cached.vertices().size() == n) {
            builder.addDeformedMesh(cached);
            return true;
        }
        SharedDeformKey sharedKey = new SharedDeformKey(modelId, deformRev);
        SharedDeformGeometry geom = SHARED_GEOMETRY_CACHE.get(sharedKey);
        if (geom == null || geom.vertices().size() != n) {
            BellowsDeformation def = defSupplier.get();
            List<Vec> outVerts = new ArrayList<>(n);
            List<Vec> outNormals = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                PartTriangleSource.TriangleVertex tv = verts.get(i);
                Vec p = tv.pos();
                outVerts.add(def.deformVertex(p));
                outNormals.add(def.deformNormal(p, tv.normal()));
            }
            geom = new SharedDeformGeometry(List.copyOf(outVerts), List.copyOf(outNormals));
            SHARED_GEOMETRY_CACHE.put(sharedKey, geom);
        }
        DeformedMeshSubmission built = new DeformedMeshSubmission(gid, gid, deformRev, geom.vertices(), geom.normals());
        DEFORM_SUBMISSION_CACHE.put(gid, new CachedDeform(modelId, built));
        builder.addDeformedMesh(built);
        return true;
    }

    private static boolean emitDeformedCablePart(
            RenderSubmission.Builder builder, PartTriangleSource source,
            long gid, long bodyGid, RenderPose groupPose,
            String modelId, java.util.function.Supplier<CableDeformation> defSupplier, long deformRev
    ) {
        List<PartTriangleSource.TriangleVertex> verts = source.trianglesFor(modelId, "cutout");
        if (verts == null || verts.isEmpty() || verts.size() % 3 != 0) return false;
        builder.addGroup(new ActionGroupFrame(
                gid, bodyGid, ActionGroupFrame.GroupKind.ATTACHMENT, Integer.toUnsignedLong(modelId.hashCode()), groupPose, Optional.empty(),
                List.of(ModelPartRef.of(modelId, "cutout")), InstanceParams.DEFAULT));

        int n = verts.size();
        CachedDeform entry = DEFORM_SUBMISSION_CACHE.get(gid);
        DeformedMeshSubmission cached = entry != null && modelId.equals(entry.modelId()) ? entry.mesh() : null;
        if (cached != null && cached.poseRevision() == deformRev && cached.vertices().size() == n) {
            builder.addDeformedMesh(cached);
            return true;
        }
        SharedDeformKey sharedKey = new SharedDeformKey(modelId, deformRev);
        SharedDeformGeometry geom = SHARED_GEOMETRY_CACHE.get(sharedKey);
        if (geom == null || geom.vertices().size() != n) {
            CableDeformation def = defSupplier.get();
            List<Vec> outVerts = new ArrayList<>(n);
            List<Vec> outNormals = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                PartTriangleSource.TriangleVertex tv = verts.get(i);
                Vec p = tv.pos();
                outVerts.add(def.position(p));
                outNormals.add(def.normal(p, tv.normal()));
            }
            geom = new SharedDeformGeometry(List.copyOf(outVerts), List.copyOf(outNormals));
            SHARED_GEOMETRY_CACHE.put(sharedKey, geom);
        }
        DeformedMeshSubmission built = new DeformedMeshSubmission(gid, gid, deformRev, geom.vertices(), geom.normals());
        DEFORM_SUBMISSION_CACHE.put(gid, new CachedDeform(modelId, built));
        builder.addDeformedMesh(built);
        return true;
    }

    /** Exact verbatim partner cable endpoint solver from {@code CRH2EndFaceRenderer} &amp; {@code Carriage25EndFaceRenderer}. */
    public static CableDeformation solvePartnerCable(CableDeformation.RestShape shape,
                                                     BellowsDeformation.PartnerMount partner,
                                                     boolean mirrorXSocket) {
        Objects.requireNonNull(shape, "shape");
        Objects.requireNonNull(partner, "partner");
        CableDeformation.Endpoint start = shape.start();
        Quat rot = partner.rotation().normalize();
        Vec socket = mirrorXSocket
                ? new Vec(1.0 - start.position().x(), start.position().y(), start.position().z())
                : start.position();
        Vec endPos = partner.transform(socket);
        Vec endTangent = rot.rotate(start.tangent()).scale(-1.0);
        // Undo authored 180-deg Y turn on far ring before applying actual mate pose
        Vec endUp = rot.rotate(rotateYPi(shape.end().up()));
        CableDeformation.Endpoint end = new CableDeformation.Endpoint(endPos, endTangent, endUp);
        Vec sag = shape.sagDirection();
        Vec sharedSag = sag.add(rot.rotate(rotateYPi(sag)));
        if (sharedSag.length() > 1e-4) {
            sag = sharedSag.scale(1.0 / sharedSag.length());
        }
        return CableDeformation.solve(shape, start, end, sag);
    }

    /** Rotates a vector by {@code ±π} around the vertical Y axis: {@code (x, y, z) -> (-x, y, -z)}. */
    public static Vec rotateYPi(Vec v) {
        return new Vec(-v.x(), v.y(), -v.z());
    }

    private static long mixPose(long hash, double value) {
        return (hash ^ Math.round(value * 1_000_000.0)) * 0x100000001b3L;
    }

    public static long cablePoseSignature(BellowsDeformation.PartnerMount p) {
        Quat q = p.rotation().normalize();
        // Opposing mounts are near a half-turn. Choose the dominant component for sign stability.
        double dominant = Math.abs(q.y()) > Math.abs(q.w()) ? q.y() : q.w();
        if (Math.abs(q.x()) > Math.abs(dominant)) dominant = q.x();
        if (Math.abs(q.z()) > Math.abs(dominant)) dominant = q.z();
        double sign = dominant < 0.0 ? -1.0 : 1.0;
        long h = mixPose(17L, p.position().x());
        h = mixPose(h, p.position().y());
        h = mixPose(h, p.position().z());
        h = mixPose(h, q.x() * sign);
        h = mixPose(h, q.y() * sign);
        h = mixPose(h, q.z() * sign);
        return mixPose(h, q.w() * sign);
    }

    /** Deterministic FNV-1a group ID for carriage end-face bellows, door, and cable child groups. */
    public static long endFaceGroupId(UUID carId, String partKey) {
        long h = 0xcbf29ce484222325L;
        if (carId != null) {
            h ^= carId.getMostSignificantBits();
            h *= 0x100000001b3L;
            h ^= carId.getLeastSignificantBits();
            h *= 0x100000001b3L;
        }
        if (partKey != null) {
            for (int i = 0; i < partKey.length(); i++) {
                h ^= partKey.charAt(i);
                h *= 0x100000001b3L;
            }
        }
        return 0x45460000_00000000L | (h & 0x0000FFFFFFFFFFFFL);
    }
}
