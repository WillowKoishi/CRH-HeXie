package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.simibubi.create.content.contraptions.behaviour.MovementContext;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.cee.PantographMounting;
import willow.train.hexie.compat.create.shadow.ShadowCarriageContraption;

/** Applies the roof offset to P&W's catenary search position while the pantograph is moving. */
@Pseudo
@Mixin(targets = "de.mrjulsen.paw.blockentity.PantographMovementBehaviour", remap = false)
public abstract class MixinPawPantographMovement {
    @ModifyExpressionValue(method = "tick(Lcom/simibubi/create/content/contraptions/behaviour/MovementContext;)V",
            at = @At(value = "NEW", target = "(DDD)Lorg/joml/Vector3d;"), require = 0)
    private Vector3d hexie$lowerWireSearch(Vector3d position, MovementContext context) {
        double mount = PantographMounting.movingOffset(context);
        if (mount == 0 && !(context.contraption instanceof ShadowCarriageContraption)) return position;
        double amount = mount + 0.81640625 - 0.5;
        Vec3 offset = context.rotation.apply(new Vec3(0, amount, 0));
        return position.set(context.position.x + offset.x, context.position.y + offset.y, context.position.z + offset.z);
    }
}
