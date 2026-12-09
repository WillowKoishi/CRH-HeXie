package willow.train.hexie.compat.create.mixin;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.infrastructure.command.TrainCommand;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.compat.create.shadow.HexieShadowTrain;

/**
 * Prevents {@code /create train remove <uuid>} from invalidating a passive {@link HexieShadowTrain}
 * whose lifecycle is exclusively owned by HeXie Z2 {@code ConsistManager}.
 */
@Mixin(value = TrainCommand.class, remap = false)
public abstract class MixinShadowTrainCommand {
    @Inject(method = "runDelete", at = @At("HEAD"), cancellable = true)
    private static void hexie$blockCreateCommandDelete(
            CommandSourceStack source, UUID id, CallbackInfoReturnable<Integer> cir) {
        if (Create.RAILWAYS == null || Create.RAILWAYS.trains == null || id == null) {
            return;
        }
        Train existing = Create.RAILWAYS.trains.get(id);
        if (existing instanceof HexieShadowTrain shadow && !shadow.allowRemovalFromManager) {
            if (source != null) {
                source.sendFailure(Component.literal(
                        "Train " + (shadow.name != null ? shadow.name.getString() : id.toString().substring(0, 8))
                                + " is managed by HeXie and cannot be deleted via /create train remove."));
            }
            cir.setReturnValue(0);
        }
    }
}
