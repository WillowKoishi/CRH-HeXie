package willow.train.hexie.mc.neoforge1211.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;

/** Keeps normal gravity/travel active on the client while riding or standing on a carriage over unloaded chunks. */
@Mixin(LivingEntity.class)
public abstract class MixinCarriagePlayerTerrain {
    @ModifyExpressionValue(method = "travel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;hasChunkAt(Lnet/minecraft/core/BlockPos;)Z"))
    private boolean hexie$normalGravityOnCarriage(boolean loaded) {
        if (loaded) return true;
        if (!((Object) this instanceof Player player) || !player.level().isClientSide) return false;
        return ClientCarriagePhysicsController.mountedOrStandingCarriageId(player) != null
                || (player.isLocalPlayer() && ClientCarriagePhysicsController.isLocalPlayerAttached());
    }
}
