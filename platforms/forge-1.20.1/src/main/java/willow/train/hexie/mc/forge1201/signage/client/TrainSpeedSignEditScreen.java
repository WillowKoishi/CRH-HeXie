package willow.train.hexie.mc.forge1201.signage.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.OptionalInt;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.forge1201.base.GuiText;
import willow.train.hexie.mc.forge1201.base.HexieGuiButton;
import willow.train.hexie.mc.forge1201.base.TextInputScreen;
import willow.train.hexie.mc.forge1201.signage.SignageNetworkHandlers;
import willow.train.hexie.mc.forge1201.signage.TrainSpeedSignEditMenu;
import willow.train.hexie.mc.forge1201.signage.TrainSpeedSignEntity;
import willow.train.hexie.signage.SignTypography;

/** Editor screen for {@link TrainSpeedSignEntity} with X/Y offset sliders and axis revert toggles. */
public class TrainSpeedSignEditScreen extends TextInputScreen<TrainSpeedSignEditMenu> {
    private static final ResourceLocation TEXTURE =
            new ResourceLocation(HexieCore.MOD_ID, "textures/gui/gui.png");
    private static final int EDIT_BOX_WIDTH = 200;
    private static final int EDIT_BOX_HEIGHT = 20;
    private static final int OFFSET_X = 70;
    private static final int OFFSET_Y = 10;
    private static final int TURN_ON_COLOR = 0xA3FF92;
    private static final int TURN_OFF_COLOR = 0xFF9292;

    private static final Component[] TEXT = {
            Component.translatable("container.hexie.carriage_no_sign_edit_menu.content"),
            Component.translatable("container.hexie.carriage_no_sign_edit_menu.color"),
            Component.translatable("container.hexie.train_speed_sign_edit_menu.x_offset"),
            Component.translatable("container.hexie.train_speed_sign_edit_menu.y_offset"),
            Component.translatable("container.hexie.train_speed_sign_edit_menu.x_revert"),
            Component.translatable("container.hexie.train_speed_sign_edit_menu.y_revert"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.confirm"),
            Component.translatable("container.hexie.train_speed_sign_edit_menu.reset"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.cancel")
    };

    private final TrainSpeedSignEntity entity;
    private EditBox content, color;
    private SildingBarButton xOffset, yOffset;
    private final HexieGuiButton[] revertButtons = new HexieGuiButton[2];

    public TrainSpeedSignEditScreen(TrainSpeedSignEditMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.entity = menu.blockEntity;
    }

    @Override
    protected void init() {
        int xPos = width / 2 - EDIT_BOX_WIDTH / 2 - OFFSET_X;
        content = new EditBox(font, xPos, 45 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[0]);
        color = new EditBox(font, xPos, 80 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[1]);
        double initX = entity != null ? entity.getXOffset() + 0.5 : 0.5;
        double initY = entity != null ? entity.getYOffset() + 0.5 : 0.5;
        xOffset = new SildingBarButton(minecraft, xPos, 110 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, initX, TEXT[2]);
        yOffset = new SildingBarButton(minecraft, xPos, 135 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, initY, TEXT[3]);

        if (entity != null) {
            content.setValue(entity.getContent().getString());
            color.setValue(Integer.toString(entity.getColor()));
        }
        addRenderableWidget(content);
        addRenderableWidget(color);
        addRenderableWidget(xOffset);
        addRenderableWidget(yOffset);

        revertButtons[0] = addRenderableWidget(new HexieGuiButton(xPos + 5, 175, EDIT_BOX_WIDTH / 2 - 10, EDIT_BOX_HEIGHT, TEXT[4], b -> {
            if (entity != null) {
                boolean on = entity.toggleXRevert();
                b.setFGColor(on ? TURN_ON_COLOR : TURN_OFF_COLOR);
            }
        }));
        revertButtons[1] = addRenderableWidget(new HexieGuiButton(xPos + EDIT_BOX_WIDTH / 2 + 5, 175, EDIT_BOX_WIDTH / 2 - 10, EDIT_BOX_HEIGHT, TEXT[5], b -> {
            if (entity != null) {
                boolean on = entity.toggleYRevert();
                b.setFGColor(on ? TURN_ON_COLOR : TURN_OFF_COLOR);
            }
        }));
        if (entity != null) {
            revertButtons[0].setFGColor(entity.isXRevert() ? TURN_ON_COLOR : TURN_OFF_COLOR);
            revertButtons[1].setFGColor(entity.isYRevert() ? TURN_ON_COLOR : TURN_OFF_COLOR);
        }

        addRenderableWidget(new HexieGuiButton(xPos + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, TEXT[6], b -> {
            if (entity == null) return;
            String raw = color.getValue().trim();
            int rgb = entity.getColor();
            if (!raw.isEmpty()) {
                OptionalInt parsed = SignTypography.parseColorOptional(raw);
                if (parsed.isEmpty()) return;
                rgb = parsed.getAsInt();
            }
            float xo = (float) (xOffset.getValue() - 0.5);
            float yo = (float) (yOffset.getValue() - 0.5);
            entity.setColor(rgb);
            entity.setContent(Component.literal(content.getValue()));
            entity.setXOffset(xo);
            entity.setYOffset(yo);
            SignageNetworkHandlers.sendTrainSpeedSignUpdate(
                    menu.containerId, menu.pos, content.getValue(), rgb, xo, yo, entity.isXRevert(), entity.isYRevert());
            onClose();
        }));
        HexieGuiButton resetBtn = addRenderableWidget(new HexieGuiButton(xPos + EDIT_BOX_WIDTH / 3 + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, TEXT[7], b -> {
            if (entity != null) {
                entity.setXOffset(0f);
                entity.setYOffset(0f);
            }
            xOffset.setValue(0.5);
            yOffset.setValue(0.5);
        }));
        addRenderableWidget(new HexieGuiButton(xPos + EDIT_BOX_WIDTH * 2 / 3 + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, TEXT[8], b -> onClose()));

        if (menu.contentOnly()) {
            xOffset.active = false;
            yOffset.active = false;
            revertButtons[0].active = false;
            revertButtons[1].active = false;
            resetBtn.active = false;
        }
        setInitialFocus(content);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        int centreX = width / 2;
        GuiText.draw(graphics, font, TEXT[0], centreX - font.width(TEXT[0]) / 2 - OFFSET_X, 35 - OFFSET_Y, 0xFFFFFF);
        GuiText.draw(graphics, font, TEXT[1], centreX - font.width(TEXT[1]) / 2 - OFFSET_X, 70 - OFFSET_Y, 0xFFFFFF);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        RenderSystem.setShader(GameRenderer::getPositionShader);
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.setShaderTexture(0, TEXTURE);
        graphics.blit(TEXTURE, (width - imageWidth) / 2, (height - imageHeight) / 2, 0, 0, imageWidth, imageHeight);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
