package willow.train.hexie.mc.forge1201.signage.client;

import java.util.OptionalInt;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import willow.train.hexie.mc.forge1201.base.GuiText;
import willow.train.hexie.mc.forge1201.base.HexieGuiButton;
import willow.train.hexie.mc.forge1201.base.TextInputScreen;
import willow.train.hexie.mc.forge1201.signage.LacqueredBoardEditMenu;
import willow.train.hexie.mc.forge1201.signage.LacqueredBoardEntity;
import willow.train.hexie.mc.forge1201.signage.SignageNetworkHandlers;
import willow.train.hexie.signage.SignTypography;

/** Full 6-field route &amp; 3-color + X-offset editor for {@link LacqueredBoardEntity}. */
public class LacqueredBoardEditScreen extends TextInputScreen<LacqueredBoardEditMenu> {
    private static final int EDIT_BOX_WIDTH = 200;
    private static final int EDIT_BOX_HEIGHT = 15;
    private static final int OFFSET_X = 70;
    private static final int OFFSET_Y = 15;

    private static final Component[] TEXT = {
            Component.translatable("container.hexie.laquered_board_edit_menu.terminal_chs_l"),
            Component.translatable("container.hexie.laquered_board_edit_menu.terminal_pinyin_l"),
            Component.translatable("container.hexie.laquered_board_edit_menu.terminal_chs_r"),
            Component.translatable("container.hexie.laquered_board_edit_menu.terminal_pinyin_r"),
            Component.translatable("container.hexie.laquered_board_edit_menu.train_type"),
            Component.translatable("container.hexie.laquered_board_edit_menu.no"),
            Component.translatable("container.hexie.laquered_board_edit_menu.belt_color"),
            Component.translatable("container.hexie.laquered_board_edit_menu.chs_color"),
            Component.translatable("container.hexie.laquered_board_edit_menu.pinyin_color"),
            Component.translatable("container.hexie.laquered_board_edit_menu.x_offset"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.confirm"),
            Component.translatable("container.hexie.laquered_board_edit_menu.edit_color"),
            Component.translatable("container.hexie.carriage_type_sign_edit_menu.cancel"),
            Component.translatable("container.hexie.laquered_board_edit_menu.edit_text")
    };

    private final LacqueredBoardEntity entity;
    private boolean editingColors = false;
    private EditBox terminalChsL, terminalPinyinL, terminalChsR, terminalPinyinR, trainType, no;
    private EditBox beltColor, forGroundColor, pinyinColor, xOffset;
    private HexieGuiButton toggleButton;

    public LacqueredBoardEditScreen(LacqueredBoardEditMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.entity = menu.blockEntity;
    }

    @Override
    protected void init() {
        int xPos = width / 2 - EDIT_BOX_WIDTH / 2 - OFFSET_X;

        terminalChsL = new EditBox(font, xPos, 45 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[0]);
        terminalPinyinL = new EditBox(font, xPos, 75 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[1]);
        terminalChsR = new EditBox(font, xPos, 105 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[2]);
        terminalPinyinR = new EditBox(font, xPos, 135 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[3]);
        trainType = new EditBox(font, xPos, 165 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[4]);
        no = new EditBox(font, xPos, 195 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[5]);

        beltColor = new EditBox(font, xPos, 45 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[6]);
        forGroundColor = new EditBox(font, xPos, 75 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[7]);
        pinyinColor = new EditBox(font, xPos, 105 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[8]);
        xOffset = new EditBox(font, xPos, 135 - OFFSET_Y, EDIT_BOX_WIDTH, EDIT_BOX_HEIGHT, TEXT[9]);

        if (entity != null) {
            terminalChsL.setValue(entity.getMessage(0).getString());
            terminalChsR.setValue(entity.getMessage(1).getString());
            terminalPinyinL.setValue(entity.getMessage(2).getString());
            terminalPinyinR.setValue(entity.getMessage(3).getString());
            trainType.setValue(entity.getMessage(4).getString());
            no.setValue(entity.getMessage(5).getString());
            beltColor.setValue(Integer.toString(entity.getBackGroundColor()));
            forGroundColor.setValue(Integer.toString(entity.getForGroundColor()));
            pinyinColor.setValue(Integer.toString(entity.getBeltForGroundColor()));
            xOffset.setValue(Double.toString(entity.getXOffset()));
        }
        xOffset.setEditable(!menu.contentOnly());
        xOffset.active = !menu.contentOnly();

        rebuildPanel();
    }

    private void rebuildPanel() {
        clearWidgets();
        int xPos = width / 2 - EDIT_BOX_WIDTH / 2 - OFFSET_X;
        if (!editingColors) {
            addRenderableWidget(terminalChsL);
            addRenderableWidget(terminalPinyinL);
            addRenderableWidget(terminalChsR);
            addRenderableWidget(terminalPinyinR);
            addRenderableWidget(trainType);
            addRenderableWidget(no);
            setInitialFocus(terminalChsL);
        } else {
            addRenderableWidget(beltColor);
            addRenderableWidget(forGroundColor);
            addRenderableWidget(pinyinColor);
            addRenderableWidget(xOffset);
            setInitialFocus(beltColor);
        }

        addRenderableWidget(new HexieGuiButton(xPos + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, TEXT[10], b -> submit()));
        toggleButton = addRenderableWidget(new HexieGuiButton(xPos + EDIT_BOX_WIDTH / 3 + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT,
                editingColors ? TEXT[13] : TEXT[11], b -> {
            editingColors = !editingColors;
            rebuildPanel();
        }));
        addRenderableWidget(new HexieGuiButton(xPos + EDIT_BOX_WIDTH * 2 / 3 + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, TEXT[12], b -> onClose()));
    }

    private void submit() {
        if (entity == null) return;
        OptionalInt belt = parseOrDefault(beltColor.getValue(), 15216648);
        OptionalInt fg = parseOrDefault(forGroundColor.getValue(), 0);
        OptionalInt py = parseOrDefault(pinyinColor.getValue(), 0xFFFFFF);
        if (belt.isEmpty() || fg.isEmpty() || py.isEmpty()) return;
        double offset;
        try {
            String rawOff = xOffset.getValue().trim();
            offset = rawOff.isEmpty() ? 0.0 : Double.parseDouble(rawOff);
        } catch (NumberFormatException ignored) {
            return;
        }
        String[] messages = {
                terminalChsL.getValue(),
                terminalChsR.getValue(),
                terminalPinyinL.getValue(),
                terminalPinyinR.getValue(),
                trainType.getValue(),
                no.getValue()
        };
        entity.setColors(belt.getAsInt(), fg.getAsInt(), py.getAsInt());
        entity.setXOffset(offset);
        entity.setMessages(messages);
        SignageNetworkHandlers.sendLacqueredBoardUpdate(
                menu.containerId, menu.pos, messages, offset, belt.getAsInt(), fg.getAsInt(), py.getAsInt());
        onClose();
    }

    private static OptionalInt parseOrDefault(String raw, int defaultRgb) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) return OptionalInt.of(defaultRgb);
        return SignTypography.parseColorOptional(trimmed);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        int centreX = width / 2;
        if (!editingColors) {
            for (int i = 0; i < 6; i++) {
                GuiText.draw(graphics, font, TEXT[i], centreX - font.width(TEXT[i]) / 2 - OFFSET_X, 33 - OFFSET_Y + i * 30, 0xFFFFFF);
            }
        } else {
            for (int i = 0; i < 4; i++) {
                GuiText.draw(graphics, font, TEXT[i + 6], centreX - font.width(TEXT[i + 6]) / 2 - OFFSET_X, 33 - OFFSET_Y + i * 30, 0xFFFFFF);
            }
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {}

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
}
