package willow.train.hexie.mc.neoforge1211.host;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * MC-thread budgeted model capture queue ({@code <= 0.40 ms/frame}).
 * Extracts immutable capture payloads strictly on the Minecraft client thread (never leaking
 * {@code ClientLevel}, live {@code BlockEntity}, or mutable {@code ModelData} off-thread),
 * then hands compilation off to a bounded daemon compute pool.
 */
public final class ModelCaptureQueue {
    public static final long MAX_CAPTURE_BUDGET_NS = 400_000L; // 0.40 ms/frame cap
    private static final AtomicInteger THREAD_SEQ = new AtomicInteger();
    private static final ExecutorService COMPUTE_POOL = Executors.newFixedThreadPool(
            Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 2)),
            r -> {
                Thread t = new Thread(r, "HeXie-CaptureCompute-" + THREAD_SEQ.incrementAndGet());
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

    private record CaptureTask<T>(Object key, Supplier<T> mcThreadCapture, int computePriority, Consumer<T> offThreadCompile) {
        void execute() {
            T captured = mcThreadCapture.get();
            if (captured != null && offThreadCompile != null) {
                COMPUTE_POOL.execute(() -> offThreadCompile.accept(captured));
            }
        }
    }

    private final ArrayDeque<CaptureTask<?>> queue = new ArrayDeque<>(64);
    private final Set<Object> queuedKeys = new HashSet<>(64);

    public synchronized <T> void enqueue(Object key, Supplier<T> mcThreadCapture,
                                         int computePriority, Consumer<T> offThreadCompile) {
        if (key == null || mcThreadCapture == null) return;
        if (!queuedKeys.add(key)) return;
        queue.addLast(new CaptureTask<>(key, mcThreadCapture, computePriority, offThreadCompile));
    }

    /** Pumps queued MC-thread captures strictly within the {@code 0.40 ms} per-frame budget. */
    public int pumpOnMcThread() {
        long deadline = System.nanoTime() + MAX_CAPTURE_BUDGET_NS;
        int executed = 0;
        while (true) {
            CaptureTask<?> task;
            synchronized (this) {
                task = queue.pollFirst();
                if (task != null) queuedKeys.remove(task.key());
            }
            if (task == null) break;
            task.execute();
            executed++;
            if (System.nanoTime() >= deadline) break;
        }
        return executed;
    }

    public synchronized void clear() {
        queue.clear();
        queuedKeys.clear();
    }
}
