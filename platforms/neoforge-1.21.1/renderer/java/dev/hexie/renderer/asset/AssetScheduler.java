package dev.hexie.renderer.asset;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Multi-pool priority asset scheduler enforcing strict thread isolation:
 * <ul>
 *   <li><b>I/O Pool (2 threads)</b>: disk catalog reads/writes without blocking compute or GL.</li>
 *   <li><b>CPU Compute Pool ({@code max(1, min(4, cores - 2))} threads)</b>: priority-ordered
 *       ({@link #PRIORITY_VISIBLE_AHEAD} &gt; {@link #PRIORITY_CONFIRMED_EDIT} &gt; {@link #PRIORITY_PREWARM})
 *       CSG cutting, vertex indexing/LOD, and canonical hashing.</li>
 *   <li><b>Single-producer in-flight deduplication</b> by {@link AssetId}.</li>
 *   <li><b>Isolated Transient Lane</b>: latest-wins preview execution for Gizmo dragging; never touches
 *       persistent RAM caches or {@link ClientAssetCatalog}.</li>
 * </ul>
 */
public final class AssetScheduler {
    public static final int PRIORITY_VISIBLE_AHEAD = 0;
    public static final int PRIORITY_CONFIRMED_EDIT = 1;
    public static final int PRIORITY_PREWARM = 2;

    private static final AtomicLong SEQ = new AtomicLong();
    private static final AtomicInteger IO_TID = new AtomicInteger(1);
    private static final AtomicInteger CPU_TID = new AtomicInteger(1);

    private static final ExecutorService IO_POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "HeXie-AssetIO-" + IO_TID.getAndIncrement());
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    private static final int CPU_THREADS = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 2));
    private static final ThreadPoolExecutor COMPUTE_POOL = new ThreadPoolExecutor(
            CPU_THREADS, CPU_THREADS,
            60L, TimeUnit.SECONDS,
            new PriorityBlockingQueue<>(),
            r -> {
                Thread t = new Thread(r, "HeXie-AssetCompute-" + CPU_TID.getAndIncrement());
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

    private static final ConcurrentHashMap<AssetId, CompletableFuture<?>> IN_FLIGHT = new ConcurrentHashMap<>(128);
    private static final ConcurrentHashMap<Object, AtomicLong> TRANSIENT_GENERATIONS = new ConcurrentHashMap<>(16);

    private static final class PriorityTask implements Runnable, Comparable<PriorityTask> {
        final int priority;
        final long seq;
        final Runnable body;

        PriorityTask(int priority, Runnable body) {
            this.priority = priority;
            this.seq = SEQ.getAndIncrement();
            this.body = body;
        }

        @Override
        public void run() {
            body.run();
        }

        @Override
        public int compareTo(PriorityTask o) {
            int c = Integer.compare(this.priority, o.priority);
            return c != 0 ? c : Long.compare(this.seq, o.seq);
        }
    }

    private AssetScheduler() {}

    public static void submitIo(Runnable task) {
        if (task != null) IO_POOL.execute(task);
    }

    public static void submitCompute(int priority, Runnable task) {
        if (task != null) COMPUTE_POOL.execute(new PriorityTask(priority, task));
    }

    /**
     * Single-producer asynchronous asset compilation deduplicated by {@link AssetId}.
     * Callers on the GL render thread MUST poll {@link CompletableFuture#getNow(Object)} rather than calling {@code join()}.
     */
    @SuppressWarnings("unchecked")
    public static <T> CompletableFuture<T> getOrSchedule(AssetId id, int priority, Supplier<T> producer) {
        if (id == null || producer == null) return CompletableFuture.completedFuture(null);
        CompletableFuture<T> existing = (CompletableFuture<T>) IN_FLIGHT.get(id);
        if (existing != null) return existing;

        CompletableFuture<T> own = new CompletableFuture<>();
        CompletableFuture<?> race = IN_FLIGHT.putIfAbsent(id, own);
        if (race != null) return (CompletableFuture<T>) race;

        submitCompute(priority, () -> {
            try {
                own.complete(producer.get());
            } catch (Throwable t) {
                own.completeExceptionally(t);
            } finally {
                IN_FLIGHT.remove(id, own);
            }
        });
        return own;
    }

    /** Non-blocking poll for whether an in-flight asset compilation is already finished. */
    @SuppressWarnings("unchecked")
    public static <T> T pollInFlight(AssetId id) {
        CompletableFuture<T> f = (CompletableFuture<T>) IN_FLIGHT.get(id);
        if (f != null && f.isDone() && !f.isCompletedExceptionally()) {
            return f.getNow(null);
        }
        return null;
    }

    /**
     * Latest-wins transient execution lane (e.g. Gizmo drag preview).
     * Automatically drops superseded drag frames and NEVER touches persistent RAM/disk caches.
     */
    public static <T> void submitTransient(Object laneKey, Supplier<T> compute, Consumer<T> onLatestReady) {
        if (laneKey == null || compute == null || onLatestReady == null) return;
        AtomicLong gen = TRANSIENT_GENERATIONS.computeIfAbsent(laneKey, k -> new AtomicLong());
        long myGen = gen.incrementAndGet();
        submitCompute(PRIORITY_VISIBLE_AHEAD, () -> {
            if (gen.get() != myGen) return;
            T result = compute.get();
            if (gen.get() == myGen) {
                onLatestReady.accept(result);
            }
        });
    }

    public static void clearTransientLane(Object laneKey) {
        if (laneKey != null) {
            AtomicLong gen = TRANSIENT_GENERATIONS.remove(laneKey);
            if (gen != null) gen.incrementAndGet();
        }
    }

    public static int inFlightCount() {
        return IN_FLIGHT.size();
    }
}
