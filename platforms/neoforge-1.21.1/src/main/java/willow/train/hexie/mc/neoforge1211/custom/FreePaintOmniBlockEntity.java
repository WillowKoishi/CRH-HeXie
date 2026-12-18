package willow.train.hexie.mc.neoforge1211.custom;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;

public class FreePaintOmniBlockEntity extends FreePaintBlockEntity<OmniConfig> {
    private static final Format<OmniConfig> FORMAT = new Format<>(
            FreePaintNbtCodec.OMNI_NBT_KEY, OmniConfig.DEFAULT,
            FreePaintNbtCodec::readOmni, FreePaintNbtCodec::writeOmni);

    public FreePaintOmniBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCustomRegistries.FREE_PAINT_OMNI_BE.get(), pos, state, FORMAT);
    }

    // Preserve the concrete method descriptors used by compiled extensions.
    @Override
    public OmniConfig config() {
        return super.config();
    }

    @Override
    public void setConfig(OmniConfig config) {
        super.setConfig(config);
    }
}
