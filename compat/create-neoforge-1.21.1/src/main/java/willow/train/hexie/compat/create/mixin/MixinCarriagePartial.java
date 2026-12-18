package willow.train.hexie.compat.create.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.createmod.catnip.render.ShadeSeparatingSuperByteBuffer;
import net.createmod.catnip.render.SuperByteBuffer;
import net.createmod.catnip.render.TemplateMesh;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.client.CarriagePartials;

/** Only a V3 movement callback supplies this receiver. World and Create train draws pass through. */
@Mixin(value = ShadeSeparatingSuperByteBuffer.class, remap = false)
public abstract class MixinCarriagePartial {
    @Shadow @Final private TemplateMesh template;
    @Shadow @Final private PoseStack transforms;
    @Shadow private SuperByteBuffer.SpriteShiftFunc spriteShiftFunc;
    @Shadow private boolean hasCustomLight, hasCustomOverlay;
    @Shadow private int packedLight, overlay;
    @Shadow private float r, g, b, a;
    @Shadow public abstract SuperByteBuffer reset();

    @Inject(method = "renderInto", at = @At("HEAD"), cancellable = true)
    private void hexie$submitModel(PoseStack input, VertexConsumer output, CallbackInfo callback) {
        if (!(output instanceof CarriagePartials.Receiver sink) || template.isEmpty()
                || (hasCustomOverlay && overlay != OverlayTexture.NO_OVERLAY)) return;
        int tint = Math.round(a * 255) << 24 | Math.round(r * 255) << 16 | Math.round(g * 255) << 8
                | Math.round(b * 255);
        try {
            if (!sink.partial(template, input.last().pose(), transforms.last().pose(), spriteShiftFunc,
                    hasCustomLight ? packedLight : 0, tint)) return;
        } catch (RuntimeException | LinkageError failure) {
            // CachedBuffers reuses this object. A failed capture must not affect the next draw.
            reset();
            throw failure;
        }
        reset();
        callback.cancel();
    }
}
