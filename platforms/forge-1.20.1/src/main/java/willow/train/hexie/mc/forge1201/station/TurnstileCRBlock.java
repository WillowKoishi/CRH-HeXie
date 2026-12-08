package willow.train.hexie.mc.forge1201.station;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.forge1201.base.HexieSounds;
import willow.train.hexie.mc.forge1201.base.HexieWrenchable;
import willow.train.hexie.mc.forge1201.base.InteractionResults;
import willow.train.hexie.station.ticketing.TicketSystem;

/** China Railway turnstile ({@code hexie:turns_b_block}) with 3 hinge variants and native Harmony Wrench support. */
public class TurnstileCRBlock extends BaseEntityBlock implements HexieWrenchable {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty OPEN = BooleanProperty.create("open");
    public static final IntegerProperty HINGE = IntegerProperty.create("hinge", 0, 2);

    public TurnstileCRBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(this.stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(OPEN, false)
                .setValue(HINGE, 0));
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, OPEN, HINGE);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection().getOpposite())
                .setValue(OPEN, false)
                .setValue(HINGE, 0);
    }

    public BlockState getStateForPlacement(Direction direction, int hinge) {
        return defaultBlockState()
                .setValue(FACING, direction)
                .setValue(OPEN, false)
                .setValue(HINGE, Math.floorMod(hinge, 3));
    }

    public int nextHinge(BlockState state) {
        return (state.getValue(HINGE) + 1) % 3;
    }

    @Override
    public InteractionResult onWrenched(BlockState state, @NotNull UseOnContext context) {
        Level world = context.getLevel();
        Player player = context.getPlayer();
        if (player != null) {
            BlockEntity be = world.getBlockEntity(context.getClickedPos());
            if (be instanceof TurnstileCRBlockEntity turnstile) {
                boolean exit = turnstile.toggleExit();
                player.displayClientMessage(
                        Component.translatable("msg." + HexieCore.MOD_ID + ".set_exit." + exit), true);
                return InteractionResult.SUCCESS;
            }
        }
        return InteractionResult.PASS;
    }

    @Override
    public InteractionResult onSneakWrenched(BlockState state, UseOnContext context) {
        Level world = context.getLevel();
        Player player = context.getPlayer();
        if (player != null) {
            if (world.isClientSide) return InteractionResult.SUCCESS;
            world.setBlock(
                    context.getClickedPos(),
                    getStateForPlacement(state.getValue(FACING), nextHinge(state)),
                    2);
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.FAIL;
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos,
                                 Player player, InteractionHand hand, BlockHitResult hit) {
        ItemStack stack = player.getItemInHand(hand);
        if (stack.isEmpty()) return InteractionResult.PASS;
        if (HexieWrenchable.isHarmonyWrench(stack)) {
            UseOnContext ctx = new UseOnContext(player, hand, hit);
            return player.isShiftKeyDown() ? onSneakWrenched(state, ctx) : onWrenched(state, ctx);
        }
        if (stack.getItem() instanceof Ticketable) {
            if (level.isClientSide()) return InteractionResult.SUCCESS;
            if (level.getBlockEntity(pos) instanceof TurnstileCRBlockEntity turnstile
                    && TurnstilePayment.accept(stack, turnstile.isExit())) {
                turnstile.setTimer(TicketSystem.TURNSTILE_OPEN_TICKS);
                level.playSound(null, pos, HexieSounds.BEEP_TURNSTILE.get(), SoundSource.BLOCKS, 1f, 1f);
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        }
        return InteractionResult.PASS;
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter view, BlockPos pos, CollisionContext ctx) {
        return FacilityCollision.ForTurnstileCRBlock.getShape(state, view, pos, ctx);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TurnstileCRBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level world, BlockState state, BlockEntityType<T> type) {
        return createTickerHelper(type, ForgeStationRegistries.TURNS_B_BE.get(), TurnstileCRBlockEntity::tick);
    }
}
