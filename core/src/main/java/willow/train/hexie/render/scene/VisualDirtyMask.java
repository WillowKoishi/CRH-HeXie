package willow.train.hexie.render.scene;

/**
 * Bitmask flags classifying incremental dirty state per visual node so structural rebuilds,
 * pose streaming, style patches, surface updates, lighting, deformation, and ownership transfer
 * stay strictly decoupled.
 */
public final class VisualDirtyMask {
    public static final int NONE      = 0;
    public static final int STRUCTURE = 1;
    public static final int POSE      = 1 << 1;
    public static final int STYLE     = 1 << 2;
    public static final int SURFACE   = 1 << 3;
    public static final int LIGHT     = 1 << 4;
    public static final int DEFORM    = 1 << 5;
    public static final int OWNER     = 1 << 6;
    public static final int ALL       = STRUCTURE | POSE | STYLE | SURFACE | LIGHT | DEFORM | OWNER;

    private VisualDirtyMask() {}
}
