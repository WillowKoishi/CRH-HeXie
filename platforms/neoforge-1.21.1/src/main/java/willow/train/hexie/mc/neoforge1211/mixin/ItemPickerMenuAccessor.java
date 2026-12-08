package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Pure UI accessor exposing protected row-scroll math on {@link CreativeModeInventoryScreen.ItemPickerMenu}. */
@Mixin(CreativeModeInventoryScreen.ItemPickerMenu.class)
public interface ItemPickerMenuAccessor {
    @Invoker("getRowIndexForScroll")
    int hexie$getRowIndexForScroll(float scrollOffs);

    @Invoker("getScrollForRowIndex")
    float hexie$getScrollForRowIndex(int rowIndex);
}
