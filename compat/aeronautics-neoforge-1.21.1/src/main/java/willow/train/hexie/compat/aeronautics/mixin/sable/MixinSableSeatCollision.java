package willow.train.hexie.compat.aeronautics.mixin.sable;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.mc.neoforge1211.carbody.HexieSeatBlock;

/** Sable queries ordinary blocks without the player collision context. */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.entity_collision.SubLevelEntityCollision", remap = false)
public abstract class MixinSableSeatCollision {
    @ModifyReturnValue(method = "getSubLevelEntityCollisionShape", at = @At("TAIL"), remap = false)
    private static VoxelShape hexie$hardSeatShape(VoxelShape shape, @Local(argsOnly = true) Entity entity,
                                                 @Local(argsOnly = true) BlockState state) {
        if (entity instanceof Player && state.getBlock() instanceof HexieSeatBlock.HardSeat4Block) {
            return HexieSeatBlock.HardSeat4Block.playerCollision();
        }
        return shape;
    }
}
