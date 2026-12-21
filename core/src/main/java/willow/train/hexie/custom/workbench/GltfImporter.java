package willow.train.hexie.custom.workbench;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.util.MiniJson.Arr;
import willow.train.hexie.base.util.MiniJson.Obj;
import willow.train.hexie.custom.workbench.ExternalModelImporter.ImportResult;
import willow.train.hexie.custom.workbench.ExternalModelImporter.Vec3f;
import willow.train.hexie.custom.workbench.GltfBuffers.Accessor;
import willow.train.hexie.custom.workbench.WorkbenchMeshData.MaterialGroup;
import willow.train.hexie.custom.workbench.WorkbenchMeshData.Tri;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;

import static willow.train.hexie.custom.workbench.GltfBuffers.array;
import static willow.train.hexie.custom.workbench.GltfBuffers.object;

/** Flattens the selected glTF scene into workbench meshes in scene traversal order. */
final class GltfImporter {
    private static final Logger LOG = Logger.getLogger(GltfImporter.class.getName());
    private static final int MAX_INSTANCES = 4096;
    private final GltfBuffers data;
    private final String name;
    private final Arr nodes, meshes;
    private final Map<String, byte[]> blobs = new LinkedHashMap<>();
    private final MaterialGroup[] materials;
    private static final MaterialGroup DEFAULT_MATERIAL = new MaterialGroup("", 0xFFFFFFFF, false);

    static ImportResult read(Path file, Path dir, String name, boolean binary) throws IOException {
        try {
            var source = GltfBuffers.read(file, dir, binary);
            return new GltfImporter(source, name).build(binary ? "glb" : "gltf");
        } catch (ClassCastException | IllegalArgumentException | IllegalStateException invalid) {
            throw new IOException("无法读取 glTF 模型 " + name, invalid);
        }
    }

    private GltfImporter(GltfBuffers data, String name) {
        this.data = data;
        this.name = name;
        nodes = array(data.root, "nodes");
        meshes = array(data.root, "meshes");
        var images = images(array(data.root, "images"));
        Arr defs = array(data.root, "materials"), textures = array(data.root, "textures");
        materials = new MaterialGroup[defs.size()];
        for (int i = 0; i < defs.size(); i++) materials[i] = material(object(defs, i), textures, images);
    }

    private String[] images(Arr sources) {
        String[] hashes = new String[sources.size()];
        for (int i = 0; i < hashes.length; i++) {
            byte[] bytes = data.image(object(sources, i));
            if (bytes == null) continue;
            try {
                var image = ExternalModelImporter.normalizeImageBytesToPng(bytes, "gltf_img_" + i);
                hashes[i] = image.getKey();
                blobs.putIfAbsent(image.getKey(), image.getValue());
            } catch (IOException | RuntimeException e) {
                LOG.log(Level.FINE, "Cannot decode glTF image " + i, e);
            }
        }
        return hashes;
    }

    private static MaterialGroup material(Obj def, Arr textures, String[] images) {
        boolean translucent = "BLEND".equalsIgnoreCase(def.getString("alphaMode", "OPAQUE"));
        Obj pbr = def.getObj("pbrMetallicRoughness");
        if (pbr == null) return new MaterialGroup("", 0xFFFFFFFF, translucent);

        Arr f = array(pbr, "baseColorFactor");
        int argb = 0xFFFFFFFF;
        if (f.size() >= 4) {
            float alpha = f.get(3).asFloat();
            argb = ExternalModelImporter.packArgb(alpha, f.get(0).asFloat(), f.get(1).asFloat(), f.get(2).asFloat());
            if (alpha < 0.98f) translucent = true;
        }
        Obj color = pbr.getObj("baseColorTexture");
        int texture = color == null ? -1 : color.getInt("index", -1);
        int idx = object(textures, texture).getInt("source", -1);
        String hash = idx >= 0 && idx < images.length && images[idx] != null ? images[idx] : "";
        return new MaterialGroup(hash, argb, translucent);
    }

    private ImportResult build(String format) throws IOException {
        int textures = blobs.size();
        var imported = new ImportedMeshes(format, blobs);
        var parts = new ArrayList<Node>();
        for (Instance instance : instances()) {
            Obj mesh = object(meshes, instance.mesh);
            Arr primitives = array(mesh, "primitives");
            if (primitives.size() == 0) continue;
            var builder = new MeshBuilder(instance.world);
            for (int i = 0; i < primitives.size(); i++) builder.add(object(primitives, i));
            if (builder.faces.isEmpty()) continue;
            String label = instance.label.isBlank() ? mesh.getString("name", name + "_" + instance.mesh) : instance.label;
            parts.add(imported.add(label, new WorkbenchMeshData(builder.groups, builder.faces)));
        }
        if (parts.isEmpty()) throw new IOException("glTF/GLB 中未找到网格: " + name);
        return imported.result(name, parts, textures);
    }

    private record Instance(int mesh, String label, Mat4 world) {}
    private record Visit(int node, Mat4 parent) {}

    private List<Integer> roots() {
        var roots = new ArrayList<Integer>();
        Arr scenes = array(data.root, "scenes");
        int active = Math.max(0, Math.min(scenes.size() - 1, data.root.getInt("scene", 0)));
        Arr selected = array(object(scenes, active), "nodes");
        for (int i = 0; i < selected.size(); i++) roots.add(selected.get(i).asInt());
        if (!roots.isEmpty()) return roots;

        var children = new BitSet(nodes.size());
        for (int i = 0; i < nodes.size(); i++) {
            Arr child = array(object(nodes, i), "children");
            for (int j = 0; j < child.size(); j++) {
                int index = child.get(j).asInt();
                if (index >= 0 && index < nodes.size()) children.set(index);
            }
        }
        for (int i = 0; i < nodes.size(); i++) if (!children.get(i)) roots.add(i);
        return roots;
    }

    private List<Instance> instances() throws IOException {
        var result = new ArrayList<Instance>();
        var path = new BitSet(nodes.size());
        var stack = new ArrayDeque<Visit>();
        List<Integer> roots = roots();
        for (int i = roots.size() - 1; i >= 0; i--) stack.push(new Visit(roots.get(i), Mat4.IDENTITY));
        while (!stack.isEmpty()) {
            Visit visit = stack.pop();
            int index = visit.node;
            if (index < 0 || index >= nodes.size()) continue;
            // A null parent marks the return from this node. Shared meshes can occur on many paths.
            if (visit.parent == null) {
                path.clear(index);
                continue;
            }
            if (path.get(index)) continue;
            path.set(index);
            Obj node = object(nodes, index);
            Mat4 local = gltfNodeLocalMatrix(node);
            Mat4 world = visit.parent == Mat4.IDENTITY ? local
                    : local == Mat4.IDENTITY ? visit.parent : visit.parent.mul(local);
            int mesh = node.getInt("mesh", -1);
            if (mesh >= 0 && mesh < meshes.size()) {
                if (result.size() == MAX_INSTANCES) throw new IOException("glTF 模型部件过多");
                result.add(new Instance(mesh, node.getString("name", ""), world));
            }
            stack.push(new Visit(index, null));
            Arr children = array(node, "children");
            for (int i = children.size() - 1; i >= 0; i--) stack.push(new Visit(children.get(i).asInt(), world));
        }
        if (result.isEmpty()) {
            for (int i = 0; i < meshes.size(); i++) result.add(new Instance(i, "", Mat4.IDENTITY));
        }
        return result;
    }

    private static Mat4 gltfNodeLocalMatrix(Obj node) {
        Arr mat = node.getArr("matrix");
        if (mat != null && mat.size() >= 16) {
            double[] cols = new double[16];
            for (int i = 0; i < 16; i++) cols[i] = mat.get(i).asDouble();
            return new Mat4(cols);
        }
        boolean hasT = node.has("translation");
        boolean hasR = node.has("rotation");
        boolean hasS = node.has("scale");
        if (!hasT && !hasR && !hasS) return Mat4.IDENTITY;
        float[] t = ExternalModelImporter.readVec3(node, "translation", 0f, 0f, 0f);
        float[] s = ExternalModelImporter.readVec3(node, "scale", 1f, 1f, 1f);
        double rx = 0.0, ry = 0.0, rz = 0.0, rw = 1.0;
        Arr rArr = node.getArr("rotation");
        if (rArr != null && rArr.size() >= 4) {
            rx = rArr.get(0).asDouble();
            ry = rArr.get(1).asDouble();
            rz = rArr.get(2).asDouble();
            rw = rArr.get(3).asDouble();
        }
        return Mat4.fromTRS(new Vec(t[0], t[1], t[2]), new Quat(rx, ry, rz, rw), new Vec(s[0], s[1], s[2]));
    }

    /** Compute the cofactor matrix once per instance, including mirrors and singular scales. */
    private static final class Transform {
        final Mat4 world;
        final double c00, c01, c02, c10, c11, c12, c20, c21, c22, sign;

        Transform(Mat4 m) {
            world = m;
            double a00 = m.get(0, 0), a01 = m.get(0, 1), a02 = m.get(0, 2);
            double a10 = m.get(1, 0), a11 = m.get(1, 1), a12 = m.get(1, 2);
            double a20 = m.get(2, 0), a21 = m.get(2, 1), a22 = m.get(2, 2);
            c00 = a11 * a22 - a12 * a21;
            c01 = a12 * a20 - a10 * a22;
            c02 = a10 * a21 - a11 * a20;
            c10 = a02 * a21 - a01 * a22;
            c11 = a00 * a22 - a02 * a20;
            c12 = a01 * a20 - a00 * a21;
            c20 = a01 * a12 - a02 * a11;
            c21 = a02 * a10 - a00 * a12;
            c22 = a00 * a11 - a01 * a10;
            double det = a00 * c00 + a01 * c01 + a02 * c02;
            sign = det < 0.0 ? -1.0 : 1.0;
        }

        Vec3f position(Accessor pos, int index) {
            var p = new Vec3f(pos.value(index, 0), pos.value(index, 1), pos.value(index, 2));
            if (world != Mat4.IDENTITY) p.transformPosition(world);
            return p;
        }

        Vec3f normal(Accessor source, int i, Vec3f face) {
            if (source == null) return face;
            float nx = source.value(i, 0), ny = source.value(i, 1), nz = source.value(i, 2);
            if (world == Mat4.IDENTITY) return new Vec3f(nx, ny, nz).normalize();
            double tx = sign * (c00 * nx + c01 * ny + c02 * nz);
            double ty = sign * (c10 * nx + c11 * ny + c12 * nz);
            double tz = sign * (c20 * nx + c21 * ny + c22 * nz);
            Vec3f out = new Vec3f((float) tx, (float) ty, (float) tz);
            if (out.lengthSquared() <= 1e-12f) return new Vec3f(0f, 1f, 0f);
            return out.normalize();
        }
    }

    private final class MeshBuilder {
        final Transform transform;
        final List<MaterialGroup> groups = new ArrayList<>();
        final Map<Integer, Integer> materialIndices = new HashMap<>();
        final List<Tri> faces = new ArrayList<>();

        MeshBuilder(Mat4 world) {
            transform = new Transform(world);
        }

        private int materialIndex(int index) {
            return materialIndices.computeIfAbsent(index, key -> {
                groups.add(key >= 0 && key < materials.length ? materials[key] : DEFAULT_MATERIAL);
                return groups.size() - 1;
            });
        }

        void add(Obj prim) {
            int mode = prim.getInt("mode", 4);
            if (mode < 4 || mode > 6) return;
            Obj attrs = prim.getObj("attributes");
            if (attrs == null) return;
            Accessor pos = data.accessor(attrs.getInt("POSITION", -1), 3);
            if (pos == null) return;
            Accessor indices = data.accessor(prim.getInt("indices", -1), 1);
            if (prim.has("indices") && indices == null) return;
            Accessor normals = data.accessor(attrs.getInt("NORMAL", -1), 3);
            Accessor uv = data.accessor(attrs.getInt("TEXCOORD_0", -1), 2);
            if (normals != null && normals.count() < pos.count()) normals = null;
            if (uv != null && uv.count() < pos.count()) uv = null;
            int material = materialIndex(prim.getInt("material", -1));
            int count = indices == null ? pos.count() : indices.count();
            for (int k = 0; k + 2 < count; k += mode == 4 ? 3 : 1) {
                int a = mode == 6 ? 0 : k, b = k + 1, c = k + 2;
                if (indices != null) {
                    a = indices.index(a);
                    b = indices.index(b);
                    c = indices.index(c);
                }
                // A triangle strip alternates winding. A mirrored instance reverses it once more.
                boolean flip = (transform.sign < 0.0) != (mode == 5 && (k & 1) != 0);
                emit(pos, normals, uv, material, a, flip ? c : b, flip ? b : c);
            }
        }

        private void emit(Accessor pos, Accessor normals, Accessor uv, int material, int i, int j, int k) {
            if (i < 0 || j < 0 || k < 0 || i >= pos.count() || j >= pos.count() || k >= pos.count()) return;
            Vec3f a = transform.position(pos, i), b = transform.position(pos, j), c = transform.position(pos, k);
            Vec3f face = normals == null ? ExternalModelImporter.computeFaceNormal(a, b, c) : null;
            Vec3f na = transform.normal(normals, i, face);
            Vec3f nb = transform.normal(normals, j, face);
            Vec3f nc = transform.normal(normals, k, face);
            faces.add(new Tri(material,
                    a.x, a.y, a.z, na.x, na.y, na.z, tex(uv, i, 0), tex(uv, i, 1),
                    b.x, b.y, b.z, nb.x, nb.y, nb.z, tex(uv, j, 0), tex(uv, j, 1),
                    c.x, c.y, c.z, nc.x, nc.y, nc.z, tex(uv, k, 0), tex(uv, k, 1)));
        }

        private static float tex(Accessor uv, int vertex, int component) {
            return uv == null ? 0f : uv.value(vertex, component);
        }
    }
}
