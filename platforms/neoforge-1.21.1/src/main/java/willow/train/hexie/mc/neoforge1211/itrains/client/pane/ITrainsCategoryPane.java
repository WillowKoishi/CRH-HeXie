package willow.train.hexie.mc.neoforge1211.itrains.client.pane;

import net.minecraft.client.gui.GuiGraphics;
import willow.train.hexie.itrains.ITrainsDraftState;

/** Strategy interface for one self-contained content pane (Overview or an {@code ITrainsCategory}). */
public interface ITrainsCategoryPane {
    void build(ITrainsPaneContext ctx, int x, int y, int w);

    default void flush(ITrainsDraftState draft) {}

    default void clearRefs() {}

    default void renderBg(GuiGraphics gui, ITrainsPaneContext ctx, int mouseX, int mouseY) {}

    default void renderLabels(GuiGraphics gui, ITrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {}

    default void renderOverlay(GuiGraphics gui, ITrainsPaneContext ctx, int mouseX, int mouseY) {}

    default boolean mouseClicked(ITrainsPaneContext ctx, double mouseX, double mouseY, int button) {
        return false;
    }

    default boolean mouseDragged(ITrainsPaneContext ctx, double mouseX, double mouseY, int button,
            double dragX, double dragY) {
        return false;
    }

    default boolean mouseReleased(ITrainsPaneContext ctx, double mouseX, double mouseY, int button) {
        return false;
    }

    default boolean mouseScrolled(ITrainsPaneContext ctx, double mouseX, double mouseY, double scrollY) {
        return false;
    }

    default boolean keyPressed(ITrainsPaneContext ctx, int keyCode, int scanCode, int modifiers) {
        return false;
    }

    default boolean hasActiveOverlay() {
        return false;
    }

    default void onWindowMoved(int dx, int dy) {}

    default void onApplied() {}

    default void onClose() {}
}
