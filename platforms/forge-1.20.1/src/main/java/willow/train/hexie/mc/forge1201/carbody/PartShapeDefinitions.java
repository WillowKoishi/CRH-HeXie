package willow.train.hexie.mc.forge1201.carbody;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Stable authored shape variants loaded verbatim from {@code /data/hexie/vehicle_part_shapes.json}. */
public final class PartShapeDefinitions {
    private static volatile Map<String, Map<Direction, VoxelShape>> shapes;

    private PartShapeDefinitions() {}

    public static VoxelShape get(String name, Direction facing) {
        Map<Direction, VoxelShape> shape = ensureLoaded().get(name);
        if (shape == null) {
            throw new IllegalArgumentException("Unknown vehicle part shape: " + name);
        }
        return shape.get(facing);
    }

    private static Map<String, Map<Direction, VoxelShape>> ensureLoaded() {
        Map<String, Map<Direction, VoxelShape>> cur = shapes;
        if (cur != null) return cur;
        synchronized (PartShapeDefinitions.class) {
            if (shapes == null) shapes = load();
            return shapes;
        }
    }

    private static VoxelShape boxes(JsonArray data) {
        VoxelShape shape = Shapes.empty();
        for (var element : data) {
            var b = element.getAsJsonArray();
            shape = Shapes.or(shape, Block.box(
                    b.get(0).getAsDouble(), b.get(1).getAsDouble(), b.get(2).getAsDouble(),
                    b.get(3).getAsDouble(), b.get(4).getAsDouble(), b.get(5).getAsDouble()));
        }
        return shape.optimize();
    }

    private static Map<String, Map<Direction, VoxelShape>> load() {
        var result = new HashMap<String, Map<Direction, VoxelShape>>();
        try (var stream = PartShapeDefinitions.class.getResourceAsStream("/data/hexie/vehicle_part_shapes.json")) {
            if (stream == null) throw new IllegalStateException("Missing /data/hexie/vehicle_part_shapes.json");
            for (var entry : JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                    .getAsJsonObject().entrySet()) {
                var data = entry.getValue().getAsJsonObject();
                var rotation = new DirectionalShape(boxes(data.getAsJsonArray("north")));
                var directions = new EnumMap<Direction, VoxelShape>(Direction.class);
                for (Direction facing : Direction.Plane.HORIZONTAL) {
                    directions.put(facing, data.has(facing.getName())
                            ? boxes(data.getAsJsonArray(facing.getName())) : rotation.get(facing));
                }
                result.put(entry.getKey(), Map.copyOf(directions));
            }
        } catch (IOException failure) {
            throw new ExceptionInInitializerError(failure);
        }
        return Map.copyOf(result);
    }
}
