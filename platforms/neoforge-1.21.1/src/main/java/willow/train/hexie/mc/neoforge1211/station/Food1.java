package willow.train.hexie.mc.neoforge1211.station;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.station.facilities.StationFacilities;

/** Chinese railway dining meal ({@code hexie:train_diet_1}) with localized tooltip. */
public class Food1 extends Item {
    public Food1(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @Nullable TooltipContext context,
                                List<Component> tooltips, TooltipFlag flag) {
        tooltips.add(Component.translatable(StationFacilities.TRAIN_DIET_1_TOOLTIP_KEY));
        super.appendHoverText(stack, context, tooltips, flag);
    }
}
