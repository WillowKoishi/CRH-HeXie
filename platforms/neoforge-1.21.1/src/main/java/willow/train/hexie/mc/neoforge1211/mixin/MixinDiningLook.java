package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import willow.train.hexie.mc.neoforge1211.station.client.DiningClient;

@Mixin(value = Entity.class, priority = 1100)
abstract class MixinDiningLook {
    @ModifyVariable(method = "turn(DD)V", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private double hexie$liftFork(double vertical) {
        return (Object)this == Minecraft.getInstance().player ? DiningClient.drag(vertical) : vertical;
    }
}
