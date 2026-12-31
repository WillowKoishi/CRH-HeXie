package willow.train.hexie.itrains;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.PartCatalog;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.freeplace.LuggageRack;
import willow.train.hexie.custom.freeplace.RackMount;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad;
import willow.train.hexie.custom.sticker.WindowMechanics;
import willow.train.hexie.itrains.CabinPattern.Bay;
import willow.train.hexie.itrains.CabinPattern.Interval;
import willow.train.hexie.itrains.CabinPattern.Racks;
import willow.train.hexie.itrains.CabinPattern.Range;
import willow.train.hexie.itrains.CabinPattern.Seating;
import willow.train.hexie.itrains.ITrains3DStageState.StageCell;
import willow.train.hexie.itrains.ITrains3DStageState.StageScene;

/** Materializes window-relative rules against the real carriage surfaces. Independent of the
 * preview's cutaway and camera. No occupant, inventory or cargo data enters an edit. */
public final class ITrainsCabinLayout {
    public enum Problem {
        WALL, FLOOR, SPACE, AISLE, DOOR, WINDOW, CARGO, RUN, ANCHOR;
        public String key() { return name().toLowerCase(java.util.Locale.ROOT); }
    }

    public record Placement(Cell anchor, FreePlaceConfig pose, Problem problem, Problem warning) {}

    private static final double EPS = 1e-5;
    private static final double AISLE_HALF = .30;
    private final boolean alongX;
    private final Vec center;
    private final Map<Cell, StageCell> cells;
    private record Obstacle(Cell owner, AABB box) {}
    private final Map<Integer, List<Obstacle>> geometry = new HashMap<>();
    private final BiFunction<Cell, Face, List<SurfaceQuad>> surfaces;
    private final List<Rail> neighbours = new ArrayList<>();
    private final List<StickerEntry> installed;
    private int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;

    private record Rail(Vec center, Face front, RackProfile profile) {}
    private record Floor(int cell, double top) {}
    private record Lane(int wall, int deck) {}

    public ITrainsCabinLayout(StageScene scene, Map<Cell, StageCell> cells) {
        this(scene, cells, (wall, face) -> List.of());
    }

    public ITrainsCabinLayout(StageScene scene, Map<Cell, StageCell> cells,
                              BiFunction<Cell, Face, List<SurfaceQuad>> surfaces) {
        this.surfaces = surfaces;
        alongX = scene.alongX();
        center = new Vec(scene.centerX(), scene.centerY(), scene.centerZ());
        this.cells = cells;
        for (StageCell item : cells.values()) {
            Cell cell = item.localCell();
            int index = alongX ? cell.x() : cell.z();
            lo = Math.min(lo, index);
            hi = Math.max(hi, index);
            if (item.payload() instanceof FreePlaceCellData data) {
                FreePlaceConfig cfg = FreePlaceConfig.fromCellData(item.blockId(), data);
                if (ITrainsRackLayout.isRack(cfg)) {
                    neighbours.add(new Rail(new Vec(cell.x() + .5 + cfg.offsetX(), cell.y() + .5 + cfg.offsetY(),
                            cell.z() + .5 + cfg.offsetZ()), ITrainsRackLayout.front(cfg), cfg.rackProfile()));
                }
                bounds(cell, cfg).forEach(box -> addShape(cell, box));
            } else {
                for (var box : item.localShapeBoxes()) addShape(cell, translate(cell, box));
            }
        }
        installed = scene.stickers().stream().map(ITrains3DStageState.StageSticker::entry)
                .filter(e -> e.mode() == StickerMode.WINDOW).toList();
    }

    private void addShape(Cell owner, AABB box) {
        int min = grid(u(box.min())), max = grid(u(box.max()) - EPS);
        var obstacle = new Obstacle(owner, box);
        for (int x = min; x <= max; x++) geometry.computeIfAbsent(x, key -> new ArrayList<>()).add(obstacle);
    }

    private double u(Vec v) { return alongX ? v.x() : v.z(); }
    private double w(Vec v) { return alongX ? v.z() : v.x(); }
    private int w(Cell c) { return alongX ? c.z() : c.x(); }
    private Vec point(double x, double y, double z) { return alongX ? new Vec(x,y,z) : new Vec(z,y,x); }
    private Cell at(int x, int y, int z) { return alongX ? new Cell(x,y,z) : new Cell(z,y,x); }
    private static int grid(double v) { return (int) Math.floor(v); }
    private static boolean door(StageCell c) { return c != null && c.blockId().path().contains("door"); }
    private static boolean support(StageCell c) {
        return c != null && ITrainsRackLayout.support(c.blockId(), c.isFreePlace()) && !c.localShapeBoxes().isEmpty();
    }

    private static AABB translate(Cell c, AABB b) {
        var p = new Vec(c.x(), c.y(), c.z());
        return new AABB(b.min().add(p), b.max().add(p));
    }

    /** The legacy selection boxes omit the arms and backrest. The sloping top of a
     * soft seat reaches past its rear edge but leaves room for the next row in front. */
    private static List<AABB> bounds(Cell anchor, FreePlaceConfig cfg) {
        if (cfg.model() == FreePlaceModel.SOFT_SEAT) {
            return List.of(translate(anchor, cfg.transformedBounds(new AABB(0,0,0,1,13.0/16,14.0/16))),
                    translate(anchor, cfg.transformedBounds(new AABB(1.5/16,13.0/16,7.0/16,14.5/16,22.5/16,17.5/16))));
        }
        AABB actual = cfg.model() == FreePlaceModel.HARD_SEAT ? new AABB(0,0,0,1,23.0/16,1) : cfg.bounds();
        return List.of(translate(anchor, cfg.transformedBounds(actual)));
    }

    private static boolean crosses(AABB a, AABB b) {
        return a.minX() + EPS < b.maxX() && a.maxX() - EPS > b.minX()
                && a.minY() + EPS < b.maxY() && a.maxY() - EPS > b.minY()
                && a.minZ() + EPS < b.maxZ() && a.maxZ() - EPS > b.minZ();
    }

    private boolean overlaps(AABB box, Wall mount, double height) {
        int max = grid(u(box.max()) - EPS);
        for (int x = grid(u(box.min())); x <= max; x++) {
            for (var obstacle : geometry.getOrDefault(x, List.of())) {
                if (!crosses(box, obstacle.box())) continue;
                if (mount != null && mount.clearsSkin(box, height, obstacle)) continue;
                return true;
            }
        }
        return false;
    }

    private Bay bay(StickerEntry e) {
        var p = e.window();
        Vec mid = StickerPlaneMath.unproject(e.anchorCell(), e.facing(), p.offsetU(), p.offsetV(), 0);
        double top = mid.y() + p.height() / 2;
        // An upper leaf rotates down from its closed maximum. The rescue leaf can travel
        // past horizontal, rising above the fixed half at its 140 degree stop.
        double clear = top;
        if (p.motion().style() == Style.INWARD_TILT && p.motion().reversed()) {
            double height = WindowMechanics.netHeight(p), lever = height * p.motion().hinge();
            double hinge = mid.y() - height / 2 + lever;
            clear = Math.max(clear, hinge - lever * Math.cos(Math.toRadians(140)) + .05);
        }
        return new Bay(u(mid), p.width(), mid.y() - p.height() / 2, top, clear);
    }

    /** At most limit+1 candidates, so an over-limit drag never builds an unbounded draft. */
    public List<Placement> arrange(List<StickerEntry> windows, Seating seats, Racks racks, double step, int limit) {
        return arrange(windows, List.of(), seats, racks, racks,
                windows.isEmpty() ? null : windows.get(0).anchorCell(), step, limit);
    }

    public List<Placement> arrange(List<StickerEntry> windows, List<StickerEntry> omitted,
                                   Seating seats, Racks racks, Racks opposite,
                                   Cell firstAnchor, double step, int limit) {
        if (windows.isEmpty() || seats == null && racks == null || cells.isEmpty()) return List.of();
        Map<Lane, Wall> sides = new LinkedHashMap<>();
        var selected = new HashSet<java.util.UUID>();
        for (var e : windows) {
            if (e.mode() != StickerMode.WINDOW || !selected.add(e.id())) continue;
            if ((alongX ? e.facing().dz() : e.facing().dx()) == 0) continue;
            Bay pane = bay(e);
            sides.computeIfAbsent(lane(e, pane), key -> new Wall(key.wall())).windows.add(pane);
        }
        if (sides.isEmpty()) {
            var anchor = windows.get(0).anchorCell();
            return List.of(new Placement(anchor, seats != null ? FreePlaceConfig.DEFAULT :
                    FreePlaceConfig.DEFAULT.withModel(FreePlaceModel.LUGGAGE_RACK.id()).withRackProfile(racks.profile()),
                    Problem.WALL, null));
        }
        for (var e : installed) {
            if (selected.contains(e.id())) continue;
            Bay pane = bay(e);
            var wall = sides.get(lane(e, pane));
            if (wall != null) wall.avoid.add(pane);
        }
        // A skipped pane is not a double-width bay. Never centre a hard seat on the
        // rejected window or continue the default window rack run straight through it.
        for (var e : omitted) {
            Bay pane = bay(e);
            var wall = sides.get(lane(e, pane));
            if (wall != null) wall.gaps.add(pane.along());
        }
        var plan = new Draft(limit, step);
        for (var wall : sides.values()) {
            wall.prepare();
            if (seats != null) wall.seats(plan, seats);
        }
        if (racks != null) {
            int primarySide = w(firstAnchor) + .5 < w(center) ? 1 : -1;
            for (var wall : sides.values()) {
                wall.racks(plan, wall.inward == primarySide || opposite == null ? racks : opposite);
            }
        }
        return List.copyOf(plan.placements);
    }

    private Lane lane(StickerEntry e, Bay pane) {
        int side = w(e.anchorCell());
        int column = side + (side + .5 < w(center) ? 1 : -1);
        Floor floor = floorAt(column, pane.along(), pane.bottom());
        return new Lane(side, floor == null ? grid(pane.bottom()) - 1 : floor.cell());
    }

    /** The upper and lower decks can share both the same wall plane and the same
     * longitudinal coordinates. Resolve the supporting floor under each window first. */
    private Floor floorAt(int column, double x, double sill) {
        for (int y = grid(sill); y >= grid(sill) - 5; y--) {
            var cell = cells.get(at(grid(x), y, column));
            if (!support(cell) || cell.isBogey()) continue;
            double top = Double.NEGATIVE_INFINITY;
            for (var b : cell.localShapeBoxes()) {
                if (u(b.min()) > x - grid(x) + EPS || u(b.max()) < x - grid(x) - EPS
                        || w(b.min()) > .5 + EPS || w(b.max()) < .5 - EPS) continue;
                top = Math.max(top, y + b.maxY());
            }
            if (top <= sill + EPS && Double.isFinite(top)) return new Floor(y, top);
        }
        return null;
    }

    private final class Draft {
        final List<Placement> placements = new ArrayList<>();
        final List<AABB> planned = new ArrayList<>();
        final Set<Cell> anchors = new HashSet<>();
        final int limit, direction;
        final double pitch;

        Draft(int limit, double step) {
            this.limit = limit;
            direction = step < 0 ? -1 : 1;
            pitch = Math.abs(step);
        }
        boolean full() { return placements.size() > limit; }
        boolean free(Cell c) { return !cells.containsKey(c) && !anchors.contains(c); }

        boolean obstructed(AABB box) {
            return obstructed(box, null, 0);
        }

        boolean obstructed(AABB box, Wall mount, double height) {
            return overlaps(box, mount, height) || planned.stream().anyMatch(other -> crosses(box, other));
        }

        Placement inspect(Cell c, FreePlaceConfig pose, Problem issue, Problem warning) {
            return inspect(c, pose, issue, warning, null);
        }

        Placement inspect(Cell c, FreePlaceConfig pose, Problem issue, Problem warning, Wall mount) {
            if (issue == null && !free(c)) issue = Problem.ANCHOR;
            if (issue == null) {
                for (var body : bounds(c, pose)) {
                    if (u(body.min()) + EPS < lo || u(body.max()) - EPS > hi + 1
                            || obstructed(body, mount, c.y() + .5 + pose.offsetY())) {
                        issue = ITrainsRackLayout.isRack(pose) ? Problem.CARGO : Problem.SPACE;
                        break;
                    }
                }
            }
            if (issue == null && warning == null && ITrainsRackLayout.isRack(pose)
                    && (obstructed(translate(c, LuggageRack.itemBounds(pose, true)))
                    || obstructed(translate(c, LuggageRack.itemBounds(pose, false))))) warning = Problem.CARGO;
            return new Placement(c, pose, issue, warning);
        }

        void add(Placement placement) {
            if (full()) return;
            placements.add(placement);
            if (placement.problem() == null) {
                anchors.add(placement.anchor());
                planned.addAll(bounds(placement.anchor(), placement.pose()));
            }
        }
    }

    private final class Wall {
        final int wall, inward, aisle;
        final Face front;
        final List<Bay> windows = new ArrayList<>(), avoid = new ArrayList<>();
        final List<Double> gaps = new ArrayList<>();
        final List<List<Bay>> groups = new ArrayList<>();
        Interval span;
        double sill;
        int row;

        Wall(int wall) {
            this.wall = wall;
            inward = wall + .5 < w(center) ? 1 : -1;
            aisle = wall + inward;
            front = alongX ? (inward > 0 ? Face.SOUTH : Face.NORTH) : (inward > 0 ? Face.EAST : Face.WEST);
        }

        void prepare() {
            windows.sort(Comparator.comparingDouble(Bay::along));
            int from = 0;
            for (int i = 1; i < windows.size(); i++) {
                double left = windows.get(i-1).along(), right = windows.get(i).along();
                if (gaps.stream().anyMatch(x -> x > left && x < right)) {
                    groups.add(windows.subList(from, i));
                    from = i;
                }
            }
            groups.add(windows.subList(from, windows.size()));
            span = extent(windows);
            sill = windows.stream().mapToDouble(Bay::bottom).min().orElseThrow();
            var first = windows.get(0);
            row = grid((first.top() + first.bottom()) / 2);
            avoid.addAll(windows);
        }

        Interval extent(List<Bay> panes) {
            var first = panes.get(0);
            var last = panes.get(panes.size() - 1);
            return new Interval(first.along() - first.width() / 2, last.along() + last.width() / 2);
        }

        /** Only a top face at this longitudinal coordinate can support a seat. The owner
         * stays above its floor even when the visible seat extends into a recessed panel. */
        Floor floor(double x) {
            return floorAt(aisle, x, sill);
        }

        boolean doorAt(int x) {
            for (int y = row - 1; y <= row + 1; y++)
                if (door(cells.get(at(x,y,wall))) || door(cells.get(at(x,y,aisle)))) return true;
            return false;
        }

        double inner(double x, double y) {
            var cell = cells.get(at(grid(x), grid(y), wall));
            if (!support(cell)) return Double.NaN;
            double edge = Double.NEGATIVE_INFINITY;
            for (var b : cell.localShapeBoxes()) {
                if (u(b.min()) > x - grid(x) + EPS || u(b.max()) < x - grid(x) - EPS
                        || b.minY() > y - grid(y) + EPS || b.maxY() < y - grid(y) - EPS) continue;
                edge = Math.max(edge, inward > 0 ? w(b.max()) : -w(b.min()));
            }
            return wall + inward * edge;
        }

        double rackEdge(double x, double y) {
            var pos = at(grid(x), grid(y), wall);
            var panel = cells.get(pos);
            if (panel == null) {
                // A 25G eave belongs to the air column inboard of the wall. Require a
                // real panel below for the owner and a real roof face at this height.
                if (!support(cells.get(at(grid(x), grid(y)-1, wall)))) return Double.NaN;
                var roof = cells.get(at(grid(x), grid(y), aisle));
                if (roof == null || roof.extension() != PartCatalog.Extension.ROOF) return Double.NaN;
            } else if (!ITrainsRackLayout.support(panel.blockId(), panel.isFreePlace())) return Double.NaN;
            var faces = surfaces.apply(pos, front);
            if (faces.isEmpty()) return inner(x, y);
            var contact = RackMount.contact(pos, front, point(x, y, wall + .5), faces);
            return contact == null ? Double.NaN : w(contact);
        }

        // Only the supporting panel's coarse box can be superseded by its measured
        // skin. Other walls, seats, door frames, cargo and planned members still block.
        boolean clearsSkin(AABB body, double height, Obstacle obstacle) {
            Cell pos = obstacle.owner();
            var cell = cells.get(pos);
            if (!support(cell) || w(pos) != wall
                    && !(w(pos) == aisle && cell.extension() == PartCatalog.Extension.ROOF)) return false;
            double left = Math.max(u(body.min()), u(obstacle.box().min()));
            double right = Math.min(u(body.max()), u(obstacle.box().max()));
            var faces = surfaces.apply(pos, front);
            var skin = RackMount.contact(pos, front, point((left + right) * .5, height, wall + .5), faces);
            if (skin == null) return false;
            return inward > 0 ? w(body.min()) + EPS >= w(skin) : w(body.max()) - EPS <= w(skin);
        }

        void seats(Draft plan, Seating layout) {
            var part = CabinPattern.seats(layout);
            for (var group : groups) {
                for (var station : part.rule().stations(group, extent(group), plan.pitch, plan.direction)) {
                    if (plan.full()) return;
                    seat(plan, layout, part.model(), station);
                }
            }
        }

        void seat(Draft plan, Seating layout, FreePlaceModel model, CabinPattern.Station station) {
            double x = station.along();
            Floor floor = floor(x);
            int y = floor == null ? grid(sill) : floor.cell() + 1;
            double bottom = (floor == null ? y : floor.top()) + layout.lift();
            double edge = inner(x, row + .5);
            double across = (Double.isFinite(edge) ? edge : wall + .5) + inward * (.5 + layout.fromWall());
            var p = point(x, bottom, across);
            var anchor = at(grid(x), y, aisle);
            Problem issue = null;
            if (doorAt(grid(x))) issue = Problem.DOOR;
            else if (floor == null) issue = Problem.FLOOR;
            else if (!Double.isFinite(edge)) issue = Problem.WALL;
            else if ((w(center) - across) * inward < .5 + AISLE_HALF - EPS) issue = Problem.AISLE;
            // When two seats straddle a grid line they can share a prospective anchor.
            // Use the nearest free supported cell, leaving the visual pose untouched.
            if (issue == null && !plan.free(anchor)) {
                int first = x - grid(x) < .5 ? -1 : 1;
                for (int offset : new int[] {first, -first}) {
                    int col = grid(x) + offset;
                    var other = at(col, y, aisle);
                    var support = floor(col + .5);
                    if (plan.free(other) && !doorAt(col) && support != null && support.cell() == y - 1
                            && Math.abs(support.top() - floor.top()) < EPS) {
                        anchor = other;
                        break;
                    }
                }
            }
            Face facing = alongX ? Face.EAST : Face.SOUTH;
            float yaw = FreePlaceConfig.initialYawForPlacement(station.direction() > 0 ? facing : facing.opposite(), null);
            var pose = FreePlaceConfig.DEFAULT.withModel(model.id()).withRotation(yaw, 0, 0);
            var relative = p.sub(new Vec(anchor.x() + .5, y, anchor.z() + .5));
            if (!allowed(relative)) issue = Problem.ANCHOR;
            plan.add(plan.inspect(anchor, offset(pose, relative), issue, null));
        }

        /** Door columns and cross partitions split a run even if a lintel exists higher up. */
        boolean open(int x) {
            if (doorAt(x) || !support(cells.get(at(x, row, wall)))) return false;
            var inside = cells.get(at(x, row, aisle));
            if (inside == null || inside.isFreePlace()) return true;
            for (var box : inside.localShapeBoxes()) {
                if (box.maxY() - box.minY() >= .75 && w(box.max()) - w(box.min()) >= .5) return false;
            }
            return true;
        }

        List<Interval> runs(Racks layout, int d) {
            var spans = new ArrayList<Interval>();
            if (layout.range() == Range.WINDOWS) {
                for (var group : groups) clip(spans, extent(group));
                return spans;
            }
            double a = span.min(), b = span.max();
            if (layout.range() == Range.CABIN) {
                a = grid(a);
                b = Math.ceil(b);
                while (a > lo && open((int)a - 1)) a--;
                while (b < hi + 1 && open((int)b)) b++;
            } else if (layout.range() == Range.CUSTOM) {
                a -= d > 0 ? layout.start() : layout.end();
                b += d > 0 ? layout.end() : layout.start();
            }
            clip(spans, new Interval(a, b));
            return spans;
        }

        void clip(List<Interval> spans, Interval extent) {
            double a = Math.max(extent.min(), lo), b = Math.min(extent.max(), hi + 1);
            double left = a;
            for (int x = grid(a); x < b - EPS; x++) {
                if (!open(x)) {
                    if (left < x - EPS) spans.add(new Interval(left, x));
                    left = x + 1;
                }
            }
            if (left < b - EPS) spans.add(new Interval(left, b));
        }

        double minDeck(Interval range, double gap) {
            double min = Double.NEGATIVE_INFINITY;
            for (var bay : avoid) {
                if (bay.along() + bay.width() / 2 <= range.min() + EPS
                        || bay.along() - bay.width() / 2 >= range.max() - EPS) continue;
                min = Math.max(min, Math.max(bay.top() + gap, bay.clearTop()) + RackProfile.THICKNESS);
            }
            return min;
        }

        /** Use the underside of each level's real ceiling, including fractional deck
         * thickness. Tall seats, existing racks and luggage aren't part of the shell. */
        boolean lowCeiling(Interval range, double floor) {
            for (int x = grid(range.min()); x <= grid(range.max() - EPS); x++) {
                for (int y = grid(floor + Racks.DUPLEX_HEIGHT); y <= grid(floor + 2.25); y++) {
                    var c = cells.get(at(x, y, aisle));
                    if (!support(c)) continue;
                    for (var box : c.localShapeBoxes()) {
                        double ceiling = y + box.minY() - floor;
                        if (ceiling >= Racks.DUPLEX_HEIGHT && ceiling < 2.25
                                && w(box.min()) <= .5 && w(box.max()) >= .5) return true;
                    }
                }
            }
            return false;
        }

        double height(Racks layout, Interval range, Floor floor) {
            double base = floor == null ? Math.floor(sill) : floor.top();
            if (!layout.automatic()) return base + layout.height();
            double nominal = base + layout.defaultHeight(lowCeiling(range, base));
            // A positive clearance explicitly requests alignment to the tops of the
            // selected windows. Zero uses the floor reference, even with tall sashes.
            if (layout.gap() == 0) return nominal;
            double requested = minDeck(range, layout.gap());
            return Double.isFinite(requested) ? requested : nominal;
        }

        void racks(Draft plan, Racks layout) {
            var part = CabinPattern.racks(layout);
            int before = plan.placements.size();
            for (var range : runs(layout, plan.direction)) {
                if (plan.full()) return;
                var floor = floor((range.min() + range.max()) / 2);
                double y = height(layout, range, floor);
                var positions = part.rule().stations(windows, range, plan.pitch, plan.direction);
                if (positions.isEmpty()) continue;
                double first = positions.get(0).along(), last = positions.get(positions.size()-1).along();
                double dx = 0, distance = .25 + EPS;
                if (layout.snap()) {
                    // Shift the whole run together. Never snap individual segments into gaps.
                    double originalY = y;
                    for (var rail : neighbours) {
                        if (rail.front() != front || !rail.profile().equals(layout.profile())) continue;
                        double s = u(rail.center()), t = s < first ? s + 1 - first : s - 1 - last;
                        double dy = rail.center().y() - originalY;
                        double score = t*t + dy*dy;
                        if (score >= distance || first + t - .5 < range.min() - EPS || last + t + .5 > range.max() + EPS
                                || !layout.automatic() && Math.abs(dy) > EPS
                                || rail.center().y() < Math.min(originalY, minDeck(range, 0)) - EPS) continue;
                        double face = rackEdge(first + t, rail.center().y());
                        if (!Double.isFinite(face) || Math.abs(w(rail.center()) - face - inward*(.5 + layout.fromWall())) > EPS)
                            continue;
                        distance = score;
                        dx = t;
                        y = rail.center().y();
                    }
                }
                if (layout.automatic()) y = fitHeight(plan, layout, positions, range, dx, y);
                for (var station : positions) {
                    if (plan.full()) return;
                    double x = station.along() + dx;
                    plan.add(rack(plan, layout, x, y, !layout.automatic() && floor == null ? Problem.FLOOR : null));
                }
            }
            if (plan.placements.size() == before && !plan.full()) {
                plan.add(rack(plan, layout, windows.get(0).along(), minDeck(span, layout.gap()), Problem.RUN));
            }
        }

        /** Short upper decks need a lower rail. Keep the row level, prefer a clear cargo
         * envelope, and allow limited clearance over an otherwise usable window. */
        double fitHeight(Draft plan, Racks layout, List<CabinPattern.Station> positions, Interval range,
                         double dx, double desired) {
            double lowest = windows.stream().filter(b -> b.along() + b.width() / 2 > range.min()
                    && b.along() - b.width() / 2 < range.max()).mapToDouble(Bay::top).max()
                    .orElseGet(() -> windows.stream().mapToDouble(Bay::top).max().orElseThrow()) - .0625;
            lowest = Math.min(desired, lowest);
            int best = Integer.MAX_VALUE;
            double selected = desired;
            for (double candidate = desired; candidate >= lowest - EPS; candidate = Math.max(lowest, candidate - .0625)) {
                int cost = 0;
                for (var station : positions) {
                    var p = rack(plan, layout, station.along() + dx, candidate, null);
                    if (p.problem() != null) cost += positions.size() + 1;
                    else if (p.warning() != null) cost++;
                    if (cost >= best) break;
                }
                if (cost < best) {
                    best = cost;
                    selected = candidate;
                }
                if (best == 0 || candidate <= lowest + EPS) break;
            }
            return selected;
        }

        Placement rack(Draft plan, Racks layout, double x, double y, Problem issue) {
            int col = grid(x), h = grid(y);
            double edge = rackEdge(x, y);
            if (Double.isFinite(edge) && !cells.containsKey(at(col, h, wall))) h--;
            // The deck may sit just above the top edge of a side panel under a curved roof.
            if (!Double.isFinite(edge) && y - h < .125 + EPS) {
                edge = rackEdge(x, h - EPS);
                if (Double.isFinite(edge)) {
                    h--;
                    var pos = at(col, h, wall);
                    var skin = RackMount.contact(pos, front, point(x, y, edge), surfaces.apply(pos, front));
                    if (skin != null) edge = w(skin);
                }
            }
            if (issue == null && !Double.isFinite(edge)) issue = Problem.WALL;
            if (!Double.isFinite(edge)) edge = wall + .5;
            var anchor = at(col, h, aisle);
            var pose = FreePlaceConfig.DEFAULT.withModel(FreePlaceModel.LUGGAGE_RACK.id())
                    .withRotation(FreePlaceConfig.initialYawForPlacement(front, null), 0, 0)
                    .withRackProfile(layout.profile());
            // A thin wall may share its one air column with an opposite row. The alternate
            // owner must still have adjacent wall support and be distinct from any seat.
            if (issue == null && !plan.free(anchor)) {
                for (int delta : new int[] {-1, 1}) {
                    var other = at(col, h + delta, aisle);
                    if (plan.free(other) && support(cells.get(at(col, h + delta, wall)))) {
                        anchor = other;
                        break;
                    }
                }
            }
            double across = edge + inward * (.5 + layout.fromWall());
            var target = point(x, y, across);
            var relative = target.sub(new Vec(anchor.x() + .5, anchor.y() + .5, anchor.z() + .5));
            if (issue == null && !allowed(relative)) issue = Problem.ANCHOR;
            Problem warning = y + EPS < minDeck(new Interval(x-.5, x+.5), 0) ? Problem.WINDOW : null;
            double depth = layout.profile().depth();
            if (warning == null && (w(center) - edge) * inward - layout.fromWall() < depth + AISLE_HALF - EPS)
                warning = Problem.AISLE;
            return plan.inspect(anchor, offset(pose, relative), issue, warning, this);
        }
    }

    private static boolean allowed(Vec p) {
        return Math.abs(p.x()) <= FreePlaceConfig.MAX_OFFSET && Math.abs(p.y()) <= FreePlaceConfig.MAX_OFFSET
                && Math.abs(p.z()) <= FreePlaceConfig.MAX_OFFSET;
    }

    private static FreePlaceConfig offset(FreePlaceConfig pose, Vec relative) {
        return pose.withOffset((float) relative.x(), (float) relative.y(), (float) relative.z());
    }
}
