package willow.train.hexie.render.sign;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

// split from willow/train/hexie/client/sign/SignTextRenderer.java, lines 32-36, 43-141, 263-284, 304-339
public final class SignTextTextures {
    private static final int ATLAS_SIZE = 2048;
    private static final int ATLAS_MIP_LEVELS = 4;
    private static final int ATLAS_ALIGN = 1 << ATLAS_MIP_LEVELS; // 16px alignment guarantees zero mip-bleed
    private static final int MAX_ATLAS_ENTRY_W = 1024;
    private static final int MAX_ATLAS_ENTRY_H = 512;
    private static final int MAX_ATLAS_PAGES = 4;

    private static final java.util.Map<ResourceLocation, Integer> RETAINED = new java.util.HashMap<>();
    public static void retain(ResourceLocation texture) { RETAINED.merge(texture, 1, Integer::sum); }
    public static void release(ResourceLocation texture) {
        RETAINED.computeIfPresent(texture, (key, count) -> count > 1 ? count - 1 : null);
    }

    private static final class AtlasPage {
        final ResourceLocation texture;
        final DynamicTexture dynamic;
        final RenderType plainType;
        final RenderType smoothType;
        final RenderType surfaceType;
        int cursorX;
        int cursorY;
        int shelfHeight;

        AtlasPage(long id) {
            this.texture = ResourceLocation.fromNamespaceAndPath("hexie", "dynamic/sign_text_atlas/" + id);
            this.dynamic = new DynamicTexture(1, 1, false);
            Minecraft.getInstance().getTextureManager().register(texture, dynamic);
            TextureUtil.prepareImage(dynamic.getId(), ATLAS_MIP_LEVELS, ATLAS_SIZE, ATLAS_SIZE);
            if (org.lwjgl.opengl.GL.getCapabilities().OpenGL44) {
                for (int lvl = 0; lvl <= ATLAS_MIP_LEVELS; lvl++) {
                    org.lwjgl.opengl.GL44C.glClearTexImage(dynamic.getId(), lvl,
                            org.lwjgl.opengl.GL11C.GL_RGBA, org.lwjgl.opengl.GL11C.GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);
                }
            }
            this.plainType = RenderType.text(texture);
            this.smoothType = SmoothTextType.createFor(texture, false);
            this.surfaceType = SmoothTextType.createFor(texture, true);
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

    private static final List<AtlasPage> ATLAS_PAGES = new ArrayList<>();
    private static long atlasSerial;

    private record Key(ResourceLocation profile, String text, float tracking) {}

    static final class Entry {
        final ResourceLocation texture;
        final int width, height, inkWidth, inkHeight;
        final float firstDigitCenter, lastDigitCenter;
        final float u0, v0, u1, v1;
        final AtlasPage page;
        private final DynamicTexture dynamic;
        private RenderType smoothType;
        private RenderType surfaceType;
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

        Entry(ResourceLocation texture, DynamicTexture dynamic, int width, int height, int inkWidth, int inkHeight,
              float firstDigitCenter, float lastDigitCenter) {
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

        long bytes() { return page != null ? 0L : (long) width * height * 4 + mipBytes; }

        RenderType renderType(boolean smooth) {
            if (page != null) return smooth ? page.smoothType : page.plainType;
            if (!smooth) return RenderType.text(texture);
            if (smoothType == null) {
                prepareMipmaps();
                smoothType = SmoothTextType.createFor(texture);
            }
            return smoothType;
        }

        RenderType surfaceType() {
            if (page != null) return page.surfaceType;
            // Ensure mip storage exists once, shared with the ordinary smooth lettering type.
            renderType(true);
            if (surfaceType == null) surfaceType = SmoothTextType.createFor(texture, true);
            return surfaceType;
        }

        private void prepareMipmaps() {
            int levels = Math.min(4, 31 - Integer.numberOfLeadingZeros(Math.min(width, height)));
            NativeImage[] images = new NativeImage[levels + 1];
            images[0] = dynamic.getPixels();
            try {
                for (int level = 1; level <= levels; level++) {
                    images[level] = new NativeImage(width >> level, height >> level, false);
                    writeCoverageMip(images[level - 1], images[level]);
                }
                // Reallocate this same texture with mip storage, then restore its unchanged base image.
                TextureUtil.prepareImage(dynamic.getId(), levels, width, height);
                for (int level = 0; level <= levels; level++) {
                    NativeImage image = images[level];
                    if (level > 0) strengthenCoverage(image);
                    image.upload(level, 0, 0, 0, 0, image.getWidth(), image.getHeight(),
                            true, false, levels > 0, false);
                }
                for (int level = 1; level <= levels; level++)
                    mipBytes += (long) images[level].getWidth() * images[level].getHeight() * 4;
                SignTextTextures.bytes += mipBytes;
            } finally {
                for (int level = 1; level <= levels; level++)
                    if (images[level] != null) images[level].close();
            }
        }
    }

    private static void strengthenCoverage(NativeImage image) {
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
            int alpha = image.getPixelRGBA(x, y) >>> 24;
            int adjusted = (int) Math.round(255 * Math.pow(alpha / 255.0, .8));
            image.setPixelRGBA(x, y, (adjusted << 24) | 0x00ffffff);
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

    private static Entry packIntoAtlas(java.awt.image.BufferedImage image, SignTextRasterizer.Raster raster) {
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
            for (int py = 0; py < h; py++) for (int px = 0; px < w; px++) {
                int argb = image.getRGB(px, py);
                base.setPixelRGBA(px, py, (argb & 0xFF00FF00) | ((argb >>> 16) & 255) | ((argb & 255) << 16));
            }
            for (int level = 1; level <= ATLAS_MIP_LEVELS; level++) {
                images[level] = new NativeImage(cellW >> level, cellH >> level, false);
                writeCoverageMip(images[level - 1], images[level]);
            }
            GlStateManager._bindTexture(page.dynamic.getId());
            for (int level = 0; level <= ATLAS_MIP_LEVELS; level++) {
                NativeImage img = images[level];
                if (level > 0) strengthenCoverage(img);
                img.upload(level, xy[0] >> level, xy[1] >> level, 0, 0,
                        img.getWidth(), img.getHeight(), true, true, true, false);
            }
        } finally {
            for (int level = 0; level <= ATLAS_MIP_LEVELS; level++) {
                if (images[level] != null) images[level].close();
            }
        }
        return new Entry(page, xy[0], xy[1], w, h, raster.inkWidth(), raster.inkHeight(),
                raster.firstDigitCenter(), raster.lastDigitCenter());
    }

    static final LinkedHashMap<Key, Entry> CACHE = new LinkedHashMap<>(32, .75f, true);
    static long serial, bytes;
    private static final long BUDGET = 32L * 1024 * 1024;

    static Entry entry(ResourceLocation profile, String text, SignFontProfiles.Loaded loaded) {
        return entry(profile, text, loaded, 0);
    }

    static Entry entry(ResourceLocation profile, String text, SignFontProfiles.Loaded loaded, float extraTracking) {
        Key key = new Key(profile, text, extraTracking);
        Entry entry = CACHE.get(key);
        if (entry == null) {
            var raster = SignTextRasterizer.rasterize(loaded.font(), text, loaded.profile().trackingEm() + extraTracking, loaded.profile().widthScale());
            if (raster == null) return null;
            var image = raster.image();
            if (image.getWidth() <= MAX_ATLAS_ENTRY_W && image.getHeight() <= MAX_ATLAS_ENTRY_H) {
                entry = packIntoAtlas(image, raster);
            }
            if (entry == null) {
                NativeImage nativeImage = new NativeImage(image.getWidth(), image.getHeight(), false);
                for (int py = 0; py < image.getHeight(); py++) for (int px = 0; px < image.getWidth(); px++) {
                    int argb = image.getRGB(px, py);
                    nativeImage.setPixelRGBA(px, py, (argb & 0xFF00FF00) | ((argb >>> 16) & 255) | ((argb & 255) << 16));
                }
                ResourceLocation texture = ResourceLocation.fromNamespaceAndPath("hexie", "dynamic/sign_text/" + serial++);
                DynamicTexture dynamic = new DynamicTexture(nativeImage);
                dynamic.setFilter(true, false);
                Minecraft.getInstance().getTextureManager().register(texture, dynamic);
                entry = new Entry(texture, dynamic, image.getWidth(), image.getHeight(), raster.inkWidth(), raster.inkHeight(),
                        raster.firstDigitCenter(), raster.lastDigitCenter());
                bytes += entry.bytes();
            }
            CACHE.put(key, entry);
        }
        return entry;
    }

    /** Called between frames, never while quads referencing these textures are pending in buffers. */
    public static void trim() {
        var iterator = CACHE.entrySet().iterator();
        while ((bytes > BUDGET || CACHE.size() > 512) && iterator.hasNext()) {
            Entry entry = iterator.next().getValue();
            if (entry.page != null) continue;
            if (RETAINED.containsKey(entry.texture)) continue;
            Minecraft.getInstance().getTextureManager().release(entry.texture);
            bytes -= entry.bytes();
            iterator.remove();
        }
        if (ATLAS_PAGES.size() > MAX_ATLAS_PAGES) {
            var pit = ATLAS_PAGES.iterator();
            while (ATLAS_PAGES.size() > MAX_ATLAS_PAGES && pit.hasNext()) {
                AtlasPage page = pit.next();
                if (RETAINED.containsKey(page.texture)) continue;
                Minecraft.getInstance().getTextureManager().release(page.texture);
                pit.remove();
                CACHE.values().removeIf(e -> e.page == page);
            }
        }
    }

    public static void clear() {
        for (Entry entry : CACHE.values()) {
            if (entry.page == null) Minecraft.getInstance().getTextureManager().release(entry.texture);
        }
        for (AtlasPage page : ATLAS_PAGES) {
            Minecraft.getInstance().getTextureManager().release(page.texture);
        }
        ATLAS_PAGES.clear();
        CACHE.clear();
        RETAINED.clear();
        bytes = 0;
        NativePanelText.clearCache();
    }

    /** The normal text render state, with trilinear filtering fixed for this texture only. */
    private static final class SmoothTextType extends RenderType {
        private SmoothTextType() {
            super("hexie_smooth_sign_text", DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP,
                    VertexFormat.Mode.QUADS, 256, false, true, () -> {}, () -> {});
        }

        static RenderType createFor(ResourceLocation texture) { return createFor(texture, false); }

        static RenderType createFor(ResourceLocation texture, boolean surface) {
            return create(surface ? "hexie_surface_sign_text" : "hexie_smooth_sign_text", DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP,
                    VertexFormat.Mode.QUADS, 256, false, true,
                    CompositeState.builder().setShaderState(RENDERTYPE_TEXT_SHADER)
                            .setTextureState(new TextureStateShard(texture, true, true))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                            // Decal coverage must not become an opaque depth occluder at soft glyph edges.
                            // Keep LEQUAL depth testing, so the lettering remains hidden behind other geometry.
                            .setWriteMaskState(surface ? COLOR_WRITE : COLOR_DEPTH_WRITE)
                            .setLightmapState(LIGHTMAP).createCompositeState(false));
        }
    }
}
