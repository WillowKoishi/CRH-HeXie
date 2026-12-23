package willow.train.hexie.compat.mtr.automation;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.mtr.core.data.Depot;
import org.mtr.core.data.PathData;
import org.mtr.core.data.Rail;
import org.mtr.core.data.Siding;
import org.mtr.core.data.TransportMode;
import org.mtr.core.simulation.Simulator;
import org.slf4j.Logger;
import willow.train.hexie.compat.mtr.mixin.MtrSidingAccessor;
import willow.train.hexie.compat.mtr.track.MtrSimulatorAccess;

/** One writer per MTR simulator. Only immutable service and departure data reaches the Minecraft thread. */
public final class MtrDepotBridge {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<String, MtrDepotBridge> SOURCES = new ConcurrentHashMap<>();
    private static final long EXPIRY_NANOS = TimeUnit.SECONDS.toNanos(3);
    private static final long DAY_MILLIS = TimeUnit.DAYS.toMillis(1);

    /** stopIndex is local to routeId. Non-platform waits (e.g. reversing) have platformId 0. */
    public record Step(String railHexId, boolean reversed, long platformId, int stopIndex,
                       long dwellMillis, long routeId) {}
    public record Service(long depotId, long sidingId, String name, String sidingRailHexId,
                          List<Step> path, int loopStart, String problem) {
        public Service {
            path = List.copyOf(path);
        }
    }
    public record Departure(long millis, int index) {}

    record Frame(long now, long heartbeat, Map<Long, Service> services, Map<Long, Departure> departures) {}
    private record Stop(long platformId, long routeId, int index) {}

    // Siding collections are edited in place. Check cheap structural changes every tick, and
    // validate the complete route on each actual departure and periodically between departures.
    private record State(long depotId, String depotName, String sidingName, String railId, long generated,
                         boolean loop, int outbound, int main, int inbound, String problem) {}
    private record Cached(State state, Service service, long checkedAt) {}

    private final Simulator simulator;
    private final Map<Long, Cached> cache = new HashMap<>();
    private volatile Frame latest;
    private boolean servicesChanged;
    private long nextDiscovery;
    private long lastError;

    private MtrDepotBridge(Simulator simulator) {
        this.simulator = simulator;
    }

    public static void clear() {
        SOURCES.clear();
    }

    static Frame frame(String dimension) {
        var source = SOURCES.get(dimension);
        if (source == null) return null;
        Frame frame = source.latest;
        if (frame == null || System.nanoTime() - frame.heartbeat > EXPIRY_NANOS) return null;
        return MtrSimulatorAccess.findSimulator(dimension).orElse(null) == source.simulator ? frame : null;
    }

    public static boolean fresh(String dimension) {
        return frame(dimension) != null;
    }

    public static long now(String dimension) {
        Frame frame = frame(dimension);
        return frame == null ? 0 : frame.now;
    }

    public static Map<Long, Service> services(String dimension) {
        Frame frame = frame(dimension);
        return frame == null ? Map.of() : frame.services;
    }

    public static Departure departure(String dimension, long sidingId) {
        Frame frame = frame(dimension);
        return frame == null ? null : frame.departures.get(sidingId);
    }

    /** Called after Depot.tick and Siding.tick, before MTR simulates any native vehicles. */
    public static void capture(Simulator simulator, long millisElapsed) {
        String dimension = MtrSimulatorAccess.toMcDimensionId(simulator.dimension);
        var source = SOURCES.get(dimension);
        if (source == null || source.simulator != simulator) {
            if (MtrSimulatorAccess.findSimulator(dimension).orElse(null) != simulator) return;
            source = new MtrDepotBridge(simulator);
            SOURCES.put(dimension, source);
        }
        try {
            source.update(dimension, millisElapsed);
        } catch (RuntimeException | LinkageError ex) {
            source.latest = null;
            source.cache.clear();
            long time = System.nanoTime();
            if (source.lastError == 0 || time - source.lastError >= TimeUnit.SECONDS.toNanos(30)) {
                source.lastError = time;
                LOGGER.warn("Cannot read MTR siding services for {}", dimension, ex);
            }
        }
    }

    private void update(String dimension, long elapsed) {
        long now = simulator.getCurrentMillis();
        long heartbeat = System.nanoTime();
        // Simulator.tickUntilCaughtUp replays time in 1000 ms chunks after a pause. Never feed
        // those departures to a live train, or replay an old event after a restart/clock jump.
        if (elapsed >= 1000 || elapsed < 0 || Math.abs(System.currentTimeMillis() - now) >= 1000) {
            latest = null;
            return;
        }
        Frame previous = latest;
        boolean continuous = previous != null && previous.now == now - elapsed
                && heartbeat - previous.heartbeat <= EXPIRY_NANOS;
        servicesChanged = false;
        // The discovery list can be large. Only bound sidings need per-tick eligibility
        // checks and MTR's (linear) native timetable lookup, even just after a new binding.
        if (!continuous || now >= nextDiscovery) {
            nextDiscovery = now + 1000;
            servicesChanged = cache.keySet().removeIf(id -> !isTrain(simulator.sidingIdMap.get(id.longValue())));
            for (Siding siding : simulator.sidings) {
                if (isTrain(siding)) refresh(siding, heartbeat, now, null);
            }
        }
        Map<Long, Departure> departures = new HashMap<>();
        MtrServiceController.forEachSiding(dimension, id -> {
            Siding siding = simulator.sidingIdMap.get(id);
            if (!isTrain(siding)) {
                if (cache.remove(id) != null) servicesChanged = true;
                return;
            }
            Departure event = refresh(siding, heartbeat, now, continuous ? previous : null);
            if (event != null) departures.put(id, event);
        });
        Map<Long, Service> services;
        if (previous == null || servicesChanged) {
            var changed = new HashMap<Long, Service>();
            cache.forEach((id, entry) -> changed.put(id, entry.service));
            services = Map.copyOf(changed);
        } else {
            services = previous.services;
        }
        latest = new Frame(now, heartbeat, services,
                previous != null && previous.departures.equals(departures) ? previous.departures : Map.copyOf(departures));
    }

    private static boolean isTrain(Siding siding) {
        return siding != null && siding.getTransportMode() == TransportMode.TRAIN;
    }

    private Departure refresh(Siding siding, long heartbeat, long now, Frame previous) {
        long id = siding.getId();
        var access = (MtrSidingAccessor) (Object) siding;
        State state = state(siding, access);
        var times = access.hexie$departures();
        boolean automatic = previous != null && state.problem.isEmpty() && !times.isEmpty();
        int hit = automatic && now > previous.now ? access.hexie$matchDeparture() : -1;
        Cached old = cache.get(id);
        Service service = old == null ? null : old.service;
        if (old == null || !old.state.equals(state) || hit >= 0
                || (state.problem.isEmpty() && heartbeat - old.checkedAt >= EXPIRY_NANOS)) {
            Service current = readService(siding, access, state);
            if (!current.equals(service)) {
                service = current;
                servicesChanged = true;
            }
            cache.put(id, new Cached(state, service, heartbeat));
        }
        if (!automatic || !service.problem.isEmpty()) return null;
        if (hit >= 0) {
            long time = occurrence(now, times.getLong(0), times.getLong(hit), access.hexie$getRepeatInterval(0));
            if (time > previous.now) return new Departure(time, hit);
        }
        // An edit may have reassigned this trip while leaving the generated path unchanged.
        Departure event = previous.services.get(id) == service ? previous.departures.get(id) : null;
        if (event == null || event.index >= times.size()) return null;
        long time = occurrence(event.millis, times.getLong(0), times.getLong(event.index), access.hexie$getRepeatInterval(0));
        return time == event.millis ? event : null;
    }

    // Same period offset as Siding.matchDeparture, then unwrap Simulator.matchMillis's 24h clock.
    static long occurrence(long now, long first, long scheduled, long repeat) {
        long offset = repeat == 0 ? 0 : (now - first) / repeat * repeat;
        return now - Math.floorMod(now - scheduled - offset, DAY_MILLIS);
    }

    private State state(Siding siding, MtrSidingAccessor access) {
        Depot depot = siding.area;
        Rail rail = siding.rail;
        boolean loop = depot != null && depot.getRepeatInfinitely();
        int out = access.hexie$outbound().size();
        int main = access.hexie$mainRoute().size();
        int in = access.hexie$inbound().size();
        String problem = "";
        if (depot == null || simulator.depotIdMap.get(depot.getId()) != depot) {
            problem = "停车轨未归属车厂";
        } else if (rail == null || !rail.isSiding() || !rail.isValid() || simulator.railIdMap.get(rail.getHexId()) == null) {
            problem = "停车轨已失效";
        } else if (siding.getIsManual()) {
            problem = "请将停车轨切换到自动模式";
        } else if (!siding.getVehicleCars().isEmpty() || !access.hexie$vehicles().isEmpty()) {
            problem = "请清空停车轨的 MTR 编组，并确认没有原生列车";
        } else if (out == 0 || main == 0 || (!loop && in == 0) || depot.routes.isEmpty()
                || depot.getPath().size() < main) {
            problem = "请在 MTR 车厂生成完整路径";
        }
        return new State(depot == null ? 0 : depot.getId(), depot == null ? "" : depot.getName(),
                siding.getName(), rail == null ? "" : rail.getHexId(), depot == null ? 0 : depot.getLastGeneratedMillis(),
                loop, out, main, in, problem);
    }

    private Service readService(Siding siding, MtrSidingAccessor access, State state) {
        String name = state.depotName + " / " + state.sidingName;
        String problem = state.problem;
        if (problem.isEmpty()) {
            var stops = stops(siding.area);
            var path = new ArrayList<Step>(state.outbound + state.main + state.inbound);
            // MTR already removed overlap at each join, including the loop seam. Keep the
            // separate opposing traversals of a turnback and omit the native vehicle's sentinel.
            int count = 0;
            for (var part : List.of(access.hexie$outbound(), access.hexie$mainRoute(), access.hexie$inbound())) {
                if (state.loop && part == access.hexie$inbound()) break;
                for (PathData data : part) {
                    Step step = step(data, siding.getId(), stops, count);
                    if (step == null) return invalid(siding, state, name, "路径与当前轨道或站序不符，请在车厂重新生成");
                    if (step.platformId != 0) count++;
                    path.add(step);
                }
            }
            if (count < 2 || count != stops.size()) {
                problem = "路径站序不完整，请在车厂重新生成";
            } else if (!state.railId.equals(path.getFirst().railHexId)
                    || (!state.loop && !state.railId.equals(path.getLast().railHexId))) {
                problem = "路径未连接停车轨，请在车厂重新生成";
            } else {
                return new Service(state.depotId, siding.getId(), name, state.railId, path,
                        state.loop ? state.outbound : -1, "");
            }
        }
        return invalid(siding, state, name, problem);
    }

    private static Service invalid(Siding siding, State state, String name, String problem) {
        return new Service(state.depotId, siding.getId(), name, state.railId, List.of(), -1, problem);
    }

    private Step step(PathData data, long sidingId, List<Stop> stops, int count) {
        if (data == null || data.getRail() == null) return null;
        String hexId = data.getRail().getHexId();
        Rail rail = simulator.railIdMap.get(hexId);
        if (rail == null || !rail.isValid() || rail.getTransportMode() != TransportMode.TRAIN) return null;
        long id = data.getSavedRailBaseId();
        long dwell = Math.max(0, data.getDwellTime());
        if (id == 0 || id == sidingId) return new Step(hexId, data.reversePositions, 0, -1, dwell, 0);
        // Match Siding's ordered queue by saved rail ID. PathData.stopIndex is a pathfinder
        // leg index and is not the passenger-visible stop index across route boundaries.
        if (!rail.isPlatform() || count >= stops.size()) return null;
        Stop stop = stops.get(count);
        var platform = simulator.platformIdMap.get(id);
        if (stop.platformId != id || platform == null || platform.rail == null
                || !hexId.equals(platform.rail.getHexId())) return null;
        return new Step(hexId, data.reversePositions, id, stop.index, dwell, stop.routeId);
    }

    private static List<Stop> stops(Depot depot) {
        var stops = new ArrayList<Stop>();
        for (var route : depot.routes) {
            var platforms = route.getRoutePlatforms();
            for (int i = 0; i < platforms.size(); i++) {
                var platform = platforms.get(i).getPlatform();
                if (platform == null) return List.of();
                long id = platform.getId();
                // Siding.generatePathDistancesAndTimeSegments assigns a shared end/start
                // platform to the next route. Other visits retain their own local index.
                if (!stops.isEmpty() && stops.getLast().platformId == id) {
                    if (i != 0) continue;
                    stops.removeLast();
                }
                stops.add(new Stop(id, route.getId(), i));
            }
        }
        return stops;
    }
}
