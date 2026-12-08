package willow.train.hexie.mc.neoforge1211.consist.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import willow.train.hexie.consist.hunting.HuntingFrame;

/**
 * Pure math helper for third-person player rendering on moving/swaying carriages ("摇摇车").
 * Visual attachment only: vanilla still owns player movement, world yaw, and head animation.
 */
public final class CarriagePlayerRenderPose {
    private CarriagePlayerRenderPose() {}

    public static void withPosition(PoseStack stack, Vec3 offset, Runnable render) {
        if (offset == null || offset.equals(Vec3.ZERO)) {
            render.run();
            return;
        }
        stack.pushPose();
        try {
            stack.translate(offset.x, offset.y, offset.z);
            render.run();
        } finally {
            // RenderPlayerEvent.Pre can cancel rendering without emitting its Post event.
            stack.popPose();
        }
    }

    /**
     * Composes a carriage's base orientation with a {@link HuntingFrame} body rotation (YXZ) into
     * its full world presentation quaternion.
     */
    public static Quaternionf presentationRotation(Quaternionfc baseRotation, HuntingFrame hunting) {
        Quaternionf result = new Quaternionf(baseRotation);
        if (hunting != null && !hunting.body().isZero()) {
            HuntingFrame.Pose body = hunting.body();
            result.rotateY((float) body.yaw())
                    .rotateX((float) body.pitch())
                    .rotateZ((float) body.roll());
        }
        return result.normalize();
    }

    /**
     * Strips the carriage's horizontal heading so player world yaw is never double-applied while
     * aligning the entire player model's up axis with the full, unattenuated carriage presentation pose.
     */
    public static Quaternionf modelRotation(Quaternionfc presentation) {
        Vector3f forward = presentation.transform(new Vector3f(0.0f, 0.0f, 1.0f));
        float heading;
        if (forward.x * forward.x + forward.z * forward.z > 1e-12f) {
            heading = (float) Math.atan2(forward.x, forward.z);
        } else {
            Vector3f right = presentation.transform(new Vector3f(1.0f, 0.0f, 0.0f));
            heading = (float) Math.atan2(-right.z, right.x);
        }
        return new Quaternionf(presentation).rotateY(-heading);
    }

    /**
     * Tilts the player model to match the carriage floor and rotates the vanilla crouch/render offset
     * into the carriage's tilted axes so the player's feet stay planted on the floor.
     */
    public static void rotateModel(PoseStack stack, Quaternionfc presentation, Vec3 rendererOffset, float scale) {
        if (presentation == null || !Float.isFinite(scale) || Math.abs(scale) < 1e-6f) {
            return;
        }
        Quaternionf rotation = modelRotation(presentation);
        if (rendererOffset != null && !rendererOffset.equals(Vec3.ZERO)) {
            Vector3f rotated = rotation.transform(new Vector3f(
                    (float) rendererOffset.x,
                    (float) rendererOffset.y,
                    (float) rendererOffset.z));
            stack.translate(
                    (rotated.x - rendererOffset.x) / scale,
                    (rotated.y - rendererOffset.y) / scale,
                    (rotated.z - rendererOffset.z) / scale);
        }
        stack.mulPose(rotation);
    }
}
