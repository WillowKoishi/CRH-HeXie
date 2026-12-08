package willow.train.hexie.animation.part;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.RenderPose;

/**
 * Pure-Java verbatim port of legacy {@code DoorKeyframe} for Model Workbench moving DOOR groups.
 * Smoothstep easing {@code s = u^2 (3 - 2u)} inside each keyframe segment, offsets clamped to {@code [-16, 16]},
 * angles clamped to {@code [-720, 720]} degrees.
 */
public record DoorKeyframe(
        float time,
        float posX,
        float posY,
        float posZ,
        float rotX,
        float rotY,
        float rotZ
) {
    public static final float MAX_OFFSET = 16.0f;
    public static final float MAX_ANGLE_DEG = 720.0f;

    public DoorKeyframe {
        time = clamp01(time);
        posX = clampOffset(posX);
        posY = clampOffset(posY);
        posZ = clampOffset(posZ);
        rotX = clampAngle(rotX);
        rotY = clampAngle(rotY);
        rotZ = clampAngle(rotZ);
    }

    public static List<DoorKeyframe> defaultDoorKeyframes() {
        return List.of(
                new DoorKeyframe(0.0f, 0f, 0f, 0f, 0f, 0f, 0f),
                new DoorKeyframe(1.0f, 0.85f, 0f, 0f, 0f, 0f, 0f)
        );
    }

    public DoorKeyframe withTime(float t) {
        return new DoorKeyframe(t, posX, posY, posZ, rotX, rotY, rotZ);
    }

    public DoorKeyframe withPos(float x, float y, float z) {
        return new DoorKeyframe(time, x, y, z, rotX, rotY, rotZ);
    }

    public DoorKeyframe withRot(float rx, float ry, float rz) {
        return new DoorKeyframe(time, posX, posY, posZ, rx, ry, rz);
    }

    public static List<DoorKeyframe> sorted(List<DoorKeyframe> frames) {
        if (frames == null || frames.isEmpty()) return defaultDoorKeyframes();
        List<DoorKeyframe> copy = new ArrayList<>(frames);
        copy.sort(Comparator.comparingDouble(DoorKeyframe::time));
        return List.copyOf(copy);
    }

    /** Evaluates smoothstep-interpolated keyframe pose at normalized progress {@code progress} in [0, 1]. */
    public static DoorKeyframe sample(List<DoorKeyframe> keyframes, float progress) {
        if (keyframes == null || keyframes.isEmpty()) {
            return new DoorKeyframe(0f, 0f, 0f, 0f, 0f, 0f, 0f);
        }
        float t = clamp01(progress);
        if (keyframes.size() == 1) return keyframes.get(0);

        DoorKeyframe prev = keyframes.get(0);
        if (t <= prev.time) return prev;
        DoorKeyframe last = keyframes.get(keyframes.size() - 1);
        if (t >= last.time) return last;

        for (int i = 1; i < keyframes.size(); i++) {
            DoorKeyframe next = keyframes.get(i);
            if (t <= next.time) {
                float span = next.time - prev.time;
                float u = span <= 1e-6f ? 1f : clamp01((t - prev.time) / span);
                float s = u * u * (3f - 2f * u);
                return new DoorKeyframe(
                        t,
                        lerp(prev.posX, next.posX, s),
                        lerp(prev.posY, next.posY, s),
                        lerp(prev.posZ, next.posZ, s),
                        lerp(prev.rotX, next.rotX, s),
                        lerp(prev.rotY, next.rotY, s),
                        lerp(prev.rotZ, next.rotZ, s));
            }
            prev = next;
        }
        return last;
    }

    /** Converts this sampled keyframe around an authored pivot into a local transform matrix. */
    public Mat4 toMat4(Vec pivot) {
        Vec p = pivot == null ? new Vec(0.0, 0.0, 0.0) : pivot;
        return Mat4.translation(posX, posY, posZ)
                .mul(Mat4.translation(p))
                .mul(Mat4.rotationZ(Math.toRadians(rotZ)))
                .mul(Mat4.rotationY(Math.toRadians(rotY)))
                .mul(Mat4.rotationX(Math.toRadians(rotX)))
                .mul(Mat4.translation(-p.x(), -p.y(), -p.z()));
    }

    public RenderPose toRenderPose(Vec pivot) {
        return RenderPose.fromMat4(toMat4(pivot));
    }

    public long signature() {
        long h = 17L;
        h = h * 31L + Float.floatToIntBits(time);
        h = h * 31L + Float.floatToIntBits(posX);
        h = h * 31L + Float.floatToIntBits(posY);
        h = h * 31L + Float.floatToIntBits(posZ);
        h = h * 31L + Float.floatToIntBits(rotX);
        h = h * 31L + Float.floatToIntBits(rotY);
        h = h * 31L + Float.floatToIntBits(rotZ);
        return h;
    }

    private static float lerp(float a, float b, float s) { return a + (b - a) * s; }
    private static float clamp01(float v) { return Float.isFinite(v) ? Math.max(0f, Math.min(1f, v)) : 0f; }
    private static float clampOffset(float v) { return Float.isFinite(v) ? Math.max(-MAX_OFFSET, Math.min(MAX_OFFSET, v)) : 0f; }
    private static float clampAngle(float v) { return Float.isFinite(v) ? Math.max(-MAX_ANGLE_DEG, Math.min(MAX_ANGLE_DEG, v)) : 0f; }
}
