package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.ContraptionHandlerClient;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.InputEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.shadow.ShadowCarriageEntity;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;

/** Create cancels use on any ray hit, even when the mirrored block has no interactor. */
@Mixin(value = ContraptionHandlerClient.class, remap = false)
public abstract class MixinShadowContraptionInteraction {
    @WrapOperation(method = "rightClickingOnContraptionsGetsHandledLocally", at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/contraptions/ContraptionHandlerClient;rayTraceContraption("
                    + "Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;"
                    + "Lcom/simibubi/create/content/contraptions/AbstractContraptionEntity;)Lnet/minecraft/world/phys/BlockHitResult;"))
    private static BlockHitResult hexie$skipToolShadow(Vec3 from, Vec3 to, AbstractContraptionEntity entity,
            Operation<BlockHitResult> original, InputEvent.InteractionKeyMappingTriggered event) {
        if (entity instanceof ShadowCarriageEntity
                && NeoForgeConsistClientBridge.hasCarriageTool(Minecraft.getInstance().player, event.getHand())) {
            return null;
        }
        return original.call(from, to, entity);
    }
}
