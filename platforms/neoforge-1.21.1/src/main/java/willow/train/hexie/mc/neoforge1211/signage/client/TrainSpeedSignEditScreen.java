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
import willow.train.hexie.mc.neoforge1211.signage.TrainSpeedSignEditMenu;
import willow.train.hexie.mc.neoforge1211.signage.TrainSpeedSignEntity;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignTypography;
import willow.train.hexie.signage.SignageProtocol;

/** Editor screen for {@link TrainSpeedSignEntity} with X/Y offset sliders and axis revert toggles. */
public class TrainSpeedSignEditScreen extends TextInputScreen<TrainSpeedSignEditMenu> {
    private static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "textures/gui/gui.png");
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
    private final SignDataModels.TrainSpeedSign initialSign;
    private String contentDraft;
    private String colorDraft;
    private int currentColor;
    private double sliderX;
    private double sliderY;
    private boolean xRevert;
    private boolean yRevert;

    private EditBox content, color;
    private SildingBarButton xOffset, yOffset;
    private final HexieGuiButton[] revertButtons = new HexieGuiButton[2];

    public TrainSpeedSignEditScreen(TrainSpeedSignEditMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.entity = menu.blockEntity;
        this.initialSign = menu.initialState();
        this.contentDraft = initialSign.speedText();
        this.currentColor = initialSign.colorRgb() & 0xFFFFFF;
        this.colorDraft = Integer.toString(this.currentColor);
        this.sliderX = initialSign.xOffset() + 0.5;
        this.sliderY = initialSign.yOffset() + 0.5;
        this.xRevert = initialSign.xRevert();
        this.yRevert = initialSign.yRevert();
    }

    @Override
    protected void init() {
        captureDrafts();
        clearWidgets();

        int xPos = width / 2 - EDIT_BOX_WIDTH / 2 - OFFSET_X;
        content = new EditBox(font, xPos, 45 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[0]);
        color = new EditBox(font, xPos, 80 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[1]);
        xOffset = new SildingBarButton(minecraft, xPos, 110 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, sliderX, TEXT[2]);
        yOffset = new SildingBarButton(minecraft, xPos, 135 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, sliderY, TEXT[3]);

        content.setValue(contentDraft);
        color.setValue(colorDraft);
        addRenderableWidget(content);
        addRenderableWidget(color);
        addRenderableWidget(xOffset);
        addRenderableWidget(yOffset);

        revertButtons[0] = addRenderableWidget(new HexieGuiButton(xPos + 5, 175, EDIT_BOX_WIDTH / 2 - 10, EDIT_BOX_HEIGHT, TEXT[4], b -> {
            if (menu.contentOnly()) return;
            xRevert = !xRevert;
            if (entity != null) {
                entity.setXRevert(xRevert);
            }
            b.setFGColor(xRevert ? TURN_ON_COLOR : TURN_OFF_COLOR);
        }));
        revertButtons[1] = addRenderableWidget(new HexieGuiButton(xPos + EDIT_BOX_WIDTH / 2 + 5, 175, EDIT_BOX_WIDTH / 2 - 10, EDIT_BOX_HEIGHT, TEXT[5], b -> {
            if (menu.contentOnly()) return;
            yRevert = !yRevert;
            if (entity != null) {
                entity.setYRevert(yRevert);
            }
            b.setFGColor(yRevert ? TURN_ON_COLOR : TURN_OFF_COLOR);
        }));
        revertButtons[0].setFGColor(xRevert ? TURN_ON_COLOR : TURN_OFF_COLOR);
        revertButtons[1].setFGColor(yRevert ? TURN_ON_COLOR : TURN_OFF_COLOR);

        addRenderableWidget(new HexieGuiButton(xPos + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, TEXT[6], b -> {
            captureDrafts();
            String raw = colorDraft.replaceAll("\\s+", "");
            int rgb = currentColor;
            if (!raw.isEmpty()) {
                OptionalInt parsed = SignTypography.parseColor(raw);
                if (parsed.isEmpty()) return;
                rgb = parsed.getAsInt();
            }
            currentColor = rgb;
            float xo = menu.contentOnly() ? initialSign.xOffset() : (float) (sliderX - 0.5);
            float yo = menu.contentOnly() ? initialSign.yOffset() : (float) (sliderY - 0.5);
            boolean xr = menu.contentOnly() ? initialSign.xRevert() : xRevert;
            boolean yr = menu.contentOnly() ? initialSign.yRevert() : yRevert;
            if (entity != null && !menu.contentOnly()) {
                entity.setColor(rgb);
                entity.setContent(Component.literal(contentDraft));
                entity.setXOffset(xo);
                entity.setYOffset(yo);
                entity.setXRevert(xr);
                entity.setYRevert(yr);
            }
            SignageProtocol.sendTrainSpeedSign(HexieCore.network(),
                    new SignageProtocol.TrainSpeedSignSubmit(
                            menu.containerId, menu.targetRef(), contentDraft, rgb, xo, yo, xr, yr));
            onClose();
        }));
        HexieGuiButton resetBtn = addRenderableWidget(new HexieGuiButton(xPos + EDIT_BOX_WIDTH / 3 + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, TEXT[7], b -> {
            if (menu.contentOnly()) return;
            if (entity != null) {
                entity.setXOffset(0f);
                entity.setYOffset(0f);
            }
            sliderX = 0.5;
            sliderY = 0.5;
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

    private void captureDrafts() {
        if (content != null) contentDraft = content.getValue();
        if (color != null) colorDraft = color.getValue();
        if (xOffset != null) sliderX = xOffset.getValue();
        if (yOffset != null) sliderY = yOffset.getValue();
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
        return false;
    }
}
