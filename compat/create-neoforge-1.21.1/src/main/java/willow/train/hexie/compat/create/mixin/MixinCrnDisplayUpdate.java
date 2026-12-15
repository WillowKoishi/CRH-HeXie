package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import java.util.Set;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.shadow.ShadowCarriageContraption;

@Pseudo
@Mixin(targets = "de.mrjulsen.crn.network.packets.AdvancedDisplayUpdatePacketData", remap = false)
public abstract class MixinCrnDisplayUpdate {
    // Use CRN's own set of changed positions, including every panel of a joined display.
    @Inject(method = "applyContraption", at = @At("RETURN"), require = 0)
    private static void hexie$saveDisplay(CallbackInfo ci, @Local(argsOnly = true) AbstractContraptionEntity entity,
                                          @Local Set<BlockPos> positions) {
        if (!entity.level().isClientSide() && entity.getContraption() instanceof ShadowCarriageContraption shadow) {
            shadow.recordDisplayChanges(positions);
        }
    }
}
