package willow.train.hexie.mc.neoforge1211.compat;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;

/** Keeps Create's secondary axes, end caps and attachments aligned when a bench changes facing. */
public final class CreateBlockRotation {
    private CreateBlockRotation() {}

    public static BlockStateData rotate(BlockStateData source, BlockStateData rotated, int steps) {
        if (!"create".equals(source.blockId().namespace())) return rotated;
        var values = source.properties();
        String path = source.blockId().path();
        if ("metal_girder".equals(path)) return rotateGirder(values, rotated, steps);

        // Plain facing, axis and connections are already handled, even on blocks with no rotate hook.
        if (!values.containsKey("axis_along_first") && !values.containsKey("top_shaft")
                && !values.containsKey("sticky_top") && !values.containsKey("sticky_north")
                && !values.containsKey("backwards") && !"belt".equals(path)
                && !"fluid_tank".equals(path) && !"creative_fluid_tank".equals(path)) return rotated;

        BlockState state = BlockStateCodec.resolve(source);
        if (state == null) return rotated;
        // Never substitute a default for missing or unrecognised archive data.
        for (var property : state.getProperties()) {
            if (!BlockStateCodec.valueName(state, property).equals(values.get(property.getName()))) return rotated;
        }

        Rotation turn = switch (steps & 3) {
            case 1 -> Rotation.CLOCKWISE_90;
            case 2 -> Rotation.CLOCKWISE_180;
            case 3 -> Rotation.COUNTERCLOCKWISE_90;
            default -> Rotation.NONE;
        };
        BlockState next = state.rotate(turn);
        if (next == state || next.getBlock() != state.getBlock()) return rotated;
        Map<String, String> result = null;
        for (var property : state.getProperties()) {
            if (state.getValue(property).equals(next.getValue(property))) continue;
            String key = property.getName();
            String value = BlockStateCodec.valueName(next, property);
            if (value.equals(rotated.properties().get(key))) continue;
            if (result == null) result = new HashMap<>(rotated.properties());
            result.put(key, value);
        }
        return result == null ? rotated : new BlockStateData(rotated.blockId(), result, rotated.payload());
    }

    // Create 6.0.10 can overwrite the second connection with the first during its in-place swap.
    private static BlockStateData rotateGirder(Map<String, String> values, BlockStateData rotated, int steps) {
        if ((steps & 1) == 0) return rotated;
        String x = values.get("x");
        String z = values.get("z");
        if (("true".equals(x) && "false".equals(z)) || ("false".equals(x) && "true".equals(z))) {
            return rotated.withProperties(Map.of("x", z, "z", x));
        }
        return rotated;
    }
}
