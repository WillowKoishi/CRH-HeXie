package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.NativeImage;
import dev.hexie.renderer.mc.RendererBackend;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL;

import static org.lwjgl.opengl.GL11C.*;
import static org.lwjgl.opengl.GL12C.*;
import static org.lwjgl.opengl.GL30C.glGenerateMipmap;

/**
 * Dedicated baked texture cache for Free Paint ({@code paint:<hash>}) materials.
 * Completely independent from the {@code decal:} sticker image path:
 * uses crisp pixel-art {@code GL_NEAREST} magnification and content-addressed GPU caching.
 */
public final class BakedPaintTextureCache {
    public static final String MATERIAL_PREFIX = "paint:";

    private static final class Entry {
        long revision = Long.MIN_VALUE;
        int width;
        int height;
        ResourceLocation location;
        DynamicTexture texture;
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
     * Bakes and uploads an RGBA top-down pixel buffer into a crisp GL_NEAREST DynamicTexture.
     * Safe to call on the render thread; skips re-upload if {@code contentRevision} already matches.
     */
    public static ResourceLocation putOrUpdate(String paintId, int width, int height, ByteBuffer rgbaTopDown, long contentRevision) {
        return putOrUpdateInternal(paintId, width, height, rgbaTopDown, contentRevision, false);
    }

    /**
     * Bakes and uploads an RGBA top-down texture for imported high-res 3D models using smooth
     * {@code GL_LINEAR_MIPMAP_LINEAR} / {@code GL_LINEAR} filtering, {@code GL_REPEAT} wrap, and 8x anisotropy.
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
        NativeImage img = new NativeImage(NativeImage.Format.RGBA, width, height, false);
        int basePos = rgbaTopDown.position();
        int stride = width * 4;
        for (int y = 0; y < height; y++) {
            int rowOff = basePos + y * stride;
            for (int x = 0; x < width; x++) {
                int p = rowOff + x * 4;
                int r = rgbaTopDown.get(p) & 0xFF;
                int g = rgbaTopDown.get(p + 1) & 0xFF;
                int b = rgbaTopDown.get(p + 2) & 0xFF;
                int a = rgbaTopDown.get(p + 3) & 0xFF;
                img.setPixelRGBA(x, y, (a << 24) | (b << 16) | (g << 8) | r);
            }
        }
        var tm = mc.getTextureManager();
        if (entry.location != null) {
            tm.release(entry.location);
        }
        entry.texture = new DynamicTexture(img);
        entry.texture.bind();
        int mipLevels = Math.min(smoothRepeat ? 6 : 4, 31 - Integer.numberOfLeadingZeros(Math.max(1, Math.min(width, height))));
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL, 0);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, mipLevels);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, smoothRepeat ? GL_REPEAT : GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, smoothRepeat ? GL_REPEAT : GL_CLAMP_TO_EDGE);
        if (smoothRepeat) {
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER,
                    mipLevels > 0 ? GL_LINEAR_MIPMAP_LINEAR : GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        } else {
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER,
                    mipLevels > 0 ? GL_NEAREST_MIPMAP_LINEAR : GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        }
        if (mipLevels > 0) {
            glGenerateMipmap(GL_TEXTURE_2D);
        }
        if (GL.getCapabilities().GL_EXT_texture_filter_anisotropic) {
            float maxAniso = glGetFloat(0x84FF);
            glTexParameterf(GL_TEXTURE_2D, 0x84FE, Math.min(smoothRepeat ? 8f : 4f, Math.max(1f, maxAniso)));
        }
        entry.smoothRepeat = smoothRepeat;
        entry.location = address;
        tm.register(entry.location, entry.texture);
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
        var white = new NativeImage(NativeImage.Format.RGBA, 1, 1, false);
        white.setPixelRGBA(0, 0, -1);
        entry.texture = new DynamicTexture(white);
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
