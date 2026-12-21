package willow.train.hexie.custom.workbench;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.imageio.ImageIO;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.util.MiniJson;
import willow.train.hexie.base.util.MiniJson.Arr;
import willow.train.hexie.base.util.MiniJson.Obj;
import willow.train.hexie.base.util.MiniJson.Value;
import willow.train.hexie.custom.asset.ImageLimits;
import willow.train.hexie.custom.workbench.WorkbenchMeshData.MaterialGroup;
import willow.train.hexie.custom.workbench.WorkbenchMeshData.Tri;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;

/**
 * Pure-Java 17 multi-format external 3D model importer strictly matching Blockbench's open-source
 * {@code bbmodel.js} and {@code mesh.js} geometry specifications (zero MC/Gson/JOML dependencies):
 * <ul>
 *   <li><b>.bbmodel</b>: supports both Blockbench 4.x and 5.x ({@code model.groups} + {@code outliner}),
 *       freeform {@code mesh} elements (exact {@code getSortedVertices()} winding, {@code calculateNormals()}
 *       smooth vertex normals, per-texture {@code uv_width}/{@code uv_height}), classic {@code cube} elements,
 *       embedded base64 PNGs + {@code relative_path}/{@code path} textures, and hierarchical group origin/rotation.</li>
 *   <li><b>.obj</b>: auto-resolves {@code .mtl} &amp; {@code map_Kd} textures, {@code o}/{@code g} sub-objects, smooth normals.</li>
 *   <li><b>.json</b>: Minecraft block models.</li>
 *   <li><b>.glb / .gltf</b>: glTF 2.0 binary &amp; JSON with embedded/external buffers &amp; textures.</li>
 * </ul>
 */
public final class ExternalModelImporter {
    private static final Logger LOG = Logger.getLogger(ExternalModelImporter.class.getName());
    private ExternalModelImporter() {}

    public record ImportResult(
            Node rootNode,
            Map<String, byte[]> assetBlobs,
            int meshCount,
            int textureCount
    ) {}

    public static ImportResult importFile(Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IOException("模型文件不存在: " + file);
        }
        String fileName = file.getFileName().toString();
        String lower = fileName.toLowerCase(Locale.ROOT);
        String baseName = stripExt(fileName);
        Path dir = file.toAbsolutePath().normalize().getParent();

        try {
            if (lower.endsWith(".bbmodel")) return BlockbenchImporter.read(file, dir, baseName);
            if (lower.endsWith(".obj")) return ObjImporter.read(file, dir, baseName);
            if (lower.endsWith(".json")) return importMinecraftJson(file, dir, baseName);
            if (lower.endsWith(".glb") || lower.endsWith(".gltf")) {
                return GltfImporter.read(file, dir, baseName, lower.endsWith(".glb"));
            }
        } catch (IllegalArgumentException | ClassCastException | IllegalStateException invalid) {
            throw new IOException("无法读取模型 " + fileName, invalid);
        }
        throw new IOException("暂不支持的模型格式: " + fileName + " (支持 .bbmodel / .obj / .json / .glb / .gltf)");
    }

    public static Map.Entry<String, byte[]> loadImageAsPngBlob(Path imageFile) throws IOException {
        byte[] raw = Files.readAllBytes(imageFile);
        return normalizeImageBytesToPng(raw, imageFile.getFileName().toString());
    }

    public static Map.Entry<String, byte[]> normalizeImageBytesToPng(byte[] raw, String hintName) throws IOException {
        Image image = image(raw, hintName);
        return Map.entry(image.hash(), image.png());
    }

    record Image(String hash, byte[] png, int width, int height) {}

    static Image image(byte[] raw, String hintName) throws IOException {
        BufferedImage decoded = ImageLimits.WORKBENCH.decode(raw);
        if (decoded == null) throw new IOException("无法解码贴图: " + hintName);
        byte[] png = raw;
        if (!AssetKind.hasPngSignature(raw)) {
            var output = new ByteArrayOutputStream();
            if (!ImageIO.write(decoded, "PNG", output)) throw new IOException("无法转换贴图: " + hintName);
            png = output.toByteArray();
        }
        if (png.length > AssetKind.WORKBENCH_PNG.maxBytes()) throw new IOException("贴图过大: " + hintName);
        return new Image(WorkbenchMeshData.sha256Hex(png), png, decoded.getWidth(), decoded.getHeight());
    }

    static final class Materials {
        private final Map<MaterialGroup, Integer> indices = new HashMap<>();
        private final List<MaterialGroup> groups = new ArrayList<>();

        int index(String texture, boolean glass) {
            var group = new MaterialGroup(texture, 0xffffffff, glass);
            Integer index = indices.putIfAbsent(group, groups.size());
            if (index != null) return index;
            groups.add(group);
            return groups.size() - 1;
        }

        WorkbenchMeshData withFaces(List<Tri> faces) {
            return faces.isEmpty() ? WorkbenchMeshData.EMPTY : new WorkbenchMeshData(groups, faces);
        }
    }

    static final class Vec3f {
        float x, y, z;
        Vec3f() {}
        Vec3f(float x, float y, float z) { this.x = x; this.y = y; this.z = z; }
        Vec3f(Vec3f o) { this.x = o.x; this.y = o.y; this.z = o.z; }
        Vec3f add(Vec3f o) { x += o.x; y += o.y; z += o.z; return this; }
        Vec3f sub(Vec3f o) { x -= o.x; y -= o.y; z -= o.z; return this; }
        Vec3f fma(float s, Vec3f o) { x += s * o.x; y += s * o.y; z += s * o.z; return this; }
        float dot(Vec3f o) { return x * o.x + y * o.y + z * o.z; }
        float dot(float ox, float oy, float oz) { return x * ox + y * oy + z * oz; }
        float lengthSquared() { return x * x + y * y + z * z; }
        Vec3f set(float nx, float ny, float nz) { x = nx; y = ny; z = nz; return this; }
        Vec3f normalize() {
            float l = (float) Math.sqrt(lengthSquared());
            if (l > 1e-12f) { x /= l; y /= l; z /= l; }
            return this;
        }
        Vec3f cross(Vec3f o) {
            return new Vec3f(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x);
        }
        void transformPosition(Mat4 m) {
            Vec v = m.transformPosition(new Vec(x, y, z));
            this.x = (float) v.x();
            this.y = (float) v.y();
            this.z = (float) v.z();
        }
    }

    static Path resolveTexturePath(Path dir, String ref) {
        if (ref == null || ref.isBlank()) return null;
        String path = ref.trim().replace("\"", "").replace('\\', '/');
        try {
            Path absolute = Path.of(path);
            if (absolute.isAbsolute() && Files.isRegularFile(absolute)) return absolute;
        } catch (InvalidPathException ignored) {
            // Resource identifiers and paths from a different OS can still resolve by name.
        }
        if (dir == null) return null;
        int colon = path.indexOf(':');
        if (colon >= 0) path = path.substring(colon + 1);
        Path relative = relativeTexture(dir, path);
        if (relative != null || !path.contains("/")) return relative;
        return relativeTexture(dir, path.substring(path.lastIndexOf('/') + 1));
    }

    private static Path relativeTexture(Path dir, String ref) {
        try {
            Path path = dir.resolve(ref).normalize();
            if (Files.isRegularFile(path)) return path;
            if (!ref.endsWith(".png")) {
                Path png = dir.resolve(ref + ".png").normalize();
                if (Files.isRegularFile(png)) return png;
            }
        } catch (InvalidPathException ignored) {
            // A missing optional texture does not invalidate the mesh.
        }
        return null;
    }

    private record BlockTextures(Map<String, String> hashes, int count) {}

    private static BlockTextures blockTextures(Obj defs, Path dir, Map<String, byte[]> blobs) {
        if (defs == null) return new BlockTextures(Map.of(), 0);
        Map<String, String> hashes = new HashMap<>();
        Map<String, String> aliases = new HashMap<>();
        for (var entry : defs.entries().entrySet()) {
            if (!entry.getValue().isPrimitive()) continue;
            String ref = entry.getValue().asString();
            if (ref.startsWith("#")) {
                aliases.put(entry.getKey(), ref.substring(1));
                continue;
            }
            Path path = resolveTexturePath(dir, ref);
            if (path == null) continue;
            try {
                var asset = loadImageAsPngBlob(path);
                blobs.putIfAbsent(asset.getKey(), asset.getValue());
                hashes.put(entry.getKey(), asset.getKey());
            } catch (IOException ex) {
                LOG.log(Level.FINE, "Cannot load model texture " + path, ex);
            }
        }
        int count = hashes.size();
        // Memoize entire chains, including unresolved and cyclic ones.
        for (String name : aliases.keySet()) {
            if (hashes.containsKey(name)) continue;
            Set<String> chain = new HashSet<>();
            while (aliases.containsKey(name) && !hashes.containsKey(name) && chain.add(name)) name = aliases.get(name);
            String hash = hashes.getOrDefault(name, "");
            for (String alias : chain) hashes.put(alias, hash);
        }
        return new BlockTextures(hashes, count);
    }

    private static ImportResult importMinecraftJson(Path file, Path dir, String baseName) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        Obj root = MiniJson.parseObject(text);
        Arr elements = root.getArr("elements");
        if (elements == null) {
            throw new IOException("Minecraft JSON 模型缺少 elements 字段: " + baseName);
        }

        Map<String, byte[]> blobs = new LinkedHashMap<>();
        var texMap = blockTextures(root.getObj("textures"), dir, blobs);
        var materials = new Materials();
        List<Tri> tris = new ArrayList<>();

        for (int i = 0; i < elements.size(); i++) {
            Value ev = elements.get(i);
            if (!ev.isObj()) continue;
            Obj el = ev.asObj();
            float[] from = readVec3(el, "from", 0f, 0f, 0f);
            float[] to = readVec3(el, "to", 16f, 16f, 16f);
            float x0 = (Math.min(from[0], to[0]) - 8f) / 16f, y0 = Math.min(from[1], to[1]) / 16f, z0 = (Math.min(from[2], to[2]) - 8f) / 16f;
            float x1 = (Math.max(from[0], to[0]) - 8f) / 16f, y1 = Math.max(from[1], to[1]) / 16f, z1 = (Math.max(from[2], to[2]) - 8f) / 16f;

            Mat4 xform = Mat4.IDENTITY;
            Obj rot = el.getObj("rotation");
            if (rot != null) {
                float[] orig = readVec3(rot, "origin", 8f, 8f, 8f);
                String axis = rot.getString("axis", "y");
                float angle = rot.getFloat("angle", 0f);
                xform = Node.composeTransform(0, 0, 0,
                        "x".equals(axis) ? angle : 0f,
                        "y".equals(axis) ? angle : 0f,
                        "z".equals(axis) ? angle : 0f,
                        1, 1, 1, (orig[0] - 8f) / 16f, orig[1] / 16f, (orig[2] - 8f) / 16f);
            }

            Obj faces = el.getObj("faces");
            if (faces == null) continue;
            for (Map.Entry<String, Value> fe : faces.entries().entrySet()) {
                if (!fe.getValue().isObj()) continue;
                Obj fObj = fe.getValue().asObj();
                String tRef = fObj.getString("texture", "");
                if (tRef.startsWith("#")) tRef = tRef.substring(1);
                int matIdx = materials.index(texMap.hashes.getOrDefault(tRef, ""), false);
                float u0 = 0f, v0 = 0f, u1 = 1f, v1 = 1f;
                Arr uvs = fObj.getArr("uv");
                if (uvs != null && uvs.size() >= 4) {
                    u0 = uvs.get(0).asFloat() / 16f;
                    v0 = uvs.get(1).asFloat() / 16f;
                    u1 = uvs.get(2).asFloat() / 16f;
                    v1 = uvs.get(3).asFloat() / 16f;
                }
                int uvRot = fObj.getInt("rotation", 0);
                emitCubeFace(tris, matIdx, fe.getKey().toLowerCase(Locale.ROOT), x0, y0, z0, x1, y1, z1, u0, v0, u1, v1, uvRot, xform);
            }
        }
        if (tris.isEmpty()) throw new IOException("Minecraft JSON 模型没有可渲染的面: " + baseName);

        WorkbenchMeshData md = materials.withFaces(tris);
        var imported = new ImportedMeshes("json", blobs);
        return imported.result(baseName, List.of(imported.add(baseName, md)), texMap.count);
    }

    // ==================== Shared Geometry & JSON Helpers ====================

    static void emitCubeFace(List<Tri> out, int matIdx, String face,
                                     float x0, float y0, float z0, float x1, float y1, float z1,
                                     float u0, float v0, float u1, float v1, int uvRot, Mat4 xform) {
        Vec3f p0, p1, p2, p3;
        switch (face) {
            case "north" -> { p0 = new Vec3f(x1, y1, z0); p1 = new Vec3f(x0, y1, z0); p2 = new Vec3f(x0, y0, z0); p3 = new Vec3f(x1, y0, z0); }
            case "south" -> { p0 = new Vec3f(x0, y1, z1); p1 = new Vec3f(x1, y1, z1); p2 = new Vec3f(x1, y0, z1); p3 = new Vec3f(x0, y0, z1); }
            case "west"  -> { p0 = new Vec3f(x0, y1, z0); p1 = new Vec3f(x0, y1, z1); p2 = new Vec3f(x0, y0, z1); p3 = new Vec3f(x0, y0, z0); }
            case "east"  -> { p0 = new Vec3f(x1, y1, z1); p1 = new Vec3f(x1, y1, z0); p2 = new Vec3f(x1, y0, z0); p3 = new Vec3f(x1, y0, z1); }
            case "up"    -> { p0 = new Vec3f(x0, y1, z0); p1 = new Vec3f(x1, y1, z0); p2 = new Vec3f(x1, y1, z1); p3 = new Vec3f(x0, y1, z1); }
            case "down"  -> { p0 = new Vec3f(x0, y0, z1); p1 = new Vec3f(x1, y0, z1); p2 = new Vec3f(x1, y0, z0); p3 = new Vec3f(x0, y0, z0); }
            default -> { return; }
        }
        if (xform != Mat4.IDENTITY) {
            p0.transformPosition(xform);
            p1.transformPosition(xform);
            p2.transformPosition(xform);
            p3.transformPosition(xform);
        }
        float[][] uvCorners = {{u0, v0}, {u1, v0}, {u1, v1}, {u0, v1}};
        int rotSteps = ((uvRot / 90) % 4 + 4) % 4;
        float[] c0 = uvCorners[(0 + rotSteps) % 4];
        float[] c1 = uvCorners[(1 + rotSteps) % 4];
        float[] c2 = uvCorners[(2 + rotSteps) % 4];
        float[] c3 = uvCorners[(3 + rotSteps) % 4];
        Vec3f nOut = computeFaceNormal(p0, p3, p2);
        out.add(new Tri(matIdx,
                p0.x, p0.y, p0.z, nOut.x, nOut.y, nOut.z, c0[0], c0[1],
                p3.x, p3.y, p3.z, nOut.x, nOut.y, nOut.z, c3[0], c3[1],
                p2.x, p2.y, p2.z, nOut.x, nOut.y, nOut.z, c2[0], c2[1]));
        out.add(new Tri(matIdx,
                p0.x, p0.y, p0.z, nOut.x, nOut.y, nOut.z, c0[0], c0[1],
                p2.x, p2.y, p2.z, nOut.x, nOut.y, nOut.z, c2[0], c2[1],
                p1.x, p1.y, p1.z, nOut.x, nOut.y, nOut.z, c1[0], c1[1]));
    }

    static Vec3f computeFaceNormal(Vec3f a, Vec3f b, Vec3f c) {
        Vec3f e1 = new Vec3f(b).sub(a);
        Vec3f e2 = new Vec3f(c).sub(a);
        Vec3f n = e1.cross(e2);
        if (n.lengthSquared() > 1e-12f) n.normalize();
        else n.set(0, 1, 0);
        return n;
    }

    /**
     * Strict glass/windshield name classifier: matches actual glass meshes/textures (e.g. {@code OuterGlass},
     * {@code innerglass}, {@code windshield}) while never falsely flagging opaque frames, window liners,
     * carbody shells, or specular-in-alpha {@code .TgPcDx.png} textures as translucent.
     */
    public static boolean isGlassName(String name) {
        if (name == null || name.isEmpty()) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        boolean mentionsGlass = lower.contains("glass")
                || lower.contains("windshield")
                || lower.contains("windowglass")
                || lower.contains("window_glass")
                || lower.contains("玻璃");
        if (!mentionsGlass) return false;
        return !lower.contains("frame")
                && !lower.contains("rim")
                && !lower.contains("border")
                && !lower.contains("rubber")
                && !lower.contains("liner")
                && !lower.contains("windowli")
                && !lower.contains("wall")
                && !lower.contains("body")
                && !lower.contains("base")
                && !lower.contains("door")
                && !lower.contains("chair")
                && !lower.contains("seat")
                && !lower.contains("bogie")
                && !lower.contains("wheel")
                && !lower.contains("coupler")
                && !lower.contains("antenna")
                && !lower.contains("wiper");
    }

    static int packArgb(float a, float r, float g, float b) {
        int ai = Math.max(0, Math.min(255, Math.round(a * 255f)));
        int ri = Math.max(0, Math.min(255, Math.round(r * 255f)));
        int gi = Math.max(0, Math.min(255, Math.round(g * 255f)));
        int bi = Math.max(0, Math.min(255, Math.round(b * 255f)));
        return (ai << 24) | (ri << 16) | (gi << 8) | bi;
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    static float[] readVec3(Obj obj, String key, float dx, float dy, float dz) {
        if (obj == null) return new float[]{dx, dy, dz};
        Arr a = obj.getArr(key);
        if (a == null || a.size() < 3) return new float[]{dx, dy, dz};
        return new float[]{a.get(0).asFloat(), a.get(1).asFloat(), a.get(2).asFloat()};
    }
}
