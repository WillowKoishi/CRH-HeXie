package willow.train.hexie.running.kinematics;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.MountType;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BogeyPosition;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.ConstraintFailure;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.EndpointPose;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.FixedEndpoint;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.graph.TrackGeometry.Vector;

final class SimultaneousConstraintSolver {
    private final VehicleConstraintSolver solver;

    SimultaneousConstraintSolver(VehicleConstraintSolver solver) {
        this.solver = solver;
    }

    private static final int MAX_ITERATIONS = 80;
    // Bound each component so the full XYZ error also fits the saved mount tolerance.
    static final double COMPONENT_TOLERANCE = VehicleConstraintSolver.POSITION_TOLERANCE / Math.sqrt(3);

    Solution solve(List<CarriageDefinition> definitions, List<CouplingConnection> connections,
                   Map<UUID, Double> proposed, Map<UUID, Double> pinned, Solution previous, FixedEndpoint fixedEndpoint) {
        if (!CarriageDefinition.linkedPlateIds(definitions, connections).isEmpty()) {
            return solve(new ArticulatedCarriageSolver(solver, definitions, connections, proposed, pinned, fixedEndpoint));
        }
        return solve(new Problem(definitions, connections, proposed, pinned, previous, fixedEndpoint));
    }

    abstract static class Constraints {
        int rows;
        abstract double[] initial();
        abstract void evaluate(double[] x, double[] residual);
        abstract void differentiate(double[] x, double[] residual, double[][] columns);
        abstract void propose(double[] x, double[] step, double[] candidate);
        abstract Solution solution();
        abstract String worst(double[] residual);
        Solution resolveResidual(double[] residual) { return null; }
    }

    private Solution solve(Constraints problem) {
        double[] x = problem.initial();
        double[] residual = new double[problem.rows];
        problem.evaluate(x, residual);
        if (maxAbs(residual) <= COMPONENT_TOLERANCE) return problem.solution();

        var equations = new NormalEquations(x.length, residual.length);
        double[] candidate = new double[x.length];
        double[] next = new double[residual.length];
        double damping = 1e-4;
        for (int iteration = 0; iteration < MAX_ITERATIONS; iteration++) {
            problem.differentiate(x, residual, equations.columns);
            equations.assemble(residual);
            double oldError = squared(residual);
            boolean accepted = false;
            for (int trial = 0; trial < 12; trial++) {
                problem.propose(x, equations.solve(damping), candidate);
                problem.evaluate(candidate, next);
                if (squared(next) < oldError) {
                    System.arraycopy(candidate, 0, x, 0, x.length);
                    System.arraycopy(next, 0, residual, 0, next.length);
                    damping = Math.max(1e-10, damping * .3);
                    accepted = true;
                    break;
                }
                damping *= 10;
            }
            if (!accepted) break;
            if (maxAbs(residual) <= COMPONENT_TOLERANCE) return problem.solution();
        }
        Solution relaxed = problem.resolveResidual(residual);
        if (relaxed != null) return relaxed;
        throw new ConstraintFailure("Position constraints are incompatible or exceed the solve budget; "
                + problem.worst(residual) + ". No position was committed.");
    }

    private final class Problem extends Constraints {
        final List<Body> bodies = new ArrayList<>();
        final List<Support> supports = new ArrayList<>();
        final List<Link> links = new ArrayList<>();
        final Map<UUID, Body> owners = new HashMap<>();
        final Map<UUID, CouplingEndpoint> endpoints = new HashMap<>();
        final Map<Double, TrackReference> trackReferences = new HashMap<>();
        final FixedEndpoint fixedEndpoint;
        final BodyPose[] bodyPoses;
        final BogeyPosition[] bogeyPositions;
        final Map<UUID, BodyPose> poses = new LinkedHashMap<>();
        final double[] values;
        final boolean[] angular;
        int variables;

        Problem(List<CarriageDefinition> definitions, List<CouplingConnection> connections,
                Map<UUID, Double> proposed, Map<UUID, Double> pinned, Solution previous, FixedEndpoint fixedEndpoint) {
            this.fixedEndpoint = fixedEndpoint;
            if (fixedEndpoint != null) endpoints.put(fixedEndpoint.definition().id(), fixedEndpoint.definition());
            int supportCount = 0;
            for (var definition : definitions) supportCount += definition.bogeys().size();
            bodyPoses = new BodyPose[definitions.size()];
            bogeyPositions = new BogeyPosition[supportCount];
            values = new double[6 * definitions.size() + 3 * supportCount];
            angular = new boolean[values.length];

            var knownSupports = new HashSet<UUID>();
            for (var definition : definitions) {
                if (poses.containsKey(definition.id())) throw new IllegalArgumentException("Duplicate carriage");
                for (var bogey : definition.bogeys()) {
                    if (!knownSupports.add(bogey.id())) throw new IllegalArgumentException("Duplicate support");
                    Double distance = proposed.get(bogey.id());
                    if (distance == null || !Double.isFinite(distance)) {
                        throw new IllegalArgumentException("Missing proposed support cursor");
                    }
                    sample(distance);
                }
                Body body = addBody(definition, seed(definition, proposed, previous));
                for (var bogey : definition.bogeys()) {
                    boolean fixed = pinned.containsKey(bogey.id());
                    Double distance = (fixed ? pinned : proposed).get(bogey.id());
                    if (distance == null) throw new IllegalArgumentException("Missing pinned support cursor");
                    var old = previous == null ? null : previous.bogeyPositions().get(bogey.id());
                    addSupport(body, bogey, fixed, distance, old);
                }
            }
            if (!knownSupports.containsAll(pinned.keySet()) || (pinned.isEmpty() && fixedEndpoint == null)) {
                throw missingReference();
            }
            // Keep residuals in support, body, coupling order for stable diagnostics and accumulation.
            rows = 3 * supports.size();
            for (Body body : bodies) {
                body.prepare();
                body.fitRow = rows;
                rows += body.fitRows();
            }
            addConnections(connections);
            checkReferences();
        }

        private int variable(double value) {
            values[variables] = value;
            return variables++;
        }

        double[] initial() {
            return variables == values.length ? values : Arrays.copyOf(values, variables);
        }

        private Body addBody(CarriageDefinition definition, BodyPose pose) {
            // Seed the result map in definition order. Only accepted poses are published.
            poses.put(definition.id(), pose);
            Body body = new Body(definition, variables, bodies.size());
            bodies.add(body);
            variable(pose.position().x());
            variable(pose.position().y());
            variable(pose.position().z());
            angular[variable(pose.yaw())] = true;
            angular[variable(pose.pitch())] = true;
            angular[variable(pose.roll())] = true;
            for (var endpoint : definition.couplings()) {
                if (endpoints.putIfAbsent(endpoint.id(), endpoint) != null) {
                    throw new IllegalArgumentException("Duplicate endpoint");
                }
                owners.put(endpoint.id(), body);
            }
            return body;
        }

        private void addSupport(Body body, BogeyDefinition bogey, boolean fixed, double distance, BogeyPosition old) {
            if (fixed) sample(distance);
            int cursor = fixed ? -1 : variable(distance);
            int lateral = -1;
            double previous = old == null ? 0 : old.lateral();
            double limit = bogey.mount().lateralLimit();
            if (!fixed) {
                lateral = variable(previous);
            } else if (bogey.mount().type() == MountType.BOLSTERLESS && limit > 0) {
                lateral = variable(MathClamp.clamp(previous, -limit, limit));
            }
            int vertical = fixed ? -1 : variable(old == null ? 0 : old.vertical());
            var support = new Support(body, bogey, cursor, distance, lateral, vertical, supports.size());
            supports.add(support);
            body.supports.add(support);
            if (fixed && body.reference == null) body.reference = support;
        }

        private void addConnections(List<CouplingConnection> connections) {
            var used = new HashSet<UUID>();
            for (var connection : connections) {
                CouplingEndpoint a = endpoints.get(connection.first()), b = endpoints.get(connection.second());
                if (a == null || b == null || owners.get(a.id()) == owners.get(b.id())
                        || !used.add(a.id()) || !used.add(b.id())) {
                    throw new IllegalArgumentException("Invalid connection topology");
                }
                Link link = new Link(a, b, VehicleConstraintSolver.checkedLinkLength(a, b), rows);
                links.add(link);
                attach(owners.get(a.id()), owners.get(b.id()), link);
                attach(owners.get(b.id()), owners.get(a.id()), link);
                rows += link.rowCount();
            }
        }

        private void attach(Body body, Body other, Link link) {
            if (body == null) return;
            body.links.add(link);
            if (other == null) body.anchored = true;
        }

        private void checkReferences() {
            var queue = new ArrayList<Body>();
            for (Body body : bodies) {
                if (body.reference != null) body.anchored = true;
                if (body.anchored) queue.add(body);
            }
            for (int i = 0; i < queue.size(); i++) {
                Body current = queue.get(i);
                for (Link link : current.links) {
                    Body other = owners.get(link.first().id());
                    if (other == current) other = owners.get(link.second().id());
                    if (other != null && !other.anchored) {
                        other.anchored = true;
                        queue.add(other);
                    }
                }
            }
            if (queue.size() != bodies.size()) throw missingReference();
        }

        void propose(double[] x, double[] step, double[] candidate) {
            double scale = 1;
            for (int i = 0; i < x.length; i++) {
                scale = Math.min(scale, (angular[i] ? .3 : 1) / Math.max(1e-30, Math.abs(step[i])));
            }
            for (int i = 0; i < x.length; i++) candidate[i] = x[i] + step[i] * scale;
            for (Support support : supports) {
                int i = support.distanceIndex() >= 0 ? support.distanceIndex() : support.lateralIndex();
                if (i >= 0) candidate[i] = bounded(support, i, candidate[i]);
            }
        }

        private double bounded(Support support, int column, double value) {
            if (support == null) return value;
            if (column == support.distanceIndex()) {
                return MathClamp.clamp(value, solver.path.minimumDistance(), solver.path.maximumDistance());
            }
            if (support.distanceIndex() < 0 && column == support.lateralIndex()) {
                double limit = support.definition().mount().lateralLimit();
                return MathClamp.clamp(value, -limit, limit);
            }
            return value;
        }

        void evaluate(double[] x, double[] residual) {
            for (Body body : bodies) bodyPoses[body.slot] = pose(body, x);
            for (Support support : supports) {
                bogeyPositions[support.slot()] = bogey(support, x);
                supportError(support, residual);
            }
            for (Body body : bodies) bodyError(body, x, residual);
            for (Link link : links) couplingError(link, residual);
        }

        void differentiate(double[] x, double[] residual, double[][] columns) {
            for (Body body : bodies) {
                for (int i = body.index; i < body.index + 6; i++) {
                    derivative(x, residual, columns, i, body, null);
                }
            }
            for (Support support : supports) {
                derivative(x, residual, columns, support.distanceIndex(), support.body(), support);
                derivative(x, residual, columns, support.lateralIndex(), support.body(), support);
                derivative(x, residual, columns, support.verticalIndex(), support.body(), support);
            }
        }

        // Reuse the poses from the last accepted evaluation. A body variable affects its own
        // mounts and connected couplers. A support variable affects only that mount and body fit.
        private void derivative(double[] x, double[] residual, double[][] columns, int index,
                                Body body, Support support) {
            if (index < 0) return;
            double[] column = columns[index];
            double value = x[index];
            double h = angular[index] ? 1e-6 : 1e-5;
            double shifted = bounded(support, index, value + h);
            if (shifted == value) shifted = bounded(support, index, value - h);
            double step = shifted - value;
            if (step == 0) {
                Arrays.fill(column, 0);
                return;
            }
            System.arraycopy(residual, 0, column, 0, residual.length);
            x[index] = shifted;
            if (support == null) {
                BodyPose before = bodyPoses[body.slot];
                bodyPoses[body.slot] = pose(body, x);
                for (Support mount : body.supports) supportError(mount, column);
                for (Link link : body.links) couplingError(link, column);
                bodyError(body, x, column);
                bodyPoses[body.slot] = before;
            } else {
                BogeyPosition before = bogeyPositions[support.slot()];
                bogeyPositions[support.slot()] = bogey(support, x);
                supportError(support, column);
                bodyError(body, x, column);
                bogeyPositions[support.slot()] = before;
            }
            x[index] = value;
            for (int row = 0; row < column.length; row++) column[row] = (column[row] - residual[row]) / step;
        }

        private void supportError(Support support, double[] result) {
            int row = 3 * support.slot();
            Vector difference = bodyPoses[support.body().slot].transform(support.definition().mount().bodyPoint())
                    .subtract(bogeyPositions[support.slot()].attachment());
            result[row++] = difference.x();
            result[row++] = difference.y();
            result[row++] = difference.z();
        }

        private void bodyError(Body body, double[] x, double[] result) {
            int row = body.fitRow;
            BodyPose pose = bodyPoses[body.slot];
            Support reference = body.reference;
            Vector right = pose.rotate(new Point3(1, 0, 0)), up = pose.rotate(new Point3(0, 1, 0));
            int count = body.supports.size();
            Vector sum = new Vector(0, 0, 0), moment = new Vector(0, 0, 0), normal = new Vector(0, 0, 0);
            Vector tangent = new Vector(0, 0, 0);
            for (Support support : body.supports) {
                BogeyPosition bogey = bogeyPositions[support.slot()];
                Vector basePivot = bogey.pivot().subtract(bogey.offRailOffset());
                Vector difference = pose.transform(support.definition().mount().bodyPoint()).subtract(basePivot);
                Vector local = VehicleConstraintSolver.vector(support.definition().mount().bodyPoint()).subtract(body.localOrigin);
                Vector lever = pose.rotate(new Point3(local.x(), local.y(), local.z()));
                sum = VehicleConstraintSolver.add(sum, difference);
                moment = VehicleConstraintSolver.add(moment, VehicleConstraintSolver.cross(lever, difference));
                normal = VehicleConstraintSolver.add(normal, bogey.track().normal());
                tangent = VehicleConstraintSolver.add(tangent, bogey.track().tangent());
            }
            if (reference == null) {
                result[row++] = sum.dot(right) / count;
                result[row++] = sum.dot(up) / count;
            } else if (reference.lateralIndex() >= 0) {
                Vector slideDirection = track(bogeyPositions[reference.slot()].distance()).frame().rotate(new Point3(1, 0, 0));
                double gradient = sum.dot(slideDirection) / count;
                double lateral = x[reference.lateralIndex()], limit = reference.definition().mount().lateralLimit();
                result[row++] = lateral - MathClamp.clamp(lateral - gradient, -limit, limit);
            }
            if (body.spanSquared > 1e-10) {
                double scale = Math.sqrt(body.spanSquared / count) * count;
                result[row++] = moment.dot(right) / scale;
                result[row++] = moment.dot(up) / scale;
            } else {
                tangent = tangent.normalized();
                if (Math.abs(body.freeSeatSpan) > VehicleConstraintSolver.POSITION_TOLERANCE) {
                    Support support = body.supports.get(0);
                    BogeyPosition bogey = bogeyPositions[support.slot()];
                    tangent = VehicleConstraintSolver.seatTangent(solver.path, body.freeSeatSpan,
                            support.definition(), bogey.distance(), bogey.pivot().subtract(bogey.offRailOffset()), tangent);
                }
                result[row++] = tangent.dot(up);
                result[row++] = tangent.dot(right);
            }
            result[row++] = normal.normalized().dot(right);
        }

        private void couplingError(Link link, double[] result) {
            int row = link.row();
            Vector a = endpointBody(link.first()).transform(link.first().localPivot());
            Vector b = endpointBody(link.second()).transform(link.second().localPivot());
            Vector difference = b.subtract(a);
            if (link.rowCount() == 3) {
                result[row++] = difference.x();
                result[row++] = difference.y();
                result[row++] = difference.z();
            } else {
                double distance = VehicleConstraintSolver.length(difference);
                result[row++] = distance - MathClamp.clamp(distance, link.length(), link.maximumLength());
            }
        }

        String worst(double[] residual) {
            int at = 0;
            for (int i = 1; i < residual.length; i++) if (Math.abs(residual[i]) > Math.abs(residual[at])) at = i;
            return label(at) + " residual=" + Math.abs(residual[at]);
        }

        private String label(int row) {
            if (row < supports.size() * 3) {
                return "support " + supports.get(row / 3).definition().id() + " " + "XYZ".charAt(row % 3);
            }
            for (Body body : bodies) {
                if (row < body.fitRow + body.fitRows()) return body.label(row - body.fitRow);
            }
            for (Link link : links) {
                if (row < link.row() + link.rowCount()) return "coupler " + link.first().id() + " / " + link.second().id();
            }
            throw new IndexOutOfBoundsException(row);
        }

        Solution solution() {
            var positions = new LinkedHashMap<UUID, BogeyPosition>();
            var endpointPoses = new LinkedHashMap<UUID, EndpointPose>();
            if (fixedEndpoint != null) {
                var endpoint = fixedEndpoint.definition();
                endpointPoses.put(endpoint.id(), VehicleConstraintSolver.endpoint(endpoint, fixedEndpoint.body()));
            }
            for (Body body : bodies) {
                BodyPose pose = bodyPoses[body.slot];
                poses.put(body.definition.id(), pose);
                for (var endpoint : body.definition.couplings()) {
                    endpointPoses.put(endpoint.id(), VehicleConstraintSolver.endpoint(endpoint, pose));
                }
            }
            for (Support support : supports) {
                positions.put(support.definition().id(), bogeyPositions[support.slot()]);
            }
            for (Link link : links) alignCouplers(link, endpointPoses);
            return new Solution(poses, positions, endpointPoses);
        }

        private void alignCouplers(Link link, Map<UUID, EndpointPose> endpoints) {
            UUID first = link.first().id();
            UUID second = link.second().id();
            EndpointPose a = endpoints.get(first);
            EndpointPose b = endpoints.get(second);
            Vector separation = b.pivot().subtract(a.pivot());
            if (VehicleConstraintSolver.length(separation) > 1e-12) {
                Vector direction = separation.normalized();
                a = VehicleConstraintSolver.orientedEndpoint(a, direction, endpointBody(link.first()));
                b = VehicleConstraintSolver.orientedEndpoint(b, direction.scale(-1), endpointBody(link.second()));
                endpoints.put(first, a);
                endpoints.put(second, b);
            }
            if (VehicleConstraintSolver.length(a.complete().subtract(b.complete()))
                    > VehicleConstraintSolver.allowedCouplerGap(link.first(), link.second())
                    + VehicleConstraintSolver.POSITION_TOLERANCE) {
                throw new ConstraintFailure("Coupled heads exceed their extension after vertical-axis rotation",
                        link.first().kind().isRigid());
            }
        }

        BogeyPosition bogey(Support support, double[] x) {
            double distance = support.distanceIndex() < 0 ? support.fixedDistance() : x[support.distanceIndex()];
            double lateral = support.lateralIndex() < 0 ? 0 : x[support.lateralIndex()];
            double vertical = support.verticalIndex() < 0 ? 0 : x[support.verticalIndex()];
            TrackReference reference = track(distance);
            var track = reference.sample();
            BodyPose frame = reference.frame();
            var mount = support.definition().mount();
            Vector basePivot = frame.transform(mount.trackPivot());
            double suspension = mount.type() == MountType.BOLSTERLESS
                    ? MathClamp.clamp(lateral, -mount.lateralLimit(), mount.lateralLimit()) : 0;
            Vector offRail = frame.rotate(new Point3(lateral - suspension, vertical, 0));
            Vector pivot = VehicleConstraintSolver.add(basePivot, offRail);
            Vector attachment = VehicleConstraintSolver.add(basePivot, frame.rotate(new Point3(lateral, vertical, 0)));
            return new BogeyPosition(distance, lateral, vertical, track, pivot, attachment,
                    VehicleConstraintSolver.add(track.position(), offRail), suspension, offRail);
        }

        BodyPose pose(Body body, double[] x) {
            int i = body.index;
            return new BodyPose(new Vector(x[i], x[i + 1], x[i + 2]), x[i + 3], x[i + 4], x[i + 5]);
        }

        private BodyPose endpointBody(CouplingEndpoint endpoint) {
            Body owner = owners.get(endpoint.id());
            return owner == null ? fixedEndpoint.body() : bodyPoses[owner.slot];
        }

        TrackReference track(double distance) {
            return trackReferences.computeIfAbsent(distance, key -> {
                var sample = SimultaneousConstraintSolver.this.sample(key);
                return new TrackReference(sample, VehicleConstraintSolver.trackFrame(sample));
            });
        }

        TrackGeometry.Sample sample(double distance) { return track(distance).sample(); }

        BodyPose seed(CarriageDefinition definition, Map<UUID, Double> proposed, Solution previous) {
            BogeyDefinition first = definition.bogeys().get(0);
            if (previous != null && previous.bodyPoses().containsKey(definition.id())
                    && previous.bogeyPositions().containsKey(first.id())) {
                BodyPose old = previous.bodyPoses().get(definition.id());
                Vector delta = sample(proposed.get(first.id())).position()
                        .subtract(previous.bogeyPositions().get(first.id()).track().position());
                return new BodyPose(VehicleConstraintSolver.add(old.position(), delta), old.yaw(), old.pitch(), old.roll());
            }
            BodyPose frame = track(proposed.get(first.id())).frame();
            double meanForward = definition.bogeys().stream().mapToDouble(BogeyDefinition::offset).average().orElseThrow();
            Vector forward = new Vector(0, 0, 0), normal = new Vector(0, 0, 0);
            Vector origin = frame.position();
            for (BogeyDefinition bogey : definition.bogeys()) {
                TrackReference reference = track(proposed.get(bogey.id()));
                Vector pivot = reference.frame().transform(bogey.mount().trackPivot());
                forward = VehicleConstraintSolver.add(forward, pivot.subtract(origin).scale(bogey.offset() - meanForward));
                normal = VehicleConstraintSolver.add(normal, reference.sample().normal());
            }
            if (forward.dot(forward) > 1e-12) {
                forward = forward.normalized();
                normal = normal.subtract(forward.scale(normal.dot(forward)));
                if (normal.dot(normal) > 1e-12) {
                    frame = VehicleConstraintSolver.trackFrame(new TrackGeometry.Sample(origin, forward, normal, 0));
                }
            }
            Vector centre = new Vector(0, 0, 0);
            for (BogeyDefinition bogey : definition.bogeys()) {
                BodyPose local = track(proposed.get(bogey.id())).frame();
                centre = VehicleConstraintSolver.add(centre,
                        local.transform(bogey.mount().trackPivot()).subtract(frame.rotate(bogey.mount().bodyPoint())));
            }
            return new BodyPose(centre.scale(1.0 / definition.bogeys().size()), frame.yaw(), frame.pitch(), frame.roll());
        }
    }

    private TrackGeometry.Sample sample(double distance) {
        if (!Double.isFinite(distance) || distance < solver.path.minimumDistance() || distance > solver.path.maximumDistance()) {
            throw new ConstraintFailure("Support cursor is outside the supplied route: " + distance);
        }
        return solver.path.sample(distance);
    }

    private static IllegalArgumentException missingReference() {
        return new IllegalArgumentException("Each moving assembly needs a known reference support");
    }

    static final class Body {
        final CarriageDefinition definition;
        final int index, slot;
        final List<Support> supports = new ArrayList<>();
        final List<Link> links = new ArrayList<>();
        int fitRow;
        boolean anchored;
        final double freeSeatSpan;
        Support reference;
        Vector localOrigin;
        double spanSquared;

        Body(CarriageDefinition definition, int index, int slot) {
            this.definition = definition;
            this.index = index;
            this.slot = slot;
            this.freeSeatSpan = VehicleConstraintSolver.freeSeatSpan(definition);
        }

        int fitRows() {
            if (reference == null) return 5;
            return reference.lateralIndex() < 0 ? 3 : 4;
        }

        String label(int row) {
            int fit = row - (fitRows() - 3);
            String name = switch (fit) {
                case 0 -> "pitch fit";
                case 1 -> "yaw fit";
                case 2 -> "upright";
                default -> reference != null ? "anchor suspension fit" : row == 0 ? "side centre" : "height centre";
            };
            return "body " + definition.id() + " " + name;
        }

        void prepare() {
            Vector centre = new Vector(0, 0, 0);
            for (Support support : supports) {
                centre = VehicleConstraintSolver.add(centre, VehicleConstraintSolver.vector(support.definition().mount().bodyPoint()));
            }
            localOrigin = reference == null
                    ? centre.scale(1.0 / supports.size())
                    : VehicleConstraintSolver.vector(reference.definition().mount().bodyPoint());
            for (Support support : supports) {
                double z = support.definition().mount().bodyPoint().z() - localOrigin.z();
                spanSquared += z * z;
            }
        }
    }

    record Support(Body body, BogeyDefinition definition, int distanceIndex, double fixedDistance,
                   int lateralIndex, int verticalIndex, int slot) {}
    record TrackReference(TrackGeometry.Sample sample, BodyPose frame) {}

    record Link(CouplingEndpoint first, CouplingEndpoint second, double length, int row) {
        double maximumLength() { return length() + VehicleConstraintSolver.allowedCouplerGap(first, second); }
        int rowCount() { return maximumLength() < 1e-12 ? 3 : 1; }
    }

    private static double squared(double[] values) {
        double result = 0;
        for (double v : values) result += v * v;
        return result;
    }

    private static double maxAbs(double[] values) {
        double result = 0;
        for (double v : values) result = Math.max(result, Math.abs(v));
        return result;
    }
}
