package willow.train.hexie.custom.workbench;

import java.awt.image.BufferedImage;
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
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.imageio.ImageIO;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.util.MiniJson;
import willow.train.hexie.base.util.MiniJson.Arr;
import willow.train.hexie.base.util.MiniJson.Bool;
import willow.train.hexie.base.util.MiniJson.Num;
import willow.train.hexie.base.util.MiniJson.Obj;
import willow.train.hexie.base.util.MiniJson.Value;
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
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(raw));
        if (img == null) throw new IOException("无法解码贴图: " + hintName);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "PNG", baos);
        byte[] png = baos.toByteArray();
        return Map.entry(WorkbenchMeshData.sha256Hex(png), png);
    }

    // ==================== Lightweight Float3 Helper ====================

    private static final class Vec3f {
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

    // ==================== 1. Blockbench (.bbmodel) — Aligned with JannisX11/blockbench ====================

    private record BbTex(String hash, String name, int width, int height,
                         int explicitUvW, int explicitUvH, boolean translucent) {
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

    private record ParsedElement(Node node, float[] originPx) {}

    private static ImportResult importBbmodel(Path file, Path dir, String baseName) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        Obj root = MiniJson.parseObject(text);

        String modelFormat = "";
        Obj meta = root.getObj("meta");
        if (meta != null) {
            modelFormat = meta.getString("model_format", "").toLowerCase(Locale.ROOT);
        }
        boolean perTextureUv = modelFormat.equals("free") || modelFormat.equals("generic")
                || modelFormat.equals("gltf") || modelFormat.equals("obj");

        int resW = 16, resH = 16;
        Obj res = root.getObj("resolution");
        if (res != null) {
            resW = Math.max(1, res.getInt("width", 16));
            resH = Math.max(1, res.getInt("height", 16));
        }

        Map<String, byte[]> blobs = new LinkedHashMap<>();
        List<BbTex> textures = new ArrayList<>();
        Map<String, Integer> texById = new HashMap<>();

        Arr tArr = root.getArr("textures");
        if (tArr != null) {
            for (int i = 0; i < tArr.size(); i++) {
                Value tv = tArr.get(i);
                if (!tv.isObj()) continue;
                Obj tObj = tv.asObj();
                String tName = tObj.getString("name", "tex_" + i);
                String tUuid = tObj.getString("uuid", "");
                String tId = tObj.getString("id", String.valueOf(i));
                int tw = tObj.getInt("width", 0);
                int th = tObj.getInt("height", 0);
                int explicitUvW = tObj.has("uv_width") ? tObj.getInt("uv_width", 0) : 0;
                int explicitUvH = tObj.has("uv_height") ? tObj.getInt("uv_height", 0) : 0;

                String hash = "";
                String renderMode = tObj.getString("render_mode", "default").toLowerCase(Locale.ROOT);
                boolean trans = "layered".equals(renderMode) || "translucent".equals(renderMode)
                        || (!"opaque".equals(renderMode) && isGlassName(tName));

                byte[] imgBytes = null;
                String relPath = tObj.getString("relative_path", "");
                if (dir != null && !relPath.isEmpty()) {
                    try {
                        Path rp = dir.resolve(relPath).normalize();
                        if (Files.isRegularFile(rp)) imgBytes = Files.readAllBytes(rp);
                    } catch (Exception ex) {
                        LOG.log(Level.FINE, "Failed reading relative texture path: " + relPath, ex);
                    }
                }
                if (imgBytes == null) {
                    String absPath = tObj.getString("path", "");
                    if (!absPath.isEmpty()) {
                        try {
                            Path ap = Path.of(absPath);
                            if (Files.isRegularFile(ap)) {
                                imgBytes = Files.readAllBytes(ap);
                            } else if (dir != null && ap.getFileName() != null) {
                                Path sib = dir.resolve(ap.getFileName());
                                if (Files.isRegularFile(sib)) imgBytes = Files.readAllBytes(sib);
                            }
                        } catch (Exception ex) {
                            LOG.log(Level.FINE, "Failed reading texture path: " + absPath, ex);
                        }
                    }
                }
                if (imgBytes == null) {
                    String source = tObj.getString("source", "");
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
                        Map.Entry<String, byte[]> entry = normalizeImageBytesToPng(imgBytes, tName);
                        hash = entry.getKey();
                        blobs.putIfAbsent(hash, entry.getValue());
                        BufferedImage bi = ImageIO.read(new ByteArrayInputStream(entry.getValue()));
                        if (bi != null) {
                            if (tw <= 0) tw = bi.getWidth();
                            if (th <= 0) th = bi.getHeight();
                        }
                    } catch (Exception ex) {
                        LOG.log(Level.FINE, "Failed normalizing BBModel texture: " + tName, ex);
                    }
                }

                int idx = textures.size();
                textures.add(new BbTex(hash, tName, tw, th, explicitUvW, explicitUvH, trans));
                texById.put(String.valueOf(idx), idx);
                if (!tId.isEmpty()) texById.put(tId, idx);
                if (!tUuid.isEmpty()) texById.put(tUuid, idx);
            }
        }

        // Parse Blockbench 5.x separate top-level "groups" array
        Map<String, BbGroupDef> groupsByUuid = new HashMap<>();
        Arr gArr = root.getArr("groups");
        if (gArr != null) {
            for (Value ge : gArr.items()) {
                if (!ge.isObj()) continue;
                Obj g = ge.asObj();
                String uuid = g.getString("uuid", "");
                if (uuid.isEmpty()) continue;
                groupsByUuid.put(uuid, new BbGroupDef(
                        uuid,
                        g.getString("name", "组"),
                        readVec3(g, "origin", 0f, 0f, 0f),
                        readVec3(g, "rotation", 0f, 0f, 0f),
                        g.getBoolean("visibility", true)));
            }
        }

        // Parse all elements (both freeform "mesh" and classic "cube")
        Map<String, ParsedElement> elementMap = new LinkedHashMap<>();
        int meshCount = 0;
        Arr elems = root.getArr("elements");
        if (elems != null) {
            for (int i = 0; i < elems.size(); i++) {
                Value ev = elems.get(i);
                if (!ev.isObj()) continue;
                Obj el = ev.asObj();
                String uuid = el.getString("uuid", "el_" + i);
                String name = el.getString("name", "part_" + i);
                String type = el.getString("type", "cube");
                boolean vis = el.getBoolean("visibility", true);

                float[] originPx = readVec3(el, "origin", 0f, 0f, 0f);
                float[] rotDeg = readVec3(el, "rotation", 0f, 0f, 0f);
                float[] scaleVec = readVec3(el, "scale", 1f, 1f, 1f);

                WorkbenchMeshData meshData;
                if ("mesh".equalsIgnoreCase(type)) {
                    meshData = parseBbMeshElementLocal(el, textures, texById, perTextureUv, resW, resH, name);
                } else if ("cube".equalsIgnoreCase(type)) {
                    meshData = parseBbCubeElementLocal(el, textures, texById, perTextureUv, resW, resH, originPx, name);
                } else {
                    continue;
                }
                if (meshData.isEmpty()) continue;

                byte[] encoded = meshData.encodeGzip();
                String meshHash = WorkbenchMeshData.sha256Hex(encoded);
                blobs.putIfAbsent(meshHash, encoded);
                meshCount++;

                Node node = Node.createImportedModel(name, meshHash, "", "bbmodel")
                        .withVisible(vis)
                        .withPos(originPx[0] / 16f, originPx[1] / 16f, originPx[2] / 16f)
                        .withRot(rotDeg[0], rotDeg[1], rotDeg[2])
                        .withScale(scaleVec[0], scaleVec[1], scaleVec[2]);
                elementMap.put(uuid, new ParsedElement(node, originPx));
            }
        }

        if (elementMap.isEmpty()) {
            throw new IOException("未在 .bbmodel 中找到可导入的网格或立方体元素: " + baseName);
        }

        Set<String> usedUuids = new HashSet<>();
        List<Node> rootChildren = new ArrayList<>();
        float[] zeroOrigin = {0f, 0f, 0f};
        Arr outliner = root.getArr("outliner");
        if (outliner != null) {
            buildBbOutliner(outliner, groupsByUuid, elementMap, usedUuids, zeroOrigin, rootChildren);
        }
        for (Map.Entry<String, ParsedElement> e : elementMap.entrySet()) {
            if (!usedUuids.contains(e.getKey())) {
                rootChildren.add(e.getValue().node());
            }
        }

        Node importedRoot = (rootChildren.size() == 1)
                ? rootChildren.get(0)
                : Node.createGroup(baseName).withChildren(rootChildren);

        return new ImportResult(importedRoot, blobs, meshCount, textures.size());
    }

    private static void buildBbOutliner(Arr arr,
                                        Map<String, BbGroupDef> groupsByUuid,
                                        Map<String, ParsedElement> elementMap,
                                        Set<String> used,
                                        float[] parentOriginPx,
                                        List<Node> out) {
        for (Value je : arr.items()) {
            if (je.isPrimitive()) {
                String uuid = je.asString();
                ParsedElement pe = elementMap.get(uuid);
                if (pe != null && used.add(uuid)) {
                    Node n = pe.node();
                    if (parentOriginPx[0] != 0f || parentOriginPx[1] != 0f || parentOriginPx[2] != 0f) {
                        n = n.withPos(
                                (pe.originPx()[0] - parentOriginPx[0]) / 16f,
                                (pe.originPx()[1] - parentOriginPx[1]) / 16f,
                                (pe.originPx()[2] - parentOriginPx[2]) / 16f);
                    }
                    out.add(n);
                }
            } else if (je.isObj()) {
                Obj g = je.asObj();
                String uuid = g.getString("uuid", "");
                BbGroupDef def = groupsByUuid.get(uuid);
                String gName = def != null ? def.name() : g.getString("name", "组");
                float[] gOrigin = def != null ? def.originPx() : readVec3(g, "origin", 0f, 0f, 0f);
                float[] gRot = def != null ? def.rotationDeg() : readVec3(g, "rotation", 0f, 0f, 0f);
                boolean gVis = def != null ? def.visible() : g.getBoolean("visibility", true);

                List<Node> kids = new ArrayList<>();
                Arr ch = g.getArr("children");
                if (ch != null) {
                    buildBbOutliner(ch, groupsByUuid, elementMap, used, gOrigin, kids);
                }
                if (!kids.isEmpty()) {
                    out.add(Node.createGroup(gName)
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

    private static WorkbenchMeshData parseBbMeshElementLocal(Obj el,
                                                             List<BbTex> textures,
                                                             Map<String, Integer> texById,
                                                             boolean perTextureUv,
                                                             int resW, int resH,
                                                             String elemName) {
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

            int texIdx = resolveBbTextureIndex(face.get("texture"), textures, texById);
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

        Map<String, Integer> matMap = new LinkedHashMap<>();
        List<MaterialGroup> materials = new ArrayList<>();
        List<Tri> tris = new ArrayList<>(preparedFaces.size() * 2);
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
        return tris.isEmpty() ? WorkbenchMeshData.EMPTY : new WorkbenchMeshData(materials, tris);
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

    private static WorkbenchMeshData parseBbCubeElementLocal(Obj el,
                                                             List<BbTex> textures,
                                                             Map<String, Integer> texById,
                                                             boolean perTextureUv,
                                                             int resW, int resH,
                                                             float[] originPx,
                                                             String elemName) {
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

        Map<String, Integer> matMap = new LinkedHashMap<>();
        List<MaterialGroup> materials = new ArrayList<>();
        List<Tri> tris = new ArrayList<>(12);
        boolean elemGlass = isGlassName(elemName);
        Obj facesObj = el.getObj("faces");

        String[] faceNames = {"north", "south", "east", "west", "up", "down"};
        for (String fn : faceNames) {
            Obj fObj = facesObj != null ? facesObj.getObj(fn) : null;
            if (facesObj != null && fObj == null) continue;
            if (fObj != null && fObj.has("texture") && fObj.get("texture").isNull()) continue;

            int texIdx = fObj != null ? resolveBbTextureIndex(fObj.get("texture"), textures, texById) : -1;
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
            int uvRot = fObj != null ? fObj.getInt("rotation", 0) : 0;
            emitCubeFace(tris, matIdx, fn, x0, y0, z0, x1, y1, z1, u0, v0, u1, v1, uvRot, Mat4.IDENTITY);
        }
        return tris.isEmpty() ? WorkbenchMeshData.EMPTY : new WorkbenchMeshData(materials, tris);
    }

    private static int resolveBbTextureIndex(Value texEl, List<BbTex> textures, Map<String, Integer> texById) {
        if (texEl == null || texEl.isNull()) return -1;
        if (texEl instanceof Bool b && !b.value()) return -1;
        if (texEl instanceof Num n) return n.asInt();
        if (texEl.isPrimitive()) {
            String s = texEl.asString();
            if (s.startsWith("#")) s = s.substring(1);
            Integer idx = texById.get(s);
            if (idx != null) return idx;
            try { return Integer.parseInt(s); } catch (NumberFormatException ex) {
                LOG.log(Level.FINE, "Non-integer BBModel texture ref: " + s, ex);
            }
        }
        return textures.isEmpty() ? -1 : 0;
    }

    // ==================== 2. Wavefront OBJ + MTL ====================

    private record ObjMat(String texHash, int argb, boolean translucent) {}

    private static ImportResult importObj(Path objFile, Path dir, String baseName) throws IOException {
        String objText = Files.readString(objFile, StandardCharsets.UTF_8);
        Map<String, byte[]> blobs = new LinkedHashMap<>();
        Map<String, ObjMat> objMats = new LinkedHashMap<>();
        int textureCount = 0;

        for (String raw : objText.split("\\R")) {
            String line = raw.trim();
            if (line.startsWith("mtllib ")) {
                String mtlName = line.substring(7).trim();
                try {
                    Path mtlPath = dir != null ? dir.resolve(mtlName).normalize() : Path.of(mtlName);
                    if (Files.isRegularFile(mtlPath)) {
                        textureCount += loadMtlFile(mtlPath, blobs, objMats);
                    }
                } catch (Exception ex) {
                    LOG.log(Level.FINE, "Failed reading OBJ mtllib path: " + mtlName, ex);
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
                Map.Entry<String, byte[]> e = loadImageAsPngBlob(samePng);
                fallbackTexHash = e.getKey();
                blobs.putIfAbsent(fallbackTexHash, e.getValue());
                textureCount++;
            }
        }

        List<Vec3f> positions = new ArrayList<>();
        List<float[]> uvs = new ArrayList<>();
        List<Vec3f> normals = new ArrayList<>();

        record ObjPartBuilder(String name, LinkedHashMap<String, Integer> matIndices,
                              List<MaterialGroup> materials, List<Tri> tris) {}
        Map<String, ObjPartBuilder> parts = new LinkedHashMap<>();
        String curPartName = baseName;
        String curMatName = "default";

        for (String raw : objText.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] tok = line.split("\\s+");
            switch (tok[0]) {
                case "v" -> {
                    if (tok.length >= 4) positions.add(new Vec3f(parseF(tok[1]), parseF(tok[2]), parseF(tok[3])));
                }
                case "vt" -> {
                    if (tok.length >= 3) uvs.add(new float[]{parseF(tok[1]), 1.0f - parseF(tok[2])});
                }
                case "vn" -> {
                    if (tok.length >= 4) {
                        Vec3f n = new Vec3f(parseF(tok[1]), parseF(tok[2]), parseF(tok[3]));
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
                    Vec3f[] ps = new Vec3f[nCorners];
                    Vec3f[] ns = new Vec3f[nCorners];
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
                        Vec3f fn = computeFaceNormal(ps[0], ps[i], ps[i + 1]);
                        Vec3f n0 = ns[0] != null ? ns[0] : fn;
                        Vec3f n1 = ns[i] != null ? ns[i] : fn;
                        Vec3f n2 = ns[i + 1] != null ? ns[i + 1] : fn;
                        pb.tris().add(new Tri(matIdx,
                                ps[0].x, ps[0].y, ps[0].z, n0.x, n0.y, n0.z, us[0], vs[0],
                                ps[i].x, ps[i].y, ps[i].z, n1.x, n1.y, n1.z, us[i], vs[i],
                                ps[i + 1].x, ps[i + 1].y, ps[i + 1].z, n2.x, n2.y, n2.z, us[i + 1], vs[i + 1]));
                    }
                }
                default -> {}
            }
        }

        List<Node> nodes = new ArrayList<>();
        int meshCount = 0;
        for (ObjPartBuilder pb : parts.values()) {
            if (pb.tris().isEmpty()) continue;
            WorkbenchMeshData md = new WorkbenchMeshData(pb.materials(), pb.tris());
            byte[] encoded = md.encodeGzip();
            String hash = WorkbenchMeshData.sha256Hex(encoded);
            blobs.putIfAbsent(hash, encoded);
            meshCount++;
            nodes.add(Node.createImportedModel(pb.name(), hash, "", "obj"));
        }
        if (nodes.isEmpty()) throw new IOException("未在 .obj 中解析出有效三角形面: " + baseName);
        Node rootNode = (nodes.size() == 1)
                ? nodes.get(0)
                : Node.createGroup(baseName).withChildren(nodes);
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
                            Map.Entry<String, byte[]> e = loadImageAsPngBlob(texPath);
                            texHash = e.getKey();
                            if (blobs.putIfAbsent(texHash, e.getValue()) == null) loadedTex++;
                        } catch (Exception ex) {
                            LOG.log(Level.FINE, "Failed loading OBJ MTL texture: " + texPath, ex);
                        }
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
        String trimmed = ref.trim().replace("\"", "");
        try {
            Path abs = Path.of(trimmed);
            if (abs.isAbsolute() && Files.isRegularFile(abs)) return abs;
        } catch (Exception ignored) {}
        if (dir == null) return null;
        String clean = trimmed.replace('\\', '/');
        if (clean.contains(":")) clean = clean.substring(clean.indexOf(':') + 1);
        try {
            Path rel = dir.resolve(clean).normalize();
            if (Files.isRegularFile(rel)) return rel;
            Path relPng = dir.resolve(clean.endsWith(".png") ? clean : (clean + ".png")).normalize();
            if (Files.isRegularFile(relPng)) return relPng;
        } catch (Exception ignored) {}
        String fileOnly = clean.contains("/") ? clean.substring(clean.lastIndexOf('/') + 1) : clean;
        try {
            Path byName = dir.resolve(fileOnly).normalize();
            if (Files.isRegularFile(byName)) return byName;
            Path byNamePng = dir.resolve(fileOnly.endsWith(".png") ? fileOnly : (fileOnly + ".png")).normalize();
            if (Files.isRegularFile(byNamePng)) return byNamePng;
        } catch (Exception ignored) {}
        return null;
    }

    // ==================== 3. Minecraft Block JSON ====================

    private static ImportResult importMinecraftJson(Path file, Path dir, String baseName) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        Obj root = MiniJson.parseObject(text);
        Arr elements = root.getArr("elements");
        if (elements == null) {
            throw new IOException("Minecraft JSON 模型缺少 elements 字段: " + baseName);
        }

        Map<String, byte[]> blobs = new LinkedHashMap<>();
        Map<String, String> texMap = new HashMap<>();
        int texCount = 0;
        Obj texturesObj = root.getObj("textures");
        if (texturesObj != null) {
            for (Map.Entry<String, Value> e : texturesObj.entries().entrySet()) {
                if (!e.getValue().isPrimitive()) continue;
                Path p = resolveTexturePath(dir, e.getValue().asString());
                if (p != null) {
                    try {
                        Map.Entry<String, byte[]> img = loadImageAsPngBlob(p);
                        blobs.putIfAbsent(img.getKey(), img.getValue());
                        texMap.put(e.getKey(), img.getKey());
                        texCount++;
                    } catch (Exception ex) {
                        LOG.log(Level.FINE, "Failed loading MC JSON texture: " + p, ex);
                    }
                }
            }
        }

        Map<String, Integer> matMap = new LinkedHashMap<>();
        List<MaterialGroup> materials = new ArrayList<>();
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
                final String texHash = texMap.getOrDefault(tRef, "");
                int matIdx = matMap.computeIfAbsent(texHash, k -> {
                    int idx = materials.size();
                    materials.add(new MaterialGroup(texHash, 0xFFFFFFFF, false));
                    return idx;
                });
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

        WorkbenchMeshData md = new WorkbenchMeshData(materials, tris);
        byte[] encoded = md.encodeGzip();
        String hash = WorkbenchMeshData.sha256Hex(encoded);
        blobs.put(hash, encoded);
        return new ImportResult(Node.createImportedModel(baseName, hash, "", "json"), blobs, 1, texCount);
    }

    // ==================== 4. glTF 2.0 (.glb / .gltf) ====================

    private static ImportResult importGltfOrGlb(Path file, Path dir, String baseName, boolean isGlb) throws IOException {
        Obj root;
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
            root = MiniJson.parseObject(jsonStr);
        } else {
            root = MiniJson.parseObject(Files.readString(file, StandardCharsets.UTF_8));
        }

        List<byte[]> rawBuffers = new ArrayList<>();
        Arr bufs = root.getArr("buffers");
        if (bufs != null) {
            for (int i = 0; i < bufs.size(); i++) {
                Obj b = bufs.getObj(i);
                String uri = b.getString("uri", "");
                if (uri.isEmpty() && i == 0 && glbBin != null) rawBuffers.add(glbBin);
                else if (uri.startsWith("data:")) {
                    int comma = uri.indexOf(',');
                    rawBuffers.add(comma >= 0 ? Base64.getDecoder().decode(uri.substring(comma + 1)) : new byte[0]);
                } else if (!uri.isEmpty() && dir != null) {
                    byte[] loaded = null;
                    try {
                        Path bufPath = dir.resolve(uri).normalize();
                        if (Files.isRegularFile(bufPath)) loaded = Files.readAllBytes(bufPath);
                    } catch (Exception ex) {
                        LOG.log(Level.FINE, "Failed reading glTF external buffer uri: " + uri, ex);
                    }
                    rawBuffers.add(loaded != null ? loaded : new byte[0]);
                } else rawBuffers.add(new byte[0]);
            }
        } else if (glbBin != null) {
            rawBuffers.add(glbBin);
        }

        Arr views = orEmpty(root.getArr("bufferViews"));
        Arr accessors = orEmpty(root.getArr("accessors"));
        Arr images = orEmpty(root.getArr("images"));
        Arr texDefs = orEmpty(root.getArr("textures"));
        Arr matDefs = orEmpty(root.getArr("materials"));

        Map<String, byte[]> blobs = new LinkedHashMap<>();
        String[] imgHashes = new String[images.size()];
        int texCount = 0;
        for (int i = 0; i < images.size(); i++) {
            Obj img = images.getObj(i);
            byte[] imgBytes = null;
            if (img.has("bufferView")) {
                int bvIdx = img.getInt("bufferView", -1);
                if (bvIdx >= 0 && bvIdx < views.size()) {
                    Obj bv = views.getObj(bvIdx);
                    int bi = bv.getInt("buffer", 0);
                    int off = bv.getInt("byteOffset", 0);
                    int len = bv.getInt("byteLength", 0);
                    if (bi < rawBuffers.size() && off + len <= rawBuffers.get(bi).length) {
                        imgBytes = new byte[len];
                        System.arraycopy(rawBuffers.get(bi), off, imgBytes, 0, len);
                    }
                }
            } else {
                String uri = img.getString("uri", "");
                if (uri.startsWith("data:")) {
                    int comma = uri.indexOf(',');
                    if (comma >= 0) imgBytes = Base64.getDecoder().decode(uri.substring(comma + 1));
                } else if (!uri.isEmpty() && dir != null) {
                    try {
                        Path imgPath = dir.resolve(uri).normalize();
                        if (Files.isRegularFile(imgPath)) imgBytes = Files.readAllBytes(imgPath);
                    } catch (Exception ex) {
                        LOG.log(Level.FINE, "Failed reading glTF external image uri: " + uri, ex);
                    }
                }
            }
            if (imgBytes != null && imgBytes.length > 0) {
                try {
                    Map.Entry<String, byte[]> e = normalizeImageBytesToPng(imgBytes, "gltf_img_" + i);
                    imgHashes[i] = e.getKey();
                    if (blobs.putIfAbsent(e.getKey(), e.getValue()) == null) texCount++;
                } catch (Exception ex) {
                    LOG.log(Level.FINE, "Failed normalizing glTF image #" + i, ex);
                }
            }
        }

        // Resolve glTF 2.0 scenes/nodes hierarchy so node matrix / TRS transforms are baked into meshes
        Arr meshes = orEmpty(root.getArr("meshes"));
        Arr gltfNodes = orEmpty(root.getArr("nodes"));
        List<GltfMeshInstance> instances = new ArrayList<>();
        if (gltfNodes.size() > 0) {
            List<Integer> rootIndices = new ArrayList<>();
            Arr scenes = root.getArr("scenes");
            if (scenes != null && scenes.size() > 0) {
                int sceneIdx = Math.max(0, Math.min(scenes.size() - 1, root.getInt("scene", 0)));
                Obj sceneObj = scenes.getObj(sceneIdx);
                Arr sNodes = sceneObj != null ? sceneObj.getArr("nodes") : null;
                if (sNodes != null) {
                    for (int i = 0; i < sNodes.size(); i++) rootIndices.add(sNodes.get(i).asInt());
                }
            }
            if (rootIndices.isEmpty()) {
                Set<Integer> referencedAsChild = new HashSet<>();
                for (int i = 0; i < gltfNodes.size(); i++) {
                    Arr ch = gltfNodes.getObj(i).getArr("children");
                    if (ch != null) {
                        for (int j = 0; j < ch.size(); j++) referencedAsChild.add(ch.get(j).asInt());
                    }
                }
                for (int i = 0; i < gltfNodes.size(); i++) {
                    if (!referencedAsChild.contains(i)) rootIndices.add(i);
                }
            }
            Set<Integer> visited = new HashSet<>();
            for (int rIdx : rootIndices) {
                collectGltfNodeInstances(gltfNodes, rIdx, Mat4.IDENTITY, visited, instances, baseName);
            }
        }
        if (instances.isEmpty()) {
            for (int mi = 0; mi < meshes.size(); mi++) {
                instances.add(new GltfMeshInstance(mi, meshes.getObj(mi).getString("name", baseName + "_" + mi), Mat4.IDENTITY));
            }
        }

        List<Node> nodesOut = new ArrayList<>();
        int meshCount = 0;
        for (GltfMeshInstance inst : instances) {
            int mi = inst.meshIndex();
            if (mi < 0 || mi >= meshes.size()) continue;
            Obj mObj = meshes.getObj(mi);
            String mName = inst.label().isBlank() ? mObj.getString("name", baseName + "_" + mi) : inst.label();
            Mat4 xform = inst.worldTransform();
            boolean flipWinding = determinantUpper3x3(xform) < 0.0;
            List<MaterialGroup> materials = new ArrayList<>();
            Map<Integer, Integer> matMap = new LinkedHashMap<>();
            List<Tri> tris = new ArrayList<>();

            Arr prims = orEmpty(mObj.getArr("primitives"));
            for (int pi = 0; pi < prims.size(); pi++) {
                Obj prim = prims.getObj(pi);
                Obj attrs = prim.getObj("attributes");
                if (attrs == null || !attrs.has("POSITION")) continue;

                float[] pos = readGltfFloatVec(accessors, views, rawBuffers, attrs.getInt("POSITION", -1), 3);
                float[] nrm = attrs.has("NORMAL") ? readGltfFloatVec(accessors, views, rawBuffers, attrs.getInt("NORMAL", -1), 3) : null;
                float[] uv = attrs.has("TEXCOORD_0") ? readGltfFloatVec(accessors, views, rawBuffers, attrs.getInt("TEXCOORD_0", -1), 2) : null;
                int vCount = pos.length / 3;
                int[] idx = prim.has("indices")
                        ? readGltfIndices(accessors, views, rawBuffers, prim.getInt("indices", -1))
                        : sequential(vCount);

                int rawMatIdx = prim.has("material") ? prim.getInt("material", -1) : -1;
                int matIdx = matMap.computeIfAbsent(rawMatIdx, key -> {
                    String th = "";
                    int argb = 0xFFFFFFFF;
                    boolean trans = false;
                    if (key >= 0 && key < matDefs.size()) {
                        Obj md = matDefs.getObj(key);
                        trans = "BLEND".equalsIgnoreCase(md.getString("alphaMode", "OPAQUE"));
                        Obj pbr = md.getObj("pbrMetallicRoughness");
                        if (pbr != null) {
                            Arr f = pbr.getArr("baseColorFactor");
                            if (f != null && f.size() >= 4) {
                                argb = packArgb(f.get(3).asFloat(), f.get(0).asFloat(), f.get(1).asFloat(), f.get(2).asFloat());
                                if (f.get(3).asFloat() < 0.98f) trans = true;
                            }
                            Obj bct = pbr.getObj("baseColorTexture");
                            if (bct != null) {
                                int ti = bct.getInt("index", -1);
                                if (ti >= 0 && ti < texDefs.size()) {
                                    int si = texDefs.getObj(ti).getInt("source", -1);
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
                    int i0 = idx[k], i1 = flipWinding ? idx[k + 2] : idx[k + 1], i2 = flipWinding ? idx[k + 1] : idx[k + 2];
                    if (i0 < 0 || i1 < 0 || i2 < 0 || i0 >= vCount || i1 >= vCount || i2 >= vCount) continue;
                    Vec3f a = new Vec3f(pos[i0 * 3], pos[i0 * 3 + 1], pos[i0 * 3 + 2]);
                    Vec3f b = new Vec3f(pos[i1 * 3], pos[i1 * 3 + 1], pos[i1 * 3 + 2]);
                    Vec3f c = new Vec3f(pos[i2 * 3], pos[i2 * 3 + 1], pos[i2 * 3 + 2]);
                    if (xform != Mat4.IDENTITY) {
                        a.transformPosition(xform);
                        b.transformPosition(xform);
                        c.transformPosition(xform);
                    }
                    Vec3f fn = computeFaceNormal(a, b, c);
                    Vec3f na = nrm != null ? transformNormal(nrm[i0 * 3], nrm[i0 * 3 + 1], nrm[i0 * 3 + 2], xform) : fn;
                    Vec3f nb = nrm != null ? transformNormal(nrm[i1 * 3], nrm[i1 * 3 + 1], nrm[i1 * 3 + 2], xform) : fn;
                    Vec3f nc = nrm != null ? transformNormal(nrm[i2 * 3], nrm[i2 * 3 + 1], nrm[i2 * 3 + 2], xform) : fn;
                    float au = uv != null ? uv[i0 * 2] : 0f, av = uv != null ? uv[i0 * 2 + 1] : 0f;
                    float bu = uv != null ? uv[i1 * 2] : 0f, bv = uv != null ? uv[i1 * 2 + 1] : 0f;
                    float cu = uv != null ? uv[i2 * 2] : 0f, cv = uv != null ? uv[i2 * 2 + 1] : 0f;
                    tris.add(new Tri(matIdx,
                            a.x, a.y, a.z, na.x, na.y, na.z, au, av,
                            b.x, b.y, b.z, nb.x, nb.y, nb.z, bu, bv,
                            c.x, c.y, c.z, nc.x, nc.y, nc.z, cu, cv));
                }
            }
            if (!tris.isEmpty()) {
                WorkbenchMeshData md = new WorkbenchMeshData(materials, tris);
                byte[] encoded = md.encodeGzip();
                String hash = WorkbenchMeshData.sha256Hex(encoded);
                blobs.putIfAbsent(hash, encoded);
                meshCount++;
                nodesOut.add(Node.createImportedModel(mName, hash, "", isGlb ? "glb" : "gltf"));
            }
        }
        if (nodesOut.isEmpty()) throw new IOException("glTF/GLB 中未找到网格: " + baseName);
        Node rootNode = (nodesOut.size() == 1)
                ? nodesOut.get(0)
                : Node.createGroup(baseName).withChildren(nodesOut);
        return new ImportResult(rootNode, blobs, meshCount, texCount);
    }

    private record GltfMeshInstance(int meshIndex, String label, Mat4 worldTransform) {}

    private static void collectGltfNodeInstances(
            Arr gltfNodes, int nodeIndex, Mat4 parentTransform, Set<Integer> visited,
            List<GltfMeshInstance> outInstances, String baseName) {
        if (nodeIndex < 0 || nodeIndex >= gltfNodes.size() || outInstances.size() >= 4096 || !visited.add(nodeIndex)) return;
        Obj node = gltfNodes.getObj(nodeIndex);
        if (node == null) return;
        Mat4 local = gltfNodeLocalMatrix(node);
        Mat4 world = (parentTransform == Mat4.IDENTITY) ? local
                : (local == Mat4.IDENTITY ? parentTransform : parentTransform.mul(local));
        if (node.has("mesh")) {
            int mi = node.getInt("mesh", -1);
            if (mi >= 0) {
                String label = node.getString("name", "");
                outInstances.add(new GltfMeshInstance(mi, label, world));
            }
        }
        Arr children = node.getArr("children");
        if (children != null) {
            for (int i = 0; i < children.size(); i++) {
                collectGltfNodeInstances(gltfNodes, children.get(i).asInt(), world, visited, outInstances, baseName);
            }
        }
        visited.remove(nodeIndex);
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
        float[] t = readVec3(node, "translation", 0f, 0f, 0f);
        float[] s = readVec3(node, "scale", 1f, 1f, 1f);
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

    private static double determinantUpper3x3(Mat4 m) {
        if (m == Mat4.IDENTITY) return 1.0;
        double a00 = m.get(0, 0), a01 = m.get(0, 1), a02 = m.get(0, 2);
        double a10 = m.get(1, 0), a11 = m.get(1, 1), a12 = m.get(1, 2);
        double a20 = m.get(2, 0), a21 = m.get(2, 1), a22 = m.get(2, 2);
        return a00 * (a11 * a22 - a12 * a21)
                - a01 * (a10 * a22 - a12 * a20)
                + a02 * (a10 * a21 - a11 * a20);
    }

    /**
     * Transforms a normal vector by the inverse-transpose of {@code m}'s upper 3x3 (cofactor matrix scaled by
     * {@code sign(det)} so negative-scale mirrored glTF nodes keep outward-pointing normals!).
     */
    private static Vec3f transformNormal(float nx, float ny, float nz, Mat4 m) {
        if (m == Mat4.IDENTITY) return new Vec3f(nx, ny, nz).normalize();
        double a00 = m.get(0, 0), a01 = m.get(0, 1), a02 = m.get(0, 2);
        double a10 = m.get(1, 0), a11 = m.get(1, 1), a12 = m.get(1, 2);
        double a20 = m.get(2, 0), a21 = m.get(2, 1), a22 = m.get(2, 2);
        double c00 = a11 * a22 - a12 * a21;
        double c01 = a12 * a20 - a10 * a22;
        double c02 = a10 * a21 - a11 * a20;
        double c10 = a02 * a21 - a01 * a22;
        double c11 = a00 * a22 - a02 * a20;
        double c12 = a01 * a20 - a00 * a21;
        double c20 = a01 * a12 - a02 * a11;
        double c21 = a02 * a10 - a00 * a12;
        double c22 = a00 * a11 - a01 * a10;
        double det = a00 * c00 + a01 * c01 + a02 * c02;
        double sign = det < 0.0 ? -1.0 : 1.0;
        double tx = sign * (c00 * nx + c01 * ny + c02 * nz);
        double ty = sign * (c10 * nx + c11 * ny + c12 * nz);
        double tz = sign * (c20 * nx + c21 * ny + c22 * nz);
        Vec3f out = new Vec3f((float) tx, (float) ty, (float) tz);
        if (out.lengthSquared() <= 1e-12f) return new Vec3f(0f, 1f, 0f);
        return out.normalize();
    }

    // ==================== Shared Geometry & JSON Helpers ====================

    private static void emitCubeFace(List<Tri> out, int matIdx, String face,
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

    private static Vec3f computeFaceNormal(Vec3f a, Vec3f b, Vec3f c) {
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

    private static final int MAX_GLTF_ACCESSOR_COUNT = 2_000_000;

    private static float[] readGltfFloatVec(Arr accessors, Arr views, List<byte[]> bufs, int accIdx, int comps) {
        if (accIdx < 0 || accIdx >= accessors.size() || comps <= 0) return new float[0];
        Obj acc = accessors.getObj(accIdx);
        int count = acc.getInt("count", 0);
        int bvIdx = acc.getInt("bufferView", -1);
        if (bvIdx < 0 || bvIdx >= views.size() || count <= 0 || count > MAX_GLTF_ACCESSOR_COUNT) return new float[0];
        Obj bv = views.getObj(bvIdx);
        int bufIdx = bv.getInt("buffer", 0);
        if (bufIdx < 0 || bufIdx >= bufs.size()) return new float[0];
        byte[] raw = bufs.get(bufIdx);
        long offsetL = (long) bv.getInt("byteOffset", 0) + (long) acc.getInt("byteOffset", 0);
        int stride = bv.getInt("byteStride", comps * 4);
        if (offsetL < 0 || offsetL + (long) comps * 4L > raw.length || stride < comps * 4) return new float[0];
        int maxAvailable = (int) Math.min(count, (raw.length - offsetL - (long) comps * 4L) / stride + 1L);
        if (maxAvailable <= 0) return new float[0];
        ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        float[] out = new float[maxAvailable * comps];
        for (int i = 0; i < maxAvailable; i++) {
            long pL = offsetL + (long) i * stride;
            if (pL < 0 || pL + (long) comps * 4L > raw.length) break;
            int p = (int) pL;
            for (int c = 0; c < comps; c++) out[i * comps + c] = bb.getFloat(p + c * 4);
        }
        return out;
    }

    private static int[] readGltfIndices(Arr accessors, Arr views, List<byte[]> bufs, int accIdx) {
        if (accIdx < 0 || accIdx >= accessors.size()) return new int[0];
        Obj acc = accessors.getObj(accIdx);
        int count = acc.getInt("count", 0);
        int compType = acc.getInt("componentType", 5123);
        int bvIdx = acc.getInt("bufferView", -1);
        if (bvIdx < 0 || bvIdx >= views.size() || count <= 0 || count > MAX_GLTF_ACCESSOR_COUNT) return new int[0];
        Obj bv = views.getObj(bvIdx);
        int bufIdx = bv.getInt("buffer", 0);
        if (bufIdx < 0 || bufIdx >= bufs.size()) return new int[0];
        byte[] raw = bufs.get(bufIdx);
        long offsetL = (long) bv.getInt("byteOffset", 0) + (long) acc.getInt("byteOffset", 0);
        int elemBytes = compType == 5121 ? 1 : (compType == 5123 ? 2 : 4);
        if (offsetL < 0 || offsetL + (long) elemBytes > raw.length) return new int[0];
        int maxAvailable = (int) Math.min(count, (raw.length - offsetL) / elemBytes);
        if (maxAvailable <= 0) return new int[0];
        ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int[] out = new int[maxAvailable];
        for (int i = 0; i < maxAvailable; i++) {
            int p = (int) (offsetL + (long) i * elemBytes);
            if (compType == 5121) out[i] = raw[p] & 0xFF;
            else if (compType == 5123) out[i] = bb.getShort(p) & 0xFFFF;
            else out[i] = bb.getInt(p);
        }
        return out;
    }

    private static Arr orEmpty(Arr a) { return a == null ? Arr.EMPTY : a; }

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

    private static float[] readVec3(Obj obj, String key, float dx, float dy, float dz) {
        if (obj == null) return new float[]{dx, dy, dz};
        Arr a = obj.getArr(key);
        if (a == null || a.size() < 3) return new float[]{dx, dy, dz};
        return new float[]{a.get(0).asFloat(), a.get(1).asFloat(), a.get(2).asFloat()};
    }
}
