package willow.train.hexie.track.graph;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;

/** A failed sample waits one extra edit batch per attempt. No successful samples are queued. */
public final class TrackSampleRetries<T> {
    private record Pending<T>(T source, long attempts, long due) {}

    private final Map<Long, Pending<T>> pending = new HashMap<>();
    private long batch;

    public boolean failed(long id, T source) {
        Pending<T> previous = pending.get(id);
        long attempts = previous == null ? 1 : previous.attempts + 1;
        pending.put(id, new Pending<>(source, attempts, batch + attempts));
        return previous == null;
    }

    public boolean discard(long id) {
        return pending.remove(id) != null;
    }

    public boolean isEmpty() {
        return pending.isEmpty();
    }

    public void collectDue(BiConsumer<Long, T> collect) {
        batch++;
        pending.forEach((id, item) -> {
            if (item.due <= batch) collect.accept(id, item.source);
        });
    }
}
