package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.NotNull;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.base.HexieSounds;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;
import willow.train.hexie.mc.neoforge1211.base.InteractionResults;
import willow.train.hexie.station.facilities.StationFacilities;
import willow.train.hexie.station.ticketing.TicketSystem;

/** The two ticket gates differ in geometry, hinge selection and registered entity type. */
public abstract class AbstractTurnstileBlock extends BaseEntityBlock implements HexieWrenchable {
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;

    protected AbstractTurnstileBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(this.stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(OPEN, false));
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
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, OPEN);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState()
                .setValue(FACING, ctx.getHorizontalDirection().getOpposite())
                .setValue(OPEN, false);
    }

    @Override
    public InteractionResult onWrenched(BlockState state, @NotNull UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null || !(context.getLevel().getBlockEntity(context.getClickedPos())
                instanceof AbstractTurnstileBlockEntity gate)) return InteractionResult.PASS;
        boolean exit = gate.toggleExit();
        player.displayClientMessage(Component.translatable("msg." + HexieCore.MOD_ID + ".set_exit." + exit), true);
        return InteractionResult.SUCCESS;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        return super.useWithoutItem(state, level, pos, player, hit);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (HexieWrenchable.isHarmonyWrench(stack)) {
            UseOnContext ctx = new UseOnContext(player, hand, hit);
            InteractionResult res = player.isShiftKeyDown() ? onSneakWrenched(state, ctx) : onWrenched(state, ctx);
            return InteractionResults.toItemResult(res);
        }
        if (stack.getItem() instanceof TurnstilePayment.Ticketable) {
            if (level.isClientSide()) return ItemInteractionResult.SUCCESS;
            if (level.getBlockEntity(pos) instanceof AbstractTurnstileBlockEntity turnstile
                    && TurnstilePayment.accept(stack, turnstile.isExit())) {
                turnstile.setTimer(TicketSystem.TURNSTILE_OPEN_TICKS);
                level.playSound(null, pos, HexieSounds.BEEP_TURNSTILE.get(), SoundSource.BLOCKS,
                        StationFacilities.TURNSTILE_BEEP_VOLUME, StationFacilities.TURNSTILE_BEEP_PITCH);
                return ItemInteractionResult.SUCCESS;
            }
            return InteractionResults.toItemResult(super.useWithoutItem(state, level, pos, player, hit));
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }
}
