package willow.train.hexie.render.scene;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

/**
 * Lock-free incremental scene transaction &amp; pose stream bus bridging {@code :core} emitters
 * to the platform render consumer without full-scene per-frame rebuilds.
 */
public final class SceneTxnQueue {
    private static final ConcurrentLinkedQueue<SceneTxn> PENDING_TXNS = new ConcurrentLinkedQueue<>();
    private static final ConcurrentHashMap<String, PoseBatch> LATEST_POSE_BATCHES = new ConcurrentHashMap<>();

    private SceneTxnQueue() {}

    public static void submitTransaction(SceneTxn txn) {
        if (txn != null && !txn.operations().isEmpty()) {
            PENDING_TXNS.add(txn);
        }
    }

    public static void submitPoseBatch(PoseBatch batch) {
        if (batch != null) {
            LATEST_POSE_BATCHES.put(batch.sourceId(), batch);
        }
    }

    public static PoseBatch poseBatchFor(String sourceId) {
        return sourceId == null ? null : LATEST_POSE_BATCHES.get(sourceId);
    }

    public static void drainTransactions(Consumer<SceneTxn> consumer) {
        SceneTxn txn;
        while ((txn = PENDING_TXNS.poll()) != null) {
            consumer.accept(txn);
        }
    }

    public static void forEachPoseBatch(Consumer<PoseBatch> consumer) {
        for (PoseBatch batch : LATEST_POSE_BATCHES.values()) {
            if (batch != null && batch.count() > 0) {
                consumer.accept(batch);
            }
        }
    }

    public static void clearSource(String sourceId) {
        if (sourceId != null) {
            LATEST_POSE_BATCHES.remove(sourceId);
        }
    }

    public static void clearAll() {
        PENDING_TXNS.clear();
        LATEST_POSE_BATCHES.clear();
    }
}
