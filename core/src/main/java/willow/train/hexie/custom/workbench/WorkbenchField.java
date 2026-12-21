package willow.train.hexie.custom.workbench;

import static willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.*;

import java.util.function.Consumer;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.Keyframe;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;

/** The displayed coordinate and its inverse edit, resolved for a single editor action. */
record WorkbenchField(float value, Setter setter) {
    interface Setter { void set(float value); }
    interface VectorSetter { void set(float x, float y, float z); }

    static final WorkbenchField NONE = readOnly(0);

    static WorkbenchField readOnly(float value) {
        return new WorkbenchField(value, ignored -> {});
    }

    static WorkbenchField axis(int axis, float x, float y, float z, VectorSetter edit) {
        return switch (axis) {
            case 0 -> new WorkbenchField(x, v -> edit.set(v, y, z));
            case 1 -> new WorkbenchField(y, v -> edit.set(x, v, z));
            case 2 -> new WorkbenchField(z, v -> edit.set(x, y, v));
            default -> NONE;
        };
    }

    static WorkbenchField transform(int id, Node n, Consumer<Node> edit) {
        return switch (id) {
            case FIELD_POS_X, FIELD_POS_Y, FIELD_POS_Z ->
                    axis(id - FIELD_POS_X, n.posX(), n.posY(), n.posZ(), (x, y, z) -> edit.accept(n.withPos(x, y, z)));
            case FIELD_SCALE_X, FIELD_SCALE_Y, FIELD_SCALE_Z ->
                    axis(id - FIELD_SCALE_X, n.scaleX(), n.scaleY(), n.scaleZ(), (x, y, z) -> edit.accept(n.withScale(x, y, z)));
            case FIELD_PIVOT_X, FIELD_PIVOT_Y, FIELD_PIVOT_Z ->
                    axis(id - FIELD_PIVOT_X, n.pivotX(), n.pivotY(), n.pivotZ(), (x, y, z) -> edit.accept(n.withPivot(x, y, z)));
            case FIELD_ROT_X, FIELD_ROT_Y, FIELD_ROT_Z ->
                    axis(id - FIELD_ROT_X, n.rotX(), n.rotY(), n.rotZ(), (x, y, z) -> edit.accept(n.withRot(x, y, z)));
            default -> NONE;
        };
    }

    static WorkbenchField keyframe(int id, Keyframe frame, Consumer<Keyframe> edit) {
        return switch (id) {
            case FIELD_POS_X, FIELD_POS_Y, FIELD_POS_Z -> axis(id - FIELD_POS_X, frame.posX(), frame.posY(),
                    frame.posZ(), (x, y, z) -> edit.accept(frame.withPos(x, y, z)));
            case FIELD_ROT_X, FIELD_ROT_Y, FIELD_ROT_Z -> axis(id - FIELD_ROT_X, frame.rotX(), frame.rotY(),
                    frame.rotZ(), (x, y, z) -> edit.accept(frame.withRot(x, y, z)));
            case FIELD_KEYFRAME_TIME -> new WorkbenchField(frame.time(), v -> edit.accept(frame.withTime(v)));
            default -> NONE;
        };
    }

    static WorkbenchField box(int id, CollisionBox box, Consumer<CollisionBox> edit) {
        if (box == null) return NONE;
        // Workbench positions use the block centre for X/Z. Bounds use the block corner.
        return switch (id) {
            case FIELD_POS_X, FIELD_SCALE_X -> boxAxis(id, box.centerX(), box.sizeX(), 0.5f, (lo, hi) ->
                    edit.accept(new CollisionBox(box.id(), box.name(), lo, box.minY(), box.minZ(),
                            hi, box.maxY(), box.maxZ(), box.enabled())));
            case FIELD_POS_Y, FIELD_SCALE_Y -> boxAxis(id, box.centerY(), box.sizeY(), 0f, (lo, hi) ->
                    edit.accept(new CollisionBox(box.id(), box.name(), box.minX(), lo, box.minZ(),
                            box.maxX(), hi, box.maxZ(), box.enabled())));
            case FIELD_POS_Z, FIELD_SCALE_Z -> boxAxis(id, box.centerZ(), box.sizeZ(), 0.5f, (lo, hi) ->
                    edit.accept(new CollisionBox(box.id(), box.name(), box.minX(), box.minY(), lo,
                            box.maxX(), box.maxY(), hi, box.enabled())));
            default -> NONE;
        };
    }

    private interface BoundsSetter { void set(float lo, float hi); }

    private static WorkbenchField boxAxis(int id, float centre, float size, float origin, BoundsSetter edit) {
        boolean resize = id >= FIELD_SCALE_X;
        return new WorkbenchField(resize ? size : centre - origin, v -> {
            float c = resize ? centre : v + origin;
            float half = (resize ? Math.max(MIN_COLLISION_BOX_EDIT_SIZE, v) : Math.max(CollisionBox.MIN_SIZE, size)) * 0.5f;
            edit.set(c - half, c + half);
        });
    }
}
