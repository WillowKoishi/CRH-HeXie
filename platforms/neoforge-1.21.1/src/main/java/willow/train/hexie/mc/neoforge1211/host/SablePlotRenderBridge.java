package willow.train.hexie.mc.neoforge1211.host;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.emitter.WorldVisualEmitter;
import willow.train.hexie.animation.emitter.WorldVisualEmitter.WorldCell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks.ClientPlotSnapshot;
import willow.train.hexie.mc.neoforge1211.custom.client.CustomClientAssetCache;
import willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeModelMeshCompiler;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.DeformedMeshSubmission;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.LightSubmission;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.OpeningCutoutSubmission;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.render.scene.PoseBatch;
import willow.train.hexie.render.scene.SceneTxnQueue;

/**
 * Renders all HeXie blocks (static shells, FreePaint, FreePlace, animated doors, end-faces,
 * couplers, consoles, signs, workbench, heads) inside active Sable physics sublevel plots.
 *
 * <p>Each active plot gets a lightweight parent group whose pose is updated smoothly every render
 * frame via zero-allocation {@link PoseBatch} from {@code ClientSubLevel.renderPose(partialTick)}.
 * All plot content is emitted once per content change as child groups relative to the plot origin,
 * keeping float32 GPU coordinates small even for Sable storage plots at large world offsets.
 */
final class SablePlotRenderBridge {
    private static final String SOURCE_SABLE_PLOTS = "sable_plots";
    private static final String SOURCE_SABLE_PLOTS_ANIM = "sable_plots_anim";
    private static final long GROUP_SABLE_PLOT_ROOT_PREFIX = 0x48585000_00000000L;
    private static final long GROUP_SABLE_PLOT_SHELL_PREFIX = 0x48585040_00000000L;
    private static final long GROUP_SABLE_PLOT_FP_PREFIX = 0x48585080_00000000L;

    private final NeoForgeWorldRenderBridge owner;
    private final AtomicLong nextPlotSeq = new AtomicLong(1L);
    private final Map<Long, ActivePlot> activePlots = new LinkedHashMap<>();
    private final List<ClientPlotSnapshot> tickPlotsScratch = new ArrayList<>(8);
    private final List<ClientPlotSnapshot> framePlotsScratch = new ArrayList<>(8);
    private final Set<BlockPos> managedShellPositions = ConcurrentHashMap.newKeySet();
    private final PoseBatch plotPoseBatch = new PoseBatch(0L, SOURCE_SABLE_PLOTS, 0L, 16);

    private boolean staticSubmitted = false;
    private boolean animSubmitted = false;
    private long lastStaticSubmissionSig = Long.MIN_VALUE;
    private long animFrameSeq = 0L;

    private static final class ActivePlot {
        final long stableId;
        final long seq;
        final long parentGroupId;
        final long shellGroupId;
        final long fpGroupId;
        final long childSalt;
        final WorldVisualEmitter emitter;
        int originX, originY, originZ;
        RenderPose lastPose = RenderPose.IDENTITY;
        long lastScanTick = Long.MIN_VALUE;
        long lastAssetGen = Long.MIN_VALUE;
        long lastContentSig = Long.MIN_VALUE;
        List<WorldCell> cells = List.of();
        List<NeoForgeWorldRenderBridge.WorldFpCell> fpCells = List.of();
        Map<BlockPos, BlockState> shellOwners = Map.of();
        RenderSubmission cachedStaticSub;
        RenderSubmission cachedAnimSub;
        boolean hasAnimatedBlocks;

        ActivePlot(long stableId, long seq, WorldVisualEmitter emitter) {
            this.stableId = stableId;
            this.seq = seq;
            this.parentGroupId = GROUP_SABLE_PLOT_ROOT_PREFIX | (seq & 0x3FFF_FFFFL);
            this.shellGroupId = GROUP_SABLE_PLOT_SHELL_PREFIX | (seq & 0x3FFF_FFFFL);
            this.fpGroupId = GROUP_SABLE_PLOT_FP_PREFIX | (seq & 0x3FFF_FFFFL);
            this.childSalt = (seq * 0x9E3779B97F4A7C15L) ^ 0x5341424C_45504C54L;
            this.emitter = emitter;
        }
    }

    SablePlotRenderBridge(NeoForgeWorldRenderBridge owner) {
        this.owner = owner;
    }

    boolean isManagedShellPos(BlockPos pos) {
        return pos != null && managedShellPositions.contains(pos);
    }

    void onResourceReload() {
        for (ActivePlot p : activePlots.values()) {
            p.lastScanTick = Long.MIN_VALUE;
            p.lastContentSig = Long.MIN_VALUE;
            p.cachedStaticSub = null;
            p.cachedAnimSub = null;
            p.emitter.onResourceReload();
        }
        lastStaticSubmissionSig = Long.MIN_VALUE;
    }

    void clearState() {
        for (ActivePlot p : activePlots.values()) {
            p.emitter.clear();
        }
        activePlots.clear();
        managedShellPositions.clear();
        SceneTxnQueue.clearSource(SOURCE_SABLE_PLOTS);
        if (staticSubmitted) {
            staticSubmitted = false;
            HexieCore.renderer().submit(RenderSubmission.builder(SOURCE_SABLE_PLOTS, 0L, 1.0f).build());
        }
        if (animSubmitted) {
            animSubmitted = false;
            HexieCore.renderer().submit(RenderSubmission.builder(SOURCE_SABLE_PLOTS_ANIM, 0L, 1.0f).build());
        }
        lastStaticSubmissionSig = Long.MIN_VALUE;
    }

    void onClientTick(ClientLevel level, HexieV3NeoForgeRenderConsumer renderConsumer,
                      long tickCounter, long worldGameTime, long curAssetGen,
                      boolean assetChanged, Set<Long> dirtyChunkKeys) {
        if (!SableCompatHooks.hasClientPlotProvider()) {
            if (!activePlots.isEmpty()) clearState();
            return;
        }
        tickPlotsScratch.clear();
        SableCompatHooks.collectActiveClientPlots(level, 1.0f, tickPlotsScratch);
        if (tickPlotsScratch.isEmpty()) {
            if (!activePlots.isEmpty()) clearState();
            return;
        }

        Set<Long> seenIds = new HashSet<>(tickPlotsScratch.size() * 2);
        boolean anyPlotStructureChanged = false;
        NeoForgeModelMeshCompiler compiler = renderConsumer != null ? renderConsumer.compiler() : null;

        for (int i = 0, n = tickPlotsScratch.size(); i < n; i++) {
            ClientPlotSnapshot snap = tickPlotsScratch.get(i);
            seenIds.add(snap.stableId());
            ActivePlot plot = activePlots.get(snap.stableId());
            boolean isNew = false;
            if (plot == null) {
                long seq = nextPlotSeq.getAndIncrement();
                WorldVisualEmitter plotEmitter = owner.createSubEmitter(
                        "sable_plot_static_" + seq, "sable_plot_anim_" + seq);
                plot = new ActivePlot(snap.stableId(), seq, plotEmitter);
                plot.originX = snap.originX();
                plot.originY = snap.originY();
                plot.originZ = snap.originZ();
                activePlots.put(snap.stableId(), plot);
                isNew = true;
                anyPlotStructureChanged = true;
            }
            plot.lastPose = snap.worldPoseAtOrigin();

            boolean originShifted = plot.originX != snap.originX()
                    || plot.originY != snap.originY()
                    || plot.originZ != snap.originZ();
            if (originShifted) {
                plot.originX = snap.originX();
                plot.originY = snap.originY();
                plot.originZ = snap.originZ();
            }

            boolean dirtyChunkTouchesPlot = false;
            if (!dirtyChunkKeys.isEmpty()) {
                for (int cx = snap.minChunkX(); cx <= snap.maxChunkX() && !dirtyChunkTouchesPlot; cx++) {
                    for (int cz = snap.minChunkZ(); cz <= snap.maxChunkZ(); cz++) {
                        if (dirtyChunkKeys.contains(ChunkPos.asLong(cx, cz))) {
                            dirtyChunkTouchesPlot = true;
                            break;
                        }
                    }
                }
            }

            boolean periodicScan = (tickCounter - plot.lastScanTick) >= 20L;
            boolean needScan = isNew || originShifted || assetChanged || plot.lastAssetGen != curAssetGen
                    || dirtyChunkTouchesPlot || periodicScan;

            if (needScan) {
                plot.lastScanTick = tickCounter;
                plot.lastAssetGen = curAssetGen;
                if (scanPlotChunks(level, snap, plot, tickCounter, compiler)) {
                    anyPlotStructureChanged = true;
                }
            }
            if (originShifted) {
                plot.lastContentSig = Long.MIN_VALUE;
                anyPlotStructureChanged = true;
            }
            if (plot.cachedStaticSub == null || anyPlotStructureChanged) {
                // Ensure per-plot WorldVisualEmitter snapshot is fresh when content changed
                if (plot.cachedStaticSub == null) {
                    plot.cachedStaticSub = plot.emitter.emitStaticWorldTick(
                            worldGameTime, plot.cells, List.of(), List.of(), List.of(), null);
                    plot.hasAnimatedBlocks = hasAnyAnimatedCells(plot.cells);
                }
            } else {
                plot.emitter.tickAnimatedWorldBlocks(worldGameTime);
            }
        }

        // Remove disappeared plots
        var it = activePlots.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            if (!seenIds.contains(e.getKey())) {
                e.getValue().emitter.clear();
                it.remove();
                anyPlotStructureChanged = true;
            }
        }

        if (anyPlotStructureChanged || !staticSubmitted || assetChanged) {
            rebuildManagedShellSet();
            emitAllStaticPlots(worldGameTime, renderConsumer, compiler);
        }

        // Emit 20Hz animated world blocks (doors, couplers, consoles, end-faces) inside plots (renderer interpolates at 240 FPS!)
        boolean anyAnimChanged = false;
        boolean anyAnimPresent = false;
        animFrameSeq++;
        for (ActivePlot plot : activePlots.values()) {
            if (!plot.hasAnimatedBlocks) continue;
            Optional<RenderSubmission> opt = plot.emitter.emitAnimatedWorldTick(animFrameSeq, null);
            if (opt.isPresent()) {
                plot.cachedAnimSub = opt.get();
                anyAnimChanged = true;
            }
            if (plot.cachedAnimSub != null && !plot.cachedAnimSub.groups().isEmpty()) {
                anyAnimPresent = true;
            }
        }
        if (anyAnimChanged) {
            RenderSubmission.Builder ab = RenderSubmission.builder(SOURCE_SABLE_PLOTS_ANIM, animFrameSeq, 1.0f);
            for (ActivePlot plot : activePlots.values()) {
                if (plot.cachedAnimSub != null) {
                    appendReparented(plot, plot.cachedAnimSub, ab, 0L);
                }
            }
            animSubmitted = anyAnimPresent;
            HexieCore.renderer().submit(ab.build());
        } else if (!anyAnimPresent && animSubmitted) {
            animSubmitted = false;
            HexieCore.renderer().submit(RenderSubmission.builder(SOURCE_SABLE_PLOTS_ANIM, animFrameSeq, 1.0f).build());
        }
    }

    private boolean scanPlotChunks(ClientLevel level, ClientPlotSnapshot snap, ActivePlot plot,
                                   long tick, NeoForgeModelMeshCompiler compiler) {
        List<WorldCell> nextCells = new ArrayList<>();
        List<NeoForgeWorldRenderBridge.WorldFpCell> nextFp = new ArrayList<>();
        Map<BlockPos, BlockState> nextShells = new LinkedHashMap<>();

        for (int cx = snap.minChunkX(); cx <= snap.maxChunkX(); cx++) {
            for (int cz = snap.minChunkZ(); cz <= snap.maxChunkZ(); cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                NeoForgeWorldRenderBridge.CachedWorldChunk cc = NeoForgeWorldRenderBridge.scanWorldChunkBounded(
                        level, chunk, tick, compiler,
                        snap.minX(), snap.maxX(), snap.minY(), snap.maxY(), snap.minZ(), snap.maxZ());
                if (cc.isEmpty()) continue;
                if (!cc.cells().isEmpty()) nextCells.addAll(cc.cells());
                if (!cc.fpCells().isEmpty()) nextFp.addAll(cc.fpCells());
                if (!cc.shellSections().isEmpty()) {
                    for (Map<BlockPos, BlockState> owners : cc.shellSections().values()) {
                        nextShells.putAll(owners);
                    }
                }
            }
        }

        boolean changed = !nextCells.equals(plot.cells)
                || !nextFp.equals(plot.fpCells)
                || !nextShells.equals(plot.shellOwners);
        if (changed) {
            plot.cells = nextCells.isEmpty() ? List.of() : nextCells;
            plot.fpCells = nextFp.isEmpty() ? List.of() : nextFp;
            plot.shellOwners = nextShells.isEmpty() ? Map.of() : nextShells;
            plot.cachedStaticSub = null;
            plot.cachedAnimSub = null;
            plot.lastContentSig = Long.MIN_VALUE;
        }
        return changed;
    }

    private void rebuildManagedShellSet() {
        managedShellPositions.clear();
        for (ActivePlot p : activePlots.values()) {
            managedShellPositions.addAll(p.shellOwners.keySet());
        }
    }

    private static boolean hasAnyAnimatedCells(List<WorldCell> cells) {
        if (cells == null || cells.isEmpty()) return false;
        for (int i = 0, n = cells.size(); i < n; i++) {
            if (WorldVisualEmitter.isAnimatedState(cells.get(i).state())) {
                return true;
            }
        }
        return false;
    }

    private void emitAllStaticPlots(long worldGameTime, HexieV3NeoForgeRenderConsumer renderConsumer,
                                    NeoForgeModelMeshCompiler compiler) {
        if (renderConsumer == null || compiler == null) return;
        if (activePlots.isEmpty()) {
            clearState();
            return;
        }

        RenderSubmission.Builder sb = RenderSubmission.builder(SOURCE_SABLE_PLOTS, worldGameTime, 1.0f);
        boolean needBase = false, needRoof = false, needOmni = false;
        Set<String> paintHashes = null;
        long totalSig = 17L;

        for (ActivePlot plot : activePlots.values()) {
            // 1. Root parent group for this Sable plot (CARRIAGE_BODY so world pose is never baked!)
            sb.addGroup(new ActionGroupFrame(
                    plot.parentGroupId, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.CARRIAGE_BODY,
                    1L, plot.lastPose, Optional.empty(), List.of(), InstanceParams.DEFAULT));
            totalSig = totalSig * 31L + plot.parentGroupId;
            totalSig = totalSig * 31L + plot.originX * 73856093L ^ plot.originY * 19349663L ^ plot.originZ * 83492791L;

            // 2. Static shell owners inside this plot (parented to plot.parentGroupId)
            if (!plot.shellOwners.isEmpty()) {
                List<ModelPartRef> shellParts = new ArrayList<>(plot.shellOwners.size());
                long shellSig = 31L;
                for (var oe : plot.shellOwners.entrySet()) {
                    BlockPos root = oe.getKey();
                    BlockState st = oe.getValue();
                    String geomId = renderConsumer.registerBlockStateGeometry(st);
                    if (geomId.isEmpty()) continue;
                    shellParts.add(new ModelPartRef(
                            geomId, "atlas:blocks",
                            RenderPose.translated(root.getX() - plot.originX, root.getY() - plot.originY, root.getZ() - plot.originZ),
                            InstanceParams.DEFAULT));
                    shellSig = shellSig * 31L + root.asLong();
                    shellSig = shellSig * 31L + Block.getId(st);
                }
                if (!shellParts.isEmpty()) {
                    long rev = Math.max(1L, Math.abs(shellSig ^ (shellParts.size() * 0x9E3779B97F4A7C15L)));
                    sb.addGroup(new ActionGroupFrame(
                            plot.shellGroupId, plot.parentGroupId, ActionGroupFrame.GroupKind.CARRIAGE_BODY,
                            rev, RenderPose.IDENTITY, Optional.empty(), List.copyOf(shellParts), InstanceParams.DEFAULT));
                    totalSig = totalSig * 31L + (plot.shellGroupId ^ rev);
                }
            }

            // 3. FreePaint blocks inside this plot (reusing shared GPU procedural meshes!)
            if (!plot.fpCells.isEmpty()) {
                List<ModelPartRef> fpParts = new ArrayList<>(plot.fpCells.size());
                long fpSig = 17L;
                for (NeoForgeWorldRenderBridge.WorldFpCell fc : plot.fpCells) {
                    RenderPose localPose = RenderPose.translated(
                            fc.x() - plot.originX, fc.y() - plot.originY, fc.z() - plot.originZ);
                    long readyMask = 0L;
                    if (fc.kind() == 0) {
                        needBase = true;
                        PanelConfig cfg = fc.panelCfg();
                        int hIdx = 0;
                        for (String h : cfg.allReferencedHashes()) {
                            if (paintHashes == null) paintHashes = new LinkedHashSet<>();
                            paintHashes.add(h);
                            if (CustomClientAssetCache.rgbaForHash(h) != null) readyMask = readyMask * 31L + (hIdx + 1L);
                            hIdx++;
                        }
                        long cfgSig = cfg.renderSignature();
                        String geomId = "hexie:fpp_cfg:" + Long.toHexString(cfgSig) + "_" + fc.facing().ordinal() + "_" + Long.toHexString(readyMask);
                        if (!compiler.tryRestoreProceduralFromCache(geomId, 1L)) {
                            sb.addProceduralMesh(CustomSceneEmitter.buildFreePaintPanelMesh(
                                    geomId, 1L, 0.0, 0.0, 0.0, fc.facing(), cfg, h -> CustomClientAssetCache.rgbaForHash(h) != null));
                        }
                        fpParts.add(ModelPartRef.of(geomId, CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID, localPose));
                        fpSig = fpSig * 31L + ((cfgSig * 31L + fc.facing().ordinal() * 17L + readyMask) ^ BlockPos.asLong(fc.x(), fc.y(), fc.z()));
                    } else if (fc.kind() == 1) {
                        needBase = true;
                        needRoof = true;
                        RoofConfig cfg = fc.roofCfg();
                        int hIdx = 0;
                        for (String h : cfg.allReferencedHashes()) {
                            if (paintHashes == null) paintHashes = new LinkedHashSet<>();
                            paintHashes.add(h);
                            if (CustomClientAssetCache.rgbaForHash(h) != null) readyMask = readyMask * 31L + (hIdx + 1L);
                            hIdx++;
                        }
                        long cfgSig = CustomSceneEmitter.roofSignature(cfg);
                        String geomId = "hexie:fpr_cfg:" + Long.toHexString(cfgSig) + "_" + fc.facing().ordinal()
                                + "_" + (fc.acOpen() ? 1 : 0) + "_" + Long.toHexString(readyMask);
                        if (!compiler.tryRestoreProceduralFromCache(geomId, 1L)) {
                            sb.addProceduralMesh(CustomSceneEmitter.buildFreePaintRoofMesh(
                                    geomId, 1L, fc.facing(), cfg, fc.acOpen(), h -> CustomClientAssetCache.rgbaForHash(h) != null));
                        }
                        fpParts.add(ModelPartRef.of(geomId, "solid", localPose));
                        fpSig = fpSig * 31L + ((cfgSig * 31L + fc.facing().ordinal() * 13L + (fc.acOpen() ? 1L : 0L) + readyMask) ^ BlockPos.asLong(fc.x(), fc.y(), fc.z()));
                    } else {
                        needBase = true;
                        needOmni = true;
                        OmniConfig cfg = fc.omniCfg();
                        int hIdx = 0;
                        for (String h : cfg.allReferencedHashes()) {
                            if (paintHashes == null) paintHashes = new LinkedHashSet<>();
                            paintHashes.add(h);
                            if (CustomClientAssetCache.rgbaForHash(h) != null) readyMask = readyMask * 31L + (hIdx + 1L);
                            hIdx++;
                        }
                        long cfgSig = CustomSceneEmitter.omniSignature(cfg);
                        String geomId = "hexie:fpo_cfg:" + Long.toHexString(cfgSig) + "_" + fc.facing().ordinal() + "_" + Long.toHexString(readyMask);
                        if (!compiler.tryRestoreProceduralFromCache(geomId, 1L)) {
                            sb.addProceduralMesh(CustomSceneEmitter.buildFreePaintOmniMesh(
                                    geomId, 1L, 0.0, 0.0, 0.0, fc.facing(), cfg, h -> CustomClientAssetCache.rgbaForHash(h) != null));
                        }
                        fpParts.add(ModelPartRef.of(geomId, CustomSceneEmitter.defaultOmniFaceTexId(PaintFace.FRONT), localPose));
                        fpSig = fpSig * 31L + ((cfgSig * 31L + fc.facing().ordinal() * 19L + readyMask) ^ BlockPos.asLong(fc.x(), fc.y(), fc.z()));
                    }
                }
                if (!fpParts.isEmpty()) {
                    long rev = Math.max(1L, Math.abs(fpSig ^ (fpParts.size() * 0x9E3779B97F4A7C15L)));
                    sb.addGroup(new ActionGroupFrame(
                            plot.fpGroupId, plot.parentGroupId, ActionGroupFrame.GroupKind.CARRIAGE_BODY,
                            rev, RenderPose.IDENTITY, Optional.empty(), List.copyOf(fpParts), InstanceParams.DEFAULT));
                    totalSig = totalSig * 31L + (plot.fpGroupId ^ rev);
                }
            }

            // 4. Re-parent WorldVisualEmitter static blocks (FreePlace, workbench, signs, heads, bogeys, etc.)
            if (plot.cachedStaticSub == null) {
                plot.cachedStaticSub = plot.emitter.emitStaticWorldTick(
                        worldGameTime, plot.cells, List.of(), List.of(), List.of(), null);
            }
            if (plot.cachedStaticSub != null) {
                totalSig = appendReparented(plot, plot.cachedStaticSub, sb, totalSig);
            }
        }

        if (needBase || needRoof || needOmni) {
            Map<String, DynamicTextureSpec> defaults = CustomClientAssetCache.cachedBuiltinDefaultTextureSpecs();
            addDefaultTex(defaults, CustomSceneEmitter.DEFAULT_FP_FRONT_TEX_ID, sb);
            addDefaultTex(defaults, CustomSceneEmitter.DEFAULT_FP_BACK_TEX_ID, sb);
            if (needRoof) {
                for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                    addDefaultTex(defaults, CustomSceneEmitter.defaultRoofSlotTexId(slot), sb);
                }
            }
            if (needOmni) {
                for (PaintFace pf : PaintFace.values()) {
                    addDefaultTex(defaults, CustomSceneEmitter.defaultOmniFaceTexId(pf), sb);
                }
            }
        }
        if (paintHashes != null) {
            for (String h : paintHashes) {
                CustomClientAssetCache.DecodedRgba rgba = CustomClientAssetCache.rgbaForHash(h);
                if (rgba != null) {
                    sb.addDynamicTexture(CustomClientAssetCache.toTextureSpec("paint:" + h, rgba));
                }
            }
        }

        if (staticSubmitted && totalSig == lastStaticSubmissionSig && sb.proceduralMeshes().isEmpty()) {
            return;
        }
        lastStaticSubmissionSig = totalSig;
        staticSubmitted = true;
        HexieCore.renderer().submit(sb.build());
    }

    /** Per-render-frame smooth Sable plot pose update (only submits PoseBatch when a plot actually moved). */
    void onRenderFrame(ClientLevel level, long frameId, float partialTick) {
        if (activePlots.isEmpty() || !SableCompatHooks.hasClientPlotProvider()) return;
        framePlotsScratch.clear();
        SableCompatHooks.collectActiveClientPlots(level, partialTick, framePlotsScratch);
        if (framePlotsScratch.isEmpty()) return;

        // Publish zero-allocation PoseBatch ONLY when at least one plot moved (avoids 240 FPS batch overlay on parked plots)
        boolean anyPoseChanged = false;
        plotPoseBatch.reset(frameId, level.getGameTime());
        for (int i = 0, n = framePlotsScratch.size(); i < n; i++) {
            ClientPlotSnapshot snap = framePlotsScratch.get(i);
            ActivePlot plot = activePlots.get(snap.stableId());
            if (plot == null) continue;
            RenderPose pose = snap.worldPoseAtOrigin();
            if (snap.originX() != plot.originX || snap.originY() != plot.originY || snap.originZ() != plot.originZ) {
                Vec sc = pose.scale();
                Vec localDelta = new Vec(
                        (plot.originX - snap.originX()) * sc.x(),
                        (plot.originY - snap.originY()) * sc.y(),
                        (plot.originZ - snap.originZ()) * sc.z());
                Vec worldDelta = pose.rotation().rotate(localDelta);
                pose = RenderPose.scaled(pose.translation().add(worldDelta), pose.rotation(), sc);
            }
            if (!pose.equals(plot.lastPose)) {
                anyPoseChanged = true;
            }
            plot.lastPose = pose;
            plotPoseBatch.addPose(plot.parentGroupId, ActionGroupFrame.ROOT_PARENT, pose);
        }
        if (anyPoseChanged && plotPoseBatch.count() > 0) {
            SceneTxnQueue.submitPoseBatch(plotPoseBatch);
        }
    }

    private static long appendReparented(ActivePlot plot, RenderSubmission src,
                                         RenderSubmission.Builder dst, long sig) {
        final double ox = plot.originX;
        final double oy = plot.originY;
        final double oz = plot.originZ;
        final long salt = plot.childSalt;

        for (ProceduralMeshSpec pm : src.proceduralMeshes()) {
            dst.addProceduralMesh(pm);
        }
        for (DynamicTextureSpec tex : src.dynamicTextures()) {
            dst.addDynamicTexture(tex);
        }
        for (ActionGroupFrame g : src.groups()) {
            long newGid = remapGroupId(g.groupId(), salt);
            boolean wasRoot = g.isRoot();
            long newParent = wasRoot ? plot.parentGroupId : remapGroupId(g.parentGroupId(), salt);
            RenderPose shiftedCurr = wasRoot ? shiftPose(g.currentPose(), -ox, -oy, -oz) : g.currentPose();
            Optional<RenderPose> shiftedPrev = wasRoot && g.previousMotionPose().isPresent()
                    ? Optional.of(shiftPose(g.previousMotionPose().get(), -ox, -oy, -oz))
                    : g.previousMotionPose();
            ActionGroupFrame.GroupKind kind = g.kind() == ActionGroupFrame.GroupKind.STATIC_WORLD
                    ? ActionGroupFrame.GroupKind.CARRIAGE_BODY : g.kind();
            dst.addGroup(new ActionGroupFrame(
                    newGid, newParent, kind, g.structureRevision(),
                    shiftedCurr, shiftedPrev, g.parts(), g.groupParams()));
            sig = sig * 31L + (newGid ^ g.structureRevision());
        }
        for (DeformedMeshSubmission dm : src.deformedMeshes()) {
            dst.addDeformedMesh(new DeformedMeshSubmission(
                    remapGroupId(dm.groupId(), salt), dm.instanceId(), dm.poseRevision(), dm.vertices(), dm.normals()));
        }
        for (OpeningCutoutSubmission op : src.openings()) {
            dst.addOpening(new OpeningCutoutSubmission(
                    remapGroupId(op.ownerGroupId(), salt), op.openingId(), op.kind(),
                    op.placement(), op.inwardNormal(), op.maskOrImageId(), op.parameters()));
        }
        for (LightSubmission ls : src.lights()) {
            boolean rootAttach = ls.attachmentId() == ActionGroupFrame.ROOT_PARENT;
            long newOwner = ls.ownerGroupId() == ActionGroupFrame.ROOT_PARENT
                    ? plot.parentGroupId : remapGroupId(ls.ownerGroupId(), salt);
            long newAttach = rootAttach ? plot.parentGroupId : remapGroupId(ls.attachmentId(), salt);
            Vec pos = rootAttach
                    ? new Vec(ls.localPosition().x() - ox, ls.localPosition().y() - oy, ls.localPosition().z() - oz)
                    : ls.localPosition();
            dst.addLight(new LightSubmission(
                    remapGroupId(ls.lightId(), salt), newOwner, newAttach,
                    pos, ls.linearRgb(), ls.intensity(), ls.radius(),
                    ls.enabled(), ls.kind(), ls.innerConeRad(), ls.outerConeRad(), ls.ceilingDown()));
        }
        for (VectorTextSurface vs : src.vectorTextSurfaces()) {
            boolean rootParent = vs.ownerGroupId() == ActionGroupFrame.ROOT_PARENT;
            long newParent = rootParent ? plot.parentGroupId : remapGroupId(vs.ownerGroupId(), salt);
            RenderPose placement = rootParent ? shiftPose(vs.localPose(), -ox, -oy, -oz) : vs.localPose();
            dst.addVectorTextSurface(new VectorTextSurface(
                    "sp" + plot.seq + ":" + vs.surfaceId(), newParent, vs.revision(), placement,
                    vs.physicalWidthMeters(), vs.physicalHeightMeters(),
                    vs.canvasWidthPx(), vs.canvasHeightPx(),
                    vs.backgroundArgb(), vs.emissive(),
                    vs.rects(), vs.lines(), vs.textRuns(), vs.images(), vs.quads(),
                    vs.doubleSided(), vs.opaque(), vs.verticalDepthProfile(), vs.dynamicSurface()));
        }
        return sig;
    }

    private static long remapGroupId(long original, long salt) {
        long mixed = original ^ salt;
        return mixed == ActionGroupFrame.ROOT_PARENT ? 1L : mixed;
    }

    private static RenderPose shiftPose(RenderPose pose, double dx, double dy, double dz) {
        Vec t = pose.translation();
        return new RenderPose(
                new Vec(t.x() + dx, t.y() + dy, t.z() + dz),
                pose.rotation(),
                pose.scale(),
                pose.mirrorX(), pose.mirrorY(), pose.mirrorZ(),
                pose.affineMatrix());
    }

    private static void addDefaultTex(Map<String, DynamicTextureSpec> defaults, String texId,
                                      RenderSubmission.Builder sb) {
        DynamicTextureSpec spec = defaults.get(texId);
        if (spec != null) {
            sb.addDynamicTexture(spec);
        }
    }
}
