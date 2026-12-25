package dev.hexie.renderer.iris.mixin;

import dev.hexie.renderer.iris.IrisInstancedPatcher;
import dev.hexie.renderer.iris.IrisInstancing;
import java.util.EnumMap;
import java.util.Map;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.TransformPatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Stage-2 Iris MDI hook (§8.1): injects optional GPU-instanced transform + 3D WorldLightVolume sampling
 * into Iris-transformed vanilla vertex shaders (gated by {@code uniform int hexie_Instanced}, default 0,
 * so every non-HeXie draw call remains 100% unchanged).
 */
@Mixin(value = TransformPatcher.class, remap = false)
abstract class IrisInstancedMixin {
    @Inject(method = "patchVanilla", at = @At("RETURN"), cancellable = true)
    private static void hexie$injectInstancedMdi(CallbackInfoReturnable<Map<PatchShaderType, String>> cir) {
        Map<PatchShaderType, String> map = cir.getReturnValue();
        if (map == null) return;
        String vsh = map.get(PatchShaderType.VERTEX);
        if (vsh == null || vsh.isEmpty()) return;
        String patched = IrisInstancedPatcher.patchVertexShader(vsh, IrisInstancing.lightUnit());
        if (patched != vsh) {
            // TransformPatcher caches the original map. Keep it independent of this GL context.
            var copy = new EnumMap<>(map);
            copy.put(PatchShaderType.VERTEX, patched);
            cir.setReturnValue(copy);
        }
    }
}
