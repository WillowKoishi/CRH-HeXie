package dev.hexie.renderer.sodium.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.ForwardLight;
import dev.hexie.renderer.sodium.TerrainPrograms;
import net.caffeinemc.mods.sodium.client.gl.shader.GlShader;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value=GlShader.class,remap=false)
abstract class TerrainSourceMixin {
    // The 0.6 constructor takes a String and 0.8 uses ParsedShader. Both feed the same final source here.
    @ModifyArg(method="<init>", index=1, at=@At(value="INVOKE",
            target="Lnet/caffeinemc/mods/sodium/client/gl/shader/ShaderWorkarounds;safeShaderSource(ILjava/lang/CharSequence;)V"))
    private CharSequence hexie$forward(CharSequence source, @Local(argsOnly=true) ResourceLocation name) {
        if (!name.getNamespace().equals("sodium") || !ForwardLight.supportsGpuForward()
                || ClientRenderState.isIrisShaderPackActive()) return source;
        return switch(name.getPath()) {
            case "blocks/block_layer_opaque.vsh" -> TerrainPrograms.patch(source.toString(),true);
            case "blocks/block_layer_opaque.fsh" -> TerrainPrograms.patch(source.toString(),false);
            default -> source;
        };
    }
}
