package willow.train.hexie.mc.neoforge1211.itrains.client.pane;

import java.util.Random;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import willow.train.hexie.itrains.ITrainsCategory;
import willow.train.hexie.itrains.ITrainsDraftState;
import willow.train.hexie.mc.neoforge1211.base.TextInputScreen;
import willow.train.hexie.mc.neoforge1211.base.client.AquaHexColorBox;

/**
 * Controlled bridge provided by {@code ITrainsScreen} to each category / overview pane,
 * keeping widget registration, navigation, and draft access decoupled from screen internals.
 */
public interface ITrainsPaneContext {
    /** Clickable color well / swatch hotspot that opens the floating Aqua HSV color picker. */
    record ColorSwatchSpot(
            int x, int y, int w, int h,
            boolean drawWell,
            IntSupplier colorGetter,
            IntConsumer onLiveChange) {

        public boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }

        public ColorSwatchSpot translated(int dx, int dy) {
            return new ColorSwatchSpot(x + dx, y + dy, w, h, drawWell, colorGetter, onLiveChange);
        }
    }

    ITrainsDraftState draft();

    ITrainsDraftState[] allDrafts();

    int activeCarriageIndex();

    int menuContainerId();

    String trainName();

    /** The current editor can be a 32-car window of a longer train. */
    default int totalConsistSize() { return allDrafts().length; }

    boolean isAssembledTrain();

    boolean isCompact();

    boolean isFullscreen();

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

    default AquaHexColorBox addColorBox(int x, int y, int w, int h, int rgb) {
        var box = addWidget(new AquaHexColorBox(font(), x, y, w, h, rgb, ignored -> flushActive()));
        addWidget(box.pasteButton());
        return box;
    }

    default EditBox addTextBox(int x, int y, int w, int h, String value, int maxCodePoints) {
        EditBox box = addBox(x, y, w, h, "", maxCodePoints * 2);
        TextInputScreen.setCodePointLimitedText(box, value, maxCodePoints);
        return box;
    }

    EditBox addHintBox(int x, int y, int w, int h, String value, int maxLen, String hint);

    void addColorPresetRow(int x, int y, int w, IntConsumer onPick);

    void addColorSwatch(ColorSwatchSpot spot);

    void flushActive();

    void requestRebuild();

    void markCategorySelected(ITrainsCategory category);

    void jumpToCategory(ITrainsCategory category);

    void jumpToCarriageCategory(int carriageIndex, ITrainsCategory category);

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
