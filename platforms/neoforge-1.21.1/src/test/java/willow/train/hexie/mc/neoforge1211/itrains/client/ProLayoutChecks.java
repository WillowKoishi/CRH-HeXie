package willow.train.hexie.mc.neoforge1211.itrains.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.LayoutMember;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.space.payload.WindowMotion;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.geometry.PackShapeCatalog;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad;
import willow.train.hexie.custom.sticker.WindowPreset;
import willow.train.hexie.itrains.ITrains3DStageState.StageCell;
import willow.train.hexie.itrains.ITrains3DStageState.StageScene;
import willow.train.hexie.itrains.ITrains3DStageState.StageSticker;
import willow.train.hexie.mc.neoforge1211.itrains.ITrainsLayout.Edit;
import static willow.train.hexie.mc.neoforge1211.itrains.client.ProLayout.*;

/** Integration across window spacing, the plan, stored linkage, history and reflow. */
public final class ProLayoutChecks {
    private static final AABB FULL = new AABB(0,0,0,1,1,1);

    private static StageScene cabin() {
        List<StageCell> cells = new ArrayList<>();
        for (int x = 0; x < 10; ++x) for (int z = 0; z <= 4; z++) {
            boolean side = z == 0 || z == 4;
            Face in = z == 0 ? Face.SOUTH : Face.NORTH;
            for (int y = 0; y <= 4; y++) {
                if (!side && y != 0 && y != 4) continue;
                var c = new Cell(x,y,z);
                cells.add(new StageCell(c, BlockId.hexie(side ? "panel" : "floor"), Map.of(), c, null, side,
                        side ? PackShapeCatalog.builtin(PackShapeCatalog.BuiltinShape.PANEL_THIN, in) : List.of(FULL),
                        List.of(), null, null));
            }
        }
        return new StageScene(null,5,2.5,2.5,true,cells,List.of());
    }

    private static ProLayout installed(List<Edit> edits, String recipe) {
        var scene = cabin();
        var cells = new ArrayList<>(scene.cells());
        var panes = new ArrayList<StageSticker>();
        var id = UUID.randomUUID();
        for (int i = 0; i < edits.size(); i++) {
            var member = new LayoutMember(id, i, edits.size(), i == 0 ? recipe : "");
            var e = edits.get(i);
            if (window(e)) {
                var s = e.afterSticker();
                if (i == 1) s = s.withWindow(s.window().withMotion(s.window().motion().withOpening(false,.63f)));
                panes.add(new StageSticker(s.withMember(member), false));
            } else {
                var data = e.afterSeat().toCellData().withMember(member);
                if (rack(e) && i == edits.size() - 1) data = data.withCargo("AA==","");
                cells.add(new StageCell(e.cell(), rack(e) ? FreePlaceModel.LUGGAGE_RACK.blockId()
                        : BlockId.hexie("free_place"), Map.of(), e.cell(), data, false, List.of(), List.of(), null, null));
            }
        }
        return new ProLayout(new StageScene(null,5,2.5,2.5,true,cells,panes));
    }

    public static void main(String[] args) {
        if (!ProLayoutChecks.class.desiredAssertionStatus()) throw new AssertionError("Enable assertions");
        ITrainsRoofSplitChecks.run();
        var layout = new ProLayout(cabin());
        var template = windowTemplate(new WindowChoice(WindowMotion.Style.SEALED, WindowPreset.WIDE_FIXED));
        var placed = layout.place(template, new Cell(2,2,0), Face.NORTH, new Vec(2.3125,2.3125,0), true, null);
        var seed = changeStyle(placed, new WindowChoice(WindowMotion.Style.INWARD_TILT, null));
        var a = new Array();
        a.count = 4;
        a.syncSeats = a.syncRacks = a.mirror = true;
        var plan = layout.plan(seed, a);
        assert plan.ready(false) : plan.reason() + " " + plan.conflicts();
        assert plan.windowCount() == 8 && plan.rackCount() == 12 && plan.seatCount() == 10 && plan.seats() == 40;
        var pattern = new ProPattern(a,false).encode();
        assert pattern.equals(ProPattern.decode(pattern).encode());
        assert ProPattern.decode("?") == null && ProPattern.decode(pattern + "123") == null;
        var invalid = a.copy();
        invalid.pitch = Double.NaN;
        assert ProPattern.decode(new ProPattern(invalid,false).encode()) == null;
        var live = installed(plan.edits(), pattern);
        var groups = ProGroup.scan(live);
        assert groups.size() == 1;
        var group = groups.values().iterator().next();
        assert group.members().size() == 30;
        var planning = live.without(group.members());
        var restored = group.restore(live);
        var rebuilt = planning.plan(group.members().getFirst(), restored);
        var updated = group.reconcile(live, rebuilt.edits());
        assert updated.occupiedRack() == null && !updated.incompatible();
        assert updated.edits().size() == plan.edits().size();
        assert updated.edits().get(1).afterSticker().window().motion().inner() == .63f;
        assert updated.edits().stream().filter(ProLayout::rack).allMatch(e -> e.beforeSeat() != null);
        restored.syncRacks = false;
        var shorter = planning.plan(group.members().getFirst(), restored);
        assert group.reconcile(live, shorter.edits()).occupiedRack() != null;
        assert group.reconcile(live, List.of()).occupiedRack() != null;
        var missing = live.without(List.of(group.members().getFirst()));
        assert ProGroup.scan(missing).isEmpty();
        var cells = new ArrayList<>(live.scene.cells());
        var last = cells.removeLast();
        var cargo = (FreePlaceCellData)last.payload();
        assert cargo.hasCargo();
        cells.add(last.withPayload(cargo.withMember(null)));
        var replaced = new ProLayout(new StageScene(null,5,2.5,2.5,true,cells,live.scene.stickers()));
        assert ProGroup.scan(replaced).isEmpty();
        var existing = group.members().stream().filter(ProLayout::window).toList();
        assert planning.planWindows(existing,a).edits().size() == 30;
        var draft = new ProDraft();
        draft.select(seed);
        draft.plan = plan;
        assert draft.linkResult();
        draft.array.linked = false;
        assert !draft.linkResult();
        rackProfiles(layout, seed, a);
        mirroredRackJoins();
        System.out.println("Pro layout, derived seats, racks, cargo, windows and membership checks passed");
    }

    private static List<SurfaceQuad> panel(Cell wall, Face normal) {
        double z = wall.z() + (normal == Face.SOUTH ? 1 : 0);
        double x = wall.x() + (normal == Face.SOUTH ? 0 : 1);
        double end = x + normal.dz();
        return List.of(new SurfaceQuad(new Vec(x, 2, z), new Vec(end, 2, z),
                new Vec(end, 3, z), new Vec(x, 3, z), new Vec(0, 0, normal.dz()), 0));
    }

    private static void mirroredRackJoins() {
        var layout = new ProLayout(cabin(), ProLayoutChecks::panel);
        var brush = rackTemplate();
        var start = Edit.seat(new Cell(2,2,1), null, brush.afterSeat().withRotation(180,0,0)
                .withOffset(.30f,.10f,.125f).withRackProfile(RackProfile.DUPLEX));
        var array = new Array();
        array.mirror = true;
        var plan = layout.plan(start, array);
        assert plan.ready(false) && plan.rackCount() == 2;
        var opposite = plan.edits().getLast();
        assert opposite.cell().equals(new Cell(2,2,3)) && opposite.afterSeat().offsetZ() == -.125f;
        var installed = installed(plan.edits(), new ProPattern(array, false).encode());
        var editor = new ProLayout(installed.scene, ProLayoutChecks::panel);
        var direct = editor.place(brush, opposite.cell(), Face.DOWN, new Vec(3.05,2.6,3.8), false, null);
        var wall = new Cell(3,2,4);
        var aim = new Vec(3.31,2.6,4);
        var assisted = editor.place(brush, wall, Face.NORTH, aim, false, null);
        assert direct != null && direct.cell().equals(new Cell(3,2,3)) : direct;
        assert assisted != null : "missing interior screen hit";
        assert direct.cell().equals(assisted.cell()) && assisted.afterSeat().equals(direct.afterSeat());
        assert direct.afterSeat().equals(opposite.afterSeat()) : "resampling the panel lost the gap";
        var fine = editor.place(brush, wall, Face.NORTH, aim, true, null);
        assert fine != null && fine.afterSeat().offsetZ() == 0 && fine.afterSeat().offsetX() == -.1875f;
        assert fine.afterSeat().rackProfile().equals(brush.afterSeat().rackProfile());
    }

    private static void rackProfiles(ProLayout layout, Edit window, Array base) {
        // A one-sided v2 template omitted three floats ahead of the opposite-side flag.
        byte[] saved = Base64.getUrlDecoder().decode(new ProPattern(base, false).encode());
        byte[] old = Arrays.copyOf(saved, saved.length - 3 * Float.BYTES);
        old[0] = 2;
        old[old.length - 1] = 0;
        var legacy = ProPattern.decode(Base64.getUrlEncoder().encodeToString(old));
        assert legacy != null && legacy.array().primary.profile.equals(RackProfile.STANDARD);
        java.nio.ByteBuffer.wrap(saved).putFloat(saved.length - 1 - Float.BYTES, Float.NaN);
        assert ProPattern.decode(Base64.getUrlEncoder().encodeToString(saved)) == null;
        var a = base.copy();
        var custom = new RackProfile(.59f, 8f, .3f);
        a.primary.profile = custom;
        a.opposite = a.primary.copy();
        a.opposite.profile = RackProfile.DUPLEX;
        var pattern = new ProPattern(a, false).encode();
        var decoded = ProPattern.decode(pattern);
        assert decoded != null && decoded.encode().equals(pattern);
        assert decoded.array().primary.profile.equals(custom);
        assert decoded.array().opposite.profile.equals(RackProfile.DUPLEX);
        assert base.primary.profile.equals(RackProfile.STANDARD) && base.opposite == null;
        var planned = layout.plan(window, decoded.array());
        assert planned.ready(false) && planned.rackCount() == 12;
        for (var e : planned.edits()) if (rack(e)) {
            assert e.afterSeat().rackProfile().equals(e.cell().z() < 2 ? custom : RackProfile.DUPLEX);
        }
        var rack = rackTemplate();
        var brush = Edit.seat(rack.cell(), null, rack.afterSeat().withRackProfile(custom));
        var placed = layout.place(brush, new Cell(2,2,0), Face.SOUTH, new Vec(2.5, 2.55, .9375), true, null);
        assert placed != null && placed.afterSeat().rackProfile().equals(custom);
        var rows = new Array();
        rows.pitch = 1;
        rows.mirror = true;
        rows.count = 3;
        var repeated = layout.plan(placed, rows);
        assert repeated.ready(false) && repeated.rackCount() == 6;
        assert repeated.edits().stream().allMatch(e -> e.afterSeat().rackProfile().equals(custom));
    }
}
