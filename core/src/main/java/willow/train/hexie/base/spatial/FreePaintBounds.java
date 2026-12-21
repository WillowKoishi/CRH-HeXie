package willow.train.hexie.base.spatial;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Face;

/** Block-local paint geometry shared by placed blocks, moving carriages and previews. */
public final class FreePaintBounds {
    private FreePaintBounds() {}

    public static AABB panel(Face facing, double min, double max) {
        Face f = facing == null ? Face.NORTH : facing;
        return switch (f) {
            case SOUTH -> new AABB(0.0, 0.0, min, 1.0, 1.0, max);
            case NORTH -> new AABB(0.0, 0.0, 1.0 - max, 1.0, 1.0, 1.0 - min);
            case EAST -> new AABB(min, 0.0, 0.0, max, 1.0, 1.0);
            case WEST -> new AABB(1.0 - max, 0.0, 0.0, 1.0 - min, 1.0, 1.0);
            case UP -> new AABB(0.0, min, 0.0, 1.0, max, 1.0);
            case DOWN -> new AABB(0.0, 1.0 - max, 0.0, 1.0, 1.0 - min, 1.0);
        };
    }

    /** Opposite corners suffice because each local axis maps to exactly one block axis. */
    public static AABB omni(Face facing, double[] basis) {
        Face f = facing == null ? Face.NORTH : facing;
        Face r = right(f);
        Face u = up(f);
        double x0 = 0.5 + basis[0] * r.dx() + basis[2] * u.dx() + basis[4] * f.dx();
        double y0 = 0.5 + basis[0] * r.dy() + basis[2] * u.dy() + basis[4] * f.dy();
        double z0 = 0.5 + basis[0] * r.dz() + basis[2] * u.dz() + basis[4] * f.dz();
        double x1 = 0.5 + basis[1] * r.dx() + basis[3] * u.dx() + basis[5] * f.dx();
        double y1 = 0.5 + basis[1] * r.dy() + basis[3] * u.dy() + basis[5] * f.dy();
        double z1 = 0.5 + basis[1] * r.dz() + basis[3] * u.dz() + basis[5] * f.dz();
        return new AABB(Math.min(x0, x1), Math.min(y0, y1), Math.min(z0, z1),
                Math.max(x0, x1), Math.max(y0, y1), Math.max(z0, z1));
    }

    /** Local right, up and forward extents, measured from the cell center in blocks. */
    public static double[] basis(double sx, double sy, double sz, double ox, double oy, double oz) {
        return new double[] {
                ox / 16 - sx / 32, ox / 16 + sx / 32,
                oy / 16 - sy / 32, oy / 16 + sy / 32,
                oz / 16 - sz / 32, oz / 16 + sz / 32
        };
    }

    @FunctionalInterface
    public interface RoofBox {
        AABB local(Face dir, double x0, double y0, double z0, double x1, double y1, double z1);
    }

    /** Keep one roof profile. The mesh uses float coordinates and moving bodies retain double precision. */
    public static List<AABB> roof(Face facing, float h, float vOff, boolean acCutoutOpen, RoofBox box) {
        Face dir = facing != null && facing.dy() == 0 ? facing : Face.EAST;
        float shift = (h - 5.0f) + vOff;
        List<AABB> boxes = new ArrayList<>(8);
        if (h > 0.0f) {
            boxes.add(box.local(dir, 5.4, vOff, -8.0, 9.0, h + vOff, 8.0));
        }
        boxes.add(box.local(dir, 4.0, 5.0 + shift, -8.0, 9.0, 8.2 + shift, 8.0));
        boxes.add(box.local(dir, -16.0, 8.2 + shift, -8.0, 7.6, 11.0 + shift, 8.0));
        if (!acCutoutOpen) {
            boxes.add(box.local(dir, -16.0, 11.0 + shift, -8.0, 4.0, 13.6 + shift, 8.0));
            boxes.add(box.local(dir, -16.0, 13.6 + shift, -8.0, -1.5, 15.8 + shift, 8.0));
            boxes.add(box.local(dir, -16.0, 15.8 + shift, -8.0, -7.0, 17.2 + shift, 8.0));
            boxes.add(box.local(dir, -16.0, 17.2 + shift, -8.0, -12.0, 18.2 + shift, 8.0));
        }
        return boxes;
    }

    public static Face up(Face facing) {
        return switch (facing) {
            case UP -> Face.NORTH;
            case DOWN -> Face.SOUTH;
            default -> Face.UP;
        };
    }

    public static Face right(Face facing) {
        return switch (facing) {
            case SOUTH, UP, DOWN -> Face.EAST;
            case NORTH -> Face.WEST;
            case EAST -> Face.NORTH;
            case WEST -> Face.SOUTH;
        };
    }
}
