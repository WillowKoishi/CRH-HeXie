package willow.train.hexie.compat.mixins.create;

import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.schematics.SchematicPrinter;
import com.simibubi.create.content.schematics.packet.SchematicPlacePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.sticker.TemplateStickers;

/** Restores custom stickers saved inside a Create schematic after creative direct placement finishes. */
@Mixin(value = SchematicPlacePacket.class, remap = false)
public abstract class MixinSchematicPlacePacketStickers {
    @Inject(method = "handle", at = @At("TAIL"))
    private void hexie$applyPlacedStickers(ServerPlayer player, CallbackInfo ci, @Local SchematicPrinter printer) {
        if (player != null && player.level() instanceof ServerLevel serverLevel && printer != null) {
            TemplateStickers.applyFromLevel(serverLevel, ((SchematicPrinterAccessor) printer).hexie$getBlockReader());
        }
    }
}
