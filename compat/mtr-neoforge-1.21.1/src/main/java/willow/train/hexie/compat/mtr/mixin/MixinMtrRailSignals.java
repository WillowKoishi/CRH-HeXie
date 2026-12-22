package willow.train.hexie.compat.mtr.mixin;

import org.mtr.core.data.Rail;
import org.mtr.core.generated.data.RailSchema;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.mtr.track.MtrSimulatorFeed;

@Mixin(value = {Rail.class, RailSchema.class}, remap = false)
public abstract class MixinMtrRailSignals {
    @Inject(method = {"applyModification", "copySignalColors", "updateData"}, at = @At("RETURN"))
    private void hexie$colorsChanged(CallbackInfo ci) {
        if ((Object) this instanceof Rail rail && rail.railMath != null) {
            MtrSimulatorFeed.signalChanged(rail);
        }
    }
}
