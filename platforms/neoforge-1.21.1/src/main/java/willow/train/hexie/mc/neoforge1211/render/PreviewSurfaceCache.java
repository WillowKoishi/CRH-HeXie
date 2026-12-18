package willow.train.hexie.mc.neoforge1211.render;

import dev.hexie.renderer.PixelImageSource;
import dev.hexie.renderer.VectorSurfaceSpec;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.neoforge.text.VectorSurfaceManager;
import dev.hexie.renderer.parse.CompiledMesh;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import willow.train.hexie.render.VectorTextSurface;

/** Caches only the raster and local mesh. The viewport resolves pose and lighting each frame. */
final class PreviewSurfaceCache {
    record Surface(String imageId, long revision, long generation, CompiledMesh mesh, PixelImageSource pixels) {}

    private final Map<String, Surface> surfaces = new HashMap<>();
    private HexieRenderEngine engine;

    synchronized Surface resolve(VectorTextSurface surface, HexieRenderEngine current) {
        if (engine != current) {
            clear();
            engine = current;
        }
        String id = surface.surfaceId();
        Surface cached = surfaces.get(id);
        long generation = engine == null ? Long.MIN_VALUE : engine.clearGeneration();
        if (cached != null && cached.revision() == Math.max(1L, surface.revision())
                && cached.generation() == generation && !cached.pixels().isRemoved()
                && cached.pixels().isDynamicSurface() == surface.dynamicSurface()) {
            return cached;
        }

        String imageId = cached == null ? imageId(id) : cached.imageId();
        VectorSurfaceSpec spec = HexieV3NeoForgeRenderConsumer.toVectorSurfaceSpec(surface);
        byte[] rgba = VectorSurfaceManager.rasterizeRgba(spec);
        CompiledMesh mesh = VectorSurfaceManager.buildSurfaceQuad(spec, "decal:" + imageId).canonicalize();
        PixelImageSource pixels = cached == null ? null : cached.pixels();
        if (pixels == null || pixels.isRemoved() || pixels.isDynamicSurface() != spec.dynamicSurface()) {
            if (pixels != null && !pixels.isRemoved()) pixels.removeNext();
            pixels = new PixelImageSource(spec.dynamicSurface());
        }
        pixels.publishOwned(spec.pixelWidth(), spec.pixelHeight(), rgba);
        Surface built = new Surface(imageId, spec.revision(), generation, mesh, pixels);
        if (engine != null) {
            engine.registerImageSource(imageId, pixels);
            surfaces.put(id, built);
        }
        return built;
    }

    synchronized void remove(String id) {
        Surface previous = surfaces.remove(id);
        if (previous != null) release(previous);
    }

    synchronized void clear() {
        for (Surface surface : surfaces.values()) release(surface);
        surfaces.clear();
        engine = null;
    }

    private void release(Surface surface) {
        if (engine.imageSource(surface.imageId()).orElse(null) == surface.pixels()) {
            engine.registerImageSource(surface.imageId(), null);
        } else if (!surface.pixels().isRemoved()) {
            surface.pixels().removeNext();
        }
    }

    private static String imageId(String id) {
        // Keep existing simple names without collapsing distinct IDs such as "a:b" and "a/b".
        return id.matches("[a-zA-Z0-9_.-]+") ? "vp_vtext_" + id
                : "vp_vtextx_" + HexFormat.of().formatHex(id.getBytes(StandardCharsets.UTF_8));
    }
}
