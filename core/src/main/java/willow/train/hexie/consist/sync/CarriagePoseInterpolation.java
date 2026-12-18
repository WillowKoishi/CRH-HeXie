package willow.train.hexie.consist.sync;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;

/** Plays confirmed poses on their server timeline, with a small reserve for packet jitter. */
public final class CarriagePoseInterpolation<T> {
    public static final int SAMPLE_INTERVAL = 3;
    public static final int BUFFER_TICKS = SAMPLE_INTERVAL * 2;
    public static final int MAX_SAMPLES = 32;

    /** The displacement limit is evaluated in the sample's own clock domain. */
    public static boolean discontinuous(double distanceSquared, double speedMps, long elapsedTicks) {
        double expected = Math.abs(speedMps) * Math.max(1L, elapsedTicks) / 20.0;
        double limit = Math.max(16.0, 3.0 + 1.5 * expected);
        return distanceSquared > limit * limit;
    }

    private static final Point3 ZERO = new Point3(0.0, 0.0, 0.0);

    public record Sample<T>(long tick, Point3 position, Point3 velocity, Quat rotation, T payload) {
        public Sample {
            Objects.requireNonNull(position, "position");
            Objects.requireNonNull(velocity, "velocity");
            Objects.requireNonNull(rotation, "rotation");
        }
    }

    public record Window<T>(Sample<T> from, Sample<T> to, float fraction) {
        public Window {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
        }
    }

    public record Span(long fromTick, long toTick, float fraction) {}

    private final ArrayList<Sample<T>> samples = new ArrayList<>();
    private List<Sample<T>> rendered = List.of();
    private Timeline timeline;
    private long idleRebase = Long.MIN_VALUE;
    // Already-resampled client windows use the frame fraction directly. They
    // must never rewrite the train's server-time cursor.
    private boolean direct;
    private Window<T> directStart, directEnd;
    private boolean confirmedStop;
    private boolean buffered;

    public CarriagePoseInterpolation() {
        timeline = new Timeline();
        timeline.members.add(this);
    }

    /** One playback clock for the currently loaded members of one physical train. */
    public static final class Timeline {
        private final LinkedHashSet<CarriagePoseInterpolation<?>> members = new LinkedHashSet<>();
        private double cursor;
        private double previousCursor;
        private double playbackRate = 1.0;
        private boolean initialized;
        private boolean started;
        private int waitingTicks;
        private long lastClientTick = Long.MIN_VALUE;

        public Timeline() {}

        public boolean isEmpty() {
            return members.isEmpty();
        }

        /** Every member may call this; a client tick advances the whole train only once. */
        public void tick(long clientTick) {
            if (lastClientTick == clientTick) return;
            lastClientTick = clientTick;
            advance();
        }

        private void initialize(long sampleTick) {
            if (initialized) return;
            initialized = true;
            cursor = previousCursor = sampleTick;
        }

        private void inherit(Timeline old) {
            cursor = old.cursor;
            previousCursor = old.previousCursor;
            playbackRate = old.playbackRate;
            initialized = old.initialized;
            started = old.started;
            waitingTicks = old.waitingTicks;
            lastClientTick = old.lastClientTick;
        }

        private void advance() {
            // A newly attached or snapped member only has a point, not a
            // playback interval. It must not advance or block its neighbours.
            if (members.isEmpty()) return;
            long minimumLatest = Long.MAX_VALUE;
            long maximumLatest = Long.MIN_VALUE;
            long requestedRebase = Long.MAX_VALUE;
            boolean allStopped = true;
            long earliest = Long.MAX_VALUE;
            boolean stillPlaying = false;
            for (var member : members) {
                if (member.direct || member.samples.isEmpty()) continue;
                if (member.samples.size() == 1) {
                    stillPlaying |= member.buffered;
                    if (member.rendered.size() > 1 || member.rendered.get(0) != member.samples.get(0)) member.freezeWindow();
                    continue;
                }
                earliest = Math.min(earliest, member.samples.get(0).tick());
                var latest = member.samples.get(member.samples.size() - 1);
                minimumLatest = Math.min(minimumLatest, latest.tick());
                maximumLatest = Math.max(maximumLatest, latest.tick());
                allStopped &= latest.velocity().lengthSquared() < 1e-12;
                if (member.idleRebase != Long.MIN_VALUE) {
                    requestedRebase = Math.min(requestedRebase, member.idleRebase);
                }
            }
            if (earliest == Long.MAX_VALUE) {
                // No buffered intervals. A single member snap cannot reset an active train.
                if (stillPlaying) return;
                initialized = started = false;
                waitingTicks = 0;
                playbackRate = 1.0;
                return;
            }
            initialize(earliest);
            // A moving member cannot play past any other member's confirmed data.
            // Once every member has stopped, consume staggered final stop frames;
            // unchanged stopped frames are intentionally not broadcast again.
            long horizon = allStopped ? maximumLatest : minimumLatest;
            if (requestedRebase != Long.MAX_VALUE && requestedRebase <= earliest && requestedRebase <= horizon) {
                cursor = Math.max(cursor, requestedRebase);
                started = false;
                waitingTicks = 0;
                playbackRate = 1.0;
            }
            previousCursor = cursor;
            double available = Math.max(0.0, horizon - cursor);
            if (!started && (available >= BUFFER_TICKS || ++waitingTicks >= BUFFER_TICKS && available > 0.0)) {
                started = true;
            }
            if (started) {
                double desiredRate = available < SAMPLE_INTERVAL ? 0.9
                        : Math.min(1.25, 1.0 + Math.max(0.0, available - BUFFER_TICKS - SAMPLE_INTERVAL) * 0.02);
                playbackRate += MathClamp.clamp(desiredRate - playbackRate, -0.025, 0.025);
                cursor += Math.min(available, playbackRate);
            }
            // Freeze all members together, even when their entity ticks arrive in
            // different orders. Packet receipt never mutates this rendered window.
            for (var member : members) {
                if (member.direct || member.samples.size() < 2) continue;
                member.idleRebase = Long.MIN_VALUE;
                member.freezeWindow();
            }
        }
    }

    /** Joining an existing group adopts its clock; splitting into an empty group preserves time. */
    public void attach(Timeline next) {
        Objects.requireNonNull(next);
        if (timeline == next) return;
        boolean inherit = next.isEmpty() || !next.initialized;
        if (inherit) next.inherit(timeline);
        timeline.members.remove(this);
        timeline = next;
        next.members.add(this);
        if (!inherit && !direct && samples.size() > 1) freezeWindow();
    }

    /** Release the train group while retaining this carrier's independent playback state. */
    public void detach() {
        attach(new Timeline());
    }

    public boolean initialized() {
        return !rendered.isEmpty();
    }

    public boolean accept(Point3 position, Point3 velocity, long sampleTick) {
        return accept(position, velocity, Quat.IDENTITY, sampleTick, null);
    }

    /** Arrival changes queued samples only; the current rendered tick stays immutable. */
    public boolean accept(Point3 position, Point3 velocity, Quat rotation, long sampleTick, T payload) {
        if (direct && sampleTick < rendered.get(rendered.size() - 1).tick()) return false;
        if (direct) {
            samples.add(rendered.get(rendered.size() - 1));
            direct = false;
            directStart = directEnd = null;
        }
        var next = new Sample<T>(sampleTick, position, velocity, rotation, payload);
        if (samples.isEmpty()) {
            samples.add(next);
            rendered = List.of(next);
            return true;
        }
        var latest = samples.get(samples.size() - 1);
        if (sampleTick < latest.tick()) return false;
        if (sampleTick - latest.tick() > BUFFER_TICKS
                && timeline.cursor >= latest.tick()
                && confirmedStop) {
            // Identical stopped frames are not broadcast. A first changed frame follows
            // the last server sampling interval, not a movement spread over the whole idle.
            idleRebase = sampleTick - SAMPLE_INTERVAL;
            samples.clear();
            samples.add(new Sample<>(idleRebase, latest.position(), ZERO, latest.rotation(), latest.payload()));
        }
        // A zero derivative on the first sample is unknown speed, not proof
        // of a parked train. Require two distinct, stationary observations.
        confirmedStop = sampleTick > latest.tick() && next.velocity().lengthSquared() < 1e-12
                && latest.position().equals(next.position());
        if (sampleTick == latest.tick()) {
            samples.set(samples.size() - 1, next);
        } else {
            samples.add(next);
        }
        buffered |= samples.size() > 1;
        // Retain the playback anchor and real elapsed time after a very long outage.
        // Dropping detail must not compress the remaining distance into three ticks.
        while (samples.size() > MAX_SAMPLES) {
            samples.remove(1);
        }
        return true;
    }

    /** Instantly snaps to a discontinuous pose (e.g. consist reorder or 180-degree flip) without slerping through other cars. */
    public void snap(Point3 position, Point3 velocity, Quat rotation, long sampleTick, T payload) {
        var next = new Sample<T>(sampleTick, position, velocity, rotation, payload);
        samples.clear();
        samples.add(next);
        rendered = List.of(next);
        idleRebase = Long.MIN_VALUE;
        direct = false;
        directStart = directEnd = null;
        confirmedStop = false;
        buffered = false;
    }

    /** Sets a direct zero-buffer 1-tick interpolation window [from -> to] for client-solved on-track trajectories. */
    public void setDirectWindow(Sample<T> from, Sample<T> to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        samples.clear();
        rendered = from.tick() < to.tick() ? List.of(from, to) : List.of(to);
        direct = true;
        // Many child transforms read both endpoints of the same playback interval.
        directEnd = new Window<>(rendered.get(0), to, 1.0f);
        directStart = rendered.size() == 2 ? new Window<>(from, to, 0.0f) : directEnd;
        confirmedStop = false;
        buffered = false;
        idleRebase = Long.MIN_VALUE;
    }

    public void tick() {
        timeline.advance();
    }

    public void tick(long clientTick) {
        timeline.tick(clientTick);
    }

    private void freezeWindow() {
        int first = 0;
        while (first + 1 < samples.size() && samples.get(first + 1).tick() <= timeline.previousCursor) {
            first++;
        }
        int last = first;
        while (last + 1 < samples.size() && samples.get(last).tick() < timeline.cursor) {
            last++;
        }
        rendered = List.copyOf(samples.subList(first, last + 1));
        while (samples.size() > 1 && samples.get(1).tick() <= timeline.cursor) {
            samples.remove(0);
        }
    }

    public Window<T> window(float partialTick) {
        if (direct) {
            if (rendered.size() == 1 || partialTick >= 1) return directEnd;
            if (partialTick <= 0) return directStart;
            return new Window<>(rendered.get(0), rendered.get(1), MathClamp.clamp(partialTick, 0.0f, 1.0f));
        }
        double time = timeline.previousCursor
                + (timeline.cursor - timeline.previousCursor) * MathClamp.clamp(partialTick, 0.0f, 1.0f);
        var from = rendered.get(0);
        for (int i = 1; i < rendered.size(); i++) {
            var to = rendered.get(i);
            if (time <= to.tick()) {
                return new Window<>(
                        from,
                        to,
                        (float) MathClamp.clamp((time - from.tick()) / (to.tick() - (double) from.tick()), 0.0, 1.0));
            }
            from = to;
        }
        return new Window<>(from, from, 1.0f);
    }

    public Point3 position(float partialTick) {
        return position(window(partialTick));
    }

    public Span span(float partialTick) {
        var window = window(partialTick);
        return new Span(window.from().tick(), window.to().tick(), window.fraction());
    }

    /** The same confirmed segment is used for rendering and first-contact reconstruction. */
    public static Point3 position(Window<?> window) {
        var from = window.from();
        var to = window.to();
        if (from == to || window.fraction() <= 0.0f) return from.position();
        if (window.fraction() >= 1.0f) return to.position();
        Point3 chord = to.position().minus(from.position());
        double length = chord.length();
        if (length < 1e-10) return from.position();
        double ticks = to.tick() - (double) from.tick();
        Point3 a = boundedTangent(from.velocity().scale(ticks), chord, length);
        Point3 b = boundedTangent(to.velocity().scale(ticks), chord, length);
        // Keep the projection along a segment monotone, including braking/reversal.
        double alpha = a.dot(chord) / (length * length);
        double beta = b.dot(chord) / (length * length);
        double magnitude = Math.sqrt(alpha * alpha + beta * beta);
        if (magnitude > 3.0) {
            a = a.scale(3.0 / magnitude);
            b = b.scale(3.0 / magnitude);
        }
        return hermite(from.position(), to.position(), a, b, window.fraction());
    }

    private static Point3 boundedTangent(Point3 tangent, Point3 chord, double length) {
        if (tangent.dot(chord) < 0.0) return ZERO;
        double magnitude = tangent.length();
        return magnitude > 3.0 * length ? tangent.scale(3.0 * length / magnitude) : tangent;
    }

    public Quat rotation(float partialTick) {
        return rotation(window(partialTick));
    }

    public static Quat rotation(Window<?> window) {
        if (window.from() == window.to() || window.fraction() <= 0.0f) return window.from().rotation();
        if (window.fraction() >= 1.0f) return window.to().rotation();
        return window.from().rotation().slerp(window.to().rotation(), window.fraction());
    }

    public static Point3 hermite(Point3 from, Point3 to, Point3 fromTangent, Point3 toTangent, double t) {
        if (t <= 0.0) return from;
        if (t >= 1.0) return to;
        double t2 = t * t;
        double t3 = t2 * t;
        // Relative coordinates retain precision far from the world origin.
        return from.plus(to.minus(from).scale(3.0 * t2 - 2.0 * t3))
                .plus(fromTangent.scale(t3 - 2.0 * t2 + t))
                .plus(toTangent.scale(t3 - t2));
    }
}
