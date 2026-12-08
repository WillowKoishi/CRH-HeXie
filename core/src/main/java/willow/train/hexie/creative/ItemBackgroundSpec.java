package willow.train.hexie.creative;

import java.util.Objects;
import willow.train.hexie.base.space.BlockId;

/**
 * Pure-Java description of a vertical 16x16 GUI-only item slot animation strip.
 */
public record ItemBackgroundSpec(BlockId texture, int frames, int frameTime) {
    public static final int FRAME_SIZE = 16;
    public static final int MAX_FRAMES = 256;

    public ItemBackgroundSpec {
        Objects.requireNonNull(texture, "texture");
        if (frames < 1 || frames > MAX_FRAMES || frameTime < 1) {
            throw new IllegalArgumentException("GUI background needs 1..256 frames and positive frame_time");
        }
    }

    /**
     * Computes the active frame index at the given wall-clock timestamp.
     * {@code frameTime} is expressed in 50 ms ticks so inventory animations remain independent of world ticks.
     */
    public int frameAt(long elapsedMillis) {
        return (int) Math.floorMod(Math.floorDiv(elapsedMillis, frameTime * 50L), (long) frames);
    }
}
