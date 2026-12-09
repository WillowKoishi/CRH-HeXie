package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.sticker.StickerChunkIndex;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerEditorController;
import willow.train.hexie.custom.sticker.StickerEditorController.HudOverlayInfo;
import willow.train.hexie.custom.sticker.StickerEditorController.InteractionOutcome;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerToolState;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.CustomStickerItem;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlockEntity;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlockEntity;
import willow.train.hexie.mc.neoforge1211.mixin.CameraAccessor;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;
import willow.train.hexie.render.ProceduralMeshSpec;

/**
 * Thin NeoForge 1.21.1 client adapter for Free Sticker (随心贴), delegating all domain state,
 * chunk indexing, tool interaction rules, preview/HUD computation, and API-6 Channel E/F payloads
 * directly to {@code :core} {@link StickerEditorController}, {@link StickerToolState}, and
 * {@link StickerChunkIndex}.
 *
 * <p>Invariants:
 * <ul>
 *   <li>Exposes {@link #allEntries()} and {@link #entriesInRegion(Cell, Cell)} covering BOTH
 *       {@link StickerMode#WINDOW} and {@link StickerMode#DECAL} stickers;</li>
 *   <li>White Brush ({@code hexie:brush}) removes stickers ONLY and never opens settings/editor;</li>
 *   <li>No chunk-unload cache eviction (clears only on level unload / disconnect).</li>
 * </ul>
 */
public final class StickerClientController {
    private static final StickerEditorController CORE =
            new StickerEditorController(StickerToolState.shared(), new StickerChunkIndex());
    private static final Map<Long, Long> CHUNK_REVISIONS = new ConcurrentHashMap<>();
    private static volatile String activeDimensionId;

    private static volatile boolean hooksInstalled;

    static {
        CORE.state().setLiveOverrideListener(entry -> {
            CORE.setLiveOverride(entry);
            rebuildChannelFOpenings();
        });
    }

    private StickerClientController() {}

    public static synchronized void installInputHooks() {
        if (hooksInstalled) return;
        hooksInstalled = true;
        NeoForge.EVENT_BUS.addListener(StickerClientController::onMouseScroll);
        NeoForge.EVENT_BUS.addListener(StickerClientController::onComputeCameraAngles);
        NeoForge.EVENT_BUS.addListener(StickerClientController::onRenderGui);
        NeoForge.EVENT_BUS.addListener(StickerClientController::onChunkUnload);
        NeoForge.EVENT_BUS.addListener(StickerClientController::onLevelUnload);
        CustomNetworkHandlers.setClientStickerChunkSyncReceiver(StickerClientController::onChunkSync);
        CustomClientAssetCache.installRecoveryReceivers();
    }

    /** Returns the backing pure-Java {@code :core} {@link StickerEditorController}. */
    public static StickerEditorController controller() {
        return CORE;
    }

    /** Returns the backing pure-Java {@code :core} {@link StickerToolState}. */
    public static StickerToolState toolState() {
        return CORE.state();
    }

    public static long decalRevision() {
        return CORE.decalRevision();
    }

    public static long cutoutEpoch() {
        return CORE.cutoutEpoch();
    }

    public static boolean isFreeCamActive() {
        return CORE.state().isFreeCamActive();
    }

    public static int activeGizmoAxis() {
        return CORE.state().activeGizmoAxis().ordinal();
    }

    public static boolean isHoldingCustomSticker(Player player) {
        return heldMode(player) != null;
    }

    public static StickerMode heldMode(Player player) {
        if (player == null) return null;
        ItemStack main = player.getMainHandItem();
        if (main.getItem() instanceof CustomStickerItem c) return c.mode();
        ItemStack off = player.getOffhandItem();
        if (off.getItem() instanceof CustomStickerItem c) return c.mode();
        return null;
    }

    public static void openSettingsScreen(StickerMode mode) {
        if (mode != null) {
            Minecraft.getInstance().setScreen(new StickerModeScreen(mode));
        }
    }

    /** Direct 1-click placement or Free-Camera edit entry (1:1 {@code H:\hexie} parity via {@code :core}). */
    public static boolean handleRightClickBlock(BlockPos pos, Direction facing, Vec3 hitLocation, StickerMode mode) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || pos == null || facing == null || mode == null) return false;
        Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
        Face face = NeoForgeLevelBlockSpace.toFace(facing);
        Vec hitVec = hitLocation != null
                ? new Vec(hitLocation.x, hitLocation.y, hitLocation.z)
                : StickerPlaneMath.faceCenter(cell, face);
        InteractionOutcome outcome = CORE.handleRightClickBlock(cell, face, hitVec, mode, Screen.hasControlDown());
        return dispatchOutcome(mc, outcome);
    }

    /** White Brush ({@code hexie:brush}) removal ONLY — never opens settings/editor or places. */
    public static boolean handleBrushRemove(BlockPos pos, Direction facing) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || pos == null || facing == null) return false;
        InteractionOutcome outcome = CORE.handleBrushRemove(
                NeoForgeLevelBlockSpace.toCell(pos),
                NeoForgeLevelBlockSpace.toFace(facing));
        return dispatchOutcome(mc, outcome);
    }

    private static boolean dispatchOutcome(Minecraft mc, InteractionOutcome outcome) {
        return switch (outcome) {
            case InteractionOutcome.Pass ignored -> false;
            case InteractionOutcome.OpenSettings os -> {
                mc.setScreen(new StickerModeScreen(os.mode()));
                yield true;
            }
            case InteractionOutcome.StartFreeCamEdit edit -> {
                mc.setScreen(new StickerEditorScreen(edit.entry()));
                yield true;
            }
            case InteractionOutcome.PlaceWindow pw -> {
                applyOptimisticLocalEntry(pw.entry());
                CustomNetworkHandlers.sendStickerUpsert(pw.entry());
                yield true;
            }
            case InteractionOutcome.PlaceDecal pd -> {
                CustomClientAssetCache.putLocalBlob(AssetKind.STICKER_PNG, pd.imageHash(), pd.pngBytes());
                if (!pd.alreadyUploadedInSession() && mc.getConnection() != null) {
                    CustomNetworkHandlers.sendStickerImageUpload(pd.pngBytes());
                    CORE.state().markHashUploaded(pd.imageHash());
                }
                applyOptimisticLocalEntry(pd.entry());
                CustomNetworkHandlers.sendStickerUpsert(pd.entry());
                yield true;
            }
            case InteractionOutcome.RequireLocalImage req -> {
                if (mc.player != null) {
                    mc.player.displayClientMessage(Component.translatable(req.messageKey()), true);
                }
                yield true;
            }
            case InteractionOutcome.RemoveSticker rem -> {
                CustomNetworkHandlers.sendStickerRemove(
                        NeoForgeLevelBlockSpace.toBlockPos(rem.pos()),
                        NeoForgeLevelBlockSpace.toDirection(rem.facing()));
                yield true;
            }
        };
    }

    /** Returns the active Free-Camera editing entry or live placement preview entry. */
    public static StickerEntry activePreviewOrEditing() {
        if (CORE.state().isFreeCamActive()) {
            return CORE.state().editingEntry();
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return null;
        StickerMode mode = heldMode(mc.player);
        if (mode == null) return null;
        if (!(mc.hitResult instanceof BlockHitResult bhr) || bhr.getType() != HitResult.Type.BLOCK) return null;
        return CORE.activePreviewOrEditing(
                mode,
                NeoForgeLevelBlockSpace.toCell(bhr.getBlockPos()),
                NeoForgeLevelBlockSpace.toFace(bhr.getDirection()),
                new Vec(bhr.getLocation().x, bhr.getLocation().y, bhr.getLocation().z),
                Screen.hasControlDown(),
                mc.screen != null);
    }

    /** Returns the active Ctrl 16x16 precision snap when holding {@code window_sticker} + Ctrl. */
    public static StickerPlaneMath.PrecisionSnap activePrecisionSnap() {
        if (CORE.state().isFreeCamActive() || !Screen.hasControlDown()) return null;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null) return null;
        StickerMode mode = heldMode(mc.player);
        if (mode != StickerMode.WINDOW) return null;
        if (!(mc.hitResult instanceof BlockHitResult bhr) || bhr.getType() != HitResult.Type.BLOCK) return null;
        return CORE.activePrecisionSnap(
                mode,
                NeoForgeLevelBlockSpace.toCell(bhr.getBlockPos()),
                NeoForgeLevelBlockSpace.toFace(bhr.getDirection()),
                new Vec(bhr.getLocation().x, bhr.getLocation().y, bhr.getLocation().z),
                true);
    }

    /**
     * Collects frontmost outward-facing {@link SurfaceQuad}s of affected blocks (including multi-block OBJ
     * roots and FreePaint surfaces) for {@code :core} {@link willow.train.hexie.custom.sticker.StickerWindowPreviewClipper}.
     */
    public static List<SurfaceQuad> collectFrontmostOutwardQuads(Level level, Cell anchorCell, Face face,
                                                                 Set<Cell> affected) {
        if (level == null || anchorCell == null || face == null) return List.of();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return List.of();
        var dispatcher = mc.getBlockRenderer();
        RandomSource rand = RandomSource.create();
        Direction facing = NeoForgeLevelBlockSpace.toDirection(face);
        Direction behind = facing.getOpposite();
        Vec outN = StickerPlaneMath.outward(face);
        Vec uAxis = StickerPlaneMath.axisU(face);
        Vec planeOrigin = StickerPlaneMath.faceCenter(anchorCell, face);
        BlockPos uStep = new BlockPos(
                (int) Math.round(uAxis.x()), (int) Math.round(uAxis.y()), (int) Math.round(uAxis.z()));

        Set<BlockPos> sampleBlocks = new LinkedHashSet<>();
        Set<Cell> cells = (affected == null || affected.isEmpty()) ? Set.of(anchorCell) : affected;
        for (Cell c : cells) {
            BlockPos bp = NeoForgeLevelBlockSpace.toBlockPos(c);
            sampleBlocks.add(bp);
            sampleBlocks.add(bp.relative(behind));
            sampleBlocks.add(bp.above());
            sampleBlocks.add(bp.above(2));
            sampleBlocks.add(bp.below());
            sampleBlocks.add(bp.below(2));
            if (!uStep.equals(BlockPos.ZERO)) {
                sampleBlocks.add(bp.offset(uStep));
                sampleBlocks.add(bp.subtract(uStep));
            }
        }
        List<BlockPos> resolvedRoots = new ArrayList<>();
        for (BlockPos bp : sampleBlocks) {
            if (!level.hasChunk(bp.getX() >> 4, bp.getZ() >> 4)) continue;
            BlockState st = level.getBlockState(bp);
            if (st.isAir()) continue;
            var owner = willow.train.hexie.mc.neoforge1211.carbody.PartStructures.resolve(level, bp, st);
            if (owner != null && owner.pos() != null && !sampleBlocks.contains(owner.pos())) {
                resolvedRoots.add(owner.pos());
            }
        }
        sampleBlocks.addAll(resolvedRoots);

        List<SurfaceQuad> result = new ArrayList<>();
        for (BlockPos bp : sampleBlocks) {
            if (!level.hasChunk(bp.getX() >> 4, bp.getZ() >> 4)) continue;
            BlockState state = level.getBlockState(bp);
            if (state.isAir()) continue;

            List<SurfaceQuad> blockOutward = new ArrayList<>();
            double maxOutDist = Double.NEGATIVE_INFINITY;

            BlockEntity be = level.getBlockEntity(bp);
            ProceduralMeshSpec procedural = sampleFreePaintProceduralMesh(state, be);
            if (procedural != null && !procedural.isEmpty()) {
                double ox = bp.getX(), oy = bp.getY(), oz = bp.getZ();
                for (ProceduralMeshSpec.Tri t : procedural.triangles()) {
                    Vec p0 = new Vec(ox + t.ax(), oy + t.ay(), oz + t.az());
                    Vec p1 = new Vec(ox + t.bx(), oy + t.by(), oz + t.bz());
                    Vec p2 = new Vec(ox + t.cx(), oy + t.cy(), oz + t.cz());
                    Vec qn = p1.sub(p0).cross(p2.sub(p0));
                    double len = qn.length();
                    if (len <= 1e-8) continue;
                    qn = qn.scale(1.0 / len);
                    if (qn.dot(outN) < 0.25) continue;
                    Vec centroid = new Vec(
                            (p0.x() + p1.x() + p2.x()) / 3.0,
                            (p0.y() + p1.y() + p2.y()) / 3.0,
                            (p0.z() + p1.z() + p2.z()) / 3.0);
                    double dOut = centroid.sub(planeOrigin).dot(outN);
                    if (dOut < -1.05 || dOut > 0.85) continue;
                    maxOutDist = Math.max(maxOutDist, dOut);
                    blockOutward.add(new SurfaceQuad(p0, p1, p2, p2, qn, dOut));
                }
            } else {
                var model = dispatcher.getBlockModel(state);
                List<BakedQuad> quads = new ArrayList<>();
                var renderTypes = model.getRenderTypes(state, rand, ModelData.EMPTY);
                for (RenderType rt : renderTypes) {
                    rand.setSeed(state.getSeed(bp));
                    quads.addAll(model.getQuads(state, facing, rand, ModelData.EMPTY, rt));
                    rand.setSeed(state.getSeed(bp));
                    quads.addAll(model.getQuads(state, null, rand, ModelData.EMPTY, rt));
                }
                if (quads.isEmpty()) {
                    rand.setSeed(state.getSeed(bp));
                    quads.addAll(model.getQuads(state, facing, rand, ModelData.EMPTY, null));
                    rand.setSeed(state.getSeed(bp));
                    quads.addAll(model.getQuads(state, null, rand, ModelData.EMPTY, null));
                }

                for (BakedQuad q : quads) {
                    int[] vd = q.getVertices();
                    if (vd.length < 32) continue;
                    Vec[] p = new Vec[4];
                    for (int i = 0; i < 4; i++) {
                        int o = i * 8;
                        p[i] = new Vec(
                                bp.getX() + Float.intBitsToFloat(vd[o]),
                                bp.getY() + Float.intBitsToFloat(vd[o + 1]),
                                bp.getZ() + Float.intBitsToFloat(vd[o + 2]));
                    }
                    Vec qn = p[1].sub(p[0]).cross(p[2].sub(p[0]));
                    double len = qn.length();
                    if (len <= 1e-8) continue;
                    qn = qn.scale(1.0 / len);
                    if (qn.dot(outN) < 0.25) continue;
                    Vec centroid = new Vec(
                            (p[0].x() + p[1].x() + p[2].x() + p[3].x()) * 0.25,
                            (p[0].y() + p[1].y() + p[2].y() + p[3].y()) * 0.25,
                            (p[0].z() + p[1].z() + p[2].z() + p[3].z()) * 0.25);
                    double dOut = centroid.sub(planeOrigin).dot(outN);
                    if (dOut < -1.05 || dOut > 0.85) continue;
                    maxOutDist = Math.max(maxOutDist, dOut);
                    blockOutward.add(new SurfaceQuad(p[0], p[1], p[2], p[3], qn, dOut));
                }
            }
            for (SurfaceQuad sq : blockOutward) {
                if (sq.outDist() >= maxOutDist - 0.35) {
                    result.add(sq);
                }
            }
        }
        return result;
    }

    private static ProceduralMeshSpec sampleFreePaintProceduralMesh(BlockState state, BlockEntity be) {
        if (be instanceof FreePaintPanelBlockEntity fpBe) {
            Face f = NeoForgeLevelBlockSpace.toFace(
                    state.hasProperty(FreePaintPanelBlock.FACING) ? state.getValue(FreePaintPanelBlock.FACING) : Direction.NORTH);
            return CustomSceneEmitter.buildFreePaintPanelMesh(
                    "sample_fpp", 1L, 0, 0, 0, f, fpBe.config(), h -> CustomClientAssetCache.rgbaForHash(h) != null);
        }
        if (be instanceof FreePaintRoofBlockEntity roofBe) {
            Face f = NeoForgeLevelBlockSpace.toFace(
                    state.hasProperty(FreePaintRoofBlock.FACING) ? state.getValue(FreePaintRoofBlock.FACING) : Direction.NORTH);
            boolean acOpen = state.hasProperty(FreePaintRoofBlock.OPEN) && state.getValue(FreePaintRoofBlock.OPEN);
            return CustomSceneEmitter.buildFreePaintRoofMesh(
                    "sample_fpr", 1L, f, roofBe.config(), acOpen, h -> CustomClientAssetCache.rgbaForHash(h) != null);
        }
        if (be instanceof FreePaintOmniBlockEntity omniBe) {
            Face f = NeoForgeLevelBlockSpace.toFace(
                    state.hasProperty(FreePaintOmniBlock.FACING) ? state.getValue(FreePaintOmniBlock.FACING) : Direction.NORTH);
            return CustomSceneEmitter.buildFreePaintOmniMesh(
                    "sample_fpo", 1L, 0, 0, 0, f, omniBe.config(), h -> CustomClientAssetCache.rgbaForHash(h) != null);
        }
        return null;
    }

    /** Samples actual frontmost outward surface offset of affected blocks (supports curved/inset OBJ &amp; FreePaint). */
    public static double sampleSurfaceOutwardOffset(Level level, Cell anchorCell, Face face, Set<Cell> affected) {
        List<SurfaceQuad> quads = collectFrontmostOutwardQuads(level, anchorCell, face, affected);
        if (quads.isEmpty()) return 0.0;
        double best = Double.NEGATIVE_INFINITY;
        for (SurfaceQuad q : quads) {
            best = Math.max(best, q.outDist());
        }
        return Double.isFinite(best) ? best : 0.0;
    }

    public static void setLiveOverride(StickerEntry entry) {
        CORE.setLiveOverride(entry);
        rebuildChannelFOpenings();
    }

    public static boolean hasAnyWorldWindows() {
        return CORE.hasAnyWorldWindows();
    }

    /** Returns all world WINDOW stickers affecting {@code pos} (including active Free-Camera edit override). */
    public static List<StickerEntry> worldWindowStickersTouching(BlockPos pos) {
        if (pos == null) return List.of();
        return CORE.worldWindowStickersTouching(NeoForgeLevelBlockSpace.toCell(pos));
    }

    public static void onChunkSync(ChunkPos cpos, List<StickerEntry> entries) {
        if (cpos == null) return;
        CORE.onChunkSync(cpos.x, cpos.z, entries);
        rebuildChannelFOpenings();
        enqueueMissingDecalImages(entries);
    }

    /**
     * Dimension- and revision-scoped authoritative chunk sticker sync.
     * Ignores packets from other dimensions or stale out-of-order revisions.
     */
    public static void onChunkSync(String dimensionId, ChunkPos cpos, long revision, List<StickerEntry> entries) {
        if (cpos == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) return;
        String currentDim = mc.level.dimension().location().toString();
        if (dimensionId != null && !dimensionId.isBlank() && !currentDim.equals(dimensionId)) {
            return;
        }
        long chunkKey = ChunkPos.asLong(cpos.x, cpos.z);
        synchronized (CHUNK_REVISIONS) {
            if (!currentDim.equals(activeDimensionId)) {
                CHUNK_REVISIONS.clear();
                activeDimensionId = currentDim;
            }
            Long previous = CHUNK_REVISIONS.get(chunkKey);
            if (previous != null && revision < previous) {
                return;
            }
            CHUNK_REVISIONS.put(chunkKey, revision);
        }
        CORE.onChunkSync(cpos.x, cpos.z, entries);
        rebuildChannelFOpenings();
        enqueueMissingDecalImages(entries);
    }

    public static boolean isKnownDecalHash(String hash) {
        if (hash == null || hash.isEmpty()) return false;
        for (StickerEntry entry : CORE.allDecals()) {
            if (hash.equalsIgnoreCase(entry.decal().imageHash())) {
                return true;
            }
        }
        return false;
    }

    private static void enqueueMissingDecalImages(List<StickerEntry> entries) {
        if (entries == null || entries.isEmpty()) return;
        for (StickerEntry e : entries) {
            if (e != null && e.mode() == StickerMode.DECAL && e.decal().hasImage()) {
                String hash = e.decal().imageHash();
                if (!CustomClientAssetCache.hasCachedBlob(hash)) {
                    CustomClientAssetCache.requestMissingStickerHash(hash);
                }
            }
        }
    }

    /**
     * Clears per-world chunk entries, active Free-Camera state, and per-server decal upload tracking
     * on disconnect / level unload (preserving locally selected decal preview and persistent disk caches).
     */
    public static void clearAll() {
        synchronized (CHUNK_REVISIONS) {
            CHUNK_REVISIONS.clear();
            activeDimensionId = null;
        }
        CORE.clearAll();
        CORE.state().clearSessionUploads();
        HexieCore.renderer().replaceWorldOpenings(List.of());
        HexieCore.renderer().submit(CORE.buildClearEditorGizmoSubmission());
    }

    /** Returns ALL client-cached stickers — BOTH {@link StickerMode#WINDOW} and {@link StickerMode#DECAL}. */
    public static List<StickerEntry> allEntries() {
        return CORE.allEntries();
    }

    /** Returns ALL stickers (BOTH {@link StickerMode#WINDOW} and {@link StickerMode#DECAL}) overlapping {@code [min, max]}. */
    public static List<StickerEntry> entriesInRegion(Cell min, Cell max) {
        return CORE.entriesInRegion(min, max);
    }

    /** Convenience {@link BlockPos} overload returning BOTH {@link StickerMode#WINDOW} and {@link StickerMode#DECAL} in {@code [min, max]}. */
    public static List<StickerEntry> entriesInRegion(BlockPos min, BlockPos max) {
        if (min == null || max == null) return List.of();
        return CORE.entriesInRegion(NeoForgeLevelBlockSpace.toCell(min), NeoForgeLevelBlockSpace.toCell(max));
    }

    public static List<StickerEntry> allWindows() {
        return CORE.allWindows();
    }

    public static List<StickerEntry> allDecals() {
        return CORE.allDecals();
    }

    public static Optional<StickerEntry> findExact(BlockPos pos, Direction face) {
        if (pos == null || face == null) return Optional.empty();
        return CORE.findExact(NeoForgeLevelBlockSpace.toCell(pos), NeoForgeLevelBlockSpace.toFace(face));
    }

    public static Optional<StickerEntry> findTouching(BlockPos pos, Direction face, StickerMode filterMode) {
        if (pos == null) return Optional.empty();
        return CORE.findTouching(
                NeoForgeLevelBlockSpace.toCell(pos),
                face == null ? null : NeoForgeLevelBlockSpace.toFace(face),
                filterMode);
    }

    public static Optional<StickerEntry> findTouchingWindow(BlockPos pos, Direction face) {
        return findTouching(pos, face, StickerMode.WINDOW);
    }

    public static boolean hasStickerTouching(BlockPos pos, Direction face) {
        if (pos == null) return false;
        return CORE.hasStickerTouching(
                NeoForgeLevelBlockSpace.toCell(pos),
                face == null ? null : NeoForgeLevelBlockSpace.toFace(face));
    }

    /** Rebuilds world Channel F window cutouts when an underlying painted panel or its downloaded PNG updates. */
    public static void invalidateWorldCutouts() {
        if (CORE.invalidateWorldCutouts()) {
            rebuildChannelFOpenings();
        }
    }

    public static void applyOptimisticLocalEntry(StickerEntry updated) {
        if (updated == null) return;
        CORE.applyOptimisticLocalEntry(updated);
        if (updated.mode() == StickerMode.WINDOW) {
            rebuildChannelFOpenings();
        }
    }

    static void rebuildChannelFOpenings() {
        HexieCore.renderer().replaceWorldOpenings(CORE.buildWorldChannelFOpenings());
    }

    // ==================== Client Event Listeners ====================

    private static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (CORE.handleMouseScroll(heldMode(mc.player), event.getScrollDeltaY(), Screen.hasControlDown(), mc.screen != null)) {
            event.setCanceled(true);
        }
    }

    private static void onComputeCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        StickerToolState state = CORE.state();
        if (!state.isFreeCamActive()) return;
        event.setYaw(state.camYaw());
        event.setPitch(state.camPitch());
        event.setRoll(0f);
        if (event.getCamera() instanceof CameraAccessor acc) {
            Vec cam = state.camPos();
            acc.hexie$setPosition(new Vec3(cam.x(), cam.y(), cam.z()));
        }
    }

    private static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null || mc.level == null) return;
        StickerMode mode = heldMode(mc.player);
        if (mode == null) return;
        if (!(mc.hitResult instanceof BlockHitResult bhr) || bhr.getType() != HitResult.Type.BLOCK) return;
        HudOverlayInfo hud = CORE.activeHudInfo(
                mode,
                NeoForgeLevelBlockSpace.toCell(bhr.getBlockPos()),
                NeoForgeLevelBlockSpace.toFace(bhr.getDirection()),
                new Vec(bhr.getLocation().x, bhr.getLocation().y, bhr.getLocation().z),
                Screen.hasControlDown(),
                false);
        if (hud == null) return;
        GuiGraphics gui = event.getGuiGraphics();
        int cx = mc.getWindow().getGuiScaledWidth() / 2;
        int cy = mc.getWindow().getGuiScaledHeight() / 2;
        String text = Component.translatable(hud.messageKey(), hud.args().toArray()).getString();
        int w = mc.font.width(text) + 12;
        gui.fill(cx - w / 2, cy + 16, cx + w / 2, cy + 32, hud.backgroundArgb());
        gui.drawCenteredString(mc.font, text, cx, cy + 20, hud.textArgb());
    }

    private static void onChunkUnload(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof Level level) || !level.isClientSide()) return;
        String dim = level.dimension().location().toString();
        ChunkPos pos = event.getChunk().getPos();
        synchronized (CHUNK_REVISIONS) {
            if (activeDimensionId != null && !activeDimensionId.equals(dim)) {
                return;
            }
            CHUNK_REVISIONS.remove(ChunkPos.asLong(pos.x, pos.z));
        }
        // Clean up client-side display state for unloaded chunk only; never touch persistent disk blobs.
        if (CORE.onChunkUnload(pos.x, pos.z)) {
            rebuildChannelFOpenings();
        }
    }

    private static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            clearAll();
        }
    }
}
