package willow.train.hexie.core.paint;

/** Back-face rendering behavior for a Free Paint panel. */
public enum PaintBackMode {
    /** Independent inner wall canvas (default; initializes with 25G panel back style until customized). */
    INDEPENDENT,
    /** Mirrors the front painted face horizontally onto the back face. */
    MIRROR_FRONT,
    /** Explicitly uses the built-in 25G carriage panel back texture. */
    DEFAULT_25G_BACK;

    public static PaintBackMode byName(String name) {
        if (name == null || name.isEmpty()) return INDEPENDENT;
        for (PaintBackMode mode : values()) {
            if (mode.name().equalsIgnoreCase(name)) return mode;
        }
        return INDEPENDENT;
    }

    public PaintBackMode next() {
        PaintBackMode[] vals = values();
        return vals[(ordinal() + 1) % vals.length];
    }
}
