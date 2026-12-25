package willow.train.hexie.consist.model;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;

/**
 * All points are measured from the coupling block centre, facing NORTH before rotation.
 * Start, completion and axis depths partition the block cross-section into contact regions.
 * The carriage model's north (-Z) maps to increasing route distance. No automatic attraction.
 */
public record CouplingEndpoint(UUID id, Point3 blockCenter, CouplingFacing facing, Axis axis,
                               Point3 start, Point3 complete, CouplingKind kind, double maxExtension,
                               String model, CouplerAdapter adapter, Visual visual) {
    /** Additional allowed reach in blocks; the visible arm keeps its registered length. */
    public static final double DEFAULT_MAX_EXTENSION = .5;
    public static final String DEFAULT_MODEL = "hexie:test";

    /** Immutable assembly-time block model selection, independent of later data-pack reloads. */
    public record RenderState(String block, Map<String, String> properties) {
        public RenderState {
            CouplerAdapter.requireIdentifier(block, "coupler render block");
            properties = Map.copyOf(properties);
        }
    }

    public record Visual(CouplingFacing facing, RenderState fixed, RenderState shiftedFixed,
                         RenderState moving, Point3 origin, Point3 movingOffset) {
        public Visual {
            Objects.requireNonNull(facing);
            Objects.requireNonNull(fixed);
            Objects.requireNonNull(shiftedFixed);
            Objects.requireNonNull(origin);
            Objects.requireNonNull(movingOffset);
        }
    }

    /** A body-local vertical line; its marker's length and height have no mechanical meaning. */
    public record Axis(double x, double z) {
        public Axis {
            if (!Double.isFinite(x) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("Non-finite coupling axis");
            }
        }

        /** A reference on the line for transforms, at the independently defined contact height. */
        public Point3 atHeight(double height) { return new Point3(x, height, z); }
    }

    public CouplingEndpoint {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(blockCenter, "blockCenter");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(axis, "axis");
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(complete, "complete");
        Objects.requireNonNull(kind, "kind");
        CouplerAdapter.requireIdentifier(model, "coupling model");
        model = CouplerAdapter.canonicalizeModel(model);
        if (adapter != null && kind == CouplingKind.ARTICULATED) {
            throw new IllegalArgumentException("Articulations cannot carry coupler adapters");
        }
        if (adapter != null && adapter.otherModel(model) == null) {
            throw new IllegalArgumentException("Coupler adapter does not fit the registered model");
        }
        if (!Double.isFinite(maxExtension) || maxExtension < 0) {
            throw new IllegalArgumentException("Coupling maximum extension must be finite and non-negative");
        }
    }

    public CouplingEndpoint(UUID id, Point3 blockCenter, CouplingFacing facing, Axis axis,
                            Point3 start, Point3 complete, CouplingKind kind, double maxExtension,
                            String model, CouplerAdapter adapter) {
        this(id, blockCenter, facing, axis, start, complete, kind, maxExtension, model, adapter, null);
    }

    public CouplingEndpoint(UUID id, Point3 blockCenter, CouplingFacing facing, Axis axis,
                            Point3 start, Point3 complete, CouplingKind kind) {
        this(id, blockCenter, facing, axis, start, complete, kind, DEFAULT_MAX_EXTENSION, DEFAULT_MODEL, null);
    }

    public CouplingEndpoint(UUID id, Point3 blockCenter, CouplingFacing facing, Axis axis,
                            Point3 start, Point3 complete, CouplingKind kind, double maxExtension) {
        this(id, blockCenter, facing, axis, start, complete, kind, maxExtension, DEFAULT_MODEL, null);
    }

    public CouplingEndpoint(UUID id, Point3 blockCenter, CouplingFacing facing, Axis axis,
                            Point3 start, Point3 complete, CouplingKind kind, double maxExtension, String model) {
        this(id, blockCenter, facing, axis, start, complete, kind, maxExtension, model, null);
    }

    public CouplingEndpoint(UUID id, Point3 blockCenter, CouplingFacing facing, Axis axis,
                            Point3 start, Point3 complete, CouplingKind kind, String model) {
        this(id, blockCenter, facing, axis, start, complete, kind, DEFAULT_MAX_EXTENSION, model, null);
    }

    public String effectiveModel() { return adapter == null ? model : adapter.otherModel(model); }

    /** Effective per-endpoint over-extension allowance in all 3D directions (at least 0.5 for rigid couplers). */
    public double effectiveMaxExtension() {
        return kind == CouplingKind.RIGID ? Math.max(DEFAULT_MAX_EXTENSION, maxExtension) : maxExtension;
    }

    /** Combined over-extension gap allowance across all 3D directions for two coupled endpoints. */
    public static double allowedGap(CouplingEndpoint first, CouplingEndpoint second) {
        return first.effectiveMaxExtension() + second.effectiveMaxExtension();
    }

    public boolean matches(CouplingEndpoint other) {
        return other != null && kind == other.kind && CouplingRules.compatible(this, other);
    }

    public CouplingEndpoint withAdapter(CouplerAdapter value) {
        return new CouplingEndpoint(id, blockCenter, facing, axis, start, complete, kind, maxExtension, model, value, visual);
    }

    public Point3 effectiveComplete() { return adapterPoint(complete); }

    private Point3 adapterPoint(Point3 point) {
        return adapter == null ? point : point.plus(adapter.offsetFrom(model));
    }

    public Point3 rotated(Point3 point) {
        return switch (facing) {
            case NORTH -> point;
            case EAST -> new Point3(-point.z(), point.y(), point.x());
            case SOUTH -> new Point3(-point.x(), point.y(), -point.z());
            case WEST -> new Point3(point.z(), point.y(), -point.x());
        };
    }

    public Point3 localComplete() { return blockCenter.plus(rotated(effectiveComplete())); }
    public Point3 axisPoint() { return axis.atHeight(effectiveComplete().y()); }
    public Point3 localPivot() { return blockCenter.plus(rotated(axisPoint())); }
    public Point3 localStart() { return blockCenter.plus(rotated(adapterPoint(start))); }
    public double routeOffset() { return -localComplete().z(); }
    public double engagementLength() { return Math.abs(start.z() - complete.z()); }
}
