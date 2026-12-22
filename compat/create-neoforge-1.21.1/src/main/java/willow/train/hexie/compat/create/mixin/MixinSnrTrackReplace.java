package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyReceiver;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.track.CreateTrackChanges;

@Pseudo
@Mixin(targets = "com.railwayteam.railways.content.roller_extensions.TrackReplacePaver", remap = false)
public abstract class MixinSnrTrackReplace {
    @ModifyReceiver(method = "pave", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/trains/track/TrackBlockEntity;notifyUpdate()V"), require = 0)
    private static TrackBlockEntity hexie$materialChanged(TrackBlockEntity track) {
        CreateTrackChanges.blockChanged(track);
        return track;
    }
}
