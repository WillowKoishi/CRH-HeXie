package dev.hexie.renderer.neoforge.mixin;

import dev.hexie.renderer.mc.ForwardLight;
import dev.hexie.renderer.neoforge.VanillaForwardPrograms;
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Binds HeXie {@link ForwardLight} uniforms onto patched Vanilla terrain, BlockEntity, and Entity
 * {@link ShaderInstance}s during active world rendering, and keeps them cleanly disabled in GUI/Iris.
 */
@Mixin(value = ShaderInstance.class, remap = false)
abstract class MixinVanillaShaderBind {
    @Shadow public abstract String getName();
    @Shadow public abstract int getId();

    @Unique private int hexie$patchedState; // 0 = unchecked, 1 = patched, -1 = not patched
    @Unique private long hexie$sanitizedGen;

    @Inject(method = "apply()V", at = @At("TAIL"))
    private void hexie$bindForwardLightOnApply(CallbackInfo ci) {
        int state = this.hexie$patchedState;
        if (state == 0) {
            state = VanillaForwardPrograms.isPatchedShaderName(this.getName()) ? 1 : -1;
            this.hexie$patchedState = state;
        }
        if (state != 1) return;
        if (!ForwardLight.isActive() && !ForwardLight.isWorldPassActive()) {
            long gen = ForwardLight.inactiveSanitizeGeneration();
            if (this.hexie$sanitizedGen == gen) return;
            ForwardLight.bindForVanillaShader(this.getId());
            this.hexie$sanitizedGen = gen;
            return;
        }
        ForwardLight.bindForVanillaShader(this.getId());
    }
}
