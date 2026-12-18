package willow.train.hexie.render.scene;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

/** Latest pose batch per source, consumed by the renderer for the current frame. */
public final class SceneTxnQueue {
    private static final ConcurrentHashMap<String, PoseBatch> LATEST_POSE_BATCHES = new ConcurrentHashMap<>();

    private SceneTxnQueue() {}

    public static void submitPoseBatch(PoseBatch batch) {
        if (batch != null) {
            LATEST_POSE_BATCHES.put(batch.sourceId(), batch);
        }
    }

    public static PoseBatch poseBatchFor(String sourceId) {
        return sourceId == null ? null : LATEST_POSE_BATCHES.get(sourceId);
    }

    public static void forEachPoseBatch(Consumer<PoseBatch> consumer) {
        for (PoseBatch batch : LATEST_POSE_BATCHES.values()) {
            if (batch.count() > 0) {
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
        LATEST_POSE_BATCHES.clear();
        LegacyTransactions.PENDING.clear();
    }

    // Structural edits now arrive in RenderSubmission. Keep the old FIFO for paired external callers.
    private static final class LegacyTransactions {
        static final ConcurrentLinkedQueue<SceneTxn> PENDING = new ConcurrentLinkedQueue<>();
    }

    /** @deprecated The built-in renderer only consumes pose batches from this queue. */
    @Deprecated
    public static void submitTransaction(SceneTxn txn) {
        if (txn != null && !txn.operations().isEmpty()) LegacyTransactions.PENDING.add(txn);
    }

    /** @deprecated Compatibility with explicit consumers of {@link #submitTransaction(SceneTxn)}. */
    @Deprecated
    public static void drainTransactions(Consumer<SceneTxn> consumer) {
        SceneTxn txn;
        while ((txn = LegacyTransactions.PENDING.poll()) != null) consumer.accept(txn);
    }
}
