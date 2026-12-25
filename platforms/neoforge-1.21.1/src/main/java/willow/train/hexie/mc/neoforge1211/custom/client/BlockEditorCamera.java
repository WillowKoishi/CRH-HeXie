package willow.train.hexie.mc.neoforge1211.custom.client;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.render.RenderPose;

/** Block editors work in block coordinates even when their host is moving. */
public final class BlockEditorCamera {
    private BlockEditorCamera() {}

    public static BlockPos override(Screen screen, double[] camera) {
        if (screen instanceof ModelWorkbenchScreen workbench && ModelWorkbenchScreen.fillCameraOverride(camera)) {
            return workbench.anchorPos();
        }
        if (!(screen instanceof StickerEditorScreen)) return null;
        var state = StickerClientController.toolState();
        var entry = state.editingEntry();
        if (entry == null || !state.isFreeCamActive()) return null;
        var pos = state.camPos();
        camera[0] = pos.x();
        camera[1] = pos.y();
        camera[2] = pos.z();
        camera[3] = state.camYaw();
        camera[4] = state.camPitch();
        return NeoForgeLevelBlockSpace.toBlockPos(entry.anchorCell());
    }

    /** Convert camera-relative vectors only. Keep the camera origin out of the float matrix. */
    public static Vec3 capture(Camera camera, BlockPos anchor, Vec3 eye, Matrix4f modelView, float[] out,
                               Quaternionf localRotation) {
        var frame = SableCompatHooks.render(Minecraft.getInstance().level, anchor, camera.getPartialTickTime());
        if (frame == SableCompatHooks.WORLD_FRAME) {
            if (localRotation != null) localRotation.set(camera.rotation());
            modelView.get(out);
            return eye;
        }
        var pose = frame.poseAt(anchor);
        var scale = pose.scale();
        var rotation = rotation(pose, new Quaternionf());
        new Matrix4f(modelView).rotate(rotation)
                .scale((float) scale.x(), (float) scale.y(), (float) scale.z()).get(out);
        if (localRotation != null) rotation.conjugate().mul(camera.rotation(), localRotation);
        return frame.toStorage(eye);
    }

    public static Quaternionf rotation(RenderPose pose, Quaternionf out) {
        var q = pose.rotation();
        return out.set((float) q.x(), (float) q.y(), (float) q.z(), (float) q.w());
    }
}
