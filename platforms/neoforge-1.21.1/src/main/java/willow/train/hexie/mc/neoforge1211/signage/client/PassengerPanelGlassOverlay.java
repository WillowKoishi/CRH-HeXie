package willow.train.hexie.mc.neoforge1211.signage.client;

import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.LightState;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.ProceduralDeform;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.StructureRevision.ModelRef;
import dev.hexie.renderer.StructureRevision.SurfaceHostId;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.neoforge.PanelGlassRenderType;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.animation.graph.ActionGroupId;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.mc.neoforge1211.host.BlockRenderFrame;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeModelMeshCompiler;

/**
 * Static and moving passenger displays share one cover mesh per block state. The dedicated
 * material keeps the cover separate from ordinary windows in the Iris and fallback batches.
 */
public final class PassengerPanelGlassOverlay {
    private static final String HOST_PROVIDER_ID = "hexie:panel_glass_mdi";
    private static final long GROUP_STATIC_GLASS = 0x48585047_00000001L;
    private static final StructureRevision.Cell ORIGIN = new StructureRevision.Cell(0, 0, 0);

    public record StaticEntry(BlockPos pos, BlockState state) {
        public StaticEntry { pos = pos.immutable(); }
    }

    public record MovingCell(Cell cell, BlockState state) {}

    public record MovingCarriage(UUID carriageId, long bodyGroupId, List<MovingCell> cells) {
        public MovingCarriage { cells = cells == null ? List.of() : List.copyOf(cells); }
    }

    private static volatile Map<Long, List<StaticEntry>> blockGroups = Map.of();
    private static volatile Function<Float, List<MovingCarriage>> movingSupplier = pt -> List.of();
    private static boolean registered;
    private static Scene scene;

    private PassengerPanelGlassOverlay() {}

    public static synchronized void register() {
        if (registered) return;
        registered = true;
        ClientRenderState.registerHostProvider(HOST_PROVIDER_ID, PassengerPanelGlassOverlay::collectHostFrame);
    }

    public static void updateStaticEntries(List<StaticEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            blockGroups = Map.of();
            return;
        }
        var groups = new LinkedHashMap<Long, List<StaticEntry>>();
        for (StaticEntry entry : entries) {
            var frame = NeoForgeWorldRenderBridge.blockFrame(entry.pos());
            groups.computeIfAbsent(frame.parent(), ignored -> new ArrayList<>()).add(
                    frame == BlockRenderFrame.WORLD ? entry : new StaticEntry(frame.local(entry.pos()), entry.state()));
        }
        var previous = blockGroups;
        groups.replaceAll((parent, cells) -> {
            var old = previous.get(parent);
            return cells.equals(old) ? old : cells;
        });
        blockGroups = groups;
    }

    public static void setMovingSupplier(Function<Float, List<MovingCarriage>> supplier) {
        movingSupplier = supplier == null ? pt -> List.of() : supplier;
    }

    public static void onResourceReload() {
        if (scene != null) scene.release();
        scene = null;
    }

    public static void clear() {
        blockGroups = Map.of();
        onResourceReload();
    }

    private static void collectHostFrame(long frameId, float partialTick, List<GroupPose> poses,
                                         List<ProceduralDeform> deforms, List<LightState> lights) {
        var demo = ClientRenderState.demo;
        if (demo == null) return;
        var engine = demo.engine();
        if (scene == null || scene.engine != engine || scene.generation != engine.clearGeneration()) {
            if (scene != null) scene.release();
            scene = new Scene(engine);
        }
        scene.collectBlocks(blockGroups, poses);
        scene.collectMoving(movingSupplier.apply(partialTick), poses);
    }

    private record Model(String key, CompiledMesh mesh) {}

    /** One engine owns the uploaded groups and model bindings until a clear or a resource reload. */
    private static final class Scene {
        final HexieRenderEngine engine;
        final long generation;
        final SurfaceHostId.World blockHost;
        final Map<Long, GlassGroup<StaticEntry>> blocks = new HashMap<>();
        private final List<GroupPose> blockPoses = new ArrayList<>();
        private Map<Long, List<StaticEntry>> uploaded = Map.of();
        private long nextBlockGroup = GROUP_STATIC_GLASS;
        private final Map<BlockState, Model> models = new HashMap<>();
        private final Map<UUID, GlassGroup<MovingCell>> moving = new HashMap<>();
        private long pass;

        Scene(HexieRenderEngine engine) {
            this.engine = engine;
            generation = engine.clearGeneration();
            var level = Minecraft.getInstance().level;
            String dimension = level == null ? "minecraft:overworld" : level.dimension().location().toString();
            blockHost = new SurfaceHostId.World(dimension, ORIGIN);
        }

        void collectBlocks(Map<Long, List<StaticEntry>> groups, List<GroupPose> poses) {
            if (uploaded != groups) {
                blocks.entrySet().removeIf(e -> {
                    if (groups.containsKey(e.getKey())) return false;
                    e.getValue().remove();
                    return true;
                });
                blockPoses.clear();
                groups.forEach((parent, cells) -> {
                    var group = blocks.computeIfAbsent(parent, key -> new GlassGroup<>(nextBlockGroup++, blockHost, entry -> {
                        var p = entry.pos();
                        return model(entry.state(), p.getX(), p.getY(), p.getZ());
                    }));
                    group.collect(cells, parent, blockPoses);
                });
                uploaded = groups;
            }
            // Only the parent poses move between edits. A renderer clear creates a fresh Scene.
            for (int i = 0; i < blockPoses.size(); i++) poses.add(blockPoses.get(i));
        }

        private GlassGroup<MovingCell> newCarriage(UUID id) {
            long groupId = ActionGroupId.forMovingPart(id, "passenger_panel_glass");
            return new GlassGroup<>(groupId, new SurfaceHostId.Carriage(id, ORIGIN), entry -> {
                var cell = entry.cell();
                return model(entry.state(), cell.x(), cell.y(), cell.z());
            });
        }

        void collectMoving(List<MovingCarriage> cars, List<GroupPose> poses) {
            pass++;
            int count = 0;
            if (cars != null) {
                for (var car : cars) {
                    if (car.cells().isEmpty()) continue;
                    var group = moving.computeIfAbsent(car.carriageId(), this::newCarriage);
                    if (group.seen == pass) continue;
                    group.seen = pass;
                    group.collect(car.cells(), car.bodyGroupId(), poses);
                    count++;
                }
            }
            if (count == moving.size()) return;
            moving.values().removeIf(group -> {
                if (group.seen == pass) return false;
                group.remove();
                return true;
            });
        }

        private ModelRef model(BlockState state, int x, int y, int z) {
            if (state == null) return null;
            var model = models.computeIfAbsent(state, this::compile);
            if (model.mesh.isEmpty()) return null;
            return new ModelRef(model.key, PanelGlassRenderType.MATERIAL, new Pose(new Vec(x, y, z), 0, 0, 0, 1));
        }

        private Model compile(BlockState state) {
            var quads = PassengerPanelModels.glass(state);
            var mesh = quads.isEmpty() ? CompiledMesh.EMPTY
                    : NeoForgeModelMeshCompiler.compileBakedQuads(quads, PanelGlassRenderType.MATERIAL, true);
            String key = "hexie:panel_glass:" + Block.getId(state);
            if (!mesh.isEmpty()) engine.registerCompiledModel(key, mesh);
            return new Model(key, mesh);
        }

        void release() {
            blocks.values().forEach(GlassGroup::remove);
            moving.values().forEach(GlassGroup::remove);
            for (var model : models.values()) {
                if (engine.compiledModel(model.key).orElse(null) == model.mesh) {
                    engine.registerCompiledModel(model.key, null);
                }
            }
        }

        /** A parent change only moves the cover. A geometry change must replace or remove it. */
        private final class GlassGroup<T> {
            private final long id;
            private final SurfaceHostId host;
            private final Function<T, ModelRef> toModel;
            private List<T> uploaded;
            private long revision;
            private GroupPose pose;
            private boolean present;
            private long seen;

            GlassGroup(long id, SurfaceHostId host, Function<T, ModelRef> toModel) {
                this.id = id;
                this.host = host;
                this.toModel = toModel;
            }

            void collect(List<T> cells, long parent, List<GroupPose> poses) {
                if (uploaded != cells || present && !engine.hasGroup(id)) {
                    var refs = new ArrayList<ModelRef>(cells.size());
                    for (T cell : cells) {
                        ModelRef ref = toModel.apply(cell);
                        if (ref != null) refs.add(ref);
                    }
                    if (refs.isEmpty()) {
                        remove();
                    } else {
                        engine.structure(new StructureRevision(id, ++revision, host, refs, List.of(),
                                parent == GroupPose.ROOT));
                        present = true;
                    }
                    uploaded = cells;
                }
                if (!present || host instanceof SurfaceHostId.Carriage && !engine.hasGroup(parent)) return;
                if (pose == null || pose.attachParentId() != parent) {
                    pose = new GroupPose(id, parent, Pose.IDENTITY, Optional.empty());
                }
                poses.add(pose);
            }

            void remove() {
                if (present) engine.removeGroup(id);
                present = false;
            }
        }
    }
}
