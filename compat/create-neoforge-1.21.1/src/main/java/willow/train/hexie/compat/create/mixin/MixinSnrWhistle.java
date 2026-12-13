package willow.train.hexie.compat.create.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.content.trains.schedule.ScheduleRuntime;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.create.shadow.CreateShadowTrainManager;

@Pseudo
@Mixin(targets = "com.railwayteam.railways.content.conductor.whistle.ConductorWhistleItem", remap = false)
public abstract class MixinSnrWhistle {
    @WrapOperation(method = "useOn", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/trains/schedule/ScheduleRuntime;returnSchedule(Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack hexie$keepConsoleItem(ScheduleRuntime runtime, HolderLookup.Provider provider, Operation<ItemStack> original) {
        if (CreateShadowTrainManager.suspendConsoleSchedule(runtime)) return ItemStack.EMPTY;
        return original.call(runtime, provider);
    }
}
