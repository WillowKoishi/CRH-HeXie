package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.mc.neoforge1211.custom.DecalStore;

@Mixin(LevelChunk.class)
abstract class MixinDecalBlockChanges {
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void hexie$onBlockReplaced(BlockPos pos, BlockState state, boolean moving,
                                        CallbackInfoReturnable<BlockState> result) {
        BlockState old = result.getReturnValue();
        if (old == null || old.isAir() || old.is(state.getBlock())) return;
        // The extended base itself becomes a moving piston while its head retracts.
        if (state.is(Blocks.MOVING_PISTON) && old.getBlock() instanceof PistonBaseBlock
                && old.getValue(PistonBaseBlock.EXTENDED)) return;
        if (old.is(Blocks.MOVING_PISTON) && !state.isAir()) return;
        LevelChunk chunk = (LevelChunk) (Object) this;
        if (chunk.getLevel() instanceof ServerLevel) DecalStore.blockRemoved(chunk, pos);
    }
}
