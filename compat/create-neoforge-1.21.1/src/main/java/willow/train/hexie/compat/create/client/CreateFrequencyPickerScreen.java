package willow.train.hexie.compat.create.client;

import com.google.common.collect.ImmutableList;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.foundation.gui.AllGuiTextures;
import com.simibubi.create.foundation.gui.AllIcons;
import com.simibubi.create.foundation.gui.menu.AbstractSimiContainerScreen;
import com.simibubi.create.foundation.gui.widget.IconButton;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import net.createmod.catnip.gui.element.GuiGameElement;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import willow.train.hexie.compat.create.console.CreateFrequencyPickerMenu;

/**
 * Create's native Wireless Redstone ({@code LinkedControllerScreen}) container GUI for editing a
 * custom driving console's Redstone Link dual-frequency binding alongside the player inventory.
 *
 * <p>Uses Create's genuine {@link AbstractSimiContainerScreen}, {@link AllGuiTextures#LINKED_CONTROLLER},
 * {@link AllGuiTextures#PLAYER_INVENTORY}, {@link IconButton} ({@link AllIcons#I_TRASH} &amp;
 * {@link AllIcons#I_CONFIRM}), and floating 3D {@link GuiGameElement} of {@link AllBlocks#REDSTONE_LINK}.</p>
 */
public final class CreateFrequencyPickerScreen extends AbstractSimiContainerScreen<CreateFrequencyPickerMenu> {
    private final AllGuiTextures background = AllGuiTextures.LINKED_CONTROLLER;
    private List<Rect2i> extraAreas = Collections.emptyList();

    public CreateFrequencyPickerScreen(CreateFrequencyPickerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Override
    protected void init() {
        setWindowSize(background.getWidth(), background.getHeight() + 4 + AllGuiTextures.PLAYER_INVENTORY.getHeight());
        setWindowOffset(1, 0);
        super.init();

        int x = leftPos;
        int y = topPos;

        IconButton resetButton = new IconButton(
                x + background.getWidth() - 62,
                y + background.getHeight() - 24,
                AllIcons.I_TRASH);
        resetButton.withCallback(() -> {
            menu.clearContents();
            menu.sendClearPacket();
        });

        IconButton confirmButton = new IconButton(
                x + background.getWidth() - 33,
                y + background.getHeight() - 24,
                AllIcons.I_CONFIRM);
        confirmButton.withCallback(() -> {
            if (minecraft != null && minecraft.player != null) {
                minecraft.player.closeContainer();
            }
        });

        addRenderableWidget(resetButton);
        addRenderableWidget(confirmButton);

        extraAreas = ImmutableList.of(new Rect2i(
                x + background.getWidth() + 4,
                y + background.getHeight() - 44,
                64, 56));
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTicks, int mouseX, int mouseY) {
        int invX = getLeftOfCentered(AllGuiTextures.PLAYER_INVENTORY.getWidth());
        int invY = topPos + background.getHeight() + 4;
        renderPlayerInventory(graphics, invX, invY);

        int x = leftPos;
        int y = topPos;

        background.render(graphics, x, y);
        graphics.drawString(font, title, x + 15, y + 4, 0x592424, false);

        // Cleanly dim the 5 unused frequency columns (columns 1..5) so column 0's active frequency pair stands out
        graphics.fill(x + 34, y + 20, x + 166, y + 73, 0xB82A2A2D);

        GuiGameElement.of(AllBlocks.REDSTONE_LINK.asStack())
                .<GuiGameElement.GuiRenderBuilder>at(
                        x + background.getWidth() - 4,
                        y + background.getHeight() - 56,
                        -200)
                .scale(5)
                .render(graphics);
    }

    @Override
    protected void renderTooltip(GuiGraphics graphics, int x, int y) {
        if (!menu.getCarried().isEmpty() || hoveredSlot == null || hoveredSlot.container == menu.playerInventory) {
            super.renderTooltip(graphics, x, y);
            return;
        }
        List<Component> list = new LinkedList<>();
        if (hoveredSlot.hasItem()) {
            list = getTooltipFromContainerItem(hoveredSlot.getItem());
        }
        int slotIndex = hoveredSlot.getSlotIndex();
        list.add(Component.literal(slotIndex == 0 ? "频率 #1" : "频率 #2").withStyle(ChatFormatting.GOLD));
        graphics.renderComponentTooltip(font, list, x, y);
    }

    @Override
    public List<Rect2i> getExtraAreas() {
        return extraAreas;
    }
}
