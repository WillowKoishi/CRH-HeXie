package willow.train.hexie.base.asset;

/**
 * Dynamic content categories and their per-file limits.
 * Only unreferenced, explicitly released paint can expire. The store keeps all other kinds.
 */
public enum AssetKind {
    PAINT_PNG("paint", ".png", 16 * 1024, true),                    // 16 KiB (PaintLimits.MAX_PNG_BYTES)
    STICKER_PNG("sticker", ".png", 2 * 1024 * 1024, false),         // 2 MiB (StickerImageStore.MAX_IMAGE_BYTES)
    WORKBENCH_MESH("workbench", ".hxmb", HxmbHeader.MAX_BLOB_BYTES, false),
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

    public static boolean hasPngSignature(byte[] bytes) {
        return bytes != null && bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G'
                && bytes[4] == 0x0D && bytes[5] == 0x0A && bytes[6] == 0x1A && bytes[7] == 0x0A;
    }

    /** Classify a complete workbench asset before storing or uploading it. */
    public static AssetKind workbenchKind(byte[] bytes) {
        return hasPngSignature(bytes) ? WORKBENCH_PNG : WORKBENCH_MESH;
    }

    public String subDir() { return subDir; }
    public String extension() { return extension; }
    public int maxBytes() { return maxBytes; }
    public boolean gcEligible() { return gcEligible; }
}
