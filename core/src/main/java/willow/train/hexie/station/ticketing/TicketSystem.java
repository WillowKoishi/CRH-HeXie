package willow.train.hexie.station.ticketing;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Z10 Station Ticketing, Stored-Value Card, Turnstile state machine, and Ticket Vendor display map,
 * strictly reproducing original {@code H:\hexie} {@code TurnstilePayment} and {@code TicketVendorRoutes}
 * behavior verbatim (no invented ticket issuing, top-up, BFS fare calculation, or behavior-changing bugfixes).
 */
public final class TicketSystem {
    public static final long DEFAULT_BASE_FARE = 100L;
    public static final int TURNSTILE_OPEN_TICKS = 60;

    private TicketSystem() {}

    public enum Outcome {
        ACCEPTED_ENTRY,
        ACCEPTED_EXIT,
        REJECTED_NOT_ENTERED,
        REJECTED_TICKET_USED,
        REJECTED_INSUFFICIENT_FUNDS
    }

    public record TicketData(
            String originStation,
            String destinationStation,
            long paidFare,
            boolean used,
            boolean enteredStation,
            boolean valid
    ) {
        public TicketData {
            originStation = originStation == null ? "" : originStation;
            destinationStation = destinationStation == null ? "" : destinationStation;
        }

        public static TicketData defaultLegacy() {
            return new TicketData("北京", "上海虹桥", 0L, false, true, true);
        }
    }

    public record TransitCardData(
            long balance,
            boolean enteredStation,
            String entryStationId,
            boolean valid
    ) {
        public TransitCardData {
            entryStationId = entryStationId == null ? "" : entryStationId;
        }

        public static TransitCardData defaultLegacy() {
            return new TransitCardData(0L, true, "太原", true);
        }
    }

    public record TicketResult(Outcome outcome, TicketData updated) {
        public boolean accepted() {
            return outcome == Outcome.ACCEPTED_ENTRY || outcome == Outcome.ACCEPTED_EXIT;
        }
    }

    public record CardResult(Outcome outcome, TransitCardData updated) {
        public boolean accepted() {
            return outcome == Outcome.ACCEPTED_ENTRY || outcome == Outcome.ACCEPTED_EXIT;
        }
    }

    /** Reproduces original {@code TurnstilePayment.accept} verbatim for single-use tickets. */
    public static TicketResult swipeTicket(TicketData ticket, boolean isExitGate) {
        Objects.requireNonNull(ticket, "ticket");
        if (isExitGate) {
            if (!ticket.enteredStation()) return new TicketResult(Outcome.REJECTED_NOT_ENTERED, ticket);
            return new TicketResult(Outcome.ACCEPTED_EXIT, new TicketData(
                    ticket.originStation(), ticket.destinationStation(), ticket.paidFare(),
                    ticket.used(), false, ticket.valid()));
        }
        if (ticket.used()) return new TicketResult(Outcome.REJECTED_TICKET_USED, ticket);
        return new TicketResult(Outcome.ACCEPTED_ENTRY, new TicketData(
                ticket.originStation(), ticket.destinationStation(), ticket.paidFare(),
                true, true, ticket.valid()));
    }

    /** Reproduces original {@code TurnstilePayment.accept} verbatim for stored-value transit cards. */
    public static CardResult swipeCard(TransitCardData card, boolean isExitGate) {
        Objects.requireNonNull(card, "card");
        if (isExitGate) {
            if (!card.enteredStation()) return new CardResult(Outcome.REJECTED_NOT_ENTERED, card);
            return new CardResult(Outcome.ACCEPTED_EXIT, new TransitCardData(
                    card.balance(), false, card.entryStationId(), card.valid()));
        }
        if (card.balance() < DEFAULT_BASE_FARE) {
            return new CardResult(Outcome.REJECTED_INSUFFICIENT_FUNDS, card);
        }
        return new CardResult(Outcome.ACCEPTED_ENTRY, new TransitCardData(
                card.balance() - DEFAULT_BASE_FARE, true, card.entryStationId(), card.valid()));
    }

    /** Pure-Java turnstile gate controller replacing duplicated TurnstileBlockEntity / TurnstileCRBlockEntity logic. */
    public static final class TurnstileController {
        private int timer;
        private boolean open;
        private boolean exitMode;
        private int hingeVariant; // 0..2 for CR turnstiles

        public boolean isOpen() { return open; }
        public boolean isExitMode() { return exitMode; }
        public int timer() { return timer; }
        public int hingeVariant() { return hingeVariant; }

        public void restore(int timer, boolean open, boolean exitMode, int hingeVariant) {
            this.timer = Math.max(0, timer);
            this.open = open;
            this.exitMode = exitMode;
            this.hingeVariant = Math.floorMod(hingeVariant, 3);
        }

        public void setTimer(int timer) {
            this.timer = Math.max(0, timer);
        }

        public void setExitMode(boolean exitMode) {
            this.exitMode = exitMode;
        }

        public boolean toggleExitMode() {
            exitMode = !exitMode;
            return exitMode;
        }

        public int cycleHingeVariant() {
            hingeVariant = (hingeVariant + 1) % 3;
            return hingeVariant;
        }

        public void triggerOpen() {
            this.timer = TURNSTILE_OPEN_TICKS;
            this.open = true;
        }

        /**
         * Advances one 20Hz tick matching original TurnstileBlockEntity/TurnstileCRBlockEntity timing.
         * Returns the transition that occurred (OPENED, CLOSED, or NONE).
         */
        public GateTransition tickTransition(boolean currentlyOpenInWorld) {
            this.open = currentlyOpenInWorld;
            if (timer <= 0 && !open) return GateTransition.NONE;
            if (timer > 0) {
                boolean openedNow = !open;
                open = true;
                timer--;
                return openedNow ? GateTransition.OPENED : GateTransition.TICKING;
            }
            open = false;
            return GateTransition.CLOSED;
        }

        /** Advances one 20Hz tick; returns true if the open/closed gate state changed. */
        public boolean tick() {
            if (timer > 0) {
                boolean wasOpen = open;
                open = true;
                timer--;
                return !wasOpen;
            }
            if (open) {
                open = false;
                return true;
            }
            return false;
        }
    }

    public enum GateTransition { NONE, OPENED, TICKING, CLOSED }

    /** Typed pure-Java display route map (replacing raw-type legacy {@code LineMap} for original TVM map view). */
    public static final class StationLineMap {
        public static final Line NULL_LINE = new Line(-1L, "", 0xFFFFFF);

        public record Line(long lineId, String name, int colorRgb) {}

        public record Station(
                long stationId,
                String name,
                int mapX,
                int mapY,
                float scale,
                boolean interchange,
                String logoItemId,
                List<Long> lineIds
        ) {
            public Station(long stationId, String name, int mapX, int mapY) {
                this(stationId, name, mapX, mapY, 0.5f, false, "minecraft:iron_ingot", List.of());
            }

            public Station {
                name = Objects.requireNonNull(name, "name");
                if (!Float.isFinite(scale) || scale <= 0.0f) {
                    throw new IllegalArgumentException("Invalid station scale: " + scale);
                }
                logoItemId = (logoItemId == null || logoItemId.isBlank()) ? "minecraft:iron_ingot" : logoItemId;
                lineIds = lineIds == null ? List.of() : List.copyOf(lineIds);
            }

            public Station withAddedLine(long lineId) {
                if (lineIds.contains(lineId)) return this;
                List<Long> next = new ArrayList<>(lineIds);
                next.add(lineId);
                return new Station(stationId, name, mapX, mapY, scale, interchange, logoItemId, next);
            }
        }

        public record Connection(long fromStationId, long toStationId, long lineId, int lineWidth, int tactics) {
            public Connection {
                if (lineWidth == 0) lineWidth = 2;
            }

            public Connection(long fromStationId, long toStationId, long lineId) {
                this(fromStationId, toStationId, lineId, 2, 0);
            }
        }

        private final String mapName;
        private final Map<Long, Station> stations = new LinkedHashMap<>();
        private final Map<Long, Line> lines = new LinkedHashMap<>();
        private final List<Connection> connections = new ArrayList<>();

        public StationLineMap(String mapName) {
            this.mapName = Objects.requireNonNull(mapName, "mapName");
        }

        public String mapName() { return mapName; }
        public void addLine(Line line) { lines.put(line.lineId(), Objects.requireNonNull(line)); }
        public void addStation(Station station) { stations.put(station.stationId(), Objects.requireNonNull(station)); }
        public void addLineToStation(long stationId, long lineId) {
            stations.computeIfPresent(stationId, (id, s) -> s.withAddedLine(lineId));
        }

        public void connect(long stationA, long stationB, long lineId) {
            connections.add(new Connection(stationA, stationB, lineId, 2, 0));
        }

        public Optional<Line> line(long id) { return Optional.ofNullable(lines.get(id)); }
        public Line lineOrNull(long id) { return lines.getOrDefault(id, NULL_LINE); }
        public Optional<Station> station(long id) { return Optional.ofNullable(stations.get(id)); }
        public Collection<Line> lines() { return List.copyOf(lines.values()); }
        public Collection<Station> stations() { return List.copyOf(stations.values()); }
        public List<Connection> connections() { return List.copyOf(connections); }

        /**
         * Builds the original HeXie Ticket Vendor Guangzhou Metro Line 1 &amp; Line 2 demonstration map
         * (16 Line 1 stations + 23 Line 2 stations, interchanging at station #9 公园前).
         */
        public static StationLineMap defaultGuangzhouMap() {
            StationLineMap map = new StationLineMap("name");
            float scale = 0.5f;

            // Line 1 (DyeColor.YELLOW textColor = 0xFED83D)
            Line line1 = new Line(100L, "一号线", 0xFED83D);
            map.addLine(line1);
            Object[][] l1 = {
                    {1L, "西朗", 30, 220, true, "minecraft:diamond"},
                    {2L, "坑口", 30, 200, false, "minecraft:sand"},
                    {3L, "花地湾", 30, 180, false, "minecraft:flower_pot"},
                    {4L, "芳村", 30, 160, false, "minecraft:experience_bottle"},
                    {5L, "黄沙", 30, 140, true, "minecraft:sand"},
                    {6L, "长寿路", 30, 120, false, "minecraft:red_candle"},
                    {7L, "陈家祠", 50, 100, true, "minecraft:mojang_banner_pattern"},
                    {8L, "西门口", 70, 100, false, "minecraft:iron_ingot"},
                    {9L, "公园前", 90, 100, true, "minecraft:fishing_rod"},
                    {10L, "农讲所", 110, 100, false, "minecraft:iron_hoe"},
                    {11L, "烈士陵园", 130, 100, false, "minecraft:netherite_ingot"},
                    {12L, "东山口", 150, 100, true, "minecraft:cake"},
                    {13L, "杨箕", 170, 100, true, "minecraft:sheep_spawn_egg"},
                    {14L, "体育西路", 190, 100, true, "minecraft:lava_bucket"},
                    {15L, "体育中心", 210, 80, false, "minecraft:potato"},
                    {16L, "广州东站", 190, 60, true, "minecraft:gold_ingot"}
            };
            for (Object[] row : l1) {
                map.addStation(new Station((Long) row[0], (String) row[1], (Integer) row[2], (Integer) row[3],
                        scale, (Boolean) row[4], (String) row[5], List.of(100L)));
            }
            for (int i = 0; i < l1.length - 1; i++) {
                map.connect((Long) l1[i][0], (Long) l1[i + 1][0], 100L);
            }

            // Line 2
            Line line2 = new Line(200L, "二号线", 0x62AEFF);
            map.addLine(line2);
            Object[][] l2 = {
                    {201L, "嘉禾望岗", 130, -120, true, "minecraft:wheat"},
                    {202L, "黄边", 130, -100, false, "minecraft:smooth_sandstone"},
                    {203L, "江夏", 130, -80, false, "minecraft:quartz_block"},
                    {204L, "萧岗", 110, -60, false, "minecraft:recovery_compass"},
                    {205L, "白云文化广场", 90, -40, false, "minecraft:snowball"},
                    {206L, "白云公园", 90, -20, false, "minecraft:firework_star"},
                    {207L, "飞翔公园", 90, 0, false, "minecraft:coal_block"},
                    {208L, "三元里", 90, 20, false, "minecraft:redstone_ore"},
                    {209L, "广州火车站", 90, 40, true, "minecraft:nether_star"},
                    {210L, "越秀公园", 90, 60, false, "minecraft:beacon"},
                    {211L, "纪念堂", 90, 80, false, "minecraft:bee_nest"},
                    {212L, "海珠广场", 90, 120, true, "minecraft:redstone_lamp"},
                    {213L, "市二宫", 90, 140, false, "minecraft:sandstone_wall"},
                    {214L, "江南西", 90, 160, false, "minecraft:sweet_berries"},
                    {215L, "昌岗", 90, 180, true, "minecraft:crossbow"},
                    {216L, "江泰路", 110, 200, false, "minecraft:copper_ingot"},
                    {217L, "东晓南", 130, 200, false, "minecraft:stone_axe"},
                    {218L, "南洲", 150, 200, false, "minecraft:compass"},
                    {219L, "洛溪", 170, 200, false, "minecraft:lantern"},
                    {220L, "南浦", 190, 200, false, "minecraft:sea_lantern"},
                    {221L, "会江", 210, 200, false, "minecraft:sea_pickle"},
                    {222L, "石壁", 230, 200, true, "minecraft:dripstone_block"},
                    {223L, "广州南站", 250, 200, true, "minecraft:emerald"}
            };
            for (Object[] row : l2) {
                map.addStation(new Station((Long) row[0], (String) row[1], (Integer) row[2], (Integer) row[3],
                        scale, (Boolean) row[4], (String) row[5], List.of(200L)));
            }
            map.addLineToStation(9L, 200L);
            for (int i = 0; i < 10; i++) {
                map.connect((Long) l2[i][0], (Long) l2[i + 1][0], 200L);
            }
            map.connect(211L, 9L, 200L);
            map.connect(9L, 212L, 200L);
            for (int i = 11; i < l2.length - 1; i++) {
                map.connect((Long) l2[i][0], (Long) l2[i + 1][0], 200L);
            }
            return map;
        }
    }
}
