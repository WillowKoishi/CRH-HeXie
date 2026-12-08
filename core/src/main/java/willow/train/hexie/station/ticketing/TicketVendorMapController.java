package willow.train.hexie.station.ticketing;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Pure-Java read-only Ticket Vending Machine map controller strictly reproducing original
 * {@code H:\hexie} {@code TicketVendorScreen}, {@code TicketVendorRoutes}, {@code LineMapScreenWidget},
 * {@code ConnectionLine}, {@code StationButton}, {@code LineChosenButton}, and {@code ResetButton}
 * verbatim (Secretary Override #1: zero invented ticket purchase, recharge, BFS, or behavioral bugfixes).
 *
 * <p>Preserves exact Guangzhou Metro Line 1 (16 stops, {@code 0xFED83D}) + Line 2 (23 stops, {@code 0x62AEFF}),
 * all 39 station coordinates/names/logo item IDs, 3-segment 45-degree chamfered {@code ConnectionLine}
 * ({@code tactics 0 <-> 1} click toggle), {@code LineChosenButton} {@code themeColor - 8388607} text color,
 * zoom {@code [0.2, 5.0]} ({@code 0.05 * delta}), pan drag, and exact {@code inMap}/{@code shouldRender} quirks.
 */
public final class TicketVendorMapController {
    public static final float MIN_ZOOM = 0.2f;
    public static final float MAX_ZOOM = 5.0f;
    public static final float ZOOM_STEP = 0.05f;
    public static final float GUI_PROPORTION = 0.5f;
    public static final float CHAMFER_ANGLE_FACTOR = 0.2f;
    public static final float LINE_BUTTON_LABEL_SCALE = 0.7f;
    public static final float STATION_LABEL_SCALE_FACTOR = 0.8f;
    public static final int LINE_BUTTON_COLOR_OFFSET = 8388607;

    /** All 9 TVM GUI textures + 2 station icons + {@code stick.png} connection quad texture. */
    public static final String TEX_BG_MAIN = "hexie:textures/gui/tvm/main.png";
    public static final String TEX_BG_MASK_DOWN = "hexie:textures/gui/tvm/blank.png";
    public static final String TEX_BG_MASK_UP = "hexie:textures/gui/tvm/upper_mask.png";
    public static final String TEX_BG_FRAME = "hexie:textures/gui/tvm/edge.png";
    public static final String TEX_TVM_BUTTON_UP = "hexie:textures/gui/tvm/button_up.png";
    public static final String TEX_LINE_BUTTON_UP = "hexie:textures/gui/tvm/line_button_up.png";
    public static final String TEX_LINE_BUTTON_DOWN = "hexie:textures/gui/tvm/line_button_down.png";
    public static final String TEX_RESET_BUTTON_UP = "hexie:textures/gui/tvm/reset_button_up.png";
    public static final String TEX_RESET_BUTTON_DOWN = "hexie:textures/gui/tvm/reset_button_down.png";
    public static final String TEX_STATION_BUTTON = "hexie:textures/gui/station_button.png";
    public static final String TEX_TRANSFER_STATION_BUTTON = "hexie:textures/gui/transfer_station_button.png";
    public static final String TEX_CONNECTION_STICK = "hexie:textures/laquered_board/stick.png";

    public record ScreenLayout(
            int guiLeft,
            int guiTop,
            int guiWidth,
            int guiHeight,
            int mainBgHeight,
            int mapX,
            int mapY,
            int mapW,
            int mapH,
            int resetX,
            int resetY,
            int resetW,
            int resetH
    ) {}

    public record LineButtonView(
            long lineId,
            String lineName,
            int themeColor,
            int textColor,
            int x,
            int y,
            int width,
            int height,
            boolean pressed,
            boolean selected
    ) {}

    public record TintedRect(int x, int y, int width, int height, int rgb) {}

    public record VisibleStation(
            long stationId,
            String name,
            String logoItemId,
            boolean interchange,
            int themeColor,
            float scale,
            int x,
            int y,
            int width,
            int height,
            int markerX,
            int markerY,
            int markerSize,
            int itemX,
            int itemY,
            int itemWidth,
            int itemHeight,
            int labelX,
            int labelY,
            float labelScale
    ) {}

    public record EdgeState(
            int index,
            long fromStationId,
            long toStationId,
            long lineId,
            int themeColor,
            int lineWidth,
            int x1,
            int y1,
            int x2,
            int y2,
            int tactics
    ) {
        public boolean hasGeometry() {
            return x1 != x2 || y1 != y2;
        }
    }

    public enum ClickResult {
        NONE,
        RESET,
        LINE_SELECTED,
        STATION_HIT,
        EDGE_TACTICS_TOGGLED,
        MAP_DRAG_STARTED
    }

    private static final class MutableLineButton {
        final TicketSystem.StationLineMap.Line line;
        final int x, y, width, height;
        boolean pressed;

        MutableLineButton(TicketSystem.StationLineMap.Line line, int x, int y, int width, int height) {
            this.line = line;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }

        boolean hit(double mouseX, double mouseY) {
            return mouseX > x && mouseX < x + width && mouseY > y && mouseY < y + height;
        }
    }

    private static final class MutableStation {
        final TicketSystem.StationLineMap.Station source;
        final int themeColor;
        int staticX, staticY;
        float scale;
        int x, y, width, height;

        MutableStation(TicketSystem.StationLineMap.Station source, int themeColor) {
            this.source = source;
            this.themeColor = themeColor;
            setPos(source.mapX(), source.mapY(), source.scale());
        }

        void setPos(int nextStaticX, int nextStaticY, float nextScale) {
            this.staticX = nextStaticX;
            this.staticY = nextStaticY;
            this.scale = nextScale;
            this.width = Math.round(40.0f * nextScale);
            this.height = Math.round(40.0f * nextScale);
            this.x = nextStaticX - Math.round(20.0f * nextScale);
            this.y = nextStaticY - Math.round(20.0f * nextScale);
        }
    }

    private static final class MutableEdge {
        final int index;
        final TicketSystem.StationLineMap.Connection source;
        final int rawX1, rawY1, rawX2, rawY2;
        final int themeColor;
        int pX1, pY1, pX2, pY2;
        int tactics;

        MutableEdge(int index, TicketSystem.StationLineMap.Connection source,
                    int rawX1, int rawY1, int rawX2, int rawY2, int themeColor) {
            this.index = index;
            this.source = source;
            this.rawX1 = rawX1;
            this.rawY1 = rawY1;
            this.rawX2 = rawX2;
            this.rawY2 = rawY2;
            this.themeColor = themeColor;
            this.pX1 = rawX1;
            this.pY1 = rawY1;
            this.pX2 = rawX2;
            this.pY2 = rawY2;
            this.tactics = source.tactics();
        }

        boolean hasGeometry() {
            return pX1 != pX2 || pY1 != pY2;
        }
    }

    private final TicketSystem.StationLineMap lineMap;
    private final List<MutableLineButton> lineButtons = new ArrayList<>();
    private final List<MutableStation> stations = new ArrayList<>();
    private final List<MutableEdge> edges = new ArrayList<>();

    private ScreenLayout layout;
    private int visionCentralX;
    private int visionCentralY;
    private int dx;
    private int dy;
    private float zoom = 1.0f;
    private Long chosenLineId;
    private boolean dragging;
    private int lastX;
    private int lastY;
    private boolean resetPressed;

    public TicketVendorMapController() {
        this(TicketSystem.StationLineMap.defaultGuangzhouMap());
    }

    public TicketVendorMapController(TicketSystem.StationLineMap lineMap) {
        this.lineMap = Objects.requireNonNull(lineMap, "lineMap");
        initLayout(854, 480);
    }

    /**
     * Exact {@code H:\hexie TicketVendorScreen.init()} layout computation and widget reset.
     */
    public void initLayout(int screenWidth, int screenHeight) {
        int guiLeft = (int) (0.1 * screenWidth);
        int guiTop = (int) (0.1 * screenHeight);
        int guiWidth = (int) (0.8 * screenWidth);
        int guiHeight = (int) (GUI_PROPORTION * guiWidth);
        int mainBgHeight = (int) (GUI_PROPORTION * guiWidth * 16 / 15);

        int mapX = guiLeft + (int) (0.0933 * guiWidth) - 10;
        int mapY = guiTop + (int) (0.2067 * guiWidth * GUI_PROPORTION) - 10;
        int mapW = (int) (0.4233 * guiWidth) + 20;
        int mapH = (int) (0.6733 * guiWidth * GUI_PROPORTION) + 20;

        int resetX = guiLeft + (int) (0.1067 * guiWidth);
        int resetY = guiTop + (int) (0.81 * guiWidth * GUI_PROPORTION);
        int resetW = (int) (0.03 * guiWidth);
        int resetH = (int) (0.03 * guiWidth * 10 / 9);

        this.layout = new ScreenLayout(
                guiLeft, guiTop, guiWidth, guiHeight, mainBgHeight,
                mapX, mapY, mapW, mapH,
                resetX, resetY, resetW, resetH);

        lineButtons.clear();
        int counter = 0;
        for (TicketSystem.StationLineMap.Line line : lineMap.lines()) {
            lineButtons.add(new MutableLineButton(
                    line,
                    (int) (0.1067 * guiWidth) + guiLeft,
                    (int) (0.2667 * guiWidth * GUI_PROPORTION) + guiTop + counter * (int) (0.105 * guiWidth * 1 / 3),
                    (int) (0.1 * guiWidth),
                    (int) (0.1 * guiWidth * 1 / 3)));
            counter++;
        }

        rebuildMapState(mapX, mapY, mapW, mapH);
    }

    /** Initializes map viewport explicitly (useful for deterministic headless verification). */
    public void initViewport(int mapX, int mapY, int mapW, int mapH) {
        this.layout = new ScreenLayout(
                mapX, mapY, mapW, mapH, mapH,
                mapX, mapY, mapW, mapH,
                0, 0, 0, 0);
        lineButtons.clear();
        rebuildMapState(mapX, mapY, mapW, mapH);
    }

    private void rebuildMapState(int mapX, int mapY, int mapW, int mapH) {
        stations.clear();
        for (TicketSystem.StationLineMap.Station st : lineMap.stations()) {
            int color = 0xFFFFFF;
            if (!st.lineIds().isEmpty()) {
                color = lineMap.lineOrNull(st.lineIds().get(0)).colorRgb();
            }
            stations.add(new MutableStation(st, color));
        }

        edges.clear();
        int idx = 0;
        for (TicketSystem.StationLineMap.Connection con : lineMap.connections()) {
            Optional<TicketSystem.StationLineMap.Station> a = lineMap.station(con.fromStationId());
            Optional<TicketSystem.StationLineMap.Station> b = lineMap.station(con.toStationId());
            if (a.isEmpty() || b.isEmpty()) continue;
            int color = lineMap.lineOrNull(con.lineId()).colorRgb();
            edges.add(new MutableEdge(
                    idx++, con,
                    a.get().mapX(), a.get().mapY(),
                    b.get().mapX(), b.get().mapY(),
                    color));
        }

        this.visionCentralX = mapX + mapW / 2;
        this.visionCentralY = mapY + mapH / 2;
        this.dx = 0;
        this.dy = 0;
        this.zoom = 1.0f;
        this.chosenLineId = null;
        this.dragging = false;
        this.resetPressed = false;
        translates(mapX, mapY);
    }

    public TicketSystem.StationLineMap lineMap() { return lineMap; }
    public ScreenLayout layout() { return layout; }
    public float zoom() { return zoom; }
    public int panDx() { return dx; }
    public int panDy() { return dy; }
    public Optional<Long> chosenLineId() { return Optional.ofNullable(chosenLineId); }
    public boolean isDragging() { return dragging; }
    public boolean isResetPressed() { return resetPressed; }
    public int stationCount() { return stations.size(); }
    public int connectionCount() { return edges.size(); }

    /**
     * Exact {@code H:\hexie LineChosenButton.java:48-56} label text color calculation:
     * {@code int color = themeColor - 8388607; return color < 0 ? color : -color;}
     */
    public static int lineButtonTextColor(int themeColor) {
        int color = themeColor - LINE_BUTTON_COLOR_OFFSET;
        return color < 0 ? color : -color;
    }

    /**
     * Exact verbatim {@code H:\hexie TicketVendorScreen.java:186-191} map hit predicate
     * (intentionally preserves original {@code mouseY > mapX} quirk per Secretary Override #1 / Dir #4).
     */
    public boolean inMap(double mouseX, double mouseY) {
        return mouseX > layout.mapX()
                && mouseX < layout.mapX() + layout.mapW()
                && mouseY > layout.mapX()
                && mouseY < layout.mapY() + layout.mapH();
    }

    /**
     * Exact verbatim {@code H:\hexie LineMapScreenWidget.java:99-105} station visibility predicate
     * (intentionally preserves original {@code y + height > mapX + mapH} quirk per Secretary Override #1 / Dir #4).
     */
    public boolean shouldRenderStation(int x, int y, int width, int height) {
        if (x < layout.mapX()) return false;
        if (x + width > layout.mapX() + layout.mapW()) return false;
        if (y < layout.mapY()) return false;
        if (y + height > layout.mapX() + layout.mapH()) return false;
        return true;
    }

    /**
     * Exact verbatim {@code H:\hexie LineMapScreenWidget.java:107-113} connection visibility predicate.
     */
    public boolean shouldRenderConnection(int x1, int y1, int x2, int y2) {
        if (x1 < layout.mapX() || x1 > layout.mapX() + layout.mapW()) return false;
        if (y1 < layout.mapY() || y1 > layout.mapY() + layout.mapH()) return false;
        if (x2 > layout.mapX() + layout.mapW() || x2 < layout.mapX()) return false;
        if (y2 > layout.mapY() + layout.mapH() || y2 < layout.mapY()) return false;
        return true;
    }

    /**
     * Per-frame pointer drag tracking matching {@code H:\hexie LineMapScreenWidget.renderWidget:53-63}.
     */
    public void updatePointer(int mouseX, int mouseY) {
        if (mouseX < layout.mapX() || mouseX > layout.mapX() + layout.mapW()) dragging = false;
        if (mouseY < layout.mapY() || mouseY > layout.mapY() + layout.mapH()) dragging = false;
        if (dragging) {
            if (mouseX != lastX || lastY != mouseY) {
                dx += (int) ((mouseX - lastX) * zoom);
                dy += (int) ((mouseY - lastY) * zoom);
                translates(mouseX - lastX, mouseY - lastY);
                lastX = mouseX;
                lastY = mouseY;
            }
        }
    }

    /**
     * Scroll-wheel zoom matching {@code TicketVendorScreen.mouseScrolled} + {@code LineMapScreenWidget.mouseScrolled}:
     * gated by {@link #inMap(double, double)}, adjusts zoom by {@code 0.05 * delta} clamped to {@code [0.2, 5.0]}.
     */
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!Double.isFinite(delta)) return false;
        if (!inMap(mouseX, mouseY)) return false;
        zoomBy(delta);
        return true;
    }

    /** Adjusts zoom by {@code 0.05 * delta}, clamped strictly to {@code [0.2, 5.0]}, and rescales map geometry. */
    public void zoomBy(double delta) {
        if (!Double.isFinite(delta)) return;
        this.zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, this.zoom + (float) (ZOOM_STEP * delta)));
        setScale(this.zoom);
    }

    /**
     * Handles mouse press in exact {@code H:\hexie TicketVendorScreen.mouseClicked} dispatch order:
     * reset button -> line filter buttons -> {@link #inMap(double, double)} (stations -> connection tactics toggle -> pan drag).
     */
    public ClickResult mouseClicked(double mouseX, double mouseY) {
        if (mouseX > layout.resetX()
                && mouseX < layout.resetX() + layout.resetW()
                && mouseY > layout.resetY()
                && mouseY < layout.resetY() + layout.resetH()) {
            resetPressed = true;
            chosenLineId = null;
            reset();
            return ClickResult.RESET;
        }
        for (MutableLineButton button : lineButtons) {
            if (button.hit(mouseX, mouseY)) {
                button.pressed = true;
                chosenLineId = button.line.lineId();
                return ClickResult.LINE_SELECTED;
            }
        }
        if (inMap(mouseX, mouseY)) {
            ClickResult mapHit = checkMapClicked(mouseX, mouseY);
            if (mapHit != ClickResult.NONE) {
                return mapHit;
            }
            dragging = true;
            lastX = (int) mouseX;
            lastY = (int) mouseY;
            return ClickResult.MAP_DRAG_STARTED;
        }
        return ClickResult.NONE;
    }

    /** Handles mouse release matching {@code TicketVendorScreen.mouseReleased}. */
    public void mouseReleased() {
        dragging = false;
        resetPressed = false;
        for (MutableLineButton button : lineButtons) {
            button.pressed = false;
        }
    }

    /** Selects a line filter (or {@code null} to show all lines). */
    public void selectLine(Long lineId) {
        this.chosenLineId = lineId;
    }

    /** Resets pan and zoom to initial {@code (dx=0, dy=0, zoom=1.0)} matching {@code LineMapScreenWidget.reset()}. */
    public void reset() {
        this.dx = 0;
        this.dy = 0;
        this.zoom = 1.0f;
        setScale(1.0f);
    }

    /** Clears line filter and resets pan &amp; zoom (matching reset button callback). */
    public void resetAll() {
        this.chosenLineId = null;
        reset();
    }

    /** Toggles {@code tactics} ({@code 0 <-> 1}) for one edge by index. */
    public boolean toggleEdgeTactics(int edgeIndex) {
        if (edgeIndex < 0 || edgeIndex >= edges.size()) return false;
        MutableEdge e = edges.get(edgeIndex);
        e.tactics = (e.tactics == 0) ? 1 : 0;
        return true;
    }

    /** Finds the first visible station button containing {@code (mouseX, mouseY)}. */
    public Optional<VisibleStation> hitStation(double mouseX, double mouseY) {
        for (MutableStation st : stations) {
            if (shouldRenderStation(st.x, st.y, st.width, st.height)) {
                if (mouseX > st.x && mouseX < st.x + st.width && mouseY > st.y && mouseY < st.y + st.height) {
                    return Optional.of(toVisibleStation(st));
                }
            }
        }
        return Optional.empty();
    }

    /** Finds the first visible connection edge bounding-box containing {@code (mouseX, mouseY)}. */
    public Optional<EdgeState> hitConnection(double mouseX, double mouseY) {
        for (MutableEdge e : edges) {
            if (shouldRenderConnection(e.pX1, e.pY1, e.pX2, e.pY2)) {
                if (mouseX > Math.min(e.pX1, e.pX2) && mouseX < Math.max(e.pX1, e.pX2)
                        && mouseY > Math.min(e.pY1, e.pY2) && mouseY < Math.max(e.pY1, e.pY2)) {
                    return Optional.of(toEdgeState(e));
                }
            }
        }
        return Optional.empty();
    }

    /** Snapshot of all line filter buttons with exact {@code themeColor - 8388607} label colors. */
    public List<LineButtonView> lineButtons() {
        List<LineButtonView> out = new ArrayList<>(lineButtons.size());
        for (MutableLineButton b : lineButtons) {
            boolean selected = chosenLineId != null && chosenLineId.equals(b.line.lineId());
            out.add(new LineButtonView(
                    b.line.lineId(),
                    b.line.name(),
                    b.line.colorRgb(),
                    lineButtonTextColor(b.line.colorRgb()),
                    b.x, b.y, b.width, b.height,
                    b.pressed, selected));
        }
        return out;
    }

    /** Snapshot of all connection edges (including live transformed endpoints and {@code tactics 0/1}). */
    public List<EdgeState> edges() {
        List<EdgeState> out = new ArrayList<>(edges.size());
        for (MutableEdge e : edges) {
            out.add(toEdgeState(e));
        }
        return out;
    }

    /**
     * Produces all tinted {@code stick.png} quads for currently visible connection edges matching
     * {@code LineMapScreenWidget.renderWidget:66-76} and {@code ConnectionLine.appendVertices:65-158}.
     */
    public List<TintedRect> visibleConnectionQuads() {
        List<TintedRect> out = new ArrayList<>();
        for (MutableEdge e : edges) {
            if (!shouldRenderConnection(e.pX1, e.pY1, e.pX2, e.pY2)
                    || (chosenLineId != null && e.source.lineId() != chosenLineId)
                    || !e.hasGeometry()) {
                continue;
            }
            appendConnectionQuads(
                    e.pX1, e.pY1, e.pX2, e.pY2,
                    e.source.lineWidth(), e.tactics, e.themeColor, out);
        }
        return out;
    }

    /**
     * Produces all currently visible stations matching {@code LineMapScreenWidget.renderWidget:85-93}
     * and {@code StationButton.renderWidget:47-74}.
     */
    public List<VisibleStation> visibleStations() {
        List<VisibleStation> out = new ArrayList<>();
        for (MutableStation st : stations) {
            if (!shouldRenderStation(st.x, st.y, st.width, st.height)) continue;
            if (chosenLineId != null && !st.source.lineIds().contains(chosenLineId)) continue;
            out.add(toVisibleStation(st));
        }
        return out;
    }

    /**
     * Exact 3-segment 45-degree chamfered {@code ConnectionLine.appendVertices} quad decomposition
     * ({@code tactics == 0}: vertical/horizontal first then chamfer then orthogonal;
     * {@code tactics == 1}: opposite bend orientation).
     */
    public static void appendConnectionQuads(
            int pX1, int pY1, int pX2, int pY2,
            int lineWidth, int tactics, int themeColor,
            List<TintedRect> out) {
        Objects.requireNonNull(out, "out");
        if (pX1 == pX2 && pY1 == pY2) return;
        int dx = pX2 - pX1;
        int dy = pY2 - pY1;
        int halfLineWidth = lineWidth / 2;
        if (dx != 0 && dy != 0) {
            int stepXY = (int) (Math.min(Math.abs(dx), Math.abs(dy)) * CHAMFER_ANGLE_FACTOR);
            int signDx = Integer.signum(dx);
            int signDy = Integer.signum(dy);

            int angleX1, angleY1;
            int angleX2, angleY2;
            if (tactics == 1) {
                angleX1 = pX2 - signDx * stepXY;
                angleY1 = pY1;
                angleX2 = pX2;
                angleY2 = pY1 + signDy * stepXY;
            } else {
                angleX1 = pX1;
                angleY1 = pY2 - signDy * stepXY;
                angleX2 = pX1 + signDx * stepXY;
                angleY2 = pY2;
            }

            // Segment 1: (pX1, pY1) -> (angleX1, angleY1)
            if (pX1 == angleX1) {
                addRect(out, pX1 - halfLineWidth, Math.min(pY1, angleY1),
                        lineWidth, Math.abs(angleY1 - pY1), themeColor);
            }
            if (pY1 == angleY1) {
                addRect(out, Math.min(pX1, angleX1), pY1 - halfLineWidth,
                        Math.abs(angleX1 - pX1), lineWidth, themeColor);
            }

            // Segment 2: 45-degree chamfer (angleX1, angleY1) -> (angleX2, angleY2)
            for (int i = 0; i < stepXY + 1; i++) {
                int x0 = angleX1 - halfLineWidth + i * signDx;
                int y0 = angleY1 - halfLineWidth + i * signDy;
                addRect(out, x0, y0, lineWidth, lineWidth, themeColor);
            }

            // Segment 3: (angleX2, angleY2) -> (pX2, pY2)
            if (pX2 == angleX2) {
                addRect(out, pX2 - halfLineWidth, Math.min(pY2, angleY2),
                        lineWidth, Math.abs(pY2 - angleY2), themeColor);
            }
            if (pY2 == angleY2) {
                addRect(out, Math.min(pX2, angleX2), pY2 - halfLineWidth,
                        Math.abs(pX2 - angleX2), lineWidth, themeColor);
            }
        } else if (pX1 == pX2) {
            addRect(out, pX1 - halfLineWidth, Math.min(pY1, pY2),
                    lineWidth, Math.abs(pY2 - pY1), themeColor);
        } else if (pY1 == pY2) {
            addRect(out, Math.min(pX1, pX2), pY1 - halfLineWidth,
                    Math.abs(pX1 - pX2), lineWidth, themeColor);
        }
    }

    private static void addRect(List<TintedRect> out, int x, int y, int width, int height, int rgb) {
        if (width > 0 && height > 0) {
            out.add(new TintedRect(x, y, width, height, rgb));
        }
    }

    private ClickResult checkMapClicked(double mouseX, double mouseY) {
        for (MutableStation st : stations) {
            if (shouldRenderStation(st.x, st.y, st.width, st.height)) {
                if (mouseX > st.x && mouseX < st.x + st.width) {
                    if (mouseY > st.y && mouseY < st.y + st.height) {
                        return ClickResult.STATION_HIT;
                    }
                }
            }
        }
        for (MutableEdge e : edges) {
            if (shouldRenderConnection(e.pX1, e.pY1, e.pX2, e.pY2)) {
                if (mouseX > Math.min(e.pX1, e.pX2) && mouseX < Math.max(e.pX1, e.pX2)) {
                    if (mouseY > Math.min(e.pY1, e.pY2) && mouseY < Math.max(e.pY2, e.pY1)) {
                        e.tactics = (e.tactics == 0) ? 1 : 0;
                        return ClickResult.EDGE_TACTICS_TOGGLED;
                    }
                }
            }
        }
        return ClickResult.NONE;
    }

    private void translates(int px, int py) {
        for (MutableEdge e : edges) {
            e.pX1 += px;
            e.pY1 += py;
            e.pX2 += px;
            e.pY2 += py;
        }
        for (MutableStation st : stations) {
            st.setPos(st.staticX + px, st.staticY + py, st.scale);
        }
    }

    private void setScale(float nextZoom) {
        for (MutableEdge e : edges) {
            e.pX1 = (int) (e.rawX1 * nextZoom);
            e.pY1 = (int) (e.rawY1 * nextZoom);
            e.pX2 = (int) (e.rawX2 * nextZoom);
            e.pY2 = (int) (e.rawY2 * nextZoom);
        }
        for (MutableStation st : stations) {
            st.setPos(
                    (int) (st.source.mapX() * nextZoom),
                    (int) (st.source.mapY() * nextZoom),
                    st.source.scale() * nextZoom);
        }
        translates(layout.mapX() + (int) (dx * nextZoom), layout.mapY() + (int) (dy * nextZoom));
        translates(-(int) ((nextZoom - 1.0f) * visionCentralX), -(int) ((nextZoom - 1.0f) * visionCentralY));
    }

    private static VisibleStation toVisibleStation(MutableStation st) {
        float itemScale = st.source.interchange() ? 0.25f : 0.3f;
        float itemOffset = (1.0f - itemScale) / 2.0f;
        int markerSize = st.width / 2;
        int markerX = st.x + st.width / 4;
        int markerY = st.y + st.height / 4;
        int itemX = st.x + Math.round(itemOffset * st.width);
        int itemY = st.y + Math.round(itemOffset * st.height);
        int itemWidth = Math.round(itemScale * st.width);
        int itemHeight = Math.round(itemScale * st.height);
        int labelX = st.x;
        int labelY = st.y + (int) Math.round(0.85 * st.height);
        float labelScale = STATION_LABEL_SCALE_FACTOR * st.scale;
        return new VisibleStation(
                st.source.stationId(),
                st.source.name(),
                st.source.logoItemId(),
                st.source.interchange(),
                st.themeColor,
                st.scale,
                st.x, st.y, st.width, st.height,
                markerX, markerY, markerSize,
                itemX, itemY, itemWidth, itemHeight,
                labelX, labelY, labelScale);
    }

    private static EdgeState toEdgeState(MutableEdge e) {
        return new EdgeState(
                e.index,
                e.source.fromStationId(),
                e.source.toStationId(),
                e.source.lineId(),
                e.themeColor,
                e.source.lineWidth(),
                e.pX1, e.pY1, e.pX2, e.pY2,
                e.tactics);
    }
}
