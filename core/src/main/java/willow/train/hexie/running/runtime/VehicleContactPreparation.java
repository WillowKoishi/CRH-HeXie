package willow.train.hexie.running.runtime;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.running.dynamics.RouteBinding;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BogeyPosition;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.EndpointPose;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.graph.TrackNetwork;

/**
 * Pure-Java broad-phase approaching-coupler detector faithfully ported from
 * {@code willow.train.hexie.compat.create.assembly.VehicleContactPreparation}.
 *
 * <p><b>Broad phase only.</b> Sharing a route domain or identifying a {@link ContactCandidate}
 * neither attracts a carriage nor engages its coupler; actual controls, coupling availability,
 * and endpoint coincidence remain runtime decisions.
 */
public final class VehicleContactPreparation {
    public static final double TICK_SECONDS = 1.0 / 20.0;
    public static final double NEARBY_MARGIN = 1.0;

    static final double MIN_TRAVEL_EPSILON = 1e-10;
    static final double MIN_CLOSING_EPSILON = 1e-8;
    static final double GAP_BACKSIDE_TOLERANCE = -1e-5;

    /** One simulated route domain participating in broad-phase contact preparation. */
    public record Domain(
            UUID trainId,
            String dimensionId,
            VehicleRuntime runtime,
            RouteBinding routeBinding,
            Predicate<UUID> derailedCarriages
    ) {
        public Domain(UUID trainId, String dimensionId, VehicleRuntime runtime,
                      RouteBinding routeBinding, boolean derailed) {
            this(trainId, dimensionId, runtime, routeBinding, ignored -> derailed);
        }

        public Domain {
            Objects.requireNonNull(trainId, "trainId");
            if (dimensionId == null || dimensionId.isBlank()) {
                throw new IllegalArgumentException("dimensionId must be non-blank");
            }
            dimensionId = dimensionId.trim();
            Objects.requireNonNull(runtime, "runtime");
            Objects.requireNonNull(derailedCarriages, "derailedCarriages");
        }

        public boolean isDerailed(UUID carriageId) {
            return derailedCarriages.test(carriageId);
        }
    }

    /** Broad-phase kinematic snapshot of one free, available, rigid coupling endpoint. */
    public record EndpointSample(
            UUID trainId,
            UUID carriageId,
            UUID endpointId,
            String model,
            TrackGeometry.Vector position,
            TrackGeometry.Vector facing,
            TrackGeometry.Vector velocity,
            double travel,
            double velocityChange
    ) {
        public EndpointSample {
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(endpointId, "endpointId");
            Objects.requireNonNull(model, "model");
            Objects.requireNonNull(position, "position");
            Objects.requireNonNull(facing, "facing");
            Objects.requireNonNull(velocity, "velocity");
            if (!Double.isFinite(travel) || travel < 0.0) {
                throw new IllegalArgumentException("travel must be finite and non-negative");
            }
            if (!Double.isFinite(velocityChange) || velocityChange < 0.0) {
                throw new IllegalArgumentException("velocityChange must be finite and non-negative");
            }
        }
    }

    /**
     * One broad-phase candidate contact pair plus the transitive set of carriage UUIDs in all
     * approaching consists connected via candidate contacts in the same tick.
     */
    public record ContactCandidate(
            EndpointSample first,
            EndpointSample second,
            Set<UUID> contactMembers
    ) {
        public ContactCandidate {
            Objects.requireNonNull(first, "first");
            Objects.requireNonNull(second, "second");
            contactMembers = Set.copyOf(Objects.requireNonNull(contactMembers, "contactMembers"));
        }
    }

    /** Callback receiving each broad-phase contact candidate across distinct live consists. */
    @FunctionalInterface
    public interface ContactHandler {
        void prepareContact(ContactCandidate candidate);
    }

    private VehicleContactPreparation() {}

    static BogeyPosition travelReference(VehicleRuntime runtime, CarriageDefinition carriage) {
        var placement = runtime.placement();
        BogeyDefinition ref = placement.railReference(carriage);
        // With no rail contact, the seat supplies this car's direction of travel.
        return placement.bogeyPositions().get((ref != null ? ref : carriage.referenceBogey()).id());
    }

    /** Runs broad-phase contact detection across all active consists in {@code world} at 20 Hz. */
    public static List<ContactCandidate> detect(TrainSimulationWorld world) {
        return detect(world, TICK_SECONDS);
    }

    /** Runs broad-phase contact detection across all active consists in {@code world}. */
    public static List<ContactCandidate> detect(TrainSimulationWorld world, double tickSeconds) {
        Objects.requireNonNull(world, "world");
        List<Domain> domains = collectWorldDomains(world);
        return detect(domains, tickSeconds);
    }

    /** Runs broad-phase contact detection across explicit {@code domains} at 20 Hz. */
    public static List<ContactCandidate> detect(Collection<Domain> domains) {
        return detect(domains, TICK_SECONDS);
    }

    /**
     * Runs broad-phase approaching-coupler detection across {@code domains} without mutating any
     * runtime, attracting any carriage, or engaging any coupler.
     */
    public static List<ContactCandidate> detect(Collection<Domain> domains, double tickSeconds) {
        Objects.requireNonNull(domains, "domains");
        if (!Double.isFinite(tickSeconds) || tickSeconds <= 0.0) {
            throw new IllegalArgumentException("tickSeconds must be finite and positive: " + tickSeconds);
        }

        Map<UUID, Domain> owners = new LinkedHashMap<>();
        Set<Domain> uniqueDomains = new LinkedHashSet<>();
        Set<VehicleRuntime> seenRuntimes = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Domain domain : domains) {
            if (domain == null || !seenRuntimes.add(domain.runtime())) continue;
            uniqueDomains.add(domain);
            for (CarriageDefinition def : domain.runtime().definitions()) {
                owners.put(def.id(), domain);
            }
        }
        if (uniqueDomains.isEmpty()) {
            return List.of();
        }

        List<End> endpoints = new ArrayList<>();
        for (Domain domain : uniqueDomains) {
            collect(domain, tickSeconds, endpoints);
        }
        if (endpoints.stream().noneMatch(e -> e.sample.travel() > MIN_TRAVEL_EPSILON)) {
            return List.of();
        }

        List<Pair> pairs = new ArrayList<>();
        Map<UUID, Set<UUID>> components = new HashMap<>();
        for (int i = 0; i < endpoints.size(); i++) {
            for (int j = i + 1; j < endpoints.size(); j++) {
                End first = endpoints.get(i);
                End second = endpoints.get(j);
                Domain a = owners.get(first.sample.carriageId());
                Domain b = owners.get(second.sample.carriageId());
                if (a == null || b == null
                        || !a.dimensionId().equals(b.dimensionId())
                        || !sameNetwork(a.routeBinding(), b.routeBinding())
                        || !nearby(first, second)) {
                    continue;
                }
                if (a.runtime() == b.runtime()
                        && a.runtime().connected(first.sample.carriageId(), second.sample.carriageId())) {
                    continue;
                }
                pairs.add(new Pair(first, second));
                Set<UUID> members = new HashSet<>(consistMembers(a.runtime(), first.sample.carriageId()));
                members.addAll(consistMembers(b.runtime(), second.sample.carriageId()));
                for (UUID id : List.copyOf(members)) {
                    members.addAll(components.getOrDefault(id, Set.of()));
                }
                for (UUID id : members) {
                    components.put(id, members);
                }
            }
        }
        if (pairs.isEmpty()) {
            return List.of();
        }

        List<ContactCandidate> result = new ArrayList<>(pairs.size());
        for (Pair pair : pairs) {
            Set<UUID> group = components.getOrDefault(pair.first.sample.carriageId(), Set.of());
            result.add(new ContactCandidate(pair.first.sample, pair.second.sample, group));
        }
        return List.copyOf(result);
    }

    /**
     * Runs broad-phase detection at 20 Hz and dispatches each distinct-consist candidate pair to
     * {@code handler}, ignoring {@link IllegalArgumentException} and {@link IllegalStateException}
     * from incompatible or crossing routes (verbatim {@code VehicleContactPreparation.prepare}).
     */
    public static int prepare(TrainSimulationWorld world, ContactHandler handler) {
        return prepare(world, TICK_SECONDS, handler);
    }

    /**
     * Runs broad-phase detection and dispatches each distinct-consist candidate pair to
     * {@code handler}, refreshing live carriage ownership after each accepted preparation.
     */
    public static int prepare(TrainSimulationWorld world, double tickSeconds, ContactHandler handler) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(handler, "handler");
        List<ContactCandidate> candidates = detect(world, tickSeconds);
        if (candidates.isEmpty()) {
            return 0;
        }
        Map<UUID, UUID> ownerTrainByCarriage = currentOwners(world);
        int prepared = 0;
        for (ContactCandidate candidate : candidates) {
            UUID trainA = ownerTrainByCarriage.get(candidate.first().carriageId());
            UUID trainB = ownerTrainByCarriage.get(candidate.second().carriageId());
            if (trainA == null || trainB == null || trainA.equals(trainB)) {
                continue;
            }
            try {
                handler.prepareContact(candidate);
                prepared++;
                ownerTrainByCarriage = currentOwners(world);
            } catch (IllegalArgumentException | IllegalStateException invalidRoute) {
                // Nearby or crossing tracks need not share one common directed route.
            }
        }
        return prepared;
    }

    /** True when two route bindings belong to the same dimension and track network. */
    public static boolean sameNetwork(RouteBinding first, RouteBinding second) {
        if (first == null && second == null) return true;
        if (first == null || second == null) return false;
        if (!first.dimensionId().equals(second.dimensionId())) return false;
        TrackNetwork netA = first.network();
        TrackNetwork netB = second.network();
        if (netA == null && netB == null) return true;
        if (netA == null || netB == null) return false;
        return netA == netB
                || (netA.dimension().equals(netB.dimension()) && netA.networkId() == netB.networkId());
    }

    /**
     * Verbatim broad-phase proximity and closing-velocity test from original
     * {@code VehicleContactPreparation.nearby(End, End)}.
     */
    public static boolean nearby(EndpointSample a, EndpointSample b) {
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        if (!a.model().equals(b.model()) || a.facing().dot(b.facing()) >= 0.0) {
            return false;
        }
        TrackGeometry.Vector gap = b.position().subtract(a.position());
        TrackGeometry.Vector closing = a.velocity().subtract(b.velocity());
        // This is only a broad phase: a parked powered car can start and cross a tiny gap
        // in this very tick. Actual controls and endpoint coincidence remain runtime decisions.
        if (closing.dot(a.facing()) + a.velocityChange() + b.velocityChange() <= MIN_CLOSING_EPSILON
                || gap.dot(a.facing()) < GAP_BACKSIDE_TOLERANCE) {
            return false;
        }
        double reach = a.travel() + b.travel() + NEARBY_MARGIN;
        return gap.dot(gap) <= reach * reach;
    }

    private static boolean nearby(End a, End b) {
        return CouplingRules.compatible(a.endpoint, b.endpoint) && nearby(a.sample, b.sample);
    }

    private static void collect(Domain domain, double tickSeconds, List<End> result) {
        VehicleRuntime runtime = domain.runtime();
        List<CarriageDefinition> definitions = runtime.definitions();
        if (definitions.isEmpty()) return;

        Set<UUID> occupied = new HashSet<>();
        Set<UUID> manualConsists = new HashSet<>();
        Map<UUID, UUID> endpointOwners = new HashMap<>();
        for (CarriageDefinition carriage : definitions) {
            for (CouplingEndpoint endpoint : carriage.couplings()) {
                endpointOwners.put(endpoint.id(), carriage.id());
            }
        }
        for (VehicleRuntime.CouplingState state : runtime.couplingStates()) {
            occupied.add(state.first());
            occupied.add(state.second());
            if (!state.connected()) {
                UUID firstOwner = endpointOwners.get(state.first());
                UUID secondOwner = endpointOwners.get(state.second());
                if (firstOwner != null) manualConsists.addAll(consistMembers(runtime, firstOwner));
                if (secondOwner != null) manualConsists.addAll(consistMembers(runtime, secondOwner));
            }
        }

        double accelerationBound = 0.0;
        for (CarriageDefinition carriage : definitions) {
            for (BogeyDefinition bogey : carriage.bogeys()) {
                double loadKg = bogey.parameters().loadKg();
                if (loadKg > 0.0) {
                    accelerationBound = Math.max(accelerationBound, bogey.parameters().tractionForceN() / loadKg);
                }
            }
        }
        double velocityChange = accelerationBound * tickSeconds;

        for (CarriageDefinition carriage : definitions) {
            UUID carriageId = carriage.id();
            if (domain.isDerailed(carriageId) || manualConsists.contains(carriageId)) continue;
            BodyPose body = runtime.placement().bodyPoses().get(carriageId);
            if (body == null) continue;
            BogeyPosition reference = travelReference(runtime, carriage);
            if (reference == null) continue;

            double speed = runtime.speed(carriageId);
            TrackGeometry.Vector velocity = reference.track().tangent().scale(speed);
            double travel = (Math.abs(speed) + velocityChange) * tickSeconds;

            for (CouplingEndpoint endpoint : carriage.couplings()) {
                if (occupied.contains(endpoint.id())
                        || endpoint.kind() != CouplingKind.RIGID
                        || !runtime.couplingAvailable(endpoint)) {
                    continue;
                }
                EndpointPose epPose = runtime.placement().endpointPoses().get(endpoint.id());
                if (epPose == null) continue;
                TrackGeometry.Vector facing = body.rotate(endpoint.rotated(new Point3(0.0, 0.0, -1.0)));
                EndpointSample sample = new EndpointSample(
                        domain.trainId(),
                        carriageId,
                        endpoint.id(),
                        endpoint.effectiveModel(),
                        epPose.complete(),
                        facing,
                        velocity,
                        travel,
                        velocityChange);
                result.add(new End(endpoint, sample));
            }
        }
    }

    private static List<Domain> collectWorldDomains(TrainSimulationWorld world) {
        List<Domain> domains = new ArrayList<>();
        for (ConsistTopology topology : world.consists().allConsists()) {
            TrainSimulationWorld.ConsistState state = world.runtimeState(topology.trainId()).orElse(null);
            if (state == null) continue;
            boolean derailed = topology.derailState().isDerailed();
            domains.add(new Domain(
                    topology.trainId(),
                    state.dimensionId(),
                    state.runtime(),
                    state.routeBinding(),
                    cid -> derailed || topology.derailState().derailedCarriages().containsKey(cid)));
        }
        return domains;
    }

    private static Map<UUID, UUID> currentOwners(TrainSimulationWorld world) {
        Map<UUID, UUID> owners = new LinkedHashMap<>();
        for (ConsistTopology topology : world.consists().allConsists()) {
            if (world.runtimeState(topology.trainId()).isEmpty()) continue;
            for (UUID cid : topology.orderedCarriages()) {
                owners.put(cid, topology.trainId());
            }
        }
        return owners;
    }

    private static List<UUID> consistMembers(VehicleRuntime runtime, UUID carriageId) {
        VehicleRuntime.Group group = runtime.group(carriageId);
        List<UUID> ids = new ArrayList<>(group.cars().size());
        for (VehicleRuntime.Car car : group.cars()) {
            ids.add(car.definition.id());
        }
        return ids;
    }

    private record End(CouplingEndpoint endpoint, EndpointSample sample) {}
    private record Pair(End first, End second) {}
}
