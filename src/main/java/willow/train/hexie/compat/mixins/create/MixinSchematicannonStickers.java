package willow.train.hexie.compat.mixins.create;

import com.simibubi.create.content.schematics.SchematicPrinter;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.compat.sticker.TemplateStickers;

/** Restores custom stickers saved inside a Create schematic when the Schematicannon finishes printing. */
@Mixin(value = SchematicannonBlockEntity.class, remap = false)
public abstract class MixinSchematicannonStickers {
    @Shadow public SchematicPrinter printer;

    @Inject(method = "finishedPrinting", at = @At("HEAD"))
    private void hexie$applyPrintedStickers(CallbackInfo ci) {
        var level = ((BlockEntity) (Object) this).getLevel();
        if (level instanceof ServerLevel serverLevel && printer != null) {
            TemplateStickers.applyFromLevel(serverLevel, ((SchematicPrinterAccessor) printer).hexie$getBlockReader());
        }
    }
}
