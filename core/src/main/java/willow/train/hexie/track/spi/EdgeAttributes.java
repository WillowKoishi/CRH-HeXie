package willow.train.hexie.track.spi;

import java.util.Set;
import willow.train.hexie.track.engine.Direction;

/**
 * Backend-neutral track edge attributes (SPI #1).
 *
 * <p>Unset numeric limits use {@link Double#NaN}. Default standard-gauge un-electrified bidirectional
 * attributes are provided via {@link #DEFAULT}.
 */
public record EdgeAttributes(
        double maxSpeedMps,
        TravelRule travelRule,
        Electrification electrification,
        double overheadWireHeightM,
        int gaugeMm,
        String lineId,
        Set<Long> conflictGroupIds,
        Set<String> tags) {

    public enum Electrification {
        NONE,
        AC_25KV,
        AC_15KV,
        DC_3000V,
        DC_1500V,
        DC_750V_THIRD_RAIL,
        CUSTOM
    }

    public enum TravelRule {
        BIDIRECTIONAL,
        FORWARD_ONLY,
        BACKWARD_ONLY
    }

    public static final int STANDARD_GAUGE_MM = 1435;

    public static final EdgeAttributes DEFAULT = new EdgeAttributes(
            Double.NaN,
            TravelRule.BIDIRECTIONAL,
            Electrification.NONE,
            Double.NaN,
            STANDARD_GAUGE_MM,
            "",
            Set.of(),
            Set.of());

    public EdgeAttributes {
        if (!Double.isNaN(maxSpeedMps) && (!Double.isFinite(maxSpeedMps) || maxSpeedMps <= 0.0)) {
            throw new IllegalArgumentException("maxSpeedMps must be NaN or positive finite: " + maxSpeedMps);
        }
        travelRule = travelRule == null ? TravelRule.BIDIRECTIONAL : travelRule;
        electrification = electrification == null ? Electrification.NONE : electrification;
        if (!Double.isNaN(overheadWireHeightM)
                && (!Double.isFinite(overheadWireHeightM) || overheadWireHeightM <= 0.0)) {
            throw new IllegalArgumentException(
                    "overheadWireHeightM must be NaN or positive finite: " + overheadWireHeightM);
        }
        if (gaugeMm <= 0) {
            throw new IllegalArgumentException("gaugeMm must be positive: " + gaugeMm);
        }
        lineId = lineId == null ? "" : lineId;
        conflictGroupIds = conflictGroupIds == null ? Set.of() : Set.copyOf(conflictGroupIds);
        tags = tags == null ? Set.of() : Set.copyOf(tags);
    }

    public boolean hasSpeedLimit() {
        return Double.isFinite(maxSpeedMps) && maxSpeedMps > 0.0;
    }

    public boolean hasOverheadWire() {
        return Double.isFinite(overheadWireHeightM) && overheadWireHeightM > 0.0;
    }

    public boolean allowsDirection(Direction direction) {
        if (direction == null) return false;
        return switch (travelRule) {
            case BIDIRECTIONAL -> true;
            case FORWARD_ONLY -> direction == Direction.FORWARD;
            case BACKWARD_ONLY -> direction == Direction.BACKWARD;
        };
    }

    /** Returns {@code true} if this edge shares at least one physical clearance conflict group with {@code other}. */
    public boolean conflictsWith(EdgeAttributes other) {
        if (other == null || conflictGroupIds.isEmpty() || other.conflictGroupIds.isEmpty()) {
            return false;
        }
        for (Long id : conflictGroupIds) {
            if (other.conflictGroupIds.contains(id)) {
                return true;
            }
        }
        return false;
    }
}
