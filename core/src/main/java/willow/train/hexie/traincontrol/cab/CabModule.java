package willow.train.hexie.traincontrol.cab;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import willow.train.hexie.base.picking.BlockControl;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.consist.model.TrainCommand;

/** Vehicle-owned converted cab state. Occupancy authorizes operations, never continued execution. */
public final class CabModule implements CabTrainInput {
    private CabState state = CabState.NEUTRAL;
    private int keyboardMask;

    public CabState state() { return state; }
    public CabState.Mode mode() { return state.mode(); }
    public void submit(CabState input) { state = Objects.requireNonNull(input); }

    @Override
    public void submit(CabTrainRequest request, double speed) {
        state = accept(state, request, state.handlePositions(), speed);
    }

    public void keyboard(int mask) { SimpleCabControls.requireValidMask(mask); keyboardMask = mask; }
    public int keyboardMask() { return keyboardMask; }
    public CabState.Input effectiveInput(double cabSpeed) { return SimpleCabControls.effectiveInput(state, keyboardMask, cabSpeed); }
    public void releaseApproach() { state = state.withApproach(false); }

    public static CabState synchronize(CabTrainControl desk, CabState previous, CabState source, int relativeDirection) {
        return CabDeskControls.synchronize(desk, previous, source, relativeDirection);
    }

    public static CabState synchronize(CabControlHost host, BlockStateData block, CabState previous, CabState source, int relativeDirection) {
        return CabDeskControls.synchronize(host, block, previous, source, relativeDirection);
    }

    public static CabState normalize(CabTrainControl desk, CabState state) {
        return CabDeskControls.normalize(desk, state);
    }

    public static CabState operateControls(List<? extends BlockControl> declared, CabTrainControl desk,
                                           String id, int value, CabState previous, double speed) {
        return CabDeskControls.operateControls(declared, desk, id, value, previous, speed);
    }

    public static CabState operateControls(CabControlHost host, BlockStateData block, String id, int value, CabState previous, double speed) {
        return CabDeskControls.operateControls(host, block, id, value, previous, speed);
    }

    public static Set<CabTrainControl.Demand> operatedDemands(CabControlHost host, BlockStateData block, String id) {
        return CabDeskControls.operatedDemands(host, block, id);
    }

    static CabState accept(CabState previous, CabTrainRequest request, Map<String, Integer> positions, double speed) {
        return CabDeskControls.accept(previous, request, positions, speed);
    }

    public TrainCommand update(CabState.Mode mode, int direction, double speed,
                               AutomaticTrainControl.Target target, double serviceDeceleration) {
        return update(mode, direction, speed, target, serviceDeceleration, StationStopControl.State.RUNNING);
    }

    public TrainCommand update(CabState.Mode mode, int direction, double speed,
                               AutomaticTrainControl.Target target, double serviceDeceleration,
                               StationStopControl.State stationStop) {
        return CabController.update(mode, state.input().direction(direction), speed, target, serviceDeceleration, stationStop);
    }

    public TrainCommand updateSimple(boolean approachingStation, int direction, double speed,
                                     AutomaticTrainControl.Target target, double serviceDeceleration,
                                     StationStopControl.State stationStop) {
        var mode = approachingStation ? CabState.Mode.AUTOMATIC : CabState.Mode.MANUAL;
        return CabController.update(mode, effectiveInput(speed * direction).direction(direction),
                speed, target, serviceDeceleration, stationStop);
    }

    public TrainCommand convertOutput(CabTrainControl desk, TrainCommand controlled, int direction, double speed) {
        return convertOutput(desk, controlled, direction, speed, true, state.drivingMode() == CabState.Mode.AUTOMATIC || state.approachHeld());
    }

    public TrainCommand convertOutput(CabTrainControl desk, TrainCommand controlled, int direction, double speed,
                                      boolean selected, boolean routeControl) {
        var handles = CabController.manual(effectiveInput(speed * direction).direction(direction));
        var context = new CabTrainControl.OutputContext(state.enabled(), selected, state.simple(), routeControl,
                state.surface(desk), state.request(), direction, speed);
        return desk.output(context, handles, controlled);
    }
}
