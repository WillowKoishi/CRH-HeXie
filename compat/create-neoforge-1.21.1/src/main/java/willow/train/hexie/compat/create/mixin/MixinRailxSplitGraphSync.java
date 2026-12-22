package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.trains.graph.TrackGraph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.track.CreateTrackChanges;

/** A split boundary can be retargeted without replacing either physical edge. */
@Pseudo
@Mixin(targets = "com.lhwdev.minecraft.railx.splitGraph.SplittingTrackNodeSync", remap = false)
public abstract class MixinRailxSplitGraphSync {
    @Inject(method = "nodeOtherGraphChanged", at = @At("HEAD"), require = 0)
    private void hexie$relink(TrackGraph graph, @Coerce Object node, CallbackInfo ci) {
        CreateTrackChanges.graphChanged(graph);
    }
}
