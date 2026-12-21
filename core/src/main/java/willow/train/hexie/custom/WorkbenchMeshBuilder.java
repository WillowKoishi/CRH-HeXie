package willow.train.hexie.custom;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.CustomSceneEmitter.WorkbenchLampBucket;
import willow.train.hexie.custom.CustomSceneEmitter.WorkbenchSplitMeshes;
import willow.train.hexie.custom.workbench.ExternalModelImporter;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.custom.workbench.WorkbenchMeshData.MaterialGroup;
import willow.train.hexie.custom.workbench.WorkbenchModels.LampMode;
import willow.train.hexie.custom.workbench.WorkbenchModels.LampSpec;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.RenderLayer;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.ProceduralMeshSpec.Tri;

/** One tree walk for item, animated and bind-pose meshes, with a shared face sequence across lamp groups. */
final class WorkbenchMeshBuilder {
    private static final Mat4 ORIGIN = Mat4.translation(0.5, 0.0, 0.5);

    private record LampKey(LampMode mode, int intensity) implements Comparable<LampKey> {
        @Override public int compareTo(LampKey other) {
            int order = mode.compareTo(other.mode);
            return order != 0 ? order : Integer.compare(intensity, other.intensity);
        }
    }

    private record Style(RenderLayer layer, float glass, LampSpec lamp, boolean selected) {
        static final Style DEFAULT = new Style(RenderLayer.AUTO, Node.DEFAULT_GLASS_OPACITY, LampSpec.NONE, false);

        Style child(Node node, Set<String> selection) {
            boolean inherit = node.renderLayer() == RenderLayer.AUTO;
            return new Style(inherit ? layer : node.renderLayer(), inherit ? glass : node.glassOpacity(),
                    node.lampSpec().isEnabled() ? node.lampSpec() : lamp,
                    selection == null || selected || selection.contains(node.id()));
        }
    }

    private final Function<String, WorkbenchMeshData> lookup;
    private final Predicate<String> hasTexture;
    private final ArrayList<Tri> normal = new ArrayList<>();
    private final Map<LampKey, List<Tri>> lamps;
    private int face;
    private boolean animate;
    private float progress;
    private Set<String> selection;
    private float fade = 1.0f;

    private WorkbenchMeshBuilder(Function<String, WorkbenchMeshData> lookup, Predicate<String> hasTexture, boolean separate) {
        this.lookup = lookup == null ? hash -> null : lookup;
        this.hasTexture = hasTexture == null ? hash -> false : hasTexture;
        lamps = separate ? new TreeMap<>() : null;
    }

    static WorkbenchMeshBuilder combined(Function<String, WorkbenchMeshData> lookup, Predicate<String> hasTexture) {
        return new WorkbenchMeshBuilder(lookup, hasTexture, false);
    }

    static WorkbenchMeshBuilder byLamp(Function<String, WorkbenchMeshData> lookup, Predicate<String> hasTexture) {
        return new WorkbenchMeshBuilder(lookup, hasTexture, true);
    }

    WorkbenchMeshBuilder scene(SceneConfig scene, float progress, Set<String> selected, float opacity) {
        animate = true;
        this.progress = progress;
        if (selected != null && !selected.isEmpty() && Float.isFinite(opacity) && opacity < 0.995f) {
            selection = selected;
            fade = Math.max(0, opacity);
        }
        for (Node root : scene.roots()) visit(root, ORIGIN, Style.DEFAULT, 0);
        return this;
    }

    WorkbenchMeshBuilder item(SceneConfig scene) {
        var fit = CustomSceneEmitter.computeWorkbenchItemFitTransform(scene, lookup);
        if (fit.isPresent()) {
            animate = true;
            Mat4 origin = fit.get().toMatrix().mul(ORIGIN);
            for (Node root : scene.roots()) visit(root, origin, Style.DEFAULT, 0);
        }
        return this;
    }

    WorkbenchMeshBuilder fixed(SceneConfig scene, boolean includeStatic, boolean doors, boolean couplers,
                               double x, double y, double z) {
        if (scene == null || scene.isEmpty()) return this;
        Mat4 origin = Mat4.translation(x, y, z);
        for (Node root : scene.roots()) {
            boolean include = switch (root.nodeType()) {
                case STATIC -> includeStatic;
                case DOOR -> doors;
                case COUPLER -> couplers;
            };
            if (include) visit(root, origin, Style.DEFAULT, 0);
        }
        return this;
    }

    WorkbenchMeshBuilder root(Node root, double x, double y, double z) {
        if (root != null && root.visible()) visit(root, Mat4.translation(x, y, z), Style.DEFAULT, 0);
        return this;
    }

    WorkbenchMeshBuilder leaf(String name, String hash, String texture, double sx, double sy, double sz,
                              RenderLayer layer, float glass) {
        if (hash == null || hash.isEmpty() || !Double.isFinite(sx) || !Double.isFinite(sy) || !Double.isFinite(sz)) {
            return this;
        }
        WorkbenchMeshData data = resolve(hash);
        if (data == null || data.isEmpty()) return this;
        normal.ensureCapacity(data.triangles().size());
        float opacity = Float.isFinite(glass)
                ? Math.max(Node.MIN_GLASS_OPACITY, Math.min(Node.MAX_GLASS_OPACITY, glass)) : Node.DEFAULT_GLASS_OPACITY;
        Style style = new Style(layer == null ? RenderLayer.AUTO : layer, opacity, LampSpec.NONE, true);
        append(data, name, texture, Mat4.scale(sx, sy, sz), style);
        return this;
    }

    ProceduralMeshSpec mesh(String id, long revision) {
        return new ProceduralMeshSpec(id, revision, normal);
    }

    WorkbenchSplitMeshes split(String id, long revision) {
        List<WorkbenchLampBucket> buckets = new ArrayList<>(lamps.size());
        lamps.forEach((key, tris) -> {
            String name = CustomSceneEmitter.lampBucketGeometryId(id, key.mode, key.intensity);
            buckets.add(new WorkbenchLampBucket(key.mode, key.intensity / 100.0f, new ProceduralMeshSpec(name, revision, tris)));
        });
        return new WorkbenchSplitMeshes(mesh(id, revision), buckets);
    }

    private WorkbenchMeshData resolve(String hash) {
        if (lookup instanceof CustomSceneEmitter.WorkbenchAsset) return lookup.apply(hash);
        return Node.BUILTIN_CUBE_HASH.equals(hash) ? WorkbenchMeshData.BUILTIN_CUBE : lookup.apply(hash);
    }

    private void visit(Node node, Mat4 parent, Style inherited, int depth) {
        if (!node.visible() || depth > Node.MAX_DEPTH) return;
        Style style = inherited.child(node, selection);
        if (animate && node.nodeType() == NodeType.DOOR) parent = parent.mul(node.doorAnimationMatrix(progress));
        Mat4 world = parent.mul(node.localMatrix());
        if (!node.group() && !node.meshHash().isEmpty() && (style.selected || fade > 0.005f)) {
            WorkbenchMeshData mesh = resolve(node.meshHash());
            if (mesh != null && !mesh.isEmpty()) append(mesh, node.name(), node.textureHash(), world, style);
        }
        for (Node child : node.children()) visit(child, world, style, depth + 1);
    }

    private List<Tri> output(LampSpec lamp) {
        if (lamps == null || !lamp.isEnabled()) return normal;
        LampKey key = new LampKey(lamp.mode(), CustomSceneEmitter.quantizeLampIntensity(lamp.intensity()));
        return lamps.computeIfAbsent(key, ignored -> new ArrayList<>());
    }

    private void append(WorkbenchMeshData mesh, String name, String texture, Mat4 world, Style style) {
        List<Tri> output = output(style.lamp);
        boolean flips = world.determinant3x3() < 0.0;
        boolean allowGlass = mesh.formatVersion() > 1 || ExternalModelImporter.isGlassName(name);
        int count = mesh.materials().size();
        // The final slot handles absent or out-of-range materials in legacy meshes.
        Material[] materials = new Material[count + 1];
        for (WorkbenchMeshData.Tri t : mesh.triangles()) {
            int index = t.materialIndex();
            if (index < 0 || index >= count) index = count;
            Material material = materials[index];
            if (material == null) {
                MaterialGroup group = index == count ? null : mesh.materials().get(index);
                material = resolveMaterial(group, texture, style, allowGlass);
                materials[index] = material;
            }
            Tri front = triangle(world, t, material, flips);
            output.add(front);
            if (material.translucent) output.add(reverse(front));
        }
    }

    private record Material(String id, int argb, boolean translucent) {}

    private Material resolveMaterial(MaterialGroup group, String texture, Style style, boolean allowGlass) {
        if (texture == null || texture.isEmpty()) texture = group == null ? null : group.textureHash();
        int argb = group == null ? 0xFFFFFFFF : group.argb();
        RenderLayer layer = style.layer;
        int alpha = switch (layer) {
            case OPAQUE -> 255;
            case GLASS -> scaleAlpha(argb >>> 24, style.glass);
            default -> argb >>> 24;
        };
        if (!style.selected) {
            alpha = scaleAlpha(alpha, fade);
            layer = RenderLayer.GLASS;
        }
        boolean translucent = layer == RenderLayer.GLASS
                || (layer == RenderLayer.AUTO && allowGlass && group != null && group.translucent());
        String id;
        if (texture != null && !texture.isEmpty() && hasTexture.test(texture)) {
            id = CustomSceneEmitter.workbenchSmoothMaterialId(texture, layer, translucent);
        } else {
            id = translucent ? "hexie:window_glass" : layer == RenderLayer.CUTOUT ? "cutout" : "solid";
        }
        return new Material(id, (alpha << 24) | (argb & 0xFFFFFF), translucent);
    }

    private static int scaleAlpha(int alpha, float scale) {
        return Math.max(1, Math.min(255, Math.round(alpha * scale)));
    }

    private Tri triangle(Mat4 world, WorkbenchMeshData.Tri t, Material material, boolean flips) {
        Vec a = world.transformPosition(new Vec(t.ax(), t.ay(), t.az()));
        Vec b = world.transformPosition(new Vec(t.bx(), t.by(), t.bz()));
        Vec c = world.transformPosition(new Vec(t.cx(), t.cy(), t.cz()));
        Vec na = normal(world, t.anx(), t.any(), t.anz());
        Vec nb = normal(world, t.bnx(), t.bny(), t.bnz());
        Vec nc = normal(world, t.cnx(), t.cny(), t.cnz());
        if (flips) {
            return new Tri(face++,
                    a.x(), a.y(), a.z(), na.x(), na.y(), na.z(), t.au(), t.av(),
                    c.x(), c.y(), c.z(), nc.x(), nc.y(), nc.z(), t.cu(), t.cv(),
                    b.x(), b.y(), b.z(), nb.x(), nb.y(), nb.z(), t.bu(), t.bv(),
                    material.id, material.argb, material.translucent);
        }
        return new Tri(face++,
                a.x(), a.y(), a.z(), na.x(), na.y(), na.z(), t.au(), t.av(),
                b.x(), b.y(), b.z(), nb.x(), nb.y(), nb.z(), t.bu(), t.bv(),
                c.x(), c.y(), c.z(), nc.x(), nc.y(), nc.z(), t.cu(), t.cv(),
                material.id, material.argb, material.translucent);
    }

    private Tri reverse(Tri t) {
        return new Tri(face++,
                t.ax(), t.ay(), t.az(), -t.anx(), -t.any(), -t.anz(), t.au(), t.av(),
                t.cx(), t.cy(), t.cz(), -t.cnx(), -t.cny(), -t.cnz(), t.cu(), t.cv(),
                t.bx(), t.by(), t.bz(), -t.bnx(), -t.bny(), -t.bnz(), t.bu(), t.bv(),
                t.materialId(), t.argb(), true);
    }

    private static Vec normal(Mat4 world, double x, double y, double z) {
        Vec transformed = world.transformNormal(new Vec(x, y, z));
        double lenSq = transformed.lengthSquared();
        boolean valid = Double.isFinite(lenSq) && lenSq > 1e-10;
        return new Vec(valid ? transformed.x() : 0, valid ? transformed.y() : 1, valid ? transformed.z() : 0);
    }
}
