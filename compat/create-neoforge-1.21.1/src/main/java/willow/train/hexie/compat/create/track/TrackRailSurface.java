package willow.train.hexie.compat.create.track;

import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackMaterial;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;
import willow.train.hexie.compat.create.railx.RailxCompat;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.track.graph.TrackGeometry.Sample;
import willow.train.hexie.track.graph.TrackGeometry.Vector;

/**
 * World-space railhead surface section sampler for Create {@link BezierConnection} curves.
 * Side points right along the curve; heightAxis points along the authored railhead normal.
 */
public final class TrackRailSurface {
    private static final Vec3 UP = new Vec3(0.0, 1.0, 0.0);
    private static final double PIVOT = 2.0 / 16.0;
    private static final double CANT_EPSILON = 1e-4;

    public static final double HALF_GAUGE = 12.075 / 16.0;
    /** Railhead height above track block bottom for standard Create tracks (5.48125/16 ≈ 0.3426 blocks). */
    public static final double CREATE_DEFAULT_SURFACE_HEIGHT =
            BogeyTuning.RAIL_SURFACE_HEIGHT - BogeyTuning.RAIL_HEIGHT_INCREASE;
    /** Railhead height above track block bottom for HeXie standard-gauge tracks (0.75 blocks). */
    public static final double HEXIE_STANDARD_SURFACE_HEIGHT = BogeyTuning.RAIL_SURFACE_HEIGHT;

    private static final Map<TrackMaterial, Double> CUSTOM_SURFACE_HEIGHTS = new ConcurrentHashMap<>();

    public record Section(Vec3 center, Vec3 side, Vec3 heightAxis) {}

    private final BezierConnection curve;
    private final Section start;
    private final Section end;
    private record Baked(double[] parameters, Section[] sections) {}
    private volatile Baked baked;
    private final Vec3 control1;
    private final Vec3 control2;
    private final Vec3 startCorrection;
    private final Vec3 endCorrection;
    private final double surfaceHeight;

    public TrackRailSurface(BezierConnection curve) {
        this(curve, surfaceHeight(curve.getMaterial()));
    }

    public TrackRailSurface(BezierConnection curve, double surfaceHeight) {
        this.curve = Objects.requireNonNull(curve, "curve");
        this.surfaceHeight = surfaceHeight;
        this.start = endpoint(curve, true, surfaceHeight);
        this.end = endpoint(curve, false, surfaceHeight);
        double handle = curve.getHandleLength();
        this.control1 = curve.starts.getFirst().add(curve.axes.getFirst().normalize().scale(handle));
        this.control2 = curve.starts.getSecond().add(curve.axes.getSecond().normalize().scale(handle));
        this.startCorrection = residual(start, curve.starts.getFirst(), 0.0);
        this.endCorrection = residual(end, curve.starts.getSecond(), 1.0);
    }

    /** Smooth geometry samples the cubic directly. Only the section API needs Create's baked intervals. */
    private Baked baked() {
        Baked existing = baked;
        if (existing != null) return existing;
        int count = Math.max(1, curve.getSegmentCount());
        double[] parameters = new double[count + 1];
        Section[] sections = new Section[count + 1];
        boolean monotone = true;
        parameters[count] = 1.0;
        for (int i = 1; i < count; i++) {
            parameters[i] = curve.getSegmentT(i);
            monotone &= parameters[i] > parameters[i - 1] && parameters[i] < 1.0;
        }
        for (int i = 0; i <= count; i++) {
            if (!monotone) {
                parameters[i] = (double) i / count;
            }
            sections[i] = sectionAt(parameters[i]);
        }
        return baked = new Baked(parameters, sections);
    }

    /** Registers an explicit railhead surface height above block base for a Create {@link TrackMaterial}. */
    public static void registerSurfaceHeight(TrackMaterial material, double surfaceHeight) {
        if (material == null || !Double.isFinite(surfaceHeight) || surfaceHeight < 0.0) {
            return;
        }
        CUSTOM_SURFACE_HEIGHTS.put(material, surfaceHeight);
    }

    /** Resolves the railhead surface height above block base for the given Create {@link TrackMaterial}. */
    public static double surfaceHeight(TrackMaterial material) {
        if (material != null) {
            Double custom = CUSTOM_SURFACE_HEIGHTS.get(material);
            if (custom != null) {
                return custom;
            }
            if (CreateTrackRegistries.supports(material)) {
                return CreateTrackRegistries.surfaceHeight(material);
            }
            if (material.id != null && "hexie".equals(material.id.getNamespace())) {
                return HEXIE_STANDARD_SURFACE_HEIGHT;
            }
        }
        return CREATE_DEFAULT_SURFACE_HEIGHT;
    }

    public Section section(int i) {
        return baked().sections[i];
    }

    public int count() {
        return baked().sections.length - 1;
    }

    public double parameter(int i) {
        return baked().parameters[i];
    }

    public double surfaceHeight() {
        return surfaceHeight;
    }

    /** Piecewise-linear contact sample matching Create's baked curve segments. */
    public Sample contact(double t) {
        double clamped = Math.clamp(t, 0.0, 1.0);
        Baked data = baked();
        double[] parameters = data.parameters;
        int i = Arrays.binarySearch(parameters, clamped);
        i = i < 0 ? -i - 2 : Math.min(i, parameters.length - 2);
        Section a = data.sections[i];
        Section b = data.sections[i + 1];
        double span = parameters[i + 1] - parameters[i];
        double f = span > 1e-12 ? (clamped - parameters[i]) / span : 0.0;
        Vec3 pos = a.center.lerp(b.center, f);
        Vec3 tangent = b.center.subtract(a.center);
        if (tangent.lengthSqr() < 1e-12) {
            tangent = analyticTangent(clamped);
        }
        Vec3 side = a.side.lerp(b.side, f);
        Vec3 normal = tangent.cross(side);
        if (normal.lengthSqr() < 1e-12) {
            normal = a.heightAxis.lerp(b.heightAxis, f);
        }
        return contact(pos, tangent, normal);
    }

    /** Smooth C1-continuous contact sample using the exact double-precision cubic Bezier and derivative. */
    public Sample smoothContact(double t) {
        double clamped = Math.clamp(t, 0.0, 1.0);
        Section sec = sectionAt(clamped);
        Vec3 tangent = analyticTangent(clamped);
        Vec3 normal = tangent.cross(sec.side);
        if (normal.lengthSqr() < 1e-12) {
            normal = sec.heightAxis;
        }
        return contact(sec.center, tangent, normal);
    }

    static Sample contact(Vec3 position, Vec3 tangent, Vec3 normal) {
        Vec3 safeTangent = tangent.lengthSqr() >= 1e-12 ? tangent.normalize() : new Vec3(0.0, 0.0, 1.0);
        Vec3 orthoNormal = normal.subtract(safeTangent.scale(normal.dot(safeTangent)));
        if (orthoNormal.lengthSqr() < 1e-12) {
            Vec3 fallbackSide = UP.cross(safeTangent);
            if (fallbackSide.lengthSqr() < 1e-12) {
                fallbackSide = new Vec3(1.0, 0.0, 0.0).cross(safeTangent);
            }
            orthoNormal = safeTangent.cross(fallbackSide);
        }
        Vec3 unitNormal = orthoNormal.normalize();
        double cant = cantRadians(safeTangent, unitNormal);
        return new Sample(vector(position), vector(safeTangent), vector(unitNormal), cant);
    }

    /**
     * Computes signed cant/superelevation angle (radians) around {@code unitTangent} relative to world UP,
     * matching HeXie {@code ArcLengthTable} intrinsic +Z roll convention.
     */
    static double cantRadians(Vec3 unitTangent, Vec3 unitNormal) {
        Vec3 levelRight = UP.cross(unitTangent);
        double rightLenSq = levelRight.lengthSqr();
        if (rightLenSq < 1e-8) {
            return 0.0;
        }
        Vec3 right = levelRight.scale(1.0 / Math.sqrt(rightLenSq));
        Vec3 levelUp = unitTangent.cross(right).normalize();
        double sinRoll = -unitNormal.dot(right);
        double cosRoll = unitNormal.dot(levelUp);
        double roll = Math.atan2(sinRoll, cosRoll);
        return Math.abs(roll) < CANT_EPSILON ? 0.0 : roll;
    }

    private static Vector vector(Vec3 p) {
        return new Vector(p.x, p.y, p.z);
    }

    public static Section endpoint(BezierConnection curve, boolean first) {
        return endpoint(curve, first, surfaceHeight(curve.getMaterial()));
    }

    public static Section endpoint(BezierConnection curve, boolean first, double surfaceHeight) {
        Vec3 axis = curve.axes.get(first);
        Vec3 tangent = axis.lengthSqr() >= 1e-12 ? axis.normalize() : new Vec3(0.0, 0.0, 1.0);
        Vec3 p = curve.starts.get(first);
        Vec3 base = Vec3.atBottomCenterOf(curve.bePositions.get(first));
        Vec3 normal = curve.normals.get(first);
        // A RailX flexible block puts its graph endpoint half an axis from its bottom center.
        // Create's rising block starts half a block higher and uses vertical section cuts.
        if (flexibleEnd(curve, first)) {
            Section section = RailxCompat.flexibleSection(base, axis, normal, 0.5, surfaceHeight);
            return first ? section : new Section(section.center, section.side.scale(-1.0), section.heightAxis);
        }
        Vec3 upRef = normal.lengthSqr() >= 1e-12 ? normal.normalize() : UP;
        Vec3 sideRaw = upRef.cross(tangent);
        if (sideRaw.lengthSqr() < 1e-12) {
            sideRaw = UP.cross(tangent);
            if (sideRaw.lengthSqr() < 1e-12) {
                sideRaw = new Vec3(1.0, 0.0, 0.0);
            }
        }
        Vec3 side = sideRaw.normalize().scale(first ? 1.0 : -1.0);

        if (curve.smoothing != null && Math.abs(axis.y) > 1e-9 && Math.abs(normal.y - 1.0) < 1e-6) {
            // Create's TrackModel tilts a level block around its low end at Y=1/4.
            Vec3 uphill = axis.y > 0.0 ? tangent : tangent.scale(-1.0);
            Vec3 horizontalRaw = uphill.multiply(1.0, 0.0, 1.0);
            if (horizontalRaw.lengthSqr() >= 1e-12) {
                Vec3 horizontal = horizontalRaw.normalize();
                double span = Math.abs(horizontal.x * horizontal.z) > 0.25 ? Math.sqrt(2.0) : 1.0;
                Vec3 low = base.subtract(horizontal.scale(span / 2.0));
                Vec3 up = uphill.cross(UP.cross(uphill)).normalize();
                Vec3 rail = low.add(0.0, 0.25, 0.0).add(up.scale(surfaceHeight - 0.25));
                if (axis.y > 0.0) {
                    rail = rail.add(uphill.scale(span));
                }
                return new Section(rail, side, up);
            }
        }

        Vec3 offset = Math.abs(upRef.y - 1.0) < 1e-6
                ? new Vec3(0.0, surfaceHeight, 0.0)
                : upRef.scale(surfaceHeight - PIVOT).add(0.0, PIVOT, 0.0);
        return new Section(p.add(offset), side, upRef);
    }

    static boolean flexibleEnd(BezierConnection curve, boolean first) {
        Vec3 axis = curve.axes.get(first);
        Vec3 base = Vec3.atBottomCenterOf(curve.bePositions.get(first));
        return Math.abs(axis.lengthSqr() - 1.0) < 1e-5
                && base.add(axis.scale(0.5)).distanceToSqr(curve.starts.get(first)) < 1e-8
                && RailxCompat.isLoaded();
    }

    public static Section rotatedSection(
            Vec3 base, Vec3 tangent, Vec3 side, Vec3 normal, double along, double surfaceHeight) {
        return new Section(
                base.add(0.0, PIVOT, 0.0)
                        .add(tangent.scale(along))
                        .add(normal.scale(surfaceHeight - PIVOT)),
                side,
                normal);
    }

    /**
     * For a cubic the second derivative is linear, so its maximum norm is at an end.
     * The chord error on a uniform parameter interval h is at most max(|p''|) h² / 8.
     * The smooth endpoint correction is itself a cubic with zero endpoint tangents.
     */
    int segmentsForChordError(double tolerance) {
        Vec3 middle = control2.subtract(control1);
        Vec3 correction = endCorrection.subtract(startCorrection);
        Vec3 first = middle.subtract(control1.subtract(curve.starts.getFirst())).add(correction);
        Vec3 last = curve.starts.getSecond().subtract(control2).subtract(middle).subtract(correction);
        double curvature = 6.0 * Math.sqrt(Math.max(first.lengthSqr(), last.lengthSqr()));
        return (int) Math.ceil(Math.sqrt(curvature / (8.0 * tolerance)));
    }

    private Vec3 analyticTangent(double t) {
        Vec3 a = curve.starts.getFirst();
        Vec3 b = curve.starts.getSecond();
        double rem = 1.0 - t;
        Vec3 deriv = control1.subtract(a).scale(3.0 * rem * rem)
                .add(control2.subtract(control1).scale(6.0 * rem * t))
                .add(b.subtract(control2).scale(3.0 * t * t));
        return deriv.lengthSqr() >= 1e-12 ? deriv.normalize() : b.subtract(a).normalize();
    }

    private Section sectionAt(double t) {
        if (t <= 0.0) {
            return start;
        }
        if (t >= 1.0) {
            return end;
        }
        Vec3 a = curve.starts.getFirst();
        Vec3 b = curve.starts.getSecond();
        Vec3 u = a.lerp(control1, t);
        Vec3 v = control1.lerp(control2, t);
        Vec3 w = control2.lerp(b, t);
        Vec3 first = u.lerp(v, t);
        Vec3 second = v.lerp(w, t);
        Vec3 tangentRaw = second.subtract(first);
        Vec3 tangent = tangentRaw.lengthSqr() >= 1e-12 ? tangentRaw.normalize() : b.subtract(a).normalize();
        Vec3 normal = normalAt(t);
        Vec3 sideRaw = normal.cross(tangent);
        if (sideRaw.lengthSqr() < 1e-12) {
            sideRaw = UP.cross(tangent);
            if (sideRaw.lengthSqr() < 1e-12) {
                sideRaw = new Vec3(1.0, 0.0, 0.0);
            }
        }
        Vec3 side = sideRaw.normalize();
        // Transport the railhead offset along the curve, smoothly blending endpoint corrections.
        Vec3 offset = normal.scale(surfaceHeight - PIVOT).add(0.0, PIVOT, 0.0);
        double blend = t * t * (3.0 - 2.0 * t);
        Vec3 correction = startCorrection.lerp(endCorrection, blend);
        return new Section(first.lerp(second, t).add(offset).add(correction), side, normal);
    }

    private Vec3 normalAt(double t) {
        Vec3 normal = curve.getNormal(t);
        // Create's float slerp can return NaN for nearly parallel endpoint normals.
        // Keep the authored bank and project it onto the actual curve cross-section.
        if (!Double.isFinite(normal.lengthSqr())) {
            Vec3 face = curve.normals.getFirst().lerp(curve.normals.getSecond(), t);
            Vec3 tangent = analyticTangent(t);
            normal = tangent.cross(face.cross(tangent));
        }
        return normal.lengthSqr() >= 1e-12 ? normal.normalize() : UP;
    }

    private Vec3 residual(Section section, Vec3 base, double t) {
        Vec3 normal = normalAt(t);
        return section.center
                .subtract(base)
                .subtract(normal.scale(surfaceHeight - PIVOT))
                .add(0.0, -PIVOT, 0.0);
    }
}
