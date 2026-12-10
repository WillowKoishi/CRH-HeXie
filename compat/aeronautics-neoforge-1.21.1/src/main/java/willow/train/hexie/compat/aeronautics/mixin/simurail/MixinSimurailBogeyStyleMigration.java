package willow.train.hexie.compat.aeronautics.mixin.simurail;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.running.bogey.BogeyStyleMigration;

/** Migrates legacy {@code hexie:df11gbogey} style IDs before SimuRail resolves {@code BogeyType}. */
@Pseudo
@Mixin(targets = "com.crystaelix.simurail.api.bogey.BogeyType", remap = false)
public abstract class MixinSimurailBogeyStyleMigration {
    @Inject(method = "read(Lnet/minecraft/nbt/CompoundTag;)Lcom/crystaelix/simurail/api/bogey/BogeyType;",
            at = @At("HEAD"), remap = false, require = 1)
    private static void hexie$migrateSteamStyle(CompoundTag tag, CallbackInfoReturnable<?> callback) {
        ResourceLocation saved = ResourceLocation.tryParse(tag.getString("style"));
        ResourceLocation size = ResourceLocation.tryParse(tag.getString("size"));
        if (saved == null) return;
        BlockId savedId = new BlockId(saved.getNamespace(), saved.getPath());
        BlockId sizeId = size == null ? null : new BlockId(size.getNamespace(), size.getPath());
        BlockId normalized = BogeyStyleMigration.normalizeStyle(savedId, sizeId);
        if (normalized != null && !normalized.equals(savedId)) {
            tag.putString("style", normalized.toString());
        }
    }
}
