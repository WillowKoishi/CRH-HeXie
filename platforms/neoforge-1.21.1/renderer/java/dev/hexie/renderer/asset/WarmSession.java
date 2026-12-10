package dev.hexie.renderer.asset;

import dev.hexie.renderer.parse.IndexedLodMesh;
import dev.hexie.renderer.parse.StickerModifiedModelCache;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Unified MC-instance-wide asynchronous prewarm coordinator.
 * Consolidates {@link ClientAssetCatalog}, {@link StickerModifiedModelCache}, and {@link IndexedLodMesh}
 * disk prewarming into one deduplicated background session triggered on client startup and world/server join.
 */
public final class WarmSession {
    private static final AtomicBoolean STARTED = new AtomicBoolean(false);
    private static final AtomicBoolean COMPLETED = new AtomicBoolean(false);
    private static final AtomicInteger CATALOG_ENTRIES = new AtomicInteger();

    private WarmSession() {}

    /** Starts the single instance-wide asynchronous disk prewarm across all shared asset stores. */
    public static void startAsync() {
        if (!STARTED.compareAndSet(false, true)) return;
        AssetScheduler.submitIo(() -> {
            try {
                ClientAssetCatalog.ensureIndexLoaded();
                CATALOG_ENTRIES.set(ClientAssetCatalog.entryCount());
                StickerModifiedModelCache.prewarmFromDiskAsync();
                IndexedLodMesh.prewarmDiskCacheAsync();
            } finally {
                COMPLETED.set(true);
            }
        });
    }

    /** Re-scans newly persisted catalog entries on subsequent world/server joins (append-only, never evicts). */
    public static void ensureWarmOnWorldJoin() {
        if (!STARTED.get()) {
            startAsync();
            return;
        }
        AssetScheduler.submitIo(() -> {
            ClientAssetCatalog.ensureIndexLoaded();
            CATALOG_ENTRIES.set(ClientAssetCatalog.entryCount());
        });
    }

    public static boolean isCompleted() {
        return COMPLETED.get();
    }

    public static int catalogEntryCount() {
        return CATALOG_ENTRIES.get();
    }
}
