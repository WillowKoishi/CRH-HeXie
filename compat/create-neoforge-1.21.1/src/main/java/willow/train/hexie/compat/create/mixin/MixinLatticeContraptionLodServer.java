package willow.train.hexie.compat.create.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;

/** Lattice draws a fallback mesh when Create skips the native pass, even for nearby shadows. */
@Pseudo
@Mixin(targets = "cn.kycraft.lattice.create.content.contraption.ContraptionLodServer", remap = false)
public abstract class MixinLatticeContraptionLodServer {
    @Inject(method = "joined(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Entity;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void hexie$skipShadowLod(ServerLevel level, Entity entity, CallbackInfo ci) {
        if (entity instanceof ShadowCarriageEntity) ci.cancel();
    }
}
