package willow.train.hexie.custom.workbench;

import java.util.function.Function;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;

/** Mesh and subtree bounds for selection, collision fitting and folding-door guides. */
final class WorkbenchBounds {
    private WorkbenchBounds() {}

    static float[] empty() {
        return new float[]{
                Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY};
    }

    static Vec center(float[] b) {
        return new Vec((b[0] + b[3]) * 0.5, (b[1] + b[4]) * 0.5, (b[2] + b[5]) * 0.5);
    }

    static void accumulate(Node node, Mat4 parent, float[] result, Function<String, WorkbenchMeshData> lookup,
                           boolean visibleOnly) {
        if (visibleOnly && !node.visible()) return;
        Mat4 pose = parent.mul(node.localMatrix());
        if (!node.group()) {
            float[] bounds = mesh(node, pose, lookup);
            if (bounds != null) {
                for (int axis = 0; axis < 3; axis++) {
                    result[axis] = Math.min(result[axis], bounds[axis]);
                    result[axis + 3] = Math.max(result[axis + 3], bounds[axis + 3]);
                }
            }
        }
        for (Node child : node.children()) accumulate(child, pose, result, lookup, visibleOnly);
    }

    static float[] mesh(Node node, Mat4 pose, Function<String, WorkbenchMeshData> lookup) {
        if (node == null || pose == null) return null;
        WorkbenchMeshData data = Node.BUILTIN_CUBE_HASH.equals(node.meshHash()) ? WorkbenchMeshData.BUILTIN_CUBE
                : lookup == null ? null : lookup.apply(node.meshHash());
        float[] local = data == null ? null : data.bounds();
        if (local == null) return null;
        float[] result = new float[6];
        // Pick the extremal corner for each row, including reflection, shear and nonuniform scale.
        for (int row = 0; row < 3; row++) {
            double x = pose.get(row, 0), y = pose.get(row, 1), z = pose.get(row, 2), offset = pose.get(row, 3);
            double x0 = x * local[0], x1 = x * local[3];
            double y0 = y * local[1], y1 = y * local[4];
            double z0 = z * local[2], z1 = z * local[5];
            result[row] = (float) (Math.min(x0, x1) + Math.min(y0, y1) + Math.min(z0, z1) + offset);
            result[row + 3] = (float) (Math.max(x0, x1) + Math.max(y0, y1) + Math.max(z0, z1) + offset);
        }
        return result;
    }
}
