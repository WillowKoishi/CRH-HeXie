package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.schedule.destination.DestinationInstruction;
import com.simibubi.create.content.trains.schedule.destination.ScheduleInstruction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.shadow.CreateWaypointSupport;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;

/** Only skip the stop test. Removing schedule entries would change every subsequent timing index. */
@Pseudo
@Mixin(targets = "de.mrjulsen.crn.core.schedule.JourneyParser", remap = false)
public abstract class MixinCrnJourneyParser {
    @ModifyExpressionValue(method = "parse", require = 0, at = @At(value = "FIELD", ordinal = 0,
            target = "Lcom/simibubi/create/content/trains/schedule/ScheduleEntry;instruction:Lcom/simibubi/create/content/trains/schedule/destination/ScheduleInstruction;"))
    private static ScheduleInstruction hexie$skipPassingPoint(ScheduleInstruction instruction, Train train) {
        if (train instanceof HexieShadowTrain && instruction instanceof DestinationInstruction destination
                && CreateWaypointSupport.isWaypointInstruction(destination)) return null;
        return instruction;
    }
}
