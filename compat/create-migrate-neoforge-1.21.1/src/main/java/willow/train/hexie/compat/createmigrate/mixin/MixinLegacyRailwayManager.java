package willow.train.hexie.compat.createmigrate.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.RailwaySavedData;
import com.simibubi.create.content.trains.entity.Train;
import java.util.Collection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.createmigrate.LegacyTrainInbox;

/** Keep managed trains registered. Create's motion tick would try to spawn their old
 * custom carriage entity as a CarriageContraptionEntity and invalidate the train. */
@Mixin(value = GlobalRailwayManager.class, remap = false)
public abstract class MixinLegacyRailwayManager {
    @Shadow private RailwaySavedData savedData;

    @ModifyExpressionValue(method = "loadTrackData", at = @At(value = "INVOKE",
            target = "Ljava/util/Map;values()Ljava/util/Collection;"))
    private Collection<Train> hexie$nativeMotionOwners(Collection<Train> trains) {
        var inbox = ((LegacyTrainInbox.Holder) (Object) savedData).hexie$inbox();
        if (inbox == null || inbox.isEmpty()) return trains;
        return trains.stream().filter(train -> !inbox.owns(train.id)).toList();
    }
}
