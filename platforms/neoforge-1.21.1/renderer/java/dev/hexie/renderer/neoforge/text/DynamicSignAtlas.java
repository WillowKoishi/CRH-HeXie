package dev.hexie.renderer.neoforge.text;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import org.lwjgl.opengl.GL45C;
import org.lwjgl.system.MemoryUtil;

/**
 * Shared 2048x2048 RGBA shelf-packed GPU atlas for all rasterized train/world signage, PIS displays,
 * lacquered boards, carriage numbers, and CTCS-2 DMI LCDs.
 *
 * <p>Collapses 34–80+ per-sign {@code DynamicTexture} render buckets (and ~1,500–3,000 per-bucket
 * OpenGL buffers!) per 8-car train into ONE shared texture bucket drawn in 1 compute dispatch + 1 MDI call.
 * Live 20 Hz PIS scrolling &amp; DMI updates upload ONLY the surface's sub-rectangle via GL 4.5 DSA
 * {@code glTextureSubImage2D} with ZERO {@code glGetInteger}, ZERO {@code sectionsVersion++}, and ZERO
 * mesh rebuilds.</p>
 */
final class DynamicSignAtlas {
    static final int ATLAS_SIZE = 2048;
    private static final int PAD = 2; // 2px transparent bleed guard on all 4 sides
    private static final int MAX_SLOT_DIM = ATLAS_SIZE - PAD * 2;

    static final class Slot {
        final Page page;
        final int x;
        final int y;
        final int w;
        final int h;
        final float u0;
        final float v0;
        final float u1;
        final float v1;
        boolean freed;

        Slot(Page page, int x, int y, int w, int h) {
            this.page = page;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.u0 = (float) x / ATLAS_SIZE;
            this.v0 = (float) y / ATLAS_SIZE;
            this.u1 = (float) (x + w) / ATLAS_SIZE;
            this.v1 = (float) (y + h) / ATLAS_SIZE;
        }

        String materialId() {
            return page.materialId;
        }
    }

    static final class Page {
        final ResourceLocation texture;
        final String materialId;
        final DynamicTexture dynamic;
        int cursorX;
        int cursorY;
        int shelfHeight;
        boolean disposed;

        Page(long id) {
            this.texture = ResourceLocation.fromNamespaceAndPath("hexie", "dynamic/vsurf_atlas/" + id);
            this.materialId = "tex:" + this.texture;
            this.dynamic = new DynamicTexture(1, 1, false) {
                @Override
                public void setFilter(boolean blur, boolean mipmap) {
                    super.setFilter(true, false);
                }

                @Override
                public void close() {
                    super.close();
                    releaseId();
                }
            };
            Minecraft.getInstance().getTextureManager().register(this.texture, this.dynamic);
            int texId = this.dynamic.getId();
            TextureUtil.prepareImage(texId, 0, ATLAS_SIZE, ATLAS_SIZE);
            if (GL.getCapabilities().OpenGL44) {
                GL44C.glClearTexImage(texId, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            } else {
                ByteBuffer zeros = MemoryUtil.memCalloc(ATLAS_SIZE * ATLAS_SIZE * 4);
                try {
                    int prevActive = GlStateManager._getActiveTexture();
                    RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
                    int prevTex = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
                    try {
                        GlStateManager._bindTexture(texId);
                        GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
                        GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 0);
                        GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
                        GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, 0);
                        GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, 4);
                        GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, ATLAS_SIZE, ATLAS_SIZE,
                                GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, zeros);
                    } finally {
                        RenderSystem.bindTexture(prevTex);
                        RenderSystem.activeTexture(prevActive);
                    }
                } finally {
                    MemoryUtil.memFree(zeros);
                }
            }
            if (GL.getCapabilities().OpenGL45) {
                GL45C.glTextureParameteri(texId, GL12C.GL_TEXTURE_BASE_LEVEL, 0);
                GL45C.glTextureParameteri(texId, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
                GL45C.glTextureParameteri(texId, GL12C.GL_TEXTURE_MAX_LOD, 0);
                GL45C.glTextureParameteri(texId, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
                GL45C.glTextureParameteri(texId, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
                GL45C.glTextureParameteri(texId, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
                GL45C.glTextureParameteri(texId, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
            } else {
                int prevActive = GlStateManager._getActiveTexture();
                RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
                int prevTex = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
                try {
                    GlStateManager._bindTexture(texId);
                    GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_BASE_LEVEL, 0);
                    GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
                    GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LOD, 0);
                    GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
                    GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
                    GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
                    GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
                } finally {
                    RenderSystem.bindTexture(prevTex);
                    RenderSystem.activeTexture(prevActive);
                }
            }
        }

        Slot tryAllocate(int w, int h) {
            int cellW = w + PAD * 2;
            int cellH = h + PAD * 2;
            if (cursorX + cellW > ATLAS_SIZE) {
                cursorX = 0;
                cursorY += shelfHeight;
                shelfHeight = 0;
            }
            if (cursorY + cellH > ATLAS_SIZE) {
                return null;
            }
            int innerX = cursorX + PAD;
            int innerY = cursorY + PAD;
            cursorX += cellW;
            if (cellH > shelfHeight) {
                shelfHeight = cellH;
            }
            return new Slot(this, innerX, innerY, w, h);
        }

        void dispose() {
            if (disposed) return;
            disposed = true;
            Minecraft mc = Minecraft.getInstance();
            TextureManager tm = mc != null ? mc.getTextureManager() : null;
            if (tm != null) {
                tm.release(this.texture);
            } else {
                this.dynamic.close();
            }
        }
    }

    private static final List<Page> PAGES = new ArrayList<>(2);
    private static final Map<Long, ArrayDeque<Slot>> FREE_BY_SIZE = new HashMap<>(16);
    private static long nextPageId = 1L;
    private static ByteBuffer uploadScratch;

    private DynamicSignAtlas() {}

    static boolean canHost(int w, int h) {
        if (w <= 0 || h <= 0 || w > MAX_SLOT_DIM || h > MAX_SLOT_DIM) {
            return false;
        }
        if (!RenderSystem.isOnRenderThread()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.getTextureManager() != null;
    }

    static Slot allocate(int w, int h) {
        if (!canHost(w, h)) return null;
        long sizeKey = (((long) w) << 32) | (h & 0xFFFFFFFFL);
        ArrayDeque<Slot> recycled = FREE_BY_SIZE.get(sizeKey);
        while (recycled != null && !recycled.isEmpty()) {
            Slot s = recycled.pollFirst();
            if (s != null && !s.page.disposed) {
                s.freed = false;
                return s;
            }
        }
        for (int i = 0, n = PAGES.size(); i < n; i++) {
            Page page = PAGES.get(i);
            if (page.disposed) continue;
            Slot s = page.tryAllocate(w, h);
            if (s != null) return s;
        }
        Page page = new Page(nextPageId++);
        PAGES.add(page);
        return page.tryAllocate(w, h);
    }

    static void free(Slot slot) {
        if (slot == null || slot.freed || slot.page.disposed) return;
        slot.freed = true;
        long sizeKey = (((long) slot.w) << 32) | (slot.h & 0xFFFFFFFFL);
        FREE_BY_SIZE.computeIfAbsent(sizeKey, ignored -> new ArrayDeque<>(8)).addLast(slot);
    }

    /** Zero-glGetInteger GL 4.5 DSA sub-rectangle upload of {@code rgba} into {@code slot}. */
    static void upload(Slot slot, byte[] rgba) {
        if (slot == null || slot.freed || slot.page.disposed || rgba == null) return;
        int bytes = slot.w * slot.h * 4;
        if (bytes <= 0 || rgba.length < bytes) return;
        ByteBuffer buf = ensureScratch(bytes);
        buf.clear();
        buf.put(rgba, 0, bytes);
        buf.flip();

        int texId = slot.page.dynamic.getId();
        if (GL.getCapabilities().OpenGL45) {
            GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
            GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 0);
            GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
            GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, 0);
            GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, 4);
            GL45C.glTextureSubImage2D(texId, 0, slot.x, slot.y, slot.w, slot.h,
                    GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, buf);
        } else {
            int prevActive = GlStateManager._getActiveTexture();
            RenderSystem.activeTexture(GL13C.GL_TEXTURE0);
            int prevTex = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
            try {
                GlStateManager._bindTexture(texId);
                GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
                GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 0);
                GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
                GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, 0);
                GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, 4);
                GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, slot.x, slot.y, slot.w, slot.h,
                        GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, buf);
            } finally {
                RenderSystem.bindTexture(prevTex);
                RenderSystem.activeTexture(prevActive);
            }
        }
    }

    static void clear() {
        FREE_BY_SIZE.clear();
        for (int i = 0, n = PAGES.size(); i < n; i++) {
            PAGES.get(i).dispose();
        }
        PAGES.clear();
        if (uploadScratch != null) {
            MemoryUtil.memFree(uploadScratch);
            uploadScratch = null;
        }
    }

    private static ByteBuffer ensureScratch(int bytes) {
        if (uploadScratch == null || uploadScratch.capacity() < bytes) {
            int nextCap = Math.max(bytes, uploadScratch == null ? 262144 : uploadScratch.capacity() * 2);
            uploadScratch = uploadScratch == null
                    ? MemoryUtil.memAlloc(nextCap)
                    : MemoryUtil.memRealloc(uploadScratch, nextCap);
        }
        return uploadScratch;
    }
}
