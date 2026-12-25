package willow.train.hexie.animation.bogey;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.Viewport3DRequest;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.BogeyType;

/**
 * Pure-Java Channel D {@link Viewport3DRequest} builder for the standalone 3D Bogey Selection screen.
 *
 * <p>The preview uses the same authored
 * bogey models (frame, rotating wheelsets, suspension rods/dampers, QJ valve gear) via {@link BogeyRenderEmitter},
 * the authored top/bolster blockstate model via {@link BogeyRenderEmitter#computeTopPlacement},
 * and 16 scrolling standard-gauge track sleepers + steel rails beneath the wheels at 2 m/s.
 */
public final class BogeyPreviewViewport {
    private static final long PREVIEW_GROUP_ID = 0x424F4759_00000001L;
    private static final long TRACK_GROUP_ID = 0x424F4759_00000002L;
    private static final String TRACK_MESH_ID = "hexie:procedural/bogey_preview_track";
    private static final double RAIL_HEAD_Y = BogeyTuning.RAIL_SURFACE_HEIGHT;
    private static final double HALF_GAUGE = 1.435 * 0.5;
    private static final double PREVIEW_SPEED_MPS = 2.0;

    private BogeyPreviewViewport() {}

    /** Time-based wheel rotation angle matching original {@code BogeySelectionPreview} (2.0 m/s over wheelRadius). */
    public static double previewDistanceMeters(long elapsedMillis) {
        return (Math.floorMod(elapsedMillis, 3_600_000L)) * (PREVIEW_SPEED_MPS * 0.001);
    }

    /** Wheel angle in degrees for forward rolling along +Z while rails scroll toward -Z. */
    public static double wheelAngleDeg(double distanceMeters, double wheelRadius) {
        double r = Math.max(0.1, wheelRadius);
        return Math.toDegrees(distanceMeters / r) % 360.0;
    }

    public static Viewport3DRequest buildPreview(BogeyType bogey, double yawDeg, double pitchDeg,
                                                 int viewportW, int viewportH) {
        return buildPreview(bogey, yawDeg, pitchDeg, 0.0, false, viewportW, viewportH);
    }

    public static Viewport3DRequest buildPreview(BogeyType bogey, double yawDeg, double pitchDeg,
                                                 double wheelAngleDeg, boolean reversed,
                                                 int viewportW, int viewportH) {
        return buildPreview(bogey, yawDeg, pitchDeg, wheelAngleDeg, reversed,
                BogeyTuning.DEFAULT_HEIGHT, 0, 0.0, null, false, viewportW, viewportH);
    }

    public static Viewport3DRequest buildPreview(BogeyType bogey, double yawDeg, double pitchDeg,
                                                 double wheelAngleDeg, boolean reversed,
                                                 int floorHeight, int longitudinalTicks,
                                                 double scrollMeters, String topBlockStateKey,
                                                 int viewportW, int viewportH) {
        return buildPreview(bogey, yawDeg, pitchDeg, wheelAngleDeg, reversed,
                floorHeight, longitudinalTicks, scrollMeters, topBlockStateKey, true, viewportW, viewportH);
    }

    public static Viewport3DRequest buildPreview(BogeyType bogey, double yawDeg, double pitchDeg,
                                                 double wheelAngleDeg, boolean reversed,
                                                 int floorHeight, int longitudinalTicks,
                                                 double scrollMeters, String topBlockStateKey,
                                                 boolean includeTrack,
                                                 int viewportW, int viewportH) {
        return buildPreview(bogey, yawDeg, pitchDeg, wheelAngleDeg, reversed,
                floorHeight, longitudinalTicks, scrollMeters, topBlockStateKey, null, includeTrack,
                viewportW, viewportH);
    }

    public static Viewport3DRequest buildPreview(BogeyType bogey, double yawDeg, double pitchDeg,
                                                 double wheelAngleDeg, boolean reversed,
                                                 int floorHeight, int longitudinalTicks,
                                                 double scrollMeters, String topBlockStateKey,
                                                 String hostFloorBlockKey,
                                                 boolean includeTrack,
                                                 int viewportW, int viewportH) {
        Objects.requireNonNull(bogey, "bogey");
        boolean plate = BogeyRenderEmitter.isArticulatedPlate(bogey.id().toString());
        if (plate) wheelAngleDeg = 0;

        List<ModelPartRef> rawParts = BogeyRenderEmitter.emitParts(
                bogey.id().toString(),
                wheelAngleDeg,
                reversed,
                Mat4.IDENTITY,
                false,
                PREVIEW_SPEED_MPS / 20.0,
                QjRunningGearKinematics.MAX_SPEED_BPT,
                null,
                false);
        int clampedLong = BogeyTuning.clampLongitudinal(longitudinalTicks);
        double offset = BogeyTuning.longitudinalOffset(clampedLong);
        double heightOffset = BogeyTuning.heightOffset(
                BogeyTuning.validHeight(floorHeight) ? floorHeight : BogeyTuning.defaultFloorHeightFor(bogey.id().toString()));
        List<ModelPartRef> parts = new ArrayList<>(rawParts.size() + 2);
        for (ModelPartRef part : rawParts) {
            RenderPose pose = offset != 0.0
                    ? RenderPose.translated(0.0, 0.0, offset).compose(part.localPose())
                    : part.localPose();
            parts.add(new ModelPartRef(part.geometryId(), part.materialId(), pose, part.params()));
        }

        // Relative to bogey model origin (which sits at blockY + 0.5 + WORLD_BOGEY_MODEL_Y - heightOffset),
        // the stationary floor block (0,0,0) corner sits at (-0.5, 1.0 + 1/128 + heightOffset, -0.5).
        double blockOriginY = 1.0 + 1.0 / 128.0;
        double floorBlockY = blockOriginY + heightOffset;

        // Emit authored bolster positioned on top of the bogey (moving with longitudinal offset)
        String bolster = BogeyRenderEmitter.bolsterGeometry(bogey.id().toString(), topBlockStateKey);
        if (bolster != null) {
            BogeyRenderEmitter.BogeyTopPlacement tp = BogeyRenderEmitter.computeTopPlacement(
                    bogey.id().toString(), floorHeight, clampedLong, false, false, false, reversed);
            double bolsterY = floorBlockY + tp.bolsterOffset().y();
            Mat4 bolsterMat = Mat4.translation(-0.5 + tp.bolsterOffset().x(), bolsterY, -0.5 + tp.bolsterOffset().z());
            if (tp.mirrorAlongAxis()) {
                bolsterMat = Mat4.translation(0.0, 0.0, tp.bolsterOffset().z())
                        .mul(Mat4.scale(1.0, 1.0, -1.0))
                        .mul(Mat4.translation(-0.5 + tp.bolsterOffset().x(), bolsterY, -0.5));
            }
            parts.add(new ModelPartRef(bolster, "cutout",
                    RenderPose.fromMat4(bolsterMat), InstanceParams.DEFAULT));
            if ((hostFloorBlockKey == null || hostFloorBlockKey.isBlank()) && tp.showFloor()) {
                parts.add(new ModelPartRef(topBlockStateKey + "#bogey_floor", "cutout",
                        RenderPose.translated(-0.5, floorBlockY, -0.5), InstanceParams.DEFAULT));
            }
        }

        // Emit the actual host floor block (stationary at z=0) so longitudinal offset shifts the bogey visibly beneath it!
        if (hostFloorBlockKey != null && !hostFloorBlockKey.isBlank()) {
            parts.add(new ModelPartRef(hostFloorBlockKey, "solid",
                    RenderPose.translated(-0.5, floorBlockY, -0.5), InstanceParams.DEFAULT));
        }

        ActionGroupFrame bogeyFrame = new ActionGroupFrame(
                PREVIEW_GROUP_ID,
                ActionGroupFrame.ROOT_PARENT,
                ActionGroupFrame.GroupKind.STATIC_WORLD,
                Math.max(1L, Integer.toUnsignedLong(bogey.id().hashCode())
                        ^ Double.doubleToLongBits(wheelAngleDeg)
                        ^ (reversed ? 0x55AA55AAL : 0L)
                        ^ (floorHeight * 31L + clampedLong * 17L)
                        ^ (hostFloorBlockKey == null ? 0L : hostFloorBlockKey.hashCode())),
                RenderPose.IDENTITY,
                Optional.empty(),
                parts,
                InstanceParams.DEFAULT);

        List<ActionGroupFrame> groups = new ArrayList<>(2);
        groups.add(bogeyFrame);
        List<ProceduralMeshSpec> inlineMeshes = List.of();
        if (includeTrack && !plate) {
            // Scrolling 1.435m standard-gauge track + 16 sleepers (Create-free procedural inline mesh)
            double frac = scrollMeters - Math.floor(scrollMeters);
            ProceduralMeshSpec trackMesh = buildStandardGaugeTrackMesh(frac);
            ActionGroupFrame trackFrame = new ActionGroupFrame(
                    TRACK_GROUP_ID,
                    ActionGroupFrame.ROOT_PARENT,
                    ActionGroupFrame.GroupKind.STATIC_WORLD,
                    Math.max(1L, Double.doubleToLongBits(Math.round(frac * 200.0))),
                    RenderPose.IDENTITY,
                    Optional.empty(),
                    List.of(new ModelPartRef(TRACK_MESH_ID, "solid", RenderPose.IDENTITY, InstanceParams.DEFAULT)),
                    InstanceParams.DEFAULT);
            groups.add(trackFrame);
            inlineMeshes = List.of(trackMesh);
        }

        double camDist, lookY;
        if (plate) {
            boolean springs = BogeyRenderEmitter.ARTICULATED_AIR_SPRINGS.equals(bolster);
            camDist = springs ? 4.3 : 2.8;
            lookY = floorBlockY + (springs ? 9.5 : 10.0) / 16.0;
            pitchDeg = Math.max(-85, pitchDeg - 45);
        } else {
            String norm = BogeyRenderEmitter.normalizeKey(bogey.id().toString());
            boolean isLargeLoco = norm.startsWith("qj") || norm.startsWith("df11g");
            double axleSpan = bogey.model().geometry().axleSpan();
            camDist = isLargeLoco ? Math.max(6.2, axleSpan * 1.35 + 2.6) : Math.max(3.8, axleSpan * 1.45 + 1.8);
            lookY = RAIL_HEAD_Y + Math.max(0.45, bogey.model().geometry().wheelRadius());
        }

        return new Viewport3DRequest(
                "bogey_select_" + bogey.id().path(),
                Viewport3DRequest.Target.GUI_VIEWPORT,
                Math.max(64, viewportW),
                Math.max(64, viewportH),
                camDist,
                yawDeg,
                pitchDeg,
                38.0,
                new Vec(0.0, lookY, plate ? offset : 0.0),
                Viewport3DRequest.LightingPreset.STUDIO,
                groups,
                List.of(),
                inlineMeshes,
                List.of());
    }

    private static ProceduralMeshSpec buildStandardGaugeTrackMesh(double scrollFrac) {
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(256);
        int faceId = 0;
        // Two continuous 16-block steel rails (1.435m standard gauge, head top at RAIL_HEAD_Y = 0.75)
        double railTop = RAIL_HEAD_Y;
        double railBottom = RAIL_HEAD_Y - 0.14;
        double railHalfW = 0.038;
        int steelTop = 0xFF9EA6B0;
        int steelSide = 0xFF6B7178;
        for (double side : new double[]{-1.0, 1.0}) {
            double rx = side * HALF_GAUGE;
            faceId = appendBox(tris, faceId,
                    rx - railHalfW, railBottom, -8.5,
                    rx + railHalfW, railTop, 8.5,
                    steelTop, steelSide);
        }
        // 16 concrete sleepers scrolling toward -Z at 2 m/s (i = -8..7, z = i - scrollFrac)
        int sleeperTop = 0xFF8C877E;
        int sleeperSide = 0xFF68645C;
        double sleeperTopY = railBottom + 0.01;
        double sleeperBotY = sleeperTopY - 0.14;
        for (int i = -8; i < 8; i++) {
            double cz = i - scrollFrac;
            faceId = appendBox(tris, faceId,
                    -1.25, sleeperBotY, cz - 0.13,
                    1.25, sleeperTopY, cz + 0.13,
                    sleeperTop, sleeperSide);
        }
        // Crushed stone ballast bed beneath sleepers
        appendBox(tris, faceId,
                -1.65, sleeperBotY - 0.10, -8.5,
                1.65, sleeperBotY, 8.5,
                0xFF56534E, 0xFF43403C);
        return new ProceduralMeshSpec(TRACK_MESH_ID, 1L, tris);
    }

    private static int appendBox(List<ProceduralMeshSpec.Tri> out, int faceId,
                                 double x0, double y0, double z0,
                                 double x1, double y1, double z1,
                                 int topArgb, int sideArgb) {
        // +Y top
        appendQuad(out, faceId++, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, 0, 1, 0, topArgb);
        // -Y bottom
        appendQuad(out, faceId++, x0, y0, z1, x0, y0, z0, x1, y0, z0, x1, y0, z1, 0, -1, 0, sideArgb);
        // +X
        appendQuad(out, faceId++, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1, 0, 0, sideArgb);
        // -X
        appendQuad(out, faceId++, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0, sideArgb);
        // +Z
        appendQuad(out, faceId++, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1, sideArgb);
        // -Z
        appendQuad(out, faceId++, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0, 0, -1, sideArgb);
        return faceId;
    }

    private static void appendQuad(List<ProceduralMeshSpec.Tri> out, int faceId,
                                   double ax, double ay, double az,
                                   double bx, double by, double bz,
                                   double cx, double cy, double cz,
                                   double dx, double dy, double dz,
                                   double nx, double ny, double nz, int argb) {
        out.add(new ProceduralMeshSpec.Tri(faceId,
                ax, ay, az, nx, ny, nz, 0.0, 0.0,
                bx, by, bz, nx, ny, nz, 1.0, 0.0,
                cx, cy, cz, nx, ny, nz, 1.0, 1.0,
                "solid", argb, false));
        out.add(new ProceduralMeshSpec.Tri(faceId,
                ax, ay, az, nx, ny, nz, 0.0, 0.0,
                cx, cy, cz, nx, ny, nz, 1.0, 1.0,
                dx, dy, dz, nx, ny, nz, 0.0, 1.0,
                "solid", argb, false));
    }
}
