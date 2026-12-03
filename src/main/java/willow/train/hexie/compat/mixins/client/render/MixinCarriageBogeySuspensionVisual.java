package willow.train.hexie.compat.mixins.client.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.simibubi.create.content.trains.bogey.BogeyVisual;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.CarriageContraptionVisual;
import dev.engine_room.flywheel.api.visualization.VisualizationContext;
import dev.engine_room.flywheel.lib.visual.AbstractEntityVisual;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.bridge.HexieBridges;

@Mixin(value = CarriageContraptionVisual.class, remap = false)
public abstract class MixinCarriageBogeySuspensionVisual extends AbstractEntityVisual<CarriageContraptionEntity> {
    @org.spongepowered.asm.mixin.Unique
    private final java.util.Set<BogeyVisual> hexie$hiddenBogeys =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    protected MixinCarriageBogeySuspensionVisual(VisualizationContext context, CarriageContraptionEntity entity,
                                                float partialTick) {
        super(context, entity, partialTick);
    }

    @WrapOperation(method = "animate", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/trains/bogey/BogeyVisual;update(Lnet/minecraft/nbt/CompoundTag;FLcom/mojang/blaze3d/vertex/PoseStack;)V"), require = 1)
    private void hexie$bodyMountedSuspension(BogeyVisual visual, CompoundTag data, float angle, PoseStack pose,
            Operation<Void> original, float partialTick, @Local CarriageBogey bogey) {
        if (HexieBridges.Client.bogeyRender().isContraptionBogeyManaged(entity, bogey)) {
            if (hexie$hiddenBogeys.add(visual)) {
                visual.hide();
            }
            return;
        }
        hexie$hiddenBogeys.remove(visual);
        try (var scope = HexieBridges.Client.bogeyRender().bogeySuspensionPose().push(HexieBridges.Client.bogeyRender().createBogeySuspensionPose().relative(entity, bogey, partialTick))) {
            original.call(visual, data, angle, pose);
        }
    }
}
