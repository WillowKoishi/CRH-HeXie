package willow.train.hexie.mc.neoforge1211.mixin;

import javax.annotation.Nullable;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowClient;
import willow.train.hexie.mc.neoforge1211.packs.client.HXInventoryEvents;
import willow.train.hexie.mc.neoforge1211.packs.client.ItemBackgroundRenderer;

/** Pure UI slot-visibility &amp; animated slot-background hook for CarriageFlow and SectionedCreativeTab. */
@Mixin(AbstractContainerScreen.class)
public class CarriageFlowContainerScreenMixin {
    @Shadow
    @Nullable
    protected Slot hoveredSlot;

    @Inject(method = "renderSlot", at = @At("HEAD"), cancellable = true)
    private void hexie$hidePreviewSlots(GuiGraphics gui, Slot slot, CallbackInfo ci) {
        Screen self = (Screen) (Object) this;
        if (CarriageFlowClient.hiddenSlot(self, slot) || HXInventoryEvents.isSectionBannerSlot(self, slot)) {
            ci.cancel();
        }
    }

    @Inject(method = "renderSlotContents", at = @At("HEAD"))
    private void hexie$itemBackground(GuiGraphics gui, ItemStack stack, Slot slot, @Nullable String count, CallbackInfo ci) {
        ItemBackgroundRenderer.render(gui, stack, slot.x, slot.y);
    }

    @Inject(method = "renderSlotHighlight(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/world/inventory/Slot;IIF)V",
            at = @At("HEAD"), cancellable = true)
    private void hexie$hidePreviewSlotHighlight(GuiGraphics gui, Slot slot, int x, int y, float partial, CallbackInfo ci) {
        Screen self = (Screen) (Object) this;
        if (CarriageFlowClient.hiddenSlot(self, slot) || HXInventoryEvents.isSectionBannerSlot(self, slot)) {
            ci.cancel();
        }
    }

    @Inject(method = "renderTooltip", at = @At("HEAD"), cancellable = true)
    private void hexie$hideBannerTooltip(GuiGraphics gui, int x, int y, CallbackInfo ci) {
        if (HXInventoryEvents.isSectionBannerSlot((Screen) (Object) this, this.hoveredSlot)) {
            ci.cancel();
        }
    }
}
