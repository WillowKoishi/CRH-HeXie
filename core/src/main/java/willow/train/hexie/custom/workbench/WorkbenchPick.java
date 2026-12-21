package willow.train.hexie.custom.workbench;

import java.util.function.Function;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorMotionType;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;

/** One nearest surface and one nearest handle, both measured in scene-local blocks. */
final class WorkbenchPick {
    private static final double HANDLE_TOLERANCE = 0.02;

    enum Kind { MESH, BOX, HINGE, PIVOT, CONTACT }
    record Hit(Kind kind, String nodeId, String boxId, double distance) {}

    private final double[] origin;
    private final double[] direction;
    private final Function<String, WorkbenchMeshData> meshLookup;
    private Hit surface;
    private Hit handle;

    private WorkbenchPick(double[] origin, double[] direction, Function<String, WorkbenchMeshData> meshLookup) {
        this.origin = origin;
        this.direction = direction;
        this.meshLookup = meshLookup;
    }

    static Hit nearest(SceneConfig scene, float preview, Vec anchor, double[] origin, double[] direction,
                       Function<String, WorkbenchMeshData> meshLookup) {
        if (!finite(origin) || !finite(direction)) return null;
        double size = Math.max(Math.abs(direction[0]), Math.max(Math.abs(direction[1]), Math.abs(direction[2])));
        if (size == 0.0) return null;
        double x = direction[0] / size, y = direction[1] / size, z = direction[2] / size;
        double length = Math.sqrt(x * x + y * y + z * z);
        // Subtract the anchor in double precision before comparing small boxes with the ray.
        double[] local = {origin[0] - anchor.x(), origin[1] - anchor.y(), origin[2] - anchor.z()};
        var pick = new WorkbenchPick(local, new double[]{x / length, y / length, z / length}, meshLookup);
        for (Node root : scene.roots()) pick.visitRoot(root, preview);
        return pick.result();
    }

    private static boolean finite(double[] v) {
        return v != null && v.length >= 3 && Double.isFinite(v[0]) && Double.isFinite(v[1]) && Double.isFinite(v[2]);
    }

    private Hit result() {
        if (handle == null) return surface;
        return surface == null || handle.distance <= surface.distance + HANDLE_TOLERANCE ? handle : surface;
    }

    private void visitRoot(Node root, float preview) {
        boolean door = root.nodeType() == NodeType.DOOR;
        Mat4 animation = door ? root.doorAnimationMatrix(preview) : Mat4.IDENTITY;
        visit(root, animation, door ? animation : null, 0);
        if (!root.visible()) return;
        if (door && root.doorPreset().motionType() == DoorMotionType.FOLDING) {
            handle(root, Kind.HINGE, ModelWorkbenchGizmoEngine.computeFoldingDoorHingePickBox(root, 0, 0, 0, meshLookup));
        } else if (root.nodeType() == NodeType.COUPLER && root.couplerSpec() != null) {
            handle(root, Kind.PIVOT, ModelWorkbenchGizmoEngine.computeCouplerPivotPickBox(root, 0, 0, 0));
            handle(root, Kind.CONTACT, ModelWorkbenchGizmoEngine.computeCouplerContactPickBox(root, 0, 0, 0));
        }
    }

    private void visit(Node node, Mat4 parent, Mat4 doorAnimation, int depth) {
        Mat4 pose = parent != null && node.visible() ? parent.mul(node.localMatrix()) : null;
        if (pose != null && !node.group()) {
            float[] bounds = WorkbenchBounds.mesh(node, pose, meshLookup);
            if (bounds != null) surface(node, null, bounds);
        }
        // Enabled boxes are drawn even on hidden nodes. They only inherit root door animation.
        for (CollisionBox box : node.collisionBoxes()) {
            if (!box.enabled()) continue;
            CollisionBox b = doorAnimation == null ? box : box.transformedByRootAnim(doorAnimation);
            surface(node, box.id(), new float[]{
                    b.minX() - 0.5f, b.minY(), b.minZ() - 0.5f,
                    b.maxX() - 0.5f, b.maxY(), b.maxZ() - 0.5f});
        }
        if (depth >= Node.MAX_DEPTH) return;
        for (Node child : node.children()) visit(child, pose, doorAnimation, depth + 1);
    }

    private void surface(Node node, String boxId, float[] bounds) {
        double t = ModelWorkbenchGizmoEngine.intersectRayAabb(origin, direction, bounds);
        if (t < 0.0) return;
        // When a box and its mesh share a face, preserve mesh selection regardless of traversal order.
        if (surface == null || t < surface.distance || (t == surface.distance && boxId == null && surface.kind == Kind.BOX)) {
            surface = new Hit(boxId == null ? Kind.MESH : Kind.BOX, node.id(), boxId, t);
        }
    }

    private void handle(Node root, Kind kind, float[] bounds) {
        double t = ModelWorkbenchGizmoEngine.intersectRayAabb(origin, direction, bounds);
        if (t >= 0.0 && (handle == null || t <= handle.distance)) handle = new Hit(kind, root.id(), null, t);
    }
}
