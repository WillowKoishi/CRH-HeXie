package willow.train.hexie.animation.coupler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.DeformedMeshSubmission;

/**
 * Pure-Java verbatim port of legacy {@code CableDeformation} and {@code CableCurveSampling}.
 * Transports authored cable rings, cross sections, and normals between moving sockets:
 * slack adjusts sag amplitude via 12 doublings + 23 bisections on the ring-center polygon length,
 * and only spans exceeding rest length stretch the cable.
 */
public final class CableDeformation {
    private static final double EPSILON = 1e-6;
    private static final int SEGMENTS = 128;

    /** Tangents point along the cable: out of the start socket, into the end socket. */
    public record Endpoint(Vec position, Vec tangent, Vec up) {
        public Endpoint {
            position = checkFinite(position);
            tangent = unit(tangent, new Vec(0.0, 0.0, 1.0));
            up = perpendicular(up, tangent);
        }
    }

    /** Explicit source rings prevent assigning the four corners of a bend to different arc positions. */
    public record Ring(Vec center, Vec tangent, Vec up, List<Vec> vertices) {
        public Ring {
            center = checkFinite(center);
            tangent = unit(tangent, new Vec(0.0, 0.0, 1.0));
            up = perpendicular(up, tangent);
            vertices = vertices.stream().map(CableDeformation::checkFinite).toList();
        }
    }

    public static final class RestShape {
        private final Path path;
        private final Endpoint start;
        private final Endpoint end;
        private final Vec sag;
        private final ConcurrentHashMap<VertexKey, Binding> bindings = new ConcurrentHashMap<>();

        public RestShape(List<Vec> centers, Vec referenceUp) {
            this(makeRings(centers, referenceUp));
        }

        public RestShape(List<Ring> rings) {
            if (rings.size() < 2) throw new IllegalArgumentException("A cable needs at least two rings");
            Vec[] positions = new Vec[rings.size()];
            Quat[] rotations = new Quat[rings.size()];
            for (int i = 0; i < rings.size(); i++) {
                Ring ring = rings.get(i);
                positions[i] = ring.center();
                rotations[i] = frame(ring.tangent(), ring.up());
            }
            path = new Path(positions, rotations);
            if (!(path.length > EPSILON)) throw new IllegalArgumentException("Cable has no rest length");
            Ring a = rings.get(0);
            Ring b = rings.get(rings.size() - 1);
            start = new Endpoint(a.center(), a.tangent(), a.up());
            end = new Endpoint(b.center(), b.tangent(), b.up());
            Vec sum = new Vec(0.0, 0.0, 0.0);
            for (int i = 1; i < positions.length - 1; i++) {
                Vec chordPoint = lerp(start.position(), end.position(), path.fractions[i]);
                sum = sum.add(positions[i].subtract(chordPoint));
            }
            sag = unit(sum, referenceDown(start, end));
            for (int i = 0; i < rings.size(); i++) {
                for (Vec vertex : rings.get(i).vertices()) {
                    bindings.put(VertexKey.of(vertex.x(), vertex.y(), vertex.z()),
                            bindAt(path.fractions[i], vertex.x(), vertex.y(), vertex.z()));
                }
            }
        }

        public Endpoint start() { return start; }
        public Endpoint end() { return end; }
        public double length() { return path.length; }
        public Vec sagDirection() { return sag; }

        private Binding bind(double x, double y, double z) {
            return bindings.computeIfAbsent(VertexKey.of(x, y, z), ignored -> {
                double best = Double.POSITIVE_INFINITY;
                double fraction = 0.0;
                Vec point = new Vec(x, y, z);
                for (int i = 0; i < path.positions.length - 1; i++) {
                    Vec a = path.positions[i], b = path.positions[i + 1];
                    Vec delta = b.subtract(a);
                    double lenSq = dot(delta, delta);
                    double t = lenSq < 1e-14 ? 0.0 : MathClamp.clamp(dot(point.subtract(a), delta) / lenSq, 0.0, 1.0);
                    Vec proj = a.add(delta.scale(t));
                    Vec diff = proj.subtract(point);
                    double distSq = dot(diff, diff);
                    if (distSq < best) {
                        best = distSq;
                        fraction = path.fractions[i] + t * (path.fractions[i + 1] - path.fractions[i]);
                    }
                }
                return bindAt(fraction, x, y, z);
            });
        }

        private Binding bindAt(double fraction, double x, double y, double z) {
            Vec center = path.center(fraction);
            Vec offset = path.rotation(fraction).conjugate().rotate(new Vec(x, y, z).subtract(center));
            return new Binding(fraction, offset.x(), offset.y(), offset.z());
        }
    }

    private record VertexKey(long x, long y, long z) {
        static VertexKey of(double x, double y, double z) {
            return new VertexKey(Math.round(x * 100000.0), Math.round(y * 100000.0), Math.round(z * 100000.0));
        }
    }

    private record Binding(double fraction, double x, double y, double z) {}

    private final RestShape rest;
    private final Path target;
    private final double length;

    private CableDeformation(RestShape rest, Path target) {
        this.rest = rest;
        this.target = target;
        this.length = ringLength(target, rest.path.fractions);
    }

    public RestShape restShape() { return rest; }
    /** Length of the actual mesh's ring-center polygon, not a denser invisible spline. */
    public double length() { return length; }
    public double stretch() { return length / rest.length(); }

    public static CableDeformation solve(RestShape rest, Endpoint start, Endpoint end, Vec preferredSag) {
        Objects.requireNonNull(rest, "rest");
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        Objects.requireNonNull(preferredSag, "preferredSag");
        Vec displacement = end.position().subtract(start.position());
        double distance = displacement.length();
        Vec chord = unit(displacement, start.tangent());
        Vec sag = perpendicular(preferredSag, chord);
        double slack = Math.max(0.0, rest.length() - distance);
        // Control polygon length <= distance + 2*handle guarantees zero-sag spline fits available length.
        double handle = Math.min(rest.length() / 6.0, slack / 4.0);
        CurveSampler sampler = new CurveSampler(start, end, sag, handle);
        Path curve = sampler.sample(0.0);
        if (slack > 1e-7) {
            double low = 0.0;
            double high = Math.max(rest.length(), 0.01);
            for (int i = 0; i < 12 && ringLength(sampler.sample(high), rest.path.fractions) < rest.length(); i++) {
                high *= 2.0;
            }
            for (int i = 0; i < 23; i++) {
                double middle = (low + high) * 0.5;
                Path trial = sampler.sample(middle);
                if (ringLength(trial, rest.path.fractions) < rest.length()) {
                    low = middle;
                } else {
                    high = middle;
                }
            }
            curve = sampler.sample((low + high) * 0.5);
        }
        return new CableDeformation(rest, new Path(curve.positions.clone(), transport(curve.positions, start, end)));
    }

    public static CableDeformation undeformed(RestShape rest) {
        return new CableDeformation(rest, rest.path);
    }

    public Vec position(Vec restVertex) {
        return position(restVertex.x(), restVertex.y(), restVertex.z());
    }

    public Vec position(double x, double y, double z) {
        return target.map(rest.bind(x, y, z));
    }

    /** Covector normal transform {@code J_target^-T * J_source^T} including cross-section bend and twist. */
    public Vec normal(Vec restVertex, Vec restNormal) {
        return normal(restVertex.x(), restVertex.y(), restVertex.z(), restNormal.x(), restNormal.y(), restNormal.z());
    }

    public Vec normal(double x, double y, double z, double nx, double ny, double nz) {
        Binding binding = rest.bind(x, y, z);
        Quat originalRotation = rest.path.rotation(binding.fraction);
        Quat rotated = target.rotation(binding.fraction);
        Vec originalRight = originalRotation.rotate(new Vec(1.0, 0.0, 0.0));
        Vec originalUp = originalRotation.rotate(new Vec(0.0, 1.0, 0.0));
        Vec right = rotated.rotate(new Vec(1.0, 0.0, 0.0));
        Vec up = rotated.rotate(new Vec(0.0, 1.0, 0.0));
        Vec originalDerivative = rest.path.derivative(binding);
        Vec derivative = target.derivative(binding);

        double cx = nx * originalRight.x() + ny * originalRight.y() + nz * originalRight.z();
        double cy = nx * originalUp.x() + ny * originalUp.y() + nz * originalUp.z();
        double cz = nx * originalDerivative.x() + ny * originalDerivative.y() + nz * originalDerivative.z();
        Vec cross = up.cross(derivative);
        double determinant = dot(right, cross);
        Vec out = cross.scale(cx)
                .add(derivative.cross(right).scale(cy))
                .add(right.cross(up).scale(cz));
        double lenSq = dot(out, out);
        if (!isFinite(out) || lenSq < 1e-14 || Math.abs(determinant) < 1e-10) {
            out = rotated.rotate(originalRotation.conjugate().rotate(new Vec(nx, ny, nz)));
        } else if (determinant < 0.0) {
            out = out.scale(-1.0);
        }
        double outLen = out.length();
        if (outLen < 1e-7) return new Vec(0.0, 1.0, 0.0);
        return out.scale(1.0 / outLen);
    }

    public Vec center(double restFraction) {
        return target.center(restFraction);
    }

    /** Produces an API-6 {@link DeformedMeshSubmission} for LOD0 cable triangle vertices and optional normals. */
    public DeformedMeshSubmission deformMesh(long groupId, long instanceId, long poseRevision,
                                             List<Vec> restVertices, List<Vec> restNormals) {
        List<Vec> outVerts = new ArrayList<>(restVertices.size());
        List<Vec> outNormals = restNormals.isEmpty() ? List.of() : new ArrayList<>(restNormals.size());
        for (int i = 0; i < restVertices.size(); i++) {
            Vec v = restVertices.get(i);
            outVerts.add(position(v));
            if (!restNormals.isEmpty()) {
                outNormals.add(normal(v, restNormals.get(i)));
            }
        }
        return new DeformedMeshSubmission(groupId, instanceId, poseRevision, outVerts, outNormals);
    }

    // ---- Curve sampling & parallel transport (verbatim from CableCurveSampling.java) ----

    private static final class CurveSampler {
        private final Vec a, b, c, d, sag;
        private final Path path;

        CurveSampler(Endpoint start, Endpoint end, Vec sag, double handle) {
            this.a = start.position();
            this.b = a.add(start.tangent().scale(handle));
            this.d = end.position();
            this.c = d.add(end.tangent().scale(-handle));
            this.sag = sag;
            Vec[] points = new Vec[SEGMENTS + 1];
            Arrays.fill(points, new Vec(0.0, 0.0, 0.0));
            this.path = new Path(points, null);
        }

        Path sample(double amplitude) {
            for (int i = 0; i <= SEGMENTS; i++) {
                double t = i / (double) SEGMENTS;
                double s = 1.0 - t;
                double w0 = s * s * s;
                double w1 = 3.0 * s * s * t;
                double w2 = 3.0 * s * t * t;
                double w3 = t * t * t;
                double ws = amplitude * 16.0 * t * t * s * s;
                path.positions[i] = new Vec(
                        a.x() * w0 + b.x() * w1 + c.x() * w2 + d.x() * w3 + sag.x() * ws,
                        a.y() * w0 + b.y() * w1 + c.y() * w2 + d.y() * w3 + sag.y() * ws,
                        a.z() * w0 + b.z() * w1 + c.z() * w2 + d.z() * w3 + sag.z() * ws
                );
            }
            path.positions[0] = a;
            path.positions[SEGMENTS] = d;
            path.measure();
            return path;
        }
    }

    private static double ringLength(Path path, double[] fractions) {
        double length = 0.0;
        Vec previous = path.center(fractions[0]);
        for (int i = 1; i < fractions.length; i++) {
            Vec current = path.center(fractions[i]);
            length += current.subtract(previous).length();
            previous = current;
        }
        return length;
    }

    private static Quat[] transport(Vec[] points, Endpoint start, Endpoint end) {
        Quat[] rotations = new Quat[points.length];
        Vec previousTangent = start.tangent();
        Vec up = start.up();
        rotations[0] = frame(previousTangent, up);
        for (int i = 1; i < points.length; i++) {
            Vec tangent = i == points.length - 1
                    ? end.tangent()
                    : unit(points[i + 1].subtract(points[i - 1]), previousTangent);
            Quat turn = dot(previousTangent, tangent) < -0.9999
                    ? Quat.ofAxisAngle(perpendicular(up, previousTangent), Math.PI)
                    : Quat.fromTo(previousTangent, tangent);
            up = perpendicular(turn.rotate(up), tangent);
            rotations[i] = frame(tangent, up);
            previousTangent = tangent;
        }
        Vec wantedUp = perpendicular(end.up(), end.tangent());
        double twist = Math.atan2(dot(up.cross(wantedUp), end.tangent()), dot(up, wantedUp));
        // Distribute terminal socket roll along the cable without a world-axis flip.
        for (int i = 1; i < rotations.length; i++) {
            rotations[i] = rotations[i].mul(Quat.rotationZ(twist * i / (rotations.length - 1.0))).normalize();
        }
        return rotations;
    }

    private static final class Path {
        final Vec[] positions;
        final Quat[] rotations;
        final double[] fractions;
        double length;

        Path(Vec[] positions, Quat[] rotations) {
            this.positions = positions;
            this.rotations = rotations;
            this.fractions = new double[positions.length];
            measure();
        }

        void measure() {
            double total = 0.0;
            fractions[0] = 0.0;
            for (int i = 1; i < positions.length; i++) {
                total += positions[i].subtract(positions[i - 1]).length();
                fractions[i] = total;
            }
            length = total;
            for (int i = 1; i < positions.length; i++) {
                fractions[i] = total > 1e-12 ? (fractions[i] / total) : (i / (positions.length - 1.0));
            }
            fractions[fractions.length - 1] = 1.0;
        }

        private int segment(double fraction) {
            double clamped = MathClamp.clamp(fraction, 0.0, 1.0);
            int index = Arrays.binarySearch(fractions, clamped);
            if (index < 0) index = -index - 2;
            return Math.max(0, Math.min(fractions.length - 2, index));
        }

        private double ratio(double fraction, int index) {
            double width = fractions[index + 1] - fractions[index];
            return width < 1e-12 ? 0.0 : MathClamp.clamp((fraction - fractions[index]) / width, 0.0, 1.0);
        }

        Vec center(double fraction) {
            int index = segment(fraction);
            return lerp(positions[index], positions[index + 1], ratio(fraction, index));
        }

        Quat rotation(double fraction) {
            int index = segment(fraction);
            return rotations[index].slerp(rotations[index + 1], ratio(fraction, index));
        }

        Vec map(Binding binding) {
            Vec rotated = rotation(binding.fraction).rotate(new Vec(binding.x, binding.y, binding.z));
            return rotated.add(center(binding.fraction));
        }

        Vec derivative(Binding binding) {
            double low = Math.max(0.0, binding.fraction - 0.0005);
            double high = Math.min(1.0, binding.fraction + 0.0005);
            Vec pHigh = map(new Binding(high, binding.x, binding.y, binding.z));
            Vec pLow = map(new Binding(low, binding.x, binding.y, binding.z));
            return pHigh.subtract(pLow).scale(1.0 / (high - low));
        }
    }

    private static List<Ring> makeRings(List<Vec> centers, Vec referenceUp) {
        if (centers.size() < 2) throw new IllegalArgumentException("A cable needs at least two rings");
        Vec[] points = centers.stream().map(CableDeformation::checkFinite).toArray(Vec[]::new);
        Vec first = unit(points[1].subtract(points[0]), new Vec(0.0, 0.0, 1.0));
        Vec last = unit(points[points.length - 1].subtract(points[points.length - 2]), first);
        Quat[] rotations = transport(points,
                new Endpoint(points[0], first, referenceUp),
                new Endpoint(points[points.length - 1], last, referenceUp));
        List<Ring> result = new ArrayList<>(points.length);
        for (int i = 0; i < points.length; i++) {
            result.add(new Ring(points[i],
                    rotations[i].rotate(new Vec(0.0, 0.0, 1.0)),
                    rotations[i].rotate(new Vec(0.0, 1.0, 0.0)),
                    List.of()));
        }
        return result;
    }

    private static Quat frame(Vec tangent, Vec up) {
        Vec forward = unit(tangent, new Vec(0.0, 0.0, 1.0));
        Vec vertical = perpendicular(up, forward);
        Vec right = unit(vertical.cross(forward), new Vec(1.0, 0.0, 0.0));
        vertical = forward.cross(right);
        return Quat.fromBasis(right, vertical, forward);
    }

    private static Vec referenceDown(Endpoint start, Endpoint end) {
        return unit(start.up().add(end.up()).scale(-1.0), new Vec(0.0, -1.0, 0.0));
    }

    private static Vec checkFinite(Vec value) {
        if (value == null || !isFinite(value)) throw new IllegalArgumentException("Non-finite cable coordinate");
        return value;
    }

    private static boolean isFinite(Vec v) {
        return Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }

    private static double dot(Vec a, Vec b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }

    private static Vec lerp(Vec a, Vec b, double t) {
        return new Vec(
                a.x() + (b.x() - a.x()) * t,
                a.y() + (b.y() - a.y()) * t,
                a.z() + (b.z() - a.z()) * t
        );
    }

    private static Vec unit(Vec vector, Vec fallback) {
        Vec v = checkFinite(vector);
        double lenSq = dot(v, v);
        if (lenSq < 1e-14) {
            v = checkFinite(fallback);
            lenSq = dot(v, v);
        }
        if (lenSq < 1e-14) return new Vec(0.0, 0.0, 1.0);
        return v.scale(1.0 / Math.sqrt(lenSq));
    }

    private static Vec perpendicular(Vec vector, Vec tangent) {
        Vec v = checkFinite(vector);
        Vec result = v.subtract(tangent.scale(dot(v, tangent)));
        if (dot(result, result) < 1e-10) {
            Vec fallback = Math.abs(tangent.x()) < 0.8 ? new Vec(1.0, 0.0, 0.0) : new Vec(0.0, 0.0, 1.0);
            result = fallback.subtract(tangent.scale(dot(fallback, tangent)));
        }
        return result.scale(1.0 / result.length());
    }
}
