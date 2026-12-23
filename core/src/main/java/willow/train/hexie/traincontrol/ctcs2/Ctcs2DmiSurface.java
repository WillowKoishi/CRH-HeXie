package willow.train.hexie.traincontrol.ctcs2;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.Objects;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.render.VectorTextSurface.ImagePrimitive;
import willow.train.hexie.render.VectorTextSurface.LinePrimitive;
import willow.train.hexie.render.VectorTextSurface.QuadPrimitive;
import willow.train.hexie.render.VectorTextSurface.RectPrimitive;
import willow.train.hexie.render.VectorTextSurface.TextAlign;
import willow.train.hexie.render.VectorTextSurface.TextRun;
import willow.train.hexie.render.Viewport3DRequest;
import willow.train.hexie.traincontrol.cab.CabDisplayState;
import willow.train.hexie.traincontrol.cab.CtcsProfile;
import willow.train.hexie.traincontrol.cab.DmiGuidance;
import willow.train.hexie.traincontrol.cab.DmiSpeedReadings;
import willow.train.hexie.traincontrol.cab.DmiState;
import willow.train.hexie.traincontrol.cab.TrainControl;

/**
 * Pure-Java Channel B / Channel D emitter for the 800x600 CTCS2-200H Driver Machine Interface (DMI).
 *
 * <p>Faithfully reproduces every coordinate, color, speedometer arc, logarithmic distance bar,
 * Simpson safety-envelope curve, signal aspect disc, and soft-key cell from the 200H manual
 * figures 2-3 through 2-8 and original {@code Ctcs2DmiLayout} + {@code Ctcs2Speedometer},
 * emitting strictly pure-Java {@link VectorTextSurface} / {@link Viewport3DRequest} contracts
 * with ZERO {@code VertexConsumer} or {@code MultiBufferSource}.
 */
public final class Ctcs2DmiSurface {
    public static final int WIDTH_PX = Ctcs2Panel.SCREEN_WIDTH_PX;
    public static final int HEIGHT_PX = Ctcs2Panel.SCREEN_HEIGHT_PX;
    public static final double PHYSICAL_WIDTH_M = 0.211328;
    public static final double PHYSICAL_HEIGHT_M = 0.158496;
    public static final int RANGE_8KM = 8000;
    public static final int RANGE_16KM = 16000;

    static final int BLACK  = 0xFF000000;
    static final int WHITE  = 0xFFDDDDDD;
    static final int GREY   = 0xFFBFBFBF;
    private static final int SIGNAL_GREY = 0xFFB3B3B3;
    static final int DARK   = 0xFF404040;
    static final int BORDER = 0xFF181818;
    static final int YELLOW = 0xFFFFFF00;
    static final int ORANGE = 0xFFFF8000;
    static final int RED    = 0xFFFF0000;
    static final int GREEN  = 0xFF00FF00;
    static final int BLUE   = 0xFF000080;
    static final int PLOT   = 0xFF000020;

    private static final String ICON_PREFIX = "hexie:textures/component/dmi/display/";
    private static final String FONT_ID = "hexie:dmi";
    private static final float BASE_FONT_PX = 8.0f;
    private static final float DIAL_X = 240f, DIAL_Y = 184f, DIAL_RADIUS = 155f;

    // Only immutable primitives are shared. Their insertion order within each channel controls overlap.
    private static final Layer STATUS = layer(Ctcs2DmiSurface::statusFrame);
    private static final Layer SOFT_KEYS = layer(Ctcs2DmiSurface::softKeys);
    private static final Map<CtcsProfile.Code, Layer> SIGNALS = signalLayers();
    private static final Map<Integer, Layer> HUBS = Map.of(
            GREY, hub(GREY), YELLOW, hub(YELLOW), ORANGE, hub(ORANGE), RED, hub(RED));

    private record Layer(List<RectPrimitive> rects, List<LinePrimitive> lines, List<TextRun> runs,
                         List<ImagePrimitive> images, List<QuadPrimitive> quads) {}

    private enum SpeedScale {
        STANDARD(400, TrainControl.LINE_SPEED_LIMIT_KMH, 50),
        EXTENDED(TrainControl.MAX_LINE_SPEED_KMH, TrainControl.MAX_LINE_SPEED_KMH, 100);

        final double dialMax, plotMax;
        final Layer dial, grid8, grid16;

        SpeedScale(double dialMax, double plotMax, int gridStep) {
            this.dialMax = dialMax;
            this.plotMax = plotMax;
            dial = layer(d -> dialTicks(d, this));
            grid8 = layer(d -> planningGrid(d, RANGE_8KM, this, gridStep));
            grid16 = layer(d -> planningGrid(d, RANGE_16KM, this, gridStep));
        }

        double angle(double speed) {
            double v = MathClamp.clamp(speed, 0.0, dialMax);
            // The first half of the dial always spans 0–150 km/h.
            return Math.toRadians(v <= 150 ? 135 + v * .9 : 270 + (v - 150) * (135 / (dialMax - 150)));
        }

        float y(double speed) {
            return 246f - (float) MathClamp.clamp(speed / plotMax, 0.0, 1.0) * 145f;
        }
    }

    private static Layer layer(Consumer<Builder> render) {
        Builder b = new Builder();
        render.accept(b);
        return new Layer(List.copyOf(b.rects), List.copyOf(b.lines), List.copyOf(b.runs),
                List.copyOf(b.images), List.copyOf(b.quads));
    }

    private static Map<CtcsProfile.Code, Layer> signalLayers() {
        var layers = new EnumMap<CtcsProfile.Code, Layer>(CtcsProfile.Code.class);
        for (var code : CtcsProfile.Code.values()) layers.put(code, layer(d -> renderSignal(d, code)));
        return layers;
    }

    private static Layer hub(int color) {
        return layer(d -> circle(d, DIAL_X, DIAL_Y, 30f, color));
    }

    private Ctcs2DmiSurface() {}

    /**
     * Builds the 800x600 CTCS2-200H LCD surface for 3D cab mounting or HUD viewport projection.
     * Emits {@code dynamicSurface = true} so {@code VectorSurfaceManager} updates the GPU texture
     * in-place via {@code glTexSubImage2D} without triggering 20 Hz section-cache rebuilds.
     */
    public static VectorTextSurface buildSurface(String surfaceId, long ownerGroupId, long revision,
                                                 RenderPose localPose, CabDisplayState state, int rangeM) {
        return buildSurface(surfaceId, ownerGroupId, revision, localPose, state, rangeM, 0L);
    }

    public static VectorTextSurface buildSurface(String surfaceId, long ownerGroupId, long revision,
                                                 RenderPose localPose, CabDisplayState state, int rangeM,
                                                 long gameTick) {
        Objects.requireNonNull(surfaceId, "surfaceId");
        Objects.requireNonNull(localPose, "localPose");
        Objects.requireNonNull(state, "state");
        int range = (rangeM == RANGE_8KM) ? RANGE_8KM : RANGE_16KM;

        Builder b = new Builder();
        renderLayout(state, range, b, gameTick);
        return new VectorTextSurface(
                surfaceId, ownerGroupId, Math.max(1L, revision), localPose,
                PHYSICAL_WIDTH_M, PHYSICAL_HEIGHT_M,
                WIDTH_PX, HEIGHT_PX,
                BLACK, true,
                b.rects, b.lines, b.runs, b.images, b.quads,
                false, false, List.of(), true);
    }

    /** Wraps the 800x600 DMI LCD inside a Channel D {@link Viewport3DRequest} for 2D HUD / screen rendering. */
    public static Viewport3DRequest buildHudViewport(String requestId, CabDisplayState state,
                                                     int rangeM, long revision,
                                                     int viewportWidthPx, int viewportHeightPx) {
        return buildHudViewport(requestId, state, rangeM, revision, viewportWidthPx, viewportHeightPx, 0L);
    }

    public static Viewport3DRequest buildHudViewport(String requestId, CabDisplayState state,
                                                     int rangeM, long revision,
                                                     int viewportWidthPx, int viewportHeightPx, long gameTick) {
        VectorTextSurface surf = buildSurface(
                "dmi_hud_" + requestId, 0L, revision, RenderPose.IDENTITY, state, rangeM, gameTick);
        // Fit PHYSICAL_HEIGHT_M = 0.158496m cleanly into FOV 40 deg: dist = (H/2) / tan(20 deg)
        double dist = (PHYSICAL_HEIGHT_M * 0.5) / Math.tan(Math.toRadians(20.0));
        return new Viewport3DRequest(
                requestId,
                Viewport3DRequest.Target.GUI_VIEWPORT,
                Math.max(64, viewportWidthPx),
                Math.max(48, viewportHeightPx),
                dist, 0.0, 0.0, 40.0,
                new Vec(0.0, 0.0, 0.0),
                Viewport3DRequest.LightingPreset.FLAT_UI,
                List.of(), List.of(), List.of(), List.of(surf));
    }

    private static void renderLayout(CabDisplayState state, int range, Builder d, long gameTick) {
        DmiState data = state.dmi();
        DmiGuidance.Resolved resolved = DmiGuidance.resolve(state);
        DmiSpeedReadings speeds = data.speedReadings() == null
                ? DmiSpeedReadings.fromGuidance(resolved) : data.speedReadings();
        int pointer = pointerColor(speeds, state.speedKmh());
        SpeedScale scale = data.lineLimitKmh() > TrainControl.LINE_SPEED_LIMIT_KMH
                ? SpeedScale.EXTENDED : SpeedScale.STANDARD;

        // Tables 2-2 and 2-3 reserve the warning square and target distance for full supervision.
        if (speeds.fullMonitoring()) renderBraking(d, resolved, pointer);
        renderSpeedometer(d, state.speedKmh(), speeds, pointer, scale);
        renderStatus(d, state, resolved.target());
        var code = data.ctcs().code();
        if (signalLit(code, gameTick)) d.add(SIGNALS.get(code));
        renderPlanning(d, resolved, range, scale);
        renderTrainInfo(d, data, resolved.target(), range);
        d.add(SOFT_KEYS);
    }

    private static boolean isStation(DmiState.Target target) {
        return target != null && target.kind() == DmiState.TargetKind.STATION;
    }

    /** Area A, countdown square and logarithmic distance bar. */
    private static void renderBraking(Builder d, DmiGuidance.Resolved resolved, int pointer) {
        if (!resolved.hasTargetCurve()) return;
        var guide = resolved.guidance();
        boolean tsm = resolved.targetMonitoring();
        if (tsm || guide.secondsToBrake() <= 8.0) {
            float size = guide.secondsToBrake() >= 8.0 ? 4f
                    : guide.secondsToBrake() > 4.0 ? 20f
                    : guide.secondsToBrake() > 0.0 ? 30f : 40f;
            d.rect(32f - size * 0.5f, 30f - size * 0.5f, size, size, pointer);
        }
        if (!tsm) return;
        var target = resolved.target();
        long distance = Math.round(target.distanceM() >= 1000.0
                ? Math.ceil(target.distanceM() / 10.0) * 10.0
                : Math.ceil(target.distanceM()));
        d.center(Long.toString(distance), 32f, 77f, 1.8f, WHITE);
        for (int m = 0; m <= 1000; m += (m < 100 ? 10 : 100)) {
            float y = 321f - distanceBar(m) * 220f;
            d.line(m % 100 == 0 ? 9f : 20f, y, 37f, y, 2f, WHITE);
        }
        float h = distanceBar(target.distanceM()) * 220f;
        d.rect(45f, 321f - h, 12f, h, WHITE);
    }

    private static void statusFrame(Builder d) {
        for (int x = 176; x <= 264; x += 44) outline(d, x, 324f, 44f, 44f, BORDER);
        d.line(0f, 368f, 416f, 368f, 1f, BORDER);
        d.line(0f, 430f, 720f, 430f, 1f, BORDER);
        d.line(0f, 399f, 64f, 399f, 1f, BORDER);
        for (int x : new int[]{64, 104, 144, 184, 296, 336, 376, 416}) {
            d.line(x, 368f, x, 430f, 1f, BORDER);
        }
    }

    private static void renderStatus(Builder d, CabDisplayState state, DmiState.Target target) {
        d.add(STATUS);
        DmiState data = state.dmi();
        String source = switch (state.selectedSignalSource()) {
            case "create" -> "CREATE";
            case "kuayue" -> "KUAYUE";
            case "mtr" -> "MTR4";
            default -> "";
        };
        if (!source.isEmpty()) {
            d.runs.add(TextRun.signUniform(source, FONT_ID, 32f, 378f, 11f, WHITE, TextAlign.CENTER, 56f));
        }
        if (data.mode() == DmiState.Mode.SHUNTING) d.center("调车", 394f, 336f, 2.0f, WHITE);
        if (isStation(target)) d.icon("station", 181f, 329f, 34f, 34f);
        if (data.brake() >= 1.0) {
            d.icon("brake_emergency", 5f, 401f, 54f, 27f);
        } else if (data.brake() > 0.0) {
            d.icon(serviceBrakeIcon(data.brake()), 5f, 401f, 54f, 27f);
        }
    }

    private static void renderPlanning(Builder d, DmiGuidance.Resolved resolved, int range, SpeedScale scale) {
        d.quadRect(416f, 64f, 304f, 182f, PLOT);
        if (resolved.guidance().available()) plotCurve(d, resolved, range, scale);
        d.add(range == RANGE_8KM ? scale.grid8 : scale.grid16);
        var target = resolved.target();
        if (target != null && target.distanceM() <= range) {
            float x = Math.min(696f, distanceX(target.distanceM(), range));
            d.icon(target.speedKmh() == 0.0 ? "decrease_zero" : "decrease", x, 248f, 20f, 20f);
            if (isStation(target)) {
                d.icon("station_small", x, 312f, 20f, 20f);
            }
        }
    }

    private static void plotCurve(Builder d, DmiGuidance.Resolved resolved, int range, SpeedScale scale) {
        List<DmiGuidance.CurvePoint> points = resolved.plotPoints(range);
        float px = distanceX(0.0, range);
        float py = scale.y(resolved.guidance().speedKmh());
        for (int i = 1; i < points.size(); i++) {
            DmiGuidance.CurvePoint pt = points.get(i);
            float x = distanceX(pt.distanceM(), range);
            float y = scale.y(pt.speedKmh());
            d.quad(px, py, x, y, x, 246f, px, 246f, BLUE);
            px = x;
            py = y;
        }

        // The yellow descent marker is meaningful only for a single braking constraint.
        var data = resolved.data();
        int count = data.ctcs().targets().size();
        if (count > 1 || (count == 1 && isStation(data.target()))) return;
        double start = resolved.descentStartDistance();
        if (resolved.hasTargetCurve() && start <= range) {
            float sx = distanceX(start, range);
            d.line(sx, 58f, sx, 246f, 2f, YELLOW);
        }
    }

    private static void planningGrid(Builder d, int range, SpeedScale scale, int gridStep) {
        for (int v = 0; v <= scale.plotMax; v += gridStep) {
            float y = scale.y(v);
            d.line(416f, y, 720f, y, 1f, DARK);
            d.text(Integer.toString(v), 418f, y - 12f, 1.2f, WHITE);
        }
        for (int m : new int[]{0, 1000, 2000, 4000, 8000, 16000}) {
            if (m <= range) {
                float x = distanceX(m, range);
                d.line(x, 64f, x, 348f, 1f, DARK);
                d.center(m == 0 ? "0" : (m / 1000) + "k", x, 350f, 1.3f, WHITE);
            }
        }
        for (int y : new int[]{246, 270, 286, 310, 334, 368}) {
            d.line(416f, y, 720f, y, 1f, BORDER);
        }
    }

    private static void renderTrainInfo(Builder d, DmiState data, DmiState.Target target, int range) {
        String stationLabel = isStation(target) ? target.name() : data.stationName();
        d.fitted(stationLabel, 425f, 387f, 282f, 2.2f, WHITE);
        for (int y : new int[]{460, 490, 520, 550, 580}) {
            d.line(64f, y, 358f, y, 1f, BORDER);
        }
        d.line(64f, 430f, 64f, 600f, 1f, BORDER);
        d.line(358f, 430f, 358f, 600f, 1f, BORDER);
        d.line(416f, 430f, 416f, 600f, 1f, BORDER);
        d.line(416f, 490f, 720f, 490f, 1f, BORDER);
        d.line(496f, 490f, 496f, 600f, 1f, BORDER);
        d.line(640f, 490f, 640f, 600f, 1f, BORDER);
        d.line(496f, 540f, 640f, 540f, 1f, BORDER);
        d.line(568f, 540f, 568f, 600f, 1f, BORDER);

        String mode = switch (data.mode()) {
            case MANUAL, SHUNTING -> "人控";
            case AUTOMATIC -> "机控";
            default -> "";
        };
        d.center(mode, 32f, 527f, 2.0f, WHITE);
        d.fitted(data.kilometerMarker(), 70f, 580f, 280f, 2.1f, WHITE);
        d.center("车次号", 456f, 519f, 1.4f, WHITE);
        d.fitted(data.trainNumber(), 424f, 546f, 66f, 1.5f, WHITE);
        d.center("时间日期", 680f, 509f, 1.2f, WHITE);
        d.fitted(data.time(), 646f, 536f, 68f, 1.2f, WHITE);

        arrow(d, 385f, 466f, false, DARK);
        arrow(d, 385f, 552f, true, WHITE);
        d.icon(range == RANGE_16KM ? "zoom_in" : "zoom_in_disabled", 502f, 548f, 58f, 36f);
        d.icon(range == RANGE_8KM ? "zoom_out" : "zoom_out_disabled", 574f, 548f, 58f, 36f);
    }

    private static void softKeys(Builder d) {
        List<String> keys = Ctcs2Panel.SOFT_KEY_LABELS;
        for (int i = 0; i < keys.size(); i++) {
            outline(d, 720f, i * 75f, 80f, 75f, BORDER);
            d.center(keys.get(i), 760f, i * 75f + 27f, 2.3f, WHITE);
        }
    }

    private static void dialTicks(Builder d, SpeedScale scale) {
        float cx = DIAL_X, cy = DIAL_Y, r = DIAL_RADIUS;
        for (int v = 0; v <= scale.dialMax; v += 10) {
            double a = scale.angle(v);
            radialQuad(d, cx, cy, r - (v % 50 == 0 ? 22f : 13f), r - 3f, a, v % 50 == 0 ? 2f : 1f, WHITE);
            if (v % 50 == 0) {
                d.center(Integer.toString(v),
                        cx + (float) Math.cos(a) * (r - 43f),
                        cy + (float) Math.sin(a) * (r - 43f) - 7f, 1.8f, WHITE);
            }
        }
    }

    private static void renderSpeedometer(Builder d, double speed, DmiSpeedReadings data, int pointer, SpeedScale scale) {
        float cx = DIAL_X, cy = DIAL_Y, r = DIAL_RADIUS, outer = 164f, band = 9f;
        d.add(scale.dial);
        DmiSpeedReadings.Status status = data.status(speed);
        if (data.hasPermittedSpeed()) {
            double permitted = data.permittedKmh();
            double intervention = data.displayedInterventionKmh(speed);
            if (data.fullMonitoring()) {
                double target = data.targetKmh() < 0 ? 0.0 : Math.min(data.targetKmh(), permitted);
                ring(d, cx, cy, outer, band, scale.angle(0), scale.angle(target), DARK);
                int permittedColor = (data.monitor() == DmiSpeedReadings.Monitor.TSM
                        || status != DmiSpeedReadings.Status.NORMAL) ? YELLOW : GREY;
                ring(d, cx, cy, outer, band, scale.angle(target), scale.angle(permitted), permittedColor);
                ring(d, cx, cy, outer, band * 2f, scale.angle(permitted) - Math.toRadians(3.0),
                        scale.angle(permitted), permittedColor);
                if (intervention >= 0) {
                    ring(d, cx, cy, outer, band * 2f, scale.angle(permitted), scale.angle(intervention),
                            status == DmiSpeedReadings.Status.INTERVENTION ? RED : ORANGE);
                }
            } else {
                radialQuad(d, cx, cy, r - 10f, r + 6f, scale.angle(permitted), 7f, GREY);
                if (intervention >= 0) {
                    radialQuad(d, cx, cy, r - 10f, r + 6f, scale.angle(intervention), 7f,
                            status == DmiSpeedReadings.Status.INTERVENTION ? RED : ORANGE);
                }
            }
        }

        double a = scale.angle(speed);
        float dx = (float) Math.cos(a), dy = (float) Math.sin(a);
        float shoulder = r - 42f, tip = r - 12f;
        d.quad(cx - dy * 7f, cy + dx * 7f,
                cx + dx * shoulder - dy * 4f, cy + dy * shoulder + dx * 4f,
                cx + dx * shoulder + dy * 4f, cy + dy * shoulder - dx * 4f,
                cx + dy * 7f, cy - dx * 7f, pointer);
        d.quad(cx + dx * shoulder - dy * 4f, cy + dy * shoulder + dx * 4f,
                cx + dx * tip, cy + dy * tip,
                cx + dx * shoulder + dy * 4f, cy + dy * shoulder - dx * 4f,
                cx + dx * shoulder, cy + dy * shoulder, pointer);
        d.add(HUBS.get(pointer));
        d.center(Integer.toString((int) Math.round(speed)), cx, cy - 10f, 2.5f,
                pointer == RED ? WHITE : BLACK);
    }

    /** D6 flashes at 1 Hz on the client. Blanking a lamp never changes the received code. */
    public static boolean signalLit(CtcsProfile.Code code, long gameTick) {
        return switch (code) {
            case UNKNOWN -> false;
            case U2S, UUS, HB -> Math.floorMod(gameTick, 20) < 10;
            default -> true;
        };
    }

    /** CTCS2-200H table 2-11, supplemented by LKC·X-2000S table 7.4 for L6 and no code. */
    private static void renderSignal(Builder d, CtcsProfile.Code code) {
        switch (code) {
            case UNKNOWN -> { }
            case L6, L5, L4, L3, L2 -> signalDisc(d, GREEN, 0, code.name().substring(1));
            case L -> signalDisc(d, GREEN, 0, "");
            case LU -> signalDisc(d, GREEN, YELLOW, "");
            case LU2, U -> signalDisc(d, YELLOW, 0, "");
            case U2, U2S -> signalDisc(d, YELLOW, 0, "2");
            case UU, UUS -> signalDisc(d, YELLOW, YELLOW, "");
            case HB, HU -> signalDisc(d, YELLOW, RED, "");
            case H -> signalDisc(d, RED, 0, "");
            case HZ_25_7, HZ_27_9, NO_CODE -> signalDisc(d, SIGNAL_GREY, 0, "");
        }
    }

    private static void signalDisc(Builder d, int upper, int lower, String digit) {
        // Pixel-aligned horizontal strips avoid antialiasing seams between radial triangles.
        // A second yellow half still requires the black divider distinguishing UU from U.
        final int x = 448, y = 32, r = 23;
        float a = 0;
        for (int dy = -r; dy < r; dy++) {
            float b = (float) Math.sqrt(r * r - (dy + 1) * (dy + 1));
            d.quad(x - a, y + dy, x + a, y + dy, x + b, y + dy + 1, x - b, y + dy + 1,
                    dy >= 0 && lower != 0 ? lower : upper);
            a = b;
        }
        if (lower != 0) d.line(x - r, y, x + r, y, 1.5f, BLACK);
        if (!digit.isEmpty()) {
            d.runs.add(TextRun.signUniform(digit, FONT_ID, x, y - 7f, 14f, BLACK, TextAlign.CENTER, 18f));
        }
    }

    public static int pointerColor(DmiSpeedReadings data, double speed) {
        return switch (data.status(speed)) {
            case INTERVENTION -> RED;
            case OVERSPEED -> ORANGE;
            case NORMAL -> data.hasPermittedSpeed() && data.monitor() == DmiSpeedReadings.Monitor.TSM ? YELLOW : GREY;
        };
    }

    private static String serviceBrakeIcon(double brake) {
        return brake <= 0.3 ? "brake_weak" : (brake <= 0.6 ? "brake_medium" : "brake_service");
    }

    private static float distanceX(double m, int range) {
        double v = MathClamp.clamp(m, 0.0, (double) range);
        return 464f + (float) (v <= 1000.0
                ? v / 1000.0 * 84.0
                : 84.0 + Math.log(v / 1000.0) / Math.log(range / 1000.0) * 168.0);
    }

    private static float distanceBar(double m) {
        double v = MathClamp.clamp(m, 0.0, 1000.0);
        return (float) (v <= 100.0 ? v / 300.0 : (1.0 / 3.0) + Math.log10(v / 100.0) * 2.0 / 3.0);
    }

    private static void radialQuad(Builder d, float x, float y, float from, float to, double a, float width, int color) {
        float dx = (float) Math.cos(a), dy = (float) Math.sin(a);
        float x0 = x + dx * from, y0 = y + dy * from;
        float x1 = x + dx * to, y1 = y + dy * to;
        float nx = -dy * (width * 0.5f), ny = dx * (width * 0.5f);
        d.quad(x0 + nx, y0 + ny, x1 + nx, y1 + ny, x1 - nx, y1 - ny, x0 - nx, y0 - ny, color);
    }

    private static void ring(Builder d, float x, float y, float outer, float width, double from, double to, int color) {
        if (to <= from) return;
        float inner = outer - width;
        int n = Math.max(1, (int) Math.ceil((to - from) * outer / 3.0));
        for (int i = 0; i < n; i++) {
            double a = from + (to - from) * i / n;
            double b = from + (to - from) * (i + 1) / n;
            float ax = (float) Math.cos(a), ay = (float) Math.sin(a);
            float bx = (float) Math.cos(b), by = (float) Math.sin(b);
            d.quad(x + ax * outer, y + ay * outer, x + bx * outer, y + by * outer,
                    x + bx * inner, y + by * inner, x + ax * inner, y + ay * inner, color);
        }
    }

    private static void circle(Builder d, float x, float y, float r, int color) {
        for (int i = 0; i < 64; i++) {
            double a = i * Math.PI / 32.0, b = (i + 1) * Math.PI / 32.0;
            d.quad(x, y,
                    x + (float) Math.cos(a) * r, y + (float) Math.sin(a) * r,
                    x + (float) Math.cos(b) * r, y + (float) Math.sin(b) * r,
                    x, y, color);
        }
    }

    private static void arrow(Builder d, float x, float y, boolean down, int color) {
        float sign = down ? 1f : -1f;
        d.quadRect(x - 6f, down ? y - 30f : y, 12f, 30f, color);
        d.quad(x - 16f, y, x + 16f, y, x, y + sign * 15f, x, y + sign * 15f, color);
    }

    private static void outline(Builder d, float x, float y, float w, float h, int color) {
        d.line(x, y, x + w, y, 1f, color);
        d.line(x, y, x, y + h, 1f, color);
        d.line(x + w, y, x + w, y + h, 1f, color);
        d.line(x, y + h, x + w, y + h, 1f, color);
    }

    private static final class Builder {
        final List<RectPrimitive> rects = new ArrayList<>(2);
        final List<LinePrimitive> lines = new ArrayList<>(112);
        final List<TextRun> runs = new ArrayList<>(48);
        final List<ImagePrimitive> images = new ArrayList<>(6);
        final List<QuadPrimitive> quads = new ArrayList<>(512);

        void add(Layer layer) {
            rects.addAll(layer.rects);
            lines.addAll(layer.lines);
            runs.addAll(layer.runs);
            images.addAll(layer.images);
            quads.addAll(layer.quads);
        }

        void rect(float x, float y, float w, float h, int color) {
            if (w <= 0f || h <= 0f) return;
            rects.add(new RectPrimitive(x, y, w, h, color, 0, 0f));
        }

        void quadRect(float x, float y, float w, float h, int color) {
            if (w <= 0f || h <= 0f) return;
            quad(x, y, x + w, y, x + w, y + h, x, y + h, color);
        }

        void quad(float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, int color) {
            quads.add(new QuadPrimitive(x1, y1, x2, y2, x3, y3, x4, y4, color));
        }

        void line(float x1, float y1, float x2, float y2, float width, int color) {
            lines.add(new LinePrimitive(x1, y1, x2, y2, color, Math.max(0.5f, width)));
        }

        void icon(String name, float x, float y, float w, float h) {
            images.add(new ImagePrimitive(ICON_PREFIX + name + ".png", x, y, w, h, 0xFFFFFFFF));
        }

        void text(String s, float x, float y, float scale, int color) {
            if (s == null || s.isEmpty()) return;
            runs.add(new TextRun(s, FONT_ID, x, y, Math.max(4f, scale * BASE_FONT_PX),
                    color, TextAlign.LEFT, false, false, 0f));
        }

        void center(String s, float x, float y, float scale, int color) {
            if (s == null || s.isEmpty()) return;
            runs.add(new TextRun(s, FONT_ID, x, y, Math.max(4f, scale * BASE_FONT_PX),
                    color, TextAlign.CENTER, false, false, 0f));
        }

        void fitted(String s, float x, float y, float maxWidth, float scale, int color) {
            if (s == null || s.isEmpty()) return;
            runs.add(new TextRun(s, FONT_ID, x, y, Math.max(4f, scale * BASE_FONT_PX),
                    color, TextAlign.LEFT, false, false, Math.max(1f, maxWidth),
                    0.0f, 1.0f, false, true));
        }
    }
}
