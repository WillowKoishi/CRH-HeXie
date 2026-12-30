package willow.train.hexie.mc.neoforge1211.itrains.client;

import dev.hexie.renderer.Bounds;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.EntityBlock;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.PartCatalog.Extension;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad;
import willow.train.hexie.itrains.ITrains3DStageState.StageCell;
import willow.train.hexie.itrains.ITrains3DStageState.StageScene;
import willow.train.hexie.itrains.ITrainsRackLayout;
import willow.train.hexie.mc.neoforge1211.codec.BlockEntityPayloadCodec;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.mc.neoforge1211.custom.client.RackSurfaceSampler;
import willow.train.hexie.mc.neoforge1211.flow.CarriagePreviewWorld;
import willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeModelMeshCompiler;

/** Interior panel triangles in the immutable scene's coordinates, before display rotation or centering. */
final class ITrainsRackSurfaces implements BiFunction<Cell, Face, List<SurfaceQuad>> {
    private record Query(Cell wall, Face front) {}
    private record Panel(Cell cell, CompiledMesh mesh, Bounds bounds, boolean shell) {}

    private final StageScene scene;
    private final Map<Query, List<SurfaceQuad>> cache = new HashMap<>();
    private List<Panel> panels;
    private long generation;

    ITrainsRackSurfaces(StageScene scene) {
        this.scene = scene;
    }

    @Override public List<SurfaceQuad> apply(Cell wall, Face front) {
        if (scene == null || scene.cells().isEmpty() || wall == null || front == null || front.dy() != 0) return List.of();
        var renderer = HexieNeoForgeClientInit.renderConsumer();
        if (renderer == null) return List.of();
        var mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return List.of();
        var compiler = renderer.compiler();
        long revision = compiler.modelGeneration();
        if (panels == null || generation != revision) {
            panels = capture(mc.level, compiler);
            generation = revision;
            cache.clear();
        }
        return cache.computeIfAbsent(new Query(wall, front), this::collect);
    }

    private List<Panel> capture(ClientLevel level, NeoForgeModelMeshCompiler compiler) {
        int x = Integer.MAX_VALUE, y = Integer.MAX_VALUE, z = Integer.MAX_VALUE, top = Integer.MIN_VALUE;
        for (var cell : scene.cells()) {
            var p = cell.localCell();
            x = Math.min(x, p.x());
            y = Math.min(y, p.y());
            z = Math.min(z, p.z());
            top = Math.max(top, p.y());
        }
        Cell origin = new Cell(x, y, z);
        var world = new CarriagePreviewWorld(level, top - y + 1);
        try {
            // Match the stage adapter's neighbour and block-entity initialization order.
            for (var cell : scene.cells()) {
                var state = BlockStateCodec.resolveOrAir(new BlockStateData(cell.blockId(), cell.properties()));
                world.setBlock(relative(cell.localCell(), origin), state, 0);
            }
            for (var cell : scene.cells()) {
                var pos = relative(cell.localCell(), origin);
                var state = world.getBlockState(pos);
                if (!(state.getBlock() instanceof EntityBlock factory)) continue;
                var entity = factory.newBlockEntity(pos, state);
                if (entity == null) continue;
                entity.setLevel(world);
                if (cell.payload() != null) {
                    var tag = BlockEntityPayloadCodec.toCompoundTag(cell.blockId(), cell.payload(), state, pos);
                    if (!tag.isEmpty()) entity.loadWithComponents(tag, world.registryAccess());
                }
                world.setBlockEntity(entity);
            }
            var result = new ArrayList<Panel>();
            for (StageCell cell : scene.cells()) {
                if (!ITrainsRackLayout.support(cell.blockId(), cell.isFreePlace()) || cell.isBogey()
                        || cell.extension() == Extension.FLOOR || cell.extension() == Extension.SKIRT) continue;
                var pos = relative(cell.localCell(), origin);
                var mesh = compiler.resolveWorldBlockMesh(world, pos, world.getBlockState(pos));
                if (mesh == null || mesh.isEmpty()) continue;
                boolean shell = cell.shell() || cell.extension() == Extension.SIDE || cell.extension() == Extension.ROOF;
                mesh.bounds().ifPresent(bounds -> result.add(new Panel(cell.localCell(), mesh, bounds, shell)));
            }
            return List.copyOf(result);
        } finally {
            world.clear();
        }
    }

    private List<SurfaceQuad> collect(Query query) {
        Cell wall = query.wall();
        Face front = query.front();
        var result = new ArrayList<SurfaceQuad>();
        for (var panel : panels) {
            Cell owner = panel.cell();
            int dx = wall.x() - owner.x(), dy = wall.y() - owner.y(), dz = wall.z() - owner.z();
            if (!panel.shell() && dx * front.dx() + dz * front.dz() != 0) continue;
            // Use the mesh extent, not the owner's grid position. A curved roof or a multi-cell
            // panel can reach into this column from a root several blocks away.
            var low = panel.bounds().low();
            var high = panel.bounds().high();
            if (high.y() < dy || low.y() > dy + 1
                    || high.x() < dx - 1.05 * Math.abs(front.dx()) || low.x() > dx + 1 + 1.05 * Math.abs(front.dx())
                    || high.z() < dz - 1.05 * Math.abs(front.dz()) || low.z() > dz + 1 + 1.05 * Math.abs(front.dz())) continue;
            RackSurfaceSampler.collect(panel.mesh(), owner, wall, front, result);
        }
        return List.copyOf(result);
    }

    private static BlockPos relative(Cell p, Cell origin) {
        return new BlockPos(p.x() - origin.x(), p.y() - origin.y(), p.z() - origin.z());
    }

}
