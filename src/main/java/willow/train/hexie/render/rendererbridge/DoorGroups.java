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
import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import willow.train.hexie.bridge.world.BlockEntityViews.CustomRenderedDoorEntityView;
import willow.train.hexie.render.door.CarriageDoorParts;

/**
 * Unified HeXieRenderer group manager for ALL carriage doors (CRH1, CRH2 sliding/cab, and legacy custom doors):
 * - Compiles each (PartialModel, RenderType) ONCE into a shared CompiledMesh cache (zero per-door mesh duplication).
 * - Merges co-moving layers (e.g. cutout body + translucent glass at the same rigid Pose) into ONE single bundle.
 * - Settled world doors (progress 0 or 1) batch per chunk into ONE shared-ModelRef StructureRevision (cutting ~600
 *   world door groups down to ~35 chunk groups!), while actively animating doors pop into per-door GroupPose groups
 *   for smooth zero-rebuild animation and merge back when settled.
 * - Assembled train doors mount as true hierarchical child groups (attachParentId = carriageGroupId).
 */
final class DoorGroups {
    private static final long WORLD_DOOR_GROUP_PREFIX = 0x48584F00_00000000L; // "HXO\0" (animated per-door)
    private static final long WORLD_DOOR_CHUNK_PREFIX = 0x48584F80_00000000L; // "HXO\x80" (chunk-batched settled doors)
    private static final AtomicLong NEXT_WORLD_DOOR_ID = new AtomicLong(WORLD_DOOR_GROUP_PREFIX + 1L);
    private static final AtomicLong NEXT_WORLD_CHUNK_ID = new AtomicLong(WORLD_DOOR_CHUNK_PREFIX + 1L);

    private record PartKey(String modelId, String layerName) {}
    private record RawPart(PartialModel model, RenderType layer, Pose pose) {}

    record DoorBundle(String geomId, CompiledMesh mesh, Pose localPose) {}

    private static final Map<PartKey, CompiledMesh> PART_MESH_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, CompiledMesh> BUNDLE_MESH_CACHE = new ConcurrentHashMap<>();

    private static final class WorldDoorEntry {
        final BlockPos pos;
        final long chunkKey;
        CustomRenderedDoorEntityView cachedDoor;
        BlockState lastState;
        boolean lastFramed;
        boolean lastReversed;
        float lastProgress = Float.NaN;
        boolean inChunkBatch;
        List<DoorBundle> settledBundles = List.of();
        final List<Long> groupIds = new ArrayList<>(2);
        final List<String> geomIds = new ArrayList<>(2);
        final List<StructureRevision> revisions = new ArrayList<>(2);
        final List<Pose> worldPoses = new ArrayList<>(2);
        GroupPose[] cachedGroupPoses;
        long registeredClearGen = Long.MIN_VALUE;
        boolean posesDirty = true;

        WorldDoorEntry(BlockPos pos) {
            this.pos = pos;
            this.chunkKey = chunkKey(pos.getX() >> 4, pos.getZ() >> 4);
        }
    }

    private static final class WorldDoorChunk {
        final long chunkKey;
        final int cx, cz;
        long groupId;
        StructureRevision revision;
        GroupPose cachedPose;
        long registeredClearGen = Long.MIN_VALUE;
        final Set<BlockPos> publishedPositions = new HashSet<>();

        WorldDoorChunk(long chunkKey, int cx, int cz) {
            this.chunkKey = chunkKey;
            this.cx = cx;
            this.cz = cz;
        }
    }

    private static final Map<BlockPos, WorldDoorEntry> TRACKED_WORLD = new HashMap<>(256);
    private static final ArrayList<WorldDoorEntry> TRACKED_WORLD_LIST = new ArrayList<>(256);
    private static final Map<Long, WorldDoorChunk> WORLD_CHUNKS = new HashMap<>(64);
    private static final Set<Long> DIRTY_CHUNKS = new HashSet<>(32);
    private static final IdentityHashMap<BlockEntity, Boolean> FAST_SKIP_DOORS = new IdentityHashMap<>(256);
    private static long fastSkipClearGen = Long.MIN_VALUE;
    private static ClientLevel fastSkipLevel;
    private static ClientLevel lastWorldLevel;
    private static long lastWorldCheckTick = Long.MIN_VALUE;
    private static int worldValidatePhase;

    private DoorGroups() {}

    static boolean isActive() {
        return ClientRenderState.demo != null;
    }

    private static long chunkKey(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }

    static CompiledMesh compileDoorPart(PartialModel model, RenderType layer) {
        if (model == null) return CompiledMesh.EMPTY;
        BakedModel baked = model.get();
        if (baked == null) return CompiledMesh.EMPTY;
        String id = model.modelLocation() != null ? model.modelLocation().toString() : Integer.toHexString(System.identityHashCode(model));
        String layerKey = layer == RenderType.translucent() ? "translucent"
                : (layer == RenderType.solid() ? "solid" : "cutout");
        return PART_MESH_CACHE.computeIfAbsent(new PartKey(id, layerKey),
                k -> BakedModelMeshCompiler.compilePartialModel(baked, layer));
    }

    static Pose poseFromMatrix(Matrix4f m) {
        double tx = m.m30(), ty = m.m31(), tz = m.m32();
        Matrix3d rot = new Matrix3d(
                m.m00(), m.m01(), m.m02(),
                m.m10(), m.m11(), m.m12(),
                m.m20(), m.m21(), m.m22());
        Quaterniond q = new Quaterniond().setFromUnnormalized(rot).normalize();
        return new Pose(new Vec(tx, ty, tz), q.x, q.y, q.z, q.w);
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

    /**
     * Evaluates a door's authored parts at {@code progress}, starting from {@code baseOffset}, and merges
     * co-moving layers (e.g. body cutout + window translucent at the same rigid Pose) into compact cached bundles.
     */
    static List<DoorBundle> evaluateBundles(CustomRenderedDoorEntityView entity, float progress, BlockPos baseOffset) {
        var raw = new ArrayList<RawPart>(4);
        PoseStack stack = new PoseStack();
        stack.translate(baseOffset.getX(), baseOffset.getY(), baseOffset.getZ());
        CarriageDoorParts.drawParts(entity, progress, stack, (model, layer, transform) -> {
            if (model == null) return;
            raw.add(new RawPart(model, layer, poseFromMatrix(transform.last().pose())));
        });
        if (raw.isEmpty()) return List.of();

        var out = new ArrayList<DoorBundle>(2);
        int i = 0;
        while (i < raw.size()) {
            RawPart first = raw.get(i);
            int j = i + 1;
            while (j < raw.size() && samePose(first.pose, raw.get(j).pose)) j++;

            StringBuilder keyBuilder = new StringBuilder("hexie:door_bundle");
            for (int k = i; k < j; k++) {
                RawPart rp = raw.get(k);
                String loc = rp.model.modelLocation() != null
                        ? rp.model.modelLocation().toString()
                        : Integer.toHexString(System.identityHashCode(rp.model));
                String ltag = rp.layer == RenderType.translucent() ? ":t"
                        : (rp.layer == RenderType.solid() ? ":s" : ":c");
                keyBuilder.append('|').append(loc).append(ltag);
            }
            String geomId = keyBuilder.toString();
            CompiledMesh cached = BUNDLE_MESH_CACHE.get(geomId);
            if (cached == null) {
                var meshes = new ArrayList<CompiledMesh>(j - i);
                for (int k = i; k < j; k++) {
                    CompiledMesh cm = compileDoorPart(raw.get(k).model, raw.get(k).layer);
                    if (!cm.isEmpty()) meshes.add(cm);
                }
                cached = meshes.isEmpty() ? CompiledMesh.EMPTY
                        : (meshes.size() == 1 ? meshes.getFirst() : CompiledMesh.merge(meshes));
                if (!cached.isEmpty()) {
                    BUNDLE_MESH_CACHE.put(geomId, cached);
                }
            }
            if (!cached.isEmpty()) {
                out.add(new DoorBundle(geomId, cached, first.pose));
            }
            i = j;
        }
        return out;
    }

    /** Called by CustomRenderedDoorRenderer & CarriageBlockVisual; O(1) fast path once managed. */
    static boolean handleRender(CustomRenderedDoorEntityView view) {
        HexieRenderEngine engine = ClientRenderState.demo != null ? ClientRenderState.engine() : null;
        if (engine == null) return false;
        BlockEntity be = view.asBlockEntity();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return false;
        long clearGen = engine.clearGeneration();
        if (fastSkipClearGen != clearGen || fastSkipLevel != mc.level) {
            FAST_SKIP_DOORS.clear();
            fastSkipClearGen = clearGen;
            fastSkipLevel = mc.level;
        }
        if (!be.isRemoved() && FAST_SKIP_DOORS.containsKey(be)) {
            return true;
        }
        BlockState state = be.getBlockState();
        if (!view.isLowerSide(state)) {
            if (!be.isRemoved()) {
                FAST_SKIP_DOORS.put(be, Boolean.TRUE);
                if (be.getLevel() == mc.level) ClientRenderState.markFastSkipWorldBe(be);
            }
            return true;
        }

        Level level = be.getLevel();
        if (level == null || level instanceof willow.train.hexie.core.api.carriage.CarriageFlowRegistry.PreviewLevel) {
            return false;
        }
        boolean isRealWorld = (level == mc.level) && (mc.level.getBlockEntity(be.getBlockPos()) == be);
        if (!isRealWorld) {
            if (net.neoforged.fml.ModList.get().isLoaded("create") && CreateContraptionGroups.isDoorManaged(engine, be)) {
                if (!be.isRemoved()) FAST_SKIP_DOORS.put(be, Boolean.TRUE);
                return true;
            }
            return false;
        }

        BlockPos pos = be.getBlockPos().immutable();
        WorldDoorEntry entry = TRACKED_WORLD.get(pos);
        if (entry == null) {
            entry = new WorldDoorEntry(pos);
            entry.cachedDoor = view;
            TRACKED_WORLD.put(pos, entry);
            TRACKED_WORLD_LIST.add(entry);
            return false;
        }
        var snap = engine.snapshot();
        if (snap == null) return false;
        if (entry.inChunkBatch) {
            WorldDoorChunk chunk = WORLD_CHUNKS.get(entry.chunkKey);
            if (chunk == null || chunk.groupId == 0L || !chunk.publishedPositions.contains(pos)) return false;
            if (!snap.sections().containsKey(chunk.groupId) || !snap.world().containsKey(chunk.groupId)) return false;
            if (!be.isRemoved()) {
                FAST_SKIP_DOORS.put(be, Boolean.TRUE);
                ClientRenderState.markFastSkipWorldBe(be);
            }
            return true;
        }
        if (entry.groupIds.isEmpty()) return false;
        for (long gid : entry.groupIds) {
            if (!snap.sections().containsKey(gid) || !snap.world().containsKey(gid)) return false;
        }
        if (!be.isRemoved()) {
            FAST_SKIP_DOORS.put(be, Boolean.TRUE);
            ClientRenderState.markFastSkipWorldBe(be);
        }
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
        for (int idx = TRACKED_WORLD_LIST.size() - 1; idx >= 0; idx--) {
            WorldDoorEntry entry = TRACKED_WORLD_LIST.get(idx);
            BlockPos pos = entry.pos;
            CustomRenderedDoorEntityView door = entry.cachedDoor;
            boolean inSlice = validateSlice && ((idx & 15) == worldValidatePhase);
            boolean checkThis = door == null || door.asBlockEntity().isRemoved() || inSlice;
            if (checkThis) {
                if (!level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                    evictWorldEntry(engine, entry);
                    TRACKED_WORLD.remove(pos);
                    swapRemove(idx);
                    continue;
                }
                BlockEntity be = level.getBlockEntity(pos);
                if (!(be instanceof CustomRenderedDoorEntityView liveDoor) || be.isRemoved()) {
                    evictWorldEntry(engine, entry);
                    TRACKED_WORLD.remove(pos);
                    swapRemove(idx);
                    continue;
                }
                door = liveDoor;
                entry.cachedDoor = liveDoor;
            }
            BlockState state = door.asBlockEntity().getBlockState();
            float progress = door.crh2Progress(partialTick);
            boolean settledCached = entry.inChunkBatch
                    && entry.lastState == state
                    && (entry.lastProgress == 0f || entry.lastProgress == 1f)
                    && entry.lastProgress == progress
                    && !inSlice;
            if (settledCached) {
                continue;
            }
            if (state != entry.lastState && !door.isLowerSide(state)) {
                evictWorldEntry(engine, entry);
                TRACKED_WORLD.remove(pos);
                swapRemove(idx);
                continue;
            }
            boolean framed = door.hasPassengerFrame();
            boolean reversed = door.hasReverseSlide();
            boolean isSettled = (progress == 0f || progress == 1f);
            boolean changed = (!entry.inChunkBatch && entry.groupIds.isEmpty())
                    || entry.inChunkBatch != isSettled
                    || entry.lastState != state
                    || entry.lastFramed != framed
                    || entry.lastReversed != reversed
                    || Math.abs(entry.lastProgress - progress) > 1e-4f;
            if (changed) {
                List<DoorBundle> bundles = evaluateBundles(door, progress, pos);
                if (isSettled) {
                    evictIndividualGroups(engine, entry);
                    entry.settledBundles = bundles;
                    entry.inChunkBatch = true;
                    DIRTY_CHUNKS.add(entry.chunkKey);
                } else {
                    if (entry.inChunkBatch) {
                        entry.inChunkBatch = false;
                        entry.settledBundles = List.of();
                        DIRTY_CHUNKS.add(entry.chunkKey);
                    }
                    syncWorldDoorBundles(engine, dim, entry, bundles);
                    entry.registeredClearGen = clearGen;
                    entry.posesDirty = true;
                }
                entry.lastState = state;
                entry.lastFramed = framed;
                entry.lastReversed = reversed;
                entry.lastProgress = progress;
            }
            if (entry.inChunkBatch) continue;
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

        for (WorldDoorChunk c : WORLD_CHUNKS.values()) {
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
        var byChunk = new HashMap<Long, List<WorldDoorEntry>>(dirty.size());
        for (Long ck : dirty) byChunk.put(ck, new ArrayList<>(8));
        for (int i = 0, sz = TRACKED_WORLD_LIST.size(); i < sz; i++) {
            WorldDoorEntry e = TRACKED_WORLD_LIST.get(i);
            if (!e.inChunkBatch || e.settledBundles.isEmpty()) continue;
            List<WorldDoorEntry> bucket = byChunk.get(e.chunkKey);
            if (bucket != null) bucket.add(e);
        }
        for (var entry : byChunk.entrySet()) {
            long ck = entry.getKey();
            List<WorldDoorEntry> doors = entry.getValue();
            WorldDoorChunk chunk = WORLD_CHUNKS.get(ck);
            if (doors.isEmpty()) {
                if (chunk != null) {
                    if (chunk.groupId != 0L) engine.removeGroup(chunk.groupId);
                    WORLD_CHUNKS.remove(ck);
                }
                continue;
            }
            int cx = (int) (ck >> 32);
            int cz = (int) ck;
            if (chunk == null) {
                chunk = new WorldDoorChunk(ck, cx, cz);
                chunk.groupId = NEXT_WORLD_CHUNK_ID.getAndIncrement();
                WORLD_CHUNKS.put(ck, chunk);
            }
            var refs = new ArrayList<ModelRef>(doors.size() * 2);
            chunk.publishedPositions.clear();
            for (int i = 0, dsz = doors.size(); i < dsz; i++) {
                WorldDoorEntry d = doors.get(i);
                chunk.publishedPositions.add(d.pos);
                for (int b = 0, bsz = d.settledBundles.size(); b < bsz; b++) {
                    DoorBundle bundle = d.settledBundles.get(b);
                    engine.registerCompiledModel(bundle.geomId(), bundle.mesh());
                    refs.add(new ModelRef(bundle.geomId(), "atlas:blocks", bundle.localPose()));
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

    private static void syncWorldDoorBundles(HexieRenderEngine engine, String dim,
                                             WorldDoorEntry entry, List<DoorBundle> bundles) {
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
                entry.worldPoses.set(i, bundles.get(i).localPose());
            }
            return;
        }
        evictIndividualGroups(engine, entry);
        var hostId = new SurfaceHostId.World(dim, new Cell(entry.pos.getX() >> 4, entry.pos.getY() >> 4, entry.pos.getZ() >> 4));
        for (var b : bundles) {
            long gid = NEXT_WORLD_DOOR_ID.getAndIncrement();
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
            entry.worldPoses.add(b.localPose());
        }
    }

    private static void evictIndividualGroups(HexieRenderEngine engine, WorldDoorEntry entry) {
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

    private static void evictWorldEntry(HexieRenderEngine engine, WorldDoorEntry entry) {
        if (entry.cachedDoor != null) {
            BlockEntity be = entry.cachedDoor.asBlockEntity();
            FAST_SKIP_DOORS.remove(be);
            ClientRenderState.unmarkFastSkipWorldBe(be);
        }
        if (entry.inChunkBatch) {
            entry.inChunkBatch = false;
            entry.settledBundles = List.of();
            DIRTY_CHUNKS.add(entry.chunkKey);
        }
        evictIndividualGroups(engine, entry);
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
        FAST_SKIP_DOORS.clear();
        fastSkipLevel = null;
        fastSkipClearGen = Long.MIN_VALUE;
        lastWorldLevel = null;
        lastWorldCheckTick = Long.MIN_VALUE;
    }

    static void clearModelCaches() {
        PART_MESH_CACHE.clear();
        BUNDLE_MESH_CACHE.clear();
        FAST_SKIP_DOORS.clear();
        for (var e : TRACKED_WORLD.values()) {
            e.lastState = null;
            e.lastProgress = Float.NaN;
            e.posesDirty = true;
            if (e.inChunkBatch) DIRTY_CHUNKS.add(e.chunkKey);
        }
    }

    static CompiledMesh cachedBundleMesh(String geomId) {
        return BUNDLE_MESH_CACHE.get(geomId);
    }
}
