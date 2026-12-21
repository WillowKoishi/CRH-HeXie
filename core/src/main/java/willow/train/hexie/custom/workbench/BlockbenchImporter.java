package willow.train.hexie.custom.workbench;

import static willow.train.hexie.custom.workbench.ExternalModelImporter.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.util.MiniJson;
import willow.train.hexie.base.util.MiniJson.Arr;
import willow.train.hexie.base.util.MiniJson.Bool;
import willow.train.hexie.base.util.MiniJson.Num;
import willow.train.hexie.base.util.MiniJson.Obj;
import willow.train.hexie.base.util.MiniJson.Value;
import willow.train.hexie.custom.workbench.WorkbenchMeshData.Tri;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;

/** Per-file state for Blockbench 4.x inline groups and 5.x group references. */
final class BlockbenchImporter {
    private static final Logger LOG = Logger.getLogger(BlockbenchImporter.class.getName());
    private final Map<String, byte[]> blobs = new LinkedHashMap<>();
    private final ImportedMeshes imported = new ImportedMeshes("bbmodel", blobs);
    private final List<Texture> textures = new ArrayList<>();
    private final Map<String, Integer> texById = new HashMap<>();
    private final Map<String, Obj> groups = new HashMap<>();
    private final List<Element> elements = new ArrayList<>();
    private final Map<String, Integer> indices = new HashMap<>();
    private final Path dir;
    private final boolean perTextureUv;
    private final int resW, resH;
    private int textureCount;

    private record Element(Node node, float[] origin) {}
    private record Texture(String hash, int width, int height, int uvWidth, int uvHeight, boolean glass) {
        static final Texture EMPTY = new Texture("", 0, 0, 0, 0, false);
    }
    private record Surface(int material, float width, float height) {}

    private BlockbenchImporter(Obj root, Path dir) {
        this.dir = dir;
        Obj meta = root.getObj("meta");
        String format = meta == null ? "" : meta.getString("model_format", "").toLowerCase(Locale.ROOT);
        perTextureUv = switch (format) {
            case "free", "generic", "gltf", "obj" -> true;
            default -> false;
        };
        Obj res = root.getObj("resolution");
        resW = res == null ? 16 : Math.max(1, res.getInt("width", 16));
        resH = res == null ? 16 : Math.max(1, res.getInt("height", 16));
    }

    static ImportResult read(Path file, Path dir, String name) throws IOException {
        Obj root = MiniJson.parseObject(Files.readString(file, StandardCharsets.UTF_8));
        var model = new BlockbenchImporter(root, dir);
        model.textures(root.getArr("textures"));
        model.groups(root.getArr("groups"));
        model.elements(root.getArr("elements"));
        if (model.elements.isEmpty()) {
            throw new IOException("未在 .bbmodel 中找到可导入的网格或立方体元素: " + name);
        }
        List<Node> children = model.outliner(root.getArr("outliner"), new float[3]);
        for (var element : model.elements) {
            if (element != null) children.add(element.node);
        }
        return model.imported.result(name, children, model.textureCount);
    }

    private void textures(Arr entries) {
        if (entries == null) return;
        for (int i = 0; i < entries.size(); i++) {
            // Numeric references address array slots, even if an earlier texture was removed.
            if (!entries.get(i).isObj()) {
                textures.add(Texture.EMPTY);
                continue;
            }
            Obj tex = entries.getObj(i);
            String name = tex.getString("name", "tex_" + i);
            String mode = tex.getString("render_mode", "default").toLowerCase(Locale.ROOT);
            boolean glass = mode.equals("layered") || mode.equals("translucent")
                    || (!mode.equals("opaque") && isGlassName(name));
            Image image = resolveImage(tex, name);
            String hash = "";
            int width = tex.getInt("width", 0), height = tex.getInt("height", 0);
            if (image != null) {
                hash = image.hash();
                blobs.putIfAbsent(hash, image.png());
                if (width <= 0) width = image.width();
                if (height <= 0) height = image.height();
            }
            textures.add(new Texture(hash, width, height, tex.getInt("uv_width", 0), tex.getInt("uv_height", 0), glass));
            textureCount++;
            String id = tex.getString("id", ""), uuid = tex.getString("uuid", "");
            if (!id.isEmpty()) texById.put(id, i);
            if (!uuid.isEmpty()) texById.put(uuid, i);
        }
    }

    private Image resolveImage(Obj tex, String name) {
        Image found = loadTexture(tex.getString("relative_path", ""), false);
        if (found == null) found = loadTexture(tex.getString("path", ""), true);
        if (found != null) return found;

        String source = tex.getString("source", "");
        int comma = source.indexOf(',');
        if (source.startsWith("data:") && comma >= 0) {
            try {
                return image(Base64.getDecoder().decode(source.substring(comma + 1).replaceAll("\\s+", "")), name);
            } catch (IOException | IllegalArgumentException invalid) {
                LOG.log(Level.FINE, "Cannot decode embedded texture " + name, invalid);
            }
        }
        if (name.isBlank()) return null;
        return loadTexture(name.toLowerCase(Locale.ROOT).endsWith(".png") ? name : name + ".png", false);
    }

    private Image loadTexture(String ref, boolean trySibling) {
        if (ref.isEmpty()) return null;
        try {
            Path path = dir.resolve(ref.replace('\\', '/')).normalize();
            if (!Files.isRegularFile(path) && trySibling && path.getFileName() != null) {
                path = dir.resolve(path.getFileName());
            }
            if (Files.isRegularFile(path)) return image(Files.readAllBytes(path), ref);
        } catch (IOException | InvalidPathException invalid) {
            LOG.log(Level.FINE, "Cannot read texture " + ref, invalid);
        }
        return null;
    }

    private int textureIndex(Value value) {
        if (value == null || value.isNull() || value instanceof Bool b && !b.value()) return -1;
        if (value instanceof Num n) return n.asInt();
        if (value.isPrimitive()) {
            String key = value.asString();
            if (key.startsWith("#")) key = key.substring(1);
            Integer id = texById.get(key);
            if (id != null) return id;
            try {
                return Integer.parseInt(key);
            } catch (NumberFormatException ignored) {
                // Older projects can name a single default texture without assigning it an ID.
            }
        }
        return textures.isEmpty() ? -1 : 0;
    }

    private Surface surface(Materials materials, int index, boolean glass, float u, float v) {
        Texture tex = index < 0 || index >= textures.size() ? Texture.EMPTY : textures.get(index);
        return new Surface(materials.index(tex.hash, glass || tex.glass),
                uvScale(tex.uvWidth, tex.width, resW, u), uvScale(tex.uvHeight, tex.height, resH, v));
    }

    private float uvScale(int explicit, int pixels, int resolution, float extent) {
        if (explicit > 0) return explicit;
        if (perTextureUv && pixels > 0 || extent > resolution * 1.25f && pixels > resolution) return pixels;
        return resolution;
    }

    private void groups(Arr definitions) {
        if (definitions == null) return;
        for (Value entry : definitions.items()) {
            if (!entry.isObj()) continue;
            Obj def = entry.asObj();
            String uuid = def.getString("uuid", "");
            if (!uuid.isEmpty()) groups.put(uuid, def);
        }
    }

    private void elements(Arr entries) throws IOException {
        if (entries == null) return;
        for (int i = 0; i < entries.size(); ++i) {
            if (!entries.get(i).isObj()) continue;
            Obj el = entries.getObj(i);
            String name = el.getString("name", "part_" + i);
            float[] origin = readVec3(el, "origin", 0, 0, 0);
            WorkbenchMeshData geometry = switch (el.getString("type", "cube").toLowerCase(Locale.ROOT)) {
                case "mesh" -> mesh(el, name);
                case "cube" -> cube(el, origin, name);
                default -> WorkbenchMeshData.EMPTY;
            };
            if (geometry.isEmpty()) continue;
            float[] rot = readVec3(el, "rotation", 0, 0, 0);
            float[] scale = readVec3(el, "scale", 1, 1, 1);
            Node node = imported.add(name, geometry).withVisible(el.getBoolean("visibility", true))
                    .withPos(origin[0] / 16, origin[1] / 16, origin[2] / 16)
                    .withRot(rot[0], rot[1], rot[2]).withScale(scale[0], scale[1], scale[2]);
            // Keep all elements in file order. A duplicate ID may only address the first one.
            indices.putIfAbsent(el.getString("uuid", "el_" + i), elements.size());
            elements.add(new Element(node, origin));
        }
    }

    private List<Node> outliner(Arr entries, float[] parent) {
        List<Node> result = new ArrayList<>();
        if (entries == null) return result;
        for (Value entry : entries.items()) {
            if (entry.isPrimitive()) {
                Integer index = indices.remove(entry.asString());
                if (index == null) continue;
                Element part = elements.set(index, null);
                result.add(relative(part.node, part.origin, parent));
            } else if (entry.isObj()) {
                Obj group = entry.asObj();
                Obj def = groups.getOrDefault(group.getString("uuid", ""), group);
                float[] origin = readVec3(def, "origin", 0, 0, 0);
                List<Node> children = outliner(group.getArr("children"), origin);
                if (children.isEmpty()) continue;
                float[] rot = readVec3(def, "rotation", 0, 0, 0);
                Node node = ImportedMeshes.group(def.getString("name", "组"), children)
                        .withVisible(def.getBoolean("visibility", true)).withRot(rot[0], rot[1], rot[2]);
                result.add(relative(node, origin, parent));
            }
        }
        return result;
    }

    private static Node relative(Node node, float[] origin, float[] parent) {
        return node.withPos((origin[0] - parent[0]) / 16, (origin[1] - parent[1]) / 16, (origin[2] - parent[2]) / 16);
    }

    private WorkbenchMeshData mesh(Obj el, String elemName) {
        Obj vertsObj = el.getObj("vertices");
        Obj facesObj = el.getObj("faces");
        if (vertsObj == null || facesObj == null) {
            return WorkbenchMeshData.EMPTY;
        }
        String shading = el.getString("shading", "smooth").toLowerCase(Locale.ROOT);
        boolean smoothShading = !"flat".equals(shading);

        Map<String, Vec3f> verts = new HashMap<>();
        for (Map.Entry<String, Value> e : vertsObj.entries().entrySet()) {
            if (!e.getValue().isArr()) continue;
            Arr arr = e.getValue().asArr();
            if (arr.size() < 3) continue;
            verts.put(e.getKey(), new Vec3f(
                    arr.get(0).asFloat() / 16f,
                    arr.get(1).asFloat() / 16f,
                    arr.get(2).asFloat() / 16f));
        }

        record PreparedFace(List<String> sortedVkeys, Obj uvObj, int texIdx, Vec3f faceNormal) {}
        List<PreparedFace> preparedFaces = new ArrayList<>();
        Map<Integer, float[]> maxUvPerTex = new HashMap<>();
        Map<String, Vec3f> smoothAccum = smoothShading ? new HashMap<>() : null;

        for (Map.Entry<String, Value> fe : facesObj.entries().entrySet()) {
            if (!fe.getValue().isObj()) continue;
            Obj face = fe.getValue().asObj();
            Arr fvArr = face.getArr("vertices");
            if (fvArr == null || fvArr.size() < 3) continue;

            List<String> rawKeys = new ArrayList<>(fvArr.size());
            for (int i = 0; i < fvArr.size(); i++) {
                String vk = fvArr.get(i).asString();
                if (verts.containsKey(vk)) rawKeys.add(vk);
            }
            if (rawKeys.size() < 3) continue;

            List<String> sortedKeys = sortBlockbenchQuadVertices(rawKeys, verts);
            Vec3f fn = computeFaceNormal(
                    verts.get(sortedKeys.get(0)),
                    verts.get(sortedKeys.get(1)),
                    verts.get(sortedKeys.get(2)));

            if (smoothAccum != null) {
                for (String vk : sortedKeys) {
                    smoothAccum.computeIfAbsent(vk, k -> new Vec3f()).add(fn);
                }
            }

            int texIdx = textureIndex(face.get("texture"));
            Obj uvObj = face.getObj("uv");
            if (uvObj != null) {
                float[] maxUv = maxUvPerTex.computeIfAbsent(texIdx, k -> new float[]{0f, 0f});
                for (String vk : sortedKeys) {
                    Arr p = uvObj.getArr(vk);
                    if (p != null && p.size() >= 2) {
                        float u = Math.abs(p.get(0).asFloat());
                        float v = Math.abs(p.get(1).asFloat());
                        if (u > maxUv[0]) maxUv[0] = u;
                        if (v > maxUv[1]) maxUv[1] = v;
                    }
                }
            }
            preparedFaces.add(new PreparedFace(sortedKeys, uvObj, texIdx, fn));
        }

        if (smoothAccum != null) {
            for (Vec3f n : smoothAccum.values()) {
                if (n.lengthSquared() > 1e-10f) n.normalize();
                else n.set(0, 1, 0);
            }
        }

        var materials = new Materials();
        List<Tri> tris = new ArrayList<>(preparedFaces.size() * 2);
        boolean elemGlass = isGlassName(elemName);

        for (PreparedFace pf : preparedFaces) {
            float[] extent = maxUvPerTex.get(pf.texIdx());
            Surface face = surface(materials, pf.texIdx(), elemGlass,
                    extent == null ? 0 : extent[0], extent == null ? 0 : extent[1]);
            int matIdx = face.material;
            float uvW = face.width, uvH = face.height;

            List<String> keys = pf.sortedVkeys();
            String k0 = keys.get(0);
            Vec3f p0 = verts.get(k0);
            Vec3f n0 = smoothAccum != null ? smoothAccum.getOrDefault(k0, pf.faceNormal()) : pf.faceNormal();
            float[] uv0 = readFaceUv(pf.uvObj(), k0, uvW, uvH);

            for (int i = 1; i + 1 < keys.size(); i++) {
                String k1 = keys.get(i);
                String k2 = keys.get(i + 1);
                Vec3f p1 = verts.get(k1);
                Vec3f p2 = verts.get(k2);
                Vec3f n1 = smoothAccum != null ? smoothAccum.getOrDefault(k1, pf.faceNormal()) : pf.faceNormal();
                Vec3f n2 = smoothAccum != null ? smoothAccum.getOrDefault(k2, pf.faceNormal()) : pf.faceNormal();
                float[] uv1 = readFaceUv(pf.uvObj(), k1, uvW, uvH);
                float[] uv2 = readFaceUv(pf.uvObj(), k2, uvW, uvH);

                tris.add(new Tri(matIdx,
                        p0.x, p0.y, p0.z, n0.x, n0.y, n0.z, uv0[0], uv0[1],
                        p1.x, p1.y, p1.z, n1.x, n1.y, n1.z, uv1[0], uv1[1],
                        p2.x, p2.y, p2.z, n2.x, n2.y, n2.z, uv2[0], uv2[1]));
            }
        }
        return materials.withFaces(tris);
    }

    /** Exact Java port of Blockbench's {@code MeshFace.prototype.getSortedVertices()}. */
    private static List<String> sortBlockbenchQuadVertices(List<String> vertices, Map<String, Vec3f> posMap) {
        if (vertices.size() != 4) return vertices;
        Vec3f v0 = posMap.get(vertices.get(0));
        Vec3f v1 = posMap.get(vertices.get(1));
        Vec3f v2 = posMap.get(vertices.get(2));
        Vec3f v3 = posMap.get(vertices.get(3));
        if (bbOppositeSideOfEdge(v1, v2, v0, v3)) {
            return List.of(vertices.get(2), vertices.get(0), vertices.get(1), vertices.get(3));
        } else if (bbOppositeSideOfEdge(v0, v1, v2, v3)) {
            return List.of(vertices.get(0), vertices.get(2), vertices.get(1), vertices.get(3));
        }
        return vertices;
    }

    /** Exact port of Blockbench's {@code test(base1, base2, top, check)} plane-side predicate. */
    private static boolean bbOppositeSideOfEdge(Vec3f base1, Vec3f base2, Vec3f top, Vec3f check) {
        Vec3f ab = new Vec3f(base2).sub(base1);
        float lenSq = ab.lengthSquared();
        Vec3f closest;
        if (lenSq < 1e-12f) {
            closest = new Vec3f(base1);
        } else {
            float t = new Vec3f(top).sub(base1).dot(ab) / lenSq;
            closest = new Vec3f(base1).fma(t, ab);
        }
        Vec3f normal = closest.sub(top);
        return normal.dot(check.x - base2.x, check.y - base2.y, check.z - base2.z) > 0f;
    }

    private static float[] readFaceUv(Obj uvObj, String vkey, float uvW, float uvH) {
        if (uvObj == null) return new float[]{0f, 0f};
        Arr p = uvObj.getArr(vkey);
        if (p == null || p.size() < 2) return new float[]{0f, 0f};
        return new float[]{
                p.get(0).asFloat() / Math.max(1f, uvW),
                p.get(1).asFloat() / Math.max(1f, uvH)
        };
    }

    private WorkbenchMeshData cube(Obj el, float[] originPx, String elemName) {
        if (!el.has("from") || !el.has("to")) return WorkbenchMeshData.EMPTY;
        float[] from = readVec3(el, "from", 0f, 0f, 0f);
        float[] to = readVec3(el, "to", 16f, 16f, 16f);
        float inflate = el.getFloat("inflate", 0f);
        float x0 = (Math.min(from[0], to[0]) - inflate - originPx[0]) / 16f;
        float y0 = (Math.min(from[1], to[1]) - inflate - originPx[1]) / 16f;
        float z0 = (Math.min(from[2], to[2]) - inflate - originPx[2]) / 16f;
        float x1 = (Math.max(from[0], to[0]) + inflate - originPx[0]) / 16f;
        float y1 = (Math.max(from[1], to[1]) + inflate - originPx[1]) / 16f;
        float z1 = (Math.max(from[2], to[2]) + inflate - originPx[2]) / 16f;

        var materials = new Materials();
        List<Tri> tris = new ArrayList<>(12);
        boolean elemGlass = isGlassName(elemName);
        Obj facesObj = el.getObj("faces");

        String[] faceNames = {"north", "south", "east", "west", "up", "down"};
        for (String fn : faceNames) {
            Obj fObj = facesObj != null ? facesObj.getObj(fn) : null;
            if (facesObj != null && fObj == null) continue;
            if (fObj != null && fObj.has("texture") && fObj.get("texture").isNull()) continue;

            int texIdx = fObj != null ? textureIndex(fObj.get("texture")) : -1;
            float rawU0 = 0, rawV0 = 0, rawU1 = resW, rawV1 = resH;
            if (fObj != null) {
                Arr uvArr = fObj.getArr("uv");
                if (uvArr != null && uvArr.size() >= 4) {
                    rawU0 = uvArr.get(0).asFloat();
                    rawV0 = uvArr.get(1).asFloat();
                    rawU1 = uvArr.get(2).asFloat();
                    rawV1 = uvArr.get(3).asFloat();
                }
            }
            float maxU = Math.max(Math.abs(rawU0), Math.abs(rawU1));
            float maxV = Math.max(Math.abs(rawV0), Math.abs(rawV1));

            Surface face = surface(materials, texIdx, elemGlass, maxU, maxV);
            int uvRot = fObj != null ? fObj.getInt("rotation", 0) : 0;
            emitCubeFace(tris, face.material, fn, x0, y0, z0, x1, y1, z1, rawU0 / face.width, rawV0 / face.height,
                    rawU1 / face.width, rawV1 / face.height, uvRot, Mat4.IDENTITY);
        }
        return materials.withFaces(tris);
    }
}
