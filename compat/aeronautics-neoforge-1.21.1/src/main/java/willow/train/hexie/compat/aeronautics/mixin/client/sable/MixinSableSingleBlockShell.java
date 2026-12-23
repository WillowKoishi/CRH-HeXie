package willow.train.hexie.compat.aeronautics.mixin.client.sable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;

/** Single-block plots bypass section compilation; HeXie's Sable plot renderer already supplies their shell. */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.render.vanilla.VanillaSingleSubLevelRenderData", remap = false)
public abstract class MixinSableSingleBlockShell {
    @Shadow(remap = false) private BlockPos singleBlockPos;
    @Shadow(remap = false) private BlockState singleBlockState;

    @Inject(method = "renderSingleBlock", at = @At("HEAD"), cancellable = true, remap = false, require = 1)
    private void hexie$skipInstancedShell(CallbackInfo ci) {
        if (NeoForgeWorldRenderBridge.ownsPlotModel(singleBlockPos, singleBlockState)) {
            ci.cancel();
        }
    }
}
