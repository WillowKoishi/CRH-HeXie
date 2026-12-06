package willow.train.hexie.core.paint;

/**
 * The 6 local faces of a Free Paint panel in panel-local coordinates:
 * FRONT faces outward along the block's FACING direction (+Z in canonical 3D editor space),
 * BACK faces opposite (-Z), TOP (+Y), BOTTOM (-Y), LEFT (-X when viewing FRONT), RIGHT (+X when viewing FRONT).
 */
public enum PaintFace {
    FRONT(false),
    BACK(false),
    TOP(true),
    BOTTOM(true),
    LEFT(true),
    RIGHT(true);

    private final boolean side;

    PaintFace(boolean side) {
        this.side = side;
    }

    public boolean isSide() {
        return side;
    }

    /**
     * Effective editable width in pixels for this face at the given resolution and panel thickness (1..16).
     * TOP/BOTTOM span full width (N) along X and thickness along Z (height);
     * LEFT/RIGHT span thickness along Z (width) and full height (N) along Y.
     */
    public int effectiveWidth(int resSize, float thickness) {
        if (this == LEFT || this == RIGHT) {
            return Math.max(1, Math.min(resSize, Math.round(resSize * (thickness / 16.0f))));
        }
        return resSize;
    }

    /**
     * Effective editable height in pixels for this face at the given resolution and panel thickness (1..16).
     */
    public int effectiveHeight(int resSize, float thickness) {
        if (this == TOP || this == BOTTOM) {
            return Math.max(1, Math.min(resSize, Math.round(resSize * (thickness / 16.0f))));
        }
        return resSize;
    }

    /**
     * Max U coordinate in [0..1] sampled from the backing NxN texture for this face at current thickness.
     */
    public float maxU(float thickness) {
        return (this == LEFT || this == RIGHT) ? Math.min(1.0f, thickness / 16.0f) : 1.0f;
    }

    /**
     * Max V coordinate in [0..1] sampled from the backing NxN texture for this face at current thickness.
     */
    public float maxV(float thickness) {
        return (this == TOP || this == BOTTOM) ? Math.min(1.0f, thickness / 16.0f) : 1.0f;
    }
}
