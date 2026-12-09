package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.trains.track.TrackBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.client.BallastCurveBuffers;

/** RailX finishes in-place endpoint/normal edits here, including the remote curve endpoint. */
@Pseudo
@Mixin(targets = "com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackBlockEntity", remap = false)
public abstract class MixinRailxBallastConnections {
    @Inject(method = "updateEachConnections", at = @At("RETURN"), require = 1)
    private void hexie$flexibleConnectionsChanged(CallbackInfo ci) {
        BallastCurveBuffers.changed((TrackBlockEntity) (Object) this);
    }
}
