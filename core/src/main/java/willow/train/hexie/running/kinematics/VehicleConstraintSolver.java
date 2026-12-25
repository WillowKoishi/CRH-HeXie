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
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.graph.TrackGeometry.Vector;
import willow.train.hexie.track.graph.TrackPath;

/**
 * Position constraints, independent of rendering and force integration. Ordinary
 * couplers have finite reach. A coupled plate follows the world pose of its seat
 * and is excluded from rail fitting until the connection is released.
 * One bogey of each connected component is the fixed rail anchor. Its cursor is
 * prescribed by the runtime and reversing does not replace that anchor.
 */
public final class VehicleConstraintSolver {
    private final SimultaneousConstraintSolver simultaneous = new SimultaneousConstraintSolver(this);
    final RigidCarriageSolver rigidSolver;
    private List<CarriageDefinition> cachedTreeDefs;
    private List<CouplingConnection> cachedTreeConns;
    private java.util.Set<UUID> cachedTreePins;
    private List<SolveStep> cachedTreeOrder;
    private boolean hasCachedTreeOrder;
    public static final double POSITION_TOLERANCE = 1e-5;
    /** Minimum per-endpoint over-extension allowance for rigid couplers across all 3D directions. */
    public static final double MIN_RIGID_MAX_EXTENSION = CouplingEndpoint.DEFAULT_MAX_EXTENSION;

    public static double effectiveMaxExtension(CouplingEndpoint endpoint) {
        return endpoint.effectiveMaxExtension();
    }

    public static double allowedCouplerGap(CouplingEndpoint first, CouplingEndpoint second) {
        return CouplingEndpoint.allowedGap(first, second);
    }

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

    /** For a seat-driven plate, track is the seat frame and distance only estimates the release cursor. */
    public record BogeyPosition(double distance, double lateral, double vertical,
                                TrackGeometry.Sample track, Vector pivot, Vector attachment,
                                Vector position, double suspensionLateral, Vector offRailOffset, boolean seatDriven) {
        public BogeyPosition(double distance, double lateral, double vertical,
                             TrackGeometry.Sample track, Vector pivot, Vector attachment,
                             Vector position, double suspensionLateral, Vector offRailOffset) {
            this(distance, lateral, vertical, track, pivot, attachment, position, suspensionLateral, offRailOffset, false);
        }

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

        /** A suspended carriage may have no contact with the rails of its own. */
        public BogeyDefinition railReference(CarriageDefinition car) {
            BogeyDefinition best = null;
            for (var mount : car.bogeys()) {
                var position = bogeyPositions.get(mount.id());
                if (position != null && !position.seatDriven()
                        && (best == null || mount.offset() < best.offset())) best = mount;
            }
            return best;
        }
    }

    public static final class ConstraintFailure extends RuntimeException {
        final boolean rigidLinkOverextension;

        public ConstraintFailure(String message) {
            this(message, false);
        }

        ConstraintFailure(String message, boolean rigidLinkOverextension) {
            super(message);
            this.rigidLinkOverextension = rigidLinkOverextension;
        }
    }

    public Solution solve(List<CarriageDefinition> definitions, List<CouplingConnection> connections,
                          Map<UUID, Double> proposedDistances, Map<UUID, Double> pinnedDistances,
                          Solution previous) {
        Solution solved = solveUnchecked(definitions, connections, proposedDistances, pinnedDistances, previous);
        for (CarriageDefinition carriage : definitions) {
            for (BogeyDefinition bogey : carriage.bogeys()) {
                BogeyPosition next = solved.bogeyPositions().get(bogey.id());
                if (next.seatDriven()) continue;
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
        Map<UUID, Double> workingProposed = previous == null ? new HashMap<>(proposedDistances) : proposedDistances;
        for (SolveStep step : ordered) {
            var localPins = new HashMap<UUID, Double>();
            CarriageDefinition first = step.carriages().get(0);
            for (BogeyDefinition bogey : first.bogeys()) {
                if (pinnedDistances.containsKey(bogey.id())) localPins.put(bogey.id(), pinnedDistances.get(bogey.id()));
            }
            FixedEndpoint fixed = step.parent() == null ? null
                    : new FixedEndpoint(step.parentEndpoint(), bodies.get(step.parent().id()), step.parent());
            if (previous == null && step.parent() != null) {
                double parentShift = parentSolvedShift(step.parent(), proposedDistances, bogeys);
                if (Math.abs(parentShift) > POSITION_TOLERANCE) {
                    for (CarriageDefinition car : step.carriages()) {
                        for (BogeyDefinition bogey : car.bogeys()) {
                            Double p = proposedDistances.get(bogey.id());
                            if (p != null) {
                                workingProposed.put(bogey.id(), MathClamp.clamp(p + parentShift,
                                        path.minimumDistance(), path.maximumDistance()));
                            }
                        }
                    }
                }
            }
            Solution part = solveStep(step, workingProposed, localPins, previous, fixed);
            bodies.putAll(part.bodyPoses());
            bogeys.putAll(part.bogeyPositions());
            endpoints.putAll(part.endpointPoses());
            broken.addAll(part.brokenConnections());
            if (previous == null) {
                part.bogeyPositions().forEach((id, pos) -> {
                    if (!pos.seatDriven()) workingProposed.put(id, pos.distance());
                });
            }
        }
        return new Solution(bodies, bogeys, endpoints, broken);
    }

    private Solution solveStep(SolveStep step, Map<UUID, Double> proposed, Map<UUID, Double> localPins,
                               Solution previous, FixedEndpoint fixed) {
        CarriageDefinition first = step.carriages().get(0);
        if (step.carriages().size() == 1) {
            return solveCarriage(first, step.links(), proposed, localPins, previous, fixed);
        }
        if (fixed != null && fixed.definition().kind().isRigid()) {
            try {
                return simultaneous.solve(step.carriages(), step.links(), proposed, localPins, previous, fixed);
            } catch (ConstraintFailure failure) {
                if (!failure.rigidLinkOverextension) throw failure;
                return solveDetachedArticulated(step, proposed, previous, fixed);
            }
        }
        return simultaneous.solve(step.carriages(), step.links(), proposed, localPins, previous, fixed);
    }

    private Solution solveDetachedArticulated(SolveStep step, Map<UUID, Double> proposed,
                                              Solution previous, FixedEndpoint fixed) {
        UUID parentEpId = fixed.definition().id();
        CouplingConnection parentLink = null;
        var internalLinks = new ArrayList<CouplingConnection>(step.links().size());
        for (CouplingConnection link : step.links()) {
            if (parentLink == null && (link.first().equals(parentEpId) || link.second().equals(parentEpId))) {
                parentLink = link;
            } else {
                internalLinks.add(link);
            }
        }
        if (parentLink == null) {
            throw new ConstraintFailure("Coupled heads exceed their extension after vertical-axis rotation");
        }
        var driven = CarriageDefinition.linkedPlateIds(step.carriages(), internalLinks);
        BogeyDefinition anchor = null;
        for (CarriageDefinition car : step.carriages()) {
            for (BogeyDefinition bogey : car.bogeys()) {
                if (!driven.contains(bogey.id())) {
                    anchor = bogey;
                    break;
                }
            }
            if (anchor != null) break;
        }
        if (anchor == null) {
            throw new ConstraintFailure("Coupled heads exceed their extension after vertical-axis rotation");
        }
        Double anchorDist = proposed.get(anchor.id());
        if (anchorDist == null || !Double.isFinite(anchorDist)) {
            throw new ConstraintFailure("Missing rail anchor for detached articulated consist");
        }
        Solution free = simultaneous.solve(step.carriages(), internalLinks, proposed,
                Map.of(anchor.id(), anchorDist), previous, null);
        return new Solution(free.bodyPoses(), free.bogeyPositions(), free.endpointPoses(), List.of(parentLink));
    }

    private static double parentSolvedShift(CarriageDefinition parent, Map<UUID, Double> originalProposed,
                                            Map<UUID, BogeyPosition> solvedBogeys) {
        for (BogeyDefinition bogey : parent.bogeys()) {
            BogeyPosition solved = solvedBogeys.get(bogey.id());
            Double orig = originalProposed.get(bogey.id());
            if (solved != null && !solved.seatDriven() && orig != null && Double.isFinite(orig)) {
                return solved.distance() - orig;
            }
        }
        return 0.0;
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
            if (a == null || b == null || a == b || !used.add(connection.first()) || !used.add(connection.second())) return null;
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
            // Solve seat/plate groups together, keeping ordinary neighbours on the rigid tree solver.
            var queue = new ArrayDeque<Branch>();
            queue.add(new Branch(root, null, null, null));
            while (!queue.isEmpty()) {
                Branch start = queue.removeFirst();
                var pending = new ArrayDeque<Branch>();
                pending.add(start);
                var cars = new ArrayList<CarriageDefinition>();
                var links = new ArrayList<CouplingConnection>();
                while (!pending.isEmpty()) {
                    Branch branch = pending.removeFirst();
                    cars.add(branch.definition());
                    if (branch.connection() != null) links.add(branch.connection());
                    for (var connection : adjacent.get(branch.definition().id())) {
                        boolean firstEnd = owners.get(connection.first()) == branch.definition();
                        CarriageDefinition other = owners.get(firstEnd ? connection.second() : connection.first());
                        if (other == branch.parent()) continue;
                        var endpoint = endpointDefinitions.get(firstEnd ? connection.first() : connection.second());
                        var child = new Branch(other, branch.definition(), connection, endpoint);
                        if (endpoint.kind() == CouplingKind.ARTICULATED) pending.addLast(child);
                        else queue.addLast(child);
                    }
                }
                result.add(new SolveStep(List.copyOf(cars), List.copyOf(links), start.parent(), start.parentEndpoint()));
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

    public static double freeSeatSpan(CarriageDefinition car) {
        if (car.bogeys().size() != 1) return 0;
        for (CouplingEndpoint endpoint : car.couplings()) {
            if (CouplingRules.isSeat(endpoint)) return endpoint.routeOffset() - car.referenceBogey().offset();
        }
        return 0;
    }

    /**
     * A single bogey alone would put the loose seat on the tangent, well outside a bend.
     * Find the chord to its expected support on the rail, without adding a second bogey
     * to the train or requiring track beyond the end of the supplied route.
     */
    static Vector seatTangent(TrackPath path, double span, BogeyDefinition bogey, double distance,
                              Vector pivot, Vector fallback) {
        return seatTangent(path, span, bogey.mount().trackPivot(), distance, pivot, fallback);
    }

    public static Vector seatTangent(TrackPath path, double span, Point3 trackPivot, double distance,
                                     Vector pivot, Vector fallback) {
        double cursor = distance + span;
        Vector direction = fallback;
        for (int i = 0; i < 4; i++) {
            cursor = MathClamp.clamp(cursor, path.minimumDistance(), path.maximumDistance());
            var sample = path.sample(cursor);
            Vector chord = trackFrame(sample).transform(trackPivot).subtract(pivot);
            double length = length(chord);
            if (length < POSITION_TOLERANCE) break;
            direction = chord.scale(Math.signum(span) / length);
            double slope = direction.dot(sample.tangent());
            double error = span - Math.copySign(length, span);
            if (slope < .25 || Math.abs(error) < POSITION_TOLERANCE) break;
            cursor += error / slope;
        }
        return direction;
    }

    static EndpointPose endpoint(CouplingEndpoint endpoint, BodyPose pose) {
        return new EndpointPose(pose.transform(endpoint.localPivot()), pose.transform(endpoint.localStart()),
                pose.transform(endpoint.localComplete()));
    }

    static double checkedLinkLength(CouplingEndpoint first, CouplingEndpoint second) {
        if (!CouplingRules.canCouple(first, second)) throw new IllegalArgumentException("Coupler models do not match");
        if (first.kind() == CouplingKind.ARTICULATED) return 0;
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

    private record Branch(CarriageDefinition definition, CarriageDefinition parent,
                          CouplingConnection connection, CouplingEndpoint parentEndpoint) {}

    private record SolveStep(List<CarriageDefinition> carriages, List<CouplingConnection> links,
                             CarriageDefinition parent, CouplingEndpoint parentEndpoint) {}

    static Vector vector(Point3 point) { return new Vector(point.x(), point.y(), point.z()); }
    static Vector add(Vector a, Vector b) { return a.subtract(b.scale(-1)); }
    static double length(Vector v) { return Math.sqrt(v.dot(v)); }
    static Vector cross(Vector a, Vector b) {
        return new Vector(a.y() * b.z() - a.z() * b.y(),
                a.z() * b.x() - a.x() * b.z(),
                a.x() * b.y() - a.y() * b.x());
    }
}
