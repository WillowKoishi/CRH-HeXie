package willow.train.hexie.mc.neoforge1211.mixin;

import java.util.Collection;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import willow.train.hexie.mc.neoforge1211.flow.CarriageFlowClient;
import willow.train.hexie.mc.neoforge1211.packs.client.HXInventoryEvents;

/** Pure UI lifecycle hook mounting CarriageFlow and SectionedCreativeTab banners inside {@link CreativeModeInventoryScreen}. */
@Mixin(CreativeModeInventoryScreen.class)
public class CarriageFlowCreativeScreenMixin {
    @Inject(method = "selectTab", at = @At("HEAD"))
    private void hexie$saveGroupScroll(CreativeModeTab tab, CallbackInfo ci) {
        CreativeModeInventoryScreen self = (CreativeModeInventoryScreen) (Object) this;
        CarriageFlowClient.captureOriginal(self);
        HXInventoryEvents.captureLegacyScroll(self);
        // Inventory-tab switching snapshots the slot list; restore the native
        // creative slot before vanilla takes that snapshot.
        CarriageFlowClient.restoreSlots(self);
    }

    @Inject(
            method = "selectTab",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/inventory/CreativeModeInventoryScreen$ItemPickerMenu;scrollTo(F)V"
            )
    )
    private void hexie$applySectionedTabLayout(CreativeModeTab tab, CallbackInfo ci) {
        HXInventoryEvents.applySectionedTabLayout((CreativeModeInventoryScreen) (Object) this, tab);
    }

    @Inject(
            method = "refreshCurrentTabContents",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/inventory/CreativeModeInventoryScreen$ItemPickerMenu;getScrollForRowIndex(I)F"
            )
    )
    private void hexie$refreshSectionedTabLayout(Collection<ItemStack> items, CallbackInfo ci) {
        HXInventoryEvents.applySectionedTabLayout(
                (CreativeModeInventoryScreen) (Object) this,
                CreativeModeInventoryScreenAccessor.hexie$getSelectedTab());
    }

    @Inject(method = "renderBg", at = @At("TAIL"))
    private void hexie$carriageContent(GuiGraphics gui, float partial, int x, int y, CallbackInfo ci) {
        CreativeModeInventoryScreen self = (CreativeModeInventoryScreen) (Object) this;
        CarriageFlowClient.render(self, gui, x, y);
        HXInventoryEvents.renderSectionBanners(self, gui);
    }

    @Inject(method = "insideScrollbar", at = @At("HEAD"), cancellable = true)
    private void hexie$disablePreviewScrollbar(double x, double y, CallbackInfoReturnable<Boolean> cir) {
        if (CarriageFlowClient.active((CreativeModeInventoryScreen) (Object) this)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "slotClicked", at = @At("HEAD"), cancellable = true)
    private void hexie$noHiddenSlotClicks(Slot slot, int slotId, int button, ClickType type, CallbackInfo ci) {
        CreativeModeInventoryScreen self = (CreativeModeInventoryScreen) (Object) this;
        if (CarriageFlowClient.hiddenSlot(self, slot) || HXInventoryEvents.isSectionBannerSlot(self, slot)) {
            ci.cancel();
        }
    }

    @Inject(method = "removed", at = @At("TAIL"))
    private void hexie$closePreview(CallbackInfo ci) {
        CarriageFlowClient.removed((CreativeModeInventoryScreen) (Object) this);
    }
}
