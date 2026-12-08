package willow.train.hexie.mc.neoforge1211.signage.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.OptionalInt;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.base.GuiText;
import willow.train.hexie.mc.neoforge1211.base.HexieGuiButton;
import willow.train.hexie.mc.neoforge1211.base.TextInputScreen;
import willow.train.hexie.mc.neoforge1211.signage.CarriageNoSignEditMenu;
import willow.train.hexie.mc.neoforge1211.signage.CarriageNoSignEntity;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignTypography;
import willow.train.hexie.signage.SignageProtocol;

/** Editor screen for {@link CarriageNoSignEntity} supporting both static blocks and moving carriages. */
public class CarriageNoSignEditScreen extends TextInputScreen<CarriageNoSignEditMenu> {
    private static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "textures/gui/gui.png");
    private static final int EDIT_BOX_WIDTH = 200;
    private static final int EDIT_BOX_HEIGHT = 20;
    private static final int OFFSET_X = 70;
    private static final int OFFSET_Y = -20;

    private static final Component[] TEXT = {
            Component.translatable("container.hexie.carriage_no_sign_edit_menu.content"),
            Component.translatable("container.hexie.carriage_no_sign_edit_menu.color"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.confirm"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.cancel"),
            Component.translatable("container.hexie.carriage_no_sign_edit_menu.hinge")
    };

    private final CarriageNoSignEntity entity;
    private String contentDraft;
    private String colorDraft;
    private int currentColor;
    private boolean leftSide;
    private EditBox content, color;

    public CarriageNoSignEditScreen(CarriageNoSignEditMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.entity = menu.blockEntity;
        SignDataModels.CarriageNoSign initial = menu.initialState();
        this.contentDraft = initial.carriageNumber();
        this.currentColor = initial.colorRgb() & 0xFFFFFF;
        this.colorDraft = Integer.toString(this.currentColor);
        this.leftSide = initial.leftSide();
    }

    @Override
    protected void init() {
        captureDrafts();
        clearWidgets();

        int xPos = width / 2 - EDIT_BOX_WIDTH / 2 - OFFSET_X;
        content = new EditBox(font, xPos, 45 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[0]);
        color = new EditBox(font, xPos, 80 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[1]);
        content.setValue(contentDraft);
        color.setValue(colorDraft);
        addRenderableWidget(content);
        addRenderableWidget(color);

        addRenderableWidget(new HexieGuiButton(xPos + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, TEXT[2], b -> {
            captureDrafts();
            String raw = colorDraft.replaceAll("\\s+", "");
            int rgb = currentColor;
            if (!raw.isEmpty()) {
                OptionalInt parsed = SignTypography.parseColor(raw);
                if (parsed.isEmpty()) return;
                rgb = parsed.getAsInt();
            }
            currentColor = rgb;
            boolean effectiveLeft = menu.contentOnly() ? menu.initialState().leftSide() : leftSide;
            if (entity != null && !menu.contentOnly()) {
                entity.setColor(rgb);
                entity.setMessage(Component.literal(contentDraft));
                entity.setLeftSide(effectiveLeft);
            }
            SignageProtocol.sendCarriageNoSign(HexieCore.network(),
                    new SignageProtocol.CarriageNoSignSubmit(
                            menu.containerId, menu.targetRef(), contentDraft, rgb, effectiveLeft));
            onClose();
        }));
        addRenderableWidget(new HexieGuiButton(xPos + EDIT_BOX_WIDTH / 3 + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, TEXT[3], b -> onClose()));
        HexieGuiButton hingeBtn = addRenderableWidget(new HexieGuiButton(xPos + EDIT_BOX_WIDTH * 2 / 3 + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, TEXT[4], b -> {
            if (menu.contentOnly()) return;
            leftSide = !leftSide;
            String msg = entity != null ? entity.getMessage().getString() : contentDraft;
            int rgb = entity != null ? entity.getColor() : currentColor;
            if (entity != null) {
                entity.setLeftSide(leftSide);
            }
            SignageProtocol.sendCarriageNoSign(HexieCore.network(),
                    new SignageProtocol.CarriageNoSignSubmit(
                            menu.containerId, menu.targetRef(), msg, rgb, leftSide));
        }));
        hingeBtn.active = !menu.contentOnly();
        setInitialFocus(content);
    }

    private void captureDrafts() {
        if (content != null) contentDraft = content.getValue();
        if (color != null) colorDraft = color.getValue();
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
        renderBackground(graphics, mouseX, mouseY, partialTick);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }

    @Override
    public boolean isPauseScreen() {
        return true;
    }
}
