package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.Unique;
import willow.train.hexie.compat.create.track.CreateTrackChanges;

/** Direct graph edits (including RailX split cleanup) need not send TrackGraphSync packets. */
@Mixin(value = TrackGraph.class, remap = false)
public abstract class MixinTrackGraphConnections {
    @Inject(method = {"disconnectNodes", "addNode"}, at = @At("RETURN"))
    private void hexie$changed(CallbackInfo ci) {
        hexie$invalidate((TrackGraph) (Object) this);
    }

    @Inject(method = {"removeNode", "addNodeIfAbsent"}, at = @At("RETURN"))
    private void hexie$nodeChanged(CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ()) hexie$invalidate((TrackGraph) (Object) this);
    }

    // putConnection returns false both on rejection and on a successful replacement.
    @Inject(method = "putConnection", at = @At("RETURN"))
    private void hexie$connectionChanged(TrackNode from, TrackNode to, TrackEdge edge,
                                         CallbackInfoReturnable<Boolean> result) {
        TrackGraph graph = (TrackGraph) (Object) this;
        if (result.getReturnValueZ() || graph.getConnectionsFrom(from).get(to) == edge) hexie$invalidate(graph);
    }

    @Inject(method = "transfer", at = @At("RETURN"))
    private void hexie$transfer(LevelAccessor level, TrackNode node, TrackGraph target, CallbackInfo ci) {
        hexie$invalidate((TrackGraph) (Object) this);
        hexie$invalidate(target);
    }

    @Inject(method = "transferAll", at = @At("RETURN"))
    private void hexie$transferAll(TrackGraph target, CallbackInfo ci) {
        hexie$invalidate((TrackGraph) (Object) this);
        hexie$invalidate(target);
    }

    @Unique
    private static void hexie$invalidate(TrackGraph graph) {
        if (Create.RAILWAYS.trackNetworks.get(graph.id) == graph) CreateTrackChanges.graphChanged(graph);
    }
}
