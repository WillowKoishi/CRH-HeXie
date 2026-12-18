package willow.train.hexie.custom.paint;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.PaintTypes.OmniUvMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;

/**
 * Pure-Java single source of truth for Free Paint Omni Block (随心涂·万象方块) parametric 3D geometry.
 *
 * <p>Centered at block center {@code (0.5, 0.5, 0.5)} in facing-local orthonormal basis {@code (R, U, F)}
 * where {@code F = facing}, {@code U = PaintFaceMath.upFace(facing)}, {@code R = PaintFaceMath.rightFace(facing)}.
 * Supports both {@link OmniUvMode#PIXEL_LOCK} (automatic 16-unit tiling keeping every quad UV strictly in
 * {@code [0..1]^2}) and {@link OmniUvMode#STRETCH_FIT}.</p>
 */
public final class FreePaintOmniGeometry {
    public record Quad(
            PaintFace face,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            float nx, float ny, float nz
    ) implements PaintQuad {}

    private FreePaintOmniGeometry() {}

    public static float faceSpanU16(PaintFace face, OmniConfig cfg) {
        OmniConfig safe = cfg != null ? cfg : OmniConfig.DEFAULT;
        return switch (face) {
            case FRONT, BACK, TOP, BOTTOM -> safe.sizeX();
            case LEFT, RIGHT -> safe.sizeZ();
        };
    }

    public static float faceSpanV16(PaintFace face, OmniConfig cfg) {
        OmniConfig safe = cfg != null ? cfg : OmniConfig.DEFAULT;
        return switch (face) {
            case FRONT, BACK, LEFT, RIGHT -> safe.sizeY();
            case TOP, BOTTOM -> safe.sizeZ();
        };
    }

    public static int effectivePixelWidth(PaintFace face, OmniConfig cfg) {
        OmniConfig safe = cfg != null ? cfg : OmniConfig.DEFAULT;
        int res = safe.resolution().size();
        if (safe.uvMode() == OmniUvMode.STRETCH_FIT) return res;
        float span = Math.min(16.0f, faceSpanU16(face, safe));
        return Math.max(1, Math.min(res, Math.round(res * (span / 16.0f))));
    }

    public static int effectivePixelHeight(PaintFace face, OmniConfig cfg) {
        OmniConfig safe = cfg != null ? cfg : OmniConfig.DEFAULT;
        int res = safe.resolution().size();
        if (safe.uvMode() == OmniUvMode.STRETCH_FIT) return res;
        float span = Math.min(16.0f, faceSpanV16(face, safe));
        return Math.max(1, Math.min(res, Math.round(res * (span / 16.0f))));
    }

    /** Local cuboid extents along (R, U, F) relative to block center (0.5, 0.5, 0.5): {r0, r1, u0, u1, f0, f1}. */
    public static double[] localBasisBounds(OmniConfig cfg) {
        OmniConfig safe = cfg != null ? cfg : OmniConfig.DEFAULT;
        double halfR = safe.sizeX() / 32.0;
        double halfU = safe.sizeY() / 32.0;
        double halfF = safe.sizeZ() / 32.0;
        double cR = safe.offsetX() / 16.0;
        double cU = safe.offsetY() / 16.0;
        double cF = safe.offsetZ() / 16.0;
        return new double[]{
                cR - halfR, cR + halfR,
                cU - halfU, cU + halfU,
                cF - halfF, cF + halfF
        };
    }

    public static AABB computeLocalBounds(Face facing, OmniConfig cfg) {
        Face dir = facing != null ? facing : Face.NORTH;
        double[] b = localBasisBounds(cfg);
        Face rDir = PaintFaceMath.rightFace(dir);
        Face uDir = PaintFaceMath.upFace(dir);

        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (int ir = 0; ir < 2; ir++) {
            double r = b[ir];
            for (int iu = 0; iu < 2; iu++) {
                double u = b[2 + iu];
                for (int iF = 0; iF < 2; iF++) {
                    double f = b[4 + iF];
                    double x = 0.5 + r * rDir.dx() + u * uDir.dx() + f * dir.dx();
                    double y = 0.5 + r * rDir.dy() + u * uDir.dy() + f * dir.dy();
                    double z = 0.5 + r * rDir.dz() + u * uDir.dz() + f * dir.dz();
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

    public static AABB computeRenderBounds(Face facing, OmniConfig cfg) {
        AABB local = computeLocalBounds(facing, cfg);
        return new AABB(
                local.minX() - 0.05, local.minY() - 0.05, local.minZ() - 0.05,
                local.maxX() + 0.05, local.maxY() + 0.05, local.maxZ() + 0.05);
    }

    /** Returns the 4 outer corners (TL, BL, BR, TR) of {@code face} in block-local coordinates (CCW outward). */
    public static double[] faceCorners(Face facing, PaintFace face, OmniConfig cfg) {
        Face dir = facing != null ? facing : Face.NORTH;
        double[] b = localBasisBounds(cfg);
        double r0 = b[0], r1 = b[1];
        double u0 = b[2], u1 = b[3];
        double f0 = b[4], f1 = b[5];

        Face rDir = PaintFaceMath.rightFace(dir);
        Face uDir = PaintFaceMath.upFace(dir);
        double rx = rDir.dx(), ry = rDir.dy(), rz = rDir.dz();
        double ux = uDir.dx(), uy = uDir.dy(), uz = uDir.dz();
        double fx = dir.dx(), fy = dir.dy(), fz = dir.dz();

        double[] r, u, f;
        switch (face) {
            case FRONT -> { r = new double[]{r0, r0, r1, r1}; u = new double[]{u1, u0, u0, u1}; f = new double[]{f1, f1, f1, f1}; }
            case BACK -> { r = new double[]{r1, r1, r0, r0}; u = new double[]{u1, u0, u0, u1}; f = new double[]{f0, f0, f0, f0}; }
            case TOP -> { r = new double[]{r0, r0, r1, r1}; u = new double[]{u1, u1, u1, u1}; f = new double[]{f0, f1, f1, f0}; }
            case BOTTOM -> { r = new double[]{r0, r0, r1, r1}; u = new double[]{u0, u0, u0, u0}; f = new double[]{f1, f0, f0, f1}; }
            case LEFT -> { r = new double[]{r0, r0, r0, r0}; u = new double[]{u1, u0, u0, u1}; f = new double[]{f0, f0, f1, f1}; }
            default -> { r = new double[]{r1, r1, r1, r1}; u = new double[]{u1, u0, u0, u1}; f = new double[]{f1, f1, f0, f0}; }
        }

        double[] out = new double[12];
        for (int i = 0; i < 4; i++) {
            out[i * 3]     = 0.5 + r[i] * rx + u[i] * ux + f[i] * fx;
            out[i * 3 + 1] = 0.5 + r[i] * ry + u[i] * uy + f[i] * fy;
            out[i * 3 + 2] = 0.5 + r[i] * rz + u[i] * uz + f[i] * fz;
        }
        return out;
    }

    public static List<Quad> buildQuads(Face facing, OmniConfig cfg) {
        OmniConfig safe = cfg != null ? cfg : OmniConfig.DEFAULT;
        Face dir = facing != null ? facing : Face.NORTH;
        List<Quad> out = new ArrayList<>(12);

        for (PaintFace face : PaintFace.values()) {
            double[] c = faceCorners(dir, face, safe);
            Face wDir = PaintFaceMath.worldFace(dir, face);
            float nx = wDir.dx(), ny = wDir.dy(), nz = wDir.dz();

            if (safe.uvMode() == OmniUvMode.STRETCH_FIT) {
                out.add(new Quad(face,
                        (float) c[0], (float) c[1], (float) c[2], 0f, 0f,
                        (float) c[3], (float) c[4], (float) c[5], 0f, 1f,
                        (float) c[6], (float) c[7], (float) c[8], 1f, 1f,
                        (float) c[9], (float) c[10], (float) c[11], 1f, 0f,
                        nx, ny, nz));
                continue;
            }

            float spanU = faceSpanU16(face, safe);
            float spanV = faceSpanV16(face, safe);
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
