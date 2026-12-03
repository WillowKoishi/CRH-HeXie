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
import willow.train.hexie.bridge.world.BlockEntityViews.FreePaintPanelBlockEntityView;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.PaintImageCodec;
import willow.train.hexie.core.paint.PaintLimits;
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
    static final String DEFAULT_25G_FRONT_MAT = "tex:" + PaintLimits.DEFAULT_25G_PANEL_TEXTURE;
    static final String DEFAULT_25G_BACK_ID = "builtin_25g_back";

    private static final long WORLD_FP_PAINT_PREFIX = 0x48585000_00000000L; // "HXP\0"
    private static final AtomicLong NEXT_WORLD_GROUP_ID = new AtomicLong(WORLD_FP_PAINT_PREFIX + 1L);
    private static final AtomicLong BAKE_REV_SEQ = new AtomicLong(1L);

    record Placement(BlockPos pos, Direction facing, FreePaintConfig config) {
        long signature() {
            long h = 17L;
            h = h * 31L + pos.asLong();
            h = h * 31L + facing.ordinal();
            h = h * 31L + config.renderSignature();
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

    static Direction facingOf(BlockState state) {
        if (state != null && state.hasProperty(BlockStateProperties.FACING)) {
            return state.getValue(BlockStateProperties.FACING);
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

    static void ensureDefault25GBackBaked() {
        if (builtinBackUploaded && BakedPaintTextureCache.contains(DEFAULT_25G_BACK_ID)) return;
        int size = 16;
        int[] argb = PaintImageCodec.generateDefault25GBackPixels(size);
        ByteBuffer rgba = argbToDirectRgba(size, size, argb);
        BakedPaintTextureCache.putOrUpdate(DEFAULT_25G_BACK_ID, size, size, rgba, 1L);
        builtinBackUploaded = true;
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
     * coordinates at {@code pos}, honoring all 6 facings, thickness (1..16), depthOffset, and back-face mode.
     * Called both by chunk-batched world rendering AND directly by {@link BakedModelMeshCompiler} so window cuts
     * and sticker decal projection parse FreePaint panels identically to standard blocks (FreePaint BEFORE Sticker).
     */
    static CompiledMesh compileSinglePanel(BlockPos pos, Direction facing, FreePaintConfig cfg) {
        if (cfg == null) cfg = FreePaintConfig.DEFAULT;
        double ox = pos.getX(), oy = pos.getY(), oz = pos.getZ();
        double minN = cfg.minAlongNormal();
        double maxN = cfg.maxAlongNormal();

        // Compute box extents [x0..x1, y0..y1, z0..z1] matching FreePaintPanelBlock.computeShape
        double x0 = 0.0, y0 = 0.0, z0 = 0.0, x1 = 1.0, y1 = 1.0, z1 = 1.0;
        switch (facing) {
            case SOUTH -> { z0 = minN; z1 = maxN; }
            case NORTH -> { z0 = 1.0 - maxN; z1 = 1.0 - minN; }
            case EAST -> { x0 = minN; x1 = maxN; }
            case WEST -> { x0 = 1.0 - maxN; x1 = 1.0 - minN; }
            case UP -> { y0 = minN; y1 = maxN; }
            case DOWN -> { y0 = 1.0 - maxN; y1 = 1.0 - minN; }
        }

        // Resolve front material (baked paint:<hash> or fallback 25G panel texture)
        String frontMat = DEFAULT_25G_FRONT_MAT;
        if (cfg.hasFrontTexture() && ensureBakedTexture(cfg.frontHash())) {
            frontMat = BakedPaintTextureCache.MATERIAL_PREFIX + cfg.frontHash() + ":cutout";
        }

        // Resolve back material (INDEPENDENT baked hash, MIRROR_FRONT baked hash, or 25G default interior back)
        String backHash = cfg.effectiveBackHash();
        boolean mirrorBackU = cfg.backMode() == willow.train.hexie.core.paint.PaintBackMode.MIRROR_FRONT;
        String backMat;
        if (!backHash.isEmpty() && ensureBakedTexture(backHash)) {
            backMat = BakedPaintTextureCache.MATERIAL_PREFIX + backHash + ":cutout";
        } else {
            ensureDefault25GBackBaked();
            backMat = BakedPaintTextureCache.MATERIAL_PREFIX + DEFAULT_25G_BACK_ID;
        }

        // Edge material: uses solid tinted white (0xFFRRGGBB) so thin edges match the livery trim cleanly
        int edgeArgb = 0xFF000000 | (cfg.edgeColorRgb() & 0xFFFFFF);
        String edgeMat = "solid";

        var tris = new ArrayList<CompiledMesh.Tri>(12);
        int faceId = 0;

        // Emit all 6 faces of the panel slab; front gets frontMat, back gets backMat, 4 sides get edgeMat
        for (Direction face : Direction.values()) {
            String mat;
            int argb = 0xFFFFFFFF;
            boolean mirrorU = false;
            if (face == facing) {
                mat = frontMat;
            } else if (face == facing.getOpposite()) {
                mat = backMat;
                mirrorU = mirrorBackU;
            } else {
                mat = edgeMat;
                argb = edgeArgb;
            }
            faceId = emitBoxFace(tris, faceId, ox + x0, oy + y0, oz + z0, ox + x1, oy + y1, oz + z1,
                    face, mat, argb, mirrorU);
        }

        return CompiledMesh.of(tris);
    }

    private static int emitBoxFace(List<CompiledMesh.Tri> out, int faceId,
                                   double x0, double y0, double z0,
                                   double x1, double y1, double z1,
                                   Direction face, String mat, int argb, boolean mirrorU) {
        Vec n = new Vec(face.getStepX(), face.getStepY(), face.getStepZ());
        // Counter-clockwise winding viewed from outside along +n; top-left=(u0,v0=0), bottom-right=(u1,v1=1)
        Vec p0, p1, p2, p3; // TL, BL, BR, TR
        switch (face) {
            case NORTH -> { // -Z, viewer looking +Z: left is +X, right is -X, up is +Y
                p0 = new Vec(x1, y1, z0);
                p1 = new Vec(x1, y0, z0);
                p2 = new Vec(x0, y0, z0);
                p3 = new Vec(x0, y1, z0);
            }
            case SOUTH -> { // +Z, viewer looking -Z: left is -X, right is +X, up is +Y
                p0 = new Vec(x0, y1, z1);
                p1 = new Vec(x0, y0, z1);
                p2 = new Vec(x1, y0, z1);
                p3 = new Vec(x1, y1, z1);
            }
            case WEST -> { // -X, viewer looking +X: left is -Z, right is +Z, up is +Y
                p0 = new Vec(x0, y1, z0);
                p1 = new Vec(x0, y0, z0);
                p2 = new Vec(x0, y0, z1);
                p3 = new Vec(x0, y1, z1);
            }
            case EAST -> { // +X, viewer looking -X: left is +Z, right is -Z, up is +Y
                p0 = new Vec(x1, y1, z1);
                p1 = new Vec(x1, y0, z1);
                p2 = new Vec(x1, y0, z0);
                p3 = new Vec(x1, y1, z0);
            }
            case UP -> { // +Y, viewer looking -Y: left is -X, right is +X, up is -Z
                p0 = new Vec(x0, y1, z0);
                p1 = new Vec(x0, y1, z1);
                p2 = new Vec(x1, y1, z1);
                p3 = new Vec(x1, y1, z0);
            }
            default -> { // DOWN (-Y), viewer looking +Y: left is -X, right is +X, up is +Z
                p0 = new Vec(x0, y0, z1);
                p1 = new Vec(x0, y0, z0);
                p2 = new Vec(x1, y0, z0);
                p3 = new Vec(x1, y0, z1);
            }
        }
        float uL = mirrorU ? 1.0f : 0.0f;
        float uR = mirrorU ? 0.0f : 1.0f;
        var v0 = new CompiledMesh.Vertex(p0, n, uL, 0.0f);
        var v1 = new CompiledMesh.Vertex(p1, n, uL, 1.0f);
        var v2 = new CompiledMesh.Vertex(p2, n, uR, 1.0f);
        var v3 = new CompiledMesh.Vertex(p3, n, uR, 0.0f);
        out.add(new CompiledMesh.Tri(faceId, v0, v1, v2, mat, argb, false));
        out.add(new CompiledMesh.Tri(faceId, v0, v2, v3, mat, argb, false));
        return faceId + 1;
    }

    static boolean handleRender(FreePaintPanelBlockEntityView view) {
        HexieRenderEngine engine = safeEngine();
        if (engine == null) return false;
        BlockEntity be = view.asBlockEntity();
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
        BlockPos pos = be.getBlockPos().immutable();
        // If this FreePaint panel is currently part of a window-cut cluster, HexieRendererAdapter's cut group renders it!
        if (BlockModelCutter.INSTANCE.isExternallyRenderedCut(pos)) {
            if (TRACKED_WORLD.remove(pos) != null) worldDirty = true;
            return true;
        }
        FreePaintConfig cfg = view.config();
        Direction facing = facingOf(be.getBlockState());
        Placement placement = new Placement(pos, facing, cfg);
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
            if (!(be instanceof FreePaintPanelBlockEntityView view) || be.isRemoved()) {
                it.remove();
                continue;
            }
            Placement live = new Placement(pos, facingOf(be.getBlockState()), view.config());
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
            CompiledMesh m = compileSinglePanel(item.pos(), item.facing(), item.config());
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
