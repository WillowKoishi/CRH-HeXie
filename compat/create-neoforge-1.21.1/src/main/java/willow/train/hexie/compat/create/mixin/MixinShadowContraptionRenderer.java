package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import com.simibubi.create.content.contraptions.render.ContraptionEntityRenderer;
import com.simibubi.create.content.contraptions.render.ClientContraption;
import java.util.BitSet;
import java.util.List;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.apache.commons.lang3.tuple.MutablePair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.client.CarriageRenderActors;
import willow.train.hexie.compat.create.client.CarriageParts;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;

/**
 * Skips the non-Flywheel static block mesh loop in {@link ContraptionEntityRenderer#render} for
 * {@link ShadowCarriageEntity} (preventing double-rendering of carbody blocks even with shaders/Iris)
 * while still running {@code BlockEntityRenderHelper.renderBlockEntities} and {@code renderActors}.
 */
@Mixin(value = ContraptionEntityRenderer.class, remap = false)
public abstract class MixinShadowContraptionRenderer {
    @WrapOperation(method = "renderActors", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/contraptions/Contraption;getActors()Ljava/util/List;"))
    private static List<MutablePair<StructureBlockInfo, MovementContext>> hexie$onlyDrawingActors(
            Contraption contraption, Operation<List<MutablePair<StructureBlockInfo, MovementContext>>> original) {
        var actors = original.call(contraption);
        if (actors.isEmpty() || !(contraption.entity instanceof ShadowCarriageEntity shadow)) return actors;
        var remaining = CarriageParts.nativeActors(shadow);
        if (remaining != null) return remaining;
        var client = contraption.getOrCreateClientContraptionLazy();
        return client instanceof CarriageRenderActors.Source source ? source.hexie$renderActors(actors) : actors;
    }

    @WrapOperation(method = "render(Lcom/simibubi/create/content/contraptions/AbstractContraptionEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(value = "INVOKE", target = "Lcom/simibubi/create/content/contraptions/render/ClientContraption;getAndAdjustShouldRenderBlockEntities()Ljava/util/BitSet;"))
    private BitSet hexie$remainingBlockEntities(ClientContraption client, Operation<BitSet> original) {
        return CarriageParts.nativeBlocks(client, original.call(client));
    }

    @WrapOperation(
            method = "render(Lcom/simibubi/create/content/contraptions/AbstractContraptionEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(
                    value = "INVOKE",
                    target = "Ldev/engine_room/flywheel/api/visualization/VisualizationManager;supportsVisualization(Lnet/minecraft/world/level/LevelAccessor;)Z"))
    private boolean hexie$skipNonFlywheelStaticMeshForShadow(
            LevelAccessor level,
            Operation<Boolean> original,
            AbstractContraptionEntity entity) {
        if (entity instanceof ShadowCarriageEntity) {
            // Returning true skips only the static chunkBufferLayers loop; BERs and renderActors still execute.
            return true;
        }
        return original.call(level);
    }
}
