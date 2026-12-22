package willow.train.hexie.compat.create.railx;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageSyncData;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import willow.train.hexie.compat.create.track.CreateTrackGeometry;
import willow.train.hexie.compat.create.track.TrackRailSurface;

/**
 * Zero-RailX-import facade guarding all optional RailX integration points so the Create compat
 * module remains 100% functional when RailX is not installed.
 */
public final class RailxCompat {
    private static final String MOD_ID = "railx";

    private RailxCompat() {}

    public static boolean isLoaded() {
        return ModList.get() != null && ModList.get().isLoaded(MOD_ID);
    }

    public static void registerTracks(IEventBus modBus) {
        if (isLoaded()) {
            RailxTracks.registerAll(modBus);
        }
    }

    public static void registerClient(IEventBus modBus) {
        if (isLoaded()) {
            modBus.register(RailxBallastModels.class);
        }
    }

    public static Block[] allRailxTrackBlocks() {
        return isLoaded() ? RailxTracks.allTrackBlocks() : new Block[0];
    }

    public static boolean isFlexible(BlockState state) {
        return state != null && isLoaded() && RailxTracks.isFlexible(state);
    }

    public static TrackRailSurface.Section flexibleSection(
            Vec3 base, Vec3 tangent, Vec3 normal, double along, double surfaceHeight) {
        return RailxTrackCompatibility.flexibleSection(base, tangent, normal, along, surfaceHeight);
    }

    public static Vec3 straightEndpoint(TrackGraph graph, TrackEdge edge, boolean first) {
        return straightEndpoint(graph, physicalGraph(graph, edge), edge, first);
    }

    public static Vec3 straightEndpoint(TrackGraph graph, TrackGraph owner, TrackEdge edge, boolean first) {
        return isLoaded()
                ? CreateTrackGeometry.straightEndpoint(graph, owner, edge, first)
                : edge.getPosition(graph, first ? 0.0 : 1.0);
    }

    /** Resolve the physical graphs listed by CreateRoutePersistence, in their saved order. */
    public static TrackGraph savedGraph(List<TrackGraph> graphs) {
        return graphs.size() == 1 || !isLoaded() ? graphs.getFirst() : RailxTrackCompatibility.merged(graphs);
    }

    public static TrackGraph connected(TrackGraph graph) {
        if (graph == null || !isLoaded()) {
            return graph;
        }
        GlobalRailwayManager railways = Create.RAILWAYS;
        return railways == null ? graph : RailxTrackCompatibility.connected(railways, graph);
    }

    public static TrackGraph connected(GlobalRailwayManager manager, TrackGraph graph) {
        if (graph == null || manager == null || !isLoaded()) {
            return graph;
        }
        return RailxTrackCompatibility.connected(manager, graph);
    }

    public static TrackGraph physicalGraph(TrackGraph graph, TrackEdge edge) {
        return isLoaded() ? RailxTrackCompatibility.physicalGraph(graph, edge) : graph;
    }

    public static TrackNode canonical(TrackGraph graph, TrackNode node) {
        return (isLoaded() && graph != null && node != null)
                ? RailxTrackCompatibility.canonical(graph, node)
                : node;
    }

    public static boolean sameNetwork(TrackGraph first, TrackGraph second) {
        return first == second
                || (first != null && second != null && isLoaded()
                        && RailxTrackCompatibility.sameNetwork(first, second));
    }

    /** The graph reached through this particular boundary, if any. */
    public static UUID splitTarget(TrackNode node) {
        return isLoaded() ? RailxTrackCompatibility.splitTarget(node) : null;
    }

    public static List<UUID> graphIds(TrackGraph graph) {
        if (graph == null) {
            return List.of();
        }
        return isLoaded() ? RailxTrackCompatibility.graphIds(graph) : List.of(graph.id);
    }

    public static TravellingPoint createPoint(
            TrackGraph graph, TrackNode from, TrackNode to, TrackEdge edge,
            double position, boolean upsideDown) {
        TravellingPoint point = new TravellingPoint(from, to, edge, position, upsideDown);
        return isLoaded() ? RailxTrackCompatibility.point(graph, point) : point;
    }

    public static TravellingPoint copyPoint(TravellingPoint source) {
        if (source == null) {
            return null;
        }
        return isLoaded()
                ? RailxTrackCompatibility.copyPoint(source)
                : new TravellingPoint(source.node1, source.node2, source.edge, source.position, source.upsideDown);
    }

    public static void setDestinationGraph(TravellingPoint point, TrackGraph physicalGraph) {
        if (isLoaded() && point != null && physicalGraph != null) {
            RailxTrackCompatibility.setDestinationGraph(point, physicalGraph);
        }
    }

    public static void copyPointState(TravellingPoint source, TravellingPoint target) {
        if (isLoaded() && source != null && target != null) {
            RailxTrackCompatibility.copyPointState(source, target);
        }
    }

    public static void synchronizeGraph(Train train) {
        if (isLoaded() && train != null) {
            RailxTrackCompatibility.synchronizeGraph(train);
        }
    }

    public static void synchronizePose(Carriage.DimensionalCarriageEntity dimensional, double rollRadians) {
        if (isLoaded() && dimensional != null) {
            RailxTrackCompatibility.synchronizePose(dimensional, rollRadians);
        }
    }

    public static void prepareClientSync(CarriageSyncData data, TrackGraph graph) {
        if (isLoaded() && data != null && graph != null) {
            RailxTrackCompatibility.prepareClientSync(data, graph);
        }
    }

    public static void clientPointsApplied(Carriage carriage, TrackGraph graph) {
        if (isLoaded() && carriage != null && graph != null) {
            RailxTrackCompatibility.clientPointsApplied(carriage, graph);
        }
    }
}
