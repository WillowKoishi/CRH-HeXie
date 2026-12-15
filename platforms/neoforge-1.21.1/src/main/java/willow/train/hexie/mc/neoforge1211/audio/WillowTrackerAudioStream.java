package willow.train.hexie.mc.neoforge1211.audio;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import javax.sound.sampled.AudioFormat;
import net.minecraft.client.sounds.AudioStream;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.BufferUtils;
import willow.music.tracker.api.TrackerPlayer;

/**
 * {@link AudioStream} backed by {@link WillowTrackerPcmRenderer}, outputting 16-bit signed
 * little-endian PCM into Minecraft's native {@code SoundEngine} / OpenAL {@code Channel}.
 *
 * <p>All heavy WillowTracker DSP rendering runs asynchronously on a dedicated background
 * {@link Executor} into a bounded pre-rendered queue so {@link #read(int)} returns in O(1) on
 * Minecraft's single-threaded {@code Sound engine} thread without stalling {@code SoundEngine.play()}
 * on the client main thread.
 *
 * <p>The initial 4 buffers requested by {@code Channel.attachBufferStream} use progressive startup
 * durations ({@code 150ms + 200ms + 250ms + 400ms = 1.0s}) so playback begins with low latency while
 * steady-state playback transitions seamlessly to full 1-second buffers with multi-second headroom.
 */
public final class WillowTrackerAudioStream implements AudioStream {
    /** Progressive durations (ms) for the initial 4 OpenAL buffers to minimize startup latency. */
    static final int[] STARTUP_CHUNK_MILLIS = {150, 200, 250, 400};
    static final int STEADY_CHUNK_MILLIS = 1000;
    private static final int MAX_BUFFERED_CHUNKS = 5;
    private static final long UNDERRUN_WAIT_MILLIS = 10L;
    private static final int UNDERRUN_SILENCE_MILLIS = 50;

    private final WillowTrackerPcmRenderer renderer;
    private final AudioFormat format;
    @Nullable
    private final Executor renderExecutor;

    private final Object queueLock = new Object();
    private final Deque<ByteBuffer> readyChunks = new ArrayDeque<>(MAX_BUFFERED_CHUNKS);
    @Nullable
    private ByteBuffer pendingChunk;
    private int nextStartupChunkIndex;
    private boolean producerFinished;
    private boolean eofDelivered;
    private boolean everDeliveredAudio;
    private volatile boolean closed;

    /** Ensures at most one background render task accesses {@link #renderer} at a time. */
    private final AtomicBoolean refillScheduled = new AtomicBoolean(false);

    public WillowTrackerAudioStream(TrackerPlayer player, boolean stereo) {
        this(player, stereo, null);
    }

    public WillowTrackerAudioStream(
            TrackerPlayer player,
            boolean stereo,
            @Nullable Executor renderExecutor) {
        this.renderer = new WillowTrackerPcmRenderer(player, stereo);
        this.renderExecutor = renderExecutor;
        this.format = new AudioFormat(
                (float) renderer.sampleRate(),
                16,
                renderer.channels(),
                true,
                false);
    }

    @Override
    public AudioFormat getFormat() {
        return format;
    }

    /**
     * Returns {@code true} once the stream has been closed (either explicitly or by OpenAL
     * {@code Channel.destroy()} after all queued buffers finish playing), or immediately if the
     * underlying track produced zero audio before EOF.
     */
    public boolean isFinished() {
        if (closed) {
            return true;
        }
        synchronized (queueLock) {
            return eofDelivered && !everDeliveredAudio;
        }
    }

    /**
     * Pre-renders the initial progressive startup chunks on the calling background thread before
     * handing this stream to OpenAL's {@code Channel.attachBufferStream}, then kicks off async
     * steady-state prefetching.
     */
    public void prefillInitialBuffers(@Nullable BooleanSupplier cancelled) {
        for (int i = 0; i < STARTUP_CHUNK_MILLIS.length; i++) {
            if (closed || (cancelled != null && cancelled.getAsBoolean())) {
                return;
            }
            if (!produceOneChunkOnCurrentThread()) {
                return;
            }
        }
        scheduleRefillIfNeeded();
    }

    @Override
    @Nullable
    public ByteBuffer read(int size) {
        if (closed || size <= 0) {
            return null;
        }
        if (renderExecutor == null) {
            return readSynchronously(size);
        }

        ByteBuffer result;
        synchronized (queueLock) {
            result = pollFromQueueLocked(size);
            if (result == null && !closed && !producerFinished) {
                scheduleRefillIfNeeded();
                long deadlineNanos = System.nanoTime() + UNDERRUN_WAIT_MILLIS * 1_000_000L;
                while (pendingChunk == null && readyChunks.isEmpty() && !closed && !producerFinished) {
                    long remainingNanos = deadlineNanos - System.nanoTime();
                    if (remainingNanos <= 0L) {
                        break;
                    }
                    long waitMillis = remainingNanos / 1_000_000L;
                    int waitNanos = (int) (remainingNanos % 1_000_000L);
                    try {
                        queueLock.wait(waitMillis, waitNanos);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                result = pollFromQueueLocked(size);
            }

            if (result != null) {
                everDeliveredAudio = true;
            } else if (closed) {
                return null;
            } else if (producerFinished) {
                eofDelivered = true;
                return null;
            } else {
                // Extreme CPU load underrun: return a short silence buffer rather than stalling
                // Minecraft's SoundEngine thread or letting OpenAL transition to AL_STOPPED.
                everDeliveredAudio = true;
                result = createSilenceBuffer(size);
            }
        }

        scheduleRefillIfNeeded();
        return result;
    }

    @Override
    public void close() {
        closed = true;
        synchronized (queueLock) {
            readyChunks.clear();
            pendingChunk = null;
            queueLock.notifyAll();
        }
        renderer.close();
    }

    @Nullable
    private ByteBuffer readSynchronously(int size) {
        if (renderer.isFinished()) {
            synchronized (queueLock) {
                producerFinished = true;
                eofDelivered = true;
            }
            return null;
        }
        int bytesPerFrame = renderer.bytesPerFrame();
        int requestedFrames = Math.max(1, size / bytesPerFrame);
        ByteBuffer pcm = BufferUtils.createByteBuffer(requestedFrames * bytesPerFrame)
                .order(ByteOrder.nativeOrder());
        int framesWritten = renderer.renderInto(pcm, requestedFrames);
        if (framesWritten == 0) {
            synchronized (queueLock) {
                producerFinished = true;
                eofDelivered = true;
            }
            return null;
        }
        pcm.flip();
        synchronized (queueLock) {
            everDeliveredAudio = true;
        }
        return pcm;
    }

    @Nullable
    private ByteBuffer pollFromQueueLocked(int maxBytes) {
        if (closed) {
            return null;
        }
        int bytesPerFrame = renderer.bytesPerFrame();
        int alignedMaxBytes = Math.max(bytesPerFrame, (maxBytes / bytesPerFrame) * bytesPerFrame);

        ByteBuffer source = pendingChunk;
        if (source == null) {
            source = readyChunks.pollFirst();
            if (source == null) {
                return null;
            }
        } else {
            pendingChunk = null;
        }

        if (source.remaining() <= alignedMaxBytes) {
            return source;
        }

        ByteBuffer slice = BufferUtils.createByteBuffer(alignedMaxBytes)
                .order(ByteOrder.nativeOrder());
        int oldLimit = source.limit();
        source.limit(source.position() + alignedMaxBytes);
        slice.put(source);
        slice.flip();
        source.limit(oldLimit);
        pendingChunk = source;
        return slice;
    }

    private void scheduleRefillIfNeeded() {
        Executor executor = renderExecutor;
        if (executor == null || closed) {
            return;
        }
        synchronized (queueLock) {
            if (closed || producerFinished || readyChunks.size() >= MAX_BUFFERED_CHUNKS) {
                return;
            }
        }
        if (refillScheduled.compareAndSet(false, true)) {
            try {
                executor.execute(this::runRefillTask);
            } catch (RuntimeException ex) {
                refillScheduled.set(false);
            }
        }
    }

    private void runRefillTask() {
        try {
            while (!closed) {
                synchronized (queueLock) {
                    if (closed || producerFinished || readyChunks.size() >= MAX_BUFFERED_CHUNKS) {
                        return;
                    }
                }
                if (!produceOneChunkOnCurrentThread()) {
                    return;
                }
            }
        } finally {
            refillScheduled.set(false);
            // Guard against a read() consuming a chunk right before refillScheduled cleared.
            boolean needMore;
            synchronized (queueLock) {
                needMore = !closed && !producerFinished && readyChunks.size() < MAX_BUFFERED_CHUNKS;
            }
            if (needMore) {
                scheduleRefillIfNeeded();
            }
        }
    }

    /**
     * Renders one chunk on the current background thread and enqueues it.
     *
     * @return {@code true} if more audio may still be produced, {@code false} if closed or EOF.
     */
    private boolean produceOneChunkOnCurrentThread() {
        int chunkMillis;
        synchronized (queueLock) {
            if (closed || producerFinished) {
                return false;
            }
            if (nextStartupChunkIndex < STARTUP_CHUNK_MILLIS.length) {
                chunkMillis = STARTUP_CHUNK_MILLIS[nextStartupChunkIndex++];
            } else {
                chunkMillis = STEADY_CHUNK_MILLIS;
            }
        }

        int framesToRender = Math.max(1, (int) Math.round(renderer.sampleRate() * (chunkMillis / 1000.0)));
        int bytesPerFrame = renderer.bytesPerFrame();
        ByteBuffer pcm = BufferUtils.createByteBuffer(framesToRender * bytesPerFrame)
                .order(ByteOrder.nativeOrder());
        int framesWritten = renderer.renderInto(pcm, framesToRender);
        boolean finishedNow = framesWritten == 0 || renderer.isFinished();

        synchronized (queueLock) {
            if (closed) {
                queueLock.notifyAll();
                return false;
            }
            if (framesWritten > 0) {
                pcm.flip();
                readyChunks.addLast(pcm);
            }
            if (finishedNow) {
                producerFinished = true;
            }
            queueLock.notifyAll();
            return !finishedNow;
        }
    }

    private ByteBuffer createSilenceBuffer(int maxBytes) {
        int bytesPerFrame = renderer.bytesPerFrame();
        int silenceFrames = Math.max(1, (int) Math.round(renderer.sampleRate() * (UNDERRUN_SILENCE_MILLIS / 1000.0)));
        int silenceBytes = Math.min(
                Math.max(bytesPerFrame, (maxBytes / bytesPerFrame) * bytesPerFrame),
                silenceFrames * bytesPerFrame);
        ByteBuffer silence = BufferUtils.createByteBuffer(silenceBytes)
                .order(ByteOrder.nativeOrder());
        silence.limit(silenceBytes);
        return silence;
    }

    /** No-op empty stream returned when async loading fails or is cancelled before attach. */
    static final AudioStream EMPTY = new AudioStream() {
        private final AudioFormat fmt = new AudioFormat(48_000.0f, 16, 1, true, false);

        @Override
        public AudioFormat getFormat() {
            return fmt;
        }

        @Override
        @Nullable
        public ByteBuffer read(int size) {
            return null;
        }

        @Override
        public void close() {}
    };
}
