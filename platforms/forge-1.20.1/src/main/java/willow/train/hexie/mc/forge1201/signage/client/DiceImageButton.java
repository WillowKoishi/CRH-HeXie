package willow.train.hexie.mc.forge1201.signage.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import willow.train.hexie.HexieCore;

/** Compact icon button rendering {@code textures/gui/dice_button.png} for random serial generation. */
public final class DiceImageButton extends Button {
    private static final ResourceLocation DICE_TEX =
            new ResourceLocation(HexieCore.MOD_ID, "textures/gui/dice_button.png");

    public DiceImageButton(int x, int y, int width, int height, OnPress onPress) {
        super(x, y, width, height, Component.empty(), onPress, DEFAULT_NARRATION);
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderWidget(graphics, mouseX, mouseY, partialTick);
        graphics.blit(DICE_TEX, getX() + 2, getY() + 2, 0f, 0f, width - 4, height - 4, width - 4, height - 4);
    }
}
