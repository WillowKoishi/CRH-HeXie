package willow.train.hexie.compat.create.track;

import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.track.BezierConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.compat.create.railx.RailxCompat;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.graph.TrackGeometry;

/**
 * Pure read-only {@link TrackGeometry} adapter for a single spatial Create {@link TrackEdge}
 * (straight, diagonal, ascending slope, or {@link BezierConnection} curve).
 * Never mutates or owns Create's {@link TrackGraph}.
 */
public final class CreateTrackGeometry implements TrackGeometry {
    private static final Vec3 UP = new Vec3(0.0, 1.0, 0.0);
    private static final double MIN_CURVE_STEP_M = 0.25;
    private static final double MAX_CURVE_STEP_M = 0.50;
    private static final int MIN_CURVE_SEGMENTS = 8;
    private static final int MAX_CURVE_SEGMENTS = 256;
    private static final float CANT_ZERO_THRESHOLD = 1e-4f;

    private final TrackGraph graph;
    private final TrackEdge edge;
    private final double surfaceHeight;
    private final double length;
    private final TrackRailSurface curveSurface;
    private final TrackRailSurface.Section straightStartSection;
    private final TrackRailSurface.Section straightEndSection;

    private record AdjacentJoint(BezierConnection curve, boolean first) {}

    public CreateTrackGeometry(TrackGraph graph, TrackEdge edge) {
        this(graph, edge, TrackRailSurface.surfaceHeight(Objects.requireNonNull(edge, "edge").getTrackMaterial()));
    }

    public CreateTrackGeometry(TrackGraph graph, TrackEdge edge, double surfaceHeight) {
        this.graph = Objects.requireNonNull(graph, "graph");
        this.edge = Objects.requireNonNull(edge, "edge");
        this.surfaceHeight = surfaceHeight;
        if (edge.isInterDimensional() || !Double.isFinite(edge.getLength()) || edge.getLength() <= 0.0) {
            throw new IllegalArgumentException("CreateTrackGeometry requires a spatial edge with positive length");
        }
        this.length = edge.getLength();
        if (edge.isTurn()) {
            this.curveSurface = new TrackRailSurface(edge.getTurn(), surfaceHeight);
            this.straightStartSection = null;
            this.straightEndSection = null;
        } else {
            this.curveSurface = null;
            Vec3 p0 = RailxCompat.straightEndpoint(graph, edge, true);
            Vec3 p1 = RailxCompat.straightEndpoint(graph, edge, false);
            AdjacentJoint startJoint = findAdjacentCurveJoint(true, p0);
            AdjacentJoint endJoint = findAdjacentCurveJoint(false, p1);
            this.straightStartSection = buildStraightSection(true, p0, p1, startJoint, endJoint);
            this.straightEndSection = buildStraightSection(false, p0, p1, endJoint, startJoint);
        }
    }

    /** The legacy Create route measured curves between consecutive rail sections. */
    public TrackGeometry sectionGeometry() {
        if (curveSurface == null) return this;
        return new TrackGeometry() {
            @Override public double length() { return length; }
            @Override public int linearSpanCount() { return curveSurface.count(); }
            @Override public double linearSpanEnd(int index) { return curveSurface.parameter(index + 1); }
            @Override public Sample sample(double parameter) { return curveSurface.contact(parameter); }
        };
    }

    @Override
    public double length() {
        return length;
    }

    @Override
    public Sample sample(double parameter) {
        if (!Double.isFinite(parameter) || parameter < 0.0 || parameter > 1.0) {
            throw new IllegalArgumentException("Track parameter must be in [0, 1]: " + parameter);
        }
        if (curveSurface != null) {
            return curveSurface.smoothContact(parameter);
        }
        Vec3 pos = straightStartSection.center().lerp(straightEndSection.center(), parameter);
        Vec3 tangent = straightEndSection.center().subtract(straightStartSection.center());
        Vec3 normal = interpolateNormal(
                straightStartSection.heightAxis(), straightEndSection.heightAxis(), parameter);
        return TrackRailSurface.contact(pos, tangent, normal);
    }

    /**
     * Adaptively samples a Create {@link TrackEdge} into HeXie's canonical {@link EdgeGeometry}
     * polyline (2–4 samples for straight/slope segments; ~0.5–1.0 m steps clamped to [4, 128]
     * segments for {@link BezierConnection} curves, carrying per-sample roll only when canted).
     */
    public static EdgeGeometry sampleToEdgeGeometry(
            long edgeId, long fromNode, long toNode, long revision, TrackGraph graph, TrackEdge edge) {
        CreateTrackGeometry geom = new CreateTrackGeometry(graph, edge);
        int segments = chooseSegmentCount(edge, geom);
        List<Point3> points = new ArrayList<>(segments + 1);
        List<Float> rolls = new ArrayList<>(segments + 1);
        boolean hasCant = false;

        for (int i = 0; i <= segments; i++) {
            double t = (double) i / segments;
            Sample sample = geom.sample(t);
            Point3 pt = new Point3(sample.position().x(), sample.position().y(), sample.position().z());
            float roll = (float) sample.cantRadians();
            if (!Float.isFinite(roll) || Math.abs(roll) < CANT_ZERO_THRESHOLD) {
                roll = 0.0f;
            } else {
                hasCant = true;
            }
            if (i > 0 && i < segments) {
                Point3 prev = points.get(points.size() - 1);
                double dx = pt.x() - prev.x();
                double dy = pt.y() - prev.y();
                double dz = pt.z() - prev.z();
                if (dx * dx + dy * dy + dz * dz < 1e-12) {
                    continue;
                }
            }
            points.add(pt);
            rolls.add(roll);
        }

        // Guarantee strictly distinct start/end points if an ultra-short edge collapsed.
        if (points.size() < 2) {
            Sample s0 = geom.sample(0.0);
            Sample s1 = geom.sample(1.0);
            points = List.of(
                    new Point3(s0.position().x(), s0.position().y(), s0.position().z()),
                    new Point3(s1.position().x(), s1.position().y(), s1.position().z()));
            float r0 = Math.abs((float) s0.cantRadians()) < CANT_ZERO_THRESHOLD ? 0.0f : (float) s0.cantRadians();
            float r1 = Math.abs((float) s1.cantRadians()) < CANT_ZERO_THRESHOLD ? 0.0f : (float) s1.cantRadians();
            hasCant = (r0 != 0.0f || r1 != 0.0f);
            rolls = hasCant ? List.of(r0, r1) : List.of();
        }

        return new EdgeGeometry(edgeId, fromNode, toNode, revision, points, hasCant ? rolls : List.of());
    }

    private static int chooseSegmentCount(TrackEdge edge, CreateTrackGeometry geom) {
        double len = geom.length();
        if (!edge.isTurn()) {
            Vec3 n1 = edge.node1.getNormal();
            Vec3 n2 = edge.node2.getNormal();
            boolean normalsDiffer = n1 != null && n2 != null && n1.distanceToSqr(n2) > 1e-6;
            if (normalsDiffer) {
                return 3; // 4 points for smooth normal/cant interpolation
            }
            return len > 16.0 ? 2 : 1; // 2–3 points for straight/diagonal/slope segments
        }

        BezierConnection curve = edge.getTurn();
        double dy = Math.abs(curve.starts.getSecond().y - curve.starts.getFirst().y);
        double radius = curve.getRadius();
        double stepM;
        if (dy > 0.25 || (Double.isFinite(radius) && radius > 0.0 && radius < 20.0)) {
            stepM = MIN_CURVE_STEP_M;
        } else if (Double.isFinite(radius) && radius >= 60.0 && dy < 1e-4) {
            stepM = MAX_CURVE_STEP_M;
        } else {
            stepM = 0.35;
        }
        int adaptive = (int) Math.ceil(len / stepM);
        return Math.clamp(adaptive, MIN_CURVE_SEGMENTS, MAX_CURVE_SEGMENTS);
    }

    private AdjacentJoint findAdjacentCurveJoint(boolean first, Vec3 targetPos) {
        TrackGraph owner = RailxCompat.physicalGraph(graph, edge);
        TrackNode rawNode = first ? edge.node1 : edge.node2;
        TrackNode node = owner != null ? owner.locateNode(rawNode.getLocation()) : null;
        if (node == null) {
            node = rawNode;
        }
        Map<TrackNode, TrackEdge> conns = graph.getConnectionsFrom(node);
        if (conns == null || conns.isEmpty()) {
            return null;
        }
        AdjacentJoint best = null;
        double bestDistSq = Double.POSITIVE_INFINITY;
        for (Map.Entry<TrackNode, TrackEdge> entry : conns.entrySet()) {
            TrackEdge other = entry.getValue();
            if (other == null || other == edge || !other.isTurn()) {
                continue;
            }
            if (Math.abs(TrackRailSurface.surfaceHeight(other.getTrackMaterial()) - surfaceHeight) > 1e-5) {
                continue;
            }
            BezierConnection curve = other.getTurn();
            Map<TrackNode, TrackEdge> backMap = graph.getConnectionsFrom(entry.getKey());
            TrackEdge reverse = backMap != null ? backMap.get(node) : null;
            AdjacentJoint candidate = (!curve.primary && reverse != null && reverse.isTurn() && reverse.getTurn().primary)
                    ? new AdjacentJoint(reverse.getTurn(), false)
                    : new AdjacentJoint(curve, true);
            double distSq = candidate.curve().starts.get(candidate.first()).distanceToSqr(targetPos);
            if (best == null || distSq < bestDistSq) {
                best = candidate;
                bestDistSq = distSq;
            }
        }
        return best;
    }

    private TrackRailSurface.Section buildStraightSection(
            boolean first, Vec3 p0, Vec3 p1, AdjacentJoint adjacentCurve, AdjacentJoint oppositeCurve) {
        if (adjacentCurve != null) {
            return TrackRailSurface.endpoint(adjacentCurve.curve(), adjacentCurve.first(), surfaceHeight);
        }
        Vec3 p = first ? p0 : p1;
        if (oppositeCurve != null && TrackRailSurface.flexibleEnd(oppositeCurve.curve(), oppositeCurve.first())) {
            // The opposite node is often the center or far end of this same one-block flexible
            // straight. Recover its exact pose from the saved, unrounded axis and normal.
            BezierConnection curve = oppositeCurve.curve();
            Vec3 base = Vec3.atBottomCenterOf(curve.bePositions.get(oppositeCurve.first()));
            Vec3 axis = curve.axes.get(oppositeCurve.first());
            double along = Math.rint(p.subtract(base).dot(axis) * 2.0) / 2.0;
            if (Math.abs(along) <= 0.5 && p.distanceToSqr(base.add(axis.scale(along))) < 0.0002) {
                return RailxCompat.flexibleSection(
                        base, axis, curve.normals.get(oppositeCurve.first()), along, surfaceHeight);
            }
        }

        Vec3 tangentRaw = p1.subtract(p0);
        Vec3 tangent = tangentRaw.lengthSqr() >= 1e-12 ? tangentRaw.normalize() : new Vec3(0.0, 0.0, 1.0);
        Vec3 nodeNormal = (first ? edge.node1 : edge.node2).getNormal();
        Vec3 upRef = (nodeNormal != null && nodeNormal.lengthSqr() >= 1e-12) ? nodeNormal.normalize() : UP;

        // At the center of a native ascending block y is a half-integer; at its ends y and
        // exactly one horizontal coordinate are integers.
        boolean blockSlope = Math.abs(tangent.horizontalDistance() - Math.abs(tangent.y)) < 1e-9
                && Math.min(Math.abs(tangent.x), Math.abs(tangent.z)) < 1e-9
                && (Math.abs(p.y - Math.floor(p.y) - 0.5) < 1e-9
                || (p.y == Math.rint(p.y) && (p.x == Math.rint(p.x) || p.z == Math.rint(p.z))));
        if (!blockSlope && RailxCompat.isLoaded()) {
            return RailxCompat.flexibleSection(p, tangent, upRef, 0.0, surfaceHeight);
        }

        Vec3 sideRaw = upRef.cross(tangent);
        if (sideRaw.lengthSqr() < 1e-12) {
            sideRaw = UP.cross(tangent);
            if (sideRaw.lengthSqr() < 1e-12) {
                sideRaw = new Vec3(1.0, 0.0, 0.0);
            }
        }
        Vec3 side = sideRaw.normalize();
        Vec3 center = Math.abs(upRef.y - 1.0) < 1e-6
                ? p.add(0.0, surfaceHeight, 0.0)
                : p.add(upRef.scale(surfaceHeight - 0.125).add(0.0, 0.125, 0.0));
        return new TrackRailSurface.Section(center, side, upRef);
    }

    private static Vec3 interpolateNormal(Vec3 first, Vec3 second, double t) {
        if (first.distanceToSqr(second) < 1e-10) {
            return first;
        }
        Quaterniond rotation = new Quaterniond().rotationTo(first.x, first.y, first.z, second.x, second.y, second.z);
        Vector3d slerped = new Quaterniond().slerp(rotation, t).transform(new Vector3d(first.x, first.y, first.z));
        return new Vec3(slerped.x, slerped.y, slerped.z);
    }
}
