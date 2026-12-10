package willow.train.hexie.animation.emitter;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.bogey.QjRunningGearKinematics;
import willow.train.hexie.animation.coupler.EndFaceDeformEmitter;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.*;
import willow.train.hexie.animation.graph.ActionGroupId;
import willow.train.hexie.animation.graph.CarriageRenderEmitter;
import willow.train.hexie.animation.part.ElectricFenceDoorEmitter;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.render.*;
import willow.train.hexie.running.bogey.BogeySupportResolver;

/** One instance per client world. Static ticks receive a complete snapshot, not a chunk delta. */
public final class WorldVisualEmitter {
    /** Resolved support (also used for head-mounted bogeys whose support is not at the owner cell). */
    public record WorldBogey(String model, boolean reversed, boolean southOrEast, RenderPose worldPose) {}

    public record WorldCell(Cell cell, BlockStateData state, List<WorldBogey> supports) {
        public WorldCell {
            supports = List.copyOf(supports);
        }

        public WorldCell(Cell cell, BlockStateData state) {
            this(cell, state, List.of());
        }
    }

    private static final UUID STATIC_ID = new UUID(0x776f726c645f7374L, 1L);
    private static final long ROOT = ActionGroupFrame.ROOT_PARENT;
    private static final long WORLD_OPENING_OWNER = 0L;
    private static final long WORLD_DECALS_GROUP_ID = ActionGroupId.forMovingPart(STATIC_ID, "world_decals");
    private static final String WORLD_DECALS_GEOM_ID = "hexie:world_decals";

    private static final class Animated {
        final UUID id;
        final CarriageDynamicVisualEmitter emitter = new CarriageDynamicVisualEmitter();
        Map<Cell, BlockStateData> cells;
        float previousOffset, offset;
        long tick = Long.MIN_VALUE;

        Animated(Cell c, BlockStateData state) {
            id = UUID.nameUUIDFromBytes(("world:" + c.x() + ":" + c.y() + ":" + c.z())
                    .getBytes(StandardCharsets.UTF_8));
            cells = Map.of(c, state);
            offset = previousOffset = state.booleanProperty("open", false)
                    ? ElectricFenceDoorEmitter.MAX_OFFSET : 0f;
        }
    }

    private final Map<Cell, Animated> active = new LinkedHashMap<>();
    private final Set<Cell> visibleActive = new LinkedHashSet<>();
    private final CarriageDynamicVisualEmitter stationary = new CarriageDynamicVisualEmitter();
    private final RainProbe rain;
    private final HandleLookup handles;
    private final AssetAvailability assets;
    private final PartTriangleSource triangles;
    private final MountedDisplayLayoutLookup layouts;
    private boolean hadAnimatedWorldBlocks;
    private boolean fenceMeshSubmitted;
    private boolean hasWorldDecalsSig;
    private long worldDecalsSig;
    private long worldDecalsRev;
    private long gameTick;
    private final RenderSubmission.Builder worldAnimBuilder =
            RenderSubmission.builder(RenderSubmission.SOURCE_WORLD_ANIM, 0L, 0.0f);
    private final willow.train.hexie.render.scene.PoseBatch worldAnimPoseBatch =
            new willow.train.hexie.render.scene.PoseBatch(0L, RenderSubmission.SOURCE_WORLD_ANIM, 0L, 32);
    private final Map<String, DynamicTextureSpec> worldAnimTexturesScratch = new HashMap<>(8);
    private boolean lastAnimStructureValid;
    private long lastAnimStructuralSig;
    private long lastAnimPoseSig;
    private int lastAnimGroupCount;

    public WorldVisualEmitter(RainProbe rain, HandleLookup handles, AssetAvailability assets,
                              PartTriangleSource triangles, MountedDisplayLayoutLookup layouts) {
        this.rain = rain;
        this.handles = handles;
        this.assets = assets == null ? AssetAvailability.EMPTY : assets;
        this.triangles = triangles;
        this.layouts = layouts;
    }

    private static boolean fence(String path) {
        return "electric_fence_door".equals(path) || "electric_fence_door_block".equals(path);
    }

    private static boolean animated(BlockStateData state) {
        if (!"hexie".equals(state.blockId().namespace())) return false;
        String p = state.blockId().path();
        if (CarriageDynamicVisualEmitter.isCustomRenderedDoorPath(p)) {
            return !"upper".equals(state.propertyOrDefault("half", "lower"));
        }
        return fence(p)
                || CarriageDynamicVisualEmitter.isObjEndFacePath(p)
                || CarriageDynamicVisualEmitter.isStandaloneCouplerPath(p)
                || EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(p)
                || "crh1a_head".equals(p) || "ss7d_head".equals(p) || "cr200j_front".equals(p)
                || p.endsWith("_driving_console")
                || state.payloadAs(ModelWorkbenchCellData.class)
                        .map(CarriageDynamicVisualEmitter::hasAnyDoorNode).orElse(false);
    }

    private static boolean isFreePaintBlock(BlockStateData state) {
        if (state == null || !"hexie".equals(state.blockId().namespace())) return false;
        String p = state.blockId().path();
        return "free_paint_panel".equals(p) || "free_paint_roof".equals(p) || "free_paint_omni".equals(p);
    }

    private static boolean hasHeadLightBlock(Collection<BlockStateData> states) {
        for (BlockStateData state : states) {
            if (!"hexie".equals(state.blockId().namespace())) continue;
            switch (state.blockId().path()) {
                case "crh1a_head", "crh2a_head", "crh2a_physical_head", "ss7d_head",
                     "cr200j_front", "df11g_front2", "hxd3d_front", "qj_pot_carcass" -> {
                    return true;
                }
                default -> {}
            }
        }
        return false;
    }

    private static void emitWorldDynamics(CarriageDynamicVisualEmitter emitter, CarriageEmitContext ctx,
                                          String sourceId, long frameId, float partialTick,
                                          RenderSubmission.Builder out,
                                          Map<String, DynamicTextureSpec> textures) {
        // Fast path: when no headlight block and no carriage attachments exist (99.9% of world animated blocks),
        // emit directly into `out` without allocating a throwaway RenderSubmission (10x List.copyOf + HashSet)!
        if (ctx.attachments().isEmpty() && !hasHeadLightBlock(ctx.cells().values())) {
            emitter.emitCarriageDynamics(ctx, out, textures);
            return;
        }
        var tmp = RenderSubmission.builder(sourceId, frameId, partialTick);
        emitter.emitCarriageDynamics(ctx, tmp, textures);
        RenderSubmission sub = tmp.build();
        sub.groups().forEach(out::addGroup);
        sub.deformedMeshes().forEach(out::addDeformedMesh);
        sub.dynamicTextures().forEach(out::addDynamicTexture);
        sub.vectorTextSurfaces().forEach(out::addVectorTextSurface);
        sub.viewport3DRequests().forEach(out::addViewport3DRequest);
        sub.gizmoOverlays().forEach(out::addGizmoOverlay);
        for (OpeningCutoutSubmission opening : sub.openings()) {
            if (opening.ownerGroupId() != ROOT) {
                out.addOpening(opening);
            }
        }
        sub.removedGroupIds().forEach(out::removeGroup);
        sub.proceduralMeshes().forEach(out::addProceduralMesh);
        if (!hasHeadLightBlock(ctx.cells().values())) {
            sub.lights().forEach(out::addLight);
        }
    }

    private CarriageEmitContext context(UUID id, Map<Cell, BlockStateData> cells,
                                        List<CarriageAttachmentsMsg.AttachmentEntry> attachments,
                                        float partial, Vec camera) {
        return new CarriageEmitContext(id, id, ROOT, RenderPose.IDENTITY, Vec.ZERO, cells, attachments,
                0.0, null, Map.of(), ignored -> Map.of(), gameTick, partial, camera, triangles,
                handles, assets, layouts, ignored -> Optional.empty());
    }

    public RenderSubmission emitStaticWorldTick(long tick, Collection<WorldCell> snapshot,
                                                Collection<StickerEntry> stickers,
                                                Collection<GizmoOverlaySubmission> benchGizmos, Vec camera) {
        return emitStaticWorldTick(tick, snapshot, stickers, List.of(), benchGizmos, camera);
    }

    public RenderSubmission emitStaticWorldTick(long tick, Collection<WorldCell> snapshot,
                                                Collection<StickerEntry> stickers,
                                                Collection<BogeyAttachmentPayload> attachedBogeys,
                                                Collection<GizmoOverlaySubmission> benchGizmos, Vec camera) {
        gameTick = tick;
        var out = RenderSubmission.builder(RenderSubmission.SOURCE_WORLD, tick, 1f);
        Map<Cell, BlockStateData> still = new LinkedHashMap<>();
        var seen = new LinkedHashSet<Cell>();
        for (WorldCell entry : snapshot) {
            Cell c = entry.cell();
            BlockStateData b = entry.state();
            if (b.isAir()) {
                active.remove(c);
                continue;
            }
            emitBogeys(entry, out);
            if (!animated(b)) {
                active.remove(c);
                still.put(c, b);
                continue;
            }
            seen.add(c);
            Animated a = active.get(c);
            if (a == null || !a.cells.get(c).blockId().equals(b.blockId())) {
                a = new Animated(c, b);
                active.put(c, a);
            } else if (!a.cells.get(c).equals(b)) {
                a.cells = Map.of(c, b);
            }
            if (a.tick != tick) {
                a.tick = tick;
                tickAnimatedEntry(a, b, tick);
            }
        }
        visibleActive.clear();
        visibleActive.addAll(seen);

        if (attachedBogeys != null) {
            for (BogeyAttachmentPayload bp : attachedBogeys) {
                if (bp != null) {
                    emitAttachedWorldBogey(bp, out);
                }
            }
        }

        var freePaintAttachments = new ArrayList<CarriageAttachmentsMsg.AttachmentEntry>();
        var worldWindows = new ArrayList<StickerEntry>();
        var worldDecals = new ArrayList<StickerEntry>();
        for (StickerEntry sticker : stickers) {
            boolean hitsFreePaint = false;
            boolean hitsNonFreePaint = false;
            for (Cell cell : sticker.affectedCells()) {
                if (isFreePaintBlock(still.get(cell))) {
                    hitsFreePaint = true;
                } else {
                    hitsNonFreePaint = true;
                }
                if (hitsFreePaint && hitsNonFreePaint) {
                    break;
                }
            }
            if (hitsFreePaint) {
                BlockId kind = sticker.mode() == StickerMode.DECAL
                        ? BlockId.hexie("custom_sticker")
                        : BlockId.hexie("window_sticker");
                freePaintAttachments.add(new CarriageAttachmentsMsg.AttachmentEntry(
                        sticker.anchorCell(),
                        new AttachmentData(sticker.id(), kind, sticker.toAttachmentPayload())));
                if (sticker.mode() == StickerMode.WINDOW && hitsNonFreePaint) {
                    worldWindows.add(sticker);
                }
            } else if (sticker.mode() == StickerMode.WINDOW) {
                worldWindows.add(sticker);
            } else if (sticker.mode() == StickerMode.DECAL && sticker.decal().hasImage()) {
                worldDecals.add(sticker);
            }
        }

        var textures = new HashMap<String, DynamicTextureSpec>();
        emitWorldDynamics(stationary, context(STATIC_ID, still, freePaintAttachments, 1f, camera),
                RenderSubmission.SOURCE_WORLD, tick, 1f, out, textures);
        // World window openings are authoritatively submitted via StickerClientController -> replaceWorldOpenings().
        // Do NOT re-emit a partial subset here (which caused OpeningCutoutController externallyRenderedCuts ping-pong).
        if (!worldDecals.isEmpty()) {
            long sig = assets.assetGeneration();
            for (StickerEntry sticker : worldDecals) {
                String hash = sticker.decal().imageHash();
                textures.computeIfAbsent("decal:" + hash, key -> assets.textureSpec(key, hash));
                sig = sig * 31L + sticker.hashCode();
                sig = sig * 31L + (assets.hasTexture(hash) ? 1L : 0L);
            }
            if (!hasWorldDecalsSig || sig != worldDecalsSig) {
                hasWorldDecalsSig = true;
                worldDecalsSig = sig;
                worldDecalsRev++;
                out.addProceduralMesh(CustomSceneEmitter.buildWorldDecalsMesh(
                        WORLD_DECALS_GEOM_ID, worldDecalsRev, worldDecals, assets::hasTexture));
            }
            out.addGroup(new ActionGroupFrame(
                    WORLD_DECALS_GROUP_ID, ROOT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    worldDecalsRev, RenderPose.IDENTITY, Optional.empty(),
                    List.of(ModelPartRef.of(WORLD_DECALS_GEOM_ID, "procedural")),
                    InstanceParams.DEFAULT));
        } else {
            hasWorldDecalsSig = false;
        }
        textures.values().forEach(out::addDynamicTexture);
        benchGizmos.forEach(out::addGizmoOverlay);
        return out.build();
    }

    private static void emitBogeys(WorldCell entry, RenderSubmission.Builder out) {
        var supports = entry.supports();
        var state = entry.state();
        Cell c = entry.cell();
        if (supports.isEmpty() && state.payload().orElse(null) instanceof BogeyCellData data) {
            boolean x = "x".equals(state.propertyOrDefault("axis", "z"));
            var placement = BogeyRenderEmitter.computeTopPlacement(data, x, false);
            var delta = placement.bolsterOffset();
            double floorOffset = data.floorHeightOffset();
            var pos = new Vec(c.x() + .5 + delta.x(),
                    c.y() + .5 + BogeyRenderEmitter.WORLD_BOGEY_MODEL_Y - floorOffset,
                    c.z() + .5 + delta.z());
            String facing = state.propertyOrDefault("facing", "north");
            supports = List.of(new WorldBogey(data.bogeyTypeId(), data.reversed(),
                    "south".equals(facing) || "east".equals(facing),
                    RenderPose.rigid(pos, x ? Quat.rotationY(Math.PI / 2) : Quat.IDENTITY)));
        }
        for (int i = 0; i < supports.size(); i++) {
            var bogey = supports.get(i);
            var parts = BogeyRenderEmitter.emitParts(bogey.model(), 0, bogey.reversed(), Mat4.IDENTITY,
                    false, 0, QjRunningGearKinematics.MAX_SPEED_BPT, null, bogey.southOrEast());
            long gid = ActionGroupId.forMovingPart(STATIC_ID, "support:" + c + ":" + i);
            out.addGroup(new ActionGroupFrame(gid, ROOT, ActionGroupFrame.GroupKind.BOGEY,
                    Integer.toUnsignedLong(bogey.hashCode()), bogey.worldPose(), Optional.empty(),
                    parts, InstanceParams.DEFAULT));
        }
    }

    /**
     * Emits both running gear (offset vertically by {@code -floorOffset} and longitudinally by
     * {@code longitudinal}) and top bolster for an arbitrary-block {@link BogeyAttachmentPayload}
     * in the static world.
     */
    private static void emitAttachedWorldBogey(BogeyAttachmentPayload bp, RenderSubmission.Builder out) {
        Cell c = bp.anchorCell();
        BogeyCellData data = bp.bogey();
        String bogeyId = data.bogeyTypeId().isBlank() ? "hexie:cw2" : data.bogeyTypeId();
        boolean xAxis = bp.xAxis();
        var placement = BogeyRenderEmitter.computeTopPlacement(data, xAxis, false);
        var bo = placement.bolsterOffset();
        double floorOffset = data.floorHeightOffset();
        var bogeyPos = new Vec(
                c.x() + 0.5 + bo.x(),
                c.y() + 0.5 + BogeyRenderEmitter.WORLD_BOGEY_MODEL_Y - floorOffset,
                c.z() + 0.5 + bo.z());
        RenderPose bogeyPose = RenderPose.rigid(bogeyPos, xAxis ? Quat.rotationY(Math.PI / 2) : Quat.IDENTITY);
        var bogeyParts = BogeyRenderEmitter.emitParts(bogeyId, 0, data.reversed(), Mat4.IDENTITY,
                false, 0, QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
        long bogeyGid = ActionGroupId.forMovingPart(STATIC_ID, "attbogey:" + c);
        out.addGroup(new ActionGroupFrame(bogeyGid, ROOT, ActionGroupFrame.GroupKind.BOGEY,
                Integer.toUnsignedLong(bp.hashCode()), bogeyPose, Optional.empty(),
                bogeyParts, InstanceParams.DEFAULT));

        BlockStateData synthetic = BogeySupportResolver.effectiveAttachedBogeyState(data, xAxis, null);
        String baseGeom = CarriageRenderEmitter.blockStateGeometryId(synthetic);
        RenderPose bolsterPose;
        if (placement.mirrorAlongAxis()) {
            if (xAxis) {
                bolsterPose = RenderPose.mirrored(
                        new Vec(1.0 + bo.x(), bo.y(), bo.z()), Quat.IDENTITY, true, false, false);
            } else {
                bolsterPose = RenderPose.mirrored(
                        new Vec(bo.x(), bo.y(), 1.0 + bo.z()), Quat.IDENTITY, false, false, true);
            }
        } else {
            bolsterPose = RenderPose.translated(bo.x(), bo.y(), bo.z());
        }
        long bolsterGid = ActionGroupId.forMovingPart(STATIC_ID, "attbolster:" + c);
        out.addGroup(new ActionGroupFrame(bolsterGid, ROOT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                Integer.toUnsignedLong(bp.hashCode() * 31 + 7),
                RenderPose.translated(c.x(), c.y(), c.z()), Optional.empty(),
                List.of(ModelPartRef.of(baseGeom + CarriageDynamicVisualEmitter.BOGEY_BOLSTER_SUFFIX, "cutout", bolsterPose)),
                InstanceParams.DEFAULT));
    }

    /**
     * Advances all currently visible animated world blocks (doors, electric fence doors, couplers,
     * wipers, fairings, driving consoles, workbench doors) at 20 Hz WITHOUT rebuilding the static
     * world snapshot. Must be invoked every client tick even when static world blocks did not change.
     */
    public void tickAnimatedWorldBlocks(long tick) {
        gameTick = tick;
        if (visibleActive.isEmpty()) return;
        for (Cell c : visibleActive) {
            Animated a = active.get(c);
            if (a == null || a.tick == tick) continue;
            BlockStateData b = a.cells.get(c);
            if (b == null || b.isAir()) continue;
            a.tick = tick;
            tickAnimatedEntry(a, b, tick);
        }
    }

    private void tickAnimatedEntry(Animated a, BlockStateData b, long tick) {
        if (fence(b.blockId().path())) {
            a.previousOffset = a.offset;
            a.offset = ElectricFenceDoorEmitter.stepOffsetPerTick(a.offset, b.booleanProperty("open", false));
        } else {
            a.emitter.tickCarriageAnimations(a.id, a.id, RenderPose.IDENTITY, a.cells, tick, rain, handles);
        }
    }

    public Optional<RenderSubmission> emitAnimatedWorldFrame(long frameId, float partialTick, Vec camera) {
        if (visibleActive.isEmpty() && !hadAnimatedWorldBlocks) return Optional.empty();
        worldAnimBuilder.reset(frameId, partialTick);
        worldAnimTexturesScratch.clear();
        final double maxDistSq = 112.0 * 112.0;
        final double camX = camera != null ? camera.x() : 0.0;
        final double camY = camera != null ? camera.y() : 0.0;
        final double camZ = camera != null ? camera.z() : 0.0;
        final boolean hasCam = camera != null;
        for (Cell c : visibleActive) {
            if (hasCam) {
                double dx = (c.x() + 0.5) - camX;
                double dy = (c.y() + 0.5) - camY;
                double dz = (c.z() + 0.5) - camZ;
                if (dx * dx + dy * dy + dz * dz > maxDistSq) continue;
            }
            Animated a = active.get(c);
            if (a == null) continue;
            BlockStateData b = a.cells.get(c);
            if (fence(b.blockId().path())) {
                if (!fenceMeshSubmitted) {
                    worldAnimBuilder.addProceduralMesh(ElectricFenceDoorEmitter.leafMesh());
                    fenceMeshSubmitted = true;
                }
                Face facing = BlockStateData.parseHorizontalFace(b.propertyOrDefault("facing", "north"));
                worldAnimBuilder.addGroup(ElectricFenceDoorEmitter.buildFrame(ActionGroupId.forMovingPart(a.id, "fence"),
                        c, facing, "right".equals(b.propertyOrDefault("hinge", "left")),
                        a.previousOffset + (a.offset - a.previousOffset) * partialTick));
            } else {
                emitWorldDynamics(a.emitter, context(a.id, a.cells, List.of(), partialTick, camera),
                        RenderSubmission.SOURCE_WORLD_ANIM, frameId, partialTick, worldAnimBuilder, worldAnimTexturesScratch);
            }
        }
        worldAnimTexturesScratch.values().forEach(worldAnimBuilder::addDynamicTexture);
        worldAnimTexturesScratch.clear();
        hadAnimatedWorldBlocks = !visibleActive.isEmpty();

        List<ActionGroupFrame> groups = worldAnimBuilder.groups();
        int gCount = groups.size();
        long sig = computeWorldAnimStructuralSig(worldAnimBuilder);
        long poseSig = computeWorldAnimPoseSig(groups);
        if (lastAnimStructureValid && gCount > 0 && gCount == lastAnimGroupCount
                && sig == lastAnimStructuralSig && worldAnimBuilder.deformedMeshes().isEmpty()) {
            if (poseSig == lastAnimPoseSig) {
                return Optional.empty();
            }
            lastAnimPoseSig = poseSig;
            worldAnimPoseBatch.reset(frameId, gameTick);
            for (int i = 0; i < gCount; i++) {
                ActionGroupFrame g = groups.get(i);
                worldAnimPoseBatch.addPose(g.groupId(), g.parentGroupId(), g.currentPose());
            }
            willow.train.hexie.render.scene.SceneTxnQueue.submitPoseBatch(worldAnimPoseBatch);
            return Optional.empty();
        }

        willow.train.hexie.render.scene.SceneTxnQueue.clearSource(RenderSubmission.SOURCE_WORLD_ANIM);
        lastAnimStructureValid = gCount > 0;
        lastAnimStructuralSig = sig;
        lastAnimPoseSig = poseSig;
        lastAnimGroupCount = gCount;
        return Optional.of(worldAnimBuilder.build());
    }

    private static long computeWorldAnimStructuralSig(RenderSubmission.Builder b) {
        List<ActionGroupFrame> groups = b.groups();
        long h = 0x9E3779B97F4A7C15L ^ groups.size();
        for (int i = 0, n = groups.size(); i < n; i++) {
            ActionGroupFrame g = groups.get(i);
            h = h * 31L + g.groupId();
            h = h * 31L + g.parentGroupId();
            h = h * 31L + g.kind().ordinal();
            h = h * 31L + g.structureRevision();
            h = h * 31L + g.parts().size();
            h = h * 31L + g.groupParams().hashCode();
        }
        List<DynamicTextureSpec> texs = b.dynamicTextures();
        h = h * 31L + texs.size();
        for (int i = 0, n = texs.size(); i < n; i++) {
            DynamicTextureSpec t = texs.get(i);
            h = h * 31L + t.textureId().hashCode();
            h = h * 31L + t.revision();
        }
        List<VectorTextSurface> surfaces = b.vectorTextSurfaces();
        h = h * 31L + surfaces.size();
        for (int i = 0, n = surfaces.size(); i < n; i++) {
            h = h * 31L + surfaces.get(i).hashCode();
        }
        h = h * 31L + b.proceduralMeshes().size();
        h = h * 31L + b.openings().size();
        h = h * 31L + b.lights().size();
        h = h * 31L + b.gizmoOverlays().size();
        h = h * 31L + b.removedGroupIds().size();
        return h;
    }

    private static long computeWorldAnimPoseSig(List<ActionGroupFrame> groups) {
        long h = 17L;
        for (int i = 0, n = groups.size(); i < n; i++) {
            h = h * 31L + groups.get(i).currentPose().hashCode();
        }
        return h;
    }

    public void onResourceReload() {
        fenceMeshSubmitted = false;
        visibleActive.clear();
        stationary.clear();
        active.values().forEach(a -> a.emitter.clear());
        hasWorldDecalsSig = false;
        lastAnimStructureValid = false;
        willow.train.hexie.render.scene.SceneTxnQueue.clearSource(RenderSubmission.SOURCE_WORLD_ANIM);
    }

    public void clear() {
        active.clear();
        visibleActive.clear();
        stationary.clear();
        fenceMeshSubmitted = false;
        hadAnimatedWorldBlocks = false;
        hasWorldDecalsSig = false;
        worldDecalsSig = 0L;
        worldDecalsRev = 0L;
        lastAnimStructureValid = false;
        lastAnimGroupCount = 0;
        willow.train.hexie.render.scene.SceneTxnQueue.clearSource(RenderSubmission.SOURCE_WORLD_ANIM);
    }
}
