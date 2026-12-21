package willow.train.hexie.running.kinematics;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.graph.TrackGeometry.Vector;
import willow.train.hexie.track.graph.TrackPath;

/**
 * Position constraints, independent of rendering and force integration. Every registered
 * body mount participates; connected couplers have unrestricted rotation and a finite reach.
 * One bogey of each connected component is the fixed rail anchor. Its cursor is
 * prescribed by the runtime and reversing does not replace that anchor.
 */
public final class VehicleConstraintSolver {
    private final SimultaneousConstraintSolver simultaneous = new SimultaneousConstraintSolver(this);
    private final RigidCarriageSolver rigidSolver;
    private List<CarriageDefinition> cachedTreeDefs;
    private List<CouplingConnection> cachedTreeConns;
    private java.util.Set<UUID> cachedTreePins;
    private List<SolveStep> cachedTreeOrder;
    private boolean hasCachedTreeOrder;
    public static final double POSITION_TOLERANCE = 1e-5;

    final TrackPath path;

    public VehicleConstraintSolver(TrackPath path) {
        this.path = Objects.requireNonNull(path);
        this.rigidSolver = new RigidCarriageSolver(this.path);
    }

    /** R_y(yaw) R_x(pitch) R_z(roll), acting on north-forward (-Z) model coordinates. */
    public record BodyPose(Vector position, double yaw, double pitch, double roll) {
        public BodyPose {
            Objects.requireNonNull(position);
            if (!Double.isFinite(yaw) || !Double.isFinite(pitch) || !Double.isFinite(roll)) {
                throw new IllegalArgumentException("Non-finite body orientation");
            }
        }

        public Vector rotate(Point3 point) {
            double cr = Math.cos(roll), sr = Math.sin(roll);
            double cp = Math.cos(pitch), sp = Math.sin(pitch);
            double cy = Math.cos(yaw), sy = Math.sin(yaw);
            double x = cr * point.x() - sr * point.y();
            double y = sr * point.x() + cr * point.y();
            double z = sp * y + cp * point.z();
            y = cp * y - sp * point.z();
            return new Vector(cy * x + sy * z, y, -sy * x + cy * z);
        }

        public Vector transform(Point3 point) { return add(position, rotate(point)); }

        public Vec worldPosition() { return new Vec(position.x(), position.y(), position.z()); }
    }

    public record BogeyPosition(double distance, double lateral, double vertical,
                                TrackGeometry.Sample track, Vector pivot, Vector attachment,
                                Vector position, double suspensionLateral, Vector offRailOffset) {
        public BogeyPosition {
            if (!Double.isFinite(distance) || !Double.isFinite(lateral) || !Double.isFinite(vertical)
                    || !Double.isFinite(suspensionLateral)) {
                throw new IllegalArgumentException("Bogey position");
            }
            Objects.requireNonNull(track);
            Objects.requireNonNull(pivot);
            Objects.requireNonNull(attachment);
            Objects.requireNonNull(position);
            Objects.requireNonNull(offRailOffset);
        }

        public Vec worldPosition() { return new Vec(position.x(), position.y(), position.z()); }
        public Vec worldTangent() { return new Vec(track.tangent().x(), track.tangent().y(), track.tangent().z()); }
        public Vec worldUp() { return new Vec(track.normal().x(), track.normal().y(), track.normal().z()); }
    }

    public record EndpointPose(Vector pivot, Vector start, Vector complete) {
        public EndpointPose {
            Objects.requireNonNull(pivot);
            Objects.requireNonNull(start);
            Objects.requireNonNull(complete);
        }
    }

    public record Solution(Map<UUID, BodyPose> bodyPoses, Map<UUID, BogeyPosition> bogeyPositions,
                           Map<UUID, EndpointPose> endpointPoses, List<CouplingConnection> brokenConnections) {
        public Solution(Map<UUID, BodyPose> bodyPoses, Map<UUID, BogeyPosition> bogeyPositions,
                        Map<UUID, EndpointPose> endpointPoses) {
            this(bodyPoses, bogeyPositions, endpointPoses, List.of());
        }

        public Solution {
            bodyPoses = Map.copyOf(bodyPoses);
            bogeyPositions = Map.copyOf(bogeyPositions);
            endpointPoses = Map.copyOf(endpointPoses);
            brokenConnections = List.copyOf(brokenConnections);
        }
    }

    public static final class ConstraintFailure extends RuntimeException {
        public ConstraintFailure(String message) { super(message); }
    }

    public Solution solve(List<CarriageDefinition> definitions, List<CouplingConnection> connections,
                          Map<UUID, Double> proposedDistances, Map<UUID, Double> pinnedDistances,
                          Solution previous) {
        Solution solved = solveUnchecked(definitions, connections, proposedDistances, pinnedDistances, previous);
        for (CarriageDefinition carriage : definitions) {
            for (BogeyDefinition bogey : carriage.bogeys()) {
                BogeyPosition next = solved.bogeyPositions().get(bogey.id());
                BogeyPosition before = previous == null ? null : previous.bogeyPositions().get(bogey.id());
                double from = before == null ? next.distance() : before.distance();
                if (!path.allowsBogeyTravel(bogey.modelId(), from, next.distance())) {
                    throw new ConstraintFailure("Bogey model " + bogey.modelId()
                            + " is not allowed on the travelled railway. No position was committed.");
                }
            }
        }
        return solved;
    }

    private Solution solveUnchecked(List<CarriageDefinition> definitions, List<CouplingConnection> connections,
                                    Map<UUID, Double> proposedDistances, Map<UUID, Double> pinnedDistances,
                                    Solution previous) {
        rigidSolver.clearTrackCache();
        if (definitions.isEmpty()) return new Solution(Map.of(), Map.of(), Map.of());
        if (definitions.size() == 1) {
            if (!connections.isEmpty()) throw new IllegalArgumentException("Invalid connection topology");
            return solveCarriage(definitions.get(0), connections, proposedDistances, pinnedDistances, previous, null);
        }
        List<SolveStep> ordered = cachedTreeOrder(definitions, connections, pinnedDistances);
        if (ordered == null) {
            return simultaneous.solve(definitions, connections, proposedDistances, pinnedDistances, previous, null);
        }

        var bodies = new LinkedHashMap<UUID, BodyPose>();
        var bogeys = new LinkedHashMap<UUID, BogeyPosition>();
        var endpoints = new LinkedHashMap<UUID, EndpointPose>();
        var broken = new ArrayList<CouplingConnection>();
        for (SolveStep step : ordered) {
            var localPins = new HashMap<UUID, Double>();
            for (BogeyDefinition bogey : step.definition().bogeys()) {
                if (pinnedDistances.containsKey(bogey.id())) localPins.put(bogey.id(), pinnedDistances.get(bogey.id()));
            }
            FixedEndpoint fixed = step.parent() == null ? null
                    : new FixedEndpoint(step.parentEndpoint(), bodies.get(step.parent().id()), step.parent());
            Solution part = solveCarriage(step.definition(),
                    step.connection() == null ? List.of() : List.of(step.connection()),
                    proposedDistances, localPins, previous, fixed);
            bodies.putAll(part.bodyPoses());
            bogeys.putAll(part.bogeyPositions());
            endpoints.putAll(part.endpointPoses());
            broken.addAll(part.brokenConnections());
        }
        return new Solution(bodies, bogeys, endpoints, broken);
    }

    private List<SolveStep> cachedTreeOrder(List<CarriageDefinition> definitions,
                                            List<CouplingConnection> connections,
                                            Map<UUID, Double> pinned) {
        if (hasCachedTreeOrder
                && cachedTreeDefs.equals(definitions)
                && cachedTreeConns.equals(connections)
                && cachedTreePins.equals(pinned.keySet())) {
            return cachedTreeOrder;
        }
        List<SolveStep> computed = treeOrder(definitions, connections, pinned);
        cachedTreeDefs = List.copyOf(definitions);
        cachedTreeConns = List.copyOf(connections);
        cachedTreePins = java.util.Set.copyOf(pinned.keySet());
        cachedTreeOrder = computed;
        hasCachedTreeOrder = true;
        return computed;
    }

    private Solution solveCarriage(CarriageDefinition definition, List<CouplingConnection> connections,
                                   Map<UUID, Double> proposed, Map<UUID, Double> pinned,
                                   Solution previous, FixedEndpoint fixed) {
        if (pinned.size() == 1 && fixed == null || pinned.isEmpty() && fixed != null) {
            return rigidSolver.solve(definition, connections, proposed, pinned, previous, fixed);
        }
        return simultaneous.solve(List.of(definition), connections, proposed, pinned, previous, fixed);
    }

    private static List<SolveStep> treeOrder(List<CarriageDefinition> definitions,
                                             List<CouplingConnection> connections,
                                             Map<UUID, Double> pinned) {
        if (definitions.size() < 2) return null;
        var owners = new HashMap<UUID, CarriageDefinition>();
        var endpointDefinitions = new HashMap<UUID, CouplingEndpoint>();
        var adjacent = new HashMap<UUID, List<CouplingConnection>>();
        var knownSupports = new HashSet<UUID>();
        for (CarriageDefinition car : definitions) {
            if (adjacent.putIfAbsent(car.id(), new ArrayList<>()) != null) return null;
            for (BogeyDefinition bogey : car.bogeys()) if (!knownSupports.add(bogey.id())) return null;
            for (CouplingEndpoint endpoint : car.couplings()) {
                if (owners.putIfAbsent(endpoint.id(), car) != null) return null;
                endpointDefinitions.put(endpoint.id(), endpoint);
            }
        }
        if (!knownSupports.containsAll(pinned.keySet())) return null;
        var used = new HashSet<UUID>();
        for (var connection : connections) {
            CarriageDefinition a = owners.get(connection.first()), b = owners.get(connection.second());
            if (a == null || b == null || a == b || !used.add(connection.first()) || !used.add(connection.second())
                    || endpointDefinitions.get(connection.first()).kind() != CouplingKind.RIGID
                    || endpointDefinitions.get(connection.second()).kind() != CouplingKind.RIGID) return null;
            adjacent.get(a.id()).add(connection);
            adjacent.get(b.id()).add(connection);
        }
        var result = new ArrayList<SolveStep>();
        var visited = new HashSet<UUID>();
        for (CarriageDefinition first : definitions) {
            if (!visited.add(first.id())) continue;
            var component = new ArrayList<CarriageDefinition>();
            component.add(first);
            CarriageDefinition root = null;
            int anchors = 0, edgeEnds = 0;
            for (int i = 0; i < component.size(); i++) {
                CarriageDefinition car = component.get(i);
                for (BogeyDefinition bogey : car.bogeys()) if (pinned.containsKey(bogey.id())) { root = car; anchors++; }
                edgeEnds += adjacent.get(car.id()).size();
                for (var connection : adjacent.get(car.id())) {
                    CarriageDefinition other = owners.get(connection.first()) == car
                            ? owners.get(connection.second()) : owners.get(connection.first());
                    if (visited.add(other.id())) component.add(other);
                }
            }
            if (anchors != 1 || edgeEnds != 2 * (component.size() - 1)) return null;
            var queue = new ArrayDeque<SolveStep>();
            queue.add(new SolveStep(root, null, null, null));
            while (!queue.isEmpty()) {
                SolveStep step = queue.removeFirst();
                result.add(step);
                for (var connection : adjacent.get(step.definition().id())) {
                    boolean firstEnd = owners.get(connection.first()) == step.definition();
                    CarriageDefinition other = owners.get(firstEnd ? connection.second() : connection.first());
                    if (other == step.parent()) continue;
                    queue.addLast(new SolveStep(other, step.definition(), connection,
                            endpointDefinitions.get(firstEnd ? connection.first() : connection.second())));
                }
            }
        }
        return result;
    }

    public static BodyPose trackFrame(TrackGeometry.Sample sample) {
        Vector tangent = sample.tangent();
        double yaw = Math.atan2(-tangent.x(), -tangent.z());
        double pitch = Math.asin(MathClamp.clamp(tangent.y(), -1, 1));
        BodyPose base = new BodyPose(sample.position(), yaw, pitch, 0);
        double roll = Math.atan2(-sample.normal().dot(base.rotate(new Point3(1, 0, 0))),
                sample.normal().dot(base.rotate(new Point3(0, 1, 0))));
        return new BodyPose(sample.position(), yaw, pitch, roll);
    }

    static EndpointPose endpoint(CouplingEndpoint endpoint, BodyPose pose) {
        return new EndpointPose(pose.transform(endpoint.localPivot()), pose.transform(endpoint.localStart()),
                pose.transform(endpoint.localComplete()));
    }

    static double checkedLinkLength(CouplingEndpoint first, CouplingEndpoint second) {
        if (first.kind() != CouplingKind.RIGID || second.kind() != CouplingKind.RIGID) {
            throw new ConstraintFailure("Articulated joints require their registered constraint adapter");
        }
        if (!first.matches(second)) throw new IllegalArgumentException("Coupler models do not match");
        return armLength(first) + armLength(second);
    }

    private static double armLength(CouplingEndpoint endpoint) {
        return length(vector(endpoint.effectiveComplete()).subtract(vector(endpoint.axisPoint())));
    }

    /** Swing about the body's vertical axis; the model's local heights do not change. */
    static EndpointPose orientedEndpoint(EndpointPose old, Vector direction, BodyPose body) {
        Vector arm = old.complete().subtract(old.pivot()), start = old.start().subtract(old.pivot());
        Vector up = body.rotate(new Point3(0, 1, 0)).normalized();
        Vector from = arm.subtract(up.scale(arm.dot(up)));
        Vector to = direction.subtract(up.scale(direction.dot(up)));
        if (length(from) < 1e-12 || length(to) < 1e-12) return old;
        from = from.normalized();
        to = to.normalized();
        double cosine = MathClamp.clamp(from.dot(to), -1, 1);
        double sine = MathClamp.clamp(up.dot(cross(from, to)), -1, 1);
        return new EndpointPose(old.pivot(),
                add(old.pivot(), rotateAroundAxis(start, up, sine, cosine)),
                add(old.pivot(), rotateAroundAxis(arm, up, sine, cosine)));
    }

    private static Vector rotateAroundAxis(Vector value, Vector axis, double sine, double cosine) {
        return add(add(value.scale(cosine), cross(axis, value).scale(sine)),
                axis.scale(axis.dot(value) * (1 - cosine)));
    }

    record FixedEndpoint(CouplingEndpoint definition, BodyPose body, CarriageDefinition parent) {
        FixedEndpoint(CouplingEndpoint definition, BodyPose body) { this(definition, body, null); }
    }

    record SolveStep(CarriageDefinition definition, CarriageDefinition parent,
                     CouplingConnection connection, CouplingEndpoint parentEndpoint) {}

    static Vector vector(Point3 point) { return new Vector(point.x(), point.y(), point.z()); }
    static Vector add(Vector a, Vector b) { return a.subtract(b.scale(-1)); }
    static double length(Vector v) { return Math.sqrt(v.dot(v)); }
    static Vector cross(Vector a, Vector b) {
        return new Vector(a.y() * b.z() - a.z() * b.y(),
                a.z() * b.x() - a.x() * b.z(),
                a.x() * b.y() - a.y() * b.x());
    }
}
