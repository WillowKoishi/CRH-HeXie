package willow.train.hexie.mc.neoforge1211.packs.blocks;

import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.base.picking.ControlInputLayout;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.base.NeoForgeBaseRegistries;
import willow.train.hexie.mc.neoforge1211.carbody.HexieSeatBlock;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeRayPickBridge;
import willow.train.hexie.mc.neoforge1211.packs.shared.PackCollisionShapes;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.traincontrol.cab.CabControlLayouts;
import willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.ConsoleKind;

/**
 * Thin MC 1.21.1 driving console block covering CRH1A, CRH2A standard, and CRH2A nonstandard desks
 * (verbatim to {@code DrivingConsoleBlock}, {@code CRH1DrivingConsoleBlock}, and {@code CRH2DrivingConsoleBlock}).
 *
 * <p>All control layouts, bounds, and derailment overrides delegate strictly to {@code :core}
 * {@link CabControlLayouts}; directional outline/collision shapes delegate to {@link PackCollisionShapes};
 * static bench consoles run no physics ticker (strictly {@code speed = 0}).
 */
public final class PackDrivingConsoleBlock extends HorizontalDirectionalBlock implements EntityBlock {
    public static final MapCodec<PackDrivingConsoleBlock> CODEC =
            simpleCodec(props -> new PackDrivingConsoleBlock(props, false, PackCollisionShapes.DRIVING_CONSOLE));

    private final ConsoleKind explicitKind;
    private final boolean simpleMode;
    private final Map<Direction, VoxelShape> shapes;

    public PackDrivingConsoleBlock(BlockBehaviour.Properties properties,
                                   boolean simpleMode,
                                   Map<Direction, VoxelShape> shapes) {
        this(properties, null, simpleMode, shapes);
    }

    public PackDrivingConsoleBlock(BlockBehaviour.Properties properties, ConsoleKind consoleKind) {
        this(properties,
                Objects.requireNonNull(consoleKind, "consoleKind"),
                consoleKind == ConsoleKind.CRH2A_STANDARD,
                shapesFor(consoleKind));
    }

    public PackDrivingConsoleBlock(BlockBehaviour.Properties properties,
                                   ConsoleKind consoleKind,
                                   boolean simpleMode,
                                   Map<Direction, VoxelShape> shapes) {
        super(properties);
        this.explicitKind = consoleKind;
        this.simpleMode = simpleMode;
        this.shapes = shapes == null ? PackCollisionShapes.DRIVING_CONSOLE : shapes;
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    private static Map<Direction, VoxelShape> shapesFor(ConsoleKind kind) {
        return switch (kind) {
            case CRH1A -> PackCollisionShapes.CRH1A_DRIVING_CONSOLE;
            case CRH2A_NONSTANDARD, CRH2A_STANDARD -> PackCollisionShapes.CRH2A_DRIVING_CONSOLE;
            case CUSTOM -> PackCollisionShapes.DRIVING_CONSOLE;
        };
    }

    public boolean isSimpleMode() {
        return simpleMode;
    }

    public ConsoleKind consoleKind() {
        if (explicitKind != null) {
            return explicitKind;
        }
        ConsoleKind byId = NeoForgeRayPickBridge.resolveConsoleKind(defaultBlockState());
        if (byId != null) {
            return byId;
        }
        if (shapes == PackCollisionShapes.CRH1A_DRIVING_CONSOLE) {
            return ConsoleKind.CRH1A;
        }
        return simpleMode ? ConsoleKind.CRH2A_STANDARD : ConsoleKind.CRH2A_NONSTANDARD;
    }

    public ControlInputLayout inputLayout(BlockState state, boolean simple) {
        return CabControlLayouts.forConsole(
                consoleKind(),
                NeoForgeLevelBlockSpace.toFace(state.getValue(FACING)),
                simpleMode || simple);
    }

    public AABB controlBounds(BlockState state) {
        willow.train.hexie.base.spatial.model.AABB bounds = CabControlLayouts.controlBounds(
                consoleKind(), NeoForgeLevelBlockSpace.toFace(state.getValue(FACING)));
        return bounds == null ? null
                : new AABB(bounds.minX(), bounds.minY(), bounds.minZ(),
                        bounds.maxX(), bounds.maxY(), bounds.maxZ());
    }

    public boolean operatesWhenDerailed(BlockState state, String controlId) {
        return CabControlLayouts.operatesWhenDerailed(consoleKind(), controlId);
    }

    @Override
    protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    /** Verbatim {@code CabPlacement.ForDrivingConsoleBlock}: console faces player's horizontal look direction. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection());
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        return List.of(asItem().getDefaultInstance());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return PackCollisionShapes.get(shapes, state.getValue(FACING));
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return PackCollisionShapes.get(shapes, state.getValue(FACING));
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new PackDrivingConsoleBlockEntity(pos, state);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (player.isShiftKeyDown() || player.isSpectator()) {
            return InteractionResult.PASS;
        }
        Direction facing = state.getValue(FACING);
        BlockPos seatPos = pos.relative(facing.getOpposite());
        if (!level.isLoaded(seatPos)) {
            return InteractionResult.PASS;
        }
        BlockState seatState = level.getBlockState(seatPos);
        if (seatState.getBlock() instanceof HexieSeatBlock seatBlock
                && seatState.getValue(HorizontalDirectionalBlock.FACING) == facing) {
            return seatBlock.sitPlayer(seatState, level, seatPos, player, hit);
        }
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        List<HexieSeatEntity> existing = level.getEntitiesOfClass(HexieSeatEntity.class, new AABB(seatPos));
        for (HexieSeatEntity occupied : existing) {
            if (occupied.isVehicle()) {
                return InteractionResult.PASS;
            }
        }
        boolean fresh = existing.isEmpty();
        HexieSeatEntity seat = fresh
                ? new HexieSeatEntity(NeoForgeBaseRegistries.SEAT_ENTITY.get(), level)
                : existing.getFirst();
        // Fallback seat Y MUST be exact seatPos.getY() (NOT +0.5); HexieSeatEntity applies eyeHeightOffset from cell floor.
        seat.setPos(seatPos.getX() + 0.5, seatPos.getY(), seatPos.getZ() + 0.5);
        seat.setYRot(facing.toYRot());
        seat.setSeatAnchor(pos, HexieSeatBlock.DRIVER_SEAT_EYE_HEIGHT);
        seat.bindCab(null, null, pos, simpleMode);
        if (fresh) {
            level.addFreshEntity(seat);
        }
        if (!player.startRiding(seat, true)) {
            if (fresh && !seat.isVehicle() && !seat.isRemoved()) {
                seat.discard();
            }
            return InteractionResult.PASS;
        }
        return InteractionResult.SUCCESS;
    }
}
