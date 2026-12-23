package willow.train.hexie.mc.neoforge1211.render;

import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.RenderKeys;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.neoforge.OpeningCutoutController;
import dev.hexie.renderer.neoforge.OpeningCutoutController.CutCluster;
import dev.hexie.renderer.neoforge.OpeningCutoutController.WindowOpening;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.mc.neoforge1211.compat.SableCompatHooks;
import willow.train.hexie.mc.neoforge1211.host.BlockRenderFrame;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;
import willow.train.hexie.render.OpeningCutoutSubmission;

/** Multi-block world windows and moving cuts, including plots that bypass terrain meshing. */
final class WorldCutClusters {
    private static final long CUT_CLUSTER_GROUP_PREFIX = 0x48584300_00000000L;
    private static final Direction[] FACES = Direction.values();
    private static final InstanceStyle TERRAIN = InstanceStyle.DEFAULT.withShaderParams(-0.18f, 0, 0, 0);
    private static final StructureRevision.ModelRef EMPTY = new StructureRevision.ModelRef("", "", Pose.IDENTITY);
    private final NeoForgeModelMeshCompiler compiler;
    private final LongSupplier revision;
    private final Map<Long, Group> active = new HashMap<>();
    private Set<BlockPos> external = Set.of();
    private List<WindowOpening> submitted = List.of();
    private ClientLevel world;
    private long models, cleared;
    private boolean inputsChanged;
    private Watch watch = new Watch();

    WorldCutClusters(NeoForgeModelMeshCompiler compiler, LongSupplier revision) {
        this.compiler = compiler;
        this.revision = revision;
    }

    private static final class Watch {
        final LongOpenHashSet cells = new LongOpenHashSet();
        final LongOpenHashSet chunks = new LongOpenHashSet();
        final LongOpenHashSet changed = new LongOpenHashSet();
        final LongOpenHashSet reloaded = new LongOpenHashSet();

        void add(BlockPos pos) {
            if (cells.add(pos.asLong())) chunks.add(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
        }

        void host(BlockPos pos) {
            add(pos);
            for (Direction face : FACES) add(pos.relative(face));
        }

        boolean changedAt(BlockPos pos) {
            return changed.contains(pos.asLong()) || reloaded.contains(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
        }

        boolean affects(CutCluster cluster) {
            if (changed.isEmpty() && reloaded.isEmpty()) return false;
            for (BlockPos pos : cluster.cells()) {
                if (changedAt(pos)) return true;
                // Face culling and back-probe materials depend on all six neighbors.
                for (Direction face : FACES) if (changedAt(pos.relative(face))) return true;
            }
            return false;
        }
    }

    // Queue changes against the fully published index, including events arriving during a rebuild.
    synchronized void blockChanged(BlockPos pos) {
        long key = pos.asLong();
        if (watch.cells.contains(key)) watch.changed.add(key);
    }

    synchronized void chunkChanged(long key) {
        if (watch.chunks.contains(key)) watch.reloaded.add(key);
    }

    private static void addCells(Set<BlockPos> out, Set<Cell> cells) {
        if (cells == null) return;
        for (Cell c : cells) if (c != null) out.add(new BlockPos(c.x(), c.y(), c.z()));
    }

    void submit(OpeningCutoutController controller, List<OpeningCutoutSubmission> requests,
                Set<Cell> exclusions, boolean replace) {
        if (controller == null) return;
        if (requests == null) requests = List.of();
        // Most frames only carry train windows. Avoid allocating a world update or clearing the terrain.
        int first = 0;
        if (!replace) {
            while (first < requests.size() && !worldWindow(requests.get(first))) first++;
            if (first == requests.size()) return;
        }
        List<WindowOpening> windows = new ArrayList<>();
        Set<BlockPos> claims = new HashSet<>();
        addCells(claims, exclusions);
        for (int i = first; i < requests.size(); i++) {
            var op = requests.get(i);
            if (!replace && op.ownerGroupId() != 0L) continue;
            if (op.kind() != OpeningCutoutSubmission.CutoutKind.PARAMETRIC_WINDOW) continue;
            windows.add(new WindowOpening(op.openingId(), HexieV3NeoForgeRenderConsumer.toPose(op.placement()),
                    HexieV3NeoForgeRenderConsumer.toVec(op.inwardNormal()), op.parameters()));
            addCells(claims, op.externallyRenderedCuts());
        }
        replace(controller, windows, claims);
    }

    private static boolean worldWindow(OpeningCutoutSubmission op) {
        return op.ownerGroupId() == 0L && op.kind() == OpeningCutoutSubmission.CutoutKind.PARAMETRIC_WINDOW;
    }

    private synchronized void replace(OpeningCutoutController controller, List<WindowOpening> windows, Set<BlockPos> claims) {
        if (windows.equals(controller.snapshotActiveOpenings()) && external.equals(claims)) return;
        external = Set.copyOf(claims);
        // Preserve the current groups' ownership until their replacements are ready.
        for (Group group : active.values()) claims.addAll(group.cluster.cells());
        controller.updateWorldOpenings(windows, claims);
        submitted = controller.snapshotActiveOpenings();
        inputsChanged = true;
    }

    synchronized void sync(OpeningCutoutController controller, ClientLevel level, HexieRenderEngine engine, long clearGen,
                           long modelGen, List<GroupPose> poses, LongOpenHashSet live) {
        if (controller == null) return;
        if (submitted != controller.snapshotActiveOpenings()) {
            // The renderer can clear its controller independently on a dimension change.
            submitted = controller.snapshotActiveOpenings();
            external = Set.of();
            inputsChanged = true;
        }
        boolean reset = world != level || cleared != clearGen || models != modelGen;
        if (reset || inputsChanged || !watch.changed.isEmpty() || !watch.reloaded.isEmpty()) {
            reconcile(controller, level, engine, reset);
            world = level;
            cleared = clearGen;
            models = modelGen;
            inputsChanged = false;
        }
        for (Group group : active.values()) {
            if (live.add(group.pose.groupId())) poses.add(group.pose);
        }
    }

    private void reconcile(OpeningCutoutController controller, ClientLevel level, HexieRenderEngine engine, boolean reset) {
        Watch next = new Watch();
        // A hidden member can resolve to a visible root one or two cells below. Watch raw
        // positions even when all their hosts are air, unloaded or currently single cuts.
        for (BlockPos pos : controller.snapshotCutPositions()) {
            next.add(pos);
            next.add(pos.below());
            next.add(pos.below(2));
        }
        Set<BlockPos> claims = new HashSet<>(external);
        Set<Long> kept = new HashSet<>();
        if (level != null) {
            var clusters = controller.computeConnectedCutClusters(level,
                    pos -> external.contains(pos) || !level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4));
            for (CutCluster cluster : clusters) {
                if (cluster.cells().size() == 1 && cluster.openings().size() == 1
                        && !SableCompatHooks.contains(level, BlockPos.of(cluster.clusterKey()))) continue;
                for (BlockPos host : cluster.cells()) next.host(host);
                long id = groupId(cluster.clusterKey(), kept);
                Group group = active.get(id);
                if (reset || group == null || !group.cluster.equals(cluster) || watch.affects(cluster) || !engine.hasGroup(id)) {
                    group = upload(engine, level, id, cluster);
                    if (group == null) continue;
                    active.put(id, group);
                }
                kept.add(id);
                claims.addAll(cluster.cells());
            }
        }
        removeExcept(engine, kept);
        controller.setExternallyRenderedCuts(claims);
        watch = next;
    }

    private static long groupId(long key, Set<Long> taken) {
        long hash = RenderKeys.nameHash("cut:" + key);
        while (taken.contains(CUT_CLUSTER_GROUP_PREFIX | (hash & 0xFFFFFFFFL))) hash++;
        return CUT_CLUSTER_GROUP_PREFIX | (hash & 0xFFFFFFFFL);
    }

    private record Group(GroupPose pose, String model, CutCluster cluster) {}

    private Group upload(HexieRenderEngine engine, ClientLevel level, long id, CutCluster cluster) {
        BlockPos origin = BlockPos.of(cluster.clusterKey());
        var mesh = compiler.compileWorldClusterHost(level, origin, cluster.cells(), cluster.openings());
        if (mesh.isEmpty()) return null;
        String model = "hexie:cut_cluster:" + Long.toHexString(id);
        engine.registerCompiledModel(model, mesh);

        var frame = NeoForgeWorldRenderBridge.blockFrame(origin);
        boolean fixed = frame == BlockRenderFrame.WORLD;
        var pose = fixed ? new Pose(new Vec(origin.getX(), origin.getY(), origin.getZ()), 0, 0, 0, 1) : Pose.IDENTITY;
        var ref = new StructureRevision.ModelRef(model, "atlas:blocks", pose, TERRAIN);
        var requests = new ArrayList<StructureRevision.OpeningRequest>(cluster.openings().size());
        long rev = revision.getAsLong();
        for (var op : cluster.openings()) {
            Pose cut = op.placement();
            if (!fixed) {
                Vec p = cut.translation();
                cut = new Pose(new Vec(p.x() - origin.getX(), p.y() - origin.getY(), p.z() - origin.getZ()),
                        cut.x(), cut.y(), cut.z(), cut.w(), cut.sx(), cut.sy(), cut.sz(), cut.customLinear());
            }
            requests.add(new StructureRevision.OpeningRequest(ref, cut, op.inwardNormal(),
                    new StructureRevision.AnchorHit(rev, op.openingId(), 0.5, 0.5),
                    StructureRevision.CutMode.ANCHORED_LAYER, Optional.of(""), EMPTY, op.parameters()));
        }
        // Static shadows and region batching use section coordinates with an identity group pose.
        var section = new StructureRevision.Cell(origin.getX() >> 4, origin.getY() >> 4, origin.getZ() >> 4);
        var host = new StructureRevision.SurfaceHostId.World(level.dimension().location().toString(), section);
        engine.structure(new StructureRevision(id, rev, host, List.of(ref), requests, fixed));
        BlockPos local = frame.local(origin);
        Pose placement = fixed ? Pose.IDENTITY : new Pose(new Vec(local.getX(), local.getY(), local.getZ()), 0, 0, 0, 1);
        return new Group(new GroupPose(id, frame.parent(), placement, Optional.empty(), InstanceStyle.DEFAULT), model, cluster);
    }

    private void removeExcept(HexieRenderEngine engine, Set<Long> kept) {
        active.entrySet().removeIf(entry -> {
            if (kept.contains(entry.getKey())) return false;
            if (engine != null) {
                engine.removeGroup(entry.getKey());
                engine.unregisterModel(entry.getValue().model);
            }
            return true;
        });
    }

    synchronized void clear(HexieRenderEngine engine) {
        removeExcept(engine, Set.of());
        external = Set.of();
        submitted = List.of();
        world = null;
        watch = new Watch();
        inputsChanged = false;
    }
}
