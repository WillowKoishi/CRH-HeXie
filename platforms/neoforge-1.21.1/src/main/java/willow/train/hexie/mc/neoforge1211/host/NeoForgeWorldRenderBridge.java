package willow.train.hexie.mc.neoforge1211.host;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.emitter.BlockLightInspector;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.AssetAvailability;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.HandleLookup;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.MountedDisplayLayout;
import willow.train.hexie.animation.emitter.WorldVisualEmitter;
import willow.train.hexie.animation.emitter.WorldVisualEmitter.WorldBogey;
import willow.train.hexie.animation.emitter.WorldVisualEmitter.WorldCell;
import willow.train.hexie.animation.graph.CarriageRenderEmitter;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.picking.PickableTarget;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.builder.archive.CrhArchive;
import willow.train.hexie.builder.archive.CrhArchiveCodec;
import willow.train.hexie.builder.carrier.DeployAndPickupService;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.custom.sticker.StickerData;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.builder.BuilderNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.builder.CarriageAssemblyBenchBlockEntity;
import willow.train.hexie.mc.neoforge1211.builder.HarmonyMediaItem;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.custom.CustomStickerItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintNbtCodec;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlockItem;
import willow.train.hexie.mc.neoforge1211.custom.ModelWorkbenchBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.client.CrhPanelStorage;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.custom.client.FreePlaceClientController;
import willow.train.hexie.mc.neoforge1211.custom.client.ModelWorkbenchScreen;
import willow.train.hexie.mc.neoforge1211.custom.client.StickerClientController;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowPrefabBridge;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
import willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeBlockLightInspector;
import willow.train.hexie.mc.neoforge1211.signage.PanelDisplayMount;
import willow.train.hexie.mc.neoforge1211.signage.PassengerDisplayPanel;
import willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelGlassOverlay;
import willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelModels;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabClientController;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeHexieServerState;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.packs.crh2a.Crh2aPack;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.OpeningCutoutSubmission;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.track.engine.DirectedEdge;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.graph.TrackNetwork;
import willow.train.hexie.track.graph.TrackRoute;
import willow.train.hexie.traincontrol.cab.CabCaptureController;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.HandleState;

/**
 * Thin MC 1.21.1 client world driver converting loaded chunk BlockEntities strictly via Z0
 * {@link BlockEntityPayloadCodec} into {@code :core} {@link WorldVisualEmitter} snapshots
 * ({@link RenderSubmission#SOURCE_WORLD} + {@link RenderSubmission#SOURCE_WORLD_ANIM}), while
 * driving independent placement ghost previews under {@link RenderSubmission#SOURCE_PREVIEW}.
 *
 * <p>ZERO {@code dev.hexie.renderer.*}, ZERO {@code BlockEntityRenderer}, ZERO {@code VertexConsumer},
 * ZERO {@code VisualCellNbtDecoder}, ZERO {@code ChunkEvent.Unload} cache eviction (Override #3).
 */
public final class NeoForgeWorldRenderBridge {
    private static final long GROUP_GHOST_PREVIEW = 0x57500000_00000001L;
    private static final long GROUP_MEDIA_PREVIEW_BASE = 0x57500000_00000100L;
    private static final long GROUP_WORLD_DECAL_PREFIX = 0x48584400_00000000L;
    private static final String SOURCE_WORLD_DECALS = "world_decals";
    private static final String GIZMO_FREEPLACE_GRID = "hexie:freeplace_grid";
    private static final String GIZMO_MEDIA_DEPLOY = "hexie:media_deploy_preview";

    private record CachedWorldDecalChunk(
            long groupId,
            long signature,
            long structureRev,
            boolean allNeighborsLoaded,
            boolean allImagesReady,
            List<ModelPartRef> hostParts,
            List<ProceduralMeshSpec> fpMeshes,
            List<OpeningCutoutSubmission> openings,
            Map<String, DynamicTextureSpec> textures) {}

    private final AtomicLong nextWorldDecalGroupId = new AtomicLong(GROUP_WORLD_DECAL_PREFIX + 1L);
    private final Map<Long, CachedWorldDecalChunk> worldDecalChunks = new HashMap<>();
    private final WorldVisualIndex visualIndex = new WorldVisualIndex();
    private final ModelCaptureQueue captureQueue = new ModelCaptureQueue();
    private boolean worldDecalsSubmitted = false;
    private long lastWorldDecalsSubmissionSig = Long.MIN_VALUE;
    private long lastStickerPreviewSig = Long.MIN_VALUE;
    private long lastFreePaintPreviewSig = Long.MIN_VALUE;

    private record CachedDeployPreviewCar(
            double halfLengthFront,
            double halfLengthRear,
            double minX, double maxX,
            double minY, double maxY,
            double floorOffset,
            boolean reversedInConsist,
            List<ModelPartRef> ghostParts) {}

    private record CachedDeployPreview(String key, List<CachedDeployPreviewCar> cars) {}
    private volatile CachedDeployPreview cachedMediaPreview;
    private int activeMediaPreviewCarCount = 0;

    private static final HandleLookup WORLD_HANDLE_LOOKUP = (trainId, carriageId, cell, stateData) -> {
        if (cell != null) {
            Optional<HandleState> synced = NeoForgeCabClientController.syncedHandleStateForCab(
                    CabCaptureController.NO_CARRIAGE, cell);
            if (synced.isEmpty()) {
                Minecraft mc = Minecraft.getInstance();
                ClientLevel level = mc != null ? mc.level : null;
                if (level != null) {
                    UUID benchTrainId = CabServerSessionManager.ConsoleKey.benchTrainId(
                            level.dimension().location().toString(), cell);
                    synced = NeoForgeCabClientController.syncedHandleStateForCab(benchTrainId, cell);
                }
            }
            if (synced.isPresent()) {
                return synced.get();
            }
        }
        return CarriageDynamicVisualEmitter.handleStateFromCellData(stateData);
    };

    private static final AssetAvailability ASSET_AVAILABILITY = new AssetAvailability() {
        @Override
        public boolean hasTexture(String hash) {
            return CustomClientAssetCache.rgbaForHash(hash) != null;
        }

        @Override
        public WorkbenchMeshData meshForHash(String hash) {
            return CustomClientAssetCache.meshForHash(hash);
        }

        @Override
        public long assetGeneration() {
            return CustomClientAssetCache.generation();
        }

        @Override
        public DynamicTextureSpec textureSpec(String textureId, String hash) {
            CustomClientAssetCache.DecodedRgba rgba = CustomClientAssetCache.rgbaForHash(hash);
            if (rgba == null) {
                if (textureId != null && textureId.startsWith("decal:") && hash != null && !hash.isEmpty()) {
                    CustomClientAssetCache.requestMissingStickerHash(hash);
                }
                return null;
            }
            if (textureId != null && textureId.startsWith(CustomSceneEmitter.WORKBENCH_SMOOTH_TRANSLUCENT_PREFIX)) {
                return CustomClientAssetCache.toWorkbenchSmoothTextureSpec(textureId, hash, rgba, true);
            }
            if (textureId != null && textureId.startsWith(CustomSceneEmitter.WORKBENCH_SMOOTH_OPAQUE_PREFIX)) {
                return CustomClientAssetCache.toWorkbenchSmoothTextureSpec(textureId, hash, rgba, false);
            }
            return CustomClientAssetCache.toTextureSpec(textureId, rgba);
        }

        @Override
        public Map<String, DynamicTextureSpec> builtinDefaultTextures() {
            return CustomClientAssetCache.cachedBuiltinDefaultTextureSpecs();
        }
    };

    private record CachedWorldChunk(
            long lastScanTick,
            List<WorldCell> cells,
            List<PassengerPanelGlassOverlay.StaticEntry> displayGlass,
            List<StickerEntry> stickers,
            List<GizmoOverlaySubmission> benchGizmos,
            List<String> benchChannels,
            BlockPos workbenchDraftPos) {
        boolean isEmpty() {
            return cells.isEmpty() && displayGlass.isEmpty() && stickers.isEmpty()
                    && benchGizmos.isEmpty() && workbenchDraftPos == null;
        }

        boolean sameContent(CachedWorldChunk other) {
            return other != null
                    && cells.equals(other.cells)
                    && displayGlass.equals(other.displayGlass)
                    && stickers.equals(other.stickers)
                    && benchGizmos.equals(other.benchGizmos)
                    && Objects.equals(workbenchDraftPos, other.workbenchDraftPos);
        }
    }

    private static final int POPULATED_CHUNKS_BUDGET_PER_TICK = 4;

    private final Map<Long, CachedWorldChunk> chunkScanCache = new HashMap<>();
    private final Set<Long> populatedChunkKeys = new LinkedHashSet<>();
    private final Set<Long> dirtyChunkKeys = new HashSet<>();
    private final List<Long> populatedSweepScratch = new ArrayList<>();
    private int populatedSweepCursor = 0;
    private final Set<String> activeBenchGizmoChannels = new HashSet<>();
    private HexieV3NeoForgeRenderConsumer renderConsumer;
    private WorldVisualEmitter worldEmitter;
    private BlockPos activeWorkbenchDraftPos;
    private long lastDraftMeshRev = Long.MIN_VALUE;
    private long lastAssetGenForCutout = -1L;
    private long tickCounter = 0L;
    private long animFrameCounter = 0L;
    private boolean previewActive = false;
    private int lastWorldScanCx = Integer.MIN_VALUE;
    private int lastWorldScanCz = Integer.MIN_VALUE;
    private int lastWorldScanRadius = -1;
    private long lastWorldScanTick = Long.MIN_VALUE;
    private long lastFullWorldRefreshTick = Long.MIN_VALUE;
    private long lastWorldScanSectionRev = Long.MIN_VALUE;
    private long lastWorldScanAssetGen = Long.MIN_VALUE;
    private List<WorldCell> cachedWorldSnapshot = List.of();
    private List<StickerEntry> cachedFreePaintStickers = List.of();
    private List<BogeyAttachmentPayload> cachedAttachedBogeys = List.of();
    private List<GizmoOverlaySubmission> cachedBenchGizmos = List.of();

    public void install(HexieV3NeoForgeRenderConsumer consumer) {
        this.renderConsumer = consumer;
        this.worldEmitter = new WorldVisualEmitter(
                NeoForgeWorldRenderBridge::isRainingAt,
                WORLD_HANDLE_LOOKUP,
                ASSET_AVAILABILITY,
                consumer.partTriangleSource(),
                this::resolveMountedDisplayLayout);
        consumer.registerProceduralBlockCutout(this::tryBuildFreePaintCutoutMesh);
        consumer.registerFrameCollector(this::onRenderFrame);
        NeoForge.EVENT_BUS.addListener(this::onClientTick);
        NeoForge.EVENT_BUS.addListener(this::onClientChunkLoad);
        NeoForge.EVENT_BUS.addListener(this::onClientChunkUnload);
        NeoForge.EVENT_BUS.addListener(this::onClientAttackInput);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ev) -> clearState());
    }

    private void onClientChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ClientLevel && event.getChunk() instanceof LevelChunk chunk) {
            dirtyChunkKeys.add(chunk.getPos().toLong());
        }
    }

    /** Updates ONLY the chunk-BE scan index on unload; NEVER evicts renderer/sticker GPU caches. */
    private void onClientChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel && event.getChunk() instanceof LevelChunk chunk) {
            long key = chunk.getPos().toLong();
            CachedWorldChunk prev = chunkScanCache.remove(key);
            populatedChunkKeys.remove(key);
            if (prev != null && !prev.isEmpty()) {
                for (WorldCell wc : prev.cells()) {
                    visualIndex.unregisterNode(BlockPos.asLong(wc.cell().x(), wc.cell().y(), wc.cell().z()));
                }
                dirtyChunkKeys.add(key);
            }
        }
    }

    private void onClientAttackInput(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isAttack()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null) return;
        ItemStack main = mc.player.getMainHandItem();
        ItemStack off = mc.player.getOffhandItem();
        ItemStack held = ItemStack.EMPTY;
        boolean useOffhand = false;
        if (main.getItem() instanceof HarmonyMediaItem m && m.isLoadedOrPrefab(main)) {
            held = main;
        } else if (off.getItem() instanceof HarmonyMediaItem m && m.isLoadedOrPrefab(off)) {
            held = off;
            useOffhand = true;
        }
        if (held.isEmpty()) return;
        event.setCanceled(true);
        event.setSwingHand(true);
        boolean reversed = HarmonyMediaItem.toggleDeployReversed(held);
        mc.player.playSound(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK.value(), 0.55f, reversed ? 0.9f : 1.15f);
        mc.player.displayClientMessage(
                net.minecraft.network.chat.Component.translatable(reversed
                        ? "gui.hexie.media.deploy_direction.reversed"
                        : "gui.hexie.media.deploy_direction.forward"),
                true);
        BuilderNetworkHandlers.sendMediaFlipDeploy(useOffhand);
    }

    public void onResourceReload() {
        visualIndex.clear();
        captureQueue.clear();
        lastDraftMeshRev = Long.MIN_VALUE;
        chunkScanCache.clear();
        populatedChunkKeys.clear();
        dirtyChunkKeys.clear();
        populatedSweepCursor = 0;
        lastFullWorldRefreshTick = Long.MIN_VALUE;
        lastWorldScanTick = Long.MIN_VALUE;
        worldDecalChunks.clear();
        lastWorldDecalsSubmissionSig = Long.MIN_VALUE;
        lastStickerPreviewSig = Long.MIN_VALUE;
        if (worldEmitter != null) {
            worldEmitter.onResourceReload();
        }
        PassengerPanelGlassOverlay.onResourceReload();
    }

    public void clearState() {
        if (worldEmitter != null) {
            worldEmitter.clear();
        }
        visualIndex.clear();
        captureQueue.clear();
        willow.train.hexie.render.scene.SceneTxnQueue.clearAll();
        CrhPanelStorage.clearSessionUploads();
        chunkScanCache.clear();
        populatedChunkKeys.clear();
        dirtyChunkKeys.clear();
        populatedSweepScratch.clear();
        populatedSweepCursor = 0;
        activeBenchGizmoChannels.clear();
        activeWorkbenchDraftPos = null;
        lastDraftMeshRev = Long.MIN_VALUE;
        lastAssetGenForCutout = -1L;
        previewActive = false;
        cachedMediaPreview = null;
        activeMediaPreviewCarCount = 0;
        worldDecalChunks.clear();
        worldDecalsSubmitted = false;
        lastWorldDecalsSubmissionSig = Long.MIN_VALUE;
        lastStickerPreviewSig = Long.MIN_VALUE;
        lastWorldScanCx = Integer.MIN_VALUE;
        lastWorldScanCz = Integer.MIN_VALUE;
        lastWorldScanRadius = -1;
        lastWorldScanTick = Long.MIN_VALUE;
        lastFullWorldRefreshTick = Long.MIN_VALUE;
        cachedWorldSnapshot = List.of();
        cachedFreePaintStickers = List.of();
        cachedAttachedBogeys = List.of();
        cachedBenchGizmos = List.of();
        PassengerPanelGlassOverlay.clear();
        HexieCore.renderer().clearAll();
    }

    private ProceduralMeshSpec tryBuildFreePaintCutoutMesh(BlockAndTintGetter region, BlockPos pos,
                                                           BlockState state, RenderType layer) {
        if (layer != RenderType.solid() && layer != RenderType.cutout()) return null;
        if (state.getBlock() instanceof FreePaintPanelBlock
                && region.getBlockEntity(pos) instanceof FreePaintPanelBlockEntity be) {
            Face facing = NeoForgeLevelBlockSpace.toFace(state.getValue(FreePaintPanelBlock.FACING));
            return CustomSceneEmitter.buildFreePaintPanelMesh(
                    "cutout_fp_" + pos.asLong(), 1L, pos.getX(), pos.getY(), pos.getZ(),
                    facing, be.config(), h -> CustomClientAssetCache.rgbaForHash(h) != null);
        }
        if (state.getBlock() instanceof FreePaintOmniBlock
                && region.getBlockEntity(pos) instanceof FreePaintOmniBlockEntity be) {
            Face facing = NeoForgeLevelBlockSpace.toFace(state.getValue(FreePaintOmniBlock.FACING));
            return CustomSceneEmitter.buildFreePaintOmniMesh(
                    "cutout_fpo_" + pos.asLong(), 1L, pos.getX(), pos.getY(), pos.getZ(),
                    facing, be.config(), h -> CustomClientAssetCache.rgbaForHash(h) != null);
        }
        return null;
    }

    public WorldVisualIndex worldVisualIndex() { return visualIndex; }
    public ModelCaptureQueue modelCaptureQueue() { return captureQueue; }

    private void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null || worldEmitter == null) return;
        tickCounter++;
        captureQueue.pumpOnMcThread();

        long curAssetGen = CustomClientAssetCache.generation();
        if (lastAssetGenForCutout >= 0L && curAssetGen != lastAssetGenForCutout
                && StickerClientController.hasAnyWorldWindows()) {
            StickerClientController.invalidateWorldCutouts();
        }
        lastAssetGenForCutout = curAssetGen;

        int radius = Math.max(2, mc.options.renderDistance().get());
        int cx0 = mc.player.chunkPosition().x;
        int cz0 = mc.player.chunkPosition().z;

        long curSectionRev = renderConsumer != null ? renderConsumer.sectionRevision() : 0L;
        if (renderConsumer != null) {
            renderConsumer.drainDirtyWorldChunks(dirtyChunkKeys);
        }
        boolean firstScan = lastWorldScanTick == Long.MIN_VALUE;
        boolean chunkWindowMoved = cx0 != lastWorldScanCx
                || cz0 != lastWorldScanCz
                || radius != lastWorldScanRadius;
        boolean assetChanged = curAssetGen != lastWorldScanAssetGen;
        boolean sectionChanged = curSectionRev != lastWorldScanSectionRev;
        boolean hasDirtyChunks = !dirtyChunkKeys.isEmpty();
        boolean hasPopulatedSweep = !populatedChunkKeys.isEmpty();

        boolean staticWorldContentChanged = false;
        boolean decalRescanNeeded = firstScan || assetChanged || sectionChanged || hasDirtyChunks;
        int minCx = cx0 - radius;
        int maxCx = cx0 + radius;
        int minCz = cz0 - radius;
        int maxCz = cz0 + radius;

        boolean anyNonEmptyChunkChanged = false;
        if (firstScan || assetChanged || chunkWindowMoved || hasDirtyChunks || hasPopulatedSweep) {
            boolean fullInteriorRefresh = firstScan || assetChanged;
            lastWorldScanCx = cx0;
            lastWorldScanCz = cz0;
            lastWorldScanRadius = radius;
            lastWorldScanAssetGen = curAssetGen;
            lastWorldScanSectionRev = curSectionRev;
            lastWorldScanTick = tickCounter;
            if (fullInteriorRefresh) {
                lastFullWorldRefreshTick = tickCounter;
            }

            // 1. Evict chunks that left the active render-distance window (index only; never evicts GPU caches).
            if (chunkWindowMoved && !chunkScanCache.isEmpty()) {
                var it = chunkScanCache.entrySet().iterator();
                while (it.hasNext()) {
                    var e = it.next();
                    long key = e.getKey();
                    int ecx = ChunkPos.getX(key);
                    int ecz = ChunkPos.getZ(key);
                    if (ecx < minCx || ecx > maxCx || ecz < minCz || ecz > maxCz) {
                        if (!e.getValue().isEmpty()) {
                            anyNonEmptyChunkChanged = true;
                        }
                        populatedChunkKeys.remove(key);
                        it.remove();
                    }
                }
            }

            // 2. Full window scan ONLY on initial load / asset reload; on chunk-window crossing scan ONLY newly entered or dirty chunks!
            if (fullInteriorRefresh || chunkWindowMoved) {
                for (int dx = -radius; dx <= radius; dx++) {
                    int cx = cx0 + dx;
                    for (int dz = -radius; dz <= radius; dz++) {
                        int cz = cz0 + dz;
                        long key = ChunkPos.asLong(cx, cz);
                        CachedWorldChunk prev = chunkScanCache.get(key);
                        if (!fullInteriorRefresh && prev != null && !dirtyChunkKeys.contains(key)) {
                            continue;
                        }
                        if (rescanSingleWorldChunk(level, cx, cz, key, prev)) {
                            anyNonEmptyChunkChanged = true;
                        }
                    }
                }
                dirtyChunkKeys.clear();
            } else {
                // 3. Bounded event-driven dirty chunk refresh (max 12/tick so bursts never stall a frame).
                if (hasDirtyChunks) {
                    int dirtyDone = 0;
                    var dit = dirtyChunkKeys.iterator();
                    while (dit.hasNext() && dirtyDone < 12) {
                        long key = dit.next();
                        dit.remove();
                        int cx = ChunkPos.getX(key);
                        int cz = ChunkPos.getZ(key);
                        if (cx < minCx || cx > maxCx || cz < minCz || cz > maxCz) {
                            continue;
                        }
                        if (rescanSingleWorldChunk(level, cx, cz, key, chunkScanCache.get(key))) {
                            anyNonEmptyChunkChanged = true;
                        }
                        dirtyDone++;
                    }
                }

                // 4. Bounded silent-BE-NBT trickle (every 2 ticks, max 2 already-populated HeXie chunks; ZERO empty chunks!).
                if ((tickCounter & 1L) == 0L && !populatedChunkKeys.isEmpty()) {
                    populatedSweepScratch.clear();
                    populatedSweepScratch.addAll(populatedChunkKeys);
                    int total = populatedSweepScratch.size();
                    int budget = Math.min(2, total);
                    if (populatedSweepCursor >= total) populatedSweepCursor = 0;
                    for (int i = 0; i < budget; i++) {
                        long key = populatedSweepScratch.get(populatedSweepCursor);
                        populatedSweepCursor++;
                        if (populatedSweepCursor >= total) populatedSweepCursor = 0;
                        int cx = ChunkPos.getX(key);
                        int cz = ChunkPos.getZ(key);
                        if (cx < minCx || cx > maxCx || cz < minCz || cz > maxCz) {
                            continue;
                        }
                        if (rescanSingleWorldChunk(level, cx, cz, key, chunkScanCache.get(key))) {
                            anyNonEmptyChunkChanged = true;
                        }
                    }
                }
            }

            List<BogeyAttachmentPayload> attachedBogeys = new ArrayList<>();
            willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore.collectClientEntriesInRange(
                    cx0, cz0, radius, attachedBogeys);
            boolean attachedBogeysChanged = !attachedBogeys.equals(cachedAttachedBogeys);

            if (firstScan || assetChanged || anyNonEmptyChunkChanged || attachedBogeysChanged) {
                decalRescanNeeded = true;
                List<WorldCell> snapshot = new ArrayList<>();
                List<PassengerPanelGlassOverlay.StaticEntry> displayGlassEntries = new ArrayList<>();
                Map<UUID, StickerEntry> stickers = new LinkedHashMap<>();
                List<GizmoOverlaySubmission> benchGizmos = new ArrayList<>();
                Set<String> seenBenchGizmos = new HashSet<>();
                BlockPos foundWorkbenchDraft = null;

                for (Long popKey : populatedChunkKeys) {
                    CachedWorldChunk cc = chunkScanCache.get(popKey);
                    if (cc == null || cc.isEmpty()) continue;
                    if (!cc.cells().isEmpty()) snapshot.addAll(cc.cells());
                    if (!cc.displayGlass().isEmpty()) displayGlassEntries.addAll(cc.displayGlass());
                    for (StickerEntry se : cc.stickers()) {
                        stickers.putIfAbsent(se.id(), se);
                    }
                    if (!cc.benchGizmos().isEmpty()) benchGizmos.addAll(cc.benchGizmos());
                    if (!cc.benchChannels().isEmpty()) seenBenchGizmos.addAll(cc.benchChannels());
                    if (foundWorkbenchDraft == null && cc.workbenchDraftPos() != null) {
                        foundWorkbenchDraft = cc.workbenchDraftPos();
                    }
                }

                activeWorkbenchDraftPos = foundWorkbenchDraft;
                PassengerPanelGlassOverlay.updateStaticEntries(displayGlassEntries);

                for (String staleCh : activeBenchGizmoChannels) {
                    if (!seenBenchGizmos.contains(staleCh)) {
                        benchGizmos.add(new GizmoOverlaySubmission(
                                staleCh, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of()));
                    }
                }
                activeBenchGizmoChannels.clear();
                activeBenchGizmoChannels.addAll(seenBenchGizmos);

                List<StickerEntry> nextStickers = stickers.isEmpty() ? List.of() : new ArrayList<>(stickers.values());
                staticWorldContentChanged = firstScan
                        || assetChanged
                        || !snapshot.equals(cachedWorldSnapshot)
                        || !nextStickers.equals(cachedFreePaintStickers)
                        || attachedBogeysChanged
                        || !benchGizmos.equals(cachedBenchGizmos);

                if (staticWorldContentChanged) {
                    cachedWorldSnapshot = snapshot;
                    cachedFreePaintStickers = nextStickers;
                    cachedAttachedBogeys = attachedBogeys;
                    cachedBenchGizmos = benchGizmos;
                }
            }
        }

        // Use level.getGameTime() so timestamped world animations (crh1a_head nose cover, rescue knuckles)
        // match the exact world epoch stamped by server/world BlockEntities!
        long worldGameTime = level.getGameTime();
        if (staticWorldContentChanged) {
            Vec camera = cameraVec(mc);
            HexieCore.renderer().submit(worldEmitter.emitStaticWorldTick(
                    worldGameTime, cachedWorldSnapshot, cachedFreePaintStickers, cachedAttachedBogeys, cachedBenchGizmos, camera));
        } else {
            // Still advance 20 Hz animation chasers for world doors, couplers, wipers, consoles & fence doors every tick!
            worldEmitter.tickAnimatedWorldBlocks(worldGameTime);
        }
        if (decalRescanNeeded || (chunkWindowMoved && !StickerClientController.allDecals().isEmpty())) {
            emitWorldSurfaceProjectedDecals(level, cx0, cz0, radius);
        }
        emitWorldPlacementPreview(mc, level);
    }

    private boolean rescanSingleWorldChunk(ClientLevel level, int cx, int cz, long key, CachedWorldChunk prev) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        if (chunk == null) {
            if (prev != null) {
                chunkScanCache.remove(key);
                populatedChunkKeys.remove(key);
                return !prev.isEmpty();
            }
            return false;
        }
        if (chunk.getBlockEntities().isEmpty()) {
            populatedChunkKeys.remove(key);
            if (prev == null) {
                chunkScanCache.put(key, EMPTY_CACHED_CHUNK);
                return false;
            }
            if (!prev.isEmpty()) {
                chunkScanCache.put(key, EMPTY_CACHED_CHUNK);
                return true;
            }
            return false;
        }
        CachedWorldChunk scanned = scanWorldChunk(level, chunk, tickCounter);
        chunkScanCache.put(key, scanned);
        if (prev != null && !prev.cells().isEmpty()) {
            for (WorldCell wc : prev.cells()) {
                visualIndex.unregisterNode(BlockPos.asLong(wc.cell().x(), wc.cell().y(), wc.cell().z()));
            }
        }
        if (scanned.isEmpty()) {
            populatedChunkKeys.remove(key);
            return prev != null && !prev.isEmpty();
        }
        for (WorldCell wc : scanned.cells()) {
            visualIndex.registerNode(BlockPos.asLong(wc.cell().x(), wc.cell().y(), wc.cell().z()), List.of());
        }
        populatedChunkKeys.add(key);
        return prev == null || !scanned.sameContent(prev);
    }

    private static final CachedWorldChunk EMPTY_CACHED_CHUNK = new CachedWorldChunk(
            0L, List.of(), List.of(), List.of(), List.of(), List.of(), null);

    private static CachedWorldChunk scanWorldChunk(ClientLevel level, LevelChunk chunk, long tick) {
        Map<BlockPos, BlockEntity> blockEntities = chunk.getBlockEntities();
        if (blockEntities.isEmpty()) return EMPTY_CACHED_CHUNK;
        List<WorldCell> cells = null;
        List<PassengerPanelGlassOverlay.StaticEntry> displayGlass = null;
        List<StickerEntry> stickers = null;
        List<GizmoOverlaySubmission> benchGizmos = null;
        List<String> benchChannels = null;
        BlockPos workbenchDraft = null;
        for (BlockEntity be : blockEntities.values()) {
            if (be.isRemoved()) continue;
            BlockState state = be.getBlockState();
            if (state.isAir()) continue;
            if (!HexieCore.MOD_ID.equals(
                    state.getBlock().builtInRegistryHolder().key().location().getNamespace())) {
                continue;
            }
            BlockPos pos = be.getBlockPos();

            if (be instanceof CarriageAssemblyBenchBlockEntity benchBe) {
                String ch = "bench_" + pos.asLong();
                if (benchChannels == null) benchChannels = new ArrayList<>(2);
                if (benchGizmos == null) benchGizmos = new ArrayList<>(2);
                benchChannels.add(ch);
                benchGizmos.add(benchBe.bench().buildOverlay(ch));
                continue;
            }

            if (be instanceof ModelWorkbenchBlockEntity && ModelWorkbenchScreen.activeEditorDraft(pos) != null) {
                workbenchDraft = pos.immutable();
                continue;
            }

            BlockStateData stateData = toBlockStateData(level, state, be);
            if (stateData.isAir()) continue;

            if (PassengerDisplayPanel.supports(state.getBlock())
                    && PassengerDisplayPanel.isRoot(state)
                    && PanelDisplayMount.get(state) != PanelDisplayMount.NONE
                    && !PassengerPanelModels.glass(state).isEmpty()) {
                if (displayGlass == null) displayGlass = new ArrayList<>(2);
                displayGlass.add(new PassengerPanelGlassOverlay.StaticEntry(pos.immutable(), state));
            }

            Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
            List<WorldBogey> supports = resolveHeadMountedBogey(cell, stateData);
            if (cells == null) cells = new ArrayList<>(4);
            cells.add(supports.isEmpty() ? new WorldCell(cell, stateData) : new WorldCell(cell, stateData, supports));

            if (be instanceof FreePaintPanelBlockEntity || be instanceof FreePaintRoofBlockEntity
                    || be instanceof FreePaintOmniBlockEntity) {
                for (StickerEntry se : StickerClientController.worldWindowStickersTouching(pos)) {
                    if (stickers == null) stickers = new ArrayList<>(2);
                    stickers.add(se);
                }
            }
        }
        if (cells == null && displayGlass == null && stickers == null
                && benchGizmos == null && workbenchDraft == null) {
            return EMPTY_CACHED_CHUNK;
        }
        return new CachedWorldChunk(
                tick,
                cells == null ? List.of() : cells,
                displayGlass == null ? List.of() : displayGlass,
                stickers == null ? List.of() : stickers,
                benchGizmos == null ? List.of() : benchGizmos,
                benchChannels == null ? List.of() : benchChannels,
                workbenchDraft);
    }

    /** Per-render-frame smooth partialTick emission; forwards empty {@code SOURCE_WORLD_ANIM} flushes (D3-03). */
    private void onRenderFrame(long frameId, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || worldEmitter == null) return;
        float pt = Float.isFinite(partialTick) ? Math.max(0.0f, Math.min(1.0f, partialTick)) : 0.0f;
        animFrameCounter++;
        worldEmitter.emitAnimatedWorldFrame(animFrameCounter, pt, cameraVec(mc))
                .ifPresent(HexieCore.renderer()::submit);
        if (activeWorkbenchDraftPos != null) {
            emitLiveWorkbenchDraftPreview(activeWorkbenchDraftPos);
        } else if (mc.player != null && mc.player.mayBuild() && mc.screen == null
                && StickerClientController.isHoldingCustomSticker(mc.player)) {
            emitStickerPlacementPreview(mc.level, false);
        }
    }

    private static BlockStateData toBlockStateData(ClientLevel level, BlockState state, BlockEntity be) {
        ResourceLocation rl = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (rl == null) return BlockStateData.AIR;
        BlockId id = new BlockId(rl.getNamespace(), rl.getPath());
        Map<String, String> props;
        if (state.getProperties().isEmpty()) {
            props = Map.of();
        } else {
            props = new LinkedHashMap<>();
            for (Property<?> prop : state.getProperties()) {
                props.put(prop.getName(), propertyValueName(state, prop));
            }
        }
        Optional<CellPayload> payload = BlockEntityPayloadCodec.fromBlockEntity(be, level.registryAccess());
        return new BlockStateData(id, props, payload);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String propertyValueName(BlockState state, Property<T> prop) {
        return prop.getName(state.getValue(prop));
    }

    private static List<WorldBogey> resolveHeadMountedBogey(Cell cell, BlockStateData stateData) {
        if (!(stateData.payload().orElse(null) instanceof HeadCellData.Crh2Head crh2) || !crh2.bogeyEnabled()) {
            return List.of();
        }
        Face face = BlockStateData.parseHorizontalFace(stateData.propertyOrDefault("facing", "north"));
        Cell off = Crh2aPack.headPartOffset(Crh2aPack.HEAD_BOGEY_PART, face);
        int bx = cell.x() + off.x();
        int by = cell.y() + off.y();
        int bz = cell.z() + off.z();
        boolean xAxis = (face == Face.EAST || face == Face.WEST);
        BogeyCellData bd = crh2.bogey();
        String bogeyId = bd.bogeyTypeId().isBlank() ? "hexie:dt206" : bd.bogeyTypeId();
        Point3 shift = BogeyTuning.longitudinalDisplacement(xAxis, bd.longitudinal());
        double floorOffset = bd.floorHeightOffset();
        RenderPose worldPose = RenderPose.rigid(
                new Vec(bx + 0.5 + shift.x(),
                        by + 0.5 + BogeyRenderEmitter.WORLD_BOGEY_MODEL_Y - floorOffset,
                        bz + 0.5 + shift.z()),
                xAxis ? Quat.rotationY(Math.PI * 0.5) : Quat.IDENTITY);
        return List.of(new WorldBogey(bogeyId, bd.reversed(),
                face == Face.SOUTH || face == Face.EAST, worldPose));
    }

    private void emitLiveWorkbenchDraftPreview(BlockPos pos) {
        WorkbenchModels.SceneConfig liveDraft = ModelWorkbenchScreen.activeEditorDraft(pos);
        if (liveDraft == null) {
            activeWorkbenchDraftPos = null;
            clearPreviewIfNeeded();
            return;
        }
        float previewDoor = ModelWorkbenchScreen.activeEditorDoorPreview(pos);
        float doorProg = Float.isFinite(previewDoor) && previewDoor >= 0.0f ? previewDoor : 0.0f;
        RenderSubmission.Builder pb = RenderSubmission.builder(RenderSubmission.SOURCE_PREVIEW, ++animFrameCounter, 0.0f);
        for (String h : liveDraft.referencedAssetHashes()) {
            queueWorkbenchSmoothPair(pb, h);
            WorkbenchMeshData mesh = CustomClientAssetCache.meshForHash(h);
            if (mesh != null) {
                for (String th : mesh.referencedTextureHashes()) {
                    queueWorkbenchSmoothPair(pb, th);
                }
            }
        }
        String geomId = "hexie:ghost_wb_draft:" + pos.asLong();
        long rev = Math.max(1L, liveDraft.renderSignature() * 31L
                + Float.floatToIntBits(doorProg) * 17L + CustomClientAssetCache.generation());
        if (rev != lastDraftMeshRev) {
            pb.addProceduralMesh(CustomSceneEmitter.buildWorkbenchMesh(
                    geomId, rev, liveDraft, doorProg, CustomClientAssetCache::meshForHash,
                    h -> CustomClientAssetCache.rgbaForHash(h) != null));
            lastDraftMeshRev = rev;
        }
        pb.addGroup(new ActionGroupFrame(
                GROUP_GHOST_PREVIEW, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                rev, RenderPose.translated(pos.getX(), pos.getY(), pos.getZ()), Optional.empty(),
                List.of(ModelPartRef.of(geomId, "solid")), InstanceParams.DEFAULT));
        HexieCore.renderer().submit(pb.build());
        previewActive = true;
    }

    private static void queueWorkbenchSmoothPair(RenderSubmission.Builder pb, String hash) {
        CustomClientAssetCache.DecodedRgba rgba = CustomClientAssetCache.rgbaForHash(hash);
        if (rgba == null) return;
        pb.addDynamicTexture(CustomClientAssetCache.toWorkbenchSmoothTextureSpec(
                CustomSceneEmitter.workbenchSmoothTextureId(hash, false), hash, rgba, false));
        pb.addDynamicTexture(CustomClientAssetCache.toWorkbenchSmoothTextureSpec(
                CustomSceneEmitter.workbenchSmoothTextureId(hash, true), hash, rgba, true));
    }

    private void emitWorldPlacementPreview(Minecraft mc, ClientLevel level) {
        if (activeWorkbenchDraftPos != null) {
            emitLiveWorkbenchDraftPreview(activeWorkbenchDraftPos);
            return;
        }
        Player player = mc.player;
        if (player == null || !player.mayBuild() || mc.screen != null) {
            clearPreviewIfNeeded();
            return;
        }
        ItemStack held = resolvePreviewHeldStack(player);
        if (held.isEmpty()) {
            clearPreviewIfNeeded();
            return;
        }
        if (held.getItem() instanceof HarmonyMediaItem) {
            emitMediaDeployPreview(level, player, held);
            return;
        }
        if (held.getItem() instanceof CustomStickerItem) {
            emitStickerPlacementPreview(level, false);
            return;
        }
        if (FreePlaceClientController.isFreePlaceItem(held)) {
            emitFreePlacePreview();
            return;
        }
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK || player.isShiftKeyDown()) {
            clearPreviewIfNeeded();
            return;
        }
        if (held.getItem() instanceof FreePaintPanelBlockItem
                || held.getItem() instanceof FreePaintRoofBlockItem
                || held.getItem() instanceof FreePaintOmniBlockItem) {
            emitFreePaintPreview(level, player, held, hit);
        } else {
            emitNormalPanelExtensionPreview(level, player, held, hit);
        }
    }

    private static ItemStack resolvePreviewHeldStack(Player player) {
        ItemStack main = player.getMainHandItem();
        ItemStack off = player.getOffhandItem();
        if (main.getItem() instanceof CustomStickerItem) return main;
        if (off.getItem() instanceof CustomStickerItem) return off;
        if (isPreviewItem(main)) return main;
        return isPreviewItem(off) ? off : ItemStack.EMPTY;
    }

    private static boolean isPreviewItem(ItemStack stack) {
        return (stack.getItem() instanceof HarmonyMediaItem media && media.isLoadedOrPrefab(stack))
                || stack.getItem() instanceof FreePaintPanelBlockItem
                || stack.getItem() instanceof FreePaintRoofBlockItem
                || stack.getItem() instanceof FreePaintOmniBlockItem
                || stack.getItem() instanceof CustomStickerItem
                || FreePlaceClientController.isFreePlaceItem(stack)
                || PanelExtensionBridge.isExtensible(stack);
    }

    private void emitMediaDeployPreview(ClientLevel level, Player player, ItemStack held) {
        Optional<PickableTarget.Hit> railOpt = NeoForgeRayPickBridge.pickFloatingRail(
                player, DeployAndPickupService.MAX_FLOATING_RAIL_RAYCAST_METERS);
        if (railOpt.isEmpty() || !(railOpt.get().payload() instanceof DeployAndPickupService.RailHit railHit)) {
            clearPreviewIfNeeded();
            return;
        }
        String dimId = level.dimension().location().toString();
        TrackNetwork network = NeoForgeHexieServerState.trackNetwork(dimId);
        if (network == null || railHit.edge() == null || !network.hasEdge(railHit.edge().edgeId())) {
            clearPreviewIfNeeded();
            return;
        }

        boolean deployReversed = HarmonyMediaItem.isDeployReversed(held);
        DirectedEdge origEdge = railHit.edge();
        DirectedEdge effectiveEdge = origEdge;
        double effectiveArc = railHit.arcOffsetMeters();
        if (deployReversed) {
            var flippedDir = origEdge.direction() == willow.train.hexie.track.engine.Direction.FORWARD
                    ? willow.train.hexie.track.engine.Direction.BACKWARD
                    : willow.train.hexie.track.engine.Direction.FORWARD;
            double edgeLen = network.arcLength(origEdge.edgeId()).length();
            effectiveArc = Math.max(0.0, Math.min(edgeLen, edgeLen - effectiveArc));
            effectiveEdge = new DirectedEdge(origEdge.edgeId(), flippedDir);
        }

        TrackNetwork.ConnectedRoute connected = network.buildConnectedRoute(effectiveEdge, effectiveArc, 160.0, 160.0);
        TrackRoute route = connected.route();
        double anchorDist = connected.anchorRouteDistanceM();
        double minD = route.minimumDistance();
        double maxD = route.maximumDistance();

        CachedDeployPreview previewData = resolveDeployPreviewData(held);
        List<CachedDeployPreviewCar> cars = previewData.cars();
        if (cars.isEmpty()) {
            clearPreviewIfNeeded();
            return;
        }

        // Compute carriage center distances along the route matching TrainSimulationWorld.buildRuntimeOnPath
        double[] spacings = new double[cars.size()];
        double totalTrail = cars.get(0).halfLengthRear() + 0.1;
        double leadFront = cars.get(0).halfLengthFront() + 0.1;
        for (int i = 1; i < cars.size(); i++) {
            spacings[i] = cars.get(i - 1).halfLengthRear() + cars.get(i).halfLengthFront();
            totalTrail += spacings[i];
        }
        double cursor = anchorDist;
        double span = maxD - minD;
        boolean fitsTrack = span >= leadFront + totalTrail;
        if (fitsTrack) {
            cursor = Math.max(minD + totalTrail, Math.min(maxD - leadFront, anchorDist));
        } else {
            cursor = Math.max(minD + 0.05, Math.min(maxD - 0.05, anchorDist));
        }

        RenderSubmission.Builder pb = RenderSubmission.builder(RenderSubmission.SOURCE_PREVIEW, tickCounter, 0.0f);
        List<GizmoOverlaySubmission.GizmoPrimitive> gizmos = new ArrayList<>(cars.size() * 6 + 10);
        int ghostTint = fitsTrack ? 0x80B4ECFF : 0x80FF9E8A;
        int boxColor = fitsTrack ? (deployReversed ? 0xE6FFD166 : 0xE666F2A8) : 0xE6FF5555;
        int arrowColor = deployReversed ? 0xFFFFB703 : 0xFF34D399;

        // Rail snap ring marker at the aimed point on track
        Point3 hp = railHit.hitPoint();
        Vec railPt = new Vec(hp.x(), hp.y() + 0.08, hp.z());
        gizmos.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                railPt.add(new Vec(-0.55, 0, 0)), railPt.add(new Vec(0.55, 0, 0)), 0xFFFFFFFF, 2.5f, false));
        gizmos.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                railPt.add(new Vec(0, 0, -0.55)), railPt.add(new Vec(0, 0, 0.55)), 0xFFFFFFFF, 2.5f, false));

        int prevCount = activeMediaPreviewCarCount;
        int emittedCars = 0;
        for (int i = 0; i < cars.size(); i++) {
            CachedDeployPreviewCar car = cars.get(i);
            double dist = cursor;
            if (i > 0) {
                dist = cursor - spacings[i];
                cursor = dist;
            }
            double safeDist = Math.max(minD, Math.min(maxD, dist));
            TrackGeometry.Sample sample = route.sample(safeDist);
            TrackGeometry.Vector sp = sample.position();
            TrackGeometry.Vector tan = sample.tangent();
            double horiz = Math.hypot(tan.x(), tan.z());
            double yawRad = horiz > 1e-6 ? Math.atan2(-tan.x(), -tan.z()) : 0.0;
            double pitchRad = Math.asin(Math.max(-1.0, Math.min(1.0, tan.y())));
            if (car.reversedInConsist()) {
                yawRad += Math.PI;
                pitchRad = -pitchRad;
            }
            double bodyY = sp.y() + (1.5 - BogeyTuning.RAIL_SURFACE_HEIGHT) + car.floorOffset();
            RenderPose carPose = RenderPose.rigid(
                    new Vec(sp.x(), bodyY, sp.z()),
                    Quat.fromEulerYXZ(yawRad, pitchRad, 0.0));

            // 1. Real translucent ghost carriage blocks (when archive is available)
            if (!car.ghostParts().isEmpty()) {
                long gid = GROUP_MEDIA_PREVIEW_BASE + i;
                long rev = Math.max(1L, ((long) previewData.key().hashCode() * 31L) ^ i ^ ghostTint);
                // Put translucent tint on ModelPartRef (not GroupPose.style()) so FullInstancedGeometry
                // GPU compute culling + MDI remains enabled for the entire scene!
                List<ModelPartRef> tintedParts = tintModelParts(car.ghostParts(), InstanceParams.DEFAULT.withTint(ghostTint));
                pb.addGroup(new ActionGroupFrame(
                        gid, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                        rev, carPose, Optional.empty(), tintedParts,
                        InstanceParams.DEFAULT));
                emittedCars = i + 1;
            }

            // 2. Crisp 3D carriage outline wireframe transformed along the track
            double lx0 = car.minX(), lx1 = car.maxX();
            double ly0 = car.minY(), ly1 = car.maxY();
            double lz0 = -car.halfLengthFront(), lz1 = car.halfLengthRear();
            if (car.reversedInConsist()) {
                double tmp = -lz1; lz1 = -lz0; lz0 = tmp;
            }
            addOrientedWireBox(gizmos, carPose, lx0, ly0, lz0, lx1, ly1, lz1, boxColor);

            // 3. Prominent directional FRONT ARROW at the front end of the lead carriage
            if (i == 0) {
                double fwdLen = Math.max(1.8, Math.min(3.5, car.halfLengthFront() * 0.4));
                double arrowZ0 = -car.halfLengthFront() - 0.35;
                double arrowZ1 = arrowZ0 - fwdLen;
                double arrowY = (ly0 + ly1) * 0.5;
                RenderPose leadPose = RenderPose.rigid(
                        new Vec(sp.x(), bodyY, sp.z()),
                        Quat.fromEulerYXZ(horiz > 1e-6 ? Math.atan2(-tan.x(), -tan.z()) : 0.0,
                                Math.asin(Math.max(-1.0, Math.min(1.0, tan.y()))), 0.0));
                Vec aStart = leadPose.transformPoint(new Vec(0.0, arrowY, arrowZ0));
                Vec aTip = leadPose.transformPoint(new Vec(0.0, arrowY, arrowZ1));
                Vec aWingL = leadPose.transformPoint(new Vec(-0.95, arrowY, arrowZ1 + 0.95));
                Vec aWingR = leadPose.transformPoint(new Vec(0.95, arrowY, arrowZ1 + 0.95));
                gizmos.add(GizmoOverlaySubmission.GizmoPrimitive.line(aStart, aTip, arrowColor, 3.5f, false));
                gizmos.add(GizmoOverlaySubmission.GizmoPrimitive.line(aTip, aWingL, arrowColor, 3.5f, false));
                gizmos.add(GizmoOverlaySubmission.GizmoPrimitive.line(aTip, aWingR, arrowColor, 3.5f, false));
            }
        }
        for (int i = emittedCars; i < prevCount; i++) {
            pb.removeGroup(GROUP_MEDIA_PREVIEW_BASE + i);
        }
        activeMediaPreviewCarCount = emittedCars;
        pb.removeGroup(GROUP_GHOST_PREVIEW);
        pb.addGizmoOverlay(new GizmoOverlaySubmission(GIZMO_FREEPLACE_GRID, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of()));
        pb.addGizmoOverlay(new GizmoOverlaySubmission(GIZMO_MEDIA_DEPLOY, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, gizmos));
        HexieCore.renderer().submit(pb.build());
        previewActive = true;
    }

    private CachedDeployPreview resolveDeployPreviewData(ItemStack held) {
        HarmonyMediaItem media = (HarmonyMediaItem) held.getItem();
        StorageMediaRef ref = media.readRef(held);
        String cacheKey;
        if (ref.isLoaded()) {
            cacheKey = "hash:" + ref.archiveHash().hex();
        } else if (HarmonyMediaItem.hasPrefabSchematic(held)) {
            cacheKey = "prefab:" + HarmonyMediaItem.readPrefabTitle(held);
        } else {
            return new CachedDeployPreview("empty", List.of());
        }
        CachedDeployPreview existing = cachedMediaPreview;
        if (existing != null && cacheKey.equals(existing.key())) {
            return existing;
        }
        List<CachedDeployPreviewCar> cars = new ArrayList<>();
        try {
            var storeOpt = NeoForgeHexieServerState.assetStore();
            if (storeOpt.isPresent()) {
                StorageMediaRef resolvedRef = ref;
                if (resolvedRef.isEmpty() && HarmonyMediaItem.hasPrefabSchematic(held)) {
                    resolvedRef = CarriageFlowPrefabBridge.resolveIfPrefab(
                            held, storeOpt.get(), HexieCore.bogeys(), HexieCore.couplers()).orElse(resolvedRef);
                }
                if (resolvedRef.isLoaded()) {
                    Optional<byte[]> raw = storeOpt.get().get(resolvedRef.archiveHash());
                    if (raw.isPresent()) {
                        CrhArchive archive = CrhArchiveCodec.decode(raw.get());
                        for (CrhArchive.CarriageEntry car : archive.carriages()) {
                            double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
                            double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
                            List<ModelPartRef> parts = new ArrayList<>(Math.min(car.blocks().size(), 1024));
                            for (var entry : car.blocks().entrySet()) {
                                Cell c = entry.getKey();
                                BlockStateData b = entry.getValue();
                                if (b == null || b.isAir()) continue;
                                if (c.x() < minX) minX = c.x();
                                if (c.x() + 1 > maxX) maxX = c.x() + 1;
                                if (c.y() < minY) minY = c.y();
                                if (c.y() + 1 > maxY) maxY = c.y() + 1;
                                if (!CarriageDynamicVisualEmitter.isDynamicallyReplacedInBody(b)) {
                                    parts.add(ModelPartRef.of(
                                            CarriageRenderEmitter.blockStateGeometryId(b), "solid",
                                            RenderPose.translated(c.x(), c.y(), c.z())));
                                }
                            }
                            if (!Double.isFinite(minX)) { minX = -1.6; maxX = 1.6; minY = 0.0; maxY = 3.8; }
                            cars.add(new CachedDeployPreviewCar(
                                    Math.max(1.5, car.halfLengthFront()),
                                    Math.max(1.5, car.halfLengthRear()),
                                    minX, maxX, minY, maxY,
                                    BogeyTuning.heightOffset(car.floorHeight()),
                                    car.reversedInConsist(),
                                    List.copyOf(parts)));
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // Fall back to summary wireframe box below
        }
        if (cars.isEmpty()) {
            int count = Math.max(1, ref.carriageCount());
            double perLen = ref.totalLengthMeters() > 1.0 ? (ref.totalLengthMeters() / count) : 22.0;
            double half = Math.max(2.0, perLen * 0.5);
            double fOff = BogeyTuning.heightOffset(ref.floorHeight());
            for (int i = 0; i < count; i++) {
                cars.add(new CachedDeployPreviewCar(half, half, -1.6, 1.6, 0.0, 3.8, fOff, false, List.of()));
            }
        }
        CachedDeployPreview built = new CachedDeployPreview(cacheKey, List.copyOf(cars));
        cachedMediaPreview = built;
        return built;
    }

    private static void addOrientedWireBox(
            List<GizmoOverlaySubmission.GizmoPrimitive> out,
            RenderPose pose,
            double x0, double y0, double z0,
            double x1, double y1, double z1,
            int argb) {
        Vec c000 = pose.transformPoint(new Vec(x0, y0, z0));
        Vec c100 = pose.transformPoint(new Vec(x1, y0, z0));
        Vec c101 = pose.transformPoint(new Vec(x1, y0, z1));
        Vec c001 = pose.transformPoint(new Vec(x0, y0, z1));
        Vec c010 = pose.transformPoint(new Vec(x0, y1, z0));
        Vec c110 = pose.transformPoint(new Vec(x1, y1, z0));
        Vec c111 = pose.transformPoint(new Vec(x1, y1, z1));
        Vec c011 = pose.transformPoint(new Vec(x0, y1, z1));
        // Bottom loop
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c000, c100, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c100, c101, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c101, c001, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c001, c000, argb, 2.0f, true));
        // Top loop
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c010, c110, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c110, c111, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c111, c011, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c011, c010, argb, 2.0f, true));
        // 4 vertical edges
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c000, c010, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c100, c110, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c101, c111, argb, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c001, c011, argb, 2.0f, true));
    }

    private void emitNormalPanelExtensionPreview(ClientLevel level, Player player, ItemStack held, BlockHitResult hit) {
        BlockPos clicked = hit.getBlockPos();
        InteractionHand hand = held == player.getMainHandItem() ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        var ext = PanelExtensionBridge.resolvePreviewExtension(
                held, level.getBlockState(clicked), level, clicked, player, hand, hit);
        if (ext == null) {
            clearPreviewIfNeeded();
            return;
        }
        BlockPos targetPos = ext.targetPos();
        BlockState targetState = ext.placedState();
        String geomId = HexieNeoForgeClientInit.renderConsumer().registerBlockStateGeometry(targetState);
        if (geomId == null || geomId.isBlank()) {
            clearPreviewIfNeeded();
            return;
        }
        long rev = Math.max(1L, ((long) geomId.hashCode() * 31L) ^ targetPos.asLong());
        RenderSubmission.Builder pb = RenderSubmission.builder(RenderSubmission.SOURCE_PREVIEW, tickCounter, 0.0f);
        pb.addGroup(new ActionGroupFrame(
                GROUP_GHOST_PREVIEW, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                rev, RenderPose.translated(targetPos.getX(), targetPos.getY(), targetPos.getZ()),
                Optional.empty(), List.of(new ModelPartRef(geomId, "cutout", RenderPose.IDENTITY, InstanceParams.DEFAULT.withTint(0x9BC8ECFF))),
                InstanceParams.DEFAULT));
        HexieCore.renderer().submit(pb.build());
        previewActive = true;
    }

    private void emitFreePlacePreview() {
        var preview = FreePlaceClientController.activePreview();
        if (preview == null) {
            clearPreviewIfNeeded();
            return;
        }
        RenderSubmission.Builder pb = RenderSubmission.builder(RenderSubmission.SOURCE_PREVIEW, tickCounter, 0.0f);
        FreePlaceConfig cfg = preview.config();
        FreePlaceModel model = FreePlaceModel.fromId(cfg.modelId());
        BlockPos placePos = preview.placePos();
        long rev = Math.max(1L, Objects.hash(cfg.modelId(), cfg.yaw(), cfg.offsetX(), cfg.offsetY(), cfg.offsetZ(), placePos.asLong()));
        ActionGroupFrame base = CustomSceneEmitter.buildFreePlaceFrame(
                GROUP_GHOST_PREVIEW, rev, NeoForgeLevelBlockSpace.toCell(placePos), cfg, "block:" + model.blockId());
        pb.addGroup(new ActionGroupFrame(
                base.groupId(), base.parentGroupId(), base.kind(), base.structureRevision(),
                base.currentPose(), Optional.empty(),
                tintModelParts(base.parts(), InstanceParams.DEFAULT.withTint(0x94CCF0FF)),
                InstanceParams.DEFAULT));
        pb.addGizmoOverlay(preview.gridSnap()
                ? FreePlaceClientController.buildGrid16Gizmo(GIZMO_FREEPLACE_GRID, preview)
                : new GizmoOverlaySubmission(GIZMO_FREEPLACE_GRID, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of()));
        HexieCore.renderer().submit(pb.build());
        previewActive = true;
    }

    private static List<ModelPartRef> tintModelParts(List<ModelPartRef> parts, InstanceParams tintParams) {
        List<ModelPartRef> out = new ArrayList<>(parts.size());
        for (int i = 0, n = parts.size(); i < n; i++) {
            ModelPartRef p = parts.get(i);
            out.add(new ModelPartRef(p.geometryId(), p.materialId(), p.localPose(), tintParams));
        }
        return out;
    }

    private void emitFreePaintPreview(ClientLevel level, Player player, ItemStack held, BlockHitResult hit) {
        BlockPos clicked = hit.getBlockPos();
        Direction face = hit.getDirection();
        BlockPos placePos = level.getBlockState(clicked).canBeReplaced() ? clicked : clicked.relative(face);
        InteractionHand hand = held == player.getMainHandItem() ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        var ext = PanelExtensionBridge.resolvePreviewExtension(
                held, level.getBlockState(clicked), level, clicked, player, hand, hit);
        BlockPos targetPos;
        BlockState targetState;
        if (ext != null) {
            targetPos = ext.targetPos();
            targetState = ext.placedState();
        } else {
            if (!level.getBlockState(placePos).canBeReplaced()) {
                clearPreviewIfNeeded();
                return;
            }
            BlockPlaceContext ctx = new BlockPlaceContext(level, player, hand, held, hit);
            targetPos = placePos;
            targetState = ((BlockItem) held.getItem()).getBlock().getStateForPlacement(ctx);
            if (targetState == null) {
                clearPreviewIfNeeded();
                return;
            }
        }

        RenderSubmission.Builder pb = RenderSubmission.builder(RenderSubmission.SOURCE_PREVIEW, tickCounter, 0.0f);
        InstanceParams ghostParams = InstanceParams.DEFAULT.withTint(0x9BFFFFFF);

        if (held.getItem() instanceof FreePaintPanelBlockItem) {
            PanelConfig cfg = PanelConfig.DEFAULT;
            if (ItemData.getTagElement(held, FreePaintNbtCodec.PANEL_NBT_KEY) != null) {
                cfg = FreePaintNbtCodec.readPanel(ItemData.getTag(held));
            } else if (ext != null && level.getBlockEntity(clicked) instanceof FreePaintPanelBlockEntity srcBe
                    && srcBe.config().hasAnyTexture()) {
                cfg = srcBe.config();
            }
            Face facing = NeoForgeLevelBlockSpace.toFace(
                    targetState.hasProperty(FreePaintPanelBlock.FACING) ? targetState.getValue(FreePaintPanelBlock.FACING) : face);
            long rev = Math.max(1L, cfg.renderSignature() ^ (facing.ordinal() * 31L) ^ targetPos.asLong()
                    ^ CustomClientAssetCache.generation());
            long previewSig = rev ^ 0x1111_0001L;
            if (previewActive && previewSig == lastFreePaintPreviewSig) {
                return;
            }
            lastFreePaintPreviewSig = previewSig;
            pb.addDynamicTexture(CustomClientAssetCache.toTextureSpec(
                    CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID, CustomClientAssetCache.default25GFrontRgba()));
            pb.addDynamicTexture(CustomClientAssetCache.toTextureSpec(
                    CustomSceneEmitter.DEFAULT_FP_BACK_TEX_ID, CustomClientAssetCache.default25GBackRgba()));
            for (String h : cfg.allReferencedHashes()) {
                var rgba = CustomClientAssetCache.rgbaForHash(h);
                if (rgba != null) pb.addDynamicTexture(CustomClientAssetCache.toTextureSpec("paint:" + h, rgba));
            }
            String geomId = "hexie:ghost_fp_panel";
            pb.addProceduralMesh(CustomSceneEmitter.buildFreePaintPanelMesh(
                    geomId, rev, 0, 0, 0, facing, cfg, h -> CustomClientAssetCache.rgbaForHash(h) != null));
            pb.addGroup(new ActionGroupFrame(
                    GROUP_GHOST_PREVIEW, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    rev, RenderPose.translated(targetPos.getX(), targetPos.getY(), targetPos.getZ()),
                    Optional.empty(),
                    List.of(new ModelPartRef(geomId, CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID, RenderPose.IDENTITY, ghostParams)),
                    InstanceParams.DEFAULT));
        } else if (held.getItem() instanceof FreePaintOmniBlockItem) {
            OmniConfig cfg = OmniConfig.DEFAULT;
            if (ItemData.getTagElement(held, FreePaintNbtCodec.OMNI_NBT_KEY) != null) {
                cfg = FreePaintNbtCodec.readOmni(ItemData.getTag(held));
            } else if (ext != null && level.getBlockEntity(clicked) instanceof FreePaintOmniBlockEntity srcBe) {
                cfg = srcBe.config();
            }
            Face facing = NeoForgeLevelBlockSpace.toFace(
                    targetState.hasProperty(FreePaintOmniBlock.FACING)
                            ? targetState.getValue(FreePaintOmniBlock.FACING) : player.getDirection().getOpposite());
            long rev = Math.max(1L, CustomSceneEmitter.omniSignature(cfg) ^ (facing.ordinal() * 31L)
                    ^ targetPos.asLong() ^ CustomClientAssetCache.generation());
            long previewSig = rev ^ 0x2222_0002L;
            if (previewActive && previewSig == lastFreePaintPreviewSig) {
                return;
            }
            lastFreePaintPreviewSig = previewSig;
            pb.addDynamicTexture(CustomClientAssetCache.toTextureSpec(
                    CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID, CustomClientAssetCache.default25GFrontRgba()));
            pb.addDynamicTexture(CustomClientAssetCache.toTextureSpec(
                    CustomSceneEmitter.DEFAULT_FP_BACK_TEX_ID, CustomClientAssetCache.default25GBackRgba()));
            for (PaintFace pf : PaintFace.values()) {
                String texId = CustomSceneEmitter.defaultOmniFaceTexId(pf);
                pb.addDynamicTexture(CustomClientAssetCache.toTextureSpec(texId, CustomClientAssetCache.defaultOmniFaceRgba(pf)));
            }
            for (String h : cfg.allReferencedHashes()) {
                var rgba = CustomClientAssetCache.rgbaForHash(h);
                if (rgba != null) pb.addDynamicTexture(CustomClientAssetCache.toTextureSpec("paint:" + h, rgba));
            }
            String geomId = "hexie:ghost_fp_omni";
            pb.addProceduralMesh(CustomSceneEmitter.buildFreePaintOmniGhostMesh(
                    geomId, rev, facing, cfg, h -> CustomClientAssetCache.rgbaForHash(h) != null));
            pb.addGroup(new ActionGroupFrame(
                    GROUP_GHOST_PREVIEW, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    rev, RenderPose.translated(targetPos.getX(), targetPos.getY(), targetPos.getZ()),
                    Optional.empty(),
                    List.of(new ModelPartRef(geomId, CustomSceneEmitter.defaultOmniFaceTexId(PaintFace.FRONT), RenderPose.IDENTITY, ghostParams)),
                    InstanceParams.DEFAULT));
        } else {
            RoofConfig cfg = RoofConfig.DEFAULT;
            if (ItemData.getTagElement(held, FreePaintNbtCodec.ROOF_NBT_KEY) != null) {
                cfg = FreePaintNbtCodec.readRoof(ItemData.getTag(held));
            } else if (ext != null && level.getBlockEntity(clicked) instanceof FreePaintRoofBlockEntity srcBe) {
                cfg = srcBe.config();
            }
            Face facing = NeoForgeLevelBlockSpace.toFace(
                    targetState.hasProperty(FreePaintRoofBlock.FACING)
                            ? targetState.getValue(FreePaintRoofBlock.FACING) : player.getDirection().getOpposite());
            boolean acOpen = targetState.hasProperty(FreePaintRoofBlock.OPEN) && targetState.getValue(FreePaintRoofBlock.OPEN);
            long rev = Math.max(1L, CustomSceneEmitter.roofSignature(cfg) ^ (facing.ordinal() * 31L)
                    ^ (acOpen ? 104729L : 0L) ^ targetPos.asLong() ^ CustomClientAssetCache.generation());
            long previewSig = rev ^ 0x3333_0003L;
            if (previewActive && previewSig == lastFreePaintPreviewSig) {
                return;
            }
            lastFreePaintPreviewSig = previewSig;
            pb.addDynamicTexture(CustomClientAssetCache.toTextureSpec(
                    CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID, CustomClientAssetCache.default25GFrontRgba()));
            pb.addDynamicTexture(CustomClientAssetCache.toTextureSpec(
                    CustomSceneEmitter.DEFAULT_FP_BACK_TEX_ID, CustomClientAssetCache.default25GBackRgba()));
            for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                pb.addDynamicTexture(CustomClientAssetCache.toTextureSpec(
                        CustomSceneEmitter.defaultRoofSlotTexId(slot), CustomClientAssetCache.defaultRoofSlotRgba(slot)));
            }
            for (String h : cfg.allReferencedHashes()) {
                var rgba = CustomClientAssetCache.rgbaForHash(h);
                if (rgba != null) pb.addDynamicTexture(CustomClientAssetCache.toTextureSpec("paint:" + h, rgba));
            }
            String geomId = "hexie:ghost_fp_roof";
            pb.addProceduralMesh(CustomSceneEmitter.buildFreePaintRoofMesh(
                    geomId, rev, facing, cfg, acOpen, h -> CustomClientAssetCache.rgbaForHash(h) != null));
            pb.addGroup(new ActionGroupFrame(
                    GROUP_GHOST_PREVIEW, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    rev, RenderPose.translated(targetPos.getX(), targetPos.getY(), targetPos.getZ()),
                    Optional.empty(),
                    List.of(new ModelPartRef(geomId, "solid", RenderPose.IDENTITY, ghostParams)),
                    InstanceParams.DEFAULT));
        }
        pb.addGizmoOverlay(new GizmoOverlaySubmission(GIZMO_FREEPLACE_GRID, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of()));
        HexieCore.renderer().submit(pb.build());
        previewActive = true;
    }

    /**
     * Projects placed world image decals strictly onto compiled 3D host block geometry (vanilla/modded/CRH OBJ
     * multi-block models + FreePaint panels/roofs/omnis) via Channel F {@code DECAL_OVERLAY} ({@code DecalProjector}),
     * grouped per chunk and cached by decal+neighbor blockstate signature (1:1 {@code H:\hexie} parity).
     */
    private void emitWorldSurfaceProjectedDecals(ClientLevel level, int cx0, int cz0, int radius) {
        List<StickerEntry> allDecals = StickerClientController.allDecals();
        if (allDecals.isEmpty() || renderConsumer == null) {
            if (worldDecalsSubmitted || !worldDecalChunks.isEmpty()) {
                worldDecalChunks.clear();
                worldDecalsSubmitted = false;
                lastWorldDecalsSubmissionSig = Long.MIN_VALUE;
                HexieCore.renderer().submit(
                        RenderSubmission.builder(SOURCE_WORLD_DECALS, tickCounter, 1.0f).build());
            }
            return;
        }

        Map<Long, List<StickerEntry>> byChunk = new LinkedHashMap<>();
        for (StickerEntry e : allDecals) {
            if (e == null || e.mode() != StickerMode.DECAL || !e.decal().hasImage()) continue;
            int cx = e.anchorCell().x() >> 4;
            int cz = e.anchorCell().z() >> 4;
            if (Math.abs(cx - cx0) > radius || Math.abs(cz - cz0) > radius) continue;
            byChunk.computeIfAbsent(ChunkPos.asLong(cx, cz), k -> new ArrayList<>()).add(e);
        }

        worldDecalChunks.keySet().removeIf(k -> !byChunk.containsKey(k));
        if (byChunk.isEmpty()) {
            if (worldDecalsSubmitted) {
                worldDecalsSubmitted = false;
                lastWorldDecalsSubmissionSig = Long.MIN_VALUE;
                HexieCore.renderer().submit(
                        RenderSubmission.builder(SOURCE_WORLD_DECALS, tickCounter, 1.0f).build());
            }
            return;
        }

        long assetGen = CustomClientAssetCache.generation();
        long submissionSig = 17L;
        List<CachedWorldDecalChunk> activeChunks = new ArrayList<>(byChunk.size());

        for (var entry : byChunk.entrySet()) {
            long chunkKey = entry.getKey();
            int cx = ChunkPos.getX(chunkKey);
            int cz = ChunkPos.getZ(chunkKey);
            List<StickerEntry> chunkDecals = entry.getValue();

            Set<BlockPos> sampleBlocks = collectDecalSampleBlocks(level, chunkDecals);
            boolean allNeighborsLoaded = true;
            long hostSig = 31L;
            for (BlockPos bp : sampleBlocks) {
                if (!level.hasChunk(bp.getX() >> 4, bp.getZ() >> 4)) {
                    allNeighborsLoaded = false;
                    continue;
                }
                BlockState st = level.getBlockState(bp);
                if (st.isAir()) continue;
                hostSig = hostSig * 31L + bp.asLong();
                hostSig = hostSig * 31L + Block.getId(st);
                BlockEntity be = level.getBlockEntity(bp);
                if (be instanceof FreePaintPanelBlockEntity fpBe) {
                    hostSig = hostSig * 31L + CustomSceneEmitter.panelSignature(fpBe.config());
                } else if (be instanceof FreePaintRoofBlockEntity roofBe) {
                    hostSig = hostSig * 31L + CustomSceneEmitter.roofSignature(roofBe.config());
                } else if (be instanceof FreePaintOmniBlockEntity omniBe) {
                    hostSig = hostSig * 31L + CustomSceneEmitter.omniSignature(omniBe.config());
                }
            }

            long decalSig = 19L;
            boolean allImagesReady = true;
            int readyCount = 0;
            for (StickerEntry d : chunkDecals) {
                String hash = d.decal().imageHash();
                var rgba = CustomClientAssetCache.rgbaForHash(hash);
                boolean ready = rgba != null;
                if (!ready) {
                    CustomClientAssetCache.requestMissingStickerHash(hash);
                    allImagesReady = false;
                } else {
                    readyCount++;
                }
                decalSig = decalSig * 31L + d.id().hashCode();
                decalSig = decalSig * 31L + d.anchorCell().hashCode();
                decalSig = decalSig * 31L + d.facing().ordinal();
                decalSig = decalSig * 31L + d.decal().hashCode();
                decalSig = decalSig * 31L + d.revision();
                decalSig = decalSig * 31L + (ready ? rgba.revision() : 0L);
            }
            if (readyCount == 0) {
                worldDecalChunks.remove(chunkKey);
                continue;
            }

            long chunkSig = (decalSig * 31L) ^ (hostSig * 1315423911L) ^ (allNeighborsLoaded ? 1L : 0L) ^ (assetGen * 7L);
            CachedWorldDecalChunk cached = worldDecalChunks.get(chunkKey);
            if (cached != null && cached.signature() == chunkSig
                    && cached.allNeighborsLoaded() == allNeighborsLoaded
                    && cached.allImagesReady() == allImagesReady) {
                activeChunks.add(cached);
                submissionSig = submissionSig * 31L + cached.groupId() ^ cached.structureRev();
                continue;
            }

            long groupId = cached != null ? cached.groupId() : nextWorldDecalGroupId.getAndIncrement();
            long nextRev = cached != null ? (cached.structureRev() + 1L) : 1L;
            String geomPrefix = "hexie:wdecal_" + cx + "_" + cz + "_";
            List<ProceduralMeshSpec> fpMeshes = new ArrayList<>();
            List<ModelPartRef> hostParts = buildHostPartsFromBlocks(level, sampleBlocks, geomPrefix, nextRev, fpMeshes);
            if (hostParts.isEmpty()) {
                worldDecalChunks.remove(chunkKey);
                continue;
            }

            List<OpeningCutoutSubmission> openings = new ArrayList<>(readyCount);
            Map<String, DynamicTextureSpec> textures = new LinkedHashMap<>();
            long seq = 1L;
            for (StickerEntry d : chunkDecals) {
                String hash = d.decal().imageHash();
                var rgba = CustomClientAssetCache.rgbaForHash(hash);
                if (rgba == null) continue;
                textures.putIfAbsent("decal:" + hash, CustomClientAssetCache.toTextureSpec("decal:" + hash, rgba));
                openings.add(d.toChannelFSubmission(groupId, seq++, true));
            }
            if (openings.isEmpty()) {
                worldDecalChunks.remove(chunkKey);
                continue;
            }

            CachedWorldDecalChunk rebuilt = new CachedWorldDecalChunk(
                    groupId, chunkSig, nextRev, allNeighborsLoaded, allImagesReady,
                    List.copyOf(hostParts), List.copyOf(fpMeshes), List.copyOf(openings), Map.copyOf(textures));
            worldDecalChunks.put(chunkKey, rebuilt);
            activeChunks.add(rebuilt);
            submissionSig = submissionSig * 31L + rebuilt.groupId() ^ rebuilt.structureRev();
        }

        if (activeChunks.isEmpty()) {
            if (worldDecalsSubmitted) {
                worldDecalsSubmitted = false;
                lastWorldDecalsSubmissionSig = Long.MIN_VALUE;
                HexieCore.renderer().submit(
                        RenderSubmission.builder(SOURCE_WORLD_DECALS, tickCounter, 1.0f).build());
            }
            return;
        }

        if (worldDecalsSubmitted && submissionSig == lastWorldDecalsSubmissionSig) {
            return;
        }
        lastWorldDecalsSubmissionSig = submissionSig;
        worldDecalsSubmitted = true;

        RenderSubmission.Builder db = RenderSubmission.builder(SOURCE_WORLD_DECALS, tickCounter, 1.0f);
        Map<String, DynamicTextureSpec> mergedTextures = new LinkedHashMap<>();
        for (CachedWorldDecalChunk chunk : activeChunks) {
            for (ProceduralMeshSpec pm : chunk.fpMeshes()) {
                db.addProceduralMesh(pm);
            }
            mergedTextures.putAll(chunk.textures());
            for (OpeningCutoutSubmission op : chunk.openings()) {
                db.addOpening(op);
            }
            db.addGroup(new ActionGroupFrame(
                    chunk.groupId(), ActionGroupFrame.ROOT_PARENT,
                    ActionGroupFrame.GroupKind.STATIC_WORLD, chunk.structureRev(),
                    RenderPose.IDENTITY, Optional.empty(),
                    chunk.hostParts(), InstanceParams.DEFAULT));
        }
        mergedTextures.values().forEach(db::addDynamicTexture);
        HexieCore.renderer().submit(db.build());
    }

    private void emitStickerPlacementPreview(ClientLevel level, boolean forceRescan) {
        StickerEntry preview = StickerClientController.activePreviewOrEditing();
        if (preview == null || StickerClientController.isFreeCamActive()) {
            lastStickerPreviewSig = Long.MIN_VALUE;
            clearPreviewIfNeeded();
            return;
        }
        boolean ctrlDown = Screen.hasControlDown();
        long quickSig = Objects.hash(
                preview.anchorCell(), preview.facing(), preview.mode(),
                preview.mode() == StickerMode.WINDOW ? preview.window() : preview.decal(),
                ctrlDown, CustomClientAssetCache.generation());
        if (!forceRescan && previewActive && quickSig == lastStickerPreviewSig) {
            return;
        }
        lastStickerPreviewSig = quickSig;

        RenderSubmission.Builder pb = RenderSubmission.builder(RenderSubmission.SOURCE_PREVIEW, tickCounter, 0.0f);
        if (preview.mode() == StickerMode.DECAL) {
            var rgba = CustomClientAssetCache.rgbaForHash(preview.decal().imageHash());
            if (rgba == null) {
                clearPreviewIfNeeded();
                return;
            }
            pb.addDynamicTexture(CustomClientAssetCache.toTextureSpec("decal:" + preview.decal().imageHash(), rgba));
            Set<BlockPos> sampleBlocks = collectDecalSampleBlocks(level, List.of(preview));
            List<ProceduralMeshSpec> fpMeshes = new ArrayList<>();
            long hostSig = computeHostBlocksSignature(level, sampleBlocks);
            long rev = Math.max(1L, Objects.hash(preview.anchorCell(), preview.facing(), preview.decal(), hostSig, rgba.revision()));
            List<ModelPartRef> hostParts = buildHostPartsFromBlocks(level, sampleBlocks, "hexie:ghost_decal_", rev, fpMeshes);
            if (hostParts.isEmpty()) {
                clearPreviewIfNeeded();
                return;
            }
            for (ProceduralMeshSpec pm : fpMeshes) {
                pb.addProceduralMesh(pm);
            }
            OpeningCutoutSubmission baseOp = preview.toChannelFSubmission(GROUP_GHOST_PREVIEW, 1L, true);
            Map<String, Double> params = new LinkedHashMap<>(baseOp.parameters());
            params.put("transient", 1.0);
            pb.addOpening(new OpeningCutoutSubmission(
                    GROUP_GHOST_PREVIEW, 1L, baseOp.kind(), baseOp.placement(), baseOp.inwardNormal(),
                    baseOp.maskOrImageId(), params));
            // Lift preview 0.003m outward (0.004m DecalProjector bias + 0.003m = 0.007m) to prevent Z-fighting with placed decals.
            Vec outN = StickerPlaneMath.outward(preview.facing());
            RenderPose previewPose = RenderPose.translated(outN.x() * 0.003, outN.y() * 0.003, outN.z() * 0.003);
            pb.addGroup(new ActionGroupFrame(GROUP_GHOST_PREVIEW, ActionGroupFrame.ROOT_PARENT,
                    ActionGroupFrame.GroupKind.STATIC_WORLD, rev, previewPose, Optional.empty(),
                    tintModelParts(hostParts, InstanceParams.DEFAULT.withTint(0xCCFFFFFF)),
                    InstanceParams.DEFAULT));

            List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>(40);
            if (ctrlDown) {
                double surfOff = StickerClientController.sampleSurfaceOutwardOffset(
                        level, preview.anchorCell(), preview.facing(), preview.affectedCells());
                double lineBias = surfOff + 0.009;
                appendGrid16Lines(prims, preview.anchorCell(), preview.facing(), lineBias);
            }
            pb.addGizmoOverlay(new GizmoOverlaySubmission(GIZMO_FREEPLACE_GRID, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, prims));
            HexieCore.renderer().submit(pb.build());
            previewActive = true;
            return;
        }

        List<SurfaceQuad> surfaceQuads = StickerClientController.collectFrontmostOutwardQuads(
                level, preview.anchorCell(), preview.facing(), preview.affectedCells());
        double surfOff = 0.0;
        long surfaceSig = 17L;
        if (!surfaceQuads.isEmpty()) {
            double best = Double.NEGATIVE_INFINITY;
            for (SurfaceQuad sq : surfaceQuads) {
                best = Math.max(best, sq.outDist());
                surfaceSig = surfaceSig * 31L + Double.hashCode(sq.p0().x()) ^ Double.hashCode(sq.p2().y()) ^ Double.hashCode(sq.outDist());
            }
            if (Double.isFinite(best)) {
                surfOff = best;
            }
        }
        String geomId = "hexie:ghost_sticker_window";
        long rev = Math.max(1L, Objects.hash(
                preview.anchorCell(), preview.facing(), preview.window(),
                surfaceQuads.size(), surfaceSig, Math.round(surfOff * 1000.0)));
        ProceduralMeshSpec previewMesh = !surfaceQuads.isEmpty()
                ? CustomSceneEmitter.buildClippedWindowPreviewMesh(geomId, rev, preview, surfaceQuads)
                : CustomSceneEmitter.buildWindowPreviewMesh(geomId, rev, preview, surfOff + 0.006);
        pb.addProceduralMesh(previewMesh);
        if (!previewMesh.isEmpty()) {
            pb.addGroup(new ActionGroupFrame(GROUP_GHOST_PREVIEW, ActionGroupFrame.ROOT_PARENT,
                    ActionGroupFrame.GroupKind.STATIC_WORLD, rev, RenderPose.IDENTITY, Optional.empty(),
                    List.of(ModelPartRef.of(geomId, "solid")), InstanceParams.DEFAULT));
        } else {
            pb.removeGroup(GROUP_GHOST_PREVIEW);
        }

        List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>();
        var w = preview.window();
        double hw = w.width() * 0.5, hh = w.height() * 0.5;
        double rOut = Math.min(w.cornerRadius(), Math.min(hw, hh));
        var loop = StickerPlaneMath.sampleRoundedRect(w.offsetU(), w.offsetV(), hw, hh, rOut, rOut > 1e-4 ? 6 : 1);
        double lineBias = surfOff + 0.008;
        for (int i = 0; i < loop.size(); i++) {
            var a = loop.get(i);
            var b = loop.get((i + 1) % loop.size());
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                    StickerPlaneMath.unproject(preview.anchorCell(), preview.facing(), a.u(), a.v(), lineBias),
                    StickerPlaneMath.unproject(preview.anchorCell(), preview.facing(), b.u(), b.v(), lineBias),
                    0xCC7CE6FF, 2.0f, true));
        }
        if (StickerClientController.activePrecisionSnap() != null) {
            appendGrid16Lines(prims, preview.anchorCell(), preview.facing(), lineBias);
        }
        pb.addGizmoOverlay(new GizmoOverlaySubmission(GIZMO_FREEPLACE_GRID, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, prims));
        HexieCore.renderer().submit(pb.build());
        previewActive = true;
    }

    private static void appendDecalOutline(List<GizmoOverlaySubmission.GizmoPrimitive> prims,
                                           StickerEntry entry, double lineBias, int argb) {
        var d = entry.decal();
        double hw = d.width() * 0.5, hh = d.height() * 0.5;
        double rad = Math.toRadians(d.rotationDegrees());
        double cs = Math.cos(rad), sn = Math.sin(rad);
        double[][] local = {{-hw, hh}, {-hw, -hh}, {hw, -hh}, {hw, hh}};
        Vec[] pts = new Vec[4];
        for (int i = 0; i < 4; i++) {
            double ru = local[i][0] * cs - local[i][1] * sn + d.offsetU();
            double rv = local[i][0] * sn + local[i][1] * cs + d.offsetV();
            pts[i] = StickerPlaneMath.unproject(entry.anchorCell(), entry.facing(), ru, rv, lineBias);
        }
        for (int i = 0; i < 4; i++) {
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(pts[i], pts[(i + 1) & 3], argb, 1.8f, true));
        }
    }

    private static void appendGrid16Lines(List<GizmoOverlaySubmission.GizmoPrimitive> prims,
                                          Cell anchorCell, Face facing, double lineBias) {
        for (int i = 0; i <= 16; i++) {
            double c = i / 16.0 - 0.5;
            int col = (i == 0 || i == 8 || i == 16) ? 0xCC66D9FF : 0x55FFFFFF;
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                    StickerPlaneMath.unproject(anchorCell, facing, c, -0.5, lineBias),
                    StickerPlaneMath.unproject(anchorCell, facing, c, 0.5, lineBias),
                    col, 1.5f, true));
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                    StickerPlaneMath.unproject(anchorCell, facing, -0.5, c, lineBias),
                    StickerPlaneMath.unproject(anchorCell, facing, 0.5, c, lineBias),
                    col, 1.5f, true));
        }
    }

    private static Set<BlockPos> collectDecalSampleBlocks(ClientLevel level, List<StickerEntry> entries) {
        Set<BlockPos> sampleBlocks = new LinkedHashSet<>();
        for (StickerEntry entry : entries) {
            if (entry == null) continue;
            Direction facing = NeoForgeLevelBlockSpace.toDirection(entry.facing());
            Direction behind = facing.getOpposite();
            Vec uAxis = StickerData.axisU(entry.facing());
            BlockPos uStep = new BlockPos(
                    (int) Math.round(uAxis.x()), (int) Math.round(uAxis.y()), (int) Math.round(uAxis.z()));
            for (Cell c : entry.affectedCells()) {
                BlockPos bp = NeoForgeLevelBlockSpace.toBlockPos(c);
                BlockPos bpBehind = bp.relative(behind);
                sampleBlocks.add(bp);
                sampleBlocks.add(bpBehind);
                sampleBlocks.add(bpBehind.below());
                sampleBlocks.add(bp.above());
                sampleBlocks.add(bp.above(2));
                sampleBlocks.add(bp.below());
                sampleBlocks.add(bp.below(2));
                if (!uStep.equals(BlockPos.ZERO)) {
                    sampleBlocks.add(bp.offset(uStep));
                    sampleBlocks.add(bp.subtract(uStep));
                }
            }
        }
        if (level != null && !sampleBlocks.isEmpty()) {
            List<BlockPos> resolvedRoots = new ArrayList<>();
            for (BlockPos bp : sampleBlocks) {
                if (!level.hasChunk(bp.getX() >> 4, bp.getZ() >> 4)) continue;
                BlockState st = level.getBlockState(bp);
                if (st.isAir()) continue;
                var owner = willow.train.hexie.mc.neoforge1211.carbody.PartStructures.resolve(level, bp, st);
                if (owner != null && owner.pos() != null && !sampleBlocks.contains(owner.pos())) {
                    resolvedRoots.add(owner.pos());
                }
            }
            sampleBlocks.addAll(resolvedRoots);
        }
        return sampleBlocks;
    }

    private static long computeHostBlocksSignature(ClientLevel level, Set<BlockPos> sampleBlocks) {
        long sig = 31L;
        for (BlockPos bp : sampleBlocks) {
            if (!level.hasChunk(bp.getX() >> 4, bp.getZ() >> 4)) continue;
            BlockState st = level.getBlockState(bp);
            if (st.isAir()) continue;
            sig = sig * 31L + bp.asLong();
            sig = sig * 31L + Block.getId(st);
            BlockEntity be = level.getBlockEntity(bp);
            if (be instanceof FreePaintPanelBlockEntity fpBe) {
                sig = sig * 31L + CustomSceneEmitter.panelSignature(fpBe.config());
            } else if (be instanceof FreePaintRoofBlockEntity roofBe) {
                sig = sig * 31L + CustomSceneEmitter.roofSignature(roofBe.config());
            } else if (be instanceof FreePaintOmniBlockEntity omniBe) {
                sig = sig * 31L + CustomSceneEmitter.omniSignature(omniBe.config());
            }
        }
        return sig;
    }

    private List<ModelPartRef> buildHostPartsFromBlocks(ClientLevel level, Set<BlockPos> sampleBlocks,
                                                        String geomPrefix, long meshRev,
                                                        List<ProceduralMeshSpec> outProceduralMeshes) {
        if (level == null || sampleBlocks.isEmpty() || renderConsumer == null) return List.of();
        List<ModelPartRef> parts = new ArrayList<>(sampleBlocks.size());
        for (BlockPos bp : sampleBlocks) {
            if (!level.hasChunk(bp.getX() >> 4, bp.getZ() >> 4)) continue;
            BlockState st = level.getBlockState(bp);
            if (st.isAir()) continue;
            BlockEntity be = level.getBlockEntity(bp);
            if (be instanceof FreePaintPanelBlockEntity fpBe) {
                String geomId = geomPrefix + "fpp:" + bp.asLong();
                Face f = NeoForgeLevelBlockSpace.toFace(
                        st.hasProperty(FreePaintPanelBlock.FACING) ? st.getValue(FreePaintPanelBlock.FACING) : Direction.NORTH);
                outProceduralMeshes.add(CustomSceneEmitter.buildFreePaintPanelMesh(
                        geomId, meshRev, 0, 0, 0, f, fpBe.config(), h -> CustomClientAssetCache.rgbaForHash(h) != null));
                parts.add(new ModelPartRef(geomId, CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID,
                        RenderPose.translated(bp.getX(), bp.getY(), bp.getZ()), InstanceParams.DEFAULT));
            } else if (be instanceof FreePaintRoofBlockEntity roofBe) {
                String geomId = geomPrefix + "fpr:" + bp.asLong();
                Face f = NeoForgeLevelBlockSpace.toFace(
                        st.hasProperty(FreePaintRoofBlock.FACING) ? st.getValue(FreePaintRoofBlock.FACING) : Direction.NORTH);
                boolean acOpen = st.hasProperty(FreePaintRoofBlock.OPEN) && st.getValue(FreePaintRoofBlock.OPEN);
                outProceduralMeshes.add(CustomSceneEmitter.buildFreePaintRoofMesh(
                        geomId, meshRev, f, roofBe.config(), acOpen, h -> CustomClientAssetCache.rgbaForHash(h) != null));
                parts.add(new ModelPartRef(geomId, "solid",
                        RenderPose.translated(bp.getX(), bp.getY(), bp.getZ()), InstanceParams.DEFAULT));
            } else if (be instanceof FreePaintOmniBlockEntity omniBe) {
                String geomId = geomPrefix + "fpo:" + bp.asLong();
                Face f = NeoForgeLevelBlockSpace.toFace(
                        st.hasProperty(FreePaintOmniBlock.FACING) ? st.getValue(FreePaintOmniBlock.FACING) : Direction.NORTH);
                outProceduralMeshes.add(CustomSceneEmitter.buildFreePaintOmniMesh(
                        geomId, meshRev, 0, 0, 0, f, omniBe.config(), h -> CustomClientAssetCache.rgbaForHash(h) != null));
                parts.add(new ModelPartRef(geomId, CustomSceneEmitter.defaultOmniFaceTexId(PaintFace.FRONT),
                        RenderPose.translated(bp.getX(), bp.getY(), bp.getZ()), InstanceParams.DEFAULT));
            } else {
                String key = renderConsumer.registerBlockStateGeometry(st);
                if (!key.isEmpty()) {
                    parts.add(new ModelPartRef(key, "atlas:blocks",
                            RenderPose.translated(bp.getX(), bp.getY(), bp.getZ()), InstanceParams.DEFAULT));
                }
            }
        }
        return parts;
    }

    private void clearPreviewIfNeeded() {
        lastDraftMeshRev = Long.MIN_VALUE;
        lastStickerPreviewSig = Long.MIN_VALUE;
        if (!previewActive && activeMediaPreviewCarCount == 0) return;
        previewActive = false;
        RenderSubmission.Builder pb = RenderSubmission.builder(RenderSubmission.SOURCE_PREVIEW, tickCounter, 0.0f);
        pb.removeGroup(GROUP_GHOST_PREVIEW);
        for (int i = 0; i < activeMediaPreviewCarCount; i++) {
            pb.removeGroup(GROUP_MEDIA_PREVIEW_BASE + i);
        }
        activeMediaPreviewCarCount = 0;
        pb.addGizmoOverlay(new GizmoOverlaySubmission(GIZMO_FREEPLACE_GRID, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of()));
        pb.addGizmoOverlay(new GizmoOverlaySubmission(GIZMO_MEDIA_DEPLOY, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of()));
        HexieCore.renderer().submit(pb.build());
    }

    private Optional<MountedDisplayLayout> resolveMountedDisplayLayout(BlockStateData stateData) {
        if (stateData == null || stateData.isAir() || renderConsumer == null) return Optional.empty();
        BlockLightInspector inspector = renderConsumer.blockLightInspector();
        if (!(inspector instanceof NeoForgeBlockLightInspector neoInspector)) return Optional.empty();
        BlockState mcState = neoInspector.resolveBlockState(stateData);
        if (mcState == null || mcState.isAir()) return Optional.empty();
        PassengerPanelModels.Layout layout = PassengerPanelModels.layout(mcState);
        if (layout == null) return Optional.empty();
        return Optional.of(new MountedDisplayLayout(
                layout.signOrigin() != null ? new Vec(layout.signOrigin().x, layout.signOrigin().y, layout.signOrigin().z) : null,
                layout.numberOrigin() != null ? new Vec(layout.numberOrigin().x, layout.numberOrigin().y, layout.numberOrigin().z) : null,
                new Vec(layout.right().x, layout.right().y, layout.right().z),
                new Vec(layout.up().x, layout.up().y, layout.up().z),
                new Vec(layout.normal().x, layout.normal().y, layout.normal().z)));
    }

    private static boolean isRainingAt(Vec worldPos) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc != null ? mc.level : null;
        if (level == null || worldPos == null) return false;
        return level.isRainingAt(BlockPos.containing(worldPos.x(), worldPos.y(), worldPos.z()));
    }

    private static Vec cameraVec(Minecraft mc) {
        if (mc != null && mc.gameRenderer != null && mc.gameRenderer.getMainCamera() != null) {
            Vec3 pos = mc.gameRenderer.getMainCamera().getPosition();
            return new Vec(pos.x, pos.y, pos.z);
        }
        if (mc != null && mc.player != null) {
            Vec3 pos = mc.player.position();
            return new Vec(pos.x, pos.y, pos.z);
        }
        return Vec.ZERO;
    }
}
