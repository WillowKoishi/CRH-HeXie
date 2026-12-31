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
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.AssetAvailability;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.HandleLookup;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.MountedDisplayLayout;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.animation.emitter.MovingPartRay;
import willow.train.hexie.animation.emitter.WorldVisualEmitter.WorldBogey;
import willow.train.hexie.animation.emitter.WorldVisualEmitter.WorldCell;
import willow.train.hexie.animation.emitter.WorldVisualEmitter;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.asset.CustomClientAssetManager.AssetChanges;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.LuggageRackMesh;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintModelCache;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad;
import willow.train.hexie.custom.workbench.ModelWorkbenchSessionManager;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.mc.neoforge1211.base.ItemData;
import willow.train.hexie.mc.neoforge1211.builder.BuilderNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.builder.CarriageAssemblyBenchBlockEntity;
import willow.train.hexie.mc.neoforge1211.builder.HarmonyMediaItem;
import willow.train.hexie.mc.neoforge1211.builder.McIntosh128KBlock;
import willow.train.hexie.mc.neoforge1211.builder.McIntosh128KScreenGlowOverlay;
import willow.train.hexie.mc.neoforge1211.carbody.PanelExtensionBridge;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.custom.CustomStickerItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintBlockEntity;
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
import willow.train.hexie.mc.neoforge1211.flow.DiscHandMotion;
import willow.train.hexie.mc.neoforge1211.render.ClientVisualQueries;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
import willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeModelMeshCompiler;
import willow.train.hexie.mc.neoforge1211.render.WindowModelParts;
import willow.train.hexie.mc.neoforge1211.render.WindowTrackDepth;
import willow.train.hexie.mc.neoforge1211.running.BogeyAttachmentStore;
import willow.train.hexie.mc.neoforge1211.signage.PanelDisplayMount;
import willow.train.hexie.mc.neoforge1211.signage.PassengerDisplayPanel;
import willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelGlassOverlay;
import willow.train.hexie.mc.neoforge1211.signage.client.PassengerPanelModels;
import willow.train.hexie.mc.neoforge1211.traincontrol.NeoForgeCabClientController;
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
import willow.train.hexie.render.scene.SceneTxnQueue;
import willow.train.hexie.traincontrol.cab.CabCaptureController;
import willow.train.hexie.traincontrol.cab.CabServerSessionManager;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.HandleState;

/**
 * Thin MC 1.21.1 client world driver converting loaded chunk BlockEntities strictly via Z0
 * {@link BlockEntityPayloadCodec} into {@code :core} {@link WorldVisualEmitter} snapshots
 * ({@link RenderSubmission#SOURCE_WORLD} + {@link RenderSubmission#SOURCE_WORLD_ANIM}), while
 * driving independent placement ghost previews under {@link RenderSubmission#SOURCE_PREVIEW}.
 *
 * <p>Rendering goes through the shared submission API.
 * Chunk unloads retain the shared model cache.
 */
public final class NeoForgeWorldRenderBridge {
    private static final long GROUP_GHOST_PREVIEW = 0x57500000_00000001L;
    private static final long GROUP_WORLD_SHELL_PREFIX = 0x48585300_00000000L; // Native StaticShell prefix
    private static final long GROUP_WORLD_FP_PREFIX = 0x48584650_00000000L;    // Per-chunk WorldFreePaint prefix
    private static final String SOURCE_WORLD_SHELL_PREFIX = "world_shell:";
    private static final String SOURCE_WORLD_FP_PREFIX = "world_fp:";
    private static final String SOURCE_WORLD_BOGEYS = "world_bogeys";
    private static final String GIZMO_FREEPLACE_GRID = "hexie:freeplace_grid";

    record WorldFpCell(int x, int y, int z, PaintModelCache.Key modelKey) {
        long signature(PaintModelCache.Model model) {
            return model.signature() ^ BlockPos.asLong(x, y, z);
        }

        ModelPartRef place(PaintModelCache.Model model, int baseX, int baseY, int baseZ) {
            return model.place(x - baseX, y - baseY, z - baseZ);
        }
    }

    private record CachedWorldFpChunk(
            long contentSig,
            boolean waitingForTextures,
            ActionGroupFrame frame,
            boolean needRoof,
            boolean needOmni,
            List<String> paintHashes) {}

    private final AtomicLong nextWorldShellGroupId = new AtomicLong(GROUP_WORLD_SHELL_PREFIX + 1L);
    private final AtomicLong nextWorldFpGroupId = new AtomicLong(GROUP_WORLD_FP_PREFIX + 1L);
    private final Map<BlockPos, Long> shellSectionGroupIds = new HashMap<>();
    private final Map<BlockPos, Map<BlockPos, BlockState>> activeShellSections = new HashMap<>();
    private final Map<BlockPos, Long> submittedShellSectionSigs = new HashMap<>();
    private Map<BlockPos, List<StickerEntry>> shellWindows = Map.of();
    private final Set<BlockPos> dirtyShellSections = new HashSet<>();
    private final Map<Long, Long> fpChunkGroupIds = new HashMap<>();
    private final Map<Long, CachedWorldFpChunk> activeFpChunks = new LinkedHashMap<>();
    final PaintModelCache paintModels = new PaintModelCache();
    private final WorldDecals decals = new WorldDecals(paintModels);
    private final WindowPanes windowPanes = new WindowPanes();
    private final Set<Long> dirtyFpChunks = new LinkedHashSet<>();
    private final Set<Long> submittedFpChunks = new HashSet<>();
    private final WorldVisualIndex visualIndex = new WorldVisualIndex();
    private final ModelCaptureQueue captureQueue = new ModelCaptureQueue();
    private final SablePlotRenderBridge sablePlotBridge = new SablePlotRenderBridge(this);
    private static volatile NeoForgeWorldRenderBridge activeInstance;
    private volatile boolean windowHostsChanged = false;
    private long lastBogeyStoreRev = Long.MIN_VALUE;
    private ChunkPos lastBogeyCenter;
    private int lastBogeyRadius;
    private long lastStickerPreviewSig = Long.MIN_VALUE;
    private long lastFreePaintPreviewSig = Long.MIN_VALUE;
    private MediaDeployPreview mediaPreview;

    private static final HandleLookup WORLD_HANDLE_LOOKUP = new HandleLookup() {
        @Override
        public HandleState forConsole(UUID trainId, UUID carriageId, Cell cell, BlockStateData stateData) {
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
        }

        @Override
        public Map<String, Integer> forOmniConsole(UUID trainId, UUID carriageId, Cell cell, BlockStateData stateData) {
            if (cell != null) {
                Map<String, Integer> synced = NeoForgeCabClientController.syncedCustomControlValues(
                        CabCaptureController.NO_CARRIAGE, cell);
                if (synced.isEmpty()) {
                    Minecraft mc = Minecraft.getInstance();
                    ClientLevel level = mc != null ? mc.level : null;
                    if (level != null) {
                        UUID benchTrainId = CabServerSessionManager.ConsoleKey.benchTrainId(
                                level.dimension().location().toString(), cell);
                        synced = NeoForgeCabClientController.syncedCustomControlValues(benchTrainId, cell);
                    }
                }
                if (!synced.isEmpty()) return synced;
            }
            return HandleLookup.super.forOmniConsole(trainId, carriageId, cell, stateData);
        }
    };

    // Client-thread only. Track unresolved dependencies during each static chunk submission.
    private Set<String> collectingMissing;
    private final AssetAvailability worldAssets = CustomClientAssetCache.renderAssets(hash -> {
        if (collectingMissing != null && hash != null) collectingMissing.add(hash);
    }, CustomClientAssetCache::generation);

    /** Per-chunk event-driven state bucket; mutated only by exact block/BE/chunk events. */
    private static final class ChunkBucket {
        final Set<BlockPos> pickTargets = new HashSet<>();
        boolean plotTargets;
        final Map<BlockPos, WorldCell> cells = new LinkedHashMap<>();
        final Map<BlockPos, WorldFpCell> fpCells = new LinkedHashMap<>();
        final Map<BlockPos, PassengerPanelGlassOverlay.StaticEntry> displayGlass = new LinkedHashMap<>();
        final Map<BlockPos, List<StickerEntry>> stickersByPos = new LinkedHashMap<>();
        final Map<BlockPos, GizmoOverlaySubmission> benchGizmos = new LinkedHashMap<>();
        final Map<BlockPos, String> benchChannels = new LinkedHashMap<>();
        final Set<BlockPos> workbenchPositions = new LinkedHashSet<>();
        final Set<BlockPos> shellSectionKeys = new LinkedHashSet<>();
        boolean staticSubmitted;
        final Set<String> missingAssets = new HashSet<>();

        void indexTarget(ClientLevel level, BlockPos pos, BlockState state) {
            if (pickTargets.isEmpty()) plotTargets = SableCompatHooks.contains(level, pos);
            pickTargets.add(pos);
            StaticWorldGeometricPickTarget.addTarget(pos, state, plotTargets);
        }

        boolean isCellsAndGizmosEmpty() {
            return cells.isEmpty() && benchGizmos.isEmpty();
        }

        boolean isCompletelyEmpty() {
            return cells.isEmpty() && fpCells.isEmpty() && displayGlass.isEmpty()
                    && stickersByPos.isEmpty() && benchGizmos.isEmpty()
                    && workbenchPositions.isEmpty() && shellSectionKeys.isEmpty() && pickTargets.isEmpty();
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
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet trackedBePositions =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
    private final Set<BlockPos> trackedWorkbenchPositions = new LinkedHashSet<>();
    private final Set<BlockPos> suppressedWorkbenchPositions = new LinkedHashSet<>();
    private final Set<BlockPos> lastWindowAffectedPositions = new HashSet<>();
    private final Set<String> staleBenchGizmoChannels = new HashSet<>();
    private boolean displayGlassDirty = false;
    private boolean initialSeedDone = false;
    private HexieV3NeoForgeRenderConsumer renderConsumer;
    private DecalTool imageTool;
    private WorldVisualEmitter worldEmitter;
    private BlockPos activeWorkbenchDraftPos;
    private long lastDraftMeshRev = Long.MIN_VALUE;
    private long tickCounter = 0L;
    private long animFrameCounter = 0L;
    private boolean previewActive = false;
    private long lastWorldScanAssetGen = Long.MIN_VALUE;
    private List<BogeyAttachmentPayload> cachedAttachedBogeys = List.of();
    private Map<BlockRenderFrame, List<BogeyAttachmentPayload>> plotBogeys = Map.of();
    private static final String SOURCE_PLOT_BOGEYS = "hexie:plot_bogeys";

    public void install(HexieV3NeoForgeRenderConsumer consumer) {
        this.renderConsumer = consumer;
        this.imageTool = new DecalTool(consumer, GROUP_GHOST_PREVIEW, GIZMO_FREEPLACE_GRID);
        this.worldEmitter = new WorldVisualEmitter(
                ClientVisualQueries::isRainingAt,
                WORLD_HANDLE_LOOKUP,
                worldAssets,
                consumer.partTriangleSource(),
                this::resolveMountedDisplayLayout);
        activeInstance = this;
        consumer.registerProceduralBlockCutout(this::tryBuildFreePaintCutoutMesh);
        consumer.registerFrameCollector(this::onRenderFrame);
        NeoForge.EVENT_BUS.addListener(this::onClientTick);
        NeoForge.EVENT_BUS.addListener(this::onClientChunkLoad);
        NeoForge.EVENT_BUS.addListener(this::onClientChunkUnload);
        NeoForge.EVENT_BUS.addListener(this::onClientLevelUnload);
        NeoForge.EVENT_BUS.addListener(this::onClientAttackInput);
        NeoForge.EVENT_BUS.addListener(imageTool::onMouseButton);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGHEST, imageTool::onUse);
        NeoForge.EVENT_BUS.addListener(DiscHandMotion::beforeFrame);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut ev) -> clearState());
    }

    static boolean isHeXieBlock(BlockState state) {
        return state != null && !state.isAir()
                && HexieCore.MOD_ID.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace());
    }

    /** Direct single-block state change hook from {@code MixinClientLevelChunkEvents}. */
    public static void onClientBlockStateChanged(ClientLevel level, LevelChunk chunk, BlockPos pos,
                                                 BlockState oldState, BlockState newState) {
        NeoForgeWorldRenderBridge inst = activeInstance;
        if (inst == null || level == null || pos == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level != level) return;
        inst.imageTool.invalidate(pos);
        if (newState != null && (newState.is(net.minecraft.world.level.block.Blocks.MOVING_PISTON)
                || WindowModelParts.supports(newState)
                || newState.getBlock() instanceof net.minecraft.world.level.block.DoorBlock)) {
            inst.decals.movingBlockChanged(pos);
        }
        if (StaticWorldGeometricPickTarget.isGeometricPickCandidate(oldState)
                || StaticWorldGeometricPickTarget.isGeometricPickCandidate(newState)) {
            ClientRayPicker.invalidate();
        }
        if (chunk != null && oldState != null && newState != null && oldState.getBlock() != newState.getBlock()) {
            long key = chunk.getPos().toLong();
            if (inst.loadedChunkKeys.contains(key)) {
                BlockPos target = pos.immutable();
                if (StaticWorldGeometricPickTarget.isGeometricPickCandidate(newState)) {
                    inst.chunkBuckets.computeIfAbsent(key, k -> new ChunkBucket()).indexTarget(level, target, newState);
                } else if (StaticWorldGeometricPickTarget.isGeometricPickCandidate(oldState)) {
                    StaticWorldGeometricPickTarget.removeTarget(target);
                    var bucket = inst.chunkBuckets.get(key);
                    if (bucket != null) bucket.pickTargets.remove(target);
                }
            }
        }
        if ((oldState != null && oldState.getBlock() instanceof McIntosh128KBlock)
                || (newState != null && newState.getBlock() instanceof McIntosh128KBlock)) {
            McIntosh128KScreenGlowOverlay.blockChanged(level, pos, newState);
        }
        inst.handleSingleBlockStateChanged(chunk, pos, oldState, newState);
    }

    /** Direct single-BlockEntity set hook from {@code MixinClientLevelChunkEvents}. */
    public static void onClientBlockEntitySet(ClientLevel level, LevelChunk chunk, BlockEntity be) {
        NeoForgeWorldRenderBridge inst = activeInstance;
        if (inst == null || level == null || be == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level != level) return;
        BlockPos pos = be.getBlockPos();
        if (inst.renderConsumer != null) inst.renderConsumer.onWorldBlockChangedForCutClusters(pos);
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
        if (inst.renderConsumer != null) inst.renderConsumer.onWorldBlockChangedForCutClusters(pos);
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
        inst.decals.blockChanged(pos);
        if (inst.lastWindowAffectedPositions.contains(pos)) inst.windowPanes.worldChanged();
        if (inst.trackedBePositions.contains(pos.asLong()) || isHeXieBlock(newState) || isHeXieBlock(oldState)) {
            inst.pendingDirtyBlockPos.add(pos.immutable());
        }
    }

    /**
     * Notifies the world render bridge that {@link ModelWorkbenchScreen} is closing or has closed for
     * {@code pos}, immediately restoring the saved {@link ModelWorkbenchBlockEntity} world visual
     * (or queuing restoration if called just before {@code Screen#removed()} clears the session).
     */
    public static void onWorkbenchEditorClosed(BlockPos pos) {
        NeoForgeWorldRenderBridge inst = activeInstance;
        if (inst == null || pos == null) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc != null ? mc.level : null;
        inst.restoreWorkbenchAfterEditorClose(level, pos);
    }

    /** Direct {@code ClientPacketListener#handleBlockEntityData} hook from {@code MixinClientPacketListenerBeSync}. */
    public static void onClientBlockEntityPacket(ClientLevel level, BlockPos pos) {
        NeoForgeWorldRenderBridge inst = activeInstance;
        if (inst == null || level == null || pos == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level != level) return;
        if (inst.renderConsumer != null) inst.renderConsumer.onWorldBlockChangedForCutClusters(pos);
        inst.decals.blockChanged(pos);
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
        decals.blockChanged(pos);
        if (lastWindowAffectedPositions.contains(pos)) windowPanes.worldChanged();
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
                    windowHostsChanged = true;
                }
            }
        }
        if (isHeXieBlock(oldState) || isHeXieBlock(newState) || trackedBePositions.contains(pos.asLong())) {
            if (oldState.getBlock() != newState.getBlock() && lastWindowAffectedPositions.contains(pos)) {
                windowHostsChanged = true;
            }
            pendingDirtyBlockPos.add(pos.immutable());
        }
    }

    private void onClientChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ClientLevel level) || !(event.getChunk() instanceof LevelChunk chunk)) return;
        imageTool.invalidate(null);
        var pos = chunk.getPos();
        long key = pos.toLong();
        if (renderConsumer != null) renderConsumer.onWorldChunkChangedForCutClusters(key);
        boolean replaced = !pendingLoadChunks.add(key);
        if (loadedChunkKeys.contains(key) && pendingUnloadChunks.add(key)) replaced = true;
        // Sable can replace a snapshot without an unload. Non-empty attachments follow the
        // chunk packet, so forget the old snapshot here, before the new payloads are applied.
        if (replaced && SableCompatHooks.hasClientPlotProvider() && SableCompatHooks.contains(level, pos.getWorldPosition())) {
            BogeyAttachmentStore.unloadClientChunk(key);
            StickerClientController.chunkUnloaded(level, pos);
        }
    }

    /**
     * Unbinds the departing chunk’s scene entries. Shared
     * compiled models, GPU storage and the on-disk asset cache survive chunk unloads.
     */
    private void onClientChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel && event.getChunk() instanceof LevelChunk chunk) {
            imageTool.invalidate(null);
            queueChunkUnload(chunk.getPos().toLong());
        }
    }

    /** On a long teleport ClientChunkCache.drop can be outside the new view and skip ChunkEvent.Unload. */
    public static void onClientForgetChunk(ClientLevel level, ChunkPos pos) {
        var bridge = activeInstance;
        if (bridge == null || level == null || level != Minecraft.getInstance().level) return;
        long key = pos.toLong();
        if (bridge.pendingUnloadChunks.contains(key) && !bridge.pendingLoadChunks.contains(key)) return;
        bridge.imageTool.invalidate(null);
        bridge.queueChunkUnload(key);
        StickerClientController.chunkUnloaded(level, pos);
    }

    /** ClientLevelPlot removes its chunks directly without firing NeoForge ChunkEvent.Unload. */
    public static void onPlotChunkUnload(LevelChunk chunk) {
        if (!(chunk.getLevel() instanceof ClientLevel level) || level != Minecraft.getInstance().level) return;
        if (activeInstance != null) activeInstance.queueChunkUnload(chunk.getPos().toLong());
        StickerClientController.chunkUnloaded(level, chunk.getPos());
    }

    private void queueChunkUnload(long key) {
        if (renderConsumer != null) renderConsumer.onWorldChunkChangedForCutClusters(key);
        pendingLoadChunks.remove(key);
        // A replacement snapshot can arrive before the next client tick.
        BogeyAttachmentStore.unloadClientChunk(key);
        pendingUnloadChunks.add(key);
    }

    private void onClientLevelUnload(LevelEvent.Unload event) {
        if (!(event.getLevel() instanceof ClientLevel)) return;
        imageTool.clear();
        BogeyAttachmentStore.clearClientCache();
        clearChunkStateAndEmptySubmissions(true);
        initialSeedDone = false;
        lastWorldScanAssetGen = Long.MIN_VALUE;
        activeWorkbenchDraftPos = null;
        lastDraftMeshRev = Long.MIN_VALUE;
        shellSectionGroupIds.clear();
        fpChunkGroupIds.clear();
        captureQueue.clear();
        sablePlotBridge.clearState();
        if (worldEmitter != null) worldEmitter.clear();
        clearPreviewIfNeeded();
        PassengerPanelGlassOverlay.clear();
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
        DiscHandMotion.start(mc.player, held, useOffhand, reversed);
        mc.player.displayClientMessage(
                net.minecraft.network.chat.Component.translatable(reversed
                        ? "gui.hexie.media.deploy_direction.reversed"
                        : "gui.hexie.media.deploy_direction.forward"),
                true);
        BuilderNetworkHandlers.sendMediaFlipDeploy(useOffhand);
    }

    public void onResourceReload() {
        if (imageTool != null) imageTool.clear();
        paintModels.clear();
        visualIndex.clear();
        captureQueue.clear();
        lastDraftMeshRev = Long.MIN_VALUE;
        clearChunkStateAndEmptySubmissions(true);
        initialSeedDone = false;
        StickerClientController.queueWindowRefresh();
        lastStickerPreviewSig = Long.MIN_VALUE;
        lastFreePaintPreviewSig = Long.MIN_VALUE;
        if (worldEmitter != null) {
            worldEmitter.onResourceReload();
        }
        sablePlotBridge.clearState();
        PassengerPanelGlassOverlay.clear();
    }

    private void clearChunkStateAndEmptySubmissions(boolean emitEmpty) {
        if (emitEmpty && worldEmitter != null) {
            for (var e : chunkBuckets.entrySet()) {
                if (e.getValue().staticSubmitted) {
                    HexieCore.renderer().submit(sablePlotBridge.emitter(e.getKey(), worldEmitter).removeStaticChunk(e.getKey(), tickCounter));
                }
            }
            for (long key : submittedFpChunks) {
                HexieCore.renderer().submit(RenderSubmission.builder(SOURCE_WORLD_FP_PREFIX + key, tickCounter, 1.0f).build());
            }
            for (BlockPos sec : submittedShellSectionSigs.keySet()) {
                HexieCore.renderer().submit(RenderSubmission.builder(SOURCE_WORLD_SHELL_PREFIX + sec.asLong(), tickCounter, 1.0f).build());
            }
            HexieCore.renderer().submit(RenderSubmission.builder(
                    RenderSubmission.SOURCE_WORLD_ANIM, tickCounter, 1.0f).build());
            if (!cachedAttachedBogeys.isEmpty()) {
                HexieCore.renderer().submit(RenderSubmission.builder(SOURCE_WORLD_BOGEYS, tickCounter, 1.0f).build());
            }
            if (!plotBogeys.isEmpty()) {
                HexieCore.renderer().submit(RenderSubmission.builder(SOURCE_PLOT_BOGEYS, tickCounter, 1.0f).build());
            }
        }
        decals.clear(tickCounter, emitEmpty);
        windowPanes.clear(tickCounter, emitEmpty);
        StaticWorldGeometricPickTarget.clearTargets();
        chunkBuckets.clear();
        loadedChunkKeys.clear();
        pendingLoadChunks.clear();
        pendingUnloadChunks.clear();
        pendingDirtyBlockPos.clear();
        dirtyCellsChunks.clear();
        urgentDirtyCellsChunks.clear();
        trackedBePositions.clear();
        trackedWorkbenchPositions.clear();
        suppressedWorkbenchPositions.clear();
        lastWindowAffectedPositions.clear();
        windowHostsChanged = false;
        staleBenchGizmoChannels.clear();
        displayGlassDirty = false;
        activeShellSections.clear();
        submittedShellSectionSigs.clear();
        shellWindows = Map.of();
        dirtyShellSections.clear();
        activeFpChunks.clear();
        dirtyFpChunks.clear();
        urgentDirtyFpChunks.clear();
        submittedFpChunks.clear();
        lastBogeyCenter = null;
        lastBogeyStoreRev = Long.MIN_VALUE;
        cachedAttachedBogeys = List.of();
        plotBogeys = Map.of();
    }

    public void clearState() {
        if (imageTool != null) imageTool.clear();
        sablePlotBridge.clearState();
        if (worldEmitter != null) {
            worldEmitter.clear();
        }
        visualIndex.clear();
        captureQueue.clear();
        SceneTxnQueue.clearAll();
        CrhPanelStorage.clearSessionUploads();
        clearChunkStateAndEmptySubmissions(false);
        shellSectionGroupIds.clear();
        fpChunkGroupIds.clear();
        activeWorkbenchDraftPos = null;
        lastDraftMeshRev = Long.MIN_VALUE;
        lastWorldScanAssetGen = Long.MIN_VALUE;
        previewActive = false;
        stopMediaPreview();
        lastStickerPreviewSig = Long.MIN_VALUE;
        lastFreePaintPreviewSig = Long.MIN_VALUE;
        initialSeedDone = false;
        PassengerPanelGlassOverlay.clear();
        HexieCore.renderer().clearAll();
    }

    private HexieV3NeoForgeRenderConsumer.CutoutModel tryBuildFreePaintCutoutMesh(
            BlockAndTintGetter region, BlockPos pos, BlockState state, RenderType layer) {
        if (layer != RenderType.solid() && layer != RenderType.cutout()) return null;
        Class<? extends FreePaintBlockEntity<?>> type = switch (state.getBlock()) {
            case FreePaintPanelBlock panel -> FreePaintPanelBlockEntity.class;
            case FreePaintRoofBlock roof -> FreePaintRoofBlockEntity.class;
            case FreePaintOmniBlock omni -> FreePaintOmniBlockEntity.class;
            default -> null;
        };
        if (type == null) return null;
        BlockEntity be = region.getBlockEntity(pos);
        if (!type.isInstance(be)) return null;
        var key = paintKey(state, be);
        if (key == null) return null;
        // Chunk workers share the compiler, not the client-thread descriptor LRU.
        Map<String, Boolean> ready = new HashMap<>();
        var model = key.describe(h -> ready.computeIfAbsent(h, hash -> CustomClientAssetCache.paintTexture(hash) != null));
        return new HexieV3NeoForgeRenderConsumer.CutoutModel(model.geometryId(),
                () -> key.build(model.geometryId(), 1L, h -> Boolean.TRUE.equals(ready.get(h))));
    }

    public WorldVisualIndex worldVisualIndex() { return visualIndex; }
    public ModelCaptureQueue modelCaptureQueue() { return captureQueue; }

    /** Reclassify painted cells at both ends of an edit or move. */
    public void updateWindowPositions(List<StickerEntry> windows) {
        windowPanes.openingsPublished();
        for (BlockPos pos : lastWindowAffectedPositions) {
            if (trackedBePositions.contains(pos.asLong())) pendingDirtyBlockPos.add(pos);
        }
        lastWindowAffectedPositions.clear();
        for (StickerEntry win : windows) {
            for (Cell cell : win.footprint()) {
                var pos = NeoForgeLevelBlockSpace.toBlockPos(cell);
                if (lastWindowAffectedPositions.add(pos) && trackedBePositions.contains(pos.asLong())) {
                    pendingDirtyBlockPos.add(pos);
                }
            }
        }
    }

    /** Resolve terrain ownership and section openings in the same pass, including split windows. */
    public Set<Cell> updateShellWindows(List<StickerEntry> windows) {
        if (windowHostsChanged) windowPanes.worldChanged();
        Map<BlockPos, List<StickerEntry>> next = new HashMap<>();
        Set<Cell> covered = new HashSet<>();
        if (!activeShellSections.isEmpty() && renderConsumer != null) {
            for (var window : windows) {
                for (Cell cell : window.footprint()) {
                    indexShellWindow(window, cell, next, covered);
                }
            }
        }
        for (var section : shellWindows.keySet()) {
            if (!next.containsKey(section) && activeShellSections.containsKey(section)) dirtyShellSections.add(section);
        }
        next.forEach((section, entries) -> {
            if (!entries.equals(shellWindows.get(section))) dirtyShellSections.add(section);
        });
        shellWindows = next;
        windowHostsChanged = false;
        return covered;
    }

    private void indexShellWindow(StickerEntry window, Cell cell, Map<BlockPos, List<StickerEntry>> next,
                                  Set<Cell> covered) {
        int x = cell.x(), y = cell.y(), z = cell.z();
        int sx0 = (x - 8) >> 4, sx1 = (x + 8) >> 4;
        int sy0 = (y - 4) >> 4, sy1 = (y + 4) >> 4;
        int sz0 = (z - 8) >> 4, sz1 = (z + 8) >> 4;
        for (int sx = sx0; sx <= sx1; sx++) {
            for (int sy = sy0; sy <= sy1; sy++) {
                for (int sz = sz0; sz <= sz1; sz++) {
                    var section = new BlockPos(sx, sy, sz);
                    var owners = activeShellSections.get(section);
                    if (owners == null) continue;
                    for (var owner : owners.entrySet()) {
                        BlockPos root = owner.getKey();
                        if (!window.inAnchorLayer(root.getX(), root.getY(), root.getZ())
                                || !renderConsumer.compiler().isCellCoveredByShell(root, owner.getValue(), x, y, z)) continue;
                        covered.add(cell);
                        var entries = next.computeIfAbsent(section, k -> new ArrayList<>());
                        if (entries.isEmpty() || entries.getLast() != window) entries.add(window);
                        break;
                    }
                }
            }
        }
    }

    private void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null || worldEmitter == null) return;
        tickCounter++;
        captureQueue.pumpOnMcThread();

        ChunkPos center = mc.player.chunkPosition();
        int radius = Math.max(2, mc.options.renderDistance().get());
        long time = level.getGameTime();
        AssetChanges changes = assetChanges(level);
        if (!initialSeedDone) seedLoadedChunks(level, center, radius);
        applyChunkEvents(level, time);
        if (changes != null) markAvailableAssets(changes);
        updateDisplayGlass();
        trackWorkbenchDraft(level);
        clearStaleGizmos(time);

        Vec camera = ClientVisualQueries.cameraPosition(mc);
        long start = System.nanoTime();
        emitDirtyStaticChunks(time, camera, start);
        emitWorldAnimations(time, camera);
        updateAttachedBogeys(center, Math.max(radius, 32), time);
        emitDirtyFreePaintChunks(time, start);
        if (!dirtyShellSections.isEmpty()) emitDirtyShellSections(time, start);
        decals.tick(level, renderConsumer, tickCounter, changes);
        emitWorldPlacementPreview(mc, level);
    }

    private AssetChanges assetChanges(ClientLevel level) {
        var changes = CustomClientAssetCache.generation() == lastWorldScanAssetGen
                ? null : CustomClientAssetCache.changesSince(lastWorldScanAssetGen);
        if (changes != null && lastWorldScanAssetGen >= 0L && StickerClientController.hasAnyWorldWindows()
                && (changes.full() || windowPaintChanged(level, changes.hashes()))) {
            StickerClientController.invalidateWorldCutouts();
        }
        if (changes != null) lastWorldScanAssetGen = changes.generation();
        return changes;
    }

    private void seedLoadedChunks(ClientLevel level, ChunkPos center, int radius) {
        initialSeedDone = true;
        SableCompatHooks.forEachLoadedPlotChunk(level, pendingLoadChunks::add);
        for (int x = center.x - radius; x <= center.x + radius; x++) {
            for (int z = center.z - radius; z <= center.z + radius; z++) {
                long key = ChunkPos.asLong(x, z);
                if (!loadedChunkKeys.contains(key) && level.hasChunk(x, z)) pendingLoadChunks.add(key);
            }
        }
    }

    private void applyChunkEvents(ClientLevel level, long time) {
        // Remove old buckets before a same-tick reload can reuse stale block positions.
        if (!pendingUnloadChunks.isEmpty()) {
            for (long key : pendingUnloadChunks) {
                unloadSingleChunk(key, time);
            }
            pendingUnloadChunks.clear();
        }
        if (!pendingLoadChunks.isEmpty()) {
            var it = pendingLoadChunks.iterator();
            for (int i = 0; it.hasNext() && i < MAX_CHUNKS_LOADED_PER_TICK; i++) {
                long key = it.next();
                it.remove();
                loadSingleChunk(level, key);
            }
        }
        StickerClientController.flushChunkWindows();
        if (windowHostsChanged && StickerClientController.hasAnyWorldWindows()) {
            windowPanes.worldChanged();
            StickerClientController.syncFreePaintExternalOwnership();
        }
        windowHostsChanged = false;
        if (!pendingDirtyBlockPos.isEmpty()) {
            for (BlockPos pos : pendingDirtyBlockPos) {
                long key = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
                applySingleBlockUpdate(level, pos, key);
            }
            pendingDirtyBlockPos.clear();
        }
    }

    private void markAvailableAssets(AssetChanges changes) {
        for (var e : activeFpChunks.entrySet()) {
            CachedWorldFpChunk cached = e.getValue();
            if (cached != null && cached.waitingForTextures && changes.affects(cached.paintHashes)) {
                dirtyFpChunks.add(e.getKey());
            }
        }
        for (var e : chunkBuckets.entrySet()) {
            var bucket = e.getValue();
            if (!bucket.missingAssets.isEmpty() && !bucket.cells.isEmpty() && changes.affects(bucket.missingAssets)) {
                if (changes.full()) bucket.missingAssets.clear();
                else bucket.missingAssets.removeAll(changes.hashes());
                dirtyCellsChunks.add(e.getKey());
            }
        }
    }

    private void updateDisplayGlass() {
        if (!displayGlassDirty) return;
        displayGlassDirty = false;
        List<PassengerPanelGlassOverlay.StaticEntry> allGlass = new ArrayList<>();
        for (ChunkBucket bucket : chunkBuckets.values()) {
            if (!bucket.displayGlass.isEmpty()) allGlass.addAll(bucket.displayGlass.values());
        }
        PassengerPanelGlassOverlay.updateStaticEntries(allGlass);
    }

    /** Borrowed on the client tick thread. Includes loaded workbenches on moving structures. */
    public static Set<BlockPos> workbenchPositions() {
        return activeInstance == null ? Set.of() : activeInstance.trackedWorkbenchPositions;
    }

    private BlockPos findWorkbenchDraft(ClientLevel level) {
        if (!(Minecraft.getInstance().screen instanceof ModelWorkbenchScreen screen)) return null;
        var target = ModelWorkbenchScreen.sessionManager().activeTarget();
        return target instanceof ModelWorkbenchSessionManager.WorkbenchTarget.WorldCell wc
                && wc.dimensionId().equals(level.dimension().location().toString())
                && ModelWorkbenchScreen.activeEditorDraft(screen.anchorPos()) != null ? screen.anchorPos() : null;
    }

    private void trackWorkbenchDraft(ClientLevel level) {
        BlockPos foundDraft = findWorkbenchDraft(level);
        if (!Objects.equals(foundDraft, activeWorkbenchDraftPos)) {
            BlockPos prevDraft = activeWorkbenchDraftPos;
            activeWorkbenchDraftPos = foundDraft;
            lastDraftMeshRev = Long.MIN_VALUE;
            if (prevDraft != null) {
                suppressedWorkbenchPositions.remove(prevDraft);
                applySingleBlockUpdate(level, prevDraft, ChunkPos.asLong(prevDraft.getX() >> 4, prevDraft.getZ() >> 4));
            }
            if (foundDraft != null) {
                applySingleBlockUpdate(level, foundDraft, ChunkPos.asLong(foundDraft.getX() >> 4, foundDraft.getZ() >> 4));
            }
        }

        // Closing a draft without a block change must still restore any suppressed workbench.
        if (!suppressedWorkbenchPositions.isEmpty()) {
            List<BlockPos> toRestore = null;
            for (BlockPos suppressedPos : suppressedWorkbenchPositions) {
                if (!suppressedPos.equals(foundDraft) && ModelWorkbenchScreen.activeEditorDraft(suppressedPos) == null) {
                    if (toRestore == null) toRestore = new ArrayList<>(2);
                    toRestore.add(suppressedPos);
                }
            }
            if (toRestore != null) {
                for (BlockPos restorePos : toRestore) {
                    suppressedWorkbenchPositions.remove(restorePos);
                    applySingleBlockUpdate(level, restorePos, ChunkPos.asLong(restorePos.getX() >> 4, restorePos.getZ() >> 4));
                }
            }
        }
    }

    private void clearStaleGizmos(long time) {
        if (staleBenchGizmoChannels.isEmpty()) return;
        RenderSubmission.Builder gb = RenderSubmission.builder("world_bench_clear", time, 1.0f);
        for (String ch : staleBenchGizmoChannels) {
            gb.addGizmoOverlay(new GizmoOverlaySubmission(
                    ch, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of()));
        }
        staleBenchGizmoChannels.clear();
        HexieCore.renderer().submit(gb.build());
    }

    /** Urgent edits bypass the shared time budget for bulk arrivals. */
    private void emitDirtyStaticChunks(long time, Vec camera, long start) {
        if (dirtyCellsChunks.isEmpty()) return;
        int bulk = 0;
        var it = dirtyCellsChunks.iterator();
        while (it.hasNext()) {
            long key = it.next();
            if (!urgentDirtyCellsChunks.remove(key)) {
                if (bulkLimitReached(bulk, MAX_BULK_CELL_CHUNKS_PER_TICK, start)) {
                    if (urgentDirtyCellsChunks.isEmpty()) break;
                    continue;
                }
                bulk++;
            }
            it.remove();
            emitSingleStaticChunk(key, time, camera);
        }
    }

    private static boolean bulkLimitReached(int emitted, int limit, long start) {
        return emitted >= limit || (emitted > 0 && System.nanoTime() - start >= MAX_BULK_WORLD_EMIT_BUDGET_NS);
    }

    private void emitWorldAnimations(long time, Vec camera) {
        worldEmitter.tickAnimatedWorldBlocks(time);
        worldEmitter.emitAnimatedWorldTick(++animFrameCounter, camera).ifPresent(HexieCore.renderer()::submit);
        sablePlotBridge.tick(time, animFrameCounter);
    }

    private void updateAttachedBogeys(ChunkPos center, int radius, long time) {
        long revision = BogeyAttachmentStore.clientRevision();
        if (revision == lastBogeyStoreRev && center.equals(lastBogeyCenter) && radius == lastBogeyRadius) return;
        if (revision != lastBogeyStoreRev && SableCompatHooks.hasClientPlotProvider()) {
            updatePlotBogeys(time);
        }
        lastBogeyStoreRev = revision;
        lastBogeyCenter = center;
        lastBogeyRadius = radius;

        List<BogeyAttachmentPayload> next = new ArrayList<>();
        BogeyAttachmentStore.collectClientEntriesInRange(center.x, center.z, radius, next);
        if (next.equals(cachedAttachedBogeys)) return;
        cachedAttachedBogeys = next;
        HexieCore.renderer().submit(next.isEmpty()
                ? RenderSubmission.builder(SOURCE_WORLD_BOGEYS, time, 1.0f).build()
                : worldEmitter.emitAttachedWorldBogeys(SOURCE_WORLD_BOGEYS, time, next));
    }

    /** Storage chunks are outside the player's ordinary chunk radius. Their tracking controls visibility. */
    private void updatePlotBogeys(long time) {
        Map<BlockRenderFrame, List<BogeyAttachmentPayload>> next = new LinkedHashMap<>();
        BogeyAttachmentStore.forEachClientChunk((key, entries) -> {
            if (entries.isEmpty()) return;
            BlockRenderFrame frame = blockFrame(key);
            if (frame != BlockRenderFrame.WORLD) {
                next.computeIfAbsent(frame, ignored -> new ArrayList<>()).addAll(entries);
            }
        });
        if (next.equals(plotBogeys)) return;
        plotBogeys = next;
        var output = RenderSubmission.builder(SOURCE_PLOT_BOGEYS, time, 1.0f);
        next.forEach((frame, entries) -> {
            var bogeys = worldEmitter.emitAttachedWorldBogeys(SOURCE_PLOT_BOGEYS, time, entries);
            for (var group : bogeys.groups()) output.addGroup(frame.attach(group));
        });
        HexieCore.renderer().submit(output.build());
    }

    private boolean windowPaintChanged(ClientLevel level, Set<String> hashes) {
        for (BlockPos pos : lastWindowAffectedPositions) {
            if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) continue;
            var be = level.getBlockEntity(pos);
            if (be instanceof FreePaintPanelBlockEntity panel
                    && !java.util.Collections.disjoint(panel.config().allReferencedHashes(), hashes)) return true;
            if (be instanceof FreePaintRoofBlockEntity roof
                    && !java.util.Collections.disjoint(roof.config().allReferencedHashes(), hashes)) return true;
            if (be instanceof FreePaintOmniBlockEntity omni
                    && !java.util.Collections.disjoint(omni.config().allReferencedHashes(), hashes)) return true;
        }
        return false;
    }

    private void emitSingleStaticChunk(long key, long worldGameTime, Vec camera) {
        ChunkBucket b = chunkBuckets.get(key);
        if (b == null || b.isCellsAndGizmosEmpty()) {
            if (b != null && b.staticSubmitted) {
                b.staticSubmitted = false;
                HexieCore.renderer().submit(sablePlotBridge.emitter(key, worldEmitter).removeStaticChunk(key, worldGameTime));
            }
            if (b != null && b.isCompletelyEmpty()) {
                chunkBuckets.remove(key);
            }
            return;
        }
        List<StickerEntry> chunkStickers = b.stickersByPos.isEmpty() ? List.of() : collectBucketStickers(b);
        collectingMissing = b.missingAssets;
        try {
            BlockRenderFrame frame = blockFrame(key);
            var emitter = frame == BlockRenderFrame.WORLD ? worldEmitter
                    : sablePlotBridge.emitterForSubmission(key, worldEmitter);
            RenderSubmission built = emitter.emitStaticChunk(key, worldGameTime, b.cells.values(),
                    chunkStickers, b.benchGizmos.values(), emitter == worldEmitter ? camera : null);
            // Ensure any custom-model driving console textures in this chunk are uploaded to BakedPaintTextureCache
            java.util.List<DynamicTextureSpec> customConsoleTex = null;
            for (var wc : b.cells.values()) {
                var ccOpt = wc.state().payloadAs(willow.train.hexie.base.space.payload.OmniConsoleCellData.class);
                if (ccOpt.isEmpty() || ccOpt.get().configBytes().length == 0) continue;
                var ccCfg = willow.train.hexie.traincontrol.omniconsole.OmniConsoleCabHost.extractConfig(wc.state());
                if (ccCfg.hasCustomModel() && ccCfg.customDesk() != null) {
                    for (String th : ccCfg.customDesk().textureHashes()) {
                        var rgba = CustomClientAssetCache.rgbaForHash(th);
                        if (rgba == null) continue;
                        if (customConsoleTex == null) customConsoleTex = new ArrayList<>();
                        customConsoleTex.add(CustomClientAssetCache.toWorkbenchSmoothTextureSpec("paint:sm_" + th, th, rgba, false));
                        customConsoleTex.add(CustomClientAssetCache.toWorkbenchSmoothTextureSpec("paint:sm_tr_" + th, th, rgba, true));
                    }
                }
            }
            if (customConsoleTex != null && !customConsoleTex.isEmpty()) {
                List<DynamicTextureSpec> mergedTex = new ArrayList<>(built.dynamicTextures().size() + customConsoleTex.size());
                mergedTex.addAll(built.dynamicTextures());
                mergedTex.addAll(customConsoleTex);
                built = new RenderSubmission(
                        built.sourceId(), built.frameId(), built.partialTick(),
                        built.groups(), built.deformedMeshes(), built.lights(),
                        mergedTex, built.vectorTextSurfaces(), built.viewport3DRequests(),
                        built.gizmoOverlays(), built.openings(), built.removedGroupIds(),
                        built.proceduralMeshes());
            }
            HexieCore.renderer().submit(frame.attach(built));
        } finally {
            collectingMissing = null;
        }
        b.staticSubmitted = true;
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
        McIntosh128KScreenGlowOverlay.chunkUnloaded(chunkKey);
        var old = chunkBuckets.get(chunkKey);
        if (old != null) old.pickTargets.forEach(StaticWorldGeometricPickTarget::removeTarget);
        loadedChunkKeys.remove(chunkKey);
        dirtyCellsChunks.remove(chunkKey);
        urgentDirtyCellsChunks.remove(chunkKey);
        dirtyFpChunks.remove(chunkKey);
        urgentDirtyFpChunks.remove(chunkKey);
        decals.chunkUnloaded(chunkKey, tick);
        ChunkBucket b = chunkBuckets.remove(chunkKey);
        if (b != null) {
            if (!b.stickersByPos.isEmpty()) windowHostsChanged = true;
            for (BlockPos bp : b.cells.keySet()) trackedBePositions.remove(bp.asLong());
            for (BlockPos bp : b.fpCells.keySet()) trackedBePositions.remove(bp.asLong());
            for (BlockPos bp : b.benchChannels.keySet()) trackedBePositions.remove(bp.asLong());
            for (String ch : b.benchChannels.values()) staleBenchGizmoChannels.add(ch);
            for (BlockPos wb : b.workbenchPositions) {
                trackedWorkbenchPositions.remove(wb);
                suppressedWorkbenchPositions.remove(wb);
            }
            if (!b.displayGlass.isEmpty()) displayGlassDirty = true;
            if (b.staticSubmitted && worldEmitter != null) {
                HexieCore.renderer().submit(sablePlotBridge.emitter(chunkKey, worldEmitter).removeStaticChunk(chunkKey, tick));
            }
            for (BlockPos secPos : b.shellSectionKeys) {
                activeShellSections.remove(secPos);
                dirtyShellSections.remove(secPos);
                if (shellWindows.containsKey(secPos)) windowHostsChanged = true;
                if (submittedShellSectionSigs.remove(secPos) != null) {
                    HexieCore.renderer().submit(RenderSubmission.builder(
                            SOURCE_WORLD_SHELL_PREFIX + secPos.asLong(), tick, 1.0f).build());
                }
            }
        }
        sablePlotBridge.chunkUnloaded(chunkKey);
        activeFpChunks.remove(chunkKey);
        if (submittedFpChunks.remove(chunkKey)) {
            HexieCore.renderer().submit(RenderSubmission.builder(
                    SOURCE_WORLD_FP_PREFIX + chunkKey, tick, 1.0f).build());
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
                if (state.getBlock() instanceof McIntosh128KBlock) {
                    McIntosh128KScreenGlowOverlay.blockChanged(level, be.getBlockPos(), state);
                    continue;
                }
                if (bucket == null) bucket = chunkBuckets.computeIfAbsent(chunkKey, k -> new ChunkBucket());
                if (be instanceof FreePaintBlockEntity<?> && lastWindowAffectedPositions.contains(be.getBlockPos())) {
                    windowHostsChanged = true;
                }
                updateBlockPosInBucket(level, chunkKey, bucket, be.getBlockPos().immutable(), state, be);
            }
        }

        // Initial one-time palette-filtered shell scan for this newly loaded chunk only
        var compiler = renderConsumer != null ? renderConsumer.compiler() : null;
        net.minecraft.world.level.chunk.LevelChunkSection[] sections = chunk.getSections();
        int minSecY = chunk.getMinSection();
        int chunkMinX = chunk.getPos().getMinBlockX();
        int chunkMinZ = chunk.getPos().getMinBlockZ();
        for (int si = 0; si < sections.length; si++) {
            var sec = sections[si];
            if (sec == null || sec.hasOnlyAir() || !sec.maybeHas(s -> (compiler != null && compiler.isShellOwnerState(s))
                    || StaticWorldGeometricPickTarget.isGeometricPickCandidate(s))) continue;
            int sy = minSecY + si;
            int baseY = sy << 4;
            Map<BlockPos, BlockState> owners = null;
            for (int ly = 0; ly < 16; ly++) {
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        BlockState st = sec.getBlockState(lx, ly, lz);
                        if (compiler != null) compiler.queueBlockShadow(st);
                        if (StaticWorldGeometricPickTarget.isGeometricPickCandidate(st)) {
                            var target = new BlockPos(chunkMinX + lx, baseY + ly, chunkMinZ + lz);
                            if (bucket == null) bucket = chunkBuckets.computeIfAbsent(chunkKey, k -> new ChunkBucket());
                            bucket.indexTarget(level, target, st);
                        }
                        if (compiler != null && compiler.isShellOwnerState(st)) {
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
                    windowHostsChanged = true;
                }
            }
        }
        // If any active decal sits in/next to this newly loaded chunk, mark that decal chunk dirty
        decals.chunkLoaded(chunkKey);
    }

    private void applySingleBlockUpdate(ClientLevel level, BlockPos pos, long chunkKey) {
        BlockPos immPos = pos.immutable();
        int cx = ChunkPos.getX(chunkKey);
        int cz = ChunkPos.getZ(chunkKey);
        LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
        if (chunk == null) return;
        BlockState state = chunk.getBlockState(immPos);
        if (renderConsumer != null) renderConsumer.compiler().queueBlockShadow(state);
        BlockEntity be = chunk.getBlockEntity(immPos);
        ChunkBucket bucket = chunkBuckets.get(chunkKey);
        if (be == null || be.isRemoved() || !isHeXieBlock(state)) {
            trackedBePositions.remove(immPos.asLong());
            if (bucket != null) {
                removeBlockPosFromBucket(chunkKey, bucket, immPos);
            }
            return;
        }
        if (bucket == null) {
            bucket = chunkBuckets.computeIfAbsent(chunkKey, k -> new ChunkBucket());
        }
        updateBlockPosInBucket(level, chunkKey, bucket, immPos, state, be);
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
        suppressedWorkbenchPositions.remove(pos);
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
            GizmoOverlaySubmission nextGizmo = AssemblyBenchOverlayDecorator.withBenchLocatorLines(
                    benchBe.bench().buildOverlay(ch), pos);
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
                suppressedWorkbenchPositions.add(pos);
                boolean changed = bucket.cells.remove(pos) != null;
                if (changed) dirtyCellsChunks.add(chunkKey);
                return;
            }
            suppressedWorkbenchPositions.remove(pos);
        } else if (bucket.workbenchPositions.remove(pos)) {
            trackedWorkbenchPositions.remove(pos);
            suppressedWorkbenchPositions.remove(pos);
        }

        // Unstickered FreePaint blocks -> per-chunk merged WorldFpCell (independent of world:<chunk>)
        List<StickerEntry> touching = be instanceof FreePaintBlockEntity<?>
                ? StickerClientController.worldWindowStickersTouching(pos) : List.of();
        WorldFpCell nextFp = touching.isEmpty() ? paintCell(pos, state, be) : null;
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

        WorldCell nextCell = worldCell(level, pos, state, be);
        if (nextCell == null) {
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

        WorldCell previous = bucket.cells.put(pos, nextCell);
        boolean cellsChanged = !Objects.equals(previous, nextCell);
        if (cellsChanged && touching.isEmpty() && !bucket.stickersByPos.containsKey(pos)
                && worldEmitter != null && sablePlotBridge.emitter(chunkKey, worldEmitter).updateDoor(previous, nextCell)) return;
        if (touching.isEmpty()) {
            if (bucket.stickersByPos.remove(pos) != null) cellsChanged = true;
        } else {
            List<StickerEntry> copy = List.copyOf(touching);
            if (!Objects.equals(bucket.stickersByPos.put(pos, copy), copy)) cellsChanged = true;
        }

        if (cellsChanged) {
            dirtyCellsChunks.add(chunkKey);
        }
    }

    static WorldFpCell paintCell(BlockPos pos, BlockState state, BlockEntity be) {
        var key = paintKey(state, be);
        return key == null ? null : new WorldFpCell(pos.getX(), pos.getY(), pos.getZ(), key);
    }

    static PaintModelCache.Key paintKey(BlockState state, BlockEntity be) {
        if (!(be instanceof FreePaintBlockEntity<?> paint)) return null;
        return switch (paint.config()) {
            case PanelConfig panel -> new PaintModelCache.Key(
                    facing(state, FreePaintPanelBlock.FACING), panel, null, false, null);
            case RoofConfig roof -> new PaintModelCache.Key(
                    facing(state, FreePaintRoofBlock.FACING), null, roof,
                    state.hasProperty(FreePaintRoofBlock.OPEN) && state.getValue(FreePaintRoofBlock.OPEN), null);
            case OmniConfig omni -> new PaintModelCache.Key(
                    facing(state, FreePaintOmniBlock.FACING), null, null, false, omni);
        };
    }

    private static Face facing(BlockState state, DirectionProperty property) {
        return state.hasProperty(property) ? NeoForgeLevelBlockSpace.toFace(state.getValue(property)) : Face.NORTH;
    }

    static WorldCell worldCell(ClientLevel level, BlockPos pos, BlockState state, BlockEntity be) {
        BlockStateData data = BlockStateCodec.capture(level, state, be);
        if (data.isAir()) return null;
        Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
        return new WorldCell(cell, data, resolveHeadMountedBogey(cell, data));
    }

    private void emitDirtyShellSections(long tick, long budgetStartNs) {
        if (renderConsumer == null || dirtyShellSections.isEmpty()) return;
        var compiler = renderConsumer.compiler();

        int emitted = 0;
        var it = dirtyShellSections.iterator();
        while (it.hasNext()) {
            if (bulkLimitReached(emitted, MAX_BULK_SHELL_SECTIONS_PER_TICK, budgetStartNs)) break;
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
            for (var win : shellWindows.getOrDefault(secPos, List.of())) {
                OpeningCutoutSubmission base = win.toChannelFSubmission(gid, winSeq++);
                Vec wPos = base.placement().translation();
                RenderPose localPlacement = RenderPose.translated(wPos.x() - ox, wPos.y() - oy, wPos.z() - oz);
                sb.addOpening(new OpeningCutoutSubmission(
                        gid, base.openingId(), base.kind(), localPlacement, base.inwardNormal(),
                        base.maskOrImageId(), base.parameters()));
                secSig = secSig * 31L + win.hashCode();
            }

            long rev = Math.max(1L, Math.abs(secSig ^ (parts.size() * 0x9E3779B97F4A7C15L)));
            Long prevSig = submittedShellSectionSigs.get(secPos);
            if (prevSig != null && prevSig.longValue() == rev) {
                continue;
            }
            submittedShellSectionSigs.put(secPos.immutable(), rev);
            var frame = blockFrame(ChunkPos.asLong(secPos.getX(), secPos.getZ()));
            sb.addGroup(frame.attach(new ActionGroupFrame(
                    gid, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    rev, RenderPose.translated(ox, oy, oz), Optional.empty(),
                    List.copyOf(parts), InstanceParams.DEFAULT)));
            HexieCore.renderer().submit(sb.build());
        }
    }

    private void emitDirtyFreePaintChunks(long tick, long budgetStartNs) {
        if (renderConsumer == null || dirtyFpChunks.isEmpty()) return;
        var compiler = renderConsumer.compiler();
        Map<String, DynamicTextureSpec> defaults = null;

        int bulkEmitted = 0;
        var it = dirtyFpChunks.iterator();
        while (it.hasNext()) {
            long chunkKey = it.next();
            if (!urgentDirtyFpChunks.remove(chunkKey)) {
                if (bulkLimitReached(bulkEmitted, MAX_BULK_FP_CHUNKS_PER_TICK, budgetStartNs)) {
                    if (urgentDirtyFpChunks.isEmpty()) break;
                    continue;
                }
                bulkEmitted++;
            }
            it.remove();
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
            CachedWorldFpChunk rebuilt = buildWorldFpChunk(chunkKey, b.fpCells.values(), prev, compiler, sb);
            activeFpChunks.put(chunkKey, rebuilt);
            if (rebuilt == prev && submittedFpChunks.contains(chunkKey)
                    && sb.proceduralMeshes().isEmpty()) {
                continue;
            }
            sb.addGroup(blockFrame(chunkKey).attach(rebuilt.frame));
            if (defaults == null) defaults = CustomClientAssetCache.cachedBuiltinDefaultTextureSpecs();
            CustomSceneEmitter.forEachPaintDefault(defaults, rebuilt.needRoof, rebuilt.needOmni,
                    (id, spec) -> sb.addDynamicTexture(spec));
            for (String h : rebuilt.paintHashes) {
                DynamicTextureSpec spec = CustomClientAssetCache.paintTexture(h);
                if (spec != null) sb.addDynamicTexture(spec);
            }
            submittedFpChunks.add(chunkKey);
            HexieCore.renderer().submit(sb.build());
        }
    }

    private CachedWorldFpChunk buildWorldFpChunk(
            long chunkKey,
            java.util.Collection<WorldFpCell> fpCells,
            CachedWorldFpChunk prev,
            NeoForgeModelMeshCompiler compiler,
            RenderSubmission.Builder meshSink) {
        int baseX = ChunkPos.getX(chunkKey) << 4;
        int baseZ = ChunkPos.getZ(chunkKey) << 4;
        int minY = Integer.MAX_VALUE;
        // Read each hash once so a decode completing mid-build cannot change the mesh
        // between choosing its cache key and emitting its faces.
        Map<String, Boolean> ready = new LinkedHashMap<>();
        java.util.function.Predicate<String> hasTex = hash -> ready.computeIfAbsent(hash,
                h -> CustomClientAssetCache.paintTexture(h) != null);
        var batch = paintModels.new Batch(hasTex, id -> compiler.tryRestoreProceduralFromCache(id, 1L),
                meshSink::addProceduralMesh);
        boolean needRoof = false, needOmni = false;
        long sig = 17L;
        var models = new PaintModelCache.Model[fpCells.size()];
        int i = 0;
        for (WorldFpCell fc : fpCells) {
            minY = Math.min(minY, fc.y());
            needRoof |= fc.modelKey().roof() != null;
            needOmni |= fc.modelKey().omni() != null;
            var model = batch.resolve(fc.modelKey());
            models[i++] = model;
            // Position affects this live submission only. No location enters the reusable model.
            sig = sig * 31L + fc.signature(model);
        }
        long finalSig = sig ^ (models.length * 0x9E3779B97F4A7C15L);
        if (prev != null && prev.contentSig == finalSig) return prev;

        int baseY = minY == Integer.MAX_VALUE ? 0 : (minY & ~15);
        List<ModelPartRef> parts = new ArrayList<>(models.length);
        i = 0;
        for (WorldFpCell fc : fpCells) {
            parts.add(fc.place(models[i++], baseX, baseY, baseZ));
        }
        long gid = fpChunkGroupIds.computeIfAbsent(chunkKey, k -> nextWorldFpGroupId.getAndIncrement());
        long rev = Math.max(1L, Math.abs(finalSig));
        ActionGroupFrame frame = new ActionGroupFrame(
                gid, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                rev, RenderPose.translated(baseX, baseY, baseZ), Optional.empty(),
                List.copyOf(parts),
                InstanceParams.DEFAULT);
        return new CachedWorldFpChunk(finalSig, ready.containsValue(false), frame,
                needRoof, needOmni, List.copyOf(ready.keySet()));
    }

    /** Resolved on block changes or preview creation, never per vertex. */
    public static BlockRenderFrame blockFrame(BlockPos pos) {
        return blockFrame(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
    }

    public static BlockRenderFrame blockFrame(long key) {
        var bridge = activeInstance;
        if (bridge == null || !SableCompatHooks.hasClientPlotProvider()) return BlockRenderFrame.WORLD;
        return bridge.sablePlotBridge.frameAt(Minecraft.getInstance().level, key);
    }

    WorldVisualEmitter createSubEmitter(String animationSource) {
        return new WorldVisualEmitter(
                pos -> {
                    ClientLevel level = Minecraft.getInstance().level;
                    if (level == null || !level.isRaining()) return false;
                    Vec3 world = SableCompatHooks.logicalWorld(level, new Vec3(pos.x(), pos.y(), pos.z()));
                    return level.isRainingAt(BlockPos.containing(world));
                },
                WORLD_HANDLE_LOOKUP, worldAssets, renderConsumer.partTriangleSource(),
                this::resolveMountedDisplayLayout, RenderSubmission.SOURCE_WORLD, animationSource, false);
    }

    private WorldVisualEmitter emitterAt(Cell cell) {
        return sablePlotBridge.emitter(ChunkPos.asLong(cell.x() >> 4, cell.z() >> 4), worldEmitter);
    }

    static ActionGroupFrame stationaryFrame(Cell cell, String path) {
        var bridge = activeInstance;
        return bridge == null || bridge.worldEmitter == null ? null : bridge.emitterAt(cell)
                .stationaryFrame(ChunkPos.asLong(cell.x() >> 4, cell.z() >> 4), cell, path);
    }

    static WorldCell visualCell(BlockPos pos) {
        var bridge = activeInstance;
        if (bridge == null) return null;
        var bucket = bridge.chunkBuckets.get(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
        return bucket == null ? null : bucket.cells.get(pos);
    }

    static void collectOverhangingOwners(int x, int z, java.util.function.Consumer<BlockPos> sink) {
        var bridge = activeInstance;
        if (bridge == null) return;
        var bucket = bridge.chunkBuckets.get(ChunkPos.asLong(x, z));
        if (bucket == null) return;
        bucket.pickTargets.forEach(sink);
        bucket.workbenchPositions.forEach(sink);
        bucket.cells.keySet().forEach(sink);
    }

    static void visitMovingParts(Cell cell, CarriageDynamicVisualEmitter.PartVisitor visitor) {
        var bridge = activeInstance;
        if (bridge != null && bridge.worldEmitter != null) bridge.emitterAt(cell).visitMovingParts(cell, visitor);
    }

    public static float ss7dKnuckleProgress(Cell cell, boolean open, float partial) {
        var bridge = activeInstance;
        return bridge == null || bridge.worldEmitter == null ? (open ? 1f : 0f)
                : bridge.emitterAt(cell).ss7dKnuckleProgress(cell, open, partial);
    }

    static MovingPartRay.Hit pickBogey(Cell cell, BogeyCellData data, boolean xAxis, Face headFacing,
                                       SurfaceRay ray, double reach) {
        var bridge = activeInstance;
        return bridge == null || bridge.worldEmitter == null ? null
                : bridge.worldEmitter.pickBogey(cell, data, xAxis, headFacing, ray, reach);
    }

    public static MovingPartRay.Hit pickDoor(Cell cell, SurfaceRay ray, double reach, float partial) {
        var bridge = activeInstance;
        return bridge == null || bridge.worldEmitter == null ? null : bridge.emitterAt(cell).pickDoor(cell, ray, reach, partial);
    }

    /** Mesh workers may only consult the baked state set and the published cutout snapshot. */
    public static boolean ownsPlotModel(BlockPos pos, BlockState state) {
        var bridge = activeInstance;
        return bridge != null && (bridge.renderConsumer.compiler().isShellOwnerState(state) || isPlotCut(pos));
    }

    public static boolean isPlotCut(BlockPos pos) {
        var bridge = activeInstance;
        var cuts = bridge == null ? null : bridge.renderConsumer.cutoutController();
        return cuts != null && cuts.isExternallyRenderedCut(pos);
    }

    public static WindowTrackDepth windowTrackDepth(UUID car, UUID sticker) {
        var bridge = activeInstance;
        return bridge == null ? null : bridge.windowPanes.depth(car, sticker);
    }

    /** Per-render-frame Sable plot pose &amp; live editor/sticker preview updates (world animations run at 20Hz). */
    private void onRenderFrame(long frameId, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || worldEmitter == null) return;
        float pt = Float.isFinite(partialTick) ? Math.max(0.0f, Math.min(1.0f, partialTick)) : 0.0f;
        if (activeWorkbenchDraftPos != null) {
            stopMediaPreview();
            emitLiveWorkbenchDraftPreview(activeWorkbenchDraftPos);
        } else if (mc.player != null && mc.player.mayBuild() && mc.screen == null
                && StickerClientController.isHoldingCustomSticker(mc.player)) {
            stopMediaPreview();
            emitStickerPlacementPreview(mc.level);
        }
        sablePlotBridge.onRenderFrame(mc.level, frameId, pt);
        if (renderConsumer != null) windowPanes.collect(mc.level, renderConsumer.compiler(), frameId);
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
        RenderPose worldPose = RenderPose.rigid(
                new Vec(bx, by, bz).add(BogeyRenderEmitter.modelOrigin(bd, xAxis)),
                xAxis ? Quat.rotationY(Math.PI * 0.5) : Quat.IDENTITY);
        return List.of(new WorldBogey(bogeyId, bd.reversed(),
                face == Face.SOUTH || face == Face.EAST, worldPose));
    }

    private void restoreWorkbenchAfterEditorClose(ClientLevel level, BlockPos pos) {
        if (pos == null) return;
        BlockPos immPos = pos.immutable();
        if (ModelWorkbenchScreen.activeEditorDraft(immPos) != null) {
            // Editor session has not been cleared yet (e.g. hook called just before Screen#removed()).
            // Mark for guaranteed restoration as soon as activeEditorDraft(immPos) returns null.
            suppressedWorkbenchPositions.add(immPos);
            pendingDirtyBlockPos.add(immPos);
            return;
        }
        boolean wasActiveDraft = Objects.equals(activeWorkbenchDraftPos, immPos);
        if (wasActiveDraft) {
            activeWorkbenchDraftPos = null;
            lastDraftMeshRev = Long.MIN_VALUE;
        }
        boolean wasSuppressed = suppressedWorkbenchPositions.remove(immPos);
        if (level != null && worldEmitter != null) {
            long chunkKey = ChunkPos.asLong(immPos.getX() >> 4, immPos.getZ() >> 4);
            applySingleBlockUpdate(level, immPos, chunkKey);
            if (dirtyCellsChunks.remove(chunkKey)) {
                urgentDirtyCellsChunks.remove(chunkKey);
                long worldGameTime = level.getGameTime();
                Vec camera = ClientVisualQueries.cameraPosition(Minecraft.getInstance());
                emitSingleStaticChunk(chunkKey, worldGameTime, camera);
                emitWorldAnimations(worldGameTime, camera);
            }
            pendingDirtyBlockPos.remove(immPos);
        } else {
            pendingDirtyBlockPos.add(immPos);
        }
        if (wasActiveDraft || (wasSuppressed && activeWorkbenchDraftPos == null)) {
            clearPreviewIfNeeded();
        }
    }

    private void emitLiveWorkbenchDraftPreview(BlockPos pos) {
        WorkbenchModels.SceneConfig liveDraft = ModelWorkbenchScreen.activeEditorDraft(pos);
        if (liveDraft == null) {
            Minecraft mc = Minecraft.getInstance();
            restoreWorkbenchAfterEditorClose(mc != null ? mc.level : null, pos);
            return;
        }
        float previewDoor = ModelWorkbenchScreen.activeEditorDoorPreview(pos);
        float doorProg = Float.isFinite(previewDoor) && previewDoor >= 0.0f ? previewDoor : 0.0f;
        float unselectedOpacity = ModelWorkbenchScreen.activeEditorUnselectedOpacity(pos);
        java.util.Set<String> selectedIds = ModelWorkbenchScreen.activeEditorSelectedNodeIds(pos);
        int selHash = selectedIds.hashCode();
        long rev = Math.max(1L, Math.abs(liveDraft.renderSignature() * 31L
                + Float.floatToIntBits(doorProg) * 17L
                + Float.floatToIntBits(unselectedOpacity) * 13L
                + selHash * 7L
                + CustomClientAssetCache.generation()));
        if (rev == lastDraftMeshRev && previewActive) {
            return;
        }
        RenderSubmission.Builder pb = RenderSubmission.builder(RenderSubmission.SOURCE_PREVIEW, ++animFrameCounter, 0.0f);
        var resolved = new CarriageDynamicVisualEmitter.WorkbenchAssets(liveDraft, worldAssets, false);
        for (String h : resolved.textureHashes()) queueWorkbenchSmoothPair(pb, h);
        String geomId = "hexie:ghost_wb_draft";
        CustomSceneEmitter.WorkbenchSplitMeshes split = CustomSceneEmitter.buildWorkbenchSplitMeshes(
                geomId, rev, liveDraft, doorProg, resolved::meshForHash,
                resolved::hasTexture,
                selectedIds, unselectedOpacity);
        List<ModelPartRef> parts = new ArrayList<>(1 + split.lampBuckets().size());
        if (split.normalMesh() != null && !split.normalMesh().isEmpty()) {
            pb.addProceduralMesh(split.normalMesh());
            parts.add(ModelPartRef.of(geomId, "solid"));
        }
        for (CustomSceneEmitter.WorkbenchLampBucket lb : split.lampBuckets()) {
            if (lb.mesh().isEmpty()) continue;
            pb.addProceduralMesh(lb.mesh());
            parts.add(new ModelPartRef(lb.mesh().geometryId(), "solid", RenderPose.IDENTITY, lb.litParams()));
        }
        lastDraftMeshRev = rev;
        if (!parts.isEmpty()) {
            pb.addGroup(new ActionGroupFrame(
                    GROUP_GHOST_PREVIEW, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    rev, RenderPose.translated(pos.getX(), pos.getY(), pos.getZ()), Optional.empty(),
                    parts, InstanceParams.DEFAULT));
        } else {
            pb.removeGroup(GROUP_GHOST_PREVIEW);
        }
        HexieCore.renderer().submit(blockFrame(pos).attach(pb.build()));
        previewActive = true;
    }

    private static void queueWorkbenchSmoothPair(RenderSubmission.Builder pb, String hash) {
        var opaque = CustomClientAssetCache.textureForHash(CustomSceneEmitter.workbenchSmoothTextureId(hash, false), hash);
        var translucent = CustomClientAssetCache.textureForHash(CustomSceneEmitter.workbenchSmoothTextureId(hash, true), hash);
        if (opaque != null) pb.addDynamicTexture(opaque);
        if (translucent != null) pb.addDynamicTexture(translucent);
    }

    private void emitWorldPlacementPreview(Minecraft mc, ClientLevel level) {
        if (activeWorkbenchDraftPos != null) {
            stopMediaPreview();
            emitLiveWorkbenchDraftPreview(activeWorkbenchDraftPos);
            return;
        }
        Player player = mc.player;
        if (mc.screen != null || StickerClientController.heldMode(player) != StickerMode.DECAL) imageTool.dismiss();
        if (player == null || !player.mayBuild() || mc.screen != null) {
            clearPreviewIfNeeded();
            return;
        }
        ItemStack held = resolvePreviewHeldStack(player);
        if (held.isEmpty()) {
            clearPreviewIfNeeded();
            return;
        }
        if (held.getItem() instanceof HarmonyMediaItem media) {
            var key = MediaDeployPreview.Key.of(media, held, held == player.getOffhandItem());
            if (mediaPreview == null || !mediaPreview.key.equals(key)) {
                clearPreviewIfNeeded();
                mediaPreview = new MediaDeployPreview(key, renderConsumer, worldAssets, this::resolveMountedDisplayLayout);
            }
            mediaPreview.tick(player, tickCounter, HarmonyMediaItem.isDeployReversed(held));
            return;
        }
        stopMediaPreview();
        if (held.getItem() instanceof CustomStickerItem) {
            emitStickerPlacementPreview(level);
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

    public static void receiveDeploymentRoute(byte[] packet) {
        NeoForgeWorldRenderBridge active = activeInstance;
        if (active != null && active.mediaPreview != null) active.mediaPreview.receive(packet);
    }

    private void stopMediaPreview() {
        if (mediaPreview == null) return;
        mediaPreview.close(tickCounter);
        mediaPreview = null;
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
        HexieCore.renderer().submit(blockFrame(targetPos).attach(pb.build()));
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
        long rev = Math.max(1L, Objects.hash(cfg, preview.placePos()));
        String geometry = "block:" + cfg.model().blockId();
        if (cfg.model() == FreePlaceModel.LUGGAGE_RACK) {
            var mesh = LuggageRackMesh.of(cfg.rackProfile());
            geometry = LuggageRackMesh.GHOST_ID;
            rev = Integer.toUnsignedLong(Objects.hash(cfg, preview.placePos())) + 1;
            long shape = Integer.toUnsignedLong(mesh.geometryId().hashCode()) + 1;
            pb.addProceduralMesh(ProceduralMeshSpec.temporary(geometry, shape, mesh.triangles()));
        }
        pb.addGroup(CustomSceneEmitter.buildFreePlaceGhostFrame(GROUP_GHOST_PREVIEW, rev,
                preview.corePreview().placeCell(), cfg, geometry));
        pb.addGizmoOverlay(preview.gridSnap()
                ? FreePlaceClientController.buildGrid16Gizmo(GIZMO_FREEPLACE_GRID, preview)
                : new GizmoOverlaySubmission(GIZMO_FREEPLACE_GRID, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of()));
        HexieCore.renderer().submit(blockFrame(preview.placePos()).attach(pb.build()));
        previewActive = true;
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

        PaintModelCache.Key key;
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
            key = new PaintModelCache.Key(facing, cfg, null, false, null);
        } else if (held.getItem() instanceof FreePaintOmniBlockItem) {
            OmniConfig cfg = OmniConfig.DEFAULT;
            if (ItemData.getTagElement(held, FreePaintNbtCodec.OMNI_NBT_KEY) != null) {
                cfg = FreePaintNbtCodec.readOmni(ItemData.getTag(held));
            } else if (ext != null && level.getBlockEntity(clicked) instanceof FreePaintOmniBlockEntity srcBe) {
                cfg = srcBe.config();
            }
            Face facing = NeoForgeLevelBlockSpace.toFace(
                    targetState.hasProperty(FreePaintOmniBlock.FACING)
                            ? targetState.getValue(FreePaintOmniBlock.FACING) : SableCompatHooks.logicalFacing(player, clicked).getOpposite());
            key = new PaintModelCache.Key(facing, null, null, false, cfg);
        } else {
            RoofConfig cfg = RoofConfig.DEFAULT;
            if (ItemData.getTagElement(held, FreePaintNbtCodec.ROOF_NBT_KEY) != null) {
                cfg = FreePaintNbtCodec.readRoof(ItemData.getTag(held));
            } else if (ext != null && level.getBlockEntity(clicked) instanceof FreePaintRoofBlockEntity srcBe) {
                cfg = srcBe.config();
            }
            Face facing = NeoForgeLevelBlockSpace.toFace(
                    targetState.hasProperty(FreePaintRoofBlock.FACING)
                            ? targetState.getValue(FreePaintRoofBlock.FACING) : SableCompatHooks.logicalFacing(player, clicked).getOpposite());
            boolean acOpen = targetState.hasProperty(FreePaintRoofBlock.OPEN) && targetState.getValue(FreePaintRoofBlock.OPEN);
            key = new PaintModelCache.Key(facing, null, cfg, acOpen, null);
        }

        long content = key.panel() != null ? key.panel().renderSignature() ^ 0x1111_0001L
                : key.omni() != null ? key.omni().renderSignature() ^ 0x2222_0002L
                : key.roof().renderSignature() ^ 0x3333_0003L ^ (key.open() ? 104729L : 0L);
        long previewSig = ((content * 31 + key.facing().ordinal()) * 31 + CustomClientAssetCache.generation())
                * 31 + targetPos.asLong();
        if (previewActive && previewSig == lastFreePaintPreviewSig) return;
        lastFreePaintPreviewSig = previewSig;

        RenderSubmission.Builder pb = RenderSubmission.builder(RenderSubmission.SOURCE_PREVIEW, tickCounter, 0.0f);
        CustomSceneEmitter.forEachPaintDefault(CustomClientAssetCache.cachedBuiltinDefaultTextureSpecs(),
                key.roof() != null, key.omni() != null, (id, spec) -> pb.addDynamicTexture(spec));
        Set<String> ready = new HashSet<>();
        var model = key.describe(hash -> {
            var spec = CustomClientAssetCache.paintTexture(hash);
            if (spec == null) return false;
            pb.addDynamicTexture(spec);
            ready.add(hash);
            return true;
        });

        // The preview moves independently of the mesh. Omni previews use different faces.
        var compiler = renderConsumer != null ? renderConsumer.compiler() : null;
        String geomId = model.geometryId();
        if (key.omni() != null || compiler == null || !compiler.tryRestoreProceduralFromCache(geomId, 1L)) {
            geomId = key.omni() != null ? "hexie:ghost_fp_omni"
                    : key.roof() != null ? "hexie:ghost_fp_roof" : "hexie:ghost_fp_panel";
            long meshRev = Math.max(1L, Math.abs(model.signature()));
            if (compiler == null || !compiler.tryRestoreProceduralFromCache(geomId, meshRev)) {
                pb.addProceduralMesh(key.omni() != null
                        ? CustomSceneEmitter.buildFreePaintOmniGhostMesh(geomId, meshRev, key.facing(), key.omni(), ready::contains)
                        : key.build(geomId, meshRev, ready::contains));
            }
        }
        InstanceParams ghostParams = InstanceParams.DEFAULT.withTint(0x9BFFFFFF);
        pb.addGroup(new ActionGroupFrame(
                GROUP_GHOST_PREVIEW, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                Math.max(1L, Math.abs(previewSig)), RenderPose.translated(targetPos.getX(), targetPos.getY(), targetPos.getZ()),
                Optional.empty(), List.of(new ModelPartRef(geomId, model.material(), RenderPose.IDENTITY, ghostParams)),
                InstanceParams.DEFAULT));
        pb.addGizmoOverlay(new GizmoOverlaySubmission(GIZMO_FREEPLACE_GRID, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of()));
        HexieCore.renderer().submit(blockFrame(targetPos).attach(pb.build()));
        previewActive = true;
    }

    /** Real mesh contact in the supporting block's storage frame, including Sable plots. */
    public static BlockHitResult pickRackSurface(Minecraft mc, float partial) {
        var bridge = activeInstance;
        return bridge == null || bridge.imageTool == null ? null : bridge.imageTool.pickRackSurface(mc, partial);
    }

    public static boolean confirmImageProjection() {
        var bridge = activeInstance;
        return bridge != null && bridge.imageTool.confirm(Minecraft.getInstance());
    }

    public static boolean hasImagePreview() {
        var bridge = activeInstance;
        return bridge != null && bridge.imageTool.visible();
    }

    public static boolean imageSurfaceFilterEnabled() {
        var bridge = activeInstance;
        return bridge == null || bridge.imageTool.filterSurfaces();
    }

    private void emitStickerPlacementPreview(ClientLevel level) {
        var mc = Minecraft.getInstance();
        if (StickerClientController.heldMode(mc.player) == StickerMode.DECAL && !StickerClientController.isFreeCamActive()) {
            lastStickerPreviewSig = Long.MIN_VALUE;
            if (imageTool.preview(mc, tickCounter)) previewActive = true;
            else clearPreviewIfNeeded();
            return;
        }
        imageTool.dismiss();
        StickerEntry preview = StickerClientController.activePreviewOrEditing();
        if (preview == null || preview.mode() != StickerMode.WINDOW || StickerClientController.isFreeCamActive()
                || windowPanes.previewWorld(preview)) {
            lastStickerPreviewSig = Long.MIN_VALUE;
            clearPreviewIfNeeded();
            return;
        }
        boolean ctrlDown = Screen.hasControlDown();
        long quickSig = Objects.hash(
                preview.anchorCell(), preview.facing(), preview.mode(),
                preview.window(),
                ctrlDown, CustomClientAssetCache.generation());
        if (previewActive && quickSig == lastStickerPreviewSig) {
            return;
        }
        lastStickerPreviewSig = quickSig;

        RenderSubmission.Builder pb = RenderSubmission.builder(RenderSubmission.SOURCE_PREVIEW, tickCounter, 0.0f);
        Cell anchor = preview.anchorCell();
        var frame = blockFrame(ChunkPos.asLong(anchor.x() >> 4, anchor.z() >> 4));
        List<SurfaceQuad> surfaceQuads = StickerClientController.collectFrontmostOutwardQuads(level, preview);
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
        String geomId = dev.hexie.renderer.mc.RendererBackend.WINDOW_PREVIEW;
        long rev = 1L + Integer.toUnsignedLong(Objects.hash(
                preview.anchorCell(), preview.facing(), preview.window(),
                surfaceQuads.size(), surfaceSig, Math.round(surfOff * 1000.0)));
        RenderPose placement = RenderPose.IDENTITY;
        StickerEntry meshEntry = preview;
        if (frame != BlockRenderFrame.WORLD) {
            placement = RenderPose.translated(anchor.x(), anchor.y(), anchor.z());
            meshEntry = preview.withAnchorCell(new Cell(0, 0, 0));
            Vec origin = placement.translation();
            var local = new ArrayList<SurfaceQuad>(surfaceQuads.size());
            for (var q : surfaceQuads) {
                local.add(new SurfaceQuad(q.p0().sub(origin), q.p1().sub(origin), q.p2().sub(origin),
                        q.p3().sub(origin), q.normal(), q.outDist()));
            }
            surfaceQuads = local;
        }
        ProceduralMeshSpec previewMesh = !surfaceQuads.isEmpty()
                ? CustomSceneEmitter.buildClippedWindowPreviewMesh(geomId, rev, meshEntry, surfaceQuads)
                : CustomSceneEmitter.buildWindowPreviewMesh(geomId, rev, meshEntry, surfOff + 0.006);
        pb.addProceduralMesh(previewMesh);
        if (!previewMesh.isEmpty()) {
            pb.addGroup(new ActionGroupFrame(GROUP_GHOST_PREVIEW, ActionGroupFrame.ROOT_PARENT,
                    ActionGroupFrame.GroupKind.STATIC_WORLD, rev, placement, Optional.empty(),
                    List.of(ModelPartRef.of(geomId, "solid")), InstanceParams.DEFAULT));
        } else {
            pb.removeGroup(GROUP_GHOST_PREVIEW);
        }

        List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>();
        var w = preview.window();
        double hw = w.width() * 0.5, hh = w.height() * 0.5;
        double rOut = Math.min(w.effectiveCornerRadius(), Math.min(hw, hh));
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
        HexieCore.renderer().submit(frame.attach(pb.build()));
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

    private void clearPreviewIfNeeded() {
        lastDraftMeshRev = Long.MIN_VALUE;
        lastStickerPreviewSig = Long.MIN_VALUE;
        lastFreePaintPreviewSig = Long.MIN_VALUE;
        stopMediaPreview();
        if (!previewActive) return;
        previewActive = false;
        RenderSubmission.Builder pb = RenderSubmission.builder(RenderSubmission.SOURCE_PREVIEW, tickCounter, 0.0f);
        pb.removeGroup(GROUP_GHOST_PREVIEW);
        pb.addGizmoOverlay(new GizmoOverlaySubmission(GIZMO_FREEPLACE_GRID, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of()));
        HexieCore.renderer().submit(pb.build());
    }

    private Optional<MountedDisplayLayout> resolveMountedDisplayLayout(BlockStateData stateData) {
        return renderConsumer == null ? Optional.empty()
                : ClientVisualQueries.mountedDisplay(renderConsumer.blockLightInspector(), stateData);
    }
}
