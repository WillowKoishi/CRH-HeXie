package willow.train.hexie.mc.neoforge1211.render;

import com.mojang.blaze3d.platform.NativeImage;
import dev.hexie.renderer.parse.CompiledMesh.Tri;
import dev.hexie.renderer.parse.CompiledMesh.Vertex;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.sticker.DecalOpacity;
import willow.train.hexie.custom.sticker.DecalOpacity.Surface;
import willow.train.hexie.custom.sticker.DecalProjection.Layer;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.render.DynamicTextureSpec;

/** Lazily resolve the actual sprite behind compiled atlas coordinates. Cached for a tool session.
 * No texture readback, framebuffer sampling or per-frame PNG decode. */
public final class ProjectionTextures {
    private static final int GRID = 128;
    private final Map<Integer, List<TextureAtlasSprite>> atlas = new HashMap<>();
    private final Map<TextureAtlasSprite, DecalOpacity> masks = new IdentityHashMap<>();
    private final Map<TextureAtlasSprite, DecalOpacity> glassCoverage = new IdentityHashMap<>();
    private final Map<String, DecalOpacity> materials = new HashMap<>();
    private final HexieV3NeoForgeRenderConsumer renderer;
    private long assets = Long.MIN_VALUE;

    public ProjectionTextures(HexieV3NeoForgeRenderConsumer renderer) {
        this.renderer = renderer;
    }

    public void clear() {
        atlas.clear();
        masks.clear();
        glassCoverage.clear();
        materials.clear();
    }

    public void begin() {
        long next = CustomClientAssetCache.generation();
        if (assets != next) {
            assets = next;
            materials.clear();
        }
    }

    /** A brush can pass through a hole in the PNG. A missing asset must still be erasable. */
    public static boolean visiblePixel(String hash, double u, double v) {
        var image = CustomClientAssetCache.textureForHash("decal:" + hash, hash);
        if (image == null) return true;
        int x = Math.max(0, Math.min(image.width() - 1, (int) (u * image.width())));
        int y = Math.max(0, Math.min(image.height() - 1, (int) (v * image.height())));
        if (image.rowOrder() == DynamicTextureSpec.RowOrder.BOTTOM_UP) y = image.height() - 1 - y;
        return image.asReadOnlyByteBuffer().get(y * image.strideBytes() + 4 * x + 3) != 0;
    }

    private static int bin(double uv) {
        return Math.max(0, Math.min(GRID - 1, (int) (uv * GRID)));
    }

    private TextureAtlasSprite sprite(double u, double v) {
        if (atlas.isEmpty()) {
            var textures = Minecraft.getInstance().getModelManager().getAtlas(InventoryMenu.BLOCK_ATLAS).getTextures();
            for (var s : textures.values()) {
                int x1 = bin(s.getU1()), y1 = bin(s.getV1());
                for (int y = bin(s.getV0()); y <= y1; y++) for (int x = bin(s.getU0()); x <= x1; x++) {
                    atlas.computeIfAbsent(y * GRID + x, k -> new ArrayList<>(2)).add(s);
                }
            }
        }
        var candidates = atlas.get(bin(v) * GRID + bin(u));
        if (candidates != null) for (var s : candidates) {
            if (u >= s.getU0() && u < s.getU1() && v >= s.getV0() && v < s.getV1()) return s;
        }
        return null;
    }

    /** A window or translucent pane must never turn into a paintable overlay on a solid face. */
    public static Layer layer(Tri tri, Surface surface) {
        if (surface != null && surface.glass()) return Layer.EXCLUSION;
        if (surface == Surface.EMPTY && (tri.translucent() || (tri.argb() >>> 24) < 250
                || tri.materialId().startsWith("hexie:window_"))) return Layer.EXCLUSION;
        return !tri.translucent() && tri.materialId().startsWith("atlas:blocks") ? Layer.BLOCK_ATLAS : Layer.MODEL;
    }

    public boolean opaqueAt(Tri tri, boolean flip, double b, double c) {
        // Picking and erasing never need the shape of an unpaintable glass overlay.
        var surface = surface(tri, flip, false);
        return surface == null || surface.opaque(b, c);
    }

    /** Null denotes a fully opaque surface and avoids allocating a UV mapping on most blocks. */
    public Surface surface(Tri tri, boolean flip) {
        return surface(tri, flip, true);
    }

    private Surface surface(Tri tri, boolean flip, boolean needCoverage) {
        if ((tri.argb() >>> 24) < 250) return Surface.EMPTY;
        Vertex a = tri.a(), b = flip ? tri.c() : tri.b(), c = flip ? tri.b() : tri.c();
        String material = tri.materialId();
        if (material.startsWith("atlas:blocks")) {
            var sprite = sprite((a.u() + b.u() + c.u()) / 3, (a.v() + b.v() + c.v()) / 3);
            if (sprite == null) return tri.translucent() ? Surface.EMPTY : null;
            var mask = masks.computeIfAbsent(sprite, BakedQuadCompiler::decalOpacity);
            if (mask == DecalOpacity.SOLID) return null;
            boolean glass = mask == DecalOpacity.CLEAR;
            if (glass) {
                if (!needCoverage || !tri.translucent()) return Surface.EMPTY;
                // Glass and empty texels can share the same quad over an opaque door skin.
                mask = glassCoverage.computeIfAbsent(sprite, BakedQuadCompiler::decalGlassCoverage);
                if (mask == DecalOpacity.SOLID || mask == DecalOpacity.CLEAR) return Surface.EMPTY;
            }
            double u = sprite.getU0(), v = sprite.getV0();
            double w = sprite.getU1() - u, h = sprite.getV1() - v;
            return new Surface(mask, (a.u() - u) / w, (a.v() - v) / h, (b.u() - u) / w,
                    (b.v() - v) / h, (c.u() - u) / w, (c.v() - v) / h, glass);
        }
        if (material.startsWith("decal:") || material.startsWith("hexie:window_")) return Surface.EMPTY;
        if (!material.startsWith("paint:") && !material.startsWith("tex:")) return tri.translucent() ? Surface.EMPTY : null;
        var mask = materials.computeIfAbsent(material, this::material);
        if (mask == DecalOpacity.SOLID) return null;
        if (mask == DecalOpacity.CLEAR) return Surface.EMPTY;
        return new Surface(mask, a.u(), a.v(), b.u(), b.v(), c.u(), c.v());
    }

    private DecalOpacity material(String name) {
        if (name.endsWith(":cutout") || name.endsWith(":translucent")) name = name.substring(0, name.lastIndexOf(':'));
        if (name.startsWith("tex:")) {
            var location = ResourceLocation.tryParse(name.substring(4));
            if (location == null) return DecalOpacity.CLEAR;
            try (var stream = Minecraft.getInstance().getResourceManager().open(location);
                 var image = NativeImage.read(stream)) {
                return DecalOpacity.of(image.getWidth(), image.getHeight(), (x, y) -> image.getPixelRGBA(x, y) >>> 24);
            } catch (IOException ignored) {
                return DecalOpacity.CLEAR;
            }
        }
        Map<String, DynamicTextureSpec> retained = renderer.retainedPaintTextures();
        var spec = retained == null ? null : retained.get(name);
        if (spec == null && name.startsWith("paint:builtin_")) {
            spec = CustomClientAssetCache.cachedBuiltinDefaultTextureSpecs().get(name);
        } else if (spec == null) {
            int prefix = name.startsWith(CustomSceneEmitter.WORKBENCH_SMOOTH_TRANSLUCENT_PREFIX)
                    ? CustomSceneEmitter.WORKBENCH_SMOOTH_TRANSLUCENT_PREFIX.length()
                    : name.startsWith(CustomSceneEmitter.WORKBENCH_SMOOTH_OPAQUE_PREFIX)
                            ? CustomSceneEmitter.WORKBENCH_SMOOTH_OPAQUE_PREFIX.length() : "paint:".length();
            spec = CustomClientAssetCache.textureForHash(name, name.substring(prefix));
        }
        if (spec == null) return DecalOpacity.CLEAR;
        var bytes = spec.asReadOnlyByteBuffer();
        int h = spec.height(), stride = spec.strideBytes();
        boolean top = spec.rowOrder() == DynamicTextureSpec.RowOrder.TOP_DOWN;
        return DecalOpacity.of(spec.width(), h, (x, y) -> bytes.get((top ? y : h - 1 - y) * stride + 4 * x + 3) & 255);
    }
}
