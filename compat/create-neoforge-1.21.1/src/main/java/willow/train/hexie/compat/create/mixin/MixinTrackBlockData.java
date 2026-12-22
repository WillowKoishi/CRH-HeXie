package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import java.util.Iterator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.track.CreateTrackChanges;
import willow.train.hexie.compat.create.track.TrackConnectionRemoval;

@Mixin(value = TrackBlockEntity.class, remap = false)
public abstract class MixinTrackBlockData {
    @ModifyExpressionValue(method = "removeInboundConnections", at = @At(value = "INVOKE",
            target = "Ljava/util/Collection;iterator()Ljava/util/Iterator;"), require = 0)
    private Iterator<BezierConnection> hexie$removalTargets(Iterator<BezierConnection> connections) {
        return TrackConnectionRemoval.targets((TrackBlockEntity) (Object) this, connections);
    }

    @Inject(method = "read", at = @At("RETURN"))
    private void hexie$trackDataRead(CallbackInfo ci) {
        CreateTrackChanges.blockChanged((TrackBlockEntity) (Object) this);
    }
}
