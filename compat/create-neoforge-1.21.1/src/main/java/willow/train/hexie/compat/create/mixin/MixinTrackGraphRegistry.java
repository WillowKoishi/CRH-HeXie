package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.graph.TrackGraph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.track.CreateTrackChanges;

@Mixin(value = GlobalRailwayManager.class, remap = false)
public abstract class MixinTrackGraphRegistry {
    @Inject(method = {"putGraph", "removeGraph"}, at = @At("RETURN"))
    private void hexie$graphChanged(TrackGraph graph, CallbackInfo ci) {
        if ((Object) this == Create.RAILWAYS) CreateTrackChanges.graphChanged(graph);
    }
}
