package willow.train.hexie.animation.bogey;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import willow.train.hexie.base.math.Mat4;

/**
 * Pure-Java port of legacy {@code QJRunningGear} and {@code QJBogeySpeed} (QJ steam locomotive Walschaerts valve gear).
 * Preserves every exact linkage length, quartering phase offset, cutoff curve {@link #getDthita(double)},
 * lazy speed ratio smoothing, forward/backward polarity, and static station preview pose verbatim.
 */
public final class QjRunningGearKinematics {
    public static final double L1 = 0.225 * 16.0;
    public static final double L2 = 27.399968;
    public static final double L3 = 0.607 * 16.0;
    public static final double L4 = 1.9804 * 16.0;
    /** Exact reference max speed in blocks/tick (28 m/s / 20 ticks/s = 1.4 bpt, matching {@code QJRunningGear}). */
    public static final double MAX_SPEED_BPT = 28.0 / 20.0;

    /** Counts 90-degree 4-stroke steam exhaust crossings between unwrapped driver wheel angles (both directions, including first crossing). */
    public static int countChuffCrossings(double prevUnwrappedDeg, double nextUnwrappedDeg) {
        if (nextUnwrappedDeg == prevUnwrappedDeg) return 0;
        if (nextUnwrappedDeg > prevUnwrappedDeg) {
            long prevPhase = (long) Math.floor(prevUnwrappedDeg / 90.0);
            long nextPhase = (long) Math.floor(nextUnwrappedDeg / 90.0);
            return (int) Math.max(0L, nextPhase - prevPhase);
        }
        long prevPhase = (long) Math.floor(-prevUnwrappedDeg / 90.0);
        long nextPhase = (long) Math.floor(-nextUnwrappedDeg / 90.0);
        return (int) Math.max(0L, nextPhase - prevPhase);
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

    /**
     * Evaluates every QJ running gear and Walschaerts valve-gear component transform in bogey-local coordinates,
     * assuming north/west static station orientation ({@code isSouthOrEast = false}).
     *
     * @param wheelAngleDeg  wheel rotation angle in degrees
     * @param backward       true for backward-mounted QJ running gear ({@code hexie:qj_backward})
     * @param dynamicActive  true when assembled on a running consist; false uses static preview valve gear
     * @param signedSpeedBpt current speed in blocks/tick signed by carriage/model direction
     *                       ({@code (speedMps / 20.0) * (carReversed ? -1.0 : 1.0)})
     * @param maxSpeedBpt    reference maximum speed in blocks/tick (typically {@link #MAX_SPEED_BPT} = {@code 1.4})
     * @param tracker        optional lazy speed tracker; if null, uses {@code signedSpeedBpt / maxSpeedBpt} directly
     */
    public static GearPose evaluate(double wheelAngleDeg, boolean backward, boolean dynamicActive,
                                    double signedSpeedBpt, double maxSpeedBpt, SpeedTracker tracker) {
        return evaluate(wheelAngleDeg, backward, dynamicActive, signedSpeedBpt, maxSpeedBpt, tracker, false);
    }

    /**
     * Evaluates every QJ running gear and Walschaerts valve-gear component transform in bogey-local coordinates,
     * preserving verbatim {@code QJRunningGear} station orientation ({@code (!dynamicActive && isSouthOrEast) ^ backward}
     * applies a proper 180-degree Y rotation without mirroring handedness) and signed cutoff direction.
     *
     * @param wheelAngleDeg  wheel rotation angle in degrees
     * @param backward       true for backward-mounted QJ running gear ({@code hexie:qj_backward})
     * @param dynamicActive  true when assembled on a running consist; false uses static preview valve gear
     * @param signedSpeedBpt current speed in blocks/tick signed by carriage/model direction
     *                       ({@code (speedMps / 20.0) * (carReversed ? -1.0 : 1.0)})
     * @param maxSpeedBpt    reference maximum speed in blocks/tick (typically {@link #MAX_SPEED_BPT} = {@code 1.4})
     * @param tracker        optional lazy speed tracker; if null, uses {@code signedSpeedBpt / maxSpeedBpt} directly
     * @param isSouthOrEast  true when statically placed facing south or east (verbatim {@code QJRunningGear} {@code rotateForStation})
     */
    public static GearPose evaluate(double wheelAngleDeg, boolean backward, boolean dynamicActive,
                                    double signedSpeedBpt, double maxSpeedBpt, SpeedTracker tracker,
                                    boolean isSouthOrEast) {
        double safeWheelDeg = Double.isFinite(wheelAngleDeg) ? wheelAngleDeg : 0.0;
        double wheelAngle = backward ? -safeWheelDeg : safeWheelDeg;
        boolean rotateForStation = !dynamicActive && isSouthOrEast;
        Mat4 root = (rotateForStation ^ backward) ? Mat4.rotationY(Math.PI) : Mat4.IDENTITY;
        Map<String, Mat4> out = new LinkedHashMap<>(32);
        out.put("frame", root);

        double rWheelAngle = Math.toRadians(wheelAngle);
        double rWheelAngle2 = Math.toRadians(wheelAngle - 90.0);
        double rWheelAngleOther = Math.toRadians(wheelAngle + 90.0);
        double rWheelAngleOther2 = Math.toRadians(wheelAngle);

        double lbd2 = (L1 * L1) + (L4 * L4) - (2.0 * L1 * L4 * Math.cos(rWheelAngle2 - Math.toRadians(90.0)));
        double lbd = Math.sqrt(lbd2);
        double lbd2Other = (L1 * L1) + (L4 * L4) - (2.0 * L1 * L4 * Math.cos(rWheelAngleOther2 - Math.toRadians(90.0)));
        double lbdOther = Math.sqrt(lbd2Other);

        double phi1 = Math.toDegrees(Math.asin(L1 / lbd * Math.sin(rWheelAngle2)));
        double phi2 = Math.toDegrees(Math.acos((lbd2 + L3 * L3 - L2 * L2) / (2.0 * lbd * L3)));
        double phi1Other = Math.toDegrees(Math.asin(L1 / lbdOther * Math.sin(rWheelAngleOther2)));
        double phi2Other = Math.toDegrees(Math.acos((lbd2Other + L3 * L3 - L2 * L2) / (2.0 * lbdOther * L3)));

        double thita3 = phi1 + phi2;
        double thita2 = Math.toDegrees(Math.asin(
                ((L3 * Math.sin(Math.toRadians(-thita3 - 11.4502))) + (L1 * Math.sin(rWheelAngle2 + Math.toRadians(70.0)))) / L2));
        double thita3Other = phi1Other + phi2Other;
        double thita2Other = Math.toDegrees(Math.asin(
                ((L3 * Math.sin(Math.toRadians(-thita3Other - 11.4502))) + (L1 * Math.sin(rWheelAngleOther2 + Math.toRadians(70.0)))) / L2));

        double crankRotateX = Math.toDegrees(Math.atan(-Math.cos(rWheelAngle) * 0.12)) + 6.89f;
        double crankX = 0.4 * Math.sin(rWheelAngle) - 3.045
                + Math.sqrt(3.045 * 3.045 - 0.4 * 0.4 * Math.cos(rWheelAngle) * Math.cos(rWheelAngle));
        double crankTranslateZ = -0.1 - crankX;

        double crankRotateXOther = Math.toDegrees(Math.atan(-Math.cos(rWheelAngleOther) * 0.12)) + 6.89f;
        double crankXOther = 0.4 * Math.sin(rWheelAngleOther) - 3.045
                + Math.sqrt(3.045 * 3.045 - 0.4 * 0.4 * Math.cos(rWheelAngleOther) * Math.cos(rWheelAngleOther));
        double crankTranslateZOther = -0.1 - crankXOther;

        double expansionLinkAngle = thita3 * 0.76 - 20.0;
        double expansionLinkAngleOther = thita3Other * 0.76 - 20.0;

        double connY = -0.38 - Math.cos(rWheelAngle + Math.PI) * 0.38;
        double connZ = Math.sin(rWheelAngle + Math.PI) * 0.38;
        double connYOther = -0.38 - Math.cos(rWheelAngleOther + Math.PI) * 0.38;
        double connZOther = Math.sin(rWheelAngleOther + Math.PI) * 0.38;

        double eccentricRotX = thita2 + 15.0;
        double eccentricY = -Math.cos(rWheelAngle2) * 0.225;
        double eccentricZ = -(Math.sin(rWheelAngle2) * 0.225 + 0.225);
        double eccentricRotXOther = thita2Other + 15.0;
        double eccentricYOther = -Math.cos(rWheelAngleOther2) * 0.225;
        double eccentricZOther = -(Math.sin(rWheelAngleOther2) * 0.225 + 0.225);

        double anchorRotX = -Math.toDegrees(Math.atan(Math.abs(Math.sin(rWheelAngle - Math.PI / 2.0)))) * 0.1 + 7.0;
        double anchorRotXOther = -Math.toDegrees(Math.atan(Math.abs(Math.sin(rWheelAngleOther - Math.PI / 2.0)))) * 0.1 + 7.0;

        // Drive wheels (5 axles: main at 0, 2/4 at +/-1.6, 1/5 at +/-3.2)
        double wheelRad = Math.toRadians(-wheelAngle);
        out.put("main_drive_wheel", root.mul(Mat4.rotationY(Math.PI)).mul(Mat4.translation(0, 1.1, 0)).mul(Mat4.rotationX(wheelRad)));
        out.put("drive_wheel_2", root.mul(Mat4.rotationY(Math.PI)).mul(Mat4.translation(0, 1.1, -1.6)).mul(Mat4.rotationX(wheelRad)));
        out.put("drive_wheel_4", root.mul(Mat4.rotationY(Math.PI)).mul(Mat4.translation(0, 1.1, 1.6)).mul(Mat4.rotationX(wheelRad)));
        out.put("drive_wheel_1", root.mul(Mat4.rotationY(Math.PI)).mul(Mat4.translation(0, 1.1, -3.2)).mul(Mat4.rotationX(wheelRad)));
        out.put("drive_wheel_5", root.mul(Mat4.rotationY(Math.PI)).mul(Mat4.translation(0, 1.1, 3.2)).mul(Mat4.rotationX(wheelRad)));

        // Cranks, expansion links, connecting rods, eccentric rods, crossheads, anchor links
        out.put("crank", root.mul(Mat4.translation(1.15, 1.13, -2.80 - crankTranslateZ))
                .mul(Mat4.rotationY(Math.PI)).mul(Mat4.rotationX(Math.toRadians(-crankRotateX))));
        out.put("crank_otherside", root.mul(Mat4.translation(-1.15, 1.13, -2.80 - crankTranslateZOther))
                .mul(Mat4.rotationY(Math.PI)).mul(Mat4.rotationX(Math.toRadians(-crankRotateXOther))));

        out.put("expansion_link", root.mul(Mat4.translation(1.32, 1.74, -1.79)).mul(Mat4.rotationX(Math.toRadians(expansionLinkAngle))));
        out.put("expansion_link_otherside", root.mul(Mat4.translation(-1.32, 1.74, -1.79)).mul(Mat4.rotationX(Math.toRadians(expansionLinkAngleOther))));

        out.put("connecting_rod", root.mul(Mat4.translation(0.96, 1.5 + connY, -connZ)));
        out.put("connecting_rod_otherside", root.mul(Mat4.translation(-0.96, 1.5 + connYOther, -connZOther)));

        out.put("eccentric_rod", root.mul(Mat4.translation(1.36, 1.10 + eccentricY, 0.23 + eccentricZ)).mul(Mat4.rotationX(Math.toRadians(eccentricRotX))));
        out.put("eccentric_rod_otherside", root.mul(Mat4.translation(-1.36, 1.10 + eccentricYOther, 0.23 + eccentricZOther)).mul(Mat4.rotationX(Math.toRadians(eccentricRotXOther))));

        out.put("crosshead", root.mul(Mat4.translation(1.15, 1.13, -2.85 + crankX)));
        out.put("crosshead_otherside", root.mul(Mat4.translation(-1.15, 1.13, -2.85 + crankXOther)));

        out.put("anchor_link", root.mul(Mat4.translation(1.30, 0.83, -2.85 + crankX)).mul(Mat4.rotationX(Math.toRadians(anchorRotX))));
        out.put("anchor_link_otherside", root.mul(Mat4.translation(-1.30, 0.83, -2.85 + crankXOther)).mul(Mat4.rotationX(Math.toRadians(anchorRotXOther))));

        if (!dynamicActive) {
            out.put("combination_lever", root.mul(Mat4.translation(1.30, 1.75, -3.33)));
            out.put("combination_lever_otherside", root.mul(Mat4.translation(-1.30, 1.75, -3.33 - 0.005)).mul(Mat4.rotationX(Math.toRadians(-25.95))));
            out.put("steam_valve", root.mul(Mat4.translation(1.30, 1.62, -3.92)));
            out.put("steam_valve_otherside", root.mul(Mat4.translation(-1.30, 1.62, -3.92)));
            out.put("radius_rod", root.mul(Mat4.translation(1.31, 1.80, -3.38)));
            out.put("radius_rod_otherside", root.mul(Mat4.translation(-1.31, 1.80, -3.38)));
            out.put("oil_press_rod", root.mul(Mat4.translation(1.29, 1.99 - 0.01, -3.22 - 0.01)).mul(Mat4.rotationX(Math.toRadians(10.0))));
            out.put("oil_press_rod_otherside", root.mul(Mat4.translation(-1.29, 1.99, -3.22 - 0.1)).mul(Mat4.rotationX(Math.toRadians(25.0))));
            out.put("oil_press", root.mul(Mat4.translation(1.29, 2.16, -3.42)).mul(Mat4.rotationX(Math.toRadians(7.0))));
            out.put("oil_press_otherside", root.mul(Mat4.translation(-1.29, 2.16, -3.42)).mul(Mat4.rotationX(Math.toRadians(2.0))));
            out.put("reversing_boom", root.mul(Mat4.translation(1.18, 2.20 - 0.02, -2.13)));
            out.put("reversing_boom_otherside", root.mul(Mat4.translation(-1.18, 2.20 - 0.02, -2.13)));
            out.put("reversing", root.mul(Mat4.translation(0.0, 2.15, -1.83)));
            return new GearPose(out);
        }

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
        int direct = signedSpeed < 0.0 ? -1 : 1;
        double dthita = getDthita(speedRatio);

        double combMoveZ = -Math.sin(rWheelAngle - Math.PI / 2.0) * 2.0 * direct * dthita / 16.0;
        double combMoveZOther = -Math.sin(rWheelAngle) * 2.0 * direct * dthita / 16.0;
        double combAngle = -Math.toDegrees(Math.atan(crankX / 0.94)) - 1.0 + Math.sin(rWheelAngle + Math.PI / 2.0) * 8.0 * direct * dthita;
        double combAngleOther = -Math.toDegrees(Math.atan(crankXOther / 0.94)) - 1.0 + Math.sin(rWheelAngleOther + Math.PI / 2.0) * 8.0 * direct * dthita;

        double valveZ = -(Math.sin(rWheelAngle * direct - Math.toRadians(120.0)) * 2.0 * dthita * direct) / 16.0;
        double valveZOther = -(Math.sin(rWheelAngleOther * direct - Math.toRadians(120.0)) * 2.0 * dthita * direct) / 16.0;

        double radiusRotX = direct * dthita * 12.0 + Math.sin(rWheelAngle + Math.toRadians(80.0)) * dthita;
        double radiusZ = (Math.sin(rWheelAngle + Math.toRadians(90.0)) * 2.0 * direct * dthita) / 16.0;
        double radiusRotXOther = direct * dthita * 12.0 + Math.sin(rWheelAngleOther + Math.toRadians(80.0)) * dthita;
        double radiusZOther = (Math.sin(rWheelAngleOther + Math.toRadians(90.0)) * 2.0 * direct * dthita) / 16.0;

        double t1 = Math.sin(rWheelAngle) * Math.toRadians(15.0) - Math.toRadians(103.0);
        double t1Other = Math.sin(rWheelAngleOther) * Math.toRadians(15.0) - Math.toRadians(103.0);

        double oilRodRotX = Math.cos(rWheelAngle - Math.toRadians(90.0)) * 15.0 + 10.0
                + dthita * (Math.sin(rWheelAngle - Math.toRadians(99.0)) * 45.0 - 4.0) * direct;
        double oilRodRotXOther = Math.cos(rWheelAngleOther - Math.toRadians(90.0)) * 15.0 + 10.0
                + dthita * (Math.sin(rWheelAngleOther - Math.toRadians(99.0)) * 45.0 - 4.0) * direct;
        double oilRodY = (-6.1 - Math.sin(t1) * 6.0) / 16.0;
        double oilRodYOther = (-6.1 - Math.sin(t1Other) * 6.0) / 16.0;
        double oilRodZ = -(1.5 + Math.cos(t1) * 6.0 + dthita * Math.sin(rWheelAngle - Math.toRadians(94.0)) * 2.4 * direct) / 16.0;
        double oilRodZOther = -(1.5 + Math.cos(t1Other) * 6.0 + dthita * Math.sin(rWheelAngleOther - Math.toRadians(94.0)) * 2.4 * direct) / 16.0;

        double oilRotX = -Math.sin(rWheelAngle) * 5.0 * (1.0 - dthita) + 7.0
                + (-Math.sin(rWheelAngle * 2.0) * 7.0 + direct * Math.sin(rWheelAngle + Math.toRadians(120.0)) * 7.0) * direct * dthita
                + (Math.exp(direct * dthita) - 1.0) * Math.sin(rWheelAngle + Math.toRadians(220.0)) * 10.0;
        double oilRotXOther = -Math.sin(rWheelAngleOther) * 5.0 * (1.0 - dthita) + 7.0
                + (-Math.sin(rWheelAngleOther * 2.0) * 7.0 + direct * Math.sin(rWheelAngleOther + Math.toRadians(120.0)) * 7.0) * direct * dthita
                + (Math.exp(direct * dthita) - 1.0) * Math.sin(rWheelAngleOther + Math.toRadians(220.0)) * 10.0;

        double revBoomRotX = direct * (expansionLinkAngle * 0.7 - 16.0) * dthita;
        double revBoomRotXOther = direct * (expansionLinkAngleOther * 0.7 - 16.0) * dthita;
        double revBoomY = (-direct * dthita + Math.pow(-direct * dthita, 3) * 3.0
                - Math.sqrt(Math.max(0.0, Math.exp(-direct * dthita + 1.0) - 1.0)) * 0.3) / 16.0;
        double revBoomZ = (-Math.pow(-direct * dthita, 2) * 1.4) / 16.0;
        double revRotX = -direct * dthita * 25.0 + Math.pow(-direct * dthita, 3) * 11.0;

        out.put("combination_lever", root.mul(Mat4.translation(1.30, 1.75, -3.33 + combMoveZ)).mul(Mat4.rotationX(Math.toRadians(combAngle))));
        out.put("combination_lever_otherside", root.mul(Mat4.translation(-1.30, 1.75, -3.33 + combMoveZOther)).mul(Mat4.rotationX(Math.toRadians(combAngleOther))));
        out.put("steam_valve", root.mul(Mat4.translation(1.30, 1.62, -3.92 + valveZ)));
        out.put("steam_valve_otherside", root.mul(Mat4.translation(-1.30, 1.62, -3.92 + valveZOther)));
        out.put("radius_rod", root.mul(Mat4.translation(1.31, 1.80, -3.38 + radiusZ)).mul(Mat4.rotationX(Math.toRadians(radiusRotX))));
        out.put("radius_rod_otherside", root.mul(Mat4.translation(-1.31, 1.80, -3.38 + radiusZOther)).mul(Mat4.rotationX(Math.toRadians(radiusRotXOther))));
        out.put("oil_press_rod", root.mul(Mat4.translation(1.29, 1.99 + oilRodY, -3.22 + oilRodZ)).mul(Mat4.rotationX(Math.toRadians(oilRodRotX))));
        out.put("oil_press_rod_otherside", root.mul(Mat4.translation(-1.29, 1.99 + oilRodYOther, -3.22 + oilRodZOther)).mul(Mat4.rotationX(Math.toRadians(oilRodRotXOther))));
        out.put("oil_press", root.mul(Mat4.translation(1.29, 2.16, -3.42)).mul(Mat4.rotationX(Math.toRadians(oilRotX))));
        out.put("oil_press_otherside", root.mul(Mat4.translation(-1.29, 2.16, -3.42)).mul(Mat4.rotationX(Math.toRadians(oilRotXOther))));
        out.put("reversing_boom", root.mul(Mat4.translation(1.18, 2.20 + revBoomY, -2.13 + revBoomZ)).mul(Mat4.rotationX(Math.toRadians(revBoomRotX))));
        out.put("reversing_boom_otherside", root.mul(Mat4.translation(-1.18, 2.20 + revBoomY, -2.13 + revBoomZ)).mul(Mat4.rotationX(Math.toRadians(revBoomRotXOther))));
        out.put("reversing", root.mul(Mat4.translation(0.0, 2.15, -1.83)).mul(Mat4.rotationX(Math.toRadians(revRotX))));

        return new GearPose(out);
    }
}
