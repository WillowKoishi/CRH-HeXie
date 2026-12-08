package willow.train.hexie.flow;

/** Critically damped motion (omega = 10). Retargeting preserves both position and velocity. */
public final class CarriageFlowMotion {
    private double position, velocity, target;

    public double position() {
        return position;
    }

    public double velocity() {
        return velocity;
    }

    public double target() {
        return target;
    }

    public void target(double value) {
        target = value;
    }

    public void reset() {
        position = velocity = target = 0;
    }

    public void restore(double position, double velocity, double target) {
        this.position = position;
        this.velocity = velocity;
        this.target = target;
    }

    public void advance(double seconds) {
        if (!(seconds > 0) || !Double.isFinite(seconds)) {
            return;
        }
        double offset = position - target;
        double c = velocity + 10.0 * offset;
        double decay = Math.exp(-10.0 * seconds);
        position = target + (offset + c * seconds) * decay;
        velocity = (velocity - 10.0 * c * seconds) * decay;
        if (Math.abs(position - target) < 0.0001 && Math.abs(velocity) < 0.001) {
            position = target;
            velocity = 0;
        }
    }
}
