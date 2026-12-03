package willow.train.hexie.compat.mixins.create;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.simibubi.create.Create;
import com.simibubi.create.content.schematics.SchematicExport;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import willow.train.hexie.compat.sticker.TemplateStickers;

/** Writes the complete sticker snapshot at Create's final export boundary, after template processing. */
@Mixin(value = SchematicExport.class, remap = false)
public abstract class MixinSchematicExportStickers {
    @WrapOperation(method = "saveSchematic", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/nbt/NbtIo;writeCompressed(Lnet/minecraft/nbt/CompoundTag;Ljava/io/OutputStream;)V"),
            require = 1)
    private static void hexie$writeCompleteStickers(CompoundTag data, OutputStream output, Operation<Void> original,
                                                   Path directory, String fileName, boolean overwrite,
                                                   Level level, BlockPos first, BlockPos second) throws IOException {
        BlockPos min = new BlockPos(Math.min(first.getX(), second.getX()), Math.min(first.getY(), second.getY()),
                Math.min(first.getZ(), second.getZ()));
        BlockPos max = new BlockPos(Math.max(first.getX(), second.getX()), Math.max(first.getY(), second.getY()),
                Math.max(first.getZ(), second.getZ()));
        var captured = TemplateStickers.captureForExport(level, min, max);
        TemplateStickers.writeToTag(data, captured.entries(), captured.images());
        original.call(data, output);
        if (!captured.isEmpty()) {
            Create.LOGGER.info("Saved {} custom stickers and {} embedded images in schematic {}",
                    captured.entries().size(), captured.images().size(), fileName);
        }
    }
}
