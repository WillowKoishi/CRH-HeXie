package willow.train.hexie.track.engine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import willow.train.hexie.base.math.Point3;

/** Keeps every polyline corner as well as the quarter-metre stations. Local +Z is forward. */
public final class ArcLengthTable {
    // A few coordinate ULPs even at the world border. Only synthetic stations may be skipped.
    private static final double STATION_EPSILON_M = 1e-8;

    private final EdgeGeometry source;
    private final double[] distances;
    private final int[] sourceStations;
    private final List<Point3> points;
    private final double[] rolls; // null when edge has no cant (zero overhead)
    private final double[] tanX;
    private final double[] tanY;
    private final double[] tanZ;

    private ArcLengthTable(EdgeGeometry edge) {
        this.source = edge;
        sourceStations = edge.samples().size() > 2 ? new int[edge.samples().size()] : null;
        var offsets = new ArrayList<Double>();
        points = new ArrayList<>();
        boolean hasCant = edge.hasCant();
        List<Float> sampleRolls = hasCant ? edge.rollRad() : List.of();
        ArrayList<Double> rollList = hasCant ? new ArrayList<>() : null;

        Point3 start = edge.samples().get(0);
        double startRoll = hasCant ? sampleRolls.get(0) : 0.0;
        points.add(start);
        offsets.add(0d);
        if (hasCant) {
            rollList.add(startRoll);
        }

        double total = 0;
        double station = 0.25;
        for (int i = 1; i < edge.samples().size(); i++) {
            Point3 end = edge.samples().get(i);
            double endRoll = hasCant ? sampleRolls.get(i) : 0.0;
            double length = Math.hypot(Math.hypot(end.x() - start.x(), end.y() - start.y()), end.z() - start.z());
            if (!Double.isFinite(length)) throw new IllegalArgumentException("Non-finite track");
            if (length == 0) {
                if (sourceStations != null) sourceStations[i] = points.size() - 1;
                startRoll = endRoll;
                continue;
            }
            double next = total + length;
            // Prefer the original vertex and its roll when a station rounds onto it. A duplicate
            // here would leave the endpoint with a zero-length chord and a spurious +Z tangent.
            while (station < next - STATION_EPSILON_M) {
                double fraction = (station - total) / length;
                points.add(interpolate(start, end, fraction));
                offsets.add(station);
                if (hasCant) {
                    rollList.add(startRoll + (endRoll - startRoll) * fraction);
                }
                station += 0.25;
            }
            if (station <= next + STATION_EPSILON_M) station += 0.25;
            if (sourceStations != null) sourceStations[i] = points.size();
            points.add(end);
            offsets.add(next);
            if (hasCant) {
                rollList.add(endRoll);
            }
            total = next;
            start = end;
            startRoll = endRoll;
        }
        if (total == 0) throw new IllegalArgumentException("Zero-length track");
        distances = offsets.stream().mapToDouble(Double::doubleValue).toArray();
        rolls = hasCant ? rollList.stream().mapToDouble(Double::doubleValue).toArray() : null;

        // Precompute C1-smooth per-vertex unit tangents across the original polyline knots so curves
        // have continuous yaw/pitch transitions instead of discrete chord-angle jumps at every vertex.
        int n = points.size();
        tanX = new double[n];
        tanY = new double[n];
        tanZ = new double[n];
        for (int i = 0; i < n; i++) {
            double ux = 0.0, uy = 0.0, uz = 0.0;
            if (i > 0) {
                Point3 prev = points.get(i - 1);
                Point3 curr = points.get(i);
                double dx = curr.x() - prev.x();
                double dy = curr.y() - prev.y();
                double dz = curr.z() - prev.z();
                double len = Math.hypot(Math.hypot(dx, dy), dz);
                if (len > 1e-12) {
                    ux += dx / len;
                    uy += dy / len;
                    uz += dz / len;
                }
            }
            if (i + 1 < n) {
                Point3 curr = points.get(i);
                Point3 nextPt = points.get(i + 1);
                double dx = nextPt.x() - curr.x();
                double dy = nextPt.y() - curr.y();
                double dz = nextPt.z() - curr.z();
                double len = Math.hypot(Math.hypot(dx, dy), dz);
                if (len > 1e-12) {
                    ux += dx / len;
                    uy += dy / len;
                    uz += dz / len;
                }
            }
            double tLen = Math.hypot(Math.hypot(ux, uy), uz);
            if (tLen > 1e-12) {
                tanX[i] = ux / tLen;
                tanY[i] = uy / tLen;
                tanZ[i] = uz / tLen;
            } else {
                tanX[i] = 0.0;
                tanY[i] = 0.0;
                tanZ[i] = 1.0;
            }
        }
    }

    /** A route may still hold this immutable table after an edit or a cache eviction. */
    public boolean matches(EdgeGeometry edge) { return source.equals(edge); }

    public double lengthM() { return distances[distances.length - 1]; }
    public int sampleCount() { return distances.length; }
    public double stationDistance(int index) { return distances[index]; }
    public boolean hasCant() { return rolls != null; }

    /** The fraction is over the original sample intervals, before inserting distance stations. */
    public double distanceAtSampleFraction(double fraction) {
        if (sourceStations == null) return fraction * lengthM();
        int last = sourceStations.length - 1;
        double index = fraction * last;
        int lower = Math.min((int) index, last - 1);
        double a = distances[sourceStations[lower]];
        double b = distances[sourceStations[lower + 1]];
        return a + (b - a) * (index - lower);
    }

    public double sampleFractionAtDistance(double metres) {
        if (metres <= 0.0) return 0.0;
        if (metres >= lengthM()) return 1.0;
        if (sourceStations == null) return metres / lengthM();
        int lo = 0, hi = sourceStations.length - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (distances[sourceStations[mid]] <= metres) lo = mid;
            else hi = mid;
        }
        double a = distances[sourceStations[lo]];
        double b = distances[sourceStations[hi]];
        return (lo + (metres - a) / (b - a)) / (sourceStations.length - 1);
    }

    /** Returns the interpolated cant/roll angle in radians along the given travel direction. */
    public double rollRad(double sM, Direction direction) {
        if (!(sM >= 0 && sM <= lengthM())) throw new IllegalArgumentException("Outside edge");
        if (rolls == null) return 0.0;
        int at = sM == 0 ? 0 : Arrays.binarySearch(distances, sM);
        double roll;
        if (at >= 0) {
            roll = rolls[at];
        } else {
            int segment = Math.min(-at - 2, points.size() - 2);
            double fraction = (sM - distances[segment]) / (distances[segment + 1] - distances[segment]);
            roll = rolls[segment] + (rolls[segment + 1] - rolls[segment]) * fraction;
        }
        return direction == Direction.FORWARD ? roll : -roll;
    }

    private static Point3 interpolate(Point3 a, Point3 b, double fraction) {
        return new Point3(a.x() + (b.x() - a.x()) * fraction,
                          a.y() + (b.y() - a.y()) * fraction,
                          a.z() + (b.z() - a.z()) * fraction);
    }

    public Pose pose(double sM, Direction direction) {
        if (!(sM >= 0 && sM <= lengthM())) throw new IllegalArgumentException("Outside edge");
        int at = sM == 0 ? 0 : Arrays.binarySearch(distances, sM);
        int segment = at < 0 ? -at - 2 : at;
        if (at > 0 && direction == Direction.BACKWARD) segment--;
        segment = Math.min(segment, points.size() - 2);
        Point3 a = points.get(segment), b = points.get(segment + 1);
        double fraction = (sM - distances[segment]) / (distances[segment + 1] - distances[segment]);
        Point3 position = at >= 0 ? points.get(at) : interpolate(a, b, fraction);
        double sign = direction == Direction.FORWARD ? 1 : -1;
        double tx;
        double ty;
        double tz;
        if (at >= 0) {
            tx = tanX[at];
            ty = tanY[at];
            tz = tanZ[at];
        } else {
            tx = tanX[segment] + (tanX[segment + 1] - tanX[segment]) * fraction;
            ty = tanY[segment] + (tanY[segment + 1] - tanY[segment]) * fraction;
            tz = tanZ[segment] + (tanZ[segment + 1] - tanZ[segment]) * fraction;
        }
        double dx = tx * sign, dy = ty * sign, dz = tz * sign;
        double yaw = Math.atan2(dx, dz) / 2;
        double pitch = -Math.atan2(dy, Math.hypot(dx, dz)) / 2;
        double cy = Math.cos(yaw), sy = Math.sin(yaw), cp = Math.cos(pitch), sp = Math.sin(pitch);
        double qx = cy * sp;
        double qy = sy * cp;
        double qz = -sy * sp;
        double qw = cy * cp;
        if (rolls != null) {
            double roll = at >= 0
                    ? rolls[at]
                    : rolls[segment] + (rolls[segment + 1] - rolls[segment]) * fraction;
            if (roll != 0.0) {
                double halfRoll = (direction == Direction.FORWARD ? roll : -roll) * 0.5;
                double cr = Math.cos(halfRoll);
                double sr = Math.sin(halfRoll);
                // Intrinsic roll around local +Z: q_yp * (0, 0, sr, cr)
                double rx = qx * cr + qy * sr;
                double ry = qy * cr - qx * sr;
                double rz = qz * cr + qw * sr;
                double rw = qw * cr - qz * sr;
                return new Pose(position, new Quat(rx, ry, rz, rw));
            }
        }
        return new Pose(position, new Quat(qx, qy, qz, qw));
    }

    /** Zero-trig frame sample equivalent to {@code pose().position(), rotate(FORWARD), rotate(UP)}. */
    public record SampleFrame(Point3 position, Point3 tangent, Point3 normal) {}

    /**
     * Evaluates position, unit tangent, and unit surface normal directly from precomputed tangent vectors
     * with ZERO {@code atan2}/{@code sin}/{@code cos} calls on uncanted edges (99% of tracks).
     */
    public SampleFrame sampleFrame(double sM, Direction direction) {
        if (!(sM >= 0 && sM <= lengthM())) throw new IllegalArgumentException("Outside edge");
        int at = sM == 0 ? 0 : Arrays.binarySearch(distances, sM);
        int segment = at < 0 ? -at - 2 : at;
        if (at > 0 && direction == Direction.BACKWARD) segment--;
        segment = Math.min(segment, points.size() - 2);
        Point3 a = points.get(segment), b = points.get(segment + 1);
        double fraction = (sM - distances[segment]) / (distances[segment + 1] - distances[segment]);
        Point3 position = at >= 0 ? points.get(at) : interpolate(a, b, fraction);
        double sign = direction == Direction.FORWARD ? 1.0 : -1.0;
        double dx, dy, dz;
        if (at >= 0) {
            dx = tanX[at] * sign;
            dy = tanY[at] * sign;
            dz = tanZ[at] * sign;
        } else {
            dx = (tanX[segment] + (tanX[segment + 1] - tanX[segment]) * fraction) * sign;
            dy = (tanY[segment] + (tanY[segment + 1] - tanY[segment]) * fraction) * sign;
            dz = (tanZ[segment] + (tanZ[segment + 1] - tanZ[segment]) * fraction) * sign;
        }
        double hSq = dx * dx + dz * dz;
        double lenSq = hSq + dy * dy;
        if (hSq < 1e-18 || lenSq < 1e-18) {
            Pose p = pose(sM, direction);
            return new SampleFrame(p.position(), p.rotation().rotate(new Point3(0, 0, 1)), p.rotation().rotate(new Point3(0, 1, 0)));
        }
        double invLen = 1.0 / Math.sqrt(lenSq);
        double fx = dx * invLen;
        double fy = dy * invLen;
        double fz = dz * invLen;
        double h = Math.sqrt(hSq);
        double invH = 1.0 / h;
        double ux, uy, uz;
        if (Math.abs(dy) < 1e-12) {
            ux = 0.0;
            uy = 1.0;
            uz = 0.0;
        } else {
            double k = -fy * invH;
            ux = k * dx;
            uy = h * invLen;
            uz = k * dz;
        }
        if (rolls != null) {
            double roll = at >= 0
                    ? rolls[at]
                    : rolls[segment] + (rolls[segment + 1] - rolls[segment]) * fraction;
            if (roll != 0.0) {
                double effRoll = direction == Direction.FORWARD ? roll : -roll;
                double cr = Math.cos(effRoll);
                double sr = Math.sin(effRoll);
                // Local +X after yaw is (dz / h, 0, -dx / h); intrinsic roll rotates +Y toward -X.
                double lx = dz * invH;
                double lz = -dx * invH;
                double rux = ux * cr - lx * sr;
                double ruy = uy * cr;
                double ruz = uz * cr - lz * sr;
                ux = rux;
                uy = ruy;
                uz = ruz;
            }
        }
        return new SampleFrame(position, new Point3(fx, fy, fz), new Point3(ux, uy, uz));
    }

    public static final class Cache {
        private record Key(long edgeId, long revision) {}
        private int capacity;
        private final LinkedHashMap<Key, ArcLengthTable> tables = new LinkedHashMap<>(16, 0.75f, true);

        public Cache(int capacity) {
            if (capacity < 1) throw new IllegalArgumentException("Empty LRU");
            this.capacity = capacity;
        }

        public synchronized int capacity() {
            return capacity;
        }

        public synchronized int size() {
            return tables.size();
        }

        /** Raises this cache's high-water capacity to at least {@code minCapacity} without evicting existing entries. */
        public synchronized void ensureCapacity(int minCapacity) {
            if (minCapacity < 1) throw new IllegalArgumentException("Capacity must be >= 1");
            if (minCapacity > capacity) {
                capacity = minCapacity;
            }
        }

        public ArcLengthTable get(EdgeGeometry edge) {
            // A removed edge may be recreated with the same ID and initial revision.
            var key = new Key(edge.edgeId(), edge.geometryRevision());
            synchronized (this) {
                ArcLengthTable existing = tables.get(key);
                if (existing != null && existing.matches(edge)) return existing;
            }
            ArcLengthTable created = new ArcLengthTable(edge);
            synchronized (this) {
                ArcLengthTable existing = tables.get(key);
                if (existing != null && existing.matches(edge)) return existing;
                tables.put(key, created);
                while (tables.size() > capacity) {
                    var it = tables.entrySet().iterator();
                    if (!it.hasNext()) break;
                    it.next();
                    it.remove();
                }
                return created;
            }
        }
    }
}
