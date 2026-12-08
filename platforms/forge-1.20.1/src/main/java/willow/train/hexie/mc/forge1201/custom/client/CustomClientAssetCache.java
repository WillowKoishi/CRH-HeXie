package willow.train.hexie.mc.forge1201.custom.client;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintImageCodec;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.mc.forge1201.custom.CustomNetworkHandlers;
import willow.train.hexie.render.DynamicTextureSpec;

/**
 * Pure client-side dynamic asset store for FreePaint PNGs, FreeSticker decal PNGs, and ModelWorkbench
 * HXMB meshes &amp; PNGs, with automatic on-demand server fetch and ZERO {@code DynamicTexture} / OpenGL usage.
 * All GPU texture uploads flow strictly through API-6 {@link DynamicTextureSpec} into the standalone renderer.
 */
public final class CustomClientAssetCache {
    public record DecodedRgba(int width, int height, byte[] rgbaTopDown, long revision) {}

    private static final Map<String, byte[]> RAW_BLOBS = new ConcurrentHashMap<>();
    private static final Map<String, DecodedRgba> DECODED_IMAGES = new ConcurrentHashMap<>();
    private static final Map<String, WorkbenchMeshData> MESHES = new ConcurrentHashMap<>();
    private static final Set<String> REQUESTED = ConcurrentHashMap.newKeySet();

    private static volatile long assetGeneration = 1L;
    private static volatile DecodedRgba default25GFront;
    private static volatile DecodedRgba default25GBack;
    private static volatile PanelConfig activeBrushPanelConfig = PanelConfig.DEFAULT;
    private static volatile RoofConfig activeBrushRoofConfig = RoofConfig.DEFAULT;

    private CustomClientAssetCache() {}

    public static long generation() { return assetGeneration; }

    public static PanelConfig activeBrushPanelConfig() { return activeBrushPanelConfig; }
    public static void setActiveBrushPanelConfig(PanelConfig cfg) {
        activeBrushPanelConfig = cfg != null ? cfg : PanelConfig.DEFAULT;
    }

    public static RoofConfig activeBrushRoofConfig() { return activeBrushRoofConfig; }
    public static void setActiveBrushRoofConfig(RoofConfig cfg) {
        activeBrushRoofConfig = cfg != null ? cfg : RoofConfig.DEFAULT;
    }

    public static void putLocalBlob(String hash, byte[] bytes) {
        if (hash == null || hash.isEmpty() || bytes == null || bytes.length == 0) return;
        RAW_BLOBS.put(hash, bytes);
        DECODED_IMAGES.remove(hash);
        MESHES.remove(hash);
        REQUESTED.remove(hash);
        assetGeneration++;
    }

    public static byte[] getRawBlob(String hash) {
        if (hash == null || hash.isEmpty()) return null;
        byte[] b = RAW_BLOBS.get(hash);
        if (b == null && REQUESTED.add(hash)) {
            CustomNetworkHandlers.sendAssetRequest(hash);
        }
        return b;
    }

    /** Decodes a PNG blob by SHA-256 hash into top-down RGBA bytes for API-6 {@link DynamicTextureSpec}. */
    public static DecodedRgba rgbaForHash(String hash) {
        if (hash == null || hash.isEmpty()) return null;
        DecodedRgba cached = DECODED_IMAGES.get(hash);
        if (cached != null) return cached;
        byte[] png = getRawBlob(hash);
        if (png == null) return null;
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(png));
            if (img == null) return null;
            int w = img.getWidth();
            int h = img.getHeight();
            int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
            byte[] rgba = argbToRgba(argb);
            DecodedRgba decoded = new DecodedRgba(w, h, rgba, assetGeneration);
            DECODED_IMAGES.put(hash, decoded);
            return decoded;
        } catch (IOException e) {
            return null;
        }
    }

    /** Resolves a decoded {@link WorkbenchMeshData} by SHA-256 hash (or {@code builtin:cube}). */
    public static WorkbenchMeshData meshForHash(String hash) {
        if (hash == null || hash.isEmpty()) return WorkbenchMeshData.EMPTY;
        if ("builtin:cube".equals(hash)) return WorkbenchMeshData.BUILTIN_CUBE;
        WorkbenchMeshData cached = MESHES.get(hash);
        if (cached != null) return cached;
        byte[] raw = getRawBlob(hash);
        if (raw == null) return WorkbenchMeshData.EMPTY;
        try {
            WorkbenchMeshData decoded = WorkbenchMeshData.decodeGzip(raw);
            MESHES.put(hash, decoded);
            return decoded;
        } catch (IOException e) {
            return WorkbenchMeshData.EMPTY;
        }
    }

    public static DecodedRgba default25GFrontRgba() {
        if (default25GFront == null) {
            default25GFront = new DecodedRgba(16, 16,
                    argbToRgba(PaintImageCodec.generateDefault25GFrontPixels(16)), 1L);
        }
        return default25GFront;
    }

    public static DecodedRgba default25GBackRgba() {
        if (default25GBack == null) {
            default25GBack = new DecodedRgba(16, 16,
                    argbToRgba(PaintImageCodec.generateDefault25GBackPixels(16)), 1L);
        }
        return default25GBack;
    }

    public static DynamicTextureSpec toTextureSpec(String textureId, DecodedRgba img) {
        return DynamicTextureSpec.tightTopDown(textureId, img.revision(), img.width(), img.height(), img.rgbaTopDown());
    }

    private static byte[] argbToRgba(int[] argb) {
        byte[] rgba = new byte[argb.length * 4];
        for (int i = 0; i < argb.length; i++) {
            int c = argb[i];
            int o = i * 4;
            rgba[o] = (byte) ((c >>> 16) & 0xFF);
            rgba[o + 1] = (byte) ((c >>> 8) & 0xFF);
            rgba[o + 2] = (byte) (c & 0xFF);
            rgba[o + 3] = (byte) ((c >>> 24) & 0xFF);
        }
        return rgba;
    }

    public static void clearAll() {
        DECODED_IMAGES.clear();
        MESHES.clear();
        RAW_BLOBS.clear();
        REQUESTED.clear();
        assetGeneration++;
    }
}
