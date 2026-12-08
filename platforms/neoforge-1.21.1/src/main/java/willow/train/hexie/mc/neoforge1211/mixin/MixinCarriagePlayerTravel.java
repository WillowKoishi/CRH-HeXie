package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.consist.ServerCarriagePlayerManager;

/** The client owns travel both during seat handoff and while standing on our carriages. */
@Mixin(Player.class)
public abstract class MixinCarriagePlayerTravel {
    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void hexie$clientResolvedTravel(Vec3 input, CallbackInfo ci) {
        if (!((Object) this instanceof ServerPlayer player)) return;
        if (!player.isPassenger() && ServerCarriagePlayerManager.isCarried(player.getUUID())) {
            ci.cancel();
        }
    }
}
