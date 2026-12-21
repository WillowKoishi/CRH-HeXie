package willow.train.hexie.compat.create.mixin;

import com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackBlockEntity;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.client.TrackOverlay;
import willow.train.hexie.compat.create.railx.RailxTrackBlock;

@Pseudo
@Mixin(targets = "com.lhwdev.minecraft.railx.flexiTrack.FlexiTrackBlockOutline", remap = false)
public abstract class MixinRailxFlexiTrackOutline {
    // RailX rotates each axis separately before rendering the unrotated base shape.
    @ModifyExpressionValue(method = "walkShapes", at = @At(value = "INVOKE",
            target = "Lcom/lhwdev/minecraft/railx/flexiTrack/FlexiTrackVoxelShapes;getBase()Lnet/minecraft/world/phys/shapes/VoxelShape;"))
    private VoxelShape hexie$raiseBase(VoxelShape base, @Local(argsOnly = true) FlexiTrackBlockEntity be) {
        if (!(be.getBlock() instanceof RailxTrackBlock track)) return base;
        return base.move(0, TrackOverlay.lift(track.getMaterial(), base.max(Direction.Axis.Y)), 0);
    }
}
