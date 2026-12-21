package willow.train.hexie.mc.neoforge1211.codec;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.animation.graph.CarriageRenderEmitter;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.mc.neoforge1211.signage.PanelDisplayMount;
import willow.train.hexie.signage.PanelConversionCatalog;

/** Converts between archive properties and registered block states without reading a level. */
public final class BlockStateCodec {
    private BlockStateCodec() {}

    /**
     * A missing registry entry must remain distinguishable from a request to place air.
     * Keep defaults for missing or obsolete properties in older archives.
     */
    public static @Nullable BlockState resolve(@Nullable BlockStateData data) {
        if (data == null || data.isAir()) return Blocks.AIR.defaultBlockState();
        var id = ResourceLocation.tryBuild(data.blockId().namespace(), data.blockId().path());
        if (id == null) return null;
        var block = BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
        if (block == null) return null;
        BlockState state = block.defaultBlockState();
        // Old panel archives can carry a conversion key instead of the registered property.
        if (state.hasProperty(PanelDisplayMount.PROPERTY)
                && !data.properties().containsKey(PanelDisplayMount.PROPERTY.getName())) {
            String mount = data.properties().get(PanelConversionCatalog.PROP_DISPLAY_MOUNT);
            if (mount != null) state = apply(state, PanelDisplayMount.PROPERTY, mount);
        }
        for (var entry : data.properties().entrySet()) {
            state = applyIfKnown(state, entry.getKey(), entry.getValue());
        }
        return state;
    }

    /** For read-only queries that should ignore an unavailable block. */
    public static BlockState resolveOrAir(@Nullable BlockStateData data) {
        BlockState state = resolve(data);
        return state == null ? Blocks.AIR.defaultBlockState() : state;
    }

    public static BlockState applyIfKnown(BlockState state, String key, String raw) {
        Property<?> property = state.getBlock().getStateDefinition().getProperty(key);
        return property == null ? state : apply(state, property, raw);
    }

    private static <T extends Comparable<T>> BlockState apply(BlockState state, Property<T> property, String raw) {
        T value = property.getValue(raw).orElse(null);
        return value == null ? state : state.setValue(property, value);
    }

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

    public static <T extends Comparable<T>> String valueName(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }
}
