package willow.train.hexie.mc.neoforge1211.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.luggage.SuitcaseDataComponents;

/** Suppresses vanilla's miniature third-person hand item for suitcases because HeXieRenderEngine draws the grounded rolling suitcase. */
@Mixin(ItemInHandLayer.class)
public abstract class MixinSuitcaseItemInHandLayer {
    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void hexie$skipMiniSuitcaseInHand(LivingEntity entity, ItemStack stack, ItemDisplayContext ctx,
                                              HumanoidArm arm, PoseStack pose, MultiBufferSource buffers,
                                              int light, CallbackInfo ci) {
        if (entity instanceof Player && SuitcaseDataComponents.isSuitcase(stack)) {
            ci.cancel();
        }
    }
}
