package willow.train.hexie.core.modelworkbench;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import willow.train.hexie.core.modelworkbench.WorkbenchMeshData.MaterialGroup;
import willow.train.hexie.core.modelworkbench.WorkbenchMeshData.Tri;

/**
 * Multi-format external 3D model importer strictly matching Blockbench's open-source {@code bbmodel.js}
 * and {@code mesh.js} geometry specifications:
 * <ul>
 *   <li><b>.bbmodel</b>: supports both Blockbench 4.x and 5.x ({@code model.groups} + {@code outliner}),
 *       freeform {@code mesh} elements (exact {@code getSortedVertices()} winding, {@code calculateNormals()}
 *       smooth vertex normals, per-texture {@code uv_width}/{@code uv_height}), classic {@code cube} elements,
 *       embedded base64 PNGs + {@code relative_path}/{@code path} textures, and hierarchical group origin/rotation.</li>
 *   <li><b>.obj</b>: auto-resolves {@code .mtl} & {@code map_Kd} textures, {@code o}/{@code g} sub-objects, smooth normals.</li>
 *   <li><b>.json</b>: Minecraft block models.</li>
 *   <li><b>.glb / .gltf</b>: glTF 2.0 binary & JSON with embedded/external buffers & textures.</li>
 * </ul>
 */
public final class ExternalModelImporter {
    private ExternalModelImporter() {}

    public record ImportResult(
            WorkbenchNode rootNode,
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
        Path dir = file.getParent();

        if (lower.endsWith(".bbmodel")) {
            return importBbmodel(file, dir, baseName);
        } else if (lower.endsWith(".obj")) {
            return importObj(file, dir, baseName);
        } else if (lower.endsWith(".json")) {
            return importMinecraftJson(file, dir, baseName);
        } else if (lower.endsWith(".glb") || lower.endsWith(".gltf")) {
            return importGltfOrGlb(file, dir, baseName, lower.endsWith(".glb"));
        }
        throw new IOException("暂不支持的模型格式: " + fileName + " (支持 .bbmodel / .obj / .json / .glb / .gltf)");
    }

    public static Map.Entry<String, byte[]> loadImageAsPngBlob(Path imageFile) throws IOException {
        byte[] raw = Files.readAllBytes(imageFile);
        return normalizeImageBytesToPng(raw, imageFile.getFileName().toString());
    }

    public static Map.Entry<String, byte[]> normalizeImageBytesToPng(byte[] raw, String hintName) throws IOException {
        if (raw == null || raw.length == 0) throw new IOException("空的贴图文件: " + hintName);
        if (raw.length >= 8 && (raw[0] & 0xFF) == 0x89 && raw[1] == 'P' && raw[2] == 'N' && raw[3] == 'G') {
            return Map.entry(WorkbenchMeshData.sha256Hex(raw), raw);
        }
        var img = ImageIO.read(new ByteArrayInputStream(raw));
        if (img == null) throw new IOException("无法解码贴图: " + hintName);
        var baos = new ByteArrayOutputStream();
        ImageIO.write(img, "PNG", baos);
        byte[] png = baos.toByteArray();
        return Map.entry(WorkbenchMeshData.sha256Hex(png), png);
    }

    // ==================== 1. Blockbench (.bbmodel) — Aligned with JannisX11/blockbench ====================

    private record BbTex(String hash, String name, int width, int height,
                         int explicitUvW, int explicitUvH, boolean translucent) {
        /** Matches Blockbench Texture.prototype.getUVWidth() for both per-texture UV (free/generic) and project UV. */
        float effectiveUvWidth(boolean perTextureUv, int projectResW, float maxObservedU) {
            if (explicitUvW > 0) return explicitUvW;
            if (perTextureUv && width > 0) return width;
            if (maxObservedU > projectResW * 1.25f && width > projectResW) return width;
            return Math.max(1, projectResW);
        }

        float effectiveUvHeight(boolean perTextureUv, int projectResH, float maxObservedV) {
            if (explicitUvH > 0) return explicitUvH;
            if (perTextureUv && height > 0) return height;
            if (maxObservedV > projectResH * 1.25f && height > projectResH) return height;
            return Math.max(1, projectResH);
        }
    }

    private record BbGroupDef(String uuid, String name, float[] originPx, float[] rotationDeg, boolean visible) {}

    private record ParsedElement(WorkbenchNode node, float[] originPx) {}

    private static ImportResult importBbmodel(Path file, Path dir, String baseName) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(text).getAsJsonObject();

        String modelFormat = "";
        if (root.has("meta") && root.get("meta").isJsonObject()) {
            modelFormat = getStr(root.getAsJsonObject("meta"), "model_format", "").toLowerCase(Locale.ROOT);
        }
        // Blockbench generic/free/gltf formats use per-texture UV sizes by default
        boolean perTextureUv = modelFormat.equals("free") || modelFormat.equals("generic")
                || modelFormat.equals("gltf") || modelFormat.equals("obj");

        int resW = 16, resH = 16;
        if (root.has("resolution") && root.get("resolution").isJsonObject()) {
            JsonObject res = root.getAsJsonObject("resolution");
            resW = Math.max(1, getInt(res, "width", 16));
            resH = Math.max(1, getInt(res, "height", 16));
        }

        var blobs = new LinkedHashMap<String, byte[]>();
        var textures = new ArrayList<BbTex>();
        var texById = new HashMap<String, Integer>();

        if (root.has("textures") && root.get("textures").isJsonArray()) {
            JsonArray tArr = root.getAsJsonArray("textures");
            for (int i = 0; i < tArr.size(); i++) {
                JsonObject tObj = tArr.get(i).getAsJsonObject();
                String tName = getStr(tObj, "name", "tex_" + i);
                String tUuid = getStr(tObj, "uuid", "");
                String tId = getStr(tObj, "id", String.valueOf(i));
                int tw = getInt(tObj, "width", 0);
                int th = getInt(tObj, "height", 0);
                int explicitUvW = tObj.has("uv_width") ? getInt(tObj, "uv_width", 0) : 0;
                int explicitUvH = tObj.has("uv_height") ? getInt(tObj, "uv_height", 0) : 0;

                String hash = "";
                String renderMode = getStr(tObj, "render_mode", "default").toLowerCase(Locale.ROOT);
                boolean trans = "layered".equals(renderMode) || "translucent".equals(renderMode)
                        || (!"opaque".equals(renderMode) && isGlassName(tName));

                // Match bbmodel.js resolution priority: relative_path -> path -> embedded data: URI -> sibling filename
                byte[] imgBytes = null;
                String relPath = getStr(tObj, "relative_path", "");
                if (dir != null && !relPath.isEmpty()) {
                    try {
                        Path rp = dir.resolve(relPath).normalize();
                        if (Files.isRegularFile(rp)) imgBytes = Files.readAllBytes(rp);
                    } catch (Exception ignored) {}
                }
                if (imgBytes == null) {
                    String absPath = getStr(tObj, "path", "");
                    if (!absPath.isEmpty()) {
                        try {
                            Path ap = Path.of(absPath);
                            if (Files.isRegularFile(ap)) imgBytes = Files.readAllBytes(ap);
                            else if (dir != null && ap.getFileName() != null) {
                                Path sib = dir.resolve(ap.getFileName());
                                if (Files.isRegularFile(sib)) imgBytes = Files.readAllBytes(sib);
                            }
                        } catch (Exception ignored) {}
                    }
                }
                if (imgBytes == null) {
                    String source = getStr(tObj, "source", "");
                    if (source.startsWith("data:")) {
                        int comma = source.indexOf(',');
                        if (comma >= 0) {
                            imgBytes = Base64.getDecoder().decode(source.substring(comma + 1).replaceAll("\\s+", ""));
                        }
                    }
                }
                if (imgBytes == null && dir != null && !tName.isEmpty()) {
                    Path sib = dir.resolve(tName.endsWith(".png") ? tName : (tName + ".png"));
                    if (Files.isRegularFile(sib)) imgBytes = Files.readAllBytes(sib);
                }

                if (imgBytes != null && imgBytes.length > 0) {
                    try {
                        var entry = normalizeImageBytesToPng(imgBytes, tName);
                        hash = entry.getKey();
                        blobs.putIfAbsent(hash, entry.getValue());
                        var bi = ImageIO.read(new ByteArrayInputStream(entry.getValue()));
                        if (bi != null) {
                            if (tw <= 0) tw = bi.getWidth();
                            if (th <= 0) th = bi.getHeight();
                        }
                    } catch (Exception ignored) {}
                }

                int idx = textures.size();
                textures.add(new BbTex(hash, tName, tw, th, explicitUvW, explicitUvH, trans));
                texById.put(String.valueOf(idx), idx);
                if (!tId.isEmpty()) texById.put(tId, idx);
                if (!tUuid.isEmpty()) texById.put(tUuid, idx);
            }
        }

        // Parse Blockbench 5.x separate top-level "groups" array
        var groupsByUuid = new HashMap<String, BbGroupDef>();
        if (root.has("groups") && root.get("groups").isJsonArray()) {
            for (JsonElement ge : root.getAsJsonArray("groups")) {
                if (!ge.isJsonObject()) continue;
                JsonObject g = ge.getAsJsonObject();
                String uuid = getStr(g, "uuid", "");
                if (uuid.isEmpty()) continue;
                groupsByUuid.put(uuid, new BbGroupDef(
                        uuid,
                        getStr(g, "name", "组"),
                        readVec3(g, "origin", 0f, 0f, 0f),
                        readVec3(g, "rotation", 0f, 0f, 0f),
                        !g.has("visibility") || g.get("visibility").getAsBoolean()));
            }
        }

        // Parse all elements (both freeform "mesh" and classic "cube")
        var elementMap = new LinkedHashMap<String, ParsedElement>();
        int meshCount = 0;
        if (root.has("elements") && root.get("elements").isJsonArray()) {
            JsonArray elems = root.getAsJsonArray("elements");
            for (int i = 0; i < elems.size(); i++) {
                JsonObject el = elems.get(i).getAsJsonObject();
                String uuid = getStr(el, "uuid", "el_" + i);
                String name = getStr(el, "name", "part_" + i);
                String type = getStr(el, "type", "cube");
                boolean vis = !el.has("visibility") || el.get("visibility").getAsBoolean();

                float[] originPx = readVec3(el, "origin", 0f, 0f, 0f);
                float[] rotDeg = readVec3(el, "rotation", 0f, 0f, 0f);
                float[] scaleVec = readVec3(el, "scale", 1f, 1f, 1f);

                WorkbenchMeshData meshData;
                boolean meshOriginInNode;
                if ("mesh".equalsIgnoreCase(type)) {
                    // Keep mesh vertices in element-local coordinates (around 0,0,0) matching Blockbench outliner.js!
                    meshData = parseBbMeshElementLocal(el, textures, texById, perTextureUv, resW, resH, name);
                    meshOriginInNode = true;
                } else if ("cube".equalsIgnoreCase(type)) {
                    // Cube vertices are in world space around origin; center them relative to originPx so node TRS matches!
                    meshData = parseBbCubeElementLocal(el, textures, texById, perTextureUv, resW, resH, originPx, name);
                    meshOriginInNode = true;
                } else {
                    continue;
                }
                if (meshData.isEmpty()) continue;

                byte[] encoded = meshData.encodeGzip();
                String meshHash = WorkbenchMeshData.sha256Hex(encoded);
                blobs.putIfAbsent(meshHash, encoded);
                meshCount++;

                WorkbenchNode node = WorkbenchNode.createImportedModel(name, meshHash, "", "bbmodel")
                        .withVisible(vis)
                        .withPos(originPx[0] / 16f, originPx[1] / 16f, originPx[2] / 16f)
                        .withRot(rotDeg[0], rotDeg[1], rotDeg[2])
                        .withScale(scaleVec[0], scaleVec[1], scaleVec[2]);
                elementMap.put(uuid, new ParsedElement(node, meshOriginInNode ? originPx : new float[]{0, 0, 0}));
            }
        }

        if (elementMap.isEmpty()) {
            throw new IOException("未在 .bbmodel 中找到可导入的网格或立方体元素: " + baseName);
        }

        // Reconstruct outliner hierarchy, subtracting parent group origin so nested transforms match Blockbench 1:1!
        var usedUuids = new HashSet<String>();
        var rootChildren = new ArrayList<WorkbenchNode>();
        float[] zeroOrigin = {0f, 0f, 0f};
        if (root.has("outliner") && root.get("outliner").isJsonArray()) {
            buildBbOutliner(root.getAsJsonArray("outliner"), groupsByUuid, elementMap, usedUuids, zeroOrigin, rootChildren);
        }
        for (var e : elementMap.entrySet()) {
            if (!usedUuids.contains(e.getKey())) {
                rootChildren.add(e.getValue().node());
            }
        }

        WorkbenchNode importedRoot = (rootChildren.size() == 1)
                ? rootChildren.getFirst()
                : WorkbenchNode.createGroup(baseName).withChildren(rootChildren);

        return new ImportResult(importedRoot, blobs, meshCount, textures.size());
    }

    private static void buildBbOutliner(JsonArray arr,
                                        Map<String, BbGroupDef> groupsByUuid,
                                        Map<String, ParsedElement> elementMap,
                                        Set<String> used,
                                        float[] parentOriginPx,
                                        List<WorkbenchNode> out) {
        for (JsonElement je : arr) {
            if (je.isJsonPrimitive()) {
                String uuid = je.getAsString();
                ParsedElement pe = elementMap.get(uuid);
                if (pe != null && used.add(uuid)) {
                    // Convert world origin -> local offset relative to parent group's origin
                    WorkbenchNode n = pe.node();
                    if (parentOriginPx[0] != 0f || parentOriginPx[1] != 0f || parentOriginPx[2] != 0f) {
                        n = n.withPos(
                                (pe.originPx()[0] - parentOriginPx[0]) / 16f,
                                (pe.originPx()[1] - parentOriginPx[1]) / 16f,
                                (pe.originPx()[2] - parentOriginPx[2]) / 16f);
                    }
                    out.add(n);
                }
            } else if (je.isJsonObject()) {
                JsonObject g = je.getAsJsonObject();
                String uuid = getStr(g, "uuid", "");
                BbGroupDef def = groupsByUuid.get(uuid);
                String gName = def != null ? def.name() : getStr(g, "name", "组");
                float[] gOrigin = def != null ? def.originPx() : readVec3(g, "origin", 0f, 0f, 0f);
                float[] gRot = def != null ? def.rotationDeg() : readVec3(g, "rotation", 0f, 0f, 0f);
                boolean gVis = def != null ? def.visible() : (!g.has("visibility") || g.get("visibility").getAsBoolean());

                var kids = new ArrayList<WorkbenchNode>();
                if (g.has("children") && g.get("children").isJsonArray()) {
                    buildBbOutliner(g.getAsJsonArray("children"), groupsByUuid, elementMap, used, gOrigin, kids);
                }
                if (!kids.isEmpty()) {
                    out.add(WorkbenchNode.createGroup(gName)
                            .withVisible(gVis)
                            .withPos(
                                    (gOrigin[0] - parentOriginPx[0]) / 16f,
                                    (gOrigin[1] - parentOriginPx[1]) / 16f,
                                    (gOrigin[2] - parentOriginPx[2]) / 16f)
                            .withRot(gRot[0], gRot[1], gRot[2])
                            .withChildren(kids));
                }
            }
        }
    }

    /**
     * Parses a Blockbench freeform {@code type: "mesh"} element using the exact open-source Blockbench
     * {@code MeshFace.getSortedVertices()} and {@code Mesh.calculateNormals()} algorithms.
     */
    private static WorkbenchMeshData parseBbMeshElementLocal(JsonObject el,
                                                             List<BbTex> textures,
                                                             Map<String, Integer> texById,
                                                             boolean perTextureUv,
                                                             int resW, int resH,
                                                             String elemName) {
        if (!el.has("vertices") || !el.get("vertices").isJsonObject()
                || !el.has("faces") || !el.get("faces").isJsonObject()) {
            return WorkbenchMeshData.EMPTY;
        }
        String shading = getStr(el, "shading", "smooth").toLowerCase(Locale.ROOT);
        boolean smoothShading = !"flat".equals(shading);

        // Element-local vertices in blocks (16 Blockbench px = 1 Minecraft block)
        var verts = new HashMap<String, Vector3f>();
        for (var e : el.getAsJsonObject("vertices").entrySet()) {
            if (!e.getValue().isJsonArray()) continue;
            JsonArray arr = e.getValue().getAsJsonArray();
            if (arr.size() < 3) continue;
            verts.put(e.getKey(), new Vector3f(
                    arr.get(0).getAsFloat() / 16f,
                    arr.get(1).getAsFloat() / 16f,
                    arr.get(2).getAsFloat() / 16f));
        }

        // Pre-scan faces to collect sorted vertex lists, face normals, and observed max UV per texture
        record PreparedFace(List<String> sortedVkeys, JsonObject uvObj, int texIdx, Vector3f faceNormal) {}
        var preparedFaces = new ArrayList<PreparedFace>();
        var maxUvPerTex = new HashMap<Integer, float[]>();
        var smoothAccum = smoothShading ? new HashMap<String, Vector3f>() : null;

        for (var fe : el.getAsJsonObject("faces").entrySet()) {
            if (!fe.getValue().isJsonObject()) continue;
            JsonObject face = fe.getValue().getAsJsonObject();
            if (!face.has("vertices") || !face.get("vertices").isJsonArray()) continue;
            JsonArray fvArr = face.getAsJsonArray("vertices");
            if (fvArr.size() < 3) continue;

            var rawKeys = new ArrayList<String>(fvArr.size());
            for (int i = 0; i < fvArr.size(); i++) {
                String vk = fvArr.get(i).getAsString();
                if (verts.containsKey(vk)) rawKeys.add(vk);
            }
            if (rawKeys.size() < 3) continue;

            // Exact Blockbench MeshFace.getSortedVertices() — preserves original face winding!
            List<String> sortedKeys = sortBlockbenchQuadVertices(rawKeys, verts);
            Vector3f fn = computeFaceNormal(
                    verts.get(sortedKeys.get(0)),
                    verts.get(sortedKeys.get(1)),
                    verts.get(sortedKeys.get(2)));

            if (smoothAccum != null) {
                for (String vk : sortedKeys) {
                    smoothAccum.computeIfAbsent(vk, k -> new Vector3f()).add(fn);
                }
            }

            int texIdx = resolveBbTextureIndex(face.get("texture"), textures, texById);
            JsonObject uvObj = face.has("uv") && face.get("uv").isJsonObject()
                    ? face.getAsJsonObject("uv") : null;
            if (uvObj != null) {
                float[] maxUv = maxUvPerTex.computeIfAbsent(texIdx, k -> new float[]{0f, 0f});
                for (String vk : sortedKeys) {
                    if (uvObj.has(vk) && uvObj.get(vk).isJsonArray()) {
                        JsonArray p = uvObj.getAsJsonArray(vk);
                        if (p.size() >= 2) {
                            float u = Math.abs(p.get(0).getAsFloat());
                            float v = Math.abs(p.get(1).getAsFloat());
                            if (u > maxUv[0]) maxUv[0] = u;
                            if (v > maxUv[1]) maxUv[1] = v;
                        }
                    }
                }
            }
            preparedFaces.add(new PreparedFace(sortedKeys, uvObj, texIdx, fn));
        }

        // Normalize vertex smooth normals (Blockbench Mesh.calculateNormals())
        if (smoothAccum != null) {
            for (Vector3f n : smoothAccum.values()) {
                if (n.lengthSquared() > 1e-10f) n.normalize();
                else n.set(0, 1, 0);
            }
        }

        var matMap = new LinkedHashMap<String, Integer>();
        var materials = new ArrayList<MaterialGroup>();
        var tris = new ArrayList<Tri>(preparedFaces.size() * 2);
        boolean elemGlass = isGlassName(elemName);

        for (PreparedFace pf : preparedFaces) {
            String texHash = "";
            boolean trans = elemGlass;
            float[] obsMax = maxUvPerTex.getOrDefault(pf.texIdx(), new float[]{0f, 0f});
            float uvW = resW, uvH = resH;
            if (pf.texIdx() >= 0 && pf.texIdx() < textures.size()) {
                BbTex bt = textures.get(pf.texIdx());
                texHash = bt.hash();
                trans = trans || bt.translucent();
                uvW = bt.effectiveUvWidth(perTextureUv, resW, obsMax[0]);
                uvH = bt.effectiveUvHeight(perTextureUv, resH, obsMax[1]);
            }
            final String fTex = texHash;
            final boolean fTrans = trans;
            int matIdx = matMap.computeIfAbsent(fTex + "|" + (fTrans ? "T" : "O"), k -> {
                int idx = materials.size();
                materials.add(new MaterialGroup(fTex, 0xFFFFFFFF, fTrans));
                return idx;
            });

            List<String> keys = pf.sortedVkeys();
            String k0 = keys.get(0);
            Vector3f p0 = verts.get(k0);
            Vector3f n0 = smoothAccum != null ? smoothAccum.getOrDefault(k0, pf.faceNormal()) : pf.faceNormal();
            float[] uv0 = readFaceUv(pf.uvObj(), k0, uvW, uvH);

            for (int i = 1; i + 1 < keys.size(); i++) {
                String k1 = keys.get(i);
                String k2 = keys.get(i + 1);
                Vector3f p1 = verts.get(k1);
                Vector3f p2 = verts.get(k2);
                Vector3f n1 = smoothAccum != null ? smoothAccum.getOrDefault(k1, pf.faceNormal()) : pf.faceNormal();
                Vector3f n2 = smoothAccum != null ? smoothAccum.getOrDefault(k2, pf.faceNormal()) : pf.faceNormal();
                float[] uv1 = readFaceUv(pf.uvObj(), k1, uvW, uvH);
                float[] uv2 = readFaceUv(pf.uvObj(), k2, uvW, uvH);

                tris.add(new Tri(matIdx,
                        p0.x, p0.y, p0.z, n0.x, n0.y, n0.z, uv0[0], uv0[1],
                        p1.x, p1.y, p1.z, n1.x, n1.y, n1.z, uv1[0], uv1[1],
                        p2.x, p2.y, p2.z, n2.x, n2.y, n2.z, uv2[0], uv2[1]));
            }
        }
        return tris.isEmpty() ? WorkbenchMeshData.EMPTY : new WorkbenchMeshData(materials, tris);
    }

    /**
     * Exact Java port of Blockbench's {@code MeshFace.prototype.getSortedVertices()} from
     * {@code js/outliner/types/mesh.js}. Guarantees valid non-crossed quads while preserving exact winding!
     */
    private static List<String> sortBlockbenchQuadVertices(List<String> vertices, Map<String, Vector3f> posMap) {
        if (vertices.size() != 4) return vertices;
        Vector3f v0 = posMap.get(vertices.get(0));
        Vector3f v1 = posMap.get(vertices.get(1));
        Vector3f v2 = posMap.get(vertices.get(2));
        Vector3f v3 = posMap.get(vertices.get(3));
        if (bbOppositeSideOfEdge(v1, v2, v0, v3)) {
            return List.of(vertices.get(2), vertices.get(0), vertices.get(1), vertices.get(3));
        } else if (bbOppositeSideOfEdge(v0, v1, v2, v3)) {
            return List.of(vertices.get(0), vertices.get(2), vertices.get(1), vertices.get(3));
        }
        return vertices;
    }

    /** Exact port of Blockbench's {@code test(base1, base2, top, check)} plane-side predicate. */
    private static boolean bbOppositeSideOfEdge(Vector3f base1, Vector3f base2, Vector3f top, Vector3f check) {
        Vector3f ab = new Vector3f(base2).sub(base1);
        float lenSq = ab.lengthSquared();
        Vector3f closest;
        if (lenSq < 1e-12f) {
            closest = new Vector3f(base1);
        } else {
            float t = new Vector3f(top).sub(base1).dot(ab) / lenSq;
            closest = new Vector3f(base1).fma(t, ab);
        }
        // normal = closest - top (points from top across line base1-base2)
        Vector3f normal = closest.sub(top);
        // Plane passing through base2 with this normal: distance = dot(normal, check - base2)
        return normal.dot(check.x - base2.x, check.y - base2.y, check.z - base2.z) > 0f;
    }

    private static float[] readFaceUv(JsonObject uvObj, String vkey, float uvW, float uvH) {
        if (uvObj == null || !uvObj.has(vkey) || !uvObj.get(vkey).isJsonArray()) return new float[]{0f, 0f};
        JsonArray p = uvObj.getAsJsonArray(vkey);
        if (p.size() < 2) return new float[]{0f, 0f};
        return new float[]{
                p.get(0).getAsFloat() / Math.max(1f, uvW),
                p.get(1).getAsFloat() / Math.max(1f, uvH)
        };
    }

    private static WorkbenchMeshData parseBbCubeElementLocal(JsonObject el,
                                                             List<BbTex> textures,
                                                             Map<String, Integer> texById,
                                                             boolean perTextureUv,
                                                             int resW, int resH,
                                                             float[] originPx,
                                                             String elemName) {
        if (!el.has("from") || !el.has("to")) return WorkbenchMeshData.EMPTY;
        float[] from = readVec3(el, "from", 0f, 0f, 0f);
        float[] to = readVec3(el, "to", 16f, 16f, 16f);
        float inflate = getFloat(el, "inflate", 0f);
        // Express cube vertices relative to element originPx so node TRS (pos=origin/16, rot=rotation) applies cleanly!
        float x0 = (Math.min(from[0], to[0]) - inflate - originPx[0]) / 16f;
        float y0 = (Math.min(from[1], to[1]) - inflate - originPx[1]) / 16f;
        float z0 = (Math.min(from[2], to[2]) - inflate - originPx[2]) / 16f;
        float x1 = (Math.max(from[0], to[0]) + inflate - originPx[0]) / 16f;
        float y1 = (Math.max(from[1], to[1]) + inflate - originPx[1]) / 16f;
        float z1 = (Math.max(from[2], to[2]) + inflate - originPx[2]) / 16f;

        Matrix4f identity = new Matrix4f();
        var matMap = new LinkedHashMap<String, Integer>();
        var materials = new ArrayList<MaterialGroup>();
        var tris = new ArrayList<Tri>(12);
        boolean elemGlass = isGlassName(elemName);
        JsonObject facesObj = el.has("faces") && el.get("faces").isJsonObject()
                ? el.getAsJsonObject("faces") : null;

        String[] faceNames = {"north", "south", "east", "west", "up", "down"};
        for (String fn : faceNames) {
            JsonObject fObj = (facesObj != null && facesObj.has(fn) && facesObj.get(fn).isJsonObject())
                    ? facesObj.getAsJsonObject(fn) : null;
            if (facesObj != null && fObj == null) continue;
            if (fObj != null && fObj.has("texture") && fObj.get("texture").isJsonNull()) continue;

            int texIdx = fObj != null ? resolveBbTextureIndex(fObj.get("texture"), textures, texById) : -1;
            float rawU0 = 0, rawV0 = 0, rawU1 = resW, rawV1 = resH;
            if (fObj != null && fObj.has("uv") && fObj.get("uv").isJsonArray()) {
                JsonArray uvArr = fObj.getAsJsonArray("uv");
                if (uvArr.size() >= 4) {
                    rawU0 = uvArr.get(0).getAsFloat();
                    rawV0 = uvArr.get(1).getAsFloat();
                    rawU1 = uvArr.get(2).getAsFloat();
                    rawV1 = uvArr.get(3).getAsFloat();
                }
            }
            float maxU = Math.max(Math.abs(rawU0), Math.abs(rawU1));
            float maxV = Math.max(Math.abs(rawV0), Math.abs(rawV1));

            String texHash = "";
            boolean trans = elemGlass;
            float uvW = resW, uvH = resH;
            if (texIdx >= 0 && texIdx < textures.size()) {
                BbTex bt = textures.get(texIdx);
                texHash = bt.hash();
                trans = trans || bt.translucent();
                uvW = bt.effectiveUvWidth(perTextureUv, resW, maxU);
                uvH = bt.effectiveUvHeight(perTextureUv, resH, maxV);
            }
            final String fTex = texHash;
            final boolean fTrans = trans;
            int matIdx = matMap.computeIfAbsent(fTex + "|" + (fTrans ? "T" : "O"), k -> {
                int idx = materials.size();
                materials.add(new MaterialGroup(fTex, 0xFFFFFFFF, fTrans));
                return idx;
            });

            float u0 = rawU0 / Math.max(1f, uvW);
            float v0 = rawV0 / Math.max(1f, uvH);
            float u1 = rawU1 / Math.max(1f, uvW);
            float v1 = rawV1 / Math.max(1f, uvH);
            int uvRot = fObj != null ? getInt(fObj, "rotation", 0) : 0;
            emitCubeFace(tris, matIdx, fn, x0, y0, z0, x1, y1, z1, u0, v0, u1, v1, uvRot, identity);
        }
        return tris.isEmpty() ? WorkbenchMeshData.EMPTY : new WorkbenchMeshData(materials, tris);
    }

    private static int resolveBbTextureIndex(JsonElement texEl, List<BbTex> textures, Map<String, Integer> texById) {
        if (texEl == null || texEl.isJsonNull()) return -1;
        if (texEl.isJsonPrimitive()) {
            var p = texEl.getAsJsonPrimitive();
            if (p.isBoolean() && !p.getAsBoolean()) return -1;
            if (p.isNumber()) return p.getAsInt();
            String s = p.getAsString();
            if (s.startsWith("#")) s = s.substring(1);
            Integer idx = texById.get(s);
            if (idx != null) return idx;
            try { return Integer.parseInt(s); } catch (NumberFormatException ignored) {}
        }
        return textures.isEmpty() ? -1 : 0;
    }

    // ==================== 2. Wavefront OBJ + MTL ====================

    private record ObjMat(String texHash, int argb, boolean translucent) {}

    private static ImportResult importObj(Path objFile, Path dir, String baseName) throws IOException {
        String objText = Files.readString(objFile, StandardCharsets.UTF_8);
        var blobs = new LinkedHashMap<String, byte[]>();
        var objMats = new LinkedHashMap<String, ObjMat>();
        int textureCount = 0;

        for (String raw : objText.split("\\R")) {
            String line = raw.trim();
            if (line.startsWith("mtllib ")) {
                String mtlName = line.substring(7).trim();
                Path mtlPath = dir != null ? dir.resolve(mtlName) : Path.of(mtlName);
                if (Files.isRegularFile(mtlPath)) {
                    textureCount += loadMtlFile(mtlPath, blobs, objMats);
                }
            }
        }
        if (objMats.isEmpty() && dir != null) {
            Path sameMtl = dir.resolve(baseName + ".mtl");
            if (Files.isRegularFile(sameMtl)) {
                textureCount += loadMtlFile(sameMtl, blobs, objMats);
            }
        }
        String fallbackTexHash = "";
        if (textureCount == 0 && dir != null) {
            Path samePng = dir.resolve(baseName + ".png");
            if (Files.isRegularFile(samePng)) {
                var e = loadImageAsPngBlob(samePng);
                fallbackTexHash = e.getKey();
                blobs.putIfAbsent(fallbackTexHash, e.getValue());
                textureCount++;
            }
        }

        var positions = new ArrayList<Vector3f>();
        var uvs = new ArrayList<float[]>();
        var normals = new ArrayList<Vector3f>();

        record ObjPartBuilder(String name, LinkedHashMap<String, Integer> matIndices,
                              List<MaterialGroup> materials, List<Tri> tris) {}
        var parts = new LinkedHashMap<String, ObjPartBuilder>();
        String curPartName = baseName;
        String curMatName = "default";

        for (String raw : objText.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] tok = line.split("\\s+");
            switch (tok[0]) {
                case "v" -> {
                    if (tok.length >= 4) positions.add(new Vector3f(parseF(tok[1]), parseF(tok[2]), parseF(tok[3])));
                }
                case "vt" -> {
                    if (tok.length >= 3) uvs.add(new float[]{parseF(tok[1]), 1.0f - parseF(tok[2])});
                }
                case "vn" -> {
                    if (tok.length >= 4) {
                        Vector3f n = new Vector3f(parseF(tok[1]), parseF(tok[2]), parseF(tok[3]));
                        if (n.lengthSquared() > 1e-12f) n.normalize();
                        else n.set(0, 1, 0);
                        normals.add(n);
                    }
                }
                case "o", "g" -> {
                    if (tok.length >= 2 && !tok[1].isBlank()) {
                        curPartName = line.substring(tok[0].length()).trim();
                    }
                }
                case "usemtl" -> curMatName = tok.length >= 2 ? tok[1] : "default";
                case "f" -> {
                    if (tok.length < 4) continue;
                    final String finalMat = curMatName;
                    final String finalFb = fallbackTexHash;
                    ObjPartBuilder pb = parts.computeIfAbsent(curPartName,
                            n -> new ObjPartBuilder(n, new LinkedHashMap<>(), new ArrayList<>(), new ArrayList<>()));
                    int matIdx = pb.matIndices().computeIfAbsent(finalMat, mn -> {
                        ObjMat om = objMats.get(mn);
                        String th = om != null ? om.texHash() : finalFb;
                        int argb = om != null ? om.argb() : 0xFFFFFFFF;
                        boolean trans = om != null && om.translucent();
                        int idx = pb.materials().size();
                        pb.materials().add(new MaterialGroup(th, argb, trans));
                        return idx;
                    });

                    int nCorners = tok.length - 1;
                    Vector3f[] ps = new Vector3f[nCorners];
                    Vector3f[] ns = new Vector3f[nCorners];
                    float[] us = new float[nCorners];
                    float[] vs = new float[nCorners];
                    boolean valid = true;
                    for (int i = 0; i < nCorners; i++) {
                        String[] idxParts = tok[i + 1].split("/");
                        int vi = resolveObjIndex(idxParts[0], positions.size());
                        if (vi < 0 || vi >= positions.size()) { valid = false; break; }
                        ps[i] = positions.get(vi);
                        if (idxParts.length >= 2 && !idxParts[1].isEmpty()) {
                            int vti = resolveObjIndex(idxParts[1], uvs.size());
                            if (vti >= 0 && vti < uvs.size()) {
                                us[i] = uvs.get(vti)[0];
                                vs[i] = uvs.get(vti)[1];
                            }
                        }
                        if (idxParts.length >= 3 && !idxParts[2].isEmpty()) {
                            int vni = resolveObjIndex(idxParts[2], normals.size());
                            if (vni >= 0 && vni < normals.size()) ns[i] = normals.get(vni);
                        }
                    }
                    if (!valid) continue;
                    for (int i = 1; i + 1 < nCorners; i++) {
                        Vector3f fn = computeFaceNormal(ps[0], ps[i], ps[i + 1]);
                        Vector3f n0 = ns[0] != null ? ns[0] : fn;
                        Vector3f n1 = ns[i] != null ? ns[i] : fn;
                        Vector3f n2 = ns[i + 1] != null ? ns[i + 1] : fn;
                        pb.tris().add(new Tri(matIdx,
                                ps[0].x, ps[0].y, ps[0].z, n0.x, n0.y, n0.z, us[0], vs[0],
                                ps[i].x, ps[i].y, ps[i].z, n1.x, n1.y, n1.z, us[i], vs[i],
                                ps[i + 1].x, ps[i + 1].y, ps[i + 1].z, n2.x, n2.y, n2.z, us[i + 1], vs[i + 1]));
                    }
                }
                default -> {}
            }
        }

        var nodes = new ArrayList<WorkbenchNode>();
        int meshCount = 0;
        for (var pb : parts.values()) {
            if (pb.tris().isEmpty()) continue;
            var md = new WorkbenchMeshData(pb.materials(), pb.tris());
            byte[] encoded = md.encodeGzip();
            String hash = WorkbenchMeshData.sha256Hex(encoded);
            blobs.putIfAbsent(hash, encoded);
            meshCount++;
            nodes.add(WorkbenchNode.createImportedModel(pb.name(), hash, "", "obj"));
        }
        if (nodes.isEmpty()) throw new IOException("未在 .obj 中解析出有效三角形面: " + baseName);
        WorkbenchNode rootNode = (nodes.size() == 1)
                ? nodes.getFirst()
                : WorkbenchNode.createGroup(baseName).withChildren(nodes);
        return new ImportResult(rootNode, blobs, meshCount, textureCount);
    }

    private static int loadMtlFile(Path mtlPath, Map<String, byte[]> blobs, Map<String, ObjMat> out) throws IOException {
        Path mtlDir = mtlPath.getParent();
        String text = Files.readString(mtlPath, StandardCharsets.UTF_8);
        String name = null;
        float kr = 1f, kg = 1f, kb = 1f, alpha = 1f;
        String texHash = "";
        boolean transTex = false;
        int loadedTex = 0;

        for (String raw : text.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] tok = line.split("\\s+");
            switch (tok[0]) {
                case "newmtl" -> {
                    if (name != null) out.put(name, new ObjMat(texHash, packArgb(alpha, kr, kg, kb), alpha < 0.98f || transTex));
                    name = tok.length > 1 ? line.substring(6).trim() : "default";
                    kr = kg = kb = alpha = 1f;
                    texHash = "";
                    transTex = isGlassName(name);
                }
                case "Kd" -> { if (tok.length >= 4) { kr = parseF(tok[1]); kg = parseF(tok[2]); kb = parseF(tok[3]); } }
                case "d" -> { if (tok.length >= 2) alpha = Math.max(0f, Math.min(1f, parseF(tok[1]))); }
                case "Tr" -> { if (tok.length >= 2) alpha = Math.max(0f, Math.min(1f, 1f - parseF(tok[1]))); }
                case "map_Kd" -> {
                    String mapRef = line.substring(6).trim();
                    Path texPath = resolveTexturePath(mtlDir, mapRef);
                    if (texPath != null && Files.isRegularFile(texPath)) {
                        try {
                            var e = loadImageAsPngBlob(texPath);
                            texHash = e.getKey();
                            if (blobs.putIfAbsent(texHash, e.getValue()) == null) loadedTex++;
                        } catch (Exception ignored) {}
                    }
                }
                default -> {}
            }
        }
        if (name != null) out.put(name, new ObjMat(texHash, packArgb(alpha, kr, kg, kb), alpha < 0.98f || transTex));
        return loadedTex;
    }

    private static Path resolveTexturePath(Path dir, String ref) {
        if (ref == null || ref.isBlank()) return null;
        String clean = ref.replace('\\', '/');
        if (clean.contains(":")) clean = clean.substring(clean.indexOf(':') + 1);
        Path direct = Path.of(ref);
        if (Files.isRegularFile(direct)) return direct;
        if (dir != null) {
            Path rel = dir.resolve(clean);
            if (Files.isRegularFile(rel)) return rel;
            Path relPng = dir.resolve(clean.endsWith(".png") ? clean : (clean + ".png"));
            if (Files.isRegularFile(relPng)) return relPng;
            String fileOnly = clean.contains("/") ? clean.substring(clean.lastIndexOf('/') + 1) : clean;
            Path byName = dir.resolve(fileOnly);
            if (Files.isRegularFile(byName)) return byName;
            Path byNamePng = dir.resolve(fileOnly.endsWith(".png") ? fileOnly : (fileOnly + ".png"));
            if (Files.isRegularFile(byNamePng)) return byNamePng;
        }
        return null;
    }

    // ==================== 3. Minecraft Block JSON ====================

    private static ImportResult importMinecraftJson(Path file, Path dir, String baseName) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(text).getAsJsonObject();
        if (!root.has("elements") || !root.get("elements").isJsonArray()) {
            throw new IOException("Minecraft JSON 模型缺少 elements 字段: " + baseName);
        }

        var blobs = new LinkedHashMap<String, byte[]>();
        var texMap = new HashMap<String, String>();
        int texCount = 0;
        if (root.has("textures") && root.get("textures").isJsonObject()) {
            for (var e : root.getAsJsonObject("textures").entrySet()) {
                if (!e.getValue().isJsonPrimitive()) continue;
                Path p = resolveTexturePath(dir, e.getValue().getAsString());
                if (p != null) {
                    try {
                        var img = loadImageAsPngBlob(p);
                        blobs.putIfAbsent(img.getKey(), img.getValue());
                        texMap.put(e.getKey(), img.getKey());
                        texCount++;
                    } catch (Exception ignored) {}
                }
            }
        }

        var matMap = new LinkedHashMap<String, Integer>();
        var materials = new ArrayList<MaterialGroup>();
        var tris = new ArrayList<Tri>();

        JsonArray elements = root.getAsJsonArray("elements");
        for (int i = 0; i < elements.size(); i++) {
            JsonObject el = elements.get(i).getAsJsonObject();
            float[] from = readVec3(el, "from", 0f, 0f, 0f);
            float[] to = readVec3(el, "to", 16f, 16f, 16f);
            // Center MC [0..16] block coordinates on (0, 0, 0) floor center [-0.5..0.5, 0..1, -0.5..0.5]
            float x0 = (Math.min(from[0], to[0]) - 8f) / 16f, y0 = Math.min(from[1], to[1]) / 16f, z0 = (Math.min(from[2], to[2]) - 8f) / 16f;
            float x1 = (Math.max(from[0], to[0]) - 8f) / 16f, y1 = Math.max(from[1], to[1]) / 16f, z1 = (Math.max(from[2], to[2]) - 8f) / 16f;

            Matrix4f xform = new Matrix4f();
            if (el.has("rotation") && el.get("rotation").isJsonObject()) {
                JsonObject rot = el.getAsJsonObject("rotation");
                float[] orig = readVec3(rot, "origin", 8f, 8f, 8f);
                String axis = getStr(rot, "axis", "y");
                float angle = getFloat(rot, "angle", 0f);
                xform = WorkbenchNode.composeTransform(0, 0, 0,
                        "x".equals(axis) ? angle : 0f,
                        "y".equals(axis) ? angle : 0f,
                        "z".equals(axis) ? angle : 0f,
                        1, 1, 1, (orig[0] - 8f) / 16f, orig[1] / 16f, (orig[2] - 8f) / 16f);
            }

            JsonObject faces = el.has("faces") && el.get("faces").isJsonObject()
                    ? el.getAsJsonObject("faces") : null;
            if (faces == null) continue;
            for (var fe : faces.entrySet()) {
                if (!fe.getValue().isJsonObject()) continue;
                JsonObject fObj = fe.getValue().getAsJsonObject();
                String tRef = getStr(fObj, "texture", "");
                if (tRef.startsWith("#")) tRef = tRef.substring(1);
                final String texHash = texMap.getOrDefault(tRef, "");
                int matIdx = matMap.computeIfAbsent(texHash, k -> {
                    int idx = materials.size();
                    materials.add(new MaterialGroup(texHash, 0xFFFFFFFF, false));
                    return idx;
                });
                float u0 = 0f, v0 = 0f, u1 = 1f, v1 = 1f;
                if (fObj.has("uv") && fObj.get("uv").isJsonArray()) {
                    JsonArray uvs = fObj.getAsJsonArray("uv");
                    if (uvs.size() >= 4) {
                        u0 = uvs.get(0).getAsFloat() / 16f;
                        v0 = uvs.get(1).getAsFloat() / 16f;
                        u1 = uvs.get(2).getAsFloat() / 16f;
                        v1 = uvs.get(3).getAsFloat() / 16f;
                    }
                }
                int uvRot = getInt(fObj, "rotation", 0);
                emitCubeFace(tris, matIdx, fe.getKey().toLowerCase(Locale.ROOT), x0, y0, z0, x1, y1, z1, u0, v0, u1, v1, uvRot, xform);
            }
        }
        if (tris.isEmpty()) throw new IOException("Minecraft JSON 模型没有可渲染的面: " + baseName);

        var md = new WorkbenchMeshData(materials, tris);
        byte[] encoded = md.encodeGzip();
        String hash = WorkbenchMeshData.sha256Hex(encoded);
        blobs.put(hash, encoded);
        return new ImportResult(WorkbenchNode.createImportedModel(baseName, hash, "", "json"), blobs, 1, texCount);
    }

    // ==================== 4. glTF 2.0 (.glb / .gltf) ====================

    private static ImportResult importGltfOrGlb(Path file, Path dir, String baseName, boolean isGlb) throws IOException {
        JsonObject root;
        byte[] glbBin = null;
        if (isGlb) {
            byte[] all = Files.readAllBytes(file);
            if (all.length < 20) throw new IOException("无效的 GLB 文件");
            ByteBuffer bb = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
            if (bb.getInt() != 0x46546C67) throw new IOException("无效的 GLB 文件头");
            bb.getInt(); bb.getInt();
            String jsonStr = null;
            while (bb.remaining() >= 8) {
                int chunkLen = bb.getInt();
                int chunkType = bb.getInt();
                if (chunkLen < 0 || chunkLen > bb.remaining()) break;
                byte[] chunk = new byte[chunkLen];
                bb.get(chunk);
                if (chunkType == 0x4E4F534A) jsonStr = new String(chunk, StandardCharsets.UTF_8);
                else if (chunkType == 0x004E4942) glbBin = chunk;
            }
            if (jsonStr == null) throw new IOException("GLB 缺少 JSON chunk");
            root = JsonParser.parseString(jsonStr).getAsJsonObject();
        } else {
            root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        }

        var rawBuffers = new ArrayList<byte[]>();
        if (root.has("buffers") && root.get("buffers").isJsonArray()) {
            JsonArray bufs = root.getAsJsonArray("buffers");
            for (int i = 0; i < bufs.size(); i++) {
                JsonObject b = bufs.get(i).getAsJsonObject();
                String uri = getStr(b, "uri", "");
                if (uri.isEmpty() && i == 0 && glbBin != null) rawBuffers.add(glbBin);
                else if (uri.startsWith("data:")) {
                    int comma = uri.indexOf(',');
                    rawBuffers.add(comma >= 0 ? Base64.getDecoder().decode(uri.substring(comma + 1)) : new byte[0]);
                } else if (!uri.isEmpty() && dir != null && Files.isRegularFile(dir.resolve(uri))) {
                    rawBuffers.add(Files.readAllBytes(dir.resolve(uri)));
                } else rawBuffers.add(new byte[0]);
            }
        } else if (glbBin != null) rawBuffers.add(glbBin);

        JsonArray views = root.has("bufferViews") ? root.getAsJsonArray("bufferViews") : new JsonArray();
        JsonArray accessors = root.has("accessors") ? root.getAsJsonArray("accessors") : new JsonArray();
        JsonArray images = root.has("images") ? root.getAsJsonArray("images") : new JsonArray();
        JsonArray texDefs = root.has("textures") ? root.getAsJsonArray("textures") : new JsonArray();
        JsonArray matDefs = root.has("materials") ? root.getAsJsonArray("materials") : new JsonArray();

        var blobs = new LinkedHashMap<String, byte[]>();
        var imgHashes = new String[images.size()];
        int texCount = 0;
        for (int i = 0; i < images.size(); i++) {
            JsonObject img = images.get(i).getAsJsonObject();
            byte[] imgBytes = null;
            if (img.has("bufferView")) {
                int bvIdx = img.get("bufferView").getAsInt();
                if (bvIdx >= 0 && bvIdx < views.size()) {
                    JsonObject bv = views.get(bvIdx).getAsJsonObject();
                    int bi = getInt(bv, "buffer", 0);
                    int off = getInt(bv, "byteOffset", 0);
                    int len = getInt(bv, "byteLength", 0);
                    if (bi < rawBuffers.size() && off + len <= rawBuffers.get(bi).length) {
                        imgBytes = new byte[len];
                        System.arraycopy(rawBuffers.get(bi), off, imgBytes, 0, len);
                    }
                }
            } else {
                String uri = getStr(img, "uri", "");
                if (uri.startsWith("data:")) {
                    int comma = uri.indexOf(',');
                    if (comma >= 0) imgBytes = Base64.getDecoder().decode(uri.substring(comma + 1));
                } else if (!uri.isEmpty() && dir != null && Files.isRegularFile(dir.resolve(uri))) {
                    imgBytes = Files.readAllBytes(dir.resolve(uri));
                }
            }
            if (imgBytes != null && imgBytes.length > 0) {
                try {
                    var e = normalizeImageBytesToPng(imgBytes, "gltf_img_" + i);
                    imgHashes[i] = e.getKey();
                    if (blobs.putIfAbsent(e.getKey(), e.getValue()) == null) texCount++;
                } catch (Exception ignored) {}
            }
        }

        var nodesOut = new ArrayList<WorkbenchNode>();
        int meshCount = 0;
        JsonArray meshes = root.has("meshes") ? root.getAsJsonArray("meshes") : new JsonArray();
        for (int mi = 0; mi < meshes.size(); mi++) {
            JsonObject mObj = meshes.get(mi).getAsJsonObject();
            String mName = getStr(mObj, "name", baseName + "_" + mi);
            var materials = new ArrayList<MaterialGroup>();
            var matMap = new LinkedHashMap<Integer, Integer>();
            var tris = new ArrayList<Tri>();

            JsonArray prims = mObj.has("primitives") ? mObj.getAsJsonArray("primitives") : new JsonArray();
            for (int pi = 0; pi < prims.size(); pi++) {
                JsonObject prim = prims.get(pi).getAsJsonObject();
                if (!prim.has("attributes")) continue;
                JsonObject attrs = prim.getAsJsonObject("attributes");
                if (!attrs.has("POSITION")) continue;

                float[] pos = readGltfFloatVec(accessors, views, rawBuffers, attrs.get("POSITION").getAsInt(), 3);
                float[] nrm = attrs.has("NORMAL") ? readGltfFloatVec(accessors, views, rawBuffers, attrs.get("NORMAL").getAsInt(), 3) : null;
                float[] uv = attrs.has("TEXCOORD_0") ? readGltfFloatVec(accessors, views, rawBuffers, attrs.get("TEXCOORD_0").getAsInt(), 2) : null;
                int vCount = pos.length / 3;
                int[] idx = prim.has("indices")
                        ? readGltfIndices(accessors, views, rawBuffers, prim.get("indices").getAsInt())
                        : sequential(vCount);

                int rawMatIdx = prim.has("material") ? prim.get("material").getAsInt() : -1;
                int matIdx = matMap.computeIfAbsent(rawMatIdx, key -> {
                    String th = "";
                    int argb = 0xFFFFFFFF;
                    boolean trans = false;
                    if (key >= 0 && key < matDefs.size()) {
                        JsonObject md = matDefs.get(key).getAsJsonObject();
                        trans = "BLEND".equalsIgnoreCase(getStr(md, "alphaMode", "OPAQUE"));
                        if (md.has("pbrMetallicRoughness") && md.get("pbrMetallicRoughness").isJsonObject()) {
                            JsonObject pbr = md.getAsJsonObject("pbrMetallicRoughness");
                            if (pbr.has("baseColorFactor") && pbr.get("baseColorFactor").isJsonArray()) {
                                JsonArray f = pbr.getAsJsonArray("baseColorFactor");
                                if (f.size() >= 4) {
                                    argb = packArgb(f.get(3).getAsFloat(), f.get(0).getAsFloat(), f.get(1).getAsFloat(), f.get(2).getAsFloat());
                                    if (f.get(3).getAsFloat() < 0.98f) trans = true;
                                }
                            }
                            if (pbr.has("baseColorTexture") && pbr.get("baseColorTexture").isJsonObject()) {
                                int ti = getInt(pbr.getAsJsonObject("baseColorTexture"), "index", -1);
                                if (ti >= 0 && ti < texDefs.size()) {
                                    int si = getInt(texDefs.get(ti).getAsJsonObject(), "source", -1);
                                    if (si >= 0 && si < imgHashes.length && imgHashes[si] != null) th = imgHashes[si];
                                }
                            }
                        }
                    }
                    int outIdx = materials.size();
                    materials.add(new MaterialGroup(th, argb, trans));
                    return outIdx;
                });

                for (int k = 0; k + 2 < idx.length; k += 3) {
                    int i0 = idx[k], i1 = idx[k + 1], i2 = idx[k + 2];
                    if (i0 < 0 || i1 < 0 || i2 < 0 || i0 >= vCount || i1 >= vCount || i2 >= vCount) continue;
                    Vector3f a = new Vector3f(pos[i0 * 3], pos[i0 * 3 + 1], pos[i0 * 3 + 2]);
                    Vector3f b = new Vector3f(pos[i1 * 3], pos[i1 * 3 + 1], pos[i1 * 3 + 2]);
                    Vector3f c = new Vector3f(pos[i2 * 3], pos[i2 * 3 + 1], pos[i2 * 3 + 2]);
                    Vector3f fn = computeFaceNormal(a, b, c);
                    float anX = nrm != null ? nrm[i0 * 3] : fn.x, anY = nrm != null ? nrm[i0 * 3 + 1] : fn.y, anZ = nrm != null ? nrm[i0 * 3 + 2] : fn.z;
                    float bnX = nrm != null ? nrm[i1 * 3] : fn.x, bnY = nrm != null ? nrm[i1 * 3 + 1] : fn.y, bnZ = nrm != null ? nrm[i1 * 3 + 2] : fn.z;
                    float cnX = nrm != null ? nrm[i2 * 3] : fn.x, cnY = nrm != null ? nrm[i2 * 3 + 1] : fn.y, cnZ = nrm != null ? nrm[i2 * 3 + 2] : fn.z;
                    float au = uv != null ? uv[i0 * 2] : 0f, av = uv != null ? uv[i0 * 2 + 1] : 0f;
                    float bu = uv != null ? uv[i1 * 2] : 0f, bv = uv != null ? uv[i1 * 2 + 1] : 0f;
                    float cu = uv != null ? uv[i2 * 2] : 0f, cv = uv != null ? uv[i2 * 2 + 1] : 0f;
                    tris.add(new Tri(matIdx,
                            a.x, a.y, a.z, anX, anY, anZ, au, av,
                            b.x, b.y, b.z, bnX, bnY, bnZ, bu, bv,
                            c.x, c.y, c.z, cnX, cnY, cnZ, cu, cv));
                }
            }
            if (!tris.isEmpty()) {
                var md = new WorkbenchMeshData(materials, tris);
                byte[] encoded = md.encodeGzip();
                String hash = WorkbenchMeshData.sha256Hex(encoded);
                blobs.putIfAbsent(hash, encoded);
                meshCount++;
                nodesOut.add(WorkbenchNode.createImportedModel(mName, hash, "", isGlb ? "glb" : "gltf"));
            }
        }
        if (nodesOut.isEmpty()) throw new IOException("glTF/GLB 中未找到网格: " + baseName);
        WorkbenchNode rootNode = (nodesOut.size() == 1)
                ? nodesOut.getFirst()
                : WorkbenchNode.createGroup(baseName).withChildren(nodesOut);
        return new ImportResult(rootNode, blobs, meshCount, texCount);
    }

    // ==================== Shared Geometry & JSON Helpers ====================

    private static void emitCubeFace(List<Tri> out, int matIdx, String face,
                                     float x0, float y0, float z0, float x1, float y1, float z1,
                                     float u0, float v0, float u1, float v1, int uvRot, Matrix4f xform) {
        Vector3f p0, p1, p2, p3;
        switch (face) {
            case "north" -> { p0 = new Vector3f(x1, y1, z0); p1 = new Vector3f(x0, y1, z0); p2 = new Vector3f(x0, y0, z0); p3 = new Vector3f(x1, y0, z0); }
            case "south" -> { p0 = new Vector3f(x0, y1, z1); p1 = new Vector3f(x1, y1, z1); p2 = new Vector3f(x1, y0, z1); p3 = new Vector3f(x0, y0, z1); }
            case "west"  -> { p0 = new Vector3f(x0, y1, z0); p1 = new Vector3f(x0, y1, z1); p2 = new Vector3f(x0, y0, z1); p3 = new Vector3f(x0, y0, z0); }
            case "east"  -> { p0 = new Vector3f(x1, y1, z1); p1 = new Vector3f(x1, y1, z0); p2 = new Vector3f(x1, y0, z0); p3 = new Vector3f(x1, y0, z1); }
            case "up"    -> { p0 = new Vector3f(x0, y1, z0); p1 = new Vector3f(x1, y1, z0); p2 = new Vector3f(x1, y1, z1); p3 = new Vector3f(x0, y1, z1); }
            case "down"  -> { p0 = new Vector3f(x0, y0, z1); p1 = new Vector3f(x1, y0, z1); p2 = new Vector3f(x1, y0, z0); p3 = new Vector3f(x0, y0, z0); }
            default -> { return; }
        }
        xform.transformPosition(p0);
        xform.transformPosition(p1);
        xform.transformPosition(p2);
        xform.transformPosition(p3);
        float[][] uvCorners = {{u0, v0}, {u1, v0}, {u1, v1}, {u0, v1}};
        int rotSteps = ((uvRot / 90) % 4 + 4) % 4;
        float[] c0 = uvCorners[(0 + rotSteps) % 4];
        float[] c1 = uvCorners[(1 + rotSteps) % 4];
        float[] c2 = uvCorners[(2 + rotSteps) % 4];
        float[] c3 = uvCorners[(3 + rotSteps) % 4];
        Vector3f nOut = computeFaceNormal(p0, p3, p2);
        out.add(new Tri(matIdx,
                p0.x, p0.y, p0.z, nOut.x, nOut.y, nOut.z, c0[0], c0[1],
                p3.x, p3.y, p3.z, nOut.x, nOut.y, nOut.z, c3[0], c3[1],
                p2.x, p2.y, p2.z, nOut.x, nOut.y, nOut.z, c2[0], c2[1]));
        out.add(new Tri(matIdx,
                p0.x, p0.y, p0.z, nOut.x, nOut.y, nOut.z, c0[0], c0[1],
                p2.x, p2.y, p2.z, nOut.x, nOut.y, nOut.z, c2[0], c2[1],
                p1.x, p1.y, p1.z, nOut.x, nOut.y, nOut.z, c1[0], c1[1]));
    }

    private static Vector3f computeFaceNormal(Vector3f a, Vector3f b, Vector3f c) {
        Vector3f e1 = new Vector3f(b).sub(a);
        Vector3f e2 = new Vector3f(c).sub(a);
        Vector3f n = e1.cross(e2);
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

    private static float[] readGltfFloatVec(JsonArray accessors, JsonArray views, List<byte[]> bufs, int accIdx, int comps) {
        JsonObject acc = accessors.get(accIdx).getAsJsonObject();
        int count = getInt(acc, "count", 0);
        int bvIdx = getInt(acc, "bufferView", -1);
        if (bvIdx < 0 || count <= 0) return new float[0];
        JsonObject bv = views.get(bvIdx).getAsJsonObject();
        byte[] raw = bufs.get(getInt(bv, "buffer", 0));
        int offset = getInt(bv, "byteOffset", 0) + getInt(acc, "byteOffset", 0);
        int stride = getInt(bv, "byteStride", comps * 4);
        ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        float[] out = new float[count * comps];
        for (int i = 0; i < count; i++) {
            int p = offset + i * stride;
            if (p + comps * 4 > raw.length) break;
            for (int c = 0; c < comps; c++) out[i * comps + c] = bb.getFloat(p + c * 4);
        }
        return out;
    }

    private static int[] readGltfIndices(JsonArray accessors, JsonArray views, List<byte[]> bufs, int accIdx) {
        JsonObject acc = accessors.get(accIdx).getAsJsonObject();
        int count = getInt(acc, "count", 0);
        int compType = getInt(acc, "componentType", 5123);
        int bvIdx = getInt(acc, "bufferView", -1);
        if (bvIdx < 0 || count <= 0) return new int[0];
        JsonObject bv = views.get(bvIdx).getAsJsonObject();
        byte[] raw = bufs.get(getInt(bv, "buffer", 0));
        int offset = getInt(bv, "byteOffset", 0) + getInt(acc, "byteOffset", 0);
        ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            if (compType == 5121) out[i] = raw[offset + i] & 0xFF;
            else if (compType == 5123) out[i] = bb.getShort(offset + i * 2) & 0xFFFF;
            else out[i] = bb.getInt(offset + i * 4);
        }
        return out;
    }

    private static int[] sequential(int n) {
        int[] a = new int[n];
        for (int i = 0; i < n; i++) a[i] = i;
        return a;
    }

    private static int resolveObjIndex(String token, int size) {
        int v = Integer.parseInt(token);
        return v < 0 ? size + v : v - 1;
    }

    private static float parseF(String s) {
        try { return Float.parseFloat(s); } catch (Exception e) { return 0f; }
    }

    private static int packArgb(float a, float r, float g, float b) {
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

    private static String getStr(JsonObject obj, String key, String def) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return def;
        try { return obj.get(key).getAsString(); } catch (Exception e) { return def; }
    }

    private static int getInt(JsonObject obj, String key, int def) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return def;
        try { return obj.get(key).getAsInt(); } catch (Exception e) { return def; }
    }

    private static float getFloat(JsonObject obj, String key, float def) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return def;
        try { return obj.get(key).getAsFloat(); } catch (Exception e) { return def; }
    }

    private static float[] readVec3(JsonObject obj, String key, float dx, float dy, float dz) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonArray()) return new float[]{dx, dy, dz};
        JsonArray a = obj.getAsJsonArray(key);
        if (a.size() < 3) return new float[]{dx, dy, dz};
        return new float[]{a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat()};
    }
}
