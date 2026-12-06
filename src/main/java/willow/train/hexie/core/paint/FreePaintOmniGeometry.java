package willow.train.hexie.core.paint;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Single source of truth for the Free Paint Omni Block (随心涂·万象方块) parametric 3D geometry.
 * <p>
 * Centered at block center {@code (0.5, 0.5, 0.5)} in panel-local orthonormal basis {@code (R, U, F)}
 * where {@code F = facing}, {@code U = PaintFaceMath.upDirection(facing)}, {@code R = PaintFaceMath.rightDirection(facing)}:
 * <ul>
 *   <li>{@code sizeX, offsetX} operate along {@code R} (width)</li>
 *   <li>{@code sizeY, offsetY} operate along {@code U} (height)</li>
 *   <li>{@code sizeZ, offsetZ} operate along {@code F} (depth)</li>
 * </ul>
 * When {@code size = (16, 16, 16)} and {@code offset = (0, 0, 0)}, the cuboid matches the exact unit block {@code [0..1]^3}.
 */
public final class FreePaintOmniGeometry {
    /**
     * A single CCW outward-facing quad (with tiled sub-quads emitted when {@link OmniUvMode#PIXEL_LOCK}
     * exceeds 16 sixteenths so every quad's UV stays strictly within {@code [0..1]^2}!).
     */
    public record Quad(
            PaintFace face,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            float nx, float ny, float nz
    ) {}

    private FreePaintOmniGeometry() {}

    /** Width in 1/16 block units along a face's local +U axis. */
    public static float faceSpanU16(PaintFace face, FreePaintOmniConfig cfg) {
        if (cfg == null) cfg = FreePaintOmniConfig.DEFAULT;
        return switch (face) {
            case FRONT, BACK, TOP, BOTTOM -> cfg.sizeX();
            case LEFT, RIGHT -> cfg.sizeZ();
        };
    }

    /** Height in 1/16 block units along a face's local +V axis. */
    public static float faceSpanV16(PaintFace face, FreePaintOmniConfig cfg) {
        if (cfg == null) cfg = FreePaintOmniConfig.DEFAULT;
        return switch (face) {
            case FRONT, BACK, LEFT, RIGHT -> cfg.sizeY();
            case TOP, BOTTOM -> cfg.sizeZ();
        };
    }

    /** Effective editable pixel width for a face in the 2D/3D editor. */
    public static int effectivePixelWidth(PaintFace face, FreePaintOmniConfig cfg) {
        if (cfg == null) cfg = FreePaintOmniConfig.DEFAULT;
        int res = cfg.resolution().size();
        if (cfg.uvMode() == OmniUvMode.STRETCH_FIT) return res;
        float span = Math.min(16.0f, faceSpanU16(face, cfg));
        return Math.max(1, Math.min(res, Math.round(res * (span / 16.0f))));
    }

    /** Effective editable pixel height for a face in the 2D/3D editor. */
    public static int effectivePixelHeight(PaintFace face, FreePaintOmniConfig cfg) {
        if (cfg == null) cfg = FreePaintOmniConfig.DEFAULT;
        int res = cfg.resolution().size();
        if (cfg.uvMode() == OmniUvMode.STRETCH_FIT) return res;
        float span = Math.min(16.0f, faceSpanV16(face, cfg));
        return Math.max(1, Math.min(res, Math.round(res * (span / 16.0f))));
    }

    /** Local cuboid extents along (R, U, F) relative to block center (0.5, 0.5, 0.5): {r0, r1, u0, u1, f0, f1}. */
    public static double[] localBasisBounds(FreePaintOmniConfig cfg) {
        if (cfg == null) cfg = FreePaintOmniConfig.DEFAULT;
        double halfR = cfg.sizeX() / 32.0;
        double halfU = cfg.sizeY() / 32.0;
        double halfF = cfg.sizeZ() / 32.0;
        double cR = cfg.offsetX() / 16.0;
        double cU = cfg.offsetY() / 16.0;
        double cF = cfg.offsetZ() / 16.0;
        return new double[]{
                cR - halfR, cR + halfR,
                cU - halfU, cU + halfU,
                cF - halfF, cF + halfF
        };
    }

    /** Exact local AABB in block-local coordinates for any of the 6 facings. */
    public static AABB computeLocalBounds(Direction facing, FreePaintOmniConfig cfg) {
        Direction dir = facing != null ? facing : Direction.NORTH;
        double[] b = localBasisBounds(cfg);
        Direction rDir = PaintFaceMath.rightDirection(dir);
        Direction uDir = PaintFaceMath.upDirection(dir);

        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (int ir = 0; ir < 2; ir++) {
            double r = b[ir];
            for (int iu = 0; iu < 2; iu++) {
                double u = b[2 + iu];
                for (int iF = 0; iF < 2; iF++) {
                    double f = b[4 + iF];
                    double x = 0.5 + r * rDir.getStepX() + u * uDir.getStepX() + f * dir.getStepX();
                    double y = 0.5 + r * rDir.getStepY() + u * uDir.getStepY() + f * dir.getStepY();
                    double z = 0.5 + r * rDir.getStepZ() + u * uDir.getStepZ() + f * dir.getStepZ();
                    if (x < minX) minX = x;
                    if (y < minY) minY = y;
                    if (z < minZ) minZ = z;
                    if (x > maxX) maxX = x;
                    if (y > maxY) maxY = y;
                    if (z > maxZ) maxZ = z;
                }
            }
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /** Exact selection / collision VoxelShape matching size, offset, and 6-way facing. */
    public static VoxelShape computeShape(Direction facing, FreePaintOmniConfig cfg) {
        AABB aabb = computeLocalBounds(facing, cfg);
        return Shapes.box(aabb.minX, aabb.minY, aabb.minZ, aabb.maxX, aabb.maxY, aabb.maxZ);
    }

    /** Expanded local render bounds covering max possible offset + size. */
    public static AABB computeRenderBounds(Direction facing, FreePaintOmniConfig cfg) {
        return computeLocalBounds(facing, cfg).inflate(0.05);
    }

    /**
     * Returns the 4 outer corners (TL, BL, BR, TR) of {@code face} in block-local coordinates
     * matching {@link PaintFaceMath}'s exact outward CCW convention.
     */
    public static double[] faceCorners(Direction facing, PaintFace face, FreePaintOmniConfig cfg) {
        Direction dir = facing != null ? facing : Direction.NORTH;
        double[] b = localBasisBounds(cfg);
        double r0 = b[0], r1 = b[1];
        double u0 = b[2], u1 = b[3];
        double f0 = b[4], f1 = b[5];

        Direction rDir = PaintFaceMath.rightDirection(dir);
        Direction uDir = PaintFaceMath.upDirection(dir);
        double rx = rDir.getStepX(), ry = rDir.getStepY(), rz = rDir.getStepZ();
        double ux = uDir.getStepX(), uy = uDir.getStepY(), uz = uDir.getStepZ();
        double fx = dir.getStepX(), fy = dir.getStepY(), fz = dir.getStepZ();

        double[] r, u, f;
        switch (face) {
            case FRONT -> {
                r = new double[]{r0, r0, r1, r1};
                u = new double[]{u1, u0, u0, u1};
                f = new double[]{f1, f1, f1, f1};
            }
            case BACK -> {
                r = new double[]{r1, r1, r0, r0};
                u = new double[]{u1, u0, u0, u1};
                f = new double[]{f0, f0, f0, f0};
            }
            case TOP -> {
                r = new double[]{r0, r0, r1, r1};
                u = new double[]{u1, u1, u1, u1};
                f = new double[]{f0, f1, f1, f0};
            }
            case BOTTOM -> {
                r = new double[]{r0, r0, r1, r1};
                u = new double[]{u0, u0, u0, u0};
                f = new double[]{f1, f0, f0, f1};
            }
            case LEFT -> {
                r = new double[]{r0, r0, r0, r0};
                u = new double[]{u1, u0, u0, u1};
                f = new double[]{f0, f0, f1, f1};
            }
            default -> { // RIGHT
                r = new double[]{r1, r1, r1, r1};
                u = new double[]{u1, u0, u0, u1};
                f = new double[]{f1, f1, f0, f0};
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

    /**
     * Generates all outward-facing CCW quads for the 6 faces.
     * In {@link OmniUvMode#PIXEL_LOCK}, faces wider/taller than 16 sixteenths are automatically subdivided
     * at 16-unit tile seams so every emitted quad keeps UVs strictly within {@code [0..1]^2} (compatible with
     * GL_CLAMP_TO_EDGE dynamic textures &amp; HexieRenderEngine without UV bleed!).
     */
    public static List<Quad> buildQuads(Direction facing, FreePaintOmniConfig cfg) {
        if (cfg == null) cfg = FreePaintOmniConfig.DEFAULT;
        Direction dir = facing != null ? facing : Direction.NORTH;
        List<Quad> out = new ArrayList<>(12);

        for (PaintFace face : PaintFace.values()) {
            double[] c = faceCorners(dir, face, cfg);
            Direction wDir = PaintFaceMath.worldDirection(dir, face);
            float nx = wDir.getStepX(), ny = wDir.getStepY(), nz = wDir.getStepZ();

            if (cfg.uvMode() == OmniUvMode.STRETCH_FIT) {
                out.add(new Quad(face,
                        (float) c[0], (float) c[1], (float) c[2], 0f, 0f,
                        (float) c[3], (float) c[4], (float) c[5], 0f, 1f,
                        (float) c[6], (float) c[7], (float) c[8], 1f, 1f,
                        (float) c[9], (float) c[10], (float) c[11], 1f, 0f,
                        nx, ny, nz));
                continue;
            }

            // PIXEL_LOCK: emit 1..2 tiles per axis (max size = 32 -> at most 2x2 = 4 clean quads per face)
            float spanU = faceSpanU16(face, cfg);
            float spanV = faceSpanV16(face, cfg);
            int uTiles = Math.max(1, (int) Math.ceil(spanU / 16.0f - 1e-4f));
            int vTiles = Math.max(1, (int) Math.ceil(spanV / 16.0f - 1e-4f));

            for (int iv = 0; iv < vTiles; iv++) {
                float vStart = iv * 16.0f;
                float vEnd = Math.min(spanV, vStart + 16.0f);
                double fv0 = vStart / (double) spanV;
                double fv1 = vEnd / (double) spanV;
                float tv1 = Math.min(1.0f, (vEnd - vStart) / 16.0f);

                for (int iu = 0; iu < uTiles; iu++) {
                    float uStart = iu * 16.0f;
                    float uEnd = Math.min(spanU, uStart + 16.0f);
                    double fu0 = uStart / (double) spanU;
                    double fu1 = uEnd / (double) spanU;
                    float tu1 = Math.min(1.0f, (uEnd - uStart) / 16.0f);

                    float[] p0 = bilerpCorner(c, fu0, fv0);
                    float[] p1 = bilerpCorner(c, fu0, fv1);
                    float[] p2 = bilerpCorner(c, fu1, fv1);
                    float[] p3 = bilerpCorner(c, fu1, fv0);

                    out.add(new Quad(face,
                            p0[0], p0[1], p0[2], 0f, 0f,
                            p1[0], p1[1], p1[2], 0f, tv1,
                            p2[0], p2[1], p2[2], tu1, tv1,
                            p3[0], p3[1], p3[2], tu1, 0f,
                            nx, ny, nz));
                }
            }
        }
        return out;
    }

    private static float[] bilerpCorner(double[] c, double u, double v) {
        // c: 0=TL(u=0,v=0), 3=BL(u=0,v=1), 6=BR(u=1,v=1), 9=TR(u=1,v=0)
        double topX = c[0] + (c[9] - c[0]) * u;
        double topY = c[1] + (c[10] - c[1]) * u;
        double topZ = c[2] + (c[11] - c[2]) * u;
        double botX = c[3] + (c[6] - c[3]) * u;
        double botY = c[4] + (c[7] - c[4]) * u;
        double botZ = c[5] + (c[8] - c[5]) * u;
        return new float[]{
                (float) (topX + (botX - topX) * v),
                (float) (topY + (botY - topY) * v),
                (float) (topZ + (botZ - topZ) * v)
        };
    }
}
