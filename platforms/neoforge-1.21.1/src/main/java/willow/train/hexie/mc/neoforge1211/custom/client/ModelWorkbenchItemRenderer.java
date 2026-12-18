package willow.train.hexie.mc.neoforge1211.custom.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransform;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchItem;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;
import willow.train.hexie.mc.neoforge1211.render.InventoryBlockModels;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Thin NeoForge 1.21.1 client item renderer for {@code hexie:model_workbench} ("忘了").
 *
 * <p>{@link CustomSceneEmitter#buildWorkbenchItemMesh} normalizes the scene for held items.
 * The GUI additionally fits its rotated silhouette. Empty workbench items or items
 * whose meshes are still loading asynchronously seamlessly render the default baked
 * {@code hexie:model_workbench} icon; loaded scenes render their real auto-fitted 3D custom model
 * via API-6 Channel D ({@link Viewport3DRequest}) with O(1) LRU caching.</p>
 */
public final class ModelWorkbenchItemRenderer extends BlockEntityWithoutLevelRenderer {
    private static final long ITEM_GROUP_ID = 0x57424954_00000001L;
    private static final int MAX_ITEM_CACHE = 256;

    private static final Object CACHE_LOCK = new Object();
    private static final Set<String> UPLOADED_SMOOTH_HASHES = ConcurrentHashMap.newKeySet();
    private static volatile long lastUploadedGen = -1L;
    private static volatile BakedModel defaultBakedModel;
    private static volatile ItemTransform guiTransform = ItemTransform.NO_TRANSFORM;

    private record CacheKey(CustomData customData, long assetGen) {}

    private record CachedEntry(
            boolean hasGeometry,
            @Nullable Viewport3DRequest guiRequest,
            @Nullable Viewport3DRequest worldRequest,
            @Nullable Matrix4f guiCorrection,
            List<String> readyTextureHashes
    ) {
        static final CachedEntry EMPTY = new CachedEntry(false, null, null, null, List.of());
    }

    private static final Map<CacheKey, CachedEntry> ITEM_RENDER_CACHE =
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<CacheKey, CachedEntry> eldest) {
                    return size() > MAX_ITEM_CACHE;
                }
            };

    private static final Matrix4f SCRATCH_MV = new Matrix4f();
    private static final float[] SCRATCH_MV16 = new float[16];
    private static final float[] SCRATCH_PROJ16 = new float[16];

    private ModelWorkbenchItemRenderer(Minecraft mc) {
        super(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels());
    }

    /** Registers the {@link IClientItemExtensions} custom renderer hook for {@code hexie:model_workbench}. */
    public static void registerClientExtensions(RegisterClientExtensionsEvent event) {
        event.registerItem(new IClientItemExtensions() {
            private ModelWorkbenchItemRenderer renderer;

            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (renderer == null) {
                    renderer = new ModelWorkbenchItemRenderer(Minecraft.getInstance());
                }
                return renderer;
            }
        }, NeoForgeCustomRegistries.MODEL_WORKBENCH_ITEM.get());
    }

    /**
     * Wraps {@code hexie:model_workbench}'s inventory {@link BakedModel} so empty or still-loading stacks
     * render the original 2D icon natively, while stacks with ready custom models switch to 3D block
     * display transforms + {@link ModelWorkbenchItemRenderer}.
     */
    public static void onModifyBakingResult(ModelEvent.ModifyBakingResult event) {
        ModelResourceLocation itemModelLoc = ModelResourceLocation.inventory(
                ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "model_workbench"));
        BakedModel missing = event.getModels().get(ModelBakery.MISSING_MODEL_VARIANT);
        BakedModel original = event.getModels().get(itemModelLoc);
        if (original == null || original == missing) {
            return;
        }
        defaultBakedModel = original;
        ItemTransforms blockTransforms = resolve3DBlockTransforms(event.getModels(), missing, original);
        guiTransform = blockTransforms.gui;
        clearCache();
        BakedModel loaded3d = new LoadedWorkbenchBakedModel(original, blockTransforms);
        event.getModels().put(itemModelLoc, new DispatchingWorkbenchBakedModel(original, loaded3d));
    }

    /** Clears transient item mesh &amp; texture upload caches on resource reload or server logout. */
    public static void clearCache() {
        synchronized (CACHE_LOCK) {
            ITEM_RENDER_CACHE.clear();
            UPLOADED_SMOOTH_HASHES.clear();
            lastUploadedGen = -1L;
        }
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext ctx, PoseStack pose,
                             MultiBufferSource buffers, int packedLight, int packedOverlay) {
        long gen = CustomClientAssetCache.generation();
        CachedEntry entry = resolveEntry(stack, gen);
        if (entry == null || !entry.hasGeometry()) {
            renderDefaultFallback(stack, pose, buffers, packedLight, packedOverlay);
            return;
        }
        ensureSmoothTexturesUploaded(entry.readyTextureHashes(), gen);
        Viewport3DRequest req = (ctx == ItemDisplayContext.GUI) ? entry.guiRequest() : entry.worldRequest();
        if (req == null) {
            renderDefaultFallback(stack, pose, buffers, packedLight, packedOverlay);
            return;
        }
        dispatchRequest(req, pose, buffers, ctx == ItemDisplayContext.GUI ? entry.guiCorrection() : null);
    }

    private static CachedEntry resolveEntry(ItemStack stack, long gen) {
        CustomData customData = ModelWorkbenchItem.copiedSceneData(stack);
        if (customData == null) {
            return null;
        }
        CacheKey key = new CacheKey(customData, gen);
        synchronized (CACHE_LOCK) {
            CachedEntry hit = ITEM_RENDER_CACHE.get(key);
            if (hit != null) {
                return hit;
            }
        }
        CachedEntry built = buildEntry(stack, gen);
        synchronized (CACHE_LOCK) {
            ITEM_RENDER_CACHE.put(key, built);
        }
        return built;
    }

    private static CachedEntry buildEntry(ItemStack stack, long gen) {
        SceneConfig cfg = ModelWorkbenchItem.readCopiedScene(stack);
        if (cfg == null || cfg.isEmpty()) {
            return CachedEntry.EMPTY;
        }
        Map<String, WorkbenchMeshData> meshes = new LinkedHashMap<>();
        Set<String> allTexHashes = new LinkedHashSet<>();
        for (WorkbenchModels.Node root : cfg.roots()) {
            collectVisibleAssets(root, 0, meshes, allTexHashes);
        }

        Set<String> readyTexHashes = new LinkedHashSet<>();
        for (String h : allTexHashes) {
            var opaque = CustomClientAssetCache.textureForHash(
                    CustomSceneEmitter.workbenchSmoothTextureId(h, false), h);
            var translucent = CustomClientAssetCache.textureForHash(
                    CustomSceneEmitter.workbenchSmoothTextureId(h, true), h);
            if (opaque != null && translucent != null) {
                readyTexHashes.add(h);
            }
        }

        long readyMask = computeReadyMask(meshes, allTexHashes, readyTexHashes);
        long rev = positiveRev((cfg.renderSignature() * 31L + readyMask) * 31L + gen);
        String geomId = "hexie:item_wb:" + Long.toUnsignedString(rev, 16);

        CustomSceneEmitter.WorkbenchSplitMeshes split = CustomSceneEmitter.buildWorkbenchItemSplitMeshes(
                geomId, rev, cfg,
                h -> meshes.getOrDefault(h, WorkbenchMeshData.EMPTY),
                readyTexHashes::contains);
        if (split.isEmpty()) {
            return CachedEntry.EMPTY;
        }
        Viewport3DRequest guiReq = buildRequest("item_workbench_gui", split, rev, true);
        Viewport3DRequest worldReq = buildRequest("item_workbench_world", split, rev, false);
        ProceduralMeshSpec boundsMesh = combineForBounds(geomId, rev, split);
        return new CachedEntry(true, guiReq, worldReq, InventoryBlockModels.meshCorrection(guiTransform, boundsMesh),
                List.copyOf(readyTexHashes));
    }

    private static void collectVisibleAssets(
            WorkbenchModels.Node node,
            int depth,
            Map<String, WorkbenchMeshData> meshes,
            Set<String> texHashes) {
        if (node == null || !node.visible() || depth > WorkbenchModels.Node.MAX_DEPTH) {
            return;
        }
        String meshHash = node.meshHash();
        if (!node.group() && !meshHash.isEmpty() && !WorkbenchModels.Node.BUILTIN_CUBE_HASH.equals(meshHash)) {
            WorkbenchMeshData mesh = meshes.computeIfAbsent(meshHash, h -> {
                WorkbenchMeshData loaded = CustomClientAssetCache.meshForHash(h);
                return loaded != null ? loaded : WorkbenchMeshData.EMPTY;
            });
            if (!mesh.isEmpty()) {
                texHashes.addAll(mesh.referencedTextureHashes());
            }
        }
        if (!node.textureHash().isEmpty()) {
            texHashes.add(node.textureHash());
        }
        if (depth < WorkbenchModels.Node.MAX_DEPTH) {
            for (WorkbenchModels.Node child : node.children()) {
                collectVisibleAssets(child, depth + 1, meshes, texHashes);
            }
        }
    }

    private static long computeReadyMask(
            Map<String, WorkbenchMeshData> meshes,
            Set<String> allTexHashes,
            Set<String> readyTexHashes) {
        long sig = 0x5742L;
        for (WorkbenchMeshData m : meshes.values()) {
            sig = sig * 31L + (!m.isEmpty() ? 1L : 0L);
        }
        sig = sig * 31L + 2L;
        for (String h : allTexHashes) {
            sig = sig * 31L + (readyTexHashes.contains(h) ? 1L : 0L);
        }
        return sig;
    }

    private static void ensureSmoothTexturesUploaded(List<String> hashes, long gen) {
        if (hashes.isEmpty()) {
            return;
        }
        if (lastUploadedGen != gen) {
            synchronized (CACHE_LOCK) {
                if (lastUploadedGen != gen) {
                    UPLOADED_SMOOTH_HASHES.clear();
                    lastUploadedGen = gen;
                }
            }
        }
        RenderSubmission.Builder tb = null;
        for (int i = 0, n = hashes.size(); i < n; i++) {
            String h = hashes.get(i);
            if (h == null || h.isEmpty() || UPLOADED_SMOOTH_HASHES.contains(h)) {
                continue;
            }
            var opaque = CustomClientAssetCache.textureForHash(
                    CustomSceneEmitter.workbenchSmoothTextureId(h, false), h);
            var translucent = CustomClientAssetCache.textureForHash(
                    CustomSceneEmitter.workbenchSmoothTextureId(h, true), h);
            if (opaque != null && translucent != null) {
                if (tb == null) {
                    tb = RenderSubmission.builder("item_wb_tex_upload", Math.max(1L, gen), 0.0f);
                }
                tb.addDynamicTexture(opaque);
                tb.addDynamicTexture(translucent);
                UPLOADED_SMOOTH_HASHES.add(h);
            }
        }
        if (tb != null) {
            HexieCore.renderer().submit(tb.build());
        }
    }

    private static ProceduralMeshSpec combineForBounds(String geomId, long rev,
                                                       CustomSceneEmitter.WorkbenchSplitMeshes split) {
        if (!split.hasLamps()) {
            return split.normalMesh();
        }
        java.util.ArrayList<ProceduralMeshSpec.Tri> all = new java.util.ArrayList<>();
        if (split.normalMesh() != null && !split.normalMesh().isEmpty()) {
            all.addAll(split.normalMesh().triangles());
        }
        for (CustomSceneEmitter.WorkbenchLampBucket lb : split.lampBuckets()) {
            if (!lb.mesh().isEmpty()) {
                all.addAll(lb.mesh().triangles());
            }
        }
        return new ProceduralMeshSpec(geomId, rev, all);
    }

    private static Viewport3DRequest buildRequest(String reqId, CustomSceneEmitter.WorkbenchSplitMeshes split,
                                                  long rev, boolean guiSlot) {
        java.util.ArrayList<ModelPartRef> parts = new java.util.ArrayList<>(1 + split.lampBuckets().size());
        java.util.ArrayList<ProceduralMeshSpec> procMeshes = new java.util.ArrayList<>(1 + split.lampBuckets().size());
        if (split.normalMesh() != null && !split.normalMesh().isEmpty()) {
            procMeshes.add(split.normalMesh());
            parts.add(ModelPartRef.of(split.normalMesh().geometryId(), "solid"));
        }
        for (CustomSceneEmitter.WorkbenchLampBucket lb : split.lampBuckets()) {
            if (lb.mesh().isEmpty()) continue;
            procMeshes.add(lb.mesh());
            parts.add(new ModelPartRef(lb.mesh().geometryId(), "solid", RenderPose.IDENTITY, lb.litParams()));
        }
        ActionGroupFrame frame = new ActionGroupFrame(
                ITEM_GROUP_ID, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                rev, RenderPose.IDENTITY, Optional.empty(),
                parts, InstanceParams.DEFAULT);
        Viewport3DRequest.LightingPreset light = guiSlot
                ? Viewport3DRequest.LightingPreset.STUDIO
                : Viewport3DRequest.LightingPreset.DAYLIGHT;
        return new Viewport3DRequest(
                reqId, Viewport3DRequest.Target.HELD_ITEM, 64, 64,
                2.0, 0.0, 0.0, 40.0, new Vec(0.5, 0.5, 0.5),
                light, List.of(frame), List.of(), procMeshes, List.of());
    }

    private static void dispatchRequest(Viewport3DRequest req, PoseStack poseStack, MultiBufferSource buffers,
                                        @Nullable Matrix4f guiCorrection) {
        if (buffers instanceof MultiBufferSource.BufferSource bs) {
            bs.endBatch();
        }
        SCRATCH_MV.set(RenderSystem.getModelViewMatrix()).mul(poseStack.last().pose());
        if (guiCorrection != null) SCRATCH_MV.mul(guiCorrection);
        SCRATCH_MV.get(SCRATCH_MV16);
        RenderSystem.getProjectionMatrix().get(SCRATCH_PROJ16);
        HexieCore.renderer().renderViewportWithMatrices(req, SCRATCH_MV16, SCRATCH_PROJ16);
    }

    private static void renderDefaultFallback(ItemStack stack, PoseStack pose,
                                              MultiBufferSource buffers, int packedLight, int packedOverlay) {
        BakedModel fallback = defaultBakedModel;
        Minecraft mc = Minecraft.getInstance();
        if (fallback == null || mc == null) {
            return;
        }
        for (BakedModel pass : fallback.getRenderPasses(stack, true)) {
            for (RenderType type : pass.getRenderTypes(stack, true)) {
                VertexConsumer vc = ItemRenderer.getFoilBufferDirect(buffers, type, true, stack.hasFoil());
                mc.getItemRenderer().renderModelLists(pass, stack, packedLight, packedOverlay, pose, vc);
            }
        }
    }

    private static long positiveRev(long raw) {
        long masked = raw & 0x7FFF_FFFF_FFFF_FFFFL;
        return masked == 0L ? 1L : masked;
    }

    @SuppressWarnings("deprecation")
    private static ItemTransforms resolve3DBlockTransforms(
            Map<ModelResourceLocation, BakedModel> models,
            BakedModel missing,
            BakedModel fallback) {
        BakedModel stone = models.get(ModelResourceLocation.inventory(
                ResourceLocation.withDefaultNamespace("stone")));
        if (stone != null && stone != missing) {
            return stone.getTransforms();
        }
        BakedModel panel = models.get(ModelResourceLocation.inventory(
                ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "free_paint_panel")));
        if (panel != null && panel != missing) {
            return panel.getTransforms();
        }
        return fallback.getTransforms();
    }

    /** Routes empty/loading stacks to the original 2D baked model and ready scenes to {@link LoadedWorkbenchBakedModel}. */
    private static final class DispatchingWorkbenchBakedModel extends BakedModelWrapper<BakedModel> {
        private final ItemOverrides overrides;

        DispatchingWorkbenchBakedModel(BakedModel original, BakedModel loaded3d) {
            super(original);
            this.overrides = new ItemOverrides() {
                @Override
                public @Nullable BakedModel resolve(BakedModel model, ItemStack stack,
                                                    @Nullable ClientLevel level,
                                                    @Nullable LivingEntity entity, int seed) {
                    if (ModelWorkbenchItem.copiedSceneData(stack) != null) {
                        CachedEntry entry = resolveEntry(stack, CustomClientAssetCache.generation());
                        if (entry != null && entry.hasGeometry()) {
                            return loaded3d;
                        }
                    }
                    return originalModel.getOverrides().resolve(originalModel, stack, level, entity, seed);
                }
            };
        }

        @Override
        public ItemOverrides getOverrides() {
            return overrides;
        }
    }

    /** Custom-renderer marker model applying standard 3D block transforms for loaded workbench items. */
    private static final class LoadedWorkbenchBakedModel extends BakedModelWrapper<BakedModel> {
        private final ItemTransforms blockTransforms;

        LoadedWorkbenchBakedModel(BakedModel original, ItemTransforms blockTransforms) {
            super(original);
            this.blockTransforms = blockTransforms;
        }

        @Override
        public boolean isCustomRenderer() {
            return true;
        }

        @Override
        public boolean isGui3d() {
            return true;
        }

        @Override
        public boolean usesBlockLight() {
            return true;
        }

        @SuppressWarnings("deprecation")
        @Override
        public ItemTransforms getTransforms() {
            return blockTransforms;
        }

        @Override
        public BakedModel applyTransform(ItemDisplayContext context, PoseStack poseStack, boolean applyLeftHandTransform) {
            blockTransforms.getTransform(context).apply(applyLeftHandTransform, poseStack);
            return this;
        }
    }
}
