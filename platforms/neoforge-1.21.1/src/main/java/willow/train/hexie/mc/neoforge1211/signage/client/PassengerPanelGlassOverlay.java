package willow.train.hexie.mc.neoforge1211.signage.client;

import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.LightState;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ProceduralDeform;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.mc.neoforge1211.render.HexieV3NeoForgeRenderConsumer;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeModelMeshCompiler;
import willow.train.hexie.render.RenderPose;

/**
 * Unified GPU-MDI renderer for electronic passenger display cover glass (static world blocks and
 * moving carriages). Registers one shared {@link CompiledMesh} per unique {@link BlockState} and
 * submits {@link StructureRevision.ModelRef}s directly into {@link HexieRenderEngine}'s translucent
 * MDI pass, where {@code BLOCK_ATLAS} cover glass buckets are deterministically ordered strictly
 * AFTER LED {@code VectorSurface} buckets (depth-test ON, depth-write OFF) — eliminating the legacy
 * Vanilla {@code AFTER_TRANSLUCENT_BLOCKS} {@code VertexConsumer} / {@code putBulkData} pass completely.
 */
public final class PassengerPanelGlassOverlay {
    private static final String HOST_PROVIDER_ID = "hexie:panel_glass_mdi";
    private static final String MATERIAL_TRANSLUCENT = "atlas:blocks:translucent";
    private static final long GROUP_STATIC_GLASS = 0x48585047_00000001L;
    private static final long GROUP_MOVING_PREFIX = 0x48585048_00000000L;

    public record StaticEntry(BlockPos pos, BlockState state) {}

    public record MovingCell(Cell cell, BlockState state) {}

    public record MovingCarriage(UUID carriageId, long bodyGroupId, List<MovingCell> cells) {}

    private static final class CachedGlassModel {
        final String modelKey;
        final CompiledMesh mesh;
        long registeredClearGen = Long.MIN_VALUE;

        CachedGlassModel(String modelKey, CompiledMesh mesh) {
            this.modelKey = modelKey;
            this.mesh = mesh;
        }
    }

    private static volatile List<StaticEntry> staticEntries = List.of();
    private static volatile Function<Float, List<MovingCarriage>> movingSupplier = pt -> List.of();
    private static volatile boolean registered;

    // Shared compiled glass mesh per BlockState (compiled ONCE per unique state across world + all trains).
    private static final Map<BlockState, CachedGlassModel> GLASS_MESH_CACHE = new ConcurrentHashMap<>(64);
    private static long lastEngineClearGen = Long.MIN_VALUE;

    // Uploaded static world glass group tracking (zero per-frame rebuild when staticEntries unchanged).
    private static List<StaticEntry> uploadedStaticRef;
    private static boolean staticGroupUploaded;
    private static long staticRevCounter = 1L;
    private static final GroupPose STATIC_IDENTITY_POSE = new GroupPose(
            GROUP_STATIC_GLASS, GroupPose.ROOT, Pose.IDENTITY, Optional.empty(), InstanceStyle.DEFAULT);

    // Uploaded moving carriage glass groups keyed by carriage UUID (rebuilt ONLY when cell list ref changes).
    private static final class UploadedCarGlass {
        final long groupId;
        final long bodyGroupId;
        final GroupPose childIdentityPose;
        List<MovingCell> lastCellsRef;
        long rev = 1L;

        UploadedCarGlass(long groupId, long bodyGroupId) {
            this.groupId = groupId;
            this.bodyGroupId = bodyGroupId;
            this.childIdentityPose = new GroupPose(
                    groupId, bodyGroupId, Pose.IDENTITY, Optional.empty(), InstanceStyle.DEFAULT);
        }
    }

    private static final Map<UUID, UploadedCarGlass> MOVING_GROUPS = new HashMap<>(32);
    private static final Set<UUID> SEEN_MOVING_SCRATCH = new HashSet<>(32);

    private PassengerPanelGlassOverlay() {}

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        ClientRenderState.registerHostProvider(HOST_PROVIDER_ID, PassengerPanelGlassOverlay::collectHostFrame);
    }

    public static void updateStaticEntries(List<StaticEntry> entries) {
        staticEntries = entries == null || entries.isEmpty() ? List.of() : List.copyOf(entries);
    }

    public static void setMovingSupplier(Function<Float, List<MovingCarriage>> supplier) {
        movingSupplier = supplier == null ? pt -> List.of() : supplier;
    }

    public static void onResourceReload() {
        GLASS_MESH_CACHE.clear();
        uploadedStaticRef = null;
        for (UploadedCarGlass u : MOVING_GROUPS.values()) {
            u.lastCellsRef = null;
        }
    }

    public static void clear() {
        staticEntries = List.of();
        GLASS_MESH_CACHE.clear();
        HexieRenderEngine eng = ClientRenderState.demo != null ? ClientRenderState.engine() : null;
        if (eng != null) {
            if (staticGroupUploaded) {
                eng.removeGroup(GROUP_STATIC_GLASS);
            }
            for (UploadedCarGlass u : MOVING_GROUPS.values()) {
                eng.removeGroup(u.groupId);
            }
        }
        uploadedStaticRef = null;
        staticGroupUploaded = false;
        MOVING_GROUPS.clear();
    }

    private static String ensureGlassModelRegistered(HexieRenderEngine engine, long clearGen, BlockState state) {
        if (state == null) return null;
        CachedGlassModel cached = GLASS_MESH_CACHE.get(state);
        if (cached == null) {
            List<BakedQuad> quads = PassengerPanelModels.glass(state);
            CompiledMesh built = quads.isEmpty()
                    ? CompiledMesh.EMPTY
                    : NeoForgeModelMeshCompiler.compileBakedQuads(quads, MATERIAL_TRANSLUCENT, true);
            String key = "hexie:panel_glass:" + Block.getId(state);
            cached = new CachedGlassModel(key, built);
            GLASS_MESH_CACHE.put(state, cached);
        }
        if (cached.mesh.isEmpty()) return null;
        if (cached.registeredClearGen != clearGen) {
            engine.registerCompiledModel(cached.modelKey, cached.mesh);
            cached.registeredClearGen = clearGen;
        }
        return cached.modelKey;
    }

    private static long movingGroupId(UUID carId) {
        long h = carId.getMostSignificantBits() ^ Long.rotateLeft(carId.getLeastSignificantBits(), 17);
        return GROUP_MOVING_PREFIX | (h & 0x0000_0000_FFFF_FFFFL);
    }

    private static void collectHostFrame(long frameId, float partialTick,
                                         List<GroupPose> outPoses,
                                         List<ProceduralDeform> outDeforms,
                                         List<LightState> outLights) {
        if (ClientRenderState.demo == null) return;
        HexieRenderEngine engine = ClientRenderState.engine();
        if (engine == null) return;

        long clearGen = engine.clearGeneration();
        if (clearGen != lastEngineClearGen) {
            lastEngineClearGen = clearGen;
            uploadedStaticRef = null;
            staticGroupUploaded = false;
            for (UploadedCarGlass u : MOVING_GROUPS.values()) {
                u.lastCellsRef = null;
            }
        }

        // 1. Static world display cover glass (uploaded ONCE per staticEntries change; zero per-frame work!)
        List<StaticEntry> statics = staticEntries;
        if (statics != uploadedStaticRef) {
            uploadedStaticRef = statics;
            if (statics.isEmpty()) {
                if (staticGroupUploaded) {
                    engine.removeGroup(GROUP_STATIC_GLASS);
                    staticGroupUploaded = false;
                }
            } else {
                List<StructureRevision.ModelRef> refs = new ArrayList<>(statics.size());
                for (int i = 0, n = statics.size(); i < n; i++) {
                    StaticEntry e = statics.get(i);
                    String modelKey = ensureGlassModelRegistered(engine, clearGen, e.state());
                    if (modelKey == null) continue;
                    BlockPos p = e.pos();
                    refs.add(new StructureRevision.ModelRef(
                            modelKey,
                            MATERIAL_TRANSLUCENT,
                            new Pose(new Vec(p.getX(), p.getY(), p.getZ()), 0, 0, 0, 1),
                            InstanceStyle.DEFAULT));
                }
                if (refs.isEmpty()) {
                    if (staticGroupUploaded) {
                        engine.removeGroup(GROUP_STATIC_GLASS);
                        staticGroupUploaded = false;
                    }
                } else {
                    var rev = new StructureRevision(
                            GROUP_STATIC_GLASS,
                            ++staticRevCounter,
                            new StructureRevision.SurfaceHostId.World(
                                    "minecraft:overworld", new StructureRevision.Cell(0, 0, 0)),
                            refs,
                            List.of(),
                            true);
                    engine.structure(rev);
                    staticGroupUploaded = true;
                }
            }
        }
        if (staticGroupUploaded) {
            outPoses.add(STATIC_IDENTITY_POSE);
        }

        // 2. Moving carriage display cover glass (structure uploaded ONCE per carriage contentRevision; 1 GroupPose/carriage/frame!)
        List<MovingCarriage> movings = movingSupplier.apply(partialTick);
        SEEN_MOVING_SCRATCH.clear();
        if (movings != null && !movings.isEmpty()) {
            for (int c = 0, cn = movings.size(); c < cn; c++) {
                MovingCarriage car = movings.get(c);
                List<MovingCell> cells = car.cells();
                if (cells == null || cells.isEmpty()) continue;
                UUID carId = car.carriageId();
                SEEN_MOVING_SCRATCH.add(carId);
                UploadedCarGlass ug = MOVING_GROUPS.get(carId);
                if (ug == null) {
                    ug = new UploadedCarGlass(movingGroupId(carId), car.bodyGroupId());
                    MOVING_GROUPS.put(carId, ug);
                }
                if (ug.lastCellsRef != cells) {
                    List<StructureRevision.ModelRef> refs = new ArrayList<>(cells.size());
                    for (int i = 0, n = cells.size(); i < n; i++) {
                        MovingCell mc = cells.get(i);
                        String modelKey = ensureGlassModelRegistered(engine, clearGen, mc.state());
                        if (modelKey == null) continue;
                        Cell cell = mc.cell();
                        refs.add(new StructureRevision.ModelRef(
                                modelKey,
                                MATERIAL_TRANSLUCENT,
                                new Pose(new Vec(cell.x(), cell.y(), cell.z()), 0, 0, 0, 1),
                                InstanceStyle.DEFAULT));
                    }
                    ug.lastCellsRef = cells;
                    if (!refs.isEmpty()) {
                        var rev = new StructureRevision(
                                ug.groupId,
                                ++ug.rev,
                                new StructureRevision.SurfaceHostId.Carriage(
                                        carId, new StructureRevision.Cell(0, 0, 0)),
                                refs,
                                List.of(),
                                false);
                        engine.structure(rev);
                    }
                }
                // Attached directly as a rigid child of bodyGroupId so HexieRenderEngine interpolates
                // the carriage ONCE (zero 240FPS ORCHESTRATOR_LOCK / pose re-interpolation / GroupPose alloc)!
                if (engine.hasGroup(ug.bodyGroupId)) {
                    outPoses.add(ug.childIdentityPose);
                }
            }
        }
        if (!MOVING_GROUPS.isEmpty() && SEEN_MOVING_SCRATCH.size() < MOVING_GROUPS.size()) {
            var it = MOVING_GROUPS.entrySet().iterator();
            while (it.hasNext()) {
                var e = it.next();
                if (!SEEN_MOVING_SCRATCH.contains(e.getKey())) {
                    engine.removeGroup(e.getValue().groupId);
                    it.remove();
                }
            }
        }
    }
}
