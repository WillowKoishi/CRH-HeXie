package willow.train.hexie.compat.create.client;

import com.simibubi.create.content.trains.track.BezierConnection;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;

/** Cross-section frames of the rail head along a Create {@link BezierConnection}. */
public final class TrackRailSurface {
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final double PIVOT = 2 / 16d;
    public static final double HALF_GAUGE = 12.075 / 16;

    public record Section(Vec3 center, Vec3 side, Vec3 heightAxis) {}

    private final Section start;
    private final Section end;
    private final double[] parameters;
    private final Section[] sections;
    private final Vec3 control1;
    private final Vec3 control2;
    private final Vec3 startCorrection;
    private final Vec3 endCorrection;
    private final double surfaceHeight;

    public TrackRailSurface(BezierConnection curve) {
        surfaceHeight = CreateTrackRegistries.surfaceHeight(curve.getMaterial());
        start = endpoint(curve, true, surfaceHeight);
        end = endpoint(curve, false, surfaceHeight);
        startCorrection = residual(curve, start, curve.starts.getFirst(), true);
        endCorrection = residual(curve, end, curve.starts.getSecond(), false);
        double handle = curve.getHandleLength();
        control1 = curve.starts.getFirst().add(curve.axes.getFirst().normalize().scale(handle));
        control2 = curve.starts.getSecond().add(curve.axes.getSecond().normalize().scale(handle));
        int count = Math.max(1, curve.getSegmentCount());
        parameters = new double[count + 1];
        sections = new Section[count + 1];
        boolean monotone = true;
        parameters[count] = 1;
        for (int i = 1; i < count; i++) {
            parameters[i] = curve.getSegmentT(i);
            monotone &= parameters[i] > parameters[i - 1] && parameters[i] < 1;
        }
        for (int i = 0; i <= count; i++) {
            if (!monotone) {
                parameters[i] = (double) i / count;
            }
            sections[i] = sectionAt(curve, parameters[i]);
        }
    }

    public Section section(int i) {
        return sections[i];
    }

    private static Section endpoint(BezierConnection curve, boolean first, double surfaceHeight) {
        Vec3 axis = curve.axes.get(first);
        Vec3 tangent = axis.normalize();
        Vec3 p = curve.starts.get(first);
        Vec3 base = Vec3.atBottomCenterOf(curve.bePositions.get(first));
        Vec3 normal = curve.normals.get(first);
        Vec3 side = UP.cross(tangent).normalize().scale(first ? 1 : -1);
        if (curve.smoothing != null && axis.y != 0 && normal.y == 1) {
            Vec3 uphill = axis.y > 0 ? tangent : tangent.scale(-1);
            Vec3 horizontal = uphill.multiply(1, 0, 1).normalize();
            double span = Math.abs(horizontal.x * horizontal.z) > 0.25 ? Math.sqrt(2) : 1;
            Vec3 low = base.subtract(horizontal.scale(span / 2));
            Vec3 up = uphill.cross(UP.cross(uphill)).normalize();
            Vec3 rail = low.add(0, 0.25, 0).add(up.scale(surfaceHeight - 0.25));
            if (axis.y > 0) {
                rail = rail.add(uphill.scale(span));
            }
            return new Section(rail, side, up);
        }
        return new Section(p.add(0, surfaceHeight, 0), side, UP);
    }

    private Section sectionAt(BezierConnection curve, double t) {
        if (t == 0) {
            return start;
        }
        if (t == 1) {
            return end;
        }
        Vec3 a = curve.starts.getFirst();
        Vec3 b = curve.starts.getSecond();
        Vec3 u = a.lerp(control1, t);
        Vec3 v = control1.lerp(control2, t);
        Vec3 w = control2.lerp(b, t);
        Vec3 first = u.lerp(v, t);
        Vec3 second = v.lerp(w, t);
        Vec3 tangent = second.subtract(first).normalize();
        Vec3 normal = curve.getNormal(t);
        Vec3 side = normal.cross(tangent).normalize();
        Vec3 offset = normal.scale(surfaceHeight - PIVOT).add(0, PIVOT, 0);
        double blend = t * t * (3 - 2 * t);
        Vec3 correction = startCorrection.lerp(endCorrection, blend);
        return new Section(first.lerp(second, t).add(offset).add(correction), side, normal);
    }

    private Vec3 residual(BezierConnection curve, Section section, Vec3 base, boolean first) {
        return section.center.subtract(base)
                .subtract(curve.getNormal(first ? 0 : 1).scale(surfaceHeight - PIVOT))
                .add(0, -PIVOT, 0);
    }
}
