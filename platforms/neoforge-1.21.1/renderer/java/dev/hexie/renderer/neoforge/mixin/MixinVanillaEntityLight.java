package dev.hexie.renderer.neoforge.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.hexie.renderer.mc.ForwardLight;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Supplies HeXie local lamp packed light to ALL world entities (living and non-living) both with
 * and without Sodium whenever {@link ForwardLight} is active.
 */
@Mixin(value = EntityRenderDispatcher.class, remap = false)
abstract class MixinVanillaEntityLight {
    @ModifyReturnValue(method = "getPackedLightCoords(Lnet/minecraft/world/entity/Entity;F)I", at = @At("RETURN"))
    private int hexie$packedEntityLight(int original, Entity entity, float partial) {
        if (entity == null || !ForwardLight.isActive()) return original;
        int origBlock = LightTexture.block(original);
        if (origBlock >= 15) return original;
        var pos = entity.position();
        var interp = entity.getPosition(partial);
        var bounds = entity.getBoundingBoxForCulling();
        double cx = (bounds.minX + bounds.maxX) * 0.5 + (interp.x - pos.x);
        double cy = (bounds.minY + bounds.maxY) * 0.5 + (interp.y - pos.y);
        double cz = (bounds.minZ + bounds.maxZ) * 0.5 + (interp.z - pos.z);
        int light = ForwardLight.blockLightAt(cx, cy, cz);
        return light <= origBlock ? original : LightTexture.pack(light, LightTexture.sky(original));
    }
}
