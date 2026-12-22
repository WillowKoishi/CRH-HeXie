package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.content.trains.track.TrackBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.track.CreateTrackChanges;

@Pseudo
@Mixin(targets = "com.lhwdev.minecraft.railx.common.commands.FixTrackBlockKt", remap = false)
public abstract class MixinRailxFixTrack {
    @Inject(method = "fixTrackBlock", at = @At(value = "INVOKE",
            target = "Lcom/lhwdev/minecraft/railx/compat/BezierConnectionCompatKt;onCurveUpdated(Lcom/simibubi/create/content/trains/track/BezierConnection;)V"),
            require = 0)
    private static void hexie$curveAdjusted(Level level, BlockPos pos, CallbackInfo ci) {
        if (level instanceof ServerLevel && level.getBlockEntity(pos) instanceof TrackBlockEntity track) {
            CreateTrackChanges.blockChanged(track);
        }
    }
}
