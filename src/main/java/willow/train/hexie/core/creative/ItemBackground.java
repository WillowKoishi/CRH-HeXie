package willow.train.hexie.core.creative;

import java.util.Objects;
import net.minecraft.resources.ResourceLocation;

/** Common-safe description of a vertical 16x16 GUI-only animation strip. */
public record ItemBackground(ResourceLocation texture, int frames, int frameTime) {
    public static final int FRAME_SIZE = 16;
    public static final int MAX_FRAMES = 256;

    public ItemBackground {
        Objects.requireNonNull(texture, "texture");
        if (frames < 1 || frames > MAX_FRAMES || frameTime < 1) {
            throw new IllegalArgumentException("GUI background needs 1..256 frames and positive frame_time");
        }
    }

    /** frameTime is in 50 ms ticks; wall time keeps inventory animation independent of world ticks. */
    public int frameAt(long elapsedMillis) {
        return (int) Math.floorMod(Math.floorDiv(elapsedMillis, frameTime * 50L), (long) frames);
    }
}
