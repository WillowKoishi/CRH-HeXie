package willow.train.hexie.mc.neoforge1211.host;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import willow.train.hexie.HexieCore;
import willow.train.hexie.animation.emitter.WorldVisualEmitter;
import willow.train.hexie.animation.emitter.WorldVisualEmitter.WorldCell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.asset.CustomClientAssetManager.AssetChanges;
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
    private long nextPlotSeq;
    private final Long2ObjectLinkedOpenHashMap<ActivePlot> activePlots = new Long2ObjectLinkedOpenHashMap<>();
    private final List<ClientPlotSnapshot> tickPlotsScratch = new ArrayList<>(8);
    private final List<ClientPlotSnapshot> framePlotsScratch = new ArrayList<>(8);
    private volatile Set<BlockPos> managedShellPositions = Set.of();
    private final Set<String> missingPaints = new HashSet<>();
    private final PoseBatch plotPoseBatch = new PoseBatch(0L, SOURCE_SABLE_PLOTS, 0L, 16);

    private boolean staticSubmitted = false;
    private boolean animSubmitted = false;
    private long animFrameSeq = 0L;

    private static final class ActivePlot {
        final long seq;
        final long parentGroupId;
        final long shellGroupId;
        final long fpGroupId;
        final long childSalt;
        WorldVisualEmitter emitter;
        final Set<String> missingAssets = new HashSet<>();
        ClientPlotSnapshot snapshot;
        RenderPose submittedPose = RenderPose.IDENTITY;
        long seenTick;
        long nextScanTick;
        List<BlockPos> managedShells = List.of();
        long revision;
        ActionGroupFrame shells;
        ActionGroupFrame paint;
        List<WorldCell> cells = List.of();
        List<NeoForgeWorldRenderBridge.WorldFpCell> fpCells = List.of();
        Map<BlockPos, BlockState> shellOwners = Map.of();
        RenderSubmission cachedStaticSub;
        RenderSubmission cachedAnimSub;

        ActivePlot(long seq) {
            this.seq = seq;
            this.parentGroupId = GROUP_SABLE_PLOT_ROOT_PREFIX | (seq & 0x3FFF_FFFFL);
            this.shellGroupId = GROUP_SABLE_PLOT_SHELL_PREFIX | (seq & 0x3FFF_FFFFL);
            this.fpGroupId = GROUP_SABLE_PLOT_FP_PREFIX | (seq & 0x3FFF_FFFFL);
            this.childSalt = (seq * 0x9E3779B97F4A7C15L) ^ 0x5341424C_45504C54L;
        }

        boolean hasContent() {
            return !cells.isEmpty() || !fpCells.isEmpty() || !shellOwners.isEmpty();
        }

        void retire() {
            if (emitter != null) emitter.clear();
            emitter = null;
            cachedStaticSub = cachedAnimSub = null;
            shells = paint = null;
            managedShells = List.of();
            missingAssets.clear();
        }

        boolean update(NeoForgeWorldRenderBridge owner, ClientLevel level, ClientPlotSnapshot next,
                       NeoForgeModelMeshCompiler compiler, long tick, long gameTime,
                       AssetChanges changes, LongSet dirtyChunks) {
            seenTick = tick;
            boolean shifted = snapshot == null || snapshot.originX() != next.originX()
                    || snapshot.originY() != next.originY() || snapshot.originZ() != next.originZ();
            boolean changed = shifted;
            if (shifted || !sameBounds(snapshot, next) || tick >= nextScanTick || touches(next, dirtyChunks)) {
                // Spread the periodic rescan across ticks. Dirty sections are always immediate.
                if (nextScanTick == 0) nextScanTick = tick + 1 + seq % 20;
                else if (tick >= nextScanTick) nextScanTick = tick + 20;
                changed |= scanPlotChunks(level, next, this, compiler);
            }
            snapshot = next;
            if (!hasContent()) {
                if (emitter == null) return false;
                retire();
                return true;
            }
            if (emitter == null) {
                emitter = owner.createSubEmitter("sable_plot_static_" + seq, "sable_plot_anim_" + seq, missingAssets);
            }
            if (shifted) shells = null;
            if (changes != null && changes.affects(missingAssets)) {
                if (changes.full()) missingAssets.clear();
                else missingAssets.removeAll(changes.hashes());
                cachedStaticSub = null;
            }
            if (cachedStaticSub == null) {
                cachedStaticSub = emitter.emitStaticWorldTick(gameTime, cells, List.of(), List.of(), List.of(), null);
                return true;
            }
            emitter.tickAnimatedWorldBlocks(gameTime);
            return changed;
        }

        private static boolean sameBounds(ClientPlotSnapshot a, ClientPlotSnapshot b) {
            return a.minX() == b.minX() && a.maxX() == b.maxX() && a.minY() == b.minY()
                    && a.maxY() == b.maxY() && a.minZ() == b.minZ() && a.maxZ() == b.maxZ();
        }

        private static boolean touches(ClientPlotSnapshot bounds, LongSet dirty) {
            if (dirty.isEmpty()) return false;
            long area = (long) (bounds.maxChunkX() - bounds.minChunkX() + 1)
                    * (bounds.maxChunkZ() - bounds.minChunkZ() + 1);
            if (area <= dirty.size()) {
                for (int x = bounds.minChunkX(); x <= bounds.maxChunkX(); x++) {
                    for (int z = bounds.minChunkZ(); z <= bounds.maxChunkZ(); z++) {
                        if (dirty.contains(ChunkPos.asLong(x, z))) return true;
                    }
                }
                return false;
            }
            var keys = dirty.iterator();
            while (keys.hasNext()) {
                long key = keys.nextLong();
                int x = ChunkPos.getX(key), z = ChunkPos.getZ(key);
                if (x >= bounds.minChunkX() && x <= bounds.maxChunkX()
                        && z >= bounds.minChunkZ() && z <= bounds.maxChunkZ()) return true;
            }
            return false;
        }

        ActionGroupFrame parts(long id, List<ModelPartRef> parts, ActionGroupFrame previous) {
            if (parts.isEmpty()) return null;
            if (previous != null && previous.parts().equals(parts)) return previous;
            return new ActionGroupFrame(id, parentGroupId, ActionGroupFrame.GroupKind.CARRIAGE_BODY,
                    ++revision, RenderPose.IDENTITY, Optional.empty(), List.copyOf(parts), InstanceParams.DEFAULT);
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
            p.nextScanTick = 0;
            if (p.emitter == null) continue;
            p.shells = null;
            p.paint = null;
            p.cachedStaticSub = null;
            p.cachedAnimSub = null;
            p.missingAssets.clear();
            p.emitter.onResourceReload();
        }
    }

    void clearState() {
        for (ActivePlot p : activePlots.values()) p.retire();
        activePlots.clear();
        tickPlotsScratch.clear();
        framePlotsScratch.clear();
        missingPaints.clear();
        managedShellPositions = Set.of();
        SceneTxnQueue.clearSource(SOURCE_SABLE_PLOTS);
        if (staticSubmitted) {
            staticSubmitted = false;
            HexieCore.renderer().submit(RenderSubmission.builder(SOURCE_SABLE_PLOTS, 0L, 1.0f).build());
        }
        if (animSubmitted) {
            animSubmitted = false;
            HexieCore.renderer().submit(RenderSubmission.builder(SOURCE_SABLE_PLOTS_ANIM, 0L, 1.0f).build());
        }
    }

    void onClientTick(ClientLevel level, HexieV3NeoForgeRenderConsumer renderConsumer,
                      long tickCounter, long worldGameTime,
                      AssetChanges changes, LongSet dirtyChunkKeys) {
        tickPlotsScratch.clear();
        SableCompatHooks.collectActiveClientPlots(level, 1.0f, tickPlotsScratch);
        if (tickPlotsScratch.isEmpty()) {
            if (!activePlots.isEmpty()) clearState();
            return;
        }
        NeoForgeModelMeshCompiler compiler = renderConsumer == null ? null : renderConsumer.compiler();
        if (compiler == null) return;

        boolean changed = changes != null && changes.affects(missingPaints);
        for (var snap : tickPlotsScratch) {
            ActivePlot plot = activePlots.get(snap.stableId());
            if (plot == null) {
                plot = new ActivePlot(++nextPlotSeq);
                activePlots.put(snap.stableId(), plot);
            } else if (plot.seenTick == tickCounter) continue;
            changed |= plot.update(owner, level, snap, compiler, tickCounter, worldGameTime, changes, dirtyChunkKeys);
        }
        var it = activePlots.values().iterator();
        while (it.hasNext()) {
            var plot = it.next();
            if (plot.seenTick == tickCounter) continue;
            changed |= plot.hasContent();
            plot.retire();
            it.remove();
        }
        if (changed) emitAllStaticPlots(worldGameTime, renderConsumer, compiler);
        emitAnimations(changed);
    }

    private void emitAnimations(boolean parentsChanged) {
        // All plots share a source. Remove departed parents even when the remaining animations are idle.
        boolean dirty = parentsChanged && animSubmitted;
        animFrameSeq++;
        for (var plot : activePlots.values()) {
            if (plot.emitter == null) continue;
            var next = plot.emitter.emitAnimatedWorldTick(animFrameSeq, null);
            if (next.isEmpty()) continue;
            plot.cachedAnimSub = next.get();
            dirty = true;
        }
        if (!dirty) return;
        var builder = RenderSubmission.builder(SOURCE_SABLE_PLOTS_ANIM, animFrameSeq, 1.0f);
        for (var plot : activePlots.values()) {
            if (plot.cachedAnimSub != null) appendReparented(plot, plot.cachedAnimSub, builder);
        }
        var animation = builder.build();
        animSubmitted = !animation.groups().isEmpty() || !animation.lights().isEmpty()
                || !animation.openings().isEmpty() || !animation.vectorTextSurfaces().isEmpty()
                || !animation.deformedMeshes().isEmpty();
        HexieCore.renderer().submit(animation);
    }

    private static boolean scanPlotChunks(ClientLevel level, ClientPlotSnapshot snap, ActivePlot plot,
                                       NeoForgeModelMeshCompiler compiler) {
        List<WorldCell> nextCells = new ArrayList<>();
        List<NeoForgeWorldRenderBridge.WorldFpCell> nextFp = new ArrayList<>();
        Map<BlockPos, BlockState> nextShells = new LinkedHashMap<>();

        for (int cx = snap.minChunkX(); cx <= snap.maxChunkX(); cx++) {
            for (int cz = snap.minChunkZ(); cz <= snap.maxChunkZ(); cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                for (var be : chunk.getBlockEntities().values()) {
                    BlockPos pos = be.getBlockPos();
                    if (be.isRemoved() || !snap.contains(pos)) continue;
                    BlockState state = be.getBlockState();
                    if (!NeoForgeWorldRenderBridge.isHeXieBlock(state)) continue;
                    var fp = NeoForgeWorldRenderBridge.paintCell(pos, state, be);
                    if (fp != null) {
                        nextFp.add(fp);
                    } else {
                        WorldCell cell = NeoForgeWorldRenderBridge.worldCell(level, pos, state, be);
                        if (cell != null) nextCells.add(cell);
                    }
                }
                collectShells(snap, chunk.getPos(), chunk.getMinSection(), chunk.getSections(),
                        compiler::isShellOwnerState, nextShells);
            }
        }

        // Shell owners and paint have their own builders. Neither invalidates the
        // block-entity animation state or the static geometry of unchanged cells.
        boolean shellsChanged = !nextShells.equals(plot.shellOwners);
        if (shellsChanged) {
            plot.shellOwners = nextShells;
            plot.shells = null;
        }
        boolean paintChanged = !nextFp.equals(plot.fpCells);
        if (paintChanged) plot.fpCells = nextFp;
        if (!nextCells.equals(plot.cells)) {
            plot.cells = nextCells;
            plot.cachedStaticSub = null;
            // An idle animation can return Optional.empty() after a static edit.
            // Its transforms stay live until the animation pass replaces them.
        }
        return shellsChanged || paintChanged;
    }

    /** Clip the scan before checking palettes. Multiple plots can share a storage chunk. */
    static void collectShells(ClientPlotSnapshot bounds, ChunkPos chunk, int minSection,
                              LevelChunkSection[] sections, Predicate<BlockState> isOwner,
                              Map<BlockPos, BlockState> shells) {
        int x0 = Math.max(bounds.minX(), chunk.getMinBlockX());
        int x1 = Math.min(bounds.maxX(), chunk.getMaxBlockX());
        int z0 = Math.max(bounds.minZ(), chunk.getMinBlockZ());
        int z1 = Math.min(bounds.maxZ(), chunk.getMaxBlockZ());
        if (x0 > x1 || z0 > z1) return;
        int first = Math.max(0, (bounds.minY() >> 4) - minSection);
        int last = Math.min(sections.length - 1, (bounds.maxY() >> 4) - minSection);
        for (int i = first; i <= last; i++) {
            var section = sections[i];
            if (section == null || section.hasOnlyAir() || !section.maybeHas(isOwner)) continue;
            int baseY = (minSection + i) << 4;
            int y0 = Math.max(bounds.minY(), baseY);
            int y1 = Math.min(bounds.maxY(), baseY + 15);
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    for (int x = x0; x <= x1; x++) {
                        BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                        if (isOwner.test(state)) shells.put(new BlockPos(x, y, z), state);
                    }
                }
            }
        }
    }

    private void emitAllStaticPlots(long worldGameTime, HexieV3NeoForgeRenderConsumer renderConsumer,
                                    NeoForgeModelMeshCompiler compiler) {
        RenderSubmission.Builder sb = RenderSubmission.builder(SOURCE_SABLE_PLOTS, worldGameTime, 1.0f);
        boolean hasPaint = false, needRoof = false, needOmni = false;
        missingPaints.clear();
        Map<String, Boolean> paintReady = new LinkedHashMap<>();
        var paintBatch = owner.paintModels.new Batch(
                hash -> paintReady.computeIfAbsent(hash, h -> {
                    boolean ready = CustomClientAssetCache.paintTexture(h) != null;
                    if (!ready) missingPaints.add(h);
                    return ready;
                }),
                id -> compiler.tryRestoreProceduralFromCache(id, 1L), sb::addProceduralMesh);
        Set<BlockPos> managed = new HashSet<>();
        for (var plot : activePlots.values()) {
            if (!plot.hasContent()) continue;
            var snap = plot.snapshot;
            plot.submittedPose = snap.worldPoseAtOrigin();
            sb.addGroup(new ActionGroupFrame(
                    plot.parentGroupId, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.CARRIAGE_BODY,
                    1L, plot.submittedPose, Optional.empty(), List.of(), InstanceParams.DEFAULT));
            emitShells(plot, renderConsumer, managed, sb);
            if (!plot.fpCells.isEmpty()) {
                hasPaint = true;
                var parts = new ArrayList<ModelPartRef>(plot.fpCells.size());
                for (var cell : plot.fpCells) {
                    needRoof |= cell.modelKey().roof() != null;
                    needOmni |= cell.modelKey().omni() != null;
                    var model = paintBatch.resolve(cell.modelKey());
                    parts.add(cell.place(model, snap.originX(), snap.originY(), snap.originZ()));
                }
                plot.paint = plot.parts(plot.fpGroupId, parts, plot.paint);
                sb.addGroup(plot.paint);
            } else {
                plot.paint = null;
            }
            appendReparented(plot, plot.cachedStaticSub, sb);
        }

        if (hasPaint) {
            CustomSceneEmitter.forEachPaintDefault(CustomClientAssetCache.cachedBuiltinDefaultTextureSpecs(),
                    needRoof, needOmni, (id, spec) -> sb.addDynamicTexture(spec));
        }
        for (String h : paintReady.keySet()) {
            DynamicTextureSpec spec = CustomClientAssetCache.paintTexture(h);
            if (spec != null) sb.addDynamicTexture(spec);
        }

        // Publish the complete set at once so chunk workers never see a half-rebuilt plot.
        managedShellPositions = Set.copyOf(managed);
        SceneTxnQueue.clearSource(SOURCE_SABLE_PLOTS);
        staticSubmitted = !sb.groups().isEmpty();
        HexieCore.renderer().submit(sb.build());
    }

    private static void emitShells(ActivePlot plot, HexieV3NeoForgeRenderConsumer consumer,
                                   Set<BlockPos> managed, RenderSubmission.Builder output) {
        if (plot.shells != null) {
            managed.addAll(plot.managedShells);
            output.addGroup(plot.shells);
            return;
        }
        if (plot.shellOwners.isEmpty()) {
            plot.managedShells = List.of();
            return;
        }
        var snap = plot.snapshot;
        var parts = new ArrayList<ModelPartRef>(plot.shellOwners.size());
        var owners = new ArrayList<BlockPos>(plot.shellOwners.size());
        for (var owner : plot.shellOwners.entrySet()) {
            String id = consumer.registerBlockStateGeometry(owner.getValue());
            if (id.isEmpty()) continue;
            BlockPos root = owner.getKey();
            owners.add(root);
            var local = RenderPose.translated(root.getX() - snap.originX(),
                    root.getY() - snap.originY(), root.getZ() - snap.originZ());
            parts.add(ModelPartRef.of(id, "atlas:blocks", local));
        }
        plot.managedShells = owners;
        managed.addAll(owners);
        plot.shells = plot.parts(plot.shellGroupId, parts, null);
        if (plot.shells != null) output.addGroup(plot.shells);
    }

    /** Compare the interpolated pose with the actual submitted root, never with a later tick sample. */
    void onRenderFrame(ClientLevel level, long frameId, float partialTick) {
        if (!staticSubmitted) return;
        framePlotsScratch.clear();
        SableCompatHooks.collectActiveClientPlots(level, partialTick, framePlotsScratch);
        plotPoseBatch.reset(frameId, level.getGameTime());
        for (int i = 0; i < framePlotsScratch.size(); i++) {
            ClientPlotSnapshot snap = framePlotsScratch.get(i);
            ActivePlot plot = activePlots.get(snap.stableId());
            if (plot == null || !plot.hasContent()) continue;
            var base = plot.snapshot;
            RenderPose pose = snap.worldPoseAtOrigin();
            if (base.originX() != snap.originX() || base.originY() != snap.originY() || base.originZ() != snap.originZ()) {
                pose = pose.compose(RenderPose.translated(base.originX() - snap.originX(),
                        base.originY() - snap.originY(), base.originZ() - snap.originZ()));
            }
            if (!pose.equals(plot.submittedPose)) {
                plotPoseBatch.addPose(plot.parentGroupId, ActionGroupFrame.ROOT_PARENT, pose);
            }
        }
        if (plotPoseBatch.count() > 0) SceneTxnQueue.submitPoseBatch(plotPoseBatch);
        else SceneTxnQueue.clearSource(SOURCE_SABLE_PLOTS);
    }

    private static void appendReparented(ActivePlot plot, RenderSubmission src, RenderSubmission.Builder dst) {
        final double ox = plot.snapshot.originX();
        final double oy = plot.snapshot.originY();
        final double oz = plot.snapshot.originZ();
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
    }

    private static long remapGroupId(long original, long salt) {
        long mixed = original ^ salt;
        return mixed == ActionGroupFrame.ROOT_PARENT ? 1L : mixed;
    }

    private static RenderPose shiftPose(RenderPose pose, double dx, double dy, double dz) {
        return RenderPose.translated(dx, dy, dz).compose(pose);
    }
}
