package dev.hexie.renderer.neoforge.text;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.PixelImageSource;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.VectorSurfaceSpec;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.parse.CompiledMesh;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Channel C — Standalone renderer vector &amp; typography surface manager.
 *
 * <p>Architectural guarantees (REN-C06 / Override #3 / P0 #1 &amp; #2):
 * <ul>
 *   <li><b>Static sign lettering -> shared 4-mip {@link SignTextTextures} atlas</b>: static signs
 *       using loaded {@link SignFontProfiles} (including curved CRH1A/CRH2A panels, head plates,
 *       carriage type/speed signs, and ground station signs) compile directly into curved-profile-subdivided
 *       3D quads referencing the shared 2048x2048 4-mip bleed-guard atlas with ZERO per-sign {@code DynamicTexture};</li>
 *   <li><b>Dynamic 20 Hz surfaces -> in-place {@code glTexSubImage2D}</b>: CTCS-2 DMI LCDs and scrolling
 *       PIS displays update their existing {@link PixelImageSource} via {@link PixelImageSource#publishOwned}
 *       + {@link HexieRenderEngine#markImageDirty(String)} with <b>ZERO {@code engine.structure(...)}</b>
 *       and <b>ZERO {@code sectionsVersion++}</b> cache invalidation;</li>
 *   <li><b>Pooled raster buffers &amp; bounded LRU caches</b>: reuses per-thread {@code BufferedImage}
 *       canvases, Java2D geometry scratch shapes, {@link BasicStroke}s, resource PNGs, and derived
 *       {@link Font}s (via {@link SignTextRasterizer}) to eliminate per-frame GC spikes;</li>
 *   <li><b>Curved 3D mesh subdivision &amp; {@code Graphics2D.setClip}</b>: honors
 *       {@link VectorSurfaceSpec#verticalDepthProfile()} and {@link VectorSurfaceSpec.TextRun#clipRect()};</li>
 *   <li><b>Explicit VRAM lifecycle ONLY</b>: {@link #remove} and {@link #clear} release GPU textures via
 *       {@link HexieRenderEngine#registerImageSource(String, dev.hexie.renderer.ImageSource) registerImageSource(id, null)}
 *       and {@link SignTextTextures#release(ResourceLocation)} ONLY on explicit removal, UI close,
 *       dimension switch, or disconnect/logout — NEVER on chunk unload.</li>
 * </ul>
 */
public final class VectorSurfaceManager {
    private static final Logger LOGGER = LoggerFactory.getLogger(VectorSurfaceManager.class);
    private static final String WHITE_TEX_MATERIAL = "tex:minecraft:textures/misc/white.png";
    private static final double DEPTH_EPS = 1e-6;

    // Pooled raster buffers (cleared lazily across threads via POOL_GENERATION).
    private static final int MAX_POOLED_CANVASES_PER_THREAD = 4;
    private static final int MAX_SINGLE_POOLED_PIXELS = 2_097_152; // 8 MiB max single pooled canvas (e.g. 800x600 = 480k)
    private static final int MAX_TOTAL_POOLED_PIXELS = 4_194_304;  // 16 MiB total per thread
    private static final AtomicLong POOL_GENERATION = new AtomicLong(1L);
    private static final AtomicLong RESOURCE_GENERATION = new AtomicLong(1L);

    private static final ThreadLocal<RasterScratch> RASTER_SCRATCH = ThreadLocal.withInitial(RasterScratch::new);

    // Bounded LRU resource PNG & tinted crop caches (cleared on resource reload / teardown).
    private static final int MAX_RESOURCE_IMAGES = 128;
    private static final int MAX_TINTED_IMAGES = 64;
    private static final int MAX_STROKES = 32;
    private static final BufferedImage MISSING_IMAGE = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);

    private static final LinkedHashMap<ResourceLocation, BufferedImage> RESOURCE_IMAGE_CACHE =
            new LinkedHashMap<>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<ResourceLocation, BufferedImage> eldest) {
                    return size() > MAX_RESOURCE_IMAGES;
                }
            };

    private record TintKey(ResourceLocation loc, int sx0, int sy0, int sx1, int sy1, int argbTint) {}

    private static final LinkedHashMap<TintKey, BufferedImage> TINTED_IMAGE_CACHE =
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<TintKey, BufferedImage> eldest) {
                    return size() > MAX_TINTED_IMAGES;
                }
            };

    private static final LinkedHashMap<Integer, BasicStroke> STROKE_CACHE =
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Integer, BasicStroke> eldest) {
                    return size() > MAX_STROKES;
                }
            };

    private static final class CanvasKey {
        final int w;
        final int h;

        CanvasKey(int w, int h) {
            this.w = w;
            this.h = h;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof CanvasKey k && k.w == w && k.h == h;
        }

        @Override
        public int hashCode() {
            return 31 * w + h;
        }
    }

    /**
     * Keep one bounded layer of filled vector shapes for a dense moving instrument.
     * Most ticks move the needle over a fixed dial. Redraw every shape touching its
     * old or new bounds on the clean canvas, in order, with the original antialiasing.
     * Only copy the affected pixels back. Later text, lines and icons stay independent.
     */
    static final class QuadLayer {
        private int[] pixels;
        private int width, height, background;
        private List<VectorSurfaceSpec.QuadPrim> previous;
        private int x0, y0, x1, y1;

        void clear() {
            previous = null;
            pixels = null;
        }

        private static int left(VectorSurfaceSpec.QuadPrim q) {
            return (int) Math.min(Math.min(q.x1(), q.x2()), Math.min(q.x3(), q.x4()));
        }

        private static int top(VectorSurfaceSpec.QuadPrim q) {
            return (int) Math.min(Math.min(q.y1(), q.y2()), Math.min(q.y3(), q.y4()));
        }

        private static int right(VectorSurfaceSpec.QuadPrim q) {
            return (int) Math.max(Math.max(q.x1(), q.x2()), Math.max(q.x3(), q.x4()));
        }

        private static int bottom(VectorSurfaceSpec.QuadPrim q) {
            return (int) Math.max(Math.max(q.y1(), q.y2()), Math.max(q.y3(), q.y4()));
        }

        private void include(VectorSurfaceSpec.QuadPrim q) {
            // Pad for subpixel coverage and truncate towards zero only inside the canvas.
            x0 = Math.min(x0, Math.max(2, left(q)) - 2);
            y0 = Math.min(y0, Math.max(2, top(q)) - 2);
            x1 = Math.max(x1, Math.min(width - 3, right(q)) + 3);
            y1 = Math.max(y1, Math.min(height - 3, bottom(q)) + 3);
        }

        boolean begin(VectorSurfaceSpec spec, int bg) {
            var shapes = spec.quads();
            int w = spec.pixelWidth(), h = spec.pixelHeight();
            // 2 MiB maximum, no extra buffers per screen or per train.
            if (!spec.dynamicSurface() || shapes.size() < 128 || shapes.size() > 2048
                    || (long) w * h > 524288) return false;
            if (previous == null || w != width || h != height || bg != background
                    || previous.size() != shapes.size()) {
                width = w;
                height = h;
                background = bg;
                x0 = y0 = 0;
                x1 = width;
                y1 = height;
            } else {
                x0 = width;
                y0 = height;
                x1 = y1 = 0;
                for (int i = 0; i < shapes.size(); i++) {
                    var a = previous.get(i);
                    var b = shapes.get(i);
                    if (!a.equals(b)) {
                        include(a);
                        include(b);
                    }
                }
            }
            // If drawing fails, a later tick must start clean.
            previous = null;
            return true;
        }

        boolean intersects(VectorSurfaceSpec.QuadPrim q) {
            return x0 < x1 && y0 < y1 && left(q) < x1 + 2 && right(q) >= x0 - 2
                    && top(q) < y1 + 2 && bottom(q) >= y0 - 2;
        }

        void finish(List<VectorSurfaceSpec.QuadPrim> shapes, int[] canvas) {
            if (pixels == null || pixels.length < canvas.length) pixels = new int[canvas.length];
            if (x0 < x1 && y0 < y1) {
                for (int y = y0, pos = y0 * width + x0; y < y1; y++, pos += width) {
                    System.arraycopy(canvas, pos, pixels, pos, x1 - x0);
                }
            }
            System.arraycopy(pixels, 0, canvas, 0, canvas.length);
            previous = shapes;
        }
    }

    private static final class RasterScratch {
        long generation = POOL_GENERATION.get();
        int totalPixels;
        final LinkedHashMap<CanvasKey, BufferedImage> canvases = new LinkedHashMap<>(8, 0.75f, true);
        final QuadLayer dial = new QuadLayer();
        final Path2D.Float path = new Path2D.Float(Path2D.WIND_NON_ZERO, 4);
        final Rectangle2D.Float rect = new Rectangle2D.Float();
        final Line2D.Float line = new Line2D.Float();
        final Rectangle2D.Float clip = new Rectangle2D.Float();

        BufferedImage acquireCanvas(int w, int h) {
            long curGen = POOL_GENERATION.get();
            if (generation != curGen) {
                canvases.clear();
                dial.clear();
                totalPixels = 0;
                generation = curGen;
            }
            long pxLong = (long) w * (long) h;
            if (pxLong <= 0L || pxLong > MAX_SINGLE_POOLED_PIXELS) {
                return new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            }
            int px = (int) pxLong;
            CanvasKey key = new CanvasKey(w, h);
            BufferedImage img = canvases.get(key);
            if (img != null) {
                return img;
            }
            while (!canvases.isEmpty()
                    && (canvases.size() >= MAX_POOLED_CANVASES_PER_THREAD || totalPixels + px > MAX_TOTAL_POOLED_PIXELS)) {
                var it = canvases.entrySet().iterator();
                var eldest = it.next();
                totalPixels -= eldest.getKey().w * eldest.getKey().h;
                it.remove();
            }
            img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            canvases.put(key, img);
            totalPixels += px;
            return img;
        }
    }

    // Compare the immutable drawing instructions before allocating or touching the pixels.
    // Placement, curvature and emission affect only the mesh, not the underlying image.
    private record RasterContentKey(int width, int height, int background, boolean opaque,
                                    List<VectorSurfaceSpec.TextRun> runs, List<VectorSurfaceSpec.ImagePrim> images,
                                    List<VectorSurfaceSpec.QuadPrim> quads, List<VectorSurfaceSpec.RectPrim> rects,
                                    List<VectorSurfaceSpec.LinePrim> lines, long resources) {
        RasterContentKey(VectorSurfaceSpec s) {
            this(s.pixelWidth(), s.pixelHeight(), s.backgroundArgb(), s.opaque(), s.textRuns(),
                    s.images(), s.quads(), s.rects(), s.lines(), RESOURCE_GENERATION.get());
        }

        @Override public int hashCode() {
            // Common train signs differ in text, image or colour. Bucket by these
            // before comparing the full drawing instructions (including clipping).
            int h = 31 * (31 * width + height) + background;
            h = 31 * h + Long.hashCode(resources);
            for (var t : runs) h = 31 * (31 * h + t.text().hashCode()) + t.argbColor();
            for (var i : images) h = 31 * (31 * h + i.resourceId().hashCode()) + i.argbTint();
            for (var q : quads) h = 31 * h + q.argbColor();
            for (var r : rects) h = 31 * h + r.argbColor();
            for (var l : lines) h = 31 * h + l.argbColor();
            return h;
        }

        @Override public boolean equals(Object other) {
            return this == other || other instanceof RasterContentKey k
                    && width == k.width && height == k.height && background == k.background
                    && opaque == k.opaque && resources == k.resources && runs.equals(k.runs)
                    && images.equals(k.images) && quads.equals(k.quads) && rects.equals(k.rects)
                    && lines.equals(k.lines);
        }
    }

    private record PreparedPlate(RasterContentKey key, byte[] pixels,
                                 java.util.concurrent.atomic.AtomicReference<PixelImageSource> first) {}
    private static final java.util.concurrent.atomic.AtomicReference<PreparedPlate> DEFAULT_PLATE =
            new java.util.concurrent.atomic.AtomicReference<>();

    /** The first sign takes the prepared source. Later visits reuse the immutable 128px
     * resource pixels, never the old world's source, geometry or GPU texture. */
    public static void prepareDefaultPlate(VectorSurfaceSpec spec) {
        if (spec.dynamicSurface() || spec.pixelWidth() != 128 || spec.pixelHeight() != 128) return;
        try {
            var key = new RasterContentKey(spec);
            var source = new PixelImageSource(false);
            byte[] pixels = rasterizeRgba(spec);
            source.publishOwned(key.width, key.height, pixels);
            DEFAULT_PLATE.set(new PreparedPlate(key, pixels, new java.util.concurrent.atomic.AtomicReference<>(source)));
        } catch (RuntimeException | java.awt.AWTError ex) {
            LOGGER.debug("Cannot prepare the default number plate", ex);
        }
    }

    private static PixelImageSource createStaticSource(VectorSurfaceSpec spec, RasterContentKey key) {
        var plate = DEFAULT_PLATE.get();
        byte[] pixels;
        if (plate != null && key.equals(plate.key)) {
            var first = plate.first.getAndSet(null);
            if (first != null) return first;
            pixels = plate.pixels.clone();
        } else {
            pixels = rasterizeRgba(spec);
        }
        var source = new PixelImageSource(false);
        source.publishOwned(key.width, key.height, pixels);
        return source;
    }

    private static final AtomicLong NEXT_SHARED_IMAGE = new AtomicLong();

    private static final class SharedRasterEntry {
        final String imageId;
        final PixelImageSource source;
        int refCount;
        long registeredClearGen;

        SharedRasterEntry(String imageId, PixelImageSource source, long clearGen) {
            this.imageId = imageId;
            this.source = source;
            this.refCount = 1;
            this.registeredClearGen = clearGen;
        }
    }

    private final Map<RasterContentKey, SharedRasterEntry> sharedStaticRasters = new java.util.HashMap<>(64);

    private static final class SurfaceEntry {
        volatile VectorSurfaceSpec spec;
        volatile boolean removed;
        final String safeKey;
        final String geometryId;
        String imageId;
        PixelImageSource imageSource;
        RasterContentKey sharedRasterKey;
        byte[][] rgbaRing = new byte[2][];
        int rgbaRingIdx;
        boolean usingAtlas;
        final Set<ResourceLocation> retainedAtlasTextures = new HashSet<>(4);

        boolean hasRegisteredGroup;
        long registeredGroupId;
        long registeredParentId = GroupPose.ROOT;

        long uploadedContentRevision = Long.MIN_VALUE;
        VectorSurfaceSpec lastRaster;
        long structureRevision = 0L;
        long registeredClearGen = Long.MIN_VALUE;
        long atlasFallbackRevision = Long.MIN_VALUE;
        long atlasFallbackFontGen = Long.MIN_VALUE;

        long cachedWantAtlasRev = Long.MIN_VALUE;
        long cachedWantAtlasFontGen = Long.MIN_VALUE;
        boolean cachedWantAtlasBlocked;
        boolean cachedWantAtlas;

        GroupPose cachedGroupPose;
        long cachedPoseGroupId;
        long cachedPoseParentId;
        Pose cachedPoseWorld;

        double meshWidthMeters;
        double meshHeightMeters;
        boolean meshDoubleSided;
        boolean meshOpaque;
        boolean meshEmissive;
        List<VectorSurfaceSpec.DepthSample> meshDepthProfile = List.of();
        int texWidth;
        int texHeight;

        SurfaceEntry(VectorSurfaceSpec spec) {
            this.spec = spec;
            this.safeKey = buildSafeKey(spec.surfaceId());
            this.geometryId = "vsurf:" + safeKey;
        }
    }

    private final Map<String, SurfaceEntry> surfaces = new ConcurrentHashMap<>();
    private final Set<String> dirtySurfaceIds = ConcurrentHashMap.newKeySet();
    private final Map<String, GroupPose> steadyPoseById = new LinkedHashMap<>();
    private final ArrayList<GroupPose> steadyPoseCache = new ArrayList<>(32);
    private boolean steadyPoseCacheDirty = true;
    private volatile boolean fullSyncNeeded = true;
    private volatile long lastFontReloadGen = SignFontProfiles.reloadGeneration();
    private long lastSyncClearGen = Long.MIN_VALUE;
    private long lastSyncSectionsVer = Long.MIN_VALUE;

    public VectorSurfaceManager() {}

    /** Registers or updates a surface descriptor; actual GPU upload occurs in {@link #sync}. */
    public void submit(VectorSurfaceSpec spec) {
        if (spec == null) return;
        surfaces.compute(spec.surfaceId(), (id, existing) -> {
            if (existing == null) {
                return new SurfaceEntry(spec);
            }
            existing.spec = spec;
            return existing;
        });
        dirtySurfaceIds.add(spec.surfaceId());
    }

    /**
     * Explicitly removes a surface and immediately releases its GPU texture VRAM
     * (via {@link HexieRenderEngine#registerImageSource(String, dev.hexie.renderer.ImageSource) registerImageSource(id, null)})
     * and atlas texture retentions. NEVER invoke on chunk unload.
     */
    public void remove(String surfaceId, HexieRenderEngine engine) {
        if (surfaceId == null || surfaceId.isEmpty()) return;
        surfaces.computeIfPresent(surfaceId, (id, entry) -> {
            synchronized (entry) {
                entry.removed = true;
                teardownEntry(entry, engine);
            }
            return null;
        });
        dirtySurfaceIds.add(surfaceId);
    }

    /** Batch explicit removal for a collection of surface IDs. */
    public void removeAll(Collection<String> surfaceIds, HexieRenderEngine engine) {
        if (surfaceIds == null || surfaceIds.isEmpty()) return;
        for (String id : surfaceIds) {
            remove(id, engine);
        }
    }

    /**
     * Marks all currently tracked surfaces as needing re-upload on the next {@link #sync}
     * (used after {@link HexieRenderEngine#clear()} or resource reload without discarding tracked specs).
     */
    public void invalidateUploaded() {
        synchronized (sharedStaticRasters) {
            for (SharedRasterEntry sh : sharedStaticRasters.values()) {
                sh.registeredClearGen = Long.MIN_VALUE;
            }
        }
        for (SurfaceEntry entry : surfaces.values()) {
            synchronized (entry) {
                entry.uploadedContentRevision = Long.MIN_VALUE;
                entry.registeredClearGen = Long.MIN_VALUE;
                if (entry.imageSource != null && entry.imageSource.isRemoved()) {
                    entry.imageSource = null;
                }
            }
        }
        fullSyncNeeded = true;
    }

    /** Clears cached PNG resources, tinted crops, strokes, derived fonts, and pooled raster buffers. */
    public void clearResourceCache() {
        clearStaticCaches();
    }

    public static void clearStaticCaches() {
        synchronized (RESOURCE_IMAGE_CACHE) {
            RESOURCE_IMAGE_CACHE.clear();
        }
        synchronized (TINTED_IMAGE_CACHE) {
            TINTED_IMAGE_CACHE.clear();
        }
        synchronized (STROKE_CACHE) {
            STROKE_CACHE.clear();
        }
        SignTextRasterizer.clearCache();
        RESOURCE_GENERATION.incrementAndGet();
        POOL_GENERATION.incrementAndGet();
        DEFAULT_PLATE.set(null);
    }

    /**
     * Full explicit teardown invoked ONLY on disconnect/logout or dimension switch
     * (Override #3 / Lock #2 — NEVER on chunk unload).
     * Releases all atlas retentions, frees all {@code DynamicTexture} VRAM via
     * {@code engine.registerImageSource(imageId, null)}, removes all groups/models,
     * and drops pooled raster scratch buffers.
     */
    public void clear(HexieRenderEngine engine) {
        for (SurfaceEntry entry : surfaces.values()) {
            synchronized (entry) {
                entry.removed = true;
                teardownEntry(entry, engine);
            }
        }
        surfaces.clear();
        dirtySurfaceIds.clear();
        steadyPoseById.clear();
        steadyPoseCache.clear();
        steadyPoseCacheDirty = true;
        fullSyncNeeded = true;
        synchronized (sharedStaticRasters) {
            sharedStaticRasters.clear();
        }
        POOL_GENERATION.incrementAndGet();
    }

    public boolean hasSurface(String surfaceId) {
        return surfaceId != null && surfaces.containsKey(surfaceId);
    }

    public int activeSurfaceCount() {
        return surfaces.size();
    }

    public int activeAtlasSurfaceCount() {
        int n = 0;
        for (SurfaceEntry e : surfaces.values()) {
            if (e.usingAtlas && e.hasRegisteredGroup && e.uploadedContentRevision != Long.MIN_VALUE) n++;
        }
        return n;
    }

    public int activeRasterSurfaceCount() {
        int n = 0;
        for (SurfaceEntry e : surfaces.values()) {
            if (!e.usingAtlas && e.hasRegisteredGroup && e.imageSource != null && e.uploadedContentRevision != Long.MIN_VALUE) n++;
        }
        return n;
    }

    /** Convenience alias of {@link #sync(HexieRenderEngine, List)} for {@code HostFrameProvider} wiring. */
    public void collectFrame(HexieRenderEngine engine, List<GroupPose> outPoses) {
        sync(engine, outPoses, null);
    }

    /**
     * Synchronizes all active vector surfaces into {@code engine} and appends their {@link GroupPose}s
     * to {@code outPoses}. Dynamic surface updates perform in-place {@link PixelImageSource#publishOwned}
     * + {@link HexieRenderEngine#markImageDirty(String)} with ZERO {@code sectionsVersion++}.
     */
    public void sync(HexieRenderEngine engine, List<GroupPose> outPoses) {
        sync(engine, outPoses, null);
    }

    /**
     * Synchronizes all active vector surfaces into {@code engine}, filtering child surfaces against
     * {@code liveParentGroupIds} when non-null (or {@link HexieRenderEngine#hasGroup(long)} otherwise)
     * so {@code PresentationFrame.worldPoses()} never encounters an orphaned attachment parent.
     */
    public void sync(HexieRenderEngine engine, List<GroupPose> outPoses, Set<Long> liveParentGroupIds) {
        if (engine == null) return;
        if (surfaces.isEmpty()) {
            if (!steadyPoseById.isEmpty()) {
                steadyPoseById.clear();
                steadyPoseCache.clear();
                steadyPoseCacheDirty = false;
            }
            dirtySurfaceIds.clear();
            fullSyncNeeded = false;
            return;
        }

        long fontGen = SignFontProfiles.reloadGeneration();
        long clearGen = engine.clearGeneration();
        long secVer = engine.sectionsVersion();
        boolean fontChanged = fontGen != lastFontReloadGen;
        boolean engineCleared = clearGen != lastSyncClearGen;
        boolean parentLivenessChanged = secVer != lastSyncSectionsVer;

        // Zero-lock O(1) steady-state fast path: when no surfaces mutated and engine structure didn't change,
        // append cached GroupPoses directly with ZERO per-sign synchronized(entry) locks!
        if (!fullSyncNeeded && !fontChanged && !engineCleared && !parentLivenessChanged && dirtySurfaceIds.isEmpty()) {
            if (outPoses != null && !steadyPoseCache.isEmpty()) {
                outPoses.addAll(steadyPoseCache);
            }
            return;
        }

        if (fontChanged) {
            // SignFontProfiles.apply cleared raster caches before installing this generation.
            lastFontReloadGen = fontGen;
            synchronized (sharedStaticRasters) {
                for (SharedRasterEntry sh : sharedStaticRasters.values()) {
                    sh.registeredClearGen = Long.MIN_VALUE;
                }
            }
            for (SurfaceEntry entry : surfaces.values()) {
                synchronized (entry) {
                    // SignFontProfiles.apply() already cleared SignTextTextures (and its RETAINED map).
                    entry.retainedAtlasTextures.clear();
                    entry.uploadedContentRevision = Long.MIN_VALUE;
                    entry.registeredClearGen = Long.MIN_VALUE;
                }
            }
            fullSyncNeeded = true;
        }

        boolean doFullScan = fullSyncNeeded || engineCleared || parentLivenessChanged;
        fullSyncNeeded = false;
        lastSyncClearGen = clearGen;

        it.unimi.dsi.fastutil.longs.LongSet primitiveLiveParents =
                (liveParentGroupIds instanceof it.unimi.dsi.fastutil.longs.LongSet ls) ? ls : null;

        if (doFullScan) {
            dirtySurfaceIds.clear();
            steadyPoseById.clear();
            for (var mapEntry : surfaces.entrySet()) {
                syncSingleSurface(mapEntry.getKey(), mapEntry.getValue(), engine, fontGen, clearGen,
                        liveParentGroupIds, primitiveLiveParents);
            }
            steadyPoseCacheDirty = true;
        } else {
            // O(delta): lock and sync ONLY the 1..K surfaces that actually changed (e.g. 20 Hz DMI / scrolling PIS)!
            var dit = dirtySurfaceIds.iterator();
            while (dit.hasNext()) {
                String sid = dit.next();
                dit.remove();
                SurfaceEntry entry = surfaces.get(sid);
                if (entry == null) {
                    if (steadyPoseById.remove(sid) != null) {
                        steadyPoseCacheDirty = true;
                    }
                    continue;
                }
                syncSingleSurface(sid, entry, engine, fontGen, clearGen, liveParentGroupIds, primitiveLiveParents);
            }
        }
        lastSyncSectionsVer = engine.sectionsVersion();

        if (steadyPoseCacheDirty) {
            steadyPoseCache.clear();
            steadyPoseCache.addAll(steadyPoseById.values());
            steadyPoseCacheDirty = false;
        }
        if (outPoses != null && !steadyPoseCache.isEmpty()) {
            outPoses.addAll(steadyPoseCache);
        }
    }

    private void syncSingleSurface(String sid, SurfaceEntry entry, HexieRenderEngine engine,
                                   long fontGen, long clearGen,
                                   Set<Long> liveParentGroupIds,
                                   it.unimi.dsi.fastutil.longs.LongSet primitiveLiveParents) {
        synchronized (entry) {
            if (entry.removed) {
                if (steadyPoseById.remove(sid) != null) steadyPoseCacheDirty = true;
                return;
            }
            VectorSurfaceSpec spec = entry.spec;
            if (spec == null) {
                if (steadyPoseById.remove(sid) != null) steadyPoseCacheDirty = true;
                return;
            }

            if (spec.isVisuallyEmpty()) {
                if (entry.uploadedContentRevision != Long.MIN_VALUE
                        || entry.hasRegisteredGroup
                        || entry.imageId != null
                        || !entry.retainedAtlasTextures.isEmpty()) {
                    teardownEntry(entry, engine);
                }
                if (steadyPoseById.remove(sid) != null) steadyPoseCacheDirty = true;
                return;
            }

            boolean contentChanged = entry.uploadedContentRevision != spec.revision();
            boolean groupChanged = entry.hasRegisteredGroup && entry.registeredGroupId != spec.groupId();
            boolean engineReset = entry.registeredClearGen != clearGen || groupChanged;
            if (contentChanged || engineReset || entry.uploadedContentRevision == Long.MIN_VALUE
                    || !entry.hasRegisteredGroup) {
                boolean atlasBlocked = entry.atlasFallbackRevision == spec.revision()
                        && entry.atlasFallbackFontGen == fontGen;
                boolean wantAtlas;
                if (entry.cachedWantAtlasRev == spec.revision()
                        && entry.cachedWantAtlasFontGen == fontGen
                        && entry.cachedWantAtlasBlocked == atlasBlocked) {
                    wantAtlas = entry.cachedWantAtlas;
                } else {
                    wantAtlas = !atlasBlocked && canUseSignAtlas(spec);
                    entry.cachedWantAtlasRev = spec.revision();
                    entry.cachedWantAtlasFontGen = fontGen;
                    entry.cachedWantAtlasBlocked = atlasBlocked;
                    entry.cachedWantAtlas = wantAtlas;
                }
                boolean geometryChanged = entry.uploadedContentRevision == Long.MIN_VALUE
                        || entry.usingAtlas != wantAtlas
                        || entry.registeredParentId != spec.attachParentId()
                        || entry.meshWidthMeters != spec.widthMeters()
                        || entry.meshHeightMeters != spec.heightMeters()
                        || entry.meshDoubleSided != spec.doubleSided()
                        || entry.meshOpaque != spec.opaque()
                        || entry.meshEmissive != spec.emissive()
                        || !Objects.equals(entry.meshDepthProfile, spec.verticalDepthProfile());

                // FAST PATH (20 Hz DMI / scrolling PIS):
                // Update existing PixelImageSource in-place via publishOwned + markImageDirty
                // -> StandardGeometry uploads via glTexSubImage2D with ZERO engine.structure() / ZERO sectionsVersion++!
                if (!wantAtlas && !engineReset && !geometryChanged
                        && entry.sharedRasterKey == null
                        && entry.imageSource != null && !entry.imageSource.isRemoved()
                        && entry.imageSource.isDynamicSurface() == spec.dynamicSurface() && entry.imageId != null) {
                    if (contentChanged && sameRaster(entry.lastRaster, spec)) {
                        entry.uploadedContentRevision = spec.revision();
                    } else if (contentChanged) {
                        int slot = entry.rgbaRingIdx & 1;
                        entry.rgbaRingIdx = slot ^ 1;
                        int needed = spec.pixelWidth() * spec.pixelHeight() * 4;
                        byte[] rgba = entry.rgbaRing[slot];
                        if (rgba == null || rgba.length != needed) {
                            rgba = new byte[needed];
                            entry.rgbaRing[slot] = rgba;
                        }
                        rasterizeRgbaInto(spec, rgba);
                        entry.imageSource.publishOwned(spec.pixelWidth(), spec.pixelHeight(), rgba);
                        engine.markImageDirty(entry.imageId);
                        entry.lastRaster = spec;
                        entry.texWidth = spec.pixelWidth();
                        entry.texHeight = spec.pixelHeight();
                        entry.uploadedContentRevision = spec.revision();
                    }
                } else if (wantAtlas && (engineReset || geometryChanged || contentChanged)) {
                    Set<ResourceLocation> newRetained = new HashSet<>(4);
                    CompiledMesh atlasMesh = buildAtlasMeshInternal(spec, newRetained);
                    if (atlasMesh != null && !atlasMesh.isEmpty()) {
                        entry.atlasFallbackRevision = Long.MIN_VALUE;
                        entry.atlasFallbackFontGen = Long.MIN_VALUE;
                        for (ResourceLocation loc : newRetained) {
                            SignTextTextures.retain(loc);
                        }
                        for (ResourceLocation old : entry.retainedAtlasTextures) {
                            SignTextTextures.release(old);
                        }
                        entry.retainedAtlasTextures.clear();
                        entry.retainedAtlasTextures.addAll(newRetained);
                        releaseRasterImage(entry, engine);
                        String primaryMat = atlasMesh.submeshes().isEmpty()
                                ? WHITE_TEX_MATERIAL
                                : atlasMesh.submeshes().get(0).materialId();
                        publishStructure(engine, entry, spec, atlasMesh, primaryMat, clearGen, true);
                    } else if (atlasMesh != null) {
                        teardownEntry(entry, engine);
                        entry.uploadedContentRevision = spec.revision();
                        entry.registeredClearGen = clearGen;
                        entry.usingAtlas = true;
                        entry.registeredParentId = spec.attachParentId();
                        entry.meshWidthMeters = spec.widthMeters();
                        entry.meshHeightMeters = spec.heightMeters();
                        entry.meshDoubleSided = spec.doubleSided();
                        entry.meshOpaque = spec.opaque();
                        entry.meshEmissive = spec.emissive();
                        entry.meshDepthProfile = spec.verticalDepthProfile();
                    } else {
                        entry.atlasFallbackRevision = spec.revision();
                        entry.atlasFallbackFontGen = fontGen;
                        uploadRasterFull(engine, entry, spec, clearGen);
                    }
                } else if (!wantAtlas && (engineReset || geometryChanged || contentChanged
                        || entry.imageSource == null || entry.imageSource.isRemoved())) {
                    uploadRasterFull(engine, entry, spec, clearGen);
                }
            }

            if (entry.hasRegisteredGroup
                    && entry.uploadedContentRevision != Long.MIN_VALUE
                    && entry.registeredClearGen == clearGen) {
                long parentId = spec.attachParentId();
                boolean parentPresent = parentId == GroupPose.ROOT
                        || (primitiveLiveParents != null
                                ? primitiveLiveParents.contains(parentId)
                                : (liveParentGroupIds != null ? liveParentGroupIds.contains(parentId) : engine.hasGroup(parentId)));
                if (parentPresent) {
                    Pose worldPose = spec.worldPose();
                    GroupPose gp = entry.cachedGroupPose;
                    if (gp == null || entry.cachedPoseGroupId != entry.registeredGroupId
                            || entry.cachedPoseParentId != parentId
                            || !Objects.equals(entry.cachedPoseWorld, worldPose)) {
                        gp = new GroupPose(entry.registeredGroupId, parentId, worldPose, Optional.empty());
                        entry.cachedGroupPose = gp;
                        entry.cachedPoseGroupId = entry.registeredGroupId;
                        entry.cachedPoseParentId = parentId;
                        entry.cachedPoseWorld = worldPose;
                    }
                    GroupPose prevGp = steadyPoseById.put(sid, gp);
                    if (prevGp != gp) {
                        steadyPoseCacheDirty = true;
                    }
                } else if (steadyPoseById.remove(sid) != null) {
                    steadyPoseCacheDirty = true;
                }
            } else if (steadyPoseById.remove(sid) != null) {
                steadyPoseCacheDirty = true;
            }
        }
    }

    /** 20 Hz maintenance hook (called from {@code HexieClient.tick}) for bounded sign atlas trimming. */
    public void tick20Hz() {
        SignTextTextures.trim();
    }

    private void uploadRasterFull(HexieRenderEngine engine, SurfaceEntry entry,
                                  VectorSurfaceSpec spec, long clearGen) {
        releaseRetainedAtlas(entry);
        int w = spec.pixelWidth();
        int h = spec.pixelHeight();
        if (!spec.dynamicSurface()) {
            var key = new RasterContentKey(spec);
            synchronized (sharedStaticRasters) {
                boolean retained = key.equals(entry.sharedRasterKey);
                if (!retained) releaseRasterImage(entry, engine);
                SharedRasterEntry shared = sharedStaticRasters.get(key);
                if (shared == null) {
                    String id = "vsurf_sh_" + NEXT_SHARED_IMAGE.incrementAndGet();
                    PixelImageSource source = createStaticSource(spec, key);
                    engine.registerImageSource(id, source);
                    shared = new SharedRasterEntry(id, source, clearGen);
                    sharedStaticRasters.put(key, shared);
                } else {
                    if (!retained) shared.refCount++;
                    // Engine clear retires the pixel lease even if the sign never changed.
                    if (shared.source.isRemoved()) {
                        shared.source.publishOwned(w, h, rasterizeRgba(spec));
                        shared.registeredClearGen = Long.MIN_VALUE;
                    }
                    if (shared.registeredClearGen != clearGen) {
                        engine.registerImageSource(shared.imageId, shared.source);
                        shared.registeredClearGen = clearGen;
                    }
                }
                entry.sharedRasterKey = key;
                entry.imageId = shared.imageId;
                entry.imageSource = shared.source;
            }
            entry.texWidth = w;
            entry.texHeight = h;
            String matId = "decal:" + entry.imageId;
            CompiledMesh mesh = buildSurfaceQuad(spec, matId).canonicalize();
            publishStructure(engine, entry, spec, mesh, matId, clearGen, false);
            return;
        }

        if (entry.sharedRasterKey != null) {
            releaseRasterImage(entry, engine);
        }
        if (entry.imageId == null) {
            entry.imageId = "vsurf_" + entry.safeKey;
        }
        boolean reuseSource = entry.imageSource != null && !entry.imageSource.isRemoved()
                && entry.imageSource.isDynamicSurface();
        if (!reuseSource) {
            entry.imageSource = new PixelImageSource(true);
        }
        entry.imageSource.publishOwned(w, h, rasterizeRgba(spec));
        entry.lastRaster = spec;
        engine.registerImageSource(entry.imageId, entry.imageSource);
        entry.texWidth = w;
        entry.texHeight = h;

        String matId = "decal:" + entry.imageId;
        CompiledMesh mesh = buildSurfaceQuad(spec, matId).canonicalize();
        publishStructure(engine, entry, spec, mesh, matId, clearGen, false);
    }

    private static void publishStructure(HexieRenderEngine engine, SurfaceEntry entry,
                                         VectorSurfaceSpec spec, CompiledMesh mesh,
                                         String primaryMaterial, long clearGen, boolean usingAtlas) {
        if (entry.hasRegisteredGroup && entry.registeredGroupId != spec.groupId()) {
            engine.removeGroup(entry.registeredGroupId);
        }
        // Surface materials contain session-specific image and atlas IDs.
        engine.registerCompiledModel(entry.geometryId, mesh.withoutDiskCache());
        InstanceStyle refStyle = spec.emissive()
                ? new InstanceStyle(0xFFFFFFFF, 0f, 0f, 1f, 1f, 1.0f)
                : InstanceStyle.DEFAULT;
        var modelRef = new StructureRevision.ModelRef(entry.geometryId, primaryMaterial, Pose.IDENTITY, refStyle);
        StructureRevision.SurfaceHostId host = spec.attachParentId() == GroupPose.ROOT
                ? new StructureRevision.SurfaceHostId.World("minecraft:overworld", new StructureRevision.Cell(0, 0, 0))
                : new StructureRevision.SurfaceHostId.Carriage(
                        new UUID(0L, spec.attachParentId()), new StructureRevision.Cell(0, 0, 0));
        long nextStructRev = Math.max(entry.structureRevision + 1L, Math.max(1L, spec.revision()));
        engine.structure(new StructureRevision(
                spec.groupId(), nextStructRev, host, List.of(modelRef), List.of(),
                spec.attachParentId() == GroupPose.ROOT));

        entry.hasRegisteredGroup = true;
        entry.registeredGroupId = spec.groupId();
        entry.registeredParentId = spec.attachParentId();
        entry.structureRevision = nextStructRev;
        entry.registeredClearGen = clearGen;
        entry.uploadedContentRevision = spec.revision();
        entry.usingAtlas = usingAtlas;
        entry.meshWidthMeters = spec.widthMeters();
        entry.meshHeightMeters = spec.heightMeters();
        entry.meshDoubleSided = spec.doubleSided();
        entry.meshOpaque = spec.opaque();
        entry.meshEmissive = spec.emissive();
        entry.meshDepthProfile = spec.verticalDepthProfile();
    }

    private void teardownEntry(SurfaceEntry entry, HexieRenderEngine engine) {
        synchronized (entry) {
            releaseRetainedAtlas(entry);
            releaseRasterImage(entry, engine);
            entry.rgbaRing[0] = null;
            entry.rgbaRing[1] = null;
            entry.rgbaRingIdx = 0;
            if (engine != null) {
                if (entry.hasRegisteredGroup) {
                    engine.removeGroup(entry.registeredGroupId);
                }
                engine.unregisterModel(entry.geometryId);
            }
            entry.hasRegisteredGroup = false;
            entry.registeredGroupId = 0L;
            entry.registeredParentId = GroupPose.ROOT;
            entry.usingAtlas = false;
            entry.uploadedContentRevision = Long.MIN_VALUE;
            entry.registeredClearGen = Long.MIN_VALUE;
            entry.atlasFallbackRevision = Long.MIN_VALUE;
            entry.atlasFallbackFontGen = Long.MIN_VALUE;
        }
    }

    private static void releaseRetainedAtlas(SurfaceEntry entry) {
        if (!entry.retainedAtlasTextures.isEmpty()) {
            for (ResourceLocation loc : entry.retainedAtlasTextures) {
                SignTextTextures.release(loc);
            }
            entry.retainedAtlasTextures.clear();
        }
    }

    private void releaseRasterImage(SurfaceEntry entry, HexieRenderEngine engine) {
        entry.lastRaster = null;
        if (entry.sharedRasterKey != null) {
            RasterContentKey key = entry.sharedRasterKey;
            entry.sharedRasterKey = null;
            synchronized (sharedStaticRasters) {
                SharedRasterEntry sh = sharedStaticRasters.get(key);
                if (sh != null) {
                    sh.refCount--;
                    if (sh.refCount <= 0) {
                        sharedStaticRasters.remove(key);
                        if (engine != null) {
                            engine.registerImageSource(sh.imageId, null);
                        } else {
                            sh.source.removeNext();
                        }
                    }
                }
            }
            entry.imageId = null;
            entry.imageSource = null;
            entry.texWidth = 0;
            entry.texHeight = 0;
            return;
        }
        if (entry.imageId != null) {
            if (engine != null) {
                engine.registerImageSource(entry.imageId, null);
            } else if (entry.imageSource != null) {
                entry.imageSource.removeNext();
            }
            entry.imageId = null;
        } else if (entry.imageSource != null) {
            entry.imageSource.removeNext();
        }
        entry.imageSource = null;
        entry.texWidth = 0;
        entry.texHeight = 0;
    }

    // =========================================================================
    // Static 4-mip SignTextTextures Atlas Qualification & Mesh Generation
    // =========================================================================

    private static boolean canUseSignAtlas(VectorSurfaceSpec spec) {
        if (spec.dynamicSurface() || spec.opaque()) return false;
        if (((spec.backgroundArgb() >>> 24) & 0xFF) != 0) return false;
        if (!spec.rects().isEmpty() || !spec.lines().isEmpty()) return false;
        if (spec.isCurved() && !spec.quads().isEmpty()) return false;
        if (!RenderSystem.isOnRenderThread()) return false;

        List<VectorSurfaceSpec.ImagePrim> images = spec.images();
        for (int i = 0, sz = images.size(); i < sz; i++) {
            VectorSurfaceSpec.ImagePrim im = images.get(i);
            if (im.width() <= 0f || im.height() <= 0f) continue;
            if (ResourceLocation.tryParse(im.resourceId()) == null) return false;
        }

        List<VectorSurfaceSpec.TextRun> runs = spec.textRuns();
        List<float[]> runBoxes = (!images.isEmpty() || !spec.quads().isEmpty()) ? new ArrayList<>(runs.size()) : null;
        for (int i = 0, sz = runs.size(); i < sz; i++) {
            VectorSurfaceSpec.TextRun run = runs.get(i);
            if (((run.argbColor() >>> 24) & 0xFF) == 0) continue;
            String clean = SignTextMetrics.normalize(run.text());
            if (clean.isBlank()) continue;
            if (run.hasClipRect() || !run.tightInkBounds() || run.italic()) return false;
            ResourceLocation profId = ResourceLocation.tryParse(run.fontId());
            SignFontProfiles.Loaded loaded = SignFontProfiles.get(profId);
            if (loaded == null) return false;
            if (run.bold() && !loaded.profile().bold()) return false;
            if (loaded.font().canDisplayUpTo(clean) != -1) return false;

            if (runBoxes != null) {
                float[] box = estimateSignRunPixelBox(profId, clean, loaded, run);
                if (box == null) return false;
                runBoxes.add(box);
            }
        }

        // Reject atlas path if images overlap each other or overlap text/quads (avoid coplanar Z-fighting).
        if (!images.isEmpty()) {
            for (int i = 0, sz = images.size(); i < sz; i++) {
                VectorSurfaceSpec.ImagePrim a = images.get(i);
                if (a.width() <= 0f || a.height() <= 0f) continue;
                float ax0 = a.x(), ay0 = a.y(), ax1 = ax0 + a.width(), ay1 = ay0 + a.height();
                for (int j = i + 1; j < sz; j++) {
                    VectorSurfaceSpec.ImagePrim b = images.get(j);
                    if (b.width() <= 0f || b.height() <= 0f) continue;
                    if (boxesOverlap(ax0, ay0, ax1, ay1, b.x(), b.y(), b.x() + b.width(), b.y() + b.height())) {
                        return false;
                    }
                }
                if (runBoxes != null) {
                    for (int k = 0, rsz = runBoxes.size(); k < rsz; k++) {
                        float[] rb = runBoxes.get(k);
                        if (boxesOverlap(ax0, ay0, ax1, ay1, rb[0], rb[1], rb[2], rb[3])) {
                            return false;
                        }
                    }
                }
            }
        }
        if (!spec.quads().isEmpty() && ((runBoxes != null && !runBoxes.isEmpty()) || !images.isEmpty())) {
            List<VectorSurfaceSpec.QuadPrim> quads = spec.quads();
            for (int i = 0, sz = quads.size(); i < sz; i++) {
                VectorSurfaceSpec.QuadPrim q = quads.get(i);
                float qx0 = Math.min(Math.min(q.x1(), q.x2()), Math.min(q.x3(), q.x4()));
                float qx1 = Math.max(Math.max(q.x1(), q.x2()), Math.max(q.x3(), q.x4()));
                float qy0 = Math.min(Math.min(q.y1(), q.y2()), Math.min(q.y3(), q.y4()));
                float qy1 = Math.max(Math.max(q.y1(), q.y2()), Math.max(q.y3(), q.y4()));
                if (runBoxes != null) {
                    for (int k = 0, rsz = runBoxes.size(); k < rsz; k++) {
                        float[] rb = runBoxes.get(k);
                        if (boxesOverlap(qx0, qy0, qx1, qy1, rb[0], rb[1], rb[2], rb[3])) {
                            return false;
                        }
                    }
                }
                for (int k = 0, isz = images.size(); k < isz; k++) {
                    VectorSurfaceSpec.ImagePrim im = images.get(k);
                    if (im.width() <= 0f || im.height() <= 0f) continue;
                    if (boxesOverlap(qx0, qy0, qx1, qy1, im.x(), im.y(), im.x() + im.width(), im.y() + im.height())) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static float safeExtraTrackingEm(VectorSurfaceSpec.TextRun run) {
        float h = run.pixelHeight();
        if (!Float.isFinite(h) || h <= 1e-4f) return 0f;
        float ratio = run.letterSpacingPx() / h;
        return Float.isFinite(ratio) ? ratio : 0f;
    }

    private static float[] estimateSignRunPixelBox(ResourceLocation profId, String clean,
                                                   SignFontProfiles.Loaded loaded,
                                                   VectorSurfaceSpec.TextRun run) {
        float extraTrackingEm = safeExtraTrackingEm(run);
        SignTextTextures.Entry cached = SignTextTextures.peekEntry(profId, clean, extraTrackingEm);
        int inkW;
        int inkH;
        int totalW;
        int totalH;
        if (cached != null) {
            inkW = cached.inkWidth;
            inkH = cached.inkHeight;
            totalW = cached.width;
            totalH = cached.height;
        } else {
            float totalTracking = loaded.profile().trackingEm() + extraTrackingEm;
            if (!Float.isFinite(totalTracking)) totalTracking = loaded.profile().trackingEm();
            SignTextRasterizer.Metrics m = SignTextRasterizer.measure(
                    loaded.font(), clean, totalTracking, loaded.profile().widthScale());
            if (m == null || m.inkWidth() <= 0 || m.inkHeight() <= 0) return null;
            inkW = m.inkWidth();
            inkH = m.inkHeight();
            totalW = inkW + SignTextRasterizer.PAD * 2;
            totalH = inkH + SignTextRasterizer.PAD * 2;
        }
        float scaleY = run.pixelHeight() / inkH;
        float scaleX = scaleY * run.widthScale();
        float renderedInkW = inkW * scaleX;
        if (run.maxWidthPx() > 0f && renderedInkW > run.maxWidthPx()) {
            float fit = run.maxWidthPx() / renderedInkW;
            scaleX *= fit;
            if (run.shrinkUniform()) scaleY *= fit;
            renderedInkW = inkW * scaleX;
        }
        float leftPx = switch (run.align()) {
            case LEFT -> run.x();
            case CENTER -> run.x() - renderedInkW * 0.5f;
            case RIGHT -> run.x() - renderedInkW;
        };
        float x0 = leftPx - SignTextRasterizer.PAD * scaleX;
        float y0 = run.y() - SignTextRasterizer.PAD * scaleY;
        return new float[]{x0, y0, x0 + totalW * scaleX, y0 + totalH * scaleY};
    }

    private static boolean boxesOverlap(float ax0, float ay0, float ax1, float ay1,
                                        float bx0, float by0, float bx1, float by1) {
        return ax0 < bx1 && ax1 > bx0 && ay0 < by1 && ay1 > by0;
    }

    /**
     * Attempts to compile {@code spec} directly into a shared 4-mip {@link SignTextTextures} atlas mesh
     * without allocating a per-surface {@link PixelImageSource}. Returns {@code null} if {@code spec}
     * requires rasterization (dynamic surface, opaque backdrop, clip rect, overlapping layers, or fallback font).
     */
    public static CompiledMesh tryBuildAtlasMesh(VectorSurfaceSpec spec) {
        if (spec == null || !canUseSignAtlas(spec)) return null;
        return buildAtlasMeshInternal(spec, null);
    }

    private static CompiledMesh buildAtlasMeshInternal(VectorSurfaceSpec spec,
                                                       Set<ResourceLocation> usedAtlasTexturesOut) {
        List<CompiledMesh.Tri> tris = new ArrayList<>();
        int[] faceIdBox = {0};

        // 1. Solid/translucent quads (e.g., GroundStationSign directional arrows)
        for (VectorSurfaceSpec.QuadPrim q : spec.quads()) {
            int argb = q.argbColor();
            if (((argb >>> 24) & 0xFF) == 0) continue;
            boolean translucent = ((argb >>> 24) & 0xFF) < 255;
            Vec p0 = surfacePoint(spec, q.x1(), q.y1(), 0.0);
            Vec p1 = surfacePoint(spec, q.x2(), q.y2(), 0.0);
            Vec p2 = surfacePoint(spec, q.x3(), q.y3(), 0.0);
            Vec p3 = surfacePoint(spec, q.x4(), q.y4(), 0.0);
            emitOrientedTri(tris, faceIdBox, p0, p1, p2, WHITE_TEX_MATERIAL, argb, translucent, spec.doubleSided());
            emitOrientedTri(tris, faceIdBox, p0, p2, p3, WHITE_TEX_MATERIAL, argb, translucent, spec.doubleSided());
        }

        // 2. Direct non-overlapping textured images (e.g., Harmony emblems on curved CRH1A/CRH2A panels)
        for (VectorSurfaceSpec.ImagePrim im : spec.images()) {
            if (im.width() <= 0f || im.height() <= 0f) continue;
            if (((im.argbTint() >>> 24) & 0xFF) == 0) continue;
            ResourceLocation loc = ResourceLocation.tryParse(im.resourceId());
            if (loc == null) return null;
            emitRectOnSurface(tris, faceIdBox, spec,
                    im.x(), im.x() + im.width(),
                    im.y(), im.y() + im.height(),
                    0.0,
                    "tex:" + loc,
                    im.argbTint(),
                    true,
                    im.srcU0(), im.srcV0(), im.srcU1(), im.srcV1());
        }

        // 3. Crisp 4-mip atlas text runs
        for (VectorSurfaceSpec.TextRun run : spec.textRuns()) {
            if (((run.argbColor() >>> 24) & 0xFF) == 0) continue;
            String clean = SignTextMetrics.normalize(run.text());
            if (clean.isBlank()) continue;
            ResourceLocation profId = ResourceLocation.tryParse(run.fontId());
            SignFontProfiles.Loaded loaded = SignFontProfiles.get(profId);
            if (loaded == null) return null;
            float extraTrackingEm = safeExtraTrackingEm(run);
            SignTextTextures.Entry entry = SignTextTextures.entry(profId, clean, loaded, extraTrackingEm);
            if (entry == null || entry.inkWidth <= 0 || entry.inkHeight <= 0) return null;
            if (usedAtlasTexturesOut != null) {
                usedAtlasTexturesOut.add(entry.texture);
            }

            float scaleY = run.pixelHeight() / entry.inkHeight;
            float scaleX = scaleY * run.widthScale();
            float inkW = entry.inkWidth * scaleX;
            if (run.maxWidthPx() > 0f && inkW > run.maxWidthPx()) {
                float fit = run.maxWidthPx() / inkW;
                scaleX *= fit;
                if (run.shrinkUniform()) {
                    scaleY *= fit;
                }
                inkW = entry.inkWidth * scaleX;
            }
            float leftPx = switch (run.align()) {
                case LEFT -> run.x();
                case CENTER -> run.x() - inkW * 0.5f;
                case RIGHT -> run.x() - inkW;
            };
            float px0 = leftPx - SignTextRasterizer.PAD * scaleX;
            float px1 = px0 + entry.width * scaleX;
            float pyTop = run.y() - SignTextRasterizer.PAD * scaleY;
            float pyBot = pyTop + entry.height * scaleY;

            emitRectOnSurface(tris, faceIdBox, spec,
                    px0, px1, pyTop, pyBot,
                    0.0,
                    "tex:" + entry.texture,
                    run.argbColor(),
                    true,
                    entry.u0, entry.v0, entry.u1, entry.v1);
        }

        if (tris.isEmpty()) return CompiledMesh.EMPTY;
        return CompiledMesh.bake(tris);
    }

    // =========================================================================
    // 3D Planar & Curved Surface Mesh Generation (verticalDepthProfile)
    // =========================================================================

    /**
     * Builds the 3D surface mesh for {@code spec} mapped to {@code materialId}.
     * When {@link VectorSurfaceSpec#isCurved()} is true, subdivides vertically across every
     * {@link VectorSurfaceSpec.DepthSample} kink with exact interpolated UVs and strip normals;
     * otherwise emits a single planar quad (or double-sided pair).
     */
    public static CompiledMesh buildSurfaceQuad(VectorSurfaceSpec spec, String materialId) {
        return buildSurfaceMesh(spec, materialId);
    }

    /** Alias of {@link #buildSurfaceQuad(VectorSurfaceSpec, String)}. */
    public static CompiledMesh buildSurfaceMesh(VectorSurfaceSpec spec, String materialId) {
        Objects.requireNonNull(spec, "spec");
        String mat = (materialId == null || materialId.isBlank()) ? WHITE_TEX_MATERIAL : materialId;
        List<CompiledMesh.Tri> tris = new ArrayList<>(spec.isCurved()
                ? spec.verticalDepthProfile().size() * (spec.doubleSided() ? 4 : 2)
                : (spec.doubleSided() ? 4 : 2));
        int[] faceIdBox = {0};
        emitRectOnSurface(tris, faceIdBox, spec,
                0.0, spec.pixelWidth(),
                0.0, spec.pixelHeight(),
                0.0, mat, 0xFFFFFFFF, !spec.opaque(),
                0.0f, 0.0f, 1.0f, 1.0f);
        return CompiledMesh.of(tris);
    }

    private static void emitRectOnSurface(
            List<CompiledMesh.Tri> out,
            int[] faceIdBox,
            VectorSurfaceSpec spec,
            double px0, double px1,
            double pyTop, double pyBot,
            double zBias,
            String materialId,
            int argb,
            boolean translucent,
            float u0, float vTexTop,
            float u1, float vTexBot
    ) {
        if (px1 <= px0 + 1e-6 || pyBot <= pyTop + 1e-6) return;
        double wM = spec.widthMeters();
        double hM = spec.heightMeters();
        double hw = wM * 0.5;
        double hh = hM * 0.5;
        double pw = spec.pixelWidth();
        double ph = spec.pixelHeight();

        double x0 = -hw + (px0 / pw) * wM;
        double x1 = -hw + (px1 / pw) * wM;
        double fvTop = pyTop / ph;
        double fvBot = pyBot / ph;
        double fvSpan = fvBot - fvTop;
        if (fvSpan <= 1e-9) return;

        List<VectorSurfaceSpec.DepthSample> profile = spec.verticalDepthProfile();
        if (profile.isEmpty()) {
            double yTop = hh - fvTop * hM;
            double yBot = hh - fvBot * hM;
            emitStripQuad(out, faceIdBox, x0, x1, yTop, yBot, zBias, zBias,
                    u0, vTexTop, u1, vTexBot, materialId, argb, translucent, spec.doubleSided());
            return;
        }

        // Collect all vertical profile breakpoints strictly inside (fvTop, fvBot) for exact kink alignment.
        double curV = fvTop;
        double curY = hh - curV * hM;
        double curZ = sampleDepth(profile, curV) + zBias;
        float curTv = vTexTop;

        for (int i = 0, sz = profile.size(); i < sz; i++) {
            double sv = profile.get(i).vFrac();
            if (sv <= curV + DEPTH_EPS) continue;
            if (sv >= fvBot - DEPTH_EPS) break;
            double nextY = hh - sv * hM;
            double nextZ = profile.get(i).localDepthZ() + zBias;
            float nextTv = (float) (vTexTop + (vTexBot - vTexTop) * ((sv - fvTop) / fvSpan));
            emitStripQuad(out, faceIdBox, x0, x1, curY, nextY, curZ, nextZ,
                    u0, curTv, u1, nextTv, materialId, argb, translucent, spec.doubleSided());
            curV = sv;
            curY = nextY;
            curZ = nextZ;
            curTv = nextTv;
        }

        double botY = hh - fvBot * hM;
        double botZ = sampleDepth(profile, fvBot) + zBias;
        emitStripQuad(out, faceIdBox, x0, x1, curY, botY, curZ, botZ,
                u0, curTv, u1, vTexBot, materialId, argb, translucent, spec.doubleSided());
    }

    private static void emitStripQuad(
            List<CompiledMesh.Tri> out,
            int[] faceIdBox,
            double x0, double x1,
            double yTop, double yBot,
            double zTop, double zBot,
            float u0, float vTop,
            float u1, float vBot,
            String materialId,
            int argb,
            boolean translucent,
            boolean doubleSided
    ) {
        Vec n = stripNormal(yTop - yBot, zTop - zBot);
        var bl = new CompiledMesh.Vertex(new Vec(x0, yBot, zBot), n, u0, vBot);
        var br = new CompiledMesh.Vertex(new Vec(x1, yBot, zBot), n, u1, vBot);
        var tr = new CompiledMesh.Vertex(new Vec(x1, yTop, zTop), n, u1, vTop);
        var tl = new CompiledMesh.Vertex(new Vec(x0, yTop, zTop), n, u0, vTop);

        int fid = faceIdBox[0]++;
        out.add(new CompiledMesh.Tri(fid, bl, br, tr, materialId, argb, translucent));
        out.add(new CompiledMesh.Tri(fid, bl, tr, tl, materialId, argb, translucent));

        if (doubleSided) {
            Vec bn = new Vec(-n.x(), -n.y(), -n.z());
            var bbl = new CompiledMesh.Vertex(bl.pos(), bn, u0, vBot);
            var bbr = new CompiledMesh.Vertex(br.pos(), bn, u1, vBot);
            var btr = new CompiledMesh.Vertex(tr.pos(), bn, u1, vTop);
            var btl = new CompiledMesh.Vertex(tl.pos(), bn, u0, vTop);
            int bfid = faceIdBox[0]++;
            out.add(new CompiledMesh.Tri(bfid, bbl, btr, bbr, materialId, argb, translucent));
            out.add(new CompiledMesh.Tri(bfid, bbl, btl, btr, materialId, argb, translucent));
        }
    }

    private static void emitOrientedTri(
            List<CompiledMesh.Tri> out,
            int[] faceIdBox,
            Vec a, Vec b, Vec c,
            String materialId,
            int argb,
            boolean translucent,
            boolean doubleSided
    ) {
        Vec raw = b.minus(a).cross(c.minus(a));
        double len2 = raw.dot(raw);
        if (!(len2 > 1e-18 && Double.isFinite(len2))) return;
        Vec pB = b;
        Vec pC = c;
        if (raw.z() < 0.0) {
            // Orient winding toward outward +Z so arrowheads/polygons are never backface-culled.
            pB = c;
            pC = b;
            raw = new Vec(-raw.x(), -raw.y(), -raw.z());
        }
        double inv = 1.0 / Math.sqrt(len2);
        Vec n = new Vec(raw.x() * inv, raw.y() * inv, raw.z() * inv);
        int fid = faceIdBox[0]++;
        out.add(new CompiledMesh.Tri(fid,
                new CompiledMesh.Vertex(a, n, 0.5, 0.5),
                new CompiledMesh.Vertex(pB, n, 0.5, 0.5),
                new CompiledMesh.Vertex(pC, n, 0.5, 0.5),
                materialId, argb, translucent));
        if (doubleSided) {
            Vec bn = new Vec(-n.x(), -n.y(), -n.z());
            int bfid = faceIdBox[0]++;
            out.add(new CompiledMesh.Tri(bfid,
                    new CompiledMesh.Vertex(a, bn, 0.5, 0.5),
                    new CompiledMesh.Vertex(pC, bn, 0.5, 0.5),
                    new CompiledMesh.Vertex(pB, bn, 0.5, 0.5),
                    materialId, argb, translucent));
        }
    }

    private static Vec surfacePoint(VectorSurfaceSpec spec, double px, double py, double zBias) {
        double hw = spec.widthMeters() * 0.5;
        double hh = spec.heightMeters() * 0.5;
        double x = -hw + (px / spec.pixelWidth()) * spec.widthMeters();
        double vFrac = py / spec.pixelHeight();
        double y = hh - vFrac * spec.heightMeters();
        double z = sampleDepth(spec.verticalDepthProfile(), vFrac) + zBias;
        return new Vec(x, y, z);
    }

    private static Vec stripNormal(double dyTopMinusBot, double dzTopMinusBot) {
        // Outward normal of vertical strip (x in [x0..x1], y descending by dy, z changing by dz):
        // cross((+dx, 0, 0), (0, +dy, +dz)) = (0, -dx*dz, +dx*dy) -> normalize(0, -dz, dy).
        double ny = -dzTopMinusBot;
        double nz = dyTopMinusBot;
        double len2 = ny * ny + nz * nz;
        if (len2 > 1e-18 && Double.isFinite(len2)) {
            double inv = 1.0 / Math.sqrt(len2);
            return new Vec(0.0, ny * inv, nz * inv);
        }
        return new Vec(0.0, 0.0, 1.0);
    }

    static double sampleDepth(List<VectorSurfaceSpec.DepthSample> profile, double vFrac) {
        if (profile == null || profile.isEmpty()) return 0.0;
        var first = profile.get(0);
        if (vFrac <= first.vFrac()) return first.localDepthZ();
        int lastIdx = profile.size() - 1;
        var last = profile.get(lastIdx);
        if (vFrac >= last.vFrac()) return last.localDepthZ();
        for (int i = 1; i <= lastIdx; i++) {
            var b = profile.get(i);
            if (vFrac <= b.vFrac()) {
                var a = profile.get(i - 1);
                double span = b.vFrac() - a.vFrac();
                if (span <= 1e-12) return b.localDepthZ();
                double t = (vFrac - a.vFrac()) / span;
                return a.localDepthZ() + (b.localDepthZ() - a.localDepthZ()) * t;
            }
        }
        return last.localDepthZ();
    }

    // =========================================================================
    // 2D Software Rasterization (Pooled Canvas + Graphics2D.setClip + LRU Fonts)
    // =========================================================================

    /**
     * Rasterizes {@code spec} into a tight top-down RGBA byte array ({@code pixelWidth * pixelHeight * 4}).
     * Reuses pooled per-thread {@link BufferedImage} and shape scratch buffers to avoid per-frame GC spikes.
     */
    public static byte[] rasterizeRgba(VectorSurfaceSpec spec) {
        Objects.requireNonNull(spec, "spec");
        byte[] rgba = new byte[spec.pixelWidth() * spec.pixelHeight() * 4];
        rasterizeRgbaInto(spec, rgba);
        return rgba;
    }

    // Only used after geometry, engine and font reset checks. Pose/revision changes alone
    // do not affect the pixels of a dynamic surface.
    static boolean sameRaster(VectorSurfaceSpec a, VectorSurfaceSpec b) {
        return a != null && a.pixelWidth() == b.pixelWidth() && a.pixelHeight() == b.pixelHeight()
                && a.opaque() == b.opaque() && a.backgroundArgb() == b.backgroundArgb()
                && a.textRuns().equals(b.textRuns()) && a.images().equals(b.images())
                && a.quads().equals(b.quads()) && a.rects().equals(b.rects()) && a.lines().equals(b.lines());
    }

    private static void rasterizeRgbaInto(VectorSurfaceSpec spec, byte[] dst) {
        int w = spec.pixelWidth();
        int h = spec.pixelHeight();
        RasterScratch scratch = RASTER_SCRATCH.get();
        BufferedImage canvas = scratch.acquireCanvas(w, h);
        int[] argbPixels = ((DataBufferInt) canvas.getRaster().getDataBuffer()).getData();

        int bg = spec.opaque() ? (spec.backgroundArgb() | 0xFF000000) : spec.backgroundArgb();
        Arrays.fill(argbPixels, bg);

        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

            // 1. Filled 4-vertex quads (DMI plot areas, speedometer rings/ticks/needle/hub, station arrows)
            List<VectorSurfaceSpec.QuadPrim> quads = spec.quads();
            boolean layered = scratch.dial.begin(spec, bg);
            for (int i = 0, sz = quads.size(); i < sz; i++) {
                VectorSurfaceSpec.QuadPrim q = quads.get(i);
                if (layered && !scratch.dial.intersects(q)) continue;
                if (((q.argbColor() >>> 24) & 0xFF) == 0) continue;
                g.setColor(new Color(q.argbColor(), true));
                Path2D.Float path = scratch.path;
                path.reset();
                path.moveTo(q.x1(), q.y1());
                path.lineTo(q.x2(), q.y2());
                path.lineTo(q.x3(), q.y3());
                path.lineTo(q.x4(), q.y4());
                path.closePath();
                g.fill(path);
            }

            if (layered) scratch.dial.finish(quads, argbPixels);

            // 2. Rectangles (filled / stroked)
            List<VectorSurfaceSpec.RectPrim> rects = spec.rects();
            for (int i = 0, sz = rects.size(); i < sz; i++) {
                VectorSurfaceSpec.RectPrim r = rects.get(i);
                if (r.width() <= 0f || r.height() <= 0f) continue;
                if (((r.argbColor() >>> 24) & 0xFF) == 0) continue;
                g.setColor(new Color(r.argbColor(), true));
                scratch.rect.setRect(r.x(), r.y(), r.width(), r.height());
                if (r.filled()) {
                    g.fill(scratch.rect);
                } else if (r.strokeWidth() > 0f) {
                    g.setStroke(cachedStroke(r.strokeWidth()));
                    g.draw(scratch.rect);
                }
            }

            // 3. Lines
            List<VectorSurfaceSpec.LinePrim> lines = spec.lines();
            for (int i = 0, sz = lines.size(); i < sz; i++) {
                VectorSurfaceSpec.LinePrim l = lines.get(i);
                if (l.strokeWidth() <= 0f) continue;
                if (((l.argbColor() >>> 24) & 0xFF) == 0) continue;
                g.setColor(new Color(l.argbColor(), true));
                g.setStroke(cachedStroke(l.strokeWidth()));
                scratch.line.setLine(l.x1(), l.y1(), l.x2(), l.y2());
                g.draw(scratch.line);
            }

            // 4. Images (cropped & optionally tinted PNG textures)
            List<VectorSurfaceSpec.ImagePrim> images = spec.images();
            for (int i = 0, sz = images.size(); i < sz; i++) {
                drawImagePrim(g, images.get(i));
            }

            // 5. Text runs (with per-run Graphics2D.setClip, SignFontProfiles, tightInkBounds, shrinkUniform)
            List<VectorSurfaceSpec.TextRun> runs = spec.textRuns();
            FontRenderContext frc = SignTextRasterizer.renderContext();
            for (int i = 0, sz = runs.size(); i < sz; i++) {
                drawTextRun(g, scratch, frc, runs.get(i));
            }
        } finally {
            g.dispose();
        }

        int pixelCount = w * h;
        if (spec.opaque()) {
            for (int i = 0, o = 0; i < pixelCount; i++, o += 4) {
                int p = argbPixels[i];
                dst[o]     = (byte) ((p >>> 16) & 0xFF);
                dst[o + 1] = (byte) ((p >>> 8) & 0xFF);
                dst[o + 2] = (byte) (p & 0xFF);
                dst[o + 3] = (byte) 0xFF;
            }
        } else {
            for (int i = 0, o = 0; i < pixelCount; i++, o += 4) {
                int p = argbPixels[i];
                dst[o]     = (byte) ((p >>> 16) & 0xFF);
                dst[o + 1] = (byte) ((p >>> 8) & 0xFF);
                dst[o + 2] = (byte) (p & 0xFF);
                dst[o + 3] = (byte) ((p >>> 24) & 0xFF);
            }
        }
    }

    private static void drawImagePrim(Graphics2D g, VectorSurfaceSpec.ImagePrim im) {
        if (im.width() <= 0f || im.height() <= 0f) return;
        if (((im.argbTint() >>> 24) & 0xFF) == 0) return;
        ResourceLocation loc = ResourceLocation.tryParse(im.resourceId());
        if (loc == null) return;
        BufferedImage src = loadResourceImage(loc);
        if (src == null) return;

        int sw = src.getWidth();
        int sh = src.getHeight();
        int sx0 = Math.max(0, Math.min(sw, Math.round(im.srcU0() * sw)));
        int sy0 = Math.max(0, Math.min(sh, Math.round(im.srcV0() * sh)));
        int sx1 = Math.max(0, Math.min(sw, Math.round(im.srcU1() * sw)));
        int sy1 = Math.max(0, Math.min(sh, Math.round(im.srcV1() * sh)));
        int cropW = Math.abs(sx1 - sx0);
        int cropH = Math.abs(sy1 - sy0);
        if (cropW == 0 || cropH == 0) return;

        int dx0 = Math.round(im.x());
        int dy0 = Math.round(im.y());
        int dx1 = Math.round(im.x() + im.width());
        int dy1 = Math.round(im.y() + im.height());
        if (dx1 <= dx0 || dy1 <= dy0) return;

        Object prevInterp = g.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
        boolean pixelArt = cropW <= 64 && cropH <= 64;
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                pixelArt ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
                        : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        try {
            if (im.argbTint() != 0xFFFFFFFF) {
                BufferedImage tinted = getOrCreateTintedCrop(loc, src, sx0, sy0, sx1, sy1, im.argbTint());
                g.drawImage(tinted, dx0, dy0, dx1, dy1, 0, 0, tinted.getWidth(), tinted.getHeight(), null);
            } else {
                g.drawImage(src, dx0, dy0, dx1, dy1, sx0, sy0, sx1, sy1, null);
            }
        } finally {
            if (prevInterp != null) {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, prevInterp);
            }
        }
    }

    private static void drawTextRun(Graphics2D g, RasterScratch scratch,
                                    FontRenderContext frc, VectorSurfaceSpec.TextRun run) {
        if (((run.argbColor() >>> 24) & 0xFF) == 0) return;
        String text = SignTextMetrics.normalize(run.text());
        if (text.isBlank()) return;

        Shape prevClip = null;
        boolean clipped = run.hasClipRect();
        if (clipped) {
            prevClip = g.getClip();
            VectorSurfaceSpec.ClipRect cr = run.clipRect();
            scratch.clip.setRect(cr.x(), cr.y(), cr.width(), cr.height());
            g.setClip(scratch.clip);
        }

        AffineTransform prevTransform = g.getTransform();
        try {
            int requestedStyle = (run.bold() ? Font.BOLD : 0) | (run.italic() ? Font.ITALIC : 0);
            SignFontProfiles.ResolvedFace face = SignFontProfiles.resolveFace(
                    ResourceLocation.tryParse(run.fontId()), text, requestedStyle);
            Font baseFont = face.font();
            float profileTrackingEm = face.trackingEm();
            float profileWidthScale = face.widthScale();
            int effectiveStyle = face.style();

            float extraTrackingEm = safeExtraTrackingEm(run);
            float totalTracking = profileTrackingEm + extraTrackingEm;
            if (!Float.isFinite(totalTracking)) totalTracking = profileTrackingEm;
            Font shapedFont = SignTextRasterizer.deriveFont(baseFont, effectiveStyle, 72f, totalTracking);
            TextLayout layout = new TextLayout(text, shapedFont, frc);
            g.setColor(new Color(run.argbColor(), true));

            if (run.tightInkBounds()) {
                Rectangle2D bounds = layout.getBounds();
                if (bounds.isEmpty()) return;
                double inkW = bounds.getWidth() * profileWidthScale;
                double inkH = bounds.getHeight();
                if (inkW <= 1e-6 || inkH <= 1e-6) return;

                double scaleY = run.pixelHeight() / inkH;
                double scaleX = scaleY * run.widthScale();
                double renderedW = inkW * scaleX;
                if (run.maxWidthPx() > 0f && renderedW > run.maxWidthPx()) {
                    double fit = run.maxWidthPx() / renderedW;
                    scaleX *= fit;
                    if (run.shrinkUniform()) {
                        scaleY *= fit;
                    }
                    renderedW = inkW * scaleX;
                }
                double drawX = switch (run.align()) {
                    case LEFT -> run.x();
                    case CENTER -> run.x() - renderedW * 0.5;
                    case RIGHT -> run.x() - renderedW;
                };
                g.translate(drawX, run.y());
                g.scale(profileWidthScale * scaleX, scaleY);
                g.translate(-bounds.getX(), -bounds.getY());
                layout.draw(g, 0f, 0f);
            } else {
                // UI / baseline-aligned text (e.g., CTCS-2 DMI 800x600 LCD):
                // Match Minecraft 8px cap / 9px line-height ratio (1.125 * pixelHeight).
                double refScale = (run.pixelHeight() * 1.125) / 72.0;
                double scaleY = refScale;
                double scaleX = refScale * run.widthScale();
                double rawW = Math.max(layout.getAdvance(), layout.getBounds().getWidth()) * profileWidthScale;
                double renderedW = rawW * scaleX;
                if (run.maxWidthPx() > 0f && renderedW > run.maxWidthPx()) {
                    double fit = run.maxWidthPx() / renderedW;
                    scaleX *= fit;
                    if (run.shrinkUniform()) {
                        scaleY *= fit;
                    }
                    renderedW = rawW * scaleX;
                }
                double drawX = switch (run.align()) {
                    case LEFT -> run.x();
                    case CENTER -> run.x() - renderedW * 0.5;
                    case RIGHT -> run.x() - renderedW;
                };
                double baselineY = run.y() + layout.getAscent() * scaleY;
                g.translate(drawX, baselineY);
                g.scale(profileWidthScale * scaleX, scaleY);
                layout.draw(g, 0f, 0f);
            }
        } finally {
            g.setTransform(prevTransform);
            if (clipped) {
                g.setClip(prevClip);
            }
        }
    }

    private static BasicStroke cachedStroke(float width) {
        float norm = Math.max(0.25f, width);
        int key = Float.floatToIntBits(norm);
        synchronized (STROKE_CACHE) {
            BasicStroke cached = STROKE_CACHE.get(key);
            if (cached != null) return cached;
            BasicStroke created = new BasicStroke(norm, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER);
            STROKE_CACHE.put(key, created);
            return created;
        }
    }

    private static BufferedImage loadResourceImage(ResourceLocation loc) {
        synchronized (RESOURCE_IMAGE_CACHE) {
            BufferedImage cached = RESOURCE_IMAGE_CACHE.get(loc);
            if (cached != null) {
                return cached == MISSING_IMAGE ? null : cached;
            }
        }
        Minecraft mc = Minecraft.getInstance();
        BufferedImage loaded = mc == null ? null : readResourceImage(mc.getResourceManager(), loc, false);
        synchronized (RESOURCE_IMAGE_CACHE) {
            RESOURCE_IMAGE_CACHE.put(loc, loaded != null ? loaded : MISSING_IMAGE);
        }
        return loaded;
    }

    /** Decode small shared backgrounds on a reload worker, without accessing Minecraft or GL. */
    public static Map<ResourceLocation, BufferedImage> prepareImages(ResourceManager manager, String... locations) {
        Map<ResourceLocation, BufferedImage> images = new LinkedHashMap<>();
        for (String location : locations) {
            ResourceLocation id = ResourceLocation.parse(location);
            BufferedImage image = readResourceImage(manager, id, true);
            if (image != null) images.put(id, image);
        }
        return images;
    }

    public static void installImages(Map<ResourceLocation, BufferedImage> images) {
        synchronized (RESOURCE_IMAGE_CACHE) {
            RESOURCE_IMAGE_CACHE.putAll(images);
        }
    }

    private static BufferedImage readResourceImage(ResourceManager manager, ResourceLocation loc, boolean preload) {
        if (manager == null) return null;
        try {
            var resource = manager.getResource(loc);
            if (resource.isEmpty()) return null;
            try (InputStream in = resource.get().open(); var stream = new MemoryCacheImageInputStream(in)) {
                var readers = ImageIO.getImageReaders(stream);
                if (!readers.hasNext()) return null;
                var reader = readers.next();
                BufferedImage raw;
                try {
                    reader.setInput(stream, true, true);
                    // Large resource-pack replacements remain lazy.
                    if (preload && (long) reader.getWidth(0) * reader.getHeight(0) > 65536) return null;
                    raw = reader.read(0);
                } finally {
                    reader.dispose();
                }
                if (raw.getType() == BufferedImage.TYPE_INT_ARGB) return raw;
                BufferedImage converted = new BufferedImage(raw.getWidth(), raw.getHeight(), BufferedImage.TYPE_INT_ARGB);
                Graphics2D cg = converted.createGraphics();
                try {
                    cg.drawImage(raw, 0, 0, null);
                } finally {
                    cg.dispose();
                }
                return converted;
            }
        } catch (Exception ex) {
            LOGGER.warn("Failed to load VectorSurface ImagePrim {}", loc, ex);
            return null;
        }
    }

    private static BufferedImage getOrCreateTintedCrop(ResourceLocation loc, BufferedImage src,
                                                       int sx0, int sy0, int sx1, int sy1, int argbTint) {
        TintKey key = new TintKey(loc, sx0, sy0, sx1, sy1, argbTint);
        synchronized (TINTED_IMAGE_CACHE) {
            BufferedImage cached = TINTED_IMAGE_CACHE.get(key);
            if (cached != null) return cached;
        }
        int xStep = sx1 >= sx0 ? 1 : -1;
        int yStep = sy1 >= sy0 ? 1 : -1;
        int w = Math.abs(sx1 - sx0);
        int h = Math.abs(sy1 - sy0);
        int startX = xStep > 0 ? sx0 : sx0 - 1;
        int startY = yStep > 0 ? sy0 : sy0 - 1;

        int ta = (argbTint >>> 24) & 0xFF;
        int tr = (argbTint >>> 16) & 0xFF;
        int tg = (argbTint >>> 8) & 0xFF;
        int tb = argbTint & 0xFF;

        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        int[] dst = ((DataBufferInt) out.getRaster().getDataBuffer()).getData();
        int[] srcData = (src.getType() == BufferedImage.TYPE_INT_ARGB
                && src.getRaster().getDataBuffer() instanceof DataBufferInt dbi)
                ? dbi.getData() : null;
        int srcW = src.getWidth();

        int o = 0;
        for (int dy = 0; dy < h; dy++) {
            int sy = startY + dy * yStep;
            int rowOff = sy * srcW;
            for (int dx = 0; dx < w; dx++) {
                int sx = startX + dx * xStep;
                int p = srcData != null ? srcData[rowOff + sx] : src.getRGB(sx, sy);
                int a = (((p >>> 24) & 0xFF) * ta + 127) / 255;
                int r = (((p >>> 16) & 0xFF) * tr + 127) / 255;
                int gr = (((p >>> 8) & 0xFF) * tg + 127) / 255;
                int b = ((p & 0xFF) * tb + 127) / 255;
                dst[o++] = (a << 24) | (r << 16) | (gr << 8) | b;
            }
        }
        synchronized (TINTED_IMAGE_CACHE) {
            BufferedImage existing = TINTED_IMAGE_CACHE.putIfAbsent(key, out);
            return existing != null ? existing : out;
        }
    }

    private static String buildSafeKey(String surfaceId) {
        StringBuilder sb = new StringBuilder(surfaceId.length() + 18);
        int limit = Math.min(surfaceId.length(), 48);
        for (int i = 0; i < limit; i++) {
            char c = surfaceId.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '.' || c == '-') {
                sb.append(c);
            } else if (c >= 'A' && c <= 'Z') {
                sb.append((char) (c + 32));
            } else {
                sb.append('_');
            }
        }
        sb.append('_').append(Long.toHexString(fnv1a64(surfaceId)));
        return sb.toString();
    }

    private static long fnv1a64(String s) {
        long h = 0xcbf29ce484222325L;
        if (s != null) {
            for (int i = 0; i < s.length(); i++) {
                h ^= s.charAt(i);
                h *= 0x100000001b3L;
            }
        }
        return h;
    }
}
