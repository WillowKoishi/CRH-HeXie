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
    private static final long GROUP_WORLD_SHELL_PREFIX = 0x48585300_00000000L; // Native StaticShell prefix
    private static final long GROUP_WORLD_FP_PREFIX = 0x48584650_00000000L;    // Per-chunk WorldFreePaint prefix
    private static final String SOURCE_WORLD_DECAL_PREFIX = "world_decal:";
    private static final String SOURCE_WORLD_SHELL_PREFIX = "world_shell:";
    private static final String SOURCE_WORLD_FP_PREFIX = "world_fp:";
    private static final String SOURCE_WORLD_BOGEYS = "world_bogeys";
    private static final String GIZMO_FREEPLACE_GRID = "hexie:freeplace_grid";
    private static final String GIZMO_MEDIA_DEPLOY = "hexie:media_deploy_preview";

    private record CachedWorldDecalChunk(
            long groupId,
            long signature,
            long structureRev,
            boolean allNeighborsLoaded,
            boolean allImagesReady,
            Set<BlockPos> sampleBlocks,
            List<ModelPartRef> hostParts,
            List<ProceduralMeshSpec> fpMeshes,
            List<OpeningCutoutSubmission> openings,
            Map<String, DynamicTextureSpec> textures) {}

    record WorldFpCell(
            int kind,
            int x, int y, int z,
            Face facing,
            PanelConfig panelCfg,
            RoofConfig roofCfg,
            boolean acOpen,
            OmniConfig omniCfg) {}

    private record CachedWorldFpChunk(
            long groupId,
            long contentSig,
            long rev,
            long assetGen,
            ActionGroupFrame frame,
            boolean needBase,
            boolean needRoof,
            boolean needOmni,
            List<String> paintHashes) {}

    private final AtomicLong nextWorldDecalGroupId = new AtomicLong(GROUP_WORLD_DECAL_PREFIX + 1L);
    private final AtomicLong nextWorldShellGroupId = new AtomicLong(GROUP_WORLD_SHELL_PREFIX + 1L);
    private final AtomicLong nextWorldFpGroupId = new AtomicLong(GROUP_WORLD_FP_PREFIX + 1L);
    private final Map<Long, Long> decalChunkGroupIds = new HashMap<>();
    private final Map<Long, CachedWorldDecalChunk> worldDecalChunks = new HashMap<>();
    private final Map<Long, Set<Long>> decalChunksBySamplePos = new HashMap<>();
    private final Set<Long> dirtyDecalChunks = new HashSet<>();
    private final Set<Long> submittedDecalChunks = new HashSet<>();
    private long lastDecalListSig = Long.MIN_VALUE;
    private final Map<BlockPos, Long> shellSectionGroupIds = new HashMap<>();
    private final Map<BlockPos, Map<BlockPos, BlockState>> activeShellSections = new HashMap<>();
    private final Map<BlockPos, Long> submittedShellSectionSigs = new HashMap<>();
    private final Set<BlockPos> dirtyShellSections = new HashSet<>();
    private final Map<Long, Long> fpChunkGroupIds = new HashMap<>();
    private final Map<Long, CachedWorldFpChunk> activeFpChunks = new LinkedHashMap<>();
    private final Set<Long> dirtyFpChunks = new HashSet<>();
    private final Set<Long> submittedFpChunks = new HashSet<>();
    private final WorldVisualIndex visualIndex = new WorldVisualIndex();
    private final ModelCaptureQueue captureQueue = new ModelCaptureQueue();
    private final SablePlotRenderBridge sablePlotBridge = new SablePlotRenderBridge(this);
    private static volatile NeoForgeWorldRenderBridge activeInstance;
    private volatile boolean worldShellWindowsDirty = false;
    private long lastBogeyStoreRev = Long.MIN_VALUE;
    private boolean worldBogeysSubmitted = false;
    private long lastStickerPreviewSig = Long.MIN_VALUE;
    private long lastFreePaintPreviewSig = Long.MIN_VALUE;
    private long lastMediaDeployPreviewSig = Long.MIN_VALUE;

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

        @Override
        public boolean hasCompiledGeometry(String geometryId, long revision) {
            HexieV3NeoForgeRenderConsumer rc = HexieNeoForgeClientInit.renderConsumer();
            return rc != null && rc.compiler().tryRestoreProceduralFromCache(geometryId, revision);
        }
    };

    record CachedWorldChunk(
            long lastScanTick,
            List<WorldCell> cells,
            List<WorldFpCell> fpCells,
            List<PassengerPanelGlassOverlay.StaticEntry> displayGlass,
            List<StickerEntry> stickers,
            List<GizmoOverlaySubmission> benchGizmos,
            List<String> benchChannels,
            BlockPos workbenchDraftPos,
            Map<BlockPos, Map<BlockPos, BlockState>> shellSections) {
        boolean isEmpty() {
            return cells.isEmpty() && fpCells.isEmpty() && displayGlass.isEmpty() && stickers.isEmpty()
                    && benchGizmos.isEmpty() && workbenchDraftPos == null && shellSections.isEmpty();
        }

        boolean hasNonFpContent() {
            return !cells.isEmpty() || !displayGlass.isEmpty() || !stickers.isEmpty()
                    || !benchGizmos.isEmpty() || workbenchDraftPos != null || !shellSections.isEmpty();
        }

        boolean sameNonFpContent(CachedWorldChunk other) {
            return other != null
                    && cells.equals(other.cells)
                    && displayGlass.equals(other.displayGlass)
                    && stickers.equals(other.stickers)
                    && benchGizmos.equals(other.benchGizmos)
                    && Objects.equals(workbenchDraftPos, other.workbenchDraftPos)
                    && shellSections.equals(other.shellSections);
        }

        boolean sameContent(CachedWorldChunk other) {
            return sameNonFpContent(other) && fpCells.equals(other.fpCells);
        }
    }

    /** Per-chunk event-driven state bucket; mutated only by exact block/BE/chunk events. */
    private static final class ChunkBucket {
        final Map<BlockPos, WorldCell> cells = new LinkedHashMap<>();
        final Map<BlockPos, WorldFpCell> fpCells = new LinkedHashMap<>();
        final Map<BlockPos, PassengerPanelGlassOverlay.StaticEntry> displayGlass = new LinkedHashMap<>();
        final Map<BlockPos, List<StickerEntry>> stickersByPos = new LinkedHashMap<>();
        final Map<BlockPos, GizmoOverlaySubmission> benchGizmos = new LinkedHashMap<>();
        final Map<BlockPos, String> benchChannels = new LinkedHashMap<>();
        final Set<BlockPos> workbenchPositions = new LinkedHashSet<>();
        final Set<BlockPos> shellSectionKeys = new LinkedHashSet<>();
        boolean staticSubmitted;

        boolean isCellsAndGizmosEmpty() {
            return cells.isEmpty() && benchGizmos.isEmpty();
        }

        boolean isCompletelyEmpty() {
            return cells.isEmpty() && fpCells.isEmpty() && displayGlass.isEmpty()
                    && stickersByPos.isEmpty() && benchGizmos.isEmpty()
                    && workbenchPositions.isEmpty() && shellSectionKeys.isEmpty();
        }
    }

    private static final int MAX_CHUNKS_LOADED_PER_TICK = 16;
    private static final int MAX_BULK_CELL_CHUNKS_PER_TICK = 8;
    private static final int MAX_BULK_FP_CHUNKS_PER_TICK = 8;
    private static final int MAX_BULK_SHELL_SECTIONS_PER_TICK = 12;
    private static final long MAX_BULK_WORLD_EMIT_BUDGET_NS = 1_500_000L;

    private final Map<Long, ChunkBucket> chunkBuckets = new HashMap<>();
    private final Set<Long> loadedChunkKeys = new HashSet<>();
    private final Set<Long> pendingLoadChunks = new LinkedHashSet<>();
    private final Set<Long> pendingUnloadChunks = new LinkedHashSet<>();
    private final Set<BlockPos> pendingDirtyBlockPos = new LinkedHashSet<>();
    private final Set<Long> dirtyCellsChunks = new LinkedHashSet<>();
    private final Set<Long> urgentDirtyCellsChunks = new HashSet<>();
    private final Set<Long> urgentDirtyFpChunks = new HashSet<>();
    private final Set<Long> tickSableDirtyChunksScratch = new HashSet<>();
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet trackedBePositions =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
    private final Set<BlockPos> trackedWorkbenchPositions = new LinkedHashSet<>();
    private final Set<BlockPos> lastWindowAffectedPositions = new HashSet<>();
    private final Set<String> staleBenchGizmoChannels = new HashSet<>();
    private boolean displayGlassDirty = false;
    private boolean initialSeedDone = false;
    private HexieV3NeoForgeRenderConsumer renderConsumer;
    private WorldVisualEmitter worldEmitter;
    private BlockPos activeWorkbenchDraftPos;
    private long lastDraftMeshRev = Long.MIN_VALUE;
    private long lastAssetGenForCutout = -1L;
    private long tickCounter = 0L;
    private long animFrameCounter = 0L;
    private boolean previewActive = false;
    private long lastWorldScanAssetGen = Long.MIN_VALUE;
    private List<BogeyAttachmentPayload> cachedAttachedBogeys = List.of();

    public void install(HexieV3NeoForgeRenderConsumer consumer) {
        activeInstance = this;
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

    private static boolean isHeXieBlock(BlockState state) {
        return state != null && !state.isAir()
                && HexieCore.MOD_ID.equals(state.getBlock().builtInRegistryHolder().key().location().getNamespace());
    }

    /** Direct single-block state change hook from {@code MixinClientLevelChunkEvents}. */
    public static void onClientBlockStateChanged(ClientLevel level, LevelChunk chunk, BlockPos pos,
                                                 BlockState oldState, BlockState newState) {
        NeoForgeWorldRenderBridge inst = activeInstance;
        if (inst == null || level == null || pos == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level != level) return;
        inst.handleSingleBlockStateChanged(chunk, pos, oldState, newState);
    }

    /** Direct single-BlockEntity set hook from {@code MixinClientLevelChunkEvents}. */
    public static void onClientBlockEntitySet(ClientLevel level, LevelChunk chunk, BlockEntity be) {
        NeoForgeWorldRenderBridge inst = activeInstance;
        if (inst == null || level == null || be == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level != level) return;
        BlockPos pos = be.getBlockPos();
        if (isHeXieBlock(be.getBlockState()) || inst.trackedBePositions.contains(pos.asLong())) {
            inst.pendingDirtyBlockPos.add(pos.immutable());
        }
    }

    /** Direct single-BlockEntity remove hook from {@code MixinClientLevelChunkEvents}. */
    public static void onClientBlockEntityRemoved(ClientLevel level, LevelChunk chunk, BlockPos pos) {
        NeoForgeWorldRenderBridge inst = activeInstance;
        if (inst == null || level == null || pos == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level != level) return;
        if (inst.trackedBePositions.contains(pos.asLong())) {
            inst.pendingDirtyBlockPos.add(pos.immutable());
        }
    }

    /** Direct {@code ClientLevel#sendBlockUpdated} hook from {@code MixinClientLevelBlockUpdate}. */
    public static void onClientBlockUpdated(ClientLevel level, BlockPos pos, BlockState oldState, BlockState newState) {
        NeoForgeWorldRenderBridge inst = activeInstance;
        if (inst == null || level == null || pos == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level != level) return;
        if (inst.renderConsumer != null) {
            inst.renderConsumer.onWorldBlockChangedForCutClusters(pos);
        }
        inst.markDecalChunksForPos(pos);
        if (inst.trackedBePositions.contains(pos.asLong()) || isHeXieBlock(newState) || isHeXieBlock(oldState)) {
            inst.pendingDirtyBlockPos.add(pos.immutable());
        }
    }

    /** Direct {@code ClientPacketListener#handleBlockEntityData} hook from {@code MixinClientPacketListenerBeSync}. */
    public static void onClientBlockEntityPacket(ClientLevel level, BlockPos pos) {
        NeoForgeWorldRenderBridge inst = activeInstance;
        if (inst == null || level == null || pos == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level != level) return;
        inst.markDecalChunksForPos(pos);
        if (inst.trackedBePositions.contains(pos.asLong())) {
            inst.pendingDirtyBlockPos.add(pos.immutable());
            return;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be != null && isHeXieBlock(be.getBlockState())) {
            inst.pendingDirtyBlockPos.add(pos.immutable());
        }
    }

    private void handleSingleBlockStateChanged(LevelChunk chunk, BlockPos pos, BlockState oldState, BlockState newState) {
        if (renderConsumer != null) {
            renderConsumer.onWorldBlockChangedForCutClusters(pos);
        }
        markDecalChunksForPos(pos);
        var compiler = renderConsumer != null ? renderConsumer.compiler() : null;
        if (compiler != null) {
            boolean wasShell = compiler.isShellOwnerState(oldState);
            boolean isShell = compiler.isShellOwnerState(newState);
            if (wasShell || isShell) {
                BlockPos immPos = pos.immutable();
                BlockPos secPos = new BlockPos(immPos.getX() >> 4, immPos.getY() >> 4, immPos.getZ() >> 4);
                long chunkKey = chunk.getPos().toLong();
                if (isShell) {
                    activeShellSections.computeIfAbsent(secPos, k -> new LinkedHashMap<>(8)).put(immPos, newState);
                    chunkBuckets.computeIfAbsent(chunkKey, k -> new ChunkBucket()).shellSectionKeys.add(secPos);
                } else {
                    Map<BlockPos, BlockState> owners = activeShellSections.get(secPos);
                    if (owners != null) {
                        owners.remove(immPos);
                        if (owners.isEmpty()) {
                            activeShellSections.remove(secPos);
                            ChunkBucket b = chunkBuckets.get(chunkKey);
                            if (b != null) b.shellSectionKeys.remove(secPos);
                        }
                    }
                }
                dirtyShellSections.add(secPos);
                if (StickerClientController.hasAnyWorldWindows()) {
                    worldShellWindowsDirty = true;
                }
            }
        }
        if (isHeXieBlock(oldState) || isHeXieBlock(newState) || trackedBePositions.contains(pos.asLong())) {
            pendingDirtyBlockPos.add(pos.immutable());
        }
    }

    private void markDecalChunksForPos(BlockPos pos) {
        if (decalChunksBySamplePos.isEmpty()) return;
        Set<Long> chunks = decalChunksBySamplePos.get(pos.asLong());
        if (chunks != null && !chunks.isEmpty()) {
            dirtyDecalChunks.addAll(chunks);
        }
    }

    private void onClientChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ClientLevel && event.getChunk() instanceof LevelChunk chunk) {
            long key = chunk.getPos().toLong();
            pendingUnloadChunks.remove(key);
            pendingLoadChunks.add(key);
        }
    }

    /**
     * Unbinds ONLY the unloaded chunk's scene entries (like vanilla chunk unload); underlying shared
     * compiled models, GPU arenas, and custom asset disk caches stay 100% resident forever (Override #3).
     */
    private void onClientChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel && event.getChunk() instanceof LevelChunk chunk) {
            long key = chunk.getPos().toLong();
            pendingLoadChunks.remove(key);
            pendingUnloadChunks.add(key);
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
        clearChunkStateAndEmptySubmissions(false);
        initialSeedDone = false;
        worldShellWindowsDirty = true;
        lastStickerPreviewSig = Long.MIN_VALUE;
        lastFreePaintPreviewSig = Long.MIN_VALUE;
        lastMediaDeployPreviewSig = Long.MIN_VALUE;
        if (worldEmitter != null) {
            worldEmitter.onResourceReload();
        }
        sablePlotBridge.onResourceReload();
        PassengerPanelGlassOverlay.onResourceReload();
    }

    private void clearChunkStateAndEmptySubmissions(boolean emitEmpty) {
        if (emitEmpty && worldEmitter != null) {
            for (var e : chunkBuckets.entrySet()) {
                if (e.getValue().staticSubmitted) {
                    HexieCore.renderer().submit(worldEmitter.removeStaticChunk(e.getKey(), tickCounter));
                }
            }
            for (long key : submittedFpChunks) {
                HexieCore.renderer().submit(RenderSubmission.builder(SOURCE_WORLD_FP_PREFIX + key, tickCounter, 1.0f).build());
            }
            for (BlockPos sec : submittedShellSectionSigs.keySet()) {
                HexieCore.renderer().submit(RenderSubmission.builder(SOURCE_WORLD_SHELL_PREFIX + sec.asLong(), tickCounter, 1.0f).build());
            }
            for (long key : submittedDecalChunks) {
                HexieCore.renderer().submit(RenderSubmission.builder(SOURCE_WORLD_DECAL_PREFIX + key, tickCounter, 1.0f).build());
            }
            if (worldBogeysSubmitted) {
                HexieCore.renderer().submit(RenderSubmission.builder(SOURCE_WORLD_BOGEYS, tickCounter, 1.0f).build());
            }
        }
        chunkBuckets.clear();
        loadedChunkKeys.clear();
        pendingLoadChunks.clear();
        pendingUnloadChunks.clear();
        pendingDirtyBlockPos.clear();
        dirtyCellsChunks.clear();
        urgentDirtyCellsChunks.clear();
        trackedBePositions.clear();
        trackedWorkbenchPositions.clear();
        lastWindowAffectedPositions.clear();
        staleBenchGizmoChannels.clear();
        displayGlassDirty = false;
        worldDecalChunks.clear();
        decalChunksBySamplePos.clear();
        dirtyDecalChunks.clear();
        submittedDecalChunks.clear();
        lastDecalListSig = Long.MIN_VALUE;
        activeShellSections.clear();
        submittedShellSectionSigs.clear();
        dirtyShellSections.clear();
        activeFpChunks.clear();
        dirtyFpChunks.clear();
        urgentDirtyFpChunks.clear();
        submittedFpChunks.clear();
        worldBogeysSubmitted = false;
        lastBogeyStoreRev = Long.MIN_VALUE;
        cachedAttachedBogeys = List.of();
    }

    public void clearState() {
        sablePlotBridge.clearState();
        if (worldEmitter != null) {
            worldEmitter.clear();
        }
        visualIndex.clear();
        captureQueue.clear();
        willow.train.hexie.render.scene.SceneTxnQueue.clearAll();
        CrhPanelStorage.clearSessionUploads();
        clearChunkStateAndEmptySubmissions(false);
        decalChunkGroupIds.clear();
        shellSectionGroupIds.clear();
        fpChunkGroupIds.clear();
        activeWorkbenchDraftPos = null;
        lastDraftMeshRev = Long.MIN_VALUE;
        lastAssetGenForCutout = -1L;
        previewActive = false;
        cachedMediaPreview = null;
        activeMediaPreviewCarCount = 0;
        worldShellWindowsDirty = false;
        lastStickerPreviewSig = Long.MIN_VALUE;
        lastFreePaintPreviewSig = Long.MIN_VALUE;
        lastMediaDeployPreviewSig = Long.MIN_VALUE;
        initialSeedDone = false;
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
        if (state.getBlock() instanceof FreePaintRoofBlock
                && region.getBlockEntity(pos) instanceof FreePaintRoofBlockEntity be) {
            Face facing = NeoForgeLevelBlockSpace.toFace(state.getValue(FreePaintRoofBlock.FACING));
            boolean acOpen = state.hasProperty(FreePaintRoofBlock.OPEN) && state.getValue(FreePaintRoofBlock.OPEN);
            return CustomSceneEmitter.buildFreePaintRoofMesh(
                    "cutout_fpr_" + pos.asLong(), 1L, pos.getX(), pos.getY(), pos.getZ(),
                    facing, be.config(), acOpen, h -> CustomClientAssetCache.rgbaForHash(h) != null);
        }
        return null;
    }

    public WorldVisualIndex worldVisualIndex() { return visualIndex; }
    public ModelCaptureQueue modelCaptureQueue() { return captureQueue; }

    public void markShellWindowsDirty() {
        worldShellWindowsDirty = true;
        var compiler = renderConsumer != null ? renderConsumer.compiler() : null;
        // Re-check any previously window-covered FreePaint cells in case a window was deleted
        if (!lastWindowAffectedPositions.isEmpty()) {
            for (BlockPos prevBp : lastWindowAffectedPositions) {
                if (trackedBePositions.contains(prevBp.asLong())) {
                    pendingDirtyBlockPos.add(prevBp);
                }
            }
            lastWindowAffectedPositions.clear();
        }
        for (StickerEntry win : StickerClientController.allWindows()) {
            if (win == null) continue;
            for (Cell c : win.affectedCells()) {
                BlockPos bp = new BlockPos(c.x(), c.y(), c.z());
                lastWindowAffectedPositions.add(bp);
                // Mark any FreePaint block at this cell for single-block re-classification (stickered <-> unstickered)
                if (trackedBePositions.contains(bp.asLong())) {
                    pendingDirtyBlockPos.add(bp);
                }
                // Mark only shell sections near this window cell
                if (compiler != null && !activeShellSections.isEmpty()) {
                    int sx0 = (c.x() - 8) >> 4, sx1 = (c.x() + 8) >> 4;
                    int sy0 = (c.y() - 4) >> 4, sy1 = (c.y() + 4) >> 4;
                    int sz0 = (c.z() - 8) >> 4, sz1 = (c.z() + 8) >> 4;
                    for (int sx = sx0; sx <= sx1; sx++) {
                        for (int sy = sy0; sy <= sy1; sy++) {
                            for (int sz = sz0; sz <= sz1; sz++) {
                                BlockPos sec = new BlockPos(sx, sy, sz);
                                if (activeShellSections.containsKey(sec)) {
                                    dirtyShellSections.add(sec);
                                }
                            }
                        }
                    }
                }
            }
        }
        // Also re-check any already-submitted shell section in case a window was deleted
        dirtyShellSections.addAll(submittedShellSectionSigs.keySet());
    }

    /**
     * Collects all world cells covered by active world windows that belong to a managed static shell
     * in {@link #activeShellSections} so {@code OpeningCutoutController} yields single ownership.
     */
    public Set<Cell> collectWindowCoveredShellCells(List<StickerEntry> windows) {
        if (windows == null || windows.isEmpty() || activeShellSections.isEmpty() || renderConsumer == null) {
            return Set.of();
        }
        var compiler = renderConsumer.compiler();
        Set<Cell> out = null;
        for (int i = 0, n = windows.size(); i < n; i++) {
            StickerEntry win = windows.get(i);
            if (win == null || win.mode() != StickerMode.WINDOW) continue;
            for (Cell c : win.affectedCells()) {
                if (isCellCoveredByAnyShell(compiler, c.x(), c.y(), c.z())) {
                    if (out == null) out = new HashSet<>();
                    out.add(c);
                }
            }
        }
        return out == null ? Set.of() : Set.copyOf(out);
    }

    private boolean isCellCoveredByAnyShell(
            willow.train.hexie.mc.neoforge1211.render.NeoForgeModelMeshCompiler compiler, int x, int y, int z) {
        int sx0 = (x - 8) >> 4, sx1 = (x + 8) >> 4;
        int sy0 = (y - 4) >> 4, sy1 = (y + 4) >> 4;
        int sz0 = (z - 8) >> 4, sz1 = (z + 8) >> 4;
        for (int sx = sx0; sx <= sx1; sx++) {
            for (int sy = sy0; sy <= sy1; sy++) {
                for (int sz = sz0; sz <= sz1; sz++) {
                    Map<BlockPos, BlockState> owners = activeShellSections.get(new BlockPos(sx, sy, sz));
                    if (owners == null || owners.isEmpty()) continue;
                    for (var e : owners.entrySet()) {
                        if (compiler.isCellCoveredByShell(e.getKey(), e.getValue(), x, y, z)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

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

        boolean firstScan = !initialSeedDone;
        boolean assetChanged = curAssetGen != lastWorldScanAssetGen;
        if (assetChanged) {
            lastWorldScanAssetGen = curAssetGen;
        }
        tickSableDirtyChunksScratch.clear();

        // 1. One-time initial seed of already-loaded chunks on world join / resource reload (NEVER re-run on camera movement!)
        if (firstScan) {
            initialSeedDone = true;
            for (int dx = -radius; dx <= radius; dx++) {
                int cx = cx0 + dx;
                for (int dz = -radius; dz <= radius; dz++) {
                    int cz = cz0 + dz;
                    if (level.hasChunk(cx, cz)) {
                        long key = ChunkPos.asLong(cx, cz);
                        if (!loadedChunkKeys.contains(key)) {
                            pendingLoadChunks.add(key);
                        }
                    }
                }
            }
        }

        // 2. Unbind ONLY chunks unloaded by MC ChunkEvent.Unload
        long worldGameTime = level.getGameTime();
        if (!pendingUnloadChunks.isEmpty()) {
            var uit = pendingUnloadChunks.iterator();
            while (uit.hasNext()) {
                long key = uit.next();
                uit.remove();
                unloadSingleChunk(key, worldGameTime);
            }
        }

        // 3. Initial scan of ONLY newly loaded chunks from MC ChunkEvent.Load (bounded per tick to avoid arrival bursts)
        if (!pendingLoadChunks.isEmpty()) {
            int loadedNow = 0;
            var lit = pendingLoadChunks.iterator();
            while (lit.hasNext() && loadedNow < MAX_CHUNKS_LOADED_PER_TICK) {
                long key = lit.next();
                lit.remove();
                loadSingleChunk(level, key);
                tickSableDirtyChunksScratch.add(key);
                loadedNow++;
            }
        }

        // 4. Event-driven single-block / single-BE updates (ZERO chunk scan, ZERO 4096-block section scan!)
        if (!pendingDirtyBlockPos.isEmpty()) {
            var pit = pendingDirtyBlockPos.iterator();
            while (pit.hasNext()) {
                BlockPos pos = pit.next();
                pit.remove();
                long key = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
                tickSableDirtyChunksScratch.add(key);
                applySingleBlockUpdate(level, pos, key);
            }
        }

        // 5. Asset download completion: refresh ONLY chunks that actually reference custom paint/workbench assets
        if (assetChanged && !firstScan) {
            for (var e : activeFpChunks.entrySet()) {
                CachedWorldFpChunk cached = e.getValue();
                if (cached != null && !cached.paintHashes.isEmpty()) {
                    dirtyFpChunks.add(e.getKey());
                }
            }
            for (var e : chunkBuckets.entrySet()) {
                if (!e.getValue().cells.isEmpty()) {
                    dirtyCellsChunks.add(e.getKey());
                }
            }
        }

        // 6. Refresh PassengerPanelGlassOverlay ONLY when a display panel block was actually added/changed/removed
        if (displayGlassDirty) {
            displayGlassDirty = false;
            List<PassengerPanelGlassOverlay.StaticEntry> allGlass = new ArrayList<>();
            for (ChunkBucket b : chunkBuckets.values()) {
                if (!b.displayGlass.isEmpty()) {
                    allGlass.addAll(b.displayGlass.values());
                }
            }
            PassengerPanelGlassOverlay.updateStaticEntries(allGlass);
        }

        // 7. Check active workbench live-editor draft ONLY against tracked workbench blocks (O(1), 0-2 blocks)
        BlockPos foundDraft = null;
        if (!trackedWorkbenchPositions.isEmpty()) {
            for (BlockPos wbPos : trackedWorkbenchPositions) {
                if (ModelWorkbenchScreen.activeEditorDraft(wbPos) != null) {
                    foundDraft = wbPos;
                    break;
                }
            }
        }
        if (!Objects.equals(foundDraft, activeWorkbenchDraftPos)) {
            BlockPos prevDraft = activeWorkbenchDraftPos;
            activeWorkbenchDraftPos = foundDraft;
            if (prevDraft != null) {
                applySingleBlockUpdate(level, prevDraft, ChunkPos.asLong(prevDraft.getX() >> 4, prevDraft.getZ() >> 4));
            }
            if (foundDraft != null) {
                applySingleBlockUpdate(level, foundDraft, ChunkPos.asLong(foundDraft.getX() >> 4, foundDraft.getZ() >> 4));
            }
        }

        // 8. Clear any removed assembly bench gizmo channels cleanly
        if (!staleBenchGizmoChannels.isEmpty()) {
            RenderSubmission.Builder gb = RenderSubmission.builder("world_bench_clear", worldGameTime, 1.0f);
            for (String ch : staleBenchGizmoChannels) {
                gb.addGizmoOverlay(new GizmoOverlaySubmission(
                        ch, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of()));
            }
            staleBenchGizmoChannels.clear();
            HexieCore.renderer().submit(gb.build());
        }

        Vec camera = cameraVec(mc);

        // 9. Emit ONLY chunks whose non-FP HeXie blocks/BEs actually changed ("world:<chunkKey>")
        // Urgent single-block edits always emit immediately (0-tick latency); bulk chunk arrivals are paced smoothly.
        boolean anyStaticChunkEmitted = false;
        long bulkEmitStartNs = System.nanoTime();
        if (!dirtyCellsChunks.isEmpty()) {
            int bulkEmitted = 0;
            var cit = dirtyCellsChunks.iterator();
            while (cit.hasNext()) {
                long key = cit.next();
                boolean urgent = urgentDirtyCellsChunks.remove(key);
                if (!urgent && (bulkEmitted >= MAX_BULK_CELL_CHUNKS_PER_TICK
                        || (bulkEmitted > 0 && System.nanoTime() - bulkEmitStartNs >= MAX_BULK_WORLD_EMIT_BUDGET_NS))) {
                    continue;
                }
                cit.remove();
                if (!urgent) bulkEmitted++;
                ChunkBucket b = chunkBuckets.get(key);
                if (b == null || b.isCellsAndGizmosEmpty()) {
                    if (b != null && b.staticSubmitted) {
                        b.staticSubmitted = false;
                        HexieCore.renderer().submit(worldEmitter.removeStaticChunk(key, worldGameTime));
                        anyStaticChunkEmitted = true;
                    }
                    if (b != null && b.isCompletelyEmpty()) {
                        chunkBuckets.remove(key);
                    }
                } else {
                    List<StickerEntry> chunkStickers = b.stickersByPos.isEmpty() ? List.of() : collectBucketStickers(b);
                    HexieCore.renderer().submit(worldEmitter.emitStaticChunk(
                            key, worldGameTime, b.cells.values(), chunkStickers, b.benchGizmos.values(), camera));
                    b.staticSubmitted = true;
                    anyStaticChunkEmitted = true;
                }
            }
        }
        // Advance 20 Hz animation chasers for active world doors, couplers, wipers, consoles & fence doors
        worldEmitter.tickAnimatedWorldBlocks(worldGameTime);
        animFrameCounter++;
        worldEmitter.emitAnimatedWorldTick(animFrameCounter, camera)
                .ifPresent(HexieCore.renderer()::submit);

        // 10. Emit standalone world attached bogeys ONLY when BogeyAttachmentStore actually changed
        long curBogeyStoreRev = willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore.clientRevision();
        if (firstScan || curBogeyStoreRev != lastBogeyStoreRev) {
            lastBogeyStoreRev = curBogeyStoreRev;
            List<BogeyAttachmentPayload> nextBogeys = new ArrayList<>();
            willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore.collectClientEntriesInRange(
                    cx0, cz0, Math.max(radius, 32), nextBogeys);
            if (!nextBogeys.equals(cachedAttachedBogeys)) {
                cachedAttachedBogeys = nextBogeys;
                if (nextBogeys.isEmpty()) {
                    if (worldBogeysSubmitted) {
                        worldBogeysSubmitted = false;
                        HexieCore.renderer().submit(RenderSubmission.builder(SOURCE_WORLD_BOGEYS, worldGameTime, 1.0f).build());
                    }
                } else {
                    worldBogeysSubmitted = true;
                    HexieCore.renderer().submit(worldEmitter.emitAttachedWorldBogeys(
                            SOURCE_WORLD_BOGEYS, worldGameTime, nextBogeys));
                }
            }
        }

        // 11. Emit ONLY dirty FreePaint chunks ("world_fp:<chunkKey>") — paced smoothly on high-speed chunk arrival
        if (!dirtyFpChunks.isEmpty()) {
            emitDirtyFreePaintChunks(worldGameTime, curAssetGen, assetChanged, bulkEmitStartNs);
        }

        // 12. Emit ONLY dirty static shell sections ("world_shell:<secPos>")
        if (!dirtyShellSections.isEmpty() || worldShellWindowsDirty) {
            boolean syncOwnership = worldShellWindowsDirty || anyStaticChunkEmitted;
            worldShellWindowsDirty = false;
            emitDirtyShellSections(worldGameTime, bulkEmitStartNs);
            if (syncOwnership && StickerClientController.hasAnyWorldWindows()) {
                StickerClientController.syncFreePaintExternalOwnership();
            }
        } else if (anyStaticChunkEmitted && StickerClientController.hasAnyWorldWindows()) {
            StickerClientController.syncFreePaintExternalOwnership();
        }

        // 13. Emit ONLY dirty world decal chunks ("world_decal:<chunkKey>") — O(1) skip when no decals changed!
        emitWorldSurfaceProjectedDecals(level, cx0, cz0, radius, firstScan || assetChanged);
        sablePlotBridge.onClientTick(level, renderConsumer, tickCounter, worldGameTime, curAssetGen, assetChanged, tickSableDirtyChunksScratch);
        emitWorldPlacementPreview(mc, level);
    }

    private static List<StickerEntry> collectBucketStickers(ChunkBucket b) {
        Map<UUID, StickerEntry> uniq = new LinkedHashMap<>();
        for (List<StickerEntry> list : b.stickersByPos.values()) {
            for (StickerEntry se : list) {
                uniq.putIfAbsent(se.id(), se);
            }
        }
        return uniq.isEmpty() ? List.of() : new ArrayList<>(uniq.values());
    }

    private void unloadSingleChunk(long chunkKey, long tick) {
        loadedChunkKeys.remove(chunkKey);
        dirtyCellsChunks.remove(chunkKey);
        urgentDirtyCellsChunks.remove(chunkKey);
        dirtyFpChunks.remove(chunkKey);
        urgentDirtyFpChunks.remove(chunkKey);
        dirtyDecalChunks.remove(chunkKey);
        ChunkBucket b = chunkBuckets.remove(chunkKey);
        if (b != null) {
            for (BlockPos bp : b.cells.keySet()) trackedBePositions.remove(bp.asLong());
            for (BlockPos bp : b.fpCells.keySet()) trackedBePositions.remove(bp.asLong());
            for (BlockPos bp : b.benchChannels.keySet()) trackedBePositions.remove(bp.asLong());
            for (String ch : b.benchChannels.values()) staleBenchGizmoChannels.add(ch);
            for (BlockPos wb : b.workbenchPositions) trackedWorkbenchPositions.remove(wb);
            if (!b.displayGlass.isEmpty()) displayGlassDirty = true;
            if (b.staticSubmitted && worldEmitter != null) {
                HexieCore.renderer().submit(worldEmitter.removeStaticChunk(chunkKey, tick));
            }
            for (BlockPos secPos : b.shellSectionKeys) {
                activeShellSections.remove(secPos);
                dirtyShellSections.remove(secPos);
                if (submittedShellSectionSigs.remove(secPos) != null) {
                    HexieCore.renderer().submit(RenderSubmission.builder(
                            SOURCE_WORLD_SHELL_PREFIX + secPos.asLong(), tick, 1.0f).build());
                }
            }
        }
        if (activeFpChunks.remove(chunkKey) != null || submittedFpChunks.remove(chunkKey)) {
            submittedFpChunks.remove(chunkKey);
            HexieCore.renderer().submit(RenderSubmission.builder(
                    SOURCE_WORLD_FP_PREFIX + chunkKey, tick, 1.0f).build());
        }
        CachedWorldDecalChunk removedDecal = worldDecalChunks.remove(chunkKey);
        if (removedDecal != null) {
            unindexDecalChunkSamples(chunkKey, removedDecal.sampleBlocks());
        }
        if (submittedDecalChunks.remove(chunkKey)) {
            HexieCore.renderer().submit(RenderSubmission.builder(
                    SOURCE_WORLD_DECAL_PREFIX + chunkKey, tick, 1.0f).build());
        }
    }

    private void loadSingleChunk(ClientLevel level, long chunkKey) {
        int cx = ChunkPos.getX(chunkKey);
        int cz = ChunkPos.getZ(chunkKey);
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        if (chunk == null) return;
        loadedChunkKeys.add(chunkKey);

        ChunkBucket bucket = chunkBuckets.get(chunkKey);
        Map<BlockPos, BlockEntity> blockEntities = chunk.getBlockEntities();
        if (!blockEntities.isEmpty()) {
            for (BlockEntity be : blockEntities.values()) {
                if (be.isRemoved()) continue;
                BlockState state = be.getBlockState();
                if (!isHeXieBlock(state)) continue;
                if (bucket == null) bucket = chunkBuckets.computeIfAbsent(chunkKey, k -> new ChunkBucket());
                updateBlockPosInBucket(level, chunkKey, bucket, be.getBlockPos().immutable(), state, be);
            }
        }

        // Initial one-time palette-filtered shell scan for this newly loaded chunk only
        var compiler = renderConsumer != null ? renderConsumer.compiler() : null;
        if (compiler != null) {
            net.minecraft.world.level.chunk.LevelChunkSection[] sections = chunk.getSections();
            int minSecY = chunk.getMinSection();
            int chunkMinX = chunk.getPos().getMinBlockX();
            int chunkMinZ = chunk.getPos().getMinBlockZ();
            for (int si = 0; si < sections.length; si++) {
                var sec = sections[si];
                if (sec == null || sec.hasOnlyAir() || !sec.maybeHas(compiler::isShellOwnerState)) continue;
                int sy = minSecY + si;
                int baseY = sy << 4;
                Map<BlockPos, BlockState> owners = null;
                for (int ly = 0; ly < 16; ly++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            BlockState st = sec.getBlockState(lx, ly, lz);
                            if (compiler.isShellOwnerState(st)) {
                                if (owners == null) owners = new LinkedHashMap<>(8);
                                owners.put(new BlockPos(chunkMinX + lx, baseY + ly, chunkMinZ + lz), st);
                            }
                        }
                    }
                }
                if (owners != null) {
                    BlockPos secPos = new BlockPos(cx, sy, cz);
                    if (bucket == null) bucket = chunkBuckets.computeIfAbsent(chunkKey, k -> new ChunkBucket());
                    bucket.shellSectionKeys.add(secPos);
                    activeShellSections.put(secPos, owners);
                    dirtyShellSections.add(secPos);
                    if (StickerClientController.hasAnyWorldWindows()) {
                        worldShellWindowsDirty = true;
                    }
                }
            }
        }
        // If any active decal sits in/next to this newly loaded chunk, mark that decal chunk dirty
        List<StickerEntry> allDecals = StickerClientController.allDecals();
        if (!allDecals.isEmpty()) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    long nbKey = ChunkPos.asLong(cx + dx, cz + dz);
                    if (worldDecalChunks.containsKey(nbKey)) {
                        dirtyDecalChunks.add(nbKey);
                    }
                }
            }
            for (int i = 0, n = allDecals.size(); i < n; i++) {
                StickerEntry d = allDecals.get(i);
                if (d != null && d.mode() == StickerMode.DECAL
                        && (d.anchorCell().x() >> 4) == cx && (d.anchorCell().z() >> 4) == cz) {
                    dirtyDecalChunks.add(chunkKey);
                    break;
                }
            }
        }
    }

    private void applySingleBlockUpdate(ClientLevel level, BlockPos pos, long chunkKey) {
        int cx = ChunkPos.getX(chunkKey);
        int cz = ChunkPos.getZ(chunkKey);
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        if (chunk == null) return;
        BlockState state = chunk.getBlockState(pos);
        BlockEntity be = chunk.getBlockEntity(pos);
        ChunkBucket bucket = chunkBuckets.get(chunkKey);
        if (be == null || be.isRemoved() || !isHeXieBlock(state)) {
            trackedBePositions.remove(pos.asLong());
            if (bucket != null) {
                removeBlockPosFromBucket(chunkKey, bucket, pos);
            }
            return;
        }
        if (bucket == null) {
            bucket = chunkBuckets.computeIfAbsent(chunkKey, k -> new ChunkBucket());
        }
        updateBlockPosInBucket(level, chunkKey, bucket, pos, state, be);
        if (dirtyCellsChunks.contains(chunkKey)) urgentDirtyCellsChunks.add(chunkKey);
        if (dirtyFpChunks.contains(chunkKey)) urgentDirtyFpChunks.add(chunkKey);
    }

    private void removeBlockPosFromBucket(long chunkKey, ChunkBucket bucket, BlockPos pos) {
        boolean cellsChanged = bucket.cells.remove(pos) != null;
        if (bucket.stickersByPos.remove(pos) != null) cellsChanged = true;
        if (bucket.benchGizmos.remove(pos) != null) cellsChanged = true;
        String removedCh = bucket.benchChannels.remove(pos);
        if (removedCh != null) {
            staleBenchGizmoChannels.add(removedCh);
        }
        if (bucket.workbenchPositions.remove(pos)) {
            trackedWorkbenchPositions.remove(pos);
        }
        if (bucket.displayGlass.remove(pos) != null) {
            displayGlassDirty = true;
        }
        boolean fpChanged = bucket.fpCells.remove(pos) != null;
        if (cellsChanged) {
            dirtyCellsChunks.add(chunkKey);
            urgentDirtyCellsChunks.add(chunkKey);
        }
        if (fpChanged) {
            dirtyFpChunks.add(chunkKey);
            urgentDirtyFpChunks.add(chunkKey);
        }
    }

    private void updateBlockPosInBucket(ClientLevel level, long chunkKey, ChunkBucket bucket,
                                        BlockPos pos, BlockState state, BlockEntity be) {
        trackedBePositions.add(pos.asLong());

        if (be instanceof CarriageAssemblyBenchBlockEntity benchBe) {
            String ch = "bench_" + pos.asLong();
            GizmoOverlaySubmission nextGizmo = benchBe.bench().buildOverlay(ch);
            boolean changed = !Objects.equals(bucket.benchGizmos.put(pos, nextGizmo), nextGizmo);
            bucket.benchChannels.put(pos, ch);
            staleBenchGizmoChannels.remove(ch);
            if (bucket.cells.remove(pos) != null) changed = true;
            if (bucket.fpCells.remove(pos) != null) dirtyFpChunks.add(chunkKey);
            if (changed) dirtyCellsChunks.add(chunkKey);
            return;
        }

        if (be instanceof ModelWorkbenchBlockEntity) {
            bucket.workbenchPositions.add(pos);
            trackedWorkbenchPositions.add(pos);
            if (ModelWorkbenchScreen.activeEditorDraft(pos) != null) {
                boolean changed = bucket.cells.remove(pos) != null;
                if (changed) dirtyCellsChunks.add(chunkKey);
                return;
            }
        } else if (bucket.workbenchPositions.remove(pos)) {
            trackedWorkbenchPositions.remove(pos);
        }

        // Unstickered FreePaint blocks -> per-chunk merged WorldFpCell (independent of world:<chunk>)
        WorldFpCell nextFp = tryBuildWorldFpCell(pos, state, be);
        if (nextFp != null) {
            boolean fpChanged = !Objects.equals(bucket.fpCells.put(pos, nextFp), nextFp);
            boolean cellsChanged = bucket.cells.remove(pos) != null;
            if (bucket.stickersByPos.remove(pos) != null) cellsChanged = true;
            if (bucket.displayGlass.remove(pos) != null) displayGlassDirty = true;
            if (fpChanged) dirtyFpChunks.add(chunkKey);
            if (cellsChanged) dirtyCellsChunks.add(chunkKey);
            return;
        } else if (bucket.fpCells.remove(pos) != null) {
            dirtyFpChunks.add(chunkKey);
        }

        BlockStateData stateData = toBlockStateData(level, state, be);
        if (stateData.isAir()) {
            removeBlockPosFromBucket(chunkKey, bucket, pos);
            return;
        }

        if (PassengerDisplayPanel.supports(state.getBlock())
                && PassengerDisplayPanel.isRoot(state)
                && PanelDisplayMount.get(state) != PanelDisplayMount.NONE
                && !PassengerPanelModels.glass(state).isEmpty()) {
            var entry = new PassengerPanelGlassOverlay.StaticEntry(pos, state);
            if (!Objects.equals(bucket.displayGlass.put(pos, entry), entry)) {
                displayGlassDirty = true;
            }
        } else if (bucket.displayGlass.remove(pos) != null) {
            displayGlassDirty = true;
        }

        Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
        List<WorldBogey> supports = resolveHeadMountedBogey(cell, stateData);
        WorldCell nextCell = supports.isEmpty() ? new WorldCell(cell, stateData) : new WorldCell(cell, stateData, supports);
        boolean cellsChanged = !Objects.equals(bucket.cells.put(pos, nextCell), nextCell);

        if (be instanceof FreePaintPanelBlockEntity || be instanceof FreePaintRoofBlockEntity
                || be instanceof FreePaintOmniBlockEntity) {
            List<StickerEntry> touching = StickerClientController.worldWindowStickersTouching(pos);
            if (touching.isEmpty()) {
                if (bucket.stickersByPos.remove(pos) != null) cellsChanged = true;
            } else {
                List<StickerEntry> copy = List.copyOf(touching);
                if (!Objects.equals(bucket.stickersByPos.put(pos, copy), copy)) cellsChanged = true;
            }
        } else if (bucket.stickersByPos.remove(pos) != null) {
            cellsChanged = true;
        }

        if (cellsChanged) {
            dirtyCellsChunks.add(chunkKey);
        }
    }

    private static WorldFpCell tryBuildWorldFpCell(BlockPos pos, BlockState state, BlockEntity be) {
        if (be instanceof FreePaintPanelBlockEntity fpBe) {
            if (!StickerClientController.worldWindowStickersTouching(pos).isEmpty()) return null;
            Face facing = state.hasProperty(FreePaintPanelBlock.FACING)
                    ? NeoForgeLevelBlockSpace.toFace(state.getValue(FreePaintPanelBlock.FACING))
                    : Face.NORTH;
            return new WorldFpCell(0, pos.getX(), pos.getY(), pos.getZ(), facing, fpBe.config(), null, false, null);
        }
        if (be instanceof FreePaintRoofBlockEntity frBe) {
            if (!StickerClientController.worldWindowStickersTouching(pos).isEmpty()) return null;
            Face facing = state.hasProperty(FreePaintRoofBlock.FACING)
                    ? NeoForgeLevelBlockSpace.toFace(state.getValue(FreePaintRoofBlock.FACING))
                    : Face.NORTH;
            boolean acOpen = state.hasProperty(FreePaintRoofBlock.OPEN) && state.getValue(FreePaintRoofBlock.OPEN);
            return new WorldFpCell(1, pos.getX(), pos.getY(), pos.getZ(), facing, null, frBe.config(), acOpen, null);
        }
        if (be instanceof FreePaintOmniBlockEntity foBe) {
            if (!StickerClientController.worldWindowStickersTouching(pos).isEmpty()) return null;
            Face facing = state.hasProperty(FreePaintOmniBlock.FACING)
                    ? NeoForgeLevelBlockSpace.toFace(state.getValue(FreePaintOmniBlock.FACING))
                    : Face.NORTH;
            return new WorldFpCell(2, pos.getX(), pos.getY(), pos.getZ(), facing, null, null, false, foBe.config());
        }
        return null;
    }

    private void emitDirtyShellSections(long tick, long budgetStartNs) {
        if (renderConsumer == null || dirtyShellSections.isEmpty()) return;
        var compiler = renderConsumer.compiler();
        List<StickerEntry> allWindows = StickerClientController.allWindows();

        int emitted = 0;
        var it = dirtyShellSections.iterator();
        while (it.hasNext()) {
            if (emitted >= MAX_BULK_SHELL_SECTIONS_PER_TICK
                    || (emitted > 0 && System.nanoTime() - budgetStartNs >= MAX_BULK_WORLD_EMIT_BUDGET_NS)) {
                break;
            }
            BlockPos secPos = it.next();
            it.remove();
            emitted++;
            String srcId = SOURCE_WORLD_SHELL_PREFIX + secPos.asLong();
            Map<BlockPos, BlockState> owners = activeShellSections.get(secPos);
            if (owners == null || owners.isEmpty()) {
                if (submittedShellSectionSigs.remove(secPos) != null) {
                    HexieCore.renderer().submit(RenderSubmission.builder(srcId, tick, 1.0f).build());
                }
                continue;
            }

            int ox = secPos.getX() << 4;
            int oy = secPos.getY() << 4;
            int oz = secPos.getZ() << 4;
            long gid = shellSectionGroupIds.computeIfAbsent(secPos.immutable(), k -> nextWorldShellGroupId.getAndIncrement());

            List<ModelPartRef> parts = new ArrayList<>(owners.size());
            long secSig = 31L;
            for (var oe : owners.entrySet()) {
                BlockPos root = oe.getKey();
                BlockState st = oe.getValue();
                String geomId = renderConsumer.registerBlockStateGeometry(st);
                if (geomId.isEmpty()) continue;
                parts.add(new ModelPartRef(
                        geomId, "atlas:blocks",
                        RenderPose.translated(root.getX() - ox, root.getY() - oy, root.getZ() - oz),
                        InstanceParams.DEFAULT));
                secSig = secSig * 31L + root.asLong();
                secSig = secSig * 31L + Block.getId(st);
            }
            if (parts.isEmpty()) {
                if (submittedShellSectionSigs.remove(secPos) != null) {
                    HexieCore.renderer().submit(RenderSubmission.builder(srcId, tick, 1.0f).build());
                }
                continue;
            }

            RenderSubmission.Builder sb = RenderSubmission.builder(srcId, tick, 1.0f);
            long winSeq = 1L;
            if (!allWindows.isEmpty()) {
                for (int wi = 0, wn = allWindows.size(); wi < wn; wi++) {
                    StickerEntry win = allWindows.get(wi);
                    if (win == null || win.mode() != StickerMode.WINDOW) continue;
                    boolean touches = false;
                    for (Cell c : win.affectedCells()) {
                        for (var oe : owners.entrySet()) {
                            if (compiler.isCellCoveredByShell(oe.getKey(), oe.getValue(), c.x(), c.y(), c.z())) {
                                touches = true;
                                break;
                            }
                        }
                        if (touches) break;
                    }
                    if (!touches) continue;
                    OpeningCutoutSubmission base = win.toChannelFSubmission(gid, winSeq++);
                    Vec wPos = base.placement().translation();
                    RenderPose localPlacement = RenderPose.translated(wPos.x() - ox, wPos.y() - oy, wPos.z() - oz);
                    sb.addOpening(new OpeningCutoutSubmission(
                            gid, base.openingId(), base.kind(), localPlacement, base.inwardNormal(),
                            base.maskOrImageId(), base.parameters()));
                    secSig = secSig * 31L + win.id().hashCode();
                    secSig = secSig * 31L + win.revision();
                }
            }

            long rev = Math.max(1L, Math.abs(secSig ^ (parts.size() * 0x9E3779B97F4A7C15L)));
            Long prevSig = submittedShellSectionSigs.get(secPos);
            if (prevSig != null && prevSig.longValue() == rev) {
                continue;
            }
            submittedShellSectionSigs.put(secPos.immutable(), rev);
            sb.addGroup(new ActionGroupFrame(
                    gid, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    rev, RenderPose.translated(ox, oy, oz), Optional.empty(),
                    List.copyOf(parts), InstanceParams.DEFAULT));
            HexieCore.renderer().submit(sb.build());
        }
    }

    private void emitDirtyFreePaintChunks(long tick, long curAssetGen, boolean assetChanged, long budgetStartNs) {
        if (renderConsumer == null || dirtyFpChunks.isEmpty()) return;
        var compiler = renderConsumer.compiler();
        Map<String, DynamicTextureSpec> defaults = null;

        int bulkEmitted = 0;
        var it = dirtyFpChunks.iterator();
        while (it.hasNext()) {
            long chunkKey = it.next();
            boolean urgent = urgentDirtyFpChunks.remove(chunkKey);
            if (!urgent && (bulkEmitted >= MAX_BULK_FP_CHUNKS_PER_TICK
                    || (bulkEmitted > 0 && System.nanoTime() - budgetStartNs >= MAX_BULK_WORLD_EMIT_BUDGET_NS))) {
                continue;
            }
            it.remove();
            if (!urgent) bulkEmitted++;
            String srcId = SOURCE_WORLD_FP_PREFIX + chunkKey;
            ChunkBucket b = chunkBuckets.get(chunkKey);
            if (b == null || b.fpCells.isEmpty()) {
                activeFpChunks.remove(chunkKey);
                if (submittedFpChunks.remove(chunkKey)) {
                    HexieCore.renderer().submit(RenderSubmission.builder(srcId, tick, 1.0f).build());
                }
                continue;
            }
            RenderSubmission.Builder sb = RenderSubmission.builder(srcId, tick, 1.0f);
            CachedWorldFpChunk prev = activeFpChunks.get(chunkKey);
            List<WorldFpCell> cellsList = new ArrayList<>(b.fpCells.values());
            CachedWorldFpChunk rebuilt = buildWorldFpChunk(chunkKey, cellsList, curAssetGen, prev, compiler, sb);
            activeFpChunks.put(chunkKey, rebuilt);
            if (rebuilt == null || rebuilt.frame == null) {
                if (submittedFpChunks.remove(chunkKey)) {
                    HexieCore.renderer().submit(RenderSubmission.builder(srcId, tick, 1.0f).build());
                }
                continue;
            }
            if (prev != null && prev.contentSig == rebuilt.contentSig && submittedFpChunks.contains(chunkKey)
                    && !assetChanged && sb.proceduralMeshes().isEmpty()) {
                continue;
            }
            sb.addGroup(rebuilt.frame);
            if (rebuilt.needBase || rebuilt.needRoof || rebuilt.needOmni) {
                if (defaults == null) defaults = CustomClientAssetCache.cachedBuiltinDefaultTextureSpecs();
                addDefaultTex(defaults, CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID, sb);
                addDefaultTex(defaults, CustomSceneEmitter.DEFAULT_FP_BACK_TEX_ID, sb);
                if (rebuilt.needRoof) {
                    for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                        addDefaultTex(defaults, CustomSceneEmitter.defaultRoofSlotTexId(slot), sb);
                    }
                }
                if (rebuilt.needOmni) {
                    for (PaintFace pf : PaintFace.values()) {
                        addDefaultTex(defaults, CustomSceneEmitter.defaultOmniFaceTexId(pf), sb);
                    }
                }
            }
            for (String h : rebuilt.paintHashes) {
                CustomClientAssetCache.DecodedRgba rgba = CustomClientAssetCache.rgbaForHash(h);
                if (rgba != null) {
                    sb.addDynamicTexture(CustomClientAssetCache.toTextureSpec("paint:" + h, rgba));
                }
            }
            submittedFpChunks.add(chunkKey);
            HexieCore.renderer().submit(sb.build());
        }
    }

    private static void addDefaultTex(Map<String, DynamicTextureSpec> defaults, String texId, RenderSubmission.Builder sb) {
        DynamicTextureSpec spec = defaults.get(texId);
        if (spec != null) {
            sb.addDynamicTexture(spec);
        }
    }

    private CachedWorldFpChunk buildWorldFpChunk(
            long chunkKey,
            List<WorldFpCell> fpCells,
            long curAssetGen,
            CachedWorldFpChunk prev,
            willow.train.hexie.mc.neoforge1211.render.NeoForgeModelMeshCompiler compiler,
            RenderSubmission.Builder meshSink) {
        int baseX = ChunkPos.getX(chunkKey) << 4;
        int baseZ = ChunkPos.getZ(chunkKey) << 4;
        int minY = Integer.MAX_VALUE;
        Set<String> hashes = null;
        boolean needBase = false, needRoof = false, needOmni = false;
        long sig = 17L;
        int nCells = fpCells.size();
        long[] cfgSigs = new long[nCells];
        long[] readyMasks = new long[nCells];
        for (int i = 0; i < nCells; i++) {
            WorldFpCell fc = fpCells.get(i);
            if (fc.y() < minY) minY = fc.y();
            long readyMask = 0L;
            int hIdx = 0;
            if (fc.kind() == 0) {
                needBase = true;
                PanelConfig cfg = fc.panelCfg();
                for (String h : cfg.allReferencedHashes()) {
                    if (hashes == null) hashes = new LinkedHashSet<>();
                    hashes.add(h);
                    if (CustomClientAssetCache.rgbaForHash(h) != null) readyMask = readyMask * 31L + (hIdx + 1L);
                    hIdx++;
                }
                long cSig = cfg.renderSignature();
                cfgSigs[i] = cSig;
                readyMasks[i] = readyMask;
                sig = sig * 31L + ((cSig * 31L + fc.facing().ordinal() * 17L + readyMask)
                        ^ BlockPos.asLong(fc.x(), fc.y(), fc.z()));
            } else if (fc.kind() == 1) {
                needBase = true;
                needRoof = true;
                RoofConfig cfg = fc.roofCfg();
                for (String h : cfg.allReferencedHashes()) {
                    if (hashes == null) hashes = new LinkedHashSet<>();
                    hashes.add(h);
                    if (CustomClientAssetCache.rgbaForHash(h) != null) readyMask = readyMask * 31L + (hIdx + 1L);
                    hIdx++;
                }
                long cSig = CustomSceneEmitter.roofSignature(cfg);
                cfgSigs[i] = cSig;
                readyMasks[i] = readyMask;
                sig = sig * 31L + ((cSig * 31L + fc.facing().ordinal() * 13L
                        + (fc.acOpen() ? 1L : 0L) + readyMask) ^ BlockPos.asLong(fc.x(), fc.y(), fc.z()));
            } else {
                needBase = true;
                needOmni = true;
                OmniConfig cfg = fc.omniCfg();
                for (String h : cfg.allReferencedHashes()) {
                    if (hashes == null) hashes = new LinkedHashSet<>();
                    hashes.add(h);
                    if (CustomClientAssetCache.rgbaForHash(h) != null) readyMask = readyMask * 31L + (hIdx + 1L);
                    hIdx++;
                }
                long cSig = CustomSceneEmitter.omniSignature(cfg);
                cfgSigs[i] = cSig;
                readyMasks[i] = readyMask;
                sig = sig * 31L + ((cSig * 31L + fc.facing().ordinal() * 19L + readyMask)
                        ^ BlockPos.asLong(fc.x(), fc.y(), fc.z()));
            }
        }
        long finalSig = sig ^ (nCells * 0x9E3779B97F4A7C15L);
        if (prev != null && prev.contentSig == finalSig) {
            return new CachedWorldFpChunk(prev.groupId, finalSig, prev.rev, curAssetGen,
                    prev.frame, needBase, needRoof, needOmni,
                    hashes == null ? List.of() : List.copyOf(hashes));
        }

        // Instance per-config shared meshes (hexie:fpp_cfg:* / fpr_cfg:* / fpo_cfg:*), matching ordinary blocks
        // & world_shell: each unique paint config is compiled/cached ONCE globally (zero per-chunk disk files,
        // zero per-chunk GPU buffers, and O(1) GPU MDI instancing across every chunk and subsequent pass!).
        int baseY = minY == Integer.MAX_VALUE ? 0 : (minY & ~15);
        List<ModelPartRef> parts = new ArrayList<>(nCells);
        Set<String> checkedGeoms = new HashSet<>(Math.min(nCells, 32));
        java.util.function.Predicate<String> hasTex = h -> CustomClientAssetCache.rgbaForHash(h) != null;
        for (int i = 0; i < nCells; i++) {
            WorldFpCell fc = fpCells.get(i);
            RenderPose localPose = RenderPose.translated(fc.x() - baseX, fc.y() - baseY, fc.z() - baseZ);
            long cSig = cfgSigs[i];
            long readyMask = readyMasks[i];
            if (fc.kind() == 0) {
                String geomId = "hexie:fpp_cfg:" + Long.toHexString(cSig) + "_" + fc.facing().ordinal() + "_" + Long.toHexString(readyMask);
                if (checkedGeoms.add(geomId) && !compiler.tryRestoreProceduralFromCache(geomId, 1L)) {
                    ProceduralMeshSpec spec = CustomSceneEmitter.buildFreePaintPanelMesh(
                            geomId, 1L, 0.0, 0.0, 0.0, fc.facing(), fc.panelCfg(), hasTex);
                    if (meshSink != null) meshSink.addProceduralMesh(spec);
                    else compiler.registerProceduralMesh(spec);
                }
                parts.add(ModelPartRef.of(geomId, CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID, localPose));
            } else if (fc.kind() == 1) {
                String geomId = "hexie:fpr_cfg:" + Long.toHexString(cSig) + "_" + fc.facing().ordinal()
                        + "_" + (fc.acOpen() ? 1 : 0) + "_" + Long.toHexString(readyMask);
                if (checkedGeoms.add(geomId) && !compiler.tryRestoreProceduralFromCache(geomId, 1L)) {
                    ProceduralMeshSpec spec = CustomSceneEmitter.buildFreePaintRoofMesh(
                            geomId, 1L, fc.facing(), fc.roofCfg(), fc.acOpen(), hasTex);
                    if (meshSink != null) meshSink.addProceduralMesh(spec);
                    else compiler.registerProceduralMesh(spec);
                }
                parts.add(ModelPartRef.of(geomId, "solid", localPose));
            } else {
                String geomId = "hexie:fpo_cfg:" + Long.toHexString(cSig) + "_" + fc.facing().ordinal() + "_" + Long.toHexString(readyMask);
                if (checkedGeoms.add(geomId) && !compiler.tryRestoreProceduralFromCache(geomId, 1L)) {
                    ProceduralMeshSpec spec = CustomSceneEmitter.buildFreePaintOmniMesh(
                            geomId, 1L, 0.0, 0.0, 0.0, fc.facing(), fc.omniCfg(), hasTex);
                    if (meshSink != null) meshSink.addProceduralMesh(spec);
                    else compiler.registerProceduralMesh(spec);
                }
                parts.add(ModelPartRef.of(geomId, CustomSceneEmitter.defaultOmniFaceTexId(PaintFace.FRONT), localPose));
            }
        }
        long gid = fpChunkGroupIds.computeIfAbsent(chunkKey, k -> nextWorldFpGroupId.getAndIncrement());
        long rev = Math.max(1L, Math.abs(finalSig));
        ActionGroupFrame frame = new ActionGroupFrame(
                gid, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                rev, RenderPose.translated(baseX, baseY, baseZ), Optional.empty(),
                List.copyOf(parts),
                InstanceParams.DEFAULT);
        return new CachedWorldFpChunk(gid, finalSig, rev, curAssetGen, frame,
                needBase, needRoof, needOmni,
                hashes == null ? List.of() : List.copyOf(hashes));
    }

    private static final CachedWorldChunk EMPTY_CACHED_CHUNK = new CachedWorldChunk(
            0L, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null, Map.of());

    WorldVisualEmitter createSubEmitter(String staticSourceId, String animSourceId) {
        return new WorldVisualEmitter(
                NeoForgeWorldRenderBridge::isRainingAt,
                WORLD_HANDLE_LOOKUP,
                ASSET_AVAILABILITY,
                renderConsumer != null ? renderConsumer.partTriangleSource() : null,
                this::resolveMountedDisplayLayout,
                staticSourceId, animSourceId, false);
    }

    /** Returns {@code true} if {@code pos} is a static-shell owner currently rendered by HeXie (world or Sable plot). */
    public static boolean isManagedShellPos(BlockPos pos) {
        NeoForgeWorldRenderBridge inst = activeInstance;
        if (inst == null || pos == null) return false;
        if (inst.sablePlotBridge.isManagedShellPos(pos)) return true;
        if (inst.activeShellSections.isEmpty()) return false;
        BlockPos sec = new BlockPos(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        Map<BlockPos, BlockState> owners = inst.activeShellSections.get(sec);
        return owners != null && owners.containsKey(pos);
    }

    static CachedWorldChunk scanWorldChunkBounded(
            ClientLevel level, LevelChunk chunk, long tick,
            willow.train.hexie.mc.neoforge1211.render.NeoForgeModelMeshCompiler compiler,
            int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
        Map<BlockPos, BlockEntity> blockEntities = chunk.getBlockEntities();
        List<WorldCell> cells = null;
        List<WorldFpCell> fpCells = null;
        for (BlockEntity be : blockEntities.values()) {
            if (be.isRemoved()) continue;
            BlockPos pos = be.getBlockPos();
            if (pos.getX() < minX || pos.getX() > maxX
                    || pos.getY() < minY || pos.getY() > maxY
                    || pos.getZ() < minZ || pos.getZ() > maxZ) {
                continue;
            }
            BlockState state = be.getBlockState();
            if (state.isAir()) continue;
            if (!HexieCore.MOD_ID.equals(
                    state.getBlock().builtInRegistryHolder().key().location().getNamespace())) {
                continue;
            }
            if (be instanceof FreePaintPanelBlockEntity fpBe) {
                Face facing = state.hasProperty(FreePaintPanelBlock.FACING)
                        ? NeoForgeLevelBlockSpace.toFace(state.getValue(FreePaintPanelBlock.FACING))
                        : Face.NORTH;
                if (fpCells == null) fpCells = new ArrayList<>(8);
                fpCells.add(new WorldFpCell(0, pos.getX(), pos.getY(), pos.getZ(), facing, fpBe.config(), null, false, null));
                continue;
            } else if (be instanceof FreePaintRoofBlockEntity frBe) {
                Face facing = state.hasProperty(FreePaintRoofBlock.FACING)
                        ? NeoForgeLevelBlockSpace.toFace(state.getValue(FreePaintRoofBlock.FACING))
                        : Face.NORTH;
                boolean acOpen = state.hasProperty(FreePaintRoofBlock.OPEN) && state.getValue(FreePaintRoofBlock.OPEN);
                if (fpCells == null) fpCells = new ArrayList<>(8);
                fpCells.add(new WorldFpCell(1, pos.getX(), pos.getY(), pos.getZ(), facing, null, frBe.config(), acOpen, null));
                continue;
            } else if (be instanceof FreePaintOmniBlockEntity foBe) {
                Face facing = state.hasProperty(FreePaintOmniBlock.FACING)
                        ? NeoForgeLevelBlockSpace.toFace(state.getValue(FreePaintOmniBlock.FACING))
                        : Face.NORTH;
                if (fpCells == null) fpCells = new ArrayList<>(8);
                fpCells.add(new WorldFpCell(2, pos.getX(), pos.getY(), pos.getZ(), facing, null, null, false, foBe.config()));
                continue;
            }
            BlockStateData stateData = toBlockStateData(level, state, be);
            if (stateData.isAir()) continue;
            Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
            List<WorldBogey> supports = resolveHeadMountedBogey(cell, stateData);
            if (cells == null) cells = new ArrayList<>(4);
            cells.add(supports.isEmpty() ? new WorldCell(cell, stateData) : new WorldCell(cell, stateData, supports));
        }

        Map<BlockPos, Map<BlockPos, BlockState>> shellSections = null;
        if (compiler != null) {
            net.minecraft.world.level.chunk.LevelChunkSection[] sections = chunk.getSections();
            int minSecY = chunk.getMinSection();
            int chunkMinX = chunk.getPos().getMinBlockX();
            int chunkMinZ = chunk.getPos().getMinBlockZ();
            int cx = chunk.getPos().x;
            int cz = chunk.getPos().z;
            int lx0 = Math.max(0, minX - chunkMinX), lx1 = Math.min(15, maxX - chunkMinX);
            int lz0 = Math.max(0, minZ - chunkMinZ), lz1 = Math.min(15, maxZ - chunkMinZ);
            if (lx0 <= lx1 && lz0 <= lz1) {
                for (int si = 0; si < sections.length; si++) {
                    var sec = sections[si];
                    if (sec == null || sec.hasOnlyAir() || !sec.maybeHas(compiler::isShellOwnerState)) continue;
                    int sy = minSecY + si;
                    int baseY = sy << 4;
                    int ly0 = Math.max(0, minY - baseY), ly1 = Math.min(15, maxY - baseY);
                    if (ly0 > ly1) continue;
                    Map<BlockPos, BlockState> owners = null;
                    for (int ly = ly0; ly <= ly1; ly++) {
                        for (int lz = lz0; lz <= lz1; lz++) {
                            for (int lx = lx0; lx <= lx1; lx++) {
                                BlockState st = sec.getBlockState(lx, ly, lz);
                                if (compiler.isShellOwnerState(st)) {
                                    if (owners == null) owners = new LinkedHashMap<>(8);
                                    owners.put(new BlockPos(chunkMinX + lx, baseY + ly, chunkMinZ + lz), st);
                                }
                            }
                        }
                    }
                    if (owners != null) {
                        if (shellSections == null) shellSections = new LinkedHashMap<>(4);
                        shellSections.put(new BlockPos(cx, sy, cz), owners);
                    }
                }
            }
        }
        if (cells == null && fpCells == null && shellSections == null) {
            return EMPTY_CACHED_CHUNK;
        }
        return new CachedWorldChunk(
                tick,
                cells == null ? List.of() : cells,
                fpCells == null ? List.of() : fpCells,
                List.of(), List.of(), List.of(), List.of(), null,
                shellSections == null ? Map.of() : shellSections);
    }

    private static CachedWorldChunk scanWorldChunk(ClientLevel level, LevelChunk chunk, long tick,
                                                   willow.train.hexie.mc.neoforge1211.render.NeoForgeModelMeshCompiler compiler) {
        Map<BlockPos, BlockEntity> blockEntities = chunk.getBlockEntities();
        List<WorldCell> cells = null;
        List<WorldFpCell> fpCells = null;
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

            // Route unstickered FreePaint blocks directly into per-chunk WorldFpCell (referencing shared
            // GPU-resident hexie:fpp_cfg / fpr_cfg / fpo_cfg assets; zero global WorldVisualEmitter rebuild!).
            if (be instanceof FreePaintPanelBlockEntity fpBe) {
                List<StickerEntry> touching = StickerClientController.worldWindowStickersTouching(pos);
                if (touching.isEmpty()) {
                    Face facing = state.hasProperty(FreePaintPanelBlock.FACING)
                            ? NeoForgeLevelBlockSpace.toFace(state.getValue(FreePaintPanelBlock.FACING))
                            : Face.NORTH;
                    if (fpCells == null) fpCells = new ArrayList<>(8);
                    fpCells.add(new WorldFpCell(0, pos.getX(), pos.getY(), pos.getZ(), facing, fpBe.config(), null, false, null));
                    continue;
                }
            } else if (be instanceof FreePaintRoofBlockEntity frBe) {
                List<StickerEntry> touching = StickerClientController.worldWindowStickersTouching(pos);
                if (touching.isEmpty()) {
                    Face facing = state.hasProperty(FreePaintRoofBlock.FACING)
                            ? NeoForgeLevelBlockSpace.toFace(state.getValue(FreePaintRoofBlock.FACING))
                            : Face.NORTH;
                    boolean acOpen = state.hasProperty(FreePaintRoofBlock.OPEN) && state.getValue(FreePaintRoofBlock.OPEN);
                    if (fpCells == null) fpCells = new ArrayList<>(8);
                    fpCells.add(new WorldFpCell(1, pos.getX(), pos.getY(), pos.getZ(), facing, null, frBe.config(), acOpen, null));
                    continue;
                }
            } else if (be instanceof FreePaintOmniBlockEntity foBe) {
                List<StickerEntry> touching = StickerClientController.worldWindowStickersTouching(pos);
                if (touching.isEmpty()) {
                    Face facing = state.hasProperty(FreePaintOmniBlock.FACING)
                            ? NeoForgeLevelBlockSpace.toFace(state.getValue(FreePaintOmniBlock.FACING))
                            : Face.NORTH;
                    if (fpCells == null) fpCells = new ArrayList<>(8);
                    fpCells.add(new WorldFpCell(2, pos.getX(), pos.getY(), pos.getZ(), facing, null, null, false, foBe.config()));
                    continue;
                }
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

        // Single-pass static shell section scan using O(1) section palette bitset (maybeHas)
        Map<BlockPos, Map<BlockPos, BlockState>> shellSections = null;
        if (compiler != null) {
            net.minecraft.world.level.chunk.LevelChunkSection[] sections = chunk.getSections();
            int minSecY = chunk.getMinSection();
            int chunkMinX = chunk.getPos().getMinBlockX();
            int chunkMinZ = chunk.getPos().getMinBlockZ();
            int cx = chunk.getPos().x;
            int cz = chunk.getPos().z;
            for (int si = 0; si < sections.length; si++) {
                var sec = sections[si];
                if (sec == null || sec.hasOnlyAir() || !sec.maybeHas(compiler::isShellOwnerState)) {
                    continue;
                }
                int sy = minSecY + si;
                int baseY = sy << 4;
                Map<BlockPos, BlockState> owners = null;
                for (int ly = 0; ly < 16; ly++) {
                    for (int lz = 0; lz < 16; lz++) {
                        for (int lx = 0; lx < 16; lx++) {
                            BlockState st = sec.getBlockState(lx, ly, lz);
                            if (compiler.isShellOwnerState(st)) {
                                if (owners == null) owners = new LinkedHashMap<>(8);
                                owners.put(new BlockPos(chunkMinX + lx, baseY + ly, chunkMinZ + lz), st);
                            }
                        }
                    }
                }
                if (owners != null) {
                    if (shellSections == null) shellSections = new LinkedHashMap<>(4);
                    shellSections.put(new BlockPos(cx, sy, cz), owners);
                }
            }
        }

        if (cells == null && fpCells == null && displayGlass == null && stickers == null
                && benchGizmos == null && workbenchDraft == null && shellSections == null) {
            return EMPTY_CACHED_CHUNK;
        }
        return new CachedWorldChunk(
                tick,
                cells == null ? List.of() : cells,
                fpCells == null ? List.of() : fpCells,
                displayGlass == null ? List.of() : displayGlass,
                stickers == null ? List.of() : stickers,
                benchGizmos == null ? List.of() : benchGizmos,
                benchChannels == null ? List.of() : benchChannels,
                workbenchDraft,
                shellSections == null ? Map.of() : shellSections);
    }

    /** Per-render-frame Sable plot pose &amp; live editor/sticker preview updates (world animations run at 20Hz). */
    private void onRenderFrame(long frameId, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || worldEmitter == null) return;
        float pt = Float.isFinite(partialTick) ? Math.max(0.0f, Math.min(1.0f, partialTick)) : 0.0f;
        sablePlotBridge.onRenderFrame(mc.level, frameId, pt);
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
        if ("crh2a_physical_head".equals(stateData.blockId().path())) {
            // SimuRail's PhysicalHeadBogeyBlockEntity owns & renders the physical head's bogey.
            return List.of();
        }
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
        float unselectedOpacity = ModelWorkbenchScreen.activeEditorUnselectedOpacity(pos);
        java.util.Set<String> selectedIds = ModelWorkbenchScreen.activeEditorSelectedNodeIds(pos);
        int selHash = selectedIds.hashCode();
        long rev = Math.max(1L, liveDraft.renderSignature() * 31L
                + Float.floatToIntBits(doorProg) * 17L
                + Float.floatToIntBits(unselectedOpacity) * 13L
                + selHash * 7L
                + CustomClientAssetCache.generation());
        if (rev == lastDraftMeshRev && previewActive) {
            return;
        }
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
        pb.addProceduralMesh(CustomSceneEmitter.buildWorkbenchMesh(
                geomId, rev, liveDraft, doorProg, CustomClientAssetCache::meshForHash,
                h -> CustomClientAssetCache.rgbaForHash(h) != null,
                selectedIds, unselectedOpacity));
        lastDraftMeshRev = rev;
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

        CachedDeployPreview previewData = resolveDeployPreviewData(held);
        List<CachedDeployPreviewCar> cars = previewData.cars();
        if (cars.isEmpty()) {
            clearPreviewIfNeeded();
            return;
        }
        long mediaSig = Objects.hash(
                effectiveEdge.edgeId(), effectiveEdge.direction(),
                Math.round(effectiveArc * 20.0), deployReversed, previewData.key());
        if (previewActive && mediaSig == lastMediaDeployPreviewSig) {
            return;
        }
        lastMediaDeployPreviewSig = mediaSig;

        TrackNetwork.ConnectedRoute connected = network.buildConnectedRoute(effectiveEdge, effectiveArc, 160.0, 160.0);
        TrackRoute route = connected.route();
        double anchorDist = connected.anchorRouteDistanceM();
        double minD = route.minimumDistance();
        double maxD = route.maximumDistance();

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

    private void indexDecalChunkSamples(long chunkKey, Set<BlockPos> sampleBlocks) {
        if (sampleBlocks == null || sampleBlocks.isEmpty()) return;
        for (BlockPos bp : sampleBlocks) {
            decalChunksBySamplePos.computeIfAbsent(bp.asLong(), k -> new HashSet<>(2)).add(chunkKey);
        }
    }

    private void unindexDecalChunkSamples(long chunkKey, Set<BlockPos> sampleBlocks) {
        if (sampleBlocks == null || sampleBlocks.isEmpty()) return;
        for (BlockPos bp : sampleBlocks) {
            long packed = bp.asLong();
            Set<Long> set = decalChunksBySamplePos.get(packed);
            if (set != null) {
                set.remove(chunkKey);
                if (set.isEmpty()) {
                    decalChunksBySamplePos.remove(packed);
                }
            }
        }
    }

    /**
     * Event-driven per-chunk world decal projection: updates ONLY decal chunks whose decal list
     * or sampled host blocks actually changed, submitting independently under {@code "world_decal:<chunkKey>"}.
     */
    private void emitWorldSurfaceProjectedDecals(ClientLevel level, int cx0, int cz0, int radius, boolean forceAll) {
        List<StickerEntry> allDecals = StickerClientController.allDecals();
        if (allDecals.isEmpty() || renderConsumer == null) {
            if (!submittedDecalChunks.isEmpty() || !worldDecalChunks.isEmpty()) {
                for (long chunkKey : submittedDecalChunks) {
                    HexieCore.renderer().submit(
                            RenderSubmission.builder(SOURCE_WORLD_DECAL_PREFIX + chunkKey, tickCounter, 1.0f).build());
                }
                submittedDecalChunks.clear();
                worldDecalChunks.clear();
                decalChunksBySamplePos.clear();
                dirtyDecalChunks.clear();
                lastDecalListSig = Long.MIN_VALUE;
            }
            return;
        }

        long decalListSig = 17L ^ allDecals.size();
        for (int i = 0, n = allDecals.size(); i < n; i++) {
            StickerEntry e = allDecals.get(i);
            if (e == null) continue;
            decalListSig = decalListSig * 31L + e.id().hashCode();
            decalListSig = decalListSig * 31L + e.revision();
        }
        boolean decalListChanged = (decalListSig != lastDecalListSig);
        if (!forceAll && !decalListChanged && dirtyDecalChunks.isEmpty()) {
            return;
        }
        lastDecalListSig = decalListSig;

        Map<Long, List<StickerEntry>> byChunk = new LinkedHashMap<>();
        for (StickerEntry e : allDecals) {
            if (e == null || e.mode() != StickerMode.DECAL || !e.decal().hasImage()) continue;
            int cx = e.anchorCell().x() >> 4;
            int cz = e.anchorCell().z() >> 4;
            if (!level.hasChunk(cx, cz)) continue;
            byChunk.computeIfAbsent(ChunkPos.asLong(cx, cz), k -> new ArrayList<>()).add(e);
        }

        // Remove decal chunks that no longer have any decals or are unloaded
        var staleIt = worldDecalChunks.entrySet().iterator();
        while (staleIt.hasNext()) {
            var e = staleIt.next();
            long ck = e.getKey();
            if (!byChunk.containsKey(ck)) {
                unindexDecalChunkSamples(ck, e.getValue().sampleBlocks());
                staleIt.remove();
                dirtyDecalChunks.remove(ck);
                if (submittedDecalChunks.remove(ck)) {
                    HexieCore.renderer().submit(
                            RenderSubmission.builder(SOURCE_WORLD_DECAL_PREFIX + ck, tickCounter, 1.0f).build());
                }
            }
        }
        if (byChunk.isEmpty()) {
            dirtyDecalChunks.clear();
            return;
        }

        java.util.Collection<Long> chunksToProcess;
        if (forceAll || decalListChanged) {
            chunksToProcess = byChunk.keySet();
            dirtyDecalChunks.clear();
        } else {
            chunksToProcess = new ArrayList<>(dirtyDecalChunks);
            dirtyDecalChunks.clear();
        }

        long assetGen = CustomClientAssetCache.generation();
        for (long chunkKey : chunksToProcess) {
            List<StickerEntry> chunkDecals = byChunk.get(chunkKey);
            if (chunkDecals == null || chunkDecals.isEmpty()) continue;
            int cx = ChunkPos.getX(chunkKey);
            int cz = ChunkPos.getZ(chunkKey);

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
                CachedWorldDecalChunk old = worldDecalChunks.remove(chunkKey);
                if (old != null) unindexDecalChunkSamples(chunkKey, old.sampleBlocks());
                if (submittedDecalChunks.remove(chunkKey)) {
                    HexieCore.renderer().submit(
                            RenderSubmission.builder(SOURCE_WORLD_DECAL_PREFIX + chunkKey, tickCounter, 1.0f).build());
                }
                continue;
            }

            long chunkSig = (decalSig * 31L) ^ (hostSig * 1315423911L) ^ (allNeighborsLoaded ? 1L : 0L) ^ (assetGen * 7L);
            CachedWorldDecalChunk cached = worldDecalChunks.get(chunkKey);
            if (cached != null && cached.signature() == chunkSig
                    && cached.allNeighborsLoaded() == allNeighborsLoaded
                    && cached.allImagesReady() == allImagesReady
                    && submittedDecalChunks.contains(chunkKey)) {
                continue;
            }

            long groupId = cached != null
                    ? cached.groupId()
                    : decalChunkGroupIds.computeIfAbsent(chunkKey, k -> nextWorldDecalGroupId.getAndIncrement());
            long nextRev = Math.max(1L, Math.abs(chunkSig));
            String geomPrefix = "hexie:wdecal_" + cx + "_" + cz + "_";
            List<ProceduralMeshSpec> fpMeshes = new ArrayList<>();
            List<ModelPartRef> hostParts = buildHostPartsFromBlocks(level, sampleBlocks, geomPrefix, nextRev, fpMeshes);
            if (hostParts.isEmpty()) {
                CachedWorldDecalChunk old = worldDecalChunks.remove(chunkKey);
                if (old != null) unindexDecalChunkSamples(chunkKey, old.sampleBlocks());
                if (submittedDecalChunks.remove(chunkKey)) {
                    HexieCore.renderer().submit(
                            RenderSubmission.builder(SOURCE_WORLD_DECAL_PREFIX + chunkKey, tickCounter, 1.0f).build());
                }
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
                CachedWorldDecalChunk old = worldDecalChunks.remove(chunkKey);
                if (old != null) unindexDecalChunkSamples(chunkKey, old.sampleBlocks());
                if (submittedDecalChunks.remove(chunkKey)) {
                    HexieCore.renderer().submit(
                            RenderSubmission.builder(SOURCE_WORLD_DECAL_PREFIX + chunkKey, tickCounter, 1.0f).build());
                }
                continue;
            }

            if (cached != null) unindexDecalChunkSamples(chunkKey, cached.sampleBlocks());
            Set<BlockPos> immutableSamples = Set.copyOf(sampleBlocks);
            indexDecalChunkSamples(chunkKey, immutableSamples);

            CachedWorldDecalChunk rebuilt = new CachedWorldDecalChunk(
                    groupId, chunkSig, nextRev, allNeighborsLoaded, allImagesReady,
                    immutableSamples, List.copyOf(hostParts), List.copyOf(fpMeshes),
                    List.copyOf(openings), Map.copyOf(textures));
            worldDecalChunks.put(chunkKey, rebuilt);

            RenderSubmission.Builder db = RenderSubmission.builder(
                    SOURCE_WORLD_DECAL_PREFIX + chunkKey, tickCounter, 1.0f);
            for (ProceduralMeshSpec pm : rebuilt.fpMeshes()) db.addProceduralMesh(pm);
            rebuilt.textures().values().forEach(db::addDynamicTexture);
            for (OpeningCutoutSubmission op : rebuilt.openings()) db.addOpening(op);
            db.addGroup(new ActionGroupFrame(
                    rebuilt.groupId(), ActionGroupFrame.ROOT_PARENT,
                    ActionGroupFrame.GroupKind.STATIC_WORLD, rebuilt.structureRev(),
                    RenderPose.IDENTITY, Optional.empty(),
                    rebuilt.hostParts(), InstanceParams.DEFAULT));
            submittedDecalChunks.add(chunkKey);
            HexieCore.renderer().submit(db.build());
        }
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
        var compiler = renderConsumer.compiler();
        List<ModelPartRef> parts = new ArrayList<>(sampleBlocks.size());
        Set<String> checkedGeoms = new HashSet<>(8);
        for (BlockPos bp : sampleBlocks) {
            if (!level.hasChunk(bp.getX() >> 4, bp.getZ() >> 4)) continue;
            BlockState st = level.getBlockState(bp);
            if (st.isAir()) continue;
            BlockEntity be = level.getBlockEntity(bp);
            if (be instanceof FreePaintPanelBlockEntity fpBe) {
                Face f = NeoForgeLevelBlockSpace.toFace(
                        st.hasProperty(FreePaintPanelBlock.FACING) ? st.getValue(FreePaintPanelBlock.FACING) : Direction.NORTH);
                PanelConfig cfg = fpBe.config();
                long readyMask = computeHashReadyMask(cfg.allReferencedHashes());
                String geomId = "hexie:fpp_cfg:" + Long.toHexString(cfg.renderSignature()) + "_" + f.ordinal() + "_" + Long.toHexString(readyMask);
                if (checkedGeoms.add(geomId) && !compiler.tryRestoreProceduralFromCache(geomId, 1L)) {
                    outProceduralMeshes.add(CustomSceneEmitter.buildFreePaintPanelMesh(
                            geomId, 1L, 0, 0, 0, f, cfg, h -> CustomClientAssetCache.rgbaForHash(h) != null));
                }
                parts.add(new ModelPartRef(geomId, CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID,
                        RenderPose.translated(bp.getX(), bp.getY(), bp.getZ()), InstanceParams.DEFAULT));
            } else if (be instanceof FreePaintRoofBlockEntity roofBe) {
                Face f = NeoForgeLevelBlockSpace.toFace(
                        st.hasProperty(FreePaintRoofBlock.FACING) ? st.getValue(FreePaintRoofBlock.FACING) : Direction.NORTH);
                boolean acOpen = st.hasProperty(FreePaintRoofBlock.OPEN) && st.getValue(FreePaintRoofBlock.OPEN);
                RoofConfig cfg = roofBe.config();
                long readyMask = computeHashReadyMask(cfg.allReferencedHashes());
                String geomId = "hexie:fpr_cfg:" + Long.toHexString(CustomSceneEmitter.roofSignature(cfg)) + "_" + f.ordinal()
                        + "_" + (acOpen ? 1 : 0) + "_" + Long.toHexString(readyMask);
                if (checkedGeoms.add(geomId) && !compiler.tryRestoreProceduralFromCache(geomId, 1L)) {
                    outProceduralMeshes.add(CustomSceneEmitter.buildFreePaintRoofMesh(
                            geomId, 1L, f, cfg, acOpen, h -> CustomClientAssetCache.rgbaForHash(h) != null));
                }
                parts.add(new ModelPartRef(geomId, "solid",
                        RenderPose.translated(bp.getX(), bp.getY(), bp.getZ()), InstanceParams.DEFAULT));
            } else if (be instanceof FreePaintOmniBlockEntity omniBe) {
                Face f = NeoForgeLevelBlockSpace.toFace(
                        st.hasProperty(FreePaintOmniBlock.FACING) ? st.getValue(FreePaintOmniBlock.FACING) : Direction.NORTH);
                OmniConfig cfg = omniBe.config();
                long readyMask = computeHashReadyMask(cfg.allReferencedHashes());
                String geomId = "hexie:fpo_cfg:" + Long.toHexString(CustomSceneEmitter.omniSignature(cfg)) + "_" + f.ordinal()
                        + "_" + Long.toHexString(readyMask);
                if (checkedGeoms.add(geomId) && !compiler.tryRestoreProceduralFromCache(geomId, 1L)) {
                    outProceduralMeshes.add(CustomSceneEmitter.buildFreePaintOmniMesh(
                            geomId, 1L, 0, 0, 0, f, cfg, h -> CustomClientAssetCache.rgbaForHash(h) != null));
                }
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

    private static long computeHashReadyMask(java.util.Collection<String> hashes) {
        long mask = 0L;
        int idx = 0;
        for (String h : hashes) {
            if (CustomClientAssetCache.rgbaForHash(h) != null) {
                mask = mask * 31L + (idx + 1L);
            }
            idx++;
        }
        return mask;
    }

    private void clearPreviewIfNeeded() {
        lastDraftMeshRev = Long.MIN_VALUE;
        lastStickerPreviewSig = Long.MIN_VALUE;
        lastFreePaintPreviewSig = Long.MIN_VALUE;
        lastMediaDeployPreviewSig = Long.MIN_VALUE;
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
