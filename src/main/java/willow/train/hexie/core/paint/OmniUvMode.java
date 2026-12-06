package willow.train.hexie.core.paint;

/**
 * Texture UV mapping mode for Free Paint Omni Block (随心涂·万象方块).
 */
public enum OmniUvMode {
    /**
     * 1 pixel (or 2 pixels at 32px) = 1/16 block: smaller sizes crop cleanly without distortion;
     * sizes exceeding 16 sixteenths tile seamlessly from the same 16x16 / 32x32 texture.
     */
    PIXEL_LOCK(0, "pixel_lock"),
    /**
     * Stretches the entire 16x16 / 32x32 canvas to fill the face's exact physical rectangle,
     * allowing ultra-detailed miniature plaques, gauges, or lightboxes even at tiny sizes.
     */
    STRETCH_FIT(1, "stretch_fit");

    private final int id;
    private final String serializedName;

    OmniUvMode(int id, String serializedName) {
        this.id = id;
        this.serializedName = serializedName;
    }

    public int id() {
        return id;
    }

    public String serializedName() {
        return serializedName;
    }

    public OmniUvMode next() {
        return this == PIXEL_LOCK ? STRETCH_FIT : PIXEL_LOCK;
    }

    public static OmniUvMode fromId(int id) {
        return id == 1 ? STRETCH_FIT : PIXEL_LOCK;
    }

    public static OmniUvMode fromName(String name) {
        if ("stretch_fit".equalsIgnoreCase(name)) return STRETCH_FIT;
        return PIXEL_LOCK;
    }
}
