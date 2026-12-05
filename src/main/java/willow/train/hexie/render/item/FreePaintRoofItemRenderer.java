package willow.train.hexie.render.item;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.paint.FreePaintRoofConfig;
import willow.train.hexie.core.paint.FreePaintRoofGeometry;
import willow.train.hexie.core.paint.PaintImageCodec;
import willow.train.hexie.core.paint.RoofDefaultTextures;
import willow.train.hexie.core.paint.RoofPaintSlot;
import willow.train.hexie.core.util.general.ItemData;

/**
 * Custom 3D item renderer for {@code hexie:free_paint_roof} (随心涂·车棚) so Creative Mode presets,
 * hotbar slots, held items, and dropped items display the live custom 3-zone roof livery, wall height,
 * and rain gutter. Strictly uses standard MC {@link DynamicTexture} (Rule A5 compliant).
 */
public final class FreePaintRoofItemRenderer extends BlockEntityWithoutLevelRenderer {
    private static final int MAX_CACHED_TEXTURES = 256;

    private static volatile FreePaintRoofItemRenderer instance;

    private record CachedTex(ResourceLocation location, DynamicTexture texture) {
        void release() {
            var mc = Minecraft.getInstance();
            var tm = mc != null ? mc.getTextureManager() : null;
            if (tm != null && location != null) {
                tm.release(location);
            } else if (texture != null) {
                texture.close();
            }
        }
    }

    private final Map<String, CachedTex> hashTextures = new LinkedHashMap<>(64, 0.75f, true);
    private final Map<RoofPaintSlot, CachedTex> defaultSlotTextures = new EnumMap<>(RoofPaintSlot.class);
    private CachedTex solidWhiteTex;

    private FreePaintRoofItemRenderer() {
        super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
    }

    public static FreePaintRoofItemRenderer getInstance() {
        FreePaintRoofItemRenderer inst = instance;
        if (inst == null) {
            inst = new FreePaintRoofItemRenderer();
            instance = inst;
        }
        return inst;
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext ctx, PoseStack pose,
                             MultiBufferSource buffers, int packedLight, int packedOverlay) {
        FreePaintRoofConfig cfg = FreePaintRoofConfig.DEFAULT;
        if (ItemData.getTagElement(stack, FreePaintRoofConfig.NBT_KEY) != null) {
            cfg = FreePaintRoofConfig.readNbt(ItemData.getTag(stack));
        }

        pose.pushPose();
        if (ctx == ItemDisplayContext.GUI) {
            // Fit the 1.56-wide roof cleanly inside the 16x16 inventory slot regardless of wallHeight/verticalOffset
            float totalH = (18.2f + (cfg.wallHeight() - 5.0f)) / 16.0f;
            float scale = Math.min(0.62f, 0.92f / Math.max(1.0f, totalH));
            pose.translate(0.5f, 0.5f, 0.5f);
            pose.scale(scale, scale, scale);
            float centerY = (totalH * 0.5f) + (cfg.verticalOffset() / 16.0f);
            pose.translate(-0.30f, -centerY, -0.50f);
        } else {
            pose.translate(0.18f, -cfg.verticalOffset() / 16.0f, 0.0f);
            pose.scale(0.68f, 0.68f, 0.68f);
        }
        renderRoof(cfg, Direction.SOUTH, false, pose, buffers, packedLight, packedOverlay, 255, false);
        pose.popPose();
    }

    public void renderRoof(FreePaintRoofConfig cfg, Direction facing, boolean acCutoutOpen,
                           PoseStack pose, MultiBufferSource buffers,
                           int packedLight, int packedOverlay, int alpha, boolean translucent) {
        if (cfg == null) cfg = FreePaintRoofConfig.DEFAULT;
        var quads = FreePaintRoofGeometry.buildQuads(facing, cfg, acCutoutOpen);
        if (quads.isEmpty()) return;

        PoseStack.Pose lastPose = pose.last();
        Matrix4f mat = lastPose.pose();

        int edgeRgb = cfg.edgeColorRgb();
        int er = (edgeRgb >>> 16) & 0xFF, eg = (edgeRgb >>> 8) & 0xFF, eb = edgeRgb & 0xFF;
        int gutterRgb = cfg.gutterColorRgb();
        int gr = (gutterRgb >>> 16) & 0xFF, gg = (gutterRgb >>> 8) & 0xFF, gb = gutterRgb & 0xFF;

        for (var q : quads) {
            ResourceLocation texLoc;
            int cr = 255, cg = 255, cb = 255;
            if (q.kind() == FreePaintRoofGeometry.QuadKind.SLOT_TEXTURE && q.slot() != null) {
                texLoc = resolveHashOrFallback(cfg.hash(q.slot()), ensureDefaultSlot(q.slot()));
            } else if (q.kind() == FreePaintRoofGeometry.QuadKind.GUTTER_SOLID) {
                texLoc = ensureSolidWhite();
                cr = gr; cg = gg; cb = gb;
            } else {
                texLoc = ensureSolidWhite();
                cr = er; cg = eg; cb = eb;
            }
            if (texLoc == null) continue;

            RenderType rt = translucent
                    ? RenderType.entityTranslucent(texLoc)
                    : RenderType.entityCutoutNoCull(texLoc);
            VertexConsumer vc = buffers.getBuffer(rt);
            vc.addVertex(mat, q.x0(), q.y0(), q.z0())
                    .setColor(cr, cg, cb, alpha).setUv(q.u0(), q.v0()).setOverlay(packedOverlay).setLight(packedLight)
                    .setNormal(lastPose, q.nx(), q.ny(), q.nz());
            vc.addVertex(mat, q.x1(), q.y1(), q.z1())
                    .setColor(cr, cg, cb, alpha).setUv(q.u1(), q.v1()).setOverlay(packedOverlay).setLight(packedLight)
                    .setNormal(lastPose, q.nx(), q.ny(), q.nz());
            vc.addVertex(mat, q.x2(), q.y2(), q.z2())
                    .setColor(cr, cg, cb, alpha).setUv(q.u2(), q.v2()).setOverlay(packedOverlay).setLight(packedLight)
                    .setNormal(lastPose, q.nx(), q.ny(), q.nz());
            vc.addVertex(mat, q.x3(), q.y3(), q.z3())
                    .setColor(cr, cg, cb, alpha).setUv(q.u3(), q.v3()).setOverlay(packedOverlay).setLight(packedLight)
                    .setNormal(lastPose, q.nx(), q.ny(), q.nz());
        }
    }

    private ResourceLocation resolveHashOrFallback(String hash, ResourceLocation fallback) {
        ResourceLocation loc = resolveHashOrNull(hash);
        return loc != null ? loc : fallback;
    }

    private ResourceLocation resolveHashOrNull(String hash) {
        if (hash == null || hash.isEmpty()) return null;
        CachedTex existing = hashTextures.get(hash);
        if (existing != null) return existing.location();

        var client = HexieBridges.Client.freePaintClient();
        if (client == null) return null;
        byte[] png = client.getOrRequestBlob(hash);
        if (png == null) return null;
        var decoded = PaintImageCodec.decodeAndValidate(png);
        if (decoded == null) return null;

        CachedTex created = registerDynamicTexture("free_paint_roof_item/h_" + hash, decoded.width(), decoded.argbPixels());
        if (created == null) return null;
        hashTextures.put(hash, created);
        evictIfOversized();
        return created.location();
    }

    private ResourceLocation ensureDefaultSlot(RoofPaintSlot slot) {
        CachedTex existing = defaultSlotTextures.get(slot);
        if (existing != null) return existing.location();
        CachedTex created = registerDynamicTexture(
                "free_paint_roof_item/default_" + slot.name().toLowerCase(java.util.Locale.ROOT),
                16, RoofDefaultTextures.generateDefaultPixels(slot, 16));
        if (created != null) {
            defaultSlotTextures.put(slot, created);
            return created.location();
        }
        return ensureSolidWhite();
    }

    private ResourceLocation ensureSolidWhite() {
        if (solidWhiteTex == null) {
            solidWhiteTex = registerDynamicTexture("free_paint_roof_item/solid_white", 1, new int[]{0xFFFFFFFF});
        }
        return solidWhiteTex != null ? solidWhiteTex.location() : null;
    }

    private static CachedTex registerDynamicTexture(String path, int size, int[] argb) {
        var mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) return null;
        NativeImage img = new NativeImage(NativeImage.Format.RGBA, size, size, false);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int c = argb[y * size + x];
                int a = (c >>> 24) & 0xFF;
                int r = (c >>> 16) & 0xFF;
                int g = (c >>> 8) & 0xFF;
                int b = c & 0xFF;
                img.setPixelRGBA(x, y, (a << 24) | (b << 16) | (g << 8) | r);
            }
        }
        DynamicTexture tex = new DynamicTexture(img);
        tex.bind();
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        ResourceLocation loc = ResourceLocation.fromNamespaceAndPath("hexie", path);
        mc.getTextureManager().register(loc, tex);
        return new CachedTex(loc, tex);
    }

    private void evictIfOversized() {
        Iterator<Map.Entry<String, CachedTex>> it = hashTextures.entrySet().iterator();
        while (hashTextures.size() > MAX_CACHED_TEXTURES && it.hasNext()) {
            Map.Entry<String, CachedTex> oldest = it.next();
            oldest.getValue().release();
            it.remove();
        }
    }
}
