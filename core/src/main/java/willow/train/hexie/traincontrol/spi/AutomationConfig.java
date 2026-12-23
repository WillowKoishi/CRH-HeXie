package willow.train.hexie.traincontrol.spi;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Persistent per-car choice. Schedules themselves stay in their native stores. */
public record AutomationConfig(boolean enabled, int priority, String scheduleSource,
                               String signalSource, String band) {
    public AutomationConfig {
        Objects.requireNonNull(scheduleSource);
        Objects.requireNonNull(signalSource);
        Objects.requireNonNull(band);
    }

    /** An empty consist has no owner. A disabled configuration still supplies its manual signal selection. */
    public record Selection(UUID carriageId, AutomationConfig config) {
        public static final Selection UNCONFIGURED = new Selection(null, null);
        public UUID owner() { return config != null && config.enabled ? carriageId : null; }
        public boolean allowsSchedule(String id) {
            return config == null || config.enabled && config.scheduleSource.equals(id);
        }
    }

    public static Selection select(Iterable<UUID> orderedCars, Map<UUID, AutomationConfig> configurations,
                                   UUID incumbent) {
        UUID bestCar = null;
        AutomationConfig best = null;
        for (UUID car : orderedCars) {
            AutomationConfig candidate = configurations.get(car);
            if (candidate == null) continue;
            if (best == null || candidate.enabled && !best.enabled
                    || candidate.enabled == best.enabled && (candidate.priority > best.priority
                    || candidate.priority == best.priority && car.equals(incumbent))) {
                bestCar = car;
                best = candidate;
            }
        }
        return best == null ? Selection.UNCONFIGURED : new Selection(bestCar, best);
    }
}
