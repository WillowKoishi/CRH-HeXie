package willow.train.hexie.track.spi;

import java.util.Map;
import java.util.Objects;
import willow.train.hexie.track.engine.Id;

/**
 * Two-layer international signal state model (SPI #3):
 * <ul>
 *   <li>Layer 1: country-agnostic physical safety envelope ({@code clearance}, {@code ceilingSpeedMps},
 *       {@code targetSpeedMps}, {@code targetDistanceM}, {@code movementAuthorityM}) consumed by universal
 *       train physics, ATP, and AI.</li>
 *   <li>Layer 2: open native system payload ({@code systemId}, {@code aspectCode}, {@code attributes})
 *       losslessly forwarded to system-specific DMIs (CTCS, PZB/Ks, ATS-P, AWS, Create/MTR, etc.).</li>
 * </ul>
 */
public record SignalState(
        long signalId,
        ClearanceKind clearance,
        double ceilingSpeedMps,
        double targetSpeedMps,
        double targetDistanceM,
        double movementAuthorityM,
        Id systemId,
        String aspectCode,
        Map<String, String> attributes) {

    public enum ClearanceKind {
        CLEAR,
        RESTRICTED_SPEED,
        APPROACH_STOP,
        STOP,
        SHUNT_PERMITTED,
        UNKNOWN
    }

    public SignalState {
        clearance = clearance == null ? ClearanceKind.UNKNOWN : clearance;
        validateNonNegativeOrNaN("ceilingSpeedMps", ceilingSpeedMps);
        validateNonNegativeOrNaN("targetSpeedMps", targetSpeedMps);
        validateNonNegativeOrNaN("targetDistanceM", targetDistanceM);
        validateNonNegativeOrNaN("movementAuthorityM", movementAuthorityM);
        Objects.requireNonNull(systemId, "systemId");
        aspectCode = aspectCode == null ? "" : aspectCode;
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }

    private static void validateNonNegativeOrNaN(String name, double value) {
        if (!Double.isNaN(value) && (!Double.isFinite(value) || value < 0.0)) {
            throw new IllegalArgumentException(name + " must be NaN or non-negative finite: " + value);
        }
    }
}
