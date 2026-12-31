package willow.train.hexie.itrains;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.geometry.PackShapeCatalog;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad;
import willow.train.hexie.custom.sticker.WindowMechanics;
import willow.train.hexie.itrains.CabinPattern.Align;
import willow.train.hexie.itrains.CabinPattern.Facing;
import willow.train.hexie.itrains.CabinPattern.Range;
import willow.train.hexie.itrains.CabinPattern.Racks;
import willow.train.hexie.itrains.CabinPattern.Seating;
import willow.train.hexie.itrains.ITrains3DStageState.StageCell;
import willow.train.hexie.itrains.ITrains3DStageState.StageScene;
import willow.train.hexie.itrains.ITrainsCabinLayout.Placement;
import willow.train.hexie.itrains.ITrainsCabinLayout.Problem;

/** Uses the real 2/16 panel shape on both axes. No Minecraft client or level required. */
public final class ITrainsCabinLayoutTest {
    private static final Seating HARD = new Seating(false, true, true, false, Facing.FORWARD, 1, 0, 0, 0);
    private static final Racks RACK = new Racks(Range.WINDOWS, Align.CENTER, true, true, 2.25, .125, 0, 0, 0);
    private static final AABB FULL = new AABB(0,0,0,1,1,1);
    private final Map<Cell, StageCell> cells = new HashMap<>();
    private final List<StickerEntry> windows = new ArrayList<>();
    private final boolean axis;

    private static void check(boolean ok, Object detail) {
        if (!ok) throw new AssertionError(detail);
    }

    private Cell cell(int x, int y, int z) { return axis ? new Cell(x,y,z) : new Cell(z,y,x); }
    private int col(Cell c) { return axis ? c.x() : c.z(); }
    private void put(int x, int y, int z, String name, List<AABB> shape) {
        var c = cell(x,y,z);
        cells.put(c, new StageCell(c, BlockId.hexie(name), Map.of(), c, null,
                z == 0 || z == 4, shape, List.of(), null, null));
    }

    private ITrainsCabinLayoutTest(boolean axis, boolean duplex, double spacing) {
        this(axis, duplex, spacing, .034, .043);
    }

    private ITrainsCabinLayoutTest(boolean axis, boolean duplex, double spacing, double lower, double upper) {
        this.axis = axis;
        for (int deck = 0; deck < (duplex ? 2 : 1); deck++) {
            int base = deck * 3;
            int height = duplex ? 3 : 4;
            for (int x = 0; x < 10; x++) {
                for (int z = 1; z <= 3; z++) {
                    if (deck == 0) put(x,0,z,"floor", List.of(FULL));
                    double from = !duplex ? 0 : deck == 0 ? lower : upper;
                    put(x,base + height,z,"floor", List.of(new AABB(0,from,0,1,1,1)));
                }
            }
            for (int z : new int[]{0,4}) {
                Face outward = axis ? Face.NORTH : Face.WEST;
                if (z > 0) outward = outward.opposite();
                for (int x = 0; x < 10; x++) {
                    for (int y = 1; y <= height; y++) put(x, base + y, z, "panel",
                            PackShapeCatalog.builtin(PackShapeCatalog.BuiltinShape.PANEL_THIN, outward.opposite()));
                }
                for (int i = 0; i < 4; i++) {
                    double x = 5 + (i - 1.5) * spacing;
                    Cell anchor = cell((int)x, base + 2, z);
                    var point = axis ? new Vec(x,base + 2.3,z) : new Vec(z,base + 2.3,x);
                    var uv = StickerPlaneMath.project(anchor, outward, point);
                    var w = WindowMechanics.defaults(Style.INWARD_TILT).withSize(1.334f, 1.084f)
                            .withOffset((float)uv.u(), (float)uv.v());
                    windows.add(new StickerEntry(UUID.randomUUID(), anchor, outward, StickerMode.WINDOW,
                            w, DecalParams.DEFAULT, 1));
                }
            }
        }
    }

    private void profiles(boolean duplex) {
        var standard = new Racks(Range.WINDOWS, Align.CENTER, true, false, 1.935, 0, 0, 0, 0, RackProfile.STANDARD);
        var tilted = new Racks(Range.WINDOWS, Align.CENTER, true, false, 1.935, 0, 0, 0, 0, RackProfile.DUPLEX);
        var plan = scene().arrange(windows, List.of(), HARD, standard, tilted, windows.get(0).anchorCell(), 1.8, 256);
        int total = 0;
        for (var item : plan) {
            check(item.problem() == null, item);
            if (!ITrainsRackLayout.isRack(item.pose())) continue;
            total++;
            boolean other = (axis ? item.anchor().z() : item.anchor().x()) > 2;
            var expected = other ? RackProfile.DUPLEX : RackProfile.STANDARD;
            check(item.pose().rackProfile().equals(expected), "wrong side's profile");
            double y = item.anchor().y() + .5 + item.pose().offsetY();
            double base = y < 4 ? 1 : 4;
            check(Math.abs(y - base - (duplex || other ? 1.55 : 1.935)) < 1e-5, item);
            var box = item.pose().transformedModelBounds();
            check(Math.abs((axis ? box.maxZ() - box.minZ() : box.maxX() - box.minX()) - expected.depth()) < 1e-5,
                    "profile depth");
        }
        check(total == (duplex ? 24 : 12), total);
        var wide = new RackProfile(.61f, 8f, .3f);
        var manual = new Racks(Range.WINDOWS, Align.CENTER, false, false, 1.67, 0, .06, 0, 0, wide);
        var one = scene().arrange(windows.subList(0,1), null, manual, 1.8, 256).get(0);
        check(one.problem() == null && one.pose().rackProfile().equals(wide), one);
        check(Math.abs(one.anchor().y() + .5 + one.pose().offsetY() - 2.67) < 1e-5, "manual height");
        var flat = new Racks(Range.WINDOWS, Align.CENTER, false, false, 1.67, 0, .06, 0, 0, RackProfile.FLAT);
        var other = scene().arrange(windows.subList(0,1), null, flat, 1.8, 256).get(0);
        check(other.problem() == null && other.pose().rackProfile().equals(RackProfile.FLAT), other);
        check(one.anchor().equals(other.anchor()) && one.pose().offsetZ() == other.pose().offsetZ()
                && one.pose().offsetX() == other.pose().offsetX(), "changing width moved the wall edge");
    }

    private ITrainsCabinLayout scene() {
        var scene = new StageScene(null,axis ? 5 : 2.5,3,axis ? 2.5 : 5,axis,List.copyOf(cells.values()),List.of());
        return new ITrainsCabinLayout(scene, cells);
    }

    private void skinDepth() {
        // Full collision blocks hide two different recessed inner skins. The rear
        // rail on each side must follow the mesh plus the requested stand-off.
        for (int x=0; x<10; x++) for (int z : new int[]{0,4}) put(x,2,z,"panel",List.of(FULL));
        var scene = new StageScene(null,axis ? 5 : 2.5,3,axis ? 2.5 : 5,axis,List.copyOf(cells.values()),List.of());
        var layout = new ITrainsCabinLayout(scene, cells, (wall, face) -> {
            Vec n = StickerPlaneMath.outward(face);
            Vec u = new Vec(n.z(),0,-n.x()).scale(.5), v = new Vec(0,.5,0);
            double depth = n.x()+n.z() > 0 ? -.18 : -.23;
            Vec c = StickerPlaneMath.faceCenter(wall, face).add(n.scale(depth));
            return List.of(new SurfaceQuad(c.sub(u).sub(v), c.add(u).sub(v), c.add(u).add(v), c.sub(u).add(v), n, depth));
        });
        var racks = new Racks(Range.WINDOWS, Align.CENTER, false, false, 1.85, 0, .03, 0, 0);
        var plan = layout.arrange(windows, null, racks, 1.8, 256);
        check(plan.size() == 12, plan);
        for (var p : plan) {
            check(p.problem() == null, p);
            double offset = axis ? p.pose().offsetZ() : p.pose().offsetX();
            boolean other = (axis ? p.anchor().z() : p.anchor().x()) > 2;
            check(Math.abs(offset - (other ? .20 : -.15)) < 1e-5, p);
        }
    }

    private void regular(double pitch, int n) {
        var plan = scene().arrange(windows, HARD, RACK, pitch, 256);
        check(plan.size() == 10 + 2*n, plan.size());
        var owners = new HashSet<Cell>();
        for (int i = 0; i < plan.size(); i++) {
            Placement p = plan.get(i);
            check(p.problem() == null && p.warning() == null, p);
            check(owners.add(p.anchor()), "duplicate placement");
            check((p.pose().model() == FreePlaceModel.HARD_SEAT) == (i < 10), p);
            if (i < 10) {
                check(p.pose().seatLocalPositions().size() == 4, p);
                double actual = col(p.anchor()) + .5 + (axis ? p.pose().offsetX() : p.pose().offsetZ());
                check(Math.abs(actual - (5 + pitch * (i%5 - 2))) < 1e-5, actual);
            } else {
                check(ITrainsRackLayout.isRack(p.pose()), p);
                check(Math.abs(Math.abs(axis ? p.pose().offsetZ() : p.pose().offsetX()) - .0625) < 1e-5, p);
            }
        }
        var one = windows.subList(0,1);
        var single = scene().arrange(one, HARD, RACK, pitch, 256);
        check(single.size() == 3 && single.stream().noneMatch(p -> p.problem() != null), single);
        var split = scene().arrange(List.of(windows.get(0), windows.get(2), windows.get(3)), List.of(windows.get(1)),
                HARD, RACK, RACK, windows.get(0).anchorCell(), pitch, 256);
        check(split.size() == 9 && split.stream().noneMatch(p -> p.problem() != null), split);
        for (var p : split) {
            double x = col(p.anchor()) + .5 + (axis ? p.pose().offsetX() : p.pose().offsetZ());
            check(Math.abs(x - (5 - pitch / 2)) > .8, "skipped pane has an orphan fitting");
        }
        check(scene().arrange(windows, HARD, RACK, pitch, 8).size() == 9, "bounded");
        check(scene().arrange(windows, null, null, pitch, 256).isEmpty(), "opt out");
        var soft = new Seating(true,false,false,true,Facing.FACE_TO_FACE,1,0,0,0);
        var pair = scene().arrange(one, soft, null, pitch, 256);
        check(pair.size() == 2 && pair.stream().allMatch(p -> p.problem() == null), pair);
        check(Math.abs(pair.get(0).pose().yaw() - pair.get(1).pose().yaw()) == 180,"opposite");
        check(pair.stream().allMatch(p -> p.pose().seatLocalPositions().size() == 1), "1+1");
        var tandem = new Seating(true,false,false,true,Facing.FORWARD,.9,0,0,0);
        var rows = scene().arrange(windows, tandem, RACK, pitch, 256);
        check(rows.size() == 16 + 2*n && rows.stream().noneMatch(p -> p.problem() != null), rows);
        var close = new Seating(true,false,false,true,Facing.BACK_TO_BACK,1,0,0,0);
        check(scene().arrange(one, close, null, pitch, 256).get(1).problem() == Problem.SPACE, "backrests intersect");
        var back = new Seating(true,false,false,true,Facing.BACK_TO_BACK,1.2,0,0,0);
        check(scene().arrange(one, back, null, pitch, 256).stream().noneMatch(p -> p.problem() != null), "clear backrests");
        var reversed = scene().arrange(one, new Seating(true,false,false,false,Facing.FORWARD,1,0,0,0), null, -pitch, 256);
        check(reversed.get(0).pose().yaw() == pair.get(1).pose().yaw(), "reverse direction");
    }

    private void tight() {
        var plan = scene().arrange(windows, HARD, RACK, 1.8, 256);
        check(plan.size() == 44, plan.size());
        int lower = 0, upper = 0;
        for (var p : plan) {
            check(p.problem() == null, p);
            if (!ITrainsRackLayout.isRack(p.pose())) continue;
            double deck = p.anchor().y() + .5 + p.pose().offsetY();
            check(p.warning() == Problem.CARGO || p.warning() == Problem.WINDOW, p);
            if (deck < 4) {
                check(deck >= 2.77 && deck + .065 < 3.034, deck);
                lower++;
            } else {
                check(deck >= 5.77 && deck + .065 < 6.043, deck);
                upper++;
            }
        }
        check(lower == 12 && upper == 12, "separate levels");
    }

    private void obstacles() {
        put(4,2,0,"carriage_door",List.of(FULL));
        var left = windows.subList(0,4);
        var racks = scene().arrange(left, null, RACK, 1.8, 256);
        check(racks.size() == 5, racks);
        check(racks.stream().noneMatch(p -> p.problem() != null || col(p.anchor()) == 4), racks);
        var custom = new Racks(Range.CUSTOM, Align.START, true, true, 2.25, .125,0,-1,-1);
        check(scene().arrange(left, null, custom, 1.8, 256).size() == 3,"custom trim");
        var cabin = new Racks(Range.CABIN, Align.START, true, true, 2.25, .125,0,0,0);
        check(scene().arrange(left, null, cabin, 1.8, 256).size() == 9, "cabin");
        put(7,3,1,"equipment", List.of(FULL));
        put(7,2,1,"equipment", List.of(FULL));
        put(7,1,1,"equipment", List.of(FULL));
        var seats = scene().arrange(left, HARD, null, 1.8,256);
        check(seats.stream().anyMatch(p -> p.problem() != null), "obstruction");
    }

    public static void main(String[] args) {
        for (boolean axis : new boolean[]{true,false}) {
            new ITrainsCabinLayoutTest(axis,false,1.8).regular(1.8,6);
            new ITrainsCabinLayoutTest(axis,false,2).regular(2,7);
            new ITrainsCabinLayoutTest(axis,true,1.8).tight();
            new ITrainsCabinLayoutTest(axis,false,1.8).profiles(false);
            new ITrainsCabinLayoutTest(axis,false,1.8).skinDepth();
            new ITrainsCabinLayoutTest(axis,true,1.8,.065,.020).profiles(true);
            new ITrainsCabinLayoutTest(axis,false,1.8).obstacles();
        }
    }
}
