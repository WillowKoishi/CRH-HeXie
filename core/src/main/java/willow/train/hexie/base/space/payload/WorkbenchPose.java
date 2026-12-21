package willow.train.hexie.base.space.payload;

import java.util.List;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;

/** Common coordinates for the editor and the saved block. Angles are in degrees, applied X, Y, Z. */
public interface WorkbenchPose {
    float posX();
    float posY();
    float posZ();
    float rotX();
    float rotY();
    float rotZ();

    interface Root extends WorkbenchPose {
        float pivotX();
        float pivotY();
        float pivotZ();
        float scaleX();
        float scaleY();
        float scaleZ();
    }

    interface Frame extends WorkbenchPose {
        float time();
    }

    interface FrameFactory<F extends Frame> {
        F make(float time, float x, float y, float z, float rx, float ry, float rz);
    }

    record Placement(float x, float y, float z, float rx, float ry, float rz, float sx, float sy, float sz) {}

    /** The model origin moves about the block centre, but the local pivot stays in the model. */
    static Placement rotateRoot(Root root, int steps) {
        Vec at = PayloadUtil.rotateVecHorizontalCW(new Vec(root.posX() + root.pivotX(),
                root.posY() + root.pivotY(), root.posZ() + root.pivotZ()), steps);
        float[] r = PayloadUtil.leftRotateZyxEulerCW(root.rotX(), root.rotY(), root.rotZ(), steps);
        return new Placement(clean((float) at.x() - root.pivotX()), clean((float) at.y() - root.pivotY()),
                clean((float) at.z() - root.pivotZ()), clean(r[0]), r[1], r[2],
                root.scaleX(), root.scaleY(), root.scaleZ());
    }

    static Placement mirrorRoot(Root root, boolean mirrorX) {
        float sx = mirrorX ? -1 : 1;
        float sz = -sx;
        return new Placement(clean(sx * (root.posX() + root.pivotX()) - root.pivotX()),
                clean((root.posY() + root.pivotY()) - root.pivotY()),
                clean(sz * (root.posZ() + root.pivotZ()) - root.pivotZ()),
                clean(sz * root.rotX()), clean(-root.rotY()), clean(sx * root.rotZ()),
                clean(sx * root.scaleX()), clean(root.scaleY()), clean(sz * root.scaleZ()));
    }

    static <F extends Frame> F rotateFrame(F frame, int steps, FrameFactory<F> make) {
        int turns = CellPayload.normalizeQuarterTurns(steps);
        if (turns == 0) return frame;
        Vec pos = PayloadUtil.rotateVecHorizontalCW(new Vec(frame.posX(), frame.posY(), frame.posZ()), turns);
        float[] r = PayloadUtil.conjugateZyxEulerCW(frame.rotX(), frame.rotY(), frame.rotZ(), turns);
        return make.make(frame.time(), clean((float) pos.x()), clean((float) pos.y()), clean((float) pos.z()),
                r[0], r[1], r[2]);
    }

    static <F extends Frame> F mirrorFrame(F f, boolean mirrorX, FrameFactory<F> make) {
        float sx = mirrorX ? -1 : 1;
        float sz = -sx;
        return make.make(f.time(), clean(sx * f.posX()), clean(f.posY()), clean(sz * f.posZ()),
                clean(sz * f.rotX()), clean(-f.rotY()), clean(sx * f.rotZ()));
    }

    static <F extends Frame> F sample(List<F> frames, float progress, FrameFactory<F> make) {
        if (frames == null || frames.isEmpty()) return make.make(0, 0, 0, 0, 0, 0, 0);
        float t = PayloadUtil.clampFinite(progress, 0, 1, 0);
        F prev = frames.get(0);
        if (t <= prev.time()) return prev;
        F last = frames.get(frames.size() - 1);
        if (t >= last.time()) return last;
        for (int i = 1; i < frames.size(); i++) {
            F next = frames.get(i);
            if (t <= next.time()) {
                float span = next.time() - prev.time();
                float u = span <= 1e-6f ? 1f : Math.max(0f, Math.min(1f, (t - prev.time()) / span));
                float s = u * u * (3f - 2f * u);
                return make.make(t,
                        prev.posX() + (next.posX() - prev.posX()) * s,
                        prev.posY() + (next.posY() - prev.posY()) * s,
                        prev.posZ() + (next.posZ() - prev.posZ()) * s,
                        prev.rotX() + (next.rotX() - prev.rotX()) * s,
                        prev.rotY() + (next.rotY() - prev.rotY()) * s,
                        prev.rotZ() + (next.rotZ() - prev.rotZ()) * s);
            }
            prev = next;
        }
        return last;
    }

    static Mat4 doorAnimation(Root door, Frame frame) {
        float x = door.pivotX() + door.posX();
        float y = door.pivotY() + door.posY();
        float z = door.pivotZ() + door.posZ();
        Mat4 m = Mat4.translation(frame.posX() + x, frame.posY() + y, frame.posZ() + z);
        if (frame.rotZ() != 0f) m = m.mul(Mat4.rotationZ(Math.toRadians(frame.rotZ())));
        if (frame.rotY() != 0f) m = m.mul(Mat4.rotationY(Math.toRadians(frame.rotY())));
        if (frame.rotX() != 0f) m = m.mul(Mat4.rotationX(Math.toRadians(frame.rotX())));
        if (x != 0f || y != 0f || z != 0f) m = m.mul(Mat4.translation(-x, -y, -z));
        return m;
    }

    private static float clean(float v) {
        return v == 0.0f ? 0.0f : v;
    }
}
