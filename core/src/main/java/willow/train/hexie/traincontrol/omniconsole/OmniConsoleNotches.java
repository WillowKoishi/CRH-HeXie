package willow.train.hexie.traincontrol.omniconsole;

import willow.train.hexie.traincontrol.cab.CabTrainRequest;
import willow.train.hexie.traincontrol.cab.TrainControl;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleConfig.PlacedControl;
import willow.train.hexie.traincontrol.omniconsole.OmniConsoleConfig.TrainAction;

/** Projects a consist request onto a handle. No gestures or train outputs are generated here. */
final class OmniConsoleNotches {
    private OmniConsoleNotches() {}

    static int fromRequest(PlacedControl handle, int previous, CabTrainRequest request) {
        double limit = TrainControl.Source.CAB_MANUAL.serviceBrakeLimit();
        // The shared synchronization request contains the effective brake, including parking and latching.
        boolean emergency = request.emergencyDemand() || (!request.parking() && request.serviceBrake() > limit);
        double brake = request.parking() && !emergency ? 0 : Math.min(1, request.serviceBrake() / limit);
        TrainAction direction = switch (request.reverser()) {
            case 1 -> TrainAction.REVERSER_FWD;
            case -1 -> TrainAction.REVERSER_REV;
            default -> TrainAction.REVERSER_OFF;
        };

        // Combined master handles prefer braking to drive. Dedicated handles only match their own actions.
        int emergencyNotch = -1, parking = -1, service = -1, traction = -1, drive = -1, reverser = -1;
        int neutral = -1, idle = -1;
        double brakeDistance = Double.POSITIVE_INFINITY, powerDistance = Double.POSITIVE_INFINITY;
        boolean drivingHandle = false;
        for (int i = 0; i < handle.notches().size(); i++) {
            var notch = handle.notches().get(i);
            // A synchronized detent must survive mouse release and ending a capture.
            boolean stable = notch.returnTo() < 0 || notch.returnTo() == i;
            switch (notch.action()) {
                case NEUTRAL -> {
                    if (stable && (neutral < 0 || i == previous)) neutral = i;
                    continue;
                }
                case NONE -> {
                    if (stable && (idle < 0 || i == handle.defaultNotch())) idle = i;
                    continue;
                }
                case EMERGENCY_BRAKE -> {
                    if (stable && emergencyNotch < 0) emergencyNotch = i;
                }
                case PARKING_BRAKE -> {
                    if (stable && parking < 0) parking = i;
                }
                case SERVICE_BRAKE -> {
                    double distance = Math.abs(notch.param() - brake);
                    if (stable && distance < brakeDistance) {
                        service = i;
                        brakeDistance = distance;
                    }
                }
                case TRACTION -> {
                    double distance = Math.abs(notch.param() - request.power());
                    if (stable && distance < powerDistance) {
                        traction = i;
                        powerDistance = distance;
                    }
                }
                case DRIVE_HOLD -> {
                    if (stable && drive < 0) drive = i;
                }
                case REVERSER_FWD, REVERSER_REV, REVERSER_OFF -> {
                    if (stable && notch.action() == direction) reverser = i;
                }
                case SPEED_INC, SPEED_DEC -> { /* Only the stable drive position represents cruise. */ }
                default -> { continue; }
            }
            drivingHandle = true;
        }
        if (!drivingHandle) return previous;
        if (emergency && emergencyNotch >= 0) return emergencyNotch;
        if (request.parking() && parking >= 0) return parking;
        if (brake > 0 && service >= 0) return service;
        if (request.power() > 0 && traction >= 0) return traction;
        if (request.power() > 0 && drive >= 0) return drive;
        if (reverser >= 0) return reverser;
        if (neutral >= 0) return neutral;
        if (powerDistance == 0) return traction;
        if (brakeDistance == 0) return service;
        return idle >= 0 ? idle : handle.defaultNotch();
    }
}
