package willow.train.hexie.render.rendererbridge;

import com.mojang.blaze3d.platform.NativeImage;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.StructureRevision.Cell;
import dev.hexie.renderer.StructureRevision.ModelRef;
import dev.hexie.renderer.StructureRevision.SurfaceHostId;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.neoforge.BakedPaintTextureCache;
import dev.hexie.renderer.parse.CompiledMesh;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintOmniBlockEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintPanelBlockEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintRoofBlockEntityView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.FreePaintOmniConfig;
import willow.train.hexie.core.paint.FreePaintOmniGeometry;
import willow.train.hexie.core.paint.FreePaintRoofConfig;
import willow.train.hexie.core.paint.FreePaintRoofGeometry;
import willow.train.hexie.core.paint.PaintFace;
import willow.train.hexie.core.paint.PaintImageCodec;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.paint.RoofDefaultTextures;
import willow.train.hexie.core.paint.RoofPaintSlot;
import willow.train.hexie.mc.client.renderbridge.RenderBridge;
import willow.train.hexie.render.sticker.BlockModelCutter;

/**
 * Dedicated Free Paint (随心画 / 随心涂) baking, texture caching, and standard-block mesh compilation pipeline.
 * <p>
 * Architecture invariants:
 * - Uses its own dedicated {@code paint:<hash>} baked texture cache ({@link BakedPaintTextureCache}) with
 *   crisp {@code GL_NEAREST} filtering — completely decoupled from the {@code decal:} sticker path.
 * - Compiles each FreePaint panel into standard block {@link CompiledMesh} geometry (front face, back face,
 *   and 4 thickness edges) at the parser/compiler stage BEFORE sticker window cutting and decal projection,
 *   so stickers treat FreePaint panels identically to standard blocks!
 * - Skips uncut world chunk rendering for any block currently externally rendered inside a window-cut cluster
 *   (to prevent z-fighting while the cut cluster renders the cut FreePaint panel).
 */
final class FreePaintGroups {
    static final ResourceLocation FREE_PAINT_BLOCK_ID = HexieConstants.asResource("free_paint_panel");
    static final ResourceLocation FREE_PAINT_ROOF_BLOCK_ID = HexieConstants.asResource("free_paint_roof");
    static final ResourceLocation FREE_PAINT_OMNI_BLOCK_ID = HexieConstants.asResource("free_paint_omni");
    static final String DEFAULT_25G_FRONT_MAT = "tex:" + PaintLimits.DEFAULT_25G_PANEL_TEXTURE;
    static final String DEFAULT_25G_BACK_ID = "builtin_25g_back";
    private static final String DEFAULT_ROOF_SLOT_PREFIX = "builtin_25g_roof_";
    private static final String DEFAULT_OMNI_FACE_PREFIX = "builtin_omni_";

    private static final long WORLD_FP_PAINT_PREFIX = 0x48585000_00000000L; // "HXP\0"
    private static final AtomicLong NEXT_WORLD_GROUP_ID = new AtomicLong(WORLD_FP_PAINT_PREFIX + 1L);
    private static final AtomicLong BAKE_REV_SEQ = new AtomicLong(1L);

    record Placement(BlockPos pos, Direction facing, FreePaintConfig config,
                     FreePaintRoofConfig roofConfig, FreePaintOmniConfig omniConfig, boolean acCutoutOpen) {
        static Placement ofPanel(BlockPos pos, Direction facing, FreePaintConfig cfg) {
            return new Placement(pos, facing, cfg, null, null, false);
        }

        static Placement ofRoof(BlockPos pos, Direction facing, FreePaintRoofConfig cfg, boolean acOpen) {
            return new Placement(pos, facing, null, cfg, null, acOpen);
        }

        static Placement ofOmni(BlockPos pos, Direction facing, FreePaintOmniConfig cfg) {
            return new Placement(pos, facing, null, null, cfg, false);
        }

        boolean isRoof() {
            return roofConfig != null;
        }

        boolean isOmni() {
            return omniConfig != null;
        }

        long signature() {
            long h = 17L;
            h = h * 31L + pos.asLong();
            h = h * 31L + facing.ordinal();
            if (roofConfig != null) {
                h = h * 31L + 7919L;
                h = h * 31L + (acCutoutOpen ? 1L : 0L);
                h = h * 31L + roofConfig.renderSignature();
            } else if (omniConfig != null) {
                h = h * 31L + 15485863L;
                h = h * 31L + omniConfig.renderSignature();
            } else {
                h = h * 31L + (config != null ? config.renderSignature() : 0L);
            }
            return h;
        }
    }

    private static final class WorldChunkGroup {
        long groupId;
        String geomId;
        CompiledMesh mesh;
        StructureRevision revision;
        long sig = Long.MIN_VALUE;
        final Set<BlockPos> publishedPositions = new HashSet<>();
    }

    private static final Map<BlockPos, Placement> TRACKED_WORLD = new ConcurrentHashMap<>();
    private static final Map<Long, WorldChunkGroup> WORLD_CHUNKS = new ConcurrentHashMap<>();
    private static final Map<String, Long> BAKED_HASH_REVS = new ConcurrentHashMap<>();
    private static volatile boolean worldDirty = false;
    private static long lastWorldScanTick = Long.MIN_VALUE;
    private static long lastClientCacheRev = Long.MIN_VALUE;
    private static boolean builtinBackUploaded = false;

    private FreePaintGroups() {}

    static boolean isFreePaintBlock(BlockState state) {
        if (state == null || state.isAir()) return false;
        return FREE_PAINT_BLOCK_ID.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
    }

    static boolean isFreePaintRoofBlock(BlockState state) {
        if (state == null || state.isAir()) return false;
        return FREE_PAINT_ROOF_BLOCK_ID.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
    }

    static boolean isFreePaintOmniBlock(BlockState state) {
        if (state == null || state.isAir()) return false;
        return FREE_PAINT_OMNI_BLOCK_ID.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
    }

    static boolean isAnyFreePaintBlock(BlockState state) {
        return isFreePaintBlock(state) || isFreePaintRoofBlock(state) || isFreePaintOmniBlock(state);
    }

    static boolean isRoofAcOpen(BlockState state) {
        return state != null && state.hasProperty(BlockStateProperties.OPEN)
                && state.getValue(BlockStateProperties.OPEN);
    }

    static Direction facingOf(BlockState state) {
        if (state != null && state.hasProperty(BlockStateProperties.FACING)) {
            return state.getValue(BlockStateProperties.FACING);
        }
        if (state != null && state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        }
        return Direction.NORTH;
    }

    /**
     * Ensures the baked GL_NEAREST texture for {@code hash} is uploaded into {@link BakedPaintTextureCache}.
     * Returns true if ready, or false if the client has queued a lazy fetch from the server.
     */
    static boolean ensureBakedTexture(String hash) {
        if (hash == null || hash.isEmpty()) return false;
        if (BakedPaintTextureCache.contains(hash)) return true;
        var client = HexieBridges.Client.freePaintClient();
        if (client == null) return false;
        byte[] png = client.getOrRequestBlob(hash);
        if (png == null || png.length == 0) return false;
        return uploadPngToBakedCache(hash, png);
    }

    private static String missingPaintMaterial() {
        String id = "builtin_paint_loading";
        if (!BakedPaintTextureCache.contains(id)) {
            int[] pixels = new int[16 * 16];
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++)
                pixels[y * 16 + x] = ((x / 4 + y / 4) & 1) == 0 ? 0xFFAAAAAA : 0xFFCCCCCC;
            BakedPaintTextureCache.putOrUpdate(id, 16, 16, argbToDirectRgba(16, 16, pixels), 1L);
        }
        return BakedPaintTextureCache.MATERIAL_PREFIX + id;
    }

    static void ensureDefault25GBackBaked() {
        if (builtinBackUploaded && BakedPaintTextureCache.contains(DEFAULT_25G_BACK_ID)) return;
        int size = 16;
        int[] argb = PaintImageCodec.generateDefault25GBackPixels(size);
        ByteBuffer rgba = argbToDirectRgba(size, size, argb);
        BakedPaintTextureCache.putOrUpdate(DEFAULT_25G_BACK_ID, size, size, rgba, 1L);
        builtinBackUploaded = true;
    }

    static String ensureDefaultRoofSlotBaked(RoofPaintSlot slot) {
        String id = DEFAULT_ROOF_SLOT_PREFIX + slot.name().toLowerCase(Locale.ROOT);
        if (!BakedPaintTextureCache.contains(id)) {
            int size = 16;
            int[] argb = RoofDefaultTextures.generateDefaultPixels(slot, size);
            ByteBuffer rgba = argbToDirectRgba(size, size, argb);
            BakedPaintTextureCache.putOrUpdate(id, size, size, rgba, 1L);
        }
        return BakedPaintTextureCache.MATERIAL_PREFIX + id;
    }

    static String ensureDefaultOmniFaceBaked(PaintFace face) {
        String id = DEFAULT_OMNI_FACE_PREFIX + face.name().toLowerCase(Locale.ROOT);
        if (!BakedPaintTextureCache.contains(id)) {
            int size = 16;
            int[] argb = FreePaintOmniConfig.generateDefaultPixels(face, size);
            ByteBuffer rgba = argbToDirectRgba(size, size, argb);
            BakedPaintTextureCache.putOrUpdate(id, size, size, rgba, 1L);
        }
        return BakedPaintTextureCache.MATERIAL_PREFIX + id;
    }

    private static boolean uploadPngToBakedCache(String hash, byte[] pngBytes) {
        try (NativeImage ni = NativeImage.read(new ByteArrayInputStream(pngBytes))) {
            int w = ni.getWidth();
            int h = ni.getHeight();
            if (w <= 0 || h <= 0) return false;
            ByteBuffer rgba = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int abgr = ni.getPixelRGBA(x, y);
                    rgba.put((byte) (abgr & 0xFF));
                    rgba.put((byte) ((abgr >>> 8) & 0xFF));
                    rgba.put((byte) ((abgr >>> 16) & 0xFF));
                    rgba.put((byte) ((abgr >>> 24) & 0xFF));
                }
            }
            rgba.flip();
            long rev = BAKED_HASH_REVS.computeIfAbsent(hash, k -> BAKE_REV_SEQ.incrementAndGet());
            return BakedPaintTextureCache.putOrUpdate(hash, w, h, rgba, rev) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private static ByteBuffer argbToDirectRgba(int w, int h, int[] argb) {
        ByteBuffer rgba = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        for (int i = 0; i < w * h; i++) {
            int c = argb[i];
            rgba.put((byte) ((c >>> 16) & 0xFF));
            rgba.put((byte) ((c >>> 8) & 0xFF));
            rgba.put((byte) (c & 0xFF));
            rgba.put((byte) ((c >>> 24) & 0xFF));
        }
        rgba.flip();
        return rgba;
    }

    /**
     * Compiles a single FreePaint panel into standard block {@link CompiledMesh} geometry in world/contraption
     * coordinates at {@code pos}, honoring all 6 facings, thickness (1..16), depthOffset, back-face mode,
     * and custom painted side faces (TOP, BOTTOM, LEFT, RIGHT) with canonical UV mapping matching the 3D editor.
     * Called both by chunk-batched world rendering AND directly by {@link BakedModelMeshCompiler} so window cuts
     * and sticker decal projection parse FreePaint panels identically to standard blocks (FreePaint BEFORE Sticker).
     */
    static CompiledMesh compileSinglePanel(BlockPos pos, Direction facing, FreePaintConfig cfg) {
        if (cfg == null) cfg = FreePaintConfig.DEFAULT;
        double ox = pos.getX(), oy = pos.getY(), oz = pos.getZ();
        double minN = cfg.minAlongNormal();
        double maxN = cfg.maxAlongNormal();

        int edgeArgb = 0xFF000000 | (cfg.edgeColorRgb() & 0xFFFFFF);
        boolean mirrorBackU = cfg.backMode() == willow.train.hexie.core.paint.PaintBackMode.MIRROR_FRONT;

        var tris = new ArrayList<CompiledMesh.Tri>(12);
        int faceId = 0;

        for (willow.train.hexie.core.paint.PaintFace localFace : willow.train.hexie.core.paint.PaintFace.values()) {
            Direction worldDir = willow.train.hexie.core.paint.PaintFaceMath.worldDirection(facing, localFace);
            String mat;
            int argb = 0xFFFFFFFF;
            float u0 = 0.0f, u1 = localFace.maxU(cfg.thickness());
            float v0 = 0.0f, v1 = localFace.maxV(cfg.thickness());

            if (localFace == willow.train.hexie.core.paint.PaintFace.FRONT) {
                if (cfg.hasFrontTexture() && ensureBakedTexture(cfg.frontHash())) {
                    mat = BakedPaintTextureCache.MATERIAL_PREFIX + cfg.frontHash() + ":cutout";
                } else {
                    mat = cfg.hasFrontTexture() ? missingPaintMaterial() : DEFAULT_25G_FRONT_MAT;
                }
            } else if (localFace == willow.train.hexie.core.paint.PaintFace.BACK) {
                String backHash = cfg.effectiveBackHash();
                if (!backHash.isEmpty() && ensureBakedTexture(backHash)) {
                    mat = BakedPaintTextureCache.MATERIAL_PREFIX + backHash + ":cutout";
                } else {
                    ensureDefault25GBackBaked();
                    mat = backHash.isEmpty() ? BakedPaintTextureCache.MATERIAL_PREFIX + DEFAULT_25G_BACK_ID : missingPaintMaterial();
                }
                if (mirrorBackU) {
                    u0 = 1.0f;
                    u1 = 0.0f;
                }
            } else {
                String sideHash = cfg.effectiveHash(localFace);
                if (!sideHash.isEmpty() && ensureBakedTexture(sideHash)) {
                    mat = BakedPaintTextureCache.MATERIAL_PREFIX + sideHash + ":cutout";
                } else {
                    mat = sideHash.isEmpty() ? "solid" : missingPaintMaterial();
                    argb = sideHash.isEmpty() ? edgeArgb : 0xFFFFFFFF;
                    u1 = 1.0f;
                    v1 = 1.0f;
                }
            }

            double[] c = willow.train.hexie.core.paint.PaintFaceMath.localQuadCorners(facing, localFace, minN, maxN);
            Vec n = new Vec(worldDir.getStepX(), worldDir.getStepY(), worldDir.getStepZ());
            var p0 = new Vec(ox + c[0], oy + c[1], oz + c[2]);   // TL
            var p1 = new Vec(ox + c[3], oy + c[4], oz + c[5]);   // BL
            var p2 = new Vec(ox + c[6], oy + c[7], oz + c[8]);   // BR
            var p3 = new Vec(ox + c[9], oy + c[10], oz + c[11]); // TR
            var vert0 = new CompiledMesh.Vertex(p0, n, u0, v0);
            var vert1 = new CompiledMesh.Vertex(p1, n, u0, v1);
            var vert2 = new CompiledMesh.Vertex(p2, n, u1, v1);
            var vert3 = new CompiledMesh.Vertex(p3, n, u1, v0);
            tris.add(new CompiledMesh.Tri(faceId, vert0, vert1, vert2, mat, argb, false));
            tris.add(new CompiledMesh.Tri(faceId, vert0, vert2, vert3, mat, argb, false));
            faceId++;
        }

        return CompiledMesh.of(tris);
    }

    /**
     * Compiles a single Free Paint Roof (随心涂·车棚) into standard {@link CompiledMesh} geometry in world
     * or contraption coordinates at {@code pos}, honoring all 9 split slots, wallHeight, verticalOffset,
     * rain gutter, and Harmony Wrench AC-cutout state ({@code acCutoutOpen}).
     */
    static CompiledMesh compileSingleRoof(BlockPos pos, Direction facing, FreePaintRoofConfig cfg, boolean acCutoutOpen) {
        if (cfg == null) cfg = FreePaintRoofConfig.DEFAULT;
        double ox = pos.getX(), oy = pos.getY(), oz = pos.getZ();
        var quads = FreePaintRoofGeometry.buildQuads(facing, cfg, acCutoutOpen);
        if (quads.isEmpty()) return CompiledMesh.EMPTY;

        int edgeArgb = 0xFF000000 | (cfg.edgeColorRgb() & 0xFFFFFF);
        int gutterArgb = 0xFF000000 | (cfg.gutterColorRgb() & 0xFFFFFF);
        var tris = new ArrayList<CompiledMesh.Tri>(quads.size() * 2);
        int faceId = 0;

        for (var q : quads) {
            String mat;
            int argb = 0xFFFFFFFF;
            if (q.kind() == FreePaintRoofGeometry.QuadKind.SLOT_TEXTURE && q.slot() != null) {
                String hash = cfg.hash(q.slot());
                if (!hash.isEmpty() && ensureBakedTexture(hash)) {
                    mat = BakedPaintTextureCache.MATERIAL_PREFIX + hash + ":cutout";
                } else {
                    mat = hash.isEmpty() ? ensureDefaultRoofSlotBaked(q.slot()) : missingPaintMaterial();
                }
            } else if (q.kind() == FreePaintRoofGeometry.QuadKind.GUTTER_SOLID) {
                mat = "solid";
                argb = gutterArgb;
            } else {
                mat = "solid";
                argb = edgeArgb;
            }

            Vec n = new Vec(q.nx(), q.ny(), q.nz());
            var v0 = new CompiledMesh.Vertex(new Vec(ox + q.x0(), oy + q.y0(), oz + q.z0()), n, q.u0(), q.v0());
            var v1 = new CompiledMesh.Vertex(new Vec(ox + q.x1(), oy + q.y1(), oz + q.z1()), n, q.u1(), q.v1());
            var v2 = new CompiledMesh.Vertex(new Vec(ox + q.x2(), oy + q.y2(), oz + q.z2()), n, q.u2(), q.v2());
            var v3 = new CompiledMesh.Vertex(new Vec(ox + q.x3(), oy + q.y3(), oz + q.z3()), n, q.u3(), q.v3());
            tris.add(new CompiledMesh.Tri(faceId, v0, v1, v2, mat, argb, false));
            tris.add(new CompiledMesh.Tri(faceId, v0, v2, v3, mat, argb, false));
            faceId++;
        }
        return CompiledMesh.of(tris);
    }

    static CompiledMesh compileSingleOmni(BlockPos pos, Direction facing, FreePaintOmniConfig cfg) {
        if (cfg == null) cfg = FreePaintOmniConfig.DEFAULT;
        double ox = pos.getX(), oy = pos.getY(), oz = pos.getZ();
        var quads = FreePaintOmniGeometry.buildQuads(facing, cfg);
        if (quads.isEmpty()) return CompiledMesh.EMPTY;

        var tris = new ArrayList<CompiledMesh.Tri>(quads.size() * 2);
        int faceId = 0;
        for (var q : quads) {
            String hash = cfg.effectiveHash(q.face());
            String mat = (!hash.isEmpty() && ensureBakedTexture(hash))
                    ? (BakedPaintTextureCache.MATERIAL_PREFIX + hash + ":cutout")
                    : (hash.isEmpty() ? ensureDefaultOmniFaceBaked(q.face()) : missingPaintMaterial());
            Vec n = new Vec(q.nx(), q.ny(), q.nz());
            var v0 = new CompiledMesh.Vertex(new Vec(ox + q.x0(), oy + q.y0(), oz + q.z0()), n, q.u0(), q.v0());
            var v1 = new CompiledMesh.Vertex(new Vec(ox + q.x1(), oy + q.y1(), oz + q.z1()), n, q.u1(), q.v1());
            var v2 = new CompiledMesh.Vertex(new Vec(ox + q.x2(), oy + q.y2(), oz + q.z2()), n, q.u2(), q.v2());
            var v3 = new CompiledMesh.Vertex(new Vec(ox + q.x3(), oy + q.y3(), oz + q.z3()), n, q.u3(), q.v3());
            tris.add(new CompiledMesh.Tri(faceId, v0, v1, v2, mat, 0xFFFFFFFF, false));
            tris.add(new CompiledMesh.Tri(faceId, v0, v2, v3, mat, 0xFFFFFFFF, false));
            faceId++;
        }
        return CompiledMesh.of(tris);
    }

    static boolean handleRender(FreePaintPanelBlockEntityView view) {
        return handleTrackedWorldRender(view.asBlockEntity(),
                Placement.ofPanel(view.asBlockEntity().getBlockPos().immutable(),
                        facingOf(view.asBlockEntity().getBlockState()), view.config()));
    }

    static boolean handleRoofRender(FreePaintRoofBlockEntityView view) {
        BlockEntity be = view.asBlockEntity();
        BlockState st = be.getBlockState();
        return handleTrackedWorldRender(be,
                Placement.ofRoof(be.getBlockPos().immutable(), facingOf(st), view.config(), isRoofAcOpen(st)));
    }

    static boolean handleOmniRender(FreePaintOmniBlockEntityView view) {
        BlockEntity be = view.asBlockEntity();
        return handleTrackedWorldRender(be,
                Placement.ofOmni(be.getBlockPos().immutable(), facingOf(be.getBlockState()), view.config()));
    }

    private static boolean handleTrackedWorldRender(BlockEntity be, Placement placement) {
        HexieRenderEngine engine = safeEngine();
        if (engine == null) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return false;
        Level level = be.getLevel();
        boolean isRealWorld = (level == mc.level) && (mc.level.getBlockEntity(be.getBlockPos()) == be);
        if (!isRealWorld) {
            if (net.neoforged.fml.ModList.get().isLoaded("create")
                    && CreateContraptionGroups.isFreePaintManaged(engine, be)) {
                return true;
            }
            return false;
        }
        BlockPos pos = placement.pos();
        if (BlockModelCutter.INSTANCE.isExternallyRenderedCut(pos)) {
            if (TRACKED_WORLD.remove(pos) != null) worldDirty = true;
            return true;
        }
        Placement prev = TRACKED_WORLD.put(pos, placement);
        if (!placement.equals(prev)) {
            worldDirty = true;
            return false;
        }
        long ck = chunkKey(pos.getX() >> 4, pos.getZ() >> 4);
        WorldChunkGroup group = WORLD_CHUNKS.get(ck);
        if (group == null || group.groupId == 0L || !group.publishedPositions.contains(pos)) {
            return false;
        }
        var snap = engine.snapshot();
        return snap != null && snap.sections().containsKey(group.groupId) && snap.world().containsKey(group.groupId);
    }

    static void collectHostFrame(ClientLevel level, HexieRenderEngine engine, List<GroupPose> poses) {
        if (level == null || engine == null) return;
        var client = HexieBridges.Client.freePaintClient();
        long cacheRev = client != null ? client.textureCacheRevision() : 0L;
        if (cacheRev != lastClientCacheRev) {
            lastClientCacheRev = cacheRev;
            worldDirty = true;
            // Also mark cut groups dirty if any cut FreePaint panels need newly arrived textures
            HexieRendererAdapter.markCutGroupsDirty();
        }
        if (TRACKED_WORLD.isEmpty() && WORLD_CHUNKS.isEmpty()) return;

        long tick = level.getGameTime();
        if (worldDirty || Math.abs(tick - lastWorldScanTick) >= 10L) {
            lastWorldScanTick = tick;
            worldDirty = false;
            syncWorldChunks(level, engine);
        }

        for (WorldChunkGroup g : WORLD_CHUNKS.values()) {
            if (g.groupId == 0L || g.revision == null) continue;
            if (!engine.hasGroup(g.groupId) && g.geomId != null && g.mesh != null) {
                engine.registerCompiledModel(g.geomId, g.mesh);
                engine.structure(g.revision);
            }
            poses.add(new GroupPose(g.groupId, GroupPose.ROOT, Pose.IDENTITY, Optional.empty()));
        }
    }

    private static void syncWorldChunks(ClientLevel level, HexieRenderEngine engine) {
        var byChunk = new HashMap<Long, List<Placement>>();
        var it = TRACKED_WORLD.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            BlockPos pos = e.getKey();
            int cx = pos.getX() >> 4;
            int cz = pos.getZ() >> 4;
            if (!level.hasChunk(cx, cz)) {
                it.remove();
                continue;
            }
            if (BlockModelCutter.INSTANCE.isExternallyRenderedCut(pos)) {
                it.remove();
                continue;
            }
            BlockEntity be = level.getBlockEntity(pos);
            if (be == null || be.isRemoved()) {
                it.remove();
                continue;
            }
            Placement live;
            if (be instanceof FreePaintPanelBlockEntityView view) {
                live = Placement.ofPanel(pos, facingOf(be.getBlockState()), view.config());
            } else if (be instanceof FreePaintRoofBlockEntityView roofView) {
                BlockState st = be.getBlockState();
                live = Placement.ofRoof(pos, facingOf(st), roofView.config(), isRoofAcOpen(st));
            } else if (be instanceof FreePaintOmniBlockEntityView omniView) {
                live = Placement.ofOmni(pos, facingOf(be.getBlockState()), omniView.config());
            } else {
                it.remove();
                continue;
            }
            e.setValue(live);
            byChunk.computeIfAbsent(chunkKey(cx, cz), k -> new ArrayList<>(4)).add(live);
        }

        RenderBridge bridge = ClientRenderState.bridge();
        String dim = level.dimension().location().toString();
        long cacheRev = lastClientCacheRev;

        for (var e : byChunk.entrySet()) {
            long ck = e.getKey();
            List<Placement> items = e.getValue();
            items.sort(Comparator.comparingLong(p -> p.pos().asLong()));
            long sig = computeSignature(items) * 31L + cacheRev;

            WorldChunkGroup group = WORLD_CHUNKS.get(ck);
            if (group != null && group.sig == sig && group.groupId != 0L && engine.hasGroup(group.groupId)) {
                continue;
            }

            CompiledMesh mesh = buildMesh(items);
            if (mesh.isEmpty()) continue;

            int cx = (int) (ck >> 32);
            int cz = (int) ck;
            if (group == null) {
                group = new WorldChunkGroup();
                group.groupId = NEXT_WORLD_GROUP_ID.getAndIncrement();
                group.geomId = "hexie:free_paint_world_" + cx + "_" + cz;
                WORLD_CHUNKS.put(ck, group);
            }
            engine.registerCompiledModel(group.geomId, mesh);
            ModelRef ref = new ModelRef(group.geomId, "solid", Pose.IDENTITY);
            StructureRevision rev = new StructureRevision(
                    group.groupId,
                    HexieRendererAdapter.nextRevision(),
                    new SurfaceHostId.World(dim, new Cell(cx, 0, cz)),
                    List.of(ref),
                    List.of());
            bridge.structure(rev);
            group.mesh = mesh;
            group.revision = rev;
            group.sig = sig;
            group.publishedPositions.clear();
            for (Placement p : items) {
                group.publishedPositions.add(p.pos());
            }
        }

        var chunkIt = WORLD_CHUNKS.entrySet().iterator();
        while (chunkIt.hasNext()) {
            var e = chunkIt.next();
            if (byChunk.containsKey(e.getKey())) continue;
            WorldChunkGroup g = e.getValue();
            if (g.groupId != 0L) engine.removeGroup(g.groupId);
            if (g.geomId != null) engine.unregisterModel(g.geomId);
            chunkIt.remove();
        }
    }

    static long computeSignature(List<Placement> items) {
        long h = 17L;
        for (Placement p : items) {
            h = h * 31L + p.signature();
        }
        return h;
    }

    static CompiledMesh buildMesh(List<Placement> items) {
        if (items == null || items.isEmpty()) return CompiledMesh.EMPTY;
        var parts = new ArrayList<CompiledMesh>(items.size());
        for (Placement item : items) {
            CompiledMesh m = item.isRoof()
                    ? compileSingleRoof(item.pos(), item.facing(), item.roofConfig(), item.acCutoutOpen())
                    : (item.isOmni()
                            ? compileSingleOmni(item.pos(), item.facing(), item.omniConfig())
                            : compileSinglePanel(item.pos(), item.facing(), item.config()));
            if (!m.isEmpty()) parts.add(m);
        }
        return parts.isEmpty() ? CompiledMesh.EMPTY : (parts.size() == 1 ? parts.getFirst() : CompiledMesh.merge(parts));
    }

    static void evictBakedHash(String hash) {
        BAKED_HASH_REVS.remove(hash);
        BakedPaintTextureCache.evict(hash);
        worldDirty = true;
    }

    static void onLevelUnload(HexieRenderEngine engine) {
        if (engine != null) {
            for (WorldChunkGroup g : WORLD_CHUNKS.values()) {
                if (g.groupId != 0L) engine.removeGroup(g.groupId);
                if (g.geomId != null) engine.unregisterModel(g.geomId);
            }
        }
        WORLD_CHUNKS.clear();
        TRACKED_WORLD.clear();
        worldDirty = false;
        lastWorldScanTick = Long.MIN_VALUE;
    }

    private static long chunkKey(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }

    private static HexieRenderEngine safeEngine() {
        return ClientRenderState.demo != null ? ClientRenderState.engine() : null;
    }
}
