package willow.train.hexie.mc.neoforge1211.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;

/**
 * Client-only {@link LivingEntity} walking/climbing/anti-fall-flying hook for carriage passengers:
 * <ul>
 *   <li>Recognizes carriage-local ladders natively in {@link LivingEntity#onClimbable()};</li>
 *   <li>Prevents accidental Elytra/fall-flying misfires while standing/walking on a carriage;</li>
 *   <li>Drives local player limb swing strictly from carriage-local horizontal walk delta rather than train speed.</li>
 * </ul>
 */
@Mixin(LivingEntity.class)
public abstract class MixinCarriageLivingWalkState {
    @ModifyReturnValue(method = "onClimbable()Z", at = @At("RETURN"))
    private boolean hexie$onCarriageClimbable(boolean original) {
        if (original) return true;
        LivingEntity self = (LivingEntity) (Object) this;
        return self.level() != null && self.level().isClientSide
                && ClientCarriagePhysicsController.isEntityOnCarriageClimbable(self);
    }

    @ModifyReturnValue(method = "isFallFlying()Z", at = @At("RETURN"))
    private boolean hexie$preventFallFlyingOnCarriage(boolean original) {
        if (!original) return false;
        LivingEntity self = (LivingEntity) (Object) this;
        if (self.level() != null && self.level().isClientSide
                && self == Minecraft.getInstance().player
                && ClientCarriagePhysicsController.isLocalPlayerGroundedOnCarriage()) {
            return false;
        }
        return true;
    }

    @WrapMethod(method = "calculateEntityAnimation(Z)V")
    private void hexie$driveLocalWalkAnimFromCarriage(boolean includeHeight, Operation<Void> original) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (self.level() != null && self.level().isClientSide
                && self == Minecraft.getInstance().player
                && !self.isPassenger()
                && ClientCarriagePhysicsController.isLocalPlayerAttached()) {
            float speed = ClientCarriagePhysicsController.localWalkSpeedForAnimation(self);
            self.walkAnimation.update(speed, 0.4f);
            return;
        }
        original.call(includeHeight);
    }
}
