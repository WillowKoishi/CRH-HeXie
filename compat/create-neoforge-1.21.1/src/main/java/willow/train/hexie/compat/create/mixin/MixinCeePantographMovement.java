package willow.train.hexie.compat.create.mixin;

import com.george_vi.electroenergetics.content.railway_electrification.pantograph.PantographBlock;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.compat.create.cee.PantographMounting;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;

@Pseudo
@Mixin(targets = "com.george_vi.electroenergetics.content.railway_electrification.pantograph.PantographMovementBehaviour", remap = false)
public abstract class MixinCeePantographMovement implements PantographMounting.CeeWireProbe {
    @Override
    @Invoker("checkCatenary")
    public abstract Vec3 hexie$checkCatenary(Vec3 start, Vec3 end, Vec3 center, MovementContext context, float halfReach);

    @Inject(require = 0, method = "tick", at = @At("HEAD"), cancellable = true)
    private void hexie$waitForCarriage(MovementContext context, CallbackInfo callback) {
        if (context.contraption.entity instanceof com.simibubi.create.content.trains.entity.CarriageContraptionEntity entity
                && entity.getCarriage() == null) callback.cancel();
    }

    // Let CEE handle both the animation and the electrical transition. Keep Create's
    // controller flag independent so re-enabling a group cannot raise a manually lowered arm.
    @ModifyExpressionValue(method = "tick", require = 0, at = @At(value = "FIELD",
            target = "Lcom/simibubi/create/content/contraptions/behaviour/MovementContext;disabled:Z"))
    private boolean hexie$lowered(boolean disabled, MovementContext context) {
        return disabled || (context.contraption.entity instanceof ShadowCarriageEntity
                && context.blockEntityData.contains(PantographMounting.CEE_RAISED)
                && !context.blockEntityData.getBoolean(PantographMounting.CEE_RAISED));
    }

    @Inject(method = "tick", at = @At("TAIL"), require = 0)
    private void hexie$raiseWithoutWire(MovementContext context, CallbackInfo callback) {
        if (context.disabled || !(context.contraption.entity instanceof ShadowCarriageEntity)
                || !context.blockEntityData.getBoolean(PantographMounting.CEE_RAISED)) return;
        // CEE selects zero when it finds no wire. Use its stationary heights only in
        // that case, leaving real contact heights and the server's circuit untouched.
        if (context.blockEntityData.getFloat("ExtensionState") == 0) {
            context.blockEntityData.putFloat("ExtensionState", context.state.getValue(PantographBlock.DOUBLE) ? 1.7f : .85f);
        }
    }

    @ModifyExpressionValue(require = 0, method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;add(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;", ordinal = 0))
    private Vec3 hexie$moveSearch(Vec3 original, MovementContext context) {
        return original.add(context.rotation.apply(new Vec3(0, PantographMounting.movingOffset(context), 0)));
    }
    @Inject(require = 0, method = "getConnectorPos", at = @At("RETURN"), cancellable = true)
    private void hexie$moveContact(float extension, MovementContext context, CallbackInfoReturnable<Vec3> callback) {
        double offset = PantographMounting.movingOffset(context);
        callback.setReturnValue(callback.getReturnValue().add(context.rotation.apply(new Vec3(0, offset, 0))));
    }

}
