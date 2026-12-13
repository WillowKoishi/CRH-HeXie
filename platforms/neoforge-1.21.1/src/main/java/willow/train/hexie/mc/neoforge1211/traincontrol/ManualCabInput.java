package willow.train.hexie.mc.neoforge1211.traincontrol;

import java.util.List;
import java.util.UUID;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.picking.ControlState;
import willow.train.hexie.traincontrol.cab.CabState;
import willow.train.hexie.traincontrol.cab.CabTrainControl;
import willow.train.hexie.traincontrol.cab.CabTrainRequest;
import willow.train.hexie.traincontrol.cab.SimpleCabControls;
import willow.train.hexie.traincontrol.spi.TrainControlInput.DeskInput;

/** A transient keyboard controller. It has no console block, saved handles or timetable. */
public final class ManualCabInput {
    // A disabled physical desk may still be holding the train on its brakes.
    private final CabTrainControl keyboard = new CabTrainControl() {
        @Override public Result operate(BlockControl control, int value, ControlState before, ControlState after,
                                        CabTrainRequest current) {
            return new Result(after, current);
        }

        @Override public double tractionOutput(double signedPower, double consistBrake) {
            return consistBrake > 0 ? 0 : signedPower * throttle;
        }
    };

    private final UUID driver;
    private final int direction;
    private DeskInput desk;
    private double throttle = 1;

    public ManualCabInput(UUID driver, int direction) {
        this.driver = java.util.Objects.requireNonNull(driver);
        this.direction = direction;
        update(0);
    }

    public UUID driver() { return driver; }
    public DeskInput desk() { return desk; }

    public void update(int keys) {
        update(keys, 15);
    }

    public void update(int keys, int signalStrength) {
        throttle = Math.clamp(signalStrength, 0, 15) / 15.0;
        SimpleCabControls.requireValidMask(keys);
        if (desk != null && desk.keyboardMask() == keys) return;
        boolean approach = (keys & SimpleCabControls.APPROACH) != 0;
        desk = new DeskInput(CabState.NEUTRAL.withSimple(true).withApproach(approach),
                keyboard, direction, keys, approach);
    }

    public int travelDirection() {
        int keyDirection = SimpleCabControls.direction(desk.keyboardMask());
        return (keyDirection == 0 ? 1 : keyDirection) * direction;
    }

    int steering() {
        return SimpleCabControls.steering(desk.keyboardMask()) * direction;
    }

    static boolean available(List<DeskInput> desks) {
        return desks.stream().noneMatch(input -> input.state().enabled());
    }
}
