package willow.train.hexie.render.item;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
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
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.paint.FreePaintOmniConfig;
import willow.train.hexie.core.paint.FreePaintOmniGeometry;
import willow.train.hexie.core.paint.PaintFace;
import willow.train.hexie.core.paint.PaintImageCodec;
import willow.train.hexie.core.util.general.ItemData;

/**
 * Custom 3D item renderer for {@code hexie:free_paint_omni} (随心涂·万象方块) so Creative Mode presets,
 * hotbar slots, held items, and dropped items display the live custom 6-face textures and exact proportions.
 * Strictly uses standard MC {@link DynamicTexture} (Rule A5 compliant).
 */
public final class FreePaintOmniItemRenderer extends BlockEntityWithoutLevelRenderer {
    private static final int MAX_CACHED_TEXTURES = 256;

    private static volatile FreePaintOmniItemRenderer instance;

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
    private final Map<PaintFace, CachedTex> defaultFaceTextures = new EnumMap<>(PaintFace.class);

    private FreePaintOmniItemRenderer() {
        super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
    }

    public static FreePaintOmniItemRenderer getInstance() {
        FreePaintOmniItemRenderer inst = instance;
        if (inst == null) {
            inst = new FreePaintOmniItemRenderer();
            instance = inst;
        }
        return inst;
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext ctx, PoseStack pose,
                             MultiBufferSource buffers, int packedLight, int packedOverlay) {
        FreePaintOmniConfig cfg = FreePaintOmniConfig.DEFAULT;
        if (ItemData.getTagElement(stack, FreePaintOmniConfig.NBT_KEY) != null) {
            cfg = FreePaintOmniConfig.readNbt(ItemData.getTag(stack));
        }

        // Center the cuboid in the item slot & auto-fit sizes > 16 sixteenths cleanly into the slot
        AABB bounds = FreePaintOmniGeometry.computeLocalBounds(Direction.SOUTH, cfg);
        float maxExtent = (float) Math.max(1.0,
                Math.max(bounds.getXsize(), Math.max(bounds.getYsize(), bounds.getZsize())));
        float cx = (float) ((bounds.minX + bounds.maxX) * 0.5);
        float cy = (float) ((bounds.minY + bounds.maxY) * 0.5);
        float cz = (float) ((bounds.minZ + bounds.maxZ) * 0.5);

        pose.pushPose();
        float scale = 1.0f / maxExtent;
        pose.translate(0.5f, 0.5f, 0.5f);
        pose.scale(scale, scale, scale);
        pose.translate(-cx, -cy, -cz);
        renderOmni(cfg, Direction.SOUTH, pose, buffers, packedLight, packedOverlay, 255, false);
        pose.popPose();
    }

    public void renderOmni(FreePaintOmniConfig cfg, Direction facing,
                           PoseStack pose, MultiBufferSource buffers,
                           int packedLight, int packedOverlay, int alpha, boolean translucent) {
        if (cfg == null) cfg = FreePaintOmniConfig.DEFAULT;
        var quads = FreePaintOmniGeometry.buildQuads(facing, cfg);
        if (quads.isEmpty()) return;

        PoseStack.Pose lastPose = pose.last();
        Matrix4f mat = lastPose.pose();

        for (var q : quads) {
            ResourceLocation texLoc = resolveHashOrFallback(
                    cfg.effectiveHash(q.face()), ensureDefaultFace(q.face()));
            if (texLoc == null) continue;

            RenderType rt = translucent
                    ? RenderType.entityTranslucent(texLoc)
                    : RenderType.entityCutoutNoCull(texLoc);
            VertexConsumer vc = buffers.getBuffer(rt);
            vc.addVertex(mat, q.x0(), q.y0(), q.z0())
                    .setColor(255, 255, 255, alpha).setUv(q.u0(), q.v0()).setOverlay(packedOverlay).setLight(packedLight)
                    .setNormal(lastPose, q.nx(), q.ny(), q.nz());
            vc.addVertex(mat, q.x1(), q.y1(), q.z1())
                    .setColor(255, 255, 255, alpha).setUv(q.u1(), q.v1()).setOverlay(packedOverlay).setLight(packedLight)
                    .setNormal(lastPose, q.nx(), q.ny(), q.nz());
            vc.addVertex(mat, q.x2(), q.y2(), q.z2())
                    .setColor(255, 255, 255, alpha).setUv(q.u2(), q.v2()).setOverlay(packedOverlay).setLight(packedLight)
                    .setNormal(lastPose, q.nx(), q.ny(), q.nz());
            vc.addVertex(mat, q.x3(), q.y3(), q.z3())
                    .setColor(255, 255, 255, alpha).setUv(q.u3(), q.v3()).setOverlay(packedOverlay).setLight(packedLight)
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

        CachedTex created = registerDynamicTexture("free_paint_omni_item/h_" + hash, decoded.width(), decoded.argbPixels());
        if (created == null) return null;
        hashTextures.put(hash, created);
        evictIfOversized();
        return created.location();
    }

    private ResourceLocation ensureDefaultFace(PaintFace face) {
        CachedTex existing = defaultFaceTextures.get(face);
        if (existing != null) return existing.location();
        CachedTex created = registerDynamicTexture(
                "free_paint_omni_item/default_" + face.name().toLowerCase(Locale.ROOT),
                16, FreePaintOmniConfig.generateDefaultPixels(face, 16));
        if (created != null) {
            defaultFaceTextures.put(face, created);
            return created.location();
        }
        return null;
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
