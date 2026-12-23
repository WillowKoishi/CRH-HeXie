package willow.train.hexie.traincontrol.cab;

import java.util.Objects;
import willow.train.hexie.traincontrol.spi.SafetySpeed;

/** Display readings only: thresholds do not request or apply ATP braking. Unknown speeds are -1. */
public record DmiSpeedReadings(Monitor monitor, double permittedKmh, double targetKmh,
                               double serviceInterventionKmh, double emergencyInterventionKmh) {
    public enum Monitor { CSM, TSM, LIMITED, NONE }
    public enum Status { NORMAL, OVERSPEED, INTERVENTION }

    public static final DmiSpeedReadings NONE = new DmiSpeedReadings(Monitor.NONE, -1, -1, -1, -1);
    public static final double SERVICE_MARGIN_KMH = 5;
    public static final double EMERGENCY_MARGIN_KMH = 10;
    private static final double LIMITED_KMH = 40;

    public DmiSpeedReadings {
        Objects.requireNonNull(monitor);
        for (double speed : new double[]{permittedKmh, targetKmh, serviceInterventionKmh, emergencyInterventionKmh}) {
            if (!Double.isFinite(speed) || speed < 0 && speed != -1) {
                throw new IllegalArgumentException("Invalid DMI speed reading");
            }
        }
        if (permittedKmh >= 0 && (serviceInterventionKmh >= 0 && serviceInterventionKmh < permittedKmh
                || emergencyInterventionKmh >= 0 && emergencyInterventionKmh < permittedKmh)
                || serviceInterventionKmh >= 0 && emergencyInterventionKmh >= 0
                && emergencyInterventionKmh < serviceInterventionKmh) {
            throw new IllegalArgumentException("DMI intervention thresholds are out of order");
        }
    }

    public static DmiSpeedReadings fromGuidance(DmiGuidance.Resolved resolved) {
        var data = resolved.data();
        return forCtcs(data.mode(), data.ctcs().code(), resolved.safetySpeed());
    }

    static DmiSpeedReadings forCtcs(DmiState.Mode mode, CtcsProfile.Code code, SafetySpeed safety) {
        return usesShortMarker(mode, code) ? limited(safety.permittedKmh()) : fromSafetySpeed(safety);
    }

    private static boolean usesShortMarker(DmiState.Mode mode, CtcsProfile.Code code) {
        return mode == DmiState.Mode.SHUNTING || code == CtcsProfile.Code.UNKNOWN || code == CtcsProfile.Code.NO_CODE;
    }

    /** One train snapshot can serve both normal and shunting desks. Retain its unmodified route. */
    static DmiSpeedReadings forDesk(DmiState data, DmiState.Mode mode) {
        var readings = data.speedReadings();
        if (mode == data.mode()) return readings;
        if (mode == DmiState.Mode.SHUNTING && readings != null && readings.hasPermittedSpeed()) {
            return limited(readings.permittedKmh());
        }
        // Switching between normal manual and automatic driving keeps the supplied readings.
        if (mode != DmiState.Mode.SHUNTING && data.mode() != DmiState.Mode.SHUNTING && readings != null)
            return readings;
        return forCtcs(mode, data.ctcs().code(), data.ctcs().safetySpeed(data.target(),
                data.lineLimitKmh(), data.limits(), data.serviceDeceleration()));
    }

    /** Restrict the CTCS plan on the display without feeding a desk-specific limit back to ATO. */
    static double displayLimitKmh(DmiState data, double lineLimitKmh) {
        boolean limited = usesShortMarker(data.mode(), data.ctcs().code())
                && (data.speedReadings() == null || data.speedReadings().monitor() == Monitor.LIMITED);
        return limited ? limitedSpeed(lineLimitKmh) : lineLimitKmh;
    }

    private static double limitedSpeed(double speed) {
        return speed < 0 ? LIMITED_KMH : Math.min(speed, LIMITED_KMH);
    }

    /** CTCS2-200H B2 short marker. Keep stricter permissions, including a zero-speed target. */
    static DmiSpeedReadings limited(double speed) {
        double permitted = limitedSpeed(speed);
        return new DmiSpeedReadings(Monitor.LIMITED, permitted, -1,
                permitted + SERVICE_MARGIN_KMH, permitted + EMERGENCY_MARGIN_KMH);
    }

    public static DmiSpeedReadings fromSafetySpeed(SafetySpeed safety) {
        double permitted = safety.permittedKmh();
        if (permitted < 0) return NONE;
        return new DmiSpeedReadings(safety.targetMonitoring() ? Monitor.TSM : Monitor.CSM, permitted,
                safety.target() == null ? -1 : safety.target().speedKmh(),
                permitted + SERVICE_MARGIN_KMH, permitted + EMERGENCY_MARGIN_KMH);
    }

    public boolean hasPermittedSpeed() { return monitor != Monitor.NONE && permittedKmh >= 0; }
    public boolean fullMonitoring() { return monitor == Monitor.CSM || monitor == Monitor.TSM; }

    public Status status(double speedKmh) {
        if (!hasPermittedSpeed() || speedKmh <= permittedKmh) return Status.NORMAL;
        double first = serviceInterventionKmh >= 0 ? serviceInterventionKmh : emergencyInterventionKmh;
        return first >= 0 && speedKmh >= first ? Status.INTERVENTION : Status.OVERSPEED;
    }

    public double displayedInterventionKmh(double speedKmh) {
        return switch (status(speedKmh)) {
            case NORMAL -> -1;
            case OVERSPEED -> serviceInterventionKmh >= 0 ? serviceInterventionKmh : emergencyInterventionKmh;
            case INTERVENTION -> emergencyInterventionKmh >= 0 ? emergencyInterventionKmh : serviceInterventionKmh;
        };
    }
}
