package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackGraphVisualizer;
import com.simibubi.create.content.trains.graph.TrackNode;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;
import willow.train.hexie.compat.create.track.CreateTrackGeometry;
import willow.train.hexie.compat.create.track.TrackRailSurface;
import willow.train.hexie.track.graph.TrackGeometry;

/** Draw signal groups and F3 markers from the railhead, preserving Create's line separation. */
@Mixin(value = TrackGraphVisualizer.class, remap = false)
abstract class MixinTrackGraphVisualizer {
    @WrapOperation(method = {"visualiseSignalEdgeGroups", "debugViewGraph"}, at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/trains/graph/TrackEdge;getPosition(Lcom/simibubi/create/content/trains/graph/TrackGraph;D)Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 hexie$edgePosition(TrackEdge edge, TrackGraph graph, double t, Operation<Vec3> original,
            @Share("surfaces") LocalRef<Map<TrackEdge, TrackGeometry>> surfaces) {
        if (Double.isFinite(t)) {
            Vec3 point = hexie$surface(graph, edge, t, surfaces);
            if (point != null) return point;
        }
        return original.call(edge, graph, t);
    }

    // The ordinary and portal node markers both start at location.add(yOffset).
    // Leave the earlier camera distance check and the subsequent normal vectors alone.
    @WrapOperation(method = "debugViewGraph", at = {
            @At(value = "INVOKE", ordinal = 0, target = "Lnet/minecraft/world/phys/Vec3;add(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;"),
            @At(value = "INVOKE", ordinal = 2, target = "Lnet/minecraft/world/phys/Vec3;add(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;")
    })
    private static Vec3 hexie$nodePosition(Vec3 location, Vec3 offset, Operation<Vec3> original,
            @Local(argsOnly = true) TrackGraph graph, @Local(ordinal = 0) TrackNode node,
            @Share("surfaces") LocalRef<Map<TrackEdge, TrackGeometry>> surfaces) {
        for (TrackEdge edge : graph.getConnectionsFrom(node).values()) {
            Vec3 point = hexie$surface(graph, edge, 0, surfaces);
            if (point != null) return original.call(point, offset);
        }
        return original.call(location, offset);
    }

    @Unique
    private static Vec3 hexie$surface(TrackGraph graph, TrackEdge edge, double t,
            LocalRef<Map<TrackEdge, TrackGeometry>> surfaces) {
        if (edge.isInterDimensional() || !CreateTrackRegistries.supports(edge.getTrackMaterial())) return null;
        if (!edge.isTurn()) {
            Vec3 a = edge.node1.getLocation().getLocation();
            Vec3 b = edge.node2.getLocation().getLocation();
            // Level and 1:1 Create tracks have vertical end cuts. A normal offset would
            // shift a ramp sideways and leave the signal line below the visible rails.
            boolean level = a.y == b.y && edge.node1.getNormal().y == 1 && edge.node2.getNormal().y == 1;
            boolean ramp = a.y != b.y && (a.x == b.x || a.z == b.z)
                    && Math.abs(a.y - b.y) == Math.abs(a.x - b.x) + Math.abs(a.z - b.z);
            if (level || ramp) {
                return edge.getPosition(graph, t).add(0, TrackRailSurface.surfaceHeight(edge.getTrackMaterial()), 0);
            }
        }
        // A curve is sampled many times in one pass. Discard these sections when the visualizer returns.
        if (surfaces.get() == null) surfaces.set(new IdentityHashMap<>());
        TrackGeometry geometry = surfaces.get().get(edge);
        if (geometry == null) {
            double length = edge.getLength();
            if (!Double.isFinite(length) || length <= 0) return null;
            geometry = new CreateTrackGeometry(graph, edge).sectionGeometry();
            surfaces.get().put(edge, geometry);
        }
        var point = geometry.sample(Math.clamp(t, 0.0, 1.0)).position();
        return new Vec3(point.x(), point.y(), point.z());
    }
}
