package dev.hexie.renderer.sodium.mixin;

import dev.hexie.renderer.neoforge.AtmosphereColors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.CubicSampler;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = ClientLevel.class, priority = 800)
abstract class VanillaSkyColorMixin {
    @Redirect(method = "getSkyColor", require = 0, at = @At(value = "INVOKE", target =
            "Lnet/minecraft/util/CubicSampler;gaussianSampleVec3(Lnet/minecraft/world/phys/Vec3;" +
            "Lnet/minecraft/util/CubicSampler$Vec3Fetcher;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 hexie$sampleSky(Vec3 point, CubicSampler.Vec3Fetcher colors) {
        return AtmosphereColors.sample(point, colors);
    }
}
