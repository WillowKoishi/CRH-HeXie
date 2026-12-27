package willow.train.hexie.animation.emitter;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.picking.SurfaceRay;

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
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.render.*;
import willow.train.hexie.render.scene.SceneTxnQueue;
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
    private final Map<Long, Set<Cell>> animatedCellsByChunk = new HashMap<>();
    private final Map<Long, CarriageDynamicVisualEmitter> chunkStationaryEmitters = new HashMap<>();
    private final CarriageDynamicVisualEmitter stationary = new CarriageDynamicVisualEmitter();
    private final RainProbe rain;
    private final HandleLookup handles;
    private final AssetAvailability assets;
    private final PartTriangleSource triangles;
    private final MountedDisplayLayoutLookup layouts;
    private boolean hadAnimatedWorldBlocks;
    private boolean fenceMeshSubmitted;
    private long gameTick;
    private final String staticSourceId;
    private final String animSourceId;
    private final RenderSubmission.Builder worldAnimBuilder;
    private final Map<String, DynamicTextureSpec> worldAnimTexturesScratch = new HashMap<>(8);
    private boolean lastAnimStructureValid;
    private boolean lastAnimHadInterp;
    private long lastAnimStructuralSig;
    private long lastAnimPoseSig;
    private int lastAnimGroupCount;
    private Map<Cell, BlockStateData> cachedStill = Map.of();
    private List<CarriageAttachmentsMsg.AttachmentEntry> cachedFreePaintAttachments = List.of();

    public WorldVisualEmitter(RainProbe rain, HandleLookup handles, AssetAvailability assets,
                              PartTriangleSource triangles, MountedDisplayLayoutLookup layouts) {
        this(rain, handles, assets, triangles, layouts,
                RenderSubmission.SOURCE_WORLD, RenderSubmission.SOURCE_WORLD_ANIM, true);
    }

    public WorldVisualEmitter(RainProbe rain, HandleLookup handles, AssetAvailability assets,
                              PartTriangleSource triangles, MountedDisplayLayoutLookup layouts,
                              String staticSourceId, String animSourceId, boolean unusedAllowPoseBatch) {
        this.rain = rain;
        this.handles = handles;
        this.assets = assets == null ? AssetAvailability.EMPTY : assets;
        this.triangles = triangles;
        this.layouts = layouts;
        this.staticSourceId = staticSourceId != null ? staticSourceId : RenderSubmission.SOURCE_WORLD;
        this.animSourceId = animSourceId != null ? animSourceId : RenderSubmission.SOURCE_WORLD_ANIM;
        this.worldAnimBuilder = RenderSubmission.builder(this.animSourceId, 0L, 1.0f);
    }

    private static boolean fence(String path) {
        return "electric_fence_door".equals(path) || "electric_fence_door_block".equals(path);
    }

    public static boolean isAnimatedState(BlockStateData state) {
        return state != null && animated(state);
    }

    /**
     * Update the existing animation before its next tick. The caller retains the new
     * world cell for future chunk builds. Never create a second owner for the upper half.
     */
    public boolean updateDoor(WorldCell previous, WorldCell next) {
        if (previous == null || !previous.cell().equals(next.cell())
                || !previous.supports().equals(next.supports())) return false;
        BlockStateData old = previous.state(), state = next.state();
        if (!old.blockId().isHexie() || !old.blockId().equals(state.blockId())) return false;
        String path = state.blockId().path();
        if (!AnimationChanges.worldDoor(old, state, fence(path))) return false;
        if (CarriageDynamicVisualEmitter.isCustomRenderedDoorPath(path)
                && "upper".equals(state.properties().get("half"))) return true;
        Cell cell = next.cell();
        Animated entry = active.get(cell);
        if (entry == null || !visibleActive.contains(cell) || !old.equals(entry.cells.get(cell))) return false;
        entry.cells = Map.of(cell, state);
        return true;
    }

    private static boolean animated(BlockStateData state) {
        if (!"hexie".equals(state.blockId().namespace())) return false;
        String p = state.blockId().path();
        if ("upper".equals(state.properties().get("half")) && CarriageDynamicVisualEmitter.isCustomRenderedDoorPath(p)) {
            return false;
        }
        return fence(p) || hasAnimatedModelParts(p)
                || state.payloadAs(ModelWorkbenchCellData.class)
                        .map(CarriageDynamicVisualEmitter::hasAnyDoorNode).orElse(false);
    }

    /** HeXie block paths that add standalone models to the native block mesh. */
    public static boolean hasAnimatedModelParts(String path) {
        return CarriageDynamicVisualEmitter.isCustomRenderedDoorPath(path)
                || CarriageDynamicVisualEmitter.isObjEndFacePath(path)
                || CarriageDynamicVisualEmitter.isStandaloneCouplerPath(path)
                || EndFaceDeformEmitter.CARRIAGE25G_ENDFACE_PATH.equals(path)
                || "crh1a_head".equals(path) || "ss7d_head".equals(path) || "cr200j_front".equals(path)
                || willow.train.hexie.traincontrol.cab.DrivingConsoleVisualEmitter.isConsoleBlockPath(path);
    }

    /** Bake one preview layer, with block meshes already drawn and no live world animation state. */
    public static List<ModelPartRef> previewModelParts(Map<Cell, BlockStateData> cells, long gameTick) {
        if (cells.isEmpty()) return List.of();
        var builder = RenderSubmission.builder("carriage_preview", gameTick, 1f);
        samplePreview(cells, gameTick, builder);
        List<ModelPartRef> parts = new ArrayList<>();
        for (var group : builder.build().groups()) {
            // The group already includes the cell position. Legacy upper leaves add their own offset.
            for (var part : group.parts()) {
                parts.add(new ModelPartRef(part.geometryId(), part.materialId(),
                        group.currentPose().compose(part.localPose()), part.params()));
            }
        }
        return parts;
    }

    /** Use the same neutral preview pose for an image and its host in the consist editor. */
    public static DecalBatch.Frames previewFrames(Map<Cell, BlockStateData> cells, long gameTick) {
        var emitter = samplePreview(cells, gameTick, RenderSubmission.builder("carriage_preview", gameTick, 1f));
        return (cell, sink) -> {
            var state = cells.get(cell);
            if (state != null) emitter.visitMovingParts(STATIC_ID, cell, state, true, sink);
        };
    }

    private static CarriageDynamicVisualEmitter samplePreview(Map<Cell, BlockStateData> cells, long gameTick,
                                                              RenderSubmission.Builder builder) {
        // ROOT keeps the native coupler bases and end walls. A fresh emitter samples door targets
        // directly and skips upper door halves, without ticking or submitting anything to the world.
        var context = new CarriageEmitContext(STATIC_ID, STATIC_ID, ROOT, RenderPose.IDENTITY, Vec.ZERO,
                cells, List.of(), 0.0, null, Map.of(), ignored -> Map.of(), gameTick, 1f, null,
                PartTriangleSource.EMPTY, HandleLookup.NEUTRAL, AssetAvailability.EMPTY,
                MountedDisplayLayoutLookup.EMPTY, ignored -> Optional.empty());
        var emitter = new CarriageDynamicVisualEmitter();
        emitter.emitCarriageDynamics(context, builder);
        return emitter;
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
        var out = RenderSubmission.builder(staticSourceId, tick, 1f);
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
        for (StickerEntry sticker : stickers) {
            if (sticker.fragment() != null) continue;
            boolean hitsFreePaint = false;
            for (Cell cell : sticker.footprint()) {
                if (isFreePaintBlock(still.get(cell))) {
                    hitsFreePaint = true;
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
            }
        }

        Map<Cell, BlockStateData> effectiveStill;
        if (still.equals(cachedStill)) {
            effectiveStill = cachedStill;
        } else {
            effectiveStill = still.isEmpty() ? Map.of() : Collections.unmodifiableMap(still);
            cachedStill = effectiveStill;
        }
        List<CarriageAttachmentsMsg.AttachmentEntry> effectiveAttachments;
        if (freePaintAttachments.equals(cachedFreePaintAttachments)) {
            effectiveAttachments = cachedFreePaintAttachments;
        } else {
            effectiveAttachments = freePaintAttachments.isEmpty() ? List.of() : List.copyOf(freePaintAttachments);
            cachedFreePaintAttachments = effectiveAttachments;
        }

        var textures = new HashMap<String, DynamicTextureSpec>();
        emitWorldDynamics(stationary, context(STATIC_ID, effectiveStill, effectiveAttachments, 1f, camera),
                RenderSubmission.SOURCE_WORLD, tick, 1f, out, textures);
        // World window openings are authoritatively submitted via StickerClientController -> replaceWorldOpenings().
        // World surface-projected decals are authoritatively submitted via NeoForgeWorldRenderBridge -> DecalProjector.
        textures.values().forEach(out::addDynamicTexture);
        benchGizmos.forEach(out::addGizmoOverlay);
        return out.build();
    }

    /**
     * Per-chunk incremental static world submission: updates ONLY animated/static blocks belonging
     * to {@code chunkKey} under {@code sourceId = staticSourceId + ":" + chunkKey}, leaving all
     * other loaded chunks and their renderer caches completely untouched.
     */
    public RenderSubmission emitStaticChunk(long chunkKey, long tick,
                                            Collection<WorldCell> chunkCells,
                                            Collection<StickerEntry> chunkStickers,
                                            Collection<GizmoOverlaySubmission> chunkBenchGizmos,
                                            Vec camera) {
        gameTick = tick;
        String chunkSourceId = staticSourceId + ":" + chunkKey;
        var out = RenderSubmission.builder(chunkSourceId, tick, 1f);
        Map<Cell, BlockStateData> still = new LinkedHashMap<>();
        Set<Cell> prevAnim = animatedCellsByChunk.get(chunkKey);
        Set<Cell> nextAnim = null;

        for (WorldCell entry : chunkCells) {
            Cell c = entry.cell();
            BlockStateData b = entry.state();
            if (b.isAir()) {
                active.remove(c);
                visibleActive.remove(c);
                continue;
            }
            emitBogeys(entry, out);
            if (!animated(b)) {
                active.remove(c);
                visibleActive.remove(c);
                still.put(c, b);
                continue;
            }
            if (nextAnim == null) nextAnim = new LinkedHashSet<>(4);
            nextAnim.add(c);
            visibleActive.add(c);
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
        if (prevAnim != null) {
            for (Cell oldC : prevAnim) {
                if (nextAnim == null || !nextAnim.contains(oldC)) {
                    active.remove(oldC);
                    visibleActive.remove(oldC);
                }
            }
        }
        if (nextAnim == null || nextAnim.isEmpty()) {
            animatedCellsByChunk.remove(chunkKey);
        } else {
            animatedCellsByChunk.put(chunkKey, nextAnim);
        }

        List<CarriageAttachmentsMsg.AttachmentEntry> freePaintAttachments = List.of();
        if (chunkStickers != null && !chunkStickers.isEmpty() && !still.isEmpty()) {
            var list = new ArrayList<CarriageAttachmentsMsg.AttachmentEntry>(chunkStickers.size());
            for (StickerEntry sticker : chunkStickers) {
                if (sticker.fragment() != null) continue;
                boolean hitsFreePaint = false;
                for (Cell cell : sticker.footprint()) {
                    if (isFreePaintBlock(still.get(cell))) {
                        hitsFreePaint = true;
                        break;
                    }
                }
                if (hitsFreePaint) {
                    BlockId kind = sticker.mode() == StickerMode.DECAL
                            ? BlockId.hexie("custom_sticker")
                            : BlockId.hexie("window_sticker");
                    list.add(new CarriageAttachmentsMsg.AttachmentEntry(
                            sticker.anchorCell(),
                            new AttachmentData(sticker.id(), kind, sticker.toAttachmentPayload())));
                }
            }
            freePaintAttachments = list;
        }

        if (!still.isEmpty()) {
            CarriageDynamicVisualEmitter chunkEmitter = chunkStationaryEmitters.computeIfAbsent(
                    chunkKey, ignored -> new CarriageDynamicVisualEmitter());
            var textures = new HashMap<String, DynamicTextureSpec>();
            emitWorldDynamics(chunkEmitter, context(STATIC_ID, still, freePaintAttachments, 1f, camera),
                    chunkSourceId, tick, 1f, out, textures);
            textures.values().forEach(out::addDynamicTexture);
        } else {
            CarriageDynamicVisualEmitter removed = chunkStationaryEmitters.remove(chunkKey);
            if (removed != null) removed.clear();
        }
        if (chunkBenchGizmos != null && !chunkBenchGizmos.isEmpty()) {
            chunkBenchGizmos.forEach(out::addGizmoOverlay);
        }
        return out.build();
    }

    /** Unbinds a single unloaded/emptied chunk without affecting any other loaded chunk. */
    public RenderSubmission removeStaticChunk(long chunkKey, long tick) {
        Set<Cell> prevAnim = animatedCellsByChunk.remove(chunkKey);
        if (prevAnim != null) {
            for (Cell c : prevAnim) {
                active.remove(c);
                visibleActive.remove(c);
            }
        }
        CarriageDynamicVisualEmitter removed = chunkStationaryEmitters.remove(chunkKey);
        if (removed != null) removed.clear();
        return RenderSubmission.builder(staticSourceId + ":" + chunkKey, tick, 1f).build();
    }

    /** Emits standalone world attached bogeys under their own independent sourceId. */
    public RenderSubmission emitAttachedWorldBogeys(String sourceId, long tick,
                                                    Collection<BogeyAttachmentPayload> attachedBogeys) {
        var out = RenderSubmission.builder(sourceId, tick, 1f);
        if (attachedBogeys != null) {
            for (BogeyAttachmentPayload bp : attachedBogeys) {
                if (bp != null) {
                    emitAttachedWorldBogey(bp, out);
                }
            }
        }
        return out.build();
    }

    private static void emitBogeys(WorldCell entry, RenderSubmission.Builder out) {
        var supports = entry.supports();
        var state = entry.state();
        Cell c = entry.cell();
        if (supports.isEmpty() && state.payload().orElse(null) instanceof BogeyCellData data) {
            boolean x = "x".equals(state.propertyOrDefault("axis", "z"));
            var pos = new Vec(c.x(), c.y(), c.z()).add(BogeyRenderEmitter.modelOrigin(data, x));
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
            out.addGroup(new ActionGroupFrame(gid, ROOT, ActionGroupFrame.GroupKind.STATIC_WORLD,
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
        var bogeyParts = BogeyRenderEmitter.emitParts(bogeyId, 0, data.reversed(), Mat4.IDENTITY,
                false, 0, QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
        if (!bogeyParts.isEmpty()) {
            var bogeyPos = new Vec(c.x(), c.y(), c.z()).add(BogeyRenderEmitter.modelOrigin(data, xAxis));
            RenderPose bogeyPose = RenderPose.rigid(bogeyPos, xAxis ? Quat.rotationY(Math.PI / 2) : Quat.IDENTITY);
            long bogeyGid = ActionGroupId.forMovingPart(STATIC_ID, "attbogey:" + c);
            out.addGroup(new ActionGroupFrame(bogeyGid, ROOT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    Integer.toUnsignedLong(bp.hashCode()), bogeyPose, Optional.empty(),
                    bogeyParts, InstanceParams.DEFAULT));
        }

        BlockStateData synthetic = BogeySupportResolver.effectiveAttachedBogeyState(data, xAxis, null);
        String baseGeom = CarriageRenderEmitter.blockStateGeometryId(synthetic);
        RenderPose bolsterPose = CarriageDynamicVisualEmitter.buildBolsterLocalPose(placement, xAxis, bogeyId);
        long bolsterGid = ActionGroupId.forMovingPart(STATIC_ID, "attbolster:" + c);
        out.addGroup(new ActionGroupFrame(bolsterGid, ROOT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                Integer.toUnsignedLong(bp.hashCode() * 31 + 7),
                RenderPose.translated(c.x(), c.y(), c.z()), Optional.empty(),
                List.of(ModelPartRef.of(BogeyRenderEmitter.bolsterGeometry(bogeyId, baseGeom), "cutout", bolsterPose)),
                InstanceParams.DEFAULT));
    }

    public MovingPartRay.Hit pickBogey(Cell mount, BogeyCellData data, boolean xAxis, Face headFacing,
                                       SurfaceRay ray, double reach) {
        if (triangles == null || !MovingPartRay.nearBogey(mount, ray, reach)) return null;
        Vec origin = new Vec(mount.x(), mount.y(), mount.z()).add(BogeyRenderEmitter.modelOrigin(data, xAxis));
        var support = RenderPose.rigid(origin, xAxis ? Quat.rotationY(Math.PI / 2) : Quat.IDENTITY);
        String model = data.bogeyTypeId();
        if (model.isBlank()) model = headFacing == null ? "hexie:cw2" : "hexie:dt206";
        var parts = BogeyRenderEmitter.emitParts(model, 0, data.reversed(), Mat4.IDENTITY,
                false, 0, QjRunningGearKinematics.MAX_SPEED_BPT, null, headFacing == Face.SOUTH || headFacing == Face.EAST);
        var pick = new MovingPartRay(ray, reach, 1, triangles);
        var top = headFacing == null ? BogeySupportResolver.effectiveAttachedBogeyState(data, xAxis, null) : null;
        pick.testBogey(mount, data, xAxis, top, support, parts);
        return pick.nearest();
    }

    public float ss7dKnuckleProgress(Cell cell, boolean open, float partial) {
        Animated a = active.get(cell);
        return a == null ? (open ? 1f : 0f) : a.emitter.ss7dKnuckleProgress(a.id, cell, open, partial);
    }

    public ActionGroupFrame stationaryFrame(long chunk, Cell cell, String path) {
        var emitter = chunkStationaryEmitters.get(chunk);
        return emitter == null ? null : emitter.stationaryFrame(STATIC_ID, cell, path);
    }

    public void visitMovingParts(Cell cell, CarriageDynamicVisualEmitter.PartVisitor sink) {
        Animated a = active.get(cell);
        if (a == null || !visibleActive.contains(cell)) return;
        var state = a.cells.get(cell);
        if (state == null) return;
        if (fence(state.blockId().path())) {
            Face facing = BlockStateData.parseHorizontalFace(state.propertyOrDefault("facing", "north"));
            sink.visit("fence", 0, ElectricFenceDoorEmitter.buildFrame(ActionGroupId.forMovingPart(a.id, "fence"),
                    cell, facing, "right".equals(state.propertyOrDefault("hinge", "left")), a.previousOffset, a.offset));
        } else {
            a.emitter.visitMovingParts(a.id, cell, state, true, sink);
        }
    }

    public MovingPartRay.Hit pickDoor(Cell cell, SurfaceRay worldRay, double reach, float partial) {
        Animated a = active.get(cell);
        if (a == null || triangles == null || !visibleActive.contains(cell)) return null;
        var state = a.cells.get(cell);
        if (state == null) return null;
        var ray = new MovingPartRay(worldRay, reach, partial, triangles);
        String path = state.blockId().path();
        if ("ss7d_head".equals(path) || "crh1a_head".equals(path)) return null;
        if (fence(path)) {
            Face facing = BlockStateData.parseHorizontalFace(state.propertyOrDefault("facing", "north"));
            ray.test(cell, path, ElectricFenceDoorEmitter.buildFrame(ActionGroupId.forMovingPart(a.id, "fence"),
                    cell, facing, "right".equals(state.propertyOrDefault("hinge", "left")), a.previousOffset, a.offset));
        } else {
            a.emitter.pickMovingParts(a.id, cell, state, ray);
        }
        return ray.nearest();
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

    /**
     * 20Hz animated world block tick snapshot: emits {@code (prevPose, currPose)} on moving doors,
     * electric fence doors, couplers, wipers, fairings, console handles, and workbench doors so the
     * renderer's {@code GroupPose.localAt(partialTick)} performs all 120-240 FPS display interpolation
     * with ZERO per-render-frame {@code :core} emission.
     */
    public Optional<RenderSubmission> emitAnimatedWorldTick(long tickId, Vec camera) {
        if (visibleActive.isEmpty() && !hadAnimatedWorldBlocks) return Optional.empty();
        worldAnimBuilder.reset(tickId, 1.0f);
        worldAnimTexturesScratch.clear();
        for (Cell c : visibleActive) {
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
                        a.previousOffset, a.offset));
            } else {
                a.emitter.setTickInterpolationMode(true);
                try {
                    emitWorldDynamics(a.emitter, context(a.id, a.cells, List.of(), 1.0f, camera),
                            animSourceId, tickId, 1.0f, worldAnimBuilder, worldAnimTexturesScratch);
                } finally {
                    a.emitter.setTickInterpolationMode(false);
                }
            }
        }
        worldAnimTexturesScratch.values().forEach(worldAnimBuilder::addDynamicTexture);
        worldAnimTexturesScratch.clear();
        hadAnimatedWorldBlocks = !visibleActive.isEmpty();

        List<ActionGroupFrame> groups = worldAnimBuilder.groups();
        int gCount = groups.size();
        boolean anyInterp = false;
        for (int i = 0; i < gCount; i++) {
            if (groups.get(i).previousMotionPose().isPresent()) {
                anyInterp = true;
                break;
            }
        }
        long sig = anyInterp ? 0L : computeWorldAnimStructuralSig(worldAnimBuilder);
        long poseSig = anyInterp ? 0L : computeWorldAnimPoseSig(groups);
        if (lastAnimStructureValid && !anyInterp && !lastAnimHadInterp && gCount > 0 && gCount == lastAnimGroupCount
                && sig == lastAnimStructuralSig && poseSig == lastAnimPoseSig) {
            return Optional.empty();
        }
        lastAnimStructureValid = gCount > 0;
        lastAnimHadInterp = anyInterp;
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
        var deforms = b.deformedMeshes();
        h = h * 31L + deforms.size();
        for (int i = 0, n = deforms.size(); i < n; i++) {
            var dm = deforms.get(i);
            h = h * 31L + dm.groupId();
            h = h * 31L + dm.poseRevision();
            h = h * 31L + dm.vertices().size();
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
        animatedCellsByChunk.clear();
        chunkStationaryEmitters.values().forEach(CarriageDynamicVisualEmitter::clear);
        chunkStationaryEmitters.clear();
        stationary.clear();
        cachedStill = Map.of();
        cachedFreePaintAttachments = List.of();
        active.values().forEach(a -> a.emitter.clear());
        lastAnimStructureValid = false;
        lastAnimHadInterp = false;
        SceneTxnQueue.clearSource(animSourceId);
    }

    public void clear() {
        active.clear();
        visibleActive.clear();
        animatedCellsByChunk.clear();
        chunkStationaryEmitters.values().forEach(CarriageDynamicVisualEmitter::clear);
        chunkStationaryEmitters.clear();
        stationary.clear();
        cachedStill = Map.of();
        cachedFreePaintAttachments = List.of();
        fenceMeshSubmitted = false;
        hadAnimatedWorldBlocks = false;
        lastAnimStructureValid = false;
        lastAnimHadInterp = false;
        lastAnimGroupCount = 0;
        SceneTxnQueue.clearSource(animSourceId);
    }
}
