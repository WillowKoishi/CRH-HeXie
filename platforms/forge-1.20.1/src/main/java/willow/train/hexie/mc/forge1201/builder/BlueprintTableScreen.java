package willow.train.hexie.mc.forge1201.builder;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.builder.carrier.StorageMediaRef;

/**
 * MC 1.20.1 Forge client container screen for {@link BlueprintTableMenu}.
 */
public final class BlueprintTableScreen extends AbstractContainerScreen<BlueprintTableMenu> {
    public BlueprintTableScreen(BlueprintTableMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.imageWidth = 176;
        this.imageHeight = 166;
    }

    @Override
    protected void renderBg(GuiGraphics gui, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        gui.fill(x, y, x + imageWidth, y + imageHeight, 0xE8242830);
        gui.renderOutline(x, y, imageWidth, imageHeight, 0xFF5A6577);
        gui.fill(x + 79, y + 34, x + 97, y + 52, 0xFF15181E);
        gui.renderOutline(x + 79, y + 34, 18, 18, 0xFF8AA4C8);
        gui.fill(x + 7, y + 83, x + 169, y + 137, 0xFF1A1E24);
        gui.fill(x + 7, y + 141, x + 169, y + 159, 0xFF1A1E24);
    }

    @Override
    protected void renderLabels(GuiGraphics gui, int mouseX, int mouseY) {
        gui.drawString(font, title, titleLabelX, titleLabelY, 0xFFE6EDF3, false);
        gui.drawString(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, 0xFFB8C4D4, false);

        ItemStack stack = menu.mediaStack();
        if (stack.getItem() instanceof HarmonyMediaItem media) {
            StorageMediaRef ref = media.readRef(stack);
            String label = ref.isLoaded()
                    ? (ref.title().isEmpty() ? ref.archiveHash().hex().substring(0, Math.min(12, ref.archiveHash().hex().length())) : ref.title())
                    : "Empty " + media.mediaKind().name();
            gui.drawCenteredString(font, label, imageWidth / 2, 58, 0xFF8BE9FD);
        } else {
            gui.drawCenteredString(font, Component.translatable("screen.hexie.blueprint_table.hint"),
                    imageWidth / 2, 58, 0xFF9AA5B4);
        }
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        renderBackground(gui);
        super.render(gui, mouseX, mouseY, partialTick);
        renderTooltip(gui, mouseX, mouseY);
    }
}
