package willow.train.hexie.render;

import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Channel E — Pure-Java overlay & gizmo submission contract replacing Create's industrial overlay
 * (Assembly Bench wireframe & red conflict highlights, Model Workbench transform gizmos, spatial surface picking).
 */
public record GizmoOverlaySubmission(
        String channelId,
        long ownerGroupId,
        RenderPose framePose,
        List<GizmoPrimitive> primitives
) {
    public enum Kind {
        WIREFRAME_BOX,
        FILLED_BOX,
        LINE_SEGMENT,
        AXIS_GIZMO,
        SELECTION_FACE,
        ARROW
    }

    public record GizmoPrimitive(
            Kind kind,
            Vec minOrStart,
            Vec maxOrEnd,
            Vec normalOrAxis,
            int argbColor,
            float lineWidth,
            boolean depthTest
    ) {
        public GizmoPrimitive {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(minOrStart, "minOrStart");
            Objects.requireNonNull(maxOrEnd, "maxOrEnd");
            Objects.requireNonNull(normalOrAxis, "normalOrAxis");
            if (!Float.isFinite(lineWidth) || lineWidth <= 0.0f) {
                throw new IllegalArgumentException("Invalid lineWidth: " + lineWidth);
            }
        }

        public static GizmoPrimitive wireframeBox(Vec min, Vec max, int argbColor, float lineWidth, boolean depthTest) {
            return new GizmoPrimitive(Kind.WIREFRAME_BOX, min, max, new Vec(0, 1, 0), argbColor, lineWidth, depthTest);
        }

        public static GizmoPrimitive filledBox(Vec min, Vec max, int argbColor, boolean depthTest) {
            return new GizmoPrimitive(Kind.FILLED_BOX, min, max, new Vec(0, 1, 0), argbColor, 1.0f, depthTest);
        }

        public static GizmoPrimitive line(Vec start, Vec end, int argbColor, float lineWidth, boolean depthTest) {
            return new GizmoPrimitive(Kind.LINE_SEGMENT, start, end, new Vec(0, 1, 0), argbColor, lineWidth, depthTest);
        }
    }

    public GizmoOverlaySubmission {
        Objects.requireNonNull(channelId, "channelId");
        if (channelId.isBlank()) throw new IllegalArgumentException("Blank channelId");
        Objects.requireNonNull(framePose, "framePose");
        primitives = primitives == null ? List.of() : List.copyOf(primitives);
    }
}
