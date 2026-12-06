package willow.train.hexie.core.paint;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Single source of truth for the Free Paint Roof (随心涂·车棚) parametric 3D geometry,
 * directly modeled from {@code art_assets/normal_speed_carriage/carriage25g/随心棚.bbmodel}.
 * <p>
 * Used identically by:
 * <ul>
 *   <li>World &amp; Create contraption {@code CompiledMesh} compilation ({@code FreePaintGroups})</li>
 *   <li>Interactive 3D painting viewport &amp; ray-triangle pixel picking ({@code FreePaintRoof3DViewport})</li>
 *   <li>3D item &amp; ghost placement preview rendering ({@code FreePaintRoofItemRenderer})</li>
 *   <li>Dynamic {@link VoxelShape} collision/selection boxes ({@code FreePaintRoofBlock})</li>
 * </ul>
 * <p>
 * Canonical coordinates ({@code Direction.EAST}):
 * <ul>
 *   <li>Outer wall faces {@code +X} ({@code bx = +9.0 -> x = 17/16 = 1.0625}).</li>
 *   <li>Roof extends inward along {@code -X} to carriage centerline ({@code bx = -16.0 -> x = -8/16 = -0.5}).</li>
 *   <li>Carriage longitudinal axis runs along {@code Z} ({@code bz in [-8, +8] -> z in [0, 1]}).</li>
 *   <li>Other horizontal facings rotate right-handedly around block center {@code (0.5, *, 0.5)}, preserving
 *       exact CCW outward face winding for all 4 orientations.</li>
 * </ul>
 */
public final class FreePaintRoofGeometry {
    /** Material role for each generated quad. */
    public enum QuadKind {
        /** Textured quad backed by {@link #slot()}. */
        SLOT_TEXTURE,
        /** Rain gutter solid-colored quad using {@code config.gutterColorRgb()}. */
        GUTTER_SOLID,
        /** Cross-section end cap / seam trim using {@code config.edgeColorRgb()}. */
        EDGE_SOLID
    }

    /**
     * A single CCW outward-facing quad in block-local coordinates (where {@code [0..1]^3} is the owning block cell).
     * Vertices are ordered {@code (0: TL, 1: BL, 2: BR, 3: TR)} with unit outward normal {@code (nx, ny, nz)}.
     */
    public record Quad(
            QuadKind kind,
            RoofPaintSlot slot,
            RoofPaintSlot.Zone zone,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            float nx, float ny, float nz
    ) {}

    // Unfolded cross-section arc lengths in 1/16 block pixel units (verified from 随心棚.bbmodel):
    public static final float EAVE_UPPER_ARC = 3.5609f;  // (6.0, 11.0) -> (8.2, 8.2)
    public static final float EAVE_LOWER_ARC = 3.2985f;  // (8.2, 8.2) -> (9.0, 5.0)
    public static final float EAVE_TOTAL_ARC = EAVE_UPPER_ARC + EAVE_LOWER_ARC; // 6.8594 px

    public static final float CEIL_SLOPE_ARC = 4.3863f;  // (5.4, 5.0) -> (2.4, 8.2)
    public static final float CEIL_SIDE_FLAT = 10.4000f; // (2.4, 8.2) -> (-8.0, 8.2)
    public static final float CEIL_SIDE_TOTAL = CEIL_SLOPE_ARC + CEIL_SIDE_FLAT; // 14.7863 px
    public static final float CEIL_MID_FLAT = 8.0000f;   // (-8.0, 8.2) -> (-16.0, 8.2)

    public static final float AC_DECK_SIDE_LEN = 14.0000f; // (6.0, 11.0) -> (-8.0, 11.0)
    public static final float AC_DECK_MID_LEN = 8.0000f;   // (-8.0, 11.0) -> (-16.0, 11.0)

    public static final float CROWN_SEG1_ARC = 5.1971f;  // (6.0, 11.0) -> (1.5, 13.6)
    public static final float CROWN_SEG2_ARC = 5.2347f;  // (1.5, 13.6) -> (-3.25, 15.8)
    public static final float CROWN_SEG3_ARC = 4.9520f;  // (-3.25, 15.8) -> (-8.0, 17.2)
    public static final float CROWN_SIDE_TOTAL = CROWN_SEG1_ARC + CROWN_SEG2_ARC + CROWN_SEG3_ARC; // 15.3838 px
    public static final float CROWN_SEG4_ARC = 6.0828f;  // (-8.0, 17.2) -> (-14.0, 18.2)
    public static final float CROWN_SEG5_ARC = 2.0000f;  // (-14.0, 18.2) -> (-16.0, 18.2)
    public static final float CROWN_MID_TOTAL = CROWN_SEG4_ARC + CROWN_SEG5_ARC; // 8.0828 px

    private static final float GUTTER_DIAG = 0.42426407f; // 0.3 * sqrt(2)

    private FreePaintRoofGeometry() {}

    /**
     * Generates all outward-facing CCW quads for the roof block in local block coordinates.
     *
     * @param facing       horizontal facing (outer wall direction; defaults to EAST if non-horizontal)
     * @param cfg          roof config (wallHeight, verticalOffset, gutterEnabled)
     * @param acCutoutOpen true when the blue crown zone is hidden/cut out for AC installation
     */
    public static List<Quad> buildQuads(Direction facing, FreePaintRoofConfig cfg, boolean acCutoutOpen) {
        if (cfg == null) cfg = FreePaintRoofConfig.DEFAULT;
        Direction dir = (facing != null && facing.getAxis().isHorizontal()) ? facing : Direction.EAST;

        float h = cfg.wallHeight();
        float vOff = cfg.verticalOffset();
        float yBot = vOff;
        float yWallTop = h + vOff;
        // Shift applied to eave, rain gutter, and crown relative to the baseline model (h = 5, vOff = 0)
        float shift = (h - 5.0f) + vOff;

        float y5 = 5.0f + shift;     // == yWallTop
        float y82 = 8.2f + shift;
        float y11 = 11.0f + shift;
        float y136 = 13.6f + shift;
        float y158 = 15.8f + shift;
        float y172 = 17.2f + shift;
        float y182 = 18.2f + shift;

        List<Quad> quads = new ArrayList<>(56);

        // =========================================================================
        // 1. RED ZONE — Adjustable-height wall panel (车厢墙板)
        // =========================================================================
        if (h > 0) {
            float wallMaxV = h / 16.0f;
            // Outer face (x = 9.0, facing +X): top->bottom, +Z(left) -> -Z(right)
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.WALL_OUTER, RoofPaintSlot.Zone.WALL,
                    9.0f, yWallTop, 9.0f, yBot, false, 0.0f, wallMaxV);
            // Inner face (tapered (5.4, yWallTop) -> (6.4, yBot), facing -X): flipZ=true so u=0 is interior left (-Z)
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.WALL_INNER, RoofPaintSlot.Zone.WALL,
                    5.4f, yWallTop, 6.4f, yBot, true, 0.0f, wallMaxV);
            // Bottom cap (y = yBot, facing -Y)
            addExtruded(quads, dir, QuadKind.EDGE_SOLID, null, RoofPaintSlot.Zone.WALL,
                    9.0f, yBot, 6.4f, yBot, false, 0.0f, 1.0f);
            // End caps (Z = +8 and Z = -8)
            addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.WALL,
                    9.0f, yBot, 9.0f, yWallTop, 5.4f, yWallTop, 6.4f, yBot);
        } else {
            // When wallHeight == 0, close the underside lip between outer/inner eave bottom
            addExtruded(quads, dir, QuadKind.EDGE_SOLID, null, RoofPaintSlot.Zone.EAVE,
                    9.0f, y5, 5.4f, y5, false, 0.0f, 1.0f);
        }

        // =========================================================================
        // 2. YELLOW ZONE — Rain gutter (雨檐), Eave shoulder (车棚侧面9), Inner ceiling, AC Deck
        // =========================================================================
        if (cfg.gutterEnabled()) {
            float gy = 4.75f + shift;
            float gx = 9.0f;
            float r = GUTTER_DIAG;
            // 4 diamond side faces (CCW outward)
            addExtruded(quads, dir, QuadKind.GUTTER_SOLID, null, RoofPaintSlot.Zone.EAVE,
                    gx, gy + r, gx + r, gy, false, 0.0f, 1.0f);
            addExtruded(quads, dir, QuadKind.GUTTER_SOLID, null, RoofPaintSlot.Zone.EAVE,
                    gx + r, gy, gx, gy - r, false, 0.0f, 1.0f);
            addExtruded(quads, dir, QuadKind.GUTTER_SOLID, null, RoofPaintSlot.Zone.EAVE,
                    gx, gy - r, gx - r, gy, false, 0.0f, 1.0f);
            addExtruded(quads, dir, QuadKind.GUTTER_SOLID, null, RoofPaintSlot.Zone.EAVE,
                    gx - r, gy, gx, gy + r, false, 0.0f, 1.0f);
            // Diamond end caps
            addEndCaps(quads, dir, QuadKind.GUTTER_SOLID, RoofPaintSlot.Zone.EAVE,
                    gx, gy - r, gx + r, gy, gx, gy + r, gx - r, gy);
        }

        // Outer Eave Shoulder (EAVE_OUTER): continuous arc from top (6.0, y11) -> (8.2, y82) -> (9.0, y5)
        float eaveV1 = EAVE_UPPER_ARC / 16.0f;
        float eaveV2 = EAVE_TOTAL_ARC / 16.0f;
        addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.EAVE_OUTER, RoofPaintSlot.Zone.EAVE,
                6.0f, y11, 8.2f, y82, false, 0.0f, eaveV1);
        addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.EAVE_OUTER, RoofPaintSlot.Zone.EAVE,
                8.2f, y82, 9.0f, y5, false, eaveV1, eaveV2);

        // Inner Ceiling Side (CEILING_SIDE): continuous arc (5.4, y5) -> (2.4, y82) -> (-8.0, y82)
        // Normal points inward/downward into carriage; flipZ=false gives (-X, -Y) when going from (5.4,5) to (2.4,8.2)
        float ceilV1 = CEIL_SLOPE_ARC / 16.0f;
        float ceilV2 = CEIL_SIDE_TOTAL / 16.0f;
        addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CEILING_SIDE, RoofPaintSlot.Zone.EAVE,
                5.4f, y5, 2.4f, y82, false, 0.0f, ceilV1);
        addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CEILING_SIDE, RoofPaintSlot.Zone.EAVE,
                2.4f, y82, -8.0f, y82, false, ceilV1, ceilV2);

        // Inner Ceiling Mid (CEILING_MID): (-8.0, y82) -> (-16.0, y82)
        addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CEILING_MID, RoofPaintSlot.Zone.EAVE,
                -8.0f, y82, -16.0f, y82, false, 0.0f, CEIL_MID_FLAT / 16.0f);

        // AC Mounting Deck Top (at y = y11, normal +Y): exposed when blue crown is cut out
        if (acCutoutOpen) {
            // Side deck: (-8.0, y11) -> (6.0, y11) has outward +Y normal with flipZ=false
            // Map v=0 at outer (6.0, y11) to v=14/16 at (-8.0, y11) -> reverse v0/v1!
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.AC_DECK_SIDE, RoofPaintSlot.Zone.EAVE,
                    -8.0f, y11, 6.0f, y11, false, AC_DECK_SIDE_LEN / 16.0f, 0.0f);
            // Mid deck: (-16.0, y11) -> (-8.0, y11), v=0 at (-8.0) to v=8/16 at (-16.0)
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.AC_DECK_MID, RoofPaintSlot.Zone.EAVE,
                    -16.0f, y11, -8.0f, y11, false, AC_DECK_MID_LEN / 16.0f, 0.0f);
        }

        // Centerline vertical seam cap of yellow zone (x = -16.0, facing -X)
        addExtruded(quads, dir, QuadKind.EDGE_SOLID, null, RoofPaintSlot.Zone.EAVE,
                -16.0f, y82, -16.0f, y11, false, 0.0f, 1.0f);

        // End cross-section caps (Z = +8 and Z = -8) of yellow zone (decomposed into 4 clean convex quads)
        addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.EAVE,
                9.0f, y5, 8.2f, y82, 2.4f, y82, 5.4f, y5);
        addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.EAVE,
                8.2f, y82, 6.0f, y11, 0.2f, y11, 2.4f, y82);
        addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.EAVE,
                2.4f, y82, 0.2f, y11, -8.0f, y11, -8.0f, y82);
        addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.EAVE,
                -8.0f, y82, -8.0f, y11, -16.0f, y11, -16.0f, y82);

        // =========================================================================
        // 3. BLUE ZONE — Toggleable Upper Roof Crown (车棚顶部 / AC Cutout)
        // =========================================================================
        if (!acCutoutOpen) {
            // Side Crown (CROWN_SIDE): 3 segments from (-8.0, y172) down to (6.0, y11)
            // Going from higher/center to lower/outer gives outward (+X, +Y) normal with flipZ=false!
            // Map v=0 at outer eave junction (6.0, y11) ascending toward centerline (-8.0, y172)
            float cV0 = 0.0f;
            float cV1 = CROWN_SEG1_ARC / 16.0f;
            float cV2 = (CROWN_SEG1_ARC + CROWN_SEG2_ARC) / 16.0f;
            float cV3 = CROWN_SIDE_TOTAL / 16.0f;

            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CROWN_SIDE, RoofPaintSlot.Zone.CROWN,
                    1.5f, y136, 6.0f, y11, false, cV1, cV0);
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CROWN_SIDE, RoofPaintSlot.Zone.CROWN,
                    -3.25f, y158, 1.5f, y136, false, cV2, cV1);
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CROWN_SIDE, RoofPaintSlot.Zone.CROWN,
                    -8.0f, y172, -3.25f, y158, false, cV3, cV2);

            // Mid Crown (CROWN_MID): 2 segments from (-16.0, y182) to (-8.0, y172)
            // v=0 at (-8.0, y172) continuing seamlessly from CROWN_SIDE up to v=8.0828/16 at (-16.0, y182)
            float mV1 = CROWN_SEG4_ARC / 16.0f;
            float mV2 = CROWN_MID_TOTAL / 16.0f;
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CROWN_MID, RoofPaintSlot.Zone.CROWN,
                    -14.0f, y182, -8.0f, y172, false, mV1, 0.0f);
            addExtruded(quads, dir, QuadKind.SLOT_TEXTURE, RoofPaintSlot.CROWN_MID, RoofPaintSlot.Zone.CROWN,
                    -16.0f, y182, -14.0f, y182, false, mV2, mV1);

            // Centerline vertical cap at x = -16.0 (facing -X)
            addExtruded(quads, dir, QuadKind.EDGE_SOLID, null, RoofPaintSlot.Zone.CROWN,
                    -16.0f, y11, -16.0f, y182, false, 0.0f, 1.0f);

            // Crown end cross-section caps (Z = +8 and Z = -8, visible at carriage ends or next to AC cutouts!)
            addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.CROWN,
                    6.0f, y11, 1.5f, y136, -3.25f, y158, -1.0f, y11);
            addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.CROWN,
                    -1.0f, y11, -3.25f, y158, -8.0f, y172, -8.0f, y11);
            addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.CROWN,
                    -8.0f, y11, -8.0f, y172, -14.0f, y182, -14.0f, y11);
            addEndCaps(quads, dir, QuadKind.EDGE_SOLID, RoofPaintSlot.Zone.CROWN,
                    -14.0f, y11, -14.0f, y182, -16.0f, y182, -16.0f, y11);
        }

        return quads;
    }

    /**
     * Computes the dynamic collision/selection {@link VoxelShape} matching wallHeight, verticalOffset,
     * facing, and AC cutout ({@code OPEN}) state.
     */
    public static VoxelShape computeShape(Direction facing, FreePaintRoofConfig cfg, boolean acCutoutOpen) {
        if (cfg == null) cfg = FreePaintRoofConfig.DEFAULT;
        Direction dir = (facing != null && facing.getAxis().isHorizontal()) ? facing : Direction.EAST;

        float h = cfg.wallHeight();
        float vOff = cfg.verticalOffset();
        float shift = (h - 5.0f) + vOff;

        VoxelShape shape = Shapes.empty();
        // 1. Red wall panel
        if (h > 0.0f) {
            shape = Shapes.or(shape, orientedBox(dir, 5.4, vOff, -8.0, 9.0, h + vOff, 8.0));
        }
        // 2. Yellow zone: lower canted shoulder + upper ceiling/AC deck (extends to x=-16 centerline)
        shape = Shapes.or(shape, orientedBox(dir, 4.0, 5.0 + shift, -8.0, 9.0, 8.2 + shift, 8.0));
        shape = Shapes.or(shape, orientedBox(dir, -16.0, 8.2 + shift, -8.0, 7.6, 11.0 + shift, 8.0));

        // 3. Blue zone: stepped approximation of curved upper roof crown when closed
        if (!acCutoutOpen) {
            shape = Shapes.or(shape, orientedBox(dir, -16.0, 11.0 + shift, -8.0, 4.0, 13.6 + shift, 8.0));
            shape = Shapes.or(shape, orientedBox(dir, -16.0, 13.6 + shift, -8.0, -1.5, 15.8 + shift, 8.0));
            shape = Shapes.or(shape, orientedBox(dir, -16.0, 15.8 + shift, -8.0, -7.0, 17.2 + shift, 8.0));
            shape = Shapes.or(shape, orientedBox(dir, -16.0, 17.2 + shift, -8.0, -12.0, 18.2 + shift, 8.0));
        }
        return shape;
    }

    /** Expanded local render bounding box covering overhangs and lifted heights. */
    public static AABB computeRenderBounds(Direction facing, FreePaintRoofConfig cfg, boolean acCutoutOpen) {
        if (cfg == null) cfg = FreePaintRoofConfig.DEFAULT;
        Direction dir = (facing != null && facing.getAxis().isHorizontal()) ? facing : Direction.EAST;
        float vOff = cfg.verticalOffset();
        float shift = (cfg.wallHeight() - 5.0f) + vOff;
        double minY = Math.min(0.0, vOff / 16.0);
        double maxY = ((acCutoutOpen ? 11.0 : 18.2) + shift) / 16.0;
        return orientedAabb(dir, -16.0, minY * 16.0, -8.0, 9.5, maxY * 16.0, 8.0);
    }

    private static VoxelShape orientedBox(Direction dir,
                                          double bx0, double by0, double bz0,
                                          double bx1, double by1, double bz1) {
        AABB aabb = orientedAabb(dir, bx0, by0, bz0, bx1, by1, bz1);
        return Shapes.box(aabb.minX, aabb.minY, aabb.minZ, aabb.maxX, aabb.maxY, aabb.maxZ);
    }

    private static AABB orientedAabb(Direction dir,
                                     double bx0, double by0, double bz0,
                                     double bx1, double by1, double bz1) {
        float[] p0 = toLocal(dir, (float) bx0, (float) by0, (float) bz0);
        float[] p1 = toLocal(dir, (float) bx1, (float) by1, (float) bz1);
        return new AABB(
                Math.min(p0[0], p1[0]), Math.min(p0[1], p1[1]), Math.min(p0[2], p1[2]),
                Math.max(p0[0], p1[0]), Math.max(p0[1], p1[1]), Math.max(p0[2], p1[2])
        );
    }

    /**
     * Emits a quad extruded along longitudinal Z ({@code [-8..+8]}) from cross-section point A to point B.
     * When {@code flipZ == false}, {@code u=0} is at {@code bz=+8} and {@code u=1} is at {@code bz=-8};
     * when {@code flipZ == true}, {@code u=0} is at {@code bz=-8} and {@code u=1} is at {@code bz=+8}.
     */
    private static void addExtruded(List<Quad> out, Direction dir, QuadKind kind,
                                    RoofPaintSlot slot, RoofPaintSlot.Zone zone,
                                    float ax, float ay, float bx, float by,
                                    boolean flipZ, float vA, float vB) {
        float zLeft = flipZ ? -8.0f : 8.0f;
        float zRight = flipZ ? 8.0f : -8.0f;
        float[] p0 = toLocal(dir, ax, ay, zLeft);  // TL
        float[] p1 = toLocal(dir, bx, by, zLeft);  // BL
        float[] p2 = toLocal(dir, bx, by, zRight); // BR
        float[] p3 = toLocal(dir, ax, ay, zRight); // TR
        addQuadComputedNormal(out, kind, slot, zone,
                p0[0], p0[1], p0[2], 0.0f, vA,
                p1[0], p1[1], p1[2], 0.0f, vB,
                p2[0], p2[1], p2[2], 1.0f, vB,
                p3[0], p3[1], p3[2], 1.0f, vA);
    }

    /**
     * Emits both longitudinal end caps ({@code bz = +8} and {@code bz = -8}) for a CCW cross-section quad
     * defined in the Blockbench XY plane (viewed from {@code +Z}).
     */
    private static void addEndCaps(List<Quad> out, Direction dir, QuadKind kind, RoofPaintSlot.Zone zone,
                                   float ax, float ay, float bx, float by,
                                   float cx, float cy, float dx, float dy) {
        // +Z cap: CCW when viewed from +Z
        float[] zp0 = toLocal(dir, ax, ay, 8.0f);
        float[] zp1 = toLocal(dir, bx, by, 8.0f);
        float[] zp2 = toLocal(dir, cx, cy, 8.0f);
        float[] zp3 = toLocal(dir, dx, dy, 8.0f);
        addQuadComputedNormal(out, kind, null, zone,
                zp0[0], zp0[1], zp0[2], 0f, 0f,
                zp1[0], zp1[1], zp1[2], 0f, 1f,
                zp2[0], zp2[1], zp2[2], 1f, 1f,
                zp3[0], zp3[1], zp3[2], 1f, 0f);

        // -Z cap: reversed winding so outward normal faces -Z
        float[] zn0 = toLocal(dir, dx, dy, -8.0f);
        float[] zn1 = toLocal(dir, cx, cy, -8.0f);
        float[] zn2 = toLocal(dir, bx, by, -8.0f);
        float[] zn3 = toLocal(dir, ax, ay, -8.0f);
        addQuadComputedNormal(out, kind, null, zone,
                zn0[0], zn0[1], zn0[2], 0f, 0f,
                zn1[0], zn1[1], zn1[2], 0f, 1f,
                zn2[0], zn2[1], zn2[2], 1f, 1f,
                zn3[0], zn3[1], zn3[2], 1f, 0f);
    }

    private static void addQuadComputedNormal(List<Quad> out, QuadKind kind,
                                              RoofPaintSlot slot, RoofPaintSlot.Zone zone,
                                              float x0, float y0, float z0, float u0, float v0,
                                              float x1, float y1, float z1, float u1, float v1,
                                              float x2, float y2, float z2, float u2, float v2,
                                              float x3, float y3, float z3, float u3, float v3) {
        float e1x = x1 - x0, e1y = y1 - y0, e1z = z1 - z0;
        float e2x = x2 - x0, e2y = y2 - y0, e2z = z2 - z0;
        float nx = e1y * e2z - e1z * e2y;
        float ny = e1z * e2x - e1x * e2z;
        float nz = e1x * e2y - e1y * e2x;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-6f) return;
        nx /= len;
        ny /= len;
        nz /= len;
        out.add(new Quad(kind, slot, zone,
                x0, y0, z0, u0, v0,
                x1, y1, z1, u1, v1,
                x2, y2, z2, u2, v2,
                x3, y3, z3, u3, v3,
                nx, ny, nz));
    }

    /**
     * Right-handed rotation from Blockbench pixel coordinates (native EAST) to block-local [0..1]-centered space.
     */
    public static float[] toLocal(Direction dir, float bx, float by, float bz) {
        float dx = bx / 16.0f;
        float dy = by / 16.0f;
        float dz = bz / 16.0f;
        return switch (dir) {
            case EAST -> new float[]{0.5f + dx, dy, 0.5f + dz};
            case SOUTH -> new float[]{0.5f - dz, dy, 0.5f + dx};
            case WEST -> new float[]{0.5f - dx, dy, 0.5f - dz};
            case NORTH -> new float[]{0.5f + dz, dy, 0.5f - dx};
            default -> new float[]{0.5f + dx, dy, 0.5f + dz};
        };
    }
}
