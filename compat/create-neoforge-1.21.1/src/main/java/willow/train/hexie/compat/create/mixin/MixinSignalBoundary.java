package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.trains.signal.SignalBoundary;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.track.CreateTrackChanges;

/** A second signal can share an existing boundary without adding or removing the point. */
@Mixin(value = SignalBoundary.class, remap = false)
public abstract class MixinSignalBoundary {
    @Inject(method = {"blockEntityAdded", "blockEntityRemoved"}, at = @At("RETURN"))
    private void hexie$signalFacing(CallbackInfo ci) {
        CreateTrackChanges.facingChanged((SignalBoundary) (Object) this);
    }
}
