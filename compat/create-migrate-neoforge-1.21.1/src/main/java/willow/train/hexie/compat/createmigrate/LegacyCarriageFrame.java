package willow.train.hexie.compat.createmigrate;

import willow.train.hexie.base.math.Point3;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;

/** Legacy cells are centered on integer points. New cells use their minimum corner.
 * Keep the world point invariant when changing the local origin of the snapshot. */
record LegacyCarriageFrame(int shiftX, int shiftZ, boolean reversed) {
    Point3 orient(Point3 p) {
        return reversed ? new Point3(-p.x(), p.y(), -p.z()) : p;
    }

    Point3 canonical(Point3 runtimePoint) {
        return orient(runtimePoint).plus(new Point3(shiftX + .5, .5, shiftZ + .5));
    }

    BodyPose body(BodyPose saved) {
        var origin = saved.transform(orient(new Point3(-shiftX - .5, -.5, -shiftZ - .5)));
        return new BodyPose(origin, saved.yaw(), saved.pitch(), saved.roll());
    }
}
