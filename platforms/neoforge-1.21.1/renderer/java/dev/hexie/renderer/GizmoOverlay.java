package dev.hexie.renderer;

import java.util.List;
import java.util.Objects;

/**
 * Channel E — Standalone renderer 3D gizmo and diagnostic overlay descriptor
 * rendered either in world space (after translucent blocks) or inside a {@link ViewportScene}.
 */
public record GizmoOverlay(
        String channelId,
        Pose framePose,
        List<Primitive> primitives,
        boolean visible,
        long parentId
) {
    public enum Kind {
        WIREFRAME_BOX,
        FILLED_BOX,
        SELECTION_FACE,
        LINE_SEGMENT,
        ARROW,
        AXIS_GIZMO
    }

    public record Primitive(
            Kind kind,
            Vec minOrStart,
            Vec maxOrEnd,
            Vec normalOrAxis,
            int argbColor,
            float lineWidth,
            boolean depthTest
    ) {
        public Primitive {
            Objects.requireNonNull(kind, "kind");
            minOrStart = minOrStart == null ? Vec.ZERO : minOrStart;
            maxOrEnd = maxOrEnd == null ? minOrStart : maxOrEnd;
            normalOrAxis = normalOrAxis == null ? new Vec(0.0, 1.0, 0.0) : normalOrAxis;
            if (!Float.isFinite(lineWidth) || lineWidth <= 0.0f) {
                lineWidth = 1.0f;
            }
        }

        public Primitive(Kind kind, Vec minOrStart, Vec maxOrEnd,
                         int argbColor, float lineWidth, boolean depthTest) {
            this(kind, minOrStart, maxOrEnd, new Vec(0.0, 1.0, 0.0), argbColor, lineWidth, depthTest);
        }

        public static Primitive wireframeBox(Vec min, Vec max, int argbColor, float lineWidth, boolean depthTest) {
            return new Primitive(Kind.WIREFRAME_BOX, min, max, argbColor, lineWidth, depthTest);
        }

        public static Primitive filledBox(Vec min, Vec max, int argbColor, boolean depthTest) {
            return new Primitive(Kind.FILLED_BOX, min, max, argbColor, 1.0f, depthTest);
        }

        public static Primitive line(Vec start, Vec end, int argbColor, float lineWidth, boolean depthTest) {
            return new Primitive(Kind.LINE_SEGMENT, start, end, argbColor, lineWidth, depthTest);
        }

        public static Primitive arrow(Vec start, Vec end, Vec normal, int argbColor, float lineWidth, boolean depthTest) {
            return new Primitive(Kind.ARROW, start, end, normal, argbColor, lineWidth, depthTest);
        }

        public static Primitive selectionFace(Vec min, Vec max, Vec normal, int argbColor, boolean depthTest) {
            return new Primitive(Kind.SELECTION_FACE, min, max, normal, argbColor, 1.0f, depthTest);
        }

        public static Primitive axisGizmo(Vec origin, double length, int argbColor, float lineWidth, boolean depthTest) {
            return new Primitive(Kind.AXIS_GIZMO, origin, origin.plus(new Vec(length, 0.0, 0.0)),
                    new Vec(0.0, 1.0, 0.0), argbColor, lineWidth, depthTest);
        }
    }

    public GizmoOverlay {
        Objects.requireNonNull(channelId, "channelId");
        framePose = framePose == null ? Pose.IDENTITY : framePose;
        primitives = primitives == null ? List.of() : List.copyOf(primitives);
    }

    public GizmoOverlay(String channelId, Pose framePose, List<Primitive> primitives, boolean visible) {
        this(channelId, framePose, primitives, visible, GroupPose.ROOT);
    }

    public GizmoOverlay(String channelId, Pose framePose, List<Primitive> primitives) {
        this(channelId, framePose, primitives, true);
    }

    public boolean isEmpty() {
        return !visible || primitives.isEmpty();
    }
}
