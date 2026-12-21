package willow.train.hexie.running.runtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.running.runtime.VehicleRuntime.Car;
import willow.train.hexie.running.runtime.VehicleRuntime.Group;

/** Connected carriages and occupied endpoints for one route topology. */
final class ConsistIndex {
    private final long revision;
    private final int connectionCount;
    private final Map<UUID, UUID> partners;
    private final Map<UUID, Group> byCar;
    final List<Group> groups;

    ConsistIndex(VehicleRuntime runtime, List<CouplingConnection> connections, boolean validate) {
        revision = runtime.consistRevision;
        connectionCount = connections.size();
        byCar = new HashMap<>(runtime.cars.size() * 2);
        partners = new HashMap<>(connectionCount * 3);
        List<Group> ordered = new ArrayList<>();
        if (connections.isEmpty()) {
            for (var car : runtime.cars.values()) add(ordered, List.of(car));
        } else {
            var components = new HashMap<UUID, Component>(runtime.cars.size() * 2);
            for (var link : connections) {
                var a = components.computeIfAbsent(runtime.owner(link.first()), ignored -> new Component()).root();
                var b = components.computeIfAbsent(runtime.owner(link.second()), ignored -> new Component()).root();
                if (validate) {
                    VehicleRuntimeCouplings.validatePair(runtime.endpoint(link.first()), runtime.endpoint(link.second()),
                            a == b, partners.containsKey(link.first()) || partners.containsKey(link.second()));
                }
                a.join(b);
                partners.put(link.first(), link.second());
                partners.put(link.second(), link.first());
            }
            // Pins and the contact solver depend on original installation order, regardless of link order.
            var members = new LinkedHashMap<Component, List<Car>>();
            runtime.cars.forEach((id, car) -> {
                Component node = components.get(id);
                Component root = node == null ? new Component() : node.root();
                members.computeIfAbsent(root, ignored -> new ArrayList<>()).add(car);
            });
            for (var cars : members.values()) add(ordered, List.copyOf(cars));
        }
        groups = List.copyOf(ordered);
    }

    private void add(List<Group> ordered, List<Car> cars) {
        var group = new Group(cars);
        ordered.add(group);
        for (var car : cars) byCar.put(car.definition.id(), group);
    }

    boolean current(VehicleRuntime runtime) {
        // Temporary links can change during a solve before the new revision is committed.
        return revision == runtime.consistRevision && connectionCount == runtime.connections.size()
                && byCar.size() == runtime.cars.size();
    }

    Group group(UUID id) {
        Group group = byCar.get(id);
        if (group == null) throw new IllegalArgumentException("Unknown carriage " + id);
        return group;
    }

    UUID partner(UUID endpoint) {
        return partners.get(endpoint);
    }

    private static final class Component {
        private Component parent = this;
        private int size = 1;

        Component root() {
            Component node = this;
            while (node != node.parent) {
                node.parent = node.parent.parent;
                node = node.parent;
            }
            return node;
        }

        void join(Component other) {
            if (this == other) return;
            if (size >= other.size) {
                other.parent = this;
                size += other.size;
            } else {
                parent = other;
                other.size += size;
            }
        }
    }
}
