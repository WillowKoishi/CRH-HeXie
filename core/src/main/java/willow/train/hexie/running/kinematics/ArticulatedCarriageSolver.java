package willow.train.hexie.running.kinematics;

import static willow.train.hexie.running.kinematics.VehicleConstraintSolver.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.graph.TrackGeometry.Vector;
import willow.train.hexie.track.graph.TrackPath;

/**
 * Eliminate the attached plates from the rail solve. Each seat is evaluated on its
 * owner's rigid body before placing the car that hangs from it. The only unknowns
 * are distances of independent rail supports, even when the train is reversed.
 */
final class ArticulatedCarriageSolver extends SimultaneousConstraintSolver.Constraints {
    private static final Point3 UP = new Point3(0, 1, 0);
    private static final Point3 FORWARD = new Point3(0, 0, -1);
    private static final Vector ZERO = new Vector(0, 0, 0);

    private final TrackPath path;
    private final RigidCarriageSolver rigid;
    private final Map<UUID, Double> proposed;
    private final List<Car> order = new ArrayList<>();
    private final List<Link> ordinary = new ArrayList<>();
    private final Map<UUID, End> ends = new HashMap<>();
    private final double[] initial;

    private static final class Car {
        final CarriageDefinition definition;
        final List<Joint> joints = new ArrayList<>(2);
        BogeyDefinition rail;
        int variable = -1;
        double cursor;
        BodyPose pose;
        Solution independent;

        Car(CarriageDefinition definition) { this.definition = definition; }

        // Only a longitudinal estimate for detachment, route transfers and the free end of a
        // suspended car. It must never feed a rail position back into this joint.
        double station(double offset) {
            if (rail != null) return cursor + offset - rail.offset() - rail.mount().trackPivot().z();
            Joint first = joints.get(0);
            return first.seat.station() + offset - first.plate.routeOffset();
        }
    }

    private record End(Car owner, CouplingEndpoint hook) {
        Vector point() { return owner.pose.transform(hook.localPivot()); }
        double station() { return owner.station(hook.routeOffset()); }
        Vector up() { return owner.pose.rotate(UP); }
    }
    private record Joint(End seat, CouplingEndpoint plate, BogeyDefinition mount) {}
    private record Link(End a, End b, double length) {}

    ArticulatedCarriageSolver(VehicleConstraintSolver solver, List<CarriageDefinition> definitions,
                              List<CouplingConnection> links, Map<UUID, Double> proposed,
                              Map<UUID, Double> pinned, FixedEndpoint parent) {
        this.path = solver.path;
        this.rigid = solver.rigidSolver;
        this.proposed = proposed;
        var cars = new ArrayList<Car>();
        if (parent != null) {
            var fixed = new Car(parent.parent());
            fixed.pose = parent.body();
            ends.put(parent.definition().id(), new End(fixed, parent.definition()));
        }
        for (var definition : definitions) {
            var car = new Car(definition);
            cars.add(car);
            for (var ep : definition.couplings()) {
                if (ends.putIfAbsent(ep.id(), new End(car, ep)) != null) throw new IllegalArgumentException("Duplicate endpoint");
            }
        }
        var used = new HashSet<UUID>();
        var attached = new HashMap<UUID, Joint>();
        for (var link : links) {
            End a = ends.get(link.first()), b = ends.get(link.second());
            if (a == null || b == null || a.owner == b.owner || !used.add(link.first()) || !used.add(link.second())) {
                throw new IllegalArgumentException("Invalid connection topology");
            }
            double length = checkedLinkLength(a.hook, b.hook);
            if (a.hook.kind().isRigid()) {
                ordinary.add(new Link(a, b, length));
                continue;
            }
            End plate = CouplingRules.isPlate(a.hook) ? a : b;
            End seat = plate == a ? b : a;
            var mount = plate.owner.definition.plateMount(plate.hook);
            if (mount == null) throw new IllegalArgumentException("Missing articulation plate mount");
            var joint = new Joint(seat, plate.hook, mount);
            if (attached.put(mount.id(), joint) != null) throw new IllegalArgumentException("Duplicate plate mount");
            plate.owner.joints.add(joint);
        }

        Set<Car> visiting = new HashSet<>(), ready = new HashSet<>();
        for (var car : cars) visit(car, visiting, ready);
        for (Car car : order) {
            if (car.joints.size() > 2) throw new ConstraintFailure("A carriage cannot hang from more than two seats");
            if (car.joints.isEmpty()) {
                car.rail = car.definition.referenceBogey();
                for (var mount : car.definition.bogeys()) if (pinned.containsKey(mount.id())) car.rail = mount;
            } else if (car.joints.size() == 1) {
                double at = car.joints.get(0).plate.routeOffset();
                for (var mount : car.definition.bogeys()) {
                    if (attached.containsKey(mount.id())) continue;
                    if (car.rail == null || Math.abs(mount.offset() - at) > Math.abs(car.rail.offset() - at)) car.rail = mount;
                }
            }
            if (car.joints.size() == 2 || (!car.joints.isEmpty() && car.rail != null)) rows++;
        }
        rows += ordinary.size();

        // A stored reference can itself just have been picked up by a seat. Its own
        // cursor no longer has any authority, including on the first frame of coupling.
        var anchors = new HashMap<UUID, Double>();
        for (var entry : pinned.entrySet()) {
            Joint linked = attached.get(entry.getKey());
            if (linked == null) {
                anchors.put(entry.getKey(), entry.getValue());
            } else {
                Car source = linked.seat.owner;
                while (source.rail == null) source = source.joints.get(0).seat.owner;
                UUID id = source.rail.id();
                anchors.putIfAbsent(id, proposed.get(id));
            }
        }
        double[] cursors = new double[cars.size()];
        int variables = 0;
        for (Car car : order) {
            if (car.rail == null) continue;
            UUID id = car.rail.id();
            Double distance = anchors.getOrDefault(id, proposed.get(id));
            if (distance == null || !Double.isFinite(distance)) throw new IllegalArgumentException("Missing rail cursor");
            car.cursor = distance;
            if (!anchors.containsKey(id)) {
                car.variable = variables;
                cursors[variables++] = bounded(distance);
            }
        }
        if (variables > rows) throw new IllegalArgumentException("Each moving assembly needs a known reference support");
        initial = Arrays.copyOf(cursors, variables);
    }

    private void visit(Car car, Set<Car> visiting, Set<Car> ready) {
        if (ready.contains(car)) return;
        if (!visiting.add(car)) throw new ConstraintFailure("Cyclic articulation support");
        for (Joint joint : car.joints) visit(joint.seat.owner, visiting, ready);
        visiting.remove(car);
        ready.add(car);
        order.add(car);
    }

    @Override double[] initial() { return initial; }

    @Override void evaluate(double[] x, double[] residual) {
        int row = 0;
        for (Car car : order) {
            if (car.variable >= 0) car.cursor = x[car.variable];
            if (car.joints.isEmpty()) {
                // Preserve the exact wheelbase, suspension and heading of the independent seat car.
                if (car.independent == null || car.variable >= 0) {
                    car.independent = rigid.solve(car.definition, List.of(), proposed,
                            Map.of(car.rail.id(), car.cursor), null, null);
                    car.pose = car.independent.bodyPoses().get(car.definition.id());
                }
                continue;
            }
            Joint first = car.joints.get(0);
            Point3 local = first.plate.localPivot();
            Vector pin = first.seat.point();
            BodyPose orientation;
            if (car.joints.size() == 1 && car.rail == null) {
                orientation = suspendedHeading(car, first, pin);
            } else {
                Point3 other;
                Vector target, up;
                if (car.joints.size() == 2) {
                    Joint second = car.joints.get(1);
                    other = second.plate.localPivot();
                    target = second.seat.point();
                    up = second.seat.up();
                } else {
                    var sample = path.sample(car.cursor);
                    other = car.rail.mount().bodyPoint();
                    target = trackFrame(sample).transform(car.rail.mount().trackPivot());
                    up = sample.normal();
                }
                Vector localChord = vector(other.minus(local));
                Vector chord = target.subtract(pin);
                residual[row++] = length(chord) - length(localChord);
                orientation = RigidCarriageSolver.chordRotation(localChord, chord, add(first.seat.up(), up));
            }
            car.pose = new BodyPose(pin.subtract(orientation.rotate(local)),
                    orientation.yaw(), orientation.pitch(), orientation.roll());
        }
        for (Link link : ordinary) residual[row++] = length(link.a.point().subtract(link.b.point())) - link.length;
    }

    private BodyPose suspendedHeading(Car car, Joint joint, Vector pin) {
        BodyPose seat = joint.seat.owner.pose;
        double span = freeSeatSpan(car.definition);
        if (Math.abs(span) < POSITION_TOLERANCE) return seat;
        // A free far end still steers along the route. The attached end stays at the seat.
        Point3 offset = joint.mount.mount().bodyPoint().minus(joint.plate.localPivot());
        Vector pivot = add(pin, seat.rotate(offset));
        Vector heading = seatTangent(path, span, joint.mount, joint.seat.station(), pivot, seat.rotate(FORWARD));
        return trackFrame(new TrackGeometry.Sample(pin, heading, joint.seat.up(), 0));
    }

    private double bounded(double cursor) {
        return MathClamp.clamp(cursor, path.minimumDistance(), path.maximumDistance());
    }

    @Override void propose(double[] x, double[] step, double[] candidate) {
        for (int i = 0; i < x.length; i++) candidate[i] = bounded(x[i] + step[i]);
    }

    @Override void differentiate(double[] x, double[] residual, double[][] columns) {
        for (int i = 0; i < x.length; i++) {
            double value = x[i];
            double shifted = bounded(value + 1e-5);
            if (shifted == value) shifted = bounded(value - 1e-5);
            if (shifted == value) {
                Arrays.fill(columns[i], 0);
                continue;
            }
            x[i] = shifted;
            evaluate(x, columns[i]);
            x[i] = value;
            for (int row = 0; row < rows; row++) {
                columns[i][row] = (columns[i][row] - residual[row]) / (shifted - value);
            }
        }
    }

    @Override String worst(double[] residual) {
        double max = 0;
        for (double error : residual) max = Math.max(max, Math.abs(error));
        return "articulation span residual=" + max;
    }

    @Override Solution resolveResidual(double[] residual) {
        if (ordinary.isEmpty()) return null;
        int spanRows = rows - ordinary.size();
        for (int i = 0; i < spanRows; i++) {
            if (Math.abs(residual[i]) > SimultaneousConstraintSolver.COMPONENT_TOLERANCE) return null;
        }
        for (int i = 0; i < ordinary.size(); i++) {
            Link link = ordinary.get(i);
            double gap = Math.abs(residual[spanRows + i]);
            if (gap > allowedCouplerGap(link.a.hook, link.b.hook) + POSITION_TOLERANCE) {
                throw new ConstraintFailure("Coupled heads exceed their extension after vertical-axis rotation", true);
            }
        }
        return solution();
    }

    @Override Solution solution() {
        var poses = new LinkedHashMap<UUID, BodyPose>();
        var positions = new LinkedHashMap<UUID, BogeyPosition>();
        var endpoints = new LinkedHashMap<UUID, EndpointPose>();
        for (Car car : order) {
            poses.put(car.definition.id(), car.pose);
            if (car.independent != null) {
                positions.putAll(car.independent.bogeyPositions());
                continue;
            }
            for (Joint joint : car.joints) {
                // Persist a pose for rendering, release and checkpoint identity. Neither the
                // position nor the orientation is sampled from the railway under the plate.
                Vector pin = joint.seat.point();
                BodyPose seat = joint.seat.owner.pose;
                var frame = new TrackGeometry.Sample(pin, seat.rotate(FORWARD), joint.seat.up(), seat.roll());
                Vector attachment = car.pose.transform(joint.mount.mount().bodyPoint());
                positions.put(joint.mount.id(), new BogeyPosition(bounded(joint.seat.station()), 0, 0,
                        frame, pin, attachment, pin, 0, ZERO, true));
            }
            for (var mount : car.definition.bogeys()) {
                if (positions.containsKey(mount.id())) continue;
                boolean project = mount != car.rail;
                double cursor = project ? proposed.get(mount.id()) : car.cursor;
                positions.put(mount.id(), rigid.guidedPosition(mount, car.pose, cursor, project));
            }
        }
        for (End end : ends.values()) endpoints.put(end.hook.id(), endpoint(end.hook, end.owner.pose));
        for (Car car : order) {
            for (Joint joint : car.joints) {
                endpoints.put(joint.plate.id(), endpoints.get(joint.seat.hook.id()));
            }
        }
        for (Link link : ordinary) {
            Vector axis = link.b.point().subtract(link.a.point());
            if (length(axis) < 1e-12) continue;
            orient(link.a, axis.normalized(), endpoints);
            orient(link.b, axis.normalized().scale(-1), endpoints);
            double gap = length(endpoints.get(link.a.hook.id()).complete().subtract(endpoints.get(link.b.hook.id()).complete()));
            if (gap > allowedCouplerGap(link.a.hook, link.b.hook) + POSITION_TOLERANCE) {
                throw new ConstraintFailure("Coupled heads exceed their extension after vertical-axis rotation", true);
            }
        }
        return new Solution(poses, positions, endpoints);
    }

    private static void orient(End end, Vector direction, Map<UUID, EndpointPose> endpoints) {
        UUID id = end.hook.id();
        endpoints.put(id, orientedEndpoint(endpoints.get(id), direction, end.owner.pose));
    }
}
