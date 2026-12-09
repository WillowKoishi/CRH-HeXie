package willow.train.hexie.compat.createmigrate.mixin;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.trains.bogey.AbstractBogeyBlock;
import com.simibubi.create.content.trains.entity.CarriageBogey;
import com.simibubi.create.content.trains.graph.DimensionPalette;
import com.simibubi.create.content.trains.graph.TrackGraph;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Prevents {@link CarriageBogey#read(CompoundTag, TrackGraph, DimensionPalette)} from throwing a
 * {@link ClassCastException} (which aborts the entire {@code create_tracks.dat} load and drops all
 * Create {@link TrackGraph}s and {@code Train}s) when a legacy {@code <= 1.1.3} save references a
 * HeXie bogey block (now {@code StandaloneBogeyBlock}) or any removed third-party bogey block.
 *
 * <p>Substitutes {@code create:small_bogey} during deserialization and preserves the original
 * block ID under {@code BogeyData.HexieLegacyBogeyBlock} so {@code LegacyCreateTrainMigrator}
 * recovers the exact canonical HeXie bogey model and removes the legacy Create train cleanly.</p>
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
        Block block = rl != null ? BuiltInRegistries.BLOCK.get(rl) : null;
        if (block instanceof AbstractBogeyBlock<?>) {
            return tag;
        }
        CompoundTag sanitized = tag.copy();
        ResourceLocation fallbackKey = BuiltInRegistries.BLOCK.getKey(AllBlocks.SMALL_BOGEY.get());
        sanitized.putString("Type", fallbackKey.toString());
        CompoundTag bogeyData = sanitized.contains("BogeyData", Tag.TAG_COMPOUND)
                ? sanitized.getCompound("BogeyData").copy()
                : new CompoundTag();
        if (rawType != null && !rawType.isBlank()) {
            bogeyData.putString("HexieLegacyBogeyBlock", rawType);
        }
        sanitized.put("BogeyData", bogeyData);
        return sanitized;
    }
}
