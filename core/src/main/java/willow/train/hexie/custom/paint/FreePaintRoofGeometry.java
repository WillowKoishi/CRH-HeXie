package willow.train.hexie.custom.paint;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;

/**
 * Pure-Java verbatim port of {@code FreePaintRoofGeometry}: single source of truth for the
 * 3-zone parametric roof (Wall, Eave/Ceiling/AC Deck, Toggleable Blue Crown) geometry and collision boxes.
 */
public final class FreePaintRoofGeometry {
    public enum QuadKind { SLOT_TEXTURE, GUTTER_SOLID, EDGE_SOLID }

    public record Quad(
            QuadKind kind,
            RoofPaintSlot slot,
            RoofPaintSlot.Zone zone,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            float nx, float ny, float nz
    ) implements PaintQuad {}

    public static final float EAVE_UPPER_ARC = 3.5609f;
    public static final float EAVE_LOWER_ARC = 3.2985f;
    public static final float EAVE_TOTAL_ARC = EAVE_UPPER_ARC + EAVE_LOWER_ARC;

    public static final float CEIL_SLOPE_ARC = 4.3863f;
    public static final float CEIL_SIDE_FLAT = 10.4000f;
    public static final float CEIL_SIDE_TOTAL = CEIL_SLOPE_ARC + CEIL_SIDE_FLAT;
    public static final float CEIL_MID_FLAT = 8.0000f;

    public static final float AC_DECK_SIDE_LEN = 14.0000f;
    public static final float AC_DECK_MID_LEN = 8.0000f;

    public static final float CROWN_SEG1_ARC = 5.1971f;
    public static final float CROWN_SEG2_ARC = 5.2347f;
    public static final float CROWN_SEG3_ARC = 4.9520f;
    public static final float CROWN_SIDE_TOTAL = CROWN_SEG1_ARC + CROWN_SEG2_ARC + CROWN_SEG3_ARC;
    public static final float CROWN_SEG4_ARC = 6.0828f;
    public static final float CROWN_SEG5_ARC = 2.0000f;
    public static final float CROWN_MID_TOTAL = CROWN_SEG4_ARC + CROWN_SEG5_ARC;

    private static final float GUTTER_DIAG = 0.42426407f;

    private FreePaintRoofGeometry() {}

    public static List<Quad> buildQuads(Face facing, FreePaintConfigs.RoofConfig cfg, boolean acCutoutOpen) {
        if (cfg == null) cfg = FreePaintConfigs.RoofConfig.DEFAULT;
        Face dir = isHorizontal(facing) ? facing : Face.EAST;

        float h = cfg.wallHeight();
        float vOff = cfg.verticalOffset();
        float yBot = vOff, yWallTop = h + vOff, shift = (h - 5.0f) + vOff;
        float y5 = 5.0f + shift, y82 = 8.2f + shift, y11 = 11.0f + shift;
        float y136 = 13.6f + shift, y158 = 15.8f + shift, y172 = 17.2f + shift, y182 = 18.2f + shift;

        List<Quad> quads = new ArrayList<>(56);
        if (h > 0.0f) {
            float wallMaxV = h / 16.0f;
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.WALL_OUTER, RoofPaintSlot.Zone.WALL,
                    9.0f, yWallTop, 9.0f, yBot, false, 0.0f, wallMaxV);
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.WALL_INNER, RoofPaintSlot.Zone.WALL,
                    5.4f, yWallTop, 6.4f, yBot, true, 0.0f, wallMaxV);
            addExtruded(quads, dir, QuadKind.EDGE_SOLID, null, RoofPaintSlot.Zone.WALL,
                    9.0f, yBot, 6.4f, yBot, false, 0.0f, 1.0f);
            addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.WALL,
                    9.0f, yBot, 9.0f, yWallTop, 5.4f, yWallTop, 6.4f, yBot);
        } else {
            addExtruded(quads, dir, QuadKind.EDGE_SOLID, null, RoofPaintSlot.Zone.EAVE,
                    9.0f, y5, 5.4f, y5, false, 0.0f, 1.0f);
        }

        if (cfg.gutterEnabled()) {
            float gy = 4.75f + shift, gx = 9.0f, r = GUTTER_DIAG;
            addExtruded(quads, dir, QuadKind.GUTTER_SOLID, null, RoofPaintSlot.Zone.EAVE, gx, gy + r, gx + r, gy, false, 0f, 1f);
            addExtruded(quads, dir, QuadKind.GUTTER_SOLID, null, RoofPaintSlot.Zone.EAVE, gx + r, gy, gx, gy - r, false, 0f, 1f);
            addExtruded(quads, dir, QuadKind.GUTTER_SOLID, null, RoofPaintSlot.Zone.EAVE, gx, gy - r, gx - r, gy, false, 0f, 1f);
            addExtruded(quads, dir, QuadKind.GUTTER_SOLID, null, RoofPaintSlot.Zone.EAVE, gx - r, gy, gx, gy + r, false, 0f, 1f);
            addEndCaps(quads, dir, QuadKind.GUTTER_SOLID, RoofPaintSlot.Zone.EAVE, gx, gy - r, gx + r, gy, gx, gy + r, gx - r, gy);
        }

        float eaveV1 = EAVE_UPPER_ARC / 16.0f, eaveV2 = EAVE_TOTAL_ARC / 16.0f;
        addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.EAVE_OUTER, RoofPaintSlot.Zone.EAVE, 6.0f, y11, 8.2f, y82, false, 0f, eaveV1);
        addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.EAVE_OUTER, RoofPaintSlot.Zone.EAVE, 8.2f, y82, 9.0f, y5, false, eaveV1, eaveV2);

        float ceilV1 = CEIL_SLOPE_ARC / 16.0f, ceilV2 = CEIL_SIDE_TOTAL / 16.0f;
        addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CEILING_SIDE, RoofPaintSlot.Zone.EAVE, 5.4f, y5, 2.4f, y82, false, 0f, ceilV1);
        addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CEILING_SIDE, RoofPaintSlot.Zone.EAVE, 2.4f, y82, -8.0f, y82, false, ceilV1, ceilV2);
        addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CEILING_MID, RoofPaintSlot.Zone.EAVE, -8.0f, y82, -16.0f, y82, false, 0f, CEIL_MID_FLAT / 16.0f);

        if (acCutoutOpen) {
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.AC_DECK_SIDE, RoofPaintSlot.Zone.EAVE, -8.0f, y11, 6.0f, y11, false, AC_DECK_SIDE_LEN / 16.0f, 0f);
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.AC_DECK_MID, RoofPaintSlot.Zone.EAVE, -16.0f, y11, -8.0f, y11, false, AC_DECK_MID_LEN / 16.0f, 0f);
        }

        addExtruded(quads, dir, QuadKind.EDGE_SOLID, null, RoofPaintSlot.Zone.EAVE, -16.0f, y82, -16.0f, y11, false, 0f, 1f);
        addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.EAVE, 9.0f, y5, 8.2f, y82, 2.4f, y82, 5.4f, y5);
        addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.EAVE, 8.2f, y82, 6.0f, y11, 0.2f, y11, 2.4f, y82);
        addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.EAVE, 2.4f, y82, 0.2f, y11, -8.0f, y11, -8.0f, y82);
        addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.EAVE, -8.0f, y82, -8.0f, y11, -16.0f, y11, -16.0f, y82);

        if (!acCutoutOpen) {
            float cV1 = CROWN_SEG1_ARC / 16.0f, cV2 = (CROWN_SEG1_ARC + CROWN_SEG2_ARC) / 16.0f, cV3 = CROWN_SIDE_TOTAL / 16.0f;
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CROWN_SIDE, RoofPaintSlot.Zone.CROWN, 1.5f, y136, 6.0f, y11, false, cV1, 0f);
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CROWN_SIDE, RoofPaintSlot.Zone.CROWN, -3.25f, y158, 1.5f, y136, false, cV2, cV1);
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CROWN_SIDE, RoofPaintSlot.Zone.CROWN, -8.0f, y172, -3.25f, y158, false, cV3, cV2);
            float mV1 = CROWN_SEG4_ARC / 16.0f, mV2 = CROWN_MID_TOTAL / 16.0f;
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CROWN_MID, RoofPaintSlot.Zone.CROWN, -14.0f, y182, -8.0f, y172, false, mV1, 0f);
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CROWN_MID, RoofPaintSlot.Zone.CROWN, -16.0f, y182, -14.0f, y182, false, mV2, mV1);
            addExtruded(quads, dir, QuadKind.EDGE_SOLID, null, RoofPaintSlot.Zone.CROWN, -16.0f, y11, -16.0f, y182, false, 0f, 1f);
            addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.CROWN, 6.0f, y11, 1.5f, y136, -3.25f, y158, -1.0f, y11);
            addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.CROWN, -1.0f, y11, -3.25f, y158, -8.0f, y172, -8.0f, y11);
            addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.CROWN, -8.0f, y11, -8.0f, y172, -14.0f, y182, -14.0f, y11);
            addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.CROWN, -14.0f, y11, -14.0f, y182, -16.0f, y182, -16.0f, y11);
        }
        return quads;
    }

    /** Pure-Java collision AABBs matching legacy {@code computeShape} verbatim for Z0 CollisionProvider. */
    public static List<AABB> computeCollisionBoxes(Face facing, FreePaintConfigs.RoofConfig cfg, boolean acCutoutOpen) {
        if (cfg == null) cfg = FreePaintConfigs.RoofConfig.DEFAULT;
        Face dir = isHorizontal(facing) ? facing : Face.EAST;
        float h = cfg.wallHeight();
        float vOff = cfg.verticalOffset(), shift = (h - 5.0f) + vOff;
        List<AABB> boxes = new ArrayList<>(8);
        if (h > 0.0f) boxes.add(orientedBox(dir, 5.4, vOff, -8.0, 9.0, h + vOff, 8.0));
        boxes.add(orientedBox(dir, 4.0, 5.0 + shift, -8.0, 9.0, 8.2 + shift, 8.0));
        boxes.add(orientedBox(dir, -16.0, 8.2 + shift, -8.0, 7.6, 11.0 + shift, 8.0));
        if (!acCutoutOpen) {
            boxes.add(orientedBox(dir, -16.0, 11.0 + shift, -8.0, 4.0, 13.6 + shift, 8.0));
            boxes.add(orientedBox(dir, -16.0, 13.6 + shift, -8.0, -1.5, 15.8 + shift, 8.0));
            boxes.add(orientedBox(dir, -16.0, 15.8 + shift, -8.0, -7.0, 17.2 + shift, 8.0));
            boxes.add(orientedBox(dir, -16.0, 17.2 + shift, -8.0, -12.0, 18.2 + shift, 8.0));
        }
        return boxes;
    }

    /** Enclosing render AABB covering all generated roof quads (for culling / frustum bounds). */
    public static AABB computeRenderBounds(Face facing, FreePaintConfigs.RoofConfig cfg, boolean acCutoutOpen) {
        if (cfg == null) cfg = FreePaintConfigs.RoofConfig.DEFAULT;
        Face dir = isHorizontal(facing) ? facing : Face.EAST;
        float h = cfg.wallHeight();
        float vOff = cfg.verticalOffset();
        float shift = (h - 5.0f) + vOff;
        float minY = Math.min(vOff, 4.3f + shift);
        float maxY = acCutoutOpen ? (11.0f + shift) : (18.2f + shift);
        float maxX = cfg.gutterEnabled() ? (9.0f + GUTTER_DIAG) : 9.0f;
        return orientedBox(dir, -16.0, minY, -8.0, maxX, maxY, 8.0);
    }

    private static AABB orientedBox(Face dir, double bx0, double by0, double bz0, double bx1, double by1, double bz1) {
        float[] p0 = toLocal(dir, (float) bx0, (float) by0, (float) bz0);
        float[] p1 = toLocal(dir, (float) bx1, (float) by1, (float) bz1);
        return new AABB(
                Math.min(p0[0], p1[0]), Math.min(p0[1], p1[1]), Math.min(p0[2], p1[2]),
                Math.max(p0[0], p1[0]), Math.max(p0[1], p1[1]), Math.max(p0[2], p1[2]));
    }

    private static void addExtruded(List<Quad> out, Face dir, QuadKind kind, RoofPaintSlot slot, RoofPaintSlot.Zone zone,
                                    float ax, float ay, float bx, float by, boolean flipZ, float vA, float vB) {
        float zLeft = flipZ ? -8.0f : 8.0f, zRight = flipZ ? 8.0f : -8.0f;
        float[] p0 = toLocal(dir, ax, ay, zLeft), p1 = toLocal(dir, bx, by, zLeft);
        float[] p2 = toLocal(dir, bx, by, zRight), p3 = toLocal(dir, ax, ay, zRight);
        addQuadComputedNormal(out, kind, slot, zone,
                p0[0], p0[1], p0[2], 0f, vA, p1[0], p1[1], p1[2], 0f, vB,
                p2[0], p2[1], p2[2], 1f, vB, p3[0], p3[1], p3[2], 1f, vA);
    }

    private static void addEndCaps(List<Quad> out, Face dir, QuadKind kind, RoofPaintSlot.Zone zone,
                                   float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy) {
        float[] zp0 = toLocal(dir, ax, ay, 8f), zp1 = toLocal(dir, bx, by, 8f), zp2 = toLocal(dir, cx, cy, 8f), zp3 = toLocal(dir, dx, dy, 8f);
        addQuadComputedNormal(out, kind, null, zone, zp0[0], zp0[1], zp0[2], 0f, 0f, zp1[0], zp1[1], zp1[2], 0f, 1f, zp2[0], zp2[1], zp2[2], 1f, 1f, zp3[0], zp3[1], zp3[2], 1f, 0f);
        float[] zn0 = toLocal(dir, dx, dy, -8f), zn1 = toLocal(dir, cx, cy, -8f), zn2 = toLocal(dir, bx, by, -8f), zn3 = toLocal(dir, ax, ay, -8f);
        addQuadComputedNormal(out, kind, null, zone, zn0[0], zn0[1], zn0[2], 0f, 0f, zn1[0], zn1[1], zn1[2], 0f, 1f, zn2[0], zn2[1], zn2[2], 1f, 1f, zn3[0], zn3[1], zn3[2], 1f, 0f);
    }

    private static void addQuadComputedNormal(List<Quad> out, QuadKind kind, RoofPaintSlot slot, RoofPaintSlot.Zone zone,
                                              float x0, float y0, float z0, float u0, float v0,
                                              float x1, float y1, float z1, float u1, float v1,
                                              float x2, float y2, float z2, float u2, float v2,
                                              float x3, float y3, float z3, float u3, float v3) {
        float e1x = x1 - x0, e1y = y1 - y0, e1z = z1 - z0;
        float e2x = x2 - x0, e2y = y2 - y0, e2z = z2 - z0;
        float nx = e1y * e2z - e1z * e2y, ny = e1z * e2x - e1x * e2z, nz = e1x * e2y - e1y * e2x;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-6f) return;
        out.add(new Quad(kind, slot, zone, x0, y0, z0, u0, v0, x1, y1, z1, u1, v1,
                x2, y2, z2, u2, v2, x3, y3, z3, u3, v3, nx / len, ny / len, nz / len));
    }

    public static float[] toLocal(Face dir, float bx, float by, float bz) {
        float dx = bx / 16.0f, dy = by / 16.0f, dz = bz / 16.0f;
        return switch (dir) {
            case EAST -> new float[]{0.5f + dx, dy, 0.5f + dz};
            case SOUTH -> new float[]{0.5f - dz, dy, 0.5f + dx};
            case WEST -> new float[]{0.5f - dx, dy, 0.5f - dz};
            case NORTH -> new float[]{0.5f + dz, dy, 0.5f - dx};
            default -> new float[]{0.5f + dx, dy, 0.5f + dz};
        };
    }

    private static boolean isHorizontal(Face f) {
        return f == Face.NORTH || f == Face.SOUTH || f == Face.EAST || f == Face.WEST;
    }
}
