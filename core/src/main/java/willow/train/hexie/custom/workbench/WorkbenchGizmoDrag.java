package willow.train.hexie.custom.workbench;

import static willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.*;
import static willow.train.hexie.custom.workbench.ModelWorkbenchGizmoEngine.AXIS_X;
import static willow.train.hexie.custom.workbench.ModelWorkbenchGizmoEngine.AXIS_Y;
import static willow.train.hexie.custom.workbench.ModelWorkbenchGizmoEngine.AXIS_Z;

import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;

/** One pointer gesture. Snap the sum of raw input, always relative to the initial pose. */
final class WorkbenchGizmoDrag {
    final ToolMode mode;
    final int axis;
    final Vec direction;
    final Vec origin;
    final WorkbenchField handle;
    private float total;
    private float snapped;
    private Vec movement;
    private final float[] rotationAxis;
    private final float[] center;

    WorkbenchGizmoDrag(ToolMode mode, int axis, Mat4 basis, Vec origin, WorkbenchField handle) {
        this.mode = mode;
        this.axis = axis;
        this.direction = direction(basis, axis);
        this.origin = origin;
        this.handle = handle;
        this.rotationAxis = mode == ToolMode.ROTATE ? xyz(direction) : null;
        this.center = mode == ToolMode.ROTATE && origin != null ? xyz(origin) : null;
    }

    private static Vec direction(Mat4 basis, int axis) {
        int col = axis - AXIS_X;
        double x = basis.get(0, col), y = basis.get(1, col), z = basis.get(2, col);
        double length = Math.hypot(Math.hypot(x, y), z);
        if (length < 1e-9) return new Vec(axis == AXIS_X ? 1 : 0, axis == AXIS_Y ? 1 : 0, axis == AXIS_Z ? 1 : 0);
        return new Vec(x / length, y / length, z / length);
    }

    boolean advance(float distance, float degrees, boolean ctrl, boolean shift) {
        if (!Float.isFinite(distance) || !Float.isFinite(degrees)) return false;
        boolean rotate = mode == ToolMode.ROTATE;
        float next = total + (rotate ? degrees : distance);
        if (!Float.isFinite(next)) return false;
        total = next;
        float value = snapValue(total, rotate ? rotationSnapStep(ctrl, shift) : linearSnapStep(ctrl, shift));
        if (value == snapped) return false;
        snapped = value;
        if (mode == ToolMode.MOVE && handle == null) movement = direction.scale(snapped);
        return true;
    }

    boolean atStart() {
        return snapped == 0f;
    }

    void editHandle() {
        // A box scales about its centre. Moving one side changes the width twice as far.
        float offset = mode == ToolMode.SCALE ? 2f * snapped : snapped;
        handle.setter().set(handle.value() + offset);
    }

    Node transform(Node node, Mat4 parent) {
        return switch (mode) {
            case MOVE -> {
                Vec local = Node.safeInvertAffine(parent).transformDirection(movement);
                yield node.withPos(node.posX() + (float) local.x(),
                        node.posY() + (float) local.y(), node.posZ() + (float) local.z());
            }
            case SCALE -> node.withScale(node.scaleX() + (axis == AXIS_X ? snapped : 0f),
                    node.scaleY() + (axis == AXIS_Y ? snapped : 0f),
                    node.scaleZ() + (axis == AXIS_Z ? snapped : 0f));
            case ROTATE -> {
                float[] pivot = center != null ? center : xyz(parent.mul(node.localMatrix())
                        .transformPosition(new Vec(node.pivotX(), node.pivotY(), node.pivotZ())));
                yield node.rotateAroundWorldCenter(parent, pivot, rotationAxis, snapped);
            }
        };
    }

    private static float[] xyz(Vec v) {
        return new float[] {(float) v.x(), (float) v.y(), (float) v.z()};
    }
}
