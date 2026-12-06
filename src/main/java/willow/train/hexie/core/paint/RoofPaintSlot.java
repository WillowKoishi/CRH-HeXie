package willow.train.hexie.core.paint;

/**
 * Paintable surface slots for a Free Paint Roof (随心涂·车棚), organized into the 3 customizable zones:
 * <ul>
 *   <li>{@link Zone#WALL} (Red): Adjustable-height side wall panel ({@code WALL_OUTER}, {@code WALL_INNER}).</li>
 *   <li>{@link Zone#EAVE} (Yellow): Permanent eave shoulder, interior ceiling (auto-split at X=-8 into SIDE + MID),
 *       and exposed AC mounting deck (auto-split into SIDE + MID).</li>
 *   <li>{@link Zone#CROWN} (Blue): Toggleable upper curved roof dome (auto-split at X=-8 into SIDE + MID),
 *       toggled via Harmony Wrench right-click for installing FreePlace air conditioners.</li>
 * </ul>
 * Every split slot has an unfolded cross-section length &lt;= 16 px (at 16 px/block), so every underlying
 * texture fits natively inside the standard 16x16 or 32x32 Free Paint PNG pool with 1:1 crisp pixel density.
 */
public enum RoofPaintSlot {
    WALL_OUTER(Zone.WALL, "WallOuter", 16.0f, true, false),
    WALL_INNER(Zone.WALL, "WallInner", 16.0f, true, false),
    EAVE_OUTER(Zone.EAVE, "EaveOuter", 7.0f, false, false),
    CEILING_SIDE(Zone.EAVE, "CeilingSide", 15.0f, false, false),
    CEILING_MID(Zone.EAVE, "CeilingMid", 8.0f, false, true),
    AC_DECK_SIDE(Zone.EAVE, "AcDeckSide", 14.0f, false, false),
    AC_DECK_MID(Zone.EAVE, "AcDeckMid", 8.0f, false, true),
    CROWN_SIDE(Zone.CROWN, "CrownSide", 16.0f, false, false),
    CROWN_MID(Zone.CROWN, "CrownMid", 8.0f, false, true);

    public enum Zone {
        WALL,
        EAVE,
        CROWN
    }

    private final Zone zone;
    private final String nbtKey;
    private final float baseArcPixels;
    private final boolean wallHeightSliced;
    private final boolean midHalf;

    RoofPaintSlot(Zone zone, String nbtKey, float baseArcPixels, boolean wallHeightSliced, boolean midHalf) {
        this.zone = zone;
        this.nbtKey = nbtKey;
        this.baseArcPixels = baseArcPixels;
        this.wallHeightSliced = wallHeightSliced;
        this.midHalf = midHalf;
    }

    public Zone zone() {
        return zone;
    }

    public String nbtKey() {
        return nbtKey;
    }

    public float baseArcPixels() {
        return baseArcPixels;
    }

    public boolean isWallHeightSliced() {
        return wallHeightSliced;
    }

    public boolean isMidHalf() {
        return midHalf;
    }

    /**
     * Effective editable height (V pixel count in [1..resSize]) for this slot at the given resolution
     * and wallHeight (0..16 sixteenths).
     */
    public int effectiveHeight(int resSize, float wallHeight) {
        float px16 = wallHeightSliced ? Math.max(1.0f, wallHeight) : baseArcPixels;
        int scaled = Math.round(resSize * (px16 / 16.0f));
        return Math.max(1, Math.min(resSize, scaled));
    }

    /** Max V UV coordinate in [0..1] for lossless slicing of this slot's NxN texture. */
    public float maxV(float wallHeight) {
        float px16 = wallHeightSliced ? Math.max(0.0f, wallHeight) : baseArcPixels;
        return Math.max(0.0f, Math.min(1.0f, px16 / 16.0f));
    }

    public static RoofPaintSlot byName(String name) {
        if (name == null || name.isEmpty()) return null;
        for (RoofPaintSlot slot : values()) {
            if (slot.name().equalsIgnoreCase(name) || slot.nbtKey.equalsIgnoreCase(name)) {
                return slot;
            }
        }
        return null;
    }
}
