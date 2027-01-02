package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.station.NoodleFork;
import willow.train.hexie.mc.neoforge1211.station.client.DiningClient;

@Mixin(HumanoidModel.class)
abstract class MixinDiningArm<T extends LivingEntity> {
    @Shadow @Final public ModelPart rightArm;
    @Shadow @Final public ModelPart leftArm;

    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    private void hexie$dine(T entity, float stride, float swing, float age, float yaw, float pitch, CallbackInfo ci) {
        if (!(entity.getUseItem().getItem() instanceof NoodleFork)) return;
        boolean right = (entity.getMainArm()==HumanoidArm.RIGHT) == (entity.getUsedItemHand()==InteractionHand.MAIN_HAND);
        var arm = right ? rightArm : leftArm;
        float f = DiningClient.lift((entity.getTicksUsingItem()+age-entity.tickCount)%30/30);
        arm.xRot = -1.05f-.99f*f;
        arm.yRot = (right ? -1 : 1)*(.16f+.32f*f);
        arm.zRot = 0;
    }
}
