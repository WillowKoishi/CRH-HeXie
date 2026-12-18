package willow.train.hexie.mc.neoforge1211.codec;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.animation.graph.CarriageRenderEmitter;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;

/** Converts an already loaded block without looking it up in the world a second time. */
public final class BlockStateCodec {
    private BlockStateCodec() {}

    public static BlockStateData capture(Level level, BlockState state, @Nullable BlockEntity be) {
        return toData(state, BlockEntityPayloadCodec.fromBlockEntity(be, level.registryAccess()));
    }

    public static BlockStateData toData(BlockState state, Optional<CellPayload> payload) {
        if (state.isAir()) return BlockStateData.AIR;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (id == null) return BlockStateData.AIR;
        return new BlockStateData(new BlockId(id.getNamespace(), id.getPath()), properties(state), payload);
    }

    public static Map<String, String> properties(BlockState state) {
        if (state.getProperties().isEmpty()) return Map.of();
        return Map.copyOf(collect(state, new LinkedHashMap<>()));
    }

    public static String geometryId(BlockState state) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id == null ? "" : geometryId(id, state);
    }

    public static String geometryId(ResourceLocation id, BlockState state) {
        var props = state.getProperties().isEmpty() ? Map.<String, String>of() : collect(state, new TreeMap<>());
        return CarriageRenderEmitter.blockStateGeometryId(id.toString(), props);
    }

    private static Map<String, String> collect(BlockState state, Map<String, String> out) {
        for (Property<?> property : state.getProperties()) {
            out.put(property.getName(), valueName(state, property));
        }
        return out;
    }

    private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }
}
