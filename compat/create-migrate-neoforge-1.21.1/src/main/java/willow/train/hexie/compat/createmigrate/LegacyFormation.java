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
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingRules;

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

        // Runtime.Carriages is insertion order (including when two runtimes have been merged).
        // Connections name the actual pairs. A route-facing SOUTH hook is the rear of the leading car.
        Map<UUID, List<UUID>> adjacent = new LinkedHashMap<>();
        Map<UUID, CouplingFacing> facing = new HashMap<>();
        Map<UUID, CouplingFacing> joinedSide = new HashMap<>();
        for (var car : runtime.values()) {
            adjacent.put(car.carriageId(), new ArrayList<>(2));
            for (var hook : car.endpoints()) facing.put(hook.id(), hook.facing());
        }
        Set<UUID> used = new HashSet<>();
        for (var link : owner.connections()) {
            UUID a = endpointOwners.get(link.first());
            UUID b = endpointOwners.get(link.second());
            if (a == null || b == null || a.equals(b) || !used.add(link.first()) || !used.add(link.second()))
                throw new IllegalArgumentException("Invalid saved coupling " + link);
            adjacent.get(a).add(b);
            adjacent.get(b).add(a);
            joinedSide.put(a, facing.get(link.first()));
            joinedSide.put(b, facing.get(link.second()));
        }
        Set<UUID> visited = new HashSet<>();
        for (UUID end : adjacent.keySet()) {
            if (adjacent.get(end).size() > 2) throw new IllegalArgumentException("Branched legacy consist " + end);
            if (adjacent.get(end).size() > 1 || visited.contains(end)) continue;
            List<UUID> cars = new ArrayList<>();
            UUID next = end;
            while (next != null && visited.add(next)) {
                cars.add(next);
                next = adjacent.get(next).stream().filter(id -> !visited.contains(id)).findFirst().orElse(null);
            }
            if (joinedSide.get(end) == CouplingFacing.NORTH)
                java.util.Collections.reverse(cars);
            Set<UUID> members = Set.copyOf(cars);
            List<CouplingConnection> links = owner.connections().stream()
                    .filter(link -> members.contains(endpointOwners.get(link.first()))).toList();
            parts.add(new LegacyFormation(List.copyOf(cars), links, true));
        }
        if (visited.size() != runtime.size())
            throw new IllegalArgumentException("Legacy coupling graph is not a linear consist");
        return parts;
    }

    List<CouplingConnection> resolveConnections(Map<UUID, CarriageDefinition> definitions, List<Boolean> reversed) {
        if (explicit) return connections;
        List<CouplingConnection> inferred = new ArrayList<>();
        Set<UUID> used = new HashSet<>();
        for (int i = 1; i < cars.size(); i++) {
            var front = definitions.get(cars.get(i - 1));
            var rear = definitions.get(cars.get(i));
            var pair = CouplingRules.selectConnection(front.baseCouplings(), reversed.get(i - 1),
                    rear.baseCouplings(), reversed.get(i),
                    (left, right) -> !used.contains(left.id()) && !used.contains(right.id())).orElseThrow();
            inferred.add(pair);
            used.add(pair.first());
            used.add(pair.second());
        }
        return inferred;
    }

    static List<CouplingEndpoint> restoreEndpoints(RuntimeCarriageEntry runtime, LegacyCarriageFrame frame,
                                                    List<CouplingEndpoint> detected) {
        if (runtime == null) return detected;
        var result = new ArrayList<CouplingEndpoint>(runtime.endpoints().size());
        for (var saved : runtime.endpoints()) {
            result.add(new CouplingEndpoint(saved.id(), frame.canonical(saved.blockCenter()),
                    frame.reversed() ? saved.facing().opposite() : saved.facing(), saved.axis(), saved.start(),
                    saved.complete(), saved.kind(), saved.maxExtension(), saved.model(), saved.adapter(), saved.visual()));
        }
        return List.copyOf(result);
    }
}
