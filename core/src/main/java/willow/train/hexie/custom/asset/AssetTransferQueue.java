package willow.train.hexie.custom.asset;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * One ordered lane per play connection. A worker prepares a small window of frames.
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

    private record Job(String key, int weight, Supplier<Stream<Frame>> prepare) {}
    private record Ready(Frame frame, Job completed) {}

    private final Executor executor;
    private final ArrayDeque<Job> pending = new ArrayDeque<>();
    private final ArrayDeque<Ready> ready = new ArrayDeque<>();
    private final Set<String> keys = new HashSet<>();
    private int buffered;
    private boolean running;
    private boolean closed;
    private Iterator<Frame> current;

    public AssetTransferQueue(Executor executor) {
        this.executor = executor;
    }

    /** A key remains reserved until the final frame is dispatched, including while reading disk. */
    public synchronized boolean submit(String key, int weight, Supplier<Stream<Frame>> prepare) {
        if (closed) return false;
        if (key != null && keys.contains(key)) return true;
        if (weight < 0 || weight > MAX_BUFFERED_BYTES - buffered || pending.size() >= MAX_JOBS) {
            LOG.log(System.Logger.Level.WARNING, "Asset transfer backlog full");
            return false;
        }
        if (key != null) keys.add(key);
        buffered += weight;
        pending.add(new Job(key, weight, prepare));
        start();
        return true;
    }

    /** Preserve ordering between an upload and the edit referencing that upload. */
    public void afterPending(Runnable action) {
        synchronized (this) {
            if (closed) return;
            if (!pending.isEmpty() || !ready.isEmpty()) {
                submit(null, 0, () -> Stream.of(Frame.action(action)));
                return;
            }
        }
        action.run();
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
            }
            synchronized (this) {
                if (closed) return;
                current = done ? null : frames;
                if (done) pending.removeFirst();
                if (frame != null) ready.add(new Ready(frame, done ? job : null));
                else release(job);
            }
        }
    }

    private void release(Job job) {
        buffered -= job.weight();
        if (job.key() != null) keys.remove(job.key());
    }

    /** Never wait on the worker and never spend the next tick's byte budget. */
    public int drain(int byteBudget, int frameBudget) {
        int sent = 0;
        for (int i = 0; i < frameBudget; i++) {
            Frame frame;
            synchronized (this) {
                Ready head = ready.peek();
                if (head == null || head.frame().bytes() > byteBudget - sent) break;
                frame = ready.removeFirst().frame();
                if (head.completed() != null) release(head.completed());
                start();
            }
            sent += frame.bytes();
            try {
                frame.dispatch().run();
            } catch (RuntimeException ex) {
                LOG.log(System.Logger.Level.WARNING, "Cannot dispatch asset transfer", ex);
            }
        }
        return sent;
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
        pending.clear();
        ready.clear();
        keys.clear();
        buffered = 0;
        current = null;
    }
}
