package dev.hexie.renderer.sodium.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.hexie.renderer.neoforge.SectionVertexArray;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class VanillaSectionMixin {
    @Unique private final SectionVertexArray hexie$sections = new SectionVertexArray();

    @Inject(method = "renderSectionLayer", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ShaderInstance;apply()V", shift = At.Shift.AFTER))
    private void hexie$beginSections(RenderType layer, double x, double y, double z,
                                     Matrix4f view, Matrix4f projection, CallbackInfo ci) {
        hexie$sections.begin((LevelRenderer) (Object) this, layer);
    }

    @WrapOperation(method = "renderSectionLayer", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;bind()V"))
    private void hexie$bindSection(VertexBuffer buffer, Operation<Void> original) {
        if (hexie$sections.enabled() && buffer.getClass() == VertexBuffer.class && !buffer.isInvalid()
                && buffer.getFormat() == DefaultVertexFormat.BLOCK && buffer instanceof SectionBufferAccessor data) {
            var indices = data.hexie$sectionIndices();
            int count = data.hexie$sectionCount();
            int vertices = data.hexie$sectionBuffer();
            if (indices != null && count > 0 && vertices > 0 && indices.hasStorage(count)) {
                hexie$sections.bind(vertices, indices, count);
                return;
            }
        }
        original.call(buffer);
    }

    @Inject(method = "renderSectionLayer", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;unbind()V"))
    private void hexie$endSections(CallbackInfo ci) {
        hexie$sections.end();
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void hexie$releaseSections(CallbackInfo ci) {
        hexie$sections.close();
    }
}
