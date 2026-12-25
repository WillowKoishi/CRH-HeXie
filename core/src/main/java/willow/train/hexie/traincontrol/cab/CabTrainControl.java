package willow.train.hexie.traincontrol.cab;

import java.util.Objects;
import java.util.Set;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.consist.model.TrainCommand;

/** Translates a validated surface gesture and all physical positions into one atomic request for train control. */
@FunctionalInterface
public interface CabTrainControl {
    CabTrainControl NONE = (control, value, before, after, current) -> new Result(after, current);

    default ControlState restore(ControlState saved, CabTrainRequest current) { return saved; }

    default ControlState synchronize(ControlState saved, CabTrainRequest current) {
        return restore(saved, current);
    }

    default boolean synchronizedEnabled(CabTrainRequest current) { return current.enabled(); }

    default int normalizeDirection(CabTrainRequest current) { return current.reverser(); }

    enum Demand { POWER, BRAKE, REVERSER }

    default Set<Demand> operatedDemands(BlockControl control) { return Set.of(); }

    Result operate(BlockControl control, int value, ControlState before, ControlState after, CabTrainRequest current);

    default Result operate(BlockControl control, int value, ControlState before, ControlState after,
                           CabTrainRequest current, double speed) {
        return operate(control, value, before, after, current);
    }

    /** Synchronizes held-state momentary controls from {@link willow.train.hexie.base.picking.ControlInput#held()}. */
    default Result updateHeld(Set<String> heldControls, ControlState currentSurface,
                              CabTrainRequest current, double speed) {
        return new Result(currentSurface, current);
    }

    default TrainCommand output(boolean enabled, TrainCommand handles, TrainCommand controlled) {
        return controlled;
    }

    record OutputContext(boolean enabled, boolean selected, boolean simple, boolean routeControl,
                         ControlState surface, CabTrainRequest request, int direction, double speed) {}

    default TrainCommand output(OutputContext context, TrainCommand handles, TrainCommand controlled) {
        return output(context.enabled(), handles, controlled);
    }

    default double tractionOutput(double signedPower, double consistBrake) {
        return signedPower;
    }

    record Result(ControlState surface, CabTrainRequest request) {
        public Result {
            Objects.requireNonNull(surface);
            Objects.requireNonNull(request);
        }
    }
}
