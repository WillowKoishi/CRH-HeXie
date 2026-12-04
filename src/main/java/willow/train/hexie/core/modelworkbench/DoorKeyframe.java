package willow.train.hexie.core.modelworkbench;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;

/**
 * Keyframe defining relative position offset (blocks) and Euler rotation (degrees around pivot)
 * for a moving DOOR top-level group at normalized progress {@code time} in [0.0, 1.0].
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
        var copy = new ArrayList<>(frames);
        copy.sort(Comparator.comparingDouble(DoorKeyframe::time));
        return List.copyOf(copy);
    }

    /** Evaluates smooth piecewise-linear (with smoothstep easing per segment) pose at progress t in [0, 1]. */
    public static DoorKeyframe sample(List<DoorKeyframe> keyframes, float progress) {
        if (keyframes == null || keyframes.isEmpty()) {
            return new DoorKeyframe(0f, 0f, 0f, 0f, 0f, 0f, 0f);
        }
        float t = clamp01(progress);
        if (keyframes.size() == 1) return keyframes.getFirst();

        DoorKeyframe prev = keyframes.getFirst();
        if (t <= prev.time) return prev;
        DoorKeyframe last = keyframes.getLast();
        if (t >= last.time) return last;

        for (int i = 1; i < keyframes.size(); i++) {
            DoorKeyframe next = keyframes.get(i);
            if (t <= next.time) {
                float span = next.time - prev.time;
                float u = span <= 1e-6f ? 1f : clamp01((t - prev.time) / span);
                // Smoothstep inside each segment for crisp, natural mechanical door acceleration/deceleration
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

    public CompoundTag writeNbt() {
        CompoundTag tag = new CompoundTag();
        tag.putFloat("t", time);
        tag.putFloat("px", posX);
        tag.putFloat("py", posY);
        tag.putFloat("pz", posZ);
        tag.putFloat("rx", rotX);
        tag.putFloat("ry", rotY);
        tag.putFloat("rz", rotZ);
        return tag;
    }

    public static DoorKeyframe readNbt(CompoundTag tag) {
        if (tag == null) return new DoorKeyframe(0f, 0f, 0f, 0f, 0f, 0f, 0f);
        return new DoorKeyframe(
                tag.getFloat("t"),
                tag.getFloat("px"),
                tag.getFloat("py"),
                tag.getFloat("pz"),
                tag.getFloat("rx"),
                tag.getFloat("ry"),
                tag.getFloat("rz"));
    }

    public void writeBuf(FriendlyByteBuf buf) {
        buf.writeFloat(time);
        buf.writeFloat(posX);
        buf.writeFloat(posY);
        buf.writeFloat(posZ);
        buf.writeFloat(rotX);
        buf.writeFloat(rotY);
        buf.writeFloat(rotZ);
    }

    public static DoorKeyframe readBuf(FriendlyByteBuf buf) {
        return new DoorKeyframe(
                buf.readFloat(),
                buf.readFloat(), buf.readFloat(), buf.readFloat(),
                buf.readFloat(), buf.readFloat(), buf.readFloat());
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

    private static float lerp(float a, float b, float s) {
        return a + (b - a) * s;
    }

    private static float clamp01(float v) {
        if (!Float.isFinite(v)) return 0f;
        return Math.max(0f, Math.min(1f, v));
    }

    private static float clampOffset(float v) {
        if (!Float.isFinite(v)) return 0f;
        return Math.max(-MAX_OFFSET, Math.min(MAX_OFFSET, v));
    }

    private static float clampAngle(float v) {
        if (!Float.isFinite(v)) return 0f;
        return Math.max(-720f, Math.min(720f, v));
    }
}
