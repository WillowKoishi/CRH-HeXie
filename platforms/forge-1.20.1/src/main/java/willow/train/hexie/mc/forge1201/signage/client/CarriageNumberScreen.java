package willow.train.hexie.mc.forge1201.signage.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.forge1201.base.GuiText;
import willow.train.hexie.mc.forge1201.base.HexieGuiButton;
import willow.train.hexie.mc.forge1201.base.TextInputScreen;
import willow.train.hexie.mc.forge1201.signage.CarriageNumberMenu;
import willow.train.hexie.mc.forge1201.signage.SignageNetworkHandlers;
import willow.train.hexie.signage.PassengerCarriageNumber;

/** Editor screen for the 2-digit local electronic carriage number screen. */
public final class CarriageNumberScreen extends TextInputScreen<CarriageNumberMenu> {
    private static final int EDIT_BOX_WIDTH = 200;
    private static final int EDIT_BOX_HEIGHT = 20;
    private static final int OFFSET_X = 70;
    private static final int OFFSET_Y = 15;
    private static final ResourceLocation TEXTURE =
            new ResourceLocation(HexieCore.MOD_ID, "textures/gui/gui.png");

    private EditBox number;

    public CarriageNumberScreen(CarriageNumberMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Override
    protected void init() {
        String value = number == null ? menu.initialNumber : number.getValue();
        int x = width / 2 - EDIT_BOX_WIDTH / 2 - OFFSET_X;
        number = new EditBox(font, x, 45 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, title);
        number.setMaxLength(PassengerCarriageNumber.MAX_DIGITS);
        number.setFilter(PassengerCarriageNumber::valid);
        number.setValue(value);
        addRenderableWidget(number);
        addRenderableWidget(new HexieGuiButton(x + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT,
                Component.translatable("container.hexie.carriage_type_sign_edit_menu.confirm"), b -> save()));
        addRenderableWidget(new HexieGuiButton(x + EDIT_BOX_WIDTH / 3 + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT,
                Component.translatable("container.hexie.carriage_type_sign_edit_menu.cancel"), b -> onClose()));
        setInitialFocus(number);
    }

    private void save() {
        SignageNetworkHandlers.sendCarriageNumberUpdate(menu.containerId, number.getValue());
        onClose();
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        RenderSystem.setShader(GameRenderer::getPositionShader);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.setShaderTexture(0, TEXTURE);
        graphics.blit(TEXTURE, (width - imageWidth) / 2, (height - imageHeight) / 2, 0, 0, imageWidth, imageHeight);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        GuiText.draw(graphics, font, title, width / 2 - font.width(title) / 2 - OFFSET_X, 35 - OFFSET_Y, 0xFFFFFF);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }

    @Override
    public boolean isPauseScreen() {
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            save();
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }
}
