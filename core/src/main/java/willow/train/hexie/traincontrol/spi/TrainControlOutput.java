package willow.train.hexie.traincontrol.spi;

import java.util.Objects;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.traincontrol.cab.CabDisplayState;
import willow.train.hexie.traincontrol.cab.DmiGuidance;
import willow.train.hexie.traincontrol.cab.DmiSpeedReadings;
import willow.train.hexie.traincontrol.cab.StationStopControl;

/** Output produced by a {@link TrainControlSystem} for one tick: command, DMI readings, and stop state. */
public record TrainControlOutput(TrainCommand command,
                                 CabDisplayState displayState,
                                 DmiGuidance.Resolved guidance,
                                 DmiSpeedReadings speedReadings,
                                 StationStopControl.State nextStationStop,
                                 boolean emergencyIntervention,
                                 String diagnosticStatus) {
    public TrainControlOutput {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(displayState, "displayState");
        Objects.requireNonNull(guidance, "guidance");
        Objects.requireNonNull(speedReadings, "speedReadings");
        Objects.requireNonNull(nextStationStop, "nextStationStop");
        Objects.requireNonNull(diagnosticStatus, "diagnosticStatus");
    }
}
