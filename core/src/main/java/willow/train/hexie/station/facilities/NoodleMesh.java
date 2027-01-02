package willow.train.hexie.station.facilities;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.base.space.payload.TableMealData.Flavor;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.ProceduralMeshSpec.Tri;

/** Shared by in-hand, stationary and carriage rendering. Origin at the foot of the cup. */
public final class NoodleMesh {
    public static final int SEALED = -3, DRY = -2, STEEPING = -1;
    private static final int SIDES = 10;
    private static final Map<String, ProceduralMeshSpec> CACHE = new ConcurrentHashMap<>();
    private final List<Tri> faces = new ArrayList<>();
    private final String label;

    private NoodleMesh(String label) { this.label = label; }

    public static ProceduralMeshSpec of(Flavor flavor, int stage) {
        String name = flavor.name().toLowerCase(Locale.ROOT);
        String key = "hexie:cup_v1:" + name + "_" + stage;
        return CACHE.computeIfAbsent(key, id -> new NoodleMesh(name).build(id, stage));
    }

    private record Vertex(Vec pos, double u, double v) {}
    private static Vertex point(double x, double y, double z, double u, double v) {
        return new Vertex(new Vec(x/16, y/16, z/16), u, v);
    }

    private static Vertex rim(int i, double r, double y, double u, double v) {
        double a = i * 2 * Math.PI / SIDES;
        return point(r*Math.cos(a), y, r*Math.sin(a), u, v);
    }

    private void tri(String texture, Vertex a, Vertex b, Vertex c) {
        Vec x = a.pos, y = b.pos, z = c.pos;
        Vec normal = y.sub(x).cross(z.sub(x));
        Vec n = normal.scale(1 / normal.length());
        faces.add(new Tri(faces.size(),
                x.x(),x.y(),x.z(),n.x(),n.y(),n.z(),a.u,a.v,
                y.x(),y.y(),y.z(),n.x(),n.y(),n.z(),b.u,b.v,
                z.x(),z.y(),z.z(),n.x(),n.y(),n.z(),c.u,c.v,
                "tex:hexie:textures/block/diet/" + texture + ".png:cutout", -1, false));
    }

    private void band(String texture, double base, double y, double top, double h, int row) {
        for (int i = 0; i < SIDES; i++) {
            double u = (i % 5) / 5., v = row < 0 ? 1 : (row+.5)/16;
            double t = row < 0 ? 0 : v;
            Vertex a = rim(i,base,y,u,v), b = rim(i,top,h,u,t);
            Vertex c = rim(i+1,top,h,u+.2,t), d = rim(i+1,base,y,u+.2,v);
            tri(texture,a,b,c);
            tri(texture,a,c,d);
        }
    }

    private static Vertex edge(int i, double r, double y, double angle) {
        double a = i * 2 * Math.PI / SIDES;
        double z = r*Math.sin(a);
        return point(r*Math.cos(a), y+(z+r)*Math.sin(angle), (z+r)*Math.cos(angle)-r,
                .5+.5*Math.cos(a), .5+.5*Math.sin(a));
    }

    private void disc(String texture, double r, double y, double angle) {
        var center = point(0, y+r*Math.sin(angle), r*Math.cos(angle)-r, .5, .5);
        for (int i=0; i<SIDES; i++) {
            var a = edge(i,r,y,angle);
            var b = edge(i+1,r,y,angle);
            tri(texture,center,b,a);
            if (angle != 0 || texture.equals("paper")) tri(texture,center,a,b);
        }
    }

    private void strip(double x0, double x1, double z, double width, int row) {
        double v = (row+.5)/16;
        var a = point(x0,3.04,z,0,v);
        var b = point(x0,3.04,z+width,0,v);
        var c = point(x1,3.04,z+width,1,v);
        var d = point(x1,3.04,z,1,v);
        tri("paper",a,b,c);
        tri("paper",a,c,d);
    }

    private ProceduralMeshSpec build(String id, int stage) {
        band(label,1.19,0,1.57,2.83,-1);
        band("paper",1.57,2.83,1.625,3,1);
        band("paper",1.625,3,1.49,3,0);
        band("paper",1.49,3,1.13,.08,4);
        band("paper",1.19,0,1.13,.08,3);
        disc("paper",1.14,.08,0);
        if (stage == SEALED || stage == STEEPING) {
            disc(label+"_lid",1.59,3.01,0);
            if (stage == STEEPING) {
                strip(-1.53,.61,-.09,.18,1);
                strip(.51,.86,-.25,.5,2);
                for (int i=0;i<3;i++) strip(.86,1.52,-.25+i*.2,.1,0);
            }
        } else {
            if (stage == DRY) disc(label+"_lid",1.48,3.01,1.1);
            if (stage < 6) {
                double y = stage == DRY ? 2.1 : 2.65 - .29*stage;
                String surface = stage == DRY ? "dry" : stage == 5 ? "broth" : label+"_soup";
                disc(surface, 1.13 + .36*(y-.08)/2.92 + .008,y,0);
            }
        }
        return new ProceduralMeshSpec(id,1,faces);
    }
}
