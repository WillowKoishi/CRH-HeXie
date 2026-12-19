package dev.hexie.renderer;

import java.util.*;

public record StructureRevision(long groupId, long revision, SurfaceHostId host,
                                List<ModelRef> models, List<OpeningRequest> openings,
                                boolean fixedWorldPose) {
    public StructureRevision {
        models = List.copyOf(models);
        openings = List.copyOf(openings);
    }

    /** Pristine 5-argument constructor defaulting {@link #fixedWorldPose()} to {@code false}. */
    public StructureRevision(long groupId, long revision, SurfaceHostId host,
                             List<ModelRef> models, List<OpeningRequest> openings) {
        this(groupId, revision, host, models, openings, false);
    }

    public record Cell(int x, int y, int z) {
        public static Cell containing(Vec point) {
            return new Cell((int) Math.floor(point.x()), (int) Math.floor(point.y()), (int) Math.floor(point.z()));
        }

        public Cell transform(Pose pose) {
            return containing(pose.apply(new Vec(x + 0.5, y + 0.5, z + 0.5)));
        }
    }

    public sealed interface SurfaceHostId {
        record World(String dimensionId, Cell cell) implements SurfaceHostId {}
        record Carriage(UUID carriageId, Cell cell) implements SurfaceHostId {}
    }

    public record ModelRef(String geometryId, String materialId, Pose localTransform, InstanceStyle style) {
        public ModelRef {
            localTransform = localTransform == null ? Pose.IDENTITY : localTransform;
            style = style == null ? InstanceStyle.DEFAULT : style;
        }

        /** Pristine 3-argument constructor defaulting {@link #style()} to {@link InstanceStyle#DEFAULT}. */
        public ModelRef(String geometryId, String materialId, Pose localTransform) {
            this(geometryId, materialId, localTransform, InstanceStyle.DEFAULT);
        }
    }

    public record AnchorHit(long contentRevision, long primitiveId, double u, double v) {}

    public enum CutMode { ANCHORED_LAYER, THROUGH_ALL }

    public enum OpeningFailure { STALE_ANCHOR, AMBIGUOUS_LAYER, INCOMPLETE_COVERAGE, INVALID_GEOMETRY }

    public record OpeningRequest(ModelRef target, Pose placement, Vec inward, AnchorHit anchor,
                                 CutMode mode, Optional<String> cutMask, ModelRef insert,
                                 Map<String, Double> parameters) {
        public OpeningRequest {
            mode = Objects.requireNonNullElse(mode, CutMode.ANCHORED_LAYER);
            parameters = Map.copyOf(parameters);
        }
    }
}
