package willow.train.hexie.mc.neoforge1211.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;

/**
 * Client-only RemotePlayer sync hook keeping other players locked strictly to their carriage-block-relative
 * coordinates without vanilla world-space {@code lerpTo} drift and driving limb swing from local walking only.
 */
@Mixin(RemotePlayer.class)
public abstract class MixinRemotePlayerCarriageSync {
    @WrapOperation(method = "aiStep", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/RemotePlayer;lerpPositionAndRotationStep(IDDDDD)V"))
    private void hexie$preserveCarriageRelativePosition(RemotePlayer player, int steps, double x, double y, double z,
                                                        double yaw, double pitch, Operation<Void> original) {
        if (!player.isPassenger() && ClientCarriagePhysicsController.isRemotePlayerAttached(player)) {
            x = player.getX();
            y = player.getY();
            z = player.getZ();
        }
        original.call(player, steps, x, y, z, yaw, pitch);
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/RemotePlayer;calculateEntityAnimation(Z)V"))
    private void hexie$driveWalkAnimFromCarriageLocalMotion(RemotePlayer player, boolean flying,
                                                            Operation<Void> original) {
        if (player.isPassenger() || !ClientCarriagePhysicsController.isRemotePlayerAttached(player)) {
            original.call(player, flying);
            return;
        }
        Vec3 localMove = ClientCarriagePhysicsController.remoteLocalWalkDelta(player);
        if (Math.abs(localMove.y) < 0.05) {
            player.setOnGround(true);
        }
        float speed = (float) Math.min(localMove.horizontalDistance() * 4.0, 1.0);
        player.walkAnimation.update(speed, 0.4f);
    }
}
