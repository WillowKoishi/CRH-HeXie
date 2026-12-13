package willow.train.hexie.compat.createmigrate.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.simibubi.create.content.trains.RailwaySavedData;
import com.simibubi.create.content.trains.graph.DimensionPalette;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.compat.createmigrate.LegacyTrainInbox;

@Mixin(value = RailwaySavedData.class, remap = false)
public abstract class MixinLegacyRailwaySavedData implements LegacyTrainInbox.Holder {
    @Unique private LegacyTrainInbox hexie$pending;

    @Override public LegacyTrainInbox hexie$inbox() { return hexie$pending; }
    @Override public void hexie$inbox(LegacyTrainInbox inbox) { hexie$pending = inbox; }

    @WrapMethod(method = "load(Lnet/minecraft/nbt/CompoundTag;Lnet/minecraft/core/HolderLookup$Provider;)Lcom/simibubi/create/content/trains/RailwaySavedData;")
    private static RailwaySavedData hexie$separateManagedTrains(CompoundTag tag, HolderLookup.Provider registries,
                                                               Operation<RailwaySavedData> original) {
        LegacyTrainInbox inbox = new LegacyTrainInbox();
        RailwaySavedData data = original.call(inbox.separate(tag), registries);
        if (!inbox.isEmpty()) {
            inbox.rememberOriginals(data);
            ((LegacyTrainInbox.Holder) (Object) data).hexie$inbox(inbox);
        }
        return data;
    }

    @ModifyExpressionValue(method = "save", at = @At(value = "NEW",
            target = "()Lcom/simibubi/create/content/trains/graph/DimensionPalette;"))
    private DimensionPalette hexie$keepDimensionIndices(DimensionPalette palette) {
        return hexie$pending == null || hexie$pending.isEmpty() ? palette : DimensionPalette.read(hexie$pending.palette());
    }

    @Inject(method = "save", at = @At("RETURN"))
    private void hexie$writePending(CompoundTag tag, HolderLookup.Provider registries,
                                    CallbackInfoReturnable<CompoundTag> cir) {
        if (hexie$pending != null) hexie$pending.appendTo(cir.getReturnValue());
    }
}
