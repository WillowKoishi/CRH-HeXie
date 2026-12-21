package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.TextureUtil;
import dev.hexie.renderer.mc.RendererBackend;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL;

import static org.lwjgl.opengl.GL11C.*;
import static org.lwjgl.opengl.GL12C.*;
import static org.lwjgl.opengl.GL14C.GL_TEXTURE_LOD_BIAS;
import static org.lwjgl.opengl.GL30C.glGenerateMipmap;

/**
 * Dedicated baked texture cache for Free Paint ({@code paint:<hash>}) materials.
 * Completely independent from the {@code decal:} sticker image path:
 * uses crisp pixel-art {@code GL_NEAREST} magnification and content-addressed GPU caching.
 */
public final class BakedPaintTextureCache {
    public static final String MATERIAL_PREFIX = "paint:";

    // A paint's RGBA bytes already belong to DynamicTextureSpec. Keep only the GPU
    // texture here. Entity render types request unfiltered sampling on every draw,
    // which would otherwise disable mipmaps and the imported model's minification filter.
    private static final class PaintTexture extends AbstractTexture {
        @Override public void load(ResourceManager manager) {}
        @Override public void setFilter(boolean blur, boolean mipmap) { bind(); }
        @Override public void close() { releaseId(); }

        void upload(int width, int height, ByteBuffer pixels, boolean smooth, boolean resize) {
            int levels = Math.min(smooth ? 6 : 4, 31 - Integer.numberOfLeadingZeros(Math.min(width, height)));
            try (var ignored = new TextureUploadState()) {
                if (resize) TextureUtil.prepareImage(getId(), width, height);
                bind();
                StandardGeometry.uploadPaintRgba(width, height, pixels);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL, 0);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, levels);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LOD, levels);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, smooth ? GL_REPEAT : GL_CLAMP_TO_EDGE);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, smooth ? GL_REPEAT : GL_CLAMP_TO_EDGE);
                super.setFilter(smooth, levels > 0);
                // Keep workbench pixels sharp up close and use the decal mip bias for distant details.
                if (smooth) glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
                glTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_LOD_BIAS, smooth && levels > 0 ? -0.35f : 0f);
                if (levels > 0) glGenerateMipmap(GL_TEXTURE_2D);
                if (GL.getCapabilities().GL_EXT_texture_filter_anisotropic) {
                    float maxAniso = glGetFloat(0x84FF);
                    glTexParameterf(GL_TEXTURE_2D, 0x84FE, Math.min(smooth ? 8f : 4f, Math.max(1f, maxAniso)));
                }
            }
        }
    }

    private static final class Entry {
        long revision = Long.MIN_VALUE;
        int width;
        int height;
        ResourceLocation location;
        PaintTexture texture;
        boolean smoothRepeat;
    }

    private static final Map<ResourceLocation, Entry> ENTRIES = new HashMap<>();
    private BakedPaintTextureCache() {}

    private static ResourceLocation location(String id) {
        return ResourceLocation.fromNamespaceAndPath("hexie", RendererBackend.bakedPaintPath(id));
    }

    public static boolean isPaintMaterial(String material) {
        return material != null && material.startsWith(MATERIAL_PREFIX);
    }

    public static String extractPaintId(String material) {
        if (!isPaintMaterial(material)) return "";
        String rest = material.substring(MATERIAL_PREFIX.length());
        int colon = rest.indexOf(':');
        return colon >= 0 ? rest.substring(0, colon) : rest;
    }

    /**
     * Bakes and uploads an RGBA top-down pixel buffer into a texture with GL_NEAREST magnification.
     * Safe to call on the render thread; skips re-upload if {@code contentRevision} already matches.
     */
    public static ResourceLocation putOrUpdate(String paintId, int width, int height, ByteBuffer rgbaTopDown, long contentRevision) {
        return putOrUpdateInternal(paintId, width, height, rgbaTopDown, contentRevision, false);
    }

    /**
     * Uploads imported model textures with nearest magnification, trilinear minification when
     * mipmaps are available, {@code GL_REPEAT} wrap, and up to 8x anisotropy.
     */
    public static ResourceLocation putOrUpdateSmooth(String paintId, int width, int height, ByteBuffer rgbaTopDown, long contentRevision) {
        return putOrUpdateInternal(paintId, width, height, rgbaTopDown, contentRevision, true);
    }

    private static ResourceLocation putOrUpdateInternal(String paintId, int width, int height,
                                                        ByteBuffer rgbaTopDown, long contentRevision,
                                                        boolean smoothRepeat) {
        if (paintId == null || paintId.isEmpty() || width <= 0 || height <= 0 || rgbaTopDown == null) {
            return null;
        }
        ResourceLocation address = location(paintId);
        Entry entry = ENTRIES.computeIfAbsent(address, k -> new Entry());
        if (entry.location != null && entry.revision == contentRevision && entry.width == width
                && entry.height == height && entry.smoothRepeat == smoothRepeat) {
            return entry.location;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) {
            return entry.location;
        }
        int bytes = Math.multiplyExact(Math.multiplyExact(width, height), 4);
        if (rgbaTopDown.remaining() < bytes) throw new IllegalArgumentException("incomplete RGBA image");
        var tm = mc.getTextureManager();
        boolean fresh = entry.texture == null || tm.getTexture(address) != entry.texture;
        PaintTexture texture = fresh ? new PaintTexture() : entry.texture;
        try {
            texture.upload(width, height, rgbaTopDown, smoothRepeat,
                    fresh || entry.width != width || entry.height != height);
            if (fresh) tm.register(address, texture);
        } catch (RuntimeException | Error failure) {
            if (fresh) texture.close();
            throw failure;
        }
        entry.texture = texture;
        entry.smoothRepeat = smoothRepeat;
        entry.location = address;
        entry.width = width;
        entry.height = height;
        entry.revision = contentRevision;
        FullInstancedGeometry.invalidateTexture(address);
        return entry.location;
    }

    /** A model may arrive before its texture. Bind white at the final address until upload. */
    static void ensurePlaceholder(ResourceLocation location) {
        Entry existing = ENTRIES.get(location);
        if (existing != null && existing.texture != null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) return;
        var entry = new Entry();
        entry.texture = new PaintTexture();
        try {
            entry.texture.upload(1, 1, ByteBuffer.allocate(4).putInt(0, -1), false, true);
        } catch (RuntimeException | Error failure) {
            entry.texture.close();
            throw failure;
        }
        entry.location = location;
        mc.getTextureManager().register(location, entry.texture);
        FullInstancedGeometry.invalidateTexture(location);
        ENTRIES.put(location, entry);
    }

    public static ResourceLocation resolve(String paintId) {
        if (paintId == null || paintId.isEmpty()) return null;
        Entry entry = ENTRIES.get(location(paintId));
        return entry != null && entry.width > 0 ? entry.location : null;
    }

    public static boolean contains(String paintId) {
        return resolve(paintId) != null;
    }

    public static void evict(String paintId) {
        if (paintId == null || paintId.isEmpty()) return;
        Entry entry = ENTRIES.remove(location(paintId));
        if (entry != null) {
            var mc = Minecraft.getInstance();
            var tm = mc != null ? mc.getTextureManager() : null;
            if (tm != null && entry.location != null) {
                tm.release(entry.location);
            } else if (entry.texture != null) {
                entry.texture.close();
            }
            StandardGeometry.textureReleased(entry.location);
        }
    }

    public static void disposeAll() {
        var mc = Minecraft.getInstance();
        var tm = mc != null ? mc.getTextureManager() : null;
        for (Entry entry : ENTRIES.values()) {
            if (tm != null && entry.location != null) {
                tm.release(entry.location);
            } else if (entry.texture != null) {
                entry.texture.close();
            }
        }
        for (var address : ENTRIES.keySet()) StandardGeometry.textureReleased(address);
        ENTRIES.clear();
    }
}
