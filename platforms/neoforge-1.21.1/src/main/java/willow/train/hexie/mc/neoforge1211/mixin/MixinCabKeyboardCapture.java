package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickClientHooks;

/**
 * Intercepts keyboard input at {@link KeyboardHandler#keyPress} HEAD (1:1 port of
 * {@code MixinDrivingConsoleKeyboard}), routing through {@link NeoForgeRayPickClientHooks#interceptKeyPress}
 * into {@code :core} {@code CabCaptureController} / Z0 {@code CaptureSession} for declared cab bindings,
 * pointed {@code 'E'} capture entry, and clean release of captured keys before vanilla {@code KeyMapping} runs.
 */
@Mixin(KeyboardHandler.class)
public abstract class MixinCabKeyboardCapture {
    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void hexie$interceptCabKeyboard(long window, int key, int scanCode, int action, int modifiers, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getWindow() != null && window == mc.getWindow().getWindow()
                && NeoForgeRayPickClientHooks.interceptKeyPress(key, scanCode, action)) {
            ci.cancel();
        }
    }
}
