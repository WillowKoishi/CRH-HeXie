package willow.train.hexie.animation.bogey;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import willow.train.hexie.base.math.Mat4;

/** QJ driver and Walschaerts valve gear in bogey-local coordinates. */
public final class QjRunningGearKinematics {
    public static final double L1 = 0.225 * 16.0;
    public static final double L2 = 27.399968;
    public static final double L3 = 0.607 * 16.0;
    public static final double L4 = 1.9804 * 16.0;
    /** Exact reference max speed in blocks/tick (28 m/s / 20 ticks/s = 1.4 bpt, matching {@code QJRunningGear}). */
    public static final double MAX_SPEED_BPT = 28.0 / 20.0;

    private static final Mat4 HALF_TURN = Mat4.rotationY(Math.PI);

    /** Declaration order is the public GearPose and render order, including both sides of each link. */
    enum Part {
        FRAME("qj_bogey_frame"), MAIN_DRIVE_WHEEL,
        DRIVE_WHEEL_2("drive_wheel_2_4"), DRIVE_WHEEL_4("drive_wheel_2_4"),
        DRIVE_WHEEL_1("drive_wheel_1_5"), DRIVE_WHEEL_5("drive_wheel_1_5"),
        CRANK, CRANK_OTHERSIDE, EXPANSION_LINK, EXPANSION_LINK_OTHERSIDE,
        CONNECTING_ROD, CONNECTING_ROD_OTHERSIDE, ECCENTRIC_ROD, ECCENTRIC_ROD_OTHERSIDE,
        CROSSHEAD, CROSSHEAD_OTHERSIDE, ANCHOR_LINK, ANCHOR_LINK_OTHERSIDE,
        COMBINATION_LEVER, COMBINATION_LEVER_OTHERSIDE, STEAM_VALVE, STEAM_VALVE_OTHERSIDE,
        RADIUS_ROD, RADIUS_ROD_OTHERSIDE, OIL_PRESS_ROD, OIL_PRESS_ROD_OTHERSIDE,
        OIL_PRESS, OIL_PRESS_OTHERSIDE, REVERSING_BOOM, REVERSING_BOOM_OTHERSIDE, REVERSING;

        final String key = name().toLowerCase(Locale.ROOT);
        final String model;

        Part() { this(null); }
        Part(String file) {
            model = "hexie:block/bogey/qj/" + (file == null ? key : file);
        }
    }

    /** Count quarter turns in either direction, excluding the starting angle and including the end. */
    public static int countChuffCrossings(double prevUnwrappedDeg, double nextUnwrappedDeg) {
        if (!Double.isFinite(prevUnwrappedDeg) || !Double.isFinite(nextUnwrappedDeg)) return 0;
        double step = nextUnwrappedDeg >= prevUnwrappedDeg ? 90.0 : -90.0;
        double crossed = Math.floor(nextUnwrappedDeg / step) - Math.floor(prevUnwrappedDeg / step);
        return (int) Math.min(crossed, Integer.MAX_VALUE);
    }

    private QjRunningGearKinematics() {}

    /** Mutable per-bogey speed smoothing tracker verbatim from {@code QJBogeySpeed}. */
    public static final class SpeedTracker {
        private float previousSpeedFactor;
        private float recentSpeedFactor;
        private float recent;
        private boolean hasRecent;

        public void updateSpeed(float currentSpeed) {
            if (recentSpeedFactor != currentSpeed) {
                previousSpeedFactor = recentSpeedFactor;
                recentSpeedFactor = currentSpeed;
            }
        }

        public float actualSpeedRatioLazy(float maxSpeed) {
            if (maxSpeed <= 1e-6f) return 0.0f;
            if (!hasRecent) {
                recent = previousSpeedFactor;
                hasRecent = true;
                return previousSpeedFactor / maxSpeed;
            }
            if ((Math.abs(recent) - Math.abs(recentSpeedFactor)) * Math.signum(recent - recentSpeedFactor) > 0.01f) {
                recent = recent + (recentSpeedFactor - previousSpeedFactor) * 0.1f;
                return recent / maxSpeed;
            }
            return recentSpeedFactor / maxSpeed;
        }
    }

    /** Exact steam cutoff ratio curve from {@code QJBogeySpeed.getDTHITA}. */
    public static double getDthita(double x) {
        if (x >= 0.0 && x < 0.1) {
            return Math.sin(2.0 * Math.PI * (5.0 * x - 0.25)) / 2.0 + 0.5;
        } else if (x >= 0.1 && x < 0.5) {
            return 1.0;
        } else if (x >= 0.5 && x < 0.667) {
            return Math.sin(2.0 * Math.PI * (3.0 * x - 0.25)) / 4.0 + 0.75;
        } else if (x > 0.667) {
            return 0.5;
        } else {
            return x;
        }
    }

    public record GearPose(Map<String, Mat4> partTransforms) {
        public GearPose {
            partTransforms = Collections.unmodifiableMap(new LinkedHashMap<>(partTransforms));
        }
    }

    /** Running gear or a north/west station preview. */
    public static GearPose evaluate(double wheelAngleDeg, boolean backward, boolean dynamicActive,
                                    double signedSpeedBpt, double maxSpeedBpt, SpeedTracker tracker) {
        return evaluate(wheelAngleDeg, backward, dynamicActive, signedSpeedBpt, maxSpeedBpt, tracker, false);
    }

    /**
     * Evaluate the driving gear in bogey-local coordinates. South/east station previews
     * and backward mounts each rotate the reference frame 180 degrees about Y.
     *
     * @param wheelAngleDeg  wheel rotation angle in degrees
     * @param backward       true for backward-mounted QJ running gear ({@code hexie:qj_backward})
     * @param dynamicActive  use running valve gear when assembled, otherwise use the parked pose
     * @param signedSpeedBpt current speed in blocks/tick signed by carriage/model direction
     *                       ({@code (speedMps / 20.0) * (carReversed ? -1.0 : 1.0)})
     * @param maxSpeedBpt    reference maximum speed in blocks/tick (typically {@link #MAX_SPEED_BPT} = {@code 1.4})
     * @param tracker        optional per-bogey speed filter
     * @param isSouthOrEast  station orientation, ignored while running
     */
    public static GearPose evaluate(double wheelAngleDeg, boolean backward, boolean dynamicActive,
                                    double signedSpeedBpt, double maxSpeedBpt, SpeedTracker tracker,
                                    boolean isSouthOrEast) {
        var out = new LinkedHashMap<String, Mat4>(48);
        parts(wheelAngleDeg, backward, dynamicActive, signedSpeedBpt, maxSpeedBpt, tracker, isSouthOrEast)
                .forEach((part, matrix) -> out.put(part.key, matrix));
        return new GearPose(out);
    }

    static EnumMap<Part, Mat4> parts(double wheelAngleDeg, boolean backward, boolean moving,
                                     double speed, double maxSpeed, SpeedTracker tracker, boolean southOrEast) {
        double degrees = Double.isFinite(wheelAngleDeg) ? wheelAngleDeg : 0;
        if (backward) degrees = -degrees;
        Mount mount = ((!moving && southOrEast) ^ backward) ? Mount.TURNED : Mount.NORMAL;
        EnumMap<Part, Mat4> out = moving ? new EnumMap<>(Part.class) : new EnumMap<>(mount.parked);
        out.put(Part.FRAME, mount.root);
        Mat4 spin = Mat4.rotationX(Math.toRadians(-degrees));
        mount.axles.forEach((part, axle) -> out.put(part, axle.mul(spin)));

        Cutoff cutoff = moving ? cutoff(out, mount.root, backward, speed, maxSpeed, tracker) : null;
        double wheel = Math.toRadians(degrees);
        // The opposite crank leads by 90 degrees. Keep the authored eccentric and valve phases
        // separate to avoid loss of precision on unwrapped angles.
        side(out, mount.root, false, wheel, Math.toRadians(degrees - 90), wheel - Math.PI / 2, cutoff);
        side(out, mount.root, true, Math.toRadians(degrees + 90), wheel, wheel, cutoff);
        return out;
    }

    /** The five axle mounts and the asymmetric parked valve positions never change with wheel phase. */
    private enum Mount {
        NORMAL(Mat4.IDENTITY), TURNED(HALF_TURN);

        final Mat4 root;
        final EnumMap<Part, Mat4> axles = new EnumMap<>(Part.class);
        final EnumMap<Part, Mat4> parked = new EnumMap<>(Part.class);

        Mount(Mat4 root) {
            this.root = root;
            Mat4 hub = root.mul(HALF_TURN);
            axles.put(Part.MAIN_DRIVE_WHEEL, hub.translated(0, 1.1, 0));
            axles.put(Part.DRIVE_WHEEL_2, hub.translated(0, 1.1, -1.6));
            axles.put(Part.DRIVE_WHEEL_4, hub.translated(0, 1.1, 1.6));
            axles.put(Part.DRIVE_WHEEL_1, hub.translated(0, 1.1, -3.2));
            axles.put(Part.DRIVE_WHEEL_5, hub.translated(0, 1.1, 3.2));

            parked.put(Part.COMBINATION_LEVER, root.translated(1.30, 1.75, -3.33));
            parked.put(Part.COMBINATION_LEVER_OTHERSIDE, tilt(root, -1.30, 1.75, -3.33 - 0.005, -25.95));
            parked.put(Part.STEAM_VALVE, root.translated(1.30, 1.62, -3.92));
            parked.put(Part.STEAM_VALVE_OTHERSIDE, root.translated(-1.30, 1.62, -3.92));
            parked.put(Part.RADIUS_ROD, root.translated(1.31, 1.80, -3.38));
            parked.put(Part.RADIUS_ROD_OTHERSIDE, root.translated(-1.31, 1.80, -3.38));
            parked.put(Part.OIL_PRESS_ROD, tilt(root, 1.29, 1.99 - 0.01, -3.22 - 0.01, 10.0));
            parked.put(Part.OIL_PRESS_ROD_OTHERSIDE, tilt(root, -1.29, 1.99, -3.22 - 0.1, 25.0));
            parked.put(Part.OIL_PRESS, tilt(root, 1.29, 2.16, -3.42, 7.0));
            parked.put(Part.OIL_PRESS_OTHERSIDE, tilt(root, -1.29, 2.16, -3.42, 2.0));
            parked.put(Part.REVERSING_BOOM, root.translated(1.18, 2.20 - 0.02, -2.13));
            parked.put(Part.REVERSING_BOOM_OTHERSIDE, root.translated(-1.18, 2.20 - 0.02, -2.13));
            parked.put(Part.REVERSING, root.translated(0.0, 2.15, -1.83));
        }
    }

    private static Mat4 tilt(Mat4 root, double x, double y, double z, double degrees) {
        return root.translated(x, y, z).mul(Mat4.rotationX(Math.toRadians(degrees)));
    }

    private static void side(EnumMap<Part, Mat4> out, Mat4 root, boolean other,
                             double wheel, double eccentric, double valvePhase, Cutoff cutoff) {
        int x = other ? -1 : 1;
        // Four-bar linkage. The rod lengths are in model pixels, the final offsets in blocks.
        double length2 = L1 * L1 + L4 * L4 - 2.0 * L1 * L4 * Math.cos(eccentric - Math.toRadians(90));
        double length = Math.sqrt(length2);
        double phi1 = Math.toDegrees(Math.asin(L1 / length * Math.sin(eccentric)));
        double phi2 = Math.toDegrees(Math.acos((length2 + L3 * L3 - L2 * L2) / (2.0 * length * L3)));
        double linkAngle = phi1 + phi2;
        double rodAngle = Math.toDegrees(Math.asin(
                (L3 * Math.sin(Math.toRadians(-linkAngle - 11.4502)) + L1 * Math.sin(eccentric + Math.toRadians(70))) / L2));
        double expansion = linkAngle * 0.76 - 20.0;
        double crankAngle = Math.toDegrees(Math.atan(-Math.cos(wheel) * 0.12)) + 6.89f;
        double crank = 0.4 * Math.sin(wheel) - 3.045
                + Math.sqrt(3.045 * 3.045 - 0.4 * 0.4 * Math.cos(wheel) * Math.cos(wheel));
        double rodY = -0.38 - Math.cos(wheel + Math.PI) * 0.38;
        double rodZ = Math.sin(wheel + Math.PI) * 0.38;
        double eccentricY = -Math.cos(eccentric) * 0.225;
        double eccentricZ = -(Math.sin(eccentric) * 0.225 + 0.225);
        double anchor = -Math.toDegrees(Math.atan(Math.abs(Math.sin(wheel - Math.PI / 2)))) * 0.1 + 7.0;

        out.put(other ? Part.CRANK_OTHERSIDE : Part.CRANK,
                root.translated(x * 1.15, 1.13, -2.80 - (-0.1 - crank)).mul(HALF_TURN)
                        .mul(Mat4.rotationX(Math.toRadians(-crankAngle))));
        out.put(other ? Part.EXPANSION_LINK_OTHERSIDE : Part.EXPANSION_LINK,
                tilt(root, x * 1.32, 1.74, -1.79, expansion));
        out.put(other ? Part.CONNECTING_ROD_OTHERSIDE : Part.CONNECTING_ROD,
                root.translated(x * 0.96, 1.5 + rodY, -rodZ));
        out.put(other ? Part.ECCENTRIC_ROD_OTHERSIDE : Part.ECCENTRIC_ROD,
                tilt(root, x * 1.36, 1.10 + eccentricY, 0.23 + eccentricZ, rodAngle + 15));
        out.put(other ? Part.CROSSHEAD_OTHERSIDE : Part.CROSSHEAD,
                root.translated(x * 1.15, 1.13, -2.85 + crank));
        out.put(other ? Part.ANCHOR_LINK_OTHERSIDE : Part.ANCHOR_LINK,
                tilt(root, x * 1.30, 0.83, -2.85 + crank, anchor));
        if (cutoff != null) valves(out, root, other, wheel, valvePhase, crank, expansion, cutoff);
    }

    private record Cutoff(int direction, double amount, double boomY, double boomZ) {}

    private static Cutoff cutoff(EnumMap<Part, Mat4> out, Mat4 root, boolean backward,
                                 double signedSpeedBpt, double maxSpeedBpt, SpeedTracker tracker) {
        double safeSpeedBpt = Double.isFinite(signedSpeedBpt) ? signedSpeedBpt : 0.0;
        double safeMaxSpeedBpt = Double.isFinite(maxSpeedBpt) ? maxSpeedBpt : 0.0;
        double signedSpeed = backward ? -safeSpeedBpt : safeSpeedBpt;
        double speedRatio;
        if (tracker != null) {
            tracker.updateSpeed((float) signedSpeed);
            speedRatio = Math.abs(tracker.actualSpeedRatioLazy((float) safeMaxSpeedBpt));
        } else {
            speedRatio = safeMaxSpeedBpt > 1e-6 ? Math.abs(signedSpeed / safeMaxSpeedBpt) : 0.0;
        }
        int direction = signedSpeed < 0.0 ? -1 : 1;
        double amount = getDthita(speedRatio);
        double travel = -direction * amount;
        double cubic = Math.pow(travel, 3);
        double revBoomY = (travel + cubic * 3.0
                - Math.sqrt(Math.max(0.0, Math.exp(travel + 1.0) - 1.0)) * 0.3) / 16.0;
        double revBoomZ = -(Math.pow(travel, 2) * 1.4) / 16.0;
        double revRotX = travel * 25.0 + cubic * 11.0;
        out.put(Part.REVERSING, tilt(root, 0, 2.15, -1.83, revRotX));
        return new Cutoff(direction, amount, revBoomY, revBoomZ);
    }

    private static void valves(EnumMap<Part, Mat4> out, Mat4 root, boolean other, double wheel,
                               double phase, double crank, double expansion, Cutoff cutoff) {
        int x = other ? -1 : 1;
        int direction = cutoff.direction;
        double amount = cutoff.amount;
        double combMoveZ = -Math.sin(phase) * 2.0 * direction * amount / 16.0;
        double combAngle = -Math.toDegrees(Math.atan(crank / 0.94)) - 1.0
                + Math.sin(wheel + Math.PI / 2.0) * 8.0 * direction * amount;
        double valveZ = -(Math.sin(wheel * direction - Math.toRadians(120.0)) * 2.0 * amount * direction) / 16.0;
        double radiusRotX = direction * amount * 12.0 + Math.sin(wheel + Math.toRadians(80.0)) * amount;
        double radiusZ = (Math.sin(wheel + Math.toRadians(90.0)) * 2.0 * direction * amount) / 16.0;
        double pumpAngle = Math.sin(wheel) * Math.toRadians(15.0) - Math.toRadians(103.0);
        double oilRodRotX = Math.cos(wheel - Math.toRadians(90.0)) * 15.0 + 10.0
                + amount * (Math.sin(wheel - Math.toRadians(99.0)) * 45.0 - 4.0) * direction;
        double oilRodY = (-6.1 - Math.sin(pumpAngle) * 6.0) / 16.0;
        double oilRodZ = -(1.5 + Math.cos(pumpAngle) * 6.0
                + amount * Math.sin(wheel - Math.toRadians(94.0)) * 2.4 * direction) / 16.0;
        double oilRotX = -Math.sin(wheel) * 5.0 * (1.0 - amount) + 7.0
                + (-Math.sin(wheel * 2.0) * 7.0 + direction * Math.sin(wheel + Math.toRadians(120.0)) * 7.0) * direction * amount
                + (Math.exp(direction * amount) - 1.0) * Math.sin(wheel + Math.toRadians(220.0)) * 10.0;
        double revBoomRotX = direction * (expansion * 0.7 - 16.0) * amount;
        out.put(other ? Part.COMBINATION_LEVER_OTHERSIDE : Part.COMBINATION_LEVER,
                tilt(root, x * 1.30, 1.75, -3.33 + combMoveZ, combAngle));
        out.put(other ? Part.STEAM_VALVE_OTHERSIDE : Part.STEAM_VALVE,
                root.translated(x * 1.30, 1.62, -3.92 + valveZ));
        out.put(other ? Part.RADIUS_ROD_OTHERSIDE : Part.RADIUS_ROD,
                tilt(root, x * 1.31, 1.80, -3.38 + radiusZ, radiusRotX));
        out.put(other ? Part.OIL_PRESS_ROD_OTHERSIDE : Part.OIL_PRESS_ROD,
                tilt(root, x * 1.29, 1.99 + oilRodY, -3.22 + oilRodZ, oilRodRotX));
        out.put(other ? Part.OIL_PRESS_OTHERSIDE : Part.OIL_PRESS,
                tilt(root, x * 1.29, 2.16, -3.42, oilRotX));
        out.put(other ? Part.REVERSING_BOOM_OTHERSIDE : Part.REVERSING_BOOM,
                tilt(root, x * 1.18, 2.20 + cutoff.boomY, -2.13 + cutoff.boomZ, revBoomRotX));
    }
}
