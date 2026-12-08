package willow.train.hexie.track.engine;

import willow.train.hexie.base.math.Point3;

public record Pose(Point3 position, Quat rotation) {}
