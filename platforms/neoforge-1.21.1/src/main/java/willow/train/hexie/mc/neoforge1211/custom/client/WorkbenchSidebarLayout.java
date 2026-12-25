package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.OutlinerRow;
import willow.train.hexie.custom.workbench.WorkbenchModels.AnchorOrientation;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorMotionType;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorPreset;
import willow.train.hexie.custom.workbench.WorkbenchModels.LampMode;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.RenderLayer;

/** One vertical layout for drawing, hit testing, scrolling and drag targets. All units are UI pixels. */
final class WorkbenchSidebarLayout {
    enum Control {
        EMPTY, HINGE_EDIT, COUPLER_EDIT, KEYFRAME_EDIT,
        LAYER, GLASS, LAMP, INTENSITY,
        ROLE, MOTION, OUTWARD, DIRECTION, HINGE, TIMELINE, KEYFRAMES, INTERMEDIATE,
        COUPLER_TYPE, COUPLER_HANDLES, ANCHOR, OFFSET, ANCHOR_PROPERTIES, ANCHOR_ORIENTATION
    }

    enum RowAction { SELECT, EXPAND, LOCK, VISIBILITY }

    record Outline(int x, int right, int top, int bottom, boolean scrolling) {
        int trackY() { return top + 1; }
        int trackHeight() { return Math.max(1, bottom - top - 2); }
        int eyeX() { return right - 14; }
        int lockX() { return eyeX() - 13; }

        int arrowX(int depth) {
            // Leave a full icon, the disclosure arrow, and 18 px of text clear of both buttons.
            // Reserve four pixels per remaining level so deep groups can still be distinguished.
            int base = x + 5;
            int room = lockX() - base - 10 - 13 - 3 - 18;
            return base + Math.min(depth * 10, room - (Node.MAX_DEPTH - depth) * 4);
        }

        int labelEnd(OutlinerRow row) {
            return row.isVirtualHandle() ? right : row.isCollisionBox() ? eyeX() : lockX();
        }

        RowAction action(OutlinerRow row, double mx) {
            if (!row.isVirtualHandle() && mx >= eyeX() && mx < right) return RowAction.VISIBILITY;
            if (!row.isVirtualHandle() && !row.isCollisionBox() && mx >= lockX() && mx < eyeX()) return RowAction.LOCK;
            int arrow = arrowX(row.depth());
            return row.hasChildren() && mx >= arrow && mx < arrow + 10 ? RowAction.EXPAND : RowAction.SELECT;
        }
    }

    Outline outline(ModelWorkbenchEditorState state) {
        state.setOutlinerBounds(outlinerTop, outlinerBottom);
        boolean scrolling = state.clampOutlinerScroll() > 0;
        return new Outline(x, x + w - (scrolling ? 9 : 2), outlinerTop, outlinerBottom, scrolling);
    }

    record Row(Control control, int y) {}
    record VectorField(int y, String label, int field, float xValue, float yValue, float zValue) {
        float value(int axis) {
            return switch (axis) {
                case 0 -> xValue;
                case 1 -> yValue;
                case 2 -> zValue;
                default -> throw new IndexOutOfBoundsException(axis);
            };
        }
    }

    record Buttons(int start, int span, int count) {
        int x(int index) { return start + index * span / count; }
        int width(int index) { return x(index + 1) - x(index) - 1; }
        int indexAt(double mx) {
            for (int i = 0; i < count; i++) {
                if (mx >= x(i) && mx < x(i) + width(i)) return i;
            }
            return -1;
        }
    }

    record Offset(int x, int valueWidth, int field, int value) {
        static final int BUTTON_WIDTH = 11;
        int valueX() { return x + BUTTON_WIDTH; }
        int plusX() { return valueX() + valueWidth; }
    }

    record Slider(int x, int width, int valueX, int valueWidth) {}
    record Footer(int y, int importWidth, int textureX, int textureWidth, int halfWidth) {}

    final int x, w;
    final int vectorWidth;
    final Node selected;
    final Node root;
    final Node anchorRoot;
    final AnchorOrientation orientation;
    final int keyframeIndex;
    final DoorPreset preset;
    final List<VectorField> fields = new ArrayList<>(4);
    final List<Row> rows = new ArrayList<>(16);
    final int outlinerHeader, outlinerTop, outlinerBottom;
    final Footer footer;
    private int nextY = 17;

    WorkbenchSidebarLayout(ModelWorkbenchEditorState state, int height) {
        var metrics = state.layoutMetrics();
        x = metrics.sidebarX();
        w = metrics.sidebarW();
        vectorWidth = Math.max(28, (w - 39) / 3);
        selected = state.findNode(state.selectedNodeId());
        keyframeIndex = state.selectedKeyframeIndex();
        String rootId = state.selectedCollisionBoxId() != null ? state.selectedCollisionOwnerRootId()
                : state.isEditingDoorHinge() ? state.selectedDoorHingeRootId()
                : state.isEditingCouplerHandle() ? state.selectedCouplerHandleRootId() : state.selectedNodeId();
        root = state.findTopRoot(rootId);
        anchorRoot = state.selectedAnchorRoot();
        orientation = anchorRoot == null ? state.sourceOrientation() : anchorRoot.anchorTag().orientation();
        preset = root != null && root.nodeType() == NodeType.DOOR ? state.doorPreset(root.id()) : null;

        transform(state);
        if (root != null) rootControls();
        row(Control.ANCHOR);
        if (anchorRoot == null || anchorRoot.anchorTag().enabled()) {
            if (anchorRoot != null) row(Control.OFFSET);
            row(Control.ANCHOR_PROPERTIES);
            row(Control.ANCHOR_ORIENTATION);
        }
        outlinerHeader = nextY + 1;
        outlinerTop = outlinerHeader + 17;

        int importWidth = (int) ((w - 14) * 0.60f);
        int textureX = x + 5 + importWidth + 4;
        footer = new Footer(height - 40, importWidth, textureX, x + w - textureX - 5, (w - 14) / 2);
        outlinerBottom = footer.y() - 2;
    }

    private void transform(ModelWorkbenchEditorState state) {
        if (state.selectedCollisionBoxId() != null) {
            var box = state.findCollisionBox(state.selectedCollisionOwnerRootId(), state.selectedCollisionBoxId());
            if (box == null) return;
            vector("位置", ModelWorkbenchEditorState.FIELD_POS_X, box.centerX() - 0.5f, box.centerY(), box.centerZ() - 0.5f);
            vector("尺寸", ModelWorkbenchEditorState.FIELD_SCALE_X, box.sizeX(), box.sizeY(), box.sizeZ());
        } else if (state.isEditingDoorHinge()) {
            if (root == null) return;
            float[] hinge = root.doorHingeLocalPos();
            vector("位置", ModelWorkbenchEditorState.FIELD_POS_X, hinge[0], hinge[1], hinge[2]);
            row(Control.HINGE_EDIT);
        } else if (state.isEditingCouplerHandle()) {
            if (root == null) return;
            var spec = state.couplerSpec(root.id());
            boolean pivot = state.isEditingCouplerPivot();
            vector("位置", ModelWorkbenchEditorState.FIELD_POS_X,
                    pivot ? spec.pivotX() : spec.contactX(), pivot ? spec.pivotY() : spec.contactY(),
                    pivot ? spec.pivotZ() : spec.contactZ());
            row(Control.COUPLER_EDIT);
        } else if (selected == null) {
            row(Control.EMPTY);
        } else if (keyframeIndex >= 0) {
            if (root == null || keyframeIndex >= root.doorKeyframes().size()) return;
            var frame = root.doorKeyframes().get(keyframeIndex);
            vector("位置", ModelWorkbenchEditorState.FIELD_POS_X, frame.posX(), frame.posY(), frame.posZ());
            vector("旋转", ModelWorkbenchEditorState.FIELD_ROT_X, frame.rotX(), frame.rotY(), frame.rotZ());
            row(Control.KEYFRAME_EDIT);
        } else {
            var n = selected;
            vector("位置", ModelWorkbenchEditorState.FIELD_POS_X, n.posX(), n.posY(), n.posZ());
            vector("缩放", ModelWorkbenchEditorState.FIELD_SCALE_X, n.scaleX(), n.scaleY(), n.scaleZ());
            vector("枢轴", ModelWorkbenchEditorState.FIELD_PIVOT_X, n.pivotX(), n.pivotY(), n.pivotZ());
            vector("旋转", ModelWorkbenchEditorState.FIELD_ROT_X, n.rotX(), n.rotY(), n.rotZ());
            row(Control.LAYER);
            if (n.renderLayer() == RenderLayer.GLASS) row(Control.GLASS);
            row(Control.LAMP);
            if (n.lampSpec().mode() != LampMode.OFF) row(Control.INTENSITY);
        }
    }

    private void rootControls() {
        row(Control.ROLE);
        if (preset != null) {
            row(Control.MOTION);
            if (preset.motionType() == DoorMotionType.PLUG) row(Control.OUTWARD);
            row(Control.DIRECTION);
            if (preset.motionType() == DoorMotionType.FOLDING) row(Control.HINGE);
            row(Control.TIMELINE);
            row(Control.KEYFRAMES);
            if (root.doorKeyframes().size() > 2) row(Control.INTERMEDIATE);
        } else if (root.nodeType() == NodeType.COUPLER) {
            row(Control.COUPLER_TYPE);
            row(Control.COUPLER_HANDLES);
        }
    }

    private void vector(String label, int field, float vx, float vy, float vz) {
        fields.add(new VectorField(nextY, label, field, vx, vy, vz));
        nextY += 16;
    }

    private void row(Control control) {
        boolean header = control == Control.ROLE || control == Control.ANCHOR;
        if (header) nextY++; // separator
        rows.add(new Row(control, nextY));
        nextY += header ? 18 : control == Control.EMPTY ? 14 : 16;
    }

    int vectorX(int axis) {
        return x + 30 + axis * (vectorWidth + 2);
    }

    Buttons choices(int count) {
        int minWidth = count == 6 ? 66 : 84;
        return new Buttons(x + 29, Math.max(minWidth, w - 34) + 1, count);
    }

    Buttons anchorButtons() {
        return new Buttons(x + 5, w - 9, 3);
    }

    Offset offset(int axis) {
        var buttons = anchorButtons();
        var anchor = anchorRoot.anchorTag();
        int value = switch (axis) {
            case 0 -> anchor.offsetX();
            case 1 -> anchor.offsetY();
            case 2 -> anchor.offsetZ();
            default -> throw new IndexOutOfBoundsException(axis);
        };
        return new Offset(buttons.x(axis), buttons.width(axis) - 2 * Offset.BUTTON_WIDTH,
                ModelWorkbenchEditorState.FIELD_ANCHOR_X + axis, value);
    }

    Slider slider(Control control) {
        boolean timeline = control == Control.TIMELINE;
        int start = x + (timeline ? 23 : 29);
        int value = x + w - (timeline ? 42 : 37);
        int width = Math.max(timeline ? 32 : 24, value - start - (timeline ? 4 : 3));
        return new Slider(start, width, value, timeline ? 30 : 32);
    }
}
