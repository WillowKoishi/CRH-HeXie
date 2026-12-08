package willow.train.hexie.mc.neoforge1211.mixin;

import java.util.List;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.CreativeModeTab;
import net.neoforged.neoforge.client.gui.CreativeTabsScreenPage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Pure UI accessor exposing CreativeModeInventoryScreen tab, scroll, and slot state to CarriageFlow &amp; HXInventoryEvents. */
@Mixin(CreativeModeInventoryScreen.class)
public interface CreativeModeInventoryScreenAccessor {
    @Accessor("selectedTab")
    static CreativeModeTab hexie$getSelectedTab() {
        throw new AssertionError();
    }

    @Accessor("scrollOffs")
    float hexie$getScrollOffs();

    @Accessor("scrollOffs")
    void hexie$setScrollOffs(float value);

    @Accessor("pages")
    List<CreativeTabsScreenPage> hexie$getPages();

    @Invoker("selectTab")
    void hexie$selectTab(CreativeModeTab tab);

    @Invoker("isCreativeSlot")
    boolean hexie$isCreativeSlot(Slot slot);
}
