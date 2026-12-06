package willow.train.hexie.core.util.general;

import java.util.*;
import java.util.function.Predicate;

/** Missing requests remain queued during cooldown and after lost, invalid or absent replies. */
public final class BlobRequestQueue {
    private static final long INITIAL_RETRY_MS = 3000L;
    private static final long MAX_RETRY_MS = 60000L;
    private static final class Request { long nextAttempt; int attempts; }
    private final Map<String, Request> requests = new LinkedHashMap<>();
    public synchronized void enqueue(String hash) {
        if (ContentAddressedBlobStore.validHash(hash)) requests.computeIfAbsent(hash, ignored -> new Request());
    }
    public synchronized List<String> poll(long now, int limit, Predicate<String> available) {
        List<String> batch = new ArrayList<>();
        var it = requests.entrySet().iterator();
        while (it.hasNext() && batch.size() < limit) {
            var entry = it.next();
            Request request = entry.getValue();
            if (now < request.nextAttempt) continue;
            if (available.test(entry.getKey())) { it.remove(); continue; }
            batch.add(entry.getKey());
            request.nextAttempt = now + Math.min(MAX_RETRY_MS, INITIAL_RETRY_MS << Math.min(request.attempts++, 5));
        }
        return List.copyOf(batch);
    }
    public synchronized void complete(String hash) { requests.remove(hash); }
    public synchronized void clear() { requests.clear(); }
}
