package willow.train.hexie.mc.neoforge1211.render;

import java.util.List;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;

/**
 * Verbatim {@code H:\hexie} {@code StaticShellModel} wrapper:
 * suppresses terrain chunk meshing ({@code ClientLevel}, {@code RenderChunkRegion}, Sodium {@code LevelSlice})
 * so world vehicle shells render exclusively through {@link dev.hexie.renderer.mc.HexieRenderEngine} via
 * {@link willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge}, while preserving the original
 * smoothed quads for item rendering, {@link NeoForgeModelMeshCompiler}, and virtual carriage previews.
 */
public final class StaticShellModel extends BakedModelWrapper<BakedModel> {
    private static final ModelProperty<Boolean> SECTION_GEOMETRY = new ModelProperty<>();

    public StaticShellModel(BakedModel original) {
        super(original);
    }

    public BakedModel originalModel() {
        return originalModel;
    }

    @Override
    public ModelData getModelData(BlockAndTintGetter world, BlockPos pos, BlockState state, ModelData data) {
        ModelData inherited = super.getModelData(world, pos, state, data);
        boolean terrain = world instanceof net.minecraft.client.multiplayer.ClientLevel
                || world instanceof net.minecraft.client.renderer.chunk.RenderChunkRegion
                || (world != null && "net.caffeinemc.mods.sodium.client.world.LevelSlice".equals(world.getClass().getName()));
        return inherited.derive().with(SECTION_GEOMETRY, terrain).build();
    }

    @Override
    public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource random,
                                    ModelData data, RenderType layer) {
        if (Boolean.TRUE.equals(data.get(SECTION_GEOMETRY))) {
            return List.of();
        }
        return super.getQuads(state, side, random, data, layer);
    }
}
