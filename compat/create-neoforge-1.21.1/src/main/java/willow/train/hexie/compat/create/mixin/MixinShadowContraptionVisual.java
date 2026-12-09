package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.render.ClientContraption;
import com.simibubi.create.content.contraptions.render.ContraptionVisual;
import dev.engine_room.flywheel.lib.visual.AbstractEntityVisual;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;

/**
 * Skips Flywheel static contraption structure mesh creation for {@link ShadowCarriageEntity}
 * while preserving Flywheel {@code ActorVisual} and {@code BlockEntityVisual} rendering
 * (CEE/PAW pantographs, PSI/PFI, Blaze Burners, sliding doors, etc.) locked to V3's pose.
 */
@Mixin(value = ContraptionVisual.class, remap = false)
public abstract class MixinShadowContraptionVisual<E extends AbstractContraptionEntity>
        extends AbstractEntityVisual<E> {
    protected MixinShadowContraptionVisual() {
        super(null, null, 0.0f);
    }

    @Inject(method = "setupStructure", at = @At("HEAD"), cancellable = true)
    private void hexie$skipStaticStructureForShadow(ClientContraption clientContraption, CallbackInfo ci) {
        if (this.entity instanceof ShadowCarriageEntity) {
            ci.cancel();
        }
    }
}
