package willow.train.hexie.mc.neoforge1211.station;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.mc.neoforge1211.carbody.HorizontalBlockBase;
import willow.train.hexie.mc.neoforge1211.carbody.SideMirrorBlockBase;
import willow.train.hexie.station.facilities.FacilityShapeCatalog;

/** Cached MC 1.21.1 VoxelShapes backed by {@link FacilityShapeCatalog}. */
public final class FacilityCollision {
    private record ShapeKey(String key, Direction facing, int variant, boolean open) {}
    private static final ConcurrentHashMap<ShapeKey, VoxelShape> CACHE = new ConcurrentHashMap<>();

    private FacilityCollision() {}

    private static VoxelShape cached(String key, Direction facing, int variant, boolean open) {
        return CACHE.computeIfAbsent(new ShapeKey(key, facing, variant, open),
                k -> toVoxelShape(FacilityShapeCatalog.shapeBoxes(k.key(), toFace(k.facing()), k.variant(), k.open())));
    }

    private static VoxelShape toVoxelShape(List<FacilityShapeCatalog.Box6> boxes) {
        if (boxes.isEmpty()) return Shapes.empty();
        if (boxes.size() == 1) {
            var b = boxes.get(0);
            return Block.box(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
        }
        VoxelShape shape = Shapes.empty();
        for (var b : boxes) shape = Shapes.or(shape, Block.box(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ()));
        return shape;
    }

    private static Face toFace(Direction dir) {
        return switch (dir) {
            case NORTH -> Face.NORTH;
            case SOUTH -> Face.SOUTH;
            case WEST -> Face.WEST;
            default -> Face.EAST;
        };
    }

    public static final class ForAngleBlock22 {
        public static VoxelShape getShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
            return cached(FacilityShapeCatalog.KEY_ANGLE_BLOCK_22, s.getValue(HorizontalBlockBase.FACING), 0, false);
        }
    }

    public static final class ForCeilingShelfBlock {
        public static VoxelShape getShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
            return cached(FacilityShapeCatalog.KEY_CEILING_SHELF, Direction.NORTH, 0, false);
        }
    }

    public static final class ForElectricFenceDoor {
        public static VoxelShape getShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
            return cached(FacilityShapeCatalog.KEY_ELECTRIC_FENCE_DOOR, Direction.NORTH, 0, s.getValue(ElectricFenceDoor.OPEN));
        }
    }

    public static final class ForElectricFenceWall {
        public static VoxelShape getShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
            return cached(FacilityShapeCatalog.KEY_ELECTRIC_FENCE_WALL, Direction.NORTH, 0, false);
        }
    }

    public static final class ForGreenInsulationFenceBlock {
        public static VoxelShape getShape(int variantType, BlockState s) {
            return cached(FacilityShapeCatalog.KEY_GREEN_FENCE, s.getValue(SideMirrorBlockBase.FACING),
                    variantType, s.getValue(SideMirrorBlockBase.HINGE) == DoorHingeSide.RIGHT);
        }
    }

    public static final class ForThinPanelBlock {
        private final VoxelShape[] shapes = new VoxelShape[4];

        public ForThinPanelBlock(double thickness) {
            for (Direction d : Direction.Plane.HORIZONTAL) {
                shapes[d.get2DDataValue()] = toVoxelShape(FacilityShapeCatalog.thinPanel(thickness, toFace(d)));
            }
        }

        public VoxelShape getShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
            return shapes[Math.max(0, s.getValue(HorizontalBlockBase.FACING).get2DDataValue())];
        }
    }

    public static final class ForTicketVendorBlock {
        public static VoxelShape getShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
            return cached(FacilityShapeCatalog.KEY_TICKET_VENDOR, Direction.NORTH, 0, false);
        }
    }

    public static final class ForTurnstileBlock {
        public static VoxelShape getCollisionShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
            return cached(FacilityShapeCatalog.KEY_TURNSTILE, s.getValue(TurnstileBlock.FACING), 0, s.getValue(TurnstileBlock.OPEN));
        }

        public static VoxelShape getShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
            return cached(FacilityShapeCatalog.KEY_TURNSTILE, s.getValue(TurnstileBlock.FACING), 0, true);
        }
    }

    public static final class ForTurnstileCRBlock {
        public static VoxelShape getShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
            return cached(FacilityShapeCatalog.KEY_TURNSTILE_CR, s.getValue(TurnstileCRBlock.FACING), 0, s.getValue(TurnstileCRBlock.OPEN));
        }
    }

    public static final class ForYZTableBlock {
        public static VoxelShape getShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
            return cached(FacilityShapeCatalog.KEY_YZ_TABLE, s.getValue(HorizontalBlockBase.FACING), 0, false);
        }
    }

    public static final class ForGroundStationSignBlock {
        public static VoxelShape getShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
            return cached(FacilityShapeCatalog.KEY_GROUND_STATION_SIGN,
                    s.getValue(GroundStationSignBlock.FACING), s.getValue(GroundStationSignBlock.PART), false);
        }
    }
}
