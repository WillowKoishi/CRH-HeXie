package willow.train.hexie.core.paint;

import net.minecraft.core.Direction;

/**
 * Canonical 3D coordinate and UV mapping shared by the 3D pixel editor and the world/contraption
 * mesh compiler so painted pixels on all 6 faces (including the 4 thickness sides) match 100%
 * across all 6 block facings (NORTH/SOUTH/EAST/WEST/UP/DOWN).
 *
 * <p>Panel-local orthonormal basis (right-handed, matching viewing FRONT from outside):
 * <ul>
 *   <li>{@code F} (front outward normal) = block's {@code FACING}</li>
 *   <li>{@code U_up} (panel local up, pixel -V) = +Y for horizontal facings; -Z for UP; +Z for DOWN</li>
 *   <li>{@code R_right} (panel local right, pixel +U on FRONT) = {@code U_up x F}</li>
 * </ul>
 * Verification for SOUTH (F = +Z, U_up = +Y): R_right = (+Y) x (+Z) = +X.
 * Verification for NORTH (F = -Z, U_up = +Y): R_right = (+Y) x (-Z) = -X.
 * Verification for EAST  (F = +X, U_up = +Y): R_right = (+Y) x (+X) = -Z.
 * Verification for WEST  (F = -X, U_up = +Y): R_right = (+Y) x (-X) = +Z.
 * Verification for UP    (F = +Y, U_up = -Z): R_right = (-Z) x (+Y) = +X.
 * Verification for DOWN  (F = -Y, U_up = +Z): R_right = (+Z) x (-Y) = +X.
 */
public final class PaintFaceMath {
    private PaintFaceMath() {}

    public static Direction upDirection(Direction facing) {
        return switch (facing) {
            case UP -> Direction.NORTH;   // -Z
            case DOWN -> Direction.SOUTH; // +Z
            default -> Direction.UP;      // +Y
        };
    }

    public static Direction rightDirection(Direction facing) {
        return switch (facing) {
            case SOUTH -> Direction.EAST;  // +X
            case NORTH -> Direction.WEST;  // -X
            case EAST -> Direction.NORTH;  // -Z
            case WEST -> Direction.SOUTH;  // +Z
            case UP -> Direction.EAST;     // +X
            case DOWN -> Direction.EAST;   // +X
        };
    }

    public static Direction worldDirection(Direction facing, PaintFace localFace) {
        return switch (localFace) {
            case FRONT -> facing;
            case BACK -> facing.getOpposite();
            case TOP -> upDirection(facing);
            case BOTTOM -> upDirection(facing).getOpposite();
            case RIGHT -> rightDirection(facing);
            case LEFT -> rightDirection(facing).getOpposite();
        };
    }

    public static PaintFace localFace(Direction facing, Direction worldDir) {
        if (worldDir == facing) return PaintFace.FRONT;
        if (worldDir == facing.getOpposite()) return PaintFace.BACK;
        Direction up = upDirection(facing);
        if (worldDir == up) return PaintFace.TOP;
        if (worldDir == up.getOpposite()) return PaintFace.BOTTOM;
        Direction right = rightDirection(facing);
        if (worldDir == right) return PaintFace.RIGHT;
        return PaintFace.LEFT;
    }

    /**
     * Returns the 4 corners (TL, BL, BR, TR) in unit-cube local coordinates [0..1]^3 for {@code localFace}
     * on a panel with the given {@code facing} and thickness interval {@code [minN, maxN]} along {@code facing}.
     * Output array has length 12: {@code {tlX, tlY, tlZ, blX, blY, blZ, brX, brY, brZ, trX, trY, trZ}}.
     *
     * <p>UV convention for every face (looking directly at that face from outside):
     * <ul>
     *   <li>FRONT:  TL=(-R,+U,+maxN), +u along +R, +v along -U</li>
     *   <li>BACK:   TL=(+R,+U,+minN), +u along -R, +v along -U (or mirrored when MIRROR_FRONT)</li>
     *   <li>TOP:    TL=(-R,+U,+minN), +u along +R (0..1), +v along +F (0..t, back->front)</li>
     *   <li>BOTTOM: TL=(-R,-U,+maxN), +u along +R (0..1), +v along -F (0..t, front->back)</li>
     *   <li>LEFT:   TL=(-R,+U,+minN), +u along +F (0..t, back->front), +v along -U (0..1)</li>
     *   <li>RIGHT:  TL=(+R,+U,+maxN), +u along -F (0..t, front->back), +v along -U (0..1)</li>
     * </ul>
     */
    public static double[] localQuadCorners(Direction facing, PaintFace localFace, double minN, double maxN) {
        Direction rDir = rightDirection(facing);
        Direction uDir = upDirection(facing);
        double rx = rDir.getStepX(), ry = rDir.getStepY(), rz = rDir.getStepZ();
        double ux = uDir.getStepX(), uy = uDir.getStepY(), uz = uDir.getStepZ();
        double fx = facing.getStepX(), fy = facing.getStepY(), fz = facing.getStepZ();

        // Corner in panel-local basis (a in {-0.5,+0.5} along R, b in {-0.5,+0.5} along U, c in {minN-0.5, maxN-0.5} along F)
        // mapped to [0..1]^3 via center (0.5, 0.5, 0.5) + a*R + b*U + c*F
        double c0 = minN - 0.5;
        double c1 = maxN - 0.5;

        double[] r, u, f;
        switch (localFace) {
            case FRONT -> {
                r = new double[]{-0.5, -0.5, +0.5, +0.5};
                u = new double[]{+0.5, -0.5, -0.5, +0.5};
                f = new double[]{c1, c1, c1, c1};
            }
            case BACK -> {
                r = new double[]{+0.5, +0.5, -0.5, -0.5};
                u = new double[]{+0.5, -0.5, -0.5, +0.5};
                f = new double[]{c0, c0, c0, c0};
            }
            case TOP -> {
                r = new double[]{-0.5, -0.5, +0.5, +0.5};
                u = new double[]{+0.5, +0.5, +0.5, +0.5};
                f = new double[]{c0, c1, c1, c0};
            }
            case BOTTOM -> {
                r = new double[]{-0.5, -0.5, +0.5, +0.5};
                u = new double[]{-0.5, -0.5, -0.5, -0.5};
                f = new double[]{c1, c0, c0, c1};
            }
            case LEFT -> {
                r = new double[]{-0.5, -0.5, -0.5, -0.5};
                u = new double[]{+0.5, -0.5, -0.5, +0.5};
                f = new double[]{c0, c0, c1, c1};
            }
            default -> { // RIGHT
                r = new double[]{+0.5, +0.5, +0.5, +0.5};
                u = new double[]{+0.5, -0.5, -0.5, +0.5};
                f = new double[]{c1, c1, c0, c0};
            }
        }

        double[] out = new double[12];
        for (int i = 0; i < 4; i++) {
            out[i * 3]     = 0.5 + r[i] * rx + u[i] * ux + f[i] * fx;
            out[i * 3 + 1] = 0.5 + r[i] * ry + u[i] * uy + f[i] * fy;
            out[i * 3 + 2] = 0.5 + r[i] * rz + u[i] * uz + f[i] * fz;
        }
        return out;
    }
}
