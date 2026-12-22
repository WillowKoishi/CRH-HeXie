package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackGraphSync;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import com.simibubi.create.content.trains.station.GlobalStation;
import java.util.Set;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.shadow.RailwaysCompat;
import willow.train.hexie.compat.create.track.CreateTrackChanges;

/** Use Create's server edits, excluding train saves, login snapshots and live occupancy. */
@Mixin(value = TrackGraphSync.class, remap = false)
public abstract class MixinTrackGraphSync {
    @Inject(method = {"nodeAdded", "nodeRemoved"}, at = @At("HEAD"))
    private void hexie$node(TrackGraph graph, TrackNode node, CallbackInfo ci) {
        if ((Object) this == Create.RAILWAYS.sync) CreateTrackChanges.graphChanged(graph);
    }

    @Inject(method = "edgeAdded", at = @At("HEAD"))
    private void hexie$edge(TrackGraph graph, TrackNode from, TrackNode to, TrackEdge edge, CallbackInfo ci) {
        if ((Object) this == Create.RAILWAYS.sync) CreateTrackChanges.graphChanged(graph);
    }

    @Inject(method = "graphSplit", at = @At("HEAD"))
    private void hexie$split(TrackGraph graph, Set<TrackGraph> additional, CallbackInfo ci) {
        if ((Object) this != Create.RAILWAYS.sync) return;
        CreateTrackChanges.graphChanged(graph);
        additional.forEach(CreateTrackChanges::graphChanged);
    }

    @Inject(method = "graphRemoved", at = @At("HEAD"))
    private void hexie$remove(TrackGraph graph, CallbackInfo ci) {
        if ((Object) this == Create.RAILWAYS.sync) CreateTrackChanges.graphChanged(graph);
    }

    @Inject(method = {"pointAdded", "pointRemoved"}, at = @At("HEAD"))
    private void hexie$point(TrackGraph graph, TrackEdgePoint point, CallbackInfo ci) {
        if ((Object) this != Create.RAILWAYS.sync) return;
        if (point instanceof SignalBoundary || point instanceof GlobalStation) CreateTrackChanges.pointsChanged(graph);
        else if (RailwaysCompat.buffer(point)) CreateTrackChanges.previewChanged(point);
    }
}
