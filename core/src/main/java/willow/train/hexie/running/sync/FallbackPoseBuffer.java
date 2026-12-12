package willow.train.hexie.running.sync;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.sync.CarriagePoseInterpolation;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose.BogeySample;
import willow.train.hexie.track.graph.TrackGeometry.Vector;

/** A train's absolute server snapshots. All carriages consume the same time interval. */
final class FallbackPoseBuffer {
    private record Frame(long tick, Map<UUID, ClientCarriagePose> cars, boolean stopped) {}
    private final ArrayDeque<Frame> pending = new ArrayDeque<>();
    private Frame from;
    private Frame handoff;
    private double cursor;
    private boolean continuing;

    void offer(long tick, boolean stopped, boolean onTrack, Map<UUID, ClientCarriagePose> cars,
               Map<UUID, ClientCarriagePose> previous, Map<UUID, ClientCarriagePose> current, long playedTick) {
        if (cars.isEmpty()) return;
        Frame incoming = new Frame(tick, cars, stopped);
        if (from == null) {
            cursor = tick;
            continuing = onTrack && !stopped && !previous.isEmpty() && !current.isEmpty()
                    && playedTick != Long.MIN_VALUE && Math.abs(playedTick - tick) <= CarriagePoseInterpolation.BUFFER_TICKS;
            if (!continuing) {
                from = incoming;
            } else if (playedTick > tick) {
                // Late first packet: consume the burst at the time already shown.
                // Until the next real packet, the last track solve is our second point.
                cursor = playedTick;
                from = incoming;
                handoff = new Frame(playedTick, current, false);
            } else {
                cursor = playedTick;
                from = playedTick == tick ? new Frame(tick - 1, previous, false)
                        : new Frame(playedTick, current, false);
                pending.add(incoming);
            }
            return;
        }
        Frame latest = pending.isEmpty() ? from : pending.getLast();
        if (tick < latest.tick) return;
        if (!onTrack || stopped) {
            continuing = false;
            handoff = null;
        }
        if (latest.stopped && cursor >= latest.tick && tick - latest.tick > CarriagePoseInterpolation.BUFFER_TICKS) {
            // Only an explicit server stop permits discarding an idle interval.
            pending.clear();
            from = new Frame(tick - 1, latest.cars, true);
            cursor = from.tick;
            continuing = false;
        }
        if (tick == from.tick) {
            from = incoming;
            return;
        }
        if (!pending.isEmpty() && tick == pending.getLast().tick) pending.removeLast();
        handoff = null;
        pending.addLast(incoming);
        // Retain the actual interval even after an unusually long network backlog.
        while (pending.size() > CarriagePoseInterpolation.MAX_SAMPLES) pending.removeFirst();
    }

    Map<UUID, ClientCarriagePose> advance(double dt) {
        if (from == null) return Map.of();
        if (pending.isEmpty() && handoff == null) return from.cars;
        Frame newest = pending.isEmpty() ? from : pending.getLast();
        double backlog = newest.tick - cursor;
        double step = 20.0 * dt * (1.0 + Math.min(0.15,
                Math.max(0, backlog - CarriagePoseInterpolation.BUFFER_TICKS) * 0.02));
        // Never extend an unobserved trajectory. A handoff can coast briefly
        // on a consistent straight-line velocity, bounded by the jitter reserve.
        cursor = Math.min(cursor + step, newest.tick + (continuing ? CarriagePoseInterpolation.BUFFER_TICKS : 0));
        while (pending.size() > 1 && pending.getFirst().tick <= cursor) from = pending.removeFirst();
        Frame to = pending.isEmpty() ? handoff : pending.getFirst();
        if (cursor == to.tick || (cursor > to.tick && to.stopped)) return to.cars;
        long span = to.tick - from.tick;
        double alpha = (cursor - from.tick) / span;
        var result = new LinkedHashMap<UUID, ClientCarriagePose>(to.cars.size() * 2);
        for (var entry : to.cars.entrySet()) {
            var a = from.cars.get(entry.getKey());
            var b = entry.getValue();
            result.put(entry.getKey(), interpolate(a, b, alpha, span));
        }
        return result;
    }

    private static ClientCarriagePose interpolate(ClientCarriagePose a, ClientCarriagePose b, double t, long span) {
        if (a == null) return b;
        if (a.derailStatus() != b.derailStatus()) return t < 1 ? a : b;
        BodyPose x = a.bodyPose(), y = b.bodyPose();
        Vector u = x.position(), v = y.position();
        double dx = v.x() - u.x(), dy = v.y() - u.y(), dz = v.z() - u.z();
        double dyaw = delta(x.yaw(), y.yaw());
        double speed = Math.max(Math.abs(a.speedMps()), Math.abs(b.speedMps()));
        if (CarriagePoseInterpolation.discontinuous(dx * dx + dy * dy + dz * dz, speed, span)
                || Math.abs(dyaw) > 2 * Math.PI / 3) {
            return t < 1 ? a : b;
        }
        if (t > 1) {
            if (b.derailStatus() != DerailState.Status.ON_TRACK || Math.abs(b.speedMps()) < 1e-5) return b;
            double chord = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double expected = Math.abs(b.speedMps()) * span / 20.0;
            if (Math.abs(chord - expected) > Math.max(0.05, expected * 0.1)) return b;
            if (Math.abs(dyaw) > 0.002 || Math.abs(delta(x.pitch(), y.pitch())) > 0.002) {
                t = Math.min(t, 1 + 2.0 / span);
            }
        }
        var body = new BodyPose(new Vector(u.x() + dx * t, u.y() + dy * t, u.z() + dz * t),
                x.yaw() + dyaw * t, x.pitch() + delta(x.pitch(), y.pitch()) * t,
                x.roll() + delta(x.roll(), y.roll()) * t);
        var bogeys = new LinkedHashMap<UUID, BogeySample>(b.bogeys().size() * 2);
        for (var next : b.bogeys().values()) {
            var last = a.bogeys().get(next.bogeyId());
            bogeys.put(next.bogeyId(), last == null ? next : new BogeySample(next.bogeyId(), next.modelId(),
                    lerp(last.position(), next.position(), t), direction(last.tangent(), next.tangent(), t),
                    direction(last.up(), next.up(), t), next.wheelRpm(), next.reversed(), next.bodyMount()));
        }
        return new ClientCarriagePose(b.trainId(), b.carriageId(), body, bogeys, b.speedMps(), b.derailStatus());
    }

    private static double delta(double a, double b) {
        return Math.IEEEremainder(b - a, 2 * Math.PI);
    }

    private static Point3 lerp(Point3 a, Point3 b, double t) {
        return a.plus(b.minus(a).scale(t));
    }

    private static Point3 direction(Point3 a, Point3 b, double t) {
        Point3 v = lerp(a, b, t);
        double len = v.length();
        return len < 1e-9 ? b : v.scale(1 / len);
    }
}
