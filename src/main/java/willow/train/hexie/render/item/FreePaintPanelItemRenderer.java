package willow.train.hexie.render.item;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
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
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.PaintBackMode;
import willow.train.hexie.core.paint.PaintFace;
import willow.train.hexie.core.paint.PaintFaceMath;
import willow.train.hexie.core.paint.PaintImageCodec;
import willow.train.hexie.core.util.general.ItemData;

/**
 * Custom 3D item renderer for {@code hexie:free_paint_panel} so Creative Mode inventory presets,
 * hotbar slots, held items, and dropped items display the live custom 6-face pixel livery and thickness.
 *
 * <p>Uses standard Minecraft {@link DynamicTexture} with {@code GL_NEAREST} sampling (no dependency on
 * {@code dev.hexie.renderer.*}, complying with Rule A5 and 10-zone boundaries).</p>
 */
public final class FreePaintPanelItemRenderer extends BlockEntityWithoutLevelRenderer {
    private static final int MAX_CACHED_TEXTURES = 256;

    private static volatile FreePaintPanelItemRenderer instance;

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
    private CachedTex defaultFrontTex;
    private CachedTex defaultBackTex;
    private CachedTex solidWhiteTex;

    private FreePaintPanelItemRenderer() {
        super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
    }

    public static FreePaintPanelItemRenderer getInstance() {
        FreePaintPanelItemRenderer inst = instance;
        if (inst == null) {
            inst = new FreePaintPanelItemRenderer();
            instance = inst;
        }
        return inst;
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext ctx, PoseStack pose,
                             MultiBufferSource buffers, int packedLight, int packedOverlay) {
        FreePaintConfig cfg = FreePaintConfig.DEFAULT;
        if (ItemData.getTagElement(stack, FreePaintConfig.NBT_KEY) != null) {
            cfg = FreePaintConfig.readNbt(ItemData.getTag(stack));
        }

        float minN = cfg.minAlongNormal();
        float maxN = cfg.maxAlongNormal();
        // In GUI slots, center the slab depth around z=0.5 so extreme depthOffset never shifts the icon out of its slot.
        if (ctx == ItemDisplayContext.GUI) {
            float half = (maxN - minN) * 0.5f;
            minN = 0.5f - half;
            maxN = 0.5f + half;
        }

        // Render facing NORTH (-Z) so the standard GUI rotation [24, 212, 0] presents FRONT, TOP, and LEFT/side clearly.
        renderPanelBox(cfg, Direction.NORTH, minN, maxN, pose, buffers, packedLight, packedOverlay, 255, false);
    }

    /**
     * Renders a Free Paint panel in unit-cube local coordinates [0..1]^3 for any facing, thickness, offset,
     * and alpha (supports translucent ghost placement previews as well as opaque item rendering).
     */
    public void renderPanelBox(FreePaintConfig cfg, Direction facing, float minN, float maxN,
                               PoseStack pose, MultiBufferSource buffers,
                               int packedLight, int packedOverlay, int alpha, boolean translucent) {
        PoseStack.Pose lastPose = pose.last();
        Matrix4f mat = lastPose.pose();

        int edgeRgb = cfg.edgeColorRgb();
        int er = (edgeRgb >>> 16) & 0xFF;
        int eg = (edgeRgb >>> 8) & 0xFF;
        int eb = edgeRgb & 0xFF;

        for (PaintFace face : PaintFace.values()) {
            double[] c = PaintFaceMath.localQuadCorners(facing, face, minN, maxN);
            Direction nDir = PaintFaceMath.worldDirection(facing, face);
            float nx = nDir.getStepX();
            float ny = nDir.getStepY();
            float nz = nDir.getStepZ();

            ResourceLocation texLoc;
            int cr = 255, cg = 255, cb = 255;
            float u0 = 0.0f, v0 = 0.0f;
            float u1 = face.maxU(cfg.thickness());
            float v1 = face.maxV(cfg.thickness());

            if (face == PaintFace.FRONT) {
                texLoc = resolveHashOrFallback(cfg.frontHash(), ensureDefaultFront());
            } else if (face == PaintFace.BACK) {
                if (cfg.backMode() == PaintBackMode.DEFAULT_25G_BACK) {
                    texLoc = ensureDefaultBack();
                } else {
                    String bh = cfg.effectiveBackHash();
                    texLoc = resolveHashOrFallback(bh, ensureDefaultBack());
                    if (cfg.backMode() == PaintBackMode.MIRROR_FRONT && !bh.isEmpty()) {
                        u0 = 1.0f;
                        u1 = 0.0f;
                    }
                }
            } else {
                String sideHash = cfg.effectiveHash(face);
                if (!sideHash.isEmpty()) {
                    ResourceLocation sideTex = resolveHashOrNull(sideHash);
                    if (sideTex != null) {
                        texLoc = sideTex;
                    } else {
                        texLoc = ensureSolidWhite();
                        cr = er; cg = eg; cb = eb;
                        u1 = 1.0f; v1 = 1.0f;
                    }
                } else {
                    texLoc = ensureSolidWhite();
                    cr = er; cg = eg; cb = eb;
                    u1 = 1.0f; v1 = 1.0f;
                }
            }

            if (texLoc == null) continue;
            RenderType rt = translucent
                    ? RenderType.entityTranslucent(texLoc)
                    : RenderType.entityCutoutNoCull(texLoc);
            VertexConsumer vc = buffers.getBuffer(rt);
            vc.addVertex(mat, (float) c[0], (float) c[1], (float) c[2])
                    .setColor(cr, cg, cb, alpha).setUv(u0, v0).setOverlay(packedOverlay).setLight(packedLight)
                    .setNormal(lastPose, nx, ny, nz);
            vc.addVertex(mat, (float) c[3], (float) c[4], (float) c[5])
                    .setColor(cr, cg, cb, alpha).setUv(u0, v1).setOverlay(packedOverlay).setLight(packedLight)
                    .setNormal(lastPose, nx, ny, nz);
            vc.addVertex(mat, (float) c[6], (float) c[7], (float) c[8])
                    .setColor(cr, cg, cb, alpha).setUv(u1, v1).setOverlay(packedOverlay).setLight(packedLight)
                    .setNormal(lastPose, nx, ny, nz);
            vc.addVertex(mat, (float) c[9], (float) c[10], (float) c[11])
                    .setColor(cr, cg, cb, alpha).setUv(u1, v0).setOverlay(packedOverlay).setLight(packedLight)
                    .setNormal(lastPose, nx, ny, nz);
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

        CachedTex created = registerDynamicTexture("free_paint_item/h_" + hash, decoded.width(), decoded.argbPixels());
        if (created == null) return null;
        hashTextures.put(hash, created);
        evictIfOversized();
        return created.location();
    }

    private ResourceLocation ensureDefaultFront() {
        if (defaultFrontTex == null) {
            defaultFrontTex = registerDynamicTexture("free_paint_item/default_front",
                    16, PaintImageCodec.generateDefault25GFrontPixels(16));
        }
        return defaultFrontTex != null ? defaultFrontTex.location() : null;
    }

    private ResourceLocation ensureDefaultBack() {
        if (defaultBackTex == null) {
            defaultBackTex = registerDynamicTexture("free_paint_item/default_back",
                    16, PaintImageCodec.generateDefault25GBackPixels(16));
        }
        return defaultBackTex != null ? defaultBackTex.location() : null;
    }

    private ResourceLocation ensureSolidWhite() {
        if (solidWhiteTex == null) {
            solidWhiteTex = registerDynamicTexture("free_paint_item/solid_white", 1, new int[]{0xFFFFFFFF});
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
