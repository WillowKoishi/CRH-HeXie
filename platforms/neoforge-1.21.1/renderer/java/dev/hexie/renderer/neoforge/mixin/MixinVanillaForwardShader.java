package dev.hexie.renderer.neoforge.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.preprocessor.GlslPreprocessor;
import com.mojang.blaze3d.shaders.Program;
import dev.hexie.renderer.mc.ForwardLight;
import dev.hexie.renderer.neoforge.VanillaForwardPrograms;
import java.io.InputStream;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Patches Minecraft's vanilla terrain, BlockEntity, Entity, and moving-translucent core shaders
 * with HeXie's {@link ForwardLight} pipeline so Vanilla (no-Sodium) world blocks and all
 * Vanilla/modded BlockEntities match Sodium terrain &amp; HeXie geometry identically.
 */
@Mixin(value = Program.class, remap = false)
abstract class MixinVanillaForwardShader {
    @ModifyExpressionValue(
            method = "compileShaderInternal(Lcom/mojang/blaze3d/shaders/Program$Type;Ljava/lang/String;Ljava/io/InputStream;Ljava/lang/String;Lcom/mojang/blaze3d/preprocessor/GlslPreprocessor;)I",
            at = @At(value = "INVOKE", target = "Lorg/apache/commons/io/IOUtils;toString(Ljava/io/InputStream;Ljava/nio/charset/Charset;)Ljava/lang/String;"))
    private static String hexie$patchVanillaForwardShader(
            String source, Program.Type type, String name, InputStream stream, String pack, GlslPreprocessor preprocessor) {
        if (!ForwardLight.supportsGpuForward() || !ForwardLight.isShaderPatchEnabled()) {
            return source;
        }
        return VanillaForwardPrograms.patch(source, name, type == Program.Type.VERTEX);
    }
}
