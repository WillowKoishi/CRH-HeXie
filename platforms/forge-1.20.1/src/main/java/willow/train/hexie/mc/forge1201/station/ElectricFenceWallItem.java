package willow.train.hexie.mc.forge1201.station;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.HexieCore;

/** BlockItem for {@link ElectricFenceWall} carrying the localized tooltip hint. */
public class ElectricFenceWallItem extends BlockItem {
    public ElectricFenceWallItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level,
                                List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item." + HexieCore.MOD_ID + ".electric_fence_wall_tooltip"));
        super.appendHoverText(stack, level, tooltip, flag);
    }
}
