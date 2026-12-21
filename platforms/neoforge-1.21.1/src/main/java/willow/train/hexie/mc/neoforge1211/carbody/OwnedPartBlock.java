package willow.train.hexie.mc.neoforge1211.carbody;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;

/** An invisible part that redirects picking and breaking to its owning block. */
public abstract class OwnedPartBlock extends Block {
    protected OwnedPartBlock(BlockBehaviour.Properties properties) {
        super(properties.dynamicShape());
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.INVISIBLE;
    }

    @Override
    public ItemStack getCloneItemStack(BlockState state, HitResult target, LevelReader level, BlockPos pos, Player player) {
        // Keep dispatching to overrides supplied by older member blocks.
        return getCloneItemStack(level, pos, state);
    }

    /** @deprecated Use the NeoForge overload with the hit result and player. */
    @Deprecated
    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        var owner = PartStructures.resolve(level, pos, state);
        return owner == null ? ItemStack.EMPTY : owner.state().getBlock().asItem().getDefaultInstance();
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            var owner = PartStructures.resolve(level, pos, state);
            if (owner != null) level.destroyBlock(owner.pos(), !player.isCreative(), player);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!level.isClientSide && !state.is(next.getBlock())) {
            onMemberReplaced(level, pos, state, next, moving);
        }
        super.onRemove(state, level, pos, next, moving);
    }

    /** Invoked on the server after the old cell has been replaced. */
    protected void onMemberReplaced(Level level, BlockPos pos, BlockState state, BlockState next, boolean moving) {
        if (moving || PartInstallation.mutating()) return;
        var owner = PartStructures.resolve(level, pos, state);
        if (owner != null) {
            PartInstallation.removeOtherCells(level, pos, owner.structure().partCells(level, owner.pos(), owner.state()));
        }
    }
}
