package willow.train.hexie.render.rendererbridge;

import com.mojang.math.Axis;
import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.StructureRevision;
import dev.hexie.renderer.StructureRevision.Cell;
import dev.hexie.renderer.StructureRevision.ModelRef;
import dev.hexie.renderer.StructureRevision.SurfaceHostId;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.ClientRenderState;
import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.parse.CompiledMesh;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.CRH2HeadEntityView;
import willow.train.hexie.bridge.world.BlockEntityViews.CRH2PartEntityView;
import willow.train.hexie.bridge.world.PartBlockBridge.PanelTextView;
import willow.train.hexie.bridge.world.PartBlockBridge.VehicleMarkingSurfaceView;
import willow.train.hexie.bridge.world.SignBlockBridge.PanelDisplayMount;
import willow.train.hexie.core.api.display.PassengerDisplayHost;
import willow.train.hexie.core.api.display.PassengerDisplayState;
import willow.train.hexie.core.api.panel.PanelMarkingStyle;
import willow.train.hexie.mc.client.renderbridge.RenderBridge;
import willow.train.hexie.render.display.HeadNumberRenderer;
import willow.train.hexie.render.display.PassengerPanelModels;
import willow.train.hexie.render.sign.CarriageMarkingLayout;
import willow.train.hexie.render.sign.SignLettering;
import willow.train.hexie.render.sign.SignTextMetrics;
import willow.train.hexie.render.sign.SignTextRenderer;

/**
 * Routes static world carriage markings (Harmony logos, EMU 3-field &amp; 25Z 5-field lettering,
 * custom panel labels on {@code CRH2PartEntity}) and nose numbers ({@code CRH2HeadEntity}) into
 * {@link HexieRenderEngine}'s GPU-driven MDI pipeline, batched per chunk.
 * <ul>
 *   <li>Zero per-frame CPU {@code MultiBufferSource} / {@code BufferUploader} / {@code glBufferData}.</li>
 *   <li>Directly binds the shared Harmony logo PNGs and {@code SignTextTextures} mipmapped atlas
 *       via {@code tex:<ResourceLocation>} with alpha-blended surface shading ({@code u_Translucent = 2}).</li>
 *   <li>Falls back cleanly to legacy CPU BER only if a panel requires a live passenger display or
 *       a glyph missing from the sign font profile.</li>
 * </ul>
 */
final class MarkingGroups {
    private static final ResourceLocation CHINESE_FONT =
            ResourceLocation.fromNamespaceAndPath("hexie", "carriage_marking_chinese");
    private static final ResourceLocation HARMONY_LEFT =
            ResourceLocation.fromNamespaceAndPath("hexie", "textures/logo/crh-chinarailwayhighspeed.png");
    private static final ResourceLocation HARMONY_RIGHT =
            ResourceLocation.fromNamespaceAndPath("hexie", "textures/logo/crh-chinarailwayhighspeed_r.png");

    private static final float GAP = .085f;
    private static final float DESCRIPTION_WIDTH = .64f;
    private static final double EDGE_INSET = 2 / 16d;
    private static final float SERIES25_UNIT = .133f * .55f;
    private static final float SERIES25_INSET = .1f;
    private static final float SERIES25_TOP_Y = .2f + 1.7f * SERIES25_UNIT;

    private static final long WORLD_MARKING_GROUP_PREFIX = 0x48584D00_00000000L; // "HXM\0"
    private static final AtomicLong NEXT_WORLD_GROUP_ID = new AtomicLong(WORLD_MARKING_GROUP_PREFIX + 1L);

    private record PanelSpec(BlockPos pos, BlockState state, boolean hasGlass, int h0, int h1,
                             PanelTextView t0, PanelTextView t1,
                             boolean hasText, PanelMarkingStyle style, int color,
                             boolean descLeft, int slot, String[] emuFields, String[] s25Fields) {
        long signature() {
            long h = 17L;
            h = h * 31L + pos.asLong();
            h = h * 31L + System.identityHashCode(state);
            h = h * 31L + (hasGlass ? 1 : 0);
            h = h * 31L + h0;
            h = h * 31L + h1;
            h = h * 31L + panelTextHash(t0);
            h = h * 31L + panelTextHash(t1);
            h = h * 31L + (hasText ? 1 : 0);
            if (hasText) {
                h = h * 31L + (style != null ? style.ordinal() : 0);
                h = h * 31L + color;
                h = h * 31L + (descLeft ? 1 : 0);
                h = h * 31L + slot;
                h = h * 31L + Arrays.hashCode(emuFields);
                h = h * 31L + Arrays.hashCode(s25Fields);
            }
            return h;
        }
    }

    private record HeadSpec(BlockPos pos, Direction facing, String number) {
        long signature() {
            long h = 19L;
            h = h * 31L + pos.asLong();
            h = h * 31L + facing.ordinal();
            h = h * 31L + number.hashCode();
            return h;
        }
    }

    private static final class WorldChunkGroup {
        long groupId;
        String geomId;
        CompiledMesh mesh;
        StructureRevision revision;
        GroupPose cachedPose;
        long sig = Long.MIN_VALUE;
        long registeredClearGen = Long.MIN_VALUE;
        final Set<BlockPos> publishedPanels = new HashSet<>();
        final Set<BlockPos> publishedHeads = new HashSet<>();
    }

    private static final class SharedGlassModel {
        final String geomId;
        final CompiledMesh mesh;
        long registeredClearGen = Long.MIN_VALUE;

        SharedGlassModel(String geomId, CompiledMesh mesh) {
            this.geomId = geomId;
            this.mesh = mesh;
        }
    }

    private static final Map<BlockPos, PanelSpec> TRACKED_PANELS = new ConcurrentHashMap<>();
    private static final Map<BlockPos, HeadSpec> TRACKED_HEADS = new ConcurrentHashMap<>();
    private static final Map<Long, WorldChunkGroup> WORLD_CHUNKS = new ConcurrentHashMap<>();
    private static final Map<BlockState, SharedGlassModel> SHARED_GLASS_MODELS = new ConcurrentHashMap<>();
    private static final AtomicLong NEXT_GLASS_MODEL_ID = new AtomicLong(1L);
    private static final IdentityHashMap<BlockEntity, Long> FAST_SKIP_PANELS = new IdentityHashMap<>(512);
    private static final IdentityHashMap<BlockEntity, Long> FAST_SKIP_FULL_PANELS = new IdentityHashMap<>(512);
    private static final IdentityHashMap<BlockEntity, Long> FAST_LIVE_DISPLAY_PANELS = new IdentityHashMap<>(1024);
    private static final IdentityHashMap<BlockEntity, Long> FAST_SKIP_HEADS = new IdentityHashMap<>(64);
    private static long fastSkipClearGen = Long.MIN_VALUE;
    private static ClientLevel fastSkipLevel;
    private static double cachedCamX, cachedCamY, cachedCamZ;
    private static boolean hasCachedCam;
    private static volatile boolean worldDirty = false;
    private static long lastWorldScanTick = Long.MIN_VALUE;
    private static long lastFastVerifyTick = Long.MIN_VALUE;
    private static volatile long assetGeneration = 0L;

    private MarkingGroups() {}

    static boolean needsLivePassengerDisplay(BlockEntity be) {
        if (!(be instanceof PassengerDisplayHost host)) return false;
        BlockState state = be.getBlockState();
        var mountProp = HexieBridges.signBlock().panelDisplayMount().property();
        if (!state.hasProperty(mountProp) || state.getValue(mountProp) == PanelDisplayMount.NONE) {
            return false;
        }
        String num = host.carriageNumber();
        if (num != null && !num.isEmpty()) return true;
        PassengerDisplayState data = host.passengerDisplay();
        if (data == null) return false;
        if (data.trainNumber() != null && !data.trainNumber().isBlank()) return true;
        return data.origin() != null && !data.origin().isBlank()
                && data.destination() != null && !data.destination().isBlank();
    }

    private static boolean hasStaticPanelContent(BlockState state, CRH2PartEntityView entity) {
        return entity.harmony(0) != 0 || entity.harmony(1) != 0
                || !entity.panelText(0).text().isEmpty() || !entity.panelText(1).text().isEmpty()
                || entity.hasAnyMarkingText()
                || !PassengerPanelModels.glass(state).isEmpty();
    }

    private static String ensureSharedGlassModel(HexieRenderEngine engine, BlockState state, long clearGen) {
        SharedGlassModel m = SHARED_GLASS_MODELS.get(state);
        if (m == null) {
            var quads = PassengerPanelModels.glass(state);
            if (quads.isEmpty()) return null;
            CompiledMesh mesh = BakedModelMeshCompiler.compileQuads(quads, "atlas:blocks:translucent", true);
            if (mesh.isEmpty()) return null;
            String geomId = "hexie:display_glass/" + NEXT_GLASS_MODEL_ID.getAndIncrement();
            m = new SharedGlassModel(geomId, mesh);
            SHARED_GLASS_MODELS.put(state, m);
        }
        if (m.registeredClearGen != clearGen) {
            engine.registerCompiledModel(m.geomId, m.mesh);
            m.registeredClearGen = clearGen;
        }
        return m.geomId;
    }

    private static void ensureAllGlassModelsRegistered(HexieRenderEngine engine, long clearGen) {
        if (SHARED_GLASS_MODELS.isEmpty()) return;
        for (SharedGlassModel m : SHARED_GLASS_MODELS.values()) {
            if (m.registeredClearGen != clearGen) {
                engine.registerCompiledModel(m.geomId, m.mesh);
                m.registeredClearGen = clearGen;
            }
        }
    }

    private static long fastPanelKey(BlockEntity be, CRH2PartEntityView entity) {
        return (((long) entity.overlayVersion()) << 32) | (System.identityHashCode(be.getBlockState()) & 0xFFFFFFFFL);
    }

    private static long panelTextHash(PanelTextView tv) {
        if (tv == null || tv.text().isEmpty()) return 0L;
        long h = tv.text().hashCode();
        h = h * 31L + tv.font().hashCode();
        h = h * 31L + tv.x();
        h = h * 31L + tv.y();
        h = h * 31L + Float.floatToIntBits(tv.size());
        h = h * 31L + Float.floatToIntBits(tv.spacing());
        return h;
    }

    static boolean isPanelGlassManaged(BlockEntity be) {
        return be instanceof CRH2PartEntityView part && handlePanelMarkingRender(part);
    }

    /**
     * Returns {@code true} when static markings/logos/display-glass on this world {@code CRH2PartEntity} are
     * owned and rendered on GPU by {@link HexieRenderEngine} (or there are no static markings/glass).
     */
    static boolean handlePanelMarkingRender(CRH2PartEntityView entity) {
        HexieRenderEngine engine = safeEngine();
        if (engine == null) return false;
        BlockEntity be = entity.asBlockEntity();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return false;

        long clearGen = engine.clearGeneration();
        if (fastSkipClearGen != clearGen || fastSkipLevel != mc.level) {
            FAST_SKIP_PANELS.clear();
            FAST_SKIP_FULL_PANELS.clear();
            FAST_LIVE_DISPLAY_PANELS.clear();
            FAST_SKIP_HEADS.clear();
            fastSkipClearGen = clearGen;
            fastSkipLevel = mc.level;
        }

        // Ultra-fast O(1) cache hit BEFORE touching StateHolder.hasProperty or String scans!
        long fKey = fastPanelKey(be, entity);
        if (!be.isRemoved()) {
            Long cached = FAST_SKIP_PANELS.get(be);
            if (cached != null && cached.longValue() == fKey) {
                return true;
            }
        }

        Level level = be.getLevel();
        if (level != mc.level) return false;

        BlockState state = be.getBlockState();
        if (!(state.getBlock() instanceof VehicleMarkingSurfaceView surface)
                || !surface.markingRoot(level, be.getBlockPos(), state).equals(be.getBlockPos())) {
            if (!be.isRemoved()) FAST_SKIP_PANELS.put(be, fKey);
            return true;
        }

        if (!hasStaticPanelContent(state, entity)) {
            if (TRACKED_PANELS.remove(be.getBlockPos()) != null) {
                worldDirty = true;
            }
            if (!be.isRemoved()) FAST_SKIP_PANELS.put(be, fKey);
            return true;
        }

        if (mc.level.getBlockEntity(be.getBlockPos()) != be) return false;

        BlockPos pos = be.getBlockPos().immutable();
        PanelSpec spec = capturePanelSpec(pos, state, entity);
        PanelSpec prev = TRACKED_PANELS.put(pos, spec);
        if (prev == null || prev.signature() != spec.signature()) {
            FAST_SKIP_PANELS.remove(be);
            FAST_SKIP_FULL_PANELS.remove(be);
            worldDirty = true;
            return false;
        }

        long ck = chunkKey(pos.getX() >> 4, pos.getZ() >> 4);
        WorldChunkGroup group = WORLD_CHUNKS.get(ck);
        if (group == null || group.groupId == 0L || !group.publishedPanels.contains(pos)) {
            return false;
        }
        var snap = engine.snapshot();
        if (snap != null && snap.sections().containsKey(group.groupId) && snap.world().containsKey(group.groupId)) {
            if (!be.isRemoved()) FAST_SKIP_PANELS.put(be, fKey);
            return true;
        }
        return false;
    }

    /**
     * Full world-BE skip check for {@code CRH2PartEntity} at Sodium HEAD:
     * skips completely when neither a live passenger display nor CPU fallback markings are needed.
     */
    static boolean shouldSkipWorldPanel(CRH2PartEntityView entity) {
        BlockEntity be = entity.asBlockEntity();
        HexieRenderEngine engine = safeEngine();
        if (engine != null && fastSkipClearGen == engine.clearGeneration() && !be.isRemoved()) {
            if (FAST_LIVE_DISPLAY_PANELS.containsKey(be)) {
                if (ClientRenderState.isIrisShadowPass()) return true;
                if (hasCachedCam) {
                    BlockPos bp = be.getBlockPos();
                    double dx = bp.getX() + 0.5 - cachedCamX;
                    double dy = bp.getY() + 0.5 - cachedCamY;
                    double dz = bp.getZ() + 0.5 - cachedCamZ;
                    return dx * dx + dy * dy + dz * dz > 49.0 * 49.0;
                }
                return false;
            }
            Long cachedFull = FAST_SKIP_FULL_PANELS.get(be);
            if (cachedFull != null && cachedFull.longValue() == fastPanelKey(be, entity)) {
                ClientRenderState.markFastSkipWorldBe(be);
                return true;
            }
        }
        if (!entity.hasVisualOverlay()) return true;
        if (ClientRenderState.isIrisShadowPass()) return true;
        if (!handlePanelMarkingRender(entity)) return false;
        if (needsLivePassengerDisplay(be)) {
            if (!be.isRemoved()) {
                FAST_LIVE_DISPLAY_PANELS.put(be, fastPanelKey(be, entity));
            }
            if (hasCachedCam) {
                BlockPos bp = be.getBlockPos();
                double dx = bp.getX() + 0.5 - cachedCamX;
                double dy = bp.getY() + 0.5 - cachedCamY;
                double dz = bp.getZ() + 0.5 - cachedCamZ;
                return dx * dx + dy * dy + dz * dz > 49.0 * 49.0;
            }
            return false;
        }
        if (!be.isRemoved()) {
            FAST_SKIP_FULL_PANELS.put(be, fastPanelKey(be, entity));
            ClientRenderState.markFastSkipWorldBe(be);
        }
        return true;
    }

    /**
     * Returns {@code true} when nose numbers on this world {@code CRH2HeadEntity} are blank or
     * owned and rendered on GPU by {@link HexieRenderEngine}.
     */
    static boolean handleHeadNumberRender(CRH2HeadEntityView head) {
        String num = head.number();
        if (num == null || num.isBlank()) {
            BlockEntity be = head.asBlockEntity();
            if (TRACKED_HEADS.remove(be.getBlockPos()) != null) {
                worldDirty = true;
            }
            return true;
        }
        HexieRenderEngine engine = safeEngine();
        if (engine == null) return false;
        BlockEntity be = head.asBlockEntity();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || be.getLevel() != mc.level) return false;

        long clearGen = engine.clearGeneration();
        if (fastSkipClearGen != clearGen || fastSkipLevel != mc.level) {
            FAST_SKIP_PANELS.clear();
            FAST_SKIP_FULL_PANELS.clear();
            FAST_LIVE_DISPLAY_PANELS.clear();
            FAST_SKIP_HEADS.clear();
            fastSkipClearGen = clearGen;
            fastSkipLevel = mc.level;
        }

        Direction facing = be.getBlockState().getValue(HexieBridges.carriageBlock().crh2HeadBlock().facing());
        long qSig = (((long) facing.ordinal()) << 32) ^ (num.hashCode() & 0xFFFFFFFFL);
        if (!be.isRemoved()) {
            Long cached = FAST_SKIP_HEADS.get(be);
            if (cached != null && cached.longValue() == qSig) {
                return true;
            }
        }
        if (mc.level.getBlockEntity(be.getBlockPos()) != be) return false;

        BlockPos pos = be.getBlockPos().immutable();
        HeadSpec spec = new HeadSpec(pos, facing, num);
        HeadSpec prev = TRACKED_HEADS.put(pos, spec);
        if (!spec.equals(prev)) {
            FAST_SKIP_HEADS.remove(be);
            worldDirty = true;
            return false;
        }

        long ck = chunkKey(pos.getX() >> 4, pos.getZ() >> 4);
        WorldChunkGroup group = WORLD_CHUNKS.get(ck);
        if (group == null || group.groupId == 0L || !group.publishedHeads.contains(pos)) {
            return false;
        }
        var snap = engine.snapshot();
        if (snap != null && snap.sections().containsKey(group.groupId) && snap.world().containsKey(group.groupId)) {
            if (!be.isRemoved()) {
                FAST_SKIP_HEADS.put(be, qSig);
                if (HexieRendererAdapter.isHeadBolsterManaged(head)) {
                    ClientRenderState.markFastSkipWorldBe(be);
                }
            }
            return true;
        }
        return false;
    }

    private static PanelSpec capturePanelSpec(BlockPos pos, BlockState state, CRH2PartEntityView entity) {
        boolean hasText = entity.hasAnyMarkingText();
        boolean hasGlass = !PassengerPanelModels.glass(state).isEmpty();
        return new PanelSpec(
                pos, state, hasGlass,
                entity.harmony(0), entity.harmony(1),
                entity.panelText(0), entity.panelText(1),
                hasText,
                hasText ? entity.markingStyle() : PanelMarkingStyle.EMU_3,
                hasText ? entity.markingColor() : 0,
                hasText && entity.descriptionLeft(),
                hasText ? entity.markingSlot() : 0,
                hasText ? entity.fields() : null,
                hasText ? entity.series25Fields() : null);
    }

    static void collectHostFrame(ClientLevel level, HexieRenderEngine engine, List<GroupPose> poses) {
        if (level == null || engine == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.gameRenderer != null && mc.gameRenderer.getMainCamera() != null) {
            Vec3 cp = mc.gameRenderer.getMainCamera().getPosition();
            cachedCamX = cp.x;
            cachedCamY = cp.y;
            cachedCamZ = cp.z;
            hasCachedCam = true;
        }
        if (TRACKED_PANELS.isEmpty() && TRACKED_HEADS.isEmpty() && WORLD_CHUNKS.isEmpty()) return;

        long tick = level.getGameTime();
        if ((!FAST_SKIP_FULL_PANELS.isEmpty() || !FAST_LIVE_DISPLAY_PANELS.isEmpty())
                && Math.abs(tick - lastFastVerifyTick) >= 4L) {
            lastFastVerifyTick = tick;
            var fit = FAST_SKIP_FULL_PANELS.entrySet().iterator();
            while (fit.hasNext()) {
                var e = fit.next();
                BlockEntity be = e.getKey();
                if (be.isRemoved()
                        || (be instanceof CRH2PartEntityView p && fastPanelKey(be, p) != e.getValue().longValue())
                        || needsLivePassengerDisplay(be)) {
                    ClientRenderState.unmarkFastSkipWorldBe(be);
                    FAST_SKIP_PANELS.remove(be);
                    fit.remove();
                    worldDirty = true;
                }
            }
            var lit = FAST_LIVE_DISPLAY_PANELS.entrySet().iterator();
            while (lit.hasNext()) {
                var e = lit.next();
                BlockEntity be = e.getKey();
                if (be.isRemoved()
                        || (be instanceof CRH2PartEntityView p && fastPanelKey(be, p) != e.getValue().longValue())
                        || !needsLivePassengerDisplay(be)) {
                    FAST_SKIP_PANELS.remove(be);
                    lit.remove();
                    worldDirty = true;
                }
            }
        }
        if (worldDirty || Math.abs(tick - lastWorldScanTick) >= 20L) {
            lastWorldScanTick = tick;
            worldDirty = false;
            syncWorldChunks(level, engine);
        }

        long clearGen = engine.clearGeneration();
        boolean ensuredGlass = false;
        for (WorldChunkGroup g : WORLD_CHUNKS.values()) {
            if (g.groupId == 0L || g.revision == null) continue;
            if (g.registeredClearGen != clearGen) {
                if (!ensuredGlass) {
                    ensureAllGlassModelsRegistered(engine, clearGen);
                    ensuredGlass = true;
                }
                if (!engine.hasGroup(g.groupId)) {
                    if (g.geomId != null && g.mesh != null) {
                        engine.registerCompiledModel(g.geomId, g.mesh);
                    }
                    engine.structure(g.revision);
                }
                g.registeredClearGen = clearGen;
            }
            if (g.cachedPose == null) {
                g.cachedPose = new GroupPose(g.groupId, GroupPose.ROOT, Pose.IDENTITY, Optional.empty());
            }
            poses.add(g.cachedPose);
        }
    }

    private static void syncWorldChunks(ClientLevel level, HexieRenderEngine engine) {
        var panelsByChunk = new HashMap<Long, List<PanelSpec>>();
        var headsByChunk = new HashMap<Long, List<HeadSpec>>();

        var pit = TRACKED_PANELS.entrySet().iterator();
        while (pit.hasNext()) {
            var e = pit.next();
            BlockPos pos = e.getKey();
            int cx = pos.getX() >> 4, cz = pos.getZ() >> 4;
            if (!level.hasChunk(cx, cz)) {
                pit.remove();
                continue;
            }
            BlockEntity be = level.getBlockEntity(pos);
            if (!(be instanceof CRH2PartEntityView entity) || be.isRemoved() || !hasStaticPanelContent(be.getBlockState(), entity)) {
                if (be != null) FAST_SKIP_PANELS.remove(be);
                pit.remove();
                continue;
            }
            BlockState state = be.getBlockState();
            if (!(state.getBlock() instanceof VehicleMarkingSurfaceView surface)
                    || !surface.markingRoot(level, pos, state).equals(pos)) {
                FAST_SKIP_PANELS.remove(be);
                pit.remove();
                continue;
            }
            PanelSpec live = capturePanelSpec(pos, state, entity);
            e.setValue(live);
            panelsByChunk.computeIfAbsent(chunkKey(cx, cz), k -> new ArrayList<>(4)).add(live);
        }

        var hit = TRACKED_HEADS.entrySet().iterator();
        while (hit.hasNext()) {
            var e = hit.next();
            BlockPos pos = e.getKey();
            int cx = pos.getX() >> 4, cz = pos.getZ() >> 4;
            if (!level.hasChunk(cx, cz)) {
                hit.remove();
                continue;
            }
            BlockEntity be = level.getBlockEntity(pos);
            if (!(be instanceof CRH2HeadEntityView head) || be.isRemoved() || head.number().isBlank()) {
                if (be != null) FAST_SKIP_HEADS.remove(be);
                hit.remove();
                continue;
            }
            Direction facing = be.getBlockState().getValue(HexieBridges.carriageBlock().crh2HeadBlock().facing());
            HeadSpec live = new HeadSpec(pos, facing, head.number());
            e.setValue(live);
            headsByChunk.computeIfAbsent(chunkKey(cx, cz), k -> new ArrayList<>(2)).add(live);
        }

        var allChunks = new HashSet<Long>(panelsByChunk.keySet());
        allChunks.addAll(headsByChunk.keySet());

        RenderBridge bridge = ClientRenderState.bridge();
        String dim = level.dimension().location().toString();
        long clearGen = engine.clearGeneration();

        for (Long ckObj : allChunks) {
            long ck = ckObj.longValue();
            List<PanelSpec> panels = panelsByChunk.getOrDefault(ckObj, List.of());
            List<HeadSpec> heads = headsByChunk.getOrDefault(ckObj, List.of());
            if (panels.size() > 1) panels.sort(Comparator.comparingLong(p -> p.pos().asLong()));
            if (heads.size() > 1) heads.sort(Comparator.comparingLong(h -> h.pos().asLong()));

            long sig = 17L * 31L + assetGeneration;
            for (PanelSpec p : panels) sig = sig * 31L + p.signature();
            for (HeadSpec h : heads) sig = sig * 31L + h.signature();

            WorldChunkGroup group = WORLD_CHUNKS.get(ckObj);
            if (group != null && group.sig == sig && group.groupId != 0L && engine.hasGroup(group.groupId)) {
                continue;
            }

            var tris = new ArrayList<CompiledMesh.Tri>((panels.size() + heads.size()) * 8);
            var okPanels = new HashSet<BlockPos>(panels.size());
            var okHeads = new HashSet<BlockPos>(heads.size());
            var glassRefs = new ArrayList<ModelRef>(panels.size());
            int[] faceIdBox = {0};

            for (PanelSpec p : panels) {
                int mark = tris.size();
                if (appendPanelTris(p, tris, faceIdBox)) {
                    okPanels.add(p.pos());
                    if (p.hasGlass) {
                        String glassGeom = ensureSharedGlassModel(engine, p.state, clearGen);
                        if (glassGeom != null) {
                            glassRefs.add(new ModelRef(
                                    glassGeom,
                                    "atlas:blocks:translucent",
                                    new Pose(new Vec(p.pos.getX(), p.pos.getY(), p.pos.getZ()), 0.0, 0.0, 0.0, 1.0)));
                        }
                    }
                } else {
                    while (tris.size() > mark) tris.remove(tris.size() - 1);
                }
            }
            for (HeadSpec h : heads) {
                int mark = tris.size();
                if (appendHeadTris(h, tris, faceIdBox)) {
                    okHeads.add(h.pos());
                } else {
                    while (tris.size() > mark) tris.remove(tris.size() - 1);
                }
            }

            if (tris.isEmpty() && glassRefs.isEmpty()) {
                if (group != null) {
                    if (group.groupId != 0L) engine.removeGroup(group.groupId);
                    if (group.geomId != null) engine.unregisterModel(group.geomId);
                    WORLD_CHUNKS.remove(ckObj);
                }
                continue;
            }

            int cx = (int) (ck >> 32);
            int cz = (int) ck;
            if (group == null) {
                group = new WorldChunkGroup();
                group.groupId = NEXT_WORLD_GROUP_ID.getAndIncrement();
                group.geomId = "hexie:marking_world_" + cx + "_" + cz;
                WORLD_CHUNKS.put(ckObj, group);
            }

            var refs = new ArrayList<ModelRef>(glassRefs.size() + (tris.isEmpty() ? 0 : 1));
            CompiledMesh mesh = null;
            if (!tris.isEmpty()) {
                // Sort by (materialId, argb) so CompiledMesh.of emits minimal submeshes per chunk!
                tris.sort((a, b) -> {
                    int c = a.materialId().compareTo(b.materialId());
                    return c != 0 ? c : Integer.compare(a.argb(), b.argb());
                });
                mesh = CompiledMesh.of(tris);
                engine.registerCompiledModel(group.geomId, mesh);
                refs.add(new ModelRef(group.geomId, "atlas:blocks", Pose.IDENTITY));
            } else if (group.mesh != null && group.geomId != null) {
                engine.unregisterModel(group.geomId);
            }
            refs.addAll(glassRefs);

            StructureRevision rev = new StructureRevision(
                    group.groupId,
                    HexieRendererAdapter.nextRevision(),
                    new SurfaceHostId.World(dim, new Cell(cx, 0, cz)),
                    refs,
                    List.of());
            bridge.structure(rev);
            group.mesh = mesh;
            group.revision = rev;
            group.cachedPose = new GroupPose(group.groupId, GroupPose.ROOT, Pose.IDENTITY, Optional.empty());
            group.sig = sig;
            group.registeredClearGen = clearGen;
            group.publishedPanels.clear();
            group.publishedPanels.addAll(okPanels);
            group.publishedHeads.clear();
            group.publishedHeads.addAll(okHeads);
        }

        var chunkIt = WORLD_CHUNKS.entrySet().iterator();
        while (chunkIt.hasNext()) {
            var e = chunkIt.next();
            if (allChunks.contains(e.getKey())) continue;
            WorldChunkGroup g = e.getValue();
            if (g.groupId != 0L) engine.removeGroup(g.groupId);
            if (g.geomId != null) engine.unregisterModel(g.geomId);
            chunkIt.remove();
        }
    }

    private static boolean appendPanelTris(PanelSpec p, List<CompiledMesh.Tri> out, int[] faceIdBox) {
        if (!(p.state.getBlock() instanceof VehicleMarkingSurfaceView block)) return false;
        AABB localBounds = block.markingBounds(p.state);
        Matrix4f baseMat = new Matrix4f()
                .translate(p.pos.getX() + 0.5f, p.pos.getY(), p.pos.getZ() + 0.5f)
                .rotate(Axis.YP.rotationDegrees(switch (block.markingFacing(p.state)) {
                    case EAST -> -90f;
                    case SOUTH -> 180f;
                    case WEST -> 90f;
                    default -> 0f;
                }))
                .translate(-0.5f, 0f, -0.5f);

        int slots = block.markingSlots(p.state);
        for (int slot = 0; slot < slots; slot++) {
            PanelTextView label = slot == 0 ? p.t0 : p.t1;
            if (label != null && !label.text().isEmpty()) {
                float x = (float) (localBounds.minX + slot + .5 + label.x() / 64d);
                float y = (float) ((localBounds.minY + localBounds.maxY) / 2 + label.y() / 64d);
                var profile = ResourceLocation.parse(label.font());
                boolean ok = SignTextRenderer.collectLineQuads(
                        profile, label.text(), x, y, label.size() / 16f, Float.MAX_VALUE,
                        0xFF171717, SignTextRenderer.Alignment.CENTER,
                        SignTextRenderer.verticalOnly((px, py) -> new Vec3(px, py, block.markingDepth(py) + .003)),
                        label.spacing() / 100f,
                        (tex, p0, p1, p2, p3, u0, v0, u1, v1, argb) ->
                                emitTransformedQuad(out, faceIdBox, baseMat, "tex:" + tex, p0, p1, p2, p3, u0, v0, u1, v1, argb));
                if (!ok) return false;
            }
            int harmonyVal = slot == 0 ? p.h0 : p.h1;
            if (harmonyVal != 0) {
                boolean right = harmonyVal == 2;
                var layout = HexieBridges.carriageBlock().harmonyMarking().layout(
                        localBounds.minX + slot,
                        localBounds.maxY + block.harmonyMarkingOffsetY(),
                        right);
                String mat = "tex:" + (right ? HARMONY_RIGHT : HARMONY_LEFT);
                double l = layout.left(), t = layout.top(), w = layout.width(), h = layout.height();
                Vec3 p0 = new Vec3(l, t - h, block.markingDepth(t - h) + .002);
                Vec3 p1 = new Vec3(l + w, t - h, block.markingDepth(t - h) + .002);
                Vec3 p2 = new Vec3(l + w, t, block.markingDepth(t) + .002);
                Vec3 p3 = new Vec3(l, t, block.markingDepth(t) + .002);
                emitTransformedQuad(out, faceIdBox, baseMat, mat, p0, p1, p2, p3, 0f, 0f, 1f, 1f, 0xFFFFFFFF);
            }
        }

        if (p.hasText) {
            double cellLeft = localBounds.minX + (slots > 1 ? p.slot : 0);
            int argb = 0xFF000000 | (p.color & 0xFFFFFF);
            if (p.style == PanelMarkingStyle.SERIES_25) {
                String[] fields = p.s25Fields;
                if (fields != null && fields.length >= 5) {
                    float[] widths = new float[5];
                    for (int i = 0; i < 5; i++) {
                        widths[i] = SignTextMetrics.width(series25Profile(i), fields[i], 8, 180);
                    }
                    var layout = CarriageMarkingLayout.arrange(widths, p.descLeft);
                    if (layout.width() > 0) {
                        float originX = (float) (p.descLeft
                                ? cellLeft + 1 - SERIES25_INSET - layout.width() * SERIES25_UNIT
                                : cellLeft + SERIES25_INSET);
                        for (int i = 0; i < 5; i++) {
                            if (fields[i] == null || fields[i].isBlank()) continue;
                            var part = layout.parts()[i];
                            float partX = originX + part.x() * SERIES25_UNIT;
                            float partTopY = SERIES25_TOP_Y - part.y() * SERIES25_UNIT;
                            float sx = part.scaleX() * SERIES25_UNIT;
                            float sy = part.scaleY() * SERIES25_UNIT;
                            boolean ok = SignTextRenderer.collectLineQuads(
                                    series25Profile(i), fields[i], 0, 0, 8, 180, argb,
                                    SignTextRenderer.Alignment.LEFT,
                                    SignTextRenderer.verticalOnly((lx, ly) -> {
                                        double px = partX + lx * sx;
                                        double py = partTopY + ly * sy;
                                        return new Vec3(px, py, block.markingDepth(py) + .002);
                                    }),
                                    0f,
                                    (tex, p0, p1, p2, p3, u0, v0, u1, v1, col) ->
                                            emitTransformedQuad(out, faceIdBox, baseMat, "tex:" + tex, p0, p1, p2, p3, u0, v0, u1, v1, col));
                            if (!ok) return false;
                        }
                    }
                }
            } else {
                String[] fields = p.emuFields;
                if (fields != null && fields.length >= 3) {
                    double anchor = p.descLeft ? cellLeft + EDGE_INSET : cellLeft + 1 - EDGE_INSET;
                    Matrix4f emuMat = new Matrix4f(baseMat)
                            .translate((float) anchor, HeadNumberRenderer.NUMBER_BOTTOM - 1f, (float) (block.markingDepth(1) + .002));
                    float height = HeadNumberRenderer.NUMBER_HEIGHT, maxWidth = HeadNumberRenderer.NUMBER_WIDTH;
                    float numberWidth = SignTextMetrics.width(HeadNumberRenderer.FONT, fields[0], height, maxWidth);
                    float chineseWidth = SignTextMetrics.width(CHINESE_FONT, fields[1], .092f, DESCRIPTION_WIDTH);
                    float englishWidth = SignTextMetrics.width(SignLettering.VEHICLE_PINYIN, fields[2], .044f, DESCRIPTION_WIDTH);
                    float descriptionWidth = Math.max(chineseWidth, englishWidth);
                    float descriptionCenter = p.descLeft ? descriptionWidth / 2 : -descriptionWidth / 2;
                    float numberLeft = p.descLeft ? descriptionWidth + GAP : -descriptionWidth - GAP - numberWidth;

                    if (!emitEmuLine(out, faceIdBox, emuMat, HeadNumberRenderer.FONT, fields[0],
                            numberLeft, 0f, height, maxWidth, argb, SignTextRenderer.Alignment.LEFT)) return false;
                    if (!emitEmuLine(out, faceIdBox, emuMat, CHINESE_FONT, fields[1],
                            descriptionCenter, .06f, .092f, DESCRIPTION_WIDTH, argb, SignTextRenderer.Alignment.CENTER)) return false;
                    if (!emitEmuLine(out, faceIdBox, emuMat, SignLettering.VEHICLE_PINYIN, fields[2],
                            descriptionCenter, 0f, .044f, DESCRIPTION_WIDTH, argb, SignTextRenderer.Alignment.CENTER)) return false;
                }
            }
        }
        return true;
    }

    private static boolean emitEmuLine(List<CompiledMesh.Tri> out, int[] faceIdBox, Matrix4f mat,
                                       ResourceLocation font, String text, float x, float bottom,
                                       float height, float maxWidth, int argb, SignTextRenderer.Alignment align) {
        if (text == null || text.isBlank()) return true;
        float inkHeight = SignTextMetrics.height(font, text, height, maxWidth);
        return SignTextRenderer.collectLineQuads(font, text, x, bottom + inkHeight, height, maxWidth, argb,
                align, SignTextRenderer.FLAT_SURFACE, 0f,
                (tex, p0, p1, p2, p3, u0, v0, u1, v1, col) ->
                        emitTransformedQuad(out, faceIdBox, mat, "tex:" + tex, p0, p1, p2, p3, u0, v0, u1, v1, col));
    }

    private static boolean appendHeadTris(HeadSpec h, List<CompiledMesh.Tri> out, int[] faceIdBox) {
        Matrix4f mat = new Matrix4f()
                .translate(h.pos.getX() + 0.5f, h.pos.getY(), h.pos.getZ() + 0.5f)
                .rotate(Axis.YP.rotationDegrees(switch (h.facing) {
                    case EAST -> -90f;
                    case SOUTH -> 180f;
                    case WEST -> 90f;
                    default -> 0f;
                }))
                .translate(-0.5f, 0f, -0.5f);
        float inkHeight = SignTextMetrics.height(HeadNumberRenderer.FONT, h.number,
                HeadNumberRenderer.NUMBER_HEIGHT, HeadNumberRenderer.NUMBER_WIDTH);
        float inkWidth = SignTextMetrics.width(HeadNumberRenderer.FONT, h.number,
                HeadNumberRenderer.NUMBER_HEIGHT, HeadNumberRenderer.NUMBER_WIDTH);
        float centerZ = HeadNumberRenderer.NUMBER_DOOR_EDGE_Z - inkWidth / 2f;

        for (int side : new int[]{-1, 1}) {
            boolean ok = SignTextRenderer.collectLineQuads(
                    HeadNumberRenderer.FONT, h.number, 0f, inkHeight,
                    HeadNumberRenderer.NUMBER_HEIGHT, HeadNumberRenderer.NUMBER_WIDTH,
                    0xFF171717, SignTextRenderer.Alignment.CENTER,
                    (x, y) -> {
                        double z = centerZ - side * x;
                        double worldY = HeadNumberRenderer.NUMBER_BOTTOM + y;
                        double rightX = HeadNumberRenderer.surfaceX(worldY, z) + .002;
                        return new Vec3(side > 0 ? rightX : 1 - rightX, worldY, z);
                    },
                    0f,
                    (tex, p0, p1, p2, p3, u0, v0, u1, v1, col) ->
                            emitTransformedQuad(out, faceIdBox, mat, "tex:" + tex, p0, p1, p2, p3, u0, v0, u1, v1, col));
            if (!ok) return false;
        }
        return true;
    }

    private static void emitTransformedQuad(List<CompiledMesh.Tri> out, int[] faceIdBox, Matrix4f mat,
                                            String material, Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3,
                                            float u0, float v0, float u1, float v1, int argb) {
        Vec wp0 = transformPoint(mat, p0);
        Vec wp1 = transformPoint(mat, p1);
        Vec wp2 = transformPoint(mat, p2);
        Vec wp3 = transformPoint(mat, p3);
        Vec rawN = wp1.minus(wp0).cross(wp2.minus(wp0));
        double len = Math.sqrt(rawN.dot(rawN));
        Vec n = len > 1e-12 ? rawN.times(1.0 / len) : new Vec(0, 0, 1);

        // Match SignTextRenderer vertex UV mapping: p0=(u0,v1), p1=(u1,v1), p2=(u1,v0), p3=(u0,v0)
        var vv0 = new CompiledMesh.Vertex(wp0, n, u0, v1);
        var vv1 = new CompiledMesh.Vertex(wp1, n, u1, v1);
        var vv2 = new CompiledMesh.Vertex(wp2, n, u1, v0);
        var vv3 = new CompiledMesh.Vertex(wp3, n, u0, v0);

        out.add(new CompiledMesh.Tri(faceIdBox[0]++, vv0, vv1, vv2, material, argb, true));
        out.add(new CompiledMesh.Tri(faceIdBox[0]++, vv0, vv2, vv3, material, argb, true));
    }

    private static Vec transformPoint(Matrix4f m, Vec3 p) {
        Vector3f v = m.transformPosition((float) p.x, (float) p.y, (float) p.z, new Vector3f());
        return new Vec(v.x, v.y, v.z);
    }

    private static ResourceLocation series25Profile(int index) {
        return index == 0 ? SignLettering.VEHICLE_CHINESE
                : index == 1 ? SignLettering.VEHICLE_PINYIN : SignLettering.VEHICLE_CODE;
    }

    private static long chunkKey(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }

    static void onSignResourcesReloaded() {
        assetGeneration++;
        SHARED_GLASS_MODELS.clear();
        FAST_SKIP_PANELS.clear();
        FAST_SKIP_FULL_PANELS.clear();
        FAST_LIVE_DISPLAY_PANELS.clear();
        FAST_SKIP_HEADS.clear();
        worldDirty = true;
    }

    static void onLevelUnload(HexieRenderEngine engine) {
        if (engine != null) {
            for (WorldChunkGroup g : WORLD_CHUNKS.values()) {
                if (g.groupId != 0L) engine.removeGroup(g.groupId);
                if (g.geomId != null) engine.unregisterModel(g.geomId);
            }
            for (SharedGlassModel m : SHARED_GLASS_MODELS.values()) {
                engine.unregisterModel(m.geomId);
            }
        }
        SHARED_GLASS_MODELS.clear();
        WORLD_CHUNKS.clear();
        TRACKED_PANELS.clear();
        TRACKED_HEADS.clear();
        FAST_SKIP_PANELS.clear();
        FAST_SKIP_FULL_PANELS.clear();
        FAST_LIVE_DISPLAY_PANELS.clear();
        FAST_SKIP_HEADS.clear();
        fastSkipLevel = null;
        fastSkipClearGen = Long.MIN_VALUE;
        hasCachedCam = false;
        worldDirty = false;
        lastWorldScanTick = Long.MIN_VALUE;
    }

    private static HexieRenderEngine safeEngine() {
        return ClientRenderState.demo != null ? ClientRenderState.engine() : null;
    }
}
