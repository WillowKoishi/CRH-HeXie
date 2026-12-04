package willow.train.hexie.compat.mixins.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.CRH2PartEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.CustomRenderedDoorEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView;

/**
 * Fast O(1) pre-filter in {@link BlockEntityRenderDispatcher#render} BEFORE {@code BlockEntityType.isValid()}
 * ({@code RegularImmutableSet.contains}): skips empty world-placed carriage panel entities (zero virtual bridge
 * chain!) and HeXieRenderer-owned doors/free-place/boards/bogeys without hashing thousands of block types per frame.
 * Also returns null from {@code getRenderer} for upper door halves so Sodium never even stores them in chunk BE lists.
 */
@Mixin(BlockEntityRenderDispatcher.class)
public abstract class MixinBlockEntityRenderDispatcher {
    @Inject(method = "getRenderer(Lnet/minecraft/world/level/block/entity/BlockEntity;)Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderer;",
            at = @At("HEAD"), cancellable = true)
    private <E extends BlockEntity> void hexie$skipUpperDoorRenderer(
            E blockEntity, CallbackInfoReturnable<BlockEntityRenderer<E>> cir) {
        if (blockEntity instanceof CRH2PartEntityView part && !part.hasVisualOverlay()) {
            cir.setReturnValue(null);
            return;
        }
        if (blockEntity instanceof CustomRenderedDoorEntityView door && !door.isLowerSide(blockEntity.getBlockState())) {
            cir.setReturnValue(null);
        }
    }

    @Inject(method = "render(Lnet/minecraft/world/level/block/entity/BlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"), cancellable = true)
    private <E extends BlockEntity> void hexie$skipIdleHexieBlockEntities(
            E blockEntity, float partialTick, PoseStack poseStack, MultiBufferSource bufferSource, CallbackInfo ci) {
        if (blockEntity instanceof CRH2PartEntityView
                || blockEntity instanceof CustomRenderedDoorEntityView
                || blockEntity instanceof FreePlaceBlockEntityView
                || blockEntity instanceof willow.train.hexie.bridge.world.BlockEntityViews.CouplerBlockEntityView
                || blockEntity instanceof willow.train.hexie.bridge.world.BlockEntityViews.DrivingConsoleEntityView
                || blockEntity instanceof willow.train.hexie.bridge.world.BlockEntityViews.LacqueredBoardEntityView
                || blockEntity instanceof willow.train.hexie.bridge.world.BlockEntityViews.CRH2HeadEntityView) {
            if (HexieBridges.Client.carriageRender().carriageBlockVisual().shouldSkipWorldBlockEntity(blockEntity)) {
                ci.cancel();
            }
        }
    }
}
