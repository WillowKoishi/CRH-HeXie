package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.luggage.SuitcaseDataComponents;
import willow.train.hexie.mc.neoforge1211.luggage.client.SuitcaseHeldClientRenderer;

/**
 * Adjusts third-person arm posture when a player is dragging a suitcase in main hand, offhand, or both hands:
 * reaches slightly downward/backward to grip the telescopic handle and suppresses normal walk swing.
 */
@Mixin(HumanoidModel.class)
public abstract class MixinSuitcasePlayerModel<T extends LivingEntity> {
    @Shadow @Final public ModelPart rightArm;
    @Shadow @Final public ModelPart leftArm;

    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    private void hexie$applySuitcaseArmPose(T entity, float limbSwing, float limbSwingAmount, float ageInTicks,
                                            float netHeadYaw, float headPitch, CallbackInfo ci) {
        if (!(entity instanceof AbstractClientPlayer player) || player.isSpectator()) return;
        boolean mainSuitcase = SuitcaseDataComponents.isSuitcase(player.getMainHandItem());
        boolean offSuitcase = SuitcaseDataComponents.isSuitcase(player.getOffhandItem());
        if (!mainSuitcase && !offSuitcase) return;

        boolean mainIsRight = player.getMainArm() == HumanoidArm.RIGHT;
        boolean rightHolding = (mainSuitcase && mainIsRight) || (offSuitcase && !mainIsRight);
        boolean leftHolding = (mainSuitcase && !mainIsRight) || (offSuitcase && mainIsRight);
        boolean sitting = player.isPassenger();

        if (rightHolding && !(player.swinging && player.swingingArm == (mainIsRight ? net.minecraft.world.InteractionHand.MAIN_HAND : net.minecraft.world.InteractionHand.OFF_HAND))) {
            float reach = sitting ? -0.22f : SuitcaseHeldClientRenderer.armReachTilt(player, true);
            rightArm.xRot = reach;
            rightArm.zRot = sitting ? 0.08f : 0.12f;
            rightArm.yRot = 0.0f;
        }
        if (leftHolding && !(player.swinging && player.swingingArm == (mainIsRight ? net.minecraft.world.InteractionHand.OFF_HAND : net.minecraft.world.InteractionHand.MAIN_HAND))) {
            float reach = sitting ? -0.22f : SuitcaseHeldClientRenderer.armReachTilt(player, false);
            leftArm.xRot = reach;
            leftArm.zRot = sitting ? -0.08f : -0.12f;
            leftArm.yRot = 0.0f;
        }
    }
}
