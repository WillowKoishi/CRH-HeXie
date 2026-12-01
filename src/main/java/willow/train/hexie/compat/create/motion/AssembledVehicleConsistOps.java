package willow.train.hexie.compat.create.motion;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.entity.Entity;
import willow.train.hexie.bridge.vehicle.VehicleRuntimeView;
import willow.train.hexie.compat.create.signal.CreateRouteBinding;

/**
 * Atomic consist-level structural operations (reordering and 180-degree carriage flipping)
 * on a live Snapshot train domain.
 */
public final class AssembledVehicleConsistOps {
    private final AssembledVehicleMotion vehicleMotion;

    public AssembledVehicleConsistOps(AssembledVehicleMotion vehicleMotion) {
        this.vehicleMotion = vehicleMotion;
    }

    public void rearrangeConsist(List<UUID> orderedHighToLow, Set<UUID> flippedCarriages) {
        Objects.requireNonNull(orderedHighToLow, "orderedHighToLow");
        Objects.requireNonNull(flippedCarriages, "flippedCarriages");
        if (orderedHighToLow.isEmpty()) {
            throw new IllegalArgumentException("INVALID_CONSIST:empty");
        }
        if (!vehicleMotion.route.isValid()) {
            throw new IllegalStateException("ROUTE_INVALID");
        }
        for (UUID id : orderedHighToLow) {
            if (!vehicleMotion.owns(id)) {
                throw new IllegalArgumentException("INVALID_CONSIST:unknown");
            }
            if (vehicleMotion.isDerailed(id)) {
                throw new IllegalStateException("TRAIN_DERAILED");
            }
            if (!(vehicleMotion.level.getEntity(id) instanceof SnapshotCarriageEntity carrier)
                    || carrier.isRemoved() || carrier.getContraption() == null) {
                throw new IllegalStateException("CARRIAGE_UNLOADED");
            }
        }
        vehicleMotion.requireNoApproach(Set.copyOf(orderedHighToLow));

        VehicleRuntimeView nextRuntime = solveWithOptionalRouteExtend(orderedHighToLow, flippedCarriages);

        VehicleRuntimeView previousRuntime = vehicleMotion.runtime;
        Map<UUID, AssembledVehicleMotion.Source> previousSources = new HashMap<>(vehicleMotion.sources);
        try {
            vehicleMotion.runtime = nextRuntime;
            vehicleMotion.runtime.couplingAvailability(vehicleMotion::couplerAvailable);
            for (UUID id : flippedCarriages) {
                AssembledVehicleMotion.Source old = vehicleMotion.sources.get(id);
                if (old != null) {
                    vehicleMotion.sources.put(id, new AssembledVehicleMotion.Source(
                            old.assembly(), old.forward().getOpposite(), old.modelForward()));
                }
            }
            vehicleMotion.applyCouplingControlResets();
            if (vehicleMotion.compatibility != null) {
                vehicleMotion.compatibility.rebuild();
            }
        } catch (RuntimeException failure) {
            vehicleMotion.runtime = previousRuntime;
            vehicleMotion.runtime.couplingAvailability(vehicleMotion::couplerAvailable);
            vehicleMotion.sources.clear();
            vehicleMotion.sources.putAll(previousSources);
            try {
                if (vehicleMotion.compatibility != null) {
                    vehicleMotion.compatibility.rebuild();
                }
            } catch (RuntimeException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw failure;
        }

        vehicleMotion.lastMotionFailure = null;
        vehicleMotion.clearBoardingHistory();
        UUID leader = vehicleMotion.carriages[0];
        for (UUID id : orderedHighToLow) {
            if (!(vehicleMotion.level.getEntity(id) instanceof SnapshotCarriageEntity carrier) || carrier.isRemoved()) {
                continue;
            }
            carrier.setMotionOwner(leader, vehicleMotion.forward(id));
            vehicleMotion.applyCurrent(carrier);
            carrier.xo = carrier.getX();
            carrier.yo = carrier.getY();
            carrier.zo = carrier.getZ();
            carrier.prevYaw = carrier.yaw;
            carrier.prevPitch = carrier.pitch;
            carrier.prevRoll = carrier.roll;
            for (Entity passenger : carrier.getPassengers()) {
                carrier.positionRider(passenger);
            }
            carrier.sync.requestPoseSnap();
            carrier.syncCarriage();
        }
    }

    private VehicleRuntimeView solveWithOptionalRouteExtend(List<UUID> orderedHighToLow, Set<UUID> flippedCarriages) {
        try {
            return vehicleMotion.runtime.rearrangeConsist(orderedHighToLow, flippedCarriages);
        } catch (IllegalStateException ex) {
            if (!"OUT_OF_ROUTE".equals(ex.getMessage())) {
                throw ex;
            }
            // Attempt a safe straight continuation extension on both ends once before rejecting.
            CreateRouteBinding.RouteChoice unambiguous = (graph, preview, extendingForward, candidates) ->
                    candidates.size() == 1 ? candidates.getFirst() : null;
            boolean extended = false;
            try {
                extended |= vehicleMotion.extendRoute(true, unambiguous);
                extended |= vehicleMotion.extendRoute(false, unambiguous);
            } catch (RuntimeException ignored) {
                // Keep existing route if extension fails.
            }
            if (!extended) {
                throw ex;
            }
            return vehicleMotion.runtime.rearrangeConsist(orderedHighToLow, flippedCarriages);
        }
    }
}
