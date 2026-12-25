package willow.train.hexie.compat.create.shadow;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.entity.TrainIconType;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.schedule.destination.ChangeThrottleInstruction;
import com.simibubi.create.content.trains.station.GlobalStation;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.createmod.catnip.data.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import willow.train.hexie.compat.create.signal.KuayueCircuitReading;
import willow.train.hexie.compat.create.signal.KuayueSignalFeed;
import willow.train.hexie.traincontrol.cab.StationStopControl;
import willow.train.hexie.traincontrol.cab.TrainControl;

/**
 * Pure passive shadow {@link Train} registered in {@code Create.RAILWAYS.trains} so Create and all
 * Create addons (schedules, stations, signals, track observers, display links, maps, Steam 'n' Rails
 * waypoints, CEE/PAW catenary, portable storage/fluid interfaces, conductors) interact natively with
 * V3 HeXie consists.
 *
 * <p>Hard architectural invariants (Z2 sole lifecycle owner, Z3 sole physics owner):
 * <ul>
 *   <li>NEVER persisted to {@code create_tracks.dat} (filtered by {@code MixinShadowRailwaySavedData});</li>
 *   <li>NEVER disassembled or relocated by Create ({@code canDisassemble() == false});</li>
 *   <li>NEVER runs Create velocity/physics integration ({@code approachTargetSpeed} is a no-op,
 *       {@code tick} skips Create physics);</li>
 *   <li>All movement, topology, and lifecycle mutations come strictly one-way from HeXie Z2/Z3.</li>
 * </ul>
 */
public final class HexieShadowTrain extends Train {
    public final UUID hexieTrainId;
    public final List<UUID> carriageIds;
    public final StationStopControl stationStop = new StationStopControl();
    private final CreateWaypointSupport.PreviewCache waypointRoute = new CreateWaypointSupport.PreviewCache();

    public CreateWaypointSupport.Preview waypointPreview(long trackGeneration, long pointsRevision) {
        return waypointRoute.observe(this, trackGeneration, pointsRevision);
    }

    public boolean departurePermitted() {
        return !psiStalled && (!stationStop.state().waitingForDeparture() || navigation.destination != null
                || runtime.getSchedule() == null || runtime.paused || runtime.completed);
    }

    /** Only set {@code true} by {@link CreateShadowTrainManager} when Z2 removes or rebuilds this consist. */
    public volatile boolean allowRemovalFromManager = false;

    // Create also sets Train.derailed during a failed graph migration. Only a HeXie derailment
    // is permanent for this shadow and must suppress Create's automatic reattachment.
    boolean derailedByHeXie;

    /** Live count of players standing on or seated in this HeXie consist (for {@code PlayerPassengerCondition}). */
    public int hexiePlayerPassengerCount = 0;

    /** Live cab state mirrors used by Create signal/station/schedule bridges. */
    public boolean hasEnabledHexieCab = false;
    public boolean detailedCabMode = false;
    public boolean manualCabMode = false;
    public boolean automaticCabMode = false;
    public boolean approachingStation = false;
    public boolean cabConflict = false;
    public boolean timetableConflict = false;
    public final KuayueCircuitReading circuitReading = new KuayueCircuitReading();

    /** Steam 'n' Rails waypoint transition grace counter (ticks). */
    public int waypointTransitionTicks = 0;
    public boolean waypointTransitionActive = false;

    /** Portable Storage / Fluid Interface stall flag (forwarded as departure hold, never physics override). */
    public boolean psiStalled = false;
    public boolean strictSignals;

    // Dispatches through the IStrictSignalTrain interface supplied on Train by Steam 'n' Rails.
    // The superclass is transformed at load time, so the method does not exist in the compile-time API.
    public void railways$setStrictSignals(boolean enabled) {
        strictSignals = enabled;
    }

    /** Mail transfer ticker matching Create's 20-tick station mail cadence. */
    public int shadowMailTransferTicks = 0;

    /** Last station whose doors were automatically opened for this stop. */
    public UUID lastAutoDoorStationId = null;

    /** Cached passenger display projection (populated from active console or backend ScheduleRuntime). */
    public String displayTrainTitle = "";
    public String displayOrigin = "";
    public String displayDestination = "";

    private static volatile List<Field> cachedAddonCollectionFields;

    public HexieShadowTrain(
            UUID trainId,
            TrackGraph graph,
            List<Carriage> carriages,
            List<Integer> carriageSpacing,
            List<UUID> carriageIds,
            Component name) {
        // Call Create's standard 7-arg public constructor (the same overload Create's station assembly calls)
        // so third-party addon Mixin constructor hooks (e.g. Steam 'n' Rails, RailX, CEE) execute normally.
        super(
                trainId,
                null,
                graph,
                new ArrayList<>(carriages),
                new ArrayList<>(carriageSpacing),
                true,
                0);
        this.name = name != null ? name : ShadowTrainSavedData.displayName("");
        this.icon = TrainIconType.getDefault();
        ensureAddonMixinCollectionsInitialized();
        this.hexieTrainId = trainId;
        this.carriageIds = List.copyOf(carriageIds);
        this.updateSignalBlocks = true;
        this.carriageWaitingForChunks = -1;
    }

    /**
     * Guards against third-party Create addon Mixins (e.g. Steam 'n' Rails {@code railways$occupiedCouplers})
     * that inject {@code @Unique} collection fields on {@link Train} and only initialize them in specific
     * constructors or {@code Train.read(...)}.
     */
    private void ensureAddonMixinCollectionsInitialized() {
        List<Field> fields = cachedAddonCollectionFields;
        if (fields == null) {
            List<Field> discovered = new ArrayList<>();
            for (Field f : Train.class.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                if (f.getName().indexOf('$') < 0) {
                    continue;
                }
                Class<?> type = f.getType();
                if (type == Set.class || type == HashSet.class
                        || type == Map.class || type == HashMap.class
                        || type == List.class || type == ArrayList.class) {
                    try {
                        f.setAccessible(true);
                        discovered.add(f);
                    } catch (RuntimeException ignored) {
                    }
                }
            }
            fields = List.copyOf(discovered);
            cachedAddonCollectionFields = fields;
        }
        for (Field f : fields) {
            try {
                if (f.get(this) == null) {
                    Class<?> type = f.getType();
                    if (type == Set.class || type == HashSet.class) {
                        f.set(this, new HashSet<>());
                    } else if (type == Map.class || type == HashMap.class) {
                        f.set(this, new HashMap<>());
                    } else if (type == List.class || type == ArrayList.class) {
                        f.set(this, new ArrayList<>());
                    }
                }
            } catch (IllegalAccessException | RuntimeException ignored) {
            }
        }
    }

    @Override
    public void tick(Level level) {
        // NEVER run Create's own physics/movement integration!
        // CreateShadowTrainManager ticks ScheduleRuntime, Navigation, TravellingPoint sweeps,
        // mail transfer, and shadow entities in strict lockstep with TrainSimulationWorld.
        if (invalid) {
            return;
        }
        if (!level.isClientSide) KuayueSignalFeed.refreshOccupancy(this);
        this.carriageWaitingForChunks = -1;
    }

    @Override
    public void earlyTick(Level level) {
        if (invalid) return;
        // With no graph or migration points Create re-publishes only occupied sections
        // before signal evaluation, dropping IDs that no longer exist.
        super.earlyTick(level);
        if (graph == null && !derailedByHeXie) syncSignalGroups(true);
    }

    /** Keep the train, actors and occupied sections. Only the route ahead becomes free. */
    void markDerailed() {
        derailedByHeXie = derailed = true;
        releaseReservations();
        syncSignalGroups(true);
        occupiedObservers.clear();
        cachedObserverFiltering.clear();
        updateSignalBlocks = false;
        leaveStation();
        stationStop.clear();
        waypointTransitionActive = false;
        waypointTransitionTicks = 0;
        circuitReading.reset();

        // TrainMapSync uses the live carriage anchors when graph is null. Native trains also
        // check other trains' wheel points for collisions, even when the other train is derailed.
        graph = null;
        ((CreateShadowTrainAccess) (Object) this).hexie$getMigratingPoints().clear();
        forEachTravellingPoint(point -> {
            point.edge = null;
            point.node1 = point.node2 = null;
            point.position = 0;
        });
    }

    void syncSignalGroups(boolean present) {
        var railways = Create.RAILWAYS;
        if (railways == null || railways.signalEdgeGroups == null) return;
        syncSignalGroups(occupiedSignalBlocks.keySet(), present);
        syncSignalGroups(reservedSignalBlocks, present);
    }

    private void syncSignalGroups(Collection<UUID> ids, boolean present) {
        for (UUID id : ids) {
            var group = Create.RAILWAYS.signalEdgeGroups.get(id);
            if (group == null) continue;
            if (present) group.trains.add(this);
            else group.trains.remove(this);
        }
    }

    /** Withdraw only the route ahead. The train may still be physically occupying a reserved section. */
    void releaseReservations() {
        if (reservedSignalBlocks.isEmpty()) return;
        var railways = Create.RAILWAYS;
        if (railways != null && railways.signalEdgeGroups != null) {
            for (UUID id : reservedSignalBlocks) {
                if (occupiedSignalBlocks.containsKey(id)) continue;
                var group = railways.signalEdgeGroups.get(id);
                if (group != null) group.trains.remove(this);
            }
        }
        reservedSignalBlocks.clear();
    }

    void cancelRoute() {
        releaseReservations();
        navigation.cancelNavigation();
    }

    /** A schedule item can carry just its entry index, without a saved train or throttle. */
    void restoreScheduleThrottle() {
        throttle = 1.0;
        var schedule = runtime.getSchedule();
        if (schedule == null) return;
        for (int i = Math.min(runtime.currentEntry, schedule.entries.size()) - 1; i >= 0; i--) {
            if (schedule.entries.get(i).instruction instanceof ChangeThrottleInstruction speed) {
                throttle = speed.getThrottle();
                return;
            }
        }
    }

    /** Create stores its integer speed percentage as a float fraction. It never scales traction. */
    public double scheduleSpeedLimitKmh() {
        if (runtime.getSchedule() == null) return -1;
        return throttleToLimitKmh(throttle);
    }

    public static double throttleToLimitKmh(double throttle) {
        if (!Double.isFinite(throttle) || throttle < 0) return -1;
        long percent = Math.round(Math.min(throttle, 1.0) * 100);
        return TrainControl.MAX_LINE_SPEED_KMH * percent / 100.0;
    }

    @Override
    public float maxSpeed() {
        // Create multiplies this blocks/tick value by throttle when predicting arrival times.
        double baseKmh = runtime.getSchedule() == null ? TrainControl.LINE_SPEED_LIMIT_KMH : TrainControl.MAX_LINE_SPEED_KMH;
        return (float) (baseKmh / 3.6 / 20.0);
    }

    @Override
    public void approachTargetSpeed(float accelerationMod) {
        // Z5 AutomaticTrainControl owns all acceleration/braking; Create never commands velocity.
    }

    @Override
    public boolean canDisassemble() {
        return false;
    }

    @Override
    public boolean disassemble(Direction assemblyDirection, BlockPos pos) {
        return false;
    }

    // Create requires a conductor to route in each direction. HeXie handles driving authority separately.
    @Override
    public boolean hasForwardConductor() {
        return true;
    }

    @Override
    public boolean hasBackwardConductor() {
        return true;
    }

    @Override
    public int countPlayerPassengers() {
        return Math.max(hexiePlayerPassengerCount, super.countPlayerPassengers());
    }

    @Override
    public void crash() {
        // Z3 owns derailment and collision; Create never kills or crashes a V3 consist.
    }

    @Override
    public Pair<Train, Vec3> findCollidingTrain(
            Level level, Vec3 start, Vec3 end, ResourceKey<Level> dimension) {
        // Z3 handles coupling contact and consist collision; never trigger destructive Create crashes.
        return null;
    }

    @Override
    public void arriveAt(GlobalStation station) {
        super.arriveAt(station);
    }

    @Override
    public void leaveStation() {
        super.leaveStation();
        lastAutoDoorStationId = null;
    }

    @Override
    public void setCurrentStation(GlobalStation station) {
        super.setCurrentStation(station);
    }
}
