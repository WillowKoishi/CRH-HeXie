package willow.train.hexie.mc.neoforge1211.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;

/**
 * Client-only {@link Entity#move} movement hook applying pure-Java carriage &amp; static head-shell SAT
 * resolution directly inside {@code Entity.move()} so Minecraft natively treats carriage passengers
 * as walking on solid ground ({@code onGround = true}, {@code verticalCollisionBelow = true},
 * normal ground friction, jumping, sprinting, crouch-edge protection, and footsteps).
 */
@Mixin(Entity.class)
public abstract class MixinCarriageEntityMove {
    @WrapOperation(
            method = "move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;maybeBackOffFromEdge(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/entity/MoverType;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 hexie$clampCarriageSneakEdge(
            Entity self, Vec3 movement, MoverType type, Operation<Vec3> original) {
        if (self.level() != null && self.level().isClientSide
                && ClientCarriagePhysicsController.isCarriageSneakControlled(self, type)) {
            // Skip vanilla maybeBackOffFromEdge when standing on a carriage (empty world air below
            // would otherwise zero out dx/dz completely!) and use carriage-aware crouch-edge clamping.
            return ClientCarriagePhysicsController.clampSneakInEntityMove(self, type, movement);
        }
        return original.call(self, movement, type);
    }

    @ModifyVariable(
            method = "move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V",
            at = @At("STORE"),
            ordinal = 1)
    private Vec3 hexie$resolveCarriageInEntityMove(Vec3 worldAllowed, MoverType type, Vec3 movement) {
        Entity self = (Entity) (Object) this;
        if (self.level() != null && self.level().isClientSide) {
            return ClientCarriagePhysicsController.resolveInEntityMove(self, movement, worldAllowed);
        }
        return worldAllowed;
    }

    @WrapOperation(
            method = "move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;setOnGroundWithMovement(ZLnet/minecraft/world/phys/Vec3;)V"))
    private void hexie$setOnGroundOnCarriage(
            Entity self, boolean onGround, Vec3 movement, Operation<Void> original) {
        if (self.level() != null && self.level().isClientSide
                && !onGround
                && ClientCarriagePhysicsController.isEntityGroundedOnCarriage(self)) {
            onGround = true;
        }
        original.call(self, onGround, movement);
    }

    @WrapOperation(
            method = "move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;checkFallDamage(DZLnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;)V"))
    private void hexie$checkFallDamageOnCarriage(
            Entity self, double y, boolean onGround, BlockState state, BlockPos pos, Operation<Void> original) {
        if (self.level() != null && self.level().isClientSide
                && !onGround
                && ClientCarriagePhysicsController.isEntityGroundedOnCarriage(self)) {
            onGround = true;
        }
        original.call(self, y, onGround, state, pos);
    }

    @Inject(
            method = "move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V",
            at = @At("TAIL"))
    private void hexie$finishCarriageInEntityMove(MoverType type, Vec3 movement, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (self.level() != null && self.level().isClientSide) {
            ClientCarriagePhysicsController.finishInEntityMove(self);
        }
    }

    @ModifyReturnValue(method = "getBlockSpeedFactor()F", at = @At("RETURN"))
    private float hexie$carriageFloorSpeedFactor(float original) {
        Entity self = (Entity) (Object) this;
        if (original != 1.0f && self.level() != null && self.level().isClientSide
                && ClientCarriagePhysicsController.isEntityGroundedOnCarriage(self)) {
            return 1.0f;
        }
        return original;
    }

    @Inject(
            method = "playStepSound(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V",
            at = @At("HEAD"),
            cancellable = true)
    private void hexie$playCarriageStepSound(BlockPos pos, BlockState state, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (self.level() != null && self.level().isClientSide
                && state.isAir()
                && ClientCarriagePhysicsController.isEntityGroundedOnCarriage(self)) {
            self.playSound(SoundEvents.STONE_STEP, 0.15f, 1.0f);
            ci.cancel();
        }
    }
}
