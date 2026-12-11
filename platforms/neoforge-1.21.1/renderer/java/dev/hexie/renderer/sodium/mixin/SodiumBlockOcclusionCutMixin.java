package dev.hexie.renderer.sodium.mixin;

import dev.hexie.renderer.neoforge.OpeningCutoutHost;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.BlockOcclusionCache;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Ensures solid blocks behind a window-cut block expose their inner face through the cut cavity under Sodium. */
@Mixin(value = BlockOcclusionCache.class, remap = false)
public abstract class SodiumBlockOcclusionCutMixin {
    @Inject(method = "shouldDrawSide", at = @At("HEAD"), cancellable = true)
    private void hexie$exposeFaceBehindCutBlock(
            BlockState selfState, BlockGetter view, BlockPos pos, Direction facing,
            CallbackInfoReturnable<Boolean> cir) {
        var controller = OpeningCutoutHost.forLevel(view);
        if (controller != null && controller.mayExposeFaceInSection(pos)
                && controller.shouldExposeFaceIntoCut(pos, facing, pos.relative(facing))) {
            cir.setReturnValue(true);
        }
    }
}
