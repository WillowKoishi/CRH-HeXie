package willow.train.hexie.mc.neoforge1211.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.consist.ClientCarriagePhysicsController;

@Mixin(PlayerRenderer.class)
public abstract class MixinCarriagePlayerRenderer {
    @WrapMethod(method = "render(Lnet/minecraft/client/player/AbstractClientPlayer;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V")
    private void hexie$followPlayerPosition(AbstractClientPlayer player, float yaw, float partial, PoseStack stack,
                                            MultiBufferSource buffers, int light, Operation<Void> original) {
        ClientCarriagePhysicsController.renderPlayer(player, partial, stack,
                () -> original.call(player, yaw, partial, stack, buffers, light));
    }

    @Inject(method = "setupRotations(Lnet/minecraft/client/player/AbstractClientPlayer;Lcom/mojang/blaze3d/vertex/PoseStack;FFFF)V",
            at = @At("HEAD"), require = 1, allow = 1)
    private void hexie$followBodyTilt(AbstractClientPlayer player, PoseStack stack, float bob, float yaw,
                                      float partial, float scale, CallbackInfo ci) {
        var rendererOffset = ((PlayerRenderer) (Object) this).getRenderOffset(player, partial);
        // LivingEntityRenderer's inner pose contains the model and its equipment,
        // and is popped before name tags, shadows, or other entities are rendered.
        ClientCarriagePhysicsController.rotatePlayerModel(player, partial, stack, rendererOffset, scale);
    }
}
