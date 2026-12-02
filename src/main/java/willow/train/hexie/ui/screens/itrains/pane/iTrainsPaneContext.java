package willow.train.hexie.ui.screens.itrains.pane;

import java.util.Random;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import willow.train.hexie.core.itrains.iTrainsCategory;
import willow.train.hexie.ui.screens.itrains.iTrainsDraftState;

/**
 * Controlled bridge provided by iTrainsScreen to each category / overview pane,
 * keeping widget registration, navigation, and draft access decoupled from screen internals.
 */
public interface iTrainsPaneContext {
    iTrainsDraftState draft();

    iTrainsDraftState[] allDrafts();

    int activeCarriageIndex();

    int menuContainerId();

    String trainName();

    boolean isAssembledTrain();

    boolean isCompact();

    int leftPos();

    int topPos();

    int contentX();

    int contentY();

    int contentW();

    int contentH();

    Font font();

    Random random();

    boolean isColorPickerOpen();

    <T extends AbstractWidget> T addWidget(T widget);

    EditBox addBox(int x, int y, int w, int h, String value, int maxLen);

    EditBox addHintBox(int x, int y, int w, int h, String value, int maxLen, String hint);

    void addColorPresetRow(int x, int y, int w, IntConsumer onPick);

    void addColorSwatch(ColorSwatchSpot spot);

    void flushActive();

    void requestRebuild();

    void markCategorySelected(iTrainsCategory category);

    void jumpToCategory(iTrainsCategory category);

    void jumpToCarriageCategory(int carriageIndex, iTrainsCategory category);

    static int parseIntSafe(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    static float parseFloatSafe(String raw, float fallback) {
        try {
            float v = Float.parseFloat(raw.trim());
            return Float.isFinite(v) ? v : fallback;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    static double parseDoubleSafe(String raw, double fallback) {
        try {
            double v = Double.parseDouble(raw.trim());
            return Double.isFinite(v) ? v : fallback;
        } catch (Exception ignored) {
            return fallback;
        }
    }
}
