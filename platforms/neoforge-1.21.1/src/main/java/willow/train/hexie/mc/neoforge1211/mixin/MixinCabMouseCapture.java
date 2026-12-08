package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabClientController;

/**
 * Suppresses vanilla player camera turning while {@code :core} {@code CabCaptureController}
 * has pointer mode or a 3D handle drag active, zeroing {@code accumulatedDX/DY} so releasing
 * pointer mode or finishing a handle drag never causes a camera jump.
 */
@Mixin(MouseHandler.class)
public abstract class MixinCabMouseCapture {
    @Shadow private double accumulatedDX;
    @Shadow private double accumulatedDY;

    @Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
    private void hexie$suppressCameraTurnInCabPointerMode(double movementTime, CallbackInfo ci) {
        if (NeoForgeCabClientController.shouldSuppressCameraTurn()) {
            this.accumulatedDX = 0.0;
            this.accumulatedDY = 0.0;
            ci.cancel();
        }
    }
}
