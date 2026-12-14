package willow.train.hexie.custom.sticker;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;
import willow.train.hexie.custom.asset.ContentAddressedBlobStore;

/**
 * Pure-Java bounded server-side recovery tracker for missing sticker decal images.
 *
 * <p>Ensures the server only accepts {@code STICKER_IMAGE_RESTORE_C2S} payloads for SHA-256 digests
 * that the server explicitly requested as missing within {@value #REQUEST_EXPIRY_MS} ms, and throttles
 * registration of recovery attempts to at most once per {@value #REQUEST_COOLDOWN_MS} ms
 * per digest per dimension.
 */
public final class StickerImageRecovery {
    public static final long REQUEST_EXPIRY_MS = 300_000L; // 5 minutes
    public static final long REQUEST_COOLDOWN_MS = 30_000L; // 30 seconds
    public static final int MAX_TRACKED_PER_DIMENSION = 1024;
    private static final String DEFAULT_DIMENSION = "minecraft:overworld";

    private final LongSupplier clockMs;
    private final Map<String, Map<String, Long>> requestsByDimension = new HashMap<>();

    public StickerImageRecovery() {
        this(System::currentTimeMillis);
    }

    public StickerImageRecovery(LongSupplier clockMs) {
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
    }

    /**
     * Records a recovery request for {@code hash} in {@code dimensionId} if within bounds and past cooldown.
     *
     * @return {@code true} if a new recovery request was registered
     */
    public synchronized boolean beginRequest(String dimensionId, String hash) {
        if (!ContentAddressedBlobStore.validHash(hash)) {
            return false;
        }
        String dim = normalizeDimension(dimensionId);
        long now = clockMs.getAsLong();
        Map<String, Long> requests = requestsByDimension.computeIfAbsent(dim, ignored -> new LinkedHashMap<>());
        requests.entrySet().removeIf(entry -> now - entry.getValue() > REQUEST_EXPIRY_MS);
        if (requests.size() >= MAX_TRACKED_PER_DIMENSION) {
            return false;
        }
        Long previous = requests.get(hash);
        if (previous != null && now - previous < REQUEST_COOLDOWN_MS) {
            return false;
        }
        requests.put(hash, now);
        return true;
    }

    /** Returns {@code true} iff {@code hash} is currently awaited for restoration in {@code dimensionId}. */
    public synchronized boolean isExpected(String dimensionId, String hash) {
        if (!ContentAddressedBlobStore.validHash(hash)) {
            return false;
        }
        Map<String, Long> requests = requestsByDimension.get(normalizeDimension(dimensionId));
        if (requests == null) {
            return false;
        }
        Long requestedAt = requests.get(hash);
        return requestedAt != null && clockMs.getAsLong() - requestedAt < REQUEST_EXPIRY_MS;
    }

    /** Marks {@code hash} as successfully restored in {@code dimensionId}. */
    public synchronized void markCompleted(String dimensionId, String hash) {
        if (hash == null) {
            return;
        }
        String dim = normalizeDimension(dimensionId);
        Map<String, Long> requests = requestsByDimension.get(dim);
        if (requests != null) {
            requests.remove(hash);
            if (requests.isEmpty()) {
                requestsByDimension.remove(dim);
            }
        }
    }

    public synchronized void markCompletedEverywhere(String hash) {
        requestsByDimension.values().removeIf(requests -> {
            requests.remove(hash);
            return requests.isEmpty();
        });
    }

    public synchronized void clearDimension(String dimensionId) {
        requestsByDimension.remove(normalizeDimension(dimensionId));
    }

    public synchronized void clear() {
        requestsByDimension.clear();
    }

    private static String normalizeDimension(String dimensionId) {
        return (dimensionId == null || dimensionId.isBlank()) ? DEFAULT_DIMENSION : dimensionId.trim();
    }
}
