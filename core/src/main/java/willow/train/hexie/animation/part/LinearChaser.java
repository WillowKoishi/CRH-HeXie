package willow.train.hexie.animation.part;

import willow.train.hexie.base.math.MathClamp;

/**
 * Pure-Java verbatim port of legacy {@code DoorAnimation}.
 * Tracks previous and current tick samples for linearly chased door/part motion in double precision.
 */
public final class LinearChaser {
    private static final double EQUAL_EPS = 1.0e-5;

    private float previous;
    private float current;

    public LinearChaser() {}

    public LinearChaser(float initial) {
        this.previous = initial;
        this.current = initial;
    }

    public void set(float previous, float current) {
        this.previous = previous;
        this.current = current;
    }

    public void reset(float value) {
        set(value, value);
    }

    public float previous() { return previous; }
    public float current() { return current; }

    public void advance(float target, float speed) {
        previous = current;
        double currD = current;
        double targetD = target;
        if (Math.abs(targetD - currD) < EQUAL_EPS) {
            current = target;
        } else {
            current = (float) (currD + MathClamp.clamp(targetD - currD, -speed, speed));
        }
    }

    /** Evaluates the chaser at fractional tick {@code partialTick} in [0, 1] inside Z4. */
    public float value(float partialTick) {
        double pt = MathClamp.clamp(partialTick, 0.0, 1.0);
        return (float) (previous + pt * ((double) current - previous));
    }
}
