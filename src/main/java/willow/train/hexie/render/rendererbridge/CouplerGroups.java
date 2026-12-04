package willow.train.hexie.render.rendererbridge;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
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
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3f;
import willow.train.hexie.bridge.world.BlockEntityViews.CRH1HeadEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.CouplerBlockEntityView;
import willow.train.hexie.render.coupler.BellowsGeometry.BellowsDeformation;
import willow.train.hexie.render.coupler.SnapshotCouplerRenderer;

/**
 * Unified HeXieRenderer GPU MDI group manager for world-placed coupler attached parts
 * (CRH2/CRH1/25G gangway bellows, CRH2A/CRH1A nose-cone covers, 25G end doors, Janney knuckles):
 * <ul>
 *   <li>Compiles each {@code (PartialModel, BellowsDeformation)} ONCE into a shared {@link CompiledMesh} cache.</li>
 *   <li>Settled world couplers (progress 0 or 1) batch per chunk into ONE shared-{@link ModelRef}
 *       {@link StructureRevision} (cutting ~284 coupler groups down to ~35 chunk groups!), while actively
 *       animating covers/knuckles pop into per-coupler {@link GroupPose} mode and merge back when settled.</li>
 *   <li>Zero per-frame CPU {@code MultiBufferSource} / {@code CachedBuffers} / {@code glBufferData}.</li>
 * </ul>
 */
final class CouplerGroups {
    private static final long WORLD_COUPLER_GROUP_PREFIX = 0x48585000_00000000L; // "HXP\0" (animated per-coupler)
    private static final long WORLD_COUPLER_CHUNK_PREFIX = 0x48585080_00000000L; // "HXP\x80" (chunk-batched settled couplers)
    private static final AtomicLong NEXT_WORLD_COUPLER_ID = new AtomicLong(WORLD_COUPLER_GROUP_PREFIX + 1L);
    private static final AtomicLong NEXT_WORLD_CHUNK_ID = new AtomicLong(WORLD_COUPLER_CHUNK_PREFIX + 1L);

    private record PartKey(String modelId, BellowsDeformation deform) {}
    private record RawPart(PartialModel model, BellowsDeformation deform, Pose pose) {}
    private record CouplerBundle(String geomId, CompiledMesh mesh, Pose worldPose) {}

    private static final Map<PartKey, CompiledMesh> PART_MESH_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, CompiledMesh> BUNDLE_MESH_CACHE = new ConcurrentHashMap<>();

    private static final class WorldCouplerEntry {
        final BlockPos pos;
        final long chunkKey;
        CouplerBlockEntityView cachedCoupler;
        BlockState lastState;
        float lastProgress = Float.NaN;
        boolean emptyHandled;
        boolean unsupported;
        boolean inChunkBatch;
        List<CouplerBundle> settledBundles = List.of();
        final List<Long> groupIds = new ArrayList<>(2);
        final List<String> geomIds = new ArrayList<>(2);
        final List<StructureRevision> revisions = new ArrayList<>(2);
        final List<Pose> worldPoses = new ArrayList<>(2);
        GroupPose[] cachedGroupPoses;
        long registeredClearGen = Long.MIN_VALUE;
        boolean posesDirty = true;

        WorldCouplerEntry(BlockPos pos) {
            this.pos = pos;
            this.chunkKey = chunkKey(pos.getX() >> 4, pos.getZ() >> 4);
        }
    }

    private static final class WorldCouplerChunk {
        final long chunkKey;
        final int cx, cz;
        long groupId;
        StructureRevision revision;
        GroupPose cachedPose;
        long registeredClearGen = Long.MIN_VALUE;
        final Set<BlockPos> publishedPositions = new HashSet<>();

        WorldCouplerChunk(long chunkKey, int cx, int cz) {
            this.chunkKey = chunkKey;
            this.cx = cx;
            this.cz = cz;
        }
    }

    private static final Map<BlockPos, WorldCouplerEntry> TRACKED_WORLD = new HashMap<>(256);
    private static final ArrayList<WorldCouplerEntry> TRACKED_WORLD_LIST = new ArrayList<>(256);
    private static final Map<Long, WorldCouplerChunk> WORLD_CHUNKS = new HashMap<>(64);
    private static final Set<Long> DIRTY_CHUNKS = new HashSet<>(32);
    private static final IdentityHashMap<BlockEntity, Boolean> FAST_SKIP_COUPLERS = new IdentityHashMap<>(256);
    private static long fastSkipClearGen = Long.MIN_VALUE;
    private static ClientLevel fastSkipLevel;
    private static ClientLevel lastWorldLevel;
    private static long lastWorldCheckTick = Long.MIN_VALUE;
    private static int worldValidatePhase;

    private CouplerGroups() {}

    private static long chunkKey(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }

    private static CompiledMesh compileCouplerPart(PartialModel model, BellowsDeformation deform) {
        if (model == null) return CompiledMesh.EMPTY;
        BakedModel baked = model.get();
        if (baked == null) return CompiledMesh.EMPTY;
        String id = model.modelLocation() != null
                ? model.modelLocation().toString()
                : Integer.toHexString(System.identityHashCode(model));
        return PART_MESH_CACHE.computeIfAbsent(new PartKey(id, deform), k -> {
            CompiledMesh base = BakedModelMeshCompiler.compilePartialModel(baked, RenderType.cutoutMipped());
            if (base.isEmpty() || deform == null) return base;
            return deformBellowsMesh(base, deform);
        });
    }

    private static CompiledMesh deformBellowsMesh(CompiledMesh base, BellowsDeformation d) {
        var src = base.triangles();
        var out = new ArrayList<CompiledMesh.Tri>(src.size());
        Vector3f nTmp = new Vector3f();
        for (int i = 0, sz = src.size(); i < sz; i++) {
            CompiledMesh.Tri t = src.get(i);
            out.add(new CompiledMesh.Tri(
                    i,
                    deformVertex(t.a(), d, nTmp),
                    deformVertex(t.b(), d, nTmp),
                    deformVertex(t.c(), d, nTmp),
                    t.materialId(), t.argb(), t.translucent()));
        }
        return CompiledMesh.of(out);
    }

    private static CompiledMesh.Vertex deformVertex(CompiledMesh.Vertex v, BellowsDeformation d, Vector3f nTmp) {
        Vec p = v.pos();
        Vec n = v.normal();
        double nz = d.depth(p.x(), p.y(), p.z());
        d.normal((float) p.x(), (float) p.y(), (float) p.z(), (float) n.x(), (float) n.y(), (float) n.z(), nTmp);
        if (nTmp.lengthSquared() > 1e-10f) nTmp.normalize();
        else nTmp.set((float) n.x(), (float) n.y(), (float) n.z());
        return new CompiledMesh.Vertex(new Vec(p.x(), p.y(), nz), new Vec(nTmp.x, nTmp.y, nTmp.z), v.u(), v.v());
    }

    private static boolean samePose(Pose a, Pose b) {
        if (a == b) return true;
        Vec ta = a.translation(), tb = b.translation();
        if (Math.abs(ta.x() - tb.x()) > 1e-5 || Math.abs(ta.y() - tb.y()) > 1e-5 || Math.abs(ta.z() - tb.z()) > 1e-5) {
            return false;
        }
        double dot = Math.abs(a.x() * b.x() + a.y() * b.y() + a.z() * b.z() + a.w() * b.w());
        return dot > 0.999999;
    }

    private static float animationProgress(BlockEntity be, CouplerBlockEntityView coupler, float partialTick) {
        if (be instanceof CRH1HeadEntityView head) {
            return head.animationProgress(partialTick);
        }
        return coupler.coverProgress(partialTick);
    }

    private static List<CouplerBundle> evaluateBundles(BlockState state, BlockEntity be, float partialTick,
                                                       BlockPos pos, boolean[] unsupportedOut) {
        var raw = new ArrayList<RawPart>(6);
        PoseStack stack = new PoseStack();
        stack.translate(pos.getX(), pos.getY(), pos.getZ());
        boolean supported = SnapshotCouplerRenderer.collectWorldAttachedParts(state, be, partialTick, stack,
                (model, pose, deform) -> raw.add(new RawPart(model, deform, DoorGroups.poseFromMatrix(pose.last().pose()))));
        if (!supported) {
            unsupportedOut[0] = true;
            return List.of();
        }
        if (raw.isEmpty()) return List.of();

        var out = new ArrayList<CouplerBundle>(2);
        int i = 0;
        while (i < raw.size()) {
            RawPart first = raw.get(i);
            int j = i + 1;
            while (j < raw.size() && samePose(first.pose, raw.get(j).pose)) j++;

            StringBuilder keyBuilder = new StringBuilder("hexie:coupler_bundle");
            for (int k = i; k < j; k++) {
                RawPart rp = raw.get(k);
                String loc = rp.model.modelLocation() != null
                        ? rp.model.modelLocation().toString()
                        : Integer.toHexString(System.identityHashCode(rp.model));
                keyBuilder.append('|').append(loc);
                if (rp.deform != null) {
                    keyBuilder.append('@').append(Integer.toHexString(rp.deform.hashCode()));
                }
            }
            String geomId = keyBuilder.toString();
            CompiledMesh cached = BUNDLE_MESH_CACHE.get(geomId);
            if (cached == null) {
                var meshes = new ArrayList<CompiledMesh>(j - i);
                for (int k = i; k < j; k++) {
                    CompiledMesh cm = compileCouplerPart(raw.get(k).model, raw.get(k).deform);
                    if (!cm.isEmpty()) meshes.add(cm);
                }
                cached = meshes.isEmpty() ? CompiledMesh.EMPTY
                        : (meshes.size() == 1 ? meshes.getFirst() : CompiledMesh.merge(meshes));
                if (!cached.isEmpty()) {
                    BUNDLE_MESH_CACHE.put(geomId, cached);
                }
            }
            if (!cached.isEmpty()) {
                out.add(new CouplerBundle(geomId, cached, first.pose));
            }
            i = j;
        }
        return out;
    }

    /**
     * Returns {@code true} when {@link HexieRenderEngine} owns the world attached parts of this coupler
     * (or the coupler has zero attached parts).
     */
    static boolean handleRender(CouplerBlockEntityView view) {
        HexieRenderEngine engine = ClientRenderState.demo != null ? ClientRenderState.engine() : null;
        if (engine == null) return false;
        BlockEntity be = view.asBlockEntity();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return false;
        long clearGen = engine.clearGeneration();
        if (fastSkipClearGen != clearGen || fastSkipLevel != mc.level) {
            FAST_SKIP_COUPLERS.clear();
            fastSkipClearGen = clearGen;
            fastSkipLevel = mc.level;
        }
        if (!be.isRemoved() && FAST_SKIP_COUPLERS.containsKey(be)) {
            return true;
        }
        Level level = be.getLevel();
        if (level != mc.level || mc.level.getBlockEntity(be.getBlockPos()) != be) {
            return false;
        }

        BlockPos pos = be.getBlockPos().immutable();
        WorldCouplerEntry entry = TRACKED_WORLD.get(pos);
        if (entry == null) {
            entry = new WorldCouplerEntry(pos);
            entry.cachedCoupler = view;
            TRACKED_WORLD.put(pos, entry);
            TRACKED_WORLD_LIST.add(entry);
            return false;
        }
        if (entry.unsupported) return false;
        if (entry.emptyHandled) {
            if (!be.isRemoved()) FAST_SKIP_COUPLERS.put(be, Boolean.TRUE);
            return true;
        }
        var snap = engine.snapshot();
        if (snap == null) return false;
        if (entry.inChunkBatch) {
            WorldCouplerChunk chunk = WORLD_CHUNKS.get(entry.chunkKey);
            if (chunk == null || chunk.groupId == 0L || !chunk.publishedPositions.contains(pos)) return false;
            if (!snap.sections().containsKey(chunk.groupId) || !snap.world().containsKey(chunk.groupId)) return false;
            if (!be.isRemoved()) FAST_SKIP_COUPLERS.put(be, Boolean.TRUE);
            return true;
        }
        if (entry.groupIds.isEmpty()) return false;
        for (long gid : entry.groupIds) {
            if (!snap.sections().containsKey(gid) || !snap.world().containsKey(gid)) return false;
        }
        if (!be.isRemoved()) FAST_SKIP_COUPLERS.put(be, Boolean.TRUE);
        return true;
    }

    /** Full world-BE skip check at Sodium HEAD: skips completely when attached parts are GPU-managed and no adapter/overlay exists. */
    static boolean shouldSkipWorldCoupler(CouplerBlockEntityView view) {
        if (!handleRender(view)) return false;
        if (view.adapter() != null) return false;
        BlockEntity be = view.asBlockEntity();
        if (SnapshotCouplerRenderer.hasWorldOverlay(be.getBlockState())) return false;
        if (!be.isRemoved()) ClientRenderState.markFastSkipWorldBe(be);
        return true;
    }

    static void collectHostFrame(ClientLevel level, HexieRenderEngine engine, float partialTick, List<GroupPose> poses) {
        if (level == null || engine == null || (TRACKED_WORLD.isEmpty() && WORLD_CHUNKS.isEmpty())) return;
        String dim = level.dimension().location().toString();
        long tick = level.getGameTime();
        long clearGen = engine.clearGeneration();
        boolean validateSlice = (level != lastWorldLevel) || (tick != lastWorldCheckTick);
        if (validateSlice) {
            lastWorldLevel = level;
            lastWorldCheckTick = tick;
            worldValidatePhase = (worldValidatePhase + 1) & 15;
        }
        boolean[] unsupportedBox = new boolean[1];
        for (int idx = TRACKED_WORLD_LIST.size() - 1; idx >= 0; idx--) {
            WorldCouplerEntry entry = TRACKED_WORLD_LIST.get(idx);
            BlockPos pos = entry.pos;
            CouplerBlockEntityView coupler = entry.cachedCoupler;
            boolean inSlice = validateSlice && ((idx & 15) == worldValidatePhase);
            boolean checkThis = coupler == null || coupler.asBlockEntity().isRemoved() || inSlice;
            if (checkThis) {
                if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                    evictWorldEntry(engine, entry);
                    TRACKED_WORLD.remove(pos);
                    swapRemove(idx);
                    continue;
                }
                BlockEntity be = level.getBlockEntity(pos);
                if (!(be instanceof CouplerBlockEntityView liveCoupler) || be.isRemoved()) {
                    evictWorldEntry(engine, entry);
                    TRACKED_WORLD.remove(pos);
                    swapRemove(idx);
                    continue;
                }
                coupler = liveCoupler;
                entry.cachedCoupler = liveCoupler;
                // If an adapter was attached in-world, unmark fast-skip so CouplerBlockEntityRenderer draws it!
                if (liveCoupler.adapter() != null) {
                    ClientRenderState.unmarkFastSkipWorldBe(be);
                }
            }
            BlockEntity be = coupler.asBlockEntity();
            BlockState state = be.getBlockState();
            boolean settledCached = (entry.inChunkBatch || entry.emptyHandled || entry.unsupported)
                    && entry.lastState == state
                    && (entry.lastProgress == 0f || entry.lastProgress == 1f)
                    && !inSlice;
            if (settledCached) {
                continue;
            }
            float progress = animationProgress(be, coupler, partialTick);
            boolean isSettled = (progress == 0f || progress == 1f);
            boolean changed = (!entry.emptyHandled && !entry.unsupported && !entry.inChunkBatch && entry.groupIds.isEmpty())
                    || (!entry.emptyHandled && !entry.unsupported && entry.inChunkBatch != isSettled)
                    || entry.lastState != state
                    || Math.abs(entry.lastProgress - progress) > 1e-4f;
            if (changed) {
                unsupportedBox[0] = false;
                List<CouplerBundle> bundles = evaluateBundles(state, be, partialTick, pos, unsupportedBox);
                entry.unsupported = unsupportedBox[0];
                if (entry.unsupported) {
                    evictWorldEntry(engine, entry);
                    entry.unsupported = true;
                } else if (bundles.isEmpty()) {
                    evictIndividualGroups(engine, entry);
                    if (entry.inChunkBatch) {
                        entry.inChunkBatch = false;
                        entry.settledBundles = List.of();
                        DIRTY_CHUNKS.add(entry.chunkKey);
                    }
                    entry.emptyHandled = true;
                } else if (isSettled) {
                    evictIndividualGroups(engine, entry);
                    entry.emptyHandled = false;
                    entry.settledBundles = bundles;
                    entry.inChunkBatch = true;
                    DIRTY_CHUNKS.add(entry.chunkKey);
                } else {
                    if (entry.inChunkBatch) {
                        entry.inChunkBatch = false;
                        entry.settledBundles = List.of();
                        DIRTY_CHUNKS.add(entry.chunkKey);
                    }
                    entry.emptyHandled = false;
                    syncWorldCouplerBundles(engine, dim, entry, bundles);
                    entry.registeredClearGen = clearGen;
                    entry.posesDirty = true;
                }
                entry.lastState = state;
                entry.lastProgress = progress;
            }
            if (entry.unsupported || entry.emptyHandled || entry.inChunkBatch) {
                continue;
            }
            int sz = entry.groupIds.size();
            if (entry.registeredClearGen != clearGen) {
                for (int i = 0; i < sz; i++) {
                    long gid = entry.groupIds.get(i);
                    if (!engine.hasGroup(gid)) {
                        String geomId = entry.geomIds.get(i);
                        CompiledMesh cm = BUNDLE_MESH_CACHE.get(geomId);
                        if (cm != null) engine.registerCompiledModel(geomId, cm);
                        engine.structure(entry.revisions.get(i));
                        entry.posesDirty = true;
                    }
                }
                entry.registeredClearGen = clearGen;
            }
            if (entry.posesDirty || entry.cachedGroupPoses == null || entry.cachedGroupPoses.length != sz) {
                GroupPose[] out = (entry.cachedGroupPoses != null && entry.cachedGroupPoses.length == sz)
                        ? entry.cachedGroupPoses : new GroupPose[sz];
                for (int i = 0; i < sz; i++) {
                    out[i] = new GroupPose(entry.groupIds.get(i), GroupPose.ROOT, entry.worldPoses.get(i), Optional.empty());
                }
                entry.cachedGroupPoses = out;
                entry.posesDirty = false;
            }
            for (GroupPose gp : entry.cachedGroupPoses) poses.add(gp);
        }

        if (!DIRTY_CHUNKS.isEmpty()) {
            flushDirtyChunks(engine, dim, clearGen);
        }

        for (WorldCouplerChunk c : WORLD_CHUNKS.values()) {
            if (c.groupId == 0L || c.revision == null) continue;
            if (c.registeredClearGen != clearGen) {
                if (!engine.hasGroup(c.groupId)) {
                    for (var mr : c.revision.models()) {
                        CompiledMesh cm = BUNDLE_MESH_CACHE.get(mr.geometryId());
                        if (cm != null) engine.registerCompiledModel(mr.geometryId(), cm);
                    }
                    engine.structure(c.revision);
                }
                c.registeredClearGen = clearGen;
            }
            if (c.cachedPose == null) {
                c.cachedPose = new GroupPose(c.groupId, GroupPose.ROOT, Pose.IDENTITY, Optional.empty());
            }
            poses.add(c.cachedPose);
        }
    }

    private static void flushDirtyChunks(HexieRenderEngine engine, String dim, long clearGen) {
        var dirty = new ArrayList<Long>(DIRTY_CHUNKS);
        DIRTY_CHUNKS.clear();
        var byChunk = new HashMap<Long, List<WorldCouplerEntry>>(dirty.size());
        for (Long ck : dirty) byChunk.put(ck, new ArrayList<>(6));
        for (int i = 0, sz = TRACKED_WORLD_LIST.size(); i < sz; i++) {
            WorldCouplerEntry e = TRACKED_WORLD_LIST.get(i);
            if (!e.inChunkBatch || e.settledBundles.isEmpty()) continue;
            List<WorldCouplerEntry> bucket = byChunk.get(e.chunkKey);
            if (bucket != null) bucket.add(e);
        }
        for (var entry : byChunk.entrySet()) {
            long ck = entry.getKey();
            List<WorldCouplerEntry> couplers = entry.getValue();
            WorldCouplerChunk chunk = WORLD_CHUNKS.get(ck);
            if (couplers.isEmpty()) {
                if (chunk != null) {
                    if (chunk.groupId != 0L) engine.removeGroup(chunk.groupId);
                    WORLD_CHUNKS.remove(ck);
                }
                continue;
            }
            int cx = (int) (ck >> 32);
            int cz = (int) ck;
            if (chunk == null) {
                chunk = new WorldCouplerChunk(ck, cx, cz);
                chunk.groupId = NEXT_WORLD_CHUNK_ID.getAndIncrement();
                WORLD_CHUNKS.put(ck, chunk);
            }
            var refs = new ArrayList<ModelRef>(couplers.size() * 2);
            chunk.publishedPositions.clear();
            for (int i = 0, csz = couplers.size(); i < csz; i++) {
                WorldCouplerEntry c = couplers.get(i);
                chunk.publishedPositions.add(c.pos);
                for (int b = 0, bsz = c.settledBundles.size(); b < bsz; b++) {
                    CouplerBundle bundle = c.settledBundles.get(b);
                    engine.registerCompiledModel(bundle.geomId(), bundle.mesh());
                    refs.add(new ModelRef(bundle.geomId(), "atlas:blocks", bundle.worldPose()));
                }
            }
            var rev = new StructureRevision(
                    chunk.groupId,
                    HexieRendererAdapter.nextRevision(),
                    new SurfaceHostId.World(dim, new Cell(cx, 0, cz)),
                    refs,
                    List.of());
            engine.structure(rev);
            chunk.revision = rev;
            chunk.cachedPose = new GroupPose(chunk.groupId, GroupPose.ROOT, Pose.IDENTITY, Optional.empty());
            chunk.registeredClearGen = clearGen;
        }
    }

    private static void swapRemove(int idx) {
        int last = TRACKED_WORLD_LIST.size() - 1;
        if (idx != last) TRACKED_WORLD_LIST.set(idx, TRACKED_WORLD_LIST.get(last));
        TRACKED_WORLD_LIST.remove(last);
    }

    private static void syncWorldCouplerBundles(HexieRenderEngine engine, String dim,
                                                WorldCouplerEntry entry, List<CouplerBundle> bundles) {
        boolean sameStructure = entry.groupIds.size() == bundles.size();
        if (sameStructure) {
            for (int i = 0; i < bundles.size(); i++) {
                if (!entry.geomIds.get(i).equals(bundles.get(i).geomId())) {
                    sameStructure = false;
                    break;
                }
            }
        }
        if (sameStructure) {
            for (int i = 0; i < bundles.size(); i++) {
                entry.worldPoses.set(i, bundles.get(i).worldPose());
            }
            return;
        }
        evictIndividualGroups(engine, entry);
        var hostId = new SurfaceHostId.World(dim, new Cell(entry.pos.getX() >> 4, entry.pos.getY() >> 4, entry.pos.getZ() >> 4));
        for (var b : bundles) {
            long gid = NEXT_WORLD_COUPLER_ID.getAndIncrement();
            engine.registerCompiledModel(b.geomId(), b.mesh());
            var rev = new StructureRevision(
                    gid, HexieRendererAdapter.nextRevision(),
                    hostId,
                    List.of(new ModelRef(b.geomId(), "atlas:blocks", Pose.IDENTITY)),
                    List.of());
            engine.structure(rev);
            entry.groupIds.add(gid);
            entry.geomIds.add(b.geomId());
            entry.revisions.add(rev);
            entry.worldPoses.add(b.worldPose());
        }
    }

    private static void evictIndividualGroups(HexieRenderEngine engine, WorldCouplerEntry entry) {
        if (engine != null) {
            for (long gid : entry.groupIds) engine.removeGroup(gid);
        }
        entry.groupIds.clear();
        entry.geomIds.clear();
        entry.revisions.clear();
        entry.worldPoses.clear();
        entry.cachedGroupPoses = null;
        entry.registeredClearGen = Long.MIN_VALUE;
        entry.posesDirty = true;
    }

    private static void evictWorldEntry(HexieRenderEngine engine, WorldCouplerEntry entry) {
        if (entry.cachedCoupler != null) {
            BlockEntity be = entry.cachedCoupler.asBlockEntity();
            FAST_SKIP_COUPLERS.remove(be);
            ClientRenderState.unmarkFastSkipWorldBe(be);
        }
        if (entry.inChunkBatch) {
            entry.inChunkBatch = false;
            entry.settledBundles = List.of();
            DIRTY_CHUNKS.add(entry.chunkKey);
        }
        evictIndividualGroups(engine, entry);
        entry.emptyHandled = false;
        entry.unsupported = false;
    }

    static void onLevelUnload(HexieRenderEngine engine) {
        for (var e : TRACKED_WORLD.values()) evictWorldEntry(engine, e);
        if (engine != null) {
            for (var c : WORLD_CHUNKS.values()) {
                if (c.groupId != 0L) engine.removeGroup(c.groupId);
            }
        }
        WORLD_CHUNKS.clear();
        DIRTY_CHUNKS.clear();
        TRACKED_WORLD.clear();
        TRACKED_WORLD_LIST.clear();
        FAST_SKIP_COUPLERS.clear();
        fastSkipLevel = null;
        fastSkipClearGen = Long.MIN_VALUE;
        lastWorldLevel = null;
        lastWorldCheckTick = Long.MIN_VALUE;
    }

    static void clearModelCaches() {
        PART_MESH_CACHE.clear();
        BUNDLE_MESH_CACHE.clear();
        FAST_SKIP_COUPLERS.clear();
        for (var e : TRACKED_WORLD.values()) {
            e.lastState = null;
            e.lastProgress = Float.NaN;
            e.posesDirty = true;
            if (e.inChunkBatch) DIRTY_CHUNKS.add(e.chunkKey);
        }
    }
}
