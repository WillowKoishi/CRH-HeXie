package willow.train.hexie.custom.freeplace;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.ProceduralMeshSpec.Tri;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;

final class LuggageRackMeshChecks {
    private record Edge(Vec a, Vec b) {}
    private record Corner(double x, double y, double depth, double u, double v) {
        // Undo only the profile deformation. All original texture coordinates
        // must survive, even on mirrored faces and tiny hook parts.
        static Corner at(RackProfile p, double x, double y, double z, double u, double v) {
            return new Corner(x, y - p.rise(1-z), (1-z) / p.depth(), u, v);
        }
        boolean close(Corner other) {
            return Math.abs(x-other.x) < 1e-8 && Math.abs(y-other.y) < 1e-8
                    && Math.abs(depth-other.depth) < 1e-8 && Math.abs(u-other.u) < 1e-8 && Math.abs(v-other.v) < 1e-8;
        }
        boolean onEdge(Corner a, Corner b) {
            if (Math.abs(b.depth-a.depth) < 1e-10) return false;
            double k = (depth-a.depth)/(b.depth-a.depth);
            return k >= 0 && k <= 1 && close(new Corner(a.x+k*(b.x-a.x), a.y+k*(b.y-a.y), depth,
                    a.u+k*(b.u-a.u), a.v+k*(b.v-a.v)));
        }
    }

    private static List<Corner> corners(RackProfile profile, Tri t) {
        return List.of(Corner.at(profile, t.ax(), t.ay(), t.az(), t.au(), t.av()),
                Corner.at(profile, t.bx(), t.by(), t.bz(), t.bu(), t.bv()),
                Corner.at(profile, t.cx(), t.cy(), t.cz(), t.cu(), t.cv()));
    }

    private static void checkUv(RackProfile profile, List<Tri> triangles) {
        var flat = LuggageRackMesh.of(RackProfile.FLAT).triangles().stream()
                .map(t -> corners(RackProfile.FLAT, t)).toList();
        var shaped = triangles.stream().flatMap(t -> corners(profile, t).stream()).distinct().toList();
        for (var triangle : flat) for (var c : triangle) {
            assert shaped.stream().anyMatch(c::close) : "missing source UV " + c;
        }
        for (var v : shaped) {
            if (Math.abs(v.depth() - profile.bend()) > 1e-8) continue;
            assert flat.stream().anyMatch(t -> v.onEdge(t.get(0), t.get(1)) || v.onEdge(t.get(1), t.get(2))
                    || v.onEdge(t.get(2), t.get(0)) || t.stream().anyMatch(v::close)) : "fold UV " + v;
        }
    }

    static void run() {
        for (var profile : List.of(RackProfile.STANDARD, RackProfile.DUPLEX, RackProfile.FLAT,
                new RackProfile(.2f, 18, 0), new RackProfile(.8f, 18, .8f), new RackProfile(.8f, 18, 1))) {
            var mesh = LuggageRackMesh.of(profile);
            assert mesh == LuggageRackMesh.of(profile);
            checkUv(profile, mesh.triangles());
            var box = LuggageRack.bounds(profile);
            var edges = new HashSet<Edge>();
            double high = 0, front = 1;
            boolean crease = false, hook = false;
            var slats = new HashSet<Integer>();
            assert mesh.triangles().size() >= (16 + 5 + 8) * 12;
            for (var t : mesh.triangles()) {
                assert t.materialId().equals(LuggageRackMesh.MATERIAL_ID);
                assert t.au() >= 0 && t.au() <= 1 && t.av() >= 0 && t.av() <= 1;
                if (t.any() > .8 && t.az() < 1 - profile.depth() * .40 && t.az() > 1 - profile.depth() * .68) {
                    double lo = Math.min(t.ax(), Math.min(t.bx(), t.cx()));
                    double hi = Math.max(t.ax(), Math.max(t.bx(), t.cx()));
                    assert hi - lo <= .06251 : "solid sheet over the grating";
                    slats.add((int) Math.round(lo * 16));
                }
                var a = new Vec(t.ax(), t.ay(), t.az());
                var b = new Vec(t.bx(), t.by(), t.bz());
                var c = new Vec(t.cx(), t.cy(), t.cz());
                var n = new Vec(t.anx(), t.any(), t.anz());
                assert b.subtract(a).cross(c.subtract(a)).dot(n) > 0;
                assert Math.abs(n.length() - 1) < 1e-8;
                edge(edges, a, b);
                edge(edges, b, c);
                edge(edges, c, a);
                for (var v : List.of(a, b, c)) {
                    assert v.x() >= 0 && v.x() <= 1 && v.z() <= 1 && v.y() >= box.minY() - 1e-8;
                    high = Math.max(high, v.y());
                    front = Math.min(front, v.z());
                    if (v.y() - profile.rise(1 - v.z()) < RackProfile.DECK - .09) hook = true;
                    if (Math.abs(v.z() - (1 - profile.depth() * (double) profile.bend())) < 1e-8) crease = true;
                }
            }
            assert edges.isEmpty() : "open rim or inverted end cap";
            assert hook && slats.equals(Set.of(0,2,4,6,8,10,12,14)) : slats;
            assert Math.abs(high - box.maxY()) < 1e-7 && Math.abs(front - box.minZ()) < 1e-7;
            if (profile.bend() > 0 && profile.bend() < 1) assert crease;
        }
        emitted();
    }

    private static void edge(Set<Edge> edges, Vec a, Vec b) {
        if (!edges.remove(new Edge(b, a))) assert edges.add(new Edge(a, b)) : "overlapping faces";
    }

    private static void emitted() {
        var id = new UUID(2, 1);
        var model = FreePlaceModel.LUGGAGE_RACK;
        var stationary = new CarriageDynamicVisualEmitter();
        var moving = new CarriageDynamicVisualEmitter();
        long previous = 0;
        for (var profile : List.of(RackProfile.STANDARD, RackProfile.DUPLEX, RackProfile.FLAT)) {
            var cfg = FreePlaceConfig.DEFAULT.withModel(model.id()).withRackProfile(profile);
            var block = new BlockStateData(model.blockId()).withPayload(cfg.toCellData());
            var cells = Map.of(new Cell(0, 2, 1), block, new Cell(1, 2, 1), block);
            var mesh = LuggageRackMesh.of(profile);
            var world = RenderSubmission.builder("world", 1, 0);
            stationary.emitCarriageDynamics(new CarriageDynamicVisualEmitter.CarriageEmitContext(id, id,
                    ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, Vec.ZERO, cells, List.of(), 0, null,
                    Map.of(), ignored -> Map.of(), 1, 1, null, null, null, null, null), world);
            assert world.proceduralMeshes().equals(List.of(mesh));
            assert world.groups().stream().flatMap(g -> g.parts().stream())
                    .filter(p -> p.geometryId().equals(mesh.geometryId())).count() == 2;
            var train = RenderSubmission.builder("train", 1, 0);
            var rigid = moving.resolveCarriageRigidParts(id, 2, cells, List.of(), null, train);
            assert train.proceduralMeshes().equals(List.of(mesh));
            assert rigid.parts().stream().filter(p -> p.geometryId().equals(mesh.geometryId())).count() == 2;
            assert rigid.signature() != previous : "rack shape changed without rebuilding the carriage";
            previous = rigid.signature();
        }
    }
}
