package willow.train.hexie.world.blocks.carriage;

import com.google.gson.JsonParser;
import com.mojang.serialization.MapCodec;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.world.blocks.freeplace.FreePlaceBlock;

/** A fixed-model roof unit with a small placement probe and full-size installed geometry. */
public final class Carriage25AirConditionerBlock extends FreePlaceBlock {
    private final AABB modelBounds;

    public Carriage25AirConditionerBlock(Properties properties, String model) {
        super(properties, "hexie:" + model);
        try (var stream = Carriage25AirConditionerBlock.class.getResourceAsStream("/data/hexie/carriage25/" + model + ".json")) {
            if (stream == null) throw new IllegalStateException("Missing air-conditioner bounds: " + model);
            var box = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonArray("bounds");
            modelBounds = new AABB(box.get(0).getAsDouble(), box.get(1).getAsDouble(), box.get(2).getAsDouble(),
                    box.get(3).getAsDouble(), box.get(4).getAsDouble(), box.get(5).getAsDouble());
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot load air-conditioner bounds: " + model, failure);
        }
    }

    public AABB modelBounds() { return modelBounds; }

    @Override protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(properties -> new Carriage25AirConditionerBlock(properties, defaultModelId().substring("hexie:".length())));
    }

    @Override protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        FreePlaceConfig cfg = level.getBlockEntity(pos) instanceof FreePlaceBlockEntityView view
                ? view.config() : normalizeConfig(null);
        return Shapes.create(cfg.transformedBounds(modelBounds));
    }

    @Override public AABB placementBounds(FreePlaceConfig config) {
        AABB rotated = config.transformedBounds(modelBounds);
        var center = rotated.getCenter();
        // Placement reference only, with overlaps permitted even through this
        // center. Physics and selection cover the complete rotated equipment.
        return new AABB(center.x - .25, rotated.minY, center.z - .25,
                center.x + .25, rotated.maxY, center.z + .25);
    }
}
