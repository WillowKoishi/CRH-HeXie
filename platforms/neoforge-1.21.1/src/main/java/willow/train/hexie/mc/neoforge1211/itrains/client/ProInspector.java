package willow.train.hexie.mc.neoforge1211.itrains.client;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.custom.sticker.StickerData.*;
import willow.train.hexie.custom.sticker.WindowMechanics;
import willow.train.hexie.mc.neoforge1211.base.client.AquaButton;
import willow.train.hexie.mc.neoforge1211.base.client.AquaHexColorBox;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.itrains.client.pane.ITrainsPaneContext.ColorSwatchSpot;
import static willow.train.hexie.mc.neoforge1211.itrains.client.ProLayout.*;
import static willow.train.hexie.mc.neoforge1211.itrains.client.ITrainsProPane.label;

/** Inspector uses a dock on wide screens and borrows the source list in a compact window. */
final class ProInspector {
    private static final int STEP = 19;
    private final ITrainsScreen screen;
    private final ITrainsProPane page;
    private final ProDraft d;
    private final int x, y, w, h;
    private record Field(String key, EditBox edit, DoubleSupplier current) {}
    private final List<Field> fields = new ArrayList<>();
    private int count, visible;
    private boolean syncing;
    private int left() { return screen.leftPos() + x; }
    private int top() { return screen.topPos() + y; }

    ProInspector(ITrainsScreen screen, ITrainsProPane page, ProDraft d, int x, int y, int w, int h) {
        this.screen = screen;
        this.page = page;
        this.d = d;
        this.x = x - screen.leftPos();
        this.y = y - screen.topPos();
        this.w = w;
        this.h = h;
        visible = Math.max(1, (h - STEP * 2) / STEP);
        int half = (w - 2) / 2;
        String tab = (d.fixed || d.windowBatch()) && window(d.selected) ? "joint.tab" : "array";
        toggle(x, y, half, "values", !d.pattern, () -> tab(false));
        toggle(x + half + 2, y, w - half - 2, tab, d.pattern, () -> tab(true));
        if (d.pattern) arrayFields();
        else properties();
        int lastY = top() + h - 18;
        toggle(x, lastY, 23, "up", false, () -> scroll(-1)).active = d.scroll > 0;
        toggle(x + w - 23, lastY, 23, "down", false, () -> scroll(1)).active = d.scroll + visible < count;
        toggle(x + 25, lastY, w - 50, "hide", false, () -> { d.inspect = false; screen.requestRebuild(); });
    }

    private void tab(boolean array) {
        d.pattern = array;
        d.scroll = 0;
        screen.requestRebuild();
    }

    private AquaButton toggle(int x, int y, int width, String key, boolean selected, Runnable action) {
        return screen.addWidget(AquaButton.toggle(x, y, width, 16, label(key), selected, b -> action.run())
                .withTooltip(Tooltip.create(label(key))));
    }

    boolean contains(double mx, double my) {
        return mx >= left() - 3 && mx < left() + w + 3 && my >= top() && my < top() + h;
    }

    void scroll(int by) {
        int next = Mth.clamp(d.scroll + by, 0, Math.max(0, count - visible));
        if (next == d.scroll) return;
        d.scroll = next;
        screen.requestRebuild();
    }

    private int row() {
        int index = count++ - d.scroll;
        return index < 0 || index >= visible ? -1 : top() + (1 + index) * STEP;
    }

    private AquaButton option(String key, boolean selected, Runnable change) {
        int y = row();
        return y < 0 ? null : toggle(left(), y, w, key, selected, () -> {
            change.run();
            d.clearInput();
            page.changed(true);
        });
    }

    /** Inspecting a saved group must not trigger a reflow or dirty the layout. */
    private void disclose(String key, boolean selected, Runnable change) {
        int y = row();
        if (y >= 0) toggle(left(), y, w, key, selected, () -> {
            change.run();
            screen.requestRebuild();
        });
    }

    private static String format(double value) {
        return BigDecimal.valueOf(Math.round(value * 10000) / 10000.0).stripTrailingZeros().toPlainString();
    }

    private void field(String key, DoubleSupplier read, double min, double max, DoubleConsumer change) {
        int y = row();
        if (y < 0) return;
        int width = Math.max(55, w / 2);
        EditBox box = screen.addBox(left() + w - width, y, width, 16,
                d.typed.getOrDefault(key, format(read.getAsDouble())), 12);
        fields.add(new Field(key, box, read));
        if (d.invalid.contains(key)) box.setTextColor(AquaTheme.AQUA_RED);
        box.setTooltip(Tooltip.create("hingeHeight".equals(key) ? label("hingeHint")
                : "joint.bend".equals(key) ? label("joint.bendHint")
                : "joint.clear".equals(key) ? label("joint.clearHint")
                : label(key).copy().append("  " + format(min) + " … " + format(max))));
        box.setFilter(s -> s.matches("-?[0-9]*([.,][0-9]*)?"));
        box.setResponder(text -> {
            if (syncing) return;
            d.typed.put(key, text);
            double v = willow.train.hexie.mc.neoforge1211.itrains.client.pane.ITrainsPaneContext
                    .parseDoubleSafe(text.replace(',', '.'), Double.NaN);
            boolean integer = key.equals("rows") || key.equals("cols") || key.equals("opposite");
            boolean valid = v >= min && v <= max && (!integer || v == Math.rint(v));
            if ("hingeHeight".equals(key)) {
                float net = WindowMechanics.netHeight(win());
                valid &= net > 0 && v >= net * .1 - .00005 && v <= net * .9 + .00005;
            }
            box.setTextColor(valid ? AquaTheme.TEXT_PRIMARY : AquaTheme.AQUA_RED);
            if (!valid) {
                d.invalid.add(key);
                return;
            }
            d.invalid.remove(key);
            change.accept(v);
            page.changed(false);
            refresh(box);
        });
    }

    void refresh(EditBox except) {
        syncing = true;
        try {
            for (Field f : fields) {
                if (f.current == null || f.edit == except || d.invalid.contains(f.key)) continue;
                String next = format(f.current.getAsDouble());
                if (!next.equals(f.edit.getValue())) {
                    d.typed.remove(f.key);
                    f.edit.setValue(next);
                    f.edit.setTextColor(AquaTheme.TEXT_PRIMARY);
                }
            }
        } finally { syncing = false; }
    }

    private void color(String key, IntSupplier read, IntConsumer write) {
        int y = row();
        if (y < 0) return;
        int width = Math.max(72, w / 2);
        int x = left() + w - width;
        var box = screen.addWidget(new AquaHexColorBox(screen.font(), x, y, width, 16, read.getAsInt(), rgb -> {
            write.accept(rgb);
            page.changed(false);
        }));
        screen.addWidget(box.pasteButton());
        fields.add(new Field(key, box, null));
        screen.addColorSwatch(new ColorSwatchSpot(x - 16, y, 14, 15, true, box::rgb, rgb -> {
            box.setRgb(rgb);
            write.accept(rgb);
            page.changed(false);
        }));
    }

    private void arrayFields() {
        Array a = d.array;
        if (window(d.selected) && (d.fixed || d.windowBatch())) {
            facilities(a);
            option("skip", a.skip, () -> a.skip = !a.skip);
            return;
        }
        if (seat(d.selected) && !furniture(d.selected)) {
            option("values", false, () -> {d.pattern = false; d.scroll = 0;});
            return;
        }
        field("rows", () -> a.rows(), 1, 256, v -> { a.count = (int)v; a.fill = false; });
        field("pitch", () -> a.fill ? a.pitch : Math.abs(a.step()), .0625, 128, v -> {
            a.pitch = v;
            if (Double.isFinite(a.length)) a.fill = true;
        });
        option("mirror", a.mirror, () -> a.mirror = !a.mirror);
        if (window(d.selected)) facilities(a);
        else if (furniture(d.selected)) option("joint.link", a.linked, () -> a.linked = !a.linked);
        option("end", d.endPick, () -> d.endPick = !d.endPick);
        option("reverse", a.reverse, () -> a.reverse = !a.reverse);
        if (Double.isFinite(a.length)) {
            option("fit", a.fill, () -> a.fill = !a.fill);
            option("freeLength", false, () -> { a.count = a.rows(); a.pitch = Math.abs(a.step());
                a.length = Double.NaN; a.fill = false; d.scroll = 0; });
        }
        option("skip", a.skip, () -> a.skip = !a.skip);
        if (seat(d.selected) && !rack(d.selected)) {
            field("cols", () -> a.columns, 1, 12, v -> a.columns = a.oppositeColumns = (int)v);
            field("opposite", () -> a.oppositeColumns, 1, 12, v -> a.oppositeColumns = (int)v);
            field("spacing", () -> a.spacing, .0625, 16, v -> a.spacing = v);
            option("alternate", a.alternate, () -> a.alternate = !a.alternate);
            option("align", a.alignWindows, () -> a.alignWindows = !a.alignWindows);
        }
        if (image(d.selected)) option("artMirror", a.flipMirror, () -> a.flipMirror = !a.flipMirror);
    }

    private void pair(String a, String b, boolean second, Runnable change) {
        choice(a, b, second, () -> {
            change.run();
            d.clearInput();
            page.changed(true);
        });
    }

    private void choice(String a, String b, boolean second, Runnable refresh) {
        int y = row();
        if (y < 0) return;
        int split = (w - 2) / 2;
        toggle(left(), y, split, a, !second, () -> { if (second) refresh.run(); });
        toggle(left() + split + 2, y, w - split - 2, b, second, () -> { if (!second) refresh.run(); });
    }

    private void facilities(Array a) {
        option("joint.seats", a.syncSeats, () -> a.syncSeats = !a.syncSeats);
        option("joint.racks", a.syncRacks, () -> a.syncRacks = !a.syncRacks);
        option("joint.link", a.linked, () -> a.linked = !a.linked);
        if (a.syncSeats) {
            pair("joint.hard", "joint.soft", a.soft, () -> a.soft = !a.soft);
            if (a.soft) {
                pair("joint.single", "joint.double", a.twoRows, () -> {
                    a.twoRows = !a.twoRows;
                    if (!a.twoRows && a.facing > 1) a.face(0);
                });
                option("joint.face" + a.facing, false, () -> a.face((a.facing + 1) % (a.twoRows ? 4 : 2)));
                if (a.twoRows) field("joint.gap", () -> a.seatGap, .75, 8, v -> a.seatGap = v);
            } else {
                pair("joint.center", "joint.pillar", a.pillar, () -> a.pillar = !a.pillar);
                if (a.pillar) option("joint.ends", a.ends, () -> a.ends = !a.ends);
            }
            disclose("joint.seatDetails", a.seatDetails, () -> a.seatDetails = !a.seatDetails);
            if (a.seatDetails) {
                field("joint.fromWall", () -> a.seatWall, 0, 2, v -> a.seatWall = v);
                field("joint.along", () -> a.seatShift, -8, 8, v -> a.seatShift = v);
                field("joint.lift", () -> a.seatHeight, -1, 2, v -> a.seatHeight = v);
            }
        }
        if (a.syncRacks) {
            boolean sides = a.mirror || d.fixed && d.pasted.stream().anyMatch(e -> {
                var first = d.selected.afterSticker();
                var p = first.anchorCell();
                return first.facing().dx() == 0 ? p.z() != e.cell().z() : p.x() != e.cell().x();
            });
            if (sides) {
                option("joint.split", a.opposite != null, () -> {
                    a.opposite = a.opposite == null ? a.primary.copy() : null;
                    a.editingOther = a.opposite != null;
                });
                if (a.opposite != null) choice("joint.thisSide", "joint.otherSide", a.editingOther, () -> {
                    a.editingOther = !a.editingOther;
                    d.clearInput();
                    screen.requestRebuild();
                });
            }
            var r = sides && a.editingOther && a.opposite != null ? a.opposite : a.primary;
            option("joint.range" + r.rackRange, false, () -> r.rackRange = (r.rackRange + 1) % 3);
            if (r.rackRange == 2) {
                field("joint.start", () -> r.rackStart, -128, 128, v -> r.rackStart = v);
                field("joint.end", () -> r.rackEnd, -128, 128, v -> r.rackEnd = v);
            }
            option("joint.autoHeight", r.autoHeight, () -> r.autoHeight = !r.autoHeight);
            if (r.autoHeight) field("joint.clear", () -> r.rackGap, 0, 2, v -> r.rackGap = v);
            else field("joint.height", () -> r.rackHeight, .5, 5, v -> r.rackHeight = v);
            profile(() -> r.profile, value -> r.profile = value, a);
            if (a.rackDetails) {
                option("joint.align" + r.rackAlign, false, () -> r.rackAlign = (r.rackAlign + 1) % 3);
                field("joint.rackWall", () -> r.rackWall, 0, 1, v -> r.rackWall = v);
                option("joint.snap", r.snapRacks, () -> r.snapRacks = !r.snapRacks);
            }
        }
    }

    private static String profileKey(RackProfile p) {
        if (RackProfile.STANDARD.equals(p)) return "joint.profile0";
        if (RackProfile.DUPLEX.equals(p)) return "joint.profile1";
        if (RackProfile.FLAT.equals(p)) return "joint.profile2";
        return "joint.profile3";
    }

    /** Each side's array and an individual rack share the same geometry controls. */
    private void profile(Supplier<RackProfile> read, Consumer<RackProfile> write, Array array) {
        var button = option(profileKey(read.get()), false, () -> {
            var p = read.get();
            write.accept(RackProfile.STANDARD.equals(p) ? RackProfile.DUPLEX
                    : RackProfile.DUPLEX.equals(p) ? RackProfile.FLAT : RackProfile.STANDARD);
        });
        if (array != null) {
            disclose("joint.rackDetails", array.rackDetails, () -> array.rackDetails = !array.rackDetails);
            if (!array.rackDetails) return;
        }
        Consumer<RackProfile> update = p -> {
            write.accept(p);
            if (button != null) {
                var current = label(profileKey(read.get()));
                button.setMessage(current);
                button.setTooltip(Tooltip.create(current));
            }
        };
        field("joint.depth", () -> read.get().depth(), .2, .8, v -> {
            var p = read.get();
            update.accept(new RackProfile((float)v, p.angle(), p.bend()));
        });
        field("joint.angle", () -> read.get().angle(), 0, 18, v -> {
            var p = read.get();
            update.accept(new RackProfile(p.depth(), (float)v, p.bend()));
        });
        field("joint.bend", () -> read.get().bend() * 100, 0, 100, v -> {
            var p = read.get();
            update.accept(new RackProfile(p.depth(), p.angle(), (float)(v / 100)));
        });
    }

    private WindowParams win() { return d.selected.afterSticker().window(); }
    private WindowMotion motion() { return win().motion(); }

    private void fixedCorners() {
        int y = row();
        if (y >= 0) screen.addWidget(AquaButton.silver(left(), y, w, 16,
                Component.translatable("gui.hexie.sticker.window.fixedCorners"), b -> {})).active = false;
    }

    private void windowFields() {
        var style = motion().style();
        int y = row();
        if (y >= 0) toggle(left(), y, w, ITrainsProPane.windowKey(motion()), true, page::changeWindow)
                .withTooltip(Tooltip.create(label("changeWindow")));
        y = row();
        if (y >= 0) toggle(left(), y, w, "window.presets", false, page::changePreset);
        if (style == Style.INWARD_TILT) {
            field("hinge", () -> motion().hinge() * 100, 10, 90,
                    v -> d.motion(m -> m.withHinge((float)(v / 100))));
            if (!d.windowBatch()) {
                field("hingeHeight", () -> motion().hinge() * WindowMechanics.netHeight(win()), 0, 16,
                        v -> d.motion(m -> m.withHinge((float)(v / WindowMechanics.netHeight(win())))));
            }
        }
        if (style != Style.SEALED) {
            field(style == Style.DOUBLE_LIFT ? "inner" : "opening", () -> motion().inner() * 100, 0, 100,
                    v -> d.motion(m -> m.withOpening(false, (float)(v / 100))));
        }
        if (style == Style.DOUBLE_LIFT) {
            field("outer", () -> motion().outer() * 100, 0, 100,
                    v -> d.motion(m -> m.withOpening(true, (float)(v / 100))));
        }
        if (style == Style.INWARD_TILT) {
            option("resetHinge", false, () -> d.motion(m -> m.withHinge(WindowMotion.DEFAULT_HINGE)));
        }
        option("flipWindow", motion().inwardPositive(), () -> d.motion(m -> m.withInwardPositive(!m.inwardPositive())));
    }
    private DecalParams decal() { return d.selected.afterSticker().decal(); }
    private double width() { return image(d.selected) ? decal().width() : win().width(); }
    private double height() { return image(d.selected) ? decal().height() : win().height(); }

    private void properties() {
        if (seat(d.selected)) {
            if (rack(d.selected)) profile(() -> d.selected.afterSeat().rackProfile(),
                    value -> d.seatConfig(d.selected.afterSeat().withRackProfile(value)), null);
            if (furniture(d.selected)) {
                field("angle", () -> d.selected.afterSeat().yaw(), -360, 360, v -> d.rotate((float)v));
                option("turn", false, () -> d.rotate(d.selected.afterSeat().yaw() + 90));
            }
            field("x", () -> d.selected.afterSeat().offsetX(), -2, 2, v -> {
                var c = d.selected.afterSeat(); d.seatConfig(c.withOffset((float)v, c.offsetY(), c.offsetZ()));
            });
            field("y", () -> d.selected.afterSeat().offsetY(), -2, 2, v -> {
                var c = d.selected.afterSeat(); d.seatConfig(c.withOffset(c.offsetX(), (float)v, c.offsetZ()));
            });
            field("z", () -> d.selected.afterSeat().offsetZ(), -2, 2, v -> {
                var c = d.selected.afterSeat(); d.seatConfig(c.withOffset(c.offsetX(), c.offsetY(), (float)v));
            });
            if (furniture(d.selected)) {
                field("pitchAngle", () -> d.selected.afterSeat().pitch(), -180, 180, v -> {
                    var c = d.selected.afterSeat(); d.seatConfig(c.withRotation(c.yaw(), (float)v, c.roll()));
                });
                field("roll", () -> d.selected.afterSeat().roll(), -180, 180, v -> {
                    var c = d.selected.afterSeat(); d.seatConfig(c.withRotation(c.yaw(), c.pitch(), (float)v));
                });
            }
            return;
        }
        boolean pic = image(d.selected);
        if (!pic) {
            windowFields();
            if (d.windowBatch()) {
                if (motion().style() == Style.DOUBLE_LIFT) fixedCorners();
                return;
            }
        }
        field("width", this::width, .0625, 16, v -> d.size((float)v,
                (float)(pic && d.lock ? v * height() / width() : height())));
        field("height", this::height, .0625, 16, v -> d.size(
                (float)(pic && d.lock ? v * width() / height() : width()), (float)v));
        if (pic) {
            field("angle", () -> decal().rotationDegrees(), -360, 360, v -> d.rotate((float)v));
            field("scale", () -> width() / d.baseWidth * 100, 1, 25600, v ->
                    d.size((float)(d.baseWidth * v / 100), (float)(d.baseHeight * v / 100)));
            option("lock", d.lock, () -> d.lock = !d.lock);
        }
        field("u", () -> pic ? decal().offsetU() : win().offsetU(), -16, 16, v ->
                d.offset((float)v, pic ? decal().offsetV() : win().offsetV()));
        field("v", () -> pic ? decal().offsetV() : win().offsetV(), -16, 16, v ->
                d.offset(pic ? decal().offsetU() : win().offsetU(), (float)v));
        if (pic) {
            option("turn", false, () -> d.rotate(decal().rotationDegrees() + 90));
            option("flipU", d.flipU, () -> d.flipU = !d.flipU);
            option("flipV", d.flipV, () -> d.flipV = !d.flipV);
            option("resetSize", false, () -> {d.rotate(0); d.size((float)d.baseWidth, (float)d.baseHeight);});
        } else {
            field("frameWidth", () -> win().frameThickness(), 0, 8, v -> d.windowStyle(win().frameColorRgb(),
                    win().glassColorRgb(), win().glassAlpha(), (float)v, win().cornerRadius()));
            if (motion().style() == Style.DOUBLE_LIFT) {
                fixedCorners();
            } else {
                field("radius", () -> win().cornerRadius(), 0, 8, v -> d.windowStyle(win().frameColorRgb(),
                        win().glassColorRgb(), win().glassAlpha(), win().frameThickness(), (float)v));
            }
            field("alpha", () -> win().glassAlpha() * 100, 0, 100, v -> d.windowStyle(win().frameColorRgb(),
                    win().glassColorRgb(), (float)v / 100, win().frameThickness(), win().cornerRadius()));
            color("frame", () -> win().frameColorRgb(), rgb -> d.windowStyle(rgb,
                    win().glassColorRgb(), win().glassAlpha(), win().frameThickness(), win().cornerRadius()));
            color("glass", () -> win().glassColorRgb(), rgb -> d.windowStyle(win().frameColorRgb(),
                    rgb, win().glassAlpha(), win().frameThickness(), win().cornerRadius()));
        }
    }

    void draw(GuiGraphics gui) {
        AquaTheme.drawGroupBox(gui, left() - 3, top() - 2, w + 6, h + 2);
        for (var field : fields) {
            var text = label(field.key).getString();
            int limit = field.edit.getX() - left() - (field.current == null ? 18 : 2);
            AquaTheme.drawText(gui, screen.font(), AquaTheme.trimText(screen.font(), text, limit),
                    left(), field.edit.getY() + 4, AquaTheme.TEXT_PRIMARY);
        }
    }
}
