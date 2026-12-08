package willow.train.hexie.custom.paint;

import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;

/**
 * Pure-Java 3D coordinate and UV mapping shared by the 3D pixel editor and mesh compiler
 * across all 6 block facings ({@code NORTH/SOUTH/EAST/WEST/UP/DOWN}).
 */
public final class PaintFaceMath {
    private PaintFaceMath() {}

    public static Face upFace(Face facing) {
        return switch (facing) {
            case UP -> Face.NORTH;
            case DOWN -> Face.SOUTH;
            default -> Face.UP;
        };
    }

    public static Face rightFace(Face facing) {
        return switch (facing) {
            case SOUTH, UP, DOWN -> Face.EAST;
            case NORTH -> Face.WEST;
            case EAST -> Face.NORTH;
            case WEST -> Face.SOUTH;
        };
    }

    public static Face worldFace(Face facing, PaintFace localFace) {
        return switch (localFace) {
            case FRONT -> facing;
            case BACK -> facing.opposite();
            case TOP -> upFace(facing);
            case BOTTOM -> upFace(facing).opposite();
            case RIGHT -> rightFace(facing);
            case LEFT -> rightFace(facing).opposite();
        };
    }

    public static PaintFace localFace(Face facing, Face worldDir) {
        if (worldDir == facing) return PaintFace.FRONT;
        if (worldDir == facing.opposite()) return PaintFace.BACK;
        Face up = upFace(facing);
        if (worldDir == up) return PaintFace.TOP;
        if (worldDir == up.opposite()) return PaintFace.BOTTOM;
        Face right = rightFace(facing);
        if (worldDir == right) return PaintFace.RIGHT;
        return PaintFace.LEFT;
    }

    /**
     * Returns the 4 corners (TL, BL, BR, TR) in unit-cube local coordinates {@code [0..1]^3}
     * for {@code localFace} with thickness interval {@code [minN, maxN]} along {@code facing}.
     */
    public static double[] localQuadCorners(Face facing, PaintFace localFace, double minN, double maxN) {
        Face rDir = rightFace(facing);
        Face uDir = upFace(facing);
        double rx = rDir.dx(), ry = rDir.dy(), rz = rDir.dz();
        double ux = uDir.dx(), uy = uDir.dy(), uz = uDir.dz();
        double fx = facing.dx(), fy = facing.dy(), fz = facing.dz();

        double c0 = minN - 0.5;
        double c1 = maxN - 0.5;
        double[] r, u, f;
        switch (localFace) {
            case FRONT -> { r = new double[]{-0.5, -0.5, 0.5, 0.5}; u = new double[]{0.5, -0.5, -0.5, 0.5}; f = new double[]{c1, c1, c1, c1}; }
            case BACK -> { r = new double[]{0.5, 0.5, -0.5, -0.5}; u = new double[]{0.5, -0.5, -0.5, 0.5}; f = new double[]{c0, c0, c0, c0}; }
            case TOP -> { r = new double[]{-0.5, -0.5, 0.5, 0.5}; u = new double[]{0.5, 0.5, 0.5, 0.5}; f = new double[]{c0, c1, c1, c0}; }
            case BOTTOM -> { r = new double[]{-0.5, -0.5, 0.5, 0.5}; u = new double[]{-0.5, -0.5, -0.5, -0.5}; f = new double[]{c1, c0, c0, c1}; }
            case LEFT -> { r = new double[]{-0.5, -0.5, -0.5, -0.5}; u = new double[]{0.5, -0.5, -0.5, 0.5}; f = new double[]{c0, c0, c1, c1}; }
            default -> { r = new double[]{0.5, 0.5, 0.5, 0.5}; u = new double[]{0.5, -0.5, -0.5, 0.5}; f = new double[]{c1, c1, c0, c0}; }
        }
        double[] out = new double[12];
        for (int i = 0; i < 4; i++) {
            out[i * 3] = 0.5 + r[i] * rx + u[i] * ux + f[i] * fx;
            out[i * 3 + 1] = 0.5 + r[i] * ry + u[i] * uy + f[i] * fy;
            out[i * 3 + 2] = 0.5 + r[i] * rz + u[i] * uz + f[i] * fz;
        }
        return out;
    }
}
