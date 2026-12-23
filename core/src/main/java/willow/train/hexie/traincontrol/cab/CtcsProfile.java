package willow.train.hexie.traincontrol.cab;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.Target;
import willow.train.hexie.traincontrol.spi.ExternalDispatchFeed.TargetKind;
import willow.train.hexie.traincontrol.spi.SafetySpeed;

/** Backend-neutral continuous block information and target-distance supervision (advisory in manual mode). */
public final class CtcsProfile {
    private CtcsProfile() {}

    /** DMI snapshots encode the ordinal. Append new indications after the original nine values.
     * UNKNOWN means no usable observation, while NO_CODE is an explicit receiver indication. */
    public enum Code {
        UNKNOWN, HU, U, LU, L, L2, L3, L4, L5,
        L6, LU2, U2, U2S, UU, UUS, HB, H, HZ_25_7, HZ_27_9, NO_CODE
    }

    /** An explicit speed at a track position. Unknown data never creates a zero-speed constraint. */
    public record SpeedTarget(double distanceM, double speedKmh) {
        public SpeedTarget {
            if (!Double.isFinite(distanceM) || distanceM < 0 || !Double.isFinite(speedKmh) || speedKmh < 0) {
                throw new IllegalArgumentException("Invalid speed target");
            }
        }
    }

    /** Native CTCS providers may supply decoded codes and nonzero speed targets directly. */
    public record Profile(Code code, List<SpeedTarget> targets) {
        public static final Profile EMPTY = new Profile(Code.UNKNOWN, List.of());

        public Profile {
            Objects.requireNonNull(code);
            targets = List.copyOf(targets);
        }

        /** Preserve the named endpoint even when a nearer change of speed controls the train. */
        public SafetySpeed safetySpeed(DmiState.Target endpoint, double lineLimitKmh,
                                       TrainControlLimits limits, double serviceDeceleration) {
            var points = new ArrayList<Target>(targets.size() + 1);
            if (endpoint != null) points.add(endpoint.asRouteTarget());
            for (var target : targets) {
                if (endpoint != null && endpoint.distanceM() == target.distanceM()
                        && endpoint.speedKmh() == target.speedKmh()) continue;
                points.add(new Target(target.speedKmh() == 0 ? TargetKind.SIGNAL : TargetKind.SPEED_RESTRICTION,
                        "", target.distanceM(), target.speedKmh()));
            }
            return new SafetySpeed(lineLimitKmh, points, limits, serviceDeceleration);
        }

        public double speedAt(double aheadM, double deceleration, double lineLimitKmh) {
            return safetySpeed(null, lineLimitKmh, null, deceleration).permittedKmhAt(aheadM);
        }

        /** Shared safety envelope. Automatic running-plan parameters never enter this calculation. */
        public double speedAt(double aheadM, TrainControlLimits limits, double lineLimitKmh) {
            Objects.requireNonNull(limits);
            return safetySpeed(null, lineLimitKmh, limits, 0).permittedKmhAt(aheadM);
        }
    }
}
