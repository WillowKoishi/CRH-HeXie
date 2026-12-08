package willow.train.hexie.mc.neoforge1211.signage.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.OptionalInt;
import java.util.Random;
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
import willow.train.hexie.mc.neoforge1211.signage.CarriageTypeSignEditMenu;
import willow.train.hexie.mc.neoforge1211.signage.CarriageTypeSignEntity;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignTypography;
import willow.train.hexie.signage.SignageProtocol;

/** Full 5-field editor + 7 color presets + random serial generator for {@link CarriageTypeSignEntity}. */
public class CarriageTypeSignEditScreen extends TextInputScreen<CarriageTypeSignEditMenu> {
    private static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "textures/gui/gui.png");
    public static final GuiImageCache.ImageData DICE_IMAGE =
            GuiImageCache.register("textures/gui/dice_button.png", 0);
    private static final int EDIT_BOX_WIDTH = 200;
    private static final int EDIT_BOX_HEIGHT = 20;
    private static final int OFFSET_X = 70;
    private static final int OFFSET_Y = 15;

    private static final Component[] TEXT = {
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs_py"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_abbr"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.sub_type"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.no"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.color"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.predefine_color"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.confirm"),
            Component.translatable("container.hexie.laquered_board_edit_menu.edit_color"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.cancel"),
            Component.translatable("container.hexie.laquered_board_edit_menu.edit_text")
    };
    private static final Component RANDOM_CONFIRM =
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_confirm");
    private static final Component RANDOM_CANCEL =
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_cancel");
    private static final Component RANDOM_GENERATE =
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_generate");
    private static final Component RANDOM_TITLE_L =
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_title_left");
    private static final Component RANDOM_TITLE_C =
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_title_center");
    private static final Component RANDOM_TITLE_R =
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_title_right");
    private static final Component[] RANDOM_TOOLTIPS = {
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_tooltip_title"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_tooltip_yz"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_tooltip_rz"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_tooltip_yw"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_tooltip_rw"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_tooltip_xl"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_tooltip_ca"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_tooltip_kd"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_tooltip_yoz")
    };

    private final CarriageTypeSignEntity entity;
    private final String[] initialFields;
    private final RenderablePicture dice;
    private final Random random = new Random();
    private boolean editColor = false;
    private boolean randomPanel = false;

    private String typeChsDraft;
    private String typePinyinDraft;
    private String typeAbbrDraft;
    private String subTypeDraft;
    private String noDraft;
    private int currentColor;
    private String colorDraft;
    private String randomMinDraft = "";
    private String randomBoxDraft;
    private String randomMaxDraft = "";

    private EditBox typeChs, typePinyin, typeAbbr, subType, no, color, randomBox, randomMax, randomMin;
    private final HexieGuiButton[] buttons = new HexieGuiButton[3];
    private final HexieGuiButton[] randomButtons = new HexieGuiButton[2];
    private final HexieGuiButton[] colorButtons = new HexieGuiButton[SignTypography.COLOR_PRESETS.length];
    private ImageButton randomBtn;
    private HexieGuiButton generateBtn;

    public CarriageTypeSignEditScreen(CarriageTypeSignEditMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.entity = menu.blockEntity;
        SignDataModels.CarriageTypeSign initial = menu.initialState();
        this.initialFields = initial.toFields();
        this.typeChsDraft = SignTypography.stripPlaceholder(initial.typeChs(), "XXX");
        this.typePinyinDraft = SignTypography.stripPlaceholder(initial.typePinyin(), "XXXXXX");
        this.typeAbbrDraft = SignTypography.stripPlaceholder(initial.typeAbbr(), "XX");
        this.subTypeDraft = SignTypography.stripPlaceholder(initial.subType(), "XXX");
        this.noDraft = SignTypography.stripPlaceholder(initial.number(), "XXXXXX");
        this.currentColor = initial.colorRgb() & 0xFFFFFF;
        this.colorDraft = Integer.toString(this.currentColor);
        this.randomBoxDraft = this.noDraft;
        this.dice = new RenderablePicture(DICE_IMAGE);
    }

    @Override
    protected void init() {
        captureDrafts();
        clearWidgets();

        int xPos = width / 2 - EDIT_BOX_WIDTH / 2 - OFFSET_X;
        typeChs = new EditBox(font, xPos, 45 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[0]);
        typePinyin = new EditBox(font, xPos, 80 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[1]);
        typeAbbr = new EditBox(font, xPos, 115 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[2]);
        subType = new EditBox(font, xPos, 150 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[3]);
        no = new EditBox(font, xPos, 185 - OFFSET_Y, EDIT_BOX_WIDTH - 30, EDIT_BOX_HEIGHT, TEXT[4]);
        color = new EditBox(font, xPos, 45 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[6]);

        randomMin = new EditBox(font, xPos, 50 - OFFSET_Y, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, Component.empty());
        randomBox = new EditBox(font, xPos + EDIT_BOX_WIDTH / 3 + 5, 50 - OFFSET_Y, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, Component.empty());
        randomMax = new EditBox(font, xPos + EDIT_BOX_WIDTH * 2 / 3 + 10, 50 - OFFSET_Y, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, Component.empty());

        typeChs.setValue(typeChsDraft);
        typePinyin.setValue(typePinyinDraft);
        typeAbbr.setValue(typeAbbrDraft);
        subType.setValue(subTypeDraft);
        no.setValue(noDraft);
        color.setValue(colorDraft);
        randomMin.setValue(randomMinDraft);
        randomBox.setValue(randomBoxDraft);
        randomMax.setValue(randomMaxDraft);

        for (int i = 0; i < colorButtons.length; i++) {
            final int presetRgb = SignTypography.COLOR_PRESETS[i];
            colorButtons[i] = new HexieGuiButton(
                    xPos + (i % 2) * EDIT_BOX_WIDTH / 2 + 5,
                    90 - OFFSET_Y + (i / 2) * 25,
                    EDIT_BOX_WIDTH / 2 - 10,
                    EDIT_BOX_HEIGHT,
                    Component.translatable(SignTypography.LEGACY_PRESET_KEYS[i]),
                    b -> {
                        colorDraft = Integer.toString(presetRgb);
                        color.setValue(colorDraft);
                    });
        }

        generateBtn = new HexieGuiButton(xPos, 80 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, RANDOM_GENERATE, b -> {
            String generated = SignTypography.randomCarriageNumber(
                    randomBox.getValue(), randomMin.getValue(), randomMax.getValue(), random);
            if (generated != null) {
                randomBoxDraft = generated;
                randomBox.setValue(generated);
            }
        });

        randomBtn = new ImageButton(dice, xPos + EDIT_BOX_WIDTH - 25, 185 - OFFSET_Y, 20, 20, b -> {
            captureDrafts();
            randomBoxDraft = noDraft;
            randomBox.setValue(randomBoxDraft);
            editColor = false;
            randomPanel = true;
            rebuildActiveWidgets();
        });

        randomButtons[0] = new HexieGuiButton(xPos + 5, 230 - OFFSET_Y, EDIT_BOX_WIDTH / 2 - 10, EDIT_BOX_HEIGHT, RANDOM_CONFIRM, b -> {
            String candidate = randomBox.getValue().trim();
            try {
                Integer.parseInt(candidate);
            } catch (NumberFormatException ignored) {
                return;
            }
            noDraft = candidate;
            no.setValue(candidate);
            randomPanel = false;
            editColor = false;
            rebuildActiveWidgets();
        });
        randomButtons[1] = new HexieGuiButton(xPos + EDIT_BOX_WIDTH / 2 + 5, 230 - OFFSET_Y, EDIT_BOX_WIDTH / 2 - 10, EDIT_BOX_HEIGHT, RANDOM_CANCEL, b -> {
            randomPanel = false;
            editColor = false;
            rebuildActiveWidgets();
        });

        buttons[0] = new HexieGuiButton(xPos + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, TEXT[7], b -> submit());
        buttons[1] = new HexieGuiButton(xPos + EDIT_BOX_WIDTH / 3 + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT,
                editColor ? TEXT[10] : TEXT[8], b -> {
                    captureDrafts();
                    editColor = !editColor;
                    randomPanel = false;
                    buttons[1].setMessage(editColor ? TEXT[10] : TEXT[8]);
                    rebuildActiveWidgets();
                });
        buttons[2] = new HexieGuiButton(xPos + EDIT_BOX_WIDTH * 2 / 3 + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, TEXT[9], b -> onClose());

        rebuildActiveWidgets();
    }

    private void rebuildActiveWidgets() {
        clearWidgets();
        if (randomPanel) {
            addRenderableWidget(randomMin);
            addRenderableWidget(randomBox);
            addRenderableWidget(randomMax);
            addRenderableWidget(generateBtn);
            addRenderableWidget(randomButtons[0]);
            addRenderableWidget(randomButtons[1]);
            setInitialFocus(randomBox);
            return;
        }
        for (HexieGuiButton b : buttons) addRenderableWidget(b);
        if (editColor) {
            addRenderableWidget(color);
            for (HexieGuiButton b : colorButtons) addRenderableWidget(b);
            setInitialFocus(color);
        } else {
            addRenderableWidget(typeChs);
            addRenderableWidget(typePinyin);
            addRenderableWidget(typeAbbr);
            addRenderableWidget(subType);
            addRenderableWidget(no);
            addRenderableWidget(randomBtn);
            setInitialFocus(typeChs);
        }
    }

    private void captureDrafts() {
        if (typeChs != null) typeChsDraft = typeChs.getValue();
        if (typePinyin != null) typePinyinDraft = typePinyin.getValue();
        if (typeAbbr != null) typeAbbrDraft = typeAbbr.getValue();
        if (subType != null) subTypeDraft = subType.getValue();
        if (no != null) noDraft = no.getValue();
        if (color != null) colorDraft = color.getValue();
        if (randomMin != null) randomMinDraft = randomMin.getValue();
        if (randomBox != null) randomBoxDraft = randomBox.getValue();
        if (randomMax != null) randomMaxDraft = randomMax.getValue();
    }

    private void submit() {
        captureDrafts();
        String rawColor = colorDraft.replaceAll("\\s+", "");
        if (rawColor.isEmpty()) {
            rawColor = Integer.toString(currentColor);
        }
        colorDraft = rawColor;
        if (color != null) {
            color.setValue(rawColor);
        }
        OptionalInt parsed = SignTypography.parseColor(rawColor);
        if (parsed.isEmpty()) {
            return;
        }
        int rgb = parsed.getAsInt();
        currentColor = rgb;

        String[] fields = entity != null ? entity.getMessageStrings() : initialFields.clone();
        if (!typeChsDraft.isEmpty() || !typePinyinDraft.isEmpty()
                || !typeAbbrDraft.isEmpty() || !subTypeDraft.isEmpty() || !noDraft.isEmpty()) {
            fields = new String[]{typeChsDraft, typePinyinDraft, typeAbbrDraft, subTypeDraft, noDraft};
        }
        if (entity != null && !menu.contentOnly()) {
            entity.setColor(rgb);
            entity.setMessages(fields);
        }
        SignageProtocol.sendCarriageTypeSign(HexieCore.network(),
                new SignageProtocol.CarriageTypeSignSubmit(menu.containerId, menu.targetRef(), fields, rgb));
        onClose();
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        int centreX = width / 2;
        if (!editColor && !randomPanel) {
            for (int i = 0; i < 5; i++) {
                GuiText.draw(graphics, font, TEXT[i], centreX - font.width(TEXT[i]) / 2 - OFFSET_X, 35 - OFFSET_Y + i * 35, 0xFFFFFF);
            }
        } else if (editColor) {
            GuiText.draw(graphics, font, TEXT[5], centreX - font.width(TEXT[5]) / 2 - OFFSET_X, 35 - OFFSET_Y, 0xFFFFFF);
            GuiText.draw(graphics, font, TEXT[6], centreX - font.width(TEXT[6]) / 2 - OFFSET_X, 80 - OFFSET_Y, 0xFFFFFF);
        } else {
            GuiText.draw(graphics, font, RANDOM_TITLE_L, randomMin.getX() + EDIT_BOX_WIDTH / 6 - font.width(RANDOM_TITLE_L) / 2 - 5, 40 - OFFSET_Y, 0xFFFFFF);
            GuiText.draw(graphics, font, RANDOM_TITLE_C, randomBox.getX() + EDIT_BOX_WIDTH / 6 - font.width(RANDOM_TITLE_C) / 2 - 5, 40 - OFFSET_Y, 0xFFFFFF);
            GuiText.draw(graphics, font, RANDOM_TITLE_R, randomMax.getX() + EDIT_BOX_WIDTH / 6 - font.width(RANDOM_TITLE_R) / 2 - 5, 40 - OFFSET_Y, 0xFFFFFF);
            for (int i = 0; i < RANDOM_TOOLTIPS.length; i++) {
                GuiText.draw(graphics, font, RANDOM_TOOLTIPS[i], centreX - font.width(RANDOM_TOOLTIPS[i]) / 2 - OFFSET_X, 105 - OFFSET_Y + i * 14, 0xFFFFFF);
            }
        }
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
