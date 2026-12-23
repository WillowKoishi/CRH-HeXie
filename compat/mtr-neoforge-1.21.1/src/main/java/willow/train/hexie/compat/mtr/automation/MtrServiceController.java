package willow.train.hexie.compat.mtr.automation;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import willow.train.hexie.compat.mtr.automation.MtrDepotBridge.Service;
import willow.train.hexie.compat.mtr.automation.MtrDepotBridge.Step;
import willow.train.hexie.compat.mtr.automation.MtrTrainBinding.Binding;
import willow.train.hexie.compat.mtr.automation.MtrTrainBinding.Phase;
import willow.train.hexie.compat.mtr.automation.MtrTrainBinding.Side;
import willow.train.hexie.compat.mtr.automation.MtrTrainBinding.Status;
import willow.train.hexie.compat.mtr.signal.MtrSignalDispatchBridge;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge;
import willow.train.hexie.mc.neoforge1211.traincontrol.TrainAutomation;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ConsistState;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.traincontrol.cab.CabState;
import willow.train.hexie.traincontrol.cab.StationStopControl;
import willow.train.hexie.traincontrol.cab.TrainControl;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.Occupancy;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.RouteObservation;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.Target;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.TargetKind;

/** Advances bound trains on the server before the existing cab and physics tick. */
public final class MtrServiceController {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<UUID, Run> RUNS = new HashMap<>();
    // The MTR arrivals thread only sees immutable copies. A null target means no passenger call.
    private static final Map<UUID, Trip> TRIPS = new ConcurrentHashMap<>();
    public record Trip(Binding binding, Step target, int departureIndex, double distanceM, long releaseAt,
                       List<String> requestedRails) {}
    private static final double STOP_TOLERANCE = 0.75;

    private MtrServiceController() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, MtrServiceController::tick);
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent event) -> {
            RUNS.clear();
            TRIPS.clear();
            MtrDepotBridge.clear();
        });
    }

    static void bound(MinecraftServer server, Binding binding) {
        // The next tick starts only the selected assignment, even if several carriages are joined.
        var tag = new CompoundTag();
        tag.putLong("Consumed", MtrDepotBridge.now(binding.dimension()));
        MtrTrainBinding.saveProgress(server, binding, tag);
    }

    static void unbound(Binding binding) {
        var sim = NeoForgeHexieServerState.simulationWorld();
        // A carriage may have just changed trains since the last dispatch tick.
        var run = RUNS.values().stream().filter(r -> r.binding.sidingId() == binding.sidingId()
                && r.dim.equals(binding.dimension())).findFirst().orElse(null);
        if (run == null) return;
        RUNS.remove(run.id);
        TRIPS.remove(run.id);
        if (sim == null) return;
        run.releasePlan(sim);
        if (!run.id.equals(binding.trainId()) || !selected(sim, binding)) return;
        if (run.doorsOpen) sim.consists().consist(run.id).ifPresent(
                topo -> NeoForgeCabBridge.setConsistPassengerDoorsOpen(sim, topo, false));
        NeoForgeCabBridge.sessionManager().setStationStopState(run.id, StationStopControl.State.RUNNING);
    }

    static Status status(Binding binding) {
        if (!selected(NeoForgeHexieServerState.simulationWorld(), binding))
            return new Status(binding, Phase.HELD, "等待本车厢取得 MTR 调度权");
        var run = RUNS.get(binding.trainId());
        return run == null || !run.binding.equals(binding)
                ? new Status(binding, Phase.WAITING, "正在恢复绑定") : run.status;
    }

    public static RouteObservation observation(UUID id) {
        var run = RUNS.get(id);
        return run != null && selected(NeoForgeHexieServerState.simulationWorld(), run.binding)
                && automatic(id) ? run.observation : null;
    }

    public static Trip trip(UUID id) { return TRIPS.get(id); }

    static void forEachSiding(String dimension, java.util.function.LongConsumer consumer) {
        for (var trip : TRIPS.values()) {
            var b = trip.binding();
            if (b.dimension().equals(dimension)) consumer.accept(b.sidingId());
        }
    }

    public static boolean ownsSiding(String dimension, long siding) {
        for (var trip : TRIPS.values()) {
            var b = trip.binding();
            if (b.sidingId() == siding && b.dimension().equals(dimension)) return true;
        }
        return false;
    }

    private static boolean automatic(UUID id) {
        if (NeoForgeCabBridge.manualInput(id) != null) return false;
        var sessions = NeoForgeCabBridge.sessionManager();
        var selection = sessions.deskActivity(id).selection();
        return selection.hasEnabledCab() ? selection.mode() == CabState.Mode.AUTOMATIC
                : sessions.deskInputsForTrain(id).isEmpty();
    }

    /** The saved train UUID is only a hint. A detached carriage cannot command the remaining cars. */
    private static boolean selected(TrainSimulationWorld sim, Binding binding) {
        UUID id = binding.trainId();
        if (sim == null || !TrainAutomation.allowsSchedule(id, MtrSignalDispatchBridge.SOURCE)
                || !Objects.equals(binding.carriageId(), TrainAutomation.owner(id))) return false;
        var state = sim.runtimeState(id).orElse(null);
        if (state == null || !binding.dimension().equals(state.dimensionId()) || state.routeBinding() == null
                || !state.routeBinding().ownsSpan(state.headDistanceM(-1), state.headDistanceM(1),
                        MtrTrackGraphBridge::isMtrEdge)) return false;
        var topo = sim.consists().consist(id).orElse(null);
        return topo != null && (binding.carriageId() == null || topo.containsCarriage(binding.carriageId()));
    }

    private static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        var sim = NeoForgeHexieServerState.simulationWorld();
        if (sim == null) return;
        var assignments = MtrTrainBinding.all(server);
        if (assignments.isEmpty() && RUNS.isEmpty()) return;
        var active = new HashMap<UUID, Binding>();
        for (var binding : assignments) {
            if (selected(sim, binding)) active.put(binding.trainId(), binding);
        }
        // Revoke the old train before publishing any replacement, including a swap after coupling.
        RUNS.values().removeIf(run -> {
            if (run.binding.equals(active.get(run.id))) return false;
            run.releasePlan(sim);
            TRIPS.remove(run.id);
            return true;
        });
        for (var b : active.values()) {
            var run = RUNS.computeIfAbsent(b.trainId(), id -> {
                var tag = MtrTrainBinding.progress(server, b);
                var restored = new Run(b, tag);
                restored.closingUntil = server.getTickCount() + Math.clamp(tag.getInt("Closing"), 0, 20);
                return restored;
            });
            try {
                run.tick(server, sim);
            } catch (IllegalStateException badRoute) {
                run.hold(badRoute.getMessage() == null ? "路径不可用" : badRoute.getMessage());
            } catch (RuntimeException failure) {
                if (server.getTickCount() >= run.nextWarning) {
                    LOGGER.warn("MTR service suspended for {}", b.trainId(), failure);
                    run.nextWarning = server.getTickCount() + 1200;
                }
                run.hold("调度异常，停车等待");
            }
        }
    }

    private static final class Run {
        final Binding binding;
        final UUID id;
        final String dim;
        Service service;
        MtrRoutePlanner planner;
        long generation = -1;
        int nextWarning;
        Status status;
        RouteObservation observation;
        List<DirectedEdge> publishedPlan = List.of();
        boolean doorsOpen;
        int closingUntil;

        // Persist only service milestones, never simulator or live graph objects.
        long consumed;
        int departureIndex;
        boolean active;
        int pathHash;
        int cursor;
        int nextIndex;
        long releaseAt;

        Run(Binding binding, CompoundTag tag) {
            this.binding = binding;
            id = binding.trainId();
            dim = binding.dimension();
            consumed = tag.getLong("Consumed");
            departureIndex = tag.getInt("Departure");
            active = tag.getBoolean("Active");
            pathHash = tag.getInt("Path");
            cursor = tag.getInt("Cursor");
            nextIndex = tag.getInt("Next");
            releaseAt = tag.getLong("Release");
            doorsOpen = tag.getBoolean("Doors");
            hold(Phase.WAITING, "等待车厂数据");
        }

        void save(MinecraftServer server) {
            CompoundTag tag = new CompoundTag();
            tag.putLong("Consumed", consumed);
            tag.putInt("Departure", departureIndex);
            tag.putBoolean("Active", active);
            tag.putInt("Path", pathHash);
            tag.putInt("Cursor", cursor);
            tag.putInt("Next", nextIndex);
            tag.putLong("Release", releaseAt);
            tag.putBoolean("Doors", doorsOpen);
            tag.putInt("Closing", Math.max(0, closingUntil - server.getTickCount()));
            MtrTrainBinding.saveProgress(server, binding, tag);
        }

        void releasePlan(TrainSimulationWorld sim) {
            if (!publishedPlan.isEmpty() && sim.plannedRoute(id) == publishedPlan)
                sim.setPlannedRoute(id, List.of());
            publishedPlan = List.of();
        }

        void hold(String reason) {
            hold(Phase.HELD, reason);
        }

        void hold(Phase phase, String reason) {
            status = new Status(binding, phase, reason);
            TRIPS.put(id, new Trip(binding, null, departureIndex, 0, 0, List.of()));
            // Keep ATC engaged even without a station in view. Unattended cabs otherwise
            // retain their last traction command when a route disappears.
            observation = new RouteObservation(new Target(TargetKind.SIGNAL, "", 0, 0),
                    "", "MTR / " + reason, "", "", "", List.of(), List.of(),
                    true, false, false, null, false, 0, 0);
        }

        void tick(MinecraftServer server, TrainSimulationWorld sim) {
            var state = sim.runtimeState(id).orElse(null);
            var topo = sim.consists().consist(id).orElse(null);
            if (state == null || state.routeBinding() == null || topo == null
                    || topo.derailState().isDerailed() || !dim.equals(state.dimensionId())) {
                releasePlan(sim);
                hold("列车不在绑定维度的轨道上");
                return;
            }
            if (!automatic(id)) {
                releasePlan(sim);
                if (doorsOpen) {
                    closeDoors(server, sim, topo);
                    save(server);
                }
                hold(Phase.MANUAL, "手动接管或驾驶台未启用");
                observation = null;
                return;
            }
            // Read the clock, path and departure together even if MTR ticks during route validation.
            var frame = MtrDepotBridge.frame(dim);
            var current = frame == null ? null : frame.services().get(binding.sidingId());
            if (current == null || current.depotId() != binding.depotId()) {
                hold(Phase.WAITING, "等待绑定车厂与停车轨同步");
                return;
            }
            if (!current.problem().isEmpty()) {
                hold(current.problem());
                return;
            }
            long now = frame.now();
            if (current != service || generation != MtrTrackGraphBridge.syncGeneration()) {
                int hash = 31 * current.path().hashCode() + current.loopStart();
                if (active && hash != pathHash) {
                    hold("运营路径已改变，请停车后重新绑定");
                    return;
                }
                planner = MtrRoutePlanner.create(dim, current);
                service = current;
                generation = MtrTrackGraphBridge.syncGeneration();
                pathHash = hash;
            }
            var departure = frame.departures().get(binding.sidingId());
            boolean due = departure != null && departure.millis() > consumed && departure.millis() <= now;
            if (due) {
                consumed = departure.millis();
                if (!active && now - consumed <= 2000 && StationStopControl.stopped(topo.speedMps())
                        && MtrRoutePlanner.onSiding(state, service)) {
                    active = true;
                    departureIndex = departure.index();
                    cursor = nextIndex = 0;
                    releaseAt = 0;
                    closeDoors(server, sim, topo);
                }
                save(server);
            }
            if (!active) {
                hold(Phase.WAITING, MtrRoutePlanner.onSiding(state, service) ? "库内待发" : "等待列车返回绑定停车轨");
                return;
            }
            var guide = planner.guide(state, cursor, nextIndex);
            if (cursor != guide.cursor()) {
                if (guide.cursor() < cursor && service.loopStart() >= 0) nextIndex = service.loopStart();
                cursor = guide.cursor();
                save(server);
            }
            if (!state.plannedRoute().equals(guide.plan())) {
                sim.setPlannedRoute(id, guide.plan());
                publishedPlan = sim.plannedRoute(id);
            }
            var step = service.path().get(guide.targetIndex());
            if (guide.distanceM() < -STOP_TOLERANCE) {
                hold("已越过计划停车点，请手动恢复位置");
                return;
            }
            double deceleration = TrainControl.serviceDeceleration(topo.readings().capabilities(),
                    TrainControl.Source.CAB_AUTOMATIC);
            var approach = MtrSignalDispatchBridge.serviceObservation(state, guide, step,
                    TrainControl.reservationDistance(topo.speedMps(), deceleration));
            var route = approach.route();
            boolean blocked = !route.sections().isEmpty()
                    && route.sections().getLast().occupancy() == Occupancy.BLOCKED;
            if (releaseAt == 0 && !blocked && Math.abs(guide.distanceM()) <= STOP_TOLERANCE
                    && StationStopControl.stopped(topo.speedMps())) {
                if (guide.home()) {
                    active = false;
                    releasePlan(sim);
                    closeDoors(server, sim, topo);
                    save(server);
                    hold(Phase.WAITING, "回库完成");
                    return;
                }
                releaseAt = now + Math.max(0, step.dwellMillis());
                if (step.platformId() != 0 && binding.side() != Side.NONE && step.dwellMillis() > 0) {
                    openDoors(sim, topo, state, guide.direction());
                }
                save(server);
            }
            if (releaseAt != 0) {
                if (Math.abs(guide.distanceM()) > STOP_TOLERANCE || !StationStopControl.stopped(topo.speedMps())) {
                    hold("停站位置改变，请手动恢复位置");
                    return;
                }
                if (now >= releaseAt && server.getTickCount() >= closingUntil) {
                    if (closeDoors(server, sim, topo)) {
                        save(server);
                    } else {
                        nextIndex = guide.targetIndex() + 1;
                        if (guide.turnback()) {
                            if (nextIndex == service.path().size()) nextIndex = service.loopStart();
                            if (nextIndex < 0) throw new IllegalStateException("折返后没有可用路径");
                            cursor = nextIndex;
                        }
                        releaseAt = 0;
                        save(server);
                        hold(Phase.WAITING, "准备发车");
                        return;
                    }
                }
                status = new Status(binding, now >= releaseAt ? Phase.CLOSING : Phase.DWELLING,
                        (now >= releaseAt ? "确认关门 " : "停站 ") + route.stationLabel());
                observation = new RouteObservation(route.stationTarget(), route.stationLabel(), "MTR / " + status.detail(),
                        route.trainNumber(), "", "", route.sections(), route.speedRestrictions(), true, false, false,
                        route.stationObservation(), false, 0, guide.direction());
            } else if (server.getTickCount() < closingUntil) {
                hold(Phase.CLOSING, "确认关门");
                return;
            } else {
                status = new Status(binding, blocked ? Phase.SIGNAL : Phase.RUNNING,
                        (blocked ? "信号停车目标 · " : "") + route.stationLabel()
                        + " · " + Math.round(guide.distanceM()) + " m");
                observation = route;
            }
            TRIPS.put(id, new Trip(binding, step, departureIndex, Math.max(0, guide.distanceM()), releaseAt,
                    releaseAt == 0 ? approach.requestedRails() : List.of()));
        }

        private boolean closeDoors(MinecraftServer server, TrainSimulationWorld sim, ConsistTopology topo) {
            doorsOpen = false;
            if (!NeoForgeCabBridge.setConsistPassengerDoorsOpen(sim, topo, false)) return false;
            closingUntil = server.getTickCount() + 20;
            return true;
        }

        private void openDoors(TrainSimulationWorld sim, ConsistTopology topo, ConsistState state, int direction) {
            var vector = state.routeBinding().route().sample(state.headDistanceM(direction)).tangent();
            Direction front = Direction.getNearest(vector.x() * direction, 0, vector.z() * direction);
            Direction side = binding.side() == Side.LEFT ? front.getCounterClockWise() : front.getClockWise();
            NeoForgeCabBridge.setConsistPassengerDoorsOpen(sim, topo, true,
                    binding.side() == Side.BOTH ? null : face -> face == side);
            doorsOpen = true;
        }
    }
}
