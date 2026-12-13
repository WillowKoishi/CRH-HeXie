package willow.train.hexie.compat.createmigrate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.CreateTrainLegacyLink;
import willow.train.hexie.compat.createmigrate.LegacySnapshotReader.RuntimeCarriageEntry;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;

/** Split a shared motion owner only at real gaps. Missing metadata is different from an explicit empty list. */
record LegacyFormation(List<UUID> cars, List<CouplingConnection> connections, boolean explicit) {
    static List<LegacyFormation> plan(CreateTrainLegacyLink owner, List<List<UUID>> sources) {
        Set<UUID> expected = new HashSet<>();
        for (var ids : sources) {
            if (ids.isEmpty()) throw new IllegalArgumentException("Empty legacy consist");
            for (UUID id : ids) if (!expected.add(id)) throw new IllegalArgumentException("Repeated carriage " + id);
        }
        Map<UUID, RuntimeCarriageEntry> runtime = new LinkedHashMap<>();
        Map<UUID, UUID> endpointOwners = new HashMap<>();
        for (var car : owner.runtimeCarriages()) {
            if (runtime.put(car.carriageId(), car) != null) throw new IllegalArgumentException("Repeated runtime carriage");
            for (var endpoint : car.endpoints()) {
                if (endpointOwners.put(endpoint.id(), car.carriageId()) != null)
                    throw new IllegalArgumentException("Repeated coupling endpoint " + endpoint.id());
            }
        }
        if ((!runtime.isEmpty() || owner.explicitConnections()) && !runtime.keySet().equals(expected))
            throw new IllegalArgumentException("Runtime and managed carriage IDs disagree");

        Comparator<UUID> frontFirst = Comparator.comparingDouble((UUID id) -> runtime.get(id).distance()).reversed();
        List<LegacyFormation> parts = new ArrayList<>();
        if (!owner.explicitConnections()) {
            for (var source : sources) {
                List<UUID> cars = new ArrayList<>(source);
                if (!runtime.isEmpty()) cars.sort(frontFirst);
                else if (!owner.nativeWheels()) java.util.Collections.reverse(cars);
                parts.add(new LegacyFormation(List.copyOf(cars), List.of(), false));
            }
            return parts;
        }

        Map<UUID, List<UUID>> adjacent = new HashMap<>();
        Set<UUID> used = new HashSet<>();
        for (var link : owner.connections()) {
            UUID a = endpointOwners.get(link.first());
            UUID b = endpointOwners.get(link.second());
            if (a == null || b == null || a.equals(b) || !used.add(link.first()) || !used.add(link.second()))
                throw new IllegalArgumentException("Invalid saved coupling " + link);
            adjacent.computeIfAbsent(a, k -> new ArrayList<>()).add(b);
            adjacent.computeIfAbsent(b, k -> new ArrayList<>()).add(a);
        }
        Set<UUID> visited = new HashSet<>();
        for (UUID first : runtime.keySet()) {
            if (!visited.add(first)) continue;
            List<UUID> cars = new ArrayList<>();
            cars.add(first);
            for (int i = 0; i < cars.size(); i++) {
                for (UUID next : adjacent.getOrDefault(cars.get(i), List.of()))
                    if (visited.add(next)) cars.add(next);
            }
            cars.sort(frontFirst);
            Set<UUID> members = Set.copyOf(cars);
            List<CouplingConnection> links = owner.connections().stream()
                    .filter(c -> members.contains(endpointOwners.get(c.first()))).toList();
            if (links.size() != cars.size() - 1) throw new IllegalArgumentException("Cyclic consist");
            for (int i = 1; i < cars.size(); i++) {
                if (!adjacent.get(cars.get(i)).contains(cars.get(i - 1)))
                    throw new IllegalArgumentException("Saved couplings disagree with carriage order");
            }
            parts.add(new LegacyFormation(List.copyOf(cars), links, true));
        }
        return parts;
    }

    static List<CouplingEndpoint> restoreEndpoints(RuntimeCarriageEntry runtime, int shiftX, int shiftZ,
                                                    List<CouplingEndpoint> detected) {
        if (runtime == null || runtime.endpoints().isEmpty()) return detected;
        var result = new ArrayList<CouplingEndpoint>();
        var remaining = new ArrayList<>(detected);
        for (var saved : runtime.endpoints()) {
            var center = saved.blockCenter().plus(new willow.train.hexie.base.math.Point3(shiftX, 0, shiftZ));
            var match = remaining.stream().filter(e -> e.blockCenter().equals(center)).findFirst().orElse(null);
            if (match != null) remaining.remove(match);
            var adapter = saved.adapter() != null || match == null ? saved.adapter() : match.adapter();
            result.add(new CouplingEndpoint(saved.id(), center, saved.facing(), saved.axis(), saved.start(),
                    saved.complete(), saved.kind(), saved.maxExtension(), saved.model(), adapter,
                    match == null ? null : match.visual()));
        }
        // An old runtime may predate support for a block that now has a coupler definition.
        result.addAll(remaining);
        return List.copyOf(result);
    }
}
