package willow.train.hexie.core.paint;

/**
 * Face texture linking mode for Free Paint Omni Block (随心涂·万象方块).
 */
public enum OmniFaceMode {
    /** All 6 faces (FRONT, BACK, TOP, BOTTOM, LEFT, RIGHT) store independent textures. */
    INDEPENDENT_6(0, "independent_6"),
    /** All 6 faces share the FRONT texture (fastest for solid/metallic boxes). */
    ALL_SAME(1, "all_same"),
    /** TOP and BOTTOM are independent while all 4 horizontal sides (FRONT/BACK/LEFT/RIGHT) share FRONT. */
    TOP_BOTTOM_SIDES(2, "top_bottom_sides");

    private final int id;
    private final String serializedName;

    OmniFaceMode(int id, String serializedName) {
        this.id = id;
        this.serializedName = serializedName;
    }

    public int id() {
        return id;
    }

    public String serializedName() {
        return serializedName;
    }

    public OmniFaceMode next() {
        return switch (this) {
            case INDEPENDENT_6 -> ALL_SAME;
            case ALL_SAME -> TOP_BOTTOM_SIDES;
            case TOP_BOTTOM_SIDES -> INDEPENDENT_6;
        };
    }

    /** Maps a painted/rendered face to its backing storage face under this link mode. */
    public PaintFace storageFace(PaintFace face) {
        if (face == null) return PaintFace.FRONT;
        return switch (this) {
            case INDEPENDENT_6 -> face;
            case ALL_SAME -> PaintFace.FRONT;
            case TOP_BOTTOM_SIDES -> (face == PaintFace.TOP || face == PaintFace.BOTTOM) ? face : PaintFace.FRONT;
        };
    }

    public static OmniFaceMode fromId(int id) {
        return switch (id) {
            case 1 -> ALL_SAME;
            case 2 -> TOP_BOTTOM_SIDES;
            default -> INDEPENDENT_6;
        };
    }

    public static OmniFaceMode fromName(String name) {
        if ("all_same".equalsIgnoreCase(name)) return ALL_SAME;
        if ("top_bottom_sides".equalsIgnoreCase(name)) return TOP_BOTTOM_SIDES;
        return INDEPENDENT_6;
    }
}
