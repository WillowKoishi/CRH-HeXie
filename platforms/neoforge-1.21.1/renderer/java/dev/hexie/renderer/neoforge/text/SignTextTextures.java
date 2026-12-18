package dev.hexie.renderer.neoforge.text;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.hexie.renderer.neoforge.TextureUploadState;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.awt.image.SinglePixelPackedSampleModel;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL44C;

/**
 * Sign lettering shared by world blocks and carriages. Small labels occupy aligned cells
 * on atlas pages. Large labels own a texture and can be evicted individually.
 */
public final class SignTextTextures {
    public static final int ATLAS_SIZE = 2048;
    private static final int ATLAS_MIP_LEVELS = 4;
    private static final int ATLAS_ALIGN = 1 << ATLAS_MIP_LEVELS; // 16px alignment guarantees zero mip-bleed
    private static final int MAX_ATLAS_ENTRY_W = 1024;
    private static final int MAX_ATLAS_ENTRY_H = 512;
    private static final int MAX_ATLAS_PAGES = 4;
    private static final long BUDGET = 32L * 1024 * 1024;

    private static final Map<ResourceLocation, Integer> RETAINED = new ConcurrentHashMap<>();
    private static final List<AtlasPage> ATLAS_PAGES = new ArrayList<>();
    private static final LinkedHashMap<Key, Entry> CACHE = new LinkedHashMap<>(32, .75f, true);
    private static long atlasSerial;
    private static long serial, bytes;
    private static float cachedMaxAniso = -1f;

    /**
     * DynamicTexture subclass that preserves trilinear mip filtering even when vanilla/Iris
     * entity translucent passes attempt to bind {@code (blur=false, mipmap=false)}.
     */
    private static final class MippedSignTexture extends DynamicTexture {
        private boolean mipped;

        MippedSignTexture(int width, int height, boolean useCalloc, boolean mipped) {
            super(width, height, useCalloc);
            this.mipped = mipped;
        }

        MippedSignTexture(NativeImage pixels, boolean mipped) {
            super(pixels);
            this.mipped = mipped;
        }

        void markMipped(boolean mipped) {
            this.mipped = mipped;
        }

        @Override
        public void setFilter(boolean blur, boolean mipmap) {
            super.setFilter(true, this.mipped);
        }
    }

    public static void retain(ResourceLocation texture) {
        if (texture != null) {
            RETAINED.merge(texture, 1, Integer::sum);
        }
    }

    public static void release(ResourceLocation texture) {
        if (texture != null) {
            RETAINED.computeIfPresent(texture, (key, count) -> count > 1 ? count - 1 : null);
        }
    }

    private static final class AtlasPage {
        final ResourceLocation texture;
        final MippedSignTexture dynamic;
        int cursorX;
        int cursorY;
        int shelfHeight;

        AtlasPage(TextureManager manager, long id) {
            this.texture = ResourceLocation.fromNamespaceAndPath("hexie", "dynamic/sign_text_atlas/" + id);
            try (var ignored = new TextureUploadState()) {
                this.dynamic = new MippedSignTexture(1, 1, false, true);
                try {
                    TextureUtil.prepareImage(dynamic.getId(), ATLAS_MIP_LEVELS, ATLAS_SIZE, ATLAS_SIZE);
                    if (GL.getCapabilities().OpenGL44) {
                        for (int lvl = 0; lvl <= ATLAS_MIP_LEVELS; lvl++) {
                            GL44C.glClearTexImage(dynamic.getId(), lvl,
                                    GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                        }
                    }
                    GlStateManager._bindTexture(dynamic.getId());
                    dynamic.setFilter(true, true);
                    configureMippedSampling(ATLAS_MIP_LEVELS);
                    manager.register(texture, dynamic);
                } catch (RuntimeException | Error failure) {
                    dynamic.close();
                    throw failure;
                }
            }
        }

        boolean allocate(int cellW, int cellH, int[] outXY) {
            boolean newRow = cursorX + cellW > ATLAS_SIZE;
            int y = newRow ? cursorY + shelfHeight : cursorY;
            // A rejected large label must not consume the rest of a usable shelf.
            if (y + cellH > ATLAS_SIZE) return false;
            if (newRow) {
                cursorX = 0;
                cursorY = y;
                shelfHeight = 0;
            }
            outXY[0] = cursorX;
            outXY[1] = cursorY;
            cursorX += cellW;
            if (cellH > shelfHeight) shelfHeight = cellH;
            return true;
        }
    }

    private record Key(ResourceLocation profile, String text, int trackingBits) {
        static Key of(ResourceLocation profile, String text, float tracking) {
            float norm = tracking == 0.0f ? 0.0f : tracking;
            return new Key(profile, text, Float.floatToIntBits(norm));
        }
    }

    public static final class Entry {
        public final ResourceLocation texture;
        public final int width, height, inkWidth, inkHeight;
        public final float firstDigitCenter, lastDigitCenter;
        public final float u0, v0, u1, v1;
        final AtlasPage page;
        private final MippedSignTexture dynamic;
        private long mipBytes;

        Entry(AtlasPage page, int slotX, int slotY, int width, int height, int inkWidth, int inkHeight,
              float firstDigitCenter, float lastDigitCenter) {
            this.page = page;
            this.texture = page.texture;
            this.dynamic = null;
            this.width = width;
            this.height = height;
            this.inkWidth = inkWidth;
            this.inkHeight = inkHeight;
            this.firstDigitCenter = firstDigitCenter;
            this.lastDigitCenter = lastDigitCenter;
            this.u0 = (float) slotX / ATLAS_SIZE;
            this.v0 = (float) slotY / ATLAS_SIZE;
            this.u1 = (float) (slotX + width) / ATLAS_SIZE;
            this.v1 = (float) (slotY + height) / ATLAS_SIZE;
        }

        Entry(ResourceLocation texture, MippedSignTexture dynamic, int width, int height,
              int inkWidth, int inkHeight, float firstDigitCenter, float lastDigitCenter) {
            this.page = null;
            this.texture = texture;
            this.dynamic = dynamic;
            this.width = width;
            this.height = height;
            this.inkWidth = inkWidth;
            this.inkHeight = inkHeight;
            this.firstDigitCenter = firstDigitCenter;
            this.lastDigitCenter = lastDigitCenter;
            this.u0 = 0f;
            this.v0 = 0f;
            this.u1 = 1f;
            this.v1 = 1f;
        }

        public ResourceLocation texture() { return texture; }
        public int width() { return width; }
        public int height() { return height; }
        public int inkWidth() { return inkWidth; }
        public int inkHeight() { return inkHeight; }
        public float firstDigitCenter() { return firstDigitCenter; }
        public float lastDigitCenter() { return lastDigitCenter; }
        public float u0() { return u0; }
        public float v0() { return v0; }
        public float u1() { return u1; }
        public float v1() { return v1; }
        public boolean isAtlased() { return page != null; }

        long bytes() {
            return page != null ? 0L : (long) width * height * 4 + mipBytes;
        }

        private void prepareMipmaps() {
            int levels = Math.min(ATLAS_MIP_LEVELS,
                    31 - Integer.numberOfLeadingZeros(Math.max(1, Math.min(width, height))));
            if (levels > 0) TextureUtil.prepareImage(dynamic.getId(), levels, width, height);
            GlStateManager._bindTexture(dynamic.getId());
            if (levels > 0) mipBytes = uploadLevels(dynamic.getPixels(), levels, 0, 0);
            dynamic.markMipped(levels > 0);
            dynamic.setFilter(true, levels > 0);
            configureMippedSampling(levels);
        }
    }

    /** The caller owns the base image. Average unmodified coverage before boosting each mip. */
    private static long uploadLevels(NativeImage base, int levels, int x, int y) {
        NativeImage[] images = new NativeImage[levels + 1];
        images[0] = base;
        long extraBytes = 0;
        try {
            for (int i = 1; i <= levels; i++) {
                images[i] = new NativeImage(base.getWidth() >> i, base.getHeight() >> i, false);
                writeCoverageMip(images[i - 1], images[i]);
                extraBytes += (long) images[i].getWidth() * images[i].getHeight() * 4;
            }
            for (int i = 0; i <= levels; i++) {
                NativeImage image = images[i];
                if (i > 0) strengthenCoverage(image);
                image.upload(i, x >> i, y >> i, 0, 0, image.getWidth(), image.getHeight(),
                        true, true, true, false);
            }
            return extraBytes;
        } finally {
            for (int i = 1; i <= levels; i++) {
                if (images[i] != null) images[i].close();
            }
        }
    }

    private static void configureMippedSampling(int mipLevels) {
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_BASE_LEVEL, 0);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, mipLevels);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LOD, mipLevels);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER,
                mipLevels > 0 ? GL11C.GL_LINEAR_MIPMAP_LINEAR : GL11C.GL_LINEAR);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
        applyAnisotropy();
    }

    private static void applyAnisotropy() {
        if (GL.getCapabilities().GL_EXT_texture_filter_anisotropic) {
            if (cachedMaxAniso < 0f) {
                cachedMaxAniso = Math.min(8f, Math.max(1f, GL11C.glGetFloat(0x84FF)));
            }
            GL11C.glTexParameterf(GL11C.GL_TEXTURE_2D, 0x84FE, cachedMaxAniso);
        }
    }

    // The boost applies after downsampling. Only 256 source values can occur.
    private static final int[] BOOSTED_WHITE = coverageColors();

    private static int[] coverageColors() {
        int[] colors = new int[256];
        for (int alpha = 0; alpha < colors.length; alpha++) {
            int adjusted = (int) Math.round(255 * Math.pow(alpha / 255.0, .8));
            colors[alpha] = (adjusted << 24) | 0x00ffffff;
        }
        return colors;
    }

    private static void strengthenCoverage(NativeImage image) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int alpha = image.getPixelRGBA(x, y) >>> 24;
                image.setPixelRGBA(x, y, BOOSTED_WHITE[alpha]);
            }
        }
    }

    /** Area-average coverage without the block-texture mip generator's alpha-cutout threshold. */
    private static void writeCoverageMip(NativeImage source, NativeImage target) {
        // Aligned atlas cells have four equal contributions. Standalone labels with
        // odd dimensions still need the fractional edge weights below.
        int width = target.getWidth(), height = target.getHeight();
        if (source.getWidth() == width * 2 && source.getHeight() == height * 2) {
            for (int y = 0; y < height; y++) {
                int sy = y * 2;
                for (int x = 0; x < width; x++) {
                    int sx = x * 2;
                    int sum = (source.getPixelRGBA(sx, sy) >>> 24)
                            + (source.getPixelRGBA(sx + 1, sy) >>> 24)
                            + (source.getPixelRGBA(sx, sy + 1) >>> 24)
                            + (source.getPixelRGBA(sx + 1, sy + 1) >>> 24);
                    int alpha = (sum + 2) >>> 2;
                    target.setPixelRGBA(x, y, (alpha << 24) | 0x00ffffff);
                }
            }
            return;
        }
        double scaleX = (double) source.getWidth() / target.getWidth();
        double scaleY = (double) source.getHeight() / target.getHeight();
        for (int y = 0; y < target.getHeight(); y++) {
            double top = y * scaleY, bottom = (y + 1) * scaleY;
            for (int x = 0; x < target.getWidth(); x++) {
                double left = x * scaleX, right = (x + 1) * scaleX, coverage = 0;
                for (int sy = (int) top; sy < Math.min(source.getHeight(), (int) Math.ceil(bottom)); sy++) {
                    double weightY = Math.min(bottom, sy + 1) - Math.max(top, sy);
                    for (int sx = (int) left; sx < Math.min(source.getWidth(), (int) Math.ceil(right)); sx++) {
                        double weightX = Math.min(right, sx + 1) - Math.max(left, sx);
                        coverage += (source.getPixelRGBA(sx, sy) >>> 24) * weightX * weightY;
                    }
                }
                int alpha = (int) Math.round(coverage / (scaleX * scaleY));
                target.setPixelRGBA(x, y, (alpha << 24) | 0x00ffffff);
            }
        }
    }

    private static void copyBufferedArgbToNative(BufferedImage src, NativeImage dst) {
        int w = src.getWidth(), h = src.getHeight();
        var raster = src.getRaster();
        int[] pixels = src.getType() == BufferedImage.TYPE_INT_ARGB
                && raster.getDataBuffer() instanceof DataBufferInt data && data.getOffset() == 0
                && raster.getSampleModelTranslateX() == 0 && raster.getSampleModelTranslateY() == 0
                && raster.getSampleModel() instanceof SinglePixelPackedSampleModel sample && sample.getScanlineStride() == w
                ? data.getData() : src.getRGB(0, 0, w, h, null, 0, w);
        int index = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int argb = pixels[index++];
                dst.setPixelRGBA(x, y, (argb & 0xFF00FF00) | ((argb >>> 16) & 255) | ((argb & 255) << 16));
            }
        }
    }

    private static Entry packIntoAtlas(TextureManager manager, SignTextRasterizer.Raster raster) {
        BufferedImage image = raster.image();
        int w = image.getWidth(), h = image.getHeight();
        int cellW = ((w + ATLAS_ALIGN - 1) & ~(ATLAS_ALIGN - 1)) + ATLAS_ALIGN;
        int cellH = ((h + ATLAS_ALIGN - 1) & ~(ATLAS_ALIGN - 1)) + ATLAS_ALIGN;
        if (cellW > ATLAS_SIZE || cellH > ATLAS_SIZE) return null;

        int[] xy = new int[2];
        AtlasPage page = null;
        for (int i = ATLAS_PAGES.size() - 1; i >= 0; i--) {
            AtlasPage candidate = ATLAS_PAGES.get(i);
            if (candidate.allocate(cellW, cellH, xy)) {
                page = candidate;
                break;
            }
        }
        if (page == null) {
            page = new AtlasPage(manager, atlasSerial++);
            ATLAS_PAGES.add(page);
            if (!page.allocate(cellW, cellH, xy)) return null;
        }

        // Transparent padding leaves a full texel of gutter even at the last mip.
        try (NativeImage cell = new NativeImage(cellW, cellH, true)) {
            copyBufferedArgbToNative(image, cell);
            try (var ignored = new TextureUploadState()) {
                GlStateManager._bindTexture(page.dynamic.getId());
                uploadLevels(cell, ATLAS_MIP_LEVELS, xy[0], xy[1]);
                configureMippedSampling(ATLAS_MIP_LEVELS);
            }
        }
        return new Entry(page, xy[0], xy[1], w, h, raster.inkWidth(), raster.inkHeight(),
                raster.firstDigitCenter(), raster.lastDigitCenter());
    }

    /** Lookup only. A hit also refreshes access order on the render thread. */
    public static Entry peekEntry(ResourceLocation profile, String text, float extraTracking) {
        if (profile == null || text == null || text.isEmpty() || !RenderSystem.isOnRenderThread()) return null;
        float safeExtra = Float.isFinite(extraTracking) ? extraTracking : 0.0f;
        return CACHE.get(Key.of(profile, text, safeExtra));
    }

    public static Entry entry(ResourceLocation profile, String text, SignFontProfiles.Loaded loaded) {
        return entry(profile, text, loaded, 0);
    }

    public static Entry entry(ResourceLocation profile, String text, SignFontProfiles.Loaded loaded, float extraTracking) {
        if (profile == null || text == null || text.isBlank() || loaded == null) return null;
        if (!RenderSystem.isOnRenderThread()) return null;
        float safeExtra = Float.isFinite(extraTracking) ? extraTracking : 0.0f;
        Key key = Key.of(profile, text, safeExtra);
        Entry entry = CACHE.get(key);
        if (entry != null) return entry;

        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return null;

        float totalTracking = loaded.profile().trackingEm() + safeExtra;
        if (!Float.isFinite(totalTracking)) totalTracking = loaded.profile().trackingEm();
        var raster = SignTextRasterizer.rasterize(
                loaded.font(), text, totalTracking, loaded.profile().widthScale());
        if (raster == null) return null;
        entry = upload(mc.getTextureManager(), raster);
        CACHE.put(key, entry);
        return entry;
    }

    private static Entry upload(TextureManager manager, SignTextRasterizer.Raster raster) {
        BufferedImage image = raster.image();
        if (image.getWidth() <= MAX_ATLAS_ENTRY_W && image.getHeight() <= MAX_ATLAS_ENTRY_H) {
            Entry packed = packIntoAtlas(manager, raster);
            if (packed != null) return packed;
        }
        return uploadStandalone(manager, raster);
    }

    private static Entry uploadStandalone(TextureManager manager, SignTextRasterizer.Raster raster) {
        BufferedImage image = raster.image();
        var texture = ResourceLocation.fromNamespaceAndPath("hexie", "dynamic/sign_text/" + serial++);
        NativeImage pixels = new NativeImage(image.getWidth(), image.getHeight(), false);
        MippedSignTexture dynamic = null;
        try (var ignored = new TextureUploadState()) {
            copyBufferedArgbToNative(image, pixels);
            dynamic = new MippedSignTexture(pixels, true);
            Entry entry = new Entry(texture, dynamic, image.getWidth(), image.getHeight(),
                    raster.inkWidth(), raster.inkHeight(), raster.firstDigitCenter(), raster.lastDigitCenter());
            entry.prepareMipmaps();
            manager.register(texture, dynamic);
            bytes += entry.bytes();
            return entry;
        } catch (RuntimeException | Error failure) {
            if (dynamic != null) dynamic.close();
            else pixels.close();
            throw failure;
        }
    }

    /** Only unreferenced standalone textures and whole unreferenced pages can be reclaimed. */
    public static void trim() {
        if (!RenderSystem.isOnRenderThread()) return;
        if (bytes <= BUDGET && ATLAS_PAGES.size() <= MAX_ATLAS_PAGES) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) trim(mc.getTextureManager());
    }

    private static void trim(TextureManager tm) {
        if (bytes > BUDGET) {
            var iterator = CACHE.entrySet().iterator();
            while (bytes > BUDGET && iterator.hasNext()) {
                Entry entry = iterator.next().getValue();
                if (entry.page != null) continue;
                if (RETAINED.containsKey(entry.texture)) continue;
                tm.release(entry.texture);
                if (entry.dynamic != null) entry.dynamic.close();
                bytes -= entry.bytes();
                iterator.remove();
            }
        }
        if (ATLAS_PAGES.size() > MAX_ATLAS_PAGES) {
            var pit = ATLAS_PAGES.iterator();
            while (ATLAS_PAGES.size() > MAX_ATLAS_PAGES && pit.hasNext()) {
                AtlasPage page = pit.next();
                if (RETAINED.containsKey(page.texture)) continue;
                tm.release(page.texture);
                page.dynamic.close();
                pit.remove();
                CACHE.values().removeIf(e -> e.page == page);
            }
        }
    }

    /** Release cached lettering on disconnect or sign-font resource reload. */
    public static void clear() {
        if (!RenderSystem.isOnRenderThread()) {
            SignTextMetrics.clearCache();
            RenderSystem.recordRenderCall(SignTextTextures::clear);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        TextureManager tm = mc != null ? mc.getTextureManager() : null;
        for (Entry entry : CACHE.values()) {
            if (entry.page == null) {
                if (tm != null) tm.release(entry.texture);
                if (entry.dynamic != null) entry.dynamic.close();
            }
        }
        for (AtlasPage page : ATLAS_PAGES) {
            if (tm != null) tm.release(page.texture);
            page.dynamic.close();
        }
        ATLAS_PAGES.clear();
        CACHE.clear();
        RETAINED.clear();
        bytes = 0;
        cachedMaxAniso = -1f;
        SignTextMetrics.clearCache();
    }

    public static int atlasPageCount() {
        return ATLAS_PAGES.size();
    }

    public static int cachedEntryCount() {
        return CACHE.size();
    }

    private SignTextTextures() {}
}
