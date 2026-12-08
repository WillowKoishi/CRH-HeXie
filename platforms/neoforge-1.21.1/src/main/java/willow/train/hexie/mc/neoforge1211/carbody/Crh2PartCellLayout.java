package willow.train.hexie.mc.neoforge1211.carbody;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.carbody.PartCellLayoutCatalog;

/**
 * Thin Minecraft {@link VoxelShape}/{@link AABB} cache delegating all {@code /data/hexie/crh2a_parts/<model>.json}
 * parsing, cell layout computation, clipping, and hinge/facing transforms to {@link PartCellLayoutCatalog}.
 */
public final class Crh2PartCellLayout {
    private static final Map<String, Crh2PartCellLayout> CACHE = new ConcurrentHashMap<>();

    private final PartCellLayoutCatalog.PartLayout layout;
    private final List<BlockPos> cells;
    private final AABB[] bounds = new AABB[4];
    private final AABB[] rightBounds = new AABB[4];
    private final VoxelShape[][] pieces = new VoxelShape[4][PartCellLayoutCatalog.MAX_PARTS];
    private final VoxelShape[][] rightPieces = new VoxelShape[4][PartCellLayoutCatalog.MAX_PARTS];

    private Crh2PartCellLayout(PartCellLayoutCatalog.PartLayout layout) {
        this.layout = layout;
        this.cells = layout.northCells().stream()
                .map(Crh2PartCellLayout::toBlockPos)
                .toList();

        for (Direction facing : Direction.Plane.HORIZONTAL) {
            int d = facing.get2DDataValue();
            Face face = toFace(facing);
            this.bounds[d] = toMcAabb(layout.bounds(face, false));
            this.rightBounds[d] = toMcAabb(layout.bounds(face, true));
            for (int i = 0; i < PartCellLayoutCatalog.MAX_PARTS; i++) {
                this.pieces[d][i] = toVoxelShape(layout.pieceBoxes(i, face, false));
                this.rightPieces[d][i] = toVoxelShape(layout.pieceBoxes(i, face, true));
            }
        }
    }

    public static Crh2PartCellLayout load(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            return CACHE.computeIfAbsent("__single__",
                    ignored -> new Crh2PartCellLayout(PartCellLayoutCatalog.load(null)));
        }
        return CACHE.computeIfAbsent(modelName,
                name -> new Crh2PartCellLayout(PartCellLayoutCatalog.load(name)));
    }

    public boolean isSide() {
        return layout.side();
    }

    public boolean isRemote() {
        return layout.remote();
    }

    public List<BlockPos> cells() {
        return cells;
    }

    public int partCount() {
        return layout.partCount();
    }

    public BlockPos offset(int partIndex, Direction facing, boolean rightHinge) {
        return toBlockPos(layout.offset(partIndex, toFace(facing), rightHinge));
    }

    public AABB bounds(Direction facing, boolean rightHinge) {
        return (rightHinge ? rightBounds : bounds)[facing.get2DDataValue()];
    }

    /** Returns the exact per-cell clipped {@link VoxelShape} for {@code partIndex} (0..15). */
    public VoxelShape piece(int partIndex, Direction facing, boolean rightHinge) {
        if (partIndex < 0 || partIndex >= PartCellLayoutCatalog.MAX_PARTS) return Shapes.empty();
        VoxelShape s = (rightHinge ? rightPieces : pieces)[facing.get2DDataValue()][partIndex];
        return s == null ? Shapes.empty() : s;
    }

    public static BlockPos rotate(BlockPos p, Direction facing) {
        return toBlockPos(PartCellLayoutCatalog.rotateCell(new Cell(p.getX(), p.getY(), p.getZ()), toFace(facing)));
    }

    public static AABB rotate(AABB b, Direction facing) {
        return toMcAabb(PartCellLayoutCatalog.rotateBox(toCoreAabb(b), toFace(facing)));
    }

    private static VoxelShape toVoxelShape(List<willow.train.hexie.base.spatial.model.AABB> boxes) {
        if (boxes.isEmpty()) return Shapes.empty();
        VoxelShape shape = Shapes.empty();
        for (willow.train.hexie.base.spatial.model.AABB b : boxes) {
            shape = Shapes.or(shape, Shapes.create(toMcAabb(b)));
        }
        return shape.optimize();
    }

    private static BlockPos toBlockPos(Cell c) {
        return new BlockPos(c.x(), c.y(), c.z());
    }

    private static AABB toMcAabb(willow.train.hexie.base.spatial.model.AABB b) {
        return new AABB(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
    }

    private static willow.train.hexie.base.spatial.model.AABB toCoreAabb(AABB b) {
        return new willow.train.hexie.base.spatial.model.AABB(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
    }

    private static Face toFace(Direction facing) {
        return switch (facing) {
            case NORTH -> Face.NORTH;
            case EAST -> Face.EAST;
            case SOUTH -> Face.SOUTH;
            case WEST -> Face.WEST;
            case UP -> Face.UP;
            case DOWN -> Face.DOWN;
        };
    }
}
