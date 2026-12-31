package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.space.payload.WindowMotion.Style;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerChunkIndex;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerEditorController;
import willow.train.hexie.custom.sticker.StickerEditorController.HudOverlayInfo;
import willow.train.hexie.custom.sticker.StickerEditorController.InteractionOutcome;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.sticker.StickerToolState;
import willow.train.hexie.custom.sticker.WindowMechanics;
import willow.train.hexie.mc.neoforge1211.consist.NeoForgeConsistClientBridge;
import willow.train.hexie.custom.sticker.StickerWindowPreviewClipper.SurfaceQuad;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.CustomStickerItem;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintOmniBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintPanelBlock;
import willow.train.hexie.mc.neoforge1211.custom.FreePaintRoofBlock;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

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
    static void onDecalStored(String hash) {
        // A background repair also receives an ACK. It must not suppress a later deliberate import.
        if (CustomNetworkHandlers.uploadedStickers().contains(hash)) CORE.state().markHashUploaded(hash);
    }

    private static final Map<Long, Long> CHUNK_REVISIONS = new ConcurrentHashMap<>();
    private static volatile String activeDimensionId;
    private static boolean pendingChunkWindows;
    private static CustomStickerItem selectedTool;

    private static volatile boolean hooksInstalled;

    static {
        CORE.state().setLiveOverrideListener(StickerClientController::setLiveOverride);
    }

    private StickerClientController() {}

    public static synchronized void installInputHooks() {
        if (hooksInstalled) return;
        hooksInstalled = true;
        WindowInteractionClient.install();
        NeoForge.EVENT_BUS.addListener(StickerClientController::onMouseScroll);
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

    /** Changing tools selects that item's mechanism. A selection made in settings stays active. */
    static void selectWindowTool(Player player) {
        if (player == null || CORE.state().isFreeCamActive()) return;
        var item = player.getMainHandItem().getItem() instanceof CustomStickerItem main ? main
                : player.getOffhandItem().getItem() instanceof CustomStickerItem off ? off : null;
        if (selectedTool == item) return;
        selectedTool = item;
        if (item != null && item.mode() == StickerMode.WINDOW) {
            CORE.state().setWindowParams(WindowMechanics.forTool(CORE.state().windowParams(), item.windowStyle()));
        }
    }

    public static void openSettingsScreen(StickerMode mode) {
        if (mode != null) {
            selectWindowTool(Minecraft.getInstance().player);
            Minecraft.getInstance().setScreen(new StickerModeScreen(mode));
        }
    }

    /** Direct 1-click placement or Free-Camera edit entry (using {@code :core}). */
    public static boolean handleRightClickBlock(BlockPos pos, Direction facing, Vec3 hitLocation, StickerMode mode) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || pos == null || facing == null || mode == null) return false;
        Cell cell = NeoForgeLevelBlockSpace.toCell(pos);
        Face face = NeoForgeLevelBlockSpace.toFace(facing);
        Vec hitVec = hitLocation != null
                ? new Vec(hitLocation.x, hitLocation.y, hitLocation.z)
                : StickerPlaneMath.faceCenter(cell, face);
        if (mode == StickerMode.WINDOW) {
            selectWindowTool(mc.player);
            var existing = WindowInteractionClient.at(null, cell, face, hitVec);
            if (existing == null) existing = CORE.findExact(cell, face).orElse(null);
            if (existing != null && existing.mode() == StickerMode.WINDOW) {
                existing = WindowMechanics.withMotion(existing, WindowInteractionClient.motion(null, existing));
                var next = converted(existing);
                if (next != existing) return dispatchOutcome(mc, new InteractionOutcome.PlaceWindow(next), null);
                CORE.startFreeCam(existing);
                return dispatchOutcome(mc, new InteractionOutcome.StartFreeCamEdit(existing), null);
            }
        }
        InteractionOutcome outcome = CORE.handleRightClickBlock(cell, face, hitVec, mode, Screen.hasControlDown());
        return dispatchOutcome(mc, outcome, null);
    }

    /** White Brush ({@code hexie:brush}) removal ONLY — never opens settings/editor or places. */
    public static boolean handleBrushRemove(BlockPos pos, Direction facing) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || pos == null || facing == null) return false;
        InteractionOutcome outcome = CORE.handleBrushRemove(
                NeoForgeLevelBlockSpace.toCell(pos),
                NeoForgeLevelBlockSpace.toFace(facing));
        return dispatchOutcome(mc, outcome, null);
    }

    public static boolean handleCarriagePlacement(UUID carriageId, Cell cell, Face face, Vec hit, StickerMode mode) {
        if (carriageId == null) return false;
        if (mode == StickerMode.WINDOW) {
            selectWindowTool(Minecraft.getInstance().player);
            var existing = WindowInteractionClient.at(carriageId, cell, face, hit);
            if (existing != null) {
                var next = converted(existing);
                if (next != existing) CustomNetworkHandlers.sendCarriageStickerUpsert(carriageId, next, null);
                else Minecraft.getInstance().setScreen(new CarriageWindowScreen(carriageId, existing));
                return true;
            }
        }
        var outcome = CORE.preparePlacement(cell, face, hit, mode, Screen.hasControlDown(), System.currentTimeMillis());
        if (outcome instanceof InteractionOutcome.PlaceWindow pw) {
            var volume = NeoForgeConsistClientBridge.collisionVolume(carriageId).orElse(null);
            if (volume != null && volume.localEnvelope() != null) {
                var w = pw.entry().window();
                boolean inside = volume.localCenter().sub(StickerPlaneMath.faceCenter(cell, face))
                        .dot(StickerPlaneMath.outward(face)) > 0;
                outcome = new InteractionOutcome.PlaceWindow(WindowMechanics.withMotion(
                        pw.entry(), w.motion().withInwardPositive(inside)));
            }
        }
        return dispatchOutcome(Minecraft.getInstance(), outcome, carriageId);
    }

    static StickerEntry converted(StickerEntry existing) {
        var selected = CORE.state().windowParams().motion();
        Style target = selected.style();
        var w = existing.window();
        if (w.motion().style() == target) return existing;
        return existing.withWindow(w.withMotion(WindowMechanics.convert(w.motion(), target)
                .withReversed(selected.reversed())));
    }

    /** Conversion ghost for the running carriage's existing attachment, in carriage coordinates. */
    public static StickerEntry hoveredCarriageWindow(UUID car) {
        var mc = Minecraft.getInstance();
        if (car == null || mc.player == null || !mc.player.mayBuild() || mc.screen != null
                || CORE.state().isFreeCamActive() || heldMode(mc.player) != StickerMode.WINDOW) return null;
        var target = WindowInteractionClient.pointed(mc);
        if (target == null || !car.equals(target.carriage())) return null;
        selectWindowTool(mc.player);
        var preview = converted(target.entry());
        return preview == target.entry() ? null : preview;
    }

    private static boolean dispatchOutcome(Minecraft mc, InteractionOutcome outcome, UUID carriageId) {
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
                if (carriageId != null) {
                    CustomNetworkHandlers.sendCarriageStickerUpsert(carriageId, pw.entry(), null);
                } else if (CustomNetworkHandlers.sendStickerUpsert(pw.entry())) {
                    applyOptimisticLocalEntry(pw.entry());
                }
                yield true;
            }
            case InteractionOutcome.PlaceDecal ignored -> NeoForgeWorldRenderBridge.confirmImageProjection();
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
        if (mode == StickerMode.WINDOW && mc.screen == null) {
            selectWindowTool(mc.player);
            var target = WindowInteractionClient.pointed(mc);
            if (target != null) return target.carriage() == null ? converted(target.entry()) : null;
        }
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
     * Animated blocks such as the 25Z door draw their own parts. Their unused blockstate model
     * can put a door edge in front of the entire decal. FreePaint supplies its own static mesh.
     */
    public static boolean isWorldStickerSurface(BlockState state) {
        return !state.isAir() && (state.getRenderShape() == RenderShape.MODEL || isFreePaintBlock(state.getBlock()));
    }

    private static boolean isFreePaintBlock(Block block) {
        return block instanceof FreePaintPanelBlock || block instanceof FreePaintRoofBlock || block instanceof FreePaintOmniBlock;
    }

    /**
     * Collects frontmost outward-facing {@link SurfaceQuad}s of affected blocks (including multi-block OBJ
     * roots and FreePaint surfaces) for {@code :core} {@link willow.train.hexie.custom.sticker.StickerWindowPreviewClipper}.
     */
    public static List<SurfaceQuad> collectFrontmostOutwardQuads(Level level, StickerEntry entry) {
        if (level == null || entry == null) return List.of();
        Face face = entry.facing();
        boolean window = entry.mode() == StickerMode.WINDOW;
        Vec outN = StickerPlaneMath.outward(face);
        Vec uAxis = StickerPlaneMath.axisU(face);
        Vec planeOrigin = StickerPlaneMath.faceCenter(entry.anchorCell(), face);
        BlockPos uStep = new BlockPos(
                (int) Math.round(uAxis.x()), (int) Math.round(uAxis.y()), (int) Math.round(uAxis.z()));

        Set<BlockPos> sampleBlocks = new LinkedHashSet<>();
        for (Cell c : entry.footprint()) {
            BlockPos bp = NeoForgeLevelBlockSpace.toBlockPos(c);
            sampleBlocks.add(bp);
            if (!window) sampleBlocks.add(bp.relative(NeoForgeLevelBlockSpace.toDirection(face).getOpposite()));
            if (!window || face.dy() == 0) {
                sampleBlocks.add(bp.above());
                sampleBlocks.add(bp.above(2));
                sampleBlocks.add(bp.below());
                sampleBlocks.add(bp.below(2));
            }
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

        var consumer = willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit.renderConsumer();
        if (consumer == null) return List.of();
        List<SurfaceQuad> result = new ArrayList<>();
        for (BlockPos bp : sampleBlocks) {
            if (window && !entry.inAnchorLayer(bp.getX(), bp.getY(), bp.getZ())) continue;
            if (!level.hasChunk(bp.getX() >> 4, bp.getZ() >> 4)) continue;
            BlockState state = level.getBlockState(bp);
            if (!isWorldStickerSurface(state)) continue;
            List<SurfaceQuad> blockOutward = consumer.collectBlockOutwardSurfaceQuads(level, bp, state, outN, planeOrigin);
            if (!blockOutward.isEmpty()) {
                result.addAll(blockOutward);
            }
        }
        return result;
    }

    /** Samples actual frontmost outward surface offset of affected blocks (supports curved/inset OBJ &amp; FreePaint). */
    public static double sampleSurfaceOutwardOffset(Level level, StickerEntry entry) {
        List<SurfaceQuad> quads = collectFrontmostOutwardQuads(level, entry);
        if (quads.isEmpty()) return 0.0;
        double best = Double.NEGATIVE_INFINITY;
        for (SurfaceQuad q : quads) {
            best = Math.max(best, q.outDist());
        }
        return Double.isFinite(best) ? best : 0.0;
    }

    public static void setLiveOverride(StickerEntry entry) {
        if (java.util.Objects.equals(entry, CORE.liveOverride())) return;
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

    /** Ignore decal-only edits even when their chunk also contains windows. */
    private static boolean windowsChanged(List<StickerEntry> previous, List<StickerEntry> incoming) {
        int i = 0;
        if (incoming != null) {
            for (var entry : incoming) {
                if (entry.mode() != StickerMode.WINDOW) continue;
                while (i < previous.size() && previous.get(i).mode() != StickerMode.WINDOW) i++;
                if (i == previous.size() || !entry.equals(previous.get(i++))) return true;
            }
        }
        while (i < previous.size()) if (previous.get(i++).mode() == StickerMode.WINDOW) return true;
        return false;
    }

    public static void queueWindowRefresh() {
        pendingChunkWindows |= hasAnyWorldWindows();
    }

    /** Sable can send many chunks in one bundle. Resolve their shared cuts once, after loading the hosts. */
    public static void flushChunkWindows() {
        if (pendingChunkWindows) rebuildChannelFOpenings();
    }

    public static void onChunkSync(ChunkPos cpos, List<StickerEntry> entries) {
        if (cpos == null) return;
        WindowInteractionClient.forgetChunk(cpos);
        List<StickerEntry> previous = CORE.index().entriesInChunk(cpos.x, cpos.z);
        CORE.onChunkSync(cpos.x, cpos.z, entries);
        cancelUnreferencedDecals(previous);
        if (!pendingChunkWindows) pendingChunkWindows = windowsChanged(previous, entries);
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
        onChunkSync(cpos, entries);
    }

    public static boolean isKnownDecalHash(String hash) {
        return CORE.index().referencesDecal(hash);
    }

    private static void cancelUnreferencedDecals(List<StickerEntry> removed) {
        if (removed.isEmpty()) return;
        var seen = new LinkedHashSet<String>();
        for (StickerEntry entry : removed) {
            if (entry.mode() != StickerMode.DECAL || !entry.decal().hasImage()) continue;
            String hash = entry.decal().imageHash();
            if (seen.add(hash) && !isKnownDecalHash(hash)) CustomClientAssetCache.manager().cancelQueuedSticker(hash);
        }
    }

    private static void enqueueMissingDecalImages(List<StickerEntry> entries) {
        if (entries == null || entries.isEmpty()) return;
        var seen = new LinkedHashSet<String>();
        for (StickerEntry e : entries) {
            if (e != null && e.mode() == StickerMode.DECAL && e.decal().hasImage()) {
                String hash = e.decal().imageHash();
                if (seen.add(hash) && CustomClientAssetCache.textureForHash("decal:" + hash, hash) == null) {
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
        WindowInteractionClient.clear();
        selectedTool = null;
        synchronized (CHUNK_REVISIONS) {
            CHUNK_REVISIONS.clear();
            activeDimensionId = null;
        }
        for (String hash : CORE.index().allReferencedHashes()) {
            CustomClientAssetCache.manager().cancelQueuedSticker(hash);
        }
        CORE.clearAll();
        pendingChunkWindows = false;
        CORE.state().clearSessionUploads();
        lastFreePaintExternalCells = Set.of();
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

    public static List<StickerEntry> visibleWindows() {
        var windows = allWindows();
        var edit = CORE.liveOverride();
        if (edit == null) return windows;
        var visible = new ArrayList<StickerEntry>(windows.size() + 1);
        for (var window : windows) {
            if (!window.anchorCell().equals(edit.anchorCell()) || window.facing() != edit.facing()) visible.add(window);
        }
        visible.add(edit);
        return visible;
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
        boolean changesWindow = updated.mode() == StickerMode.WINDOW
                || CORE.findExact(updated.anchorCell(), updated.facing())
                        .filter(old -> old.mode() == StickerMode.WINDOW).isPresent();
        CORE.applyOptimisticLocalEntry(updated);
        if (changesWindow) rebuildChannelFOpenings();
    }

    private static Set<Cell> lastFreePaintExternalCells = Set.of();

    private static Set<Cell> collectFreePaintWindowCells(List<StickerEntry> wins) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc != null ? mc.level : null;
        if (level == null) return Set.of();
        Set<Cell> out = null;
        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        for (int i = 0, n = wins.size(); i < n; i++) {
            for (Cell cell : wins.get(i).footprint()) {
                probe.set(cell.x(), cell.y(), cell.z());
                if (!level.hasChunk(cell.x() >> 4, cell.z() >> 4)) continue;
                Block b = level.getBlockState(probe).getBlock();
                if (isFreePaintBlock(b)) {
                    if (out == null) out = new java.util.HashSet<>();
                    out.add(cell);
                }
            }
        }
        var worldBridge = willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit.worldRenderBridge();
        Set<Cell> shellExt = worldBridge != null ? worldBridge.updateShellWindows(wins) : Set.of();
        if (!shellExt.isEmpty()) {
            if (out == null) out = new java.util.HashSet<>(shellExt);
            else out.addAll(shellExt);
        }
        return out == null ? Set.of() : Set.copyOf(out);
    }

    /** Re-syncs single-owner external cutout handoff when FreePaint or StaticShell blocks load/change under world windows. */
    public static void syncFreePaintExternalOwnership() {
        Set<Cell> next = collectFreePaintWindowCells(visibleWindows());
        if (!next.equals(lastFreePaintExternalCells)) publishOpenings(next);
    }

    static void rebuildChannelFOpenings() {
        pendingChunkWindows = false;
        var windows = visibleWindows();
        var worldBridge = willow.train.hexie.mc.neoforge1211.render.HexieNeoForgeClientInit.worldRenderBridge();
        if (worldBridge != null) worldBridge.updateWindowPositions(windows);
        publishOpenings(collectFreePaintWindowCells(windows));
    }

    private static void publishOpenings(Set<Cell> external) {
        lastFreePaintExternalCells = external;
        HexieCore.renderer().replaceWorldOpenings(CORE.buildWorldChannelFOpenings(), external);
    }

    // ==================== Client Event Listeners ====================

    private static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (CORE.handleMouseScroll(heldMode(mc.player), event.getScrollDeltaY(), Screen.hasControlDown(), mc.screen != null)) {
            event.setCanceled(true);
        }
    }

    public static String imageFilterKey(boolean enabled) {
        return enabled ? "gui.hexie.sticker.projection_filtered" : "gui.hexie.sticker.projection_all";
    }

    private static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null || mc.player == null || mc.level == null) return;
        if (WindowInteractionClient.draw(mc, event.getGuiGraphics())) return;
        StickerMode mode = heldMode(mc.player);
        if (mode == null) return;
        HudOverlayInfo hud;
        if (mode == StickerMode.DECAL) {
            if (!NeoForgeWorldRenderBridge.hasImagePreview()) return;
            hud = CORE.imageHudInfo();
        } else {
            if (!(mc.hitResult instanceof BlockHitResult bhr) || bhr.getType() != HitResult.Type.BLOCK) return;
            hud = CORE.activeHudInfo(
                    mode,
                    NeoForgeLevelBlockSpace.toCell(bhr.getBlockPos()),
                    NeoForgeLevelBlockSpace.toFace(bhr.getDirection()),
                    new Vec(bhr.getLocation().x, bhr.getLocation().y, bhr.getLocation().z),
                    Screen.hasControlDown(),
                    false);
        }
        if (hud == null) return;
        GuiGraphics gui = event.getGuiGraphics();
        if (mode == StickerMode.DECAL) {
            Component status = Component.translatable(imageFilterKey(NeoForgeWorldRenderBridge.imageSurfaceFilterEnabled()));
            Component header = Component.translatable("gui.hexie.sticker.projection_hud", hud.args().toArray())
                    .append("  ").append(status);
            Component controls = Component.translatable("gui.hexie.sticker.projection_controls");
            CustomToolHud.draw(mc, gui, hud.backgroundArgb(), hud.textArgb(), header, controls);
            return;
        }
        CustomToolHud.draw(mc, gui, hud.backgroundArgb(), hud.textArgb(),
                Component.translatable(hud.messageKey(), hud.args().toArray()));
    }

    private static void onChunkUnload(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof Level level) || !level.isClientSide()) return;
        chunkUnloaded(level, event.getChunk().getPos());
    }

    public static void chunkUnloaded(Level level, ChunkPos pos) {
        String dim = level.dimension().location().toString();
        synchronized (CHUNK_REVISIONS) {
            if (activeDimensionId != null && !activeDimensionId.equals(dim)) {
                return;
            }
            CHUNK_REVISIONS.remove(ChunkPos.asLong(pos.x, pos.z));
        }
        WindowInteractionClient.forgetChunk(pos);
        // Clean up client-side display state for unloaded chunk only; never touch persistent disk blobs.
        List<StickerEntry> previous = CORE.index().entriesInChunk(pos.x, pos.z);
        if (CORE.onChunkUnload(pos.x, pos.z)) {
            cancelUnreferencedDecals(previous);
            if (!pendingChunkWindows) pendingChunkWindows = windowsChanged(previous, List.of());
        }
    }

    private static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            clearAll();
        }
    }
}
