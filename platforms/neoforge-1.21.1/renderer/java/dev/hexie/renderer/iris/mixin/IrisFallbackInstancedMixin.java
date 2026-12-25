package dev.hexie.renderer.iris.mixin;

import dev.hexie.renderer.iris.IrisInstancedPatcher;
import dev.hexie.renderer.iris.IrisInstancing;
import net.irisshaders.iris.pipeline.fallback.ShaderSynthesizer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Patches Iris {@link ShaderSynthesizer#vsh} fallback shaders (used whenever a shaderpack leaves a
 * terrain/entity/shadow pass unspecified) with the same {@code hexie_Instanced} MDI + 3D LightVolume
 * hook as {@link IrisInstancedMixin}, eliminating silent fallbacks to {@code drawVanilla}.
 */
@Mixin(value = ShaderSynthesizer.class, remap = false)
abstract class IrisFallbackInstancedMixin {
    @Inject(method = "vsh", at = @At("RETURN"), cancellable = true)
    private static void hexie$injectFallbackInstancedMdi(CallbackInfoReturnable<String> cir) {
        String vsh = cir.getReturnValue();
        if (vsh == null || vsh.isEmpty()) return;
        String patched = IrisInstancedPatcher.patchFallbackVertexShader(vsh, IrisInstancing.lightUnit());
        if (patched != vsh) {
            cir.setReturnValue(patched);
        }
    }
}
