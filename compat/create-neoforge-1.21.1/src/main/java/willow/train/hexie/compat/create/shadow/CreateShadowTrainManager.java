package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.Create;
import com.simibubi.create.api.behaviour.interaction.ConductorBlockInteractionBehavior;
import com.simibubi.create.api.behaviour.interaction.MovingInteractionBehaviour;
import com.simibubi.create.content.contraptions.minecart.TrainCargoManager;
import com.simibubi.create.content.decoration.slidingDoor.DoorControl;
import com.simibubi.create.content.decoration.slidingDoor.SlidingDoorBlock;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlock;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.entity.AddTrainPacket;
import com.simibubi.create.content.trains.entity.Carriage;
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
import com.simibubi.create.content.trains.signal.SignalBlock.SignalType;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.signal.SignalEdgeGroup;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import com.simibubi.create.content.trains.station.GlobalStation;
import com.simibubi.create.content.trains.station.StationBlockEntity;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.createmod.catnip.data.Couple;
import net.createmod.catnip.data.Pair;
import net.createmod.catnip.nbt.NBTHelper;
import net.createmod.catnip.platform.CatnipServices;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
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
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.compat.create.cee.CeeCompat;
import willow.train.hexie.compat.create.railx.RailxCompat;
import willow.train.hexie.compat.create.signal.CreateOccupancyBridge;
import willow.train.hexie.compat.create.signal.CreateSignalDispatchBridge;
import willow.train.hexie.compat.create.signal.KuayueSignalFeed;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge;
import willow.train.hexie.compat.create.track.CreateTrackGraphBridge.CreateEdgeRef;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.TrainName;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.InteractMsg;
import willow.train.hexie.mc.neoforge1211.builder.MediaTrainStateBridge;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.consist.ConsistSavedData;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeCarriageInteractionAdapter;
import willow.train.hexie.mc.neoforge1211.consist.ServerCarriagePlayerManager;
import willow.train.hexie.mc.neoforge1211.traincontrol.ManualCabInput;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge;
import willow.train.hexie.mc.neoforge1211.traincontrol.TrainAutomation;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.dynamics.TractionPowerSources;
import willow.train.hexie.running.feedback.ConsistMotionStep;
import willow.train.hexie.running.feedback.ConsistMotionStep.BogeyTrackSample;
import willow.train.hexie.running.feedback.TrainMotionFeedbackSink;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.RouteCursor;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.spi.AutomationBackend;
import willow.train.hexie.track.spi.StationDirectoryFeed;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager.ConsoleKey;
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
public final class CreateShadowTrainManager implements TrainMotionFeedbackSink, AutomationBackend, MediaTrainStateBridge.Provider {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-Create-Shadow");
    private static final String NATIVE_SCHEDULE_FORMAT_V1 = "create:schedule_runtime_v1";
    private static final long MAX_NATIVE_SCHEDULE_UNCOMPRESSED_NBT_BYTES = 4L * 1024L * 1024L;
    private static final double DEFAULT_SERVICE_DECEL_MPS2 = 0.8;
    private static final double RESERVATION_MARGIN_M = 20.0;
    private static final double STOP_SPEED_EPS = 1e-4;

    private static final CreateShadowTrainManager INSTANCE = new CreateShadowTrainManager();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);

    private static final Map<UUID, ShadowRecord> SHADOWS = new ConcurrentHashMap<>();
    // Index published carriages, including derailed trains whose equipment remains live.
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
        BogeyTrackSample front;
        BogeyTrackSample rear;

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

        static ShadowCarriageBinding bind(TrainSimulationWorld sim, ServerLevel level, UUID id, int index, Carriage car) {
            var contraption = new ShadowCarriageContraption();
            var space = sim.consists().blockSpace(id).orElse(null);
            if (space != null) contraption.populateFromBlockSpace(level, space, car.storage);
            var binding = new ShadowCarriageBinding(id, index, car, contraption, car.storage);
            binding.managedContentHash = ShadowCarriageContraption.computeManagedContentHash(space);
            return binding;
        }

        void sample(BogeyTrackSample point) {
            if (front == null || point.routeDistanceM() > front.routeDistanceM()) front = point;
            if (rear == null || point.routeDistanceM() < rear.routeDistanceM()) rear = point;
        }

        boolean snap(String dim, TrackNetwork network, Set<UUID> occupied) {
            var first = front;
            var last = rear;
            front = rear = null;
            boolean pair = createCarriage.isOnTwoBogeys();
            if (pair && first == last) return false;
            var leading = ShadowTrackPoint.sample(dim, network, first);
            var trailing = pair ? ShadowTrackPoint.sample(dim, network, last) : leading;
            if (leading == null || trailing == null) return false;
            leading.snap(createCarriage.leadingBogey(), occupied);
            if (pair) trailing.snap(createCarriage.trailingBogey(), occupied);
            return true;
        }
    }

    private record ConsoleProgress(int entry, ScheduleRuntime.State state, String title,
                                   double throttle, boolean paused, boolean completed, long tick) {
        ConsoleProgress(HexieShadowTrain train, long tick) {
            this(train.runtime.currentEntry, train.runtime.state, train.runtime.currentTitle, train.throttle,
                    train.runtime.paused, train.runtime.completed, tick);
        }

        boolean changed(HexieShadowTrain train, long now) {
            var runtime = train.runtime;
            return runtime.currentEntry != entry || runtime.state != state
                    || !java.util.Objects.equals(runtime.currentTitle, title)
                    || runtime.paused != paused || runtime.completed != completed
                    || Double.compare(train.throttle, throttle) != 0 || (!runtime.paused && now - tick >= 200);
        }
    }

    private static final class ShadowRecord {
        final UUID trainId;
        final HexieShadowTrain train;
        final List<ShadowCarriageBinding> carriages;
        final Map<UUID, ShadowCarriageBinding> byCarriage;
        final int[] railSources;
        final Set<UUID> occupied = new HashSet<>();
        final List<Boolean> reversed;
        String dimensionId;
        ConsoleKey boundConsoleKey;
        UUID timetableCarriage;
        UUID resumeDestination;
        CompoundTag suspendedNative;
        ShadowTrainSavedData savedData;
        ConsoleProgress progress;
        CompoundTag lastLoadedDefinition = new CompoundTag();
        boolean hadLoadedConsoleSchedule = false;
        boolean pausedBeforeConflict = false;
        final Set<UUID> conflictNotifiedPlayers = new HashSet<>();
        boolean hadApproachingLastTick = false;
        String lastSyncedTrainName = "";
        String ownerName = "";
        private record ConsoleRevision(CarriageBlockSpace space, long revision) {}
        ConsoleRevision[] consoleRevisions;
        long lastEntityCargoSyncTick = Long.MIN_VALUE;
        boolean pointsSnapped = false;
        RoutePlan plan;
        List<DirectedEdge> publishedPlan = List.of();
        long lastReserveTick = Long.MIN_VALUE;
        TrackEdge lastReserveLeadEdge;
        GlobalStation lastReserveDest;
        boolean lastReserveBackwards;
        long lastPassengerCountTick = Long.MIN_VALUE;
        Schedule lastDisplaySchedule;
        int lastDisplayEntry = Integer.MIN_VALUE;
        String lastDisplayTitle = "";

        ShadowRecord(UUID trainId, HexieShadowTrain train, List<ShadowCarriageBinding> carriages,
                     int[] railSources, List<Boolean> reversed, String dimensionId) {
            this.trainId = trainId;
            this.train = train;
            this.carriages = carriages;
            this.railSources = railSources;
            this.byCarriage = HashMap.newHashMap(carriages.size());
            for (var binding : carriages) byCarriage.put(binding.carriageId, binding);
            this.reversed = List.copyOf(reversed);
            this.dimensionId = dimensionId;
            this.lastSyncedTrainName = ShadowTrainSavedData.plainName(train.name);
        }

        boolean hasPendingProgress(long tick) {
            var runtime = train.runtime;
            if (!hadLoadedConsoleSchedule || train.timetableConflict || runtime.isAutoSchedule
                    || runtime.getSchedule() == null) return false;
            return progress == null || progress.changed(train, tick);
        }

        boolean matches(ConsistTopology topology) {
            return train.carriageIds.equals(topology.orderedCarriages()) && reversed.equals(topology.reversed());
        }

        boolean needsRepair(boolean derailed) {
            var railways = Create.RAILWAYS;
            if (train.invalid || railways == null || railways.trains.get(trainId) != train) return true;
            // An intentionally graphless train can stay registered indefinitely.
            if (derailed) return false;
            return train.graph == null || (railways.trackNetworks != null
                    && !railways.trackNetworks.containsKey(train.graph.id));
        }

        boolean consolesChanged(TrainSimulationWorld sim) {
            var cars = train.carriageIds;
            boolean changed = consoleRevisions == null || consoleRevisions.length != cars.size();
            if (changed) consoleRevisions = new ConsoleRevision[cars.size()];
            for (int i = 0; i < cars.size(); i++) {
                var space = sim.consists().blockSpace(cars.get(i)).orElse(null);
                long revision = space == null ? Long.MIN_VALUE : space.revision();
                ConsoleRevision previous = consoleRevisions[i];
                if (previous != null && previous.space == space && previous.revision == revision) continue;
                consoleRevisions[i] = new ConsoleRevision(space, revision);
                changed = true;
            }
            return changed;
        }

        List<CreateConsoleTimetableBridge.ConsistConsoleSlot> timetableConsoles(
                TrainSimulationWorld sim, ConsistTopology topo) {
            var slots = CreateConsoleTimetableBridge.enumerateConsistConsoles(sim, topo);
            if (timetableCarriage == null) return slots;
            return slots.stream().filter(slot -> timetableCarriage.equals(slot.carriageId())).toList();
        }

        void endConflict() {
            if (train.timetableConflict) train.runtime.paused = pausedBeforeConflict;
            train.timetableConflict = false;
            conflictNotifiedPlayers.clear();
        }

        void resetConsoleNavigation() {
            resumeDestination = null;
            savedData.setDirty();
            endConflict();
            train.cancelRoute();
            train.stationStop.clear();
            train.waypointTransitionTicks = 0;
            train.waypointTransitionActive = false;
            consoleRevisions = null;
        }

    }

    private CreateShadowTrainManager() {}

    @Override
    public double firstStopOnEdge(UUID trainId, String dimension, DirectedEdge edge,
                                  double length, double from, double to) {
        return CreateSignalDispatchBridge.firstStopOnEdge(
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
        MediaTrainStateBridge.register(INSTANCE);
        NeoForgeCarriageInteractionAdapter.addExternalHandler(CreateShadowTrainManager::handleCreateBlockInteraction);
        NeoForgeCabBridge.setExternalPassengerDisplaySource(INSTANCE::readPassengerDisplay);
        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, CreateShadowTrainManager::onServerTickPost);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOW, CreateShadowTrainManager::onOverworldTickPost);
        // Flush actors and inventories before the platform releases its simulation and saved data.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, CreateShadowTrainManager::onServerStopping);
    }

    public static boolean hasActiveShadows() {
        return !SHADOWS.isEmpty();
    }

    /** A published shadow can be derailed and have no railway graph. */
    public static Optional<HexieShadowTrain> shadowTrain(UUID trainId) {
        if (trainId == null) return Optional.empty();
        ShadowRecord rec = SHADOWS.get(trainId);
        return rec == null ? Optional.empty() : Optional.of(rec.train);
    }

    /** Checks whether a Create {@link SignalEdgeGroup} is occupied by any train other than {@code selfTrainId}. */
    public static boolean isGroupOccupiedByOther(SignalEdgeGroup group, UUID selfTrainId) {
        if (group == null) return false;
        ShadowRecord rec = selfTrainId != null ? SHADOWS.get(selfTrainId) : null;
        Train self = rec != null ? rec.train : null;
        return CreateOccupancyBridge.isOccupiedUnless(group, self);
    }

    /** Called by {@link CreateConsoleTimetableBridge} when a new shared ScheduleItem replaces all consist consoles. */
    public static void onConsistSharedScheduleReplaced(
            UUID trainId, UUID ownerCarriageId, Cell ownerCell, Schedule nextSchedule,
            HolderLookup.Provider registries, UUID playerId) {
        ShadowRecord rec = trainId != null ? SHADOWS.get(trainId) : null;
        if (rec == null) return;
        HexieShadowTrain train = rec.train;
        suspendNativeSchedule(rec, registries);
        rec.resetConsoleNavigation();
        if (train.owner == null && playerId != null) {
            train.owner = playerId;
            rec.ownerName = resolveOwnerName(ServerLifecycleHooks.getCurrentServer(), playerId, rec.ownerName);
        }
        train.runtime.setSchedule(nextSchedule, false);
        train.restoreScheduleThrottle();
        rec.hadLoadedConsoleSchedule = true;
        rec.progress = null;
        rec.lastLoadedDefinition = CreateConsoleTimetableBridge.definitionTag(nextSchedule.write(registries));
        rec.boundConsoleKey = ConsoleKey.carriage(rec.dimensionId, ownerCarriageId, ownerCell);
        updatePassengerDisplayCache(train);
    }

    /** Called by {@link CreateConsoleTimetableBridge} when the shared consist schedule is extracted/cleared. */
    public static void onConsistSharedScheduleCleared(UUID trainId, HolderLookup.Provider registries) {
        ShadowRecord rec = trainId != null ? SHADOWS.get(trainId) : null;
        if (rec == null) return;
        HexieShadowTrain train = rec.train;
        rec.resetConsoleNavigation();
        clearConsoleSchedule(rec, registries);
        updatePassengerDisplayCache(train);
    }

    /** Called by {@link CreateConsoleTimetableBridge} when extracting one conflicting schedule leaves a unique survivor. */
    public static void onConsistConflictResolved(
            UUID trainId, UUID survivorCarriageId, Cell survivorCell, CompoundTag survivorTag, HolderLookup.Provider registries) {
        ShadowRecord rec = trainId != null ? SHADOWS.get(trainId) : null;
        if (rec == null || survivorTag == null || survivorTag.isEmpty()) return;
        if (!applyConsoleTagToRuntime(rec, survivorTag, registries)) return;
        rec.endConflict();
        rec.boundConsoleKey = ConsoleKey.carriage(rec.dimensionId, survivorCarriageId, survivorCell);
        rec.hadLoadedConsoleSchedule = true;
        rec.lastLoadedDefinition = CreateConsoleTimetableBridge.definitionTag(survivorTag);
        rec.consoleRevisions = null;
    }

    /** Delegate the seat, interactor and mounted storage precedence to Create itself. */
    private static boolean handleCreateBlockInteraction(
            ServerPlayer player, TrainSimulationWorld sim, CarriageBlockSpace space,
            InteractMsg msg, BlockStateData state) {
        if (state.blockId().isHexie()) return false;
        ShadowRecord rec = assembly(msg.trainId());
        if (rec == null) return false;
        ShadowCarriageBinding binding = rec.byCarriage.get(msg.carriageId());
        if (binding == null) return false;

        Cell cell = msg.localCell();
        BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
        ShadowCarriageContraption contraption = binding.contraption;
        StructureBlockInfo info = contraption.getBlocks().get(pos);
        if (info == null || !BlockStateCodec.resolveOrAir(state).is(info.state().getBlock())) {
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
            if (rec.train.owner == null && rec.train.runtime.getSchedule() != null) {
                rec.train.owner = player.getUUID();
                rec.ownerName = TrainName.normalize(player.getGameProfile().getName());
            }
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
            if (rec == null || !rec.matches(topology)) {
                PENDING_REBUILDS.add(topology.trainId());
            }
        }
    }

    @Override
    public void onConsistRemoved(UUID trainId) {
        if (trainId == null) return;
        PENDING_REBUILDS.remove(trainId);
        CreateSignalDispatchBridge.forgetTrain(trainId);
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

        ShadowRecord rec = SHADOWS.get(trainId);
        if (topo.derailState().isDerailed()) {
            // Withdraw the route immediately. The server tick maintains the detached carriages.
            if (rec != null && !rec.train.derailedByHeXie) {
                onDerailment(ServerLifecycleHooks.getCurrentServer(), sim, topo, rec);
            }
            return;
        }
        if (!isConsistOnCreateTrack(state)) {
            if (rec != null) tickLocalAssembly(ServerLifecycleHooks.getCurrentServer(), sim, topo, state);
            return;
        }

        if (rec == null || rec.train.derailedByHeXie || !rec.matches(topo) || PENDING_REBUILDS.contains(trainId)) {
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
        train.circuitReading.advance(deltaS);
        if (Math.abs(deltaS) > 1e-7 && !train.carriages.isEmpty()) {
            sweepTravellingPoints(train, level, deltaS);
        }

        // 2. Snap every carriage's bogey TravellingPoints to authoritative Z3 BogeyTrackSamples (zero drift).
        //    Skip redundant lookups when stationary and already snapped!
        if (!rec.pointsSnapped || Math.abs(deltaS) > 1e-7) {
            rec.pointsSnapped = snapPointsToBogeySamples(state.routeBinding().network(), rec, step, dim);
        }

        // 3. Mirror scalar state and track status.
        syncMotion(server, topo, rec, step.speedMps());
        if (step.derailState().isAtTrackEnd()) train.status.endOfTrack();
        else if (Math.abs(step.speedMps()) > STOP_SPEED_EPS) train.status.trackOK();

        // 4. Leave station cleanly once moving away from it.
        if (!StationStopControl.stopped(step.speedMps()) && train.getCurrentStation() != null) {
            GlobalStation left = train.getCurrentStation();
            double dist = stationDistanceAlongRoute(train, left);
            if (!Double.isFinite(dist) || Math.abs(dist) > StationStopControl.ARRIVAL_DISTANCE_M * 0.5) {
                train.leaveStation();
                train.stationStop.clear();
                if (TrainAutomation.allowsSchedule(trainId, "create")) {
                    NeoForgeCabBridge.setConsistPassengerDoorsOpen(sim, topo, false);
                    setCreateSlidingDoorsOpen(sim, rec, false, null);
                }
            }
        }

        // 5. Update Create Carriage anchors (for Track Map / CRN / chunks), manage ShadowCarriageEntity,
        //    sync dirty cargo back into V3 CarriageBlockSpace, and mirror PSI stall state.
        syncShadowEntitiesAndCargo(sim, level, rec);
    }

    private static void syncMotion(MinecraftServer server, ConsistTopology topo, ShadowRecord rec, double speedMps) {
        rec.train.speed = speedMps / 20.0;
        if (Math.abs(speedMps) > STOP_SPEED_EPS) rec.train.currentlyBackwards = speedMps < 0.0;
        long tick = server.getTickCount();
        if (rec.lastPassengerCountTick == Long.MIN_VALUE || tick - rec.lastPassengerCountTick >= 10L) {
            rec.lastPassengerCountTick = tick;
            rec.train.hexiePlayerPassengerCount = countPlayersOnConsist(server, topo);
        }
    }

    private static void onDerailment(MinecraftServer server, TrainSimulationWorld sim,
                                     ConsistTopology topo, ShadowRecord rec) {
        var train = rec.train;
        // Save the in-flight instruction before cancelling navigation. Do not discard the
        // schedule or change the player's pause setting. No schedule ticks run off track.
        suspendAutomation(sim, rec);
        train.markDerailed();
        rec.lastReserveLeadEdge = null;
        rec.lastReserveDest = null;
        CreateSignalDispatchBridge.forgetTrain(rec.trainId);
        persistRuntimeProgressToConsole(server, sim, rec);
        rec.savedData.setDirty();
        switch (topo.derailState().reason()) {
            case COLLISION -> train.status.crash();
            case HIGH_STRESS -> train.status.highStress();
            case MISSING_TRACK_EDGE -> train.status.failedMigration();
            default -> { }
        }
    }

    // =========================================================================
    // Server Tick: Rebuild queue, ScheduleRuntime, Navigation, Reservations, Doors
    // =========================================================================

    private static void onServerTickPost(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        if (server == null || sim == null) return;

        if (!CreateOccupancyBridge.finishRailwayUpdate(true)) return;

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
            ShadowRecord rec = SHADOWS.get(trainId);
            boolean derailed = topo.derailState().isDerailed();
            // On reload HeXie restores derailed poses without a route binding. A previous
            // schedule alone does not prove the train was on Create track when it derailed.
            boolean keepDerailed = derailed && (rec != null || (state.routeBinding() == null
                    && !LOCAL_ASSEMBLIES.containsKey(trainId)
                    && ShadowTrainSavedData.get(server).wasDerailedOnCreate(trainId)));
            if (!keepDerailed && !isConsistOnCreateTrack(state)) {
                tickLocalAssembly(server, sim, topo, state);
                continue;
            }
            if (rec == null || !rec.matches(topo) || PENDING_REBUILDS.contains(trainId) || rec.needsRepair(derailed)) {
                rec = rebuildShadow(sim, topo, state);
            }
            if (rec == null) continue;
            if (derailed) {
                if (!rec.train.derailedByHeXie) onDerailment(server, sim, topo, rec);
                syncMotion(server, topo, rec, topo.speedMps());
                syncTrainName(sim, rec, true);
                ServerLevel level = levelForDimension(server, rec.dimensionId);
                if (level != null) syncShadowEntitiesAndCargo(sim, level, rec);
            } else {
                tickShadowAutomation(server, sim, topo, state, rec);
            }
        }
    }

    /** Include groups that changed during the simulation after Create ticked the train. */
    private static void onOverworldTickPost(LevelTickEvent.Post event) {
        Level level = event.getLevel();
        if (level == null || level.isClientSide() || level.dimension() != Level.OVERWORLD) {
            return;
        }
        if (SHADOWS.isEmpty() || !CreateOccupancyBridge.finishRailwayUpdate(true)) return;
        for (ShadowRecord rec : SHADOWS.values()) {
            var train = rec.train;
            if (!train.invalid && train.graph != null) train.syncSignalGroups(true);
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

        var manual = syncCabAndTimetable(server, sim, topo, state, rec);
        syncShadowEntitiesAndCargo(sim, level, rec);
        transferMail(train);
        if (!TrainAutomation.allowsSchedule(rec.trainId, "create")) {
            suspendAutomation(sim, rec);
            syncTrainName(sim, rec, true);
            refreshPassengerDisplay(rec);
            return;
        }
        updateStationApproach(topo, rec, manual);
        checkStationStopAndDoors(level, sim, topo, train, rec);
        tickSchedule(level, sim, rec);
        // A schedule instruction may have renamed the train or authorized departure.
        syncTrainName(sim, rec, true);
        updateWaypointTransition(train);
        if (train.stationStop.observeDeparture(train.departurePermitted())) {
            NeoForgeCabBridge.setConsistPassengerDoorsOpen(sim, topo, false);
            setCreateSlidingDoorsOpen(sim, rec, false, null);
        }
        followNavigation(server.getTickCount(), sim, topo, rec);
        refreshPassengerDisplay(rec);
    }

    private static ManualCabInput syncCabAndTimetable(
            MinecraftServer server, TrainSimulationWorld sim, ConsistTopology topo,
            TrainSimulationWorld.ConsistState state, ShadowRecord rec) {
        var train = rec.train;
        var active = NeoForgeCabBridge.sessionManager().deskActivity(topo.trainId());
        var selection = active.selection();
        var manual = selection.backendControlsAvailable() ? NeoForgeCabBridge.manualInput(topo.trainId()) : null;
        boolean anyEnabled = selection.hasEnabledCab() || manual != null;
        boolean conflicting = selection.conflicting();
        // A detailed desk can follow a timetable while the player controls traction.
        train.detailedCabMode = !conflicting && selection.hasEnabledCab() && !active.state().simple();
        train.hasEnabledHexieCab = anyEnabled;
        train.cabConflict = conflicting;
        train.approachingStation = !conflicting && (manual != null ? manual.desk().approachingStation()
                : active.approachingStation());
        train.automaticCabMode = train.detailedCabMode && active.state().automatic();
        train.manualCabMode = anyEnabled && !train.automaticCabMode && !train.approachingStation;
        train.manualTick = train.manualCabMode;

        int steer = state.manualSteer();
        train.manualSteer = steer < 0 ? TravellingPoint.SteerDirection.LEFT
                : steer > 0 ? TravellingPoint.SteerDirection.RIGHT : TravellingPoint.SteerDirection.NONE;
        if (TrainAutomation.selectsSchedule(rec.trainId, "create")) {
            syncConsoleTimetableIntoRuntime(server, sim, topo, rec, conflicting ? null : active.key());
        }
        return manual;
    }

    /** Relinquish only Create's route. A different backend may already have published its plan. */
    private static void suspendAutomation(TrainSimulationWorld sim, ShadowRecord rec) {
        clearPublishedPlan(sim, rec);
        rec.hadApproachingLastTick = false;
        rec.plan = null;
        rec.lastReserveTick = Long.MIN_VALUE;
        var train = rec.train;
        var nav = train.navigation;
        if (nav.destination != null) {
            // Create's cancelNavigation resets IN_TRANSIT. Keep its destination for resumeNavigation.
            boolean transit = train.runtime.state == ScheduleRuntime.State.IN_TRANSIT;
            if (transit) rec.resumeDestination = nav.destination.id;
            train.cancelRoute();
            if (transit) train.runtime.state = ScheduleRuntime.State.IN_TRANSIT;
            rec.savedData.setDirty();
        } else {
            train.releaseReservations();
        }
        nav.waitingForSignal = null;
        nav.ticksWaitingForSignal = 0;
        nav.distanceToSignal = Double.MAX_VALUE;
    }

    private static void transferMail(HexieShadowTrain train) {
        GlobalStation currentStation = train.getCurrentStation();
        if (currentStation == null) {
            train.shadowMailTransferTicks = 0;
        } else if (++train.shadowMailTransferTicks >= 20) {
            currentStation.runMailTransfer();
            train.shadowMailTransferTicks = 0;
        }
    }

    private static void updateStationApproach(ConsistTopology topo, ShadowRecord rec, ManualCabInput manual) {
        var train = rec.train;
        if (train.approachingStation == rec.hadApproachingLastTick) return;
        rec.hadApproachingLastTick = train.approachingStation;
        var navigation = train.navigation;
        if (!train.approachingStation) {
            if (!train.automaticCabMode && train.runtime.getSchedule() == null) train.cancelRoute();
            return;
        }
        if (navigation.destination != null) return;
        int request = manual != null ? manual.travelDirection()
                : NeoForgeCabBridge.sessionManager().activeTravelDirectionForTrain(topo.trainId());
        boolean forward = Math.abs(topo.speedMps()) > STOP_SPEED_EPS ? topo.speedMps() > 0 : request > 0;
        var nearest = navigation.findNearestApproachable(forward);
        if (nearest != null) {
            var path = navigation.findPathTo(nearest, Double.MAX_VALUE);
            if (path != null) navigation.startNavigation(path);
        }
    }

    private static void tickSchedule(ServerLevel level, TrainSimulationWorld sim, ShadowRecord rec) {
        var train = rec.train;
        boolean allowScheduleTick = !train.cabConflict
                && !train.timetableConflict
                && (train.detailedCabMode || !train.hasEnabledHexieCab);
        if (allowScheduleTick && train.runtime.getSchedule() != null) {
            try {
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
        if (rec.hasPendingProgress(level.getServer().getTickCount())) {
            persistRuntimeProgressToConsole(level.getServer(), sim, rec);
        }
    }

    private static void updateWaypointTransition(HexieShadowTrain train) {
        if (train.navigation.destination != null) {
            train.waypointTransitionTicks = 0;
            train.waypointTransitionActive = false;
        } else if (train.waypointTransitionTicks > 0) {
            train.waypointTransitionActive = !train.runtime.completed;
            train.waypointTransitionTicks--;
        } else {
            train.waypointTransitionActive = false;
        }
    }

    private static void followNavigation(long tick, TrainSimulationWorld sim, ConsistTopology topo, ShadowRecord rec) {
        var train = rec.train;
        var nav = train.navigation;
        if (train.cabConflict || train.timetableConflict || !nav.isActive()
                || (train.hasEnabledHexieCab && !train.automaticCabMode && !train.approachingStation)) {
            clearPublishedPlan(sim, rec);
            train.releaseReservations();
            rec.plan = null;
            rec.lastReserveTick = Long.MIN_VALUE;
            return;
        }
        var previous = rec.plan;
        var planned = extractPlannedHexieEdgesCached(rec);
        if (planned.isEmpty()) {
            clearPublishedPlan(sim, rec);
        } else {
            sim.setPlannedRoute(topo.trainId(), planned);
            rec.publishedPlan = sim.plannedRoute(topo.trainId());
        }

        // Reserve at 5 Hz and immediately after a reroute, edge change or signal wait.
        var lead = train.carriages.isEmpty() ? null : nav.destinationBehindTrain
                ? train.carriages.getLast().getTrailingPoint() : train.carriages.getFirst().getLeadingPoint();
        TrackEdge edge = lead == null ? null : lead.edge;
        boolean rerouted = rec.plan != previous || nav.destination != rec.lastReserveDest
                || nav.destinationBehindTrain != rec.lastReserveBackwards;
        if (rec.lastReserveTick == Long.MIN_VALUE || tick - rec.lastReserveTick >= 4L
                || rerouted || edge != rec.lastReserveLeadEdge || nav.waitingForSignal != null) {
            if (rerouted && rec.lastReserveTick != Long.MIN_VALUE) train.releaseReservations();
            rec.lastReserveBackwards = nav.destinationBehindTrain;
            rec.lastReserveTick = tick;
            rec.lastReserveLeadEdge = edge;
            rec.lastReserveDest = nav.destination;
            reserveAheadSignalBlocks(train, Math.abs(topo.speedMps()));
        }
    }

    private static void refreshPassengerDisplay(ShadowRecord rec) {
        var train = rec.train;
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
        rec.consoleRevisions = null;
        return true;
    }

    private static void syncConsoleTimetableIntoRuntime(
            MinecraftServer server,
            TrainSimulationWorld sim,
            ConsistTopology topo,
            ShadowRecord rec,
            ConsoleKey activeDesk) {
        // A disabled selection still owns its stored speed limit while the driver has control.
        UUID owner = TrainAutomation.get(server).selection(topo).carriageId();
        boolean ownerChanged = !Objects.equals(rec.timetableCarriage, owner);
        if (ownerChanged) {
            persistRuntimeProgressToConsole(server, sim, rec);
            rec.timetableCarriage = owner;
            rec.boundConsoleKey = null;
            rec.consoleRevisions = null;
        }
        // Automatic (whistle) orders are temporary and never replace a player-owned schedule item.
        if (rec.train.runtime.isAutoSchedule && rec.train.runtime.getSchedule() != null) {
            rec.consoleRevisions = null;
            if (!rec.train.runtime.completed || !rec.hadLoadedConsoleSchedule) return;
            rec.train.runtime.discardSchedule();
            rec.hadLoadedConsoleSchedule = false;
        }
        if (!rec.consolesChanged(sim)) {
            if (rec.train.timetableConflict) notifyPlayersOfTimetableConflict(server, topo, rec);
            return;
        }

        var consoles = rec.timetableConsoles(sim, topo);
        if (CreateConsoleTimetableBridge.hasDistinctTimetables(consoles)) {
            if (!rec.train.timetableConflict) {
                rec.pausedBeforeConflict = rec.train.runtime.paused;
                rec.train.timetableConflict = true;
                rec.train.cancelRoute();
                rec.train.runtime.paused = true;
                rec.train.waypointTransitionTicks = 0;
                rec.train.waypointTransitionActive = false;
            }
            notifyPlayersOfTimetableConflict(server, topo, rec);
            return;
        }

        var source = CreateConsoleTimetableBridge.source(
                consoles, rec.boundConsoleKey, activeDesk);
        if (source == null) {
            rec.endConflict();
            clearConsoleSchedule(rec, server.registryAccess());
            return;
        }
        var definition = CreateConsoleTimetableBridge.definitionTag(source.stored());
        if (ownerChanged || !rec.hadLoadedConsoleSchedule || rec.train.timetableConflict
                || !definition.equals(rec.lastLoadedDefinition)) {
            if (!applyConsoleTagToRuntime(rec, source.stored(), server.registryAccess())) return;
            rec.endConflict();
            rec.hadLoadedConsoleSchedule = true;
            rec.lastLoadedDefinition = definition;
        }
        rec.boundConsoleKey = ConsoleKey.carriage(rec.dimensionId, source.carriageId(), source.cell());
        byte[] copy = null;
        for (var slot : consoles) {
            if (!slot.stored().isEmpty()) continue;
            if (copy == null) {
                copy = CreateConsoleTimetableBridge.encodeTimetableTag(
                        CreateConsoleTimetableBridge.markSharedCopy(source.stored(), true));
            }
            slot.store(sim, rec.dimensionId, copy);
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
        rec.boundConsoleKey = null;
        rec.progress = null;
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
            // Decode the replacement before touching the current route, native schedule, or reservations.
            var schedule = Schedule.fromTag(registries, tag);
            if (schedule == null || schedule.entries.isEmpty()) return false;
            var exec = ShadowTrainSavedData.readConsoleExecution(tag);
            if (exec.contains("Runtime") && !exec.contains("Runtime", Tag.TAG_COMPOUND)) return false;
            suspendNativeSchedule(rec, registries);
            rec.resumeDestination = null;
            rec.train.cancelRoute();
            if (exec.contains("Runtime")) {
                restoreExecution(rec, exec, registries);
            } else {
                if (rec.train.owner == null && exec.hasUUID("Owner")) {
                    rec.train.owner = exec.getUUID("Owner");
                    rec.ownerName = resolveOwnerName(ServerLifecycleHooks.getCurrentServer(), rec.train.owner, rec.ownerName);
                }
                rec.train.runtime.setSchedule(schedule, false);
                rec.train.restoreScheduleThrottle();
            }
            rec.savedData.setDirty();
            updatePassengerDisplayCache(rec.train);
            rec.progress = null;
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
        String resolvedOwnerName = resolveOwnerName(ServerLifecycleHooks.getCurrentServer(), train.owner, rec.ownerName);
        if (!resolvedOwnerName.isEmpty()) {
            rec.ownerName = resolvedOwnerName;
            tag.putString("OwnerName", resolvedOwnerName);
        }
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
        if (rec.train.derailedByHeXie) ShadowTrainSavedData.writeDerailment(tag, rec.train.occupiedSignalBlocks);
        if (rec.train.name != null) tag.putString("Name", Component.Serializer.toJson(rec.train.name, registries));
        if (temporary) tag.putBoolean("SuspendedConsole", true);
        if (rec.suspendedNative != null) tag.put("SuspendedNative", rec.suspendedNative.copy());
        return tag;
    }

    private static void restoreExecution(ShadowRecord rec, CompoundTag tag, HolderLookup.Provider registries) {
        HexieShadowTrain train = rec.train;
        if (tag.contains("SuspendedNative")) rec.suspendedNative = tag.getCompound("SuspendedNative").copy();
        if (train.owner == null && tag.hasUUID("Owner")) train.owner = tag.getUUID("Owner");
        if (rec.ownerName.isEmpty() && tag.contains("OwnerName", Tag.TAG_STRING)) {
            rec.ownerName = TrainName.normalize(tag.getString("OwnerName"));
        }
        if (train.owner != null && rec.ownerName.isEmpty()) {
            rec.ownerName = resolveOwnerName(ServerLifecycleHooks.getCurrentServer(), train.owner, "");
        }
        if (tag.contains("Backwards")) train.currentlyBackwards = tag.getBoolean("Backwards");
        double throttle = tag.getDouble("Throttle");
        boolean hasThrottle = tag.contains("Throttle", Tag.TAG_ANY_NUMERIC) && Double.isFinite(throttle) && throttle >= 0;
        if (hasThrottle) train.throttle = throttle;
        if (tag.contains("Runtime")) {
            train.runtime.read(registries, tag.getCompound("Runtime"));
            if (!hasThrottle) train.restoreScheduleThrottle();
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
            var station = RailxCompat.connected(train.graph).getPoint(EdgePointType.STATION, stationId);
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

    /** Resolve a saved in-flight target after the live carriages are ready. */
    private static void resumeNavigation(ShadowRecord rec) {
        HexieShadowTrain train = rec.train;
        var runtime = train.runtime;
        if (runtime.paused || runtime.completed || train.derailed || train.navigation.isActive()) return;
        if (runtime.state != ScheduleRuntime.State.IN_TRANSIT) return;
        if (rec.resumeDestination != null) {
            if (train.graph == null) return;
            GlobalStation station = RailxCompat.connected(train.graph).getPoint(EdgePointType.STATION, rec.resumeDestination);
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
        var consoles = rec.timetableConsoles(sim, topo);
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

        // After uncoupling, a consist can contain only shared copies. Saving progress cannot mint an item.
        for (var slot : consoles) {
            boolean owner = CreateConsoleTimetableBridge.ownsStoredItem(slot.stored());
            if ((owner ? ownerTag : copyTag).equals(slot.stored())) continue;
            if (owner && ownerBytes == null) ownerBytes = CreateConsoleTimetableBridge.encodeTimetableTag(ownerTag);
            if (!owner && copyBytes == null) copyBytes = CreateConsoleTimetableBridge.encodeTimetableTag(copyTag);
            slot.store(sim, rec.dimensionId, owner ? ownerBytes : copyBytes);
        }
        rec.progress = new ConsoleProgress(rec.train, server.getTickCount());
        rec.lastLoadedDefinition = CreateConsoleTimetableBridge.definitionTag(topTag);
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
        if (!level.isLoaded(pos)) {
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
            boolean live = b.entity != null && !b.entity.isRemoved();
            CarriageBlockSpace space = sim != null
                    ? sim.consists().blockSpace(b.carriageId).orElse(null)
                    : null;
            if (!live && space == null) continue;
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
                    // A long train can extend past the entity-ticking radius. The
                    // contraption still owns those doors, even without a network entity.
                    if (live) b.entity.setBlock(doorPos, nextInfo);
                    else b.contraption.recordChange(doorPos, nextInfo);
                }
            }
            if (space != null) {
                syncChangedBlocks(b, space);
            }
        }
    }

    // The regular cell-patch broadcaster drains edits together at the end of the server tick.
    private static void syncChangedBlocks(ShadowCarriageBinding binding, CarriageBlockSpace space) {
        if (!binding.contraption.hasChangedBlocks()) return;
        // The station changes native passenger doors first, then Create sliding doors in
        // the same tick. Check the managed subset BEFORE writing the actor's own changes.
        // Otherwise its new OPEN value looks like an external edit and respawns the car.
        boolean upToDate = binding.contraption.sourceSpaceRevision() == space.revision()
                || binding.managedContentHash == ShadowCarriageContraption.computeManagedContentHash(space);
        if (!binding.contraption.syncChangedBlocks(space)) return;
        if (upToDate) {
            binding.managedContentHash = ShadowCarriageContraption.computeManagedContentHash(space);
            binding.contraption.markSourceSpaceRevision(space.revision());
        }
        NeoForgeHexieServerState.markSavedDirty();
    }

    /** Reserve forward signal groups up to braking distance, finishing any chain already entered. */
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
        SignalScout signals = new SignalScout(train, scanDist);
        double maxScoutDist = Math.min(destDist + 20.0, Math.max(scanDist + 256.0, 512.0));
        scout.travel(train.graph, maxScoutDist * dir, nav.controlSignalScout(), signals, scout.ignoreTurns());

        if (signals.blocked == null) {
            nav.ticksWaitingForSignal = 0;
            nav.waitingForSignal = null;
            nav.distanceToSignal = Double.MAX_VALUE;
        } else {
            nav.ticksWaitingForSignal++;
            nav.waitingForSignal = signals.blocked.signal();
            nav.distanceToSignal = signals.blocked.distance();
        }
    }

    private record SignalStop(Pair<UUID, Boolean> signal, double distance) {}

    private static final class SignalScout implements TravellingPoint.IEdgePointListener {
        private final HexieShadowTrain train;
        private final double scanDist;
        private final Map<UUID, SignalBoundary> chain = new LinkedHashMap<>();
        private SignalStop chainStart;
        private SignalStop blocked;

        SignalScout(HexieShadowTrain train, double scanDist) {
            this.train = train;
            this.scanDist = scanDist;
        }

        @Override
        public boolean test(Double distance, Pair<TrackEdgePoint, Couple<TrackNode>> event) {
            if (event.getFirst() == train.navigation.destination) {
                commitChain();
                return true;
            }
            if (distance > scanDist && chainStart == null) return true;
            if (!(event.getFirst() instanceof SignalBoundary signal)) return false;
            TrackNode entering = event.getSecond().getSecond();
            if (!signal.canNavigateVia(entering)) return false;

            boolean primary = signal.isPrimary(entering);
            boolean chained = signal.types.get(primary) == SignalType.CROSS_SIGNAL;
            if (chained && chainStart == null) {
                chainStart = new SignalStop(Pair.of(signal.id, primary), distance);
            }
            UUID groupId = signal.getGroup(entering);
            SignalEdgeGroup group = groupId == null ? null : Create.RAILWAYS.signalEdgeGroups.get(groupId);
            if (signal.isForcedRed(entering) || group == null || CreateOccupancyBridge.isOccupiedUnless(group, train)) {
                // A blocked exit stops the train at the entrance, without reserving a partial chain.
                blocked = chainStart != null ? chainStart : new SignalStop(Pair.of(signal.id, primary), distance);
                return true;
            }
            chain.put(groupId, signal);
            if (!chained) commitChain();
            return false;
        }

        private void commitChain() {
            for (var entry : chain.entrySet()) {
                SignalEdgeGroup group = Create.RAILWAYS.signalEdgeGroups.get(entry.getKey());
                if (group != null) {
                    group.reserved = entry.getValue();
                    train.reservedSignalBlocks.add(entry.getKey());
                    group.trains.add(train);
                }
            }
            chain.clear();
            chainStart = null;
        }
    }

    private record RoutePlan(String dimension, long generation, CreateWaypointSupport.Turnouts turnouts,
                             List<DirectedEdge> edges) {}

    private static List<DirectedEdge> extractPlannedHexieEdgesCached(ShadowRecord rec) {
        var path = CreateWaypointSupport.currentPath(rec.train.navigation);
        if (path.isEmpty()) {
            rec.plan = null;
            return List.of();
        }
        var plan = rec.plan;
        long generation = CreateTrackGraphBridge.syncGeneration();
        if (plan == null || generation != plan.generation || !rec.dimensionId.equals(plan.dimension)
                || !plan.turnouts.matches(path)) {
            rec.plan = new RoutePlan(rec.dimensionId, generation, new CreateWaypointSupport.Turnouts(path),
                    extractPlannedHexieEdges(rec.dimensionId, path));
        }
        return rec.plan.edges;
    }

    private static List<DirectedEdge> extractPlannedHexieEdges(String dim, List<Couple<TrackNode>> path) {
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
        return List.copyOf(out);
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
        boolean schedule = TrainAutomation.allowsSchedule(train.hexieTrainId, "create");
        TravellingPoint.ITrackSelector selector = schedule && train.navigation.isActive()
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
                        if (schedule && pt instanceof GlobalStation station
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

        if (schedule && train.navigation.destination != null) {
            try {
                ((CreateShadowTrainAccess) (Object) train).hexie$updateNavigationTarget(level, deltaS);
            } catch (RuntimeException ignored) {
                double travelled = train.navigation.destinationBehindTrain ? -deltaS : deltaS;
                train.navigation.distanceToDestination -= travelled;
            }
        }
    }

    private static boolean snapPointsToBogeySamples(
            TrackNetwork network, ShadowRecord rec, ConsistMotionStep step, String dim) {
        for (var point : step.bogeySamples()) {
            var binding = rec.byCarriage.get(point.carriageId());
            if (binding != null) binding.sample(point);
        }
        // Copy shared contacts before snap() consumes the source car's wheel samples.
        for (var binding : rec.carriages) {
            int source = rec.railSources[binding.index];
            if (source == binding.index) continue;
            var supported = rec.carriages.get(source);
            binding.front = binding.rear = source < binding.index ? supported.rear : supported.front;
        }
        rec.occupied.clear();
        boolean complete = true;
        for (var binding : rec.carriages) {
            if (!binding.snap(dim, network, rec.occupied)) complete = false;
        }
        // Keep existing occupancy through a partial graph refresh and retry even if stopped.
        var groups = rec.train.occupiedSignalBlocks;
        if (complete && !rec.occupied.isEmpty()) groups.keySet().retainAll(rec.occupied);
        for (UUID group : rec.occupied) groups.putIfAbsent(group, group);
        RailxCompat.synchronizeGraph(rec.train);
        return complete;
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

                // Addons need a lead host. Without a graph Create's map also needs an entity
                // per loaded carriage to find its dimensional anchors, even on an empty car.
                boolean needsShadowEntity = rec.train.derailedByHeXie || (binding.index == 0 && rec.savedData != null)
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
        if (level == null) return null;
        boolean attached = onCreate && !topo.derailState().isDerailed();
        TrackGraph graph = attached ? findPrimaryCreateGraph(dim, state) : null;
        if (attached && graph == null) return null;

        // During a graph refresh the replacement points may arrive over multiple ticks.
        // Prepare every carriage before releasing the live controls, schedule and cargo.
        var layout = ShadowCarriageLayout.prepare(topo, state.runtime(), dim, attached ? state.routeBinding() : null);
        if (layout == null) return null;
        UUID id = topo.trainId();
        ShadowRecord previous = assembly(id);
        removeLocal(id, true);
        removeShadow(id, true);

        var record = buildAssembly(sim, topo, level, dim, graph, layout);
        if (previous != null) {
            record.train.strictSignals = previous.train.strictSignals;
            CeeCompat.restore(previous.train, record.train);
        }
        if (onCreate) {
            if (!attached) record.train.markDerailed();
            publishShadow(server, railways, record);
        } else {
            LOCAL_ASSEMBLIES.put(id, record);
        }
        PENDING_REBUILDS.remove(id);
        return record;
    }

    private static ShadowRecord buildAssembly(
            TrainSimulationWorld sim, ConsistTopology topo, ServerLevel level, String dim,
            TrackGraph graph, ShadowCarriageLayout layout) {
        // Detaching the old train may have just committed a rename or flushed cargo.
        var ids = topo.orderedCarriages();
        List<ShadowCarriageBinding> bindings = new ArrayList<>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            bindings.add(ShadowCarriageBinding.bind(sim, level, ids.get(i), i, layout.carriages().get(i)));
        }
        String name = sim.consists().consist(topo.trainId()).orElse(topo).trainName();
        var train = new HexieShadowTrain(topo.trainId(), graph, layout.carriages(), layout.spacings(), ids,
                ShadowTrainSavedData.displayName(name));
        train.speed = topo.speedMps() / 20.0;
        for (Carriage car : train.carriages) car.setTrain(train);
        for (var binding : bindings) {
            CeeCompat.bindCarriage(binding.contraption, binding.createCarriage);
            // CEE reads getPresentDimensions().getFirst() as soon as a train is published.
            binding.createCarriage.getDimensional(level);
        }
        return new ShadowRecord(topo.trainId(), train, bindings, layout.railSources(), topo.reversed(), dim);
    }

    private static void publishShadow(MinecraftServer server, GlobalRailwayManager railways, ShadowRecord rec) {
        RailxCompat.synchronizeGraph(rec.train);
        rec.savedData = ShadowTrainSavedData.get(server);
        var snapshot = rec.savedData.snapshot(rec.trainId);
        restoreExecution(rec, snapshot, server.registryAccess());
        if (rec.train.derailedByHeXie) {
            ShadowTrainSavedData.restoreOccupancy(snapshot, rec.train.occupiedSignalBlocks);
            rec.train.syncSignalGroups(true);
        }
        updatePassengerDisplayCache(rec.train);
        rec.savedData.bind(rec.trainId, () -> snapshotShadow(rec, server.registryAccess()));

        railways.addTrain(rec.train);
        KuayueSignalFeed.prepareShadow(rec.train);
        try {
            CatnipServices.NETWORK.sendToAllClients(new AddTrainPacket(rec.train));
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not publish addition of train {}", rec.trainId, ex);
        }

        SHADOWS.put(rec.trainId, rec);
        for (var binding : rec.carriages) {
            SHADOW_CARRIAGES.put(binding.carriageId, binding.createCarriage);
        }
        CreateOccupancyBridge.onShadowAttached(rec.trainId);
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
        var local = LOCAL_ASSEMBLIES.get(trainId);
        String dimension = CreateTrackGraphBridge.normalizeDimension(state.dimensionId());
        ServerLevel level = levelForDimension(server, dimension);
        if (level == null) {
            removeShadow(trainId, true);
            removeLocal(trainId, true);
            return;
        }
        if (local == null || !local.matches(topo)
                || !dimension.equals(local.dimensionId) || PENDING_REBUILDS.contains(trainId)) {
            local = rebuildAssembly(sim, topo, state, false);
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
        var train = rec.train;
        // Navigation.cancelNavigation clears the list of reservations needed to withdraw this train.
        train.syncSignalGroups(false);
        if (train.getCurrentStation() != null) train.leaveStation();
        if (train.navigation.destination != null) train.navigation.cancelNavigation();
        train.allowRemovalFromManager = true;
        train.invalid = true;
        var railways = Create.RAILWAYS;
        if (railways == null || railways.trains.get(trainId) != train) return;
        railways.removeTrain(trainId);
        try {
            CatnipServices.NETWORK.sendToAllClients(new RemoveTrainPacket(train));
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not publish removal of train {}", trainId, ex);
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
        if (rec == null || !TrainAutomation.selectsSchedule(trainId, "create")) return Optional.empty();
        HexieShadowTrain t = rec.train;
        if (t.displayTrainTitle.isEmpty() && t.displayOrigin.isEmpty() && t.displayDestination.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new NeoForgeCabBridge.PassengerDisplayEndpoints(
                t.displayTrainTitle, t.displayOrigin, t.displayDestination));
    }

    private static ServerLevel levelForDimension(MinecraftServer server, String dim) {
        if (server == null || dim == null || dim.isBlank()) return null;
        ResourceLocation loc = ResourceLocation.tryParse(dim);
        if (loc == null) return null;
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, loc));
    }

    // =========================================================================
    // Storage Media Pickup / Deploy Bridge (Native Schedule & Train Owner)
    // =========================================================================

    @Override
    public MediaTrainStateBridge.CapturedPickup captureForPickup(
            MinecraftServer server,
            UUID trainId,
            UUID carriageId,
            StorageMediaRef.MediaKind mediaKind) {
        if (server == null || trainId == null || mediaKind == null) {
            return MediaTrainStateBridge.CapturedPickup.EMPTY;
        }
        TrainSimulationWorld sim = NeoForgeHexieServerState.simulationWorld();
        ConsistTopology topo = sim != null ? sim.consists().consist(trainId).orElse(null) : null;
        ShadowRecord liveShadow = SHADOWS.get(trainId);
        ShadowRecord anyLive = liveShadow != null ? liveShadow : LOCAL_ASSEMBLIES.get(trainId);
        if (anyLive != null && sim != null) {
            syncTrainName(sim, anyLive, false);
            if (liveShadow != null) {
                persistRuntimeProgressToConsole(server, sim, liveShadow);
            }
        }

        ShadowTrainSavedData savedData = ShadowTrainSavedData.get(server);
        CompoundTag savedSnap = savedData.snapshot(trainId);

        UUID ownerId = liveShadow != null ? liveShadow.train.owner : null;
        String cachedOwnerName = liveShadow != null ? liveShadow.ownerName : "";
        if (ownerId == null && anyLive != null) ownerId = anyLive.train.owner;
        if (cachedOwnerName.isEmpty() && anyLive != null) cachedOwnerName = anyLive.ownerName;
        if (ownerId == null && savedSnap.hasUUID("Owner")) ownerId = savedSnap.getUUID("Owner");
        if (cachedOwnerName.isEmpty() && savedSnap.contains("OwnerName", Tag.TAG_STRING)) {
            cachedOwnerName = TrainName.normalize(savedSnap.getString("OwnerName"));
        }
        if (ownerId == null && sim != null && topo != null) {
            ownerId = findConsoleOwner(sim, topo);
        }
        String ownerName = resolveOwnerName(server, ownerId, cachedOwnerName);

        boolean dissolvesConsist = mediaKind == StorageMediaRef.MediaKind.MAGNETO_OPTICAL_DISC
                || (topo != null && topo.carriageCount() <= 1);
        boolean transferSoleConductor = !dissolvesConsist
                && sim != null && topo != null && carriageId != null
                && isSoleConductorCarriage(sim, topo, carriageId);

        byte[] scheduleBytes = new byte[0];
        String scheduleFormat = "";
        if (dissolvesConsist || transferSoleConductor) {
            CompoundTag sourceExec = extractNativeScheduleSource(liveShadow, savedSnap, server.registryAccess());
            CompoundTag portable = sanitizeNativeScheduleForArchive(sourceExec, server.registryAccess());
            if (portable != null) {
                byte[] encoded = compressScheduleTag(portable);
                if (encoded.length > 0 && encoded.length <= CrhArchive.TrainState.MAX_NATIVE_SCHEDULE_BYTES) {
                    scheduleBytes = encoded;
                    scheduleFormat = NATIVE_SCHEDULE_FORMAT_V1;
                }
            }
        }

        CrhArchive.TrainState trainState = new CrhArchive.TrainState(ownerId, ownerName, scheduleFormat, scheduleBytes);
        Runnable onCommit = (transferSoleConductor && trainState.hasNativeSchedule())
                ? () -> clearTransferredNativeSchedule(server, trainId)
                : null;
        return new MediaTrainStateBridge.CapturedPickup(trainState, onCommit);
    }

    @Override
    public void restoreOnDeploy(
            MinecraftServer server,
            UUID trainId,
            CrhArchive.TrainState trainState,
            UUID deployingPlayerId,
            String deployingPlayerName) {
        if (server == null || trainId == null) return;
        CrhArchive.TrainState state = trainState == null ? CrhArchive.TrainState.EMPTY : trainState;

        UUID ownerId;
        String ownerName;
        if (state.hasOwner()) {
            ownerId = state.ownerId();
            ownerName = state.ownerName();
            if (ownerId == null && !ownerName.isEmpty()) {
                ownerId = resolveOwnerIdByName(server, ownerName);
            }
            if (ownerId != null) {
                ownerName = resolveOwnerName(server, ownerId, ownerName);
            }
        } else {
            ownerId = deployingPlayerId;
            ownerName = resolveOwnerName(server, deployingPlayerId, deployingPlayerName);
        }

        CompoundTag seed = new CompoundTag();
        if (ownerId != null) seed.putUUID("Owner", ownerId);
        if (!ownerName.isEmpty()) seed.putString("OwnerName", ownerName);

        if (state.hasNativeSchedule() && NATIVE_SCHEDULE_FORMAT_V1.equals(state.nativeScheduleFormat())) {
            CompoundTag decoded = decompressScheduleTag(state.nativeScheduleData());
            CompoundTag sanitized = sanitizeNativeScheduleForArchive(decoded, server.registryAccess());
            if (sanitized != null) {
                seed.put("Runtime", sanitized.getCompound("Runtime").copy());
                if (sanitized.contains("Throttle", Tag.TAG_ANY_NUMERIC)) {
                    seed.putDouble("Throttle", sanitized.getDouble("Throttle"));
                }
                String title = sanitized.getString("CurrentTitle");
                if (!title.isEmpty()) seed.putString("CurrentTitle", title);
            }
        }

        if (seed.isEmpty()) return;
        ShadowTrainSavedData savedData = ShadowTrainSavedData.get(server);
        savedData.seed(trainId, seed);

        ShadowRecord live = SHADOWS.get(trainId);
        if (live != null) {
            restoreExecution(live, seed, server.registryAccess());
            updatePassengerDisplayCache(live.train);
            savedData.bind(trainId, () -> snapshotShadow(live, server.registryAccess()));
        }
    }

    private static CompoundTag extractNativeScheduleSource(
            ShadowRecord liveShadow, CompoundTag savedSnap, HolderLookup.Provider registries) {
        if (liveShadow != null) {
            if (!liveShadow.hadLoadedConsoleSchedule && liveShadow.train.runtime.getSchedule() != null) {
                return writeExecution(liveShadow, registries, true);
            }
            if (liveShadow.suspendedNative != null && !liveShadow.suspendedNative.isEmpty()) {
                return liveShadow.suspendedNative;
            }
            return null;
        }
        if (savedSnap == null || savedSnap.isEmpty()) return null;
        if (savedSnap.contains("Runtime", Tag.TAG_COMPOUND) && !savedSnap.getBoolean("SuspendedConsole")) {
            return savedSnap;
        }
        if (savedSnap.contains("SuspendedNative", Tag.TAG_COMPOUND)) {
            return savedSnap.getCompound("SuspendedNative");
        }
        return null;
    }

    private static CompoundTag sanitizeNativeScheduleForArchive(
            CompoundTag sourceExec, HolderLookup.Provider registries) {
        if (sourceExec == null || !sourceExec.contains("Runtime", Tag.TAG_COMPOUND)) return null;
        CompoundTag rawRuntime = sourceExec.getCompound("Runtime");
        if (!rawRuntime.contains("Schedule", Tag.TAG_COMPOUND)) return null;
        try {
            Schedule schedule = Schedule.fromTag(registries, rawRuntime.getCompound("Schedule"));
            if (schedule == null || schedule.entries == null || schedule.entries.isEmpty()) return null;
            boolean autoSchedule = rawRuntime.getBoolean("AutoSchedule");
            boolean completed = rawRuntime.getBoolean("Completed");
            if (autoSchedule && completed) return null;

            int entryCount = schedule.entries.size();
            int currentEntry = Math.max(0, Math.min(rawRuntime.getInt("CurrentEntry"), entryCount - 1));
            schedule.savedProgress = currentEntry;

            CompoundTag cleanRuntime = new CompoundTag();
            cleanRuntime.put("Schedule", schedule.write(registries));
            cleanRuntime.putInt("CurrentEntry", currentEntry);
            cleanRuntime.putBoolean("AutoSchedule", autoSchedule);
            cleanRuntime.putBoolean("Paused", rawRuntime.getBoolean("Paused"));
            cleanRuntime.putBoolean("Completed", completed);
            NBTHelper.writeEnum(cleanRuntime, "State", ScheduleRuntime.State.PRE_TRANSIT);

            CompoundTag portable = new CompoundTag();
            portable.put("Runtime", cleanRuntime);
            if (sourceExec.contains("Throttle", Tag.TAG_ANY_NUMERIC)) {
                double throttle = sourceExec.getDouble("Throttle");
                if (Double.isFinite(throttle) && throttle >= 0.0) {
                    portable.putDouble("Throttle", throttle);
                }
            }
            String title = sourceExec.getString("CurrentTitle");
            if (!title.isEmpty()) {
                portable.putString("CurrentTitle", title);
            }
            return portable;
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to sanitize Create native schedule for storage media", ex);
            return null;
        }
    }

    private static byte[] compressScheduleTag(CompoundTag tag) {
        if (tag == null || tag.isEmpty()) return new byte[0];
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(512);
            NbtIo.writeCompressed(tag, baos);
            return baos.toByteArray();
        } catch (IOException ex) {
            LOGGER.warn("Failed to encode Create native schedule for storage media", ex);
            return new byte[0];
        }
    }

    private static CompoundTag decompressScheduleTag(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        try {
            return NbtIo.readCompressed(
                    new ByteArrayInputStream(bytes),
                    NbtAccounter.create(MAX_NATIVE_SCHEDULE_UNCOMPRESSED_NBT_BYTES));
        } catch (IOException | RuntimeException ex) {
            LOGGER.warn("Failed to decode Create native schedule from storage media", ex);
            return null;
        }
    }

    private static boolean isSoleConductorCarriage(
            TrainSimulationWorld sim, ConsistTopology topo, UUID targetCarriageId) {
        boolean targetHasConductor = sim.consists().blockSpace(targetCarriageId)
                .map(CreateShadowTrainManager::hasConductorBlock)
                .orElse(false);
        if (!targetHasConductor) return false;
        for (UUID otherId : topo.orderedCarriages()) {
            if (otherId.equals(targetCarriageId)) continue;
            if (sim.consists().blockSpace(otherId).map(CreateShadowTrainManager::hasConductorBlock).orElse(false)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasConductorBlock(CarriageBlockSpace space) {
        if (space == null) return false;
        for (BlockStateData data : space.cells().values()) {
            if (data == null || data.isAir() || data.blockId().isHexie()) continue;
            BlockState state = BlockStateCodec.resolveOrAir(data);
            if (state.isAir()) continue;
            Block block = state.getBlock();
            if (block instanceof BlazeBurnerBlock
                    || MovingInteractionBehaviour.REGISTRY.get(block) instanceof ConductorBlockInteractionBehavior) {
                return true;
            }
        }
        return false;
    }

    private static void clearTransferredNativeSchedule(MinecraftServer server, UUID trainId) {
        if (server == null || trainId == null) return;
        ShadowRecord rec = SHADOWS.get(trainId);
        if (rec != null) {
            boolean dirty = false;
            if (rec.suspendedNative != null) {
                rec.suspendedNative = null;
                dirty = true;
            }
            if (!rec.hadLoadedConsoleSchedule && rec.train.runtime.getSchedule() != null) {
                rec.train.runtime.discardSchedule();
                rec.train.cancelRoute();
                rec.train.stationStop.clear();
                rec.train.throttle = 1.0;
                rec.resumeDestination = null;
                updatePassengerDisplayCache(rec.train);
                dirty = true;
            }
            if (dirty && rec.savedData != null) {
                rec.savedData.setDirty();
            }
            return;
        }
        ShadowTrainSavedData.get(server).clearNativeSchedule(trainId);
    }

    private static UUID findConsoleOwner(TrainSimulationWorld sim, ConsistTopology topo) {
        for (var slot : CreateConsoleTimetableBridge.enumerateConsistConsoles(sim, topo)) {
            if (slot.stored().isEmpty()) continue;
            CompoundTag exec = ShadowTrainSavedData.readConsoleExecution(slot.stored());
            if (exec.hasUUID("Owner")) return exec.getUUID("Owner");
        }
        return null;
    }

    private static String resolveOwnerName(MinecraftServer server, UUID ownerId, String fallbackName) {
        if (server != null && ownerId != null) {
            ServerPlayer online = server.getPlayerList().getPlayer(ownerId);
            if (online != null) {
                String liveName = TrainName.normalize(online.getGameProfile().getName());
                if (!liveName.isEmpty()) return liveName;
            }
            var cache = server.getProfileCache();
            if (cache != null) {
                var profile = cache.get(ownerId);
                if (profile.isPresent()) {
                    String cached = TrainName.normalize(profile.get().getName());
                    if (!cached.isEmpty()) return cached;
                }
            }
        }
        return TrainName.normalize(fallbackName);
    }

    private static UUID resolveOwnerIdByName(MinecraftServer server, String ownerName) {
        if (server == null || ownerName == null || ownerName.isBlank()) return null;
        // Avoid GameProfileCache#get(String) on the server tick thread since cache misses do blocking Mojang HTTP I/O.
        ServerPlayer online = server.getPlayerList().getPlayerByName(ownerName);
        return online != null ? online.getUUID() : null;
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
        if (rec == null || rec.train.derailed || !TrainAutomation.allowsSchedule(trainId, "create")) return Optional.empty();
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
            if (rec == null || rec.train.derailed || !TrainAutomation.allowsSchedule(trainId, "create")
                    || !rec.train.navigation.isActive()) return Optional.empty();
            List<DirectedEdge> edges = extractPlannedHexieEdgesCached(rec);
            String nextStation = rec.train.navigation.destination != null
                    ? rec.train.navigation.destination.name : "";
            double dist = Math.max(0.0, rec.train.navigation.distanceToDestination);
            return Optional.of(new RoutePreview(edges, List.of(), nextStation, dist));
        });
    }
}
