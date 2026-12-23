package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.custom.client.BlockEditorCamera;

/** Apply block editor cameras after vanilla has positioned the player camera. */
@Mixin(Camera.class)
public abstract class MixinWorkbenchCamera {
    @Shadow protected abstract void setPosition(double x, double y, double z);
    @Shadow protected abstract void setRotation(float yRot, float xRot);
    @Shadow private boolean detached;
    @Shadow private float xRot;
    @Shadow private float yRot;
    @Shadow private float roll;

    @Unique
    private final double[] hexie$camScratch = new double[6];

    @Inject(method = "setup", at = @At("TAIL"))
    private void hexie$applyWorkbenchOrbitCamera(BlockGetter level, Entity entity, boolean thirdPerson,
                                                 boolean mirrored, float partialTick, CallbackInfo ci) {
        BlockPos anchor = BlockEditorCamera.override(Minecraft.getInstance().screen, hexie$camScratch);
        if (anchor == null) return;
        Vec3 position = new Vec3(hexie$camScratch[0], hexie$camScratch[1], hexie$camScratch[2]);
        float yaw = (float) hexie$camScratch[3];
        float pitch = (float) hexie$camScratch[4];
        detached = true;
        var frame = SableCompatHooks.render(entity.level(), anchor, partialTick);
        if (frame == SableCompatHooks.WORLD_FRAME) {
            setRotation(yaw, pitch);
        } else {
            // The orbit belongs to the edited block, independently of the player's mount.
            // Set the final axes once so a rider rotation cannot be applied a second time.
            position = frame.toWorld(position);
            Camera camera = (Camera) (Object) this;
            var rotation = BlockEditorCamera.rotation(frame.poseAt(anchor), camera.rotation())
                    .rotateYXZ((float) Math.toRadians(180f - yaw), (float) Math.toRadians(-pitch), 0);
            Vector3f angles = rotation.getEulerAnglesYXZ(camera.getUpVector());
            xRot = -(float) Math.toDegrees(angles.x);
            yRot = 180f - (float) Math.toDegrees(angles.y);
            roll = -(float) Math.toDegrees(angles.z);
            camera.getLookVector().set(0, 0, -1).rotate(rotation);
            camera.getUpVector().set(0, 1, 0).rotate(rotation);
            camera.getLeftVector().set(-1, 0, 0).rotate(rotation);
        }
        setPosition(position.x, position.y, position.z);
    }
}
