package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.trains.track.TrackBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.client.BallastCurveBuffers;

@Mixin(value = TrackBlockEntity.class, remap = false)
public abstract class MixinBallastModelData {
    @Inject(method = {"initialize", "addConnection", "accept", "transform"}, at = @At("RETURN"), require = 1)
    private void hexie$connectionsChanged(CallbackInfo ci) {
        BallastCurveBuffers.changed((TrackBlockEntity) (Object) this);
    }

    @Inject(method = "removeConnection", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/trains/track/TrackBlockEntity;notifyUpdate()V"), require = 1)
    private void hexie$connectionRemoved(CallbackInfo ci) {
        BallastCurveBuffers.changed((TrackBlockEntity) (Object) this);
    }

    @Inject(method = "invalidate", at = @At("HEAD"), require = 1)
    private void hexie$unloaded(CallbackInfo ci) {
        BallastCurveBuffers.removed((TrackBlockEntity) (Object) this);
    }
}
