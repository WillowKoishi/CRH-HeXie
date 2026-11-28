package willow.train.hexie.world.blocks.emu;

import net.minecraft.world.level.block.state.BlockBehaviour;

/** CRH1 shell geometry with the shared carriage-panel placement, marking, and display rules. */
public final class CRH1PlainPanelBlock extends CRH2PanelBlock {
    public CRH1PlainPanelBlock(BlockBehaviour.Properties properties, String model) {
        super(properties, model);
    }

    @Override public double markingDepth(double y) {
        double height = Math.clamp(y * 16, 0, 32);
        if (height <= 7.9) return (.6 + 2 * height / 7.9) / 16;
        if (height <= 16) return (2.6 - .1 * (height - 7.9) / 8.1) / 16;
        return (2.5 - .7 * (height - 16) / 16) / 16;
    }

    @Override public double markingDepth() { return markingDepth(1); }

    @Override public double harmonyMarkingOffsetY() { return 2 / 16d; }
}
