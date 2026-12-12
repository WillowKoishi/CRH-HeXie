package willow.train.hexie.mc.neoforge1211.audio;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import javax.sound.sampled.AudioFormat;
import net.minecraft.client.sounds.AudioStream;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.BufferUtils;
import willow.music.tracker.api.TrackerPlayer;

/**
 * {@link AudioStream} backed by {@link WillowTrackerPcmRenderer}, following the TartaricAcid/NetMusic
 * streaming pattern: outputs 16-bit signed little-endian PCM directly into Minecraft's native
 * {@code SoundEngine} / OpenAL {@code Channel}.
 *
 * <p>When {@code stereo == false} (default for world-positioned blocks), left and right channels are
 * downmixed to mono ({@code 0.5f * (L + R)}) so OpenAL's {@code AL_LINEAR_DISTANCE_CLAMPED} spatial
 * attenuation works identically to NetMusic and vanilla Jukeboxes.
 */
public final class WillowTrackerAudioStream implements AudioStream {
    private final WillowTrackerPcmRenderer renderer;
    private final AudioFormat format;

    public WillowTrackerAudioStream(TrackerPlayer player, boolean stereo) {
        this.renderer = new WillowTrackerPcmRenderer(player, stereo);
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

    public boolean isFinished() {
        return renderer.isFinished();
    }

    @Override
    @Nullable
    public ByteBuffer read(int size) {
        if (renderer.isFinished() || size <= 0) {
            return null;
        }
        int bytesPerFrame = renderer.bytesPerFrame();
        int requestedFrames = Math.max(1, size / bytesPerFrame);
        ByteBuffer pcm = BufferUtils.createByteBuffer(requestedFrames * bytesPerFrame)
                .order(ByteOrder.nativeOrder());
        int framesWritten = renderer.renderInto(pcm, requestedFrames);
        if (framesWritten == 0) {
            return null;
        }
        pcm.flip();
        return pcm;
    }

    @Override
    public void close() {
        renderer.close();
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
