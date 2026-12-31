package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.base.TextInputScreen;
import willow.train.hexie.mc.neoforge1211.consist.CarriageCamera;
import willow.train.hexie.mc.neoforge1211.consist.WindowLeanCamera;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickClientHooks;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabClientController;

/**
 * Routes local player mouse turns through {@link TextInputScreen#consumePostCloseCameraGuard},
 * cab handle-drag / pointer-mode suppression, and 3-axis carriage-local {@link CarriageCamera#turn}.
 */
@Mixin(Entity.class)
public abstract class MixinDrivingConsoleLook {
    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void hexie$cabRelativeLook(double horizontal, double vertical, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (!self.level().isClientSide) return;
        if (self == Minecraft.getInstance().player) {
            if (TextInputScreen.consumePostCloseCameraGuard(horizontal, vertical)) {
                ci.cancel();
                return;
            }
            if (NeoForgeCabClientController.shouldSuppressCameraTurn()
                    || WindowLeanCamera.turn(horizontal, vertical)
                    || NeoForgeRayPickClientHooks.attachmentLook(horizontal, vertical)) {
                ci.cancel();
                return;
            }
        }
        if (CarriageCamera.turn(self, horizontal, vertical)) {
            ci.cancel();
        }
    }
}
