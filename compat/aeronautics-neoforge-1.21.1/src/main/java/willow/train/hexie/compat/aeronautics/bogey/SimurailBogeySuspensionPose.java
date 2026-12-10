package willow.train.hexie.compat.aeronautics.bogey;

import org.joml.Matrix4f;
import org.joml.Quaternionfc;
import org.joml.Vector3fc;
import willow.train.hexie.running.bogey.BogeyTuning;

/** Computes the relative carriage-body pose in bogey space for SimuRail physics bogeys. */
public final class SimurailBogeySuspensionPose {
    private static final float MODEL_Y = (float) (-1.5 - 1.0 / 128.0 + BogeyTuning.RAIL_HEIGHT_INCREASE);
    private static final float HALF_PI = (float) (Math.PI / 2.0);

    private SimurailBogeySuspensionPose() {}

    public interface Access {
        Matrix4f hexie$suspensionPose(float partialTick);
    }

    public static Matrix4f relative(Object bogey, float partialTick) {
        return bogey instanceof Access access ? access.hexie$suspensionPose(partialTick) : new Matrix4f();
    }

    public static Matrix4f relative(Vector3fc offset, Quaternionfc rotation, Quaternionfc restRotation, float axleOffset) {
        Matrix4f moving = new Matrix4f().translation(offset).rotate(rotation)
                .translate(0, axleOffset, 0)
                .rotateY(HALF_PI).translate(0, MODEL_Y, 0);
        Matrix4f fixed = new Matrix4f().rotation(restRotation)
                .rotateY(HALF_PI).translate(0, MODEL_Y, 0);
        return moving.invert().mul(fixed);
    }
}
