package willow.train.hexie.traincontrol.ctcs2;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.text.TextSpec;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.traincontrol.cab.AutomaticTrainControl;
import willow.train.hexie.traincontrol.cab.CabControlArbitration;
import willow.train.hexie.traincontrol.cab.CabDisplayState;
import willow.train.hexie.traincontrol.cab.CabModule;
import willow.train.hexie.traincontrol.cab.CabController;
import willow.train.hexie.traincontrol.cab.CabState;
import willow.train.hexie.traincontrol.cab.DmiGuidance;
import willow.train.hexie.traincontrol.cab.DmiSpeedReadings;
import willow.train.hexie.traincontrol.cab.DmiState;
import willow.train.hexie.traincontrol.cab.StationStopControl;
import willow.train.hexie.traincontrol.cab.TrainControl;
import willow.train.hexie.traincontrol.cab.TrainControlLimits;
import willow.train.hexie.traincontrol.cab.TrainDisplayReadings;
import willow.train.hexie.traincontrol.spi.CabTerminalModule;
import willow.train.hexie.traincontrol.spi.TrainControlInput;
import willow.train.hexie.traincontrol.spi.TrainControlOutput;
import willow.train.hexie.traincontrol.spi.TrainControlSystem;

/**
 * Built-in API-5 {@link TrainControlSystem} implementing HeXie's CTCS2-200H
 * (continuous block decoding, Simpson service-braking envelope, 800x600 DMI guidance,
 * multi-cab arbitration, station stop tracking, and advisory/automatic train control).
 */
public final class Ctcs2TrainControlSystem implements TrainControlSystem {
    public static final String ID = "hexie:ctcs2_200h";
    public static final Ctcs2TrainControlSystem INSTANCE = new Ctcs2TrainControlSystem();

    private Ctcs2TrainControlSystem() {}

    @Override public String id() { return ID; }
    @Override public TextSpec displayName() { return TextSpec.translatable("traincontrol.hexie.ctcs2_200h"); }
    @Override public CabTerminalModule terminalModule() { return Ctcs2Panel.INSTANCE; }

    @Override
    public TrainControlOutput tick(TrainControlInput input) {
        Objects.requireNonNull(input, "input");

        boolean unattended = input.desks().isEmpty();
        boolean hasRoute = input.route().navigating() || input.route().waypointTransition();
        // An idle, unstaffed consist has no driving authority. Observing a nearby
        // platform alone must not acquire control from an external driver.
        StationStopControl stopControl = new StationStopControl();
        stopControl.restore(input.stationStop());
        double speed = input.readings().speed();
        if ((!unattended || hasRoute || input.stationStop().waitingForDeparture())
                && input.route().stationObservation() != null) {
            stopControl.observeStop(speed, input.route().stationObservation());
            stopControl.observeDistance(input.route().stationObservation().distanceM());
        }
        stopControl.observeDeparture(input.route().departurePermitted());
        StationStopControl.State nextStop = stopControl.state();

        // Arbitrate active cab desk selection (oldest to most recently operated).
        List<CabState> cabStates = input.desks().stream().map(TrainControlInput.DeskInput::state).toList();
        CabControlArbitration.Selection selection = CabControlArbitration.select(cabStates);
        int lastEnabledIdx = -1;
        for (int i = 0; i < input.desks().size(); i++) {
            if (input.desks().get(i).state().enabled()) lastEnabledIdx = i;
        }
        int activeDir = lastEnabledIdx >= 0 ? input.desks().get(lastEnabledIdx).directionRelativeToTrain()
                : speed < 0 ? -1 : 1;
        int navDir = input.route().navigationDirection();
        int autoDir = Math.abs(navDir) == 1 ? navDir : activeDir;

        var displayRoute = TrainDisplayReadings.Route.observed(input.route(), nextStop);
        var limits = TrainControlLimits.fromCapabilities(input.readings().capabilities());
        var safety = displayRoute.safetySpeed(limits);
        var source = TrainControl.Source.CAB_AUTOMATIC;
        double serviceDecel = TrainControl.serviceDeceleration(input.readings().capabilities(), source);
        var autoTarget = AutomaticTrainControl.fromSupervision(safety, autoDir, input.route().navigating(),
                input.route().waypointTransition(), speed);
        boolean hasCommand = !unattended || hasRoute || nextStop.waitingForDeparture();
        TrainCommand finalCommand;
        if (unattended) {
            finalCommand = hasCommand ? AutomaticTrainControl.update(source, speed, autoTarget, serviceDecel, nextStop)
                    : TrainCommand.NEUTRAL;
        } else {
            finalCommand = deskCommand(input, lastEnabledIdx, autoTarget, serviceDecel, nextStop);
        }
        if (input.topology().derailState().isDerailed() || !input.route().tractionPowerAvailable()) {
            finalCommand = new TrainCommand(0.0, finalCommand.brake());
        }

        int dmiDeskIdx = lastEnabledIdx >= 0 ? lastEnabledIdx : (input.desks().size() - 1);
        DmiState.Mode dmiMode;
        if (unattended && hasCommand) {
            dmiMode = DmiState.Mode.AUTOMATIC;
        } else if (selection.conflicting() || dmiDeskIdx < 0) {
            dmiMode = DmiState.Mode.UNKNOWN;
        } else {
            CabState dmiCab = input.desks().get(dmiDeskIdx).state();
            dmiMode = DmiState.Mode.forDesk(dmiCab.automatic(), dmiCab.simple());
        }
        CabDisplayState display = TrainDisplayReadings.read(input.readings(), dmiMode, displayRoute,
                input.route().trainNumber(), input.route().clockTime(), input.route().kilometerMarker(), safety);
        DmiGuidance.Resolved resolved = DmiGuidance.resolve(display, safety);
        DmiSpeedReadings speedReadings = display.dmi().speedReadings();
        // A desk-only marker must not raise the train's intervention flag.
        var supervised = speedReadings.monitor() == DmiSpeedReadings.Monitor.LIMITED
                ? DmiSpeedReadings.fromSafetySpeed(safety) : speedReadings;
        boolean intervention = supervised.status(display.speedKmh()) == DmiSpeedReadings.Status.INTERVENTION;
        String diagnostic = input.topology().derailState().isDerailed()
                ? "DERAILED:" + input.topology().derailState().reason()
                : displayRoute.ctcs().code().name();

        var output = new TrainControlOutput(finalCommand, display, resolved, speedReadings,
                nextStop, intervention, diagnostic).withSafetySpeed(safety);
        return hasCommand ? output : output.withoutCommand();
    }

    private static TrainCommand deskCommand(TrainControlInput input, int lastEnabledIdx,
                                            AutomaticTrainControl.Target autoTarget, double serviceDecel,
                                            StationStopControl.State nextStop) {
        double speed = input.readings().speed();
        // Evaluate each desk's converted command, then arbitrate brake (max) & traction (last enabled desk).
        List<CabControlArbitration.Command> deskCommands = new ArrayList<>(input.desks().size());
        double strongestBrake = 0.0;
        for (int i = 0; i < input.desks().size(); i++) {
            var desk = input.desks().get(i);
            CabModule module = new CabModule();
            module.submit(desk.state());
            module.keyboard(desk.keyboardMask());
            boolean selected = (i == lastEnabledIdx);
            TrainCommand controlled;
            // Only the selected cab runs the automatic controller. A cut-out or trailing
            // cab still contributes its physical brake, never another automatic brake curve.
            boolean approaching = selected && desk.approachingStation();
            boolean automatic = selected && desk.state().drivingMode() == CabState.Mode.AUTOMATIC;
            if (!selected) {
                controlled = CabController.manual(desk.state().input().direction(desk.directionRelativeToTrain()));
            } else if (desk.state().simple()) {
                controlled = module.updateSimple(approaching, desk.directionRelativeToTrain(),
                        speed, autoTarget, serviceDecel, nextStop);
            } else {
                controlled = module.update(approaching ? CabState.Mode.AUTOMATIC : desk.state().drivingMode(),
                        desk.directionRelativeToTrain(), speed, autoTarget, serviceDecel, nextStop);
            }
            TrainCommand deskOut = module.convertOutput(desk.deskControl(), controlled,
                    desk.directionRelativeToTrain(), speed, selected, automatic || approaching);
            strongestBrake = Math.max(strongestBrake, deskOut.brake());
            deskCommands.add(new CabControlArbitration.Command(desk.state().enabled(), deskOut));
        }

        // Apply per-desk traction interlock after strongest consist brake is known.
        List<CabControlArbitration.Command> interlocked = new ArrayList<>(deskCommands.size());
        for (int i = 0; i < deskCommands.size(); i++) {
            var cmd = deskCommands.get(i);
            var desk = input.desks().get(i);
            double traction = desk.deskControl().tractionOutput(cmd.control().throttle(), strongestBrake);
            interlocked.add(new CabControlArbitration.Command(cmd.enabled(),
                    new TrainCommand(traction, cmd.control().brake())));
        }

        return CabControlArbitration.aggregate(interlocked);
    }
}
