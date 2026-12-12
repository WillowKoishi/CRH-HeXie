package willow.train.hexie.mc.neoforge1211.audio;

import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import willow.music.tracker.api.TrackerPlayer;

/**
 * Pure-Java PCM16 renderer over a dedicated {@link TrackerPlayer}.
 *
 * <p>Enforces the WillowTracker threading contract:
 * <ul>
 *   <li>All producer control calls ({@code play}/{@code stop}) are serialized via {@code controlLock}.</li>
 *   <li>{@link #renderInto(ByteBuffer, int)} is called by a single audio consumer thread and reuses
 *       fixed-size float scratch buffers (zero per-chunk float allocations).</li>
 * </ul>
 */
public final class WillowTrackerPcmRenderer implements AutoCloseable {
    private static final int RENDER_CHUNK_FRAMES = 1024;

    private final Object controlLock = new Object();
    private final TrackerPlayer player;
    private final boolean stereo;
    private final float[] leftBuf = new float[RENDER_CHUNK_FRAMES];
    private final float[] rightBuf = new float[RENDER_CHUNK_FRAMES];
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean finished = new AtomicBoolean(false);

    public WillowTrackerPcmRenderer(TrackerPlayer player, boolean stereo) {
        this.player = Objects.requireNonNull(player, "player");
        this.stereo = stereo;
        synchronized (controlLock) {
            this.player.play();
        }
    }

    public int sampleRate() {
        return player.getSampleRate();
    }

    public int channels() {
        return stereo ? 2 : 1;
    }

    public int bytesPerFrame() {
        return stereo ? 4 : 2;
    }

    public boolean isFinished() {
        return finished.get() || closed.get();
    }

    /**
     * Renders up to {@code requestedFrames} signed 16-bit little-endian frames into {@code target}.
     *
     * @return number of frames written, or {@code 0} when closed or finished.
     */
    public int renderInto(ByteBuffer target, int requestedFrames) {
        if (closed.get() || finished.get() || requestedFrames <= 0) {
            return 0;
        }
        int framesWritten = 0;
        while (framesWritten < requestedFrames && !closed.get()) {
            if (player.isFinished()) {
                finished.set(true);
                break;
            }
            int step = Math.min(RENDER_CHUNK_FRAMES, requestedFrames - framesWritten);
            player.render(leftBuf, rightBuf, 0, step);
            if (stereo) {
                for (int i = 0; i < step; i++) {
                    target.putShort(floatToPcm16(leftBuf[i]));
                    target.putShort(floatToPcm16(rightBuf[i]));
                }
            } else {
                for (int i = 0; i < step; i++) {
                    float mono = 0.5f * (leftBuf[i] + rightBuf[i]);
                    target.putShort(floatToPcm16(mono));
                }
            }
            framesWritten += step;
            if (player.isFinished()) {
                finished.set(true);
                break;
            }
        }
        return framesWritten;
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            synchronized (controlLock) {
                player.stop();
            }
        }
    }

    public static short floatToPcm16(float sample) {
        if (!Float.isFinite(sample)) {
            return 0;
        }
        float clamped = Math.max(-1.0f, Math.min(1.0f, sample));
        return (short) Math.round(clamped * 32767.0f);
    }
}
