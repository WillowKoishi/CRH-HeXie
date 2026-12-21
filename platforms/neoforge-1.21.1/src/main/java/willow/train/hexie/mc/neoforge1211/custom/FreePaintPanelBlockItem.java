package willow.train.hexie.mc.neoforge1211.custom;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;

public class FreePaintPanelBlockItem extends FreePaintBlockItem<PanelConfig> {
    public FreePaintPanelBlockItem(Block block, Properties properties) {
        super(block, properties, FreePaintVariant.PANEL);
    }

    public static ItemStack withConfig(Item item, PanelConfig config) {
        return FreePaintVariant.PANEL.stack(item, config);
    }

    @Override
    protected MutableComponent specification(PanelConfig cfg) {
        return Component.translatable("tooltip.hexie.free_paint.spec",
                cfg.resolution().size(),
                PaintLimits.formatTenth(cfg.thickness()),
                PaintLimits.formatSignedTenth(cfg.depthOffset()));
    }
}
