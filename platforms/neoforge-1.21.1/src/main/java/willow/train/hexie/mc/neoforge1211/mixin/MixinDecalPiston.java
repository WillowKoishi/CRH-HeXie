package willow.train.hexie.mc.neoforge1211.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.mc.neoforge1211.custom.DecalStore;

@Mixin(PistonBaseBlock.class)
abstract class MixinDecalPiston {
    /** Vanilla has already resolved slime, honey and sticky retraction and moves the farthest cell first. */
    @WrapOperation(method = "moveBlocks", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;setBlockEntity(Lnet/minecraft/world/level/block/entity/BlockEntity;)V"))
    private void hexie$moveImage(Level level, BlockEntity entity, Operation<Void> original) {
        original.call(level, entity);
        if (level instanceof ServerLevel server && entity instanceof PistonMovingBlockEntity piston
                && !piston.isSourcePiston()) DecalStore.pistonMoved(server, piston);
    }
}
