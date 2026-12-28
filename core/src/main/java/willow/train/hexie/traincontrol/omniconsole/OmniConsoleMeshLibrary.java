package willow.train.hexie.traincontrol.omniconsole;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.base.util.MiniJson;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;

/**
 * Pure-Java loader &amp; converter producing unified {@link DeskTriangle} lists for BOTH:
 * <ul>
 *   <li>All 5 built-in desk shells ({@code /data/hexie/omni_console/meshes/<meshId>.json});</li>
 *   <li>Arbitrary imported custom-model desk meshes ({@link WorkbenchMeshData} + {@link OmniConsoleConfig.CustomDeskMeshRef}).</li>
 * </ul>
 *
 * <p>Serves as the single raw-triangle source for BOTH face-normal placement raycasting
 * ({@link OmniConsoleMeshRaycaster}) and automatic DMI hole carving ({@link OmniConsoleCutoutBuilder}).</p>
 */
public final class OmniConsoleMeshLibrary {
    private static final String RESOURCE_PREFIX = "/data/hexie/omni_console/meshes/";

    public record DeskTriangle(
            Vec a, double au, double av,
            Vec b, double bu, double bv,
            Vec c, double cu, double cv,
            Vec normal,
            String materialId,
            int argb,
            boolean translucent
    ) {}

    private static final Map<String, List<DeskTriangle>> BUILTIN_RAW_CACHE = new ConcurrentHashMap<>();

    private OmniConsoleMeshLibrary() {}

    /**
     * Resolves the raw triangles of the active desk shell in console block-local NORTH space
     * (block center {@code (0.5, 0, 0.5)}, driver at {@code +Z} facing {@code -Z}).
     */
    public static List<DeskTriangle> resolveDeskTriangles(
            OmniConsoleConfig config,
            Function<String, WorkbenchMeshData> customMeshLookup) {
        if (config == null) {
            return builtinDeskTriangles(OmniConsoleCatalog.deskStyle(OmniConsoleCatalog.DESK_GENERIC_NAVY));
        }
        if (config.hasCustomModel()) {
            OmniConsoleConfig.CustomDeskMeshRef ref = config.customDesk();
            if (ref != null && ref.isValid() && customMeshLookup != null) {
                WorkbenchMeshData mesh = customMeshLookup.apply(ref.meshHash());
                if (mesh != null && !mesh.isEmpty()) {
                    return fromWorkbenchMesh(mesh, ref);
                }
            }
            // Fallback preview box while custom mesh asset is still downloading
            return fallbackCustomBox();
        }
        return builtinDeskTriangles(OmniConsoleCatalog.deskStyle(config.deskStyleId()));
    }

    /** Picking and rendering must agree about the openings cut for mounted displays. */
    public static List<DeskTriangle> visibleDeskTriangles(
            OmniConsoleConfig config, Function<String, WorkbenchMeshData> customMeshLookup) {
        var raw = resolveDeskTriangles(config, customMeshLookup);
        return config.hasDmi() ? OmniConsoleCutoutBuilder.carveDmiCutouts(raw, config) : raw;
    }

    public static List<DeskTriangle> builtinDeskTriangles(OmniConsoleCatalog.DeskStyleDef style) {
        if (style == null || style.customModel() || style.meshId().isEmpty()) {
            return List.of();
        }
        List<DeskTriangle> raw = BUILTIN_RAW_CACHE.computeIfAbsent(style.meshId(), OmniConsoleMeshLibrary::loadBuiltinMesh);
        if (raw.isEmpty()) return List.of();
        String matId = style.materialTextureId();
        List<DeskTriangle> tinted = new ArrayList<>(raw.size());
        for (DeskTriangle t : raw) {
            tinted.add(new DeskTriangle(
                    t.a(), t.au(), t.av(),
                    t.b(), t.bu(), t.bv(),
                    t.c(), t.cu(), t.cv(),
                    t.normal(), matId, 0xFFFFFFFF, false));
        }
        return tinted;
    }

    public static List<DeskTriangle> fromWorkbenchMesh(
            WorkbenchMeshData mesh, OmniConsoleConfig.CustomDeskMeshRef ref) {
        if (mesh == null || mesh.isEmpty()) return List.of();
        double scale = ref != null ? ref.scale() : 1.0;
        double yawRad = ref != null ? Math.toRadians(ref.yawDeg()) : 0.0;
        double cos = Math.cos(yawRad), sin = Math.sin(yawRad);
        double ox = 0.5 + (ref != null ? ref.offsetX() : 0.0);
        double oy = ref != null ? ref.offsetY() : 0.0;
        double oz = 0.5 + (ref != null ? ref.offsetZ() : 0.0);

        List<WorkbenchMeshData.MaterialGroup> mats = mesh.materials();
        List<DeskTriangle> out = new ArrayList<>(mesh.triangles().size());
        for (WorkbenchMeshData.Tri t : mesh.triangles()) {
            Vec a = transformCustomPoint(t.ax(), t.ay(), t.az(), scale, cos, sin, ox, oy, oz);
            Vec b = transformCustomPoint(t.bx(), t.by(), t.bz(), scale, cos, sin, ox, oy, oz);
            Vec c = transformCustomPoint(t.cx(), t.cy(), t.cz(), scale, cos, sin, ox, oy, oz);
            Vec edge1 = b.subtract(a);
            Vec edge2 = c.subtract(a);
            Vec n = edge1.cross(edge2);
            double len = n.length();
            if (len < 1e-10) continue;
            n = new Vec(n.x() / len, n.y() / len, n.z() / len);

            String matId = "solid";
            int argb = 0xFFFFFFFF;
            boolean translucent = false;
            int mi = t.materialIndex();
            if (mi >= 0 && mi < mats.size()) {
                WorkbenchMeshData.MaterialGroup mg = mats.get(mi);
                argb = mg.argb();
                translucent = mg.translucent();
                if (mg.textureHash() != null && !mg.textureHash().isEmpty()) {
                    matId = (translucent
                            ? CustomSceneEmitter.WORKBENCH_SMOOTH_TRANSLUCENT_PREFIX
                            : CustomSceneEmitter.WORKBENCH_SMOOTH_OPAQUE_PREFIX) + mg.textureHash();
                }
            }
            out.add(new DeskTriangle(
                    a, t.au(), t.av(),
                    b, t.bu(), t.bv(),
                    c, t.cu(), t.cv(),
                    n, matId, argb, translucent));
        }
        return out;
    }

    private static Vec transformCustomPoint(
            double x, double y, double z, double scale, double cos, double sin,
            double ox, double oy, double oz) {
        double sx = x * scale, sy = y * scale, sz = z * scale;
        double rx = sx * cos + sz * sin;
        double rz = -sx * sin + sz * cos;
        return new Vec(rx + ox, sy + oy, rz + oz);
    }

    private static List<DeskTriangle> loadBuiltinMesh(String meshId) {
        String path = RESOURCE_PREFIX + meshId + ".json";
        try (InputStream in = OmniConsoleMeshLibrary.class.getResourceAsStream(path)) {
            if (in == null) return List.of();
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            MiniJson.Value rootVal = MiniJson.parse(json);
            if (!(rootVal instanceof MiniJson.Obj obj)) return List.of();
            MiniJson.Arr arr = obj.getArr("tris");
            if (arr == null) return List.of();
            List<DeskTriangle> out = new ArrayList<>(arr.size());
            for (int i = 0; i < arr.size(); i++) {
                MiniJson.Value item = arr.get(i);
                if (!(item instanceof MiniJson.Arr row) || row.size() < 18) continue;
                Vec a = new Vec(num(row, 0), num(row, 1), num(row, 2));
                double au = num(row, 3), av = num(row, 4);
                Vec b = new Vec(num(row, 5), num(row, 6), num(row, 7));
                double bu = num(row, 8), bv = num(row, 9);
                Vec c = new Vec(num(row, 10), num(row, 11), num(row, 12));
                double cu = num(row, 13), cv = num(row, 14);
                Vec n = new Vec(num(row, 15), num(row, 16), num(row, 17));
                double nLen = n.length();
                if (nLen < 1e-8) {
                    n = b.subtract(a).cross(c.subtract(a));
                    nLen = n.length();
                    if (nLen < 1e-10) continue;
                }
                n = new Vec(n.x() / nLen, n.y() / nLen, n.z() / nLen);
                out.add(new DeskTriangle(a, au, av, b, bu, bv, c, cu, cv, n, "solid", 0xFFFFFFFF, false));
            }
            return List.copyOf(out);
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    private static double num(MiniJson.Arr arr, int idx) {
        MiniJson.Value v = arr.get(idx);
        return v instanceof MiniJson.Num n ? n.value() : 0.0;
    }

    private static List<DeskTriangle> fallbackCustomBox() {
        List<DeskTriangle> tris = new ArrayList<>(12);
        addQuad(tris, new Vec(0, 1, 0), new Vec(1, 1, 0), new Vec(1, 1, 1), new Vec(0, 1, 1), new Vec(0, 1, 0));
        addQuad(tris, new Vec(0, 0, 1), new Vec(1, 0, 1), new Vec(1, 1, 1), new Vec(0, 1, 1), new Vec(0, 0, 1));
        addQuad(tris, new Vec(1, 0, 0), new Vec(0, 0, 0), new Vec(0, 1, 0), new Vec(1, 1, 0), new Vec(0, 0, -1));
        addQuad(tris, new Vec(0, 0, 0), new Vec(0, 0, 1), new Vec(0, 1, 1), new Vec(0, 1, 0), new Vec(-1, 0, 0));
        addQuad(tris, new Vec(1, 0, 1), new Vec(1, 0, 0), new Vec(1, 1, 0), new Vec(1, 1, 1), new Vec(1, 0, 0));
        addQuad(tris, new Vec(0, 0, 0), new Vec(1, 0, 0), new Vec(1, 0, 1), new Vec(0, 0, 1), new Vec(0, -1, 0));
        return tris;
    }

    private static void addQuad(List<DeskTriangle> out, Vec a, Vec b, Vec c, Vec d, Vec n) {
        out.add(new DeskTriangle(a, 0, 0, b, 1, 0, c, 1, 1, n, "solid", 0xFF7B8794, false));
        out.add(new DeskTriangle(a, 0, 0, c, 1, 1, d, 0, 1, n, "solid", 0xFF7B8794, false));
    }
}
