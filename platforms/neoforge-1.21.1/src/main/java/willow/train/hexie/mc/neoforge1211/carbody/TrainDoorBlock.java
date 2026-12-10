package willow.train.hexie.mc.neoforge1211.carbody;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockSetType;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.mc.neoforge1211.base.HexieWrenchable;

/**
 * Standard blockstate-rendered two-block rolling-stock door (25B/G/K/T, DF11G, HXD3D, SS7D, 25G folding door).
 * Renders purely from its blockstate JSON models ({@code RenderShape.MODEL}) with no dummy BlockEntity
 * or missing standalone partial model, matching original HeXie {@code TrainDoorBlock}.
 */
public class TrainDoorBlock extends DoorBlock implements HexieWrenchable {
    public TrainDoorBlock(BlockBehaviour.Properties properties) {
        super(BlockSetType.OAK, properties);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        BlockState next = state.cycle(OPEN);
        level.setBlock(pos, next, 10);
        level.gameEvent(player, next.getValue(OPEN) ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public void setOpen(@Nullable Entity entity, Level level, BlockState state, BlockPos pos, boolean open) {
        if (state.is(this) && state.getValue(OPEN) != open) {
            level.setBlock(pos, state.setValue(OPEN, open), 10);
            level.gameEvent(entity, open ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
        }
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock,
                                   BlockPos neighborPos, boolean movedByPiston) {
        boolean powered = level.hasNeighborSignal(pos)
                || level.hasNeighborSignal(pos.relative(state.getValue(HALF) == DoubleBlockHalf.LOWER
                        ? Direction.UP : Direction.DOWN));
        if (!this.defaultBlockState().is(neighborBlock) && powered != state.getValue(POWERED)) {
            if (powered != state.getValue(OPEN)) {
                level.gameEvent(null, powered ? GameEvent.BLOCK_OPEN : GameEvent.BLOCK_CLOSE, pos);
            }
            level.setBlock(pos, state.setValue(POWERED, powered).setValue(OPEN, powered), 2);
        }
    }

    @Override
    protected boolean isPathfindable(BlockState state, PathComputationType type) {
        return true;
    }

    @Override
    public boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return true;
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        if (state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER) return List.of();
        return super.getDrops(state, builder);
    }

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos pos = ctx.getClickedPos();
        BlockPos lowerPos = state.getValue(HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
        BlockPos upperPos = lowerPos.above();
        BlockState lower = level.getBlockState(lowerPos);
        if (!lower.is(this)) return InteractionResult.PASS;
        BlockState rotatedLower = getRotatedBlockState(lower, ctx.getClickedFace());
        if (rotatedLower.equals(lower)) return InteractionResult.PASS;
        BlockState upper = level.getBlockState(upperPos);
        Map<BlockPos, BlockState> before = new LinkedHashMap<>();
        Map<BlockPos, BlockState> after = new LinkedHashMap<>();
        before.put(lowerPos, lower);
        after.put(lowerPos, rotatedLower);
        if (upper.is(this) && upper.getValue(HALF) == DoubleBlockHalf.UPPER) {
            before.put(upperPos, upper);
            after.put(upperPos, rotatedLower.setValue(HALF, DoubleBlockHalf.UPPER));
        }
        if (!PartInstallation.replace(level, before, after, at -> false,
                at -> ctx.getPlayer() == null
                        || (level.mayInteract(ctx.getPlayer(), at)
                                && ctx.getPlayer().mayUseItemAt(at, ctx.getClickedFace(), ctx.getItemInHand())))) {
            return InteractionResult.FAIL;
        }
        HexieWrenchable.playRotateSound(level, pos);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public InteractionResult onSneakWrenched(BlockState state, UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos pos = ctx.getClickedPos();
        BlockPos lowerPos = state.getValue(HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
        BlockState lower = level.getBlockState(lowerPos);
        if (!lower.is(this)) return InteractionResult.PASS;
        UseOnContext redirected = lowerPos.equals(pos) ? ctx
                : new UseOnContext(level, ctx.getPlayer(), ctx.getHand(), ctx.getItemInHand(),
                        new BlockHitResult(Vec3.atCenterOf(lowerPos), ctx.getClickedFace(), lowerPos, false));
        return HexieWrenchable.super.onSneakWrenched(lower, redirected);
    }
}
