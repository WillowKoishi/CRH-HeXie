package willow.train.hexie.creative;

import java.util.List;
import java.util.Objects;
import willow.train.hexie.base.space.BlockId;

/**
 * Pure-Java metadata and deterministic parallax/showcase math for a full-row (162x18) scrollable
 * section banner inside a sectioned creative tab. Supports static 162x18 textures, multi-layer
 * seamless horizontal parallax scrolling inside a fixed 1px frame (160x16 inner viewport), and a
 * foreground parallax stream showcasing items from the section (sequential or deterministically
 * shuffled without adjacent repeats across cycle boundaries).
 */
public record BannerSpec(
        String titleKey,
        BlockId texture,
        int overlayColor,
        int textColor,
        int borderColor,
        List<ParallaxLayer> layers,
        ItemShowcase itemShowcase
) {
    public static final int DEFAULT_OVERLAY_COLOR = 0x80000000;
    public static final int DEFAULT_TEXT_COLOR = 0xFFFFFFFF;
    public static final int DEFAULT_BORDER_COLOR = 0xFFE2E8F0;
    public static final int BANNER_WIDTH = 162;
    public static final int BANNER_HEIGHT = 18;
    public static final int INNER_WIDTH = BANNER_WIDTH - 2;
    public static final int INNER_HEIGHT = BANNER_HEIGHT - 2;

    public BannerSpec {
        Objects.requireNonNull(titleKey, "titleKey");
        Objects.requireNonNull(texture, "texture");
        layers = layers == null ? List.of() : List.copyOf(layers);
        itemShowcase = itemShowcase == null ? ItemShowcase.DISABLED : itemShowcase;
    }

    public BannerSpec(String titleKey, BlockId texture) {
        this(titleKey, texture, DEFAULT_OVERLAY_COLOR, DEFAULT_TEXT_COLOR, DEFAULT_BORDER_COLOR, List.of(), ItemShowcase.DISABLED);
    }

    public BannerSpec(String titleKey, BlockId texture, int overlayColor, int textColor) {
        this(titleKey, texture, overlayColor, textColor, DEFAULT_BORDER_COLOR, List.of(), ItemShowcase.DISABLED);
    }

    public static BannerSpec of(String titleKey, BlockId texture) {
        return new BannerSpec(titleKey, texture);
    }

    public static BannerSpec parallax(
            String titleKey,
            BlockId fallbackTexture,
            int borderColor,
            List<ParallaxLayer> layers
    ) {
        return new BannerSpec(titleKey, fallbackTexture, DEFAULT_OVERLAY_COLOR, DEFAULT_TEXT_COLOR, borderColor, layers, ItemShowcase.DISABLED);
    }

    public static BannerSpec parallaxWithItems(
            String titleKey,
            BlockId fallbackTexture,
            int borderColor,
            List<ParallaxLayer> layers,
            ItemShowcase itemShowcase
    ) {
        return new BannerSpec(titleKey, fallbackTexture, DEFAULT_OVERLAY_COLOR, DEFAULT_TEXT_COLOR, borderColor, layers, itemShowcase);
    }

    public boolean hasParallaxLayers() {
        return !this.layers.isEmpty();
    }

    public boolean hasItemShowcase() {
        return this.itemShowcase.enabled();
    }

    /**
     * Derives the per-banner showcase seed for a given creative session seed and absolute banner row.
     */
    public static long bannerSeed(long showcaseSeed, int absoluteRow) {
        return mix64(showcaseSeed ^ ((long) absoluteRow * 0x9E3779B97F4A7C15L));
    }

    /**
     * Computes a deterministic Fisher-Yates permutation for one showcase cycle without consecutive
     * duplicates across adjacent cycles when {@code count >= 2}.
     */
    public static int[] shuffledCycle(long bannerSeed, long cycle, int count) {
        if (count <= 0) {
            return new int[0];
        }
        if (count == 1) {
            return new int[] {0};
        }
        if (count == 2) {
            return (bannerSeed & 1L) == 0L ? new int[] {0, 1} : new int[] {1, 0};
        }
        int[] perm = rawShuffledCycle(bannerSeed, cycle, count);
        if (count >= 3) {
            int prevLast = rawShuffledCycle(bannerSeed, cycle - 1L, count)[count - 1];
            if (perm[0] == prevLast) {
                int tmp = perm[0];
                perm[0] = perm[1];
                perm[1] = tmp;
            }
        }
        return perm;
    }

    private static int[] rawShuffledCycle(long bannerSeed, long cycle, int count) {
        int[] perm = new int[count];
        for (int i = 0; i < count; i++) {
            perm[i] = i;
        }
        long state = mix64(bannerSeed ^ (cycle * 0xBF58476D1CE4E5B9L));
        for (int i = count - 1; i > 0; i--) {
            state = mix64(state + 0x9E3779B97F4A7C15L);
            int j = (int) Long.remainderUnsigned(state, i + 1);
            int tmp = perm[i];
            perm[i] = perm[j];
            perm[j] = tmp;
        }
        return perm;
    }

    /** SplitMix64 finalizer matching original {@code HXInventoryEvents.mix64}. */
    public static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /**
     * Computes the horizontally wrapped sub-pixel scroll offset in {@code [0, layer.textureWidth())}
     * for a seamlessly tileable parallax layer.
     */
    public static double wrappedParallaxOffset(ParallaxLayer layer, double elapsedSeconds, float scrollOffs) {
        Objects.requireNonNull(layer, "layer");
        int tw = layer.textureWidth();
        double rawOffset = elapsedSeconds * layer.speedPxPerSec() + scrollOffs * layer.scrollParallax();
        double wrapped = rawOffset % tw;
        if (wrapped < 0.0) {
            wrapped += tw;
        }
        if (wrapped >= tw) {
            wrapped = 0.0;
        }
        return wrapped;
    }

    /**
     * One seamlessly horizontally tileable layer rendered inside a banner's 160x16 viewport.
     */
    public record ParallaxLayer(
            BlockId texture,
            int textureWidth,
            int textureHeight,
            float speedPxPerSec,
            float scrollParallax
    ) {
        public ParallaxLayer {
            Objects.requireNonNull(texture, "texture");
            if (textureWidth <= 0 || textureHeight <= 0) {
                throw new IllegalArgumentException("ParallaxLayer dimensions must be positive");
            }
        }

        public ParallaxLayer(BlockId texture, float speedPxPerSec, float scrollParallax) {
            this(texture, INNER_WIDTH, INNER_HEIGHT, speedPxPerSec, scrollParallax);
        }

        public ParallaxLayer(BlockId texture, float speedPxPerSec) {
            this(texture, INNER_WIDTH, INNER_HEIGHT, speedPxPerSec, 0.0F);
        }
    }

    /**
     * Configures a foreground parallax stream of items belonging to the banner's section.
     *
     * @param enabled        whether to draw scrolling item icons from this section
     * @param randomize      whether to shuffle items per cycle (without consecutive repeats when {@code >= 2} items)
     * @param speedPxPerSec  horizontal scroll speed in GUI pixels/sec (positive scrolls left)
     * @param scrollParallax extra horizontal parallax shift across the full creative scrollbar range
     * @param itemPitch      horizontal distance between consecutive item slots in GUI pixels
     * @param itemScale      render scale applied to 16x16 item icons (e.g. {@code 0.875} = 14x14 px)
     */
    public record ItemShowcase(
            boolean enabled,
            boolean randomize,
            float speedPxPerSec,
            float scrollParallax,
            int itemPitch,
            float itemScale
    ) {
        public static final ItemShowcase DISABLED = new ItemShowcase(false, false, 0.0F, 0.0F, 24, 0.875F);

        public ItemShowcase {
            if (enabled) {
                if (itemPitch <= 0) {
                    throw new IllegalArgumentException("itemPitch must be positive");
                }
                if (itemScale <= 0.0F || itemScale > 1.0F) {
                    throw new IllegalArgumentException("itemScale must be in (0, 1]");
                }
            }
        }

        public static ItemShowcase randomParallax(float speedPxPerSec, float scrollParallax) {
            return new ItemShowcase(true, true, speedPxPerSec, scrollParallax, 24, 0.875F);
        }

        public static ItemShowcase sequentialParallax(float speedPxPerSec, float scrollParallax) {
            return new ItemShowcase(true, false, speedPxPerSec, scrollParallax, 24, 0.875F);
        }
    }
}
