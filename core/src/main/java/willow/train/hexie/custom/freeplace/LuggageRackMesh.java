package willow.train.hexie.custom.freeplace;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import willow.train.hexie.base.space.payload.RackProfile;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.util.MiniJson;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.ProceduralMeshSpec.Tri;

/** One metre of the original 25-series luggage rack with an adjustable cross section. */
public final class LuggageRackMesh {
    public static final String PREFIX = "hexie:rack_v3:";
    // The archived 37-element JSON points at the newer 16-element shelf's atlas.
    // Its actual slats and hooks use the original 256px atlas, including 1px UVs.
    public static final String MATERIAL_ID = "tex:hexie:textures/block/lead_beyond/ceilin_shelf.png:cutout";
    public static final String GHOST_ID = "hexie:ghost_rack";
    private static final Map<RackProfile, ProceduralMeshSpec> CACHE = new LinkedHashMap<>(32, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<RackProfile, ProceduralMeshSpec> eldest) {
            return size() > 32;
        }
    };

    public static synchronized ProceduralMeshSpec of(RackProfile profile) {
        return CACHE.computeIfAbsent(profile, p -> new LuggageRackMesh(p).build());
    }

    private static final MiniJson.Arr ELEMENTS = sourceElements();
    private static final double FRONT = 2.06075;
    private static final double TOP = 1.03492;
    private final List<Tri> triangles = new ArrayList<>(384);
    private final RackProfile profile;

    private LuggageRackMesh(RackProfile profile) { this.profile = profile; }

    /** Read the full 3D shelf from the original Blockbench model. The legacy ceiling
     * and its lighting are separate groups and would overlap a coach's own roof. */
    private static MiniJson.Arr sourceElements() {
        try (var stream = LuggageRackMesh.class.getResourceAsStream("ceilin_shelf.json")) {
            if (stream == null) throw new IOException("Missing ceilin_shelf.json");
            var model = MiniJson.parseObject(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            var elements = model.getArr("elements");
            var parts = new ArrayList<MiniJson.Value>();
            for (var value : model.getArr("groups").getObj(0).getArr("children").items()) {
                var group = value.asObj();
                switch (group.getString("name", "")) {
                    case "shelf", "hook1" -> gather(group, elements, parts);
                }
            }
            if (parts.isEmpty()) throw new IOException("No shelf in ceilin_shelf.json");
            return new MiniJson.Arr(parts);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static void gather(MiniJson.Obj group, MiniJson.Arr elements, List<MiniJson.Value> parts) {
        for (var child : group.getArr("children").items()) {
            if (child.isObj()) gather(child.asObj(), elements, parts);
            else parts.add(elements.get(child.asInt()));
        }
    }

    private ProceduralMeshSpec build() {
        for (var element : ELEMENTS.items()) emit(element.asObj());
        String id = PREFIX + Integer.toHexString(Float.floatToIntBits(profile.depth())) + "_"
                + Integer.toHexString(Float.floatToIntBits(profile.angle())) + "_"
                + Integer.toHexString(Float.floatToIntBits(profile.bend()));
        return new ProceduralMeshSpec(id, 1, triangles);
    }

    /** Rotate around the authored pivot first. X keeps the original one-metre pitch.
     * The passenger-facing rail moves in Z, the wall mounting edge stays fixed. */
    private void emit(MiniJson.Obj box) {
        var from = box.getArr("from");
        var to = box.getArr("to");
        var rotation = box.getObj("rotation");
        var origin = rotation.getArr("origin");
        double radians = Math.toRadians(rotation.get("angle").asDouble());
        double cos = Math.cos(radians), sin = Math.sin(radians);
        double oy = origin.get(1).asDouble(), oz = origin.get(2).asDouble();
        Vec[] corners = new Vec[8];
        for (int i = 0; i < 8; ++i) {
            double x = ((i & 1) == 0 ? from : to).get(0).asDouble();
            double dy = ((i & 2) == 0 ? from : to).get(1).asDouble() - oy;
            double dz = ((i & 4) == 0 ? from : to).get(2).asDouble() - oz;
            double y = oy + dy*cos - dz*sin, z = oz + dy*sin + dz*cos;
            double depth = (16 - z) / (16 - FRONT) * profile.depth();
            corners[i] = new Vec(x/16, RackProfile.DECK + (y - TOP) * RackProfile.UNIT_Y, 1 - depth);
        }
        var faces = box.getObj("faces");
        // Upper-left, lower-left, lower-right, upper-right when viewed from outside.
        face(corners, faces.getObj("north"), 3,1,0,2);
        face(corners, faces.getObj("south"), 6,4,5,7);
        face(corners, faces.getObj("east"), 7,5,1,3);
        face(corners, faces.getObj("west"), 2,0,4,6);
        face(corners, faces.getObj("up"), 2,6,7,3);
        face(corners, faces.getObj("down"), 4,0,1,5);
    }

    private record Vertex(Vec p, double u, double v) {
        Vertex bend(RackProfile profile) {
            return new Vertex(new Vec(p.x(), p.y() + profile.rise(1 - p.z()), p.z()), u, v);
        }
        Vertex atZ(Vertex b, double z) {
            // Always interpolate shared edges in the same direction.
            if (p.z() > b.p.z()) return b.atZ(this, z);
            double k = (z - p.z()) / (b.p.z() - p.z());
            return new Vertex(new Vec(p.x() + (b.p.x() - p.x())*k, p.y() + (b.p.y() - p.y())*k, z),
                    u + (b.u - u)*k, v + (b.v - v)*k);
        }
    }

    private void face(Vec[] corners, MiniJson.Obj face, int a, int b, int c, int d) {
        var uv = face.getArr("uv");
        double u0 = uv.get(0).asDouble()/16, v0 = uv.get(1).asDouble()/16;
        double u1 = uv.get(2).asDouble()/16, v1 = uv.get(3).asDouble()/16;
        var quad = List.of(new Vertex(corners[a], u0,v0), new Vertex(corners[b], u0,v1),
                new Vertex(corners[c], u1,v1), new Vertex(corners[d], u1,v0));
        if (profile.angle() == 0 || profile.bend() == 0 || profile.bend() == 1) {
            polygon(quad);
            return;
        }
        // Split faces at the actual fold line. Interpolate UVs so neither the slats
        // nor the oblique hook faces tear when the player moves the bend point.
        double z = 1 - profile.depth() * (double) profile.bend();
        var front = new ArrayList<Vertex>(5);
        var rear = new ArrayList<Vertex>(5);
        Vertex prev = quad.get(3);
        for (Vertex point : quad) {
            if ((prev.p.z() - z) * (point.p.z() - z) < 0) {
                var cut = prev.atZ(point, z);
                front.add(cut);
                rear.add(cut);
            }
            if (point.p.z() <= z) front.add(point);
            if (point.p.z() >= z) rear.add(point);
            prev = point;
        }
        polygon(front);
        if (front.size() != 4 || rear.size() != 4 || !front.equals(rear)) polygon(rear);
    }

    private void polygon(List<Vertex> ring) {
        if (ring.size() < 3) return;
        int id = triangles.size();
        Vertex a = ring.get(0).bend(profile);
        Vertex b = ring.get(1).bend(profile);
        for (int i=2; i<ring.size(); ++i) {
            Vertex c = ring.get(i).bend(profile);
            var n = b.p.subtract(a.p).cross(c.p.subtract(a.p));
            double length = n.length();
            if (length > 0) {
                n = n.scale(1 / length);
                triangles.add(new Tri(ring.size() == 4 ? id : triangles.size(),
                        a.p.x(), a.p.y(), a.p.z(), n.x(), n.y(), n.z(), a.u, a.v,
                        b.p.x(), b.p.y(), b.p.z(), n.x(), n.y(), n.z(), b.u, b.v,
                        c.p.x(), c.p.y(), c.p.z(), n.x(), n.y(), n.z(), c.u, c.v,
                        MATERIAL_ID, 0xffffffff, false));
            }
            b = c;
        }
    }
}
