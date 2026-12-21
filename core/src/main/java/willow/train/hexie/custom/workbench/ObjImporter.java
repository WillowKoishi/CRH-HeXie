package willow.train.hexie.custom.workbench;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringTokenizer;
import java.util.logging.Level;
import java.util.logging.Logger;
import willow.train.hexie.custom.workbench.ExternalModelImporter.ImportResult;
import willow.train.hexie.custom.workbench.ExternalModelImporter.Vec3f;
import willow.train.hexie.custom.workbench.WorkbenchMeshData.MaterialGroup;
import willow.train.hexie.custom.workbench.WorkbenchMeshData.Tri;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;

/** Read Wavefront records once. Material names stay symbolic until all libraries have been read. */
final class ObjImporter {
    private static final Logger LOG = Logger.getLogger(ObjImporter.class.getName());
    private final Map<String, byte[]> blobs = new LinkedHashMap<>();
    private final Map<String, MaterialGroup> library = new LinkedHashMap<>();
    private final Map<String, Part> parts = new LinkedHashMap<>();
    private final List<Vec3f> positions = new ArrayList<>();
    private final List<Vec3f> normals = new ArrayList<>();
    private final List<float[]> uvs = new ArrayList<>();
    private Corner[] corners = new Corner[4];
    private String partName;
    private String material = "default";

    private static final class Part {
        final Map<String, Integer> materials = new LinkedHashMap<>();
        final List<Tri> triangles = new ArrayList<>();
    }

    private static final class Corner {
        Vec3f point, normal;
        float u, v;
    }

    private ObjImporter(String name) {
        partName = name;
    }

    static ImportResult read(Path file, Path dir, String name) throws IOException {
        var obj = new ObjImporter(name);
        try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            for (String s; (s = reader.readLine()) != null;) {
                String line = content(s);
                if (line.isEmpty()) continue;
                obj.record(line, dir);
            }
        }
        if (obj.parts.isEmpty()) throw new IOException("未在 .obj 中解析出有效三角形面: " + name);
        return obj.finish(dir, name);
    }

    private void record(String line, Path dir) {
        var fields = new StringTokenizer(line);
        String key = fields.nextToken();
        switch (key) {
            case "mtllib" -> {
                String ref = value(line, key);
                if (!ref.isEmpty()) loadLibrary(dir, ref);
            }
            case "v" -> positions.add(vector(fields));
            case "vt" -> {
                float u = number(fields), v = number(fields);
                uvs.add(Float.isFinite(u) && Float.isFinite(v) ? new float[]{u, 1f - v} : null);
            }
            case "vn" -> {
                Vec3f n = vector(fields);
                if (n != null) {
                    if (n.lengthSquared() > 1e-12f) n.normalize();
                    else n.set(0, 1, 0);
                }
                normals.add(n);
            }
            case "g", "o" -> {
                if (fields.hasMoreTokens()) partName = value(line, key);
            }
            case "usemtl" -> material = fields.hasMoreTokens() ? value(line, key) : "default";
            case "f" -> face(fields);
        }
    }

    private void face(StringTokenizer fields) {
        int count = fields.countTokens();
        if (count < 3) return;
        if (count > corners.length) corners = Arrays.copyOf(corners, count);
        try {
            for (int i = 0; i < count; i++) {
                if (corners[i] == null) corners[i] = new Corner();
                if (!corner(fields.nextToken(), corners[i])) return;
            }
        } catch (NumberFormatException invalidIndex) {
            return;
        }

        Part part = parts.computeIfAbsent(partName, name -> new Part());
        int index = part.materials.computeIfAbsent(material, name -> part.materials.size());
        for (int i = 1; i + 1 < count; i++) {
            part.triangles.add(triangle(index, corners[0], corners[i], corners[i + 1]));
        }
    }

    private boolean corner(String token, Corner result) {
        int first = token.indexOf('/');
        int second = first < 0 ? -1 : token.indexOf('/', first + 1);
        int end = token.length();
        result.point = lookup(positions, token, 0, first < 0 ? end : first);
        if (result.point == null) return false;
        var uv = first < 0 ? null : lookup(uvs, token, first + 1, second < 0 ? end : second);
        result.u = uv == null ? 0 : uv[0];
        result.v = uv == null ? 0 : uv[1];
        result.normal = second < 0 ? null : lookup(normals, token, second + 1, end);
        return true;
    }

    private static <T> T lookup(List<T> table, String token, int start, int end) {
        if (start == end) return null;
        int value = Integer.parseInt(token, start, end, 10);
        int index = value < 0 ? table.size() + value : value - 1;
        return index >= 0 && index < table.size() ? table.get(index) : null;
    }

    private static Tri triangle(int material, Corner a, Corner b, Corner c) {
        Vec3f x = a.point, y = b.point, z = c.point;
        Vec3f normal = a.normal == null || b.normal == null || c.normal == null
                ? ExternalModelImporter.computeFaceNormal(x, y, z) : null;
        Vec3f na = a.normal == null ? normal : a.normal;
        Vec3f nb = b.normal == null ? normal : b.normal;
        Vec3f nc = c.normal == null ? normal : c.normal;
        return new Tri(material,
                x.x, x.y, x.z, na.x, na.y, na.z, a.u, a.v,
                y.x, y.y, y.z, nb.x, nb.y, nb.z, b.u, b.v,
                z.x, z.y, z.z, nc.x, nc.y, nc.z, c.u, c.v);
    }

    private ImportResult finish(Path dir, String name) throws IOException {
        if (library.isEmpty()) loadLibrary(dir, name + ".mtl");
        MaterialGroup fallback = new MaterialGroup(blobs.isEmpty() ? texture(dir, name + ".png") : "", -1, false);
        int textures = blobs.size();
        var imported = new ImportedMeshes("obj", blobs);
        List<Node> nodes = new ArrayList<>(parts.size());
        for (var entry : parts.entrySet()) {
            Part part = entry.getValue();
            List<MaterialGroup> materials = new ArrayList<>(part.materials.size());
            for (String key : part.materials.keySet()) materials.add(library.getOrDefault(key, fallback));
            nodes.add(imported.add(entry.getKey(), new WorkbenchMeshData(materials, part.triangles)));
        }
        return imported.result(name, nodes, textures);
    }

    private void loadLibrary(Path dir, String ref) {
        try {
            Path path = dir.resolve(ref).normalize();
            if (!Files.isRegularFile(path)) return;
            var current = new Material();
            try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                for (String s; (s = reader.readLine()) != null;) {
                    String line = content(s);
                    if (line.isEmpty()) continue;
                    var fields = new StringTokenizer(line);
                    String key = fields.nextToken();
                    switch (key) {
                        case "newmtl" -> {
                            current.store(library);
                            current = new Material();
                            current.name = fields.hasMoreTokens() ? value(line, key) : "default";
                        }
                        case "Kd" -> {
                            Vec3f color = vector(fields);
                            if (color != null) current.color = color;
                        }
                        case "d", "Tr" -> {
                            float alpha = number(fields);
                            if (Float.isFinite(alpha)) current.alpha = key.equals("Tr") ? 1f - alpha : alpha;
                        }
                        case "map_Kd" -> current.hash = texture(path.getParent(), value(line, key));
                    }
                }
            }
            current.store(library);
        } catch (IOException | InvalidPathException ex) {
            LOG.log(Level.FINE, "Cannot read material library " + ref, ex);
        }
    }

    private static final class Material {
        String name;
        String hash = "";
        Vec3f color = new Vec3f(1, 1, 1);
        float alpha = 1;

        void store(Map<String, MaterialGroup> library) {
            if (name == null) return;
            int argb = ExternalModelImporter.packArgb(alpha, color.x, color.y, color.z);
            library.put(name, new MaterialGroup(hash, argb, alpha < .98f || ExternalModelImporter.isGlassName(name)));
        }
    }

    private String texture(Path dir, String ref) {
        Path path = ExternalModelImporter.resolveTexturePath(dir, ref);
        if (path == null) return "";
        try {
            var asset = ExternalModelImporter.loadImageAsPngBlob(path);
            blobs.putIfAbsent(asset.getKey(), asset.getValue());
            return asset.getKey();
        } catch (IOException ex) {
            LOG.log(Level.FINE, "Cannot read texture " + path, ex);
            return "";
        }
    }

    private static String content(String line) {
        if (line.startsWith("\ufeff")) line = line.substring(1);
        if (line.indexOf('#') >= 0) {
            boolean quoted = false;
            for (int i = 0; i < line.length(); ++i) {
                char c = line.charAt(i);
                if (c == '"') quoted = !quoted;
                if (!quoted && c == '#' && (i == 0 || Character.isWhitespace(line.charAt(i - 1)))) {
                    line = line.substring(0, i);
                    break;
                }
            }
        }
        return line.trim();
    }

    private static String value(String line, String key) {
        String value = line.substring(key.length()).trim();
        return value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")
                ? value.substring(1, value.length() - 1) : value;
    }

    private static Vec3f vector(StringTokenizer fields) {
        float x = number(fields), y = number(fields), z = number(fields);
        return Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z) ? new Vec3f(x, y, z) : null;
    }

    private static float number(StringTokenizer fields) {
        if (!fields.hasMoreTokens()) return Float.NaN;
        try {
            return Float.parseFloat(fields.nextToken());
        } catch (NumberFormatException invalid) {
            return Float.NaN;
        }
    }
}
