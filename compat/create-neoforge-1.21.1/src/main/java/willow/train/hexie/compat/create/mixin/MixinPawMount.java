package willow.train.hexie.compat.create.mixin;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.create.cee.PantographMounting;

@Pseudo
@Mixin(targets = "de.mrjulsen.paw.blockentity.PantographBlockEntity", remap = false)
public abstract class MixinPawMount implements PantographMounting.PawMount {
    @Unique private double hexie$mount = Double.NaN;
    @Shadow public abstract void setExpandable(boolean value);

    @Inject(method = "read", at = @At("TAIL"), require = 0)
    private void hexie$captureMount(CompoundTag tag, HolderLookup.Provider provider, boolean client, CallbackInfo ci) {
        hexie$mount = tag.contains(PantographMounting.OFFSET) ? tag.getDouble(PantographMounting.OFFSET) : Double.NaN;
    }

    public double hexie$offset() { return hexie$mount; }
    public void hexie$setExpandable(boolean expanded) { setExpandable(expanded); }
}
