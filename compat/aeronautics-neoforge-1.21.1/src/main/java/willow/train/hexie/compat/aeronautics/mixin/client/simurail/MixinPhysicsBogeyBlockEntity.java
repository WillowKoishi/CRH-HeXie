package willow.train.hexie.compat.aeronautics.mixin.client.simurail;

import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.HexieCore;
import willow.train.hexie.compat.aeronautics.bogey.CoreBackedCreateBogeyRenderer;

/** Supplies live speed data for QJ steam locomotive valve gear animation on SimuRail physics bogeys. */
@Pseudo
@Mixin(targets = "com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity", remap = false)
public abstract class MixinPhysicsBogeyBlockEntity {
    @Shadow
    public double visualSpeed;

    @Inject(method = "getBogeyData", at = @At("RETURN"), remap = false, require = 1)
    private void hexie$updateQJAnimationData(CallbackInfoReturnable<CompoundTag> callback) {
        CompoundTag data = callback.getReturnValue();
        String style = data.getString("BogeyStyle");
        if (!(HexieCore.MOD_ID + ":loco").equals(style)
                && !(HexieCore.MOD_ID + ":steambogey").equals(style)) {
            return;
        }
        data.putBoolean(CoreBackedCreateBogeyRenderer.PHYSICS_BOGEY_KEY, true);
        data.putFloat(CoreBackedCreateBogeyRenderer.TRAIN_SPEED_KEY, (float) (-visualSpeed / 20.0));
    }
}
