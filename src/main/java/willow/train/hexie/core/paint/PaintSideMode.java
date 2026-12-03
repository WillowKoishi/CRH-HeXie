package willow.train.hexie.core.paint;

/** Side-edge rendering & painting behavior for the 4 thickness faces (TOP, BOTTOM, LEFT, RIGHT). */
public enum PaintSideMode {
    /** Solid auto-sampled edge color (legacy default, zero extra textures). */
    AUTO_EDGE,
    /** All 4 sides share one custom texture (stored in topHash; painting any side paints all 4). */
    UNIFIED_SIDE,
    /** Each of the 4 sides (TOP, BOTTOM, LEFT, RIGHT) has its own independent texture. */
    INDEPENDENT_SIDES;

    public static PaintSideMode byName(String name) {
        if (name == null || name.isEmpty()) return AUTO_EDGE;
        for (PaintSideMode mode : values()) {
            if (mode.name().equalsIgnoreCase(name)) return mode;
        }
        return AUTO_EDGE;
    }

    public PaintSideMode next() {
        PaintSideMode[] vals = values();
        return vals[(ordinal() + 1) % vals.length];
    }
}
