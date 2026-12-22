package willow.train.hexie.compat.create.signal;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.schedule.Schedule;
import com.simibubi.create.content.trains.schedule.destination.DestinationInstruction;
import com.simibubi.create.content.trains.signal.SignalBlock;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.signal.SignalEdgeGroup;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import com.simibubi.create.content.trains.station.GlobalStation;
import willow.train.hexie.compat.create.shadow.CreateShadowTrainManager;
import willow.train.hexie.compat.create.shadow.CreateWaypointSupport;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.createmod.catnip.data.Couple;
import net.createmod.catnip.data.Pair;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import willow.train.hexie.compat.create.blocks.CreateSignalAspects;
import willow.train.hexie.compat.create.railx.RailxCompat;
import willow.train.hexie.compat.create.shadow.RailwaysCompat;
import willow.train.hexie.compat.create.track.CreateTrackChanges;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge.CreateEdgeRef;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.spi.SignalAnchorFeed;
import willow.train.hexie.track.spi.StationDirectoryFeed;
import willow.train.hexie.traincontrol.cab.CtcsProfile;
import willow.train.hexie.traincontrol.cab.DmiState;
import willow.train.hexie.traincontrol.cab.StationStopControl;
import willow.train.hexie.traincontrol.cab.TrainControl;
import willow.train.hexie.traincontrol.ctcs2.CtcsControl;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed;

/**
 * Pure SPI signal &amp; station dispatch bridge synchronizing Create {@link SignalBoundary} and
 * {@link GlobalStation} edge points into HeXie's {@link SignalAnchorFeed} / {@link StationDirectoryFeed},
 * and supplying live {@link ExternalDispatchFeed.RouteObservation} snapshots for trains running on
 * Create track routes.
 *
 * <p>Returns {@code null} from {@link #observe(UUID, int)} whenever a train's active route contains
 * no Create edges, allowing HeXie's default {@code Z1SignalRouteObserver} to run untouched.</p>
 */
public final class CreateSignalDispatchBridge implements ExternalDispatchFeed {
    private static final int POINT_BATCH_TICKS = 20;
    private static final double MAX_LOOKAHEAD_METERS = 16000.0;

    private static final CreateSignalDispatchBridge INSTANCE = new CreateSignalDispatchBridge();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);


    private static final Map<UUID, Long> LAST_WAYSIDE_PUBLISH_SIG = new ConcurrentHashMap<>();

    private static int tickCounter = 0;
    private static long lastTrackSyncGen = Long.MIN_VALUE;
    private static long previewRevision;

    private record AheadSignal(
            String id,
            UUID boundaryId,
            boolean primary,
            double aheadM,
            boolean blocked,
            boolean linked) {
        CtcsControl.Section section(boolean occupied) {
            return new CtcsControl.Section(id, aheadM,
                    occupied ? CtcsControl.Occupancy.BLOCKED : CtcsControl.Occupancy.CLEAR, linked);
        }
    }

    private static AheadSignal readSignal(GlobalRailwayManager railways, UUID trainId, TrackEdgePoint point,
                                          TrackNode entering, TrackNode leaving, double aheadM) {
        if (RailwaysCompat.buffer(point)) return buffer(point, aheadM);
        if (!(point instanceof SignalBoundary signal) || !signal.canNavigateVia(entering)) return null;
        boolean primary = signal.isPrimary(entering);
        if (signal.blockEntities.get(primary).isEmpty()) return null;
        boolean blocked = isSignalBlocked(railways, signal, entering, leaving, trainId);
        boolean linked = signal.types.get(primary) == SignalBlock.SignalType.CROSS_SIGNAL;
        UUID group = signal.getGroup(entering);
        String id = (group == null ? signal.id : group).toString();
        return new AheadSignal(id, signal.id, primary, aheadM, blocked, linked);
    }

    private CreateSignalDispatchBridge() {}

    public static double firstStopOnEdge(UUID trainId, String dimension, DirectedEdge edge,
                                         double length, double from, double to) {
        var ref = CreateTrackGraphBridge.lookupEdge(dimension, edge.edgeId()).orElse(null);
        if (ref == null || ref.edge().getEdgeData() == null) return Double.NaN;
        var points = ref.edge().getEdgeData().getPoints();
        if (points.isEmpty()) return Double.NaN;
        boolean forward = edge.direction() == Direction.FORWARD;
        var entering = forward ? ref.to() : ref.from();
        var leaving = forward ? ref.from() : ref.to();
        double nearest = Double.POSITIVE_INFINITY;
        var curve = CreatePointDirectory.curveTable(dimension, edge.edgeId(), ref);
        for (TrackEdgePoint point : points) {
            double s = CreatePointDirectory.pointArcLengthOnHexieEdge(ref, length, curve, point);
            double distance = forward ? s : length - s;
            if (distance < from - 1e-7 || distance > to || distance >= nearest) continue;
            if (RailwaysCompat.buffer(point)
                    || (point instanceof SignalBoundary signal && signal.canNavigateVia(entering)
                        && CreateShadowTrainManager.shadowTrain(trainId).map(t -> t.strictSignals).orElse(false)
                        && isSignalBlocked(Create.RAILWAYS, signal, entering, leaving, trainId))) {
                nearest = Math.max(from, distance);
            }
        }
        return Double.isFinite(nearest) ? nearest : Double.NaN;
    }

    private static AheadSignal buffer(TrackEdgePoint point, double distance) {
        return new AheadSignal("railways:buffer/" + point.id, point.id, false, distance, true, false);
    }

    /** Registers Create signal/station change handling and installs this {@link ExternalDispatchFeed} (idempotent). */
    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        NeoForgeCabBridge.setExternalDispatchFeed(INSTANCE);
        NeoForge.EVENT_BUS.addListener(CreateSignalDispatchBridge::onServerTickPost);
        NeoForge.EVENT_BUS.addListener(CreateSignalDispatchBridge::onServerStopping);
    }

    private static void onServerTickPost(ServerTickEvent.Post event) {
        tickCounter++;
        long trackGen = CreateTrackGraphBridge.syncGeneration();
        if (trackGen != lastTrackSyncGen || tickCounter % POINT_BATCH_TICKS == 0) {
            CreatePointDirectory.sync(CreateTrackChanges.takePointGraphs(), CreateTrackChanges::previewChanged);
            lastTrackSyncGen = trackGen;
        }
        for (String dim : CreateTrackChanges.takeSwitchDimensions()) {
            var network = NeoForgeHexieServerState.trackNetwork(dim);
            if (network != null) network.invalidateConnections();
        }
        var changed = CreateTrackChanges.takePreviewDimensions();
        if (!changed.isEmpty()) {
            CreateLookahead.invalidate(changed);
            // Native waypoint searches can cross portals, unlike the manual single-level preview.
            previewRevision++;
        }
    }

    /** Drop per-train lookahead and lamp observations as soon as a consist disappears. */
    public static void forgetTrain(UUID trainId) {
        if (trainId == null) return;
        CreateLookahead.forget(trainId);
        if (LAST_WAYSIDE_PUBLISH_SIG.remove(trainId) == null) return;
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server != null && server.overworld() != null) {
            CreateSignalAspects.publish(server.overworld(), trainId, List.of());
        }
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        CreatePointDirectory.clear();
        TRAFFIC.clear();
        CreateLookahead.clear();
        LAST_WAYSIDE_PUBLISH_SIG.clear();
        tickCounter = 0;
        lastTrackSyncGen = Long.MIN_VALUE;
        previewRevision = 0L;
    }

    /** The bound route and its extension share one ordering and stopping rule. */
    private static final class RouteScan {
        private static final double JOINT_EPSILON = 1e-6;
        private static final Comparator<AheadSignal> BY_DISTANCE = Comparator.comparingDouble(AheadSignal::aheadM);
        private final String dimension;
        private final GlobalRailwayManager railways;
        private final UUID trainId;
        private final DoubleArrayList wheelDistances = new DoubleArrayList();
        private final List<AheadSignal> signals = new ArrayList<>();
        private GlobalStation nearest;
        private double stationDistanceM = Double.POSITIVE_INFINITY;

        RouteScan(String dimension, GlobalRailwayManager railways, UUID trainId) {
            this.dimension = dimension;
            this.railways = railways;
            this.trainId = trainId;
        }

        /** Distances on the bound route and the preview share the leading bogey as their origin. */
        void collect(TrainSimulationWorld.ConsistState state, RouteBinding.Section section,
                     double head, int step, Long2ObjectOpenHashMap<Wheel> traffic) {
            var binding = state.routeBinding();
            var route = binding.route();
            var edges = binding.edges();
            boolean forward = step > 0;
            int tail = forward ? section.last() : section.first();
            for (int i = section.head(); i != tail + step; i += step) {
                DirectedEdge edge = forward ? edges.get(i) : edges.get(i).reverse();
                double length = route.segmentLength(i);
                double start = forward ? route.segmentStart(i) - head : head - route.segmentStart(i) - length;
                if (start > MAX_LOOKAHEAD_METERS) return;
                boolean stop = visit(edge, length, start, true);
                occupy(edge, length, start, traffic.get(edge.edgeId()));
                if (stop) return;
            }

            // A hybrid route with a known change of backend must end its Create preview here.
            if (binding.network() == null || tail != (forward ? edges.size() - 1 : 0)) return;
            double end = route.segmentStart(tail) + (forward ? route.segmentLength(tail) : 0);
            double distance = Math.abs(end - head);
            if (distance >= MAX_LOOKAHEAD_METERS) return;
            DirectedEdge exit = forward ? edges.get(tail) : edges.get(tail).reverse();
            var preview = CreateLookahead.from(trainId, dimension, binding.network(),
                    exit, step * state.manualSteer(), MAX_LOOKAHEAD_METERS - distance);
            extend(preview, distance, edges, section, traffic);
        }

        private void extend(CreateLookahead preview, double distance, List<DirectedEdge> edges,
                            RouteBinding.Section section, Long2ObjectOpenHashMap<Wheel> traffic) {
            // Stop on the first return to the bound route, including edges without points.
            double limit = MAX_LOOKAHEAD_METERS - distance;
            for (int i = section.first(); i <= section.last(); i++) {
                var overlap = preview.leg(edges.get(i).edgeId());
                if (overlap != null) limit = Math.min(limit, overlap.start());
            }
            for (var leg : preview.pointLegs()) {
                if (leg.start() >= limit || visit(leg.edge(), leg.length(), distance + leg.start(), false)) break;
            }
            var wheels = traffic.long2ObjectEntrySet().fastIterator();
            while (wheels.hasNext()) {
                var entry = wheels.next();
                var leg = preview.leg(entry.getLongKey());
                if (leg != null && leg.start() < limit) {
                    occupy(leg.edge(), leg.length(), distance + leg.start(), entry.getValue());
                }
            }
        }

        private void occupy(DirectedEdge edge, double length, double start, Wheel wheels) {
            for (Wheel wheel = wheels; wheel != null; wheel = wheel.next) {
                if (trainId.equals(wheel.train)) continue;
                double arc = Math.clamp(wheel.arc, 0.0, length);
                double distance = start + (edge.direction() == Direction.FORWARD ? arc : length - arc);
                if (distance >= -JOINT_EPSILON && distance <= MAX_LOOKAHEAD_METERS) {
                    wheelDistances.add(distance);
                }
            }
        }

        // The same joint can be the end of one train's edge and the start of another's.
        // Resolve occupancy only after the first signal on the next edge has been collected.
        private double firstOccupied() {
            double first = signals.getFirst().aheadM() - JOINT_EPSILON;
            double nearest = Double.POSITIVE_INFINITY;
            for (int i = 0; i < wheelDistances.size(); i++) {
                double distance = wheelDistances.getDouble(i);
                if (distance >= first) nearest = Math.min(nearest, distance);
            }
            return nearest;
        }

        List<CtcsControl.Section> sections() {
            if (signals.isEmpty()) return List.of();
            double firstOccupiedM = firstOccupied();
            List<CtcsControl.Section> sections = new ArrayList<>(signals.size());
            for (int i = 0; i < signals.size(); i++) {
                AheadSignal signal = signals.get(i);
                // The next signal owns its exact joint. A bogey before the first signal is outside the preview.
                double end = i + 1 < signals.size() ? signals.get(i + 1).aheadM() : Double.POSITIVE_INFINITY;
                boolean blocked = signal.blocked() || firstOccupiedM < end - JOINT_EPSILON;
                sections.add(signal.section(blocked));
                if (blocked) break;
            }
            return sections;
        }

        boolean visit(DirectedEdge edge, double lengthM, double startM, boolean onRoute) {
            CreateEdgeRef ref = CreateTrackGraphBridge.lookupEdge(dimension, edge.edgeId()).orElse(null);
            if (ref == null) return false;
            var data = ref.edge().getEdgeData();
            if (data == null || data.getPoints().isEmpty()) return false;
            boolean along = edge.direction() == Direction.FORWARD;
            TrackNode entering = along ? ref.to() : ref.from();
            TrackNode leaving = along ? ref.from() : ref.to();
            int first = signals.size();
            var curve = CreatePointDirectory.curveTable(dimension, edge.edgeId(), ref);
            for (TrackEdgePoint point : data.getPoints()) {
                double s = CreatePointDirectory.pointArcLengthOnHexieEdge(ref, lengthM, curve, point);
                double aheadM = startM + (along ? s : lengthM - s);
                if (onRoute && point instanceof GlobalStation station
                        && Math.abs(aheadM) <= StationStopControl.ARRIVAL_DISTANCE_M
                        && Math.abs(aheadM) < Math.abs(stationDistanceM)
                        && station.canApproachFrom(entering)) {
                    nearest = station;
                    stationDistanceM = aheadM;
                }
                if (!(aheadM >= 0.0 && aheadM <= MAX_LOOKAHEAD_METERS)) continue;
                var signal = readSignal(railways, trainId, point, entering, leaving, aheadM);
                if (signal != null) signals.add(signal);
            }

            // Create's point order may be opposite to the train's direction.
            if (signals.size() - first > 1) signals.subList(first, signals.size()).sort(BY_DISTANCE);
            for (int i = first; i < signals.size(); i++) {
                if (!signals.get(i).blocked()) continue;
                if (i + 1 < signals.size()) signals.subList(i + 1, signals.size()).clear();
                return true;
            }
            return false;
        }

        StationStopControl.StationObservation stationObservation() {
            return CreateSignalDispatchBridge.stationObservation(nearest, stationDistanceM);
        }
    }

    @Override
    public RouteObservation observe(UUID trainId, int cabDirection) {
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null || trainId == null) return null;
        var state = sim.runtimeState(trainId).orElse(null);
        if (state == null || state.routeBinding() == null) return null;
        double head = state.headDistanceM(cabDirection);
        var section = state.routeBinding().sectionAt(head, cabDirection, CreateTrackGraphBridge::isCreateEdge);
        if (section == null) return null;

        String dim = CreateTrackGraphBridge.normalizeDimension(state.dimensionId());
        HexieShadowTrain shadow = CreateShadowTrainManager.shadowTrain(trainId).orElse(null);
        if (hasNavigation(shadow)) {
            RouteObservation active = observeShadowNavigation(dim, trainId, shadow, cabDirection);
            if (active != null) return active;
        }

        RouteScan scan = new RouteScan(dim, Create.RAILWAYS, trainId);
        scan.collect(state, section, head, cabDirection < 0 ? -1 : 1, traffic(sim, state.dimensionId()));
        var sections = scan.sections();
        publishWaysideAspects(dim, trainId, scan.signals, sections);

        double limit = shadow == null ? TrainControl.LINE_SPEED_LIMIT_KMH : shadow.lineSpeedLimitKmh();
        boolean conflict = shadow != null && shadow.timetableConflict;
        boolean blocked = !sections.isEmpty() && sections.getLast().occupancy() == CtcsControl.Occupancy.BLOCKED;
        String status = conflict ? "Create / 多时刻表冲突" : blocked ? "Create / 前方待信号" : "Create";
        return new RouteObservation(null, "", status, "", "", "", sections, List.of(),
                false, false, !conflict, scan.stationObservation(), true, limit);
    }

    private static boolean hasNavigation(HexieShadowTrain train) {
        return train != null && !train.cabConflict && !train.timetableConflict
                && train.graph != null && !train.carriages.isEmpty()
                && (!train.hasEnabledHexieCab || train.detailedCabMode || train.approachingStation)
                && (train.navigation.destination != null || train.runtime.getSchedule() != null
                    || train.waypointTransitionActive || train.stationStop.state().waitingForDeparture());
    }

    private record Wheel(UUID train, double arc, Wheel next) {}
    private record Placement(UUID train, RouteBinding binding, Solution solution) {}

    // The server reads many cabs between solves. Share the canonical wheel positions,
    // but exclude the observing train only when following its route. Placement and
    // route are immutable and can be replaced even within a tick (split or rebind).
    private static final Map<String, Traffic> TRAFFIC = new HashMap<>();

    private static final class Traffic {
        final List<Placement> trains = new ArrayList<>();
        final Long2ObjectOpenHashMap<Wheel> byEdge = new Long2ObjectOpenHashMap<>();

        boolean current(TrainSimulationWorld sim, String dimension) {
            int i = 0;
            for (var state : sim.allRuntimeStates()) {
                if (state.routeBinding() == null || !dimension.equals(state.dimensionId())) continue;
                if (i == trains.size()) return false;
                var prior = trains.get(i++);
                if (!prior.train.equals(state.trainId()) || prior.binding != state.routeBinding()
                        || prior.solution != state.runtime().placement()) return false;
            }
            return i == trains.size();
        }
    }

    private static Long2ObjectOpenHashMap<Wheel> traffic(TrainSimulationWorld sim, String dimension) {
        var previous = TRAFFIC.get(dimension);
        if (previous != null && previous.current(sim, dimension)) return previous.byEdge;
        var traffic = new Traffic();
        for (var state : sim.allRuntimeStates()) {
            var binding = state.routeBinding();
            if (binding == null || !dimension.equals(state.dimensionId())) continue;
            var placement = state.runtime().placement();
            traffic.trains.add(new Placement(state.trainId(), binding, placement));
            for (var bogey : placement.bogeyPositions().values()) {
                var position = binding.locateEdge(bogey.distance());
                long edge = position.edgeId();
                traffic.byEdge.put(edge, new Wheel(state.trainId(), position.edgeArcLengthM(), traffic.byEdge.get(edge)));
            }
        }
        TRAFFIC.put(dimension, traffic);
        return traffic.byEdge;
    }

    /**
     * Observes upcoming Create signals, scheduled stopping station, and Steam 'n' Rails waypoints
     * along {@link HexieShadowTrain}'s live {@code Navigation} / {@code ScheduleRuntime}.
     * Never fabricates a station target when no schedule or explicit approach destination is active.
     */
    private static RouteObservation observeShadowNavigation(
            String dim, UUID trainId, HexieShadowTrain shadow, int cabDirection) {
        Schedule schedule = shadow.runtime.getSchedule();
        var nav = shadow.navigation;
        GlobalStation destination = nav.destination;
        boolean waypoint = CreateWaypointSupport.currentInstruction(shadow);
        var preview = shadow.waypointPreview(CreateTrackGraphBridge.syncGeneration(), previewRevision);
        GlobalStation stop = waypoint ? (preview == null ? null : preview.station()) : destination;
        int direction = destination != null ? (nav.destinationBehindTrain ? -1 : 1) : 0;
        boolean forward = direction == 0 ? cabDirection >= 0 : direction > 0;
        var start = forward ? shadow.carriages.getFirst().getLeadingPoint() : shadow.carriages.getLast().getTrailingPoint();
        if (start == null || start.edge == null) return null;

        var scan = new NavigationScan(trainId, stop);
        if (preview != null && forward == (preview.direction() > 0)) {
            preview.traverse(MAX_LOOKAHEAD_METERS, scan);
        } else if (destination != null) {
            var scout = CreateWaypointSupport.copyPoint(start);
            double range = Math.min(MAX_LOOKAHEAD_METERS, Math.max(0.0, nav.distanceToDestination) + 50.0);
            scout.travel(RailxCompat.connected(shadow.graph), range * direction, nav.controlSignalScout(),
                    scan, scout.ignoreTurns());
        } else {
            return null;
        }
        publishWaysideAspects(dim, trainId, scan.signals, scan.sections);
        // The live destination distance belongs to the waypoint, never to the scheduled stop beyond it.
        var arrival = waypoint ? null : stationObservation(stop, nav.distanceToDestination);
        double limit = shadow.lineSpeedLimitKmh();
        return new RouteObservation(
                scan.target(waypoint, nav.distanceToDestination),
                stationLabel(shadow, schedule, stop, waypoint),
                scan.blocked ? "Create / 前方待信号" : "Create",
                shadow.displayTrainTitle != null ? shadow.displayTrainTitle : "",
                "", "", scan.sections, List.of(), destination != null && !shadow.cabConflict,
                shadow.waypointTransitionActive, shadow.departurePermitted(), arrival, true, limit, direction);
    }

    private static String stationLabel(HexieShadowTrain train, Schedule schedule, GlobalStation stop, boolean waypoint) {
        if (stop != null && stop.name != null) return stop.name;
        if (waypoint) return CreateWaypointSupport.nextStationLabel(train);
        int entry = train.runtime.currentEntry;
        return schedule != null && entry >= 0 && entry < schedule.entries.size()
                && schedule.entries.get(entry).instruction instanceof DestinationInstruction di ? di.getFilter() : "";
    }

    private static StationStopControl.StationObservation stationObservation(GlobalStation stop, double distance) {
        if (stop == null || stop.id == null || !Double.isFinite(distance)
                || Math.abs(distance) > StationStopControl.ARRIVAL_DISTANCE_M) return null;
        return new StationStopControl.StationObservation(
                stop.id.toString(), stop.name != null ? stop.name : "", distance);
    }

    private static final class NavigationScan implements TravellingPoint.IEdgePointListener {
        private final UUID trainId;
        private final GlobalStation stop;
        private final List<AheadSignal> signals = new ArrayList<>();
        private final List<CtcsControl.Section> sections = new ArrayList<>();
        private boolean blocked;
        private double stationDistance = Double.NaN;

        NavigationScan(UUID trainId, GlobalStation stop) {
            this.trainId = trainId;
            this.stop = stop;
        }

        @Override
        public boolean test(Double distance, Pair<TrackEdgePoint, Couple<TrackNode>> event) {
            if (distance > MAX_LOOKAHEAD_METERS) return true;
            var entering = event.getSecond().getSecond();
            var point = event.getFirst();
            if (stop != null && point == stop && stop.canApproachFrom(entering)) {
                stationDistance = distance;
                return true;
            }
            var signal = readSignal(Create.RAILWAYS, trainId, point, entering, event.getSecond().getFirst(), distance);
            if (signal == null) return false;
            signals.add(signal);
            sections.add(signal.section(signal.blocked()));
            blocked = signal.blocked();
            return blocked;
        }

        DmiState.Target target(boolean waypoint, double nativeDistance) {
            if (stop == null) return null;
            double distance = stationDistance;
            if (!Double.isFinite(distance)) {
                if (waypoint || !Double.isFinite(nativeDistance) || nativeDistance < -StationStopControl.ARRIVAL_DISTANCE_M
                        || nativeDistance > MAX_LOOKAHEAD_METERS) return null;
                distance = Math.max(0.0, nativeDistance);
            }
            return new DmiState.Target(DmiState.TargetKind.STATION, stop.name != null ? stop.name : "", distance, 0.0);
        }
    }

    private static void publishWaysideAspects(
            String dim, UUID trainId, List<AheadSignal> signals, List<CtcsControl.Section> sections) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        ResourceLocation dimLoc = ResourceLocation.tryParse(dim);
        if (dimLoc == null) return;
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimLoc));
        if (level == null) return;
        if (sections.isEmpty()) {
            LAST_WAYSIDE_PUBLISH_SIG.remove(trainId);
            CreateSignalAspects.publish(level, trainId, List.of());
            return;
        }
        List<CtcsProfile.Code> codes = CtcsControl.codesAtSignals(sections);
        int count = Math.min(codes.size(), signals.size());
        long sig = 17L * count;
        for (int i = 0; i < count; i++) {
            AheadSignal s = signals.get(i);
            sig = sig * 31L + s.boundaryId().hashCode();
            sig = sig * 31L + (s.primary() ? 1 : 0);
            sig = sig * 31L + codes.get(i).ordinal();
            sig = sig * 31L + Math.round(s.aheadM() * 0.25); // 4m quantization for distant lamp refresh
        }
        Long prevSig = LAST_WAYSIDE_PUBLISH_SIG.get(trainId);
        if (prevSig != null && prevSig.longValue() == sig && (tickCounter & 3) != 0) {
            return;
        }
        LAST_WAYSIDE_PUBLISH_SIG.put(trainId, sig);
        List<CreateSignalAspects.Lamp> lamps = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            AheadSignal s = signals.get(i);
            if (s.id().startsWith("railways:buffer/")) continue;
            lamps.add(new CreateSignalAspects.Lamp(s.boundaryId(), s.primary(), s.aheadM(), codes.get(i)));
        }
        CreateSignalAspects.publish(level, trainId, lamps);
    }

    private static boolean isSignalBlocked(
            GlobalRailwayManager railways,
            SignalBoundary signal,
            TrackNode enteringNode,
            TrackNode leavingNode,
            UUID selfTrainId) {
        if (signal.isForcedRed(enteringNode)) {
            return true;
        }
        UUID enteringGroupId = signal.getGroup(enteringNode);
        UUID leavingGroupId = signal.getGroup(leavingNode);
        if (enteringGroupId == null || enteringGroupId.equals(leavingGroupId)) {
            // Invalid signal loop or unresolved group -> fail-safe STOP.
            return true;
        }
        if (railways == null || railways.signalEdgeGroups == null) {
            return false;
        }
        SignalEdgeGroup group = railways.signalEdgeGroups.get(enteringGroupId);
        if (group == null) {
            return true;
        }
        return CreateOccupancyBridge.isGroupOccupiedByOther(group, selfTrainId);
    }
}
