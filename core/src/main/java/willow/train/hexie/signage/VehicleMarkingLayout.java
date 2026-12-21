package willow.train.hexie.signage;

import static willow.train.hexie.signage.SignageSurfaceEmitter.*;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.render.PartTriangleSource;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.render.VectorTextSurface.ImagePrimitive;
import willow.train.hexie.render.VectorTextSurface.TextAlign;
import willow.train.hexie.render.VectorTextSurface.TextRun;
import willow.train.hexie.signage.SignDataModels.VehicleMarkingData;
import willow.train.hexie.signage.SignMetricsProvider.InkMetrics;

/** Measure panel attachments in meters first. Convert their positions to pixels once the canvas fits all ink. */
final class VehicleMarkingLayout {
    private static final float EMU_GAP = 0.085f;
    private static final float EMU_DESC_WIDTH = 0.64f;
    private static final float EMU_NUMBER_HEIGHT = 0.132f;
    private static final float EMU_NUMBER_WIDTH = 0.88f;
    private static final double EMU_EDGE_INSET = 2.0 / 16.0;

    private final AABB bounds;
    private final int slots;
    private final PanelMarkingProfile profile;
    private final double depth;
    private final double harmonyOffsetY;
    private final List<Consumer<Canvas>> elements = new ArrayList<>(6);
    private double left, right, bottom, top;

    VehicleMarkingLayout(AABB bounds, int slots, PanelMarkingProfile profile, double depth, double harmonyOffsetY) {
        this.bounds = bounds;
        this.slots = slots;
        this.profile = profile;
        this.depth = depth;
        this.harmonyOffsetY = harmonyOffsetY;
        left = bounds.minX();
        right = bounds.maxX();
        bottom = bounds.minY();
        top = bounds.maxY();
    }

    static VehicleMarkingLayout forProfile(AABB bounds, int slots, PanelMarkingProfile profile) {
        PanelMarkingProfile p = profile == null ? PanelMarkingProfile.CRH2A : profile;
        return new VehicleMarkingLayout(bounds, slots, p, p.markingDepth(), p.harmonyOffsetY());
    }

    void add(VehicleMarkingData data) {
        if (data == null) return;
        for (int i = 0; i < Math.min(slots, VehicleMarkingData.MAX_SLOTS); i++) {
            emblem(i, data.harmony(i));
            label(i, data.panelText(i));
        }
        if (data.hasAnyMarkingText()) {
            marking(data.markingSlot(), data.markingStyle(), data.markingColorRgb(), data.descriptionLeft(),
                    data.emuFieldsArray(), data.series25FieldsArray());
        }
    }

    private void include(double minX, double maxX, double minY, double maxY) {
        left = Math.min(left, minX);
        right = Math.max(right, maxX);
        bottom = Math.min(bottom, minY);
        top = Math.max(top, maxY);
    }

    void emblem(int slot, int direction) {
        if (direction == 0) return;
        boolean reversed = direction == 2;
        var logo = HarmonyMarkingLayout.layout(bounds.minX() + slot, bounds.maxY() + harmonyOffsetY, reversed);
        include(logo.left() - 0.02, logo.left() + logo.width() + 0.02,
                logo.top() - logo.height() - 0.02, logo.top() + 0.02);
        elements.add(c -> c.images.add(new ImagePrimitive(reversed ? TEX_HARMONY_RIGHT : TEX_HARMONY_LEFT,
                c.x(logo.left()), c.y(logo.top()), (float) (logo.width() * c.sx),
                (float) (logo.height() * c.sy), 0xFFFFFFFF)));
    }

    void label(int slot, PanelTextData label) {
        if (label == null || label.isEmpty()) return;
        double center = bounds.minX() + slot + 0.5 + label.offsetXMeters();
        // PanelAttachmentPicker uses the same top edge.
        double y = (bounds.minY() + bounds.maxY()) * 0.5 + label.offsetYMeters();
        double height = Math.max(0.04, label.sizeMeters());
        double width = SignTypography.metrics().measureWidth(
                label.fontId(), label.text(), (float) height, 0.0f, label.extraTrackingEm()) + 0.25;
        include(center - width * 0.55, center + width * 0.55, y - height - 0.05, y + 0.05);
        elements.add(c -> {
            float h = Math.max(6.0f, label.sizeMeters() * c.sy);
            c.runs.add(TextRun.signScaled(label.text(), label.fontId(), c.x(center), c.y(y), h,
                    opaque(label.color()), TextAlign.CENTER, 0.0f, label.extraTrackingEm() * h, 1.0f, false));
        });
    }

    void marking(int slot, PanelMarkingStyle style, int rgb, boolean descriptionLeft, String[] emu, String[] series25) {
        double cellLeft = bounds.minX() + (slots > 1 ? slot : 0);
        include(bounds.minX() - 0.75, bounds.maxX() + 0.75, 0.05, 0.40);
        if (style == PanelMarkingStyle.SERIES_25 && series25 != null && series25.length >= 5) {
            if (addSeries25(series25, descriptionLeft, cellLeft, opaque(rgb))) return;
        }
        if (emu != null && emu.length >= 3) addEmu(emu, descriptionLeft, cellLeft, opaque(rgb));
    }

    private static int opaque(int rgb) {
        return 0xFF000000 | (rgb & 0xFFFFFF);
    }

    static CarriageMarkingLayout.Layout measureSeries25(String[] fields, boolean reversed) {
        float[] widths = new float[5];
        for (int i = 0; i < widths.length; i++) {
            widths[i] = SignTypography.metrics().measureWidth(series25Font(i), fields[i], 8.0f, 180.0f);
        }
        return CarriageMarkingLayout.arrange(widths, reversed);
    }

    private static String series25Font(int index) {
        return index == 0 ? FONT_VEHICLE_CHINESE : index == 1 ? FONT_VEHICLE_PINYIN : FONT_VEHICLE_CODE;
    }

    static TextRun series25Run(int index, CarriageMarkingLayout.Part part, String text, int argb,
                               float x, float y, float sx, float sy) {
        float unit = CarriageMarkingLayout.SERIES25_UNIT;
        float aspect = part.scaleY() > 1e-6f ? part.scaleX() / part.scaleY() : 1.0f;
        return TextRun.signScaled(text, series25Font(index), x, y,
                Math.max(6.0f, 8.0f * part.scaleY() * unit * sy), argb, TextAlign.LEFT,
                180.0f * part.scaleX() * unit * sx, 0.0f, aspect, false);
    }

    private boolean addSeries25(String[] fields, boolean reversed, double cellLeft, int argb) {
        var layout = measureSeries25(fields, reversed);
        if (layout.width() <= 0.0f) return false;
        float unit = CarriageMarkingLayout.SERIES25_UNIT;
        double origin = reversed
                ? cellLeft + 1.0 - CarriageMarkingLayout.SERIES25_INSET - layout.width() * unit
                : cellLeft + CarriageMarkingLayout.SERIES25_INSET;
        left = Math.min(left, origin - 0.04);
        right = Math.max(right, origin + layout.width() * unit + 0.04);
        elements.add(c -> {
            for (int i = 0; i < layout.parts().length; i++) {
                if (fields[i] == null || fields[i].isBlank()) continue;
                var part = layout.parts()[i];
                float x = c.x(origin + part.x() * unit);
                float y = c.y(CarriageMarkingLayout.SERIES25_TOP_Y - part.y() * unit);
                c.runs.add(series25Run(i, part, fields[i], argb, x, y, c.sx, c.sy));
            }
        });
        return true;
    }

    private record Line(String text, String font, float height, float limit, InkMetrics ink) {
        Line(String text, String font, float height, float limit) {
            this(text, font, height, limit, SignTypography.metrics().inkMetrics(font, text, height, limit));
        }

        void draw(Canvas c, double x, double bottom, TextAlign align, int argb) {
            if (text == null || text.isBlank()) return;
            float h = ink.height() > 0.0f ? ink.height() : height;
            c.runs.add(TextRun.signUniform(text, font, c.x(x), c.y(bottom + h), Math.max(4.0f, h * c.sy),
                    argb, align, limit * c.sx));
        }
    }

    private void addEmu(String[] fields, boolean descriptionLeft, double cellLeft, int argb) {
        var number = new Line(fields[0], FONT_HEAD_NUMBER, EMU_NUMBER_HEIGHT, EMU_NUMBER_WIDTH);
        var chinese = new Line(fields[1], FONT_MARKING_CHINESE, 0.092f, EMU_DESC_WIDTH);
        var english = new Line(fields[2], FONT_VEHICLE_PINYIN, 0.044f, EMU_DESC_WIDTH);
        double anchor = descriptionLeft ? cellLeft + EMU_EDGE_INSET : cellLeft + 1.0 - EMU_EDGE_INSET;
        float descWidth = Math.max(chinese.ink.width(), english.ink.width());
        float numberWidth = number.ink.width();
        double numberLeft = anchor + (descriptionLeft ? descWidth + EMU_GAP : -descWidth - EMU_GAP - numberWidth);
        double descLeft = descriptionLeft ? anchor : anchor - descWidth;
        double descCenter = anchor + (descriptionLeft ? descWidth * 0.5 : -descWidth * 0.5);
        left = Math.min(left, Math.min(numberLeft, descLeft) - 0.04);
        right = Math.max(right, Math.max(numberLeft + numberWidth, descLeft + descWidth) + 0.04);
        elements.add(c -> {
            number.draw(c, numberLeft, 0.15, TextAlign.LEFT, argb);
            chinese.draw(c, descCenter, 0.15 + 0.06, TextAlign.CENTER, argb);
            english.draw(c, descCenter, 0.15, TextAlign.CENTER, argb);
        });
    }

    private final class Canvas {
        final double width = Math.max(0.5, right - left);
        final double height = Math.max(0.5, top - bottom);
        final int density = width > 4.0 || height > 4.0 ? 192 : 256;
        final int pixelsX = pixels(width);
        final int pixelsY = pixels(height);
        final float sx = (float) (pixelsX / width);
        final float sy = (float) (pixelsY / height);
        final List<ImagePrimitive> images = new ArrayList<>();
        final List<TextRun> runs = new ArrayList<>();

        int pixels(double meters) {
            return Math.max(128, Math.min(2048, (int) Math.round(meters * density)));
        }

        float x(double meters) { return (float) ((meters - left) * sx); }
        float y(double meters) { return (float) ((top - meters) * sy); }
    }

    VectorTextSurface build(String id, long groupId, long revision, RenderPose root) {
        return build(id, groupId, revision, root, null, null, null);
    }

    VectorTextSurface build(String id, long groupId, long revision, RenderPose root,
                            PartTriangleSource triangles, String model, String material) {
        var c = new Canvas();
        for (var element : elements) element.accept(c);
        double x = (left + right) * 0.5;
        double y = (bottom + top) * 0.5;
        double z = depth + MARKING_PROUD_OFFSET;
        List<VectorTextSurface.DepthSample> samples = List.of();
        if (profile != null) {
            boolean mesh = triangles != null && triangles != PartTriangleSource.EMPTY && model != null && !model.isBlank();
            double reference = (mesh ? profile.sampleDepth(x, y, triangles, model, material)
                    : profile.markingDepth(y)) + MARKING_PROUD_OFFSET;
            if (mesh || !Double.isFinite(depth)) z = reference;
            else if (profile.isCurved()) z = reference + (depth - profile.markingDepth());

            if (mesh) {
                samples = profile.buildVerticalDepthProfile(bottom, top, MARKING_PROUD_OFFSET, reference,
                        triangles, model, material, x);
            } else if (profile.isCurved()) {
                samples = profile.buildVerticalDepthProfile(bottom, top, MARKING_PROUD_OFFSET, reference);
            }
        }
        RenderPose pose = root.compose(RenderPose.translated(x, y, z));
        return new VectorTextSurface(id, groupId, revision, pose, c.width, c.height,
                c.pixelsX, c.pixelsY, 0, false, List.of(), List.of(), c.runs, c.images, List.of(),
                false, false, samples, false);
    }
}
