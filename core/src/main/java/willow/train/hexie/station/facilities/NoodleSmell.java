package willow.train.hexie.station.facilities;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** A carriage is the entire scent domain, independent of seats, coordinates or train membership. */
public final class NoodleSmell {
    public static final int DURATION = 60 * 20;
    private final Map<UUID, Long> until = new HashMap<>();

    public void bite(UUID carriage, long tick) {
        if (carriage != null) until.put(carriage, tick + DURATION);
    }

    public int remaining(UUID carriage, long tick) {
        return (int)Math.max(0, until.getOrDefault(carriage,tick) - tick);
    }

    public void expire(long tick) { until.values().removeIf(end -> end <= tick); }
    public boolean active() { return !until.isEmpty(); }
    public void clear() { until.clear(); }
}
