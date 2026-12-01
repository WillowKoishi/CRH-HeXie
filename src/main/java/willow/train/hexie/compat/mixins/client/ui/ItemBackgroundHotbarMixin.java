package willow.train.hexie.compat.mixins.client.ui;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.bridge.HexieBridges;

@Mixin(Gui.class)
public class ItemBackgroundHotbarMixin {
    // Vanilla calls this for all nine hotbar slots and the left/right offhand slot.
    // HEAD keeps the 16x16 background stationary while the item pickup animation scales the icon.
    @Inject(method = "renderSlot", at = @At("HEAD"))
    private void hexie$itemBackground(GuiGraphics gui, int x, int y, DeltaTracker delta,
                                      Player player, ItemStack stack, int seed, CallbackInfo ci) {
        HexieBridges.Client.clientCarriageUi().renderItemBackground(gui, stack, x, y);
    }
}
