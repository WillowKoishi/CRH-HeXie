package willow.train.hexie.mc.neoforge1211.custom;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;

public class FreePaintPanelBlockEntity extends FreePaintBlockEntity<PanelConfig> {
    private static final Format<PanelConfig> FORMAT = new Format<>(
            FreePaintNbtCodec.PANEL_NBT_KEY, PanelConfig.DEFAULT,
            FreePaintNbtCodec::readPanel, FreePaintNbtCodec::writePanel);

    public FreePaintPanelBlockEntity(BlockPos pos, BlockState state) {
        super(NeoForgeCustomRegistries.FREE_PAINT_PANEL_BE.get(), pos, state, FORMAT);
    }

    // Preserve the concrete method descriptors used by compiled extensions.
    @Override
    public PanelConfig config() {
        return super.config();
    }

    @Override
    public void setConfig(PanelConfig config) {
        super.setConfig(config);
    }
}
