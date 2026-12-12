package willow.train.hexie.animation.emitter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.bogey.QjRunningGearKinematics;
import willow.train.hexie.animation.coupler.EndFaceDeformEmitter;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.*;
import willow.train.hexie.animation.graph.ActionGroupId;
import willow.train.hexie.animation.graph.CarriageRenderEmitter;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.hunting.HuntingFrame;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg.AttachmentEntry;
import willow.train.hexie.consist.sync.CarriagePoseInterpolation;
import willow.train.hexie.consist.sync.SyncClientCache;
import willow.train.hexie.consist.sync.TrainComposition;
import willow.train.hexie.render.*;

/** Session-local playback. The sync cache owns its bodies independently of this object. */
public final class ConsistVisualOrchestrator {
    /** Both transforms are in carriage coordinates. Wheel phase is continuous, in degrees. */
    public record BogeySample(String modelId, boolean reversed, RenderPose support,
                              RenderPose bodyMount, double wheelDegrees) {}

    public record Motion(double speedMps, Map<UUID, BogeySample> bogeys, HuntingFrame hunting) {
        public Motion(double speedMps, Map<UUID, BogeySample> bogeys) {
            this(speedMps, bogeys, HuntingFrame.ZERO);
        }

        public Motion {
            bogeys = Collections.unmodifiableMap(new LinkedHashMap<>(bogeys));
            hunting = hunting == null ? HuntingFrame.ZERO : hunting;
        }
    }

    private static final double BOGEY_DETAIL_LOD_DIST_SQ = 96.0 * 96.0;

    private static final class CachedBogeyEval {
        String modelId;
        double angle;
        boolean reversed;
        Mat4 bodyInBogey;
        double signedSpeedBpt;
        RenderPose lastSupport;
        RenderPose lastMount;
        List<ModelPartRef> parts = List.of();
        boolean mergedFrame;
        int wheelCount;
        long frameGroupId;
        long frameRev;
        List<ModelPartRef> frameParts = List.of();
        long[] partGroupIds = new long[0];
        long[] partRevs = new long[0];
        List<List<ModelPartRef>> identityParts = List.of();
        RenderPose cachedFramesSupport;
        ActionGroupFrame[] cachedFrames = new ActionGroupFrame[0];
        boolean cachedFramesHasInterp;
    }

    private record FastSpinBogey(
            CachedBogeyEval eval,
            String modelId,
            boolean reversed,
            double prevAngle,
            double currAngle,
            boolean farLod,
            double signedSpeedBpt,
            long bodyGid) {}

    private static final class Car {
        final long bodyGroupId;
        final CarriagePoseInterpolation<Motion> playback = new CarriagePoseInterpolation<>();
        UUID train;
        List<AttachmentEntry> attachments = List.of();
        Map<Cell, BlockStateData> compiledCells;
        List<ModelPartRef> bodyParts = List.of();
        long cachedBodyFrameRev = Long.MIN_VALUE;
        RenderPose cachedBodyFramePose;
        RenderPose cachedBodyFramePrevPose;
        List<ModelPartRef> cachedBodyFrameParts;
        ActionGroupFrame cachedBodyFrame;
        final Map<UUID, CachedBogeyEval> bogeyEvalCache = new HashMap<>();
        long lastTick = Long.MIN_VALUE;

        Car(UUID id) {
            this.bodyGroupId = ActionGroupId.forMovingPart(id, "body");
        }
    }

    private final SyncClientCache<?> cache;
    private final Map<UUID, TrainComposition> compositions = new LinkedHashMap<>();
    private final Map<UUID, CarriagePoseInterpolation.Timeline> timelines = new HashMap<>();
    private final Map<UUID, Car> cars = new HashMap<>();
    private final CarriageDynamicVisualEmitter dynamics = new CarriageDynamicVisualEmitter();
    private final CarriageLightingEmitter lighting = new CarriageLightingEmitter();
    private final BlockLightInspector inspector;
    private final RainProbe rain;
    private final HandleLookup handles;
    private final AssetAvailability assets;
    private final MountedDisplayLayoutLookup layouts;
    private final PartTriangleSource triangles;
    private long gameTick;
    private boolean skipBodyPartList;

    /** Enables zero-allocation skipping of dead {@code bodyParts} when platform compiles carriage bodies directly. */
    public void setSkipBodyPartList(boolean skip) {
        this.skipBodyPartList = skip;
    }

    public static final String SOURCE_CONSIST_PREFIX = "consist:";
    public static final String SOURCE_CONSIST_LIGHTS = "consist_lights";

    private static final class TrainEmitState {
        final UUID trainId;
        final String sourceId;
        final RenderSubmission.Builder builder;
        final willow.train.hexie.render.scene.PoseBatch wheelBatch;
        final List<FastSpinBogey> fastSpinBogeys = new ArrayList<>(8);
        boolean fastWheelBatchActive;
        RenderSubmission lastSub;
        long lastSig;
        boolean lastHadInterp;
        List<CarriageLightingEmitter.CarriageLightInput> cachedLights = List.of();

        TrainEmitState(UUID trainId) {
            this.trainId = trainId;
            this.sourceId = SOURCE_CONSIST_PREFIX + trainId;
            this.builder = RenderSubmission.builder(this.sourceId, 0L, 1.0f);
            this.wheelBatch = new willow.train.hexie.render.scene.PoseBatch(0L, this.sourceId, 0L, 32);
        }
    }

    // Reusable per-frame scratch collections (zero per-frame HashMap/ArrayList churn whether static or moving)
    private final List<CarriageLightingEmitter.CarriageLightInput> scratchLamps = new ArrayList<>(16);
    private final Map<String, DynamicTextureSpec> scratchTextures = new LinkedHashMap<>(16);
    private final Map<UUID, RenderPose> scratchBasePoses = new LinkedHashMap<>(16);
    private final Map<UUID, RenderPose> scratchInterpPoses = new LinkedHashMap<>(16);
    private final Map<UUID, RenderPose> scratchPrevBodyPoses = new LinkedHashMap<>(16);
    private final Map<UUID, CarriagePoseInterpolation.Window<Motion>> scratchWindows = new HashMap<>(16);
    private final Map<UUID, CarriagePoseInterpolation.Window<Motion>> scratchPrevWindows = new HashMap<>(16);
    private final Map<UUID, HuntingFrame> scratchHunting = new HashMap<>(16);
    private final Map<UUID, HuntingFrame> scratchPrevHunting = new HashMap<>(16);
    private final Map<UUID, CarriageBody<?>> scratchBodies = new HashMap<>(16);
    private final Map<UUID, TrainEmitState> trainStates = new LinkedHashMap<>();
    private final java.util.Set<UUID> dirtyTrains = new java.util.LinkedHashSet<>();
    private final java.util.Set<UUID> pendingRemovedTrains = new java.util.LinkedHashSet<>();
    private final List<FastSpinBogey> fastSpinBogeys = new ArrayList<>(16);
    private volatile boolean hasFastSpinBogeys;
    private boolean fastWheelBatchActive;
    private RenderSubmission lastTickSub;
    private long lastTickSig;
    private boolean lastTickHadInterp;
    private boolean lightsSubmitted;
    private long lastLightsSig = Long.MIN_VALUE;

    private final RenderSubmission.Builder streamingBuilder =
            RenderSubmission.builder(RenderSubmission.SOURCE_CONSIST, 0L, 0.0f);
    private final willow.train.hexie.render.scene.PoseBatch consistPoseBatch =
            new willow.train.hexie.render.scene.PoseBatch(0L, RenderSubmission.SOURCE_CONSIST, 0L, 64);

    public boolean hasFastSpinBogeys() {
        return hasFastSpinBogeys;
    }

    public boolean hasDirtyTrains() {
        return !dirtyTrains.isEmpty() || !pendingRemovedTrains.isEmpty();
    }

    public boolean hasAnyActiveTrains() {
        return !compositions.isEmpty() || !trainStates.isEmpty() || !pendingRemovedTrains.isEmpty();
    }

    public boolean hasAnyCachedLights() {
        for (TrainEmitState ts : trainStates.values()) {
            if (!ts.cachedLights.isEmpty()) return true;
        }
        return false;
    }

    public void markTrainDirty(UUID trainId) {
        if (trainId != null) {
            dirtyTrains.add(trainId);
        }
    }

    public void markCarriageDirty(UUID carriageId) {
        if (carriageId == null) return;
        Car car = cars.get(carriageId);
        if (car != null && car.train != null) {
            dirtyTrains.add(car.train);
            return;
        }
        for (TrainComposition tc : compositions.values()) {
            if (tc.orderedCarriages().contains(carriageId)) {
                dirtyTrains.add(tc.trainId());
                return;
            }
        }
    }

    public void markAllTrainsDirty() {
        dirtyTrains.addAll(compositions.keySet());
    }

    public ConsistVisualOrchestrator(SyncClientCache<?> cache, BlockLightInspector inspector,
                                     RainProbe rain, HandleLookup handles, AssetAvailability assets,
                                     MountedDisplayLayoutLookup layouts, PartTriangleSource triangles) {
        this.cache = cache;
        this.inspector = inspector;
        this.rain = rain;
        this.handles = handles;
        this.assets = assets;
        this.layouts = layouts;
        this.triangles = triangles;
    }

    public void setComposition(TrainComposition composition) {
        UUID train = composition.trainId();
        TrainComposition previous = compositions.put(train, composition);
        if (previous != null) {
            for (UUID id : previous.orderedCarriages()) {
                Car car = cars.get(id);
                if (car != null && train.equals(car.train) && !composition.orderedCarriages().contains(id)) {
                    if (car.playback.initialized() || cache.body(id).isPresent()) {
                        car.playback.detach();
                        discardEmptyTimeline(car.train);
                        car.train = null;
                    } else {
                        removeCarriage(id);
                    }
                }
            }
        }
        for (UUID id : composition.orderedCarriages()) bind(train, id);
        pendingRemovedTrains.remove(train);
        dirtyTrains.add(train);
    }

    private Car bind(UUID train, UUID id) {
        Car car = cars.computeIfAbsent(id, Car::new);
        if (!train.equals(car.train)) {
            car.playback.attach(timelines.computeIfAbsent(train, ignored -> new CarriagePoseInterpolation.Timeline()));
            discardEmptyTimeline(car.train);
            car.train = train;
        }
        return car;
    }

    private void discardEmptyTimeline(UUID train) {
        var timeline = timelines.get(train);
        if (timeline != null && timeline.isEmpty()) timelines.remove(train);
    }

    public void acceptPose(UUID train, UUID carriage, long sampleTick, Point3 position, Point3 velocity,
                           Quat rotation, Motion motion, boolean snap) {
        pendingRemovedTrains.remove(train);
        var playback = bind(train, carriage).playback;
        if (snap) playback.snap(position, velocity, rotation, sampleTick, motion);
        else playback.accept(position, velocity, rotation, sampleTick, motion);
    }

    /**
     * Installs a direct zero-buffer 1-tick interpolation window {@code [prevTick -> currTick]}
     * for client-solved on-track trajectories, eliminating multi-tick playback lag.
     */
    public void acceptDirectPose(UUID train, UUID carriage,
                                 long prevTick, Point3 prevPos, Point3 prevVel, Quat prevRot, Motion prevMotion,
                                 long currTick, Point3 currPos, Point3 currVel, Quat currRot, Motion currMotion) {
        pendingRemovedTrains.remove(train);
        var playback = bind(train, carriage).playback;
        var fromSample = new CarriagePoseInterpolation.Sample<>(prevTick, prevPos, prevVel, prevRot, prevMotion);
        var toSample = new CarriagePoseInterpolation.Sample<>(currTick, currPos, currVel, currRot, currMotion);
        playback.setDirectWindow(fromSample, toSample);
    }

    /**
     * Returns the authoritative (non-hunting) buffered rail {@link RenderPose} for {@code carriageId}
     * at {@code partialTick}, used for player physics carry and camera base orientation.
     */
    public Optional<RenderPose> basePose(UUID carriageId, float partialTick) {
        if (carriageId == null) return Optional.empty();
        Car car = cars.get(carriageId);
        if (car == null || !car.playback.initialized()) return Optional.empty();
        float pt = Float.isFinite(partialTick) ? partialTick : 0.0f;
        return Optional.of(framePose(car, pt, false));
    }

    /** Reads exact live rendered coupler animation state for unified client picking. */
    public CarriageDynamicVisualEmitter.CouplerLivePose liveCouplerPose(
            UUID carriageId, Cell cell, BlockStateData state, float partialTick, long gameTimeTicks) {
        return dynamics.liveCouplerPose(carriageId, cell, state, partialTick, gameTimeTicks);
    }

    /**
     * Returns the exact hunting-presented {@link RenderPose} rendered for {@code carriageId} at
     * {@code partialTick}, using the two transforms submitted by the tick snapshot.
     * Camera, seat offsets and picking follow the same rigid interpolation as the renderer.
     */
    public Optional<RenderPose> renderedPose(UUID carriageId, float partialTick) {
        if (carriageId == null) return Optional.empty();
        Car car = cars.get(carriageId);
        if (car == null || !car.playback.initialized()) return Optional.empty();
        float pt = Float.isFinite(partialTick) ? partialTick : 0.0f;
        return Optional.of(framePose(car, pt, true));
    }

    /** Returns the smoothly interpolated {@link HuntingFrame} for {@code carriageId} at {@code partialTick}. */
    public Optional<HuntingFrame> huntingFrame(UUID carriageId, float partialTick) {
        if (carriageId == null) return Optional.empty();
        Car car = cars.get(carriageId);
        if (car == null || !car.playback.initialized()) return Optional.empty();
        float pt = Float.isFinite(partialTick) ? partialTick : 0.0f;
        return Optional.of(sampleHunting(car.playback.window(pt)));
    }

    // GroupPose.localAt interpolates two final poses. Evaluate the very same
    // endpoints (including suspension) for cameras, picking and support frames.
    private static RenderPose framePose(Car car, float partialTick, boolean hunting) {
        if (partialTick <= 0) return endpoint(car.playback.window(0), hunting);
        if (partialTick >= 1) return endpoint(car.playback.window(1), hunting);
        return rigidLerp(endpoint(car.playback.window(0), hunting),
                endpoint(car.playback.window(1), hunting), partialTick);
    }

    private static RenderPose endpoint(CarriagePoseInterpolation.Window<Motion> w, boolean hunting) {
        RenderPose base = pose(w);
        return hunting ? CarriageDynamicVisualEmitter.applyHuntingToBodyPose(base, sampleHunting(w)) : base;
    }

    // The two tick endpoints can straddle a packet boundary. Resolve each
    // support, mount and wheel angle using that endpoint's own pair of samples.
    static BogeySample sampleBogey(CarriagePoseInterpolation.Window<Motion> w, UUID id, BogeySample fallback) {
        BogeySample to = w.to().payload().bogeys().getOrDefault(id, fallback);
        if (w.from() == w.to() || w.fraction() >= 1) return to;
        BogeySample from = w.from().payload().bogeys().getOrDefault(id, to);
        if (from == to || w.fraction() <= 0) return from;
        double t = w.fraction();
        return new BogeySample(to.modelId(), to.reversed(), rigidLerp(from.support(), to.support(), t),
                from.bodyMount().equals(to.bodyMount()) ? to.bodyMount() : rigidLerp(from.bodyMount(), to.bodyMount(), t),
                from.wheelDegrees() + (to.wheelDegrees() - from.wheelDegrees()) * t);
    }

    private static HuntingFrame sampleHunting(CarriagePoseInterpolation.Window<Motion> w) {
        Motion a = w.from().payload();
        Motion b = w.to().payload();
        HuntingFrame ha = a != null ? a.hunting() : HuntingFrame.ZERO;
        HuntingFrame hb = b != null ? b.hunting() : HuntingFrame.ZERO;
        if (ha.isZero() && hb.isZero()) return HuntingFrame.ZERO;
        if (w.from() == w.to()) return ha.sample();
        double spanSec = Math.max(0.0, (w.to().tick() - w.from().tick()) / 20.0);
        return HuntingFrame.interpolate(ha, hb, w.fraction(), spanSec);
    }

    public void setAttachments(UUID carriage, List<AttachmentEntry> attachments) {
        Car car = cars.computeIfAbsent(carriage, Car::new);
        car.attachments = List.copyOf(attachments);
        if (car.train != null) {
            dirtyTrains.add(car.train);
        }
    }

    public void tick(long clientTick) {
        tick(clientTick, clientTick);
    }

    /**
     * Advances interpolation timelines on monotonic {@code clientTick} while passing authoritative
     * {@code worldGameTime} ({@code level.getGameTime()}) to timestamped carriage animations
     * (e.g., {@code crh1a_head} nose covers and {@code RescueKnuckleState} coupler adapters).
     * Automatically marks ONLY trains with active animations or nearby live displays dirty.
     */
    public void tick(long clientTick, long worldGameTime) {
        tick(clientTick, worldGameTime, null);
    }

    public void tick(long clientTick, long worldGameTime, Vec camera) {
        gameTick = worldGameTime;
        timelines.values().forEach(t -> t.tick(clientTick));
        boolean displayTickDue = (worldGameTime & 3L) == 0L;
        cars.forEach((id, car) -> {
            if (!car.playback.initialized() || car.lastTick == clientTick) return;
            car.lastTick = clientTick;
            cache.body(id).ifPresent(body -> {
                RenderPose bp = pose(car.playback.window(1f));
                dynamics.tickCarriageAnimations(car.train, id, bp, body, worldGameTime, rain, handles);
                if (car.train != null) {
                    if (dynamics.hasActiveAnimationTick(id)) {
                        dirtyTrains.add(car.train);
                    } else if (displayTickDue && dynamics.hasLiveDisplayCandidate(id, body.cells())) {
                        if (camera == null || bp.translation().subtract(camera).lengthSquared() <= CarriageDynamicVisualEmitter.PIS_SCROLL_CULL_SQ) {
                            dirtyTrains.add(car.train);
                        }
                    }
                }
            });
        });
        // Any train that was interpolating on the prior tick must emit once more to settle to stationary pose
        for (TrainEmitState ts : trainStates.values()) {
            if (ts.lastHadInterp) {
                dirtyTrains.add(ts.trainId);
            }
        }
    }

    private static Vec vec(Point3 p) {
        return new Vec(p.x(), p.y(), p.z());
    }

    private static RenderPose pose(CarriagePoseInterpolation.Window<?> w) {
        return RenderPose.rigid(vec(CarriagePoseInterpolation.position(w)), CarriagePoseInterpolation.rotation(w));
    }

    private List<ModelPartRef> bodyParts(Car car, Map<Cell, BlockStateData> cells) {
        if (skipBodyPartList) {
            return List.of();
        }
        if (car.compiledCells != cells) {
            var parts = new ArrayList<ModelPartRef>();
            cells.forEach((c, b) -> {
                if (!b.isAir() && !CarriageDynamicVisualEmitter.isDynamicallyReplacedInBody(b)) {
                    BlockStateData bodyState = normalizeMovingBodyState(b);
                    parts.add(ModelPartRef.of(CarriageRenderEmitter.blockStateGeometryId(bodyState), "solid",
                            RenderPose.translated(c.x(), c.y(), c.z())));
                }
            });
            car.bodyParts = List.copyOf(parts);
            car.compiledCells = cells;
        }
        return car.bodyParts;
    }

    private static BlockStateData normalizeMovingBodyState(BlockStateData b) {
        if (b.properties().containsKey("assembled")
                || (b.blockId().isHexie() && EndFaceDeformEmitter.isSupportedEndFace(b.blockId().path()))) {
            return "true".equals(b.properties().get("assembled")) ? b : b.withProperty("assembled", "true");
        }
        return b;
    }

    private static Vec lerp(Vec a, Vec b, double t) {
        return a.add(b.subtract(a).scale(t));
    }

    private static RenderPose rigidLerp(RenderPose a, RenderPose b, double t) {
        return RenderPose.rigid(lerp(a.translation(), b.translation(), t), a.rotation().slerp(b.rotation(), t));
    }

    /**
     * 20Hz Tick Snapshot: emits the full consist parent-child tree ONCE per game tick with
     * {@code (prevPose, currPose)} on every moving parent &amp; child subgroup so the renderer's
     * {@code GroupPose.localAt(partialTick)} performs all 120-240 FPS display interpolation with
     * ZERO per-render-frame {@code :core} consist/dynamic traversal.
     */
    public RenderSubmission emitTickSnapshot(long frameId, Vec camera, boolean emitLights) {
        fastSpinBogeys.clear();
        if (fastWheelBatchActive) {
            willow.train.hexie.render.scene.SceneTxnQueue.clearSource(RenderSubmission.SOURCE_CONSIST);
            fastWheelBatchActive = false;
        }
        streamingBuilder.reset(frameId, 1.0f);
        dynamics.setTickInterpolationMode(true);
        try {
            populateConsistBuilderTick(streamingBuilder, camera, emitLights);
        } finally {
            dynamics.setTickInterpolationMode(false);
        }
        hasFastSpinBogeys = !fastSpinBogeys.isEmpty();
        List<ActionGroupFrame> groups = streamingBuilder.groups();
        boolean anyInterp = hasFastSpinBogeys;
        if (!anyInterp) {
            for (int i = 0, n = groups.size(); i < n; i++) {
                if (groups.get(i).previousMotionPose().isPresent()) {
                    anyInterp = true;
                    break;
                }
            }
        }
        long sig = computeTickSubmissionSig(streamingBuilder);
        if (!anyInterp && !lastTickHadInterp && lastTickSub != null && sig == lastTickSig) {
            return lastTickSub;
        }
        RenderSubmission built = streamingBuilder.build();
        lastTickSub = built;
        lastTickSig = sig;
        lastTickHadInterp = anyInterp;
        return built;
    }

    private static long computeTickSubmissionSig(RenderSubmission.Builder b) {
        List<ActionGroupFrame> groups = b.groups();
        long h = 0x9E3779B97F4A7C15L ^ groups.size();
        for (int i = 0, n = groups.size(); i < n; i++) {
            ActionGroupFrame g = groups.get(i);
            h = h * 31L + g.groupId();
            h = h * 31L + g.parentGroupId();
            h = h * 31L + g.kind().ordinal();
            h = h * 31L + g.structureRevision();
            h = h * 31L + g.parts().size();
            h = h * 31L + g.currentPose().hashCode();
            h = h * 31L + g.groupParams().hashCode();
        }
        var texs = b.dynamicTextures();
        h = h * 31L + texs.size();
        for (int i = 0, n = texs.size(); i < n; i++) {
            var t = texs.get(i);
            h = h * 31L + t.textureId().hashCode();
            h = h * 31L + t.revision();
        }
        var surfs = b.vectorTextSurfaces();
        h = h * 31L + surfs.size();
        for (int i = 0, n = surfs.size(); i < n; i++) {
            h = h * 31L + surfs.get(i).hashCode();
        }
        var deforms = b.deformedMeshes();
        h = h * 31L + deforms.size();
        for (int i = 0, n = deforms.size(); i < n; i++) {
            var dm = deforms.get(i);
            h = h * 31L + dm.groupId();
            h = h * 31L + dm.poseRevision();
            h = h * 31L + dm.vertices().size();
        }
        var lights = b.lights();
        h = h * 31L + lights.size();
        for (int i = 0, n = lights.size(); i < n; i++) {
            h = h * 31L + lights.get(i).hashCode();
        }
        h = h * 31L + b.proceduralMeshes().size();
        h = h * 31L + b.openings().size();
        h = h * 31L + b.gizmoOverlays().size();
        h = h * 31L + b.removedGroupIds().size();
        return h;
    }

    /**
     * Per-train incremental 20Hz Tick Snapshot: emits ONLY trains that actually changed (assembled,
     * disassembled, edited, moved, or animated) under independent {@code sourceId = "consist:<trainId>"},
     * leaving all untouched parked trains 100% cached on CPU and render thread.
     * Returns {@code true} if any train's cached light inputs changed.
     */
    public boolean emitDirtyTrainSnapshots(long frameId, Vec camera,
                                           java.util.function.Consumer<RenderSubmission> sink) {
        boolean anyLightInputsChanged = false;
        if (!pendingRemovedTrains.isEmpty()) {
            var rit = pendingRemovedTrains.iterator();
            while (rit.hasNext()) {
                UUID removedId = rit.next();
                rit.remove();
                dirtyTrains.remove(removedId);
                TrainEmitState old = trainStates.remove(removedId);
                if (old != null) {
                    if (old.fastWheelBatchActive) {
                        willow.train.hexie.render.scene.SceneTxnQueue.clearSource(old.sourceId);
                        old.fastWheelBatchActive = false;
                    }
                    if (!old.cachedLights.isEmpty()) {
                        anyLightInputsChanged = true;
                    }
                }
                sink.accept(RenderSubmission.builder(SOURCE_CONSIST_PREFIX + removedId, frameId, 1.0f).build());
            }
        }

        if (!dirtyTrains.isEmpty()) {
            List<UUID> toEmit = new ArrayList<>(dirtyTrains);
            dirtyTrains.clear();
            dynamics.setTickInterpolationMode(true);
            try {
                for (int ti = 0, tn = toEmit.size(); ti < tn; ti++) {
                    UUID trainId = toEmit.get(ti);
                    TrainComposition train = compositions.get(trainId);
                    if (train == null) {
                        TrainEmitState old = trainStates.remove(trainId);
                        if (old != null) {
                            if (old.fastWheelBatchActive) {
                                willow.train.hexie.render.scene.SceneTxnQueue.clearSource(old.sourceId);
                                old.fastWheelBatchActive = false;
                            }
                            if (!old.cachedLights.isEmpty()) anyLightInputsChanged = true;
                            sink.accept(RenderSubmission.builder(old.sourceId, frameId, 1.0f).build());
                        }
                        continue;
                    }
                    TrainEmitState ts = trainStates.computeIfAbsent(trainId, TrainEmitState::new);
                    ts.fastSpinBogeys.clear();
                    if (ts.fastWheelBatchActive) {
                        willow.train.hexie.render.scene.SceneTxnQueue.clearSource(ts.sourceId);
                        ts.fastWheelBatchActive = false;
                    }
                    ts.builder.reset(frameId, 1.0f);
                    scratchLamps.clear();
                    scratchTextures.clear();
                    // Route fastSpinBogeys into this train's list
                    fastSpinBogeys.clear();
                    emitConsistTick(train, camera, ts.builder, scratchLamps, scratchTextures);
                    if (!fastSpinBogeys.isEmpty()) {
                        ts.fastSpinBogeys.addAll(fastSpinBogeys);
                        fastSpinBogeys.clear();
                    }
                    for (DynamicTextureSpec spec : scratchTextures.values()) {
                        ts.builder.addDynamicTexture(spec);
                    }
                    scratchTextures.clear();

                    List<CarriageLightingEmitter.CarriageLightInput> nextLights =
                            scratchLamps.isEmpty() ? List.of() : List.copyOf(scratchLamps);
                    scratchLamps.clear();
                    if (lightInputsSignificantlyChanged(ts.cachedLights, nextLights)) {
                        ts.cachedLights = nextLights;
                        anyLightInputsChanged = true;
                    }

                    List<ActionGroupFrame> groups = ts.builder.groups();
                    boolean anyInterp = !ts.fastSpinBogeys.isEmpty();
                    if (!anyInterp) {
                        for (int i = 0, n = groups.size(); i < n; i++) {
                            if (groups.get(i).previousMotionPose().isPresent()) {
                                anyInterp = true;
                                break;
                            }
                        }
                    }
                    long sig = computeTickSubmissionSig(ts.builder);
                    if (!anyInterp && !ts.lastHadInterp && ts.lastSub != null && sig == ts.lastSig) {
                        continue;
                    }
                    RenderSubmission built = ts.builder.build();
                    ts.lastSub = built;
                    ts.lastSig = sig;
                    ts.lastHadInterp = anyInterp;
                    sink.accept(built);
                }
            } finally {
                dynamics.setTickInterpolationMode(false);
            }
        }

        boolean anyFast = false;
        for (TrainEmitState ts : trainStates.values()) {
            if (!ts.fastSpinBogeys.isEmpty()) {
                anyFast = true;
                break;
            }
        }
        hasFastSpinBogeys = anyFast;
        return anyLightInputsChanged;
    }

    /**
     * Lightweight standalone light snapshot ({@code "consist_lights"}): updates ONLY dynamic train lights
     * from cached per-train {@link CarriageLightingEmitter.CarriageLightInput}s without rebuilding any train geometry.
     */
    public Optional<RenderSubmission> emitConsistLightsSnapshot(long frameId, Vec camera, boolean emitLights) {
        if (!emitLights) {
            if (lightsSubmitted) {
                lightsSubmitted = false;
                lastLightsSig = Long.MIN_VALUE;
                return Optional.of(RenderSubmission.builder(SOURCE_CONSIST_LIGHTS, frameId, 1.0f).build());
            }
            return Optional.empty();
        }
        scratchLamps.clear();
        for (TrainEmitState ts : trainStates.values()) {
            if (!ts.cachedLights.isEmpty()) {
                scratchLamps.addAll(ts.cachedLights);
            }
        }
        if (scratchLamps.isEmpty()) {
            if (lightsSubmitted) {
                lightsSubmitted = false;
                lastLightsSig = Long.MIN_VALUE;
                return Optional.of(RenderSubmission.builder(SOURCE_CONSIST_LIGHTS, frameId, 1.0f).build());
            }
            return Optional.empty();
        }
        List<LightSubmission> collected = lighting.collectLights(camera, scratchLamps, inspector);
        scratchLamps.clear();
        if (collected.isEmpty()) {
            if (lightsSubmitted) {
                lightsSubmitted = false;
                lastLightsSig = Long.MIN_VALUE;
                return Optional.of(RenderSubmission.builder(SOURCE_CONSIST_LIGHTS, frameId, 1.0f).build());
            }
            return Optional.empty();
        }
        long sig = 17L ^ collected.size();
        for (int i = 0, n = collected.size(); i < n; i++) {
            sig = sig * 31L + collected.get(i).hashCode();
        }
        if (lightsSubmitted && sig == lastLightsSig) {
            return Optional.empty();
        }
        lastLightsSig = sig;
        lightsSubmitted = true;
        RenderSubmission.Builder lb = RenderSubmission.builder(SOURCE_CONSIST_LIGHTS, frameId, 1.0f);
        for (int i = 0, n = collected.size(); i < n; i++) {
            lb.addLight(collected.get(i));
        }
        return Optional.of(lb.build());
    }

    /**
     * Ultra-lightweight render-frame fast path for wheels spinning faster than ~45 deg/tick:
     * updates ONLY the specific fast-spinning train's wheel bogey-local poses via per-train {@link PoseBatch}.
     */
    public void emitFastWheelOverrides(long frameId, float partialTick) {
        float pt = Float.isFinite(partialTick) ? Math.max(0.0f, Math.min(1.0f, partialTick)) : 0.0f;
        if (!trainStates.isEmpty()) {
            for (TrainEmitState ts : trainStates.values()) {
                int n = ts.fastSpinBogeys.size();
                if (n == 0) {
                    if (ts.fastWheelBatchActive) {
                        willow.train.hexie.render.scene.SceneTxnQueue.clearSource(ts.sourceId);
                        ts.fastWheelBatchActive = false;
                    }
                    continue;
                }
                ts.wheelBatch.reset(frameId, gameTick);
                populateWheelBatch(ts.fastSpinBogeys, pt, ts.wheelBatch);
                if (ts.wheelBatch.count() > 0) {
                    willow.train.hexie.render.scene.SceneTxnQueue.submitPoseBatch(ts.wheelBatch);
                    ts.fastWheelBatchActive = true;
                }
            }
            return;
        }
        int n = fastSpinBogeys.size();
        if (n == 0) {
            if (fastWheelBatchActive) {
                willow.train.hexie.render.scene.SceneTxnQueue.clearSource(RenderSubmission.SOURCE_CONSIST);
                fastWheelBatchActive = false;
            }
            return;
        }
        consistPoseBatch.reset(frameId, gameTick);
        populateWheelBatch(fastSpinBogeys, pt, consistPoseBatch);
        if (consistPoseBatch.count() > 0) {
            willow.train.hexie.render.scene.SceneTxnQueue.submitPoseBatch(consistPoseBatch);
            fastWheelBatchActive = true;
        }
    }

    private static void populateWheelBatch(List<FastSpinBogey> list, float pt,
                                           willow.train.hexie.render.scene.PoseBatch batch) {
        for (int i = 0, n = list.size(); i < n; i++) {
            FastSpinBogey fsb = list.get(i);
            CachedBogeyEval eval = fsb.eval();
            double rawAngle = fsb.prevAngle() + (fsb.currAngle() - fsb.prevAngle()) * pt;
            double angle = fsb.farLod() ? Math.rint(rawAngle / 3.0) * 3.0 : rawAngle;
            int updated = BogeyRenderEmitter.updateWheelPartsInPlace(
                    fsb.modelId(), eval.parts, angle, fsb.reversed(), !fsb.farLod(), false);
            if (updated > 0 && eval.mergedFrame) {
                int mc = eval.wheelCount;
                int startMi = Math.max(0, mc - updated);
                for (int mi = startMi; mi < mc; mi++) {
                    ModelPartRef pr = eval.parts.get(1 + mi);
                    batch.addPose(eval.partGroupIds[mi], eval.frameGroupId, pr.localPose());
                }
            } else if (updated < 0 && eval.mergedFrame) {
                List<ModelPartRef> parts = BogeyRenderEmitter.emitParts(
                        fsb.modelId(), angle, fsb.reversed(),
                        eval.bodyInBogey != null ? eval.bodyInBogey : Mat4.IDENTITY,
                        !fsb.farLod(), fsb.signedSpeedBpt(), QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
                int mc = Math.min(eval.wheelCount, parts.size() - 1);
                for (int mi = 0; mi < mc; mi++) {
                    batch.addPose(eval.partGroupIds[mi], eval.frameGroupId, parts.get(1 + mi).localPose());
                }
            } else if (!eval.mergedFrame && updated > 0) {
                int pn = eval.parts.size();
                int startWheel = Math.max(0, pn - updated);
                RenderPose sup = eval.cachedFramesSupport != null ? eval.cachedFramesSupport : RenderPose.IDENTITY;
                for (int pi = startWheel; pi < pn; pi++) {
                    ModelPartRef pr = eval.parts.get(pi);
                    RenderPose pPose = pr.localPose().equals(RenderPose.IDENTITY) ? sup : sup.compose(pr.localPose());
                    batch.addPose(eval.partGroupIds[pi], fsb.bodyGid(), pPose);
                }
            }
        }
    }

    private void populateConsistBuilderTick(RenderSubmission.Builder out, Vec camera, boolean emitLights) {
        List<CarriageLightingEmitter.CarriageLightInput> lamps = null;
        if (emitLights) {
            scratchLamps.clear();
            lamps = scratchLamps;
        }
        scratchTextures.clear();
        for (TrainComposition train : compositions.values()) {
            emitConsistTick(train, camera, out, lamps, scratchTextures);
        }
        if (emitLights && lamps != null && !lamps.isEmpty()) {
            lighting.collectLights(camera, lamps, inspector).forEach(out::addLight);
        }
        for (DynamicTextureSpec spec : scratchTextures.values()) {
            out.addDynamicTexture(spec);
        }
        scratchTextures.clear();
        if (lamps != null) {
            lamps.clear();
        }
    }

    private void emitConsistTick(TrainComposition train, Vec camera,
                                 RenderSubmission.Builder out, List<CarriageLightingEmitter.CarriageLightInput> lamps,
                                 Map<String, DynamicTextureSpec> textures) {
        Map<UUID, RenderPose> baseAllPoses = scratchBasePoses;
        Map<UUID, RenderPose> interpolatedAllPoses = scratchInterpPoses;
        Map<UUID, RenderPose> prevBodyPoses = scratchPrevBodyPoses;
        Map<UUID, CarriagePoseInterpolation.Window<Motion>> windows = scratchWindows;
        Map<UUID, CarriagePoseInterpolation.Window<Motion>> prevWindows = scratchPrevWindows;
        Map<UUID, HuntingFrame> huntingByCar = scratchHunting;
        Map<UUID, HuntingFrame> prevHuntingByCar = scratchPrevHunting;
        Map<UUID, CarriageBody<?>> bodies = scratchBodies;
        baseAllPoses.clear();
        interpolatedAllPoses.clear();
        prevBodyPoses.clear();
        windows.clear();
        prevWindows.clear();
        huntingByCar.clear();
        prevHuntingByCar.clear();
        bodies.clear();

        for (UUID id : train.orderedCarriages()) {
            var car = cars.get(id);
            if (car == null || !train.trainId().equals(car.train) || !car.playback.initialized()) continue;
            var wPrev = car.playback.window(0.0f);
            var wCurr = car.playback.window(1.0f);
            prevWindows.put(id, wPrev);
            windows.put(id, wCurr);
            HuntingFrame hfPrev = sampleHunting(wPrev);
            HuntingFrame hfCurr = sampleHunting(wCurr);
            prevHuntingByCar.put(id, hfPrev);
            huntingByCar.put(id, hfCurr);
            RenderPose prevBase = pose(wPrev);
            RenderPose currBase = pose(wCurr);
            baseAllPoses.put(id, currBase);
            prevBodyPoses.put(id, CarriageDynamicVisualEmitter.applyHuntingToBodyPose(prevBase, hfPrev));
            interpolatedAllPoses.put(id, CarriageDynamicVisualEmitter.applyHuntingToBodyPose(currBase, hfCurr));
            cache.body(id).ifPresent(body -> bodies.put(id, body));
        }

        for (int i = 0; i < train.orderedCarriages().size(); i++) {
            UUID id = train.orderedCarriages().get(i);
            var body = bodies.get(id);
            if (body == null) continue;
            var car = cars.get(id);
            var wPrev = prevWindows.get(id);
            var wCurr = windows.get(id);
            var huntingPrev = prevHuntingByCar.getOrDefault(id, HuntingFrame.ZERO);
            var huntingCurr = huntingByCar.getOrDefault(id, HuntingFrame.ZERO);
            var prevBodyPose = prevBodyPoses.get(id);
            var currBodyPose = interpolatedAllPoses.get(id);
            long gid = car.bodyGroupId;

            // Merge ALL static carriage attachments (FreePaint, workbench static roots, static door frames,
            // SS7D side plates, coupler static bases, bogey bolsters, FreePlace) directly into ONE bodyGid group!
            CarriageRigidMerge rigidMerge = dynamics.resolveCarriageRigidParts(
                    id, gid, body.cells(), car.attachments, assets, out);
            List<ModelPartRef> carBodyParts = mergeBodyAndRigidParts(bodyParts(car, body.cells()), rigidMerge.parts());
            long bodyRev = rigidMerge.signature() == 0L
                    ? body.contentRevision()
                    : (body.contentRevision() * 31L ^ rigidMerge.signature());
            Optional<RenderPose> prevBodyOpt = (prevBodyPose != null && !prevBodyPose.equals(currBodyPose))
                    ? Optional.of(prevBodyPose) : Optional.empty();
            ActionGroupFrame bodyFrame = car.cachedBodyFrame;
            if (bodyFrame == null
                    || car.cachedBodyFrameRev != bodyRev
                    || car.cachedBodyFrameParts != carBodyParts
                    || !currBodyPose.equals(car.cachedBodyFramePose)
                    || !Objects.equals(prevBodyOpt.orElse(null), car.cachedBodyFramePrevPose)) {
                bodyFrame = new ActionGroupFrame(gid, ActionGroupFrame.ROOT_PARENT,
                        ActionGroupFrame.GroupKind.CARRIAGE_BODY, bodyRev, currBodyPose,
                        prevBodyOpt, carBodyParts, InstanceParams.DEFAULT);
                car.cachedBodyFrame = bodyFrame;
                car.cachedBodyFrameRev = bodyRev;
                car.cachedBodyFrameParts = carBodyParts;
                car.cachedBodyFramePose = currBodyPose;
                car.cachedBodyFramePrevPose = prevBodyOpt.orElse(null);
            }
            out.addGroup(bodyFrame);

            boolean farLod = false;
            if (camera != null) {
                Vec bp = currBodyPose.translation();
                double dx = bp.x() - camera.x();
                double dy = bp.y() - camera.y();
                double dz = bp.z() - camera.z();
                farLod = (dx * dx + dy * dy + dz * dz) > BOGEY_DETAIL_LOD_DIST_SQ;
            }

            Motion mb = wCurr.to().payload();
            double speedMps = mb.speedMps();
            double signedSpeedBpt = BogeyRenderEmitter.signedSpeedBpt(speedMps, train.reversed().get(i));
            var selected = mb.bogeys();
            int bogeyIndex = 0;
            for (var entry : selected.entrySet()) {
                UUID bogeyId = entry.getKey();
                BogeySample currSample = sampleBogey(wCurr, bogeyId, entry.getValue());
                BogeySample prevSample = sampleBogey(wPrev, bogeyId, currSample);
                RenderPose prevSupportRaw = prevSample.support();
                RenderPose currSupportRaw = currSample.support();
                RenderPose prevSupport = CarriageDynamicVisualEmitter.applyHuntingToBogeyPose(prevSupportRaw, huntingPrev, bogeyIndex);
                RenderPose currSupport = CarriageDynamicVisualEmitter.applyHuntingToBogeyPose(currSupportRaw, huntingCurr, bogeyIndex);
                bogeyIndex++;

                RenderPose currMount = currSample.bodyMount();
                double prevAngleRaw = prevSample.wheelDegrees();
                double currAngleRaw = currSample.wheelDegrees();
                double angle = farLod ? Math.rint(currAngleRaw / 3.0) * 3.0 : currAngleRaw;

                CachedBogeyEval eval = car.bogeyEvalCache.computeIfAbsent(bogeyId, ignored -> new CachedBogeyEval());
                boolean sameSupportAndMount = eval.lastSupport != null
                        && eval.lastSupport.equals(currSupportRaw)
                        && eval.lastMount != null
                        && eval.lastMount.equals(currMount);

                Mat4 bodyInBogey;
                if (farLod) {
                    bodyInBogey = Mat4.IDENTITY;
                } else if (sameSupportAndMount && eval.bodyInBogey != null) {
                    bodyInBogey = eval.bodyInBogey;
                } else if (currSupportRaw.isRigidUnitScale() && currMount.isRigidUnitScale()) {
                    Quat invQ = currSupportRaw.rotation().conjugate();
                    Quat relQ = invQ.mul(currMount.rotation()).normalize();
                    Vec relT = invQ.rotate(currMount.translation().subtract(currSupportRaw.translation()));
                    bodyInBogey = Mat4.fromTRS(relT, relQ, new Vec(1.0, 1.0, 1.0));
                } else {
                    bodyInBogey = currSupportRaw.toMat4().invertAffine().mul(currMount.toMat4());
                }

                boolean sameStructural = !eval.parts.isEmpty()
                        && Objects.equals(eval.modelId, currSample.modelId())
                        && eval.reversed == currSample.reversed()
                        && bodyInBogeyClose(eval.bodyInBogey, bodyInBogey);
                boolean isQj = "qj".equals(BogeyRenderEmitter.normalizeKey(currSample.modelId()))
                        || "qj_backward".equals(BogeyRenderEmitter.normalizeKey(currSample.modelId()));
                boolean angleChanged = Double.compare(eval.angle, angle) != 0;
                boolean speedChanged = isQj && Double.compare(eval.signedSpeedBpt, signedSpeedBpt) != 0;

                // Snapshot previous tick's bogey-local part poses BEFORE updating eval.parts in-place
                ActionGroupFrame[] prevFrames = eval.cachedFrames;
                int wheelOnlyUpdated = -1;
                if (sameStructural && !speedChanged && !angleChanged) {
                    eval.lastSupport = currSupportRaw;
                    eval.lastMount = currMount;
                } else if (sameStructural && !speedChanged && angleChanged) {
                    wheelOnlyUpdated = BogeyRenderEmitter.updateWheelPartsInPlace(
                            currSample.modelId(), eval.parts, angle, currSample.reversed(), !farLod, false);
                    if (wheelOnlyUpdated > 0) {
                        eval.angle = angle;
                        eval.lastSupport = currSupportRaw;
                        eval.lastMount = currMount;
                    }
                }
                if (!(sameStructural && !speedChanged && (!angleChanged || wheelOnlyUpdated > 0))) {
                    List<ModelPartRef> parts = BogeyRenderEmitter.emitParts(currSample.modelId(), angle, currSample.reversed(),
                            bodyInBogey, !farLod, signedSpeedBpt, QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
                    eval.modelId = currSample.modelId();
                    eval.angle = angle;
                    eval.reversed = currSample.reversed();
                    eval.bodyInBogey = bodyInBogey;
                    eval.signedSpeedBpt = signedSpeedBpt;
                    eval.lastSupport = currSupportRaw;
                    eval.lastMount = currMount;
                    eval.parts = parts;
                    eval.cachedFramesSupport = null;
                    int pn = parts.size();
                    int trailingWheels = BogeyRenderEmitter.trailingWheelPartCount(currSample.modelId());
                    boolean canMergeFrame = trailingWheels > 0 && pn > trailingWheels;
                    eval.mergedFrame = canMergeFrame;
                    int movingCount = canMergeFrame ? (pn - 1) : 0;
                    eval.wheelCount = movingCount;
                    if (canMergeFrame) {
                        ModelPartRef staticFrame = parts.get(0);
                        List<ModelPartRef> frameList = List.of(staticFrame);
                        if (eval.frameGroupId == 0L) {
                            eval.frameGroupId = ActionGroupId.forMovingPart(id, "bogey:" + bogeyId + ":frame");
                        }
                        eval.frameParts = frameList;
                        eval.frameRev = stableBogeyFrameRev(frameList);
                        if (eval.partGroupIds.length != movingCount) {
                            eval.partGroupIds = new long[movingCount];
                            eval.partRevs = new long[movingCount];
                            List<List<ModelPartRef>> idParts = new ArrayList<>(movingCount);
                            for (int mi = 0; mi < movingCount; mi++) {
                                ModelPartRef pr = parts.get(1 + mi);
                                eval.partGroupIds[mi] = ActionGroupId.forMovingPart(id, "bogey:" + bogeyId + ":m" + mi);
                                eval.partRevs[mi] = stableBogeyPartRev(pr);
                                idParts.add(List.of(new ModelPartRef(
                                        pr.geometryId(), pr.materialId(), RenderPose.IDENTITY, pr.params())));
                            }
                            eval.identityParts = idParts;
                        } else {
                            for (int mi = 0; mi < movingCount; mi++) {
                                ModelPartRef pr = parts.get(1 + mi);
                                long rev = stableBogeyPartRev(pr);
                                if (eval.partRevs[mi] != rev) {
                                    eval.partRevs[mi] = rev;
                                    eval.identityParts.set(mi, List.of(new ModelPartRef(
                                            pr.geometryId(), pr.materialId(), RenderPose.IDENTITY, pr.params())));
                                }
                            }
                        }
                    } else if (eval.partGroupIds.length != pn) {
                        eval.frameParts = List.of();
                        eval.frameRev = 0L;
                        eval.partGroupIds = new long[pn];
                        eval.partRevs = new long[pn];
                        List<List<ModelPartRef>> idParts = new ArrayList<>(pn);
                        for (int pi = 0; pi < pn; pi++) {
                            ModelPartRef pr = parts.get(pi);
                            eval.partGroupIds[pi] = ActionGroupId.forMovingPart(id, "bogey:" + bogeyId + ":p" + pi);
                            eval.partRevs[pi] = stableBogeyPartRev(pr);
                            idParts.add(List.of(new ModelPartRef(
                                    pr.geometryId(), pr.materialId(), RenderPose.IDENTITY, pr.params())));
                        }
                        eval.identityParts = idParts;
                    } else {
                        eval.frameParts = List.of();
                        eval.frameRev = 0L;
                        for (int pi = 0; pi < pn; pi++) {
                            ModelPartRef pr = parts.get(pi);
                            long rev = stableBogeyPartRev(pr);
                            if (eval.partRevs[pi] != rev) {
                                eval.partRevs[pi] = rev;
                                eval.identityParts.set(pi, List.of(new ModelPartRef(
                                        pr.geometryId(), pr.materialId(), RenderPose.IDENTITY, pr.params())));
                            }
                        }
                    }
                }

                // True 2-level parent-child bogey hierarchy:
                //   bogey:frame (parent = bodyGid) carries carriage-local support (prevSupport -> currSupport);
                //   suspension links & wheels (parent = bogey:frame) carry PURE bogey-local (prevLocal -> currLocal)!
                int pn = eval.parts.size();
                Optional<RenderPose> prevSupOpt = !prevSupport.equals(currSupport)
                        ? Optional.of(prevSupport) : Optional.empty();
                boolean fastSpin = Math.abs(currAngleRaw - prevAngleRaw) > 45.0
                        || (isQj && Math.abs(speedMps) > 0.08);
                if (fastSpin) {
                    fastSpinBogeys.add(new FastSpinBogey(
                            eval, currSample.modelId(), currSample.reversed(),
                            prevAngleRaw, currAngleRaw, farLod, signedSpeedBpt, gid));
                }

                if (eval.mergedFrame) {
                    int mc = eval.wheelCount;
                    int frameCount = 1 + mc;
                    boolean stationaryTick = eval.cachedFramesSupport != null
                            && eval.cachedFramesSupport.equals(currSupport)
                            && prevSupOpt.isEmpty()
                            && !angleChanged && !speedChanged
                            && eval.cachedFrames.length == frameCount
                            && !eval.cachedFramesHasInterp;
                    if (!stationaryTick) {
                        ActionGroupFrame[] frames = new ActionGroupFrame[frameCount];
                        boolean anyInterp = prevSupOpt.isPresent();
                        frames[0] = new ActionGroupFrame(
                                eval.frameGroupId, gid, ActionGroupFrame.GroupKind.BOGEY, eval.frameRev,
                                currSupport, prevSupOpt, eval.frameParts, InstanceParams.DEFAULT);
                        for (int mi = 0; mi < mc; mi++) {
                            ModelPartRef pr = eval.parts.get(1 + mi);
                            RenderPose localPose = pr.localPose();
                            Optional<RenderPose> prevLocalOpt = Optional.empty();
                            if (!fastSpin && prevFrames != null && (1 + mi) < prevFrames.length) {
                                ActionGroupFrame pf = prevFrames[1 + mi];
                                if (pf != null && pf.groupId() == eval.partGroupIds[mi]
                                        && pf.parentGroupId() == eval.frameGroupId
                                        && !pf.currentPose().equals(localPose)) {
                                    prevLocalOpt = Optional.of(pf.currentPose());
                                    anyInterp = true;
                                }
                            }
                            frames[1 + mi] = new ActionGroupFrame(
                                    eval.partGroupIds[mi], eval.frameGroupId, ActionGroupFrame.GroupKind.BOGEY, eval.partRevs[mi],
                                    localPose, prevLocalOpt, eval.identityParts.get(mi), InstanceParams.DEFAULT);
                        }
                        eval.cachedFrames = frames;
                        eval.cachedFramesSupport = currSupport;
                        eval.cachedFramesHasInterp = anyInterp;
                    }
                    for (int fi = 0; fi < frameCount; fi++) {
                        out.addGroup(eval.cachedFrames[fi]);
                    }
                } else {
                    boolean stationaryTick = eval.cachedFramesSupport != null
                            && eval.cachedFramesSupport.equals(currSupport)
                            && prevSupOpt.isEmpty()
                            && !angleChanged && !speedChanged
                            && eval.cachedFrames.length == pn
                            && !eval.cachedFramesHasInterp;
                    if (!stationaryTick) {
                        ActionGroupFrame[] frames = new ActionGroupFrame[pn];
                        boolean anyInterp = false;
                        for (int pi = 0; pi < pn; pi++) {
                            ModelPartRef pr = eval.parts.get(pi);
                            RenderPose partPose = pr.localPose().equals(RenderPose.IDENTITY)
                                    ? currSupport : currSupport.compose(pr.localPose());
                            Optional<RenderPose> prevPartOpt = Optional.empty();
                            if (!fastSpin && prevFrames != null && pi < prevFrames.length) {
                                ActionGroupFrame pf = prevFrames[pi];
                                if (pf != null && pf.groupId() == eval.partGroupIds[pi]
                                        && !pf.currentPose().equals(partPose)) {
                                    prevPartOpt = Optional.of(pf.currentPose());
                                    anyInterp = true;
                                }
                            }
                            frames[pi] = new ActionGroupFrame(
                                    eval.partGroupIds[pi], gid, ActionGroupFrame.GroupKind.BOGEY, eval.partRevs[pi],
                                    partPose, prevPartOpt, eval.identityParts.get(pi), InstanceParams.DEFAULT);
                        }
                        eval.cachedFrames = frames;
                        eval.cachedFramesSupport = currSupport;
                        eval.cachedFramesHasInterp = anyInterp;
                    }
                    for (int pi = 0; pi < pn; pi++) {
                        out.addGroup(eval.cachedFrames[pi]);
                    }
                }
            }

            var velocity = vec(wCurr.to().velocity());
            dynamics.emitCarriageDynamics(new CarriageEmitContext(train.trainId(), id, gid, currBodyPose, velocity,
                    body.cells(), car.attachments, speedMps, train, interpolatedAllPoses, baseAllPoses,
                    partner -> bodies.containsKey(partner) ? bodies.get(partner).cells() : Map.of(),
                    gameTick, 1.0f, camera, triangles, handles, assets, layouts,
                    willow.train.hexie.traincontrol.cab.CabDmiClientState::forTrain, huntingCurr), out, textures);
            if (lamps != null) {
                lamps.add(new CarriageLightingEmitter.CarriageLightInput(id, gid, body.contentRevision(),
                        currBodyPose, body.cells()));
            }
        }
    }

    private static List<ModelPartRef> mergeBodyAndRigidParts(List<ModelPartRef> bodyParts, List<ModelPartRef> rigidParts) {
        if (rigidParts == null || rigidParts.isEmpty()) return bodyParts;
        if (bodyParts == null || bodyParts.isEmpty()) return rigidParts;
        List<ModelPartRef> combined = new ArrayList<>(bodyParts.size() + rigidParts.size());
        combined.addAll(bodyParts);
        combined.addAll(rigidParts);
        return List.copyOf(combined);
    }

    private static boolean lightInputsSignificantlyChanged(
            List<CarriageLightingEmitter.CarriageLightInput> prev,
            List<CarriageLightingEmitter.CarriageLightInput> next) {
        if (prev.size() != next.size()) return true;
        for (int i = 0, n = next.size(); i < n; i++) {
            var a = prev.get(i);
            var b = next.get(i);
            if (!a.carriageId().equals(b.carriageId())
                    || a.bodyGroupId() != b.bodyGroupId()
                    || a.contentRevision() != b.contentRevision()
                    || a.cells() != b.cells()) {
                return true;
            }
            // Lights are already attached to bodyGroupId and transform with ownerPose every frame;
            // only re-run distance culling when a carriage has moved >= 16 blocks from its last light anchor.
            Vec pa = a.interpolatedBodyPose().translation();
            Vec pb = b.interpolatedBodyPose().translation();
            double dx = pa.x() - pb.x(), dy = pa.y() - pb.y(), dz = pa.z() - pb.z();
            if (dx * dx + dy * dy + dz * dz >= 256.0) {
                return true;
            }
        }
        return false;
    }

    private static boolean bodyInBogeyClose(Mat4 a, Mat4 b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                if (Math.abs(a.get(r, c) - b.get(r, c)) > 1e-3) return false;
            }
        }
        return true;
    }

    private static long stableBogeyPartRev(ModelPartRef part) {
        long h = 17L;
        h = h * 31L + part.geometryId().hashCode();
        h = h * 31L + part.materialId().hashCode();
        h = h * 31L + part.params().hashCode();
        return h == 0L ? 1L : (h & 0x7FFF_FFFF_FFFF_FFFFL);
    }

    private static long stableBogeyFrameRev(List<ModelPartRef> frameParts) {
        long h = 0x9E3779B97F4A7C15L ^ frameParts.size();
        for (int i = 0, n = frameParts.size(); i < n; i++) {
            ModelPartRef part = frameParts.get(i);
            h = h * 31L + part.geometryId().hashCode();
            h = h * 31L + part.materialId().hashCode();
            h = h * 31L + part.localPose().hashCode();
            h = h * 31L + part.params().hashCode();
        }
        return h == 0L ? 1L : (h & 0x7FFF_FFFF_FFFF_FFFFL);
    }

    public void removeCarriage(UUID id) {
        var car = cars.remove(id);
        if (car != null) {
            if (car.train != null) {
                dirtyTrains.add(car.train);
            }
            car.playback.detach();
            discardEmptyTimeline(car.train);
        }
        lighting.invalidateCarriage(id);
        dynamics.removeCarriage(id, null);
    }

    /**
     * Hides a train that left the player's AOI/render distance without deleting its global
     * {@link TrainComposition}: removes live playback/render state and emits an empty train
     * submission so no ghost model remains in place, while allowing seamless re-entry later.
     */
    public void hideConsist(UUID train) {
        if (train == null) return;
        for (UUID id : List.copyOf(cars.keySet())) {
            Car c = cars.get(id);
            if (c != null && train.equals(c.train)) removeCarriage(id);
        }
        dirtyTrains.remove(train);
        if (trainStates.containsKey(train)) {
            pendingRemovedTrains.add(train);
        }
    }

    public void removeConsist(UUID train) {
        compositions.remove(train);
        for (UUID id : List.copyOf(cars.keySet())) {
            if (train.equals(cars.get(id).train)) removeCarriage(id);
        }
        dirtyTrains.remove(train);
        pendingRemovedTrains.add(train);
    }

    public void clear() {
        for (TrainEmitState ts : trainStates.values()) {
            if (ts.fastWheelBatchActive) {
                willow.train.hexie.render.scene.SceneTxnQueue.clearSource(ts.sourceId);
            }
        }
        trainStates.clear();
        dirtyTrains.clear();
        pendingRemovedTrains.clear();
        cars.clear();
        compositions.clear();
        timelines.clear();
        dynamics.clear();
        lighting.clear();
        fastSpinBogeys.clear();
        hasFastSpinBogeys = false;
        fastWheelBatchActive = false;
        lastTickSub = null;
        lastTickSig = 0L;
        lastTickHadInterp = false;
        lightsSubmitted = false;
        lastLightsSig = Long.MIN_VALUE;
        willow.train.hexie.render.scene.SceneTxnQueue.clearSource(RenderSubmission.SOURCE_CONSIST);
    }
}
