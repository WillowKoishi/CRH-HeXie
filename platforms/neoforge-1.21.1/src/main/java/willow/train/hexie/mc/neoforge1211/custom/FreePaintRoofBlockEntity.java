package willow.train.hexie.mc.neoforge1211.custom;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;

public class FreePaintRoofBlockEntity extends FreePaintBlockEntity<RoofConfig> {
    private static final Format<RoofConfig> FORMAT = new Format<>(
            FreePaintNbtCodec.ROOF_NBT_KEY, RoofConfig.DEFAULT,
            FreePaintNbtCodec::readRoof, FreePaintNbtCodec::writeRoof);

    public FreePaintRoofBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCustomRegistries.FREE_PAINT_ROOF_BE.get(), pos, state, FORMAT);
    }

    // Preserve the concrete method descriptors used by compiled extensions.
    @Override
    public RoofConfig config() {
        return super.config();
    }

    @Override
    public void setConfig(RoofConfig config) {
        super.setConfig(config);
    }
}
