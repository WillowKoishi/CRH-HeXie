package willow.train.hexie.ui.events.sync;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;

/** Visual attachment only: vanilla still owns player movement, world yaw and head animation. */
final class CarriagePlayerRenderPose {
    private CarriagePlayerRenderPose() {}

    static void withPosition(PoseStack stack, Vec3 offset, Runnable render) {
        stack.pushPose();
        try {
            stack.translate(offset.x, offset.y, offset.z);
            render.run();
        } finally {
            // RenderPlayerEvent.Pre can cancel rendering without emitting its Post event.
            stack.popPose();
        }
    }

    static Quaternionf modelRotation(Quaternionfc presentation) {
        var forward = presentation.transform(new Vector3f(0, 0, 1));
        float heading;
        if (forward.x * forward.x + forward.z * forward.z > 1e-12f) {
            heading = (float) Math.atan2(forward.x, forward.z);
        } else {
            var right = presentation.transform(new Vector3f(1, 0, 0));
            heading = (float) Math.atan2(-right.z, right.x);
        }
        // Player world yaw already includes carriage turns. Retain it once, while
        // aligning the whole model's up axis with the full, unattenuated body pose.
        return new Quaternionf(presentation).rotateY(-heading);
    }

    static void rotateModel(PoseStack stack, Quaternionfc presentation, Vec3 rendererOffset, float scale) {
        var rotation = modelRotation(presentation);
        // The dispatcher has already added the crouching/render offset in world axes.
        // Rotate that offset with the body so the attachment point stays on the floor.
        var offset = rotation.transform(new Vector3f((float) rendererOffset.x, (float) rendererOffset.y,
                (float) rendererOffset.z));
        stack.translate((offset.x - rendererOffset.x) / scale, (offset.y - rendererOffset.y) / scale,
                (offset.z - rendererOffset.z) / scale);
        stack.mulPose(rotation);
    }
}
