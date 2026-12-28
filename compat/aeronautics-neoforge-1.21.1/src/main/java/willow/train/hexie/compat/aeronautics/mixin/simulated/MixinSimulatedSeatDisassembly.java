package willow.train.hexie.compat.aeronautics.mixin.simulated;

import com.llamalad7.mixinextras.sugar.Local;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper.AssemblyTransform;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.base.HexieSeatEntity;

/** Simulated moves and rotates the entity itself, bypassing Sable's moveOtherStuff on disassembly. */
@Pseudo
@Mixin(targets = "dev.simulated_team.simulated.util.SimAssemblyHelper", remap = false)
abstract class MixinSimulatedSeatDisassembly {
    @Inject(method = "disassembleSubLevel", remap = false, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;setPos(Lnet/minecraft/world/phys/Vec3;)V"))
    private static void hexie$moveSeatAnchor(CallbackInfo ci, @Local Entity entity,
                                            @Local AssemblyTransform transform, @Local ObjectArrayList<BlockPos> blocks) {
        if (entity instanceof HexieSeatEntity seat && seat.attachedCarriageId().isEmpty()) {
            seat.moveBlockAnchor(transform.apply(seat.seatAnchor()));
            var console = seat.consolePosOptional().orElse(null);
            if (console != null && blocks.contains(console)) {
                seat.moveCabConsole(transform.apply(console));
            }
        }
    }
}
