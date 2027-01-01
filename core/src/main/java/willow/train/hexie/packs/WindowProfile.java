package willow.train.hexie.packs;

import willow.train.hexie.base.collision.WindowLeanPath.Aperture;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Data-only passenger window in the north-facing root model, in sixteenths of a block.
 * X may lie outside the root. Positive opening is measured from the sill, negative from
 * the lintel. A zero opening on an operable window means tilt, bars or insufficient clearance.
 * Hardware reach is measured from the glass, positive toward facing and negative away from it.
 * A future resource loader can supply the same profiles as built-in packs.
 */
public record WindowProfile(double x, double y, double z, double width, double height,
                            double radius, double thickness, Mirror mirror, boolean operable,
                            double opening, double closedReach, double openReach) {
    public enum Mirror { NONE, HALF, HINGE }

    public WindowProfile {
        if (!Double.isFinite(x + y + z + width + height + radius + thickness + opening + closedReach + openReach)
                || width <= 0 || height <= 0 || thickness < 0 || radius < 0 || mirror == null
                || 2 * radius > Math.min(width, height) || Math.abs(opening) > height
                || (!operable && opening != 0)) {
            throw new IllegalArgumentException("Invalid window profile");
        }
    }

    public static WindowProfile fixed(double x, double y, double z, double width, double height,
                                      double radius, double thickness, Mirror mirror) {
        return new WindowProfile(x, y, z, width, height, radius, thickness, mirror, false, 0, 0, 0);
    }

    public Aperture resolve(Cell root, BlockStateData state) {
        var facing = BlockStateData.parseHorizontalFace(state.properties().get("facing"));
        if (facing == null || state.intProperty("part", 0) != 0) return null;
        boolean flipped = switch (mirror) {
            case NONE -> false;
            case HALF -> "top".equals(state.properties().get("half"));
            case HINGE -> "right".equals(state.properties().get("hinge"));
        };
        Vec normal = new Vec(facing.dx(), 0, facing.dz());
        Vec tangent = new Vec(-normal.z(), 0, normal.x());
        Vec center = new Vec(root.x() + .5, root.y() + y / 16, root.z() + .5)
                .add(tangent.scale((flipped ? 8 - x : x - 8) / 16)).add(normal.scale((8 - z) / 16));
        boolean open = operable && state.booleanProperty("open", state.booleanProperty("mirror", false));
        double reach = open ? openReach : closedReach;
        double depth = thickness / 32;
        return new Aperture(center, normal, width / 16, height / 16, radius / 16, depth * 2,
                open ? opening / 16 : 0, Math.max(depth, reach / 16), Math.max(depth, -reach / 16));
    }
}
