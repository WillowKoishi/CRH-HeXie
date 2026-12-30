package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.gui.Gui;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Keep placement hints clear of a transient action-bar message without reserving its space permanently. */
@Mixin(Gui.class)
public interface GuiOverlayAccessor {
    @Accessor("overlayMessageTime")
    int hexie$overlayMessageTime();
}
