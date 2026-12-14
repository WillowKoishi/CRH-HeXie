package willow.train.hexie.custom.asset;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * An ordered transfer lane for a play connection. A worker prepares a small window of frames.
 * Only drain() runs the callbacks that touch the game or the network.
 */
public final class AssetTransferQueue implements AutoCloseable {
    private static final int WINDOW = 8;
    private static final int MAX_JOBS = 512;
    private static final int MAX_BUFFERED_BYTES = 64 * 1024 * 1024;
    private static final System.Logger LOG = System.getLogger(AssetTransferQueue.class.getName());

    public record Frame(int bytes, Runnable dispatch) {
        public static Frame action(Runnable action) { return new Frame(0, action); }
    }

    private record Job(String key, int weight, Supplier<Stream<Frame>> prepare, Runnable failed) {}
    private record Ready(Frame frame, Job job, boolean last) {}
    private final Set<Job> failed = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    /** Share the admission limit across independent outbound lanes of one connection. */
    public static final class Budget {
        private int jobs;
        private int buffered;

        private synchronized boolean reserve(int weight) {
            if (weight < 0 || weight > MAX_BUFFERED_BYTES - buffered || jobs >= MAX_JOBS) return false;
            buffered += weight;
            jobs++;
            return true;
        }

        private synchronized void release(int weight) {
            jobs--;
            buffered -= weight;
        }
    }

    private final Budget budget;
    private final Executor executor;
    private final ArrayDeque<Job> pending = new ArrayDeque<>();
    private final ArrayDeque<Ready> ready = new ArrayDeque<>();
    private final Set<String> keys = new HashSet<>();
    private boolean running;
    private boolean closed;
    private Iterator<Frame> current;

    public AssetTransferQueue(Executor executor) {
        this(executor, new Budget());
    }

    public AssetTransferQueue(Executor executor, Budget budget) {
        this.budget = budget;
        this.executor = executor;
    }

    /** A key remains reserved until the final frame is dispatched, including while reading disk. */
    public synchronized boolean submit(String key, int weight, Supplier<Stream<Frame>> prepare) {
        return submit(key, weight, prepare, () -> {});
    }

    public synchronized boolean submit(String key, int weight, Supplier<Stream<Frame>> prepare, Runnable onFailure) {
        if (closed) return false;
        if (key != null && keys.contains(key)) return true;
        if (!budget.reserve(weight)) {
            LOG.log(System.Logger.Level.WARNING, "Asset transfer backlog full");
            return false;
        }
        if (key != null) keys.add(key);
        pending.add(new Job(key, weight, prepare, onFailure));
        start();
        return true;
    }

    /** Preserve ordering between an upload and the edit referencing that upload. */
    public boolean afterPending(Runnable action) {
        return afterPending(0, action, () -> {});
    }

    public boolean afterPending(int weight, Runnable action, Runnable onFailure) {
        synchronized (this) {
            if (closed) return false;
            if (!pending.isEmpty() || !ready.isEmpty()) {
                return submit(null, weight, () -> Stream.of(Frame.action(action)), onFailure);
            }
        }
        action.run();
        return true;
    }

    private void start() {
        if (closed || running || pending.isEmpty() || ready.size() >= WINDOW) return;
        running = true;
        executor.execute(this::prepare);
    }

    private void prepare() {
        for (;;) {
            Job job;
            Iterator<Frame> frames;
            synchronized (this) {
                if (closed || pending.isEmpty() || ready.size() >= WINDOW) {
                    running = false;
                    return;
                }
                job = pending.getFirst();
                frames = current;
            }
            Frame frame = null;
            boolean done = true;
            try {
                if (frames == null) frames = job.prepare().get().iterator();
                if (frames.hasNext()) {
                    frame = frames.next();
                    done = !frames.hasNext();
                }
            } catch (RuntimeException ex) {
                LOG.log(System.Logger.Level.WARNING, "Cannot prepare asset transfer", ex);
                frame = Frame.action(job.failed());
                done = true;
            }
            synchronized (this) {
                if (closed) return;
                current = done ? null : frames;
                if (done) pending.removeFirst();
                if (frame != null) ready.add(new Ready(frame, job, done));
                else release(job);
            }
        }
    }

    private void release(Job job) {
        budget.release(job.weight());
        if (job.key() != null) keys.remove(job.key());
    }

    /** Never wait on the worker and never spend the next tick's byte budget. */
    public int drain(int byteBudget, int frameBudget) {
        int sent = 0;
        for (int i = 0; i < frameBudget; i++) {
            int bytes = drainOne(byteBudget - sent);
            if (bytes < 0) break;
            sent += bytes;
        }
        return sent;
    }

    /** Zero is a dispatched ordering callback. A negative result means no frame fit. */
    public int drainOne(int remaining) {
        Ready head;
        synchronized (this) {
            head = ready.peek();
            if (head == null || head.frame().bytes() > remaining) return -1;
            ready.removeFirst();
            if (head.last()) release(head.job());
            start();
        }
        if (failed.contains(head.job())) {
            if (head.last()) failed.remove(head.job());
            return 0;
        }
        try {
            head.frame().dispatch().run();
        } catch (RuntimeException ex) {
            LOG.log(System.Logger.Level.WARNING, "Cannot dispatch asset transfer", ex);
            if (!head.last()) failed.add(head.job());
            head.job().failed().run();
        }
        return head.frame().bytes();
    }

    public synchronized boolean contains(String key) {
        return keys.contains(key);
    }

    public synchronized boolean isIdle() {
        return pending.isEmpty() && ready.isEmpty();
    }

    @Override
    public synchronized void close() {
        closed = true;
        for (Job job : pending) release(job);
        for (Ready queued : ready) if (queued.last()) release(queued.job());
        failed.clear();
        pending.clear();
        ready.clear();
        keys.clear();
        current = null;
    }
}
