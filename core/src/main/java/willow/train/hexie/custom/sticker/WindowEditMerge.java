package willow.train.hexie.custom.sticker;

import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;

/** Merge independent sash movement with a geometry edit, without relaxing the structural lock. */
public final class WindowEditMerge {
    private WindowEditMerge() {}

    public static boolean sameStructure(StickerEntry expected, StickerEntry live) {
        if (expected.equals(live)) return true;
        if (live == null || expected.mode() != StickerMode.WINDOW || live.mode() != StickerMode.WINDOW) {
            return false;
        }
        WindowMotion a = expected.window().motion();
        WindowMotion b = live.window().motion();
        return WindowMechanics.withMotion(expected, a.withOpening(false, b.inner())
                .withOpening(true, b.outer())).equals(live);
    }

    /**
     * Called after sameStructure. An untouched sash follows the latest operation, including
     * conversion of its clear gap to a different type. Other changes keep the author's value.
     */
    public static StickerEntry mergeOpenings(StickerEntry expected, StickerEntry live, StickerEntry desired) {
        if (expected.equals(live) || desired == null || desired.mode() != StickerMode.WINDOW) return desired;
        WindowMotion motion = desired.window().motion();
        WindowMotion initial = WindowMechanics.convert(expected.window().motion(), motion.style());
        WindowMotion current = WindowMechanics.convert(live.window().motion(), motion.style());
        if (motion.inner() == initial.inner()) motion = motion.withOpening(false, current.inner());
        if (motion.outer() == initial.outer()) motion = motion.withOpening(true, current.outer());
        return WindowMechanics.withMotion(desired, motion);
    }
}
