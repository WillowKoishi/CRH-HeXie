package willow.train.hexie.ui.screens.carriage;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.Random;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.api.panel.PanelMarkingColors;
import willow.train.hexie.core.api.panel.PanelMarkingStyle;
import willow.train.hexie.ui.menu.CarriageMarkingMenu;
import willow.train.hexie.ui.screens.base.TextInputScreen;
import willow.train.hexie.ui.screens.widget.Button;
import willow.train.hexie.ui.screens.widget.GuiImageCache;
import willow.train.hexie.ui.screens.widget.GuiText;
import willow.train.hexie.ui.screens.widget.ImageButton;
import willow.train.hexie.ui.screens.widget.RenderablePicture;

/** Unified carriage panel lettering editor supporting both 5-field 25Z layout and 3-field EMU layout. */
public final class CarriageMarkingScreen extends TextInputScreen<CarriageMarkingMenu> {
    private static final int EDIT_BOX_WIDTH = 200;
    private static final int EDIT_BOX_HEIGHT = 20;
    private static final int SIDE_WIDTH = 116;
    private static final int OFFSET_X = 70;
    private static final int OFFSET_Y = 15;
    private static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath(HexieConstants.MOD_ID, "textures/gui/gui.png");
    private static final GuiImageCache.ImageData DICE_IMAGE =
            GuiImageCache.register("textures/gui/dice_button.png", 0);

    private static final Component[] EMU_LABELS = {
        Component.translatable("gui.hexie.carriage_marking.number"),
        Component.translatable("gui.hexie.carriage_marking.chinese"),
        Component.translatable("gui.hexie.carriage_marking.english")
    };
    private static final Component[] SERIES25_LABELS = {
        Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs"),
        Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs_py"),
        Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_abbr"),
        Component.translatable("container.hexie.carriage_type_sign_edit_menu.sub_type"),
        Component.translatable("container.hexie.carriage_type_sign_edit_menu.no")
    };
    private static final Component LABEL_COLOR =
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.color");
    private static final Component LABEL_PRESET_COLOR =
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.predefine_color");
    private static final Component LABEL_COLOR_PREVIEW =
            Component.translatable("gui.hexie.carriage_marking.color_preview");
    private static final Component BTN_CONFIRM =
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.confirm");
    private static final Component BTN_EDIT_COLOR =
            Component.translatable("container.hexie.laquered_board_edit_menu.edit_color");
    private static final Component BTN_EDIT_TEXT =
            Component.translatable("container.hexie.laquered_board_edit_menu.edit_text");
    private static final Component BTN_CANCEL =
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.cancel");
    private static final Component BTN_MODE_SERIES25 =
            Component.translatable("gui.hexie.carriage_marking.mode.series25");
    private static final Component BTN_MODE_EMU3 =
            Component.translatable("gui.hexie.carriage_marking.mode.emu3");
    private static final Component BTN_ALIGN_LEFT =
            Component.translatable("gui.hexie.carriage_marking.align.left");
    private static final Component BTN_ALIGN_RIGHT =
            Component.translatable("gui.hexie.carriage_marking.align.right");
    private static final Component BTN_RANDOM_CONFIRM =
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_confirm");
    private static final Component BTN_RANDOM_CANCEL =
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.random_cancel");
    private static final Component BTN_RANDOM_GENERATE =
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
    private static final int[] PRESET_COLORS = {
        PanelMarkingColors.YELLOW, PanelMarkingColors.YELLOW2, PanelMarkingColors.RED,
        PanelMarkingColors.BLUE, PanelMarkingColors.BLUE2, PanelMarkingColors.BLUE3,
        PanelMarkingColors.BLACK, PanelMarkingColors.EMU_DARK
    };
    private static final Component[] PRESET_LABELS = {
        Component.translatable(PanelMarkingColors.LEGACY_PRESET_KEYS[0]),
        Component.translatable(PanelMarkingColors.LEGACY_PRESET_KEYS[1]),
        Component.translatable(PanelMarkingColors.LEGACY_PRESET_KEYS[2]),
        Component.translatable(PanelMarkingColors.LEGACY_PRESET_KEYS[3]),
        Component.translatable(PanelMarkingColors.LEGACY_PRESET_KEYS[4]),
        Component.translatable(PanelMarkingColors.LEGACY_PRESET_KEYS[5]),
        Component.translatable(PanelMarkingColors.LEGACY_PRESET_KEYS[6]),
        Component.translatable("gui.hexie.carriage_marking.color.emu_dark")
    };

    private final RenderablePicture dice = new RenderablePicture(DICE_IMAGE);
    private final Random random = new Random();
    private final String[] emuDraft = new String[3];
    private final String[] series25Draft = new String[5];
    private PanelMarkingStyle currentStyle;
    private boolean mirrored;
    private int currentColor;
    private String colorDraft;
    private String randomMinDraft = "";
    private String randomBoxDraft = "";
    private String randomMaxDraft = "";
    private boolean editColor;
    private boolean randomPanel;

    private final EditBox[] emuBoxes = new EditBox[3];
    private final EditBox[] series25Boxes = new EditBox[5];
    private EditBox colorBox;
    private EditBox randomMinBox;
    private EditBox randomValueBox;
    private EditBox randomMaxBox;
    private ImageButton diceButton;
    private Button modeButton;
    private Button alignButton;
    private final Button[] mainButtons = new Button[3];
    private final Button[] colorButtons = new Button[PRESET_COLORS.length];
    private Button randomGenerateButton;
    private final Button[] randomButtons = new Button[2];

    public CarriageMarkingScreen(CarriageMarkingMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        for (int i = 0; i < emuDraft.length; i++) {
            emuDraft[i] = i < menu.initialFields.length && menu.initialFields[i] != null ? menu.initialFields[i] : "";
        }
        for (int i = 0; i < series25Draft.length; i++) {
            series25Draft[i] = i < menu.initialSeries25Fields.length && menu.initialSeries25Fields[i] != null
                    ? menu.initialSeries25Fields[i] : "";
        }
        this.currentStyle = menu.initialStyle == null ? PanelMarkingStyle.EMU_3 : menu.initialStyle;
        this.mirrored = menu.initialLeft;
        this.currentColor = menu.initialColor & 0xFFFFFF;
        this.colorDraft = formatColor(this.currentColor);
        this.randomBoxDraft = series25Draft[4];
    }

    @Override
    protected void init() {
        captureDrafts();
        clearWidgets();

        int xPos = width / 2 - EDIT_BOX_WIDTH / 2 - OFFSET_X;
        int sideX = xPos + EDIT_BOX_WIDTH + 14;

        for (int i = 0; i < emuBoxes.length; i++) {
            emuBoxes[i] = new EditBox(font, xPos, 45 - OFFSET_Y + i * 35, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, EMU_LABELS[i]);
            emuBoxes[i].setMaxLength(64);
            emuBoxes[i].setValue(emuDraft[i]);
        }

        for (int i = 0; i < series25Boxes.length; i++) {
            int boxWidth = i == 4 ? EDIT_BOX_WIDTH - 30 : EDIT_BOX_WIDTH;
            series25Boxes[i] = new EditBox(font, xPos, 45 - OFFSET_Y + i * 35, boxWidth, EDIT_BOX_HEIGHT, SERIES25_LABELS[i]);
            series25Boxes[i].setMaxLength(64);
            series25Boxes[i].setValue(series25Draft[i]);
        }

        diceButton = new ImageButton(dice, xPos + EDIT_BOX_WIDTH - 25, 185 - OFFSET_Y, 20, 20, button -> {
            captureDrafts();
            randomBoxDraft = series25Draft[4];
            randomValueBox.setValue(randomBoxDraft);
            editColor = false;
            randomPanel = true;
            rebuildPanelWidgets();
        });

        colorBox = new EditBox(font, xPos, 45 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, LABEL_COLOR);
        colorBox.setMaxLength(24);
        colorBox.setValue(colorDraft);
        colorBox.setResponder(value -> {
            colorDraft = value;
            OptionalInt parsed = PanelMarkingColors.parseColor(value);
            if (parsed.isPresent()) {
                currentColor = parsed.getAsInt();
                colorBox.setTextColor(0xE0E0E0);
            } else if (value.trim().isEmpty()) {
                colorBox.setTextColor(0xE0E0E0);
            } else {
                colorBox.setTextColor(0xFF5555);
            }
        });

        for (int i = 0; i < PRESET_COLORS.length; i++) {
            final int preset = PRESET_COLORS[i];
            colorButtons[i] = new Button(
                    xPos + (i % 2) * EDIT_BOX_WIDTH / 2 + 5,
                    90 - OFFSET_Y + (i / 2) * 25,
                    EDIT_BOX_WIDTH / 2 - 10,
                    EDIT_BOX_HEIGHT,
                    PRESET_LABELS[i],
                    button -> {
                        currentColor = preset & 0xFFFFFF;
                        colorDraft = formatColor(currentColor);
                        colorBox.setValue(colorDraft);
                        colorBox.setTextColor(0xE0E0E0);
                    });
        }

        randomMinBox = new EditBox(font, xPos, 50 - OFFSET_Y, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, Component.empty());
        randomMinBox.setMaxLength(16);
        randomMinBox.setValue(randomMinDraft);
        randomValueBox = new EditBox(font, xPos + EDIT_BOX_WIDTH / 3 + 5, 50 - OFFSET_Y, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, Component.empty());
        randomValueBox.setMaxLength(16);
        randomValueBox.setValue(randomBoxDraft);
        randomMaxBox = new EditBox(font, xPos + EDIT_BOX_WIDTH * 2 / 3 + 10, 50 - OFFSET_Y, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, Component.empty());
        randomMaxBox.setMaxLength(16);
        randomMaxBox.setValue(randomMaxDraft);

        randomGenerateButton = new Button(xPos, 80 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, BTN_RANDOM_GENERATE, button -> {
            String generated = PanelMarkingColors.randomCarriageNumber(
                    randomValueBox.getValue(), randomMinBox.getValue(), randomMaxBox.getValue(), random);
            if (generated != null) {
                randomValueBox.setValue(generated);
                randomBoxDraft = generated;
            }
        });

        randomButtons[0] = new Button(xPos + 5, 230 - OFFSET_Y, EDIT_BOX_WIDTH / 2 - 10, EDIT_BOX_HEIGHT, BTN_RANDOM_CONFIRM, button -> {
            String candidate = randomValueBox.getValue().trim();
            try {
                Integer.parseInt(candidate);
            } catch (NumberFormatException ignored) {
                return;
            }
            series25Draft[4] = candidate;
            series25Boxes[4].setValue(candidate);
            randomPanel = false;
            editColor = false;
            rebuildPanelWidgets();
        });
        randomButtons[1] = new Button(xPos + EDIT_BOX_WIDTH / 2 + 5, 230 - OFFSET_Y, EDIT_BOX_WIDTH / 2 - 10, EDIT_BOX_HEIGHT, BTN_RANDOM_CANCEL, button -> {
            randomPanel = false;
            editColor = false;
            rebuildPanelWidgets();
        });

        modeButton = new Button(sideX, 45 - OFFSET_Y, SIDE_WIDTH, EDIT_BOX_HEIGHT, modeButtonLabel(), button -> {
            captureDrafts();
            currentStyle = currentStyle == PanelMarkingStyle.SERIES_25
                    ? PanelMarkingStyle.EMU_3 : PanelMarkingStyle.SERIES_25;
            modeButton.setMessage(modeButtonLabel());
            alignButton.setMessage(alignButtonLabel());
            if (randomPanel) randomPanel = false;
            rebuildPanelWidgets();
        });

        alignButton = new Button(sideX, 73 - OFFSET_Y, SIDE_WIDTH, EDIT_BOX_HEIGHT, alignButtonLabel(), button -> {
            mirrored = !mirrored;
            alignButton.setMessage(alignButtonLabel());
        });

        mainButtons[0] = new Button(xPos + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, BTN_CONFIRM, button -> submit());
        mainButtons[1] = new Button(xPos + EDIT_BOX_WIDTH / 3 + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT,
                editColor ? BTN_EDIT_TEXT : BTN_EDIT_COLOR, button -> {
                    captureDrafts();
                    editColor = !editColor;
                    randomPanel = false;
                    mainButtons[1].setMessage(editColor ? BTN_EDIT_TEXT : BTN_EDIT_COLOR);
                    rebuildPanelWidgets();
                });
        mainButtons[2] = new Button(xPos + EDIT_BOX_WIDTH * 2 / 3 + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT,
                BTN_CANCEL, button -> onClose());

        rebuildPanelWidgets();
    }

    private void rebuildPanelWidgets() {
        clearWidgets();
        if (randomPanel) {
            addRenderableWidget(randomMinBox);
            addRenderableWidget(randomValueBox);
            addRenderableWidget(randomMaxBox);
            addRenderableWidget(randomGenerateButton);
            addRenderableWidget(randomButtons[0]);
            addRenderableWidget(randomButtons[1]);
            setInitialFocus(randomValueBox);
            return;
        }
        for (Button button : mainButtons) addRenderableWidget(button);
        addRenderableWidget(modeButton);
        addRenderableWidget(alignButton);
        if (editColor) {
            addRenderableWidget(colorBox);
            for (Button button : colorButtons) addRenderableWidget(button);
            setInitialFocus(colorBox);
        } else if (currentStyle == PanelMarkingStyle.SERIES_25) {
            for (EditBox box : series25Boxes) addRenderableWidget(box);
            addRenderableWidget(diceButton);
            setInitialFocus(series25Boxes[0]);
        } else {
            for (EditBox box : emuBoxes) addRenderableWidget(box);
            setInitialFocus(emuBoxes[0]);
        }
    }

    private void captureDrafts() {
        for (int i = 0; i < emuBoxes.length; i++) {
            if (emuBoxes[i] != null) emuDraft[i] = emuBoxes[i].getValue();
        }
        for (int i = 0; i < series25Boxes.length; i++) {
            if (series25Boxes[i] != null) series25Draft[i] = series25Boxes[i].getValue();
        }
        if (colorBox != null) colorDraft = colorBox.getValue();
        if (randomMinBox != null) randomMinDraft = randomMinBox.getValue();
        if (randomValueBox != null) randomBoxDraft = randomValueBox.getValue();
        if (randomMaxBox != null) randomMaxDraft = randomMaxBox.getValue();
    }

    private void submit() {
        captureDrafts();
        String trimmedColor = colorDraft == null ? "" : colorDraft.trim();
        if (!trimmedColor.isEmpty()) {
            OptionalInt parsed = PanelMarkingColors.parseColor(trimmedColor);
            if (parsed.isEmpty()) {
                if (colorBox != null) colorBox.setTextColor(0xFF5555);
                return;
            }
            currentColor = parsed.getAsInt();
        }
        String[] payload = currentStyle == PanelMarkingStyle.SERIES_25
                ? series25Draft.clone() : emuDraft.clone();
        HexieBridges.sync().sendCarriageMarkingUpdate(
                menu.pos, currentStyle, payload, currentColor, mirrored, menu.containerId);
        onClose();
    }

    private Component modeButtonLabel() {
        return currentStyle == PanelMarkingStyle.SERIES_25 ? BTN_MODE_SERIES25 : BTN_MODE_EMU3;
    }

    private Component alignButtonLabel() {
        boolean leftAligned = currentStyle == PanelMarkingStyle.SERIES_25 ? !mirrored : mirrored;
        return leftAligned ? BTN_ALIGN_LEFT : BTN_ALIGN_RIGHT;
    }

    private static String formatColor(int rgb) {
        return String.format(Locale.ROOT, "0x%06X", rgb & 0xFFFFFF);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        RenderSystem.setShader(GameRenderer::getPositionShader);
        RenderSystem.setShaderColor(1, 1, 1, 1);
        RenderSystem.setShaderTexture(0, TEXTURE);
        graphics.blit(TEXTURE, (width - imageWidth) / 2, (height - imageHeight) / 2,
                0, 0, imageWidth, imageHeight);
        if (!randomPanel) {
            int sideX = width / 2 - EDIT_BOX_WIDTH / 2 - OFFSET_X + EDIT_BOX_WIDTH + 14;
            int swatchY = 116 - OFFSET_Y;
            graphics.fill(sideX - 1, swatchY - 1, sideX + SIDE_WIDTH + 1, swatchY + 19, 0xFF333333);
            graphics.fill(sideX, swatchY, sideX + SIDE_WIDTH, swatchY + 18, 0xFF000000 | (currentColor & 0xFFFFFF));
        }
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        int centreX = width / 2;
        if (!editColor && !randomPanel) {
            Component[] labels = currentStyle == PanelMarkingStyle.SERIES_25 ? SERIES25_LABELS : EMU_LABELS;
            for (int i = 0; i < labels.length; i++) {
                GuiText.draw(graphics, font, labels[i], centreX - font.width(labels[i]) / 2 - OFFSET_X,
                        35 - OFFSET_Y + i * 35, 0xFFFFFF);
            }
            int sideX = centreX - EDIT_BOX_WIDTH / 2 - OFFSET_X + EDIT_BOX_WIDTH + 14;
            GuiText.draw(graphics, font, LABEL_COLOR_PREVIEW, sideX, 104 - OFFSET_Y, 0xFFFFFF);
        } else if (editColor) {
            GuiText.draw(graphics, font, LABEL_COLOR, centreX - font.width(LABEL_COLOR) / 2 - OFFSET_X,
                    35 - OFFSET_Y, 0xFFFFFF);
            GuiText.draw(graphics, font, LABEL_PRESET_COLOR, centreX - font.width(LABEL_PRESET_COLOR) / 2 - OFFSET_X,
                    80 - OFFSET_Y, 0xFFFFFF);
            int sideX = centreX - EDIT_BOX_WIDTH / 2 - OFFSET_X + EDIT_BOX_WIDTH + 14;
            GuiText.draw(graphics, font, LABEL_COLOR_PREVIEW, sideX, 104 - OFFSET_Y, 0xFFFFFF);
        } else if (randomPanel) {
            GuiText.draw(graphics, font, RANDOM_TITLE_L,
                    randomMinBox.getX() + EDIT_BOX_WIDTH / 6 - font.width(RANDOM_TITLE_L) / 2 - 5,
                    40 - OFFSET_Y, 0xFFFFFF);
            GuiText.draw(graphics, font, RANDOM_TITLE_C,
                    randomValueBox.getX() + EDIT_BOX_WIDTH / 6 - font.width(RANDOM_TITLE_C) / 2 - 5,
                    40 - OFFSET_Y, 0xFFFFFF);
            GuiText.draw(graphics, font, RANDOM_TITLE_R,
                    randomMaxBox.getX() + EDIT_BOX_WIDTH / 6 - font.width(RANDOM_TITLE_R) / 2 - 5,
                    40 - OFFSET_Y, 0xFFFFFF);
            for (int i = 0; i < RANDOM_TOOLTIPS.length; i++) {
                GuiText.draw(graphics, font, RANDOM_TOOLTIPS[i],
                        centreX - font.width(RANDOM_TOOLTIPS[i]) / 2 - OFFSET_X,
                        105 - OFFSET_Y + i * 14, 0xFFFFFF);
            }
        }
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
