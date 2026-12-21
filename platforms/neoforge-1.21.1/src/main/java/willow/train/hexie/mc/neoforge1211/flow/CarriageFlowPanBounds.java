package willow.train.hexie.mc.neoforge1211.flow;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.flow.CarriageFlowPanBounds.Viewport;

import static willow.train.hexie.flow.CarriageFlowPanBounds.INVENTORY;

/** Project in the same floating point coordinates used by the renderer, then solve in the core. */
public final class CarriageFlowPanBounds {
    static final int LEFT = willow.train.hexie.flow.CarriageFlowPanBounds.LEFT;
    static final int RIGHT = willow.train.hexie.flow.CarriageFlowPanBounds.RIGHT;
    static final int TOP = willow.train.hexie.flow.CarriageFlowPanBounds.TOP;
    static final int BOTTOM = willow.train.hexie.flow.CarriageFlowPanBounds.BOTTOM;

    private CarriageFlowPanBounds() {}

    public static double clamp(double value, double minX, double maxX, double minY, double maxY, double dx, double dy) {
        return willow.train.hexie.flow.CarriageFlowPanBounds.clamp(value, minX, maxX, minY, maxY, dx, dy);
    }

    public static double panForHalfVisible(Matrix4f camera, double centerZ, double width,
                                           double height, double length, int direction) {
        return panForHalfVisible(INVENTORY, camera, 0, height / 2, centerZ, width, height, length, direction);
    }

    static double panForHalfVisible(Viewport viewport, Matrix4f camera, double x, double y, double z,
                                    double width, double height, double length, int direction) {
        return viewport.panForHalfVisible(
                vec(camera.transformPosition(new Vector3f((float) x, (float) y, (float) z))),
                vec(camera.transformDirection(new Vector3f((float) (width / 2), 0, 0))),
                vec(camera.transformDirection(new Vector3f(0, (float) (height / 2), 0))),
                vec(camera.transformDirection(new Vector3f(0, 0, 1))), length, direction);
    }

    private static Vec vec(Vector3f v) {
        return new Vec(v.x, v.y, v.z);
    }
}
