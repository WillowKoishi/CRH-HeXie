package willow.train.hexie.mc.neoforge1211.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;

/** Include client-only train collision in vanilla's choice of standing, crouching or crawling. */
@Mixin(Player.class)
public abstract class MixinCarriagePlayerPose {
    @ModifyReturnValue(method = "canPlayerFitWithinBlocksAndEntitiesWhen", at = @At("RETURN"))
    private boolean hexie$checkTrainHeadroom(boolean fits, Pose pose) {
        if (!fits || (pose != Pose.STANDING && pose != Pose.CROUCHING)) return fits;
        return !((Object) this instanceof LocalPlayer local)
                || ClientCarriagePhysicsController.hasPoseHeadroom(local, pose);
    }
}
