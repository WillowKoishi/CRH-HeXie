package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.Create;
import com.simibubi.create.content.contraptions.minecart.TrainCargoManager;
import com.simibubi.create.content.decoration.slidingDoor.DoorControl;
import com.simibubi.create.content.decoration.slidingDoor.SlidingDoorBlock;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.entity.Navigation;
import com.simibubi.create.content.trains.entity.RemoveTrainPacket;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TrainStatus;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.foundation.utility.CreateLang;
import com.simibubi.create.content.trains.graph.DiscoveredPath;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.schedule.Schedule;
import com.simibubi.create.content.trains.schedule.ScheduleRuntime;
import com.simibubi.create.content.trains.schedule.destination.DestinationInstruction;
import com.simibubi.create.content.trains.schedule.destination.ScheduleInstruction;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.signal.SignalEdgeGroup;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.simibubi.create.content.trains.station.StationBlockEntity;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.createmod.catnip.data.Couple;
import net.createmod.catnip.data.Pair;
import net.createmod.catnip.platform.CatnipServices;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.compat.create.cee.CeeCompat;
import willow.train.hexie.compat.create.railx.RailxCompat;
import willow.train.hexie.compat.create.signal.CreateOccupancyBridge;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge.CreateEdgeRef;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.InteractMsg;
import willow.train.hexie.mc.neoforge1211.base.BlockEntityEditMenu;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.consist.ConsistSavedData;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeCarriageInteractionAdapter;
import willow.train.hexie.mc.neoforge1211.consist.ServerCarriagePlayerManager;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.dynamics.TractionPowerSources;
import willow.train.hexie.running.feedback.ConsistMotionStep;
import willow.train.hexie.running.feedback.TrainMotionFeedbackSink;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.RouteCursor;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.spi.AutomationBackend;
import willow.train.hexie.track.spi.StationDirectoryFeed;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager.ConsoleKey;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager.DeskTimetableView;
import willow.train.hexie.traincontrol.cab.StationStopControl;

/**
 * Central passive Create shadow-train manager driven strictly one-way by HeXie Z2/Z3.
 *
 * <p>Maintains one {@link HexieShadowTrain} per Create-track V3 consist in {@code Create.RAILWAYS.trains},
 * sweeps its {@link TravellingPoint}s across Create's {@link TrackGraph} on every {@link ConsistMotionStep},
 * hosts selective {@link ShadowCarriageContraption} + {@link ShadowCarriageEntity} actors for Create &amp;
 * third-party addons, runs Create's native {@link ScheduleRuntime} + {@link Navigation}, and feeds route
 * plans &amp; dispatch observations back into V3 Z3/Z5 without ever letting Create own lifecycle or physics.</p>
 */
public final class CreateShadowTrainManager implements TrainMotionFeedbackSink, AutomationBackend {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Create-Shadow");
    private static final double DEFAULT_SERVICE_DECEL_MPS2 = 0.8;
    private static final double RESERVATION_MARGIN_M = 20.0;
    private static final double STOP_SPEED_EPS = 1e-4;

    private static final CreateShadowTrainManager INSTANCE = new CreateShadowTrainManager();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);

    private static final Map<UUID, ShadowRecord> SHADOWS = new ConcurrentHashMap<>();
    // Index only active Create-track carriages. The dynamics solver queries by HeXie carriage UUID.
    private static final Map<UUID, Carriage> SHADOW_CARRIAGES = new ConcurrentHashMap<>();
    // Local assemblies never appear in the Create registry, occupancy reports or schedule queries.
    private static final Map<UUID, ShadowRecord> LOCAL_ASSEMBLIES = new ConcurrentHashMap<>();

    private static ShadowRecord assembly(UUID id) {
        var shadow = SHADOWS.get(id);
        return shadow != null ? shadow : LOCAL_ASSEMBLIES.get(id);
    }
    private static final Set<UUID> PENDING_REBUILDS = ConcurrentHashMap.newKeySet();

    private static final class ShadowCarriageBinding {
        final UUID carriageId;
        final int index;
        final Carriage createCarriage;
        final ShadowCarriageContraption contraption;
        final TrainCargoManager cargo;
        long managedContentHash;
        Pose pose;
        ShadowCarriageEntity entity;

        ShadowCarriageBinding(
                UUID carriageId,
                int index,
                Carriage createCarriage,
                ShadowCarriageContraption contraption,
                TrainCargoManager cargo) {
            this.carriageId = carriageId;
            this.index = index;
            this.createCarriage = createCarriage;
            this.contraption = contraption;
            this.cargo = cargo;
        }
    }

    private static final class ShadowRecord {
        final UUID trainId;
        final HexieShadowTrain train;
        final List<ShadowCarriageBinding> carriages;
        final int topologyHash;
        String dimensionId;
        ConsoleKey boundConsoleKey;
        UUID resumeDestination;
        CompoundTag suspendedNative;
        ShadowTrainSavedData savedData;
        boolean lastPersistedPaused;
        boolean lastPersistedCompleted;
        long lastProgressTick;
        CompoundTag lastLoadedDefinition = new CompoundTag();
        boolean hadLoadedConsoleSchedule = false;
        boolean pausedBeforeConflict = false;
        final Set<UUID> conflictNotifiedPlayers = new HashSet<>();
        boolean hadApproachingLastTick = false;
        String lastSyncedTrainName = "";
        long lastConsoleSpaceFingerprint = Long.MIN_VALUE;
        int lastPersistedEntry = Integer.MIN_VALUE;
        String lastPersistedState = "";
        String lastPersistedTitle = "";
        double lastPersistedThrottle = Double.NaN;
        long lastEntityCargoSyncTick = Long.MIN_VALUE;
        boolean pointsSnapped = false;
        long lastSpeedLimitMetaRev = Long.MIN_VALUE;
        double lastSpeedLimitThrottle = Double.NaN;
        double cachedResolvedLimitKmh = Double.NaN;
        List<Couple<TrackNode>> cachedNavPathRef;
        int cachedNavPathSize = -1;
        Couple<TrackNode> cachedNavPathHead;
        Couple<TrackNode> cachedNavPathTail;
        long cachedNavPathTrackGen = Long.MIN_VALUE;
        List<DirectedEdge> cachedPlannedHexieEdges = List.of();
        List<DirectedEdge> publishedPlan = List.of();
        long lastReserveTick = Long.MIN_VALUE;
        TrackEdge lastReserveLeadEdge;
        GlobalStation lastReserveDest;
        long lastPassengerCountTick = Long.MIN_VALUE;
        Schedule lastDisplaySchedule;
        int lastDisplayEntry = Integer.MIN_VALUE;
        String lastDisplayTitle = "";

        ShadowRecord(UUID trainId, HexieShadowTrain train, List<ShadowCarriageBinding> carriages,
                     int topologyHash, String dimensionId) {
            this.trainId = trainId;
            this.train = train;
            this.carriages = carriages;
            this.topologyHash = topologyHash;
            this.dimensionId = dimensionId;
            this.lastSyncedTrainName = ShadowTrainSavedData.plainName(train.name);
        }

        ShadowCarriageBinding findCarriage(UUID carriageId) {
            for (ShadowCarriageBinding b : carriages) {
                if (b.carriageId.equals(carriageId)) return b;
            }
            return null;
        }
    }

    private CreateShadowTrainManager() {}

    @Override
    public double firstStopOnEdge(UUID trainId, String dimension, DirectedEdge edge,
                                  double length, double from, double to) {
        return willow.train.hexie.compat.create.signal.CreateSignalDispatchBridge.firstStopOnEdge(
                trainId, dimension, edge, length, from, to);
    }

    public static CreateShadowTrainManager instance() {
        return INSTANCE;
    }

    public static void register() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        NeoForgeHexieServerState.addMotionFeedbackSink(INSTANCE);
        if (CeeCompat.isLoaded()) {
            TractionPowerSources.register((CarriageBlockSpace space) ->
                    CeeCompat.hasLinePower(SHADOW_CARRIAGES.get(space.spaceId())));
        }
        ConsistSavedData.setLegacyNameResolver(id ->
                ShadowTrainSavedData.legacyName(ServerLifecycleHooks.getCurrentServer(), id));
        NeoForgeCarriageInteractionAdapter.addExternalHandler(CreateShadowTrainManager::handleCreateBlockInteraction);
        NeoForgeCabBridge.setExternalPassengerDisplaySource(INSTANCE::readPassengerDisplay);
        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, CreateShadowTrainManager::onServerTickPost);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOW, CreateShadowTrainManager::onOverworldTickPost);
        // Flush actors and inventories before the platform releases its simulation and saved data.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, CreateShadowTrainManager::onServerStopping);
    }

    /** Returns the active passive {@link HexieShadowTrain} for {@code trainId}, if running on Create tracks. */
    public static boolean hasActiveShadows() {
        return !SHADOWS.isEmpty();
    }

    public static Optional<HexieShadowTrain> shadowTrain(UUID trainId) {
        if (trainId == null) return Optional.empty();
        ShadowRecord rec = SHADOWS.get(trainId);
        return rec == null ? Optional.empty() : Optional.of(rec.train);
    }

    /** Returns the cached CTCS power-fraction speed limit (km/h) for {@code trainId}, avoiding 20 Hz solver loops. */
    public static double cachedSpeedLimitKmh(
            UUID trainId, HexieShadowTrain shadow, TrainSimulationWorld sim) {
        if (shadow == null || sim == null || shadow.effectiveThrottle >= 0.999) {
            return willow.train.hexie.traincontrol.cab.TrainControl.LINE_SPEED_LIMIT_KMH;
        }
        ShadowRecord rec = trainId != null ? SHADOWS.get(trainId) : null;
        if (rec != null && Double.isFinite(rec.cachedResolvedLimitKmh)
                && Double.compare(rec.lastSpeedLimitThrottle, shadow.effectiveThrottle) == 0) {
            return rec.cachedResolvedLimitKmh;
        }
        return sim.resolvePowerFractionSpeedLimitKmh(
                trainId, shadow.effectiveThrottle,
                willow.train.hexie.traincontrol.cab.TrainControl.LINE_SPEED_LIMIT_KMH);
    }

    /** Checks whether a Create {@link SignalEdgeGroup} is occupied by any train other than {@code selfTrainId}. */
    public static boolean isGroupOccupiedByOther(SignalEdgeGroup group, UUID selfTrainId) {
        if (group == null) return false;
        ShadowRecord rec = selfTrainId != null ? SHADOWS.get(selfTrainId) : null;
        Train self = rec != null ? rec.train : null;
        return group.isOccupiedUnless(self);
    }

    /** Called by {@link CreateConsoleTimetableBridge} when a new shared ScheduleItem replaces all consist consoles. */
    public static void onConsistSharedScheduleReplaced(
            UUID trainId, UUID ownerCarriageId, Cell ownerCell, Schedule nextSchedule,
            HolderLookup.Provider registries, UUID playerId) {
        ShadowRecord rec = trainId != null ? SHADOWS.get(trainId) : null;
        if (rec == null) return;
        HexieShadowTrain train = rec.train;
        suspendNativeSchedule(rec, registries);
        rec.resumeDestination = null;
        rec.savedData.setDirty();
        train.timetableConflict = false;
        rec.conflictNotifiedPlayers.clear();
        train.navigation.cancelNavigation();
        train.stationStop.clear();
        train.waypointTransitionTicks = 0;
        train.waypointTransitionActive = false;
        if (train.owner == null) train.owner = playerId;
        train.runtime.setSchedule(nextSchedule, false);
        rec.hadLoadedConsoleSchedule = true;
        rec.lastPersistedEntry = Integer.MIN_VALUE;
        rec.lastLoadedDefinition = CreateConsoleTimetableBridge.definitionTag(nextSchedule.write(registries));
        rec.boundConsoleKey = ConsoleKey.carriage(rec.dimensionId, ownerCarriageId, ownerCell);
        rec.lastConsoleSpaceFingerprint = Long.MIN_VALUE;
        updatePassengerDisplayCache(train);
    }

    /** Called by {@link CreateConsoleTimetableBridge} when the shared consist schedule is extracted/cleared. */
    public static void onConsistSharedScheduleCleared(UUID trainId, HolderLookup.Provider registries) {
        ShadowRecord rec = trainId != null ? SHADOWS.get(trainId) : null;
        if (rec == null) return;
        HexieShadowTrain train = rec.train;
        rec.resumeDestination = null;
        rec.savedData.setDirty();
        train.timetableConflict = false;
        rec.conflictNotifiedPlayers.clear();
        train.navigation.cancelNavigation();
        train.stationStop.clear();
        train.waypointTransitionTicks = 0;
        train.waypointTransitionActive = false;
        clearConsoleSchedule(rec, registries);
        rec.lastConsoleSpaceFingerprint = Long.MIN_VALUE;
        updatePassengerDisplayCache(train);
    }

    /** Called by {@link CreateConsoleTimetableBridge} when extracting one conflicting schedule leaves a unique survivor. */
    public static void onConsistConflictResolved(
            UUID trainId, UUID survivorCarriageId, Cell survivorCell, CompoundTag survivorTag, HolderLookup.Provider registries) {
        ShadowRecord rec = trainId != null ? SHADOWS.get(trainId) : null;
        if (rec == null || survivorTag == null || survivorTag.isEmpty()) return;
        HexieShadowTrain train = rec.train;
        boolean wasConflicting = train.timetableConflict;
        train.timetableConflict = false;
        rec.conflictNotifiedPlayers.clear();
        if (!applyConsoleTagToRuntime(rec, survivorTag, registries)) return;
        if (wasConflicting) {
            train.runtime.paused = rec.pausedBeforeConflict;
        }
        rec.boundConsoleKey = ConsoleKey.carriage(rec.dimensionId, survivorCarriageId, survivorCell);
        rec.hadLoadedConsoleSchedule = true;
        rec.lastLoadedDefinition = CreateConsoleTimetableBridge.definitionTag(survivorTag);
        rec.lastConsoleSpaceFingerprint = Long.MIN_VALUE;
        updatePassengerDisplayCache(train);
    }

    /** Delegate the seat, interactor and mounted storage precedence to Create itself. */
    private static boolean handleCreateBlockInteraction(
            ServerPlayer player, TrainSimulationWorld sim, CarriageBlockSpace space,
            InteractMsg msg, BlockStateData state) {
        if (state.blockId().isHexie()) return false;
        ShadowRecord rec = assembly(msg.trainId());
        if (rec == null) return false;
        ShadowCarriageBinding binding = rec.findCarriage(msg.carriageId());
        if (binding == null) return false;

        Cell cell = msg.localCell();
        BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
        ShadowCarriageContraption contraption = binding.contraption;
        StructureBlockInfo info = contraption.getBlocks().get(pos);
        if (info == null || !BlockEntityEditMenu.resolveBlockState(state).is(info.state().getBlock())) {
            return false;
        }
        boolean mounted = binding.cargo != null && binding.cargo.getAllItemStorages().containsKey(pos);
        boolean interactive = contraption.getInteractors().containsKey(pos) || contraption.getSeats().contains(pos);
        if (!interactive && !mounted) return false;
        // Do not open a second inventory during a rebind or on a secondary-use click.
        if (binding.entity == null || binding.entity.isRemoved()) return true;
        InteractionHand hand = msg.offhand() ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        if (!interactive && (hand == InteractionHand.OFF_HAND || (player.isSecondaryUseActive()
                && (!player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty())))) return true;

        Schedule before = rec.train.runtime.getSchedule();
        binding.entity.handlePlayerInteraction(player, pos, net.minecraft.core.Direction.valueOf(msg.hitFace().name()), hand);
        if (rec.savedData != null && before != rec.train.runtime.getSchedule()) {
            if (rec.train.owner == null && rec.train.runtime.getSchedule() != null) rec.train.owner = player.getUUID();
            rec.savedData.setDirty();
        }
        syncChangedBlocks(binding, space);
        // A declined click (e.g. occupied seat) is also final for a Create-owned target.
        return true;
    }

    // =========================================================================
    // TrainMotionFeedbackSink (strictly one-way Z2/Z3 -> Create shadow)
    // =========================================================================

    @Override
    public void onConsistCreated(ConsistTopology topology) {
        if (topology != null) {
            PENDING_REBUILDS.add(topology.trainId());
        }
    }

    @Override
    public void onConsistChanged(ConsistTopology topology) {
        if (topology != null) {
            ShadowRecord rec = assembly(topology.trainId());
            if (rec == null || rec.topologyHash != computeTopologyHash(topology)) {
                PENDING_REBUILDS.add(topology.trainId());
            }
        }
    }

    @Override
    public void onConsistRemoved(UUID trainId) {
        if (trainId == null) return;
        PENDING_REBUILDS.remove(trainId);
        removeLocal(trainId, true);
        removeShadow(trainId, true);
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server != null && server.overworld() != null) ShadowTrainSavedData.get(server).remove(trainId);
    }

    @Override
    public void onMotionStep(ConsistMotionStep step) {
        if (step == null) return;
        UUID trainId = step.trainId();
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return;
        ConsistTopology topo = sim.consists().consist(trainId).orElse(null);
        TrainSimulationWorld.ConsistState state = sim.runtimeState(trainId).orElse(null);
        if (topo == null || state == null) return;

        if (topo.derailState().isDerailed() || !isConsistOnCreateTrack(state)) {
            ShadowRecord active = SHADOWS.get(trainId);
            if (active != null) {
                MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
                if (topo.derailState().isDerailed() && server != null) {
                    // This shadow is leaving Create before its next earlyTick can drain TrainStatus.
                    var status = active.train.status;
                    switch (topo.derailState().reason()) {
                        case COLLISION -> status.crash();
                        case HIGH_STRESS -> status.highStress();
                        case MISSING_TRACK_EDGE -> status.failedMigration();
                        default -> { }
                    }
                    status.tick(server.overworld());
                }
                tickLocalAssembly(server, sim, topo, state);
            }
            return;
        }

        ShadowRecord rec = SHADOWS.get(trainId);
        int topoHash = computeTopologyHash(topo);
        if (rec == null || rec.topologyHash != topoHash || PENDING_REBUILDS.contains(trainId)) {
            rec = rebuildShadow(sim, topo, state);
            if (rec == null) return;
        }

        HexieShadowTrain train = rec.train;
        String dim = CreateTrackGraphBridge.normalizeDimension(state.dimensionId());
        rec.dimensionId = dim;
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        ServerLevel level = levelForDimension(server, dim);
        if (level == null || train.graph == null) return;

        // 1. Sweep leading & trailing TravellingPoints by deltaS to fire ALL Create & addon EdgePoint listeners
        //    (SignalBoundary, GlobalStation, TrackObserver, Steam 'n' Rails Waypoint, custom EdgePointTypes).
        double deltaS = step.deltaS();
        if (Math.abs(deltaS) > 1e-7 && !train.carriages.isEmpty()) {
            sweepTravellingPoints(train, level, deltaS);
        }

        // 2. Snap every carriage's bogey TravellingPoints to authoritative Z3 BogeyTrackSamples (zero drift).
        //    Skip redundant lookups when stationary and already snapped!
        if (!rec.pointsSnapped || Math.abs(deltaS) > 1e-7) {
            snapPointsToBogeySamples(sim, state, rec, step, dim);
            rec.pointsSnapped = true;
        }

        // 3. Mirror scalar state (speed in blocks/tick, direction, derailment, passenger count, PSI stall).
        train.speed = step.speedMps() / 20.0;
        if (Math.abs(step.speedMps()) > STOP_SPEED_EPS) {
            train.currentlyBackwards = step.speedMps() < 0.0;
        }
        if (step.derailState().isAtTrackEnd()) train.status.endOfTrack();
        else if (Math.abs(step.speedMps()) > STOP_SPEED_EPS) train.status.trackOK();
        long srvTick = server != null ? server.getTickCount() : Long.MIN_VALUE;
        if (rec.lastPassengerCountTick == Long.MIN_VALUE || (srvTick - rec.lastPassengerCountTick) >= 10L) {
            rec.lastPassengerCountTick = srvTick;
            train.hexiePlayerPassengerCount = countPlayersOnConsist(server, topo);
        }

        // 4. Leave station cleanly once moving away from it.
        if (!StationStopControl.stopped(step.speedMps()) && train.getCurrentStation() != null) {
            GlobalStation left = train.getCurrentStation();
            double dist = stationDistanceAlongRoute(train, left);
            if (!Double.isFinite(dist) || Math.abs(dist) > StationStopControl.ARRIVAL_DISTANCE_M * 0.5) {
                train.leaveStation();
                train.stationStop.clear();
                NeoForgeCabBridge.setConsistPassengerDoorsOpen(sim, topo, false);
                setCreateSlidingDoorsOpen(sim, rec, false, null);
            }
        }

        // 5. Update Create Carriage anchors (for Track Map / CRN / chunks), manage ShadowCarriageEntity,
        //    sync dirty cargo back into V3 CarriageBlockSpace, and mirror PSI stall state.
        syncShadowEntitiesAndCargo(sim, level, rec);
    }

    // =========================================================================
    // Server Tick: Rebuild queue, ScheduleRuntime, Navigation, Reservations, Doors
    // =========================================================================

    private static void onServerTickPost(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (server == null || sim == null) return;

        // Prune shadows for consists that no longer exist in Z2.
        for (UUID trainId : List.copyOf(SHADOWS.keySet())) {
            if (sim.consists().consist(trainId).isEmpty()) {
                removeShadow(trainId, false);
            }
        }

        for (UUID trainId : List.copyOf(LOCAL_ASSEMBLIES.keySet())) {
            if (sim.consists().consist(trainId).isEmpty()) removeLocal(trainId, false);
        }

        // Ensure every live Create-track consist has an active shadow train (even while stationary).
        for (ConsistTopology topo : sim.consists().allConsists()) {
            UUID trainId = topo.trainId();
            TrainSimulationWorld.ConsistState state = sim.runtimeState(trainId).orElse(null);
            if (state == null) continue;
            if (topo.derailState().isDerailed() || !isConsistOnCreateTrack(state)) {
                tickLocalAssembly(server, sim, topo, state);
                continue;
            }
            ShadowRecord rec = SHADOWS.get(trainId);
            int topoHash = computeTopologyHash(topo);
            boolean needsHeal = rec != null && (rec.train.invalid
                    || rec.train.graph == null
                    || Create.RAILWAYS == null
                    || Create.RAILWAYS.trains.get(trainId) != rec.train
                    || (Create.RAILWAYS.trackNetworks != null
                            && !Create.RAILWAYS.trackNetworks.containsKey(rec.train.graph.id)));
            if (rec == null || rec.topologyHash != topoHash || PENDING_REBUILDS.contains(trainId) || needsHeal) {
                rec = rebuildShadow(sim, topo, state);
            }
            if (rec != null) {
                tickShadowAutomation(server, sim, topo, state, rec);
            }
        }
    }

    /** Re-asserts shadow signal occupancy without running a duplicate {@code graph.tickPoints(false)} pass
     *  (HexieShadowTrain.earlyTick already populates SignalEdgeGroups inside Create's single tick pass!). */
    private static void onOverworldTickPost(LevelTickEvent.Post event) {
        Level level = event.getLevel();
        if (level == null || level.isClientSide() || level.dimension() != Level.OVERWORLD) {
            return;
        }
        GlobalRailwayManager railways = Create.RAILWAYS;
        if (railways == null || railways.signalEdgeGroups == null || SHADOWS.isEmpty()) {
            return;
        }
        for (ShadowRecord rec : SHADOWS.values()) {
            HexieShadowTrain train = rec.train;
            if (train.invalid || train.graph == null) continue;
            for (UUID groupId : train.occupiedSignalBlocks.keySet()) {
                SignalEdgeGroup group = railways.signalEdgeGroups.get(groupId);
                if (group != null) group.trains.add(train);
            }
            for (UUID groupId : train.reservedSignalBlocks) {
                SignalEdgeGroup group = railways.signalEdgeGroups.get(groupId);
                if (group != null) group.trains.add(train);
            }
        }
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        for (ShadowRecord rec : List.copyOf(SHADOWS.values())) {
            removeShadow(rec.trainId, true);
        }
        for (UUID trainId : List.copyOf(LOCAL_ASSEMBLIES.keySet())) removeLocal(trainId, true);
        SHADOWS.clear();
        SHADOW_CARRIAGES.clear();
        PENDING_REBUILDS.clear();
    }

    // =========================================================================
    // Automation Core: ScheduleRuntime + Navigation + Reservations + Doors + PIS
    // =========================================================================

    private static void tickShadowAutomation(
            MinecraftServer server,
            TrainSimulationWorld sim,
            ConsistTopology topo,
            TrainSimulationWorld.ConsistState state,
            ShadowRecord rec) {
        HexieShadowTrain train = rec.train;
        ServerLevel level = levelForDimension(server, rec.dimensionId);
        if (level == null || train.graph == null) return;

        // 1. Mirror cab mode, steering, and active console timetable into HexieShadowTrain.
        CabServerSessionManager sessions = NeoForgeCabBridge.sessionManager();
        List<DeskTimetableView> desks = sessions.carriageConsoleViews(topo.trainId());
        DeskTimetableView activeDesk = null;
        boolean anyEnabled = false;
        for (DeskTimetableView d : desks) {
            if (d.state().enabled()) anyEnabled = true;
            if (d.activeSelected()) activeDesk = d;
        }
        var manual = anyEnabled ? null : NeoForgeCabBridge.manualInput(topo.trainId());
        if (manual != null) {
            anyEnabled = true;
        }
        boolean conflicting = sessions.hasConflictingCabs(topo.trainId());
        // A detailed desk can run a timetable in manual mode. Navigation observations
        // and conductor availability do not give it automatic driving authority.
        boolean detailed = !conflicting && activeDesk != null && !activeDesk.state().simple();
        train.hasEnabledHexieCab = anyEnabled;
        train.cabConflict = conflicting;
        train.approachingStation = !conflicting && (manual != null ? manual.desk().approachingStation()
                : activeDesk != null && activeDesk.approachingStation());
        train.automaticCabMode = detailed && activeDesk.state().automatic();
        train.manualCabMode = anyEnabled && !train.automaticCabMode && !train.approachingStation;
        train.manualTick = train.manualCabMode;
        train.hasConsoleConductor = detailed || train.approachingStation;

        int steer = state.manualSteer();
        train.manualSteer = steer < 0 ? TravellingPoint.SteerDirection.LEFT
                : steer > 0 ? TravellingPoint.SteerDirection.RIGHT : TravellingPoint.SteerDirection.NONE;

        // Sync active console's stored PendingTimetable bytes into train.runtime when changed.
        syncConsoleTimetableIntoRuntime(server, sim, topo, rec, desks, activeDesk);

        // The first path search needs conductors even before the first entity tick.
        syncShadowEntitiesAndCargo(sim, level, rec);
        for (var binding : rec.carriages) {
            var carriage = binding.createCarriage;
            if (binding.entity == null) {
                var blocks = binding.contraption.blockConductors;
                carriage.presentConductors.setFirst(blocks.getFirst());
                carriage.presentConductors.setSecond(blocks.getSecond());
            } else {
                carriage.updateConductors();
            }
        }

        // 2. Station mail transfer while docked (matching Create's 20-tick cadence).
        GlobalStation currentStation = train.getCurrentStation();
        if (currentStation == null) {
            train.shadowMailTransferTicks = 0;
        } else if (++train.shadowMailTransferTicks >= 20) {
            currentStation.runMailTransfer();
            train.shadowMailTransferTicks = 0;
        }

        // 3. Spacebar Station Approach (manual/simple hold-Space to dock at nearest station ahead).
        if (train.approachingStation) {
            if (!rec.hadApproachingLastTick && train.navigation.destination == null) {
                int requestedDirection = manual != null ? manual.travelDirection()
                        : sessions.activeTravelDirectionForTrain(topo.trainId());
                boolean forward = Math.abs(topo.speedMps()) > STOP_SPEED_EPS
                        ? topo.speedMps() > 0.0 : requestedDirection > 0;
                GlobalStation nearest = train.navigation.findNearestApproachable(forward);
                if (nearest != null) {
                    DiscoveredPath path = train.navigation.findPathTo(nearest, Double.MAX_VALUE);
                    if (path != null) {
                        train.navigation.startNavigation(path);
                    }
                }
            }
        } else if (rec.hadApproachingLastTick && !train.automaticCabMode && train.runtime.getSchedule() == null) {
            train.navigation.cancelNavigation();
        }
        rec.hadApproachingLastTick = train.approachingStation;

        // 4. Observe physical station arrival when stopped within 10m of target station (honoring DoorControl).
        checkStationStopAndDoors(level, sim, topo, train, rec);

        // 5. Tick Create's real ScheduleRuntime (handles ALL vanilla & addon ScheduleInstructions/Conditions!).
        boolean allowScheduleTick = !train.cabConflict
                && !train.timetableConflict
                && (detailed || !train.hasEnabledHexieCab);
        if (allowScheduleTick && train.runtime.getSchedule() != null) {
            try {
                if (train.navigation.isActive() && !train.runtime.paused && !train.approachingStation) {
                    boolean reverse = train.navigation.destinationBehindTrain;
                    if (reverse ? !train.hasBackwardConductor() : !train.hasForwardConductor()) {
                        if (reverse && train.hasForwardConductor()) train.status.missingCorrectConductor();
                        else train.status.missingConductor();
                        train.navigation.cancelNavigation();
                    } else {
                        train.status.foundConductor();
                    }
                }
                resumeNavigation(rec);
                train.runtime.tick(level);
            } catch (RuntimeException ex) {
                LOGGER.warn("ScheduleRuntime tick error on shadow train {}", train.id, ex);
            }
        }
        // Only native schedules need a separate world snapshot. Console progress belongs to the item.
        if ((!rec.hadLoadedConsoleSchedule || train.runtime.isAutoSchedule)
                && (train.runtime.getSchedule() != null || rec.lastDisplaySchedule != null)) {
            rec.savedData.setDirty();
        }
        if (rec.hadLoadedConsoleSchedule && train.runtime.getSchedule() != null && !train.timetableConflict && !train.runtime.isAutoSchedule
                && (train.runtime.currentEntry != rec.lastPersistedEntry
                || !train.runtime.state.name().equals(rec.lastPersistedState)
                || !java.util.Objects.equals(train.runtime.currentTitle, rec.lastPersistedTitle)
                || train.runtime.paused != rec.lastPersistedPaused
                || train.runtime.completed != rec.lastPersistedCompleted
                || Double.compare(train.throttle, rec.lastPersistedThrottle) != 0
                || (!train.runtime.paused && server.getTickCount() - rec.lastProgressTick >= 200))) {
            persistRuntimeProgressToConsole(server, sim, rec);
        }

        // Includes rename instructions run by a railway add-on during this tick.
        syncTrainName(sim, rec, true);

        // Update waypoint transition grace window.
        if (train.navigation.destination != null) {
            train.waypointTransitionTicks = 0;
            train.waypointTransitionActive = false;
        } else if (train.waypointTransitionTicks > 0) {
            train.waypointTransitionActive = !train.runtime.completed;
            train.waypointTransitionTicks--;
        } else {
            train.waypointTransitionActive = false;
        }

        // Check if ScheduleRuntime cleared station wait -> permit departure and close doors!
        if (train.stationStop.state().waitingForDeparture() && !train.psiStalled) {
            boolean readyToDepart = train.navigation.destination != null
                    || train.runtime.getSchedule() == null
                    || train.runtime.paused
                    || train.runtime.completed;
            if (readyToDepart) {
                train.stationStop.observeDeparture(true);
                NeoForgeCabBridge.setConsistPassengerDoorsOpen(sim, topo, false);
                setCreateSlidingDoorsOpen(sim, rec, false, null);
            }
        }

        // 6. Push Create Navigation's planned path to V3 TrainSimulationWorld for automatic turnout steering!
        boolean followNavigation = !train.cabConflict
                && !train.timetableConflict
                && (train.automaticCabMode || train.approachingStation || !train.hasEnabledHexieCab)
                && train.navigation.isActive();
        if (followNavigation) {
            List<DirectedEdge> planned = extractPlannedHexieEdgesCached(rec);
            if (planned.isEmpty()) {
                clearPublishedPlan(sim, rec);
            } else {
                sim.setPlannedRoute(topo.trainId(), planned);
                rec.publishedPlan = sim.plannedRoute(topo.trainId());
            }
            // 7. Braking-distance forward signal block reservation (5 Hz or immediately on edge/destination/wait change).
            long srvTick = server != null ? server.getTickCount() : Long.MIN_VALUE;
            int navDir = train.navigation.destinationBehindTrain ? -1 : 1;
            TravellingPoint leadPt = train.carriages.isEmpty() ? null
                    : (navDir > 0 ? train.carriages.getFirst().getLeadingPoint()
                            : train.carriages.getLast().getTrailingPoint());
            TrackEdge leadEdge = leadPt != null ? leadPt.edge : null;
            boolean mustReserve = rec.lastReserveTick == Long.MIN_VALUE
                    || (srvTick - rec.lastReserveTick) >= 4L
                    || leadEdge != rec.lastReserveLeadEdge
                    || train.navigation.destination != rec.lastReserveDest
                    || train.navigation.waitingForSignal != null;
            if (mustReserve) {
                rec.lastReserveTick = srvTick;
                rec.lastReserveLeadEdge = leadEdge;
                rec.lastReserveDest = train.navigation.destination;
                reserveAheadSignalBlocks(train, Math.abs(topo.speedMps()));
            }
        } else {
            clearPublishedPlan(sim, rec);
            train.reservedSignalBlocks.clear();
            rec.cachedNavPathRef = null;
            rec.cachedPlannedHexieEdges = List.of();
        }

        // 8. Sync cached DynamicsSolver cruise speed & update PIS.
        train.effectiveThrottle = train.throttle > 0.0 ? Math.clamp(train.throttle, 0.05, 1.0) : 1.0;
        long metaRev = state.metaRevision();
        double resolvedLimitKmh;
        if (rec.lastSpeedLimitMetaRev == metaRev
                && Double.compare(rec.lastSpeedLimitThrottle, train.effectiveThrottle) == 0
                && Double.isFinite(rec.cachedResolvedLimitKmh)) {
            resolvedLimitKmh = rec.cachedResolvedLimitKmh;
        } else {
            resolvedLimitKmh = sim.resolvePowerFractionSpeedLimitKmh(
                    topo.trainId(), train.effectiveThrottle,
                    willow.train.hexie.traincontrol.cab.TrainControl.LINE_SPEED_LIMIT_KMH);
            rec.lastSpeedLimitMetaRev = metaRev;
            rec.lastSpeedLimitThrottle = train.effectiveThrottle;
            rec.cachedResolvedLimitKmh = resolvedLimitKmh;
        }
        double resolvedBpt = (resolvedLimitKmh / 3.6) / 20.0;
        double throttleDiv = train.throttle > 0.05 ? train.throttle : 1.0;
        train.resolvedMaxSpeedBpt = resolvedBpt > 0.05 ? (resolvedBpt / throttleDiv) : 0.0;
        Schedule curSch = train.runtime.getSchedule();
        String curTitle = train.runtime.currentTitle != null ? train.runtime.currentTitle : "";
        if (curSch != rec.lastDisplaySchedule
                || train.runtime.currentEntry != rec.lastDisplayEntry
                || !curTitle.equals(rec.lastDisplayTitle)) {
            rec.lastDisplaySchedule = curSch;
            rec.lastDisplayEntry = train.runtime.currentEntry;
            rec.lastDisplayTitle = curTitle;
            updatePassengerDisplayCache(train);
        }
    }

    /** Prefer a concurrent edit on the owning consist. Otherwise accept Create's edit, including a reset. */
    private static void syncTrainName(TrainSimulationWorld sim, ShadowRecord rec, boolean broadcast) {
        if (sim == null) return;
        ConsistTopology topology = sim.consists().consist(rec.trainId).orElse(null);
        if (topology == null) return;
        String name = topology.trainName();
        if (name.equals(rec.lastSyncedTrainName)) {
            name = ShadowTrainSavedData.plainName(rec.train.name);
            if (name.equals(rec.lastSyncedTrainName)
                    && (!name.isEmpty() || ShadowTrainSavedData.isUnnamed(rec.train.name))) return;
            sim.consists().renameTrain(rec.trainId, name);
        }
        rec.lastSyncedTrainName = name;
        rec.train.name = ShadowTrainSavedData.displayName(name);
        updatePassengerDisplayCache(rec.train);
        if (rec.savedData == null) return;
        rec.savedData.setDirty();
        if (broadcast) {
            try {
                CatnipServices.NETWORK.sendToAllClients(new AddTrainPacket(rec.train));
            } catch (RuntimeException ex) {
                LOGGER.warn("Could not publish the new name of train {}", rec.trainId, ex);
            }
        }
    }

    public static boolean suspendConsoleSchedule(ScheduleRuntime runtime) {
        ShadowRecord rec = SHADOWS.get(runtime.train.id);
        if (rec == null || rec.train.runtime != runtime || !rec.hadLoadedConsoleSchedule) return false;
        persistRuntimeProgressToConsole(ServerLifecycleHooks.getCurrentServer(), NeoForgeHexieServerState.simulationWorld(), rec);
        rec.lastConsoleSpaceFingerprint = Long.MIN_VALUE;
        return true;
    }

    private static void syncConsoleTimetableIntoRuntime(
            MinecraftServer server,
            TrainSimulationWorld sim,
            ConsistTopology topo,
            ShadowRecord rec,
            List<DeskTimetableView> desks,
            DeskTimetableView activeDesk) {
        // Automatic (whistle) orders are temporary and never replace a player-owned schedule item.
        if (rec.train.runtime.isAutoSchedule && rec.train.runtime.getSchedule() != null) {
            rec.lastConsoleSpaceFingerprint = Long.MIN_VALUE;
            if (!rec.train.runtime.completed || !rec.hadLoadedConsoleSchedule) return;
            rec.train.runtime.discardSchedule();
            rec.hadLoadedConsoleSchedule = false;
        }
        long spaceFingerprint = 17L;
        for (UUID cid : topo.orderedCarriages()) {
            CarriageBlockSpace sp = sim.consists().blockSpace(cid).orElse(null);
            spaceFingerprint = spaceFingerprint * 31L + (sp != null ? sp.revision() : 0L);
        }
        if (spaceFingerprint == rec.lastConsoleSpaceFingerprint && !rec.train.timetableConflict) {
            return;
        }
        rec.lastConsoleSpaceFingerprint = spaceFingerprint;

        List<CreateConsoleTimetableBridge.ConsistConsoleSlot> consoles =
                CreateConsoleTimetableBridge.enumerateConsistConsoles(sim, topo);
        if (consoles.isEmpty()) {
            clearConsoleSchedule(rec, server.registryAccess());
            rec.train.timetableConflict = false;
            rec.conflictNotifiedPlayers.clear();
            return;
        }

        // 1. Check for distinct timetable definitions across all consoles on the consist
        //    (e.g. after coupling two trains with different schedules or assembling conflicting static consoles).
        if (CreateConsoleTimetableBridge.hasDistinctTimetables(consoles)) {
            if (!rec.train.timetableConflict) {
                rec.pausedBeforeConflict = rec.train.runtime.paused;
                rec.train.timetableConflict = true;
                rec.train.navigation.cancelNavigation();
                rec.train.runtime.paused = true;
                rec.train.waypointTransitionTicks = 0;
                rec.train.waypointTransitionActive = false;
            }
            notifyPlayersOfTimetableConflict(server, topo, rec);
            return;
        }

        // 2. Collect all consoles currently holding a timetable (all share a single definition if non-empty).
        List<CreateConsoleTimetableBridge.ConsistConsoleSlot> nonEmpty = new ArrayList<>();
        for (CreateConsoleTimetableBridge.ConsistConsoleSlot slot : consoles) {
            if (!slot.stored().isEmpty()) {
                nonEmpty.add(slot);
            }
        }

        boolean resolvedConflict = rec.train.timetableConflict;
        if (resolvedConflict) {
            rec.train.timetableConflict = false;
            rec.conflictNotifiedPlayers.clear();
        }

        if (nonEmpty.isEmpty()) {
            clearConsoleSchedule(rec, server.registryAccess());
            return;
        }

        CreateConsoleTimetableBridge.ConsistConsoleSlot sourceSlot = null;
        if (rec.boundConsoleKey != null) {
            for (CreateConsoleTimetableBridge.ConsistConsoleSlot s : nonEmpty) {
                if (s.carriageId().equals(rec.boundConsoleKey.targetId())
                        && s.cell().equals(rec.boundConsoleKey.cell())) {
                    sourceSlot = s;
                    break;
                }
            }
        }
        if (sourceSlot == null) {
            for (CreateConsoleTimetableBridge.ConsistConsoleSlot s : nonEmpty) {
                if (CreateConsoleTimetableBridge.ownsStoredItem(s.stored())) {
                    sourceSlot = s;
                    break;
                }
            }
        }
        if (sourceSlot == null && activeDesk != null) {
            for (CreateConsoleTimetableBridge.ConsistConsoleSlot s : nonEmpty) {
                if (s.carriageId().equals(activeDesk.key().targetId())
                        && s.cell().equals(activeDesk.key().cell())) {
                    sourceSlot = s;
                    break;
                }
            }
        }
        if (sourceSlot == null) {
            sourceSlot = nonEmpty.get(0);
        }

        CompoundTag sourceDef = CreateConsoleTimetableBridge.definitionTag(sourceSlot.stored());
        ConsoleKey sourceKey = ConsoleKey.carriage(rec.dimensionId, sourceSlot.carriageId(), sourceSlot.cell());

        if (!rec.hadLoadedConsoleSchedule || resolvedConflict || !sourceDef.equals(rec.lastLoadedDefinition)) {
            if (!applyConsoleTagToRuntime(rec, sourceSlot.stored(), server.registryAccess())) return;
            if (resolvedConflict) {
                rec.train.runtime.paused = rec.pausedBeforeConflict;
            }
            rec.boundConsoleKey = sourceKey;
            rec.hadLoadedConsoleSchedule = true;
            rec.lastLoadedDefinition = sourceDef;
        } else if (rec.boundConsoleKey == null) {
            rec.boundConsoleKey = sourceKey;
        }

        // 4. Mirror the unique shared timetable onto any empty console on the consist (e.g. newly coupled carriage)
        //    with SharedTimetableCopy = true so it shares control without duplicating ScheduleItems.
        if (nonEmpty.size() < consoles.size()) {
            byte[] copyBytes = CreateConsoleTimetableBridge.encodeTimetableTag(
                    CreateConsoleTimetableBridge.markSharedCopy(sourceSlot.stored(), true));
            for (CreateConsoleTimetableBridge.ConsistConsoleSlot slot : consoles) {
                if (slot.stored().isEmpty()) {
                    NeoForgeCabBridge.persistCarriagePendingTimetable(
                            sim, rec.dimensionId, slot.carriageId(), slot.cell(), copyBytes);
                }
            }
        }
    }

    // A schedule held by a conductor is a separate item. A desk can temporarily take precedence.
    private static void suspendNativeSchedule(ShadowRecord rec, HolderLookup.Provider registries) {
        if (!rec.hadLoadedConsoleSchedule && rec.train.runtime.getSchedule() != null
                && !rec.train.runtime.isAutoSchedule && rec.suspendedNative == null) {
            rec.suspendedNative = writeExecution(rec, registries, true);
        }
    }

    private static void clearConsoleSchedule(ShadowRecord rec, HolderLookup.Provider registries) {
        if (!rec.hadLoadedConsoleSchedule && rec.suspendedNative == null) return;
        rec.train.runtime.discardSchedule();
        rec.train.throttle = 1.0;
        rec.resumeDestination = null;
        rec.hadLoadedConsoleSchedule = false;
        rec.lastLoadedDefinition = new CompoundTag();
        if (rec.suspendedNative != null) {
            restoreExecution(rec, rec.suspendedNative, registries);
            rec.suspendedNative = null;
        }
        rec.savedData.setDirty();
    }

    private static boolean applyConsoleTagToRuntime(
            ShadowRecord rec, CompoundTag tag, HolderLookup.Provider registries) {
        if (rec == null || tag == null || tag.isEmpty()) return false;
        try {
            suspendNativeSchedule(rec, registries);
            CompoundTag exec = ShadowTrainSavedData.readConsoleExecution(tag);
            rec.resumeDestination = null;
            rec.train.navigation.cancelNavigation();
            if (exec.contains("Runtime")) {
                restoreExecution(rec, exec, registries);
            } else {
                if (rec.train.owner == null && exec.hasUUID("Owner")) rec.train.owner = exec.getUUID("Owner");
                Schedule schedule = Schedule.fromTag(registries, tag);
                if (schedule == null || schedule.entries.isEmpty()) return false;
                rec.train.runtime.setSchedule(schedule, false);
            }
            rec.savedData.setDirty();
            updatePassengerDisplayCache(rec.train);
            rec.lastPersistedEntry = Integer.MIN_VALUE;
            return true;
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to decode console PendingTimetable on train {}", rec.trainId, ex);
            return false;
        }
    }

    private static CompoundTag writeExecution(ShadowRecord rec, HolderLookup.Provider registries, boolean includeRuntime) {
        HexieShadowTrain train = rec.train;
        var tag = new CompoundTag();
        if (train.owner != null) tag.putUUID("Owner", train.owner);
        tag.putBoolean("Backwards", train.currentlyBackwards);
        tag.putDouble("Throttle", train.throttle);
        if (train.currentStation != null) tag.putUUID("Station", train.currentStation);
        StationStopControl.State stop = train.stationStop.state();
        if (stop.waitingForDeparture()) {
            var station = new CompoundTag();
            station.putString("Station", stop.stationId());
            station.putString("Name", stop.stationName());
            station.putBoolean("Waiting", true);
            tag.put("StationStop", station);
        }
        if (includeRuntime && train.runtime.getSchedule() != null) {
            tag.put("Runtime", train.runtime.write(registries));
            tag.putString("CurrentTitle", train.runtime.currentTitle == null ? "" : train.runtime.currentTitle);
            tag.putInt("TicksInTransit", train.runtime.ticksInTransit);
            tag.putInt("WaypointTransitionTicks", train.waypointTransitionTicks);
            if (train.runtime.state == ScheduleRuntime.State.IN_TRANSIT) {
                UUID destination = train.navigation.destination != null
                        ? train.navigation.destination.id : rec.resumeDestination;
                if (destination != null) tag.putUUID("Destination", destination);
            }
        }
        return tag;
    }

    private static CompoundTag snapshotShadow(ShadowRecord rec, HolderLookup.Provider registries) {
        boolean temporary = rec.train.runtime.isAutoSchedule && rec.hadLoadedConsoleSchedule;
        var tag = writeExecution(rec, registries, !rec.hadLoadedConsoleSchedule || temporary);
        if (rec.train.name != null) tag.putString("Name", Component.Serializer.toJson(rec.train.name, registries));
        if (temporary) tag.putBoolean("SuspendedConsole", true);
        if (rec.suspendedNative != null) tag.put("SuspendedNative", rec.suspendedNative.copy());
        return tag;
    }

    private static void restoreExecution(ShadowRecord rec, CompoundTag tag, HolderLookup.Provider registries) {
        HexieShadowTrain train = rec.train;
        if (tag.contains("SuspendedNative")) rec.suspendedNative = tag.getCompound("SuspendedNative").copy();
        if (train.owner == null && tag.hasUUID("Owner")) train.owner = tag.getUUID("Owner");
        if (tag.contains("Backwards")) train.currentlyBackwards = tag.getBoolean("Backwards");
        double throttle = tag.getDouble("Throttle");
        if (tag.contains("Throttle") && Double.isFinite(throttle)) train.throttle = throttle;
        if (tag.contains("Runtime")) {
            train.runtime.read(registries, tag.getCompound("Runtime"));
            train.runtime.currentTitle = tag.getString("CurrentTitle");
            train.runtime.ticksInTransit = tag.getInt("TicksInTransit");
            train.waypointTransitionTicks = tag.getInt("WaypointTransitionTicks");
            if (tag.getBoolean("SuspendedConsole")) rec.hadLoadedConsoleSchedule = true;
            rec.resumeDestination = train.runtime.state == ScheduleRuntime.State.IN_TRANSIT
                    ? ShadowTrainSavedData.destination(tag) : null;
        }
        var stop = tag.getCompound("StationStop");
        UUID stationId = tag.hasUUID("Station") ? tag.getUUID("Station") : null;
        if (stop.getBoolean("Waiting") && !stop.getString("Station").isEmpty()) {
            try {
                stationId = UUID.fromString(stop.getString("Station"));
            } catch (IllegalArgumentException ignored) {
                // Older saves can have a station name without a usable station UUID.
            }
        }
        if (stationId != null && train.graph != null && train.getCurrentStation() == null) {
            var station = train.graph.getPoint(EdgePointType.STATION, stationId);
            if (station != null && StationStopControl.stopped(train.speed * 20.0)) {
                double distance = stationDistanceAlongRoute(train, station);
                if (!Double.isFinite(distance) || Math.abs(distance) <= StationStopControl.ARRIVAL_DISTANCE_M) {
                    station.reserveFor(train);
                    // arriveAt would replay mail transfer and reset the saved wait conditions.
                    train.setCurrentStation(station);
                }
            }
        }
        if (train.runtime.state == ScheduleRuntime.State.POST_TRANSIT && train.getCurrentStation() == null
                && stationId != null) {
            // The saved station no longer exists here. Retry the same instruction, never advance it.
            train.stationStop.clear();
            train.runtime.state = ScheduleRuntime.State.PRE_TRANSIT;
        }
        if (train.getCurrentStation() != null && (stop.getBoolean("Waiting")
                || train.runtime.state == ScheduleRuntime.State.POST_TRANSIT)) {
            train.stationStop.restore(new StationStopControl.State(
                    true, train.currentStation.toString(), train.getCurrentStation().name));
        }
    }

    /** Resolve a saved in-flight target only after the live carriages and conductors are ready. */
    private static void resumeNavigation(ShadowRecord rec) {
        HexieShadowTrain train = rec.train;
        var runtime = train.runtime;
        if (runtime.paused || runtime.completed || train.derailed || train.navigation.isActive()) return;
        if (runtime.state != ScheduleRuntime.State.IN_TRANSIT) return;
        if (rec.resumeDestination != null) {
            GlobalStation station = train.graph.getPoint(EdgePointType.STATION, rec.resumeDestination);
            var entries = runtime.getSchedule().entries;
            if (station != null && station != train.getCurrentStation()
                    && runtime.currentEntry >= 0 && runtime.currentEntry < entries.size()
                    && entries.get(runtime.currentEntry).instruction instanceof DestinationInstruction instruction
                    && station.name.matches(instruction.getFilterForRegex())) {
                DiscoveredPath path = train.navigation.findPathTo(station, Double.MAX_VALUE);
                if (path != null && train.navigation.startNavigation(path) != -1) {
                    train.status.successfulNavigation();
                    rec.resumeDestination = null;
                    return;
                }
            }
            rec.resumeDestination = null;
        }
        // Let the original Create instruction select a valid destination or report the native error.
        runtime.transitInterrupted();
    }

    private static void notifyPlayersOfTimetableConflict(
            MinecraftServer server, ConsistTopology topo, ShadowRecord rec) {
        if (server == null || topo == null || rec == null) return;
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (sp == null || sp.isSpectator()) continue;
            boolean onTrain = isOnConsist(sp, topo);
            if (!onTrain || !rec.conflictNotifiedPlayers.add(sp.getUUID())) {
                continue;
            }
            sp.displayClientMessage(CreateLang.translateDirect("train.status", rec.train.name)
                    .withStyle(ChatFormatting.GOLD), false);
            new TrainStatus.StatusMessage(Component.literal(" - ").withStyle(ChatFormatting.GRAY)
                    .append(Component.translatable("create.train.status.hexie.multiple_timetables")
                            .withStyle(style -> style.withColor(0xFFD3B4)))).displayToPlayer(sp);
        }
    }

    private static void persistRuntimeProgressToConsole(
            MinecraftServer server, TrainSimulationWorld sim, ShadowRecord rec) {
        if (server == null || sim == null || rec == null || rec.train.timetableConflict) return;
        Schedule schedule = rec.train.runtime.getSchedule();
        if (schedule == null || rec.train.runtime.isAutoSchedule || !rec.hadLoadedConsoleSchedule) return;

        // Block-space revision gates reads only. Progress can change without any block edits.
        ConsistTopology topo = sim.consists().consist(rec.trainId).orElse(null);
        if (topo == null) return;
        var consoles = CreateConsoleTimetableBridge.enumerateConsistConsoles(sim, topo);
        if (consoles.isEmpty() || CreateConsoleTimetableBridge.hasDistinctTimetables(consoles)) return;
        var stored = consoles.stream().filter(c -> !c.stored().isEmpty()).findFirst();
        if (stored.isEmpty() || !CreateConsoleTimetableBridge.definitionTag(stored.get().stored())
                .equals(rec.lastLoadedDefinition)) return;

        CompoundTag exec = writeExecution(rec, server.registryAccess(), true);
        CompoundTag topTag = ShadowTrainSavedData.writeConsoleExecution(exec);
        CompoundTag ownerTag = CreateConsoleTimetableBridge.markSharedCopy(topTag, false);
        CompoundTag copyTag = CreateConsoleTimetableBridge.markSharedCopy(topTag, true);
        byte[] ownerBytes = null;
        byte[] copyBytes = null;

        rec.lastPersistedEntry = rec.train.runtime.currentEntry;
        rec.lastPersistedState = rec.train.runtime.state != null ? rec.train.runtime.state.name() : "";
        rec.lastPersistedTitle = rec.train.runtime.currentTitle != null ? rec.train.runtime.currentTitle : "";
        rec.lastPersistedThrottle = rec.train.throttle;

        rec.lastPersistedPaused = rec.train.runtime.paused;
        rec.lastPersistedCompleted = rec.train.runtime.completed;
        rec.lastProgressTick = server.getTickCount();
        rec.lastLoadedDefinition = CreateConsoleTimetableBridge.definitionTag(topTag);
        boolean anyOwnsItem = false;
        for (CreateConsoleTimetableBridge.ConsistConsoleSlot c : consoles) {
            if (CreateConsoleTimetableBridge.ownsStoredItem(c.stored())) {
                anyOwnsItem = true;
                break;
            }
        }
        for (CreateConsoleTimetableBridge.ConsistConsoleSlot c : consoles) {
            boolean isOwner = CreateConsoleTimetableBridge.ownsStoredItem(c.stored())
                    || (!anyOwnsItem && rec.boundConsoleKey != null
                            && c.carriageId().equals(rec.boundConsoleKey.targetId())
                            && c.cell().equals(rec.boundConsoleKey.cell()));
            if ((isOwner ? ownerTag : copyTag).equals(c.stored())) continue;
            if (isOwner && ownerBytes == null) ownerBytes = CreateConsoleTimetableBridge.encodeTimetableTag(ownerTag);
            if (!isOwner && copyBytes == null) copyBytes = CreateConsoleTimetableBridge.encodeTimetableTag(copyTag);
            NeoForgeCabBridge.persistCarriagePendingTimetable(
                    sim, rec.dimensionId, c.carriageId(), c.cell(), isOwner ? ownerBytes : copyBytes);
        }
    }

    private static void checkStationStopAndDoors(
            ServerLevel level,
            TrainSimulationWorld sim,
            ConsistTopology topo,
            HexieShadowTrain train,
            ShadowRecord rec) {
        if (!StationStopControl.stopped(topo.speedMps())) {
            return;
        }
        if (CreateWaypointSupport.currentInstruction(train)) {
            return;
        }
        GlobalStation target = train.navigation.destination;
        if (target == null || train.graph == null) {
            return;
        }
        double dist = stationDistanceAlongRoute(train, target);
        if (!Double.isFinite(dist) || Math.abs(dist) > StationStopControl.ARRIVAL_DISTANCE_M) {
            return;
        }
        if (train.stationStop.observeStop(
                topo.speedMps(),
                new StationStopControl.StationObservation(
                        target.id.toString(), target.name != null ? target.name : "", dist))) {
            train.navigation.distanceToDestination = 0.0;
            target.reserveFor(train);
            train.arriveAt(target);
            train.navigation.destination = null;
            train.navigation.cancelNavigation();
            if (!target.id.equals(train.lastAutoDoorStationId)) {
                train.lastAutoDoorStationId = target.id;
                DoorControl doorMode = resolveStationDoorControl(level, target);
                if (doorMode != DoorControl.NONE) {
                    NeoForgeCabBridge.setConsistPassengerDoorsOpen(sim, topo, true, doorMode::matches);
                    setCreateSlidingDoorsOpen(sim, rec, true, doorMode);
                }
            }
        }
    }

    private static DoorControl resolveStationDoorControl(ServerLevel level, GlobalStation station) {
        if (level == null || station == null || station.getBlockEntityPos() == null) {
            return DoorControl.ALL;
        }
        BlockPos pos = station.getBlockEntityPos();
        if (!level.hasChunkAt(pos)) {
            return DoorControl.ALL;
        }
        if (level.getBlockEntity(pos) instanceof StationBlockEntity stationBe
                && stationBe.doorControls != null
                && stationBe.doorControls.mode != null) {
            return stationBe.doorControls.mode;
        }
        return DoorControl.ALL;
    }

    private static void setCreateSlidingDoorsOpen(
            TrainSimulationWorld sim, ShadowRecord rec, boolean open, DoorControl doorControl) {
        for (ShadowCarriageBinding b : rec.carriages) {
            if (b.entity == null || b.entity.isRemoved()) continue;
            CarriageBlockSpace space = sim != null
                    ? sim.consists().blockSpace(b.carriageId).orElse(null)
                    : null;
            for (BlockPos doorPos : b.contraption.slidingDoorPositions(open)) {
                StructureBlockInfo info = b.contraption.getBlocks().get(doorPos);
                if (info == null) continue;
                BlockState st = info.state();
                if (!st.hasProperty(SlidingDoorBlock.OPEN)) continue;
                if (open && doorControl != null && space != null && st.hasProperty(SlidingDoorBlock.FACING)) {
                    net.minecraft.core.Direction localDir = st.getValue(SlidingDoorBlock.FACING);
                    Vec localVec = new Vec(localDir.getStepX(), 0.0, localDir.getStepZ());
                    Vec worldVec = space.worldPose().rotation().rotate(localVec);
                    if (Double.isFinite(worldVec.x()) && Double.isFinite(worldVec.z())) {
                        net.minecraft.core.Direction worldDir =
                                net.minecraft.core.Direction.getNearest(worldVec.x(), 0.0, worldVec.z());
                        if (!doorControl.matches(worldDir)) {
                            continue;
                        }
                    }
                }
                if (st.getValue(SlidingDoorBlock.OPEN) != open) {
                    StructureBlockInfo nextInfo = new StructureBlockInfo(
                            doorPos, st.setValue(SlidingDoorBlock.OPEN, open), info.nbt());
                    b.entity.setBlock(doorPos, nextInfo);
                }
            }
            if (space != null) {
                syncChangedBlocks(b, space);
            }
        }
    }

    // The regular cell-patch broadcaster drains edits together at the end of the server tick.
    private static void syncChangedBlocks(ShadowCarriageBinding binding, CarriageBlockSpace space) {
        boolean upToDate = binding.contraption.sourceSpaceRevision() == space.revision();
        if (!binding.contraption.syncChangedBlocks(space)) return;
        if (upToDate) {
            binding.managedContentHash = ShadowCarriageContraption.computeManagedContentHash(space);
            binding.contraption.markSourceSpaceRevision(space.revision());
        }
        NeoForgeHexieServerState.markSavedDirty();
    }

    /** Forward braking-distance signal block reservation matching {@code H:\hexie} {@code CreateAutomaticRouteData}. */
    private static void reserveAheadSignalBlocks(HexieShadowTrain train, double speedMps) {
        Navigation nav = train.navigation;
        if (nav.destination == null || train.graph == null || train.carriages.isEmpty()) {
            return;
        }
        double lookAhead = (speedMps * speedMps) / (2.0 * DEFAULT_SERVICE_DECEL_MPS2) + RESERVATION_MARGIN_M;
        double destDist = Math.max(0.0, nav.distanceToDestination);
        double scanDist = Math.min(destDist, lookAhead);
        int dir = nav.destinationBehindTrain ? -1 : 1;
        TravellingPoint leading = dir > 0
                ? train.carriages.getFirst().getLeadingPoint()
                : train.carriages.getLast().getTrailingPoint();
        if (leading == null || leading.edge == null) return;

        nav.destination.reserveFor(train);
        TravellingPoint scout = CreateWaypointSupport.copyPoint(leading);
        Map<UUID, SignalBoundary> chain = new LinkedHashMap<>();
        Pair<UUID, Boolean>[] chainStart = new Pair[] {null};
        Pair<UUID, Boolean>[] blocked = new Pair[] {null};
        double[] chainDist = {0.0};
        double[] blockedDist = {Double.MAX_VALUE};

        double maxScoutDist = Math.min(destDist + 20.0, Math.max(scanDist + 256.0, 512.0));
        scout.travel(
                train.graph,
                maxScoutDist * dir,
                nav.controlSignalScout(),
                (dist, ev) -> {
                    if (ev.getFirst() == nav.destination) {
                        commitChainReservation(train, chain);
                        chainStart[0] = null;
                        return true;
                    }
                    if (dist > scanDist && chainStart[0] == null) {
                        return true;
                    }
                    if (!(ev.getFirst() instanceof SignalBoundary signal)) {
                        return false;
                    }
                    TrackNode entering = ev.getSecond().getSecond();
                    if (!signal.canNavigateVia(entering)) {
                        return false;
                    }
                    boolean primary = signal.isPrimary(entering);
                    boolean chained = signal.types.get(primary)
                            == com.simibubi.create.content.trains.signal.SignalBlock.SignalType.CROSS_SIGNAL;
                    UUID groupId = signal.getGroup(entering);
                    SignalEdgeGroup group = groupId != null ? Create.RAILWAYS.signalEdgeGroups.get(groupId) : null;
                    boolean sigBlocked = signal.isForcedRed(entering)
                            || group == null
                            || group.isOccupiedUnless(train);
                    if (chained && chainStart[0] == null) {
                        chainStart[0] = Pair.of(signal.id, primary);
                        chainDist[0] = dist;
                    }
                    if (sigBlocked) {
                        blocked[0] = chainStart[0] != null ? chainStart[0] : Pair.of(signal.id, primary);
                        blockedDist[0] = chainStart[0] != null ? chainDist[0] : dist;
                        return true;
                    }
                    if (group != null) {
                        chain.put(groupId, signal);
                    }
                    if (!chained) {
                        commitChainReservation(train, chain);
                        chainStart[0] = null;
                    }
                    return false;
                },
                scout.ignoreTurns());

        if (blocked[0] == null) {
            nav.ticksWaitingForSignal = 0;
            nav.waitingForSignal = null;
            nav.distanceToSignal = Double.MAX_VALUE;
        } else {
            nav.ticksWaitingForSignal++;
            nav.waitingForSignal = blocked[0];
            nav.distanceToSignal = blockedDist[0];
        }
    }

    private static void commitChainReservation(HexieShadowTrain train, Map<UUID, SignalBoundary> chain) {
        for (Map.Entry<UUID, SignalBoundary> e : chain.entrySet()) {
            SignalEdgeGroup group = Create.RAILWAYS.signalEdgeGroups.get(e.getKey());
            if (group != null) {
                group.reserved = e.getValue();
                train.reservedSignalBlocks.add(e.getKey());
            }
        }
        chain.clear();
    }

    /** Cached variant of {@link #extractPlannedHexieEdges} avoiding per-tick bridge lookups on unchanged paths. */
    private static List<DirectedEdge> extractPlannedHexieEdgesCached(ShadowRecord rec) {
        List<Couple<TrackNode>> path = CreateWaypointSupport.currentPath(rec.train.navigation);
        if (path == null || path.isEmpty()) {
            rec.cachedNavPathRef = null;
            rec.cachedNavPathSize = 0;
            rec.cachedNavPathHead = null;
            rec.cachedNavPathTail = null;
            rec.cachedPlannedHexieEdges = List.of();
            return List.of();
        }
        int sz = path.size();
        Couple<TrackNode> head = path.get(0);
        Couple<TrackNode> tail = path.get(sz - 1);
        long trackGen = CreateTrackGraphBridge.syncGeneration();
        if (path == rec.cachedNavPathRef
                && sz == rec.cachedNavPathSize
                && head == rec.cachedNavPathHead
                && tail == rec.cachedNavPathTail
                && trackGen == rec.cachedNavPathTrackGen) {
            return rec.cachedPlannedHexieEdges;
        }
        List<DirectedEdge> built = extractPlannedHexieEdges(rec.dimensionId, rec.train.navigation);
        rec.cachedNavPathRef = path;
        rec.cachedNavPathSize = sz;
        rec.cachedNavPathHead = head;
        rec.cachedNavPathTail = tail;
        rec.cachedNavPathTrackGen = trackGen;
        rec.cachedPlannedHexieEdges = built;
        return built;
    }

    /** Converts Create {@link Navigation#currentPath} into ordered V3 {@link DirectedEdge}s for turnout steering. */
    private static List<DirectedEdge> extractPlannedHexieEdges(String dim, Navigation nav) {
        List<Couple<TrackNode>> path = CreateWaypointSupport.currentPath(nav);
        if (path == null || path.isEmpty()) {
            return List.of();
        }
        List<DirectedEdge> out = new ArrayList<>(path.size());
        for (Couple<TrackNode> couple : path) {
            if (couple == null) continue;
            TrackNode a = couple.getFirst();
            TrackNode b = couple.getSecond();
            if (a == null || b == null) continue;
            Optional<Long> edgeIdOpt = CreateTrackGraphBridge.lookupHexieEdgeId(dim, a, b);
            if (edgeIdOpt.isEmpty()) continue;
            long edgeId = edgeIdOpt.get();
            Optional<CreateEdgeRef> refOpt = CreateTrackGraphBridge.lookupEdge(dim, edgeId);
            if (refOpt.isEmpty()) continue;
            CreateEdgeRef ref = refOpt.get();
            Direction dir = (ref.from() != null
                    && java.util.Objects.equals(a.getLocation(), ref.from().getLocation()))
                    ? Direction.FORWARD
                    : Direction.BACKWARD;
            out.add(new DirectedEdge(edgeId, dir));
        }
        return out;
    }

    // =========================================================================
    // TravellingPoint Sweep, Drift-Free Snap, Shadow Entity & Cargo Sync
    // =========================================================================

    private static void sweepTravellingPoints(HexieShadowTrain train, ServerLevel level, double deltaS) {
        boolean forward = deltaS > 0.0;
        TravellingPoint front = forward
                ? train.carriages.getFirst().getLeadingPoint()
                : train.carriages.getLast().getTrailingPoint();
        TravellingPoint back = forward
                ? train.carriages.getLast().getTrailingPoint()
                : train.carriages.getFirst().getLeadingPoint();
        if (front == null || front.edge == null || back == null || back.edge == null) return;

        TravellingPoint.IEdgePointListener nativeFront = train.frontSignalListener();
        TravellingPoint.IEdgePointListener nativeBack = train.backSignalListener();
        TravellingPoint.ITrackSelector selector = train.navigation.isActive()
                ? train.navigation.control(front)
                : front.steer(train.manualSteer, Vec3.ZERO);

        TrackGraph travelGraph = RailxCompat.connected(train.graph);
        RailwaysCompat.sweep(() -> {
            front.travel(
                    travelGraph,
                    deltaS,
                    selector,
                    (dist, event) -> {
                        Object pt = event.getFirst();
                        TrackNode entering = event.getSecond().getSecond();
                        // Waypoint passage: advance schedule without snapping/stopping V3 motion.
                        if (pt instanceof GlobalStation station
                                && station == train.navigation.destination
                                && CreateWaypointSupport.currentInstruction(train)
                                && !train.runtime.paused && !train.runtime.completed
                                && station.canApproachFrom(entering)) {
                            train.navigation.distanceToDestination = 0.0;
                            station.reserveFor(train);
                            train.arriveAt(station);
                            train.navigation.destination = null;
                            train.navigation.cancelNavigation();
                            train.waypointTransitionTicks = 40;
                            return false;
                        }
                        if (pt instanceof SignalBoundary signal) {
                            if (train.navigation.waitingForSignal != null
                                    && train.navigation.waitingForSignal.getFirst().equals(signal.id)) {
                                train.navigation.waitingForSignal = null;
                                train.navigation.ticksWaitingForSignal = 0;
                            }
                            UUID groupId = signal.getGroup(entering);
                            SignalEdgeGroup grp = groupId != null ? Create.RAILWAYS.signalEdgeGroups.get(groupId) : null;
                            if (grp != null) {
                                grp.reserved = signal;
                                train.reservedSignalBlocks.remove(groupId);
                                train.occupiedSignalBlocks.put(groupId, signal.id);
                            }
                            return false;
                        }
                        // Suppress Create's native station stop-snap (Z5 AutomaticTrainControl + checkStationStop owns docking).
                        if (pt instanceof GlobalStation) {
                            return false;
                        }
                        // Forward TrackObserver and ALL third-party custom EdgePointTypes to Create's native listener!
                        nativeFront.test(dist, event);
                        return false;
                    },
                    front.ignoreTurns());

            back.travel(
                    travelGraph,
                    deltaS,
                    back.steer(train.manualSteer, Vec3.ZERO),
                    (dist, event) -> {
                        nativeBack.test(dist, event);
                        return false;
                    },
                    back.ignoreTurns());
        });

        if (train.navigation.destination != null) {
            try {
                ((CreateShadowTrainAccess) (Object) train).hexie$updateNavigationTarget(level, deltaS);
            } catch (RuntimeException ignored) {
                double travelled = train.navigation.destinationBehindTrain ? -deltaS : deltaS;
                train.navigation.distanceToDestination -= travelled;
            }
        }
    }

    private static void snapPointsToBogeySamples(
            TrainSimulationWorld sim,
            TrainSimulationWorld.ConsistState state,
            ShadowRecord rec,
            ConsistMotionStep step,
            String dim) {
        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(dim);
        if (net == null) return;
        List<ConsistMotionStep.BogeyTrackSample> allSamples = step.bogeySamples();
        int carCount = rec.carriages.size();
        Map<UUID, ConsistMotionStep.BogeyTrackSample[]> byCar = new HashMap<>(carCount * 2 + 2);
        for (int si = 0, ssz = allSamples.size(); si < ssz; si++) {
            ConsistMotionStep.BogeyTrackSample bs = allSamples.get(si);
            ConsistMotionStep.BogeyTrackSample[] pair = byCar.get(bs.carriageId());
            if (pair == null) {
                byCar.put(bs.carriageId(), new ConsistMotionStep.BogeyTrackSample[]{bs, bs});
            } else {
                if (bs.routeDistanceM() > pair[0].routeDistanceM()) pair[0] = bs;
                if (bs.routeDistanceM() < pair[1].routeDistanceM()) pair[1] = bs;
            }
        }
        Set<UUID> liveOccupiedGroups = new HashSet<>(carCount * 2 + 2);
        for (int ci = 0; ci < carCount; ci++) {
            ShadowCarriageBinding binding = rec.carriages.get(ci);
            ConsistMotionStep.BogeyTrackSample[] pair = byCar.get(binding.carriageId);
            if (pair == null) continue;
            snapSinglePoint(dim, net, binding.createCarriage.getLeadingPoint(), pair[0], liveOccupiedGroups);
            snapSinglePoint(dim, net, binding.createCarriage.getTrailingPoint(), pair[1], liveOccupiedGroups);
        }
        // Keep Create occupiedSignalBlocks 100% synchronized with live bogey spans (prevents stuck red blocks).
        if (!liveOccupiedGroups.isEmpty()) {
            rec.train.occupiedSignalBlocks.keySet().retainAll(liveOccupiedGroups);
            for (UUID g : liveOccupiedGroups) {
                rec.train.occupiedSignalBlocks.putIfAbsent(g, g);
            }
        }
        RailxCompat.synchronizeGraph(rec.train);
    }

    private static void snapSinglePoint(
            String dim,
            TrackNetwork net,
            TravellingPoint tp,
            ConsistMotionStep.BogeyTrackSample sample,
            Set<UUID> outGroups) {
        if (tp == null || sample == null || !CreateTrackGraphBridge.isCreateEdge(sample.edgeId())) {
            return;
        }
        Optional<CreateEdgeRef> refOpt = CreateTrackGraphBridge.lookupEdge(dim, sample.edgeId());
        if (refOpt.isEmpty()) return;
        CreateEdgeRef ref = refOpt.get();
        double hexieLen = net.hasEdge(sample.edgeId())
                ? net.arcLength(sample.edgeId()).length()
                : ref.edge().getLength();
        double frac = hexieLen > 1e-9 ? Math.clamp(sample.edgeArcLengthM() / hexieLen, 0.0, 1.0) : 0.0;

        boolean forward = sample.edgeDirection() == Direction.FORWARD;
        TrackNode n1 = forward ? ref.from() : ref.to();
        TrackNode n2 = forward ? ref.to() : ref.from();
        TrackEdge directed = CreateWaypointSupport.edgeBetween(ref.graph(), n1, n2);
        boolean effForward = forward;
        if (directed == null) {
            n1 = ref.from();
            n2 = ref.to();
            directed = ref.edge();
            effForward = !ref.edgeInverted();
        }
        double createLen = directed.getLength();
        double pos = (effForward ? frac : (1.0 - frac)) * createLen;
        tp.node1 = n1;
        tp.node2 = n2;
        tp.edge = directed;
        tp.position = Math.clamp(pos, 0.0, createLen);
        RailxCompat.setDestinationGraph(tp, ref.graph());

        if (directed.getEdgeData() != null) {
            UUID groupId = directed.getEdgeData().getGroupAtPosition(ref.graph(), tp.position);
            if (groupId == null) {
                groupId = directed.getEdgeData().getEffectiveEdgeGroupId(ref.graph());
            }
            if (groupId != null) {
                outGroups.add(groupId);
            }
        }
    }

    /** Project CEE's contact volume in the same local coordinates as the movement actor, including roll. */
    public static Vec3 projectContact(Carriage carriage, BlockPos pos, double height, double longitudinal) {
        ShadowRecord rec = SHADOWS.get(carriage.train.id);
        if (rec == null || rec.train != carriage.train) return null;
        for (var binding : rec.carriages) {
            if (binding.createCarriage != carriage || binding.pose == null) continue;
            var block = binding.contraption.getBlocks().get(pos);
            double offset = block == null || block.nbt() == null ? 0
                    : block.nbt().getDouble(willow.train.hexie.compat.create.cee.PantographMounting.OFFSET);
            Vec point = binding.pose.transform(new Vec(pos.getX() + 0.5, pos.getY() + offset + height,
                    pos.getZ() + 0.5 + longitudinal));
            return new Vec3(point.x(), point.y(), point.z());
        }
        return null;
    }

    private static void syncShadowEntitiesAndCargo(
            TrainSimulationWorld sim, ServerLevel level, ShadowRecord rec) {
        MinecraftServer server = level.getServer();
        long tick = server != null ? server.getTickCount() : Long.MIN_VALUE;
        if (tick != Long.MIN_VALUE && rec.lastEntityCargoSyncTick == tick) {
            return;
        }
        rec.lastEntityCargoSyncTick = tick;
        boolean anyStalled = false;
        for (ShadowCarriageBinding binding : rec.carriages) {
            CarriageBlockSpace space = sim.consists().blockSpace(binding.carriageId).orElse(null);
            if (space == null) continue;

            syncChangedBlocks(binding, space);
            // Preserve live actors and Flywheel visuals for edits outside the mirrored subset.
            if (space.revision() != binding.contraption.sourceSpaceRevision()) {
                long nextHash = ShadowCarriageContraption.computeManagedContentHash(space);
                if (nextHash == binding.managedContentHash) {
                    binding.contraption.markSourceSpaceRevision(space.revision());
                } else {
                    // Stop the old actors before their contexts and storage are replaced.
                    if (binding.entity != null && !binding.entity.isRemoved()) {
                        binding.entity.discard();
                        binding.entity = null;
                    } else {
                        binding.contraption.syncCargoBackToBlockSpace(level, space, binding.cargo, false);
                    }
                    binding.contraption.populateFromBlockSpace(level, space, binding.cargo);
                    binding.managedContentHash = ShadowCarriageContraption.computeManagedContentHash(space);
                    CeeCompat.bindCarriage(binding.contraption, binding.createCarriage);
                }
            }

            // Update Create DimensionalCarriageEntity positionAnchor & directional rotationAnchors so
            // Track Map, CRN, CEE catenary/pantographs, and CEE electric train sounds see exact pose.
            Pose pose = binding.pose = space.worldPose();
            Vec p = pose.position();
            if (Double.isFinite(p.x()) && Double.isFinite(p.y()) && Double.isFinite(p.z())) {
                Vec3 worldVec = new Vec3(p.x(), p.y(), p.z());
                Vec fwd = pose.rotation() != null ? pose.rotation().rotate(new Vec(0.0, 0.0, 1.0)) : new Vec(0.0, 0.0, 1.0);
                Vec3 backVec = new Vec3(p.x() - fwd.x(), p.y() - fwd.y(), p.z() - fwd.z());
                var dce = binding.createCarriage.getDimensional(level);
                dce.positionAnchor = worldVec;
                dce.rotationAnchors = Couple.create(worldVec, backVec);
                RailxCompat.synchronizePose(dce, extractRollRadians(pose));

                // Maintain a lightweight zero-collision, non-saved ShadowCarriageEntity whenever this
                // carriage hosts Create-managed blocks/actors OR is the lead carriage (so addons calling
                // carriage.anyAvailableEntity() for weather/biome/sound/proximity conditions always see a host).
                boolean needsShadowEntity = (binding.index == 0 && rec.train.graph != null)
                    || binding.contraption.hasManagedContent();
                BlockPos blockPos = BlockPos.containing(worldVec);
                boolean chunkTicking = needsShadowEntity && level.isPositionEntityTicking(blockPos);
                if (chunkTicking) {
                    if (binding.entity == null || binding.entity.isRemoved() || binding.entity.level() != level) {
                        ShadowCarriageEntity spawned = ShadowCarriageEntity.create(
                                ShadowCarriageEntityInit.SHADOW_CARRIAGE.get(),
                                level,
                                rec.trainId,
                                binding.carriageId,
                                binding.index,
                                binding.createCarriage,
                                binding.contraption);
                        spawned.setPos(worldVec.x, worldVec.y, worldVec.z);
                        binding.contraption.startMoving(level);
                        binding.contraption.onEntityInitialize(level, spawned);
                        if (!level.addFreshEntity(spawned)) {
                            spawned.discard();
                            continue;
                        }
                        binding.entity = spawned;
                        dce.entity = new java.lang.ref.WeakReference<>(spawned);
                    }
                    if (binding.createCarriage.stalled || binding.entity.isStalled()) {
                        anyStalled = true;
                    }
                } else if (binding.entity != null && !binding.entity.isRemoved()) {
                    binding.entity.discard();
                    binding.entity = null;
                }
            }

            // Flush any PSI/PFI/Mail/Player cargo changes back to V3 CarriageBlockSpace.
            if (binding.contraption.syncCargoBackToBlockSpace(level, space, binding.cargo, false)) {
                binding.managedContentHash = ShadowCarriageContraption.computeManagedContentHash(space);
            }
        }
        rec.train.psiStalled = anyStalled;
    }

    private static void flushRecordCargo(
            MinecraftServer server, TrainSimulationWorld sim, ShadowRecord rec, boolean force) {
        if (server == null || sim == null || rec == null) return;
        ServerLevel level = levelForDimension(server, rec.dimensionId);
        if (level == null) return;
        for (ShadowCarriageBinding b : rec.carriages) {
            // Live entities flush once in remove(), after stopMoving.
            if (b.entity != null && !b.entity.isRemoved()) continue;
            sim.consists().blockSpace(b.carriageId).ifPresent(space ->
                    b.contraption.syncCargoBackToBlockSpace(level, space, b.cargo, force));
        }
    }

    // =========================================================================
    // Shadow Train Construction / Rebuild / Removal
    // =========================================================================

    private static ShadowRecord rebuildShadow(
            TrainSimulationWorld sim, ConsistTopology topo, TrainSimulationWorld.ConsistState state) {
        return rebuildAssembly(sim, topo, state, true);
    }

    private static ShadowRecord rebuildAssembly(
            TrainSimulationWorld sim, ConsistTopology topo, TrainSimulationWorld.ConsistState state, boolean onCreate) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        GlobalRailwayManager railways = Create.RAILWAYS;
        if (server == null || (onCreate && railways == null)) return null;

        String dim = CreateTrackGraphBridge.normalizeDimension(state.dimensionId());
        ServerLevel level = levelForDimension(server, dim);
        TrackNetwork net = NeoForgeHexieServerState.trackNetwork(dim);
        if (level == null || (onCreate && net == null)) return null;

        TrackGraph graph = onCreate ? findPrimaryCreateGraph(dim, state) : null;
        if (onCreate && graph == null) return null;

        // A graph refresh may publish bogey edges over several ticks. Keep the previous shadow
        // and its cargo/control session until all replacement points are available.
        List<UUID> carIds = topo.orderedCarriages();
        if (carIds.isEmpty()) return null;
        TravellingPoint[] leading = new TravellingPoint[carIds.size()];
        TravellingPoint[] trailing = new TravellingPoint[carIds.size()];
        for (int i = 0; i < carIds.size(); i++) {
            if (!onCreate) {
                leading[i] = new TravellingPoint();
                trailing[i] = new TravellingPoint();
                continue;
            }
            leading[i] = initialPointForCarriage(dim, net, state, carIds.get(i), true);
            trailing[i] = initialPointForCarriage(dim, net, state, carIds.get(i), false);
            if (leading[i] == null || trailing[i] == null) return null;
        }

        // Detach before reading the frozen state. Navigation cancellation must not erase the target.
        ShadowRecord local = LOCAL_ASSEMBLIES.get(topo.trainId());
        if (local != null) removeLocal(topo.trainId(), true);
        ShadowRecord previous = SHADOWS.get(topo.trainId());
        if (previous != null) removeShadow(topo.trainId(), true);

        List<Carriage> createCarriages = new ArrayList<>(carIds.size());
        List<ShadowCarriageBinding> bindings = new ArrayList<>(carIds.size());
        List<Integer> spacings = new ArrayList<>(Math.max(0, carIds.size() - 1));

        for (int i = 0; i < carIds.size(); i++) {
            UUID carId = carIds.get(i);
            var def = topo.definitions().get(carId);
            int bogeySpacing = 8;
            if (def != null && def.bogeys().size() >= 2) {
                double minOff = Double.POSITIVE_INFINITY;
                double maxOff = Double.NEGATIVE_INFINITY;
                for (var b : def.bogeys()) {
                    double off = b.offset();
                    if (off < minOff) minOff = off;
                    if (off > maxOff) maxOff = off;
                }
                if (Double.isFinite(minOff) && Double.isFinite(maxOff) && maxOff > minOff) {
                    bogeySpacing = Math.max(1, (int) Math.round(maxOff - minOff));
                }
            }
            TravellingPoint leadTp = leading[i];
            TravellingPoint trailTp = trailing[i];
            CarriageBogey leadBogey = new CarriageBogey(
                    RailwaysCompat.bogey(leadTp), false, new CompoundTag(), leadTp, onCreate ? CreateWaypointSupport.copyPoint(leadTp) : new TravellingPoint());
            CarriageBogey trailBogey = new CarriageBogey(
                    RailwaysCompat.bogey(trailTp), false, new CompoundTag(), trailTp, onCreate ? CreateWaypointSupport.copyPoint(trailTp) : new TravellingPoint());
            Carriage carriage = new Carriage(leadBogey, trailBogey, bogeySpacing);

            ShadowCarriageContraption contraption = new ShadowCarriageContraption();
            TrainCargoManager cargo = carriage.storage;
            CarriageBlockSpace space = sim.consists().blockSpace(carId).orElse(null);
            if (space != null) {
                contraption.populateFromBlockSpace(level, space, cargo);
            }
            createCarriages.add(carriage);
            ShadowCarriageBinding createdBinding = new ShadowCarriageBinding(carId, i, carriage, contraption, cargo);
            createdBinding.managedContentHash = ShadowCarriageContraption.computeManagedContentHash(space);
            bindings.add(createdBinding);
            if (i + 1 < carIds.size()) {
                var nextDef = topo.definitions().get(carIds.get(i + 1));
                int gap = 3;
                if (def != null && nextDef != null) {
                    double rearToBogey = Math.max(0.0, def.rearExtent() - bogeySpacing * 0.5);
                    double nextSpan = 0.0;
                    if (nextDef.bogeys().size() >= 2) {
                        double nMin = Double.POSITIVE_INFINITY, nMax = Double.NEGATIVE_INFINITY;
                        for (var nb : nextDef.bogeys()) {
                            if (nb.offset() < nMin) nMin = nb.offset();
                            if (nb.offset() > nMax) nMax = nb.offset();
                        }
                        if (Double.isFinite(nMin) && Double.isFinite(nMax)) nextSpan = nMax - nMin;
                    }
                    double frontToBogey = Math.max(0.0, nextDef.frontExtent() - nextSpan * 0.5);
                    gap = Math.max(1, (int) Math.round(rearToBogey + frontToBogey));
                }
                spacings.add(gap);
            }
        }

        // Detaching a previous shadow can have just committed a final rename.
        String trainName = sim.consists().consist(topo.trainId()).orElse(topo).trainName();
        HexieShadowTrain shadow = new HexieShadowTrain(
                topo.trainId(), graph, createCarriages, spacings, carIds, ShadowTrainSavedData.displayName(trainName));
        shadow.speed = topo.speedMps() / 20.0;
        for (Carriage c : shadow.carriages) {
            c.setTrain(shadow);
        }
        for (ShadowCarriageBinding binding : bindings) {
            CeeCompat.bindCarriage(binding.contraption, binding.createCarriage);
            // CEE reads getPresentDimensions().getFirst() as soon as a train is published.
            binding.createCarriage.getDimensional(level);
        }
        if (previous != null) {
            shadow.strictSignals = previous.train.strictSignals;
            CeeCompat.restore(previous.train, shadow);
        }
        if (local != null) CeeCompat.restore(local.train, shadow);
        if (!onCreate) {
            var rec = new ShadowRecord(topo.trainId(), shadow, bindings, computeTopologyHash(topo), dim);
            PENDING_REBUILDS.remove(topo.trainId());
            LOCAL_ASSEMBLIES.put(topo.trainId(), rec);
            return rec;
        }
        RailxCompat.synchronizeGraph(shadow);
        ShadowRecord rec = new ShadowRecord(topo.trainId(), shadow, bindings, computeTopologyHash(topo), dim);
        rec.savedData = ShadowTrainSavedData.get(server);
        restoreExecution(rec, rec.savedData.snapshot(topo.trainId()), server.registryAccess());
        updatePassengerDisplayCache(shadow);
        rec.savedData.bind(topo.trainId(), () -> snapshotShadow(rec, server.registryAccess()));

        railways.addTrain(shadow);
        try {
            CatnipServices.NETWORK.sendToAllClients(new AddTrainPacket(shadow));
        } catch (Throwable ignored) {
            // Safe when called during early server startup before players join.
        }

        PENDING_REBUILDS.remove(topo.trainId());
        SHADOWS.put(topo.trainId(), rec);
        for (var binding : rec.carriages) {
            SHADOW_CARRIAGES.put(binding.carriageId, binding.createCarriage);
        }
        CreateOccupancyBridge.onShadowAttached(topo.trainId());
        return rec;
    }

    private static void clearPublishedPlan(TrainSimulationWorld sim, ShadowRecord rec) {
        if (!rec.publishedPlan.isEmpty() && sim != null && sim.plannedRoute(rec.trainId) == rec.publishedPlan) {
            sim.setPlannedRoute(rec.trainId, List.of());
        }
        rec.publishedPlan = List.of();
    }

    private static void tickLocalAssembly(MinecraftServer server, TrainSimulationWorld sim, ConsistTopology topo,
                                          TrainSimulationWorld.ConsistState state) {
        if (server == null) return;
        UUID trainId = topo.trainId();
        var previous = SHADOWS.get(trainId);
        if (previous != null) removeShadow(trainId, true);
        var local = LOCAL_ASSEMBLIES.get(trainId);
        String dimension = CreateTrackGraphBridge.normalizeDimension(state.dimensionId());
        ServerLevel level = levelForDimension(server, dimension);
        if (level == null) {
            removeLocal(trainId, true);
            return;
        }
        if (local == null || local.topologyHash != computeTopologyHash(topo)
                || !dimension.equals(local.dimensionId) || PENDING_REBUILDS.contains(trainId)) {
            local = rebuildAssembly(sim, topo, state, false);
            if (local != null && previous != null) CeeCompat.restore(previous.train, local.train);
        }
        if (local != null) {
            syncTrainName(sim, local, false);
            local.train.speed = state.lastSpeedMps() / 20.0;
            syncShadowEntitiesAndCargo(sim, level, local);
        }
    }

    private static void removeLocal(UUID trainId, boolean flushCargo) {
        ShadowRecord rec = LOCAL_ASSEMBLIES.remove(trainId);
        if (rec == null) return;
        if (flushCargo) syncTrainName(NeoForgeHexieServerState.simulationWorld(), rec, false);
        closeAssembly(rec, flushCargo);
        rec.train.invalid = true;
    }

    private static void closeAssembly(ShadowRecord rec, boolean flushCargo) {
        if (flushCargo) {
            flushRecordCargo(ServerLifecycleHooks.getCurrentServer(),
                    NeoForgeHexieServerState.simulationWorld(), rec, true);
        }
        for (ShadowCarriageBinding b : rec.carriages) {
            if (b.entity != null && !b.entity.isRemoved()) {
                b.entity.discard();
            }
        }
        CeeCompat.release(rec.train);
    }

    private static void removeShadow(UUID trainId, boolean flushCargo) {
        ShadowRecord rec = SHADOWS.remove(trainId);
        if (rec == null) return;
        for (var binding : rec.carriages) {
            // A split or merge may already have published a new binding for this UUID.
            SHADOW_CARRIAGES.remove(binding.carriageId, binding.createCarriage);
        }
        if (flushCargo) {
            syncTrainName(NeoForgeHexieServerState.simulationWorld(), rec, false);
            persistRuntimeProgressToConsole(ServerLifecycleHooks.getCurrentServer(),
                    NeoForgeHexieServerState.simulationWorld(), rec);
            rec.savedData.detach(trainId);
        } else {
            rec.savedData.remove(trainId);
        }
        clearPublishedPlan(NeoForgeHexieServerState.simulationWorld(), rec);
        closeAssembly(rec, flushCargo);
        HexieShadowTrain train = rec.train;
        GlobalStation st = train.getCurrentStation();
        if (st != null) {
            st.cancelReservation(train);
            train.leaveStation();
        }
        if (train.navigation.destination != null) {
            train.navigation.destination.cancelReservation(train);
            train.navigation.cancelNavigation();
        }
        GlobalRailwayManager railways = Create.RAILWAYS;
        if (railways != null) {
            if (railways.signalEdgeGroups != null) {
                for (UUID groupId : train.occupiedSignalBlocks.keySet()) {
                    SignalEdgeGroup g = railways.signalEdgeGroups.get(groupId);
                    if (g != null) g.trains.remove(train);
                }
                for (UUID groupId : train.reservedSignalBlocks) {
                    SignalEdgeGroup g = railways.signalEdgeGroups.get(groupId);
                    if (g != null) g.trains.remove(train);
                }
            }
            train.allowRemovalFromManager = true;
            train.invalid = true;
            if (railways.trains.get(trainId) != train) return;
            railways.removeTrain(trainId);
            try {
                CatnipServices.NETWORK.sendToAllClients(new RemoveTrainPacket(train));
            } catch (Throwable ignored) {
            }
        }
    }

    // =========================================================================
    // Helper Queries (Graph, Passenger Count, CEE Power, PIS Projection, Station Dist)
    // =========================================================================

    private static boolean isConsistOnCreateTrack(TrainSimulationWorld.ConsistState state) {
        RouteBinding binding = state.routeBinding();
        // A native Create train needs valid travelling points throughout the occupied span.
        // While straddling backends the occupancy sinks still report each backend's own part.
        return binding != null && binding.ownsSpan(state.headDistanceM(-1), state.headDistanceM(1),
                CreateTrackGraphBridge::isCreateEdge);
    }

    private static TrackGraph findPrimaryCreateGraph(String dim, TrainSimulationWorld.ConsistState state) {
        RouteBinding binding = state.routeBinding();
        if (binding == null) return null;
        double head = state.headDistanceM(state.lastSpeedMps() < 0.0 ? -1 : 1);
        if (!Double.isFinite(head)) return null;
        return CreateTrackGraphBridge.lookupEdge(dim, binding.locateEdge(head).edgeId())
                .map(CreateEdgeRef::graph).orElse(null);
    }

    private static TravellingPoint initialPointForCarriage(
            String dim, TrackNetwork net, TrainSimulationWorld.ConsistState state, UUID carriageId, boolean leading) {
        RouteBinding binding = state.routeBinding();
        if (binding == null) return null;
        double targetRouteDist = Double.NaN;
        // Prefer exact leading/trailing bogey route distance when available so stationary Navigation
        // starts from the exact carriage ends instead of collapsing both points onto the center.
        var runtime = state.runtime();
        if (runtime != null && runtime.placement() != null && runtime.placement().bogeyPositions() != null) {
            var def = runtime.definition(carriageId);
            if (def != null && !def.bogeys().isEmpty()) {
                double best = leading ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
                for (var bd : def.bogeys()) {
                    var bp = runtime.placement().bogeyPositions().get(bd.id());
                    if (bp != null && Double.isFinite(bp.distance())) {
                        best = leading ? Math.max(best, bp.distance()) : Math.min(best, bp.distance());
                    }
                }
                if (Double.isFinite(best)) {
                    targetRouteDist = best;
                }
            }
        }
        if (!Double.isFinite(targetRouteDist)) {
            for (var cs : state.runtime().states()) {
                if (carriageId.equals(cs.id())) {
                    targetRouteDist = cs.distance();
                    break;
                }
            }
        }
        if (!Double.isFinite(targetRouteDist)) return null;
        RouteBinding.EdgePosition ep = binding.locateEdge(targetRouteDist);
        Optional<CreateEdgeRef> refOpt = CreateTrackGraphBridge.lookupEdge(dim, ep.edgeId());
        if (refOpt.isEmpty()) return null;
        CreateEdgeRef ref = refOpt.get();
        double hexieLen = net.hasEdge(ep.edgeId()) ? net.arcLength(ep.edgeId()).length() : ref.edge().getLength();
        double frac = hexieLen > 1e-9 ? Math.clamp(ep.edgeArcLengthM() / hexieLen, 0.0, 1.0) : 0.5;
        boolean forward = ep.direction() == Direction.FORWARD;
        TrackNode n1 = forward ? ref.from() : ref.to();
        TrackNode n2 = forward ? ref.to() : ref.from();
        TrackEdge edge = CreateWaypointSupport.edgeBetween(ref.graph(), n1, n2);
        if (edge == null) {
            n1 = ref.from();
            n2 = ref.to();
            edge = ref.edge();
            forward = !ref.edgeInverted();
        }
        double pos = (forward ? frac : (1.0 - frac)) * edge.getLength();
        return RailxCompat.createPoint(ref.graph(), n1, n2, edge, Math.clamp(pos, 0.0, edge.getLength()), false);
    }

    private static double extractRollRadians(Pose pose) {
        if (pose == null || pose.rotation() == null) {
            return 0.0;
        }
        Vec fwd = pose.rotation().rotate(new Vec(0.0, 0.0, 1.0));
        Vec up = pose.rotation().rotate(new Vec(0.0, 1.0, 0.0));
        // levelRight = (0, 1, 0) x fwd = (fwd.z, 0, -fwd.x)
        double rx = fwd.z();
        double rz = -fwd.x();
        double rLenSq = rx * rx + rz * rz;
        if (rLenSq < 1e-8) {
            return 0.0;
        }
        double invR = 1.0 / Math.sqrt(rLenSq);
        rx *= invR;
        rz *= invR;
        // levelUp = fwd x levelRight
        double ux = fwd.y() * rz;
        double uy = fwd.z() * rx - fwd.x() * rz;
        double uz = -fwd.y() * rx;
        double uLenSq = ux * ux + uy * uy + uz * uz;
        if (uLenSq < 1e-8) {
            return 0.0;
        }
        double invU = 1.0 / Math.sqrt(uLenSq);
        double sinRoll = -(up.x() * rx + up.z() * rz);
        double cosRoll = (up.x() * ux + up.y() * uy + up.z() * uz) * invU;
        double roll = Math.atan2(sinRoll, cosRoll);
        return Math.abs(roll) < 1e-4 ? 0.0 : roll;
    }

    private static double stationDistanceAlongRoute(HexieShadowTrain train, GlobalStation station) {
        if (train == null || station == null || train.graph == null || train.carriages.isEmpty()) {
            return Double.NaN;
        }
        if (train.navigation.destination == station && Double.isFinite(train.navigation.distanceToDestination)) {
            return train.navigation.distanceToDestination;
        }
        TravellingPoint front = train.currentlyBackwards
                ? train.carriages.getLast().getTrailingPoint()
                : train.carriages.getFirst().getLeadingPoint();
        if (front == null || front.edge == null) return Double.NaN;
        TrackNode sA = train.graph.locateNode(station.edgeLocation.getFirst());
        TrackNode sB = train.graph.locateNode(station.edgeLocation.getSecond());
        if (sA == null || sB == null) return Double.NaN;
        if ((sA.equals(front.node1) && sB.equals(front.node2))
                || (sA.equals(front.node2) && sB.equals(front.node1))) {
            double stLoc = station.getLocationOn(front.edge);
            return stLoc - front.position;
        }
        return Double.NaN;
    }

    private static boolean isOnConsist(ServerPlayer player, ConsistTopology topo) {
        if (player.getVehicle() instanceof ShadowCarriageEntity shadow && !shadow.isRemoved()) {
            return shadow.hexieCarriageId().filter(topo::containsCarriage).isPresent();
        }
        if (ServerCarriagePlayerManager.attachedCarriageId(player.getUUID()).filter(topo::containsCarriage).isPresent()) {
            return true;
        }
        return player.getVehicle() instanceof HexieSeatEntity seat && !seat.isRemoved()
                && (seat.attachedCarriageId().filter(topo::containsCarriage).isPresent()
                || seat.cabTrainId().filter(topo.trainId()::equals).isPresent());
    }

    private static int countPlayersOnConsist(MinecraftServer server, ConsistTopology topo) {
        if (server == null || topo == null) return 0;
        int count = 0;
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (sp == null || sp.isSpectator()) continue;
            boolean onTrain = isOnConsist(sp, topo);
            if (onTrain) count++;
        }
        return count;
    }

    private static void updatePassengerDisplayCache(HexieShadowTrain train) {
        Schedule schedule = train.runtime.getSchedule();
        String trainName = train.name != null ? train.name.getString() : "";
        if (schedule == null || schedule.entries.isEmpty()) {
            train.displayTrainTitle = trainName;
            train.displayOrigin = "";
            train.displayDestination = "";
            return;
        }
        String origin = "";
        String destination = "";
        boolean found = false;
        for (var entry : schedule.entries) {
            ScheduleInstruction inst = entry.instruction;
            if (inst instanceof DestinationInstruction dest && !CreateWaypointSupport.isWaypointInstruction(dest)) {
                String stationName = dest.getFilter();
                if (!found) {
                    origin = stationName;
                    found = true;
                }
                destination = stationName;
            }
        }
        String title = train.runtime.currentTitle != null ? train.runtime.currentTitle.strip() : "";
        train.displayTrainTitle = title.isEmpty() ? trainName : title;
        train.displayOrigin = origin;
        train.displayDestination = destination;
    }

    private Optional<NeoForgeCabBridge.PassengerDisplayEndpoints> readPassengerDisplay(UUID trainId) {
        ShadowRecord rec = trainId != null ? SHADOWS.get(trainId) : null;
        if (rec == null) return Optional.empty();
        HexieShadowTrain t = rec.train;
        if (t.displayTrainTitle.isEmpty() && t.displayOrigin.isEmpty() && t.displayDestination.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new NeoForgeCabBridge.PassengerDisplayEndpoints(
                t.displayTrainTitle, t.displayOrigin, t.displayDestination));
    }

    private static int computeTopologyHash(ConsistTopology topo) {
        return java.util.Objects.hash(topo.orderedCarriages(), topo.reversed());
    }

    private static ServerLevel levelForDimension(MinecraftServer server, String dim) {
        if (server == null || dim == null || dim.isBlank()) return null;
        ResourceLocation loc = ResourceLocation.tryParse(dim);
        if (loc == null) return null;
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, loc));
    }

    // =========================================================================
    // AutomationBackend SPI (#7)
    // =========================================================================

    @Override
    public Optional<AutomationIntent> pollIntent(
            UUID trainId,
            RouteCursor headCursor,
            double currentSpeedMps,
            ControlAuthority activeAuthority) {
        if (activeAuthority != null && activeAuthority.overrides(ControlAuthority.BACKEND_ATO)) {
            return Optional.empty();
        }
        ShadowRecord rec = trainId != null ? SHADOWS.get(trainId) : null;
        if (rec == null) return Optional.empty();
        HexieShadowTrain train = rec.train;
        if (!train.navigation.isActive() && !train.stationStop.state().waitingForDeparture()) {
            return Optional.empty();
        }
        List<DirectedEdge> planned = extractPlannedHexieEdgesCached(rec);
        StationDirectoryFeed.DoorSide doors = train.stationStop.state().waitingForDeparture()
                ? StationDirectoryFeed.DoorSide.BOTH
                : StationDirectoryFeed.DoorSide.NONE;
        return Optional.of(new AutomationIntent(
                Double.NaN,
                0L,
                Double.NaN,
                doors,
                0,
                train.honk,
                null,
                false,
                planned));
    }

    @Override
    public Optional<SchedulePort> schedulePort() {
        return Optional.of(new SchedulePort() {
            @Override
            public Optional<ScheduleSnapshot> readSchedule(UUID trainId) {
                ShadowRecord rec = trainId != null ? SHADOWS.get(trainId) : null;
                if (rec == null) return Optional.empty();
                Schedule sch = rec.train.runtime.getSchedule();
                if (sch == null) return Optional.empty();
                List<Waypoint> wps = new ArrayList<>();
                for (var entry : sch.entries) {
                    if (entry.instruction instanceof DestinationInstruction dest) {
                        wps.add(new Waypoint(dest.getFilter(), "", 0, Map.of()));
                    }
                }
                return Optional.of(new ScheduleSnapshot(
                        trainId,
                        rec.train.displayTrainTitle,
                        Math.max(0, rec.train.runtime.currentEntry),
                        sch.cyclic,
                        wps));
            }

            @Override
            public boolean writeSchedule(UUID trainId, ScheduleSnapshot schedule) {
                return false;
            }
        });
    }

    @Override
    public Optional<RoutePreviewQuery> routePreview() {
        return Optional.of((trainId, lookaheadMeters) -> {
            ShadowRecord rec = trainId != null ? SHADOWS.get(trainId) : null;
            if (rec == null || !rec.train.navigation.isActive()) return Optional.empty();
            List<DirectedEdge> edges = extractPlannedHexieEdgesCached(rec);
            String nextStation = rec.train.navigation.destination != null
                    ? rec.train.navigation.destination.name : "";
            double dist = Math.max(0.0, rec.train.navigation.distanceToDestination);
            return Optional.of(new RoutePreview(edges, List.of(), nextStation, dist));
        });
    }
}
