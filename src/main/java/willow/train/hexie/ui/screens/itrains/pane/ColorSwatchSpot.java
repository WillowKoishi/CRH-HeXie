package willow.train.hexie.ui.screens.itrains.pane;

import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/** Clickable color well / swatch hotspot that opens the floating Aqua HSV color picker. */
public record ColorSwatchSpot(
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
