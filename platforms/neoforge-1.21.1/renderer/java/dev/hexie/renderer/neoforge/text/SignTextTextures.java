package dev.hexie.renderer.neoforge.text;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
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
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL44C;

/**
 * Shared 2048x2048 4-mip bleed-guard texture atlas for static world/carriage sign lettering,
 * relocated verbatim from original HeXie {@code SignTextTextures} and stripped of legacy
 * render-type and bridge dependencies.
 *
 * <p>Lifecycle (Override #3 / Lock #2 &amp; #3):
 * <ul>
 *   <li>{@link #trim()} is strictly memory-budget-triggered only — NEVER called on chunk unload;</li>
 *   <li>{@link #clear()} releases all atlas pages and standalone textures ONLY on disconnect/logout or
 *       sign-font resource reload.</li>
 * </ul>
 */
public final class SignTextTextures {
    public static final int ATLAS_SIZE = 2048;
    private static final int ATLAS_MIP_LEVELS = 4;
    private static final int ATLAS_ALIGN = 1 << ATLAS_MIP_LEVELS; // 16px alignment guarantees zero mip-bleed
    private static final int MAX_ATLAS_ENTRY_W = 1024;
    private static final int MAX_ATLAS_ENTRY_H = 512;
    private static final int MAX_ATLAS_PAGES = 4;
    private static final long BUDGET = 32L * 1024 * 1024;
    private static final int MAX_CACHE_ENTRIES = 512;

    private static final Map<ResourceLocation, Integer> RETAINED = new ConcurrentHashMap<>();
    private static final List<AtlasPage> ATLAS_PAGES = new ArrayList<>();
    static final LinkedHashMap<Key, Entry> CACHE = new LinkedHashMap<>(32, .75f, true);
    private static long atlasSerial;
    static long serial, bytes;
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

        AtlasPage(long id) {
            this.texture = ResourceLocation.fromNamespaceAndPath("hexie", "dynamic/sign_text_atlas/" + id);
            int prevActiveTex = GlStateManager._getActiveTexture();
            RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
            int prevTex2d = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
            int prevPbo = GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING);
            int prevRowLen = GL11C.glGetInteger(GL11C.GL_UNPACK_ROW_LENGTH);
            int prevSkipPixels = GL11C.glGetInteger(GL11C.GL_UNPACK_SKIP_PIXELS);
            int prevSkipRows = GL11C.glGetInteger(GL11C.GL_UNPACK_SKIP_ROWS);
            int prevAlign = GL11C.glGetInteger(GL11C.GL_UNPACK_ALIGNMENT);
            try {
                if (prevPbo != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
                this.dynamic = new MippedSignTexture(1, 1, false, true);
                Minecraft.getInstance().getTextureManager().register(texture, dynamic);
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
            } finally {
                GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, prevRowLen);
                GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, prevSkipPixels);
                GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, prevSkipRows);
                GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, prevAlign);
                if (prevPbo != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, prevPbo);
                RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
                RenderSystem.bindTexture(prevTex2d);
                RenderSystem.activeTexture(prevActiveTex);
            }
        }

        boolean allocate(int cellW, int cellH, int[] outXY) {
            if (cursorX + cellW > ATLAS_SIZE) {
                cursorX = 0;
                cursorY += shelfHeight;
                shelfHeight = 0;
            }
            if (cursorY + cellH > ATLAS_SIZE) return false;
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

        void prepareMipmaps() {
            if (page != null || dynamic == null) return;
            int levels = Math.min(ATLAS_MIP_LEVELS,
                    31 - Integer.numberOfLeadingZeros(Math.max(1, Math.min(width, height))));
            if (levels <= 0) {
                int prevActiveTex = GlStateManager._getActiveTexture();
                RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
                int prevTex2d = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
                try {
                    GlStateManager._bindTexture(dynamic.getId());
                    dynamic.markMipped(false);
                    dynamic.setFilter(true, false);
                    configureMippedSampling(0);
                } finally {
                    RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
                    RenderSystem.bindTexture(prevTex2d);
                    RenderSystem.activeTexture(prevActiveTex);
                }
                return;
            }
            NativeImage[] images = new NativeImage[levels + 1];
            images[0] = dynamic.getPixels();
            if (images[0] == null) return;
            try {
                for (int level = 1; level <= levels; level++) {
                    images[level] = new NativeImage(width >> level, height >> level, false);
                    writeCoverageMip(images[level - 1], images[level]);
                }
                int prevActiveTex = GlStateManager._getActiveTexture();
                RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
                int prevTex2d = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
                int prevPbo = GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING);
                int prevRowLen = GL11C.glGetInteger(GL11C.GL_UNPACK_ROW_LENGTH);
                int prevSkipPixels = GL11C.glGetInteger(GL11C.GL_UNPACK_SKIP_PIXELS);
                int prevSkipRows = GL11C.glGetInteger(GL11C.GL_UNPACK_SKIP_ROWS);
                int prevAlign = GL11C.glGetInteger(GL11C.GL_UNPACK_ALIGNMENT);
                try {
                    if (prevPbo != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
                    // Reallocate this same texture with mip storage, then restore its unchanged base image.
                    TextureUtil.prepareImage(dynamic.getId(), levels, width, height);
                    GlStateManager._bindTexture(dynamic.getId());
                    for (int level = 0; level <= levels; level++) {
                        NativeImage image = images[level];
                        if (level > 0) strengthenCoverage(image);
                        image.upload(level, 0, 0, 0, 0, image.getWidth(), image.getHeight(),
                                true, true, true, false);
                    }
                    dynamic.markMipped(true);
                    dynamic.setFilter(true, true);
                    configureMippedSampling(levels);
                } finally {
                    GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, prevRowLen);
                    GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, prevSkipPixels);
                    GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, prevSkipRows);
                    GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, prevAlign);
                    if (prevPbo != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, prevPbo);
                    RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
                    RenderSystem.bindTexture(prevTex2d);
                    RenderSystem.activeTexture(prevActiveTex);
                }
                for (int level = 1; level <= levels; level++) {
                    mipBytes += (long) images[level].getWidth() * images[level].getHeight() * 4;
                }
                SignTextTextures.bytes += mipBytes;
            } finally {
                for (int level = 1; level <= levels; level++) {
                    if (images[level] != null) images[level].close();
                }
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

    private static void strengthenCoverage(NativeImage image) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int alpha = image.getPixelRGBA(x, y) >>> 24;
                int adjusted = (int) Math.round(255 * Math.pow(alpha / 255.0, .8));
                image.setPixelRGBA(x, y, (adjusted << 24) | 0x00ffffff);
            }
        }
    }

    /** Area-average coverage without the block-texture mip generator's alpha-cutout threshold. */
    private static void writeCoverageMip(NativeImage source, NativeImage target) {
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
        if (src.getType() == BufferedImage.TYPE_INT_ARGB
                && src.getRaster().getDataBuffer() instanceof DataBufferInt dbi) {
            int[] pixels = dbi.getData();
            int idx = 0;
            for (int py = 0; py < h; py++) {
                for (int px = 0; px < w; px++) {
                    int argb = pixels[idx++];
                    dst.setPixelRGBA(px, py, (argb & 0xFF00FF00) | ((argb >>> 16) & 255) | ((argb & 255) << 16));
                }
            }
        } else {
            for (int py = 0; py < h; py++) {
                for (int px = 0; px < w; px++) {
                    int argb = src.getRGB(px, py);
                    dst.setPixelRGBA(px, py, (argb & 0xFF00FF00) | ((argb >>> 16) & 255) | ((argb & 255) << 16));
                }
            }
        }
    }

    private static Entry packIntoAtlas(BufferedImage image, SignTextRasterizer.Raster raster) {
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
            page = new AtlasPage(atlasSerial++);
            ATLAS_PAGES.add(page);
            if (!page.allocate(cellW, cellH, xy)) return null;
        }

        NativeImage[] images = new NativeImage[ATLAS_MIP_LEVELS + 1];
        try {
            // Zero-initialized padded cell ensures a full 16px transparent gutter (1 full texel at mip 4).
            NativeImage base = new NativeImage(cellW, cellH, true);
            images[0] = base;
            copyBufferedArgbToNative(image, base);
            for (int level = 1; level <= ATLAS_MIP_LEVELS; level++) {
                images[level] = new NativeImage(cellW >> level, cellH >> level, false);
                writeCoverageMip(images[level - 1], images[level]);
            }
            int prevActiveTex = GlStateManager._getActiveTexture();
            RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
            int prevTex2d = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
            int prevPbo = GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING);
            int prevRowLen = GL11C.glGetInteger(GL11C.GL_UNPACK_ROW_LENGTH);
            int prevSkipPixels = GL11C.glGetInteger(GL11C.GL_UNPACK_SKIP_PIXELS);
            int prevSkipRows = GL11C.glGetInteger(GL11C.GL_UNPACK_SKIP_ROWS);
            int prevAlign = GL11C.glGetInteger(GL11C.GL_UNPACK_ALIGNMENT);
            try {
                if (prevPbo != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
                GlStateManager._bindTexture(page.dynamic.getId());
                for (int level = 0; level <= ATLAS_MIP_LEVELS; level++) {
                    NativeImage img = images[level];
                    if (level > 0) strengthenCoverage(img);
                    img.upload(level, xy[0] >> level, xy[1] >> level, 0, 0,
                            img.getWidth(), img.getHeight(), true, true, true, false);
                }
                configureMippedSampling(ATLAS_MIP_LEVELS);
            } finally {
                GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, prevRowLen);
                GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, prevSkipPixels);
                GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, prevSkipRows);
                GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, prevAlign);
                if (prevPbo != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, prevPbo);
                RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
                RenderSystem.bindTexture(prevTex2d);
                RenderSystem.activeTexture(prevActiveTex);
            }
        } finally {
            for (int level = 0; level <= ATLAS_MIP_LEVELS; level++) {
                if (images[level] != null) images[level].close();
            }
        }
        return new Entry(page, xy[0], xy[1], w, h, raster.inkWidth(), raster.inkHeight(),
                raster.firstDigitCenter(), raster.lastDigitCenter());
    }

    /** Non-allocating read-only lookup of an already-cached entry (render-thread guarded). */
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
        var image = raster.image();
        if (image.getWidth() <= MAX_ATLAS_ENTRY_W && image.getHeight() <= MAX_ATLAS_ENTRY_H) {
            entry = packIntoAtlas(image, raster);
        }
        if (entry == null) {
            NativeImage nativeImage = new NativeImage(image.getWidth(), image.getHeight(), false);
            copyBufferedArgbToNative(image, nativeImage);
            ResourceLocation texture = ResourceLocation.fromNamespaceAndPath("hexie", "dynamic/sign_text/" + serial++);
            MippedSignTexture dynamic;
            int prevActiveTex = GlStateManager._getActiveTexture();
            RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
            int prevTex2d = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
            int prevPbo = GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING);
            int prevRowLen = GL11C.glGetInteger(GL11C.GL_UNPACK_ROW_LENGTH);
            int prevSkipPixels = GL11C.glGetInteger(GL11C.GL_UNPACK_SKIP_PIXELS);
            int prevSkipRows = GL11C.glGetInteger(GL11C.GL_UNPACK_SKIP_ROWS);
            int prevAlign = GL11C.glGetInteger(GL11C.GL_UNPACK_ALIGNMENT);
            try {
                if (prevPbo != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
                dynamic = new MippedSignTexture(nativeImage, true);
                mc.getTextureManager().register(texture, dynamic);
            } finally {
                GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, prevRowLen);
                GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, prevSkipPixels);
                GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, prevSkipRows);
                GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, prevAlign);
                if (prevPbo != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, prevPbo);
                RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
                RenderSystem.bindTexture(prevTex2d);
                RenderSystem.activeTexture(prevActiveTex);
            }
            entry = new Entry(texture, dynamic, image.getWidth(), image.getHeight(),
                    raster.inkWidth(), raster.inkHeight(),
                    raster.firstDigitCenter(), raster.lastDigitCenter());
            bytes += entry.bytes();
            entry.prepareMipmaps();
        }
        CACHE.put(key, entry);
        return entry;
    }

    /**
     * Memory-budget-triggered cleanup ONLY (Lock #3 — NEVER called on chunk unload).
     * Evicts only unretained entries when standalone VRAM exceeds {@link #BUDGET}, cache exceeds
     * {@link #MAX_CACHE_ENTRIES}, or atlas pages exceed {@link #MAX_ATLAS_PAGES}.
     */
    public static void trim() {
        if (!RenderSystem.isOnRenderThread()) return;
        if (bytes <= BUDGET && ATLAS_PAGES.size() <= MAX_ATLAS_PAGES) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        TextureManager tm = mc.getTextureManager();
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

    /**
     * Full VRAM release invoked ONLY on disconnect/logout ({@code HexieClient}) or sign-font
     * resource reload ({@link SignFontProfiles}).
     */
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
