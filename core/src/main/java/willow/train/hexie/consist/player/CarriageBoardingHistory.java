package willow.train.hexie.consist.player;

import java.util.ArrayDeque;
import java.util.Objects;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;

/** Retain recently visible bodies while a delayed client is stepping aboard. No player physics. */
public final class CarriageBoardingHistory {
    public static final int MAX_AGE_TICKS = 100;

    private static final class Sample {
        final long stamp;
        final Point3 position;
        final Point3 velocity;
        final Quat rotation;
        long lastTick;

        Sample(long tick, Point3 position, Point3 velocity, Quat rotation) {
            this.stamp = this.lastTick = tick;
            this.position = position;
            this.velocity = velocity;
            this.rotation = rotation;
        }
    }

    private final ArrayDeque<Sample> samples = new ArrayDeque<>();

    public void clear() {
        samples.clear();
    }

    public boolean isEmpty() {
        return samples.isEmpty();
    }

    public int size() {
        return samples.size();
    }

    public void prune(long now) {
        while (!samples.isEmpty() && samples.getFirst().lastTick < now - MAX_AGE_TICKS) {
            samples.removeFirst();
        }
    }

    public boolean wasInTrackingRange(Point3 observer, double range, long now) {
        Objects.requireNonNull(observer, "observer");
        return wasInTrackingRange(observer.x(), observer.z(), range, now);
    }

    public boolean wasInTrackingRange(Vec observer, double range, long now) {
        Objects.requireNonNull(observer, "observer");
        return wasInTrackingRange(observer.x(), observer.z(), range, now);
    }

    public boolean wasInTrackingRange(double observerX, double observerZ, double range, long now) {
        if (Double.isNaN(range) || range < 0.0) return false;
        double squaredRange = range * range;
        for (Sample sample : samples) {
            if (now - sample.lastTick > MAX_AGE_TICKS) continue;
            double dx = observerX - sample.position.x();
            double dz = observerZ - sample.position.z();
            if (dx * dx + dz * dz <= squaredRange) return true;
        }
        return false;
    }

    public long record(long tick, Point3 position, Point3 velocity, Quat rotation) {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(rotation, "rotation");
        prune(tick);
        Sample last = samples.peekLast();
        if (last != null && last.position.equals(position)
                && last.velocity.equals(velocity) && last.rotation.equals(rotation)) {
            // A stopped carriage keeps the same network payload, however long it stands here.
            last.lastTick = tick;
            return last.stamp;
        }
        samples.addLast(new Sample(tick, position, velocity, rotation));
        return tick;
    }

    public long record(long tick, Vec position, Vec velocity, Quat rotation) {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        return record(
                tick,
                new Point3(position.x(), position.y(), position.z()),
                new Point3(velocity.x(), velocity.y(), velocity.z()),
                rotation);
    }
}
