package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;

/**
 * Captures client-side dismount from a moving {@link HexieSeatEntity} before vanilla ejects the player
 * into thin air, resolving exact carriage-local dismount feet via {@link HexieSeatEntity#resolveSafeDismountLocalFeet}
 * ({@code :core SeatDismountSolver}) and handing off to {@link ClientCarriagePhysicsController#beginDismountToStanding}.
 */
@Mixin(Entity.class)
public abstract class MixinDrivingConsoleDismountSync {
    @Inject(method = "removePassenger", at = @At("HEAD"))
    private void hexie$captureCarriageSeatDismount(Entity passenger, CallbackInfo ci) {
        if ((Object) this instanceof HexieSeatEntity seat && seat.level().isClientSide
                && passenger instanceof Player player && player == Minecraft.getInstance().player) {
            seat.attachedCarriageId().ifPresent(carId -> {
                Vec localFeet = seat.attachedLocalPos().isPresent()
                        ? seat.resolveSafeDismountLocalFeet(player)
                        : null;
                ClientCarriagePhysicsController.beginDismountToStanding(player, carId, localFeet);
            });
        }
    }
}
