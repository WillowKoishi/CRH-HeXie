package willow.train.hexie.traincontrol.cab;

/** Resolves the train's brake request and latch state from the parameters of a cab operation. */
public final class CabBrakeConversion {
    private CabBrakeConversion() {}

    public record Result(double brake, CabState.BrakeState state) {}

    public static Result operate(CabState.BrakeState previous, CabTrainRequest request, double speed) {
        if (!Double.isFinite(speed)) throw new IllegalArgumentException("Non-finite cab speed");
        boolean released = request.releaseEmergency() && !request.emergencyDemand();
        boolean latched = request.emergencyDemand() || (previous.emergencyLatched() && !released);
        return new Result(latched || request.parking() ? 1 : request.serviceBrake(),
                new CabState.BrakeState(request.serviceBrake(), request.emergencyDemand(), latched, request.parking(), released));
    }
}
