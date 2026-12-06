package willow.train.hexie.render.rendererbridge;

import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.StructureRevision.Cell;
import dev.hexie.renderer.StructureRevision.ModelRef;
import dev.hexie.renderer.StructureRevision.SurfaceHostId;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.parse.CompiledMesh;
import dev.hexie.renderer.parse.CoplanarLayerCutter;
import dev.hexie.renderer.parse.DecalProjector;
import dev.hexie.renderer.parse.ParametricWindowSpec;
import dev.hexie.renderer.parse.PlaneFrame;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.compat.SnapshotCarriageView;
import willow.train.hexie.bridge.sticker.ContraptionStickerHost;
import willow.train.hexie.bridge.world.BlockEntityViews.CustomRenderedDoorEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.LacqueredBoardEntityView;
import willow.train.hexie.core.freeplace.FreePlaceBlockType;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.sticker.StickerEntry;
import willow.train.hexie.core.sticker.StickerMode;
import willow.train.hexie.core.sticker.StickerPlaneMath;
import willow.train.hexie.mc.client.renderbridge.RenderBridge;

/**
 * Unified HeXieRenderer group hierarchy for assembled Create trains & contraptions:
 * - ONE rigid carriage root group ({@code carriageGroupId}) with an intra-group fixed geometry cache merging
 *   ALL rigid parts of the carriage (StaticShells + window cuts + cut blocks + projected decals + destination boards
 *   + free-placed models) into a single CompiledMesh & single GroupPose per carriage!
 * - Animated carriage doors (CRH1, CRH2 sliding/cab, legacy custom doors) mount as true hierarchical child groups
 *   ({@code attachParentId = carriageGroupId}) sharing globally cached door-part meshes and updating ONLY their
 *   child local Pose when animating (zero VBO rebuilds, zero Flywheel/BER dual pipeline!).
 */
final class CreateContraptionGroups {
    private static final long CONTRAPTION_CARRIAGE_PREFIX = 0x48585400_00000000L; // "HXT\0" (rigid root group)
    private static final long CONTRAPTION_DOOR_PREFIX     = 0x48585900_00000000L; // "HXY\0" (hierarchical door child groups)

    private static final AtomicLong NEXT_CARRIAGE_ID = new AtomicLong(CONTRAPTION_CARRIAGE_PREFIX + 1L);
    private static final AtomicLong NEXT_DOOR_ID     = new AtomicLong(CONTRAPTION_DOOR_PREFIX + 1L);

    private static final Map<BlockState, double[]> SHELL_LOCAL_BOUNDS = new ConcurrentHashMap<>();

    private record CutMaskCache(long stickerRev, int blockCount, Set<BlockPos> cutNonShellBlocks) {}
    private static final Map<Contraption, CutMaskCache> CUT_MASK_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final class ContraptionDoorChild {
        final BlockPos pos;
        BlockState lastState;
        boolean lastFramed;
        boolean lastReversed;
        float lastProgress = Float.NaN;
        final List<Long> groupIds = new ArrayList<>(2);
        final List<String> geomIds = new ArrayList<>(2);
        final List<StructureRevision> revisions = new ArrayList<>(2);
        final List<Pose> localPoses = new ArrayList<>(2);
        long registeredClearGen = Long.MIN_VALUE;
        boolean emittedOnce;
        CustomRenderedDoorEntityView cachedDoor;
        int cachedClientStructVer = Integer.MIN_VALUE;
        GroupPose[] cachedPoses;

        ContraptionDoorChild(BlockPos pos) {
            this.pos = pos;
        }
    }

    private static final class SharedRigidEntry {
        final CompiledMesh mesh;
        int refCount;

        SharedRigidEntry(CompiledMesh mesh) {
            this.mesh = mesh;
        }
    }

    private static final Map<String, SharedRigidEntry> SHARED_RIGID_MESHES = new HashMap<>();

    private static final class ContraptionEntry {
        long carriageGroupId;
        long registeredClearGen = Long.MIN_VALUE;
        boolean emittedOnce;
        int missingFrames;
        Pose lastLivePose;
        long lastLivePoseTick = Long.MIN_VALUE;
        float lastLivePosePartial = Float.NaN;
        GroupPose cachedRootGroupPose;
        String carriageGeomId;
        CompiledMesh carriageMesh;
        StructureRevision carriageRevision;

        // Cached sub-components so board/freeplace edits re-merge without re-running shell/cut CSG!
        // Uncut high-poly StaticShell panels stay as shared ModelRefs (zero CPU triangle cloning across carriages!).
        List<ModelRef> sharedShellRefs = List.of();
        List<CompiledMesh> baseRigidMeshes = List.of();
        CompiledMesh boardMesh = CompiledMesh.EMPTY;
        CompiledMesh fpMesh = CompiledMesh.EMPTY;
        CompiledMesh paintMesh = CompiledMesh.EMPTY;
        CompiledMesh wbStaticMesh = CompiledMesh.EMPTY;

        List<BlockPos> boardPositions = List.of();
        Set<BlockPos> boardPosSet = Set.of();
        List<BlockPos> fpPositions = List.of();
        Set<BlockPos> fpPosSet = Set.of();
        List<BlockPos> paintPositions = List.of();
        Set<BlockPos> paintPosSet = Set.of();
        List<BlockPos> wbPositions = List.of();
        Set<BlockPos> headBolsterPosSet = Set.of();
        Object cachedRenderLevel;
        final Map<BlockPos, ContraptionDoorChild> doorChildren = new LinkedHashMap<>();
        final List<WorkbenchDoorChild> wbDoorChildren = new ArrayList<>();
        boolean doorsScanned;

        long boardSig = Long.MIN_VALUE;
        long fpSig = Long.MIN_VALUE;
        long paintSig = Long.MIN_VALUE;
        long wbSig = Long.MIN_VALUE;
        long wbAssetRev = Long.MIN_VALUE;
        long lastDynamicCheckTick = Long.MIN_VALUE;
        long contentSig = Long.MIN_VALUE;
        boolean decalsReady = true;
    }

    private static final class WorkbenchDoorChild {
        final BlockPos localPos;
        final willow.train.hexie.core.modelworkbench.WorkbenchNode rootNode;
        final long groupId;
        final String geomId;
        CompiledMesh mesh;
        StructureRevision revision;
        long registeredClearGen = Long.MIN_VALUE;
        Pose lastPose;
        GroupPose cachedPose;

        WorkbenchDoorChild(BlockPos localPos, willow.train.hexie.core.modelworkbench.WorkbenchNode rootNode, long groupId) {
            this.localPos = localPos.immutable();
            this.rootNode = rootNode;
            this.groupId = groupId;
            this.geomId = "hexie:wb_cdoor_" + Long.toUnsignedString(groupId, 16);
        }
    }

    private static final Map<Contraption, ContraptionEntry> ACTIVE = new IdentityHashMap<>();
    private static final Map<Object, ContraptionEntry> ACTIVE_BY_RENDER_LEVEL = new IdentityHashMap<>();

    private CreateContraptionGroups() {}

    /**
     * Filter callback for ClientContraption.getRenderedBlocks() and CreateContraptionCasters:
     * returns true for every contraption block rendered directly by HexieRenderEngine.
     */
    static boolean shouldHideFromContraptionMesh(Object contraptionObj, BlockPos localPos, BlockState state) {
        if (state == null || state.isAir()) return false;
        if (HexieRendererAdapter.isShellBlock(state.getBlock())
                && HexieRendererAdapter.shellModelKey(state) != null) {
            return true;
        }
        if (!(contraptionObj instanceof Contraption contraption)) return false;
        return isWindowCutNonShellBlock(contraption, localPos);
    }

    private static boolean isWindowCutNonShellBlock(Contraption contraption, BlockPos localPos) {
        if (!(contraption instanceof ContraptionStickerHost host)) return false;
        List<StickerEntry> stickers = host.hexie$stickers();
        if (stickers.isEmpty()) return false;
        long rev = host.hexie$stickerRevision();
        int blockCount = contraption.getBlocks().size();
        CutMaskCache cached = CUT_MASK_CACHE.get(contraption);
        if (cached == null || cached.stickerRev != rev || cached.blockCount != blockCount) {
            Set<BlockPos> cutSet = computeCutNonShellBlocks(contraption.getBlocks(), stickers);
            cached = new CutMaskCache(rev, blockCount, cutSet);
            CUT_MASK_CACHE.put(contraption, cached);
        }
        return !cached.cutNonShellBlocks.isEmpty() && cached.cutNonShellBlocks.contains(localPos);
    }

    private static Set<BlockPos> computeCutNonShellBlocks(Map<BlockPos, StructureBlockInfo> blocks,
                                                          List<StickerEntry> stickers) {
        if (blocks == null || blocks.isEmpty() || stickers.isEmpty()) return Set.of();
        var shellBounds = collectShellOwnerBounds(blocks);
        Set<BlockPos> cut = null;
        for (StickerEntry e : stickers) {
            if (e.mode() != StickerMode.WINDOW) continue;
            for (BlockPos raw : e.affectedPositions()) {
                BlockPos target = resolveNonShellCutTarget(blocks, raw, shellBounds);
                if (target != null) {
                    if (cut == null) cut = new HashSet<>();
                    cut.add(target);
                }
            }
        }
        return cut == null ? Set.of() : Set.copyOf(cut);
    }

    private record ShellOwnerBounds(BlockPos pos, String modelKey, double[] aabb) {
        boolean coversCell(BlockPos cell) {
            double cx0 = cell.getX() - 0.15, cy0 = cell.getY() - 0.15, cz0 = cell.getZ() - 0.15;
            double cx1 = cell.getX() + 1.15, cy1 = cell.getY() + 1.15, cz1 = cell.getZ() + 1.15;
            return pos.getX() + aabb[3] >= cx0 && pos.getX() + aabb[0] <= cx1
                    && pos.getY() + aabb[4] >= cy0 && pos.getY() + aabb[1] <= cy1
                    && pos.getZ() + aabb[5] >= cz0 && pos.getZ() + aabb[2] <= cz1;
        }
    }

    private static List<ShellOwnerBounds> collectShellOwnerBounds(Map<BlockPos, StructureBlockInfo> blocks) {
        List<ShellOwnerBounds> list = null;
        for (var info : blocks.values()) {
            BlockState state = info.state();
            if (state == null || state.isAir()) continue;
            String key = HexieRendererAdapter.shellModelKey(state);
            if (key == null) continue;
            double[] aabb = shellBoundsForState(state);
            if (aabb == null) continue;
            if (list == null) list = new ArrayList<>();
            list.add(new ShellOwnerBounds(info.pos().immutable(), key, aabb));
        }
        return list == null ? List.of() : list;
    }

    private static double[] shellBoundsForState(BlockState state) {
        return SHELL_LOCAL_BOUNDS.computeIfAbsent(state, st -> {
            CompiledMesh cm = HexieRendererAdapter.compiledShellModel(st);
            if (cm == null || cm.isEmpty()) return new double[]{0, 0, 0, 1, 1, 1};
            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            for (var t : cm.triangles()) {
                for (Vec p : new Vec[]{t.a().pos(), t.b().pos(), t.c().pos()}) {
                    if (p.x() < minX) minX = p.x();
                    if (p.y() < minY) minY = p.y();
                    if (p.z() < minZ) minZ = p.z();
                    if (p.x() > maxX) maxX = p.x();
                    if (p.y() > maxY) maxY = p.y();
                    if (p.z() > maxZ) maxZ = p.z();
                }
            }
            return new double[]{minX, minY, minZ, maxX, maxY, maxZ};
        });
    }

    private static BlockPos resolveNonShellCutTarget(Map<BlockPos, StructureBlockInfo> blocks,
                                                     BlockPos raw,
                                                     List<ShellOwnerBounds> shellBounds) {
        StructureBlockInfo info = blocks.get(raw);
        if (info == null || info.state() == null || info.state().isAir()) return null;
        BlockState state = info.state();
        if (HexieRendererAdapter.isShellBlock(state.getBlock())) return null;
        if (FreePaintGroups.isAnyFreePaintBlock(state)) return raw.immutable();
        if (state.getRenderShape() != RenderShape.INVISIBLE) return raw.immutable();
        for (var sb : shellBounds) {
            if (sb.coversCell(raw)) return null;
        }
        for (int dy = 1; dy <= 2; dy++) {
            BlockPos below = raw.below(dy);
            StructureBlockInfo bInfo = blocks.get(below);
            if (bInfo != null && bInfo.state() != null && !bInfo.state().isAir()
                    && bInfo.state().getRenderShape() != RenderShape.INVISIBLE
                    && !HexieRendererAdapter.isShellBlock(bInfo.state().getBlock())) {
                return below.immutable();
            }
        }
        return null;
    }

    static boolean isFreePaintManaged(HexieRenderEngine engine, BlockEntity be) {
        if (engine == null || be == null || ACTIVE.isEmpty() || engine.snapshot() == null) return false;
        long clearGen = engine.clearGeneration();
        BlockPos pos = be.getBlockPos();
        var level = be.getLevel();
        if (level != null) {
            ContraptionEntry fast = ACTIVE_BY_RENDER_LEVEL.get(level);
            if (fast != null) {
                return fast.emittedOnce && fast.registeredClearGen == clearGen && fast.paintPosSet.contains(pos);
            }
        }
        for (var e : ACTIVE.entrySet()) {
            ContraptionEntry entry = e.getValue();
            if (!entry.emittedOnce || entry.registeredClearGen != clearGen || entry.paintPosSet.isEmpty()) continue;
            if (!entry.paintPosSet.contains(pos)) continue;
            var client = e.getKey().getOrCreateClientContraptionLazy();
            if (client != null && (client.getBlockEntity(pos) == be || (level != null && client.getRenderLevel() == level))) {
                return true;
            }
        }
        return false;
    }

    static boolean isFreePlaceManaged(HexieRenderEngine engine, BlockEntity be) {
        if (engine == null || be == null || ACTIVE.isEmpty() || engine.snapshot() == null) return false;
        long clearGen = engine.clearGeneration();
        BlockPos pos = be.getBlockPos();
        var level = be.getLevel();
        if (level != null) {
            ContraptionEntry fast = ACTIVE_BY_RENDER_LEVEL.get(level);
            if (fast != null) {
                return fast.emittedOnce && fast.registeredClearGen == clearGen && fast.fpPosSet.contains(pos);
            }
        }
        for (var e : ACTIVE.entrySet()) {
            ContraptionEntry entry = e.getValue();
            if (!entry.emittedOnce || entry.registeredClearGen != clearGen || entry.fpPosSet.isEmpty()) continue;
            if (!entry.fpPosSet.contains(pos)) continue;
            var client = e.getKey().getOrCreateClientContraptionLazy();
            if (client != null && (client.getBlockEntity(pos) == be || (level != null && client.getRenderLevel() == level))) {
                return true;
            }
        }
        return false;
    }

    static boolean isBoardManaged(HexieRenderEngine engine, BlockEntity be) {
        if (engine == null || be == null || ACTIVE.isEmpty() || engine.snapshot() == null) return false;
        long clearGen = engine.clearGeneration();
        BlockPos pos = be.getBlockPos();
        var level = be.getLevel();
        if (level != null) {
            ContraptionEntry fast = ACTIVE_BY_RENDER_LEVEL.get(level);
            if (fast != null) {
                return fast.emittedOnce && fast.registeredClearGen == clearGen && fast.boardPosSet.contains(pos);
            }
        }
        for (var e : ACTIVE.entrySet()) {
            ContraptionEntry entry = e.getValue();
            if (!entry.emittedOnce || entry.registeredClearGen != clearGen || entry.boardPosSet.isEmpty()) continue;
            if (!entry.boardPosSet.contains(pos)) continue;
            var client = e.getKey().getOrCreateClientContraptionLazy();
            if (client != null && (client.getBlockEntity(pos) == be || (level != null && client.getRenderLevel() == level))) {
                return true;
            }
        }
        return false;
    }

    static boolean isDoorManaged(HexieRenderEngine engine, BlockEntity be) {
        if (engine == null || be == null || ACTIVE.isEmpty() || engine.snapshot() == null) return false;
        long clearGen = engine.clearGeneration();
        BlockPos pos = be.getBlockPos();
        var level = be.getLevel();
        if (level != null) {
            ContraptionEntry fast = ACTIVE_BY_RENDER_LEVEL.get(level);
            if (fast != null) {
                ContraptionDoorChild child = fast.doorChildren.get(pos);
                return child != null && child.emittedOnce && child.registeredClearGen == clearGen && !child.groupIds.isEmpty();
            }
        }
        for (var e : ACTIVE.entrySet()) {
            ContraptionEntry entry = e.getValue();
            ContraptionDoorChild child = entry.doorChildren.get(pos);
            if (child == null || !child.emittedOnce || child.registeredClearGen != clearGen || child.groupIds.isEmpty()) continue;
            var client = e.getKey().getOrCreateClientContraptionLazy();
            if (client != null && (client.getBlockEntity(pos) == be || (level != null && client.getRenderLevel() == level))) {
                return true;
            }
        }
        return false;
    }

    static boolean isHeadBolsterManaged(HexieRenderEngine engine, BlockEntity be) {
        if (engine == null || be == null || ACTIVE.isEmpty() || engine.snapshot() == null) return false;
        long clearGen = engine.clearGeneration();
        BlockPos pos = be.getBlockPos();
        var level = be.getLevel();
        if (level != null) {
            ContraptionEntry fast = ACTIVE_BY_RENDER_LEVEL.get(level);
            if (fast != null) {
                return fast.emittedOnce && fast.registeredClearGen == clearGen && fast.headBolsterPosSet.contains(pos);
            }
        }
        for (var e : ACTIVE.entrySet()) {
            ContraptionEntry entry = e.getValue();
            if (!entry.emittedOnce || entry.registeredClearGen != clearGen || entry.headBolsterPosSet.isEmpty()) continue;
            if (!entry.headBolsterPosSet.contains(pos)) continue;
            var client = e.getKey().getOrCreateClientContraptionLazy();
            if (client != null && (client.getBlockEntity(pos) == be || (level != null && client.getRenderLevel() == level))) {
                return true;
            }
        }
        return false;
    }

    static void collectHostFrame(ClientLevel level, HexieRenderEngine engine,
                                 float partialTick, List<GroupPose> poses, List<dev.hexie.renderer.ProceduralDeform> deforms) {
        if (level == null || engine == null) return;
        var seen = Collections.newSetFromMap(new IdentityHashMap<Contraption, Boolean>());
        var carriageGroupIds = new IdentityHashMap<com.simibubi.create.content.trains.entity.CarriageContraptionEntity, Long>();
        long nowTick = level.getGameTime();

        for (Entity entity : level.entitiesForRendering()) {
            if (!(entity instanceof AbstractContraptionEntity ace) || !ace.isAlive()) continue;
            Contraption contraption = ace.getContraption();
            if (contraption == null || contraption.getBlocks().isEmpty()) continue;

            var blocks = contraption.getBlocks();
            List<StickerEntry> stickers = (contraption instanceof ContraptionStickerHost host)
                    ? host.hexie$stickers() : List.of();
            long stickerRev = (contraption instanceof ContraptionStickerHost host)
                    ? host.hexie$stickerRevision() : 0L;

            ContraptionEntry entry = ACTIVE.get(contraption);
            long sig = computeContentSignature(contraption, stickerRev);
            boolean needsBuild = entry == null || entry.contentSig != sig || !entry.decalsReady;

            if (needsBuild) {
                var shells = collectShellOwnerBounds(blocks);
                var boardPosList = scanBoardPositions(blocks);
                var fpPosList = scanFreePlacePositions(blocks);
                var paintPosList = scanFreePaintPositions(blocks);
                var wbPosList = scanWorkbenchPositions(blocks);
                var doorPosList = scanDoorPositions(contraption, blocks);
                if (shells.isEmpty() && stickers.isEmpty() && boardPosList.isEmpty()
                        && fpPosList.isEmpty() && paintPosList.isEmpty() && wbPosList.isEmpty() && doorPosList.isEmpty()) {
                    if (entry != null) {
                        evictEntry(engine, entry);
                        ACTIVE.remove(contraption);
                    }
                    continue;
                }
                if (entry == null) {
                    entry = new ContraptionEntry();
                    ACTIVE.put(contraption, entry);
                }
                if (entry.carriageGroupId == 0L) {
                    entry.carriageGroupId = NEXT_CARRIAGE_ID.getAndIncrement();
                }
                entry.boardPositions = boardPosList;
                entry.boardPosSet = boardPosList.isEmpty() ? Set.of() : new HashSet<>(boardPosList);
                entry.fpPositions = fpPosList;
                entry.fpPosSet = fpPosList.isEmpty() ? Set.of() : new HashSet<>(fpPosList);
                entry.paintPositions = paintPosList;
                entry.paintPosSet = paintPosList.isEmpty() ? Set.of() : new HashSet<>(paintPosList);
                entry.wbPositions = wbPosList;
                syncDoorPosList(engine, entry, doorPosList);
                entry.doorsScanned = true;

                // FreePaint panels resolve BEFORE sticker window cuts & decal projection
                entry.paintMesh = computeFreePaintMesh(contraption, blocks, stickers, entry);
                entry.wbStaticMesh = rebuildWorkbenchMeshes(engine, contraption, blocks, entry);
                entry.baseRigidMeshes = buildBaseRigidMeshes(engine, contraption, blocks, shells, stickers, entry);
                entry.boardMesh = computeBoardMesh(engine, contraption, blocks, entry);
                entry.fpMesh = computeFreePlaceMesh(contraption, blocks, entry);
                publishUnifiedCarriageRigidGroup(engine, contraption, entry);

                entry.lastDynamicCheckTick = nowTick;
                entry.contentSig = sig;
            } else {
                if (!entry.doorsScanned) {
                    var doorPosList = scanDoorPositions(contraption, blocks);
                    syncDoorPosList(engine, entry, doorPosList);
                    entry.doorsScanned = true;
                }
                var wbClient = HexieBridges.Client.modelWorkbenchClient();
                long curWbRev = wbClient != null ? wbClient.assetCacheRevision() : 0L;
                boolean wbAssetChanged = !entry.wbPositions.isEmpty() && entry.wbAssetRev != curWbRev;
                if ((!entry.boardPositions.isEmpty() || !entry.fpPositions.isEmpty() || !entry.paintPositions.isEmpty() || wbAssetChanged)
                        && (wbAssetChanged || entry.lastDynamicCheckTick != nowTick || entry.boardSig == Long.MIN_VALUE
                        || entry.fpSig == Long.MIN_VALUE || entry.paintSig == Long.MIN_VALUE)) {
                    entry.lastDynamicCheckTick = nowTick;
                    boolean rigidDirty = false;
                    if (wbAssetChanged) {
                        entry.wbStaticMesh = rebuildWorkbenchMeshes(engine, contraption, blocks, entry);
                        rigidDirty = true;
                    }
                    if (!entry.boardPositions.isEmpty()) {
                        long prevSig = entry.boardSig;
                        CompiledMesh nextBoard = computeBoardMesh(engine, contraption, blocks, entry);
                        if (entry.boardSig != prevSig) {
                            entry.boardMesh = nextBoard;
                            rigidDirty = true;
                        }
                    }
                    if (!entry.fpPositions.isEmpty()) {
                        long prevSig = entry.fpSig;
                        CompiledMesh nextFp = computeFreePlaceMesh(contraption, blocks, entry);
                        if (entry.fpSig != prevSig) {
                            entry.fpMesh = nextFp;
                            rigidDirty = true;
                        }
                    }
                    if (!entry.paintPositions.isEmpty()) {
                        long prevSig = entry.paintSig;
                        CompiledMesh nextPaint = computeFreePaintMesh(contraption, blocks, stickers, entry);
                        if (entry.paintSig != prevSig) {
                            entry.paintMesh = nextPaint;
                            // Re-project decals / re-cut windows if any stickers touch FreePaint panels
                            if (!stickers.isEmpty()) {
                                var shells = collectShellOwnerBounds(blocks);
                                entry.baseRigidMeshes = buildBaseRigidMeshes(engine, contraption, blocks, shells, stickers, entry);
                            }
                            rigidDirty = true;
                        }
                    }
                    if (rigidDirty) {
                        publishUnifiedCarriageRigidGroup(engine, contraption, entry);
                    }
                }
            }

            boolean hasRigid = entry.carriageRevision != null;
            boolean hasDoors = !entry.doorChildren.isEmpty();
            boolean hasWbDoors = !entry.wbDoorChildren.isEmpty();
            if (!hasRigid && !hasDoors && !hasWbDoors) continue;
            if (!seen.add(contraption)) continue;
            if (entry.cachedRenderLevel == null) {
                var cc = contraption.getOrCreateClientContraptionLazy();
                if (cc != null && cc.getRenderLevel() != null) {
                    entry.cachedRenderLevel = cc.getRenderLevel();
                    ACTIVE_BY_RENDER_LEVEL.put(entry.cachedRenderLevel, entry);
                }
            }

            ensureRegistered(engine, entry);

            // 1. Emit ONE root GroupPose for the entire carriage (reusing Pose/GroupPose when stationary!)
            Pose livePose = computeLivePose(ace, partialTick);
            entry.missingFrames = 0;
            entry.lastLivePoseTick = nowTick;
            entry.lastLivePosePartial = partialTick;
            Pose prevPose = entry.lastLivePose;
            if (prevPose != null
                    && prevPose.translation().x() == livePose.translation().x()
                    && prevPose.translation().y() == livePose.translation().y()
                    && prevPose.translation().z() == livePose.translation().z()
                    && prevPose.x() == livePose.x() && prevPose.y() == livePose.y()
                    && prevPose.z() == livePose.z() && prevPose.w() == livePose.w()
                    && entry.cachedRootGroupPose != null
                    && entry.cachedRootGroupPose.groupId() == entry.carriageGroupId) {
                poses.add(entry.cachedRootGroupPose);
            } else {
                entry.lastLivePose = livePose;
                GroupPose gp = new GroupPose(entry.carriageGroupId, GroupPose.ROOT, livePose, Optional.empty());
                entry.cachedRootGroupPose = gp;
                poses.add(gp);
            }
            entry.emittedOnce = true;
            if (ace instanceof com.simibubi.create.content.trains.entity.CarriageContraptionEntity cce) {
                carriageGroupIds.put(cce, entry.carriageGroupId);
            }

            // 2. Emit hierarchical child GroupPoses (attachParentId = entry.carriageGroupId) for every carriage door!
            if (hasDoors) {
                syncAndEmitDoorChildren(engine, contraption, entry, partialTick, poses);
            }
            if (hasWbDoors) {
                syncAndEmitWorkbenchDoorChildren(engine, contraption, entry, partialTick, poses);
            }
        }

        // 3. Collect all assembled train bogeys (Create + Snapshot/Simurail) into HeXieRenderer!
        BogeyGroups.collectContraptionBogeys(level, engine, partialTick, poses, deforms, carriageGroupIds);

        // Evict groups for removed/unloaded contraptions (with a 3-frame grace window for fast-moving entities
        // crossing chunk-section tracking boundaries so carriage shells & doors never blink for 1 frame!)
        if (!ACTIVE.isEmpty()) {
            var it = ACTIVE.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                if (!seen.contains(e.getKey())) {
                    Contraption c = e.getKey();
                    ContraptionEntry entry = e.getValue();
                    boolean entityAlive = c.entity != null && c.entity.isAlive() && !c.entity.isRemoved();
                    if (entityAlive && entry.lastLivePose != null && ++entry.missingFrames <= 3) {
                        poses.add(new GroupPose(entry.carriageGroupId, GroupPose.ROOT, entry.lastLivePose, Optional.empty()));
                        for (var child : entry.doorChildren.values()) {
                            if (child.cachedPoses != null) {
                                for (GroupPose gp : child.cachedPoses) poses.add(gp);
                            }
                        }
                        continue;
                    }
                    evictEntry(engine, entry);
                    it.remove();
                }
            }
        }
    }

    private static List<BlockPos> scanDoorPositions(Contraption contraption, Map<BlockPos, StructureBlockInfo> blocks) {
        var client = contraption.getOrCreateClientContraptionLazy();
        if (client == null) return List.of();
        List<BlockPos> out = null;
        for (var info : blocks.values()) {
            BlockState st = info.state();
            if (st == null || st.isAir()) continue;
            BlockEntity be = client.getBlockEntity(info.pos());
            if (be instanceof CustomRenderedDoorEntityView door && door.isLowerSide(be.getBlockState())) {
                if (out == null) out = new ArrayList<>(4);
                out.add(info.pos().immutable());
            }
        }
        if (out == null) return List.of();
        out.sort(Comparator.comparingLong(BlockPos::asLong));
        return out;
    }

    private static void syncDoorPosList(HexieRenderEngine engine, ContraptionEntry entry, List<BlockPos> nextPositions) {
        if (nextPositions.isEmpty()) {
            clearDoorChildren(engine, entry);
            return;
        }
        var nextSet = new HashSet<>(nextPositions);
        var it = entry.doorChildren.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            if (!nextSet.contains(e.getKey())) {
                evictDoorChild(engine, e.getValue());
                it.remove();
            }
        }
        for (BlockPos bp : nextPositions) {
            entry.doorChildren.computeIfAbsent(bp, ContraptionDoorChild::new);
        }
    }

    private static void syncAndEmitDoorChildren(HexieRenderEngine engine, Contraption contraption,
                                                ContraptionEntry entry, float partialTick, List<GroupPose> poses) {
        var client = contraption.getOrCreateClientContraptionLazy();
        if (client == null) return;
        long clearGen = engine.clearGeneration();
        int clientStructVer = client.structureVersion();
        UUID carriageId = contraption.entity != null
                ? contraption.entity.getUUID()
                : new UUID(0L, System.identityHashCode(contraption));
        SurfaceHostId.Carriage hostId = null;

        for (var child : entry.doorChildren.values()) {
            CustomRenderedDoorEntityView door = child.cachedDoor;
            if (door == null || child.cachedClientStructVer != clientStructVer || door.asBlockEntity().isRemoved()) {
                BlockEntity be = client.getBlockEntity(child.pos);
                door = (be instanceof CustomRenderedDoorEntityView d) ? d : null;
                child.cachedDoor = door;
                child.cachedClientStructVer = clientStructVer;
            }
            if (door == null) continue;
            BlockState state = door.asBlockEntity().getBlockState();
            if (!door.isLowerSide(state)) continue;

            float progress = door.crh2Progress(partialTick);
            boolean framed = door.hasPassengerFrame();
            boolean reversed = door.hasReverseSlide();
            boolean changed = child.groupIds.isEmpty()
                    || child.lastState != state
                    || child.lastFramed != framed
                    || child.lastReversed != reversed
                    || Math.abs(child.lastProgress - progress) > 1e-4f;
            if (!changed && child.cachedPoses != null && child.registeredClearGen == clearGen) {
                for (GroupPose gp : child.cachedPoses) poses.add(gp);
                continue;
            }
            if (changed) {
                var bundles = DoorGroups.evaluateBundles(door, progress, child.pos);
                boolean sameStructure = child.groupIds.size() == bundles.size();
                if (sameStructure) {
                    for (int i = 0; i < bundles.size(); i++) {
                        if (!child.geomIds.get(i).equals(bundles.get(i).geomId())) {
                            sameStructure = false;
                            break;
                        }
                    }
                }
                if (sameStructure) {
                    // Animation-only update: ZERO StructureRevision, ZERO VBO rebuild!
                    for (int i = 0; i < bundles.size(); i++) {
                        child.localPoses.set(i, bundles.get(i).localPose());
                    }
                } else {
                    evictDoorChild(engine, child);
                    if (hostId == null) hostId = new SurfaceHostId.Carriage(carriageId, new Cell(0, 0, 0));
                    for (var b : bundles) {
                        long gid = NEXT_DOOR_ID.getAndIncrement();
                        engine.registerCompiledModel(b.geomId(), b.mesh());
                        var rev = new StructureRevision(
                                gid, HexieRendererAdapter.nextRevision(),
                                hostId,
                                List.of(new ModelRef(b.geomId(), "atlas:blocks", Pose.IDENTITY)),
                                List.of());
                        engine.structure(rev);
                        child.groupIds.add(gid);
                        child.geomIds.add(b.geomId());
                        child.revisions.add(rev);
                        child.localPoses.add(b.localPose());
                    }
                    child.registeredClearGen = clearGen;
                }
                child.lastState = state;
                child.lastFramed = framed;
                child.lastReversed = reversed;
                child.lastProgress = progress;
            }
            if (child.registeredClearGen != clearGen) {
                for (int i = 0, sz = child.groupIds.size(); i < sz; i++) {
                    long gid = child.groupIds.get(i);
                    if (!engine.hasGroup(gid)) {
                        String geomId = child.geomIds.get(i);
                        CompiledMesh cm = DoorGroups.cachedBundleMesh(geomId);
                        if (cm != null) engine.registerCompiledModel(geomId, cm);
                        engine.structure(child.revisions.get(i));
                    }
                }
                child.registeredClearGen = clearGen;
            }
            int sz = child.groupIds.size();
            GroupPose[] out = (child.cachedPoses != null && child.cachedPoses.length == sz)
                    ? child.cachedPoses : new GroupPose[sz];
            for (int i = 0; i < sz; i++) {
                // True hierarchical child attachment to the carriage root group!
                GroupPose gp = new GroupPose(child.groupIds.get(i), entry.carriageGroupId, child.localPoses.get(i), Optional.empty());
                out[i] = gp;
                poses.add(gp);
            }
            child.cachedPoses = out;
            child.emittedOnce = true;
        }
    }

    private static List<BlockPos> scanFreePaintPositions(Map<BlockPos, StructureBlockInfo> blocks) {
        List<BlockPos> out = null;
        for (var info : blocks.values()) {
            BlockState st = info.state();
            if (st == null || st.isAir()) continue;
            if (FreePaintGroups.isAnyFreePaintBlock(st)) {
                if (out == null) out = new ArrayList<>(8);
                out.add(info.pos().immutable());
            }
        }
        if (out == null) return List.of();
        out.sort(Comparator.comparingLong(BlockPos::asLong));
        return List.copyOf(out);
    }

    private static CompiledMesh computeFreePaintMesh(Contraption contraption,
                                                     Map<BlockPos, StructureBlockInfo> blocks,
                                                     List<StickerEntry> stickers,
                                                     ContraptionEntry entry) {
        if (entry.paintPositions.isEmpty()) {
            entry.paintSig = 0L;
            return CompiledMesh.EMPTY;
        }
        // Skip any FreePaint blocks already compiled into a window-cut cluster so they aren't double-rendered
        Set<BlockPos> cutSet = stickers.isEmpty() ? Set.of() : computeCutNonShellBlocks(blocks, stickers);
        var client = contraption.getOrCreateClientContraptionLazy();
        var items = new ArrayList<FreePaintGroups.Placement>(entry.paintPositions.size());
        for (BlockPos bp : entry.paintPositions) {
            if (cutSet.contains(bp)) continue;
            StructureBlockInfo info = blocks.get(bp);
            if (info == null || info.state() == null || info.state().isAir()) continue;
            BlockEntity be = client != null ? client.getBlockEntity(bp) : null;
            if (FreePaintGroups.isFreePaintRoofBlock(info.state())) {
                var rcfg = (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.FreePaintRoofBlockEntityView view)
                        ? view.config()
                        : willow.train.hexie.core.paint.FreePaintRoofConfig.readNbt(info.nbt());
                items.add(FreePaintGroups.Placement.ofRoof(bp, FreePaintGroups.facingOf(info.state()),
                        rcfg, FreePaintGroups.isRoofAcOpen(info.state())));
            } else if (FreePaintGroups.isFreePaintOmniBlock(info.state())) {
                var ocfg = (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.FreePaintOmniBlockEntityView view)
                        ? view.config()
                        : willow.train.hexie.core.paint.FreePaintOmniConfig.readNbt(info.nbt());
                items.add(FreePaintGroups.Placement.ofOmni(bp, FreePaintGroups.facingOf(info.state()), ocfg));
            } else {
                var cfg = (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.FreePaintPanelBlockEntityView view)
                        ? view.config()
                        : willow.train.hexie.core.paint.FreePaintConfig.readNbt(info.nbt());
                items.add(FreePaintGroups.Placement.ofPanel(bp, FreePaintGroups.facingOf(info.state()), cfg));
            }
        }
        if (items.isEmpty()) {
            entry.paintSig = 0L;
            return CompiledMesh.EMPTY;
        }
        var fpc = HexieBridges.Client.freePaintClient();
        long cacheRev = fpc != null ? fpc.textureCacheRevision() : 0L;
        long sig = FreePaintGroups.computeSignature(items) * 31L + cacheRev;
        if (entry.paintSig == sig && entry.paintMesh != null) {
            return entry.paintMesh;
        }
        entry.paintSig = sig;
        return FreePaintGroups.buildMesh(items);
    }

    private static List<BlockPos> scanFreePlacePositions(Map<BlockPos, StructureBlockInfo> blocks) {
        List<BlockPos> out = null;
        for (var info : blocks.values()) {
            BlockState st = info.state();
            if (st == null || st.isAir()) continue;
            if (st.getBlock() instanceof FreePlaceBlockType) {
                if (out == null) out = new ArrayList<>(4);
                out.add(info.pos().immutable());
            }
        }
        if (out == null) return List.of();
        out.sort(Comparator.comparingLong(BlockPos::asLong));
        return List.copyOf(out);
    }

    private static CompiledMesh computeFreePlaceMesh(Contraption contraption,
                                                     Map<BlockPos, StructureBlockInfo> blocks,
                                                     ContraptionEntry entry) {
        if (entry.fpPositions.isEmpty()) {
            entry.fpSig = 0L;
            return CompiledMesh.EMPTY;
        }
        var client = contraption.getOrCreateClientContraptionLazy();
        var items = new ArrayList<FreePlaceGroups.Placement>(entry.fpPositions.size());
        for (BlockPos bp : entry.fpPositions) {
            StructureBlockInfo info = blocks.get(bp);
            if (info == null || info.state() == null || info.state().isAir()) continue;
            BlockEntity be = client != null ? client.getBlockEntity(bp) : null;
            FreePlaceConfig cfg = (be instanceof FreePlaceBlockEntityView view)
                    ? view.config()
                    : FreePlaceConfig.readNbt(info.nbt());
            items.add(new FreePlaceGroups.Placement(bp, cfg));
        }
        if (items.isEmpty()) {
            entry.fpSig = 0L;
            return CompiledMesh.EMPTY;
        }
        long sig = FreePlaceGroups.computeSignature(items);
        if (entry.fpSig == sig && entry.fpMesh != null) {
            return entry.fpMesh;
        }
        entry.fpSig = sig;
        return FreePlaceGroups.buildMesh(items);
    }

    private static List<BlockPos> scanBoardPositions(Map<BlockPos, StructureBlockInfo> blocks) {
        List<BlockPos> out = null;
        for (var info : blocks.values()) {
            BlockState st = info.state();
            if (st == null || st.isAir()) continue;
            if (LacqueredBoardGroups.BOARD_BLOCK_ID.equals(BuiltInRegistries.BLOCK.getKey(st.getBlock()))) {
                if (out == null) out = new ArrayList<>(2);
                out.add(info.pos().immutable());
            }
        }
        if (out == null) return List.of();
        out.sort(Comparator.comparingLong(BlockPos::asLong));
        return List.copyOf(out);
    }

    private static CompiledMesh computeBoardMesh(HexieRenderEngine engine, Contraption contraption,
                                                 Map<BlockPos, StructureBlockInfo> blocks,
                                                 ContraptionEntry entry) {
        if (entry.boardPositions.isEmpty()) {
            entry.boardSig = 0L;
            return CompiledMesh.EMPTY;
        }
        var client = contraption.getOrCreateClientContraptionLazy();
        var placements = new ArrayList<LacqueredBoardGroups.BoardPlacement>(entry.boardPositions.size());
        for (BlockPos bp : entry.boardPositions) {
            StructureBlockInfo info = blocks.get(bp);
            if (info == null || info.state() == null || info.state().isAir()) continue;
            BlockEntity be = client != null ? client.getBlockEntity(bp) : null;
            if (be instanceof LacqueredBoardEntityView sign) {
                placements.add(new LacqueredBoardGroups.BoardPlacement(
                        bp, LacqueredBoardGroups.facingOf(be.getBlockState()),
                        sign.getXOffset(), LacqueredBoardGroups.specFromEntity(sign)));
            } else {
                placements.add(new LacqueredBoardGroups.BoardPlacement(
                        bp, LacqueredBoardGroups.facingOf(info.state()),
                        LacqueredBoardGroups.xOffsetFromNbt(info.nbt()),
                        LacqueredBoardGroups.specFromNbt(info.nbt())));
            }
        }
        if (placements.isEmpty()) {
            entry.boardSig = 0L;
            return CompiledMesh.EMPTY;
        }
        long sig = LacqueredBoardGroups.computePlacementSignature(placements);
        if (entry.boardSig == sig && entry.boardMesh != null) {
            return entry.boardMesh;
        }
        entry.boardSig = sig;
        return LacqueredBoardGroups.buildBoardsMesh(engine, placements);
    }

    private static long computeContentSignature(Contraption contraption, long stickerRev) {
        long h = 17L;
        h = h * 31L + contraption.getBlocks().size();
        h = h * 31L + stickerRev;
        return h;
    }

    /** Builds the carriage's base rigid components (StaticShells + cut blocks + decals + head bolsters) ready for single-group merge. */
    private static List<CompiledMesh> buildBaseRigidMeshes(HexieRenderEngine engine,
                                                           Contraption contraption,
                                                           Map<BlockPos, StructureBlockInfo> blocks,
                                                           List<ShellOwnerBounds> shells,
                                                           List<StickerEntry> stickers,
                                                           ContraptionEntry entry) {
        var shellWindows = new ArrayList<StickerEntry>();
        var cutBlocks = new LinkedHashSet<BlockPos>();
        var cutWindows = new LinkedHashSet<StickerEntry>();
        var decals = new ArrayList<StickerEntry>();

        for (StickerEntry s : stickers) {
            if (s.mode() == StickerMode.WINDOW) {
                boolean hitsShell = false;
                boolean hitsNonShell = false;
                for (BlockPos raw : s.affectedPositions()) {
                    for (var sb : shells) {
                        if (sb.coversCell(raw)) {
                            hitsShell = true;
                            break;
                        }
                    }
                    BlockPos nonShell = resolveNonShellCutTarget(blocks, raw, shells);
                    if (nonShell != null) {
                        cutBlocks.add(nonShell);
                        hitsNonShell = true;
                    }
                }
                if (hitsShell) shellWindows.add(s);
                if (hitsNonShell) cutWindows.add(s);
            } else if (s.mode() == StickerMode.DECAL && s.decal().hasImage()) {
                decals.add(s);
            }
        }

        var parts = new ArrayList<CompiledMesh>(4);

        // 1. StaticShell carriage shells + window cuts touching them
        if (!shells.isEmpty()) {
            if (shellWindows.isEmpty()) {
                // Fast zero-copy path: uncut high-poly StaticShell panels stay as shared ModelRefs!
                // HexieRenderEngine + StandardGeometry + GpuShadowMap share ONE indexed VBO+IBO+LOD per unique shell model.
                var refs = new ArrayList<ModelRef>(shells.size());
                for (var sb : shells) {
                    CompiledMesh cached = HexieRendererAdapter.compiledShellModelByKey(sb.modelKey);
                    if (cached == null || cached.isEmpty()) continue;
                    engine.registerCompiledModel(sb.modelKey, cached);
                    Pose local = new Pose(new Vec(sb.pos.getX(), sb.pos.getY(), sb.pos.getZ()), 0, 0, 0, 1);
                    refs.add(new ModelRef(sb.modelKey, "atlas:blocks", local));
                }
                entry.sharedShellRefs = refs.isEmpty() ? List.of() : List.copyOf(refs);
            } else {
                entry.sharedShellRefs = List.of();
                var shellParts = new ArrayList<CompiledMesh>(shells.size());
                for (var sb : shells) {
                    CompiledMesh cached = HexieRendererAdapter.compiledShellModelByKey(sb.modelKey);
                    if (cached == null || cached.isEmpty()) continue;
                    Pose local = new Pose(new Vec(sb.pos.getX(), sb.pos.getY(), sb.pos.getZ()), 0, 0, 0, 1);
                    shellParts.add(cached.transform(local));
                }
                if (!shellParts.isEmpty()) {
                    CompiledMesh host = CompiledMesh.merge(shellParts);
                    applyWindowCuts(host, shellWindows, parts);
                }
            }
        } else {
            entry.sharedShellRefs = List.of();
        }

        // 2. Non-StaticShell window-cut blocks
        if (!cutBlocks.isEmpty() && !cutWindows.isEmpty()) {
            var cutAxes = EnumSet.noneOf(Direction.Axis.class);
            for (StickerEntry w : cutWindows) cutAxes.add(w.facing().getAxis());
            CompiledMesh hostMesh = BakedModelMeshCompiler.compileContraptionBlocksForCut(blocks, cutBlocks, cutAxes);
            if (!hostMesh.isEmpty()) {
                applyWindowCuts(hostMesh, cutWindows, parts);
            }
        }

        // 3. Projected contraption decal overlays
        if (!decals.isEmpty()) {
            var sampleBlocks = new LinkedHashSet<BlockPos>();
            for (StickerEntry d : decals) {
                Vec3 uAxis = StickerPlaneMath.axisU(d.facing());
                BlockPos uStep = new BlockPos((int) Math.round(uAxis.x), (int) Math.round(uAxis.y), (int) Math.round(uAxis.z));
                Direction behind = d.facing().getOpposite();
                for (BlockPos bp : d.affectedPositions()) {
                    sampleBlocks.add(bp);
                    sampleBlocks.add(bp.relative(behind));
                    sampleBlocks.add(bp.above());
                    sampleBlocks.add(bp.below());
                    sampleBlocks.add(bp.below(2));
                    if (!uStep.equals(BlockPos.ZERO)) {
                        sampleBlocks.add(bp.offset(uStep));
                        sampleBlocks.add(bp.subtract(uStep));
                    }
                    for (var sb : shells) {
                        if (sb.coversCell(bp)) sampleBlocks.add(sb.pos);
                    }
                }
            }
            CompiledMesh hostMesh = BakedModelMeshCompiler.compileContraptionBlocks(blocks, sampleBlocks);
            if (!hostMesh.isEmpty()) {
                boolean allReady = true;
                for (StickerEntry e : decals) {
                    var d = e.decal();
                    if (!HexieRendererAdapter.ensureDecalImageRegistered(engine, d.imageHash())) {
                        allReady = false;
                        continue;
                    }
                    Vec3 fc = StickerPlaneMath.faceCenter(e.anchorPos(), e.facing());
                    Vec3 inw = StickerPlaneMath.outward(e.facing()).scale(-1.0);
                    PlaneFrame frame = PlaneFrame.fromInward(new Vec(fc.x, fc.y, fc.z), new Vec(inw.x, inw.y, inw.z));
                    var spec = new DecalProjector.DecalSpec(
                            d.imageHash(),
                            PlaneFrame.CardinalFace.fromNormal(frame.outward()),
                            d.offsetU(), d.offsetV(), d.width(), d.height(), d.rotationDegrees());
                    CompiledMesh decal = DecalProjector.project(hostMesh, frame, spec);
                    if (!decal.isEmpty()) parts.add(decal);
                }
                entry.decalsReady = allReady;
            } else {
                entry.decalsReady = true;
            }
        } else {
            entry.decalsReady = true;
        }

        // 4. Static head-bogey bolsters (eliminates per-frame CPU BlockRenderDispatcher.renderSingleBlock in HeadBogeyRenderer!)
        var client = contraption != null ? contraption.getOrCreateClientContraptionLazy() : null;
        var mc = net.minecraft.client.Minecraft.getInstance();
        Set<BlockPos> headBolsters = null;
        if (client != null && mc != null && mc.getBlockRenderer() != null) {
            for (var info : blocks.values()) {
                BlockEntity be = client.getBlockEntity(info.pos());
                if (!(be instanceof willow.train.hexie.bridge.world.BlockEntityViews.CRH2HeadEntityView head)) continue;
                var bogey = willow.train.hexie.render.bogey.BogeyRenderData.head(head);
                if (bogey == null) continue;
                var modelData = willow.train.hexie.render.bogey.BogeyTopModel.withBogeyData(
                        net.neoforged.neoforge.client.model.data.ModelData.EMPTY, bogey.state(), bogey.data(), true);
                var model = mc.getBlockRenderer().getBlockModel(bogey.state());
                CompiledMesh bolster = BakedModelMeshCompiler.compileBlockStateModel(model, bogey.state(), modelData);
                if (!bolster.isEmpty()) {
                    BlockPos bp = bogey.position();
                    parts.add(bolster.transform(new Pose(new Vec(bp.getX(), bp.getY(), bp.getZ()), 0, 0, 0, 1)));
                    if (headBolsters == null) headBolsters = new HashSet<>(2);
                    headBolsters.add(info.pos().immutable());
                }
            }
        }
        entry.headBolsterPosSet = headBolsters == null ? Set.of() : headBolsters;

        return parts;
    }

    private static void applyWindowCuts(CompiledMesh host, Collection<StickerEntry> windows, List<CompiledMesh> out) {
        var overlays = new ArrayList<CompiledMesh>();
        for (StickerEntry win : windows) {
            if (win.mode() != StickerMode.WINDOW) continue;
            var w = win.window();
            Vec3 fc = StickerPlaneMath.faceCenter(win.anchorPos(), win.facing());
            Vec3 inw = StickerPlaneMath.outward(win.facing()).scale(-1.0);
            PlaneFrame frame = PlaneFrame.fromInward(new Vec(fc.x, fc.y, fc.z), new Vec(inw.x, inw.y, inw.z));
            var spec = new ParametricWindowSpec(
                    w.frameColorRgb(), w.glassColorRgb(), w.glassAlpha(),
                    w.frameThickness(), w.cornerRadius(), w.width(), w.height(),
                    PlaneFrame.CardinalFace.fromNormal(frame.outward()),
                    w.offsetU(), w.offsetV());
            var cut = CoplanarLayerCutter.cutAndBuildWindow(host, frame, spec);
            host = cut.cutHost();
            if (!cut.windowFrame().isEmpty()) overlays.add(cut.windowFrame());
            if (!cut.windowGlass().isEmpty()) overlays.add(cut.windowGlass());
        }
        if (!host.isEmpty()) out.add(host);
        out.addAll(overlays);
    }

    /** Publishes ONE StructureRevision per carriage: shared zero-copy ModelRefs for uncut high-poly StaticShells
     * plus a single compact merged ModelRef for any cut blocks / boards / decals / free-place extras. */
    private static void publishUnifiedCarriageRigidGroup(HexieRenderEngine engine, Contraption contraption,
                                                         ContraptionEntry entry) {
        var allParts = new ArrayList<CompiledMesh>(entry.baseRigidMeshes.size() + 4);
        if (entry.paintMesh != null && !entry.paintMesh.isEmpty()) allParts.add(entry.paintMesh);
        if (entry.wbStaticMesh != null && !entry.wbStaticMesh.isEmpty()) allParts.add(entry.wbStaticMesh);
        allParts.addAll(entry.baseRigidMeshes);
        if (entry.boardMesh != null && !entry.boardMesh.isEmpty()) allParts.add(entry.boardMesh);
        if (entry.fpMesh != null && !entry.fpMesh.isEmpty()) allParts.add(entry.fpMesh);

        CompiledMesh merged = allParts.isEmpty() ? CompiledMesh.EMPTY
                : (allParts.size() == 1 ? allParts.getFirst() : CompiledMesh.merge(allParts));
        boolean hasExtras = !merged.isEmpty();
        boolean hasShared = !entry.sharedShellRefs.isEmpty();

        if (!hasExtras && !hasShared) {
            clearRigidMesh(engine, entry);
            return;
        }

        long gid = entry.carriageGroupId;
        var modelRefs = new ArrayList<ModelRef>(entry.sharedShellRefs.size() + (hasExtras ? 1 : 0));
        for (var sr : entry.sharedShellRefs) {
            CompiledMesh cached = HexieRendererAdapter.compiledShellModelByKey(sr.geometryId());
            if (cached != null && !cached.isEmpty()) {
                engine.registerCompiledModel(sr.geometryId(), cached);
                modelRefs.add(sr);
            }
        }
        String prevGeomId = entry.carriageGeomId;
        String geomId = null;
        CompiledMesh sharedMesh = null;
        if (hasExtras) {
            // Content-addressable cross-carriage deduplication: identical carriages on 8/16-car trains share
            // ONE CompiledMesh, ONE GPU VBO/IBO slot, and ONE hardware-instanced MDI command across BOTH FULL & IRIS!
            geomId = computeSharedRigidGeomId(merged);
            SharedRigidEntry sre = SHARED_RIGID_MESHES.get(geomId);
            if (sre == null) {
                sre = new SharedRigidEntry(merged);
                SHARED_RIGID_MESHES.put(geomId, sre);
            }
            if (!geomId.equals(prevGeomId)) {
                sre.refCount++;
                if (prevGeomId != null) {
                    releaseSharedRigidMesh(engine, prevGeomId);
                }
            }
            sharedMesh = sre.mesh;
            engine.registerCompiledModel(geomId, sharedMesh);
            modelRefs.add(new ModelRef(geomId, "atlas:blocks", Pose.IDENTITY));
        } else if (prevGeomId != null) {
            releaseSharedRigidMesh(engine, prevGeomId);
        }
        if (modelRefs.isEmpty()) {
            clearRigidMesh(engine, entry);
            return;
        }

        UUID carriageId = contraption.entity != null
                ? contraption.entity.getUUID()
                : new UUID(0L, System.identityHashCode(contraption));
        var hostId = new SurfaceHostId.Carriage(carriageId, new Cell(0, 0, 0));
        StructureRevision rev = new StructureRevision(
                gid, HexieRendererAdapter.nextRevision(),
                hostId,
                List.copyOf(modelRefs), List.of());
        RenderBridge bridge = ClientRenderState.bridge();
        bridge.structure(rev);
        entry.carriageGeomId = geomId;
        entry.carriageMesh = sharedMesh;
        entry.carriageRevision = rev;
    }

    private static String computeSharedRigidGeomId(CompiledMesh mesh) {
        long h1 = 0xCBF29CE484222325L;
        long h2 = 0x9E3779B97F4A7C15L;
        var subs = mesh.submeshes();
        var tris = mesh.triangles();
        h1 = (h1 ^ subs.size()) * 0x100000001B3L;
        h2 = (h2 ^ tris.size()) * 0xBF58476D1CE4E5B9L;
        for (int i = 0, sz = subs.size(); i < sz; i++) {
            var s = subs.get(i);
            h1 = (h1 ^ s.materialId().hashCode()) * 0x100000001B3L;
            h1 = (h1 ^ s.argb()) * 0x100000001B3L;
            h2 = (h2 ^ (((long) s.start() << 32) | (s.end() & 0xFFFFFFFFL))) * 0xBF58476D1CE4E5B9L;
            h2 = (h2 ^ (s.translucent() ? 1L : 0L)) * 0x94D049BB133111EBL;
        }
        for (int i = 0, sz = tris.size(); i < sz; i++) {
            var t = tris.get(i);
            long k = mixVert(t.a());
            k = k * 31L + mixVert(t.b());
            k = k * 31L + mixVert(t.c());
            k = k * 31L + t.argb();
            h1 = (h1 ^ k) * 0x100000001B3L;
            h2 = Long.rotateLeft(h2 ^ k, 17) * 0x94D049BB133111EBL;
        }
        return "hexie:carriage_rigid_" + Long.toUnsignedString(h1, 16) + "_" + Long.toUnsignedString(h2, 16);
    }

    private static long mixVert(CompiledMesh.Vertex v) {
        long h = Math.round(v.pos().x() * 4096.0);
        h = h * 31L + Math.round(v.pos().y() * 4096.0);
        h = h * 31L + Math.round(v.pos().z() * 4096.0);
        h = h * 31L + Math.round(v.u() * 16384.0);
        h = h * 31L + Math.round(v.v() * 16384.0);
        return h;
    }

    private static void releaseSharedRigidMesh(HexieRenderEngine engine, String geomId) {
        if (geomId == null) return;
        SharedRigidEntry sre = SHARED_RIGID_MESHES.get(geomId);
        if (sre != null && --sre.refCount <= 0) {
            SHARED_RIGID_MESHES.remove(geomId);
            if (engine != null) engine.unregisterModel(geomId);
        }
    }

    private static void ensureRegistered(HexieRenderEngine engine, ContraptionEntry entry) {
        long clearGen = engine.clearGeneration();
        if (entry.registeredClearGen == clearGen) return;
        if (entry.carriageGroupId != 0L && entry.carriageRevision != null) {
            if (!engine.hasGroup(entry.carriageGroupId)) {
                for (var sr : entry.sharedShellRefs) {
                    CompiledMesh cached = HexieRendererAdapter.compiledShellModelByKey(sr.geometryId());
                    if (cached != null && !cached.isEmpty()) {
                        engine.registerCompiledModel(sr.geometryId(), cached);
                    }
                }
                if (entry.carriageGeomId != null && entry.carriageMesh != null) {
                    for (var sub : entry.carriageMesh.submeshes()) {
                        if (sub.materialId().startsWith("decal:")) {
                            LacqueredBoardGroups.rebindImageIfCached(engine, sub.materialId().substring("decal:".length()));
                        }
                    }
                    engine.registerCompiledModel(entry.carriageGeomId, entry.carriageMesh);
                }
                engine.structure(entry.carriageRevision);
            }
            entry.registeredClearGen = clearGen;
        }
    }

    static Pose cachedLivePose(Contraption contraption, long gameTime, float partialTick) {
        ContraptionEntry entry = ACTIVE.get(contraption);
        if (entry != null && entry.lastLivePose != null
                && entry.lastLivePoseTick == gameTime && entry.lastLivePosePartial == partialTick) {
            return entry.lastLivePose;
        }
        return null;
    }

    static Pose computeLivePose(AbstractContraptionEntity ace, float partialTick) {
        Vec3 o, bx, by, bz;
        if (ace instanceof SnapshotCarriageView car) {
            var sable = HexieBridges.sable().render(ace.level(), ace.blockPosition(), partialTick);
            Vec3 fo = car.presentationWorld(Vec3.ZERO, partialTick);
            o = sable.toWorld(fo);
            bx = sable.toWorld(car.presentationWorld(new Vec3(1, 0, 0), partialTick)).subtract(o);
            by = sable.toWorld(car.presentationWorld(new Vec3(0, 1, 0), partialTick)).subtract(o);
            bz = sable.toWorld(car.presentationWorld(new Vec3(0, 0, 1), partialTick)).subtract(o);
        } else {
            o = toWorldInterpolated(ace, Vec3.ZERO, partialTick);
            bx = toWorldInterpolated(ace, new Vec3(1, 0, 0), partialTick).subtract(o);
            by = toWorldInterpolated(ace, new Vec3(0, 1, 0), partialTick).subtract(o);
            bz = toWorldInterpolated(ace, new Vec3(0, 0, 1), partialTick).subtract(o);
        }
        double lx = bx.length(), ly = by.length(), lz = bz.length();
        if (lx < 1e-6 || ly < 1e-6 || lz < 1e-6) {
            return new Pose(new Vec(o.x, o.y, o.z), 0, 0, 0, 1);
        }
        bx = bx.scale(1.0 / lx);
        by = by.scale(1.0 / ly);
        bz = bz.scale(1.0 / lz);
        Matrix3d mat = new Matrix3d();
        mat.setColumn(0, bx.x, bx.y, bx.z);
        mat.setColumn(1, by.x, by.y, by.z);
        mat.setColumn(2, bz.x, bz.y, bz.z);
        Quaterniond q = new Quaterniond().setFromNormalized(mat);
        return new Pose(new Vec(o.x, o.y, o.z), q.x, q.y, q.z, q.w);
    }

    private static Vec3 toWorldInterpolated(AbstractContraptionEntity entity, Vec3 local, float partial) {
        Vec3 storage;
        if (entity instanceof SnapshotCarriageView car) {
            storage = car.presentationWorld(local, partial);
        } else {
            storage = entity.toGlobalVector(local, partial);
            if (!entity.isPrevPosInvalid()) {
                Vec3 interpolatedPos = entity.getPrevPositionVec().lerp(entity.position(), partial);
                storage = storage.add(interpolatedPos.subtract(entity.position()));
            }
        }
        return HexieBridges.sable().render(entity.level(), entity.blockPosition(), partial).toWorld(storage);
    }

    private static void clearRigidMesh(HexieRenderEngine engine, ContraptionEntry entry) {
        if (entry.carriageGroupId != 0L && engine != null) {
            engine.removeGroup(entry.carriageGroupId);
        }
        if (entry.carriageGeomId != null) {
            releaseSharedRigidMesh(engine, entry.carriageGeomId);
        }
        entry.carriageGeomId = null;
        entry.carriageMesh = null;
        entry.carriageRevision = null;
        entry.registeredClearGen = Long.MIN_VALUE;
        entry.emittedOnce = false;
    }

    private static void evictDoorChild(HexieRenderEngine engine, ContraptionDoorChild child) {
        if (engine != null) {
            for (long gid : child.groupIds) engine.removeGroup(gid);
        }
        child.groupIds.clear();
        child.geomIds.clear();
        child.revisions.clear();
        child.localPoses.clear();
        child.registeredClearGen = Long.MIN_VALUE;
        child.emittedOnce = false;
        child.cachedPoses = null;
    }

    private static void clearDoorChildren(HexieRenderEngine engine, ContraptionEntry entry) {
        for (var child : entry.doorChildren.values()) {
            evictDoorChild(engine, child);
        }
        entry.doorChildren.clear();
    }

    private static void clearWorkbenchDoorChildren(HexieRenderEngine engine, ContraptionEntry entry) {
        for (var ch : entry.wbDoorChildren) {
            if (engine != null) {
                engine.removeGroup(ch.groupId);
                engine.unregisterModel(ch.geomId);
            }
        }
        entry.wbDoorChildren.clear();
    }

    private static List<BlockPos> scanWorkbenchPositions(Map<BlockPos, StructureBlockInfo> blocks) {
        List<BlockPos> out = null;
        for (var info : blocks.values()) {
            BlockState st = info.state();
            if (st == null || st.isAir()) continue;
            if (ModelWorkbenchGroups.isWorkbenchBlock(st)) {
                if (out == null) out = new ArrayList<>(4);
                out.add(info.pos().immutable());
            }
        }
        if (out == null) return List.of();
        out.sort(Comparator.comparingLong(BlockPos::asLong));
        return List.copyOf(out);
    }

    private static CompiledMesh rebuildWorkbenchMeshes(HexieRenderEngine engine, Contraption contraption,
                                                       Map<BlockPos, StructureBlockInfo> blocks,
                                                       ContraptionEntry entry) {
        clearWorkbenchDoorChildren(engine, entry);
        var wbClient = HexieBridges.Client.modelWorkbenchClient();
        entry.wbAssetRev = wbClient != null ? wbClient.assetCacheRevision() : 0L;
        if (entry.wbPositions.isEmpty()) {
            entry.wbSig = 0L;
            return CompiledMesh.EMPTY;
        }
        var staticMeshes = new ArrayList<CompiledMesh>();
        UUID carriageId = contraption.entity != null
                ? contraption.entity.getUUID()
                : new UUID(0L, System.identityHashCode(contraption));
        RenderBridge bridge = ClientRenderState.bridge();
        long sig = 17L;
        for (BlockPos bp : entry.wbPositions) {
            StructureBlockInfo info = blocks.get(bp);
            if (info == null || info.nbt() == null) continue;
            var cfg = willow.train.hexie.core.modelworkbench.ModelWorkbenchConfig.readNbt(info.nbt());
            sig = sig * 31L + bp.asLong();
            sig = sig * 31L + cfg.renderSignature();
            CompiledMesh sm = ModelWorkbenchGroups.compileStaticRoots(cfg, bp.getX() + 0.5f, bp.getY(), bp.getZ() + 0.5f);
            if (!sm.isEmpty()) staticMeshes.add(sm);

            for (var root : cfg.roots()) {
                if (root.nodeType() != willow.train.hexie.core.modelworkbench.WorkbenchNodeType.DOOR || !root.visible()) continue;
                CompiledMesh dm = ModelWorkbenchGroups.compileSingleRoot(root, 0f, 0f, 0f);
                if (dm.isEmpty()) continue;
                long gid = NEXT_DOOR_ID.getAndIncrement();
                var ch = new WorkbenchDoorChild(bp, root, gid);
                ch.mesh = dm;
                engine.registerCompiledModel(ch.geomId, dm);
                var ref = new ModelRef(ch.geomId, "atlas:blocks", Pose.IDENTITY);
                ch.revision = new StructureRevision(gid, HexieRendererAdapter.nextRevision(),
                        new SurfaceHostId.Carriage(carriageId, new Cell(bp.getX(), bp.getY(), bp.getZ())),
                        List.of(ref), List.of());
                bridge.structure(ch.revision);
                ch.registeredClearGen = engine.clearGeneration();
                entry.wbDoorChildren.add(ch);
            }
        }
        entry.wbSig = sig;
        if (staticMeshes.isEmpty()) return CompiledMesh.EMPTY;
        return staticMeshes.size() == 1 ? staticMeshes.getFirst() : CompiledMesh.merge(staticMeshes);
    }

    private static void syncAndEmitWorkbenchDoorChildren(HexieRenderEngine engine, Contraption contraption,
                                                         ContraptionEntry entry, float partialTick,
                                                         List<GroupPose> poses) {
        long clearGen = engine.clearGeneration();
        var client = contraption.getOrCreateClientContraptionLazy();
        for (var ch : entry.wbDoorChildren) {
            if (ch.registeredClearGen != clearGen || !engine.hasGroup(ch.groupId)) {
                if (ch.mesh != null && ch.revision != null) {
                    engine.registerCompiledModel(ch.geomId, ch.mesh);
                    engine.structure(ch.revision);
                    ch.registeredClearGen = clearGen;
                }
            }
            float progress = 0f;
            BlockEntity be = client != null ? client.getBlockEntity(ch.localPos) : null;
            if (be instanceof willow.train.hexie.bridge.world.BlockEntityViews.ModelWorkbenchBlockEntityView view) {
                progress = view.doorProgress(partialTick);
            } else {
                var info = contraption.getBlocks().get(ch.localPos);
                if (info != null && info.state().hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN)
                        && info.state().getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN)) {
                    progress = 1f;
                }
            }
            Pose localPose = ModelWorkbenchGroups.computeLocalDoorPose(
                    ch.localPos.getX() + 0.5f, ch.localPos.getY(), ch.localPos.getZ() + 0.5f, ch.rootNode, progress);
            if (ch.cachedPose == null || ch.lastPose == null
                    || ch.lastPose.translation().x() != localPose.translation().x()
                    || ch.lastPose.translation().y() != localPose.translation().y()
                    || ch.lastPose.translation().z() != localPose.translation().z()
                    || ch.lastPose.x() != localPose.x() || ch.lastPose.y() != localPose.y()
                    || ch.lastPose.z() != localPose.z() || ch.lastPose.w() != localPose.w()) {
                ch.lastPose = localPose;
                ch.cachedPose = new GroupPose(ch.groupId, entry.carriageGroupId, localPose, Optional.empty());
            }
            poses.add(ch.cachedPose);
        }
    }

    private static void evictEntry(HexieRenderEngine engine, ContraptionEntry entry) {
        if (entry.cachedRenderLevel != null) {
            ACTIVE_BY_RENDER_LEVEL.remove(entry.cachedRenderLevel);
            entry.cachedRenderLevel = null;
        }
        clearRigidMesh(engine, entry);
        clearDoorChildren(engine, entry);
        clearWorkbenchDoorChildren(engine, entry);
        entry.carriageGroupId = 0L;
        entry.sharedShellRefs = List.of();
        entry.baseRigidMeshes = List.of();
        entry.boardMesh = CompiledMesh.EMPTY;
        entry.fpMesh = CompiledMesh.EMPTY;
        entry.wbStaticMesh = CompiledMesh.EMPTY;
        entry.boardPosSet = Set.of();
        entry.fpPosSet = Set.of();
        entry.wbPositions = List.of();
        entry.headBolsterPosSet = Set.of();
        entry.boardSig = Long.MIN_VALUE;
        entry.fpSig = Long.MIN_VALUE;
        entry.wbSig = Long.MIN_VALUE;
        entry.wbAssetRev = Long.MIN_VALUE;
        entry.doorsScanned = false;
    }

    static void onLevelUnload(HexieRenderEngine engine) {
        for (var entry : ACTIVE.values()) {
            evictEntry(engine, entry);
        }
        ACTIVE.clear();
        ACTIVE_BY_RENDER_LEVEL.clear();
        SHARED_RIGID_MESHES.clear();
        CUT_MASK_CACHE.clear();
    }

    static void clearShellBoundsCache() {
        SHELL_LOCAL_BOUNDS.clear();
    }
}
