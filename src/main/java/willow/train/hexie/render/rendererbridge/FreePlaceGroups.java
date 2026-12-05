package willow.train.hexie.render.rendererbridge;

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
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Quaterniond;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.freeplace.FreePlaceModel;
import willow.train.hexie.mc.client.renderbridge.RenderBridge;

/**
 * Routes Free Place (随心放) blocks into {@link HexieRenderEngine}:
 * - Compiles each catalog {@link FreePlaceModel}'s existing Block BakedModel once (centered at origin).
 * - Places transformed instances into chunk-batched groups for static world blocks, and exposes
 *   shared mesh-building helpers for assembled Create contraptions in {@link CreateContraptionGroups}.
 */
final class FreePlaceGroups {
    static final ResourceLocation FREE_PLACE_BLOCK_ID = HexieConstants.asResource("free_place");

    private static final long WORLD_FP_GROUP_PREFIX = 0x48584600_00000000L; // "HXF\0"
    private static final AtomicLong NEXT_WORLD_GROUP_ID = new AtomicLong(WORLD_FP_GROUP_PREFIX + 1L);
    private static final Pose CENTER_OFFSET = new Pose(new Vec(-0.5, -0.5, -0.5), 0, 0, 0, 1);

    private static final Map<FreePlaceModel, CompiledMesh> CENTERED_MODEL_CACHE = new ConcurrentHashMap<>();

    record Placement(BlockPos pos, FreePlaceConfig config) {
        long signature() {
            long h = 17L;
            h = h * 31L + pos.asLong();
            h = h * 31L + config.hashCode();
            return h;
        }
    }

    private static final class WorldChunkGroup {
        long groupId;
        String geomId;
        CompiledMesh mesh;
        StructureRevision revision;
        long sig = Long.MIN_VALUE;
        final Set<BlockPos> publishedPositions = new HashSet<>();
    }

    private static final Map<BlockPos, Placement> TRACKED_WORLD = new ConcurrentHashMap<>();
    private static final Map<Long, WorldChunkGroup> WORLD_CHUNKS = new ConcurrentHashMap<>();
    private static final java.util.IdentityHashMap<BlockEntity, FreePlaceConfig> FAST_SKIP_FP = new java.util.IdentityHashMap<>(128);
    private static long fastSkipClearGen = Long.MIN_VALUE;
    private static ClientLevel fastSkipLevel;
    private static volatile boolean worldDirty = false;
    private static long lastWorldScanTick = Long.MIN_VALUE;

    private FreePlaceGroups() {}

    static boolean handleRender(FreePlaceBlockEntityView view) {
        HexieRenderEngine engine = safeEngine();
        if (engine == null) return false;
        BlockEntity be = view.asBlockEntity();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return false;
        long clearGen = engine.clearGeneration();
        if (fastSkipClearGen != clearGen || fastSkipLevel != mc.level) {
            FAST_SKIP_FP.clear();
            fastSkipClearGen = clearGen;
            fastSkipLevel = mc.level;
        }
        FreePlaceConfig cfg = view.config();
        if (!be.isRemoved()) {
            FreePlaceConfig cachedCfg = FAST_SKIP_FP.get(be);
            if (cachedCfg != null && cachedCfg.equals(cfg)) {
                return true;
            }
        }
        Level level = be.getLevel();

        boolean isRealWorld = (level == mc.level) && (mc.level.getBlockEntity(be.getBlockPos()) == be);
        if (!isRealWorld) {
            if (net.neoforged.fml.ModList.get().isLoaded("create") && CreateContraptionGroups.isFreePlaceManaged(engine, be)) {
                if (!be.isRemoved() && cfg != null) FAST_SKIP_FP.put(be, cfg);
                return true;
            }
            return false;
        }

        BlockPos pos = be.getBlockPos().immutable();
        Placement placement = new Placement(pos, cfg);
        Placement prev = TRACKED_WORLD.put(pos, placement);
        if (!placement.equals(prev)) {
            FAST_SKIP_FP.remove(be);
            worldDirty = true;
            return false;
        }

        long ck = chunkKey(pos.getX() >> 4, pos.getZ() >> 4);
        WorldChunkGroup group = WORLD_CHUNKS.get(ck);
        if (group == null || group.groupId == 0L || !group.publishedPositions.contains(pos)) {
            return false;
        }
        var snap = engine.snapshot();
        if (snap != null && snap.sections().containsKey(group.groupId) && snap.world().containsKey(group.groupId)) {
            if (!be.isRemoved() && cfg != null) {
                FAST_SKIP_FP.put(be, cfg);
                ClientRenderState.markFastSkipWorldBe(be);
            }
            return true;
        }
        return false;
    }

    static void collectHostFrame(ClientLevel level, HexieRenderEngine engine, List<GroupPose> poses) {
        if (level == null || engine == null) return;
        if (TRACKED_WORLD.isEmpty() && WORLD_CHUNKS.isEmpty()) return;

        long tick = level.getGameTime();
        if (worldDirty || Math.abs(tick - lastWorldScanTick) >= 10L) {
            lastWorldScanTick = tick;
            worldDirty = false;
            syncWorldChunks(level, engine);
        }

        for (WorldChunkGroup g : WORLD_CHUNKS.values()) {
            if (g.groupId == 0L || g.revision == null) continue;
            if (!engine.hasGroup(g.groupId) && g.geomId != null && g.mesh != null) {
                engine.registerCompiledModel(g.geomId, g.mesh);
                engine.structure(g.revision);
            }
            poses.add(new GroupPose(g.groupId, GroupPose.ROOT, Pose.IDENTITY, Optional.empty()));
        }
    }

    private static void syncWorldChunks(ClientLevel level, HexieRenderEngine engine) {
        var byChunk = new HashMap<Long, List<Placement>>();
        var it = TRACKED_WORLD.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            BlockPos pos = e.getKey();
            int cx = pos.getX() >> 4;
            int cz = pos.getZ() >> 4;
            if (!level.hasChunk(cx, cz)) {
                it.remove();
                continue;
            }
            BlockEntity be = level.getBlockEntity(pos);
            if (!(be instanceof FreePlaceBlockEntityView view) || be.isRemoved()) {
                it.remove();
                continue;
            }
            Placement live = new Placement(pos, view.config());
            e.setValue(live);
            byChunk.computeIfAbsent(chunkKey(cx, cz), k -> new ArrayList<>(4)).add(live);
        }

        RenderBridge bridge = ClientRenderState.bridge();
        String dim = level.dimension().location().toString();

        for (var e : byChunk.entrySet()) {
            long ck = e.getKey();
            List<Placement> items = e.getValue();
            items.sort(Comparator.comparingLong(p -> p.pos().asLong()));
            long sig = computeSignature(items);

            WorldChunkGroup group = WORLD_CHUNKS.get(ck);
            if (group != null && group.sig == sig && group.groupId != 0L && engine.hasGroup(group.groupId)) {
                continue;
            }

            CompiledMesh mesh = buildMesh(items);
            if (mesh.isEmpty()) continue;

            int cx = (int) (ck >> 32);
            int cz = (int) ck;
            if (group == null) {
                group = new WorldChunkGroup();
                group.groupId = NEXT_WORLD_GROUP_ID.getAndIncrement();
                group.geomId = "hexie:free_place_world_" + cx + "_" + cz;
                WORLD_CHUNKS.put(ck, group);
            }
            engine.registerCompiledModel(group.geomId, mesh);
            ModelRef ref = new ModelRef(group.geomId, "atlas:blocks", Pose.IDENTITY);
            StructureRevision rev = new StructureRevision(
                    group.groupId,
                    HexieRendererAdapter.nextRevision(),
                    new SurfaceHostId.World(dim, new Cell(cx, 0, cz)),
                    List.of(ref),
                    List.of());
            bridge.structure(rev);
            group.mesh = mesh;
            group.revision = rev;
            group.sig = sig;
            group.publishedPositions.clear();
            for (Placement p : items) {
                group.publishedPositions.add(p.pos());
            }
        }

        var chunkIt = WORLD_CHUNKS.entrySet().iterator();
        while (chunkIt.hasNext()) {
            var e = chunkIt.next();
            if (byChunk.containsKey(e.getKey())) continue;
            WorldChunkGroup g = e.getValue();
            if (g.groupId != 0L) engine.removeGroup(g.groupId);
            if (g.geomId != null) engine.unregisterModel(g.geomId);
            chunkIt.remove();
        }
    }

    static long computeSignature(List<Placement> items) {
        long h = 17L;
        for (Placement p : items) {
            h = h * 31L + p.signature();
        }
        return h;
    }

    static CompiledMesh buildMesh(List<Placement> items) {
        if (items == null || items.isEmpty()) return CompiledMesh.EMPTY;
        var parts = new ArrayList<CompiledMesh>(items.size());
        for (Placement item : items) {
            CompiledMesh centered = centeredModel(item.config().model());
            if (centered.isEmpty()) continue;
            FreePlaceConfig cfg = item.config();
            Quaterniond q = new Quaterniond().rotationYXZ(
                    Math.toRadians(-cfg.yaw()),
                    Math.toRadians(cfg.pitch()),
                    Math.toRadians(cfg.roll()));
            Pose pose = new Pose(
                    new Vec(item.pos().getX() + 0.5 + cfg.offsetX(),
                            item.pos().getY() + 0.5 + cfg.offsetY(),
                            item.pos().getZ() + 0.5 + cfg.offsetZ()),
                    q.x, q.y, q.z, q.w);
            parts.add(centered.transform(pose));
        }
        return parts.isEmpty() ? CompiledMesh.EMPTY : CompiledMesh.merge(parts);
    }

    private static CompiledMesh centeredModel(FreePlaceModel model) {
        return CENTERED_MODEL_CACHE.computeIfAbsent(model, m -> {
            Block targetBlock = BuiltInRegistries.BLOCK.get(m.blockId());
            if (targetBlock == Blocks.AIR) return CompiledMesh.EMPTY;
            BlockState targetState = targetBlock.defaultBlockState();
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) return CompiledMesh.EMPTY;
            BakedModel baked = mc.getBlockRenderer().getBlockModel(targetState);
            CompiledMesh compiled = BakedModelMeshCompiler.compileBlockStateModel(baked, targetState);
            return compiled.isEmpty() ? CompiledMesh.EMPTY : compiled.transform(CENTER_OFFSET);
        });
    }

    private static long chunkKey(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }

    static void onLevelUnload(HexieRenderEngine engine) {
        if (engine != null) {
            for (WorldChunkGroup g : WORLD_CHUNKS.values()) {
                if (g.groupId != 0L) engine.removeGroup(g.groupId);
                if (g.geomId != null) engine.unregisterModel(g.geomId);
            }
        }
        WORLD_CHUNKS.clear();
        TRACKED_WORLD.clear();
        FAST_SKIP_FP.clear();
        fastSkipLevel = null;
        fastSkipClearGen = Long.MIN_VALUE;
        CENTERED_MODEL_CACHE.clear();
        worldDirty = false;
        lastWorldScanTick = Long.MIN_VALUE;
    }

    private static HexieRenderEngine safeEngine() {
        return ClientRenderState.demo != null ? ClientRenderState.engine() : null;
    }
}
