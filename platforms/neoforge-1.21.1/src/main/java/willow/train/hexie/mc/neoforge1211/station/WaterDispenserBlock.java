package willow.train.hexie.mc.neoforge1211.station;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

final class WaterDispenserBlock extends PanelBlockHalf {
    WaterDispenserBlock(Properties properties) { super(properties); }

    @Override protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                        Player player, InteractionHand hand, BlockHitResult hit) {
        if (!(stack.getItem() instanceof NoodleItem))
            return super.useItemOn(stack,state,level,pos,player,hand,hit);
        NoodleDining.fill(player, hand, NoodleDining.Target.world(pos));
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }
}
