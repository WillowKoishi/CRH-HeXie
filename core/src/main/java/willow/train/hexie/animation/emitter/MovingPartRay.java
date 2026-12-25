package willow.train.hexie.animation.emitter;

import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.graph.CarriageRenderEmitter;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.carbody.geometry.PackHeadGeometryCatalog;
import willow.train.hexie.animation.coupler.CouplerRenderEmitter;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.PartTriangleSource;
import willow.train.hexie.render.RenderPose;

/** Intersect the actual part in its rendered pose. Distances stay in the incoming ray's units. */
public final class MovingPartRay {
    /** Broad phase around a floor mount, including the long wheelbase and offset of a QJ. */
    public static final double BOGEY_PICK_MARGIN = 5;

    static boolean nearBogey(Cell mount, SurfaceRay ray, double reach) {
        Vec delta = new Vec(mount.x() + .5, mount.y() + .5, mount.z() + .5).subtract(ray.origin());
        double lengthSquared = ray.direction().lengthSquared();
        if (lengthSquared == 0) return false;
        double t = Math.max(0, Math.min(reach, delta.dot(ray.direction()) / lengthSquared));
        return delta.subtract(ray.direction().scale(t)).lengthSquared() <= BOGEY_PICK_MARGIN * BOGEY_PICK_MARGIN;
    }

    public record Hit(Cell owner, String path, Vec point, Face face, double distance, PickSubPart part) {}

    private final SurfaceRay ray;
    private final float partial;
    private final PartTriangleSource meshes;
    private double limit;
    private Hit nearest;
    private boolean couplerSurface;
    private boolean doorSurface;

    public boolean hasCouplerSurface() { return couplerSurface; }
    public boolean hasDoorSurface() { return doorSurface; }

    public MovingPartRay(SurfaceRay ray, double reach, float partial, PartTriangleSource meshes) {
        this.ray = ray;
        this.partial = partial;
        this.meshes = meshes;
        this.limit = reach;
    }

    public Hit nearest() { return nearest; }

    /** Gear rotates under the body. The mechanical top is independently placed in the floor cell. */
    void testBogey(Cell mount, BogeyCellData data, boolean xAxis, BlockStateData top,
                   RenderPose support, java.util.List<ModelPartRef> parts) {
        for (ModelPartRef part : parts) {
            test(mount, "bogey", support.compose(part.localPose()),
                    meshes.surface(part.geometryId(), part.materialId()), PickSubPart.DEFAULT);
        }
        if (top == null) return;
        var placement = BogeyRenderEmitter.computeTopPlacement(data, xAxis, true);
        var pose = RenderPose.translated(mount.x(), mount.y(), mount.z())
                .compose(CarriageDynamicVisualEmitter.buildBolsterLocalPose(placement, xAxis, data.bogeyTypeId()));
        String geometry = BogeyRenderEmitter.bolsterGeometry(data.bogeyTypeId(),
                CarriageRenderEmitter.blockStateGeometryId(top));
        test(mount, "bogey", pose, meshes.surface(geometry, "cutout"), PickSubPart.DEFAULT);
    }

    void test(Cell owner, String path, ActionGroupFrame frame) {
        test(owner, path, interpolated(frame, partial), frame.parts(), frame.kind() == ActionGroupFrame.GroupKind.COUPLER);
    }

    public static RenderPose interpolated(ActionGroupFrame frame, float partial) {
        RenderPose pose = frame.currentPose();
        if (frame.previousMotionPose().isPresent()) {
            var prev = frame.previousMotionPose().get();
            var translation = prev.translation().add(pose.translation().subtract(prev.translation()).scale(partial));
            pose = new RenderPose(translation, prev.rotation().slerp(pose.rotation(), partial),
                    pose.scale(), pose.mirrorX(), pose.mirrorY(), pose.mirrorZ());
        }
        return pose;
    }

    public void testWorldEndFace(Cell owner, String path, Face facing, CouplerCellData.AdapterRecord adapter,
                                 float knuckleProgress) {
        var pose = RenderPose.translated(owner.x(), owner.y(), owner.z());
        var parts = CouplerRenderEmitter.emitWorldCoupler(path, facing, 1f, "", 0f, true);
        test(owner, path, pose, parts, true);
        if (adapter != null) {
            var stack = CarriageDynamicVisualEmitter.emitWorldCouplerDynamicParts(path, facing, 1f, adapter, knuckleProgress);
            test(owner, path, pose, stack, true);
        }
    }

    private void test(Cell owner, String path, RenderPose pose, java.util.List<ModelPartRef> parts, boolean coupler) {
        for (var part : parts) {
            var transform = pose.compose(part.localPose());
            String id = part.geometryId();
            PickSubPart kind = switch (id) {
                case CouplerRenderEmitter.CRH1_HEAD_COUPLER_REAR -> PickSubPart.DEFAULT;
                case CouplerRenderEmitter.CRH1_HEAD_COVER_UPPER, CouplerRenderEmitter.CRH1_HEAD_COVER_LOWER ->
                        PickSubPart.COUPLER_COVER;
                case CouplerRenderEmitter.RESCUE_BODY, CouplerRenderEmitter.RESCUE_KNUCKLE -> PickSubPart.COUPLER_ADAPTER;
                case CouplerRenderEmitter.CARRIAGE25_END_DOOR -> PickSubPart.ENDFACE_DOOR;
                default -> coupler
                        ? PickSubPart.COUPLER_HEAD : PickSubPart.DOOR_LEAF;
            };
            if (CouplerRenderEmitter.SS7D_HEAD_HOOK.equals(id) && Ss7d.HEAD != null) {
                // The rendered hook is a single piece. Only its authored head is interactive.
                test(owner, path, transform, Ss7d.HEAD, PickSubPart.COUPLER_HEAD);
                test(owner, path, transform, Ss7d.SHAFT, PickSubPart.DEFAULT);
            } else {
                test(owner, path, transform, meshes.surface(id, part.materialId()), kind);
            }
        }
    }

    private void test(Cell owner, String path, RenderPose pose, PartTriangleSource.Surface surface, PickSubPart kind) {
        if (surface == null) return;
        if (kind.isCouplerTarget()) couplerSurface = true;
        if (kind == PickSubPart.DOOR_LEAF || kind == PickSubPart.ENDFACE_DOOR) doorSurface = true;
        var transform = pose.toMat4();
        if (Math.abs(transform.determinant3x3()) < 1e-12) return;
        var inverse = transform.invertAffine();
        var local = new SurfaceRay(inverse.transformPosition(ray.origin()), inverse.transformDirection(ray.direction()));
        var hit = surface.pick(local, limit);
        if (hit == null) return;
        limit = hit.distance();
        Vec normal = transform.transformNormal(hit.normal());
        if (normal.dot(ray.direction()) > 0) normal = normal.scale(-1);
        nearest = new Hit(owner, path, ray.origin().add(ray.direction().scale(limit)), face(normal), limit, kind);
    }

    private static final class Ss7d {
        private static final PartTriangleSource.Surface HEAD = PackHeadGeometryCatalog.ss7dCouplerAuthored()
                .map(data -> surface(data.headTriangles())).orElse(null);
        private static final PartTriangleSource.Surface SHAFT = PackHeadGeometryCatalog.ss7dCouplerAuthored()
                .map(data -> surface(data.shaftTriangles())).orElse(null);

        private static PartTriangleSource.Surface surface(java.util.List<PackHeadGeometryCatalog.Triangle> triangles) {
            if (triangles.isEmpty()) return null;
            var vertices = new java.util.ArrayList<PartTriangleSource.TriangleVertex>(triangles.size() * 3);
            for (var t : triangles) {
                vertices.add(new PartTriangleSource.TriangleVertex(t.a(), Vec.ZERO));
                vertices.add(new PartTriangleSource.TriangleVertex(t.b(), Vec.ZERO));
                vertices.add(new PartTriangleSource.TriangleVertex(t.c(), Vec.ZERO));
            }
            return new PartTriangleSource.Surface(vertices);
        }
    }

    private static Face face(Vec n) {
        double x = Math.abs(n.x()), y = Math.abs(n.y()), z = Math.abs(n.z());
        if (x >= y && x >= z) return n.x() > 0 ? Face.EAST : Face.WEST;
        if (y >= z) return n.y() > 0 ? Face.UP : Face.DOWN;
        return n.z() > 0 ? Face.SOUTH : Face.NORTH;
    }
}
