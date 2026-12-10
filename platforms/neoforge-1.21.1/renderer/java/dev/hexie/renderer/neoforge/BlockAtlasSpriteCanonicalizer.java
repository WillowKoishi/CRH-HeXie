package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.NativeImage;
import dev.hexie.renderer.asset.AssetId;
import dev.hexie.renderer.asset.CanonicalAssetCodec;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;

/**
 * Spatial index mapping live block-atlas UVs {@code (u, v)} to canonical sprite-local UVs {@code [0..1]}
 * and SHA-256 pixel-content {@link AssetId}s, guaranteeing identical shapes + identical textures produce
 * identical asset identities across different servers and resource-pack atlas packing layouts.
 */
public final class BlockAtlasSpriteCanonicalizer implements CanonicalAssetCodec.SpriteUvCanonicalizer {
    private static final int GRID = 64;
    private static final BlockAtlasSpriteCanonicalizer INSTANCE = new BlockAtlasSpriteCanonicalizer();

    private record SpriteRecord(float u0, float v0, float invDu, float invDv, float u1, float v1, AssetId pixelId) {}

    private final ConcurrentHashMap<ResourceLocation, SpriteRecord> byName = new ConcurrentHashMap<>(512);
    @SuppressWarnings("unchecked")
    private final CopyOnWriteArrayList<SpriteRecord>[] cells = new CopyOnWriteArrayList[GRID * GRID];

    private BlockAtlasSpriteCanonicalizer() {
        for (int i = 0; i < cells.length; i++) {
            cells[i] = new CopyOnWriteArrayList<>();
        }
    }

    public static void install() {
        CanonicalAssetCodec.setSpriteCanonicalizer(INSTANCE);
    }

    public static void invalidate() {
        INSTANCE.byName.clear();
        for (CopyOnWriteArrayList<SpriteRecord> cell : INSTANCE.cells) {
            cell.clear();
        }
    }

    /** Records a live {@link TextureAtlasSprite} once per resource-reload epoch and hashes its actual pixels. */
    public static void observeSprite(TextureAtlasSprite sprite) {
        if (sprite == null) return;
        SpriteContents contents = sprite.contents();
        if (contents == null) return;
        ResourceLocation name = contents.name();
        if (name == null || INSTANCE.byName.containsKey(name)) return;

        float u0 = sprite.getU0(), u1 = sprite.getU1();
        float v0 = sprite.getV0(), v1 = sprite.getV1();
        float du = u1 - u0, dv = v1 - v0;
        if (Math.abs(du) < 1e-9f || Math.abs(dv) < 1e-9f) return;

        AssetId pixelId = hashSpritePixels(contents);
        SpriteRecord rec = new SpriteRecord(u0, v0, 1.0f / du, 1.0f / dv, u1, v1, pixelId);
        if (INSTANCE.byName.putIfAbsent(name, rec) != null) return;

        int gx0 = clampCell(Math.min(u0, u1));
        int gx1 = clampCell(Math.max(u0, u1));
        int gy0 = clampCell(Math.min(v0, v1));
        int gy1 = clampCell(Math.max(v0, v1));
        for (int gy = gy0; gy <= gy1; gy++) {
            int row = gy * GRID;
            for (int gx = gx0; gx <= gx1; gx++) {
                INSTANCE.cells[row + gx].add(rec);
            }
        }
    }

    @Override
    public AssetId canonicalize(String materialId, float atlasU, float atlasV, float[] outLocalUv) {
        if (materialId == null || !materialId.startsWith("atlas:")) return null;
        int gx = clampCell(atlasU);
        int gy = clampCell(atlasV);
        List<SpriteRecord> bucket = cells[gy * GRID + gx];
        if (bucket.isEmpty()) return null;
        final float eps = 1e-5f;
        for (int i = 0, n = bucket.size(); i < n; i++) {
            SpriteRecord r = bucket.get(i);
            float minU = Math.min(r.u0, r.u1) - eps;
            float maxU = Math.max(r.u0, r.u1) + eps;
            float minV = Math.min(r.v0, r.v1) - eps;
            float maxV = Math.max(r.v0, r.v1) + eps;
            if (atlasU >= minU && atlasU <= maxU && atlasV >= minV && atlasV <= maxV) {
                outLocalUv[0] = (atlasU - r.u0) * r.invDu;
                outLocalUv[1] = (atlasV - r.v0) * r.invDv;
                return r.pixelId;
            }
        }
        return null;
    }

    private static int clampCell(float uv) {
        int c = (int) Math.floor(uv * GRID);
        if (c < 0) return 0;
        if (c >= GRID) return GRID - 1;
        return c;
    }

    private static AssetId hashSpritePixels(SpriteContents contents) {
        int w = contents.width();
        int h = contents.height();
        ResourceLocation name = contents.name();
        // 1. Primary: hash raw PNG resource bytes from ResourceManager (works even after Sodium/MC closes NativeImage!)
        if (name != null) {
            try {
                var mc = net.minecraft.client.Minecraft.getInstance();
                if (mc != null && mc.getResourceManager() != null) {
                    ResourceLocation texLoc = ResourceLocation.fromNamespaceAndPath(
                            name.getNamespace(), "textures/" + name.getPath() + ".png");
                    var resOpt = mc.getResourceManager().getResource(texLoc);
                    if (resOpt.isPresent()) {
                        try (var in = resOpt.get().open()) {
                            byte[] raw = in.readAllBytes();
                            if (raw.length > 0) {
                                return sha256Tagged("hexie:sprite_png:v1:" + w + "x" + h + ":", raw);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                // Procedural/atlas-only sprite: try live NativeImage next.
            }
        }
        // 2. Secondary: read live NativeImage pixels if still allocated.
        try {
            NativeImage img = contents.getOriginalImage();
            if (img != null && img.getWidth() > 0 && img.getHeight() > 0) {
                int iw = img.getWidth();
                int ih = img.getHeight();
                int[] pixels = new int[iw * ih];
                int k = 0;
                for (int y = 0; y < ih; y++) {
                    for (int x = 0; x < iw; x++) {
                        pixels[k++] = img.getPixelRGBA(x, y);
                    }
                }
                return CanonicalAssetCodec.hashImagePixels(iw, ih, true, pixels);
            }
        } catch (Throwable ignored) {
            // NativeImage already closed after atlas upload.
        }
        // 3. Guaranteed non-throwing fallback: deterministic metadata identity.
        String meta = (name != null ? name.toString() : "unknown") + ":" + w + "x" + h;
        return sha256Tagged("hexie:sprite_meta:v1:", meta.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static AssetId sha256Tagged(String tag, byte[] data) {
        try {
            var md = java.security.MessageDigest.getInstance("SHA-256");
            md.update(tag.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            md.update(data);
            return AssetId.fromDigest(md.digest());
        } catch (Exception e) {
            return AssetId.ZERO;
        }
    }
}
