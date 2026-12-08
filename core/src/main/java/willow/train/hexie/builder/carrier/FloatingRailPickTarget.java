package willow.train.hexie.builder.carrier;

import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import willow.train.hexie.base.picking.PickableTarget;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.track.graph.TrackNetwork;

/**
 * Z0 {@link PickableTarget} ({@link Category#TRACK_PLACEMENT}) exposing {@link DeployAndPickupService}'s
 * 4.5-meter floating-rail Z1 {@link TrackNetwork} raycast through Z0's unified picking hub.
 */
public final class FloatingRailPickTarget implements PickableTarget {
    private static final UUID TRACK_TARGET_ID = UUID.nameUUIDFromBytes("hexie:floating_rail".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    private final Function<String, TrackNetwork> networkByDimension;
    private final Function<String, Collection<Long>> candidateEdgesByDimension;

    public FloatingRailPickTarget(Supplier<TrackNetwork> networkSupplier,
                                  Supplier<Collection<Long>> candidateEdgesSupplier) {
        Objects.requireNonNull(networkSupplier, "networkSupplier");
        Objects.requireNonNull(candidateEdgesSupplier, "candidateEdgesSupplier");
        this.networkByDimension = dim -> networkSupplier.get();
        this.candidateEdgesByDimension = dim -> candidateEdgesSupplier.get();
    }

    public FloatingRailPickTarget(Function<String, TrackNetwork> networkByDimension,
                                  Function<String, Collection<Long>> candidateEdgesByDimension) {
        this.networkByDimension = Objects.requireNonNull(networkByDimension, "networkByDimension");
        this.candidateEdgesByDimension = Objects.requireNonNull(candidateEdgesByDimension, "candidateEdgesByDimension");
    }

    @Override
    public Category category() {
        return Category.TRACK_PLACEMENT;
    }

    @Override
    public Optional<Hit> raycast(Query query, double maxDistance) {
        String dim = query.dimensionId();
        TrackNetwork network = networkByDimension.apply(dim);
        if (network == null) return Optional.empty();
        Collection<Long> edges = candidateEdgesByDimension.apply(dim);
        if (edges == null || edges.isEmpty()) return Optional.empty();

        Optional<DeployAndPickupService.RailHit> hitOpt =
                DeployAndPickupService.raycastFloatingRail(network, query.eye(), query.unitDirection(), edges);
        if (hitOpt.isEmpty()) return Optional.empty();
        DeployAndPickupService.RailHit hit = hitOpt.get();
        Vec worldPt = new Vec(hit.hitPoint().x(), hit.hitPoint().y(), hit.hitPoint().z());
        double dist = worldPt.subtract(query.eye()).length();
        if (dist > Math.min(maxDistance, DeployAndPickupService.MAX_FLOATING_RAIL_RAYCAST_METERS)) {
            return Optional.empty();
        }
        return Optional.of(new Hit(
                Category.TRACK_PLACEMENT,
                TRACK_TARGET_ID,
                Long.toString(hit.edge().edgeId()),
                dist,
                worldPt,
                false,
                hit));
    }
}
