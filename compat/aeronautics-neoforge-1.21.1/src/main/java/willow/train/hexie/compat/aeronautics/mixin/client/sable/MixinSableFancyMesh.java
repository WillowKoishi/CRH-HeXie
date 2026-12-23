package willow.train.hexie.compat.aeronautics.mixin.client.sable;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;

/** Fancy reads raw baked quads without NeoForge ModelData. Leave block entity collection intact. */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.render.fancy.SubLevelMeshBuilder", remap = false)
abstract class MixinSableFancyMesh {
    @ModifyExpressionValue(method = "compile", remap = false, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;getRenderShape()Lnet/minecraft/world/level/block/RenderShape;"))
    private RenderShape hexie$skipOwnedModel(RenderShape shape, @Local BlockState state,
                                              @Local(ordinal = 2) BlockPos pos) {
        return shape == RenderShape.MODEL && NeoForgeWorldRenderBridge.ownsPlotModel(pos, state)
                ? RenderShape.INVISIBLE : shape;
    }

    @ModifyExpressionValue(method = "compile", remap = false, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;isSolidRender("
                    + "Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Z"))
    private boolean hexie$allowViewThroughWindow(boolean solid, @Local(ordinal = 2) BlockPos pos) {
        return solid && !NeoForgeWorldRenderBridge.isPlotCut(pos);
    }
}
