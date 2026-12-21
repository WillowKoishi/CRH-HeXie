package willow.train.hexie.station.ticketing;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import willow.train.hexie.station.ticketing.TicketSystem.StationLineMap;
import willow.train.hexie.station.ticketing.TicketSystem.StationLineMap.Station;

/** Ticket machine map. Drawing and picking share the projected stops and painted line segments. */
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
        final StationLineMap.Line line;
        final int x, y, width, height;
        boolean pressed;

        MutableLineButton(StationLineMap.Line line, int x, int y, int width, int height) {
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

    private record Link(Station from, Station to, StationLineMap.Connection connection) {}

    private final StationLineMap lineMap;
    private final List<MutableLineButton> lineButtons = new ArrayList<>();
    private List<Station> stations = List.of();
    private final List<Link> links = new ArrayList<>();
    private int[] tactics;
    private int[] quadEnds;
    private final List<VisibleStation> stops = new ArrayList<>();
    private final List<EdgeState> edges = new ArrayList<>();
    private final List<TintedRect> quads = new ArrayList<>();
    private boolean dirty = true;
    private ScreenLayout layout;
    private double panX;
    private double panY;
    private float zoom = 1.0f;
    private Long chosenLineId;
    private boolean dragging;
    private int lastX;
    private int lastY;
    private boolean resetPressed;

    public TicketVendorMapController() {
        this(StationLineMap.defaultGuangzhouMap());
    }

    public TicketVendorMapController(StationLineMap lineMap) {
        this.lineMap = Objects.requireNonNull(lineMap, "lineMap");
        initLayout(854, 480);
    }

    public void initLayout(int screenWidth, int screenHeight) {
        int guiLeft = (int) (0.1 * screenWidth);
        int guiTop = (int) (0.1 * screenHeight);
        int guiWidth = (int) (0.8 * screenWidth);
        // Keep the whole background and the reset control reachable on ultrawide windows.
        int maxWidth = (int) ((screenHeight - guiTop) * 15.0 / (16.0 * GUI_PROPORTION));
        if (guiWidth > maxWidth) {
            guiWidth = maxWidth;
            guiLeft = (screenWidth - guiWidth) / 2;
        }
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
        for (StationLineMap.Line line : lineMap.lines()) {
            lineButtons.add(new MutableLineButton(
                    line,
                    (int) (0.1067 * guiWidth) + guiLeft,
                    (int) (0.2667 * guiWidth * GUI_PROPORTION) + guiTop + counter * (int) (0.105 * guiWidth * 1 / 3),
                    (int) (0.1 * guiWidth),
                    (int) (0.1 * guiWidth * 1 / 3)));
            counter++;
        }

        rebuildMapState();
    }

    /** Initializes map viewport explicitly (useful for deterministic headless verification). */
    public void initViewport(int mapX, int mapY, int mapW, int mapH) {
        this.layout = new ScreenLayout(
                mapX, mapY, mapW, mapH, mapH,
                mapX, mapY, mapW, mapH,
                0, 0, 0, 0);
        lineButtons.clear();
        rebuildMapState();
    }

    private void rebuildMapState() {
        stations = List.copyOf(lineMap.stations());
        links.clear();
        for (var connection : lineMap.connections()) {
            var a = lineMap.station(connection.fromStationId());
            var b = lineMap.station(connection.toStationId());
            if (a.isPresent() && b.isPresent()) links.add(new Link(a.get(), b.get(), connection));
        }
        tactics = new int[links.size()];
        quadEnds = new int[links.size()];
        for (int i = 0; i < links.size(); i++) tactics[i] = links.get(i).connection.tactics();
        mouseReleased();
        resetAll();
    }

    public StationLineMap lineMap() { return lineMap; }
    public ScreenLayout layout() { return layout; }
    public float zoom() { return zoom; }
    public int panDx() { return (int) Math.round(panX * zoom); }
    public int panDy() { return (int) Math.round(panY * zoom); }
    public Optional<Long> chosenLineId() { return Optional.ofNullable(chosenLineId); }
    public boolean isDragging() { return dragging; }
    public boolean isResetPressed() { return resetPressed; }
    public int stationCount() { return stations.size(); }
    public int connectionCount() { return links.size(); }

    public static int lineButtonTextColor(int themeColor) {
        int color = themeColor - LINE_BUTTON_COLOR_OFFSET;
        return color < 0 ? color : -color;
    }

    public boolean inMap(double mouseX, double mouseY) {
        return mouseX > layout.mapX() && mouseX < layout.mapX() + layout.mapW()
                && mouseY > layout.mapY() && mouseY < layout.mapY() + layout.mapH();
    }

    private boolean inside(long x, long y) {
        return x >= layout.mapX() && x <= (long) layout.mapX() + layout.mapW()
                && y >= layout.mapY() && y <= (long) layout.mapY() + layout.mapH();
    }

    public boolean shouldRenderStation(int x, int y, int width, int height) {
        return width > 0 && height > 0 && inside(x, y) && inside((long) x + width, (long) y + height);
    }

    public boolean shouldRenderConnection(int x1, int y1, int x2, int y2) {
        return inside(x1, y1) && inside(x2, y2);
    }

    public void updatePointer(int mouseX, int mouseY) {
        if (!dragging) return;
        if (!inside(mouseX, mouseY)) {
            dragging = false;
            return;
        }
        if (mouseX == lastX && mouseY == lastY) return;
        // Retain sub-pixel offsets in map coordinates between zoom steps.
        panX += (mouseX - lastX) / (double) zoom;
        panY += (mouseY - lastY) / (double) zoom;
        lastX = mouseX;
        lastY = mouseY;
        dirty = true;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!Double.isFinite(delta)) return false;
        if (!inMap(mouseX, mouseY)) return false;
        zoomBy(delta);
        return true;
    }

    /** Adjusts zoom by {@code 0.05 * delta}, clamped strictly to {@code [0.2, 5.0]}, and rescales map geometry. */
    public void zoomBy(double delta) {
        if (!Double.isFinite(delta)) return;
        float next = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom + (float) (ZOOM_STEP * delta)));
        if (zoom != next) {
            zoom = next;
            dirty = true;
        }
    }

    /** Overlay buttons precede stations, route lines and the drag surface. */
    public ClickResult mouseClicked(double mouseX, double mouseY) {
        if (mouseX > layout.resetX()
                && mouseX < layout.resetX() + layout.resetW()
                && mouseY > layout.resetY()
                && mouseY < layout.resetY() + layout.resetH()) {
            resetPressed = true;
            resetAll();
            return ClickResult.RESET;
        }
        for (MutableLineButton button : lineButtons) {
            if (button.hit(mouseX, mouseY)) {
                button.pressed = true;
                selectLine(button.line.lineId());
                return ClickResult.LINE_SELECTED;
            }
        }
        if (inMap(mouseX, mouseY)) {
            if (hitStation(mouseX, mouseY).isPresent()) return ClickResult.STATION_HIT;
            var line = hitConnection(mouseX, mouseY);
            if (line.isPresent()) {
                toggleEdgeTactics(line.get().index());
                return ClickResult.EDGE_TACTICS_TOGGLED;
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
        if (!Objects.equals(chosenLineId, lineId)) dirty = true;
        this.chosenLineId = lineId;
    }

    /** Resets pan and zoom to initial {@code (dx=0, dy=0, zoom=1.0)} matching {@code LineMapScreenWidget.reset()}. */
    public void reset() {
        panX = panY = 0;
        zoom = 1.0f;
        dragging = false;
        dirty = true;
    }

    /** Clears line filter and resets pan &amp; zoom (matching reset button callback). */
    public void resetAll() {
        this.chosenLineId = null;
        reset();
    }

    public boolean toggleEdgeTactics(int edgeIndex) {
        if (edgeIndex < 0 || edgeIndex >= links.size()) return false;
        tactics[edgeIndex] = tactics[edgeIndex] == 0 ? 1 : 0;
        dirty = true;
        return true;
    }

    public Optional<VisibleStation> hitStation(double mouseX, double mouseY) {
        if (!inMap(mouseX, mouseY)) return Optional.empty();
        project();
        for (var st : stops) {
            if (mouseX >= st.x() && mouseX < st.x() + st.width()
                    && mouseY >= st.y() && mouseY < st.y() + st.height()) return Optional.of(st);
        }
        return Optional.empty();
    }

    public Optional<EdgeState> hitConnection(double mouseX, double mouseY) {
        if (!inMap(mouseX, mouseY)) return Optional.empty();
        project();
        int q = 0;
        for (int i = 0; i < quadEnds.length; i++) {
            while (q < quadEnds[i]) {
                var r = quads.get(q++);
                if (mouseX >= r.x() && mouseX < r.x() + r.width()
                        && mouseY >= r.y() && mouseY < r.y() + r.height()) return Optional.of(edges.get(i));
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
        project();
        return new ArrayList<>(edges);
    }

    public List<TintedRect> visibleConnectionQuads() {
        project();
        return new ArrayList<>(quads);
    }

    public List<VisibleStation> visibleStations() {
        project();
        return new ArrayList<>(stops);
    }

    /** Project around the viewport center. Absolute GUI coordinates are applied only after scaling. */
    private int x(Station station) {
        int center = layout.mapW() / 2;
        return layout.mapX() + center + (int) Math.round((station.mapX() - center + panX) * zoom);
    }

    private int y(Station station) {
        int center = layout.mapH() / 2;
        return layout.mapY() + center + (int) Math.round((station.mapY() - center + panY) * zoom);
    }

    private void project() {
        if (!dirty) return;
        stops.clear();
        for (var station : stations) {
            if (chosenLineId == null || station.lineIds().contains(chosenLineId)) projectStation(station);
        }
        edges.clear();
        quads.clear();
        for (int i = 0; i < links.size(); i++) {
            Link link = links.get(i);
            var c = link.connection();
            int x1 = x(link.from), y1 = y(link.from);
            int x2 = x(link.to), y2 = y(link.to);
            int color = lineMap.lineOrNull(c.lineId()).colorRgb();
            edges.add(new EdgeState(i, c.fromStationId(), c.toStationId(), c.lineId(), color, c.lineWidth(),
                    x1, y1, x2, y2, tactics[i]));
            if ((chosenLineId == null || c.lineId() == chosenLineId) && shouldRenderConnection(x1, y1, x2, y2)) {
                appendConnectionQuads(x1, y1, x2, y2, c.lineWidth(), tactics[i], color, quads);
            }
            quadEnds[i] = quads.size();
        }
        dirty = false;
    }

    private void projectStation(Station station) {
        float scale = station.scale() * zoom;
        int size = Math.round(40.0f * scale);
        int x = x(station) - Math.round(20.0f * scale);
        int y = y(station) - Math.round(20.0f * scale);
        if (!shouldRenderStation(x, y, size, size)) return;
        int color = station.lineIds().isEmpty() ? 0xFFFFFF : lineMap.lineOrNull(station.lineIds().get(0)).colorRgb();
        float itemScale = station.interchange() ? 0.25f : 0.3f;
        int offset = Math.round((1.0f - itemScale) * 0.5f * size);
        int item = Math.round(itemScale * size);
        stops.add(new VisibleStation(station.stationId(), station.name(), station.logoItemId(), station.interchange(),
                color, scale, x, y, size, size, x + size / 4, y + size / 4, size / 2,
                x + offset, y + offset, item, item, x, y + (int) Math.round(0.85 * size),
                STATION_LABEL_SCALE_FACTOR * scale));
    }

    /** Two perpendicular runs joined by a 45-degree chamfer. Tactics selects the first axis. */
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

}
