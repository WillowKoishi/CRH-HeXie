package willow.train.hexie.compat.mtr.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.mtr.core.data.Data;
import org.mtr.core.simulation.Simulator;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArraySet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.mtr.track.MtrSimulatorFeed;
import willow.train.hexie.compat.mtr.track.MtrTrackSet;

/** MTR rebuilds its rail, platform and route indices together at the end of an edit. */
@Mixin(value = Data.class, remap = false)
public abstract class MixinMtrData {
    // Data() creates stations, platforms, sidings, routes, depots, lifts, rails, homes and landmarks.
    // Observe only the four static railway collections, never every fastutil set on the simulator.
    @ModifyExpressionValue(method = "<init>", at = {
            @At(value = "NEW", target = "org/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArraySet", ordinal = 0),
            @At(value = "NEW", target = "org/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArraySet", ordinal = 1),
            @At(value = "NEW", target = "org/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArraySet", ordinal = 3),
            @At(value = "NEW", target = "org/mtr/libraries/it/unimi/dsi/fastutil/objects/ObjectArraySet", ordinal = 6)
    })
    private <T> ObjectArraySet<T> hexie$trackSet(ObjectArraySet<T> original) {
        return (Object) this instanceof Simulator simulator ? new MtrTrackSet<>(simulator) : original;
    }

    @Inject(method = "sync()V", at = @At("RETURN"), require = 1)
    private void hexie$dataSynced(CallbackInfo ci) {
        if ((Object) this instanceof Simulator simulator) MtrSimulatorFeed.dataChanged(simulator);
    }
}
