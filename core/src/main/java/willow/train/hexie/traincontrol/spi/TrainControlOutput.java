package willow.train.hexie.traincontrol.spi;

import java.util.Objects;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.traincontrol.cab.CabDisplayState;
import willow.train.hexie.traincontrol.cab.DmiGuidance;
import willow.train.hexie.traincontrol.cab.DmiSpeedReadings;
import willow.train.hexie.traincontrol.cab.StationStopControl;

/**
 * One equipment tick. The safety profile, the optional driving command and the terminal's
 * readings have different consumers. A warning displayed on a terminal never writes a command.
 */
public record TrainControlOutput(TrainCommand command, CabDisplayState displayState,
                                 DmiGuidance.Resolved guidance, DmiSpeedReadings speedReadings,
                                 StationStopControl.State nextStationStop, boolean emergencyIntervention,
                                 String diagnosticStatus, SafetySpeed safetySpeed, boolean hasCommand) {
    public TrainControlOutput {
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(displayState, "displayState");
        Objects.requireNonNull(nextStationStop, "nextStationStop");
        Objects.requireNonNull(diagnosticStatus, "diagnosticStatus");
    }

    /** Compatibility constructor for systems with CTCS-style readouts. */
    public TrainControlOutput(TrainCommand command, CabDisplayState displayState, DmiGuidance.Resolved guidance,
                              DmiSpeedReadings speedReadings, StationStopControl.State nextStationStop,
                              boolean emergencyIntervention, String diagnosticStatus) {
        this(command, displayState, guidance, speedReadings, nextStationStop,
                emergencyIntervention, diagnosticStatus, null, true);
    }

    public TrainControlOutput(TrainCommand command, CabDisplayState displayState, SafetySpeed safetySpeed,
                              StationStopControl.State nextStationStop, String diagnosticStatus) {
        this(command, displayState, null, null, nextStationStop, false, diagnosticStatus, safetySpeed, true);
    }

    public TrainControlOutput withSafetySpeed(SafetySpeed safety) {
        return new TrainControlOutput(command, displayState, guidance, speedReadings, nextStationStop,
                emergencyIntervention, diagnosticStatus, Objects.requireNonNull(safety), hasCommand);
    }

    public TrainControlOutput withoutCommand() {
        return new TrainControlOutput(TrainCommand.NEUTRAL, displayState, guidance, speedReadings, nextStationStop,
                emergencyIntervention, diagnosticStatus, safetySpeed, false);
    }
}
