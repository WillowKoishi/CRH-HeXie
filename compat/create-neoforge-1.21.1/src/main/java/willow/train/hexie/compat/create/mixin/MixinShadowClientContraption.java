package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.render.ClientContraption;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;

/** Create normally hides the drill head, deployer hand, etc. in favour of their actor visuals. */
@Mixin(value = ClientContraption.class, remap = false)
public abstract class MixinShadowClientContraption {
    @Shadow @Final private Contraption contraption;

    @ModifyExpressionValue(method = "setupRenderLevelAndRenderedBlockEntities", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/api/behaviour/movement/MovementBehaviour;disableBlockEntityRendering()Z"))
    private boolean hexie$renderIdleMachine(boolean hide, @Local BlockEntity be) {
        if (!hide || !(contraption.entity instanceof ShadowCarriageEntity)) return hide;
        return contraption.getActorAt(be.getBlockPos()) != null;
    }
}
