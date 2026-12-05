package willow.train.hexie.render.rendererbridge;

import com.mojang.blaze3d.platform.NativeImage;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.StructureRevision.Cell;
import dev.hexie.renderer.StructureRevision.ModelRef;
import dev.hexie.renderer.StructureRevision.SurfaceHostId;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.neoforge.BakedPaintTextureCache;
import dev.hexie.renderer.parse.CompiledMesh;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.ModelWorkbenchBlockEntityView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.modelworkbench.DoorKeyframe;
import willow.train.hexie.core.modelworkbench.ExternalModelImporter;
import willow.train.hexie.core.modelworkbench.ModelWorkbenchConfig;
import willow.train.hexie.core.modelworkbench.WorkbenchMeshData;
import willow.train.hexie.core.modelworkbench.WorkbenchNode;
import willow.train.hexie.core.modelworkbench.WorkbenchNodeType;
import willow.train.hexie.mc.client.renderbridge.RenderBridge;

/**
 * HexieRenderEngine GPU compilation & live-animation pipeline for Model Workbench ("忘了") blocks.
 * <ul>
 *   <li>Uses {@code :cutout} (double-sided + alpha-test) on imported textures to match Blockbench's
 *       {@code THREE.DoubleSide} so thin train shells, windows, and panels never have culled backface holes.</li>
 *   <li>Caches per-leaf local {@link CompiledMesh} models by {@code (meshHash, textureOverride)} and emits
 *       per-node {@link GroupPose} during live editing when scale is uniform/unit — zero CPU triangle rebuilds
 *       while dragging Gizmos on 50K+ triangle train models!</li>
 *   <li>Renders a crisp subtle anchor frame cube when a placed workbench block is still empty.</li>
 * </ul>
 */
final class ModelWorkbenchGroups {
    static final ResourceLocation WORKBENCH_BLOCK_ID = HexieConstants.asResource("model_workbench");
    private static final long WORLD_WB_STATIC_PREFIX = 0x48585700_00000000L; // "HXW\0"
    private static final long WORLD_WB_DOOR_PREFIX   = 0x48584400_00000000L; // "HXD\0"
    private static final long WORLD_WB_LIVE_PREFIX   = 0x48584C00_00000000L; // "HXL\0"
    private static final String PLACEHOLDER_GEOM_ID = "hexie:wb_empty_anchor";

    private static final AtomicLong NEXT_STATIC_ID = new AtomicLong(WORLD_WB_STATIC_PREFIX + 1L);
    private static final AtomicLong NEXT_DOOR_ID = new AtomicLong(WORLD_WB_DOOR_PREFIX + 1L);
    private static final AtomicLong NEXT_LIVE_ID = new AtomicLong(WORLD_WB_LIVE_PREFIX + 1L);
    private static final AtomicLong TEX_REV_SEQ = new AtomicLong(1L);

    private static final CompiledMesh EMPTY_ANCHOR_MESH = buildEmptyAnchorMesh();

    private static final class DoorGroupEntry {
        final String rootId;
        final long groupId;
        final String geomId;
        CompiledMesh mesh;
        StructureRevision revision;
        WorkbenchNode rootSnapshot;
        Pose lastPose;
        GroupPose cachedPose;

        DoorGroupEntry(String rootId, long groupId) {
            this.rootId = rootId;
            this.groupId = groupId;
            this.geomId = "hexie:wb_door_" + Long.toUnsignedString(groupId, 16);
        }
    }

    private static final class LiveLeafGroup {
        final long groupId;
        String geomKey;
        StructureRevision revision;
        long scaleSig = Long.MIN_VALUE;
        Pose lastPose;
        GroupPose cachedPose;

        LiveLeafGroup(long groupId) {
            this.groupId = groupId;
        }
    }

    private static final class WorldWorkbenchEntry {
        final BlockPos pos;
        long staticGroupId;
        String staticGeomId;
        CompiledMesh staticMesh;
        StructureRevision staticRevision;
        GroupPose cachedStaticPose;
        final Map<String, DoorGroupEntry> doorGroups = new HashMap<>();
        final Map<String, LiveLeafGroup> liveLeafGroups = new HashMap<>();
        boolean wasLiveEditing = false;
        long lastSig = Long.MIN_VALUE;
        long lastAssetRev = Long.MIN_VALUE;
        long registeredClearGen = Long.MIN_VALUE;

        WorldWorkbenchEntry(BlockPos pos) {
            this.pos = pos.immutable();
        }
    }

    private static final Map<BlockPos, WorldWorkbenchEntry> WORLD_ENTRIES = new ConcurrentHashMap<>();
    private static final Map<String, CompiledMesh> LEAF_MESH_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Long> UPLOADED_TEX_REVS = new ConcurrentHashMap<>();
    private static long leafCacheClearGen = Long.MIN_VALUE;

    private ModelWorkbenchGroups() {}

    static boolean isWorkbenchBlock(BlockState state) {
        if (state == null || state.isAir()) return false;
        return WORKBENCH_BLOCK_ID.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
    }

    static boolean handleRender(ModelWorkbenchBlockEntityView view) {
        if (view == null) return false;
        var be = view.asBlockEntity();
        if (be == null || be.getLevel() == null) return false;
        if (!(be.getLevel() instanceof ClientLevel)) return true;
        WORLD_ENTRIES.computeIfAbsent(be.getBlockPos().immutable(), WorldWorkbenchEntry::new);
        return true;
    }

    static void ensureTracked(BlockPos pos) {
        if (pos != null) {
            WORLD_ENTRIES.computeIfAbsent(pos.immutable(), WorldWorkbenchEntry::new);
        }
    }

    static void onLevelUnload(HexieRenderEngine engine) {
        if (engine != null) {
            for (var e : WORLD_ENTRIES.values()) evictEntry(engine, e);
            for (String gk : LEAF_MESH_CACHE.keySet()) engine.unregisterModel(gk);
            engine.unregisterModel(PLACEHOLDER_GEOM_ID);
        }
        WORLD_ENTRIES.clear();
        LEAF_MESH_CACHE.clear();
        UPLOADED_TEX_REVS.clear();
        leafCacheClearGen = Long.MIN_VALUE;
    }

    static void collectHostFrame(ClientLevel level, HexieRenderEngine engine, float partialTick, List<GroupPose> poses) {
        if (level == null || engine == null) return;
        var client = HexieBridges.Client.modelWorkbenchClient();
        long assetRev = client != null ? client.assetCacheRevision() : 0L;
        long clearGen = engine.clearGeneration();

        if (leafCacheClearGen != clearGen) {
            LEAF_MESH_CACHE.clear();
            leafCacheClearGen = clearGen;
        }

        BlockPos editingPos = client != null ? client.activeEditorPos() : null;
        if (editingPos != null && level.isLoaded(editingPos)) {
            WORLD_ENTRIES.computeIfAbsent(editingPos.immutable(), WorldWorkbenchEntry::new);
        }

        var it = WORLD_ENTRIES.entrySet().iterator();
        while (it.hasNext()) {
            var mapEntry = it.next();
            BlockPos pos = mapEntry.getKey();
            WorldWorkbenchEntry entry = mapEntry.getValue();

            if (!level.isLoaded(pos)) {
                evictEntry(engine, entry);
                it.remove();
                continue;
            }
            var be = level.getBlockEntity(pos);
            if (!(be instanceof ModelWorkbenchBlockEntityView view)) {
                evictEntry(engine, entry);
                it.remove();
                continue;
            }

            ModelWorkbenchConfig draft = client != null ? client.activeEditorDraft(pos) : null;
            boolean liveEditing = (draft != null);
            ModelWorkbenchConfig cfg = liveEditing ? draft : view.config();

            if (liveEditing) {
                // Fast per-leaf GroupPose mode while editing — dragging a Gizmo NEVER rebuilds the entire scene!
                if (!entry.wasLiveEditing) {
                    clearSettledGroups(engine, entry);
                    entry.wasLiveEditing = true;
                }
                float preview = client != null ? client.activeEditorDoorPreview(pos) : 0f;
                float doorProg = Float.isFinite(preview) ? preview : 0f;
                emitLiveEditorLeafGroups(level, engine, entry, cfg, doorProg, assetRev, clearGen, poses);
                entry.lastAssetRev = assetRev;
                entry.registeredClearGen = clearGen;
                continue;
            }

            if (entry.wasLiveEditing) {
                clearLiveLeafGroups(engine, entry);
                entry.wasLiveEditing = false;
                entry.lastSig = Long.MIN_VALUE;
            }

            long sig = cfg.renderSignature();
            boolean needRebuild = entry.lastSig != sig
                    || entry.lastAssetRev != assetRev
                    || entry.registeredClearGen != clearGen;

            if (needRebuild) {
                rebuildSettledEntry(level, engine, entry, cfg);
                entry.lastSig = sig;
                entry.lastAssetRev = assetRev;
                entry.registeredClearGen = clearGen;
            }

            if (entry.staticGroupId != 0L && entry.staticRevision != null) {
                if (entry.cachedStaticPose == null) {
                    Pose p = new Pose(new Vec(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5), 0, 0, 0, 1);
                    entry.cachedStaticPose = new GroupPose(entry.staticGroupId, GroupPose.ROOT, p, Optional.empty());
                }
                poses.add(entry.cachedStaticPose);
            }

            if (!entry.doorGroups.isEmpty()) {
                float progress = view.doorProgress(partialTick);
                for (var dg : entry.doorGroups.values()) {
                    if (dg.revision == null || dg.rootSnapshot == null) continue;
                    Pose doorPose = computeWorldDoorPose(pos, dg.rootSnapshot, progress);
                    if (dg.cachedPose == null || !samePose(dg.lastPose, doorPose)) {
                        dg.lastPose = doorPose;
                        dg.cachedPose = new GroupPose(dg.groupId, GroupPose.ROOT, doorPose, Optional.empty());
                    }
                    poses.add(dg.cachedPose);
                }
            }
        }
    }

    /** Zero-stutter live editor rendering: each leaf part registers its CompiledMesh ONCE and updates only Pose! */
    private static void emitLiveEditorLeafGroups(ClientLevel level, HexieRenderEngine engine,
                                                 WorldWorkbenchEntry entry, ModelWorkbenchConfig cfg,
                                                 float doorProgress, long assetRev, long clearGen,
                                                 List<GroupPose> poses) {
        String dim = level.dimension().location().toString();
        RenderBridge bridge = ClientRenderState.bridge();
        var seenLeafIds = new HashSet<String>();

        for (WorkbenchNode root : cfg.roots()) {
            if (!root.visible()) continue;
            Matrix4f rootBase = new Matrix4f().translate(
                    entry.pos.getX() + 0.5f, entry.pos.getY(), entry.pos.getZ() + 0.5f);
            if (root.nodeType() == WorkbenchNodeType.DOOR) {
                rootBase.mul(root.doorAnimationMatrix(doorProgress));
            }
            emitLiveLeafRecursive(root, rootBase, dim, bridge, engine, entry, assetRev, clearGen, seenLeafIds, poses);
        }

        // Evict removed/hidden live leaf groups
        var it = entry.liveLeafGroups.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            if (!seenLeafIds.contains(e.getKey())) {
                engine.removeGroup(e.getValue().groupId);
                it.remove();
            }
        }
    }

    private static void emitLiveLeafRecursive(WorkbenchNode node, Matrix4f parentMat,
                                              String dim, RenderBridge bridge, HexieRenderEngine engine,
                                              WorldWorkbenchEntry entry, long assetRev, long clearGen,
                                              Set<String> seenLeafIds, List<GroupPose> poses) {
        if (!node.visible()) return;
        Matrix4f worldMat = new Matrix4f(parentMat).mul(node.localMatrix());

        if (!node.group()) {
            // Decompose worldMat into translation + rotation + scale (handles non-uniform scale cleanly!)
            Vector3f trans = new Vector3f();
            Quaternionf rot = new Quaternionf();
            Vector3f scale = new Vector3f();
            worldMat.getTranslation(trans);
            worldMat.getScale(scale);
            // Extract pure rotation matrix
            Matrix3f rotMat = new Matrix3f(worldMat);
            if (Math.abs(scale.x) > 1e-6f) rotMat.scale(1f / scale.x, 1f, 1f);
            if (Math.abs(scale.y) > 1e-6f) rotMat.scale(1f, 1f / scale.y, 1f);
            if (Math.abs(scale.z) > 1e-6f) rotMat.scale(1f, 1f, 1f / scale.z);
            rot.setFromNormalized(rotMat);

            // Quantize scale to 1e-3 so mesh cache key stays stable across float jitter
            int qx = Math.round(scale.x * 1000f);
            int qy = Math.round(scale.y * 1000f);
            int qz = Math.round(scale.z * 1000f);
            String geomKey = "hexie:wb_m_" + node.meshHash() + "_" + node.textureHash()
                    + "_" + (ExternalModelImporter.isGlassName(node.name()) ? "g" : "o")
                    + "_" + qx + "_" + qy + "_" + qz;
            CompiledMesh cm = ensureCachedLeafMesh(engine, geomKey, node.name(), node.meshHash(), node.textureHash(),
                    scale.x, scale.y, scale.z);
            if (cm != null && !cm.isEmpty()) {
                seenLeafIds.add(node.id());
                LiveLeafGroup lg = entry.liveLeafGroups.computeIfAbsent(
                        node.id(), k -> new LiveLeafGroup(NEXT_LIVE_ID.getAndIncrement()));
                long sSig = (((long) qx) << 40) ^ (((long) qy) << 20) ^ qz ^ (assetRev * 31L);
                if (!geomKey.equals(lg.geomKey) || lg.scaleSig != sSig || !engine.hasGroup(lg.groupId)
                        || entry.registeredClearGen != clearGen) {
                    lg.geomKey = geomKey;
                    lg.scaleSig = sSig;
                    engine.registerCompiledModel(geomKey, cm);
                    var ref = new ModelRef(geomKey, "atlas:blocks", Pose.IDENTITY);
                    lg.revision = new StructureRevision(lg.groupId, HexieRendererAdapter.nextRevision(),
                            new SurfaceHostId.World(dim, new Cell(entry.pos.getX() >> 4, entry.pos.getY() >> 4, entry.pos.getZ() >> 4)),
                            List.of(ref), List.of());
                    bridge.structure(lg.revision);
                }
                Pose pose = new Pose(new Vec(trans.x, trans.y, trans.z), rot.x, rot.y, rot.z, rot.w);
                if (lg.cachedPose == null || !samePose(lg.lastPose, pose)) {
                    lg.lastPose = pose;
                    lg.cachedPose = new GroupPose(lg.groupId, GroupPose.ROOT, pose, Optional.empty());
                }
                poses.add(lg.cachedPose);
            }
        }

        for (WorkbenchNode ch : node.children()) {
            emitLiveLeafRecursive(ch, worldMat, dim, bridge, engine, entry, assetRev, clearGen, seenLeafIds, poses);
        }
    }

    private static CompiledMesh ensureCachedLeafMesh(HexieRenderEngine engine, String geomKey,
                                                     String nodeName, String meshHash, String texOverride,
                                                     float sx, float sy, float sz) {
        CompiledMesh cached = LEAF_MESH_CACHE.get(geomKey);
        if (cached != null) return cached;
        var client = HexieBridges.Client.modelWorkbenchClient();
        WorkbenchMeshData meshData = WorkbenchNode.BUILTIN_CUBE_HASH.equals(meshHash)
                ? WorkbenchMeshData.BUILTIN_CUBE
                : (client != null ? client.getOrRequestMesh(meshHash) : null);
        if (meshData == null || meshData.isEmpty()) return null;

        var tris = new ArrayList<CompiledMesh.Tri>(meshData.triangles().size());
        int[] faceId = {0};
        Matrix4f scaleMat = new Matrix4f().scale(sx, sy, sz);
        appendMeshDataTriangles(meshData, nodeName, texOverride, scaleMat, tris, faceId);
        if (tris.isEmpty()) return null;
        CompiledMesh compiled = CompiledMesh.of(tris);
        LEAF_MESH_CACHE.put(geomKey, compiled);
        engine.registerCompiledModel(geomKey, compiled);
        return compiled;
    }

    private static void rebuildSettledEntry(ClientLevel level, HexieRenderEngine engine,
                                            WorldWorkbenchEntry entry, ModelWorkbenchConfig cfg) {
        String dim = level.dimension().location().toString();
        RenderBridge bridge = ClientRenderState.bridge();

        CompiledMesh staticMesh = compileStaticRoots(cfg, 0f, 0f, 0f);
        boolean isEmptyBlock = staticMesh.isEmpty() && !cfg.hasDoorRoots();
        if (isEmptyBlock) {
            // Render subtle metallic workbench anchor frame when no models exist yet
            if (entry.staticGroupId == 0L) {
                entry.staticGroupId = NEXT_STATIC_ID.getAndIncrement();
            }
            entry.staticGeomId = PLACEHOLDER_GEOM_ID;
            entry.staticMesh = EMPTY_ANCHOR_MESH;
            engine.registerCompiledModel(PLACEHOLDER_GEOM_ID, EMPTY_ANCHOR_MESH);
            var ref = new ModelRef(PLACEHOLDER_GEOM_ID, "atlas:blocks", Pose.IDENTITY);
            entry.staticRevision = new StructureRevision(
                    entry.staticGroupId, HexieRendererAdapter.nextRevision(),
                    new SurfaceHostId.World(dim, new Cell(entry.pos.getX() >> 4, entry.pos.getY() >> 4, entry.pos.getZ() >> 4)),
                    List.of(ref), List.of());
            bridge.structure(entry.staticRevision);
        } else if (!staticMesh.isEmpty()) {
            if (entry.staticGroupId == 0L) {
                entry.staticGroupId = NEXT_STATIC_ID.getAndIncrement();
            }
            entry.staticGeomId = "hexie:wb_static_" + Long.toUnsignedString(entry.staticGroupId, 16);
            entry.staticMesh = staticMesh;
            engine.registerCompiledModel(entry.staticGeomId, staticMesh);
            var ref = new ModelRef(entry.staticGeomId, "atlas:blocks", Pose.IDENTITY);
            entry.staticRevision = new StructureRevision(
                    entry.staticGroupId, HexieRendererAdapter.nextRevision(),
                    new SurfaceHostId.World(dim, new Cell(entry.pos.getX() >> 4, entry.pos.getY() >> 4, entry.pos.getZ() >> 4)),
                    List.of(ref), List.of());
            bridge.structure(entry.staticRevision);
        } else if (entry.staticGroupId != 0L) {
            engine.removeGroup(entry.staticGroupId);
            if (entry.staticGeomId != null && !PLACEHOLDER_GEOM_ID.equals(entry.staticGeomId)) {
                engine.unregisterModel(entry.staticGeomId);
            }
            entry.staticMesh = null;
            entry.staticRevision = null;
            entry.cachedStaticPose = null;
        }

        // Compile DOOR top-level roots
        var liveDoorIds = new HashSet<String>();
        for (WorkbenchNode root : cfg.roots()) {
            if (root.nodeType() != WorkbenchNodeType.DOOR || !root.visible()) continue;
            CompiledMesh doorMesh = compileSingleRoot(root, 0f, 0f, 0f);
            if (doorMesh.isEmpty()) continue;
            liveDoorIds.add(root.id());
            DoorGroupEntry dg = entry.doorGroups.computeIfAbsent(
                    root.id(), id -> new DoorGroupEntry(id, NEXT_DOOR_ID.getAndIncrement()));
            dg.mesh = doorMesh;
            dg.rootSnapshot = root;
            engine.registerCompiledModel(dg.geomId, doorMesh);
            var ref = new ModelRef(dg.geomId, "atlas:blocks", Pose.IDENTITY);
            dg.revision = new StructureRevision(
                    dg.groupId, HexieRendererAdapter.nextRevision(),
                    new SurfaceHostId.World(dim, new Cell(entry.pos.getX() >> 4, entry.pos.getY() >> 4, entry.pos.getZ() >> 4)),
                    List.of(ref), List.of());
            bridge.structure(dg.revision);
        }

        var dit = entry.doorGroups.entrySet().iterator();
        while (dit.hasNext()) {
            var e = dit.next();
            if (!liveDoorIds.contains(e.getKey())) {
                engine.removeGroup(e.getValue().groupId);
                engine.unregisterModel(e.getValue().geomId);
                dit.remove();
            }
        }
    }

    private static void clearSettledGroups(HexieRenderEngine engine, WorldWorkbenchEntry entry) {
        if (entry.staticGroupId != 0L) {
            engine.removeGroup(entry.staticGroupId);
            if (entry.staticGeomId != null && !PLACEHOLDER_GEOM_ID.equals(entry.staticGeomId)) {
                engine.unregisterModel(entry.staticGeomId);
            }
            entry.staticRevision = null;
            entry.cachedStaticPose = null;
        }
        for (var dg : entry.doorGroups.values()) {
            engine.removeGroup(dg.groupId);
            engine.unregisterModel(dg.geomId);
        }
        entry.doorGroups.clear();
    }

    private static void clearLiveLeafGroups(HexieRenderEngine engine, WorldWorkbenchEntry entry) {
        for (var lg : entry.liveLeafGroups.values()) {
            engine.removeGroup(lg.groupId);
        }
        entry.liveLeafGroups.clear();
    }

    private static void evictEntry(HexieRenderEngine engine, WorldWorkbenchEntry entry) {
        clearSettledGroups(engine, entry);
        clearLiveLeafGroups(engine, entry);
    }

    // ==================== Shared Compilation & Door Pose Helpers ====================

    static CompiledMesh compileStaticRoots(ModelWorkbenchConfig cfg, float offsetX, float offsetY, float offsetZ) {
        if (cfg == null || cfg.roots().isEmpty()) return CompiledMesh.EMPTY;
        var tris = new ArrayList<CompiledMesh.Tri>();
        int[] faceId = {0};
        Matrix4f base = new Matrix4f().translate(offsetX, offsetY, offsetZ);
        for (WorkbenchNode root : cfg.roots()) {
            if (root.nodeType() != WorkbenchNodeType.STATIC || !root.visible()) continue;
            appendNodeTriangles(root, base, tris, faceId);
        }
        return tris.isEmpty() ? CompiledMesh.EMPTY : CompiledMesh.of(tris);
    }

    static CompiledMesh compileSingleRoot(WorkbenchNode root, float offsetX, float offsetY, float offsetZ) {
        if (root == null || !root.visible()) return CompiledMesh.EMPTY;
        var tris = new ArrayList<CompiledMesh.Tri>();
        int[] faceId = {0};
        Matrix4f base = new Matrix4f().translate(offsetX, offsetY, offsetZ);
        appendNodeTriangles(root, base, tris, faceId);
        return tris.isEmpty() ? CompiledMesh.EMPTY : CompiledMesh.of(tris);
    }

    static Pose computeWorldDoorPose(BlockPos blockPos, WorkbenchNode root, float progress) {
        return computeLocalDoorPose(blockPos.getX() + 0.5f, blockPos.getY(), blockPos.getZ() + 0.5f, root, progress);
    }

    static Pose computeLocalDoorPose(float baseX, float baseY, float baseZ, WorkbenchNode root, float progress) {
        DoorKeyframe kf = DoorKeyframe.sample(root.doorKeyframes(), progress);
        float pivX = root.pivotX() + root.posX();
        float pivY = root.pivotY() + root.posY();
        float pivZ = root.pivotZ() + root.posZ();

        Quaternionf q = new Quaternionf().rotationZYX(
                (float) Math.toRadians(kf.rotZ()),
                (float) Math.toRadians(kf.rotY()),
                (float) Math.toRadians(kf.rotX()));

        Vector3f rotPiv = new Vector3f(pivX, pivY, pivZ).rotate(q);
        double tx = baseX + kf.posX() + pivX - rotPiv.x;
        double ty = baseY + kf.posY() + pivY - rotPiv.y;
        double tz = baseZ + kf.posZ() + pivZ - rotPiv.z;
        return new Pose(new Vec(tx, ty, tz), q.x, q.y, q.z, q.w);
    }

    private static void appendNodeTriangles(WorkbenchNode node, Matrix4f parentMatrix,
                                            List<CompiledMesh.Tri> out, int[] faceId) {
        if (!node.visible()) return;
        Matrix4f worldMat = new Matrix4f(parentMatrix).mul(node.localMatrix());
        if (!node.group()) {
            var client = HexieBridges.Client.modelWorkbenchClient();
            WorkbenchMeshData meshData = WorkbenchNode.BUILTIN_CUBE_HASH.equals(node.meshHash())
                    ? WorkbenchMeshData.BUILTIN_CUBE
                    : (client != null ? client.getOrRequestMesh(node.meshHash()) : null);
            if (meshData != null && !meshData.isEmpty()) {
                appendMeshDataTriangles(meshData, node.name(), node.textureHash(), worldMat, out, faceId);
            }
        }
        for (WorkbenchNode child : node.children()) {
            appendNodeTriangles(child, worldMat, out, faceId);
        }
    }

    private static void appendMeshDataTriangles(WorkbenchMeshData meshData, String nodeName, String overrideTex,
                                                Matrix4f worldMat, List<CompiledMesh.Tri> out, int[] faceId) {
        Matrix3f normalMat = new Matrix3f();
        worldMat.normal(normalMat);
        boolean flipped = worldMat.determinant() < 0f;
        boolean legacyV1NonGlass = meshData.formatVersion() <= 1 && !ExternalModelImporter.isGlassName(nodeName);

        var mats = meshData.materials();
        Vector3f pa = new Vector3f(), pb = new Vector3f(), pc = new Vector3f();
        Vector3f na = new Vector3f(), nb = new Vector3f(), nc = new Vector3f();

        for (var t : meshData.triangles()) {
            var mg = (t.materialIndex() >= 0 && t.materialIndex() < mats.size()) ? mats.get(t.materialIndex()) : null;
            String texHash = (overrideTex != null && !overrideTex.isEmpty()) ? overrideTex : (mg != null ? mg.textureHash() : "");
            int argb = mg != null ? mg.argb() : 0xFFFFFFFF;
            boolean trans = mg != null && mg.translucent() && !legacyV1NonGlass;

            String matId = resolveMaterialId(texHash, trans);

            pa.set(t.ax(), t.ay(), t.az()).mulPosition(worldMat);
            pb.set(t.bx(), t.by(), t.bz()).mulPosition(worldMat);
            pc.set(t.cx(), t.cy(), t.cz()).mulPosition(worldMat);
            na.set(t.anx(), t.any(), t.anz()).mul(normalMat);
            if (na.lengthSquared() > 1e-10f) na.normalize(); else na.set(0, 1, 0);
            nb.set(t.bnx(), t.bny(), t.bnz()).mul(normalMat);
            if (nb.lengthSquared() > 1e-10f) nb.normalize(); else nb.set(0, 1, 0);
            nc.set(t.cnx(), t.cny(), t.cnz()).mul(normalMat);
            if (nc.lengthSquared() > 1e-10f) nc.normalize(); else nc.set(0, 1, 0);

            var va = new CompiledMesh.Vertex(new Vec(pa.x, pa.y, pa.z), new Vec(na.x, na.y, na.z), t.au(), t.av());
            var vb = new CompiledMesh.Vertex(new Vec(pb.x, pb.y, pb.z), new Vec(nb.x, nb.y, nb.z), t.bu(), t.bv());
            var vc = new CompiledMesh.Vertex(new Vec(pc.x, pc.y, pc.z), new Vec(nc.x, nc.y, nc.z), t.cu(), t.cv());

            if (flipped) {
                out.add(new CompiledMesh.Tri(faceId[0]++, va, vc, vb, matId, argb, trans));
            } else {
                out.add(new CompiledMesh.Tri(faceId[0]++, va, vb, vc, matId, argb, trans));
            }
            // Translucent pass enables back-face culling in StandardGeometry -> emit back face for single-sheet glass!
            if (trans) {
                var rva = new CompiledMesh.Vertex(va.pos(), new Vec(-na.x, -na.y, -na.z), t.au(), t.av());
                var rvb = new CompiledMesh.Vertex(vb.pos(), new Vec(-nb.x, -nb.y, -nb.z), t.bu(), t.bv());
                var rvc = new CompiledMesh.Vertex(vc.pos(), new Vec(-nc.x, -nc.y, -nc.z), t.cu(), t.cv());
                if (flipped) out.add(new CompiledMesh.Tri(faceId[0]++, rva, rvb, rvc, matId, argb, true));
                else out.add(new CompiledMesh.Tri(faceId[0]++, rva, rvc, rvb, matId, argb, true));
            }
        }
    }

    private static String resolveMaterialId(String texHash, boolean translucent) {
        if (texHash == null || texHash.isEmpty()) {
            return translucent ? "hexie:window_glass" : "hexie:color";
        }
        String paintKey = (translucent ? "wb_tr_" : "wb_op_") + texHash;
        ensureSmoothTextureUploaded(paintKey, texHash, translucent);
        // Use :cutout for non-translucent imported meshes -> StandardGeometry disables back-face culling
        // (matching Blockbench THREE.DoubleSide) with full depth writes and zero accidental alpha blending!
        return BakedPaintTextureCache.MATERIAL_PREFIX + paintKey + (translucent ? ":translucent" : ":cutout");
    }

    private static void ensureSmoothTextureUploaded(String paintKey, String texHash, boolean translucent) {
        if (BakedPaintTextureCache.contains(paintKey)) return;
        var client = HexieBridges.Client.modelWorkbenchClient();
        if (client == null) return;
        byte[] png = client.getOrRequestBlob(texHash);
        if (png == null || png.length == 0) return;
        try (NativeImage ni = NativeImage.read(new ByteArrayInputStream(png))) {
            int w = ni.getWidth(), h = ni.getHeight();
            if (w <= 0 || h <= 0) return;
            // For opaque/cutout meshes: detect Train Simulator .TgPcDx specular-in-alpha maps (continuous mid-alpha)
            // and force full opacity so StandardGeometry's u_Cutout (tex.a < 0.5 discard) never punches holes in paint.
            // For normal cutout PNGs (wipers, grilles, decals), apply Blockbench's exact alphaTest = 0.05 (a < 13 ? 0 : 255).
            boolean specularAlphaMap = !translucent && isSpecularAlphaMap(ni, w, h);
            ByteBuffer rgba = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int abgr = ni.getPixelRGBA(x, y);
                    int a = (abgr >>> 24) & 0xFF;
                    int outA;
                    if (translucent) {
                        outA = a;
                    } else if (specularAlphaMap) {
                        outA = 255;
                    } else {
                        outA = (a < 13) ? 0 : 255;
                    }
                    rgba.put((byte) (abgr & 0xFF));
                    rgba.put((byte) ((abgr >>> 8) & 0xFF));
                    rgba.put((byte) ((abgr >>> 16) & 0xFF));
                    rgba.put((byte) outA);
                }
            }
            rgba.flip();
            long rev = UPLOADED_TEX_REVS.computeIfAbsent(paintKey, k -> TEX_REV_SEQ.incrementAndGet());
            BakedPaintTextureCache.putOrUpdateSmooth(paintKey, w, h, rgba, rev);
        } catch (Throwable ignored) {}
    }

    /**
     * Detects textures whose PNG alpha channel encodes a continuous specular/glossiness map (e.g. RailWorks /
     * Train Simulator {@code .TgPcDx.png} files) rather than binary cutout transparency.
     */
    private static boolean isSpecularAlphaMap(NativeImage ni, int w, int h) {
        int step = Math.max(1, Math.min(w, h) / 64);
        int total = 0;
        int midAlpha = 0;
        for (int y = 0; y < h; y += step) {
            for (int x = 0; x < w; x += step) {
                int a = (ni.getPixelRGBA(x, y) >>> 24) & 0xFF;
                total++;
                if (a >= 16 && a <= 235) midAlpha++;
            }
        }
        return total > 0 && midAlpha * 4 >= total;
    }

    /** Clean subtle anchor pedestal shown when a newly placed workbench block has no models yet. */
    private static CompiledMesh buildEmptyAnchorMesh() {
        var tris = new ArrayList<CompiledMesh.Tri>();
        int[] fid = {0};
        // Thin base pad + central small blue marker block
        addColorBox(tris, fid, -0.35f, 0.0f, -0.35f, 0.35f, 0.08f, 0.35f, 0xFFD0D8E4);
        addColorBox(tris, fid, -0.18f, 0.08f, -0.18f, 0.18f, 0.44f, 0.18f, 0xFF579EFF);
        return CompiledMesh.of(tris);
    }

    private static void addColorBox(List<CompiledMesh.Tri> out, int[] fid,
                                    float x0, float y0, float z0, float x1, float y1, float z1, int argb) {
        var tmp = new ArrayList<WorkbenchMeshData.Tri>(12);
        WorkbenchMeshData.addBoxQuads(tmp, 0, x0, y0, z0, x1, y1, z1);
        for (var t : tmp) {
            var va = new CompiledMesh.Vertex(new Vec(t.ax(), t.ay(), t.az()), new Vec(t.anx(), t.any(), t.anz()), t.au(), t.av());
            var vb = new CompiledMesh.Vertex(new Vec(t.bx(), t.by(), t.bz()), new Vec(t.bnx(), t.bny(), t.bnz()), t.bu(), t.bv());
            var vc = new CompiledMesh.Vertex(new Vec(t.cx(), t.cy(), t.cz()), new Vec(t.cnx(), t.cny(), t.cnz()), t.cu(), t.cv());
            out.add(new CompiledMesh.Tri(fid[0]++, va, vb, vc, "hexie:color", argb, false));
        }
    }

    private static boolean samePose(Pose a, Pose b) {
        if (a == null || b == null) return false;
        return a.translation().x() == b.translation().x()
                && a.translation().y() == b.translation().y()
                && a.translation().z() == b.translation().z()
                && a.x() == b.x() && a.y() == b.y() && a.z() == b.z() && a.w() == b.w();
    }
}
