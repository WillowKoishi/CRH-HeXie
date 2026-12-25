package willow.train.hexie.mc.neoforge1211.render;

import dev.hexie.renderer.parse.CompiledMesh;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.client.model.data.ModelData;
import willow.train.hexie.animation.emitter.DecalBatch;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.mc.neoforge1211.codec.BlockStateCodec;
import willow.train.hexie.mc.neoforge1211.packs.blocks.WindowAndLadderBlocks;
import willow.train.hexie.render.RenderPose;

/** The 25 series and CR200J swap baked models when a window opens. Use the authored cuboids
 * before translucent splitting, since one pane can become many disconnected triangles. */
public final class WindowModelParts {
    private static final double EPS = 1e-5;
    static final WindowModelParts EMPTY = new WindowModelParts(List.of());
    private final List<Part> moving;

    private WindowModelParts(List<Part> parts) {
        moving = List.copyOf(parts);
    }

    public static boolean supports(BlockState state) {
        return state.getBlock() instanceof WindowAndLadderBlocks.FacingHalfOpenBlock
                || state.getBlock() instanceof WindowAndLadderBlocks.Window25ZLevelBlock;
    }

    public static RenderPose pose(Cell cell, BlockStateData data, String key) {
        if (data == null) return null;
        var renderer = HexieNeoForgeClientInit.renderConsumer();
        var state = BlockStateCodec.resolve(data);
        if (renderer == null || state == null || !supports(state)) return null;
        for (var part : renderer.compiler().windowParts(state).moving) {
            if (part.key.equals(key)) return RenderPose.ofAffine(part.at(cell));
        }
        return null;
    }

    public record Part(String key, Mat4 frame, Mat4 inverse) {
        public Mat4 at(Cell cell) {
            return Mat4.translation(cell.x(), cell.y(), cell.z()).mul(frame);
        }

        private Vec local(dev.hexie.renderer.Vec v, int x, int y, int z) {
            return inverse.transformPosition(new Vec(v.x() - x, v.y() - y, v.z() - z));
        }

        private static boolean onFace(double a, double b, double c) {
            return Math.abs(Math.abs(a) - .5) < EPS && Math.abs(b-a) < EPS && Math.abs(c-a) < EPS;
        }

        private static boolean inside(Vec p) {
            return Math.abs(p.x()) <= .5 + EPS && Math.abs(p.y()) <= .5 + EPS && Math.abs(p.z()) <= .5 + EPS;
        }

        boolean contains(CompiledMesh.Tri t, int x, int y, int z) {
            Vec a = local(t.a().pos(), x, y, z);
            if (!inside(a)) return false;
            Vec b = local(t.b().pos(), x, y, z), c = local(t.c().pos(), x, y, z);
            return inside(b) && inside(c) && (onFace(a.x(), b.x(), c.x()) || onFace(a.y(), b.y(), c.y())
                    || onFace(a.z(), b.z(), c.z()));
        }
    }

    public Part find(CompiledMesh.Tri triangle, int x, int y, int z) {
        for (var part : moving) if (part.contains(triangle, x, y, z)) return part;
        return null;
    }

    record Pair(WindowModelParts closed, WindowModelParts open) {}

    private static List<BakedQuad> quads(BlockState state) {
        var model = Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
        if (model instanceof StaticShellModel shell) model = shell.originalModel();
        return model.getQuads(state, null, RandomSource.create(42), ModelData.EMPTY, null);
    }

    static Pair pair(BlockState closed) {
        var a = quads(closed);
        var b = quads(closed.setValue(BlockStateProperties.OPEN, true));
        // Each authored element has six unculled sides in the two variants.
        if (a.size() != b.size() || a.size() % 6 != 0) return new Pair(EMPTY, EMPTY);
        double yaw = switch (closed.getValue(BlockStateProperties.HORIZONTAL_FACING)) {
            case EAST -> -Math.PI / 2;
            case SOUTH -> Math.PI;
            case WEST -> Math.PI / 2;
            default -> 0;
        };
        Mat4 facing = Mat4.translation(.5, 0, .5).mul(Mat4.rotationY(yaw)).translated(-.5, 0, -.5);
        Mat4 inverse = facing.invertAffine();
        var from = new ArrayList<Element>();
        var to = new ArrayList<Element>();
        for (int i = 0; i < a.size(); i += 6) {
            var before = element(a, i, inverse);
            var after = element(b, i, inverse);
            if (before == null || after == null) return new Pair(EMPTY, EMPTY);
            from.add(before);
            to.add(after);
        }
        // Some variants reorder the frame elements. Pair unchanged geometry first, then
        // assign stable slots only to the moving components in authored order.
        from.removeIf(element -> {
            for (int i = 0; i < to.size(); i++) {
                if (!element.same(to.get(i))) continue;
                to.remove(i);
                return true;
            }
            return false;
        });
        var shut = new ArrayList<Part>();
        var opened = new ArrayList<Part>();
        for (int i = 0; i < from.size(); i++) {
            var before = from.get(i);
            var after = to.get(i).alignedWith(before);
            String key = DecalBatch.WINDOW_PART + i;
            shut.add(before.part(key, facing));
            opened.add(after.part(key, facing));
        }
        return new Pair(new WindowModelParts(shut), new WindowModelParts(opened));
    }

    private record Element(Vec center, Vec size, double pitch) {
        boolean same(Element e) {
            return center.subtract(e.center).lengthSquared() < EPS * EPS
                    && size.subtract(e.size).lengthSquared() < EPS * EPS && Math.abs(pitch-e.pitch) < EPS;
        }

        Element alignedWith(Element closed) {
            if ((closed.size.y()-closed.size.z()) * (size.y()-size.z()) >= -EPS * EPS) return this;
            return new Element(center, new Vec(size.x(), size.z(), size.y()), pitch + (pitch < 0 ? Math.PI / 2 : -Math.PI / 2));
        }

        Part part(String key, Mat4 facing) {
            Mat4 frame = facing.mul(Mat4.translation(center)).mul(Mat4.rotationX(pitch))
                    .mul(Mat4.scale(size.x(), size.y(), size.z()));
            return new Part(key, frame, frame.invertAffine());
        }
    }

    /** The window rotates round its horizontal axis. Match its height and thickness across
     * variants even when the author exchanged the Y/Z dimensions for a steep opening. */
    private static Element element(List<BakedQuad> quads, int first, Mat4 inverse) {
        Vec[] points = new Vec[24];
        double pitch = Double.NaN;
        for (int i = 0; i < 6; i++) {
            int[] raw = quads.get(first + i).getVertices();
            for (int k = 0; k < 4; k++) {
                int j = k * 8;
                Vec p = inverse.transformPosition(new Vec(Float.intBitsToFloat(raw[j]),
                        Float.intBitsToFloat(raw[j+1]), Float.intBitsToFloat(raw[j+2])));
                points[i * 4 + k] = p;
                if (k == 0 || !Double.isNaN(pitch)) continue;
                Vec d = p.subtract(points[i * 4 + k - 1]);
                if (Math.abs(d.x()) < EPS && d.lengthSquared() > EPS * EPS) {
                    pitch = Math.atan2(d.z(), d.y());
                    pitch -= Math.rint(pitch / (Math.PI / 2)) * (Math.PI / 2);
                }
            }
        }
        if (!Double.isFinite(pitch)) return null;
        var unrotate = Mat4.rotationX(-pitch);
        double x0 = Double.POSITIVE_INFINITY, y0 = x0, z0 = x0, x1 = -x0, y1 = -x0, z1 = -x0;
        for (var p : points) {
            Vec v = unrotate.transformDirection(p);
            x0 = Math.min(x0,v.x()); y0 = Math.min(y0,v.y()); z0 = Math.min(z0,v.z());
            x1 = Math.max(x1,v.x()); y1 = Math.max(y1,v.y()); z1 = Math.max(z1,v.z());
        }
        double w = x1-x0, h = y1-y0, d = z1-z0;
        if (Math.min(w, Math.min(h,d)) < EPS) return null;
        Vec center = Mat4.rotationX(pitch).transformDirection(new Vec((x0+x1)*.5, (y0+y1)*.5, (z0+z1)*.5));
        return new Element(center, new Vec(w,h,d), pitch);
    }
}
