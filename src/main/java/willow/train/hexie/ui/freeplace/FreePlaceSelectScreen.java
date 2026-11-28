package willow.train.hexie.ui.freeplace;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.freeplace.FreePlaceModel;
import willow.train.hexie.core.freeplace.FreePlaceBlockType;

/**
 * Model selector opened by right-clicking air with the Free Place (随心放) item.
 */
public final class FreePlaceSelectScreen extends Screen {
    private static final int PANEL_W = 240;
    private static final int PANEL_H = 128;

    private final InteractionHand hand;
    private String selectedModelId;
    private int left, top;

    public FreePlaceSelectScreen(InteractionHand hand, String initialModelId) {
        super(Component.literal("随心放 · 选择模型"));
        this.hand = hand;
        this.selectedModelId = FreePlaceModel.fromId(initialModelId).id();
    }

    @Override
    protected void init() {
        clearWidgets();
        left = (width - PANEL_W) / 2;
        top = (height - PANEL_H) / 2;

        var player = Minecraft.getInstance().player;
        var type = player == null ? null : FreePlaceBlockType.fromItem(player.getItemInHand(hand));
        FreePlaceModel[] models = type == null ? new FreePlaceModel[0] : type.placementModels();
        int btnW = (PANEL_W - 32 - (models.length - 1) * 8) / Math.max(1, models.length);
        int x = left + 16;
        for (FreePlaceModel model : models) {
            boolean active = model.id().equals(selectedModelId);
            String label = active ? "● " + model.displayName() : model.displayName();
            addRenderableWidget(Button.builder(Component.literal(label), b -> selectModel(model.id()))
                    .bounds(x, top + 34, btnW, 24).build());
            x += btnW + 8;
        }

        addRenderableWidget(Button.builder(Component.literal("确定"), b -> onClose())
                .bounds(left + (PANEL_W - 88) / 2, top + PANEL_H - 30, 88, 20).build());
    }

    private void selectModel(String modelId) {
        selectedModelId = FreePlaceModel.fromId(modelId).id();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            ItemStack stack = mc.player.getItemInHand(hand);
            if (!stack.isEmpty()) {
                FreePlaceConfig.writeItemModelId(stack, selectedModelId);
            }
        }
        HexieBridges.sync().sendFreePlaceItemSelect(hand, selectedModelId);
        init();
    }

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        this.renderTransparentBackground(gui);
        gui.fill(left, top, left + PANEL_W, top + PANEL_H, 0xCC181C24);
        gui.renderOutline(left, top, PANEL_W, PANEL_H, 0xFF5A6577);
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        super.render(gui, mouseX, mouseY, partialTick);
        gui.drawCenteredString(font, title, left + PANEL_W / 2, top + 10, 0xFFFFFF);
        gui.drawCenteredString(font, "右键方块放置 | 持工具再右键可调角度与偏移",
                left + PANEL_W / 2, top + 72, 0x9BB4D0);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
