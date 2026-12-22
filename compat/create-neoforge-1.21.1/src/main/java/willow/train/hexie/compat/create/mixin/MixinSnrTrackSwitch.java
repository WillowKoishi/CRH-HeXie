package willow.train.hexie.compat.create.mixin;

import com.railwayteam.railways.content.switches.TrackSwitch;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import java.util.Objects;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.track.CreateTrackChanges;

/** Railways reapplies switch flags periodically. Invalidate previews only when the effective exit changes. */
@Pseudo
@Mixin(targets = "com.railwayteam.railways.content.switches.TrackSwitch", remap = false)
public abstract class MixinSnrTrackSwitch {
    @Unique private TrackNodeLocation hexie$exit;
    @Unique private boolean hexie$automatic;

    @Inject(method = "updateEdges(Lcom/simibubi/create/content/trains/graph/TrackGraph;Z)V",
            at = @At("RETURN"), require = 0)
    private void hexie$updateExit(TrackGraph graph, boolean forceActive, CallbackInfo ci) {
        if (Create.RAILWAYS.trackNetworks.get(graph.id) != graph) return;
        TrackSwitch point = (TrackSwitch) (Object) this;
        TrackNodeLocation exit = forceActive ? null : point.getSwitchTarget();
        boolean automatic = !forceActive && point.isAutomatic() && !point.isLocked() && point.shouldAutoTrainsSwitch();
        if (Objects.equals(exit, hexie$exit) && automatic == hexie$automatic) return;
        hexie$exit = exit;
        hexie$automatic = automatic;
        CreateTrackChanges.switchChanged(point);
    }
}
