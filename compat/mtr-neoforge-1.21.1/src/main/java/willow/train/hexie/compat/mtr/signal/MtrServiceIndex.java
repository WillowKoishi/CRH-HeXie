package willow.train.hexie.compat.mtr.signal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.mtr.core.data.Route;
import willow.train.hexie.compat.mtr.automation.MtrDepotBridge.Step;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge.PlatformSnapshot;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge.RouteSnapshot;
import willow.train.hexie.compat.mtr.track.MtrTrackGraphBridge.SimulatorSnapshot;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabBridge.PassengerDisplayEndpoints;

/** One entry per stop occurrence, including repeated platforms on a loop. */
final class MtrServiceIndex {
    record Call(RouteSnapshot route, int index, PassengerDisplayEndpoints display) {}

    private final Map<String, PlatformSnapshot> byRail = new HashMap<>();
    private final Map<Long, PlatformSnapshot> byEdge = new HashMap<>();
    private final Map<Long, List<Call>> byPlatform = new HashMap<>();

    MtrServiceIndex(SimulatorSnapshot snapshot) {
        var stationColors = new HashMap<Long, Integer>();
        for (var platform : snapshot.platformsById().values()) {
            MtrTrackGraphBridge.lookupHexieEdgeId(snapshot.mcDimensionId(), platform.railHexId()).ifPresent(id -> {
                byEdge.put(id, platform);
                byRail.put(platform.railHexId(), platform);
            });
            if (platform.stationId() == 0) continue;
            for (long id : platform.routeIds()) {
                int color = snapshot.routesById().get(id).colorRgb();
                stationColors.merge(platform.stationId(), color, (a, b) -> a.equals(b) ? a : -1);
            }
        }
        for (var route : snapshot.routesById().values()) {
            if (route.hidden() || route.stops().isEmpty()) continue;
            var stops = route.stops();
            String number = route.routeNumber().isBlank() ? clean(route.name()) : route.routeNumber();
            String origin = station(snapshot, stops.getFirst().platformId());
            String terminal = station(snapshot, stops.getLast().platformId());
            // MTR carries a custom destination forward until the next override or reset.
            String[] names = new String[stops.size()];
            String custom = "";
            for (int i = 0; i < stops.size(); i++) {
                String value = stops.get(i).customDestination();
                if (!value.isEmpty()) custom = Route.destinationIsReset(value) ? "" : clean(value);
                names[i] = custom;
            }
            // On a circle the default destination is the next interchange.
            for (int i = stops.size() - 1; i >= 0; i--) {
                long id = stops.get(i).platformId();
                var display = new PassengerDisplayEndpoints(number, origin, names[i].isEmpty() ? terminal : names[i]);
                byPlatform.computeIfAbsent(id, key -> new ArrayList<>()).add(new Call(route, i, display));
                if (!route.circular()) continue;
                var platform = snapshot.platformsById().get(id);
                if (platform != null && stationColors.getOrDefault(platform.stationId(), route.colorRgb()) != route.colorRgb()) {
                    terminal = clean(platform.stationName());
                }
            }
        }
    }

    static String clean(String raw) {
        if (raw == null || raw.isBlank()) return "";
        int doublePipe = raw.indexOf("||");
        String main = doublePipe >= 0 ? raw.substring(0, doublePipe) : raw;
        int pipe = main.indexOf('|');
        if (pipe < 0) return main.trim();
        String first = main.substring(0, pipe).trim();
        String second = main.substring(pipe + 1).replace('|', ' ').trim();
        if (first.isEmpty()) return second;
        if (second.isEmpty()) return first;
        return first + " (" + second + ")";
    }

    private static String station(SimulatorSnapshot snapshot, long platformId) {
        var platform = snapshot.platformsById().get(platformId);
        return platform == null ? "" : clean(platform.stationName());
    }

    PlatformSnapshot platform(long edgeId) { return byEdge.get(edgeId); }
    PlatformSnapshot platform(String railId) { return byRail.get(railId); }
    boolean isEmpty() { return byPlatform.isEmpty(); }

    List<Call> calls(PlatformSnapshot platform) {
        return byPlatform.getOrDefault(platform.platformId(), List.of());
    }

    Call scheduled(Step step) {
        if (step == null || step.platformId() == 0) return null;
        var calls = byPlatform.getOrDefault(step.platformId(), List.of());
        for (var call : calls) {
            if (call.route().routeId() == step.routeId() && call.index() == step.stopIndex()) return call;
        }
        return step.routeId() == 0 && calls.size() == 1 ? calls.getFirst() : null;
    }

    /** Only the train's current path can disambiguate services sharing a platform. */
    static Call select(List<Call> calls, List<PlatformSnapshot> path, int at) {
        Call best = null;
        boolean tied = false;
        int score = -1;
        for (var call : calls) {
            int matches = matches(call, path, at, 1) + matches(call, path, at, -1);
            if (matches > score) {
                best = call;
                score = matches;
                tied = false;
            } else if (matches == score && (best.route() != call.route() || !best.display().equals(call.display()))) {
                tied = true;
            }
        }
        return tied ? null : best;
    }

    private static int matches(Call call, List<PlatformSnapshot> path, int at, int step) {
        var route = call.route();
        var stops = route.stops();
        int index = call.index();
        int matches = 0;
        for (int i = at + step; i >= 0 && i < path.size(); i += step) {
            var platform = path.get(i);
            if (!platform.routeIds().contains(route.routeId())) continue;
            index += step;
            if (index < 0 || index >= stops.size()) {
                if (!route.circular()) break;
                index = step > 0 ? 0 : stops.size() - 1;
                if (stops.size() > 1 && stops.getFirst().platformId() == stops.getLast().platformId()) index += step;
            }
            if (stops.get(index).platformId() != platform.platformId()) break;
            matches++;
        }
        return matches;
    }
}
