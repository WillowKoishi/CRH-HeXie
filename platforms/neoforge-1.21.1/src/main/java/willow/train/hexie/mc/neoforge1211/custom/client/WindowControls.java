package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.EnumMap;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.UnaryOperator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerEditorController;
import willow.train.hexie.custom.sticker.StickerEditorController.WindowField;
import willow.train.hexie.custom.sticker.StickerEditorController.WindowNumberInput;
import willow.train.hexie.custom.sticker.WindowMechanics;
import willow.train.hexie.custom.sticker.WindowPreset;
import willow.train.hexie.mc.neoforge1211.base.client.AquaButton;
import willow.train.hexie.mc.neoforge1211.base.client.AquaEditBox;
import willow.train.hexie.mc.neoforge1211.base.client.AquaHexColorBox;
import willow.train.hexie.mc.neoforge1211.base.client.AquaIntSlider;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.custom.NeoForgeCustomRegistries;

/** One form for the tool defaults and the live free-camera editor. Only the latter has offsets. */
final class WindowControls {
    private final StickerEditorController ctrl = StickerClientController.controller();
    private final EnumMap<WindowField, EditBox> boxes = new EnumMap<>(WindowField.class);
    private final Font font;
    private final Consumer<AbstractWidget> add;
    private final boolean editing;
    private final Runnable preview;
    private final int column;
    private boolean syncing;
    private WindowNumberInput numbers;
    private AquaIntSlider hinge;

    static int height(Style type, boolean editing, boolean presets) {
        if (presets) return 19 * WindowPreset.values().length + 17;
        return (editing ? 114 : 95) + switch (type) {
            case SEALED -> 0;
            case HALF_LIFT -> 22;
            case INWARD_TILT, DOUBLE_LIFT -> 42;
        };
    }

    WindowControls(Font font, Consumer<AbstractWidget> add, int x, int y, int width,
                   boolean editing, boolean presets, Consumer<Boolean> rebuild, Runnable preview) {
        this.font = font;
        this.add = add;
        this.editing = editing;
        this.preview = preview;
        column = (width - 8) / 2;
        if (presets) {
            presets(x, y, width, rebuild);
            return;
        }
        numbers = new WindowNumberInput(params());
        var current = params().motion().style();
        var styles = Style.values();
        for (int i = 0; i < styles.length; i++) {
            Style type = styles[i];
            boolean reversed = type == current && params().motion().reversed();
            var name = reversed ? label(type == Style.HALF_LIFT ? "upper" : "rescue")
                    : label(type.name().toLowerCase(Locale.ROOT));
            var button = AquaButton.toggle(x + i * width / styles.length, y, width / styles.length - 2, 17,
                    name, current == type, b -> {
                        if (type == current && !reversed) return;
                        var w = params();
                        var next = editing ? w.withMotion(WindowMechanics.convert(w.motion(), type))
                                : WindowMechanics.forTool(w, type);
                        update(next.withMotion(next.motion().withReversed(false)));
                        rebuild.accept(false);
                    });
            addChoice(button, type, reversed ? label("restore") : null);
        }
        int right = x + column + 8;
        y += 21;
        field(WindowField.FRAME_COLOR, x, y);
        field(WindowField.GLASS_COLOR, right, y);
        field(WindowField.GLASS_ALPHA, x, y + 19);
        field(WindowField.FRAME_THICKNESS, right, y + 19);
        field(WindowField.WIDTH, x, y + 38);
        field(WindowField.HEIGHT, right, y + 38);
        if (current == Style.DOUBLE_LIFT) {
            // Keep the stored radius for a later switch back to a rounded window.
            var fixed = AquaButton.silver(x, y + 57, column, 17, label("fixedCorners"), b -> {});
            fixed.active = false;
            add.accept(fixed);
        } else {
            field(WindowField.CORNER_RADIUS, x, y + 57);
        }
        add.accept(AquaButton.silver(right, y + 57, column - 48, 17, label("presets"),
                b -> rebuild.accept(true)).withTooltip(Tooltip.create(label("presetHint"))));
        add.accept(AquaButton.toggle(right + column - 45, y + 57, 45, 17, label("flip"),
                params().motion().inwardPositive(), button -> {
                    change(m -> m.withInwardPositive(!m.inwardPositive()));
                    ((AquaButton)button).selected(params().motion().inwardPositive());
                }).withTooltip(Tooltip.create(Component.translatable("gui.hexie.itrains.pro.flipWindow"))));
        if (editing) {
            field(WindowField.OFFSET_U, x, y + 76);
            field(WindowField.OFFSET_V, right, y + 76);
        }
        y += editing ? 97 : 78;
        var motion = params().motion();
        if (current == Style.INWARD_TILT) {
            hinge = new AquaIntSlider(x, y, width - 49, 18, 10, 90, Math.round(motion.hinge() * 100),
                    value -> label("hinge", value, StickerEditorController.formatFloat(
                            WindowMechanics.netHeight(params()) * value / 100f)),
                    value -> change(m -> m.withHinge(value / 100f)));
            hinge.setTooltip(Tooltip.create(Component.translatable("gui.hexie.itrains.pro.hingeHint")));
            add.accept(hinge);
            add.accept(AquaButton.silver(x + width - 46, y, 46, 17, label("reset"), b -> {
                change(m -> m.withHinge(WindowMotion.DEFAULT_HINGE));
                hinge.setIntValue(Math.round(WindowMotion.DEFAULT_HINGE * 100));
            }));
            y += 20;
        }
        if (current == Style.SEALED) return;
        opening(x, y, width, false, switch (current) {
            case DOUBLE_LIFT -> value -> label("inner", value);
            case INWARD_TILT -> value -> label("angle", String.format(Locale.ROOT, "%.1f",
                    value * (motion.reversed() ? 1.4f : .3f)));
            default -> value -> label("opening", value);
        });
        if (current == Style.DOUBLE_LIFT) opening(x, y + 20, width, true, value -> label("outer", value));
    }

    private void presets(int x, int y, int width, Consumer<Boolean> rebuild) {
        for (var preset : WindowPreset.values()) {
            var text = Component.translatable(preset.key()).append("  ·  " + Math.round(1000 * preset.width())
                    + " × " + Math.round(1000 * preset.height()) + " mm");
            var button = AquaButton.silver(x, y, width, 17, text, b -> {
                update(preset.apply(params()));
                rebuild.accept(false);
            });
            addChoice(button, preset.style(), label("presetHint"));
            y += 19;
        }
        add.accept(AquaButton.silver(x, y, width, 17, Component.translatable("gui.back"),
                b -> rebuild.accept(false)));
    }

    private void addChoice(AquaButton button, Style type, Component hint) {
        var tool = NeoForgeCustomRegistries.windowItem(type);
        var player = Minecraft.getInstance().player;
        button.active = type == params().motion().style() || player != null && (player.getAbilities().instabuild
                || player.getOffhandItem().is(tool) || player.getInventory().items.stream().anyMatch(s -> s.is(tool)));
        if (!button.active) hint = label("missing", tool.getDescription());
        button.setTooltip(Tooltip.create(hint == null ? tool.getDescription() : hint));
        add.accept(button);
    }

    private static Component label(String key, Object... values) {
        return Component.translatable("gui.hexie.sticker.window." + key, values);
    }

    private void opening(int x, int y, int width, boolean outside, IntFunction<Component> format) {
        var m = params().motion();
        int value = Math.round(100 * (outside ? m.outer() : m.inner()));
        add.accept(new AquaIntSlider(x, y, width, 18, 0, 100, value, format,
                v -> change(old -> old.withOpening(outside, v / 100f))));
    }

    private WindowParams params() {
        var entry = editing ? ctrl.state().editingEntry() : null;
        return entry == null ? ctrl.state().windowParams() : entry.window();
    }

    private void change(UnaryOperator<WindowMotion> action) {
        var current = params();
        update(current.withMotion(action.apply(current.motion())));
    }

    private void update(WindowParams next) {
        if (next.equals(params())) return;
        if (editing && ctrl.state().editingEntry() != null) ctrl.updateEditingWindow(next);
        else ctrl.state().setWindowParams(next);
        if (hinge != null) hinge.setIntValue(hinge.intValue()); // recompute absolute height
        preview.run();
    }

    private void field(WindowField field, int x, int y) {
        var title = Component.translatable(editing ? field.editorLabelKey() : field.modeLabelKey());
        boolean clipped = !caption(field).equals(AquaTheme.trimText(font, caption(field), captionWidth(field)));
        int start = x + column - 78;
        if (field.isColor()) {
            int rgb = field == WindowField.FRAME_COLOR ? params().frameColorRgb() : params().glassColorRgb();
            var box = new AquaHexColorBox(font, start, y, 78, 17, rgb, value -> setRgb(field, value));
            boxes.put(field, box);
            if (clipped) box.setTooltip(Tooltip.create(title));
            add.accept(box);
            add.accept(box.pasteButton());
            return;
        }
        EditBox box = new AquaEditBox(font, start, y, 46, 17, title);
        box.setMaxLength(12);
        box.setFilter(text -> text.matches("-?[0-9]*([.,][0-9]*)?"));
        box.setValue(field.formatValue(params()));
        numberHint(box, title, clipped);
        box.setResponder(text -> {
            numberHint(box, title, clipped);
            if (syncing) return;
            var next = numbers.edit(params(), field, text);
            box.setTextColor(next.isPresent() ? AquaTheme.TEXT_PRIMARY : AquaTheme.AQUA_RED);
            next.ifPresent(this::update);
        });
        boxes.put(field, box);
        add.accept(box);
        for (int sign : new int[]{-1, 1}) {
            add.accept(AquaButton.silver(start + (sign < 0 ? 48 : 64), y, 14, 17,
                    Component.literal(sign < 0 ? "-" : "+"), b -> {
                        update(StickerEditorController.stepWindowParam(params(), field, sign));
                        sync();
                    }));
        }
    }

    private void numberHint(EditBox box, Component title, boolean clipped) {
        if (AquaTheme.textWidth(font, box.getValue()) > box.getInnerWidth()) {
            box.setTooltip(Tooltip.create(title.copy().append("  " + box.getValue())));
        } else {
            box.setTooltip(clipped ? Tooltip.create(title) : null);
        }
    }

    private String caption(WindowField field) {
        return field.isColor() ? label(field == WindowField.FRAME_COLOR ? "frame" : "glass").getString()
                : Component.translatable(field.editorLabelKey()).getString();
    }

    private int captionWidth(WindowField field) {
        return column - 81 - (field.isColor() ? 17 : 0);
    }

    private void setRgb(WindowField field, int rgb) {
        if (!syncing) update(StickerEditorController.parseWindowField(params(), field,
                StickerEditorController.formatColor(rgb)));
    }

    private static boolean swatch(EditBox box, double mx, double my) {
        return mx >= box.getX() - 17 && mx < box.getX() - 2 && my >= box.getY() && my < box.getY() + 17;
    }

    AquaHexColorBox swatchAt(double mx, double my) {
        for (var box : boxes.values()) {
            if (box instanceof AquaHexColorBox color && swatch(box, mx, my)) return color;
        }
        return null;
    }

    void color(AquaHexColorBox box, int rgb) {
        box.setRgb(rgb);
        setRgb(box == boxes.get(WindowField.FRAME_COLOR) ? WindowField.FRAME_COLOR : WindowField.GLASS_COLOR, rgb);
    }

    void sync() {
        syncing = true;
        try {
            var w = params();
            numbers = new WindowNumberInput(w);
            boxes.forEach((field, box) -> {
                box.setValue(field.formatValue(w));
                box.setTextColor(AquaTheme.TEXT_PRIMARY);
            });
        } finally {
            syncing = false;
        }
    }

    void draw(GuiGraphics gui, int mx, int my) {
        boxes.forEach((field, box) -> {
            if (box instanceof AquaHexColorBox color) {
                AquaTheme.drawClickableSwatch(gui, box.getX() - 17, box.getY() + 1, 15, 15,
                        color.rgb(), swatch(box, mx, my));
            }
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, caption(field), captionWidth(field)),
                    box.getX() - column + 78, box.getY() + 4, AquaTheme.TEXT_PRIMARY);
        });
    }
}
