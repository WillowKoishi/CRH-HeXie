package dev.hexie.renderer.sodium.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.hexie.renderer.neoforge.HexieClient;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LevelRenderer.class)
abstract class CloudLayerMixin {
    // Leave the transparency target clear and the weather stage in the vanilla frame.
    @WrapWithCondition(method = "renderLevel", require = 0, at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/renderer/LevelRenderer;renderClouds(Lcom/mojang/blaze3d/vertex/PoseStack;" +
            "Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;FDDD)V"))
    private boolean hexie$drawClouds(LevelRenderer renderer, PoseStack stack, Matrix4f view,
                                      Matrix4f projection, float partial, double x, double y, double z) {
        return !HexieClient.ownsCloudLayer(renderer);
    }
}
