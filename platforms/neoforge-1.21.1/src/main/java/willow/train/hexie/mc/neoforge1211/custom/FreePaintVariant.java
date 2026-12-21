package willow.train.hexie.mc.neoforge1211.custom;

import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.mc.neoforge1211.base.ItemData;

/** The block, its picked item and its editor all use the same configuration format. */
record FreePaintVariant<C extends PaintConfig>(Class<? extends FreePaintBlockEntity<C>> entityType,
                                               FreePaintBlockEntity.Format<C> format,
                                               Consumer<BlockPos> openEditor, String presetKey, String hintKey) {
    static final FreePaintVariant<PanelConfig> PANEL = new FreePaintVariant<>(
            FreePaintPanelBlockEntity.class, FreePaintPanelBlockEntity.FORMAT, CustomClientHooks::openFreePaintPanel,
            "block.hexie.free_paint_panel.preset", "tooltip.hexie.free_paint.place_hint");
    static final FreePaintVariant<RoofConfig> ROOF = new FreePaintVariant<>(
            FreePaintRoofBlockEntity.class, FreePaintRoofBlockEntity.FORMAT, CustomClientHooks::openFreePaintRoof,
            "block.hexie.free_paint_roof.preset", "tooltip.hexie.free_paint_roof.place_hint");
    static final FreePaintVariant<OmniConfig> OMNI = new FreePaintVariant<>(
            FreePaintOmniBlockEntity.class, FreePaintOmniBlockEntity.FORMAT, CustomClientHooks::openFreePaintOmni,
            "block.hexie.free_paint_omni.preset", "tooltip.hexie.free_paint_omni.place_hint");

    FreePaintBlockEntity<C> entity(BlockGetter level, BlockPos pos) {
        var entity = level.getBlockEntity(pos);
        return entityType.isInstance(entity) ? entityType.cast(entity) : null;
    }

    ItemStack stack(Item item, C config) {
        ItemStack stack = new ItemStack(item);
        if (config != null) ItemData.setTagElement(stack, format.key(), format.writer().apply(config));
        return stack;
    }
}
