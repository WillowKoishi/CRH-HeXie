package willow.train.hexie.compat.mtr.track;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.mtr.core.data.Rail;
import org.mtr.core.data.RailMath;
import org.mtr.core.tool.Vector;
import org.mtr.libraries.it.unimi.dsi.fastutil.doubles.DoubleDoubleImmutablePair;
import org.mtr.libraries.it.unimi.dsi.fastutil.ints.IntAVLTreeSet;
import willow.train.hexie.base.math.Point3;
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

    private static final double MIN_CURVE_STEP_M = 0.35;
    private static final double MAX_CURVE_STEP_M = 0.75;
    private static final int MIN_CURVE_SEGMENTS = 6;
    private static final int MAX_CURVE_SEGMENTS = 256;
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
        int segments = chooseSegmentCount(railMath, geom.length());
        List<Point3> points = new ArrayList<>(segments + 1);
        List<Float> rolls = new ArrayList<>(segments + 1);
        boolean hasCant = false;

        for (int i = 0; i <= segments; i++) {
            double s = (geom.length() * i) / segments;
            org.mtr.core.tool.Vector pos = railMath.getPosition(s, false);
            Point3 pt = new Point3(pos.x(), pos.y() + MTR_RAIL_SURFACE_HEIGHT, pos.z());
            double tilt = railMath.getTiltAngle(s, false);
            float roll = (Double.isFinite(tilt) && Math.abs(tilt) >= CANT_ZERO_THRESHOLD) ? (float) tilt : 0.0f;
            if (roll != 0.0f) {
                hasCant = true;
            }
            if (i > 0 && i < segments) {
                Point3 prev = points.get(points.size() - 1);
                double dx = pt.x() - prev.x();
                double dy = pt.y() - prev.y();
                double dz = pt.z() - prev.z();
                if (dx * dx + dy * dy + dz * dz < 1e-10) {
                    continue;
                }
            }
            points.add(pt);
            rolls.add(roll);
        }

        if (points.size() < 2) {
            org.mtr.core.tool.Vector p0 = railMath.getPosition(0.0, false);
            org.mtr.core.tool.Vector p1 = railMath.getPosition(geom.length(), false);
            points = new ArrayList<>(List.of(
                    new Point3(p0.x(), p0.y() + MTR_RAIL_SURFACE_HEIGHT, p0.z()),
                    new Point3(p1.x(), p1.y() + MTR_RAIL_SURFACE_HEIGHT, p1.z())));
            rolls = new ArrayList<>(List.of(0.0f, 0.0f));
            hasCant = false;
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

        return new EdgeGeometry(edgeId, fromNode, toNode, revision, points, hasCant ? rolls : List.of());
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
        IntAVLTreeSet set = rail.getSignalColors();
        if (set == null || set.isEmpty()) return new int[0];
        return set.toIntArray();
    }

    private static int chooseSegmentCount(RailMath railMath, double len) {
        DoubleDoubleImmutablePair radii = railMath.getHorizontalRadii();
        double r1 = radii != null ? radii.leftDouble() : 0.0;
        double r2 = radii != null ? radii.rightDouble() : 0.0;
        boolean curved = r1 > 1e-4 || r2 > 1e-4;
        boolean sloped = railMath.minY != railMath.maxY;
        boolean canted = Math.abs(railMath.getTiltAngle(0.0, false)) >= CANT_ZERO_THRESHOLD
                || Math.abs(railMath.getTiltAngle(len * 0.5, false)) >= CANT_ZERO_THRESHOLD
                || Math.abs(railMath.getTiltAngle(len, false)) >= CANT_ZERO_THRESHOLD;

        if (!curved && !sloped && !canted) {
            return len > 16.0 ? 2 : 1;
        }
        double minR = Double.POSITIVE_INFINITY;
        if (r1 > 1e-4) minR = Math.min(minR, r1);
        if (r2 > 1e-4) minR = Math.min(minR, r2);
        double stepM = (sloped || minR < 24.0) ? MIN_CURVE_STEP_M : MAX_CURVE_STEP_M;
        int raw = (int) Math.ceil(len / stepM);
        return Math.max(MIN_CURVE_SEGMENTS, Math.min(MAX_CURVE_SEGMENTS, raw));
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
