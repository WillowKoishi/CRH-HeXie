package willow.train.hexie.mc.neoforge1211.signage.client;

import java.util.OptionalInt;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.base.GuiText;
import willow.train.hexie.mc.neoforge1211.base.HexieGuiButton;
import willow.train.hexie.mc.neoforge1211.base.TextInputScreen;
import willow.train.hexie.mc.neoforge1211.signage.LacqueredBoardEditMenu;
import willow.train.hexie.mc.neoforge1211.signage.LacqueredBoardEntity;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignTypography;
import willow.train.hexie.signage.SignageProtocol;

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
    private final SignDataModels.LacqueredBoard initialBoard;
    private boolean editingColors = false;

    private String terminalChsLDraft;
    private String terminalPinyinLDraft;
    private String terminalChsRDraft;
    private String terminalPinyinRDraft;
    private String trainTypeDraft;
    private String noDraft;
    private String beltColorDraft;
    private String forGroundColorDraft;
    private String pinyinColorDraft;
    private String xOffsetDraft;

    private EditBox terminalChsL, terminalPinyinL, terminalChsR, terminalPinyinR, trainType, no;
    private EditBox beltColor, forGroundColor, pinyinColor, xOffset;

    public LacqueredBoardEditScreen(LacqueredBoardEditMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.entity = menu.blockEntity;
        this.initialBoard = menu.initialState();
        this.terminalChsLDraft = initialBoard.leftChs();
        this.terminalChsRDraft = initialBoard.rightChs();
        this.terminalPinyinLDraft = initialBoard.leftPinyin();
        this.terminalPinyinRDraft = initialBoard.rightPinyin();
        this.trainTypeDraft = initialBoard.trainType();
        this.noDraft = initialBoard.trainNo();
        this.beltColorDraft = Integer.toString(initialBoard.beltColorRgb());
        this.forGroundColorDraft = Integer.toString(initialBoard.textColorRgb());
        this.pinyinColorDraft = Integer.toString(initialBoard.pinyinColorRgb());
        this.xOffsetDraft = Double.toString(initialBoard.xOffset());
    }

    @Override
    protected void init() {
        captureDrafts();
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

        terminalChsL.setValue(terminalChsLDraft);
        terminalPinyinL.setValue(terminalPinyinLDraft);
        terminalChsR.setValue(terminalChsRDraft);
        terminalPinyinR.setValue(terminalPinyinRDraft);
        trainType.setValue(trainTypeDraft);
        no.setValue(noDraft);

        beltColor.setValue(beltColorDraft);
        forGroundColor.setValue(forGroundColorDraft);
        pinyinColor.setValue(pinyinColorDraft);
        xOffset.setValue(xOffsetDraft);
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
        addRenderableWidget(new HexieGuiButton(xPos + EDIT_BOX_WIDTH / 3 + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT,
                editingColors ? TEXT[13] : TEXT[11], b -> {
                    captureDrafts();
                    editingColors = !editingColors;
                    rebuildPanel();
                }));
        addRenderableWidget(new HexieGuiButton(xPos + EDIT_BOX_WIDTH * 2 / 3 + 5, 200, EDIT_BOX_WIDTH / 3 - 10, EDIT_BOX_HEIGHT, TEXT[12], b -> onClose()));
    }

    private void captureDrafts() {
        if (terminalChsL != null) terminalChsLDraft = terminalChsL.getValue();
        if (terminalPinyinL != null) terminalPinyinLDraft = terminalPinyinL.getValue();
        if (terminalChsR != null) terminalChsRDraft = terminalChsR.getValue();
        if (terminalPinyinR != null) terminalPinyinRDraft = terminalPinyinR.getValue();
        if (trainType != null) trainTypeDraft = trainType.getValue();
        if (no != null) noDraft = no.getValue();
        if (beltColor != null) beltColorDraft = beltColor.getValue();
        if (forGroundColor != null) forGroundColorDraft = forGroundColor.getValue();
        if (pinyinColor != null) pinyinColorDraft = pinyinColor.getValue();
        if (xOffset != null) xOffsetDraft = xOffset.getValue();
    }

    private void submit() {
        captureDrafts();
        beltColorDraft = beltColorDraft.replaceAll("\\s+", "");
        forGroundColorDraft = forGroundColorDraft.replaceAll("\\s+", "");
        pinyinColorDraft = pinyinColorDraft.replaceAll("\\s+", "");
        xOffsetDraft = xOffsetDraft.replaceAll("\\s+", "");

        if (beltColorDraft.isEmpty()) beltColorDraft = Integer.toString(SignDataModels.LacqueredBoard.DEFAULT_BELT_COLOR);
        if (forGroundColorDraft.isEmpty()) forGroundColorDraft = Integer.toString(SignDataModels.LacqueredBoard.DEFAULT_TEXT_COLOR);
        if (pinyinColorDraft.isEmpty()) pinyinColorDraft = "0xffffff";
        if (xOffsetDraft.isEmpty()) xOffsetDraft = "0.0";

        if (beltColor != null) beltColor.setValue(beltColorDraft);
        if (forGroundColor != null) forGroundColor.setValue(forGroundColorDraft);
        if (pinyinColor != null) pinyinColor.setValue(pinyinColorDraft);
        if (xOffset != null) xOffset.setValue(xOffsetDraft);

        OptionalInt belt = SignTypography.parseColor(beltColorDraft);
        OptionalInt fg = SignTypography.parseColor(forGroundColorDraft);
        OptionalInt py = SignTypography.parseColor(pinyinColorDraft);
        if (belt.isEmpty() || fg.isEmpty() || py.isEmpty()) {
            return;
        }
        double offset;
        if (menu.contentOnly()) {
            offset = initialBoard.xOffset();
        } else {
            try {
                offset = Double.parseDouble(xOffsetDraft);
            } catch (NumberFormatException ignored) {
                return;
            }
            if (!Double.isFinite(offset)) {
                return;
            }
        }

        String[] slots = initialBoard.toMessages16();
        slots[0] = terminalChsLDraft;
        slots[1] = terminalChsRDraft;
        slots[2] = terminalPinyinLDraft;
        slots[3] = terminalPinyinRDraft;
        slots[4] = trainTypeDraft;
        slots[5] = noDraft;

        SignDataModels.LacqueredBoard updated = SignDataModels.LacqueredBoard.ofMessages(
                initialBoard.boardType(), slots, belt.getAsInt(), fg.getAsInt(), py.getAsInt(), offset);

        if (entity != null && !menu.contentOnly()) {
            entity.setColors(updated.beltColorRgb(), updated.textColorRgb(), updated.pinyinColorRgb());
            entity.setXOffset(updated.xOffset());
            entity.setMessages(updated.toMessages16());
        }
        SignageProtocol.sendLacqueredBoard(HexieCore.network(),
                new SignageProtocol.LacqueredBoardSubmit(menu.containerId, menu.targetRef(), updated));
        onClose();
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
        renderBackground(graphics, mouseX, mouseY, partialTick);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }

    @Override
    public boolean isPauseScreen() {
        return true;
    }
}
