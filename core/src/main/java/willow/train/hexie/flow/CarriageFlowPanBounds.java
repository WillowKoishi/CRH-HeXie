package willow.train.hexie.flow;

import java.util.Objects;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;

/** Shared drag limits and carriage visibility for the inventory and embedded previews. */
public final class CarriageFlowPanBounds {
    public static final int LEFT = 9, RIGHT = 169, TOP = 37, BOTTOM = 106;
    public static final Viewport INVENTORY = new Viewport(LEFT, RIGHT, TOP, BOTTOM);

    private CarriageFlowPanBounds() {}

    public static double clamp(double value, double minX, double maxX, double minY, double maxY, double dx, double dy) {
        return INVENTORY.clamp(value, minX, maxX, minY, maxY, dx, dy, 12.0);
    }

    public static double panForHalfVisible(Mat4 camera, double centerZ, double width,
                                           double height, double length, int direction) {
        Objects.requireNonNull(camera, "camera");
        return INVENTORY.panForHalfVisible(
                camera.transformPosition(new Vec(0, height / 2, centerZ)),
                camera.transformDirection(new Vec(width / 2, 0, 0)),
                camera.transformDirection(new Vec(0, height / 2, 0)),
                camera.transformDirection(new Vec(0, 0, 1)), length, direction);
    }

    public record Viewport(double left, double right, double top, double bottom) {
        /** Keep the selected carriage on screen without letting the margin consume a small viewport. */
        public double clamp(double value, double minX, double maxX, double minY, double maxY,
                            double dx, double dy, double margin) {
            Interval pan = new Interval();
            pan.constrain(minX, maxX, left, right, dx, margin);
            pan.constrain(minY, maxY, top, bottom, dy, margin);
            return pan.low <= pan.high ? Math.max(pan.low, Math.min(pan.high, value)) : 0.0;
        }

        /** Center and half-axes are already projected. Pan changes the center along the last vector. */
        public double panForHalfVisible(Vec center, Vec across, Vec up, Vec along, double length, int direction) {
            Interval pan = new Interval();
            if (!intersect(pan, 1, 0, center, across, up, along)
                    || !intersect(pan, 0, 1, center, across, up, along)
                    || !intersect(pan, -across.y(), across.x(), center, across, up, along)
                    || !intersect(pan, -up.y(), up.x(), center, across, up, along)
                    || pan.high <= pan.low) return Double.NaN;

            // Small previews can show less than half the carriage, even at the best position.
            double half = length / 2;
            double required = Math.min(half, pan.high - pan.low);
            return direction < 0 ? half - required - pan.low : -half + required - pan.high;
        }

        private boolean intersect(Interval pan, double x, double y, Vec center, Vec across, Vec up, Vec along) {
            if (x * x + y * y < 1e-12) return true;
            double midpoint = x * (left + right) / 2 + y * (top + bottom) / 2;
            double radius = Math.abs(x) * (right - left) / 2 + Math.abs(y) * (bottom - top) / 2
                    + Math.abs(x * across.x() + y * across.y()) + Math.abs(x * up.x() + y * up.y());
            double offset = x * center.x() + y * center.y() - midpoint;
            double rate = x * along.x() + y * along.y();
            if (Math.abs(rate) < 1e-8) return Math.abs(offset) <= radius;
            pan.intersect((-radius - offset) / rate, (radius - offset) / rate);
            return pan.high > pan.low;
        }
    }

    private static final class Interval {
        double low = Double.NEGATIVE_INFINITY;
        double high = Double.POSITIVE_INFINITY;

        void constrain(double min, double max, double start, double end, double rate, double margin) {
            if (Math.abs(rate) < 1e-8) return;
            double inset = Math.min(margin, Math.max(0.0, (end - start) * 0.4));
            intersect((start + inset - max) / rate, (end - inset - min) / rate);
        }

        void intersect(double a, double b) {
            low = Math.max(low, Math.min(a, b));
            high = Math.min(high, Math.max(a, b));
        }
    }
}
