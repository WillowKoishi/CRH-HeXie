package dev.hexie.renderer.sodium.mixin;

import dev.hexie.renderer.neoforge.AtmosphereColors;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.util.CubicSampler;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = FogRenderer.class, priority = 800)
abstract class VanillaFogColorMixin {
    @Redirect(method = "setupColor", require = 0, at = @At(value = "INVOKE", target =
            "Lnet/minecraft/util/CubicSampler;gaussianSampleVec3(Lnet/minecraft/world/phys/Vec3;" +
            "Lnet/minecraft/util/CubicSampler$Vec3Fetcher;)Lnet/minecraft/world/phys/Vec3;"))
    private static Vec3 hexie$sampleFog(Vec3 point, CubicSampler.Vec3Fetcher colors) {
        return AtmosphereColors.sample(point, colors);
    }
}
