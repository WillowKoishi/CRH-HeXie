package willow.train.hexie.compat.aeronautics.mixin.client.sable;

import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;

@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.plot.ClientLevelPlot", remap = false)
abstract class MixinSablePlotUnload {
    @Inject(method = "onRemoveChunkHolder", at = @At("HEAD"), remap = false)
    private void hexie$discardChunk(LevelChunk chunk, CallbackInfo ci) {
        NeoForgeWorldRenderBridge.onPlotChunkUnload(chunk);
    }
}
