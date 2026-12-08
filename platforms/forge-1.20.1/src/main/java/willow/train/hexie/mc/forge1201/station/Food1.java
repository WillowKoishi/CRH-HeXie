package willow.train.hexie.mc.forge1201.station;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Chinese railway dining meal ({@code hexie:train_diet_1}) with localized tooltip. */
public class Food1 extends Item {
    public Food1(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @Nullable Level context,
                                List<Component> tooltips, TooltipFlag flag) {
        tooltips.add(Component.translatable("item.hexie.train_diet_1.tooltip"));
        super.appendHoverText(stack, context, tooltips, flag);
    }
}
