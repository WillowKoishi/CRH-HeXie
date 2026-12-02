package willow.train.hexie.ui.screens.itrains.pane;

import net.minecraft.client.gui.GuiGraphics;
import willow.train.hexie.ui.screens.itrains.iTrainsDraftState;

/** Strategy interface for one self-contained content pane (Overview or an iTrainsCategory). */
public interface iTrainsCategoryPane {
    void build(iTrainsPaneContext ctx, int x, int y, int w);

    default void flush(iTrainsDraftState draft) {}

    default void clearRefs() {}

    default void renderBg(GuiGraphics gui, iTrainsPaneContext ctx, int mouseX, int mouseY) {}

    default void renderLabels(GuiGraphics gui, iTrainsPaneContext ctx, int cx, int cy, int cw, int mouseX, int mouseY) {}

    default void renderOverlay(GuiGraphics gui, iTrainsPaneContext ctx, int mouseX, int mouseY) {}

    default boolean mouseClicked(iTrainsPaneContext ctx, double mouseX, double mouseY, int button) {
        return false;
    }

    default boolean mouseDragged(iTrainsPaneContext ctx, double mouseX, double mouseY, int button,
            double dragX, double dragY) {
        return false;
    }

    default boolean mouseReleased(iTrainsPaneContext ctx, double mouseX, double mouseY, int button) {
        return false;
    }

    default boolean mouseScrolled(iTrainsPaneContext ctx, double mouseX, double mouseY, double scrollY) {
        return false;
    }

    default boolean keyPressed(iTrainsPaneContext ctx, int keyCode, int scanCode, int modifiers) {
        return false;
    }

    default boolean hasActiveOverlay() {
        return false;
    }

    default void onWindowMoved(int dx, int dy) {}

    default void onApplied() {}

    default void onClose() {}
}
