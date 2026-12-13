package willow.train.hexie.mc.neoforge1211.builder;

import net.minecraft.core.Direction;

/**
 * Exact model-space geometry for {@code hexie:carriage_assembly_bench} derived from
 * {@code carriage_assembly_bench.obj} ({@code facing=east} base unrotated model: front faces
 * {@code +Z}, backboard at {@code -Z}, 2-block-wide tabletop spanning {@code X=[0, 2]},
 * {@code Z=[0, 1]}, top surface at {@code Y=1.0}).
 */
public final class CarriageAssemblyBenchGeometry {
    // -------------------------------------------------------------------------
    // Tabletop slab bounds in base unrotated model space (facing=east, y=0)
    // -------------------------------------------------------------------------
    public static final double TABLETOP_MIN_X = 0.0;
    public static final double TABLETOP_MAX_X = 2.0;
    public static final double TABLETOP_MIN_Z = 0.0;
    public static final double TABLETOP_MAX_Z = 1.0;
    public static final double TABLETOP_TOP_Y = 1.0;

    // Tabletop obstacle footprints in base unrotated model space (for non-overlap verification)
    /** Backboard &amp; posts along rear edge ({@code Z <= 0.09375}). */
    public static final double BACKBOARD_MAX_Z = 0.09375;
    /** Airbrush &amp; hose on front-left corner ({@code X <= 0.2832}, {@code Z >= 0.6912}). */
    public static final double AIRBRUSH_MAX_X = 0.2832;
    public static final double AIRBRUSH_MIN_Z = 0.6912;
    /** Angled monitor &amp; stand on right half ({@code X >= 1.2375}, {@code Z <= 0.5482}). */
    public static final double MONITOR_MIN_X = 1.2375;
    public static final double MONITOR_MAX_Z = 0.5482;

    // -------------------------------------------------------------------------
    // Inserted Harmony Floppy placement on the clear center-front wooden desktop
    // -------------------------------------------------------------------------
    /** Floppy center X in base unrotated model space (clear workspace between airbrush and monitor, inside primary block). */
    public static final double FLOPPY_CENTER_X = 0.72;
    /** Floppy center Z in base unrotated model space (in front of backboard, neatly inset from front desk edge). */
    public static final double FLOPPY_CENTER_Z = 0.60;

    /**
     * Exact opaque sprite extent along rotated diamond axes for {@code harmony_floppy.png}
     * ({@code 45°}-diamond item texture) and vanilla {@code item/generated} thickness.
     */
    public static final double RAW_ITEM_ROTATED_SIZE = McIntosh128KDriveGeometry.RAW_ITEM_ROTATED_WIDTH;
    public static final double RAW_ITEM_THICKNESS = McIntosh128KDriveGeometry.RAW_ITEM_THICKNESS;

    /** Rendered XY scale (~0.371 blocks = ~5.9 px wide, clearly readable with color &amp; label on the desk). */
    public static final float FLOPPY_SCALE_XY = 0.42f;
    /** Rendered thickness scale (~0.0175 blocks = ~0.28 px thick, realistic slim 3.5" floppy profile). */
    public static final float FLOPPY_SCALE_THICKNESS = 0.28f;

    /** Tiny vertical lift above {@link #TABLETOP_TOP_Y} (0.032 px) eliminating any Z-fighting with the tabletop slab. */
    public static final double SURFACE_EPSILON = 0.002;

    /** Floppy center Y placing the bottom face strictly at {@code TABLETOP_TOP_Y + SURFACE_EPSILON}. */
    public static final double FLOPPY_CENTER_Y =
            TABLETOP_TOP_Y + SURFACE_EPSILON + 0.5 * RAW_ITEM_THICKNESS * FLOPPY_SCALE_THICKNESS;

    /**
     * Item-space Z rotation (degrees) after laying the floppy flat face-up ({@code Rx(-90°)}):
     * {@code +45°} squares the 45°-diamond sprite so the metal shutter faces the backboard ({@code -Z})
     * and the paper label faces the player ({@code +Z}), plus {@code +12°} natural resting angle.
     */
    public static final float FLOPPY_REST_Z_ROT_DEG = 57.0f;

    private CarriageAssemblyBenchGeometry() {}

    /**
     * Right-handed Y-axis rotation in degrees for {@code PoseStack} matching
     * {@code blockstates/carriage_assembly_bench.json} ({@code E=0, S=90 CW, W=180, N=270 CW}).
     */
    public static float facingYawDegrees(Direction facing) {
        if (facing == null) return 0.0f;
        return switch (facing) {
            case SOUTH -> -90.0f;
            case WEST -> 180.0f;
            case NORTH -> 90.0f;
            default -> 0.0f;
        };
    }

    /**
     * Rotates a base ({@code facing=east}) local point {@code (x, z)} around block center
     * {@code (0.5, 0.5)} to match {@code blockstates/carriage_assembly_bench.json}.
     */
    public static double rotatePointX(double x, double z, Direction facing) {
        if (facing == null) return x;
        return switch (facing) {
            case SOUTH -> 1.0 - z;
            case WEST -> 1.0 - x;
            case NORTH -> z;
            default -> x;
        };
    }

    public static double rotatePointZ(double x, double z, Direction facing) {
        if (facing == null) return z;
        return switch (facing) {
            case SOUTH -> x;
            case WEST -> 1.0 - z;
            case NORTH -> 1.0 - x;
            default -> z;
        };
    }

    public static double renderedFloppyWidth() {
        return RAW_ITEM_ROTATED_SIZE * FLOPPY_SCALE_XY;
    }

    public static double renderedFloppyThickness() {
        return RAW_ITEM_THICKNESS * FLOPPY_SCALE_THICKNESS;
    }

    public static double floppyBottomY() {
        return FLOPPY_CENTER_Y - 0.5 * renderedFloppyThickness();
    }
}
