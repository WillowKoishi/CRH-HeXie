package willow.train.hexie.mc.neoforge1211.custom.client;

import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.space.payload.WindowMotion.Style;

/** Mouse deltas here already include the player's sensitivity. */
final class WindowDrag {
    private static final double SWITCH_DISTANCE = 18;
    private final boolean doubleLift;
    final boolean down;
    boolean outer, active;
    float value;
    private double pendingY, sideways;
    private float released = Float.NaN;

    WindowDrag(WindowMotion motion, boolean outer) {
        doubleLift = motion.style() == Style.DOUBLE_LIFT;
        down = (motion.style() == Style.INWARD_TILT) != motion.reversed();
        this.outer = outer;
        value = outer ? motion.outer() : motion.inner();
    }

    /** Return true to request a change of sash. A sideways stroke never changes travel. */
    boolean move(double dx, double dy, boolean held) {
        if (held) active = true;
        if (doubleLift && Math.abs(dx) > Math.abs(dy)) {
            if (!active) return false;
            sideways = Math.max(0, sideways + (outer ? -dx : dx));
            if (sideways < SWITCH_DISTANCE) return false;
            sideways = 0;
            return true;
        }
        if (dy == 0) return false;
        sideways = 0;
        if (!active) {
            pendingY += dy;
            if (Math.abs(pendingY) < 4) return false;
            active = true;
            dy = pendingY;
        }
        value = Math.clamp(value + (float) (dy / 160 * (down ? 1 : -1)), 0f, 1f);
        return false;
    }

    void switchSash(WindowMotion current) {
        released = active ? value : Float.NaN;
        outer = !outer;
        value = outer ? current.outer() : current.inner();
        active = true;
        sideways = 0;
    }

    // Keep the last release visible during the round trip, including a quick switch back.
    WindowMotion preview(WindowMotion live) {
        if (!active) return live;
        if (!Float.isNaN(released)) live = live.withOpening(!outer, released);
        return live.withOpening(outer, value);
    }

    void received(WindowMotion live) {
        if ((outer ? live.inner() : live.outer()) == released) released = Float.NaN;
    }
}
