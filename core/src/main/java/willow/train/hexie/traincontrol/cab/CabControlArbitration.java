package willow.train.hexie.traincontrol.cab;

import java.util.Objects;
import willow.train.hexie.consist.model.TrainCommand;

/** Aggregates synchronized desks, ordered from oldest to most recently operated. */
public final class CabControlArbitration {
    private CabControlArbitration() {}

    public record Selection(int enabledCount, CabState.Mode mode) {
        public Selection {
            if (enabledCount < 0 || (enabledCount > 0) != (mode != null)) {
                throw new IllegalArgumentException("Invalid enabled cab selection");
            }
        }
        public boolean hasEnabledCab() { return enabledCount > 0; }
        public boolean conflicting() { return false; }
        public boolean backendControlsAvailable() { return enabledCount == 0; }
    }

    public record Command(boolean enabled, TrainCommand control) {
        public Command { Objects.requireNonNull(control); }
    }

    public static Selection select(Iterable<CabState> cabs) {
        Objects.requireNonNull(cabs);
        int enabled = 0;
        CabState.Mode mode = null;
        for (var cab : cabs) {
            Objects.requireNonNull(cab);
            if (!cab.enabled()) continue;
            enabled++;
            mode = cab.drivingMode();
        }
        return new Selection(enabled, mode);
    }

    /** All desks supply brake; the last enabled desk supplies traction. */
    public static TrainCommand aggregate(Iterable<Command> commands) {
        return aggregate(commands, TrainCommand.NEUTRAL);
    }

    public static TrainCommand aggregate(Iterable<Command> commands, TrainCommand backend) {
        Objects.requireNonNull(commands);
        double brake = backend.brake();
        double power = backend.throttle();
        for (var command : commands) {
            Objects.requireNonNull(command);
            brake = Math.max(brake, command.control().brake());
            if (!command.enabled()) continue;
            power = command.control().throttle();
        }
        return new TrainCommand(power, brake);
    }
}
