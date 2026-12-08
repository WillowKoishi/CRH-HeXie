package willow.train.hexie.track.spi;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Vehicle track compatibility profile used across nearest-edge lookup, deployment selection,
 * route search, and turnout continuation to support nested/dual-gauge and variable-gauge rolling stock.
 */
public record VehicleTrackProfile(
        Set<Integer> supportedGaugesMm,
        Set<EdgeAttributes.Electrification> requiredElectrifications) {

    public static final VehicleTrackProfile STANDARD_1435 =
            new VehicleTrackProfile(Set.of(EdgeAttributes.STANDARD_GAUGE_MM), Set.of());

    public VehicleTrackProfile {
        supportedGaugesMm = supportedGaugesMm == null ? Set.of() : Set.copyOf(supportedGaugesMm);
        if (supportedGaugesMm.isEmpty()) {
            throw new IllegalArgumentException("supportedGaugesMm must contain at least one gauge");
        }
        for (Integer gauge : supportedGaugesMm) {
            if (gauge <= 0) {
                throw new IllegalArgumentException("Gauge must be positive mm: " + gauge);
            }
        }
        requiredElectrifications = requiredElectrifications == null
                ? Set.of()
                : Set.copyOf(requiredElectrifications);
    }

    /** Convenience factory for vehicles supporting one or more gauges without electrification restriction. */
    public static VehicleTrackProfile ofGauges(int... gaugesMm) {
        if (gaugesMm == null || gaugesMm.length == 0) {
            throw new IllegalArgumentException("At least one gauge must be provided");
        }
        Set<Integer> gauges = new LinkedHashSet<>(gaugesMm.length);
        for (int g : gaugesMm) {
            gauges.add(g);
        }
        return new VehicleTrackProfile(gauges, Set.of());
    }

    /**
     * Checks whether this vehicle profile can traverse an edge with the given {@link EdgeAttributes}.
     * Gauge must be in {@link #supportedGaugesMm()}; if {@link #requiredElectrifications()} is non-empty,
     * the edge's electrification must also match.
     */
    public boolean supports(EdgeAttributes attrs) {
        EdgeAttributes effective = attrs == null ? EdgeAttributes.DEFAULT : attrs;
        if (!supportedGaugesMm.contains(effective.gaugeMm())) {
            return false;
        }
        if (!requiredElectrifications.isEmpty()
                && !requiredElectrifications.contains(effective.electrification())) {
            return false;
        }
        return true;
    }
}
