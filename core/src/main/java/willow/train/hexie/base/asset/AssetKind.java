package willow.train.hexie.base.asset;

/**
 * Supported dynamic content asset categories with per-kind byte safety caps matching legacy HeXie limits.
 *
 * <p>Per Dir #2 / Turn 89-90, ONLY {@link #PAINT_PNG} is eligible for 5-minute grace-period GC after
 * explicit release (matching {@code PaintRegistrySavedData}). {@link #STICKER_PNG}, {@link #WORKBENCH_MESH},
 * {@link #WORKBENCH_PNG}, and {@link #CRH_ARCHIVE} blobs are strictly persistent and NEVER deleted by GC.
 */
public enum AssetKind {
    PAINT_PNG("paint", ".png", 16 * 1024, true),                    // 16 KiB (PaintLimits.MAX_PNG_BYTES)
    STICKER_PNG("sticker", ".png", 2 * 1024 * 1024, false),         // 2 MiB (StickerImageStore.MAX_IMAGE_BYTES)
    WORKBENCH_MESH("workbench", ".hxmb", 16 * 1024 * 1024, false),  // 16 MiB (WorkbenchMeshData.MAX_BLOB_BYTES)
    WORKBENCH_PNG("workbench", ".png", 16 * 1024 * 1024, false),    // 16 MiB (WorkbenchMeshData.MAX_BLOB_BYTES)
    CRH_ARCHIVE("archive", ".crh", Integer.MAX_VALUE, false);       // Unbounded carriage or full consist .crh pack

    private final String subDir;
    private final String extension;
    private final int maxBytes;
    private final boolean gcEligible;

    AssetKind(String subDir, String extension, int maxBytes, boolean gcEligible) {
        this.subDir = subDir;
        this.extension = extension;
        this.maxBytes = maxBytes;
        this.gcEligible = gcEligible;
    }

    public String subDir() { return subDir; }
    public String extension() { return extension; }
    public int maxBytes() { return maxBytes; }
    public boolean gcEligible() { return gcEligible; }
}
