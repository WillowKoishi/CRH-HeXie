package willow.train.hexie.running.dynamics;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.running.runtime.VehicleRuntime;
import willow.train.hexie.track.engine.RegionPatch;

/** Complete pure-Java input snapshot supplied to a {@link DynamicsSolver} for one simulation tick. */
public record DynamicsInput(UUID trainId,
                            long tickIndex,
                            double dtSeconds,
                            VehicleRuntime runtime,
                            Map<UUID, TrainCommand> commandsByCarriage,
                            Set<UUID> heldCarriages,
                            Set<UUID> pausedCarriages,
                            DerailState currentDerailState,
                            RouteBinding routeBinding,
                            List<RegionPatch> recentTrackPatches,
                            List<TrainCollisionHull> otherTrains,
                            boolean doorsReadyOverride,
                            boolean disconnectedTrack) {
    public DynamicsInput {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(runtime, "runtime");
        commandsByCarriage = Map.copyOf(commandsByCarriage);
        heldCarriages = Set.copyOf(heldCarriages);
        pausedCarriages = Set.copyOf(pausedCarriages);
        Objects.requireNonNull(currentDerailState, "currentDerailState");
        recentTrackPatches = List.copyOf(recentTrackPatches);
        otherTrains = List.copyOf(otherTrains);
        if (!Double.isFinite(dtSeconds) || dtSeconds <= 0 || dtSeconds > 60) {
            throw new IllegalArgumentException("dtSeconds must be in (0, 60]");
        }
    }

    public DynamicsInput(UUID trainId, long tickIndex, double dtSeconds, VehicleRuntime runtime,
                         Map<UUID, TrainCommand> commandsByCarriage, Set<UUID> heldCarriages,
                         Set<UUID> pausedCarriages, DerailState currentDerailState, RouteBinding routeBinding,
                         List<RegionPatch> recentTrackPatches, List<TrainCollisionHull> otherTrains,
                         boolean doorsReadyOverride) {
        this(trainId, tickIndex, dtSeconds, runtime, commandsByCarriage, heldCarriages, pausedCarriages,
                currentDerailState, routeBinding, recentTrackPatches, otherTrains, doorsReadyOverride, false);
    }

    public DynamicsInput(UUID trainId, long tickIndex, double dtSeconds, VehicleRuntime runtime,
                         Map<UUID, TrainCommand> commandsByCarriage, DerailState currentDerailState,
                         RouteBinding routeBinding) {
        this(trainId, tickIndex, dtSeconds, runtime, commandsByCarriage, Set.of(), Set.of(),
                currentDerailState, routeBinding, List.of(), List.of(), false);
    }
}
