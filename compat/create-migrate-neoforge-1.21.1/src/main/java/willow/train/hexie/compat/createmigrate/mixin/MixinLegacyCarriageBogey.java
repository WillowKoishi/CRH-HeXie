package willow.train.hexie.compat.createmigrate.mixin;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Old HeXie bogey blocks are no longer Create bogey classes. Protect Create's cast without
 * claiming the train. A regular train keeps its Create lifecycle, even with such a bogey.
 */
@Mixin(value = CarriageBogey.class, remap = false)
public abstract class MixinLegacyCarriageBogey {

    @ModifyVariable(method = "read", at = @At("HEAD"), argsOnly = true, index = 0)
    private static CompoundTag hexieMigrate$sanitizeLegacyBogeyType(CompoundTag tag) {
        if (tag == null) {
            return null;
        }
        String rawType = tag.getString("Type");
        ResourceLocation rl = ResourceLocation.tryParse(rawType);
        if (rl == null || !"hexie".equals(rl.getNamespace())) return tag;
        Block block = BuiltInRegistries.BLOCK.get(rl);
        if (block instanceof AbstractBogeyBlock<?>) {
            return tag;
        }
        CompoundTag sanitized = tag.copy();
        ResourceLocation fallbackKey = BuiltInRegistries.BLOCK.getKey(AllBlocks.SMALL_BOGEY.get());
        sanitized.putString("Type", fallbackKey.toString());
        CompoundTag bogeyData = sanitized.contains("BogeyData", Tag.TAG_COMPOUND)
                ? sanitized.getCompound("BogeyData").copy()
                : new CompoundTag();
        bogeyData.putString("HexieLegacyBogeyBlock", rawType);
        sanitized.put("BogeyData", bogeyData);
        return sanitized;
    }
}
