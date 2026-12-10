package dev.hexie.renderer.neoforge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.hexie.renderer.mc.ClientRenderState;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips idle or HeXieRenderer-owned world BlockEntities in Vanilla {@link BlockEntityRenderDispatcher}
 * (matching {@code SodiumBlockEntitySkipMixin} when Sodium is absent).
 */
@Mixin(value = BlockEntityRenderDispatcher.class, remap = false)
abstract class MixinBlockEntityRenderDispatcher {
    @Inject(
            method = "render(Lnet/minecraft/world/level/block/entity/BlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"),
            cancellable = true)
    private <E extends BlockEntity> void hexie$skipManagedWorldBlockEntity(
            E blockEntity, float partialTick, PoseStack poseStack, MultiBufferSource bufferSource, CallbackInfo ci) {
        if (ClientRenderState.shouldSkipWorldBlockEntity(blockEntity)) {
            ci.cancel();
        }
    }
}
