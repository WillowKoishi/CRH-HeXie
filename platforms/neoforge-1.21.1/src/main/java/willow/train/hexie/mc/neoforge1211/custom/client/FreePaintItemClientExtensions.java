package willow.train.hexie.mc.neoforge1211.custom.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import org.joml.Matrix4f;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintNbtCodec;
import willow.train.hexie.mc.neoforge1211.render.InventoryBlockModels;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Pure API-6 Channel D custom item renderer for {@code hexie:free_paint_panel} and
 * {@code hexie:free_paint_roof} so inventory presets, hotbar slots, held items, and dropped items
 * render their real 6-face / 9-slot custom textures and geometry natively via {@link CustomSceneEmitter}.
 */
public final class FreePaintItemClientExtensions {
    private static final long ITEM_GROUP_ID = 0x46504954_00000001L;
    private static final int MAX_ITEM_CACHE = 256;
    private static final Set<String> UPLOADED_ITEM_HASHES = ConcurrentHashMap.newKeySet();
    private static volatile long lastUploadedGen = -1L;

    private record ItemCacheKey(int kind, net.minecraft.nbt.CompoundTag tag, boolean guiSlot, long assetGen) {}
    private record CachedItemRender(Viewport3DRequest request, Matrix4f localTransform) {}
    private static final java.util.Map<ItemCacheKey, CachedItemRender> ITEM_RENDER_CACHE =
            new java.util.LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<ItemCacheKey, CachedItemRender> eldest) {
                    return size() > MAX_ITEM_CACHE;
                }
            };
    private static final Matrix4f SCRATCH_MV = new Matrix4f();
    private static final float[] SCRATCH_MV16 = new float[16];
    private static final float[] SCRATCH_PROJ16 = new float[16];

    private FreePaintItemClientExtensions() {}

    public static IClientItemExtensions panelExtensions() {
        return new IClientItemExtensions() {
            private BlockEntityWithoutLevelRenderer renderer;

            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (renderer == null) {
                    Minecraft mc = Minecraft.getInstance();
                    renderer = new PanelItemRenderer(mc);
                }
                return renderer;
            }
        };
    }

    public static IClientItemExtensions roofExtensions() {
        return new IClientItemExtensions() {
            private BlockEntityWithoutLevelRenderer renderer;

            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (renderer == null) {
                    Minecraft mc = Minecraft.getInstance();
                    renderer = new RoofItemRenderer(mc);
                }
                return renderer;
            }
        };
    }

    public static IClientItemExtensions omniExtensions() {
        return new IClientItemExtensions() {
            private BlockEntityWithoutLevelRenderer renderer;

            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (renderer == null) {
                    Minecraft mc = Minecraft.getInstance();
                    renderer = new OmniItemRenderer(mc);
                }
                return renderer;
            }
        };
    }

    private static long positiveRev(long raw) {
        long masked = raw & 0x7FFF_FFFF_FFFF_FFFFL;
        return masked == 0L ? 1L : masked;
    }

    private static void uploadTexturesIfNeeded(Iterable<String> hashes) {
        var defaultFront = CustomClientAssetCache.default25GFrontRgba();
        long gen = CustomClientAssetCache.generation();
        boolean needBuiltins = lastUploadedGen != gen;
        RenderSubmission.Builder tb = null;
        if (needBuiltins) {
            UPLOADED_ITEM_HASHES.clear();
            tb = RenderSubmission.builder("item_tex_upload", Math.max(1L, gen), 0.0f);
            tb.addDynamicTexture(CustomClientAssetCache.toTextureSpec(
                    CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID, defaultFront));
            tb.addDynamicTexture(CustomClientAssetCache.toTextureSpec(
                    CustomSceneEmitter.DEFAULT_FP_BACK_TEX_ID, CustomClientAssetCache.default25GBackRgba()));
            for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                tb.addDynamicTexture(CustomClientAssetCache.toTextureSpec(
                        CustomSceneEmitter.defaultRoofSlotTexId(slot),
                        CustomClientAssetCache.defaultRoofSlotRgba(slot)));
            }
            for (PaintFace pf : PaintFace.values()) {
                tb.addDynamicTexture(CustomClientAssetCache.toTextureSpec(
                        CustomSceneEmitter.defaultOmniFaceTexId(pf),
                        CustomClientAssetCache.defaultOmniFaceRgba(pf)));
            }
            lastUploadedGen = gen;
        }
        for (String h : hashes) {
            if (h == null || h.isEmpty() || UPLOADED_ITEM_HASHES.contains(h)) continue;
            var rgba = CustomClientAssetCache.rgbaForHash(h);
            if (rgba != null) {
                if (tb == null) tb = RenderSubmission.builder("item_tex_upload", Math.max(1L, gen), 0.0f);
                tb.addDynamicTexture(CustomClientAssetCache.toTextureSpec("paint:" + h, rgba));
                UPLOADED_ITEM_HASHES.add(h);
            }
        }
        if (tb != null) {
            HexieCore.renderer().submit(tb.build());
        }
    }

    private static Viewport3DRequest buildRequest(String reqId, ProceduralMeshSpec mesh, boolean guiSlot) {
        if (mesh == null || mesh.isEmpty()) return null;
        ActionGroupFrame frame = new ActionGroupFrame(
                ITEM_GROUP_ID, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                mesh.revision(), RenderPose.IDENTITY, Optional.empty(),
                List.of(ModelPartRef.of(mesh.geometryId(), "solid")), InstanceParams.DEFAULT);
        Viewport3DRequest.LightingPreset light = guiSlot
                ? Viewport3DRequest.LightingPreset.STUDIO : Viewport3DRequest.LightingPreset.DAYLIGHT;
        return new Viewport3DRequest(
                reqId, Viewport3DRequest.Target.HELD_ITEM, 64, 64,
                2.0, 0.0, 0.0, 40.0, new Vec(0.5, 0.5, 0.5),
                light, List.of(frame), List.of(), List.of(mesh), List.of());
    }

    @SuppressWarnings("deprecation")
    private static Matrix4f guiCorrection(ItemStack stack, ProceduralMeshSpec mesh) {
        var model = Minecraft.getInstance().getItemRenderer().getItemModelShaper().getItemModel(stack);
        return InventoryBlockModels.meshCorrection(model.getTransforms().gui, mesh);
    }

    private static Matrix4f itemMatrix(RenderPose pose) {
        Vec t = pose.translation();
        Vec s = pose.scale();
        return new Matrix4f().translation((float) t.x(), (float) t.y(), (float) t.z())
                .scale((float) s.x(), (float) s.y(), (float) s.z());
    }

    private static void dispatchRequest(CachedItemRender cached, PoseStack poseStack, MultiBufferSource buffers) {
        Viewport3DRequest req = cached.request();
        if (req == null) return;
        if (buffers instanceof MultiBufferSource.BufferSource bs) {
            bs.endBatch();
        }
        SCRATCH_MV.set(RenderSystem.getModelViewMatrix()).mul(poseStack.last().pose());
        if (cached.localTransform() != null) SCRATCH_MV.mul(cached.localTransform());
        SCRATCH_MV.get(SCRATCH_MV16);
        RenderSystem.getProjectionMatrix().get(SCRATCH_PROJ16);
        HexieCore.renderer().renderViewportWithMatrices(req, SCRATCH_MV16, SCRATCH_PROJ16);
    }

    private static final class PanelItemRenderer extends BlockEntityWithoutLevelRenderer {
        PanelItemRenderer(Minecraft mc) {
            super(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels());
        }

        @Override
        public void renderByItem(ItemStack stack, ItemDisplayContext ctx, PoseStack pose,
                                 MultiBufferSource buffers, int packedLight, int packedOverlay) {
            var tag = ItemData.getTagElement(stack, FreePaintNbtCodec.PANEL_NBT_KEY);
            boolean guiSlot = ctx == ItemDisplayContext.GUI;
            long gen = CustomClientAssetCache.generation();
            ItemCacheKey key = new ItemCacheKey(0, tag, guiSlot, gen);
            CachedItemRender cached = ITEM_RENDER_CACHE.get(key);
            if (cached == null) {
                PanelConfig cfg = tag != null ? FreePaintNbtCodec.readPanel(tag) : PanelConfig.DEFAULT;
                uploadTexturesIfNeeded(cfg.allReferencedHashes());
                long rev = positiveRev((cfg.renderSignature() * 31L + gen) ^ (guiSlot ? 0x517cc1b7L : 0L));
                String geomId = "hexie:item_fp_panel:" + Long.toUnsignedString(rev, 16);
                ProceduralMeshSpec mesh = CustomSceneEmitter.buildFreePaintPanelItemMesh(
                        geomId, rev, cfg, guiSlot, h -> CustomClientAssetCache.rgbaForHash(h) != null);
                cached = new CachedItemRender(buildRequest("item_panel", mesh, guiSlot),
                        guiSlot ? guiCorrection(stack, mesh) : null);
                ITEM_RENDER_CACHE.put(new ItemCacheKey(0, tag != null ? tag.copy() : null, guiSlot, gen), cached);
            }
            dispatchRequest(cached, pose, buffers);
        }
    }

    private static final class RoofItemRenderer extends BlockEntityWithoutLevelRenderer {
        RoofItemRenderer(Minecraft mc) {
            super(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels());
        }

        @Override
        public void renderByItem(ItemStack stack, ItemDisplayContext ctx, PoseStack pose,
                                 MultiBufferSource buffers, int packedLight, int packedOverlay) {
            var tag = ItemData.getTagElement(stack, FreePaintNbtCodec.ROOF_NBT_KEY);
            boolean guiSlot = ctx == ItemDisplayContext.GUI;
            long gen = CustomClientAssetCache.generation();
            ItemCacheKey key = new ItemCacheKey(1, tag, guiSlot, gen);
            CachedItemRender cached = ITEM_RENDER_CACHE.get(key);
            if (cached == null) {
                RoofConfig cfg = tag != null ? FreePaintNbtCodec.readRoof(tag) : RoofConfig.DEFAULT;
                uploadTexturesIfNeeded(cfg.allReferencedHashes());
                long rev = positiveRev(CustomSceneEmitter.roofSignature(cfg) * 31L + gen);
                String geomId = "hexie:item_fp_roof:" + Long.toUnsignedString(rev, 16);
                ProceduralMeshSpec mesh = CustomSceneEmitter.buildFreePaintRoofItemMesh(
                        geomId, rev, cfg, h -> CustomClientAssetCache.rgbaForHash(h) != null);
                cached = new CachedItemRender(buildRequest("item_roof", mesh, guiSlot),
                        guiSlot ? guiCorrection(stack, mesh) : itemMatrix(CustomSceneEmitter.buildFreePaintRoofItemPose(cfg, false)));
                ITEM_RENDER_CACHE.put(new ItemCacheKey(1, tag != null ? tag.copy() : null, guiSlot, gen), cached);
            }
            dispatchRequest(cached, pose, buffers);
        }
    }

    private static final class OmniItemRenderer extends BlockEntityWithoutLevelRenderer {
        OmniItemRenderer(Minecraft mc) {
            super(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels());
        }

        @Override
        public void renderByItem(ItemStack stack, ItemDisplayContext ctx, PoseStack pose,
                                 MultiBufferSource buffers, int packedLight, int packedOverlay) {
            var tag = ItemData.getTagElement(stack, FreePaintNbtCodec.OMNI_NBT_KEY);
            boolean guiSlot = ctx == ItemDisplayContext.GUI;
            long gen = CustomClientAssetCache.generation();
            ItemCacheKey key = new ItemCacheKey(2, tag, guiSlot, gen);
            CachedItemRender cached = ITEM_RENDER_CACHE.get(key);
            if (cached == null) {
                OmniConfig cfg = tag != null ? FreePaintNbtCodec.readOmni(tag) : OmniConfig.DEFAULT;
                uploadTexturesIfNeeded(cfg.allReferencedHashes());
                long rev = positiveRev((CustomSceneEmitter.omniSignature(cfg) * 31L + gen) ^ (guiSlot ? 0x6a09e667L : 0L));
                String geomId = "hexie:item_fp_omni:" + Long.toUnsignedString(rev, 16);
                ProceduralMeshSpec mesh = CustomSceneEmitter.buildFreePaintOmniItemMesh(
                        geomId, rev, cfg, guiSlot, h -> CustomClientAssetCache.rgbaForHash(h) != null);
                cached = new CachedItemRender(buildRequest("item_omni", mesh, guiSlot),
                        guiSlot ? guiCorrection(stack, mesh) : itemMatrix(CustomSceneEmitter.buildFreePaintOmniItemPose(cfg, false)));
                ITEM_RENDER_CACHE.put(new ItemCacheKey(2, tag != null ? tag.copy() : null, guiSlot, gen), cached);
            }
            dispatchRequest(cached, pose, buffers);
        }
    }
}
