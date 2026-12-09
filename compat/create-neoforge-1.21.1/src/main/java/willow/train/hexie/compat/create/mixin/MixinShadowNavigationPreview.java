package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.bogey.BogeyStyle;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.Navigation;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.track.TrackMaterial;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.createmod.catnip.data.Couple;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;
import willow.train.hexie.compat.create.shadow.CreateWaypointSupport;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;

/**
 * Bridges disposable Create {@link Navigation} previews (Steam 'n' Rails waypoints) and ensures
 * {@link HexieShadowTrain} pathfinding accepts HeXie's {@link CreateTrackRegistries#STANDARD_TRACK_TYPE}
 * (and any track type currently occupied by the consist) in addition to Create's stock track type.
 */
@Mixin(value = Navigation.class, remap = false)
public abstract class MixinShadowNavigationPreview implements CreateWaypointSupport.PathAccess {
    @Shadow
    public Train train;

    @Override
    @Accessor("currentPath")
    public abstract void hexie$previewPath(List<Couple<TrackNode>> path);

    @Override
    @Accessor("currentPath")
    public abstract List<Couple<TrackNode>> hexie$currentPath();

    @WrapOperation(
            method = "search(DDZLjava/util/ArrayList;Lcom/simibubi/create/content/trains/entity/Navigation$StationTest;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/simibubi/create/content/trains/bogey/AbstractBogeyBlock;getValidPathfindingTypes(Lcom/simibubi/create/content/trains/bogey/BogeyStyle;)Ljava/util/Set;"))
    private Set<TrackMaterial.TrackType> hexie$shadowValidPathfindingTypes(
            AbstractBogeyBlock<?> bogeyBlock,
            BogeyStyle style,
            Operation<Set<TrackMaterial.TrackType>> original) {
        Set<TrackMaterial.TrackType> base = original.call(bogeyBlock, style);
        if (!(this.train instanceof HexieShadowTrain shadow)) {
            return base;
        }
        Set<TrackMaterial.TrackType> expanded = new HashSet<>(base);
        expanded.add(CreateTrackRegistries.STANDARD_TRACK_TYPE);
        for (Carriage c : shadow.carriages) {
            if (c == null) continue;
            TravellingPoint lp = c.getLeadingPoint();
            if (lp != null && lp.edge != null && lp.edge.getTrackMaterial() != null) {
                expanded.add(lp.edge.getTrackMaterial().trackType);
            }
            TravellingPoint tp = c.getTrailingPoint();
            if (tp != null && tp.edge != null && tp.edge.getTrackMaterial() != null) {
                expanded.add(tp.edge.getTrackMaterial().trackType);
            }
        }
        return expanded;
    }

    @WrapOperation(
            method = {
                "findPathTo(Ljava/util/ArrayList;D)Lcom/simibubi/create/content/trains/graph/DiscoveredPath;",
                "search(DDZLjava/util/ArrayList;Lcom/simibubi/create/content/trains/entity/Navigation$StationTest;)V"
            },
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/simibubi/create/content/trains/entity/Carriage;getLeadingPoint()Lcom/simibubi/create/content/trains/entity/TravellingPoint;"))
    private TravellingPoint hexie$previewLeading(Carriage carriage, Operation<TravellingPoint> original) {
        TravellingPoint point = CreateWaypointSupport.previewPoint((Navigation) (Object) this);
        return point == null ? original.call(carriage) : point;
    }

    @WrapOperation(
            method = {
                "findPathTo(Ljava/util/ArrayList;D)Lcom/simibubi/create/content/trains/graph/DiscoveredPath;",
                "search(DDZLjava/util/ArrayList;Lcom/simibubi/create/content/trains/entity/Navigation$StationTest;)V"
            },
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/simibubi/create/content/trains/entity/Carriage;getTrailingPoint()Lcom/simibubi/create/content/trains/entity/TravellingPoint;"))
    private TravellingPoint hexie$previewTrailing(Carriage carriage, Operation<TravellingPoint> original) {
        TravellingPoint point = CreateWaypointSupport.previewPoint((Navigation) (Object) this);
        return point == null ? original.call(carriage) : point;
    }
}
