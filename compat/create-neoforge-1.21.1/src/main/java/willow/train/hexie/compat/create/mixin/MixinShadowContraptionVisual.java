package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.render.ClientContraption;
import com.simibubi.create.content.contraptions.render.ContraptionVisual;
import dev.engine_room.flywheel.lib.visual.AbstractEntityVisual;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;

/**
 * V3 owns the static carbody. Create still sets up the embedding, children and actors.
 */
@Mixin(value = ContraptionVisual.class, remap = false)
public abstract class MixinShadowContraptionVisual<E extends AbstractContraptionEntity>
        extends AbstractEntityVisual<E> {
    @Shadow protected int lastStructureVersion;

    protected MixinShadowContraptionVisual() {
        super(null, null, 0.0f);
    }

    @Inject(method = "setupStructure", at = @At("HEAD"), cancellable = true)
    private void hexie$skipStaticStructureForShadow(ClientContraption clientContraption, CallbackInfo ci) {
        if (this.entity instanceof ShadowCarriageEntity) {
            // Create normally acknowledges this version at the end of setupStructure.
            // Otherwise beginFrame retries a cancelled rebuild every frame after a change.
            lastStructureVersion = clientContraption.structureVersion();
            ci.cancel();
        }
    }
}
