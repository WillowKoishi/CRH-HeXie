package dev.hexie.renderer.neoforge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import dev.hexie.renderer.*;
import dev.hexie.renderer.mc.*;
import dev.hexie.renderer.mc.ViewPassOwnership.*;
import dev.hexie.renderer.parse.CompiledMesh;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;
import net.minecraft.client.*;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import static dev.hexie.renderer.mc.ClientRenderState.engine;
import static org.lwjgl.opengl.GL45C.*;

final class StandardGeometry {
    private static final ResourceLocation WHITE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");
    private static final ResourceLocation GRATE = ResourceLocation.withDefaultNamespace("textures/block/iron_bars.png");
    private static final float[] IDENTITY_3X3 = {1, 0, 0, 0, 1, 0, 0, 0, 1};
    static final int FLOATS_PER_VERTEX = 14;

    static final String VERTEX_SHADER = """
        #version 450 core
        layout(location = 0) in vec3 a_Pos;
        layout(location = 1) in vec3 a_Normal;
        layout(location = 2) in vec2 a_Uv;
        layout(location = 3) in vec4 a_Color;
        layout(location = 4) in vec2 a_Light;
        uniform mat4 u_ModelView;
        uniform mat4 u_Projection;
        uniform mat3 u_GroupRot;
        uniform vec3 u_DrawOffset;
        out vec3 v_Pos;
        out vec3 v_Normal;
        out vec2 v_Uv;
        out vec4 v_Color;
        out vec2 v_Light;
        void main() {
            vec3 relPos = u_GroupRot * a_Pos + u_DrawOffset;
            v_Pos = relPos;
            v_Normal = u_GroupRot * a_Normal;
            v_Uv = a_Uv;
            v_Color = a_Color;
            v_Light = a_Light;
            gl_Position = u_Projection * (u_ModelView * vec4(relPos, 1.0));
        }
        """;

    static final String FRAGMENT_SHADER = """
        #version 450 core
        #ifdef GL_ARB_shader_storage_buffer_object
        #extension GL_ARB_shader_storage_buffer_object : enable
        #endif
        in vec3 v_Pos;
        in vec3 v_Normal;
        in vec2 v_Uv;
        in vec4 v_Color;
        in vec2 v_Light;
        uniform sampler2D u_Tex;
        layout(binding = 3) uniform sampler3D u_Volume;
        layout(binding = 2) uniform sampler2D u_Lightmap;
        uniform vec3 u_VolumeOrigin, u_VolumeSize;
        uniform int u_Cutout;
        uniform float u_FogStart;
        uniform float u_FogEnd;
        uniform vec4 u_FogColor;
        layout(location = 0) out vec4 fragColor;
        """ + ForwardLight.FRAGMENT + """
        void main() {
            vec4 tex = texture(u_Tex, v_Uv);
            if (u_Cutout != 0 && tex.a < 0.5) discard;
            vec3 albedo = tex.rgb * v_Color.rgb;
            vec3 nrm = normalize(gl_FrontFacing ? v_Normal : -v_Normal);
            vec2 light = v_Light;
            if (u_VolumeSize.x > 0.0) {
                vec3 cell = v_Pos + nrm * 0.15 - u_VolumeOrigin;
                vec3 edge = min(cell, u_VolumeSize - cell);
                float weight = smoothstep(0.0, 1.0, min(edge.x, min(edge.y, edge.z)));
                light = mix(light, texture(u_Volume, cell / u_VolumeSize).rg, weight);
            }
            float hexieLocal = smoothstep(124.0, 108.0, length(v_Pos));
            float blockScale = hexieEnabled != 0 ? mix(1.0, 0.0, hexieLocal) : 1.0;
            vec2 uv = (light * vec2(blockScale, 1.0) * 15.0 + 0.5) / 16.0;
            vec3 vanillaLight = texture(u_Lightmap, uv).rgb;
            vec3 color = hexieShadeSurface(v_Pos, albedo, nrm, vanillaLight, light.y, 0.28);
            if (u_FogEnd > u_FogStart) {
                float dist = length(v_Pos);
                float f = clamp((dist - u_FogStart) / (u_FogEnd - u_FogStart), 0.0, 1.0) * u_FogColor.a;
                color = mix(color, u_FogColor.rgb, f);
            }
            fragColor = vec4(color, tex.a * v_Color.a);
        }
        """;

    private static int program, vao;
    private static final int[] vbos = new int[3], vboCaps = new int[3];
    private static int vboRing, vboCursorFloats;
    private static long vboFrame = Long.MIN_VALUE;
    private static int locTex, locVolume, locLightmap, locCutout, locModelView, locProjection, locGroupRot, locDrawOffset, locFogStart, locFogEnd, locFogColor;
    private static int locVolumeOrigin, locVolumeSize;
    private static final float[] MAT_MV = new float[16];
    private static final float[] MAT_PROJ = new float[16];
    private static final float[] MAT_GROUP_ROT = new float[9];
    private static float[] vertexScratch = new float[0];
    private static final ImageSource.ImageCapabilities CAPS = new ImageSource.ImageCapabilities(Set.of(ImageSource.Format.SRGB8_ALPHA8), 0L);

    private record BatchKey(long group, int start, String material) {}

    private static final class StaticBatch {
        int vbo;
        int capacityFloats;
        int vertexCount;
        RendererBackend.Section section;
        long volumeRevision = Long.MIN_VALUE;
        long bakedTick = Long.MIN_VALUE;
        boolean hadZeroLight;
        int zeroRetries;
        Vec localOrigin = Vec.ZERO;
    }

    private static final Map<BatchKey, StaticBatch> STATIC_BATCHES = new HashMap<>();

    private record SubmeshTag(String material, int start) {}

    private record VanillaBatchKey(long group, int start, String material, boolean shadow, boolean blockFormat) {}

    private static final class VanillaBatch {
        VertexBuffer vbo;
        RendererBackend.Section section;
        Vec localOrigin = Vec.ZERO;
        float minX, minY, minZ, maxX, maxY, maxZ;
        float centerX, centerY, centerZ, radius;
        long bakedTick = Long.MIN_VALUE;
        long bakedSectionRev = Long.MIN_VALUE;
        int bakedBlockX = Integer.MIN_VALUE, bakedBlockY = Integer.MIN_VALUE, bakedBlockZ = Integer.MIN_VALUE;
        int bakedYawBucket = Integer.MIN_VALUE;
        int probe0 = Integer.MIN_VALUE, probe1 = Integer.MIN_VALUE, probe2 = Integer.MIN_VALUE;
        Pose bakedPose;
        boolean hasBounds;
        boolean allZeroLight;
        int zeroRetries;
        boolean empty;
    }

    private record PreparedVanillaDraw(VertexBuffer vbo, Vec localOrigin, Pose pose) {}

    private static final Map<VanillaBatchKey, VanillaBatch> VANILLA_BATCHES = new HashMap<>();
    private static final Long2IntOpenHashMap VANILLA_LIGHT_CACHE = new Long2IntOpenHashMap(512);
    private static final BlockPos.MutableBlockPos VANILLA_PROBE = new BlockPos.MutableBlockPos();
    private static final float[] FRUSTUM_PLANES = new float[24];
    private static final Matrix4f SCRATCH_CLIP = new Matrix4f();
    private static final Matrix4f SCRATCH_MV = new Matrix4f();
    private static final Matrix4f SCRATCH_INV = new Matrix4f();
    private static final Matrix4f SCRATCH_BASE_INV = new Matrix4f();
    private static final Matrix3f SCRATCH_NORMAL = new Matrix3f();
    private static final Matrix3f SCRATCH_BASE_NORMAL = new Matrix3f();
    private static final Quaternionf SCRATCH_QUAT = new Quaternionf();
    private static int[] lightGridScratch = new int[0];
    private static int lightGridX0, lightGridY0, lightGridZ0, lightGridSx, lightGridSy, lightGridSz;
    private static boolean lightGridValid;
    private static long vanillaLightCacheFrame = Long.MIN_VALUE;
    private static String lastVanillaFormatKey = "";

    static {
        VANILLA_LIGHT_CACHE.defaultReturnValue(Integer.MIN_VALUE);
    }

    private static final class CachedImage {
        long revision = Long.MIN_VALUE;
        ResourceLocation location;
        DynamicTexture texture;
    }

    private static final Map<String, CachedImage> IMAGE_CACHE = new HashMap<>();

    static void dispose() {
        ForwardLight.invalidatePrograms();
        if (program != 0) glDeleteProgram(program);
        if (vao != 0) glDeleteVertexArrays(vao);
        for (int vbo : vbos) if (vbo != 0) glDeleteBuffers(vbo);
        Arrays.fill(vbos, 0);
        Arrays.fill(vboCaps, 0);
        for (var b : STATIC_BATCHES.values()) {
            if (b.vbo != 0) glDeleteBuffers(b.vbo);
        }
        STATIC_BATCHES.clear();
        clearVanillaBatches();
        VANILLA_LIGHT_CACHE.clear();
        vanillaLightCacheFrame = Long.MIN_VALUE;
        lastVanillaFormatKey = "";
        program = 0;
        vao = 0;
        vboRing = vboCursorFloats = 0;
        vboFrame = Long.MIN_VALUE;
        vertexScratch = new float[0];
        var tm = Minecraft.getInstance() != null ? Minecraft.getInstance().getTextureManager() : null;
        for (var c : IMAGE_CACHE.values()) {
            if (tm != null && c.location != null) tm.release(c.location);
            else if (c.texture != null) c.texture.close();
        }
        IMAGE_CACHE.clear();
    }

    private static ResourceLocation resolveTexture(String material, Pass layer) {
        if (material.startsWith("decal:")) {
            String id = material.substring("decal:".length());
            var srcOpt = engine().imageSource(id);
            if (srcOpt.isPresent()) {
                var entry = IMAGE_CACHE.computeIfAbsent(id, k -> new CachedImage());
                var res = srcOpt.get().tryAcquire(entry.revision, CAPS);
                if (res instanceof ImageSource.PixelLease lease) {
                    try {
                        NativeImage img = new NativeImage(NativeImage.Format.RGBA, lease.width(), lease.height(), false);
                        var buf = lease.pixels();
                        for (int y = 0; y < lease.height(); y++) {
                            int srcRow = lease.rows() == ImageSource.RowOrder.TOP_DOWN ? y : (lease.height() - 1 - y);
                            int rowOff = srcRow * lease.stride();
                            for (int x = 0; x < lease.width(); x++) {
                                int p = rowOff + x * 4;
                                int r = buf.get(p) & 0xFF;
                                int g = buf.get(p + 1) & 0xFF;
                                int b = buf.get(p + 2) & 0xFF;
                                int a = buf.get(p + 3) & 0xFF;
                                img.setPixelRGBA(x, y, (a << 24) | (b << 16) | (g << 8) | r);
                            }
                        }
                        var tm = Minecraft.getInstance().getTextureManager();
                        if (entry.location != null) tm.release(entry.location);
                        entry.texture = new DynamicTexture(img);
                        entry.texture.bind();
                        int mipLevels = Math.min(5, 31 - Integer.numberOfLeadingZeros(
                                Math.max(1, Math.min(lease.width(), lease.height()))));
                        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_BASE_LEVEL, 0);
                        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, mipLevels);
                        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER,
                                mipLevels > 0 ? GL_LINEAR_MIPMAP_LINEAR : GL_LINEAR);
                        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                        if (mipLevels > 0) {
                            glGenerateMipmap(GL_TEXTURE_2D);
                        }
                        if (org.lwjgl.opengl.GL.getCapabilities().GL_EXT_texture_filter_anisotropic) {
                            float maxAniso = glGetFloat(0x84FF); // GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT
                            glTexParameterf(GL_TEXTURE_2D, 0x84FE, Math.min(8f, Math.max(1f, maxAniso)));
                        }
                        String safe = id.replaceAll("[^a-z0-9_.-]", "_");
                        entry.location = ResourceLocation.fromNamespaceAndPath("hexie", "dynamic/decal_" + safe);
                        tm.register(entry.location, entry.texture);
                        entry.revision = lease.revision();
                    } finally {
                        lease.release().run();
                    }
                } else if (res instanceof ImageSource.Removed) {
                    if (entry.location != null) Minecraft.getInstance().getTextureManager().release(entry.location);
                    entry.location = null;
                    entry.texture = null;
                    entry.revision = Long.MIN_VALUE;
                }
                if (entry.location != null) return entry.location;
            }
        }
        if (material.equals("atlas:blocks") || material.startsWith("atlas:blocks:")) {
            return InventoryMenu.BLOCK_ATLAS;
        }
        if (material.startsWith("tex:")) {
            ResourceLocation parsed = ResourceLocation.tryParse(material.substring("tex:".length()));
            if (parsed != null) return parsed;
        }
        return layer == Pass.CUTOUT || layer == Pass.SHADOW_CUTOUT ? GRATE : WHITE;
    }

    static void expect(Object view, boolean shadow, boolean transparent) {
        var scene = engine().snapshot();
        if (scene == null || scene.sections().isEmpty()) return;
        scene.sections().forEach((group, section) -> {
            if (!scene.world().containsKey(group)) return;
            for (var mesh : section.submeshes()) {
                if (mesh.start() == mesh.end() || !transparent && isTranslucent(mesh)) continue;
                var key = new Key(view, layer(mesh, shadow), group, new SubmeshTag(mesh.material(), mesh.start()));
                engine().ownership().assignDefault(key, Owner.HEXIE);
            }
        });
        if (hasDemoLamps(scene))
            engine().ownership().assignDefault(new Key(view, shadow ? Pass.SHADOW_SOLID : Pass.SOLID, 0, "lamp markers"), Owner.HEXIE);
    }

    private static boolean hasDemoLamps(RendererBackend.Snapshot scene) {
        if (ClientRenderState.demo == null || !ClientRenderState.demo.isActive()) return false;
        for (var l : scene.frame().lights()) {
            if (l.ownerGroup() == 0L || l.ownerGroup() == 1L) return true;
        }
        return false;
    }

    private static boolean isTranslucent(RendererBackend.Submesh mesh) {
        return mesh.translucent() || mesh.material().equals("translucent") || mesh.material().endsWith(":translucent");
    }

    private static Pass layer(RendererBackend.Submesh mesh, boolean shadow) {
        if (isTranslucent(mesh)) return shadow ? Pass.SHADOW_TRANSLUCENT : Pass.TRANSLUCENT;
        if (mesh.material().equals("cutout") || mesh.material().endsWith(":cutout"))
            return shadow ? Pass.SHADOW_CUTOUT : Pass.CUTOUT;
        return shadow ? Pass.SHADOW_SOLID : Pass.SOLID;
    }

    static void draw(Object view, Pass pass, Camera camera, Matrix4f modelView, Matrix4f projection, WorldLightVolume volume) {
        var scene = engine().snapshot();
        if (scene == null || scene.sections().isEmpty()) return;
        long start = System.nanoTime();
        try {
            boolean shadow = pass.name().startsWith("SHADOW_");
            if (!shadow && engine().route().tier() == RenderSettings.Tier.FULL && ensureForwardProgram()) {
                drawPerPixel(view, pass, scene, camera, modelView, projection, volume);
            } else {
                drawVanilla(view, pass, scene, camera, modelView, projection);
            }
        } finally {
            ClientRenderState.timings.geomDrawNs += System.nanoTime() - start;
        }
    }

    static boolean ensureForwardProgram() {
        if (program != 0) return true;
        int vs = compileShader(GL_VERTEX_SHADER, VERTEX_SHADER);
        if (vs == 0) return false;
        int fs = compileShader(GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
        if (fs == 0) {
            glDeleteShader(vs);
            return false;
        }
        int p = glCreateProgram();
        glAttachShader(p, vs);
        glAttachShader(p, fs);
        glLinkProgram(p);
        glDeleteShader(vs);
        glDeleteShader(fs);
        if (glGetProgrami(p, GL_LINK_STATUS) != GL_TRUE) {
            glDeleteProgram(p);
            return false;
        }
        int array = glCreateVertexArrays();
        setupAttrib(array, 0, 3, 0);
        setupAttrib(array, 1, 3, 3 * Float.BYTES);
        setupAttrib(array, 2, 2, 6 * Float.BYTES);
        setupAttrib(array, 3, 4, 8 * Float.BYTES);
        setupAttrib(array, 4, 2, 12 * Float.BYTES);
        program = p;
        vao = array;
        locTex = glGetUniformLocation(p, "u_Tex");
        locVolume = glGetUniformLocation(p, "u_Volume");
        locLightmap = glGetUniformLocation(p, "u_Lightmap");
        locVolumeOrigin = glGetUniformLocation(p, "u_VolumeOrigin");
        locVolumeSize = glGetUniformLocation(p, "u_VolumeSize");
        locCutout = glGetUniformLocation(p, "u_Cutout");
        locModelView = glGetUniformLocation(p, "u_ModelView");
        locProjection = glGetUniformLocation(p, "u_Projection");
        locGroupRot = glGetUniformLocation(p, "u_GroupRot");
        locDrawOffset = glGetUniformLocation(p, "u_DrawOffset");
        locFogStart = glGetUniformLocation(p, "u_FogStart");
        locFogEnd = glGetUniformLocation(p, "u_FogEnd");
        locFogColor = glGetUniformLocation(p, "u_FogColor");
        return true;
    }

    private static void setupAttrib(int array, int loc, int size, int offset) {
        glEnableVertexArrayAttrib(array, loc);
        glVertexArrayAttribFormat(array, loc, size, GL_FLOAT, false, offset);
        glVertexArrayAttribBinding(array, loc, 0);
    }

    private static int compileShader(int type, String src) {
        int id = glCreateShader(type);
        glShaderSource(id, src);
        glCompileShader(id);
        if (glGetShaderi(id, GL_COMPILE_STATUS) != GL_TRUE) {
            glDeleteShader(id);
            return 0;
        }
        return id;
    }

    private record PreparedDraw(StaticBatch batch, Pose pose, int textureId) {}

    private static void poseRotationMatrix(Pose pose, float[] out) {
        double x = pose.x(), y = pose.y(), z = pose.z(), w = pose.w();
        double xx = x * x, yy = y * y, zz = z * z;
        double xy = x * y, xz = x * z, yz = y * z;
        double xw = x * w, yw = y * w, zw = z * w;
        // Column-major 3x3 rotation matrix matching Pose.apply(v)
        out[0] = (float) (1.0 - 2.0 * (yy + zz));
        out[1] = (float) (2.0 * (xy + zw));
        out[2] = (float) (2.0 * (xz - yw));
        out[3] = (float) (2.0 * (xy - zw));
        out[4] = (float) (1.0 - 2.0 * (xx + zz));
        out[5] = (float) (2.0 * (yz + xw));
        out[6] = (float) (2.0 * (xz + yw));
        out[7] = (float) (2.0 * (yz - xw));
        out[8] = (float) (1.0 - 2.0 * (xx + yy));
    }

    private static void evictStaleBatches(RendererBackend.Snapshot scene) {
        if (STATIC_BATCHES.isEmpty()) return;
        var it = STATIC_BATCHES.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            var sec = scene.sections().get(e.getKey().group());
            if (sec == null || sec != e.getValue().section) {
                if (e.getValue().vbo != 0) glDeleteBuffers(e.getValue().vbo);
                it.remove();
            }
        }
    }

    private static StaticBatch buildOrGetStaticBatch(long group, RendererBackend.Section section,
                                                     RendererBackend.Submesh mesh, Pose pose,
                                                     RendererBackend.Snapshot scene, ClientLevel world,
                                                     WorldLightVolume volume) {
        var key = new BatchKey(group, mesh.start(), mesh.material());
        StaticBatch batch = STATIC_BATCHES.get(key);
        long nowTick = world != null ? world.getGameTime() : 0L;
        // Geometry is cached once in group-local space (zero CPU re-bake / VBO re-upload as trains move or rotate!).
        // Inside the 3D WorldLightVolume, fragment lighting reads u_Volume dynamically every frame;
        // only re-bake vertex fallback light if the chunk hadn't finished skylight sync when first baked.
        if (batch != null && batch.section == section
                && (!batch.hadZeroLight || batch.zeroRetries >= 20 || Math.abs(nowTick - batch.bakedTick) < 10L)) {
            return batch;
        }
        var tris = scene.triangles(group);
        CompiledMesh compiled = section.compiled();
        boolean useCompiled = compiled != null && !compiled.isEmpty() && compiled.triangles().size() == tris.size();
        int triCount = mesh.end() - mesh.start();
        int needed = triCount * 3 * FLOATS_PER_VERTEX;
        if (vertexScratch.length < needed) {
            vertexScratch = new float[Math.max(needed, Math.max(4096, vertexScratch.length * 2))];
        }
        float[] verts = vertexScratch;
        int cursor = 0;
        Vec localOrigin = Vec.ZERO;
        if (triCount > 0) {
            Vec p0 = useCompiled ? compiled.triangles().get(mesh.start()).a().pos() : tris.get(mesh.start()).a();
            localOrigin = new Vec(Math.floor(p0.x()), Math.floor(p0.y()), Math.floor(p0.z()));
        }
        boolean zeroLight = false;
        int base = useCompiled ? (mesh.argb() & 0x00FFFFFF) : (group == 1 ? 0x337d96 : 0xa4a09a);
        float cr = ((base >> 16) & 255) / 255f;
        float cg = ((base >> 8) & 255) / 255f;
        float cb = (base & 255) / 255f;
        float ca = useCompiled ? (((mesh.argb() >>> 24) & 255) / 255f)
                : (mesh.material().equals("translucent") ? (100f / 255f) : 1f);
        for (int i = mesh.start(); i < mesh.end(); i++) {
            if (useCompiled) {
                var lt = compiled.triangles().get(i);
                var wt = lt.transform(pose);
                int la = volume.vertexLight(world, wt.a().pos(), wt.a().normal());
                int lb = volume.vertexLight(world, wt.b().pos(), wt.b().normal());
                int lc = volume.vertexLight(world, wt.c().pos(), wt.c().normal());
                if (la == 0 || lb == 0 || lc == 0) zeroLight = true;
                cursor = pushVertex(verts, cursor, lt.a().pos(), localOrigin, lt.a().normal(), (float) lt.a().u(), (float) lt.a().v(),
                        cr, cg, cb, ca, la);
                cursor = pushVertex(verts, cursor, lt.b().pos(), localOrigin, lt.b().normal(), (float) lt.b().u(), (float) lt.b().v(),
                        cr, cg, cb, ca, lb);
                cursor = pushVertex(verts, cursor, lt.c().pos(), localOrigin, lt.c().normal(), (float) lt.c().u(), (float) lt.c().v(),
                        cr, cg, cb, ca, lc);
            } else {
                var lt = tris.get(i);
                var ln = lt.b().minus(lt.a()).cross(lt.c().minus(lt.a()));
                double length = Math.sqrt(ln.dot(ln));
                if (length <= 1e-12) continue;
                ln = ln.times(1.0 / length);
                var wt = lt.transform(pose);
                var wn = wt.b().minus(wt.a()).cross(wt.c().minus(wt.a()));
                double wlen = Math.sqrt(wn.dot(wn));
                wn = wlen > 1e-12 ? wn.times(1.0 / wlen) : ln;
                boolean even = ((i - mesh.start()) & 1) == 0;
                float u1 = 1f, v1 = even ? 0f : 1f;
                float u2 = even ? 1f : 0f, v2 = 1f;
                int la = volume.vertexLight(world, wt.a(), wn);
                int lb = volume.vertexLight(world, wt.b(), wn);
                int lc = volume.vertexLight(world, wt.c(), wn);
                if (la == 0 || lb == 0 || lc == 0) zeroLight = true;
                cursor = pushVertex(verts, cursor, lt.a(), localOrigin, ln, 0f, 0f, cr, cg, cb, ca, la);
                cursor = pushVertex(verts, cursor, lt.b(), localOrigin, ln, u1, v1, cr, cg, cb, ca, lb);
                cursor = pushVertex(verts, cursor, lt.c(), localOrigin, ln, u2, v2, cr, cg, cb, ca, lc);
            }
        }
        if (batch == null) {
            batch = new StaticBatch();
            STATIC_BATCHES.put(key, batch);
        }
        boolean sameGeo = batch.section == section;
        batch.section = section;
        batch.volumeRevision = volume.contentRevision();
        batch.bakedTick = nowTick;
        batch.hadZeroLight = zeroLight;
        batch.zeroRetries = zeroLight ? (sameGeo ? batch.zeroRetries + 1 : 1) : 0;
        batch.localOrigin = localOrigin;
        batch.vertexCount = cursor / FLOATS_PER_VERTEX;
        if (cursor > 0) {
            if (batch.vbo == 0) batch.vbo = glCreateBuffers();
            float[] upload = cursor == verts.length ? verts : Arrays.copyOf(verts, cursor);
            if (cursor > batch.capacityFloats) {
                glNamedBufferData(batch.vbo, upload, GL_STATIC_DRAW);
                batch.capacityFloats = cursor;
            } else {
                glNamedBufferSubData(batch.vbo, 0L, upload);
            }
        }
        return batch;
    }

    private static void drawPerPixel(Object view, Pass pass, RendererBackend.Snapshot scene, Camera camera, Matrix4f modelView,
                                     Matrix4f projection, WorldLightVolume volume) {
        var pos = camera.getPosition();
        Vec eye = new Vec(pos.x, pos.y, pos.z);
        ClientLevel world = Minecraft.getInstance().level;
        long start = System.nanoTime();
        int volumeId = volume.update(world, scene, eye);
        ClientRenderState.timings.volumeNs += System.nanoTime() - start;
        if (pass == Pass.SOLID) evictStaleBatches(scene);

        var mc = Minecraft.getInstance();
        var texManager = mc.getTextureManager();
        var draws = new ArrayList<PreparedDraw>();
        for (var entry : scene.sections().entrySet()) {
            long group = entry.getKey();
            Pose pose = scene.world().get(group);
            if (pose == null) continue;
            var section = entry.getValue();
            for (var mesh : section.submeshes()) {
                Pass layer = layer(mesh, false);
                if (layer != pass || mesh.start() == mesh.end()) continue;
                var key = new Key(view, pass, group, new SubmeshTag(mesh.material(), mesh.start()));
                engine().ownership().assignDefault(key, Owner.HEXIE);
                engine().ownership().submit(key, Owner.HEXIE, () -> {
                    StaticBatch batch = buildOrGetStaticBatch(group, section, mesh, pose, scene, world, volume);
                    if (batch.vertexCount <= 0 || batch.vbo == 0) return;
                    ResourceLocation texLoc = resolveTexture(mesh.material(), layer);
                    int texId = texManager.getTexture(texLoc).getId();
                    draws.add(new PreparedDraw(batch, pose, texId));
                });
            }
        }

        if (!draws.isEmpty()) {
            modelView.get(MAT_MV);
            projection.get(MAT_PROJ);
            float[] fogColor = RenderSystem.getShaderFogColor();
            float fogStart = RenderSystem.getShaderFogStart();
            float fogEnd = RenderSystem.getShaderFogEnd();
            drawPassBatches(pass, eye, draws, volumeId, volume.grid(),
                    mc.gameRenderer.lightTexture()::turnOnLightLayer,
                    MAT_MV, MAT_PROJ, fogStart, fogEnd, fogColor);
        }

        if (pass == Pass.SOLID && hasDemoLamps(scene)) {
            var matrix = RenderSystem.getModelViewStack();
            matrix.pushMatrix().set(modelView);
            RenderSystem.applyModelViewMatrix();
            try (var memory = new ByteBufferBuilder(4096)) {
                var buffers = MultiBufferSource.immediate(memory);
                lamps(view, pass, scene, eye, buffers);
            } finally {
                matrix.popMatrix();
                RenderSystem.applyModelViewMatrix();
            }
        }
    }

    /** Executes all draws in a render pass under ONE GL state save/restore & ONE ForwardLight SSBO bind. */
    private static void drawPassBatches(Pass layer, Vec eye, List<PreparedDraw> draws, int volumeId,
                                        WorldLightVolume.Grid grid, Runnable enableLightmap,
                                        float[] modelView, float[] projection,
                                        float fogStart, float fogEnd, float[] fogColor) {
        int prevProg = glGetInteger(GL_CURRENT_PROGRAM);
        int prevVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        int prevActiveTex = glGetInteger(GL_ACTIVE_TEXTURE);
        int prevMcActive = GlStateManager._getActiveTexture();
        int prevShaderTex2 = RenderSystem.getShaderTexture(2);
        glActiveTexture(GL_TEXTURE0);
        int prevTex0 = glGetInteger(GL_TEXTURE_BINDING_2D);
        int prevSampler0 = glGetInteger(GL_SAMPLER_BINDING);
        glActiveTexture(GL_TEXTURE2);
        int prevTex2 = glGetInteger(GL_TEXTURE_BINDING_2D);
        int prevSampler2 = glGetInteger(GL_SAMPLER_BINDING);
        glActiveTexture(GL_TEXTURE3);
        int prevTex3 = glGetInteger(GL_TEXTURE_BINDING_3D);
        int prevSampler3 = glGetInteger(GL_SAMPLER_BINDING);
        glActiveTexture(prevActiveTex);
        boolean prevDepth = glIsEnabled(GL_DEPTH_TEST);
        int prevDepthFunc = glGetInteger(GL_DEPTH_FUNC);
        boolean prevDepthMask = glGetBoolean(GL_DEPTH_WRITEMASK);
        boolean prevCull = glIsEnabled(GL_CULL_FACE);
        int prevCullMode = glGetInteger(GL_CULL_FACE_MODE);
        int prevFront = glGetInteger(GL_FRONT_FACE);
        boolean prevBlend = glIsEnabled(GL_BLEND);
        int prevEqRgb = glGetInteger(GL_BLEND_EQUATION_RGB);
        int prevEqAlpha = glGetInteger(GL_BLEND_EQUATION_ALPHA);
        int prevSrcRgb = glGetInteger(GL_BLEND_SRC_RGB);
        int prevDstRgb = glGetInteger(GL_BLEND_DST_RGB);
        int prevSrcAlpha = glGetInteger(GL_BLEND_SRC_ALPHA);
        int prevDstAlpha = glGetInteger(GL_BLEND_DST_ALPHA);
        try {
            glUseProgram(program);
            glBindVertexArray(vao);
            glEnable(GL_DEPTH_TEST);
            glDepthFunc(GL_LEQUAL);
            glDepthMask(layer != Pass.TRANSLUCENT);
            if (layer == Pass.SOLID) {
                glEnable(GL_CULL_FACE);
                glCullFace(GL_BACK);
                glFrontFace(GL_CCW);
                glDisable(GL_BLEND);
            } else if (layer == Pass.CUTOUT) {
                glDisable(GL_CULL_FACE);
                glDisable(GL_BLEND);
            } else {
                glDisable(GL_CULL_FACE);
                glEnable(GL_BLEND);
                glBlendEquation(GL_FUNC_ADD);
                glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
            }
            RenderSystem.activeTexture(GL_TEXTURE2);
            glActiveTexture(GL_TEXTURE2);
            RenderSystem.bindTexture(prevTex2);
            enableLightmap.run();
            glBindTexture(GL_TEXTURE_2D, RenderSystem.getShaderTexture(2));
            glBindSampler(2, 0);
            glActiveTexture(GL_TEXTURE3);
            glBindTexture(GL_TEXTURE_3D, volumeId);
            glBindSampler(3, 0);
            if (volumeId != 0 && grid != null) {
                glUniform3f(locVolumeOrigin, (float) (grid.x() - eye.x()), (float) (grid.y() - eye.y()), (float) (grid.z() - eye.z()));
                glUniform3f(locVolumeSize, grid.width(), grid.height(), grid.depth());
            } else glUniform3f(locVolumeSize, 0, 0, 0);
            RenderSystem.activeTexture(GL_TEXTURE0);
            glActiveTexture(GL_TEXTURE0);
            glBindSampler(0, 0);
            glUniform1i(locTex, 0);
            if (locVolume >= 0) glUniform1i(locVolume, 3);
            if (locLightmap >= 0) glUniform1i(locLightmap, 2);
            glUniform1i(locCutout, layer == Pass.CUTOUT ? 1 : 0);
            glUniformMatrix4fv(locModelView, false, modelView);
            glUniformMatrix4fv(locProjection, false, projection);
            if (locGroupRot >= 0) glUniformMatrix3fv(locGroupRot, false, IDENTITY_3X3);
            glUniform3f(locDrawOffset, 0f, 0f, 0f);
            glUniform1f(locFogStart, fogStart);
            glUniform1f(locFogEnd, fogEnd);
            glUniform4f(locFogColor, fogColor[0], fogColor[1], fogColor[2], fogColor[3]);

            ForwardLight.draw(eye, IDENTITY_3X3, false, ForwardLight.TARGET_GEOMETRY, () -> {
                int boundTex = -1;
                for (var d : draws) {
                    if (d.textureId != boundTex) {
                        glBindTexture(GL_TEXTURE_2D, d.textureId);
                        boundTex = d.textureId;
                    }
                    poseRotationMatrix(d.pose, MAT_GROUP_ROT);
                    if (locGroupRot >= 0) glUniformMatrix3fv(locGroupRot, false, MAT_GROUP_ROT);
                    Vec worldOrigin = d.pose.apply(d.batch.localOrigin);
                    glUniform3f(locDrawOffset, (float) (worldOrigin.x() - eye.x()),
                            (float) (worldOrigin.y() - eye.y()), (float) (worldOrigin.z() - eye.z()));
                    glVertexArrayVertexBuffer(vao, 0, d.batch.vbo, 0L, FLOATS_PER_VERTEX * Float.BYTES);
                    glDrawArrays(GL_TRIANGLES, 0, d.batch.vertexCount);
                }
            });
        } finally {
            glUseProgram(prevProg);
            glBindVertexArray(prevVao);
            RenderSystem.activeTexture(GL_TEXTURE0);
            glActiveTexture(GL_TEXTURE0);
            RenderSystem.bindTexture(prevTex0);
            glBindTexture(GL_TEXTURE_2D, prevTex0);
            glBindSampler(0, prevSampler0);
            glActiveTexture(GL_TEXTURE3);
            glBindTexture(GL_TEXTURE_3D, prevTex3);
            glBindSampler(3, prevSampler3);
            RenderSystem.activeTexture(GL_TEXTURE2);
            glActiveTexture(GL_TEXTURE2);
            RenderSystem.bindTexture(prevTex2);
            glBindTexture(GL_TEXTURE_2D, prevTex2);
            glBindSampler(2, prevSampler2);
            RenderSystem.setShaderTexture(2, prevShaderTex2);
            RenderSystem.activeTexture(prevMcActive);
            glActiveTexture(prevActiveTex);
            if (prevDepth) glEnable(GL_DEPTH_TEST); else glDisable(GL_DEPTH_TEST);
            glDepthFunc(prevDepthFunc);
            glDepthMask(prevDepthMask);
            if (prevCull) glEnable(GL_CULL_FACE); else glDisable(GL_CULL_FACE);
            glCullFace(prevCullMode);
            glFrontFace(prevFront);
            if (prevBlend) glEnable(GL_BLEND); else glDisable(GL_BLEND);
            glBlendEquationSeparate(prevEqRgb, prevEqAlpha);
            glBlendFuncSeparate(prevSrcRgb, prevDstRgb, prevSrcAlpha, prevDstAlpha);
        }
    }

    static void drawBatch(Pass layer, Vec eye, float[] verts, int cursor, IntSupplier materialTexture, int volumeId,
                          WorldLightVolume.Grid grid, Runnable enableLightmap, float[] modelView, float[] projection,
                          float fogStart, float fogEnd, float[] fogColor) {
        int vertCount = cursor / FLOATS_PER_VERTEX;
        if (vertCount == 0) return;
        long frame = engine().route().frameId();
        if (vboFrame != frame) {
            vboFrame = frame;
            vboRing = (vboRing + 1) % vbos.length;
            vboCursorFloats = 0;
        }
        if (cursor > vboCaps[vboRing] - vboCursorFloats) {
            // Submitted draws keep their old storage while the next batch starts a fresh buffer.
            int old = vbos[vboRing];
            int alloc = Math.max(cursor, Math.max(65536, vboCaps[vboRing] * 2));
            vbos[vboRing] = glCreateBuffers();
            glNamedBufferData(vbos[vboRing], (long) alloc * Float.BYTES, GL_STREAM_DRAW);
            if (old != 0) glDeleteBuffers(old);
            vboCaps[vboRing] = alloc;
            vboCursorFloats = 0;
        }
        int startFloat = vboCursorFloats;
        int firstVertex = startFloat / FLOATS_PER_VERTEX;
        float[] upload = cursor == verts.length ? verts : Arrays.copyOf(verts, cursor);
        int curVbo = vbos[vboRing];
        glNamedBufferSubData(curVbo, (long) startFloat * Float.BYTES, upload);
        vboCursorFloats += cursor;
        glVertexArrayVertexBuffer(vao, 0, curVbo, 0L, FLOATS_PER_VERTEX * Float.BYTES);

        // Surgical save/restore of ONLY the states this draw mutates (avoids ~350 glGet stalls/draw).
        int prevProg = glGetInteger(GL_CURRENT_PROGRAM);
        int prevVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        int prevActiveTex = glGetInteger(GL_ACTIVE_TEXTURE);
        int prevMcActive = GlStateManager._getActiveTexture();
        int prevShaderTex2 = RenderSystem.getShaderTexture(2);
        glActiveTexture(GL_TEXTURE0);
        int prevTex0 = glGetInteger(GL_TEXTURE_BINDING_2D);
        int prevSampler0 = glGetInteger(GL_SAMPLER_BINDING);
        glActiveTexture(GL_TEXTURE2);
        int prevTex2 = glGetInteger(GL_TEXTURE_BINDING_2D);
        int prevSampler2 = glGetInteger(GL_SAMPLER_BINDING);
        glActiveTexture(GL_TEXTURE3);
        int prevTex3 = glGetInteger(GL_TEXTURE_BINDING_3D);
        int prevSampler3 = glGetInteger(GL_SAMPLER_BINDING);
        glActiveTexture(prevActiveTex);
        boolean prevDepth = glIsEnabled(GL_DEPTH_TEST);
        int prevDepthFunc = glGetInteger(GL_DEPTH_FUNC);
        boolean prevDepthMask = glGetBoolean(GL_DEPTH_WRITEMASK);
        boolean prevCull = glIsEnabled(GL_CULL_FACE);
        int prevCullMode = glGetInteger(GL_CULL_FACE_MODE);
        int prevFront = glGetInteger(GL_FRONT_FACE);
        boolean prevBlend = glIsEnabled(GL_BLEND);
        int prevEqRgb = glGetInteger(GL_BLEND_EQUATION_RGB);
        int prevEqAlpha = glGetInteger(GL_BLEND_EQUATION_ALPHA);
        int prevSrcRgb = glGetInteger(GL_BLEND_SRC_RGB);
        int prevDstRgb = glGetInteger(GL_BLEND_DST_RGB);
        int prevSrcAlpha = glGetInteger(GL_BLEND_SRC_ALPHA);
        int prevDstAlpha = glGetInteger(GL_BLEND_DST_ALPHA);
        try {
            glUseProgram(program);
            glBindVertexArray(vao);
            glEnable(GL_DEPTH_TEST);
            glDepthFunc(GL_LEQUAL);
            glDepthMask(layer != Pass.TRANSLUCENT);
            if (layer == Pass.SOLID) {
                glEnable(GL_CULL_FACE);
                glCullFace(GL_BACK);
                glFrontFace(GL_CCW);
                glDisable(GL_BLEND);
            } else if (layer == Pass.CUTOUT) {
                glDisable(GL_CULL_FACE);
                glDisable(GL_BLEND);
            } else {
                glDisable(GL_CULL_FACE);
                glEnable(GL_BLEND);
                glBlendEquation(GL_FUNC_ADD);
                glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
            }
            // turnOnLightLayer binds for setup on the active MC unit as well as setting shader slot 2.
            RenderSystem.activeTexture(GL_TEXTURE2);
            glActiveTexture(GL_TEXTURE2);
            RenderSystem.bindTexture(prevTex2);
            enableLightmap.run();
            glBindTexture(GL_TEXTURE_2D, RenderSystem.getShaderTexture(2));
            glBindSampler(2, 0);
            glActiveTexture(GL_TEXTURE3);
            glBindTexture(GL_TEXTURE_3D, volumeId);
            glBindSampler(3, 0);
            if (volumeId != 0 && grid != null) {
                glUniform3f(locVolumeOrigin, (float) (grid.x() - eye.x()), (float) (grid.y() - eye.y()), (float) (grid.z() - eye.z()));
                glUniform3f(locVolumeSize, grid.width(), grid.height(), grid.depth());
            } else glUniform3f(locVolumeSize, 0, 0, 0);
            RenderSystem.activeTexture(GL_TEXTURE0);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, materialTexture.getAsInt());
            glBindSampler(0, 0);
            glUniform1i(locTex, 0);
            if (locVolume >= 0) glUniform1i(locVolume, 3);
            if (locLightmap >= 0) glUniform1i(locLightmap, 2);
            glUniform1i(locCutout, layer == Pass.CUTOUT ? 1 : 0);
            glUniformMatrix4fv(locModelView, false, modelView);
            glUniformMatrix4fv(locProjection, false, projection);
            if (locGroupRot >= 0) glUniformMatrix3fv(locGroupRot, false, IDENTITY_3X3);
            glUniform3f(locDrawOffset, 0f, 0f, 0f);
            glUniform1f(locFogStart, fogStart);
            glUniform1f(locFogEnd, fogEnd);
            glUniform4f(locFogColor, fogColor[0], fogColor[1], fogColor[2], fogColor[3]);
            ForwardLight.draw(eye, IDENTITY_3X3, false, ForwardLight.TARGET_GEOMETRY, () -> glDrawArrays(GL_TRIANGLES, firstVertex, vertCount));
        } finally {
            glUseProgram(prevProg);
            glBindVertexArray(prevVao);
            RenderSystem.activeTexture(GL_TEXTURE0);
            glActiveTexture(GL_TEXTURE0);
            RenderSystem.bindTexture(prevTex0);
            glBindTexture(GL_TEXTURE_2D, prevTex0);
            glBindSampler(0, prevSampler0);
            glActiveTexture(GL_TEXTURE3);
            glBindTexture(GL_TEXTURE_3D, prevTex3);
            glBindSampler(3, prevSampler3);
            RenderSystem.activeTexture(GL_TEXTURE2);
            glActiveTexture(GL_TEXTURE2);
            RenderSystem.bindTexture(prevTex2);
            glBindTexture(GL_TEXTURE_2D, prevTex2);
            glBindSampler(2, prevSampler2);
            RenderSystem.setShaderTexture(2, prevShaderTex2);
            RenderSystem.activeTexture(prevMcActive);
            glActiveTexture(prevActiveTex);
            if (prevDepth) glEnable(GL_DEPTH_TEST); else glDisable(GL_DEPTH_TEST);
            glDepthFunc(prevDepthFunc);
            glDepthMask(prevDepthMask);
            if (prevCull) glEnable(GL_CULL_FACE); else glDisable(GL_CULL_FACE);
            glCullFace(prevCullMode);
            glFrontFace(prevFront);
            if (prevBlend) glEnable(GL_BLEND); else glDisable(GL_BLEND);
            glBlendEquationSeparate(prevEqRgb, prevEqAlpha);
            glBlendFuncSeparate(prevSrcRgb, prevDstRgb, prevSrcAlpha, prevDstAlpha);
        }
    }

    private static int pushVertex(float[] out, int o, Vec worldPos, Vec eye, Vec n,
                                  float u, float v, float r, float g, float b, float a, int light) {
        out[o++] = (float) (worldPos.x() - eye.x());
        out[o++] = (float) (worldPos.y() - eye.y());
        out[o++] = (float) (worldPos.z() - eye.z());
        out[o++] = (float) n.x();
        out[o++] = (float) n.y();
        out[o++] = (float) n.z();
        out[o++] = u;
        out[o++] = v;
        out[o++] = r;
        out[o++] = g;
        out[o++] = b;
        out[o++] = a;
        out[o++] = LightTexture.block(light) / 15f;
        out[o++] = LightTexture.sky(light) / 15f;
        return o;
    }

    private static void clearVanillaBatches() {
        for (var vb : VANILLA_BATCHES.values()) {
            if (vb.vbo != null) vb.vbo.close();
        }
        VANILLA_BATCHES.clear();
    }

    private static void evictStaleVanillaBatches(RendererBackend.Snapshot scene) {
        if (VANILLA_BATCHES.isEmpty()) return;
        var it = VANILLA_BATCHES.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            var sec = scene.sections().get(e.getKey().group());
            if (sec == null || sec != e.getValue().section) {
                if (e.getValue().vbo != null) e.getValue().vbo.close();
                it.remove();
            }
        }
    }

    private static boolean extractFrustumPlanes(Matrix4f projection, Matrix4f modelView, float[] out) {
        if (projection == null || modelView == null) return false;
        projection.mul(modelView, SCRATCH_CLIP);
        float m00 = SCRATCH_CLIP.m00(), m01 = SCRATCH_CLIP.m01(), m02 = SCRATCH_CLIP.m02(), m03 = SCRATCH_CLIP.m03();
        float m10 = SCRATCH_CLIP.m10(), m11 = SCRATCH_CLIP.m11(), m12 = SCRATCH_CLIP.m12(), m13 = SCRATCH_CLIP.m13();
        float m20 = SCRATCH_CLIP.m20(), m21 = SCRATCH_CLIP.m21(), m22 = SCRATCH_CLIP.m22(), m23 = SCRATCH_CLIP.m23();
        float m30 = SCRATCH_CLIP.m30(), m31 = SCRATCH_CLIP.m31(), m32 = SCRATCH_CLIP.m32(), m33 = SCRATCH_CLIP.m33();
        // Rows of clip matrix M (column-major JOML): row r = (m0r, m1r, m2r, m3r)
        // Left: row3 + row0
        storePlane(out, 0,  m03 + m00, m13 + m10, m23 + m20, m33 + m30);
        // Right: row3 - row0
        storePlane(out, 4,  m03 - m00, m13 - m10, m23 - m20, m33 - m30);
        // Bottom: row3 + row1
        storePlane(out, 8,  m03 + m01, m13 + m11, m23 + m21, m33 + m31);
        // Top: row3 - row1
        storePlane(out, 12, m03 - m01, m13 - m11, m23 - m21, m33 - m31);
        // Near: row3 + row2
        storePlane(out, 16, m03 + m02, m13 + m12, m23 + m22, m33 + m32);
        // Far: row3 - row2
        storePlane(out, 20, m03 - m02, m13 - m12, m23 - m22, m33 - m32);
        return true;
    }

    private static void storePlane(float[] out, int off, float a, float b, float c, float d) {
        float len = (float) Math.sqrt(a * a + b * b + c * c);
        if (len > 1e-6f) {
            float inv = 1f / len;
            out[off] = a * inv;
            out[off + 1] = b * inv;
            out[off + 2] = c * inv;
            out[off + 3] = d * inv;
        } else {
            out[off] = out[off + 1] = out[off + 2] = 0f;
            out[off + 3] = 1f;
        }
    }

    private static boolean sphereInFrustum(float[] planes, float cx, float cy, float cz, float radius) {
        for (int i = 0; i < 24; i += 4) {
            if (planes[i] * cx + planes[i + 1] * cy + planes[i + 2] * cz + planes[i + 3] < -radius) {
                return false;
            }
        }
        return true;
    }

    private static double poseDistSq(Pose a, Pose b) {
        if (a == null || b == null) return Double.POSITIVE_INFINITY;
        Vec ta = a.translation(), tb = b.translation();
        double dx = ta.x() - tb.x(), dy = ta.y() - tb.y(), dz = ta.z() - tb.z();
        return dx * dx + dy * dy + dz * dz;
    }

    private static int quantizeRotation(Pose p) {
        // Quantize quaternion into ~15-degree buckets (zero allocations)
        int qx = (int) Math.round(p.x() * 12.0);
        int qy = (int) Math.round(p.y() * 12.0);
        int qz = (int) Math.round(p.z() * 12.0);
        int qw = (int) Math.round(p.w() * 12.0);
        if (qw < 0) { qx = -qx; qy = -qy; qz = -qz; qw = -qw; }
        return ((qx & 0xFF) << 24) | ((qy & 0xFF) << 16) | ((qz & 0xFF) << 8) | (qw & 0xFF);
    }

    private static void sampleLightGrid(ClientLevel world,
                                        double wMinX, double wMinY, double wMinZ,
                                        double wMaxX, double wMaxY, double wMaxZ) {
        lightGridValid = false;
        if (world == null) return;
        int x0 = (int) Math.floor(wMinX - 0.65);
        int y0 = (int) Math.floor(wMinY - 0.65);
        int z0 = (int) Math.floor(wMinZ - 0.65);
        int x1 = (int) Math.floor(wMaxX + 0.65) + 1;
        int y1 = (int) Math.floor(wMaxY + 0.65) + 1;
        int z1 = (int) Math.floor(wMaxZ + 0.65) + 1;
        int sx = x1 - x0 + 1, sy = y1 - y0 + 1, sz = z1 - z0 + 1;
        long total = (long) sx * sy * sz;
        if (sx <= 0 || sy <= 0 || sz <= 0 || total > 32768L) return;
        int size = (int) total;
        if (lightGridScratch.length < size) {
            lightGridScratch = new int[Math.max(size, lightGridScratch.length * 2)];
        }
        lightGridX0 = x0; lightGridY0 = y0; lightGridZ0 = z0;
        lightGridSx = sx; lightGridSy = sy; lightGridSz = sz;
        int idx = 0;
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    lightGridScratch[idx++] = LevelRenderer.getLightColor(world, VANILLA_PROBE.set(x, y, z));
                }
            }
        }
        lightGridValid = true;
    }

    private static int trilinearLightFast(ClientLevel world, double x, double y, double z, double energy) {
        if (lightGridValid) {
            double gx = x - 0.5, gy = y - 0.5, gz = z - 0.5;
            int bx = (int) Math.floor(gx), by = (int) Math.floor(gy), bz = (int) Math.floor(gz);
            int ix = bx - lightGridX0, iy = by - lightGridY0, iz = bz - lightGridZ0;
            if (ix >= 0 && ix + 1 < lightGridSx && iy >= 0 && iy + 1 < lightGridSy && iz >= 0 && iz + 1 < lightGridSz) {
                double fx = gx - bx, fy = gy - by, fz = gz - bz;
                int strideZ = lightGridSx;
                int strideY = lightGridSx * lightGridSz;
                int base = iy * strideY + iz * strideZ + ix;
                int l000 = lightGridScratch[base];
                int l100 = lightGridScratch[base + 1];
                int l001 = lightGridScratch[base + strideZ];
                int l101 = lightGridScratch[base + strideZ + 1];
                int l010 = lightGridScratch[base + strideY];
                int l110 = lightGridScratch[base + strideY + 1];
                int l011 = lightGridScratch[base + strideY + strideZ];
                int l111 = lightGridScratch[base + strideY + strideZ + 1];
                if (l000 == l100 && l000 == l001 && l000 == l101
                        && l000 == l010 && l000 == l110 && l000 == l011 && l000 == l111) {
                    if (energy <= 0.0) return l000;
                    return LightTexture.pack(Math.max(LightTexture.block(l000), (int) (15 * Math.min(1, energy))),
                            LightTexture.sky(l000));
                }
                double w0x = 1.0 - fx, w0y = 1.0 - fy, w0z = 1.0 - fz;
                double w000 = w0x * w0y * w0z, w100 = fx * w0y * w0z;
                double w001 = w0x * w0y * fz,  w101 = fx * w0y * fz;
                double w010 = w0x * fy  * w0z, w110 = fx * fy  * w0z;
                double w011 = w0x * fy  * fz,  w111 = fx * fy  * fz;
                double block = (l000 & 65535) * w000 + (l100 & 65535) * w100
                        + (l001 & 65535) * w001 + (l101 & 65535) * w101
                        + (l010 & 65535) * w010 + (l110 & 65535) * w110
                        + (l011 & 65535) * w011 + (l111 & 65535) * w111;
                double sky = (l000 >>> 16) * w000 + (l100 >>> 16) * w100
                        + (l001 >>> 16) * w001 + (l101 >>> 16) * w101
                        + (l010 >>> 16) * w010 + (l110 >>> 16) * w110
                        + (l011 >>> 16) * w011 + (l111 >>> 16) * w111;
                int light = (int) Math.round(block) | ((int) Math.round(sky) << 16);
                if (energy > 0.0) {
                    light = LightTexture.pack(Math.max(LightTexture.block(light), (int) (15 * Math.min(1, energy))),
                            LightTexture.sky(light));
                }
                return light;
            }
        }
        return trilinearLightAt(world, VANILLA_LIGHT_CACHE, VANILLA_PROBE, x, y, z, energy);
    }

    private static boolean sameVertex(CompiledMesh.Vertex a, CompiledMesh.Vertex b) {
        Vec pa = a.pos(), pb = b.pos();
        double dx = pa.x() - pb.x(), dy = pa.y() - pb.y(), dz = pa.z() - pb.z();
        if (dx * dx + dy * dy + dz * dz > 1e-8) return false;
        if (Math.abs(a.u() - b.u()) > 1e-5 || Math.abs(a.v() - b.v()) > 1e-5) return false;
        Vec na = a.normal(), nb = b.normal();
        return na.x() * nb.x() + na.y() * nb.y() + na.z() * nb.z() > 0.999;
    }

    private static boolean canMergeCompiledQuad(CompiledMesh.Tri t0, CompiledMesh.Tri t1) {
        return t0.argb() == t1.argb()
                && t0.translucent() == t1.translucent()
                && sameVertex(t0.a(), t1.a())
                && sameVertex(t0.c(), t1.b());
    }

    private static boolean appendSubmeshQuads(BufferBuilder builder, long group, RendererBackend.Section section,
                                              RendererBackend.Submesh mesh, Pose pose,
                                              RendererBackend.Snapshot scene, ClientLevel world,
                                              double originX, double originY, double originZ,
                                              boolean shadow, boolean useBlockFormat,
                                              double[] bounds) {
        CompiledMesh compiled = section.compiled();
        var tris = scene.triangles(group);
        boolean useCompiled = compiled != null && !compiled.isEmpty() && compiled.triangles().size() == tris.size();
        int triCount = mesh.end() - mesh.start();
        if (triCount <= 0) return false;

        boolean unrotated = pose.x() == 0.0 && pose.y() == 0.0 && pose.z() == 0.0;
        double r00 = 1, r10 = 0, r20 = 0, r01 = 0, r11 = 1, r21 = 0, r02 = 0, r12 = 0, r22 = 1;
        if (!unrotated) {
            poseRotationMatrix(pose, MAT_GROUP_ROT);
            r00 = MAT_GROUP_ROT[0]; r10 = MAT_GROUP_ROT[1]; r20 = MAT_GROUP_ROT[2];
            r01 = MAT_GROUP_ROT[3]; r11 = MAT_GROUP_ROT[4]; r21 = MAT_GROUP_ROT[5];
            r02 = MAT_GROUP_ROT[6]; r12 = MAT_GROUP_ROT[7]; r22 = MAT_GROUP_ROT[8];
        }
        Vec pt = pose.translation();
        double tx = pt.x(), ty = pt.y(), tz = pt.z();

        double minX = bounds[0], minY = bounds[1], minZ = bounds[2];
        double maxX = bounds[3], maxY = bounds[4], maxZ = bounds[5];
        boolean anyNonZeroLight = false;

        int argb = useCompiled ? mesh.argb()
                : ((mesh.material().equals("translucent") ? 100 : 255) << 24) | (group == 1 ? 0x337d96 : 0xa4a09a);
        var lighting = engine().lighting();

        for (int i = mesh.start(); i < mesh.end(); i++) {
            double energy = shadow ? 0.0 : lighting.energy(group, i);
            int color = energy > 0.0
                    ? shade(argb & 0x00FFFFFF, energy, (argb >>> 24) & 255)
                    : argb;
            if (useCompiled) {
                var ct = compiled.triangles().get(i);
                var va = ct.a(); var vb = ct.b(); var vc = ct.c();
                CompiledMesh.Vertex vd = null;
                if (i + 1 < mesh.end()) {
                    var next = compiled.triangles().get(i + 1);
                    if (canMergeCompiledQuad(ct, next)) {
                        double nextEnergy = shadow ? 0.0 : lighting.energy(group, i + 1);
                        if (nextEnergy == energy) {
                            vd = next.c();
                            i++;
                        }
                    }
                }
                Vec pa = va.pos(), pb = vb.pos(), pc = vc.pos();
                Vec na = va.normal(), nb = vb.normal(), nc = vc.normal();
                double ax = pa.x() - originX, ay = pa.y() - originY, az = pa.z() - originZ;
                double bx = pb.x() - originX, by = pb.y() - originY, bz = pb.z() - originZ;
                double cx = pc.x() - originX, cy = pc.y() - originY, cz = pc.z() - originZ;
                if (ax < minX) minX = ax; if (ax > maxX) maxX = ax;
                if (ay < minY) minY = ay; if (ay > maxY) maxY = ay;
                if (az < minZ) minZ = az; if (az > maxZ) maxZ = az;
                if (bx < minX) minX = bx; if (bx > maxX) maxX = bx;
                if (by < minY) minY = by; if (by > maxY) maxY = by;
                if (bz < minZ) minZ = bz; if (bz > maxZ) maxZ = bz;
                if (cx < minX) minX = cx; if (cx > maxX) maxX = cx;
                if (cy < minY) minY = cy; if (cy > maxY) maxY = cy;
                if (cz < minZ) minZ = cz; if (cz > maxZ) maxZ = cz;

                int lightA, lightB, lightC, lightD;
                if (shadow) {
                    lightA = lightB = lightC = lightD = LightTexture.FULL_BRIGHT;
                    anyNonZeroLight = true;
                } else if (unrotated) {
                    lightA = trilinearLightFast(world,
                            pa.x() + tx + na.x() * 0.12, pa.y() + ty + na.y() * 0.12, pa.z() + tz + na.z() * 0.12, energy);
                    lightB = trilinearLightFast(world,
                            pb.x() + tx + nb.x() * 0.12, pb.y() + ty + nb.y() * 0.12, pb.z() + tz + nb.z() * 0.12, energy);
                    lightC = trilinearLightFast(world,
                            pc.x() + tx + nc.x() * 0.12, pc.y() + ty + nc.y() * 0.12, pc.z() + tz + nc.z() * 0.12, energy);
                    if (vd != null) {
                        Vec pd = vd.pos(), nd = vd.normal();
                        lightD = trilinearLightFast(world,
                                pd.x() + tx + nd.x() * 0.12, pd.y() + ty + nd.y() * 0.12, pd.z() + tz + nd.z() * 0.12, energy);
                    } else {
                        lightD = lightC;
                    }
                    if ((lightA | lightB | lightC | lightD) != 0) anyNonZeroLight = true;
                } else {
                    lightA = samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22, tx, ty, tz, pa, na, energy);
                    lightB = samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22, tx, ty, tz, pb, nb, energy);
                    lightC = samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22, tx, ty, tz, pc, nc, energy);
                    if (vd != null) {
                        lightD = samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22, tx, ty, tz, vd.pos(), vd.normal(), energy);
                    } else {
                        lightD = lightC;
                    }
                    if ((lightA | lightB | lightC | lightD) != 0) anyNonZeroLight = true;
                }
                emitLocalVertex(builder, (float) ax, (float) ay, (float) az, na, color, (float) va.u(), (float) va.v(), lightA, useBlockFormat);
                emitLocalVertex(builder, (float) bx, (float) by, (float) bz, nb, color, (float) vb.u(), (float) vb.v(), lightB, useBlockFormat);
                emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, nc, color, (float) vc.u(), (float) vc.v(), lightC, useBlockFormat);
                if (vd != null) {
                    Vec pd = vd.pos();
                    double dx = pd.x() - originX, dy = pd.y() - originY, dz = pd.z() - originZ;
                    if (dx < minX) minX = dx; if (dx > maxX) maxX = dx;
                    if (dy < minY) minY = dy; if (dy > maxY) maxY = dy;
                    if (dz < minZ) minZ = dz; if (dz > maxZ) maxZ = dz;
                    emitLocalVertex(builder, (float) dx, (float) dy, (float) dz, vd.normal(), color, (float) vd.u(), (float) vd.v(), lightD, useBlockFormat);
                } else {
                    emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, nc, color, (float) vc.u(), (float) vc.v(), lightC, useBlockFormat);
                }
            } else {
                var lt = tris.get(i);
                Vec pa = lt.a(), pb = lt.b(), pc = lt.c();
                Vec n = pb.minus(pa).cross(pc.minus(pa));
                double len = Math.sqrt(n.dot(n));
                if (len <= 1e-12) continue;
                n = n.times(1.0 / len);
                double ax = pa.x() - originX, ay = pa.y() - originY, az = pa.z() - originZ;
                double bx = pb.x() - originX, by = pb.y() - originY, bz = pb.z() - originZ;
                double cx = pc.x() - originX, cy = pc.y() - originY, cz = pc.z() - originZ;
                if (ax < minX) minX = ax; if (ax > maxX) maxX = ax;
                if (ay < minY) minY = ay; if (ay > maxY) maxY = ay;
                if (az < minZ) minZ = az; if (az > maxZ) maxZ = az;
                if (bx < minX) minX = bx; if (bx > maxX) maxX = bx;
                if (by < minY) minY = by; if (by > maxY) maxY = by;
                if (bz < minZ) minZ = bz; if (bz > maxZ) maxZ = bz;
                if (cx < minX) minX = cx; if (cx > maxX) maxX = cx;
                if (cy < minY) minY = cy; if (cy > maxY) maxY = cy;
                if (cz < minZ) minZ = cz; if (cz > maxZ) maxZ = cz;
                int light = shadow ? LightTexture.FULL_BRIGHT
                        : samplePoseLight(world, r00, r10, r20, r01, r11, r21, r02, r12, r22, tx, ty, tz, pa, n, energy);
                if (light != 0) anyNonZeroLight = true;
                emitLocalVertex(builder, (float) ax, (float) ay, (float) az, n, color, 0f, 0f, light, useBlockFormat);
                emitLocalVertex(builder, (float) bx, (float) by, (float) bz, n, color, 1f, 0f, light, useBlockFormat);
                emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, n, color, 1f, 1f, light, useBlockFormat);
                emitLocalVertex(builder, (float) cx, (float) cy, (float) cz, n, color, 1f, 1f, light, useBlockFormat);
            }
        }
        bounds[0] = minX; bounds[1] = minY; bounds[2] = minZ;
        bounds[3] = maxX; bounds[4] = maxY; bounds[5] = maxZ;
        return !shadow && !anyNonZeroLight;
    }

    private static int probeWorldLight(ClientLevel world, Vec w) {
        return LevelRenderer.getLightColor(world, VANILLA_PROBE.set(
                (int) Math.floor(w.x()), (int) Math.floor(w.y()), (int) Math.floor(w.z())));
    }

    private static VanillaBatch buildOrGetVanillaBatch(long group, RendererBackend.Section section,
                                                       RendererBackend.Submesh mesh, Pose pose,
                                                       RendererBackend.Snapshot scene, ClientLevel world,
                                                       boolean shadow, boolean useBlockFormat) {
        var key = new VanillaBatchKey(group, mesh.start(), mesh.material(), shadow, useBlockFormat);
        VanillaBatch batch = VANILLA_BATCHES.get(key);
        long nowTick = world != null ? world.getGameTime() : 0L;
        boolean staticWorld = section.revision().host() instanceof StructureRevision.SurfaceHostId.World
                && pose.x() == 0.0 && pose.y() == 0.0 && pose.z() == 0.0;

        long secRev;
        int bx = 0, by = 0, bz = 0, yawBucket = 0;
        if (staticWorld) {
            var cell = ((StructureRevision.SurfaceHostId.World) section.revision().host()).cell();
            secRev = ClientRenderState.sectionLightRevision(cell.x(), cell.y(), cell.z());
        } else {
            Vec pt = pose.translation();
            bx = (int) Math.floor(pt.x());
            by = (int) Math.floor(pt.y());
            bz = (int) Math.floor(pt.z());
            yawBucket = quantizeRotation(pose);
            secRev = ClientRenderState.sectionLightRevision(bx >> 4, by >> 4, bz >> 4);
        }

        if (batch != null && batch.section == section) {
            if (shadow) {
                return batch;
            }
            boolean retryAllZero = batch.allZeroLight && batch.zeroRetries < 20 && nowTick != batch.bakedTick;
            if (staticWorld) {
                if (!retryAllZero && batch.bakedSectionRev == secRev) {
                    return batch;
                }
            } else {
                if (!retryAllZero
                        && batch.bakedSectionRev == secRev
                        && batch.bakedBlockX == bx && batch.bakedBlockY == by && batch.bakedBlockZ == bz
                        && batch.bakedYawBucket == yawBucket) {
                    return batch;
                }
                if (!retryAllZero && batch.hasBounds && world != null && poseDistSq(batch.bakedPose, pose) < 64.0) {
                    double ox = batch.localOrigin.x(), oy = batch.localOrigin.y(), oz = batch.localOrigin.z();
                    int p0 = probeWorldLight(world, pose.apply(new Vec(ox + batch.minX, oy + batch.centerY, oz + batch.minZ)));
                    int p1 = probeWorldLight(world, pose.apply(new Vec(ox + batch.centerX, oy + batch.centerY, oz + batch.centerZ)));
                    int p2 = probeWorldLight(world, pose.apply(new Vec(ox + batch.maxX, oy + batch.centerY, oz + batch.maxZ)));
                    if (p0 == batch.probe0 && p1 == batch.probe1 && p2 == batch.probe2) {
                        batch.bakedBlockX = bx; batch.bakedBlockY = by; batch.bakedBlockZ = bz;
                        batch.bakedYawBucket = yawBucket;
                        batch.bakedSectionRev = secRev;
                        return batch;
                    }
                }
            }
        }

        CompiledMesh compiled = section.compiled();
        var tris = scene.triangles(group);
        boolean useCompiled = compiled != null && !compiled.isEmpty() && compiled.triangles().size() == tris.size();
        int triCount = mesh.end() - mesh.start();
        if (batch == null) {
            batch = new VanillaBatch();
            VANILLA_BATCHES.put(key, batch);
        }
        boolean sameGeo = batch.section == section;
        batch.section = section;
        batch.bakedTick = nowTick;
        batch.bakedSectionRev = secRev;
        batch.bakedBlockX = bx; batch.bakedBlockY = by; batch.bakedBlockZ = bz;
        batch.bakedYawBucket = yawBucket;
        batch.bakedPose = pose;

        if (triCount <= 0) {
            batch.empty = true;
            return batch;
        }

        Vec pFirst = useCompiled ? compiled.triangles().get(mesh.start()).a().pos() : tris.get(mesh.start()).a();
        Vec localOrigin = new Vec(Math.floor(pFirst.x()), Math.floor(pFirst.y()), Math.floor(pFirst.z()));
        double[] bounds = {
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY
        };
        if (!shadow && batch.hasBounds && world != null) {
            double ox = localOrigin.x(), oy = localOrigin.y(), oz = localOrigin.z();
            double[] wb = transformAabb(pose,
                    ox + batch.minX, oy + batch.minY, oz + batch.minZ,
                    ox + batch.maxX, oy + batch.maxY, oz + batch.maxZ);
            sampleLightGrid(world, wb[0], wb[1], wb[2], wb[3], wb[4], wb[5]);
        } else {
            lightGridValid = false;
        }
        boolean allZeroLight;
        int estBytes = Math.max(4096, triCount * 2 * (useBlockFormat ? 32 : 36));
        try (var mem = new ByteBufferBuilder(estBytes)) {
            var builder = new BufferBuilder(mem, VertexFormat.Mode.QUADS,
                    useBlockFormat ? DefaultVertexFormat.BLOCK : DefaultVertexFormat.NEW_ENTITY);
            allZeroLight = appendSubmeshQuads(builder, group, section, mesh, pose, scene, world,
                    localOrigin.x(), localOrigin.y(), localOrigin.z(), shadow, useBlockFormat, bounds);
            MeshData meshData = builder.build();
            if (meshData == null) {
                batch.empty = true;
            } else {
                if (batch.vbo == null) batch.vbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
                batch.vbo.bind();
                batch.vbo.upload(meshData);
                VertexBuffer.unbind();
                batch.empty = false;
            }
        } finally {
            lightGridValid = false;
        }
        batch.localOrigin = localOrigin;
        if (bounds[0] <= bounds[3]) {
            batch.minX = (float) bounds[0]; batch.minY = (float) bounds[1]; batch.minZ = (float) bounds[2];
            batch.maxX = (float) bounds[3]; batch.maxY = (float) bounds[4]; batch.maxZ = (float) bounds[5];
            batch.hasBounds = true;
            batch.centerX = (float) ((bounds[0] + bounds[3]) * 0.5);
            batch.centerY = (float) ((bounds[1] + bounds[4]) * 0.5);
            batch.centerZ = (float) ((bounds[2] + bounds[5]) * 0.5);
            double hx = (bounds[3] - bounds[0]) * 0.5, hy = (bounds[4] - bounds[1]) * 0.5, hz = (bounds[5] - bounds[2]) * 0.5;
            batch.radius = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
        } else {
            batch.hasBounds = false;
            batch.centerX = batch.centerY = batch.centerZ = 0f;
            batch.radius = 0f;
        }
        if (!shadow && !staticWorld && batch.hasBounds && world != null) {
            double ox = localOrigin.x(), oy = localOrigin.y(), oz = localOrigin.z();
            batch.probe0 = probeWorldLight(world, pose.apply(new Vec(ox + batch.minX, oy + batch.centerY, oz + batch.minZ)));
            batch.probe1 = probeWorldLight(world, pose.apply(new Vec(ox + batch.centerX, oy + batch.centerY, oz + batch.centerZ)));
            batch.probe2 = probeWorldLight(world, pose.apply(new Vec(ox + batch.maxX, oy + batch.centerY, oz + batch.maxZ)));
        }
        batch.allZeroLight = allZeroLight;
        batch.zeroRetries = allZeroLight ? (sameGeo ? batch.zeroRetries + 1 : 1) : 0;
        return batch;
    }

    private static final double[] SCRATCH_WORLD_AABB = new double[6];

    private static double[] transformAabb(Pose pose,
                                          double minX, double minY, double minZ,
                                          double maxX, double maxY, double maxZ) {
        poseRotationMatrix(pose, MAT_GROUP_ROT);
        double r00 = MAT_GROUP_ROT[0], r10 = MAT_GROUP_ROT[1], r20 = MAT_GROUP_ROT[2];
        double r01 = MAT_GROUP_ROT[3], r11 = MAT_GROUP_ROT[4], r21 = MAT_GROUP_ROT[5];
        double r02 = MAT_GROUP_ROT[6], r12 = MAT_GROUP_ROT[7], r22 = MAT_GROUP_ROT[8];
        Vec t = pose.translation();
        double wMinX = t.x(), wMaxX = t.x();
        double wMinY = t.y(), wMaxY = t.y();
        double wMinZ = t.z(), wMaxZ = t.z();
        // Arvo's exact rotated AABB transform (zero allocations)
        double a, b;
        a = r00 * minX; b = r00 * maxX; if (a < b) { wMinX += a; wMaxX += b; } else { wMinX += b; wMaxX += a; }
        a = r01 * minY; b = r01 * maxY; if (a < b) { wMinX += a; wMaxX += b; } else { wMinX += b; wMaxX += a; }
        a = r02 * minZ; b = r02 * maxZ; if (a < b) { wMinX += a; wMaxX += b; } else { wMinX += b; wMaxX += a; }
        a = r10 * minX; b = r10 * maxX; if (a < b) { wMinY += a; wMaxY += b; } else { wMinY += b; wMaxY += a; }
        a = r11 * minY; b = r11 * maxY; if (a < b) { wMinY += a; wMaxY += b; } else { wMinY += b; wMaxY += a; }
        a = r12 * minZ; b = r12 * maxZ; if (a < b) { wMinY += a; wMaxY += b; } else { wMinY += b; wMaxY += a; }
        a = r20 * minX; b = r20 * maxX; if (a < b) { wMinZ += a; wMaxZ += b; } else { wMinZ += b; wMaxZ += a; }
        a = r21 * minY; b = r21 * maxY; if (a < b) { wMinZ += a; wMaxZ += b; } else { wMinZ += b; wMaxZ += a; }
        a = r22 * minZ; b = r22 * maxZ; if (a < b) { wMinZ += a; wMaxZ += b; } else { wMinZ += b; wMaxZ += a; }
        SCRATCH_WORLD_AABB[0] = wMinX; SCRATCH_WORLD_AABB[1] = wMinY; SCRATCH_WORLD_AABB[2] = wMinZ;
        SCRATCH_WORLD_AABB[3] = wMaxX; SCRATCH_WORLD_AABB[4] = wMaxY; SCRATCH_WORLD_AABB[5] = wMaxZ;
        return SCRATCH_WORLD_AABB;
    }

    private static int samplePoseLight(ClientLevel world,
                                       double r00, double r10, double r20,
                                       double r01, double r11, double r21,
                                       double r02, double r12, double r22,
                                       double tx, double ty, double tz,
                                       Vec p, Vec n, double energy) {
        double wx = r00 * p.x() + r01 * p.y() + r02 * p.z() + tx;
        double wy = r10 * p.x() + r11 * p.y() + r12 * p.z() + ty;
        double wz = r20 * p.x() + r21 * p.y() + r22 * p.z() + tz;
        double wnx = r00 * n.x() + r01 * n.y() + r02 * n.z();
        double wny = r10 * n.x() + r11 * n.y() + r12 * n.z();
        double wnz = r20 * n.x() + r21 * n.y() + r22 * n.z();
        return trilinearLightFast(world,
                wx + wnx * 0.12, wy + wny * 0.12, wz + wnz * 0.12, energy);
    }

    private static void emitLocalVertex(BufferBuilder c, float x, float y, float z, Vec n,
                                        int color, float u, float v, int light, boolean blockFormat) {
        var vc = c.addVertex(x, y, z).setColor(color).setUv(u, v);
        if (!blockFormat) vc.setOverlay(OverlayTexture.NO_OVERLAY);
        vc.setLight(light).setNormal((float) n.x(), (float) n.y(), (float) n.z());
    }

    private static RenderType renderTypeFor(Pass layer, ResourceLocation texLoc, boolean useBlockFormat) {
        if (useBlockFormat) {
            return switch (layer) {
                case CUTOUT, SHADOW_CUTOUT -> RenderType.cutoutMipped();
                case TRANSLUCENT, SHADOW_TRANSLUCENT -> RenderType.translucent();
                default -> RenderType.solid();
            };
        }
        return switch (layer) {
            case CUTOUT, SHADOW_CUTOUT -> RenderType.entityCutoutNoCull(texLoc);
            case TRANSLUCENT, SHADOW_TRANSLUCENT -> RenderType.entityTranslucent(texLoc);
            default -> RenderType.entitySolid(texLoc);
        };
    }

    private static void drawVanilla(Object view, Pass pass, RendererBackend.Snapshot scene, Camera camera,
                                    Matrix4f modelView, Matrix4f projection) {
        var pos = camera.getPosition();
        Vec eye = new Vec(pos.x, pos.y, pos.z);
        var world = Minecraft.getInstance().level;
        boolean shadow = pass.name().startsWith("SHADOW_");
        long frame = engine().route().frameId();
        String fmtKey = engine().route().tier().name() + ":" + ClientRenderState.pack;
        if (!fmtKey.equals(lastVanillaFormatKey)) {
            clearVanillaBatches();
            lastVanillaFormatKey = fmtKey;
        }
        if (vanillaLightCacheFrame != frame) {
            vanillaLightCacheFrame = frame;
            VANILLA_LIGHT_CACHE.clear();
        }
        if (pass == Pass.SOLID) evictStaleVanillaBatches(scene);

        Matrix4f activeProj = projection != null ? projection : RenderSystem.getProjectionMatrix();
        boolean[] frustumReady = {false};
        boolean[] hasFrustum = {false};

        Map<RenderType, List<PreparedVanillaDraw>> drawsByType = null;
        boolean[] needEntityLight = {false};

        for (var entry : scene.sections().entrySet()) {
            long group = entry.getKey();
            Pose pose = scene.world().get(group);
            if (pose == null) continue;
            var section = entry.getValue();
            for (var mesh : section.submeshes()) {
                Pass layer = layer(mesh, shadow);
                if (layer != pass || mesh.start() == mesh.end()) continue;
                var key = new Key(view, pass, group, new SubmeshTag(mesh.material(), mesh.start()));
                engine().ownership().assignDefault(key, Owner.HEXIE);
                var draws = drawsByType;
                if (draws == null) {
                    draws = new LinkedHashMap<>();
                    drawsByType = draws;
                }
                final var targetDraws = draws;
                engine().ownership().submit(key, Owner.HEXIE, () -> {
                    if (!frustumReady[0]) {
                        frustumReady[0] = true;
                        hasFrustum[0] = extractFrustumPlanes(activeProj, modelView, FRUSTUM_PLANES);
                    }
                    ResourceLocation texLoc = resolveTexture(mesh.material(), layer);
                    boolean useBlockFormat = InventoryMenu.BLOCK_ATLAS.equals(texLoc);
                    VanillaBatch batch = buildOrGetVanillaBatch(group, section, mesh, pose, scene, world, shadow, useBlockFormat);
                    if (batch.empty || batch.vbo == null) return;

                    if (hasFrustum[0]) {
                        Vec worldCenter = pose.apply(new Vec(batch.localOrigin.x() + batch.centerX,
                                batch.localOrigin.y() + batch.centerY,
                                batch.localOrigin.z() + batch.centerZ));
                        float rcx = (float) (worldCenter.x() - eye.x());
                        float rcy = (float) (worldCenter.y() - eye.y());
                        float rcz = (float) (worldCenter.z() - eye.z());
                        if (!sphereInFrustum(FRUSTUM_PLANES, rcx, rcy, rcz, batch.radius + 1.5f)) {
                            return;
                        }
                    }

                    if (!useBlockFormat && !shadow && pass != Pass.TRANSLUCENT) {
                        needEntityLight[0] = true;
                    }
                    RenderType type = renderTypeFor(layer, texLoc, useBlockFormat);
                    targetDraws.computeIfAbsent(type, k -> new ArrayList<>())
                            .add(new PreparedVanillaDraw(batch.vbo, batch.localOrigin, pose));
                });
            }
        }

        if (drawsByType != null && !drawsByType.isEmpty()) {
            if (needEntityLight[0] && world != null) {
                if (world.effects().constantAmbientLight()) Lighting.setupNetherLevel();
                else Lighting.setupLevel();
            }
            boolean forceNoCull = (pass == Pass.CUTOUT || pass == Pass.SHADOW_CUTOUT);
            var window = Minecraft.getInstance().getWindow();
            for (var e : drawsByType.entrySet()) {
                RenderType type = e.getKey();
                List<PreparedVanillaDraw> list = e.getValue();
                type.setupRenderState();
                if (forceNoCull) RenderSystem.disableCull();
                try {
                    ShaderInstance shader = RenderSystem.getShader();
                    if (shader != null) {
                        // Single shader.apply() + single shader.clear() per RenderType: eliminates per-draw
                        // Iris FBO ping-pong, sampler rebinds, CustomUniforms push, and projection matrix inversions!
                        shader.setDefaultUniforms(VertexFormat.Mode.QUADS, modelView, activeProj, window);
                        Uniform rawChunkOffset = shader.CHUNK_OFFSET;
                        Uniform uChunkOffset = (rawChunkOffset != null && rawChunkOffset.getLocation() >= 0) ? rawChunkOffset : null;
                        if (uChunkOffset != null) uChunkOffset.set(0f, 0f, 0f);
                        shader.apply();
                        try {
                            Uniform rawMV = shader.MODEL_VIEW_MATRIX;
                            Uniform uModelView = (rawMV != null && rawMV.getLocation() >= 0) ? rawMV : null;
                            Uniform rawInv = shader.getUniform("ModelViewMatInverse");
                            Uniform uModelViewInv = (rawInv != null && rawInv.getLocation() >= 0) ? rawInv : null;
                            Uniform rawNrm = shader.getUniform("NormalMat");
                            Uniform uNormalMat = (rawNrm != null && rawNrm.getLocation() >= 0) ? rawNrm : null;

                            boolean mvDirty = false;
                            boolean chunkOffsetDirty = false;
                            boolean baseInvReady = false;
                            boolean baseNormalReady = false;

                            for (var d : list) {
                                boolean rotated = d.pose.x() != 0.0 || d.pose.y() != 0.0 || d.pose.z() != 0.0;
                                Vec worldOrigin = d.pose == Pose.IDENTITY ? d.localOrigin : d.pose.apply(d.localOrigin);
                                float dx = (float) (worldOrigin.x() - eye.x());
                                float dy = (float) (worldOrigin.y() - eye.y());
                                float dz = (float) (worldOrigin.z() - eye.z());

                                if (!rotated && uChunkOffset != null) {
                                    if (mvDirty) {
                                        if (uModelView != null) {
                                            uModelView.set(modelView);
                                            uModelView.upload();
                                        }
                                        if (uModelViewInv != null) {
                                            if (!baseInvReady) {
                                                modelView.invert(SCRATCH_BASE_INV);
                                                baseInvReady = true;
                                            }
                                            uModelViewInv.set(SCRATCH_BASE_INV);
                                            uModelViewInv.upload();
                                        }
                                        if (uNormalMat != null) {
                                            if (!baseNormalReady) {
                                                SCRATCH_BASE_NORMAL.set(modelView).invert().transpose();
                                                baseNormalReady = true;
                                            }
                                            uNormalMat.set(SCRATCH_BASE_NORMAL);
                                            uNormalMat.upload();
                                        }
                                        mvDirty = false;
                                    }
                                    uChunkOffset.set(dx, dy, dz);
                                    uChunkOffset.upload();
                                    chunkOffsetDirty = true;
                                } else {
                                    if (chunkOffsetDirty && uChunkOffset != null) {
                                        uChunkOffset.set(0f, 0f, 0f);
                                        uChunkOffset.upload();
                                        chunkOffsetDirty = false;
                                    }
                                    SCRATCH_MV.set(modelView);
                                    SCRATCH_MV.translate(dx, dy, dz);
                                    if (rotated) {
                                        SCRATCH_QUAT.set((float) d.pose.x(), (float) d.pose.y(), (float) d.pose.z(), (float) d.pose.w());
                                        SCRATCH_MV.rotate(SCRATCH_QUAT);
                                    }
                                    if (uModelView != null) {
                                        uModelView.set(SCRATCH_MV);
                                        uModelView.upload();
                                    }
                                    if (uModelViewInv != null) {
                                        SCRATCH_MV.invert(SCRATCH_INV);
                                        uModelViewInv.set(SCRATCH_INV);
                                        uModelViewInv.upload();
                                    }
                                    if (uNormalMat != null) {
                                        SCRATCH_NORMAL.set(SCRATCH_MV).invert().transpose();
                                        uNormalMat.set(SCRATCH_NORMAL);
                                        uNormalMat.upload();
                                    }
                                    mvDirty = true;
                                }
                                d.vbo.bind();
                                d.vbo.draw();
                            }
                            if (chunkOffsetDirty && uChunkOffset != null) {
                                uChunkOffset.set(0f, 0f, 0f);
                                uChunkOffset.upload();
                            }
                            VertexBuffer.unbind();
                        } finally {
                            shader.clear();
                        }
                    }
                } finally {
                    if (forceNoCull) RenderSystem.enableCull();
                    type.clearRenderState();
                }
            }
        }

        if ((pass == Pass.SOLID || pass == Pass.SHADOW_SOLID) && hasDemoLamps(scene)) {
            var matrix = RenderSystem.getModelViewStack();
            matrix.pushMatrix().set(modelView);
            RenderSystem.applyModelViewMatrix();
            try (var memory = new ByteBufferBuilder(4096)) {
                var buffers = MultiBufferSource.immediate(memory);
                lamps(view, pass, scene, eye, buffers);
                buffers.endBatch();
            } finally {
                matrix.popMatrix();
                RenderSystem.applyModelViewMatrix();
            }
        }
    }

    private static void lamps(Object view, Pass pass, RendererBackend.Snapshot scene, Vec eye, MultiBufferSource.BufferSource buffers) {
        var key = new Key(view, pass, 0, "lamp markers");
        engine().ownership().assign(key, Owner.HEXIE);
        engine().ownership().submit(key, Owner.HEXIE, () -> {
            var type = RenderType.entityCutoutNoCull(WHITE);
            var consumer = buffers.getBuffer(type);
            for (var lamp : scene.frame().lights()) {
                if (lamp.ownerGroup() != 0L && lamp.ownerGroup() != 1L) continue;
                var ownerPose = scene.world().get(lamp.ownerGroup());
                if (ownerPose == null) continue;
                var p = ownerPose.apply(lamp.localPosition()).minus(eye);
                for (int axis = 0; axis < 3; axis++) {
                    var u = new Vec(axis == 0 ? .09 : 0, axis == 1 ? .09 : 0, axis == 2 ? .09 : 0);
                    var v = new Vec(u.z(), u.x(), u.y());
                    var normal = u.cross(v).times(1 / (.09 * .09));
                    for (var corner : new Vec[]{p.minus(u).minus(v), p.plus(u).minus(v), p.plus(u).plus(v), p.minus(u).plus(v)})
                        vertex(consumer, corner, normal, 0xffffbd52, 0, 0, LightTexture.FULL_BRIGHT);
                }
            }
            buffers.endBatch(type);
        });
    }

    /** Continuous trilinear light field for macOS & non-Sodium BASIC-tier fallback (zero per-vertex BlockPos allocations). */
    private static int trilinearLightAt(ClientLevel world, Long2IntOpenHashMap cache, BlockPos.MutableBlockPos probe,
                                        double x, double y, double z, double energy) {
        if (world == null) return LightTexture.FULL_BRIGHT;
        x -= 0.5; y -= 0.5; z -= 0.5;
        int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
        double fx = x - bx, fy = y - by, fz = z - bz, block = 0, sky = 0;
        for (int dx = 0; dx < 2; dx++) {
            double wx = dx == 0 ? 1 - fx : fx;
            int gx = bx + dx;
            for (int dy = 0; dy < 2; dy++) {
                double wxy = wx * (dy == 0 ? 1 - fy : fy);
                int gy = by + dy;
                for (int dz = 0; dz < 2; dz++) {
                    int gz = bz + dz;
                    long key = BlockPos.asLong(gx, gy, gz);
                    int l = cache.get(key);
                    if (l == Integer.MIN_VALUE) {
                        l = LevelRenderer.getLightColor(world, probe.set(gx, gy, gz));
                        cache.put(key, l);
                    }
                    double weight = wxy * (dz == 0 ? 1 - fz : fz);
                    block += (l & 65535) * weight;
                    sky += (l >>> 16) * weight;
                }
            }
        }
        int light = (int) Math.round(block) | ((int) Math.round(sky) << 16);
        if (energy > 0) {
            light = LightTexture.pack(Math.max(LightTexture.block(light), (int) (15 * Math.min(1, energy))),
                    LightTexture.sky(light));
        }
        return light;
    }

    private static int shade(int base, double energy, int alpha) {
        int r = Math.min(255, (int) ((base >> 16) + 125 * energy));
        int g = Math.min(255, (int) ((base >> 8 & 255) + 85 * energy));
        int b = Math.min(255, (int) ((base & 255) + 35 * energy));
        return alpha << 24 | r << 16 | g << 8 | b;
    }

    private static void vertex(VertexConsumer c, Vec p, Vec n, int color, float u, float v, int light) {
        vertex(c, p, n, color, u, v, light, false);
    }

    private static void vertex(VertexConsumer c, Vec p, Vec n, int color, float u, float v, int light, boolean blockFormat) {
        var vc = c.addVertex((float) p.x(), (float) p.y(), (float) p.z()).setColor(color).setUv(u, v);
        if (!blockFormat) vc.setOverlay(OverlayTexture.NO_OVERLAY);
        vc.setLight(light).setNormal((float) n.x(), (float) n.y(), (float) n.z());
    }
}
