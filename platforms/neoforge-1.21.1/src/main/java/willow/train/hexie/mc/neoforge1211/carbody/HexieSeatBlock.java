package willow.train.hexie.mc.neoforge1211.carbody;

import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.collision.SeatDismountSolver;
import willow.train.hexie.base.collision.SeatLayout;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.geometry.PackShapeCatalog;
import willow.train.hexie.carbody.geometry.PackShapeCatalog.BuiltinShape;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.base.InteractionResults;
import willow.train.hexie.mc.neoforge1211.base.NeoForgeBaseRegistries;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin MC 1.21.1 sittable passenger/cab seat block matching original {@code StandaloneSeatBlock},
 * {@code StandaloneRZSeatBlock}, {@code StandaloneSeatYZBlock}, and {@code StandaloneCRH2DriverSeatBlock}.
 * Delegates all outline/collision shapes and eye offsets to {@code :core} {@link PackShapeCatalog}
 * via {@link PackCollisionShapes}, and 4-quadrant seating/occupancy arbitration to {@link SeatLayout}
 * and {@link SeatDismountSolver}.
 */
public class HexieSeatBlock extends HorizontalDirectionalBlock implements SimpleWaterloggedBlock {
    public static final MapCodec<HexieSeatBlock> CODEC = simpleCodec(HexieSeatBlock::new);
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    public static final double PASSENGER_SEAT_EYE_HEIGHT = PackShapeCatalog.PASSENGER_SEAT_EYE_HEIGHT;
    public static final double DRIVER_SEAT_EYE_HEIGHT = PackShapeCatalog.DRIVER_SEAT_EYE_HEIGHT;
    public static final double CAB_SEAT_EYE_HEIGHT = SeatDismountSolver.DRIVER_CAB_EYE_HEIGHT;

    private static final Map<Direction, VoxelShape> RZ_OUTLINES =
            PackCollisionShapes.builtinMap(BuiltinShape.SEAT_RZ_OUTLINE);
    private static final Map<Direction, VoxelShape> RZ_COLLISIONS =
            PackCollisionShapes.builtinMap(BuiltinShape.SEAT_RZ_COLLISION);
    private static final Map<Direction, VoxelShape> YZ_OUTLINES =
            PackCollisionShapes.builtinMap(BuiltinShape.SEAT_YZ_OUTLINE);
    private static final VoxelShape YZ_PLAYER_COLLISION =
            PackCollisionShapes.builtin(BuiltinShape.SEAT_YZ_PLAYER_COLLISION);
    private static final VoxelShape YZ_COLLISION =
            PackCollisionShapes.builtin(BuiltinShape.SEAT_YZ_COLLISION);
    private static final Map<Direction, VoxelShape> DRIVER_OUTLINES =
            PackCollisionShapes.builtinMap(BuiltinShape.SEAT_CRH2A_DRIVER_OUTLINE);
    private static final Map<Direction, VoxelShape> DRIVER_COLLISIONS =
            PackCollisionShapes.builtinMap(BuiltinShape.SEAT_CRH2A_DRIVER_COLLISION);
    private static final Map<Direction, VoxelShape> CAB_OUTLINES =
            PackCollisionShapes.builtinMap(BuiltinShape.SEAT_CRH2A_CAB_OUTLINE);
    private static final Map<Direction, VoxelShape> CAB_COLLISIONS =
            PackCollisionShapes.builtinMap(BuiltinShape.SEAT_CRH2A_CAB_COLLISION);

    public enum SeatKind {
        RZ,
        YZ,
        CRH2A_DRIVER,
        CRH2A_CAB
    }

    /** Optional hook registered by pack registries to resolve adjacent driving consoles without circular coupling. */
    public interface ConsoleResolver {
        /** Returns the facing of a console whose seat slot is {@code seatPos}, or {@code null}. */
        Direction consoleFacingForSeat(BlockGetter level, BlockPos seatPos);
        /** Returns {@link ConsoleInfo} if {@code seatPos.relative(seatFacing)} is a driving console, or {@code null}. */
        ConsoleInfo adjacentConsole(BlockGetter level, BlockPos seatPos, Direction seatFacing);
    }

    public record ConsoleInfo(BlockPos consolePos, boolean simpleMode) {}

    private static volatile ConsoleResolver consoleResolver = new ConsoleResolver() {
        @Override public Direction consoleFacingForSeat(BlockGetter level, BlockPos seatPos) { return null; }
        @Override public ConsoleInfo adjacentConsole(BlockGetter level, BlockPos seatPos, Direction seatFacing) { return null; }
    };

    public static void setConsoleResolver(ConsoleResolver resolver) {
        if (resolver != null) consoleResolver = resolver;
    }

    private final SeatKind seatKind;

    public HexieSeatBlock(Properties properties) {
        this(properties, SeatKind.CRH2A_DRIVER);
    }

    public HexieSeatBlock(Properties properties, SeatKind seatKind) {
        super(properties.noOcclusion());
        this.seatKind = seatKind == null ? SeatKind.CRH2A_DRIVER : seatKind;
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(WATERLOGGED, false));
    }

    public SeatKind seatKind() { return seatKind; }

    @Override protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return CODEC; }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, WATERLOGGED);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        Direction aligned = seatKind == SeatKind.YZ ? null
                : consoleResolver.consoleFacingForSeat(ctx.getLevel(), ctx.getClickedPos());
        Direction facing = aligned != null ? aligned : ctx.getHorizontalDirection().getOpposite();
        boolean water = (seatKind == SeatKind.CRH2A_DRIVER || seatKind == SeatKind.CRH2A_CAB)
                && ctx.getLevel().getFluidState(ctx.getClickedPos()).getType() == Fluids.WATER;
        return defaultBlockState().setValue(FACING, facing).setValue(WATERLOGGED, water);
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction side, BlockState neighbor,
                                     LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        if (state.getValue(WATERLOGGED)) {
            level.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        return super.updateShape(state, side, neighbor, level, pos, neighborPos);
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        if (seatKind == SeatKind.CRH2A_DRIVER || seatKind == SeatKind.CRH2A_CAB) {
            return List.of(new ItemStack(this));
        }
        return super.getDrops(state, builder);
    }

    public Vec3 seatEyeOffset(BlockState state) {
        Face facing = NeoForgeLevelBlockSpace.toFace(state.getValue(FACING));
        Vec eye = PackShapeCatalog.seatEyeOffset(seatKind.name(), facing);
        return new Vec3(eye.x(), eye.y(), eye.z());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        Direction facing = state.getValue(FACING);
        return switch (seatKind) {
            case RZ -> PackCollisionShapes.get(RZ_OUTLINES, facing);
            case YZ -> PackCollisionShapes.get(YZ_OUTLINES, facing);
            case CRH2A_DRIVER -> PackCollisionShapes.get(DRIVER_OUTLINES, facing);
            case CRH2A_CAB -> PackCollisionShapes.get(CAB_OUTLINES, facing);
        };
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        Direction facing = state.getValue(FACING);
        return switch (seatKind) {
            case RZ -> PackCollisionShapes.get(RZ_COLLISIONS, facing);
            case YZ -> context instanceof EntityCollisionContext ec && ec.getEntity() instanceof Player
                    ? YZ_PLAYER_COLLISION : YZ_COLLISION;
            case CRH2A_DRIVER -> PackCollisionShapes.get(DRIVER_COLLISIONS, facing);
            case CRH2A_CAB -> PackCollisionShapes.get(CAB_COLLISIONS, facing);
        };
    }

    public InteractionResult sitPlayer(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (player.isShiftKeyDown()) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;

        List<HexieSeatEntity> existing = seatsAt(level, pos, pos);
        for (HexieSeatEntity seat : existing) {
            if (seat.isVehicle()) return InteractionResult.PASS;
        }
        Direction facing = state.getValue(FACING);
        Vec3 eye = seatEyeOffset(state);
        ConsoleInfo console = consoleResolver.adjacentConsole(level, pos, facing);
        boolean bindCab = console != null;
        HexieSeatEntity seat;
        if (!existing.isEmpty()) {
            seat = existing.getFirst();
            if (bindCab) {
                seat.bindCab(null, null, console.consolePos(), console.simpleMode());
            }
        } else {
            seat = new HexieSeatEntity(NeoForgeBaseRegistries.SEAT_ENTITY.get(), level);
            seat.setPos(pos.getX() + eye.x, pos.getY(), pos.getZ() + eye.z);
            seat.setYRot(facing.toYRot());
            seat.setSeatAnchor(pos, eye.y);
            if (bindCab) {
                seat.bindCab(null, null, console.consolePos(), console.simpleMode());
            }
            level.addFreshEntity(seat);
        }
        return player.startRiding(seat, true) ? InteractionResult.SUCCESS : InteractionResult.PASS;
    }

    /** Sable also returns entities from overlapping plots. A fallback seat belongs to its console. */
    public static List<HexieSeatEntity> seatsAt(Level level, BlockPos seatPos, BlockPos owner) {
        return level.getEntitiesOfClass(HexieSeatEntity.class, new AABB(seatPos),
                seat -> EntitySelector.NO_SPECTATORS.test(seat) && seat.attachedCarriageId().isEmpty()
                        && seat.seatAnchor().equals(owner));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        return sitPlayer(state, level, pos, player, hit);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        return InteractionResults.toItemResult(sitPlayer(state, level, pos, player, hit));
    }

    /**
     * Authentic 4-quadrant hard-seat block ({@code seat_yz}, {@code yz_seat22}) delegating quadrant
     * click mapping and mob-yield occupancy arbitration to {@code :core} {@link SeatLayout} and
     * {@link SeatDismountSolver}.
     */
    public static final class HardSeat4Block extends HexieSeatBlock {
        public static final MapCodec<HardSeat4Block> HARD4_CODEC = simpleCodec(HardSeat4Block::new);

        public static VoxelShape playerCollision() {
            return YZ_PLAYER_COLLISION;
        }

        public HardSeat4Block(Properties properties) {
            super(properties, SeatKind.YZ);
        }

        @Override protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return HARD4_CODEC; }

        @Override
        public InteractionResult sitPlayer(BlockState state, Level level, BlockPos pos,
                                           Player player, BlockHitResult hit) {
            if (player.isShiftKeyDown()) return InteractionResult.PASS;
            if (level.isClientSide) return InteractionResult.SUCCESS;

            Face facing = NeoForgeLevelBlockSpace.toFace(state.getValue(FACING));
            Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
            Vec3 hitLoc = hit.getLocation();
            int clickedPos = SeatLayout.getPositionForHit(facing, cell, new Vec(hitLoc.x, hitLoc.y, hitLoc.z));

            List<HexieSeatEntity> seats = seatsAt(level, pos, pos);
            HexieSeatEntity[] slotSeats = new HexieSeatEntity[4];
            SeatDismountSolver.SeatOccupant[] occupants = new SeatDismountSolver.SeatOccupant[4];
            for (int i = 0; i < 4; i++) {
                HexieSeatEntity s = findSeatAt(seats, cell, SeatLayout.getSeatCoordinates(facing, i));
                slotSeats[i] = s;
                if (s != null && !s.getPassengers().isEmpty()) {
                    Entity rider = s.getPassengers().getFirst();
                    occupants[i] = new SeatDismountSolver.SeatOccupant(rider.getUUID(), rider instanceof Player);
                }
            }

            SeatDismountSolver.SeatSlotSelection selection = SeatDismountSolver.resolveHardSeatOccupancy(
                    facing, clickedPos, player.getUUID(), player.getUUID(), occupants);
            return switch (selection.action()) {
                case DISMOUNT_SELF -> {
                    HexieSeatEntity current = slotSeats[selection.slotIndex()];
                    if (current != null) current.ejectPassengers();
                    yield InteractionResult.SUCCESS;
                }
                case ALREADY_SEATED -> InteractionResult.SUCCESS;
                case DENIED_OCCUPIED_BY_PLAYER -> InteractionResult.PASS;
                case MOUNT -> {
                    int slot = selection.slotIndex();
                    HexieSeatEntity targetSeat = slotSeats[slot];
                    if (targetSeat != null && selection.hasYieldedMob()) {
                        targetSeat.ejectPassengers();
                    }
                    if (targetSeat == null) {
                        Vec seatOffset = SeatLayout.getSeatCoordinates(facing, slot);
                        targetSeat = new HexieSeatEntity(NeoForgeBaseRegistries.SEAT_ENTITY.get(), level);
                        targetSeat.setPos(pos.getX() + seatOffset.x(), pos.getY(), pos.getZ() + seatOffset.z());
                        targetSeat.setYRot(state.getValue(FACING).toYRot());
                        targetSeat.setSeatAnchor(pos, PASSENGER_SEAT_EYE_HEIGHT, slot);
                        level.addFreshEntity(targetSeat);
                    }
                    yield player.startRiding(targetSeat, true) ? InteractionResult.SUCCESS : InteractionResult.PASS;
                }
            };
        }

        private static HexieSeatEntity findSeatAt(List<HexieSeatEntity> seats, Cell cell, Vec offset) {
            for (HexieSeatEntity s : seats) {
                if (SeatLayout.matchesSeatPosition(cell, offset, s.getX(), s.getZ())) {
                    return s;
                }
            }
            return null;
        }
    }

    /** Soft passenger seat ({@code seat_rz}) matching original {@code StandaloneRZSeatBlock}. */
    public static final class WaterloggedSeatBlock extends HexieSeatBlock {
        public static final MapCodec<WaterloggedSeatBlock> WL_CODEC = simpleCodec(WaterloggedSeatBlock::new);

        public WaterloggedSeatBlock(Properties properties) {
            super(properties, SeatKind.RZ);
        }

        @Override protected MapCodec<? extends HorizontalDirectionalBlock> codec() { return WL_CODEC; }
    }
}
