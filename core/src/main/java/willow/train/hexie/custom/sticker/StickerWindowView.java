package willow.train.hexie.custom.sticker;

import willow.train.hexie.base.collision.WindowLeanPath.Aperture;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;

/** Convert a cutout and its signed track depths into a passenger view, without renderer dependencies. */
public final class StickerWindowView {
    private StickerWindowView() {}

    public static Aperture aperture(StickerEntry entry, double front, double back) {
        if (entry.mode() != StickerMode.WINDOW || entry.facing().dy() != 0
                || !Double.isFinite(front) || !Double.isFinite(back) || front < back) return null;
        var w = entry.window();
        var motion = w.motion();
        double width = w.width() - 2.0 * w.frameThickness();
        double height = w.height() - 2.0 * w.frameThickness();
        var center = StickerPlaneMath.unproject(entry.anchorCell(), entry.facing(),
                w.offsetU(), w.offsetV(), (front + back) * .5);
        double reach = motion.style() == Style.SEALED ? .010 : .058;
        double tilt = 0;
        if (motion.style() == Style.INWARD_TILT) {
            double length = height * (motion.reversed() ? motion.hinge() : 1 - motion.hinge());
            tilt = length * Math.sin(Math.toRadians(motion.inner() * (motion.reversed() ? 140 : 30)));
        }
        double opening = WindowMechanics.canLean(w) ? WindowMechanics.openingHeight(w) : 0;
        if (motion.style() == Style.HALF_LIFT && motion.reversed()) opening = -opening;
        return new Aperture(center, StickerPlaneMath.outward(entry.facing()), width, height,
                Math.max(0, w.effectiveCornerRadius() - w.frameThickness()), front - back, opening,
                reach + (motion.inwardPositive() ? tilt : 0), reach + (motion.inwardPositive() ? 0 : tilt));
    }
}
