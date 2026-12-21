package willow.train.hexie.mc.neoforge1211.custom;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;

public class FreePaintOmniBlockItem extends FreePaintBlockItem<OmniConfig> {
    public FreePaintOmniBlockItem(Block block, Properties properties) {
        super(block, properties, FreePaintVariant.OMNI);
    }

    public static ItemStack withConfig(Item item, OmniConfig config) {
        return FreePaintVariant.OMNI.stack(item, config);
    }

    @Override
    protected MutableComponent specification(OmniConfig cfg) {
        return Component.translatable("tooltip.hexie.free_paint_omni.spec",
                cfg.resolution().size(),
                PaintLimits.formatTenth(cfg.sizeX()),
                PaintLimits.formatTenth(cfg.sizeY()),
                PaintLimits.formatTenth(cfg.sizeZ()),
                PaintLimits.formatSignedTenth(cfg.offsetX()),
                PaintLimits.formatSignedTenth(cfg.offsetY()),
                PaintLimits.formatSignedTenth(cfg.offsetZ()));
    }
}
