package willow.train.hexie.compat.mtr.track;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.mtr.core.data.Rail;
import org.mtr.core.data.RailMath;
import org.mtr.core.tool.Utilities;
import org.mtr.libraries.it.unimi.dsi.fastutil.doubles.DoubleDoubleImmutablePair;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.compat.mtr.mixin.RailColorsAccessor;
import willow.train.hexie.compat.mtr.mixin.RailMathAccessor;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.spi.EdgeAttributes;

/**
 * Pure read-only {@link TrackGeometry} adapter evaluating MTR 4.1 {@link RailMath} curves
 * (straight, circular two-radii arcs, quadratic/parabolic vertical curves, and cant/tilt angles)
 * into HeXie's canonical {@link EdgeGeometry} and {@link EdgeAttributes}.
 */
public final class MtrTrackGeometry implements TrackGeometry {
    /**
     * Vertical railhead contact offset above MTR's block base Y.
     * Matches MTR 4.1 {@code RenderRails} 3D railhead top height ({@code 2/16 = 0.125} blocks).
     */
    public static final double MTR_RAIL_SURFACE_HEIGHT = 2.0 / 16.0;

    private static final double TANGENT_EPS_M = 1e-3;
    private static final float CANT_ZERO_THRESHOLD = 1e-4f;

    private final RailMath railMath;
    private final double length;
    private final double surfaceHeight;

    public MtrTrackGeometry(RailMath railMath) {
        this(railMath, MTR_RAIL_SURFACE_HEIGHT);
    }

    public MtrTrackGeometry(RailMath railMath, double surfaceHeight) {
        this.railMath = Objects.requireNonNull(railMath, "railMath");
        double len = railMath.getLength();
        if (!Double.isFinite(len) || len <= 1e-4) {
            throw new IllegalArgumentException("MtrTrackGeometry requires positive rail length: " + len);
        }
        this.length = len;
        this.surfaceHeight = surfaceHeight;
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
        double s = parameter * length;
        org.mtr.core.tool.Vector p = railMath.getPosition(s, false);
        double eps = Math.min(TANGENT_EPS_M, length * 0.25);
        double s0 = Math.max(0.0, s - eps);
        double s1 = Math.min(length, s + eps);
        org.mtr.core.tool.Vector p0 = railMath.getPosition(s0, false);
        org.mtr.core.tool.Vector p1 = railMath.getPosition(s1, false);

        double tx = p1.x() - p0.x();
        double ty = p1.y() - p0.y();
        double tz = p1.z() - p0.z();
        double tLen = Math.sqrt(tx * tx + ty * ty + tz * tz);
        TrackGeometry.Vector tangent = tLen > 1e-9
                ? new TrackGeometry.Vector(tx / tLen, ty / tLen, tz / tLen)
                : new TrackGeometry.Vector(0.0, 0.0, 1.0);

        // RailMath.getTiltAngle returns cant angle in radians.
        double cantRad = railMath.getTiltAngle(s, false);
        if (!Double.isFinite(cantRad)) {
            cantRad = 0.0;
        }
        TrackGeometry.Vector normal = computeNormalFromTangentAndCant(tangent, cantRad);
        return new Sample(
                new TrackGeometry.Vector(p.x(), p.y() + surfaceHeight, p.z()),
                tangent,
                normal,
                cantRad);
    }

    /**
     * Adaptively samples an MTR {@link RailMath} into HeXie's canonical {@link EdgeGeometry},
     * oriented from {@code fromNode} to {@code toNode}.
     */
    public static EdgeGeometry sampleToEdgeGeometry(
            long edgeId,
            long fromNode,
            long toNode,
            long revision,
            RailMath railMath,
            boolean reversed) {
        MtrTrackGeometry geom = new MtrTrackGeometry(railMath);
        var controls = tiltPoints(railMath);
        boolean hasCant = false;
        for (var control : controls) {
            if (Math.abs(control.rightDouble()) >= CANT_ZERO_THRESHOLD) {
                hasCant = true;
                break;
            }
        }
        double length = geom.length();
        var radii = railMath.getHorizontalRadii();
        double joint = ((RailMathAccessor) (Object) railMath).hexie$firstPartLength();
        boolean sloped = railMath.minY != railMath.maxY;
        // Each interval has a single horizontal radius and contains no cant or vertical inflection.
        double[] cuts = new double[3 + (hasCant ? controls.size() : 0)];
        int count = 0;
        if (joint > 0 && joint < length) cuts[count++] = joint;
        if (sloped) cuts[count++] = length / 2.0;
        if (hasCant) {
            for (var control : controls) {
                double s = control.leftDouble();
                if (s > 0 && s < length) cuts[count++] = s;
            }
        }
        cuts[count++] = length;
        Arrays.sort(cuts, 0, count);
        List<Point3> points = new ArrayList<>();
        List<Float> rolls = hasCant ? new ArrayList<>() : List.of();
        points.add(geom.point(0));
        if (hasCant) rolls.add(cantAt(controls, 0));
        double start = 0;
        for (int i = 0; i < count; i++) {
            double end = cuts[i];
            if (end <= start) continue;
            double radius = end <= joint ? radii.leftDouble() : radii.rightDouble();
            double span = end - start;
            int segments = radius > 0 ? Math.max(1, (int) Math.ceil(
                    span / Math.sqrt(8.0 * radius * EdgeGeometry.CHORD_TOLERANCE_M))) : 1;
            double previous = start;
            for (int j = 1; j <= segments; j++) {
                double s = j == segments ? end : start + span * j / segments;
                geom.append(points, rolls, hasCant ? controls : null, sloped, previous, s, geom.point(s));
                previous = s;
            }
            start = end;
        }

        if (reversed) {
            Collections.reverse(points);
            if (hasCant) {
                List<Float> revRolls = new ArrayList<>(rolls.size());
                for (int i = rolls.size() - 1; i >= 0; i--) {
                    revRolls.add(-rolls.get(i));
                }
                rolls = revRolls;
            }
        }

        return new EdgeGeometry(edgeId, fromNode, toNode, revision, points, rolls);
    }

    static List<DoubleDoubleImmutablePair> tiltPoints(RailMath math) {
        return ((RailMathAccessor) (Object) math).hexie$tiltPoints(false);
    }

    /** Same angular interpolation and wrap as RailMath.getTiltAngle(distance, false). */
    private static float cantAt(List<DoubleDoubleImmutablePair> controls, double distance) {
        int end = 1;
        while (end < controls.size() - 1 && distance >= controls.get(end).leftDouble()) end++;
        var a = controls.get(end - 1);
        var b = controls.get(end);
        double fraction = (distance - a.leftDouble()) / (b.leftDouble() - a.leftDouble());
        double from = a.rightDouble();
        double to = Utilities.circularClamp(b.rightDouble(), from - Math.PI, from + Math.PI, 2 * Math.PI);
        double tilt = Utilities.circularClamp(Utilities.getValueFromPercentage(fraction, from, to),
                -Math.PI, Math.PI, 2 * Math.PI);
        return Double.isFinite(tilt) && Math.abs(tilt) >= CANT_ZERO_THRESHOLD ? (float) tilt : 0.0f;
    }

    /**
     * Converts MTR {@link Rail} operational properties (per-direction speed limit, one-way travel rule,
     * platform/siding/turnback flags, and signal color conflict groups) into HeXie {@link EdgeAttributes}.
     */
    public static EdgeAttributes buildEdgeAttributes(
            double speedLimit1Mps,
            double speedLimit2Mps,
            boolean isPlatform,
            boolean isSiding,
            boolean canTurnBack,
            boolean canAccelerate,
            int[] signalColors,
            boolean reversed) {
        double fwdLimit = reversed ? speedLimit2Mps : speedLimit1Mps;
        double bwdLimit = reversed ? speedLimit1Mps : speedLimit2Mps;
        boolean fwdAllowed = Double.isFinite(fwdLimit) && fwdLimit > 0.0;
        boolean bwdAllowed = Double.isFinite(bwdLimit) && bwdLimit > 0.0;

        EdgeAttributes.TravelRule travelRule;
        if (fwdAllowed && !bwdAllowed) {
            travelRule = EdgeAttributes.TravelRule.FORWARD_ONLY;
        } else if (!fwdAllowed && bwdAllowed) {
            travelRule = EdgeAttributes.TravelRule.BACKWARD_ONLY;
        } else {
            travelRule = EdgeAttributes.TravelRule.BIDIRECTIONAL;
        }

        double maxSpeedMps = Math.max(fwdAllowed ? fwdLimit : 0.0, bwdAllowed ? bwdLimit : 0.0);
        if (!Double.isFinite(maxSpeedMps) || maxSpeedMps <= 0.0) {
            maxSpeedMps = Double.NaN;
        }

        Set<Long> conflictGroups = new LinkedHashSet<>();
        if (signalColors != null) {
            for (int color : signalColors) {
                conflictGroups.add(Integer.toUnsignedLong(color));
            }
        }

        Set<String> tags = new LinkedHashSet<>();
        tags.add("mtr");
        if (isPlatform) tags.add("platform");
        if (isSiding) tags.add("siding");
        if (canTurnBack) tags.add("turnback");
        if (!canAccelerate) tags.add("no_accelerate");

        return new EdgeAttributes(
                maxSpeedMps,
                travelRule,
                EdgeAttributes.Electrification.NONE,
                Double.NaN,
                EdgeAttributes.STANDARD_GAUGE_MM,
                "",
                conflictGroups,
                tags);
    }

    /** Extracts MTR rail signal colors as an immutable int array (safe to capture on the TSC thread). */
    public static int[] copySignalColors(Rail rail) {
        if (rail == null) return new int[0];
        var colors = ((RailColorsAccessor) (Object) rail).hexie$signalColors();
        if (colors.isEmpty()) return new int[0];
        if (colors.size() == 1) return new int[]{(int) colors.getLong(0)};
        return rail.getSignalColors().toIntArray();
    }

    private Point3 point(double distance) {
        var pos = railMath.getPosition(distance, false);
        return new Point3(pos.x(), pos.y() + MTR_RAIL_SURFACE_HEIGHT, pos.z());
    }

    private void append(List<Point3> points, List<Float> rolls, List<DoubleDoubleImmutablePair> controls,
                        boolean sloped, double start, double end, Point3 point) {
        if (sloped) {
            double half = (start + end) * 0.5;
            Point3 middle = point(half);
            double chordY = (points.getLast().y() + point.y()) * 0.5;
            if (half > start && half < end && Math.abs(middle.y() - chordY) > EdgeGeometry.CHORD_TOLERANCE_M) {
                append(points, rolls, controls, true, start, half, middle);
                append(points, rolls, controls, true, half, end, point);
                return;
            }
        }
        points.add(point);
        if (controls != null) rolls.add(cantAt(controls, end));
    }

    private static TrackGeometry.Vector computeNormalFromTangentAndCant(TrackGeometry.Vector tangent, double cantRad) {
        // World up = (0, 1, 0); right = normalize(tangent x up); baseNormal = normalize(right x tangent).
        double rx = -tangent.z();
        double ry = 0.0;
        double rz = tangent.x();
        double rLen = Math.hypot(rx, rz);
        if (rLen < 1e-9) {
            return new TrackGeometry.Vector(0.0, 1.0, 0.0);
        }
        rx /= rLen;
        rz /= rLen;
        double nx = ry * tangent.z() - rz * tangent.y();
        double ny = rz * tangent.x() - rx * tangent.z();
        double nz = rx * tangent.y() - ry * tangent.x();
        double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (nLen > 1e-9) {
            nx /= nLen;
            ny /= nLen;
            nz /= nLen;
        } else {
            nx = 0.0;
            ny = 1.0;
            nz = 0.0;
        }
        if (Math.abs(cantRad) < CANT_ZERO_THRESHOLD) {
            return new TrackGeometry.Vector(nx, ny, nz);
        }
        double cos = Math.cos(cantRad);
        double sin = Math.sin(cantRad);
        return new TrackGeometry.Vector(
                nx * cos + rx * sin,
                ny * cos + ry * sin,
                nz * cos + rz * sin);
    }
}
