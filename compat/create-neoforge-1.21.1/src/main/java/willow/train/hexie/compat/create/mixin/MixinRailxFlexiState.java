package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import java.util.Iterator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.track.CreateTrackChanges;
import willow.train.hexie.compat.create.track.TrackConnectionRemoval;

@Pseudo
@Mixin(targets = "com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackBlockEntity", remap = false)
public abstract class MixinRailxFlexiState {
    @ModifyExpressionValue(method = "removeInboundConnections", at = @At(value = "INVOKE",
            target = "Ljava/util/Collection;iterator()Ljava/util/Iterator;"), require = 0)
    private Iterator<BezierConnection> hexie$flexibleRemovalTargets(Iterator<BezierConnection> connections) {
        return TrackConnectionRemoval.targets((TrackBlockEntity) (Object) this, connections);
    }

    @Inject(method = {"setState", "updateState"}, at = @At("RETURN"), require = 0)
    private void hexie$stateChanged(CallbackInfo ci) {
        CreateTrackChanges.blockChanged((TrackBlockEntity) (Object) this);
    }
}
