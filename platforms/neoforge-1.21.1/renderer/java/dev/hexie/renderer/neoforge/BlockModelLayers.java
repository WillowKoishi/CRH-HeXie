package dev.hexie.renderer.neoforge;

import java.util.List;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;

/** Shared layer selection for static meshes and cutouts, including the Sodium rendering path. */
public final class BlockModelLayers {
    private BlockModelLayers() {}

    public static Iterable<RenderType> resolve(BakedModel model, BlockState state, RandomSource random, ModelData data) {
        var layers = model.getRenderTypes(state, random, data);
        return layers.isEmpty() ? List.of(legacyLayer(state)) : layers;
    }

    /** Models with no declared layers or only unlayered quads still need the vanilla block mapping. */
    public static RenderType legacyLayer(BlockState state) {
        return ItemBlockRenderTypes.getChunkRenderType(state);
    }
}
