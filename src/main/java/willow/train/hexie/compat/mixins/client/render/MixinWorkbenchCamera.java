package willow.train.hexie.compat.mixins.client.render;

import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.bridge.HexieBridges;

/**
 * Overrides the Minecraft camera position & angles when the Model Workbench ("忘了") 3D orbit editor is open,
 * providing a smooth modeling-software viewport centered directly on the placed block in the live world.
 */
@Mixin(Camera.class)
public abstract class MixinWorkbenchCamera {
    @Shadow protected abstract void setPosition(double x, double y, double z);
    @Shadow protected abstract void setRotation(float yRot, float xRot);
    @Shadow private boolean detached;

    @Unique
    private final double[] hexie$camScratch = new double[6];

    @Inject(method = "setup", at = @At("TAIL"))
    private void hexie$applyWorkbenchOrbitCamera(BlockGetter level, Entity entity, boolean thirdPerson,
                                                 boolean mirrored, float partialTick, CallbackInfo ci) {
        var client = HexieBridges.Client.modelWorkbenchClient();
        if (client != null && client.fillCameraOverride(hexie$camScratch)) {
            this.detached = true;
            this.setRotation((float) hexie$camScratch[3], (float) hexie$camScratch[4]);
            this.setPosition(hexie$camScratch[0], hexie$camScratch[1], hexie$camScratch[2]);
        }
    }
}
