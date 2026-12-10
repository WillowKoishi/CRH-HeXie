package willow.train.hexie.compat.aeronautics.bogey;

import org.joml.Matrix4fc;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.running.bogey.BogeyTuning;

/** Thread-local suspension pose scope shared between SimuRail renderer/visual mixins and Create bogey renderers. */
public final class BogeySuspensionPose {
    public static final float MODEL_ORIGIN_Y = (float) (-1.5 - 1.0 / 128.0 + BogeyTuning.RAIL_HEIGHT_INCREASE);
    private static final ThreadLocal<Matrix4fc> CURRENT = new ThreadLocal<>();

    private BogeySuspensionPose() {}

    public static Scope push(Matrix4fc bodyInBogey) {
        Matrix4fc previous = CURRENT.get();
        CURRENT.set(bodyInBogey);
        return new Scope(previous);
    }

    public static Mat4 currentAsMat4() {
        Matrix4fc m = CURRENT.get();
        if (m == null) return Mat4.IDENTITY;
        return new Mat4(new double[] {
                m.m00(), m.m01(), m.m02(), m.m03(),
                m.m10(), m.m11(), m.m12(), m.m13(),
                m.m20(), m.m21(), m.m22(), m.m23(),
                m.m30(), m.m31(), m.m32(), m.m33()
        });
    }

    public static final class Scope implements AutoCloseable {
        private final Matrix4fc previous;
        private Scope(Matrix4fc previous) { this.previous = previous; }
        @Override public void close() {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }
}
