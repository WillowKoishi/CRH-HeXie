package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import willow.train.hexie.compat.create.client.CarriagePartials;

/** Keep animation evaluation, layer callbacks and child traversal in GeckoLib. */
@Pseudo
@Mixin(targets = "software.bernie.geckolib.renderer.GeoBlockRenderer", remap = false)
public abstract class MixinGeckoCarriageModels {
    @WrapOperation(method = "renderRecursively", require = 0, at = @At(value = "INVOKE",
            target = "Lsoftware/bernie/geckolib/renderer/GeoBlockRenderer;renderCubesOfBone("
                    + "Lcom/mojang/blaze3d/vertex/PoseStack;Lsoftware/bernie/geckolib/cache/object/GeoBone;"
                    + "Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"))
    private void hexie$submitBone(@Coerce Object renderer, PoseStack pose, @Coerce Object bone, VertexConsumer out,
                                  int light, int overlay, int tint, Operation<Void> original) {
        if (out instanceof CarriagePartials.Receiver sink && bone instanceof MixinGeckoBone geometry
                && overlay == OverlayTexture.NO_OVERLAY && !geometry.hexie$hidden()) {
            var cubes = geometry.hexie$cubes();
            if (!cubes.isEmpty() && sink.bone(cubes, pose.last().pose(), light, tint,
                    () -> original.call(renderer, new PoseStack(), bone, out, 0, overlay, -1))) return;
        }
        original.call(renderer, pose, bone, out, light, overlay, tint);
    }
}
