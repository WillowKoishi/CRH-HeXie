package willow.train.hexie.mc.neoforge1211.consist;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One disk/bake worker. Promote an existing queued job when a train comes into view. */
final class CarriageWorkQueue {
    private static final Logger LOGGER = LoggerFactory.getLogger("HeXie-CarriagePrefetch");
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, new PriorityBlockingQueue<>(), runnable -> {
                Thread thread = new Thread(runnable, "HeXie-CarriagePrefetchBake");
                thread.setDaemon(true);
                return thread;
            });
    private final Map<Key, Task> pending = new HashMap<>();
    private long nextOrder;

    sealed interface Key {}
    record Seed(UUID carriage) implements Key {}
    record Interest(UUID carriage, long sequence) implements Key {}
    record Bake(UUID carriage, long sequence, long revision) implements Key {}

    synchronized boolean seeding(UUID carriage) {
        return pending.containsKey(new Seed(carriage));
    }

    synchronized void submit(Key key, boolean priority, Runnable work) {
        Task task = pending.get(key);
        if (task != null) {
            // A running job has already left the queue and must never be run twice.
            if (priority && !task.priority && worker.remove(task)) {
                task.priority = true;
                worker.execute(task);
            }
            return;
        }
        task = new Task(key, priority, nextOrder++, work);
        pending.put(key, task);
        worker.execute(task);
    }

    /** Discard queued work on disconnect. An already running job checks the session before publishing. */
    synchronized void clear() {
        worker.getQueue().clear();
        pending.clear();
    }

    private final class Task implements Runnable, Comparable<Task> {
        private final Key key;
        private boolean priority;
        private final long order;
        private final Runnable work;

        Task(Key key, boolean priority, long order, Runnable work) {
            this.key = key;
            this.priority = priority;
            this.order = order;
            this.work = work;
        }

        @Override
        public int compareTo(Task other) {
            return priority == other.priority ? Long.compare(order, other.order) : priority ? -1 : 1;
        }

        @Override
        public void run() {
            try {
                work.run();
            } catch (RuntimeException failure) {
                LOGGER.warn("Failed to prepare carriage {}", key, failure);
            } finally {
                synchronized (CarriageWorkQueue.this) {
                    pending.remove(key, this);
                }
            }
        }
    }
}
