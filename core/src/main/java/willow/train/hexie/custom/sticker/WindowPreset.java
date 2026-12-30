package willow.train.hexie.custom.sticker;

import java.util.Locale;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;

/**
 * Apply dimensions explicitly, independently of switching the item in place.
 * Standard outline and rescue hinge: CN203246472U. Extra outline sizes are
 * based on trim parts 9260250744, 9260250740 and 9260250741 respectively.
 */
public enum WindowPreset {
    STANDARD_FIXED(Style.SEALED),
    WIDE_FIXED(Style.SEALED, 1.334f, 1.084f),
    LOW_FIXED(Style.SEALED, 1.134f, .964f),
    NARROW_FIXED(Style.SEALED, .684f, 1.084f),
    UPPER_SLIDE(Style.HALF_LIFT),
    VENT(Style.INWARD_TILT),
    RESCUE(Style.INWARD_TILT);

    private final Style style;
    private final float width, height;

    WindowPreset(Style style) {
        this(style, WindowParams.DEFAULT.width(), WindowParams.DEFAULT.height());
    }

    WindowPreset(Style style, float width, float height) {
        this.style = style;
        this.width = width;
        this.height = height;
    }

    public Style style() { return style; }
    public String key() { return "gui.hexie.window.preset." + name().toLowerCase(Locale.ROOT); }
    public float width() { return width; }
    public float height() { return height; }

    public WindowParams apply(WindowParams w) {
        var defaults = WindowParams.DEFAULT;
        var motion = WindowMechanics.convert(w.motion(), style).withHinge(WindowMotion.DEFAULT_HINGE)
                .withReversed(this == UPPER_SLIDE || this == RESCUE);
        return new WindowParams(w.frameColorRgb(), w.glassColorRgb(), w.glassAlpha(),
                defaults.frameThickness(), defaults.cornerRadius(), width, height, w.offsetU(), w.offsetV(), motion);
    }
}
