package willow.train.hexie.compat.mixins.client.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.foundation.render.BlockEntityRenderHelper;
import com.simibubi.create.foundation.virtualWorld.VirtualRenderWorld;
import java.util.BitSet;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.CarriageBlockBridge.CRH1DoorBlockView;
import willow.train.hexie.bridge.world.CarriageBlockBridge.CRH2DoorBlockView;

/** The carriage visual owns its instanced parts; immediate doors use Create's exact world-light transform. */
@Mixin(BlockEntityRenderHelper.class)
public abstract class MixinCRH2DoorRenderContext {
    @Unique
    private static final java.util.IdentityHashMap<BitSet, Integer> hexie$PRUNED_BITS = new java.util.IdentityHashMap<>(64);

    @Inject(method = "renderBlockEntities", at = @At("HEAD"), cancellable = true, remap = false)
    private static void hexie$pruneIdleContraptionBlockEntities(
            List<BlockEntity> blockEntities, BitSet shouldRender, BitSet errors,
            VirtualRenderWorld renderLevel, Level realLevel, PoseStack outerPose,
            Matrix4f lightTransform, MultiBufferSource outerBuffers, float outerPartial,
            CallbackInfo ci) {
        if (shouldRender == null || shouldRender.isEmpty() || blockEntities == null || blockEntities.isEmpty()) {
            ci.cancel();
            return;
        }
        int sz = blockEntities.size();
        Integer prevSize = hexie$PRUNED_BITS.get(shouldRender);
        if (prevSize == null || prevSize.intValue() != sz) {
            if (hexie$PRUNED_BITS.size() > 512) {
                hexie$PRUNED_BITS.clear();
            }
            var visualOps = HexieBridges.Client.carriageRender().carriageBlockVisual();
            for (int i = shouldRender.nextSetBit(0); i >= 0 && i < sz; i = shouldRender.nextSetBit(i + 1)) {
                BlockEntity be = blockEntities.get(i);
                if (be == null || visualOps.isPermanentlySkippedContraptionBe(be)) {
                    shouldRender.clear(i);
                }
            }
            hexie$PRUNED_BITS.put(shouldRender, sz);
            if (shouldRender.isEmpty()) {
                ci.cancel();
            }
        }
    }
    @WrapOperation(method = "renderBlockEntities", at = @At(value = "INVOKE",
            target = "Ldev/engine_room/flywheel/api/visualization/VisualizationManager;supportsVisualization(Lnet/minecraft/world/level/LevelAccessor;)Z"), remap = false)
    private static boolean hexie$allowSkipWithoutFlywheel(
            LevelAccessor level, Operation<Boolean> original,
            List<BlockEntity> blockEntities, BitSet shouldRender, BitSet errors, VirtualRenderWorld renderLevel,
            Level realLevel, PoseStack outerPose, Matrix4f lightTransform, MultiBufferSource outerBuffers, float outerPartial,
            @Local BlockEntity entity) {
        if (original.call(level)) return true;
        return HexieBridges.Client.carriageRender().carriageBlockVisual().shouldSkipContraptionBlockEntity(entity, outerPose);
    }

    @WrapOperation(method = "renderBlockEntities", at = @At(value = "INVOKE",
            target = "Ldev/engine_room/flywheel/lib/visualization/VisualizationHelper;skipVanillaRender(Lnet/minecraft/world/level/block/entity/BlockEntity;)Z"), remap = false)
    private static boolean hexie$skipManagedOrCulledContraptionBe(
            BlockEntity entity, Operation<Boolean> original,
            List<BlockEntity> blockEntities, BitSet shouldRender, BitSet errors, VirtualRenderWorld renderLevel,
            Level realLevel, PoseStack outerPose, Matrix4f lightTransform, MultiBufferSource outerBuffers, float outerPartial) {
        if (HexieBridges.Client.carriageRender().carriageBlockVisual().shouldSkipContraptionBlockEntity(entity, outerPose)) {
            return true;
        }
        return original.call(entity);
    }

    @WrapOperation(method = "renderBlockEntities", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderer;render(Lnet/minecraft/world/level/block/entity/BlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V"), remap = false)
    private static void hexie$renderCarriagePart(BlockEntityRenderer<BlockEntity> renderer, BlockEntity entity,
            float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay, Operation<Void> original,
            List<BlockEntity> blockEntities, BitSet shouldRender, BitSet errors, VirtualRenderWorld renderLevel,
            Level realLevel, PoseStack outerPose, Matrix4f lightTransform, MultiBufferSource outerBuffers, float outerPartial) {
        if (HexieBridges.Client.carriageRender().carriageBlockVisual().replacesRenderer(entity)) return;
        var block = entity.getBlockState().getBlock();
        if (realLevel instanceof ClientLevel client) {
            if (block instanceof CRH1DoorBlockView) {
                var context = HexieBridges.Client.doorRender().crh1DoorRenderer();
                var previous = context.installLighting(client, lightTransform, entity.getBlockPos());
                try {
                    original.call(renderer, entity, partial, pose, buffers, light, overlay);
                } finally {
                    context.restoreLighting(previous);
                }
                return;
            }
            if (block instanceof CRH2DoorBlockView) {
                var context = HexieBridges.Client.doorRender().crh2DoorRenderContext();
                var previous = context.install(client, lightTransform, entity.getBlockPos());
                try {
                    original.call(renderer, entity, partial, pose, buffers, light, overlay);
                } finally {
                    context.restore(previous);
                }
                return;
            }
        }
        original.call(renderer, entity, partial, pose, buffers, light, overlay);
    }
}
