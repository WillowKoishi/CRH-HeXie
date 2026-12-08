package willow.train.hexie.base.collision;

import java.util.ArrayDeque;
import java.util.Objects;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.Vec;

/** Plays confirmed carriage-local positions in server-tick order without extrapolation. */
public final class RemotePlayerInterpolation {
    public static final int SAMPLE_INTERVAL = 3;
    public static final int MAX_SAMPLES = 16;

    private record Sample(Vec position, long tick) {}

    private final ArrayDeque<Sample> samples = new ArrayDeque<>();
    private Vec position;
    private double cursor;

    public RemotePlayerInterpolation(Vec position, long sampleTick) {
        this.position = Objects.requireNonNull(position, "position");
        this.cursor = sampleTick;
        this.samples.add(new Sample(position, sampleTick));
    }

    public Vec position() {
        return position;
    }

    /** Arrival changes only queued samples; the displayed tick endpoints change in tick(). */
    public void accept(Vec nextPosition, long sampleTick) {
        Objects.requireNonNull(nextPosition, "nextPosition");
        Sample latest = samples.getLast();
        if (sampleTick < latest.tick) return;
        if (sampleTick == latest.tick) {
            if (nextPosition.equals(latest.position)) return;
            if (samples.size() > 1) {
                samples.removeLast();
                samples.addLast(new Sample(nextPosition, sampleTick));
                return;
            }
        }
        if (samples.size() == 1) {
            // There is no pending movement after an idle interval or an exhausted stream.
            // Its next step should not spend that whole silent interval moving from rest.
            long start = sampleTick - Math.min(SAMPLE_INTERVAL, Math.max(1L, sampleTick - latest.tick));
            samples.clear();
            samples.add(new Sample(position, start));
            cursor = start;
        }
        samples.addLast(new Sample(nextPosition, sampleTick));
        if (samples.size() > MAX_SAMPLES) {
            // A long stall can deliver many packets in one frame. Keep a bounded recent
            // path and join it from the visible position on the next simulation tick.
            while (samples.size() >= MAX_SAMPLES) samples.removeFirst();
            long start = samples.getFirst().tick - SAMPLE_INTERVAL;
            samples.addFirst(new Sample(position, start));
            cursor = start;
        }
    }

    public Vec tick() {
        if (samples.size() == 1) return position;
        // Normal playback advances one source tick. A queued backlog catches up gradually,
        // with at most two source ticks consumed per client tick.
        double advance = MathClamp.clamp((samples.getLast().tick - cursor) / SAMPLE_INTERVAL, 1.0, 2.0);
        while (advance > 0 && samples.size() > 1) {
            Sample from = samples.removeFirst();
            Sample to = samples.getFirst();
            double consumed = Math.min(advance, to.tick - cursor);
            cursor += consumed;
            advance -= consumed;
            double fraction = (cursor - from.tick) / (to.tick - (double) from.tick);
            position = lerp(from.position, to.position, fraction);
            if (cursor < to.tick) samples.addFirst(from);
        }
        return position;
    }

    private static Vec lerp(Vec a, Vec b, double t) {
        return new Vec(
                a.x() + (b.x() - a.x()) * t,
                a.y() + (b.y() - a.y()) * t,
                a.z() + (b.z() - a.z()) * t);
    }
}
