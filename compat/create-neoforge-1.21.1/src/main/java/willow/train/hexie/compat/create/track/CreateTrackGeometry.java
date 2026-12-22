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
    private static final int MIN_CURVE_SEGMENTS = 8;
    private static final float CANT_ZERO_THRESHOLD = 1e-4f;

    private final TrackEdge edge;
    private final double surfaceHeight;
    private final double length;
    private final TrackRailSurface curveSurface;
    private final TrackRailSurface.Section straightStartSection;
    private final TrackRailSurface.Section straightEndSection;

    record AdjacentJoint(BezierConnection curve, boolean first) {}

    public CreateTrackGeometry(TrackGraph graph, TrackEdge edge) {
        this(graph, edge, TrackRailSurface.surfaceHeight(edge.isTurn()
                ? CreateCurveOverrides.curve(edge).getMaterial() : edge.getTrackMaterial()));
    }

    public CreateTrackGeometry(TrackGraph graph, TrackEdge edge, double surfaceHeight) {
        Objects.requireNonNull(graph, "graph");
        this.edge = Objects.requireNonNull(edge, "edge");
        this.surfaceHeight = surfaceHeight;
        if (edge.isInterDimensional() || !Double.isFinite(edge.getLength()) || edge.getLength() <= 0.0) {
            throw new IllegalArgumentException("CreateTrackGeometry requires a spatial edge with positive length");
        }
        if (edge.isTurn()) {
            var curve = CreateCurveOverrides.curve(edge);
            this.length = curve.getLength();
            this.curveSurface = new TrackRailSurface(curve, surfaceHeight);
            this.straightStartSection = null;
            this.straightEndSection = null;
        } else {
            this.length = edge.getLength();
            this.curveSurface = null;
            TrackGraph owner = RailxCompat.physicalGraph(graph, edge);
            Vec3 p0 = edge.getPosition(graph, 0.0);
            Vec3 p1 = edge.getPosition(graph, 1.0);
            AdjacentJoint startJoint = findAdjacentCurveJoint(graph, owner, edge.node1, p0, p1, surfaceHeight);
            AdjacentJoint endJoint = findAdjacentCurveJoint(graph, owner, edge.node2, p1, p0, surfaceHeight);
            if (startJoint != null) p0 = startJoint.curve.starts.get(startJoint.first);
            if (endJoint != null) p1 = endJoint.curve.starts.get(endJoint.first);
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
     * polyline. Straight sections need only their ends and any changes in cant.
     */
    public static EdgeGeometry sampleToEdgeGeometry(
            long edgeId, long fromNode, long toNode, long revision, TrackGraph graph, TrackEdge edge) {
        CreateTrackGeometry geom = new CreateTrackGeometry(graph, edge);
        int segments = chooseSegmentCount(edge, geom);
        List<Point3> points = new ArrayList<>(segments + 1);
        List<Float> rolls = null;

        for (int i = 0; i <= segments; i++) {
            double t = (double) i / segments;
            Sample sample = geom.sample(t);
            Point3 pt = new Point3(sample.position().x(), sample.position().y(), sample.position().z());
            float roll = (float) sample.cantRadians();
            if (!Float.isFinite(roll) || Math.abs(roll) < CANT_ZERO_THRESHOLD) {
                roll = 0.0f;
            }
            // Keep uniform Bezier parameter intervals for Create's point and occupancy coordinates.
            if (roll != 0.0f && rolls == null) {
                rolls = new ArrayList<>(segments + 1);
                for (int j = 0; j < points.size(); j++) rolls.add(0.0f);
            }
            points.add(pt);
            if (rolls != null) rolls.add(roll);
        }

        return new EdgeGeometry(edgeId, fromNode, toNode, revision, points, rolls == null ? List.of() : rolls);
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

        return Math.max(MIN_CURVE_SEGMENTS, geom.curveSurface.segmentsForChordError(EdgeGeometry.CHORD_TOLERANCE_M));
    }

    public static Vec3 straightEndpoint(TrackGraph graph, TrackGraph owner, TrackEdge edge, boolean first) {
        Vec3 pos = edge.getPosition(graph, first ? 0.0 : 1.0);
        var joint = findAdjacentCurveJoint(graph, owner, first ? edge.node1 : edge.node2, pos,
                edge.getPosition(graph, first ? 1.0 : 0.0), TrackRailSurface.surfaceHeight(edge.getTrackMaterial()));
        return joint == null ? pos : joint.curve.starts.get(joint.first);
    }

    /** The change signature and the sampled rail must select the same physical curve and end. */
    static AdjacentJoint findAdjacentCurveJoint(TrackGraph graph, TrackGraph owner, TrackNode rawNode,
            Vec3 targetPos, Vec3 oppositePos, double surfaceHeight) {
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
        double bestAlignment = Double.NEGATIVE_INFINITY;
        Vec3 approach = targetPos.subtract(oppositePos);
        for (Map.Entry<TrackNode, TrackEdge> entry : conns.entrySet()) {
            TrackEdge other = entry.getValue();
            if (other == null || !other.isTurn()) {
                continue;
            }
            BezierConnection curve = CreateCurveOverrides.curve(other);
            boolean first = true;
            if (!curve.primary) {
                var backMap = graph.getConnectionsFrom(entry.getKey());
                TrackEdge reverse = backMap == null ? null : backMap.get(node);
                if (reverse != null && reverse.isTurn() && reverse.getTurn().primary) {
                    curve = CreateCurveOverrides.curve(reverse);
                    first = false;
                }
            }
            if (Math.abs(TrackRailSurface.surfaceHeight(curve.getMaterial()) - surfaceHeight) > 1e-5) continue;
            double alignment = approach.dot(curve.axes.get(first).normalize());
            if (alignment <= 0.0) continue;
            double distSq = curve.starts.get(first).distanceToSqr(targetPos);
            if (alignment > bestAlignment || (alignment == bestAlignment && distSq < bestDistSq)) {
                best = new AdjacentJoint(curve, first);
                bestDistSq = distSq;
                bestAlignment = alignment;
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
