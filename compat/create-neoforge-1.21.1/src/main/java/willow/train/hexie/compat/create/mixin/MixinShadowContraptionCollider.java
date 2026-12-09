package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.ContraptionCollider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;

/** Skips Create contraption entity collision for {@link ShadowCarriageEntity} (HeXie Z0/Z3 owns all collision). */
@Mixin(value = ContraptionCollider.class, remap = false)
public abstract class MixinShadowContraptionCollider {
    @Inject(method = "collideEntities", at = @At("HEAD"), cancellable = true)
    private static void hexie$skipShadowCollision(AbstractContraptionEntity entity, CallbackInfo ci) {
        if (entity instanceof ShadowCarriageEntity) {
            ci.cancel();
        }
    }
}
