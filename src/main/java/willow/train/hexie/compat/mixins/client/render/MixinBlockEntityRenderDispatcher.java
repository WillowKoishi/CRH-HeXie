package willow.train.hexie.compat.mixins.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.CRH2PartEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.CustomRenderedDoorEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView;

/**
 * Fast O(1) pre-filter in {@link BlockEntityRenderDispatcher#render} BEFORE {@code BlockEntityType.isValid()}
 * ({@code RegularImmutableSet.contains}): skips empty world-placed carriage panel entities (zero virtual bridge
 * chain!) and HeXieRenderer-owned doors/free-place blocks without hashing thousands of panel block types per frame.
 */
@Mixin(BlockEntityRenderDispatcher.class)
public abstract class MixinBlockEntityRenderDispatcher {
    @Inject(method = "render(Lnet/minecraft/world/level/block/entity/BlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"), cancellable = true)
    private <E extends BlockEntity> void hexie$skipIdleHexieBlockEntities(
            E blockEntity, float partialTick, PoseStack poseStack, MultiBufferSource bufferSource, CallbackInfo ci) {
        if (blockEntity instanceof CRH2PartEntityView part) {
            if (!part.hasVisualOverlay()) {
                ci.cancel();
            }
            return;
        }
        if (blockEntity instanceof CustomRenderedDoorEntityView || blockEntity instanceof FreePlaceBlockEntityView) {
            if (HexieBridges.Client.carriageRender().carriageBlockVisual().shouldSkipWorldBlockEntity(blockEntity)) {
                ci.cancel();
            }
        }
    }
}
