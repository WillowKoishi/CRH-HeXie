package willow.train.hexie.traincontrol.spi;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import willow.train.hexie.consist.model.ConsistReadings;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.traincontrol.cab.CabState;
import willow.train.hexie.traincontrol.cab.CabTrainControl;
import willow.train.hexie.traincontrol.cab.StationStopControl;

/** Complete input snapshot passed to a {@link TrainControlSystem} each tick. */
public record TrainControlInput(UUID trainId,
                                ConsistTopology topology,
                                ConsistReadings readings,
                                List<DeskInput> desks,
                                ExternalDispatchFeed.RouteObservation route,
                                StationStopControl.State stationStop,
                                double dtSeconds) {
    /** One driving desk inside the consist, ordered oldest-operated to most-recently-operated. */
    public record DeskInput(CabState state, CabTrainControl deskControl, int directionRelativeToTrain,
                            int keyboardMask, boolean approachingStation) {
        public DeskInput {
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(deskControl, "deskControl");
            if (Math.abs(directionRelativeToTrain) != 1) {
                throw new IllegalArgumentException("Desk direction must be -1 or +1");
            }
        }
    }

    public TrainControlInput {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(readings, "readings");
        desks = List.copyOf(desks);
        Objects.requireNonNull(route, "route");
        Objects.requireNonNull(stationStop, "stationStop");
        if (!Double.isFinite(dtSeconds) || dtSeconds <= 0) {
            throw new IllegalArgumentException("Invalid dtSeconds");
        }
    }
}
