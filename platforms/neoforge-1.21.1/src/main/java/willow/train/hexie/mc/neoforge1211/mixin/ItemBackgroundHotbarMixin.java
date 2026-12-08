package willow.train.hexie.mc.neoforge1211.mixin;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.packs.client.ItemBackgroundRenderer;

/** Pure UI hotbar animated 16x16 slot background hook matching original HeXie (zero HexieBridges). */
@Mixin(Gui.class)
public class ItemBackgroundHotbarMixin {
    // Vanilla calls this for all nine hotbar slots and the left/right offhand slot.
    // HEAD keeps the 16x16 background stationary while the item pickup animation scales the icon.
    @Inject(method = "renderSlot", at = @At("HEAD"))
    private void hexie$itemBackground(GuiGraphics gui, int x, int y, DeltaTracker delta,
                                      Player player, ItemStack stack, int seed, CallbackInfo ci) {
        ItemBackgroundRenderer.render(gui, stack, x, y);
    }
}
