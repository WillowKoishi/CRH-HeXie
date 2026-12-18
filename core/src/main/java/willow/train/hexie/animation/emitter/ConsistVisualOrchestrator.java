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
import java.util.function.Function;
import willow.train.hexie.base.picking.SurfaceRay;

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
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.hunting.HuntingFrame;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.coupler.CouplerRegistry;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose;
import willow.train.hexie.consist.sync.CarriageBody;
import willow.train.hexie.consist.sync.CarriageInteractionProtocol.CarriageAttachmentsMsg.AttachmentEntry;
import willow.train.hexie.consist.sync.CarriagePoseInterpolation;
import willow.train.hexie.consist.sync.SyncClientCache;
import willow.train.hexie.consist.sync.TrainComposition;
import willow.train.hexie.render.*;
import willow.train.hexie.render.scene.PoseBatch;
import willow.train.hexie.render.scene.SceneTxnQueue;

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

    /** Shared by live trains and stationary deployment ghosts. */
    public static BogeySample visualBogeySample(
            ClientCarriagePose.BogeySample b, Vec bodyPos, Quat bodyRotation, double wheelAngle) {
        RenderPose support = relativeRigid(bodyPos, bodyRotation.conjugate(), bogeyModelPose(b));
        RenderPose mount = RenderPose.translated(b.bodyMount().x(),
                b.bodyMount().y() + BogeyRenderEmitter.WORLD_BOGEY_MODEL_Y, b.bodyMount().z());
        return new BogeySample(b.modelId(), b.reversed(), support, mount, wheelAngle);
    }

    private static RenderPose relativeRigid(Vec bodyPos, Quat bodyRotInv, RenderPose worldPose) {
        Vec relTrans = bodyRotInv.rotate(worldPose.translation().subtract(bodyPos));
        Quat relRot = bodyRotInv.mul(worldPose.rotation()).normalize();
        return RenderPose.rigid(relTrans, relRot);
    }

    /** Mechanical block-center pose of a running bogey ({@code trackPos + up * RAIL_SURFACE_HEIGHT}). */
    private static RenderPose bogeyMechanicalPose(ClientCarriagePose.BogeySample b) {
        Vec pos = new Vec(b.position().x(), b.position().y(), b.position().z());
        Vec tan = new Vec(b.tangent().x(), b.tangent().y(), b.tangent().z());
        Vec up = new Vec(b.up().x(), b.up().y(), b.up().z());
        double tLen = tan.length();
        Vec back = tLen > 1e-9 ? tan.scale(-1.0 / tLen) : new Vec(0, 0, 1);
        double uLen = up.length();
        Vec uNorm = uLen > 1e-9 ? up.scale(1.0 / uLen) : new Vec(0, 1, 0);
        Vec rRaw = uNorm.cross(back);
        double rLen = rRaw.length();
        Vec right = rLen > 1e-9 ? rRaw.scale(1.0 / rLen) : new Vec(1, 0, 0);
        Vec orthoUp = back.cross(right);
        Vec mechPos = pos.add(orthoUp.scale(BogeyTuning.RAIL_SURFACE_HEIGHT));
        return RenderPose.rigid(mechPos, Quat.fromBasis(right, orthoUp, back));
    }

    /** Model-origin pose of a running bogey ({@code bogeyMechanicalPose + up * WORLD_BOGEY_MODEL_Y}). */
    private static RenderPose bogeyModelPose(ClientCarriagePose.BogeySample b) {
        RenderPose mech = bogeyMechanicalPose(b);
        Vec up = mech.rotation().rotate(new Vec(0.0, 1.0, 0.0));
        return RenderPose.rigid(mech.translation().add(up.scale(BogeyRenderEmitter.WORLD_BOGEY_MODEL_Y)), mech.rotation());
    }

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
        long frameGroupId;
        long frameRev;
        List<ModelPartRef> frameParts = List.of();
        long[] partGroupIds = new long[0];
        long[] partRevs = new long[0];
        List<List<ModelPartRef>> identityParts = List.of();
        ActionGroupFrame[] cachedFrames = new ActionGroupFrame[0];
        boolean cachedFramesHasInterp;
    }

    /** Only mechanisms with non-linear motion need a render-frame evaluation. */
    private record SubtickBogey(
            CachedBogeyEval eval, Car car, UUID id, int index, BogeySample current,
            boolean carReversed, boolean wheelsOnly) {}

    /** Body, bogeys and Create's shadow query the same immutable samples during a frame.
     * A resync can replace samples at the same tick, so tick numbers alone are insufficient. */
    private static final class BodySample {
        CarriagePoseInterpolation.Window<Motion> window;
        private RenderPose base, presented;
        private HuntingFrame wave;

        BodySample at(CarriagePoseInterpolation.Window<Motion> next) {
            if (window == null || window.from() != next.from() || window.to() != next.to()
                    || window.fraction() != next.fraction()) {
                window = next;
                base = presented = null;
                wave = null;
            }
            return this;
        }

        HuntingFrame hunting() {
            if (wave == null) wave = sampleHunting(window);
            return wave;
        }

        RenderPose body(boolean withHunting) {
            if (base == null) base = pose(window);
            if (!withHunting) return base;
            if (presented == null) presented = CarriageDynamicVisualEmitter.applyHuntingToBodyPose(base, hunting());
            return presented;
        }
    }

    private static final class Car {
        final long bodyGroupId;
        final CarriagePoseInterpolation<Motion> playback = new CarriagePoseInterpolation<>();
        final BodySample start = new BodySample(), end = new BodySample(), subtick = new BodySample();
        RenderPose lerpStart, lerpEnd, interpolatedBody;
        float lerpFraction;
        UUID train;
        List<AttachmentEntry> attachments = List.of();
        Map<Cell, BlockStateData> compiledCells;
        Map<Cell, BlockStateData> indexedCouplerCells;
        List<CouplingEndpoint> couplers = List.of();
        List<ModelPartRef> bodyParts = List.of();
        List<ModelPartRef> mergedBodySource;
        List<ModelPartRef> mergedRigidSource;
        List<ModelPartRef> mergedParts;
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
    private long lampGeneration;
    private final BlockLightInspector inspector;
    private final RainProbe rain;
    private final HandleLookup handles;
    private final AssetAvailability assets;
    private final Map<UUID, TrainAssets> trainAssets = new HashMap<>();

    private final class TrainAssets {
        final java.util.Set<String> missing = new java.util.HashSet<>();
        long revision = assets.assetGeneration();
        final AssetAvailability view = assets.trackMissing(hash -> {
            if (hash != null) missing.add(hash);
        }, () -> revision);
    }

    public void assetsPublished(long revision, boolean full, java.util.Set<String> hashes) {
        if (full) markAllTrainsDirty();
        trainAssets.forEach((train, state) -> {
            if (full || state.missing.removeAll(hashes)) {
                if (full) state.missing.clear();
                state.revision = revision;
                markTrainDirty(train);
            }
        });
    }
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
        final PoseBatch wheelBatch;
        float sampledPartial = Float.NaN;
        final List<SubtickBogey> subtickBogeys = new ArrayList<>(8);
        boolean fastWheelBatchActive;
        RenderSubmission lastSub;
        long lastSig;
        boolean lastHadInterp;
        List<CarriageLightingEmitter.CarriageLightInput> cachedLights = List.of();

        TrainEmitState(UUID trainId) {
            this.trainId = trainId;
            this.sourceId = SOURCE_CONSIST_PREFIX + trainId;
            this.builder = RenderSubmission.builder(this.sourceId, 0L, 1.0f);
            this.wheelBatch = new PoseBatch(0L, this.sourceId, 0L, 32);
        }
    }

    // Reusable per-frame scratch collections (zero per-frame HashMap/ArrayList churn whether static or moving)
    private final List<CarriageLightingEmitter.CarriageLightInput> scratchLamps = new ArrayList<>(16);
    private final Map<String, DynamicTextureSpec> scratchTextures = new LinkedHashMap<>(16);
    private final Map<UUID, RenderPose> scratchInterpPoses = new LinkedHashMap<>(16);
    private final Map<UUID, RenderPose> scratchPrevBodyPoses = new LinkedHashMap<>(16);
    private final Map<UUID, CarriagePoseInterpolation.Window<Motion>> scratchWindows = new HashMap<>(16);
    private final Map<UUID, CarriagePoseInterpolation.Window<Motion>> scratchPrevWindows = new HashMap<>(16);
    private final Map<UUID, HuntingFrame> scratchHunting = new HashMap<>(16);
    private final Map<UUID, HuntingFrame> scratchPrevHunting = new HashMap<>(16);
    private final Map<UUID, CarriageBody<?>> scratchBodies = new HashMap<>(16);
    private final Function<UUID, Map<Cell, BlockStateData>> partnerCells = partner -> {
        var body = scratchBodies.get(partner);
        return body == null ? Map.of() : body.layout().cells();
    };
    private final Map<UUID, TrainEmitState> trainStates = new LinkedHashMap<>();
    private final java.util.Set<UUID> dirtyTrains = new java.util.LinkedHashSet<>();
    private final java.util.Set<UUID> pendingRemovedTrains = new java.util.LinkedHashSet<>();
    private final List<SubtickBogey> subtickBogeys = new ArrayList<>(16);
    private volatile boolean hasFastSpinBogeys;
    private boolean fastWheelBatchActive;
    private RenderSubmission lastTickSub;
    private long lastTickSig;
    private boolean lastTickHadInterp;
    private boolean lightsSubmitted;
    private boolean lightModelsChanged;
    private long lastLightsSig = Long.MIN_VALUE;

    private final RenderSubmission.Builder streamingBuilder =
            RenderSubmission.builder(RenderSubmission.SOURCE_CONSIST, 0L, 0.0f);
    private final PoseBatch consistPoseBatch =
            new PoseBatch(0L, RenderSubmission.SOURCE_CONSIST, 0L, 64);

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

    /**
     * Invalidates cached static carriage signage surfaces on client resource/font reload so
     * assembled consists re-measure and re-emit signage layouts without tearing down motion state.
     */
    public void onResourceReload() {
        dynamics.invalidateStaticSignage();
        // Ceiling lamp heights depend on baked geometry. A stationary carriage can
        // retain the exact same IDs and layout across a resource-pack change.
        lighting.clear();
        lampGeneration++;
        lightModelsChanged = lightsSubmitted || hasAnyCachedLights();
        lastTickSub = null;
        lastTickSig = 0L;
        for (TrainEmitState ts : trainStates.values()) {
            ts.lastSub = null;
            ts.lastSig = 0L;
        }
        markAllTrainsDirty();
    }

    public ConsistVisualOrchestrator(SyncClientCache<?> cache, BlockLightInspector inspector,
                                     RainProbe rain, HandleLookup handles, AssetAvailability assets,
                                     MountedDisplayLayoutLookup layouts, PartTriangleSource triangles) {
        this.cache = cache;
        this.inspector = inspector;
        this.rain = rain;
        this.handles = handles;
        this.assets = assets != null ? assets : AssetAvailability.EMPTY;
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

    private Car ensureCar(UUID id) {
        Car car = cars.get(id);
        if (car == null) {
            car = new Car(id);
            cars.put(id, car);
        }
        return car;
    }

    private Car bind(UUID train, UUID id) {
        Car car = ensureCar(id);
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

    public float workbenchDoorProgress(UUID car, Cell cell, BlockStateData state, float partial) {
        return dynamics.workbenchDoorProgress(car, cell, state, partial);
    }

    public MovingPartRay pickMovingParts(UUID carriageId, Cell cell, BlockStateData state, SurfaceRay localRay, double reach, float partial) {
        if (triangles == null) return null;
        MovingPartRay ray = new MovingPartRay(localRay, reach, partial, triangles);
        dynamics.pickMovingParts(carriageId, cell, state, ray);
        return ray;
    }

    /** The anchor is a floor cell. Only the gear follows the interpolated rail support. */
    public MovingPartRay.Hit pickBogey(UUID carriageId, Cell mount, BogeyCellData data, boolean xAxis,
                                        BlockStateData top, SurfaceRay ray, double reach, float partial) {
        Car car = cars.get(carriageId);
        if (triangles == null || car == null || !car.playback.initialized()
                || !MovingPartRay.nearBogey(mount, ray, reach)) return null;
        var window = car.playback.window(partial);
        Vec expected = new Vec(mount.x(), mount.y(), mount.z()).add(BogeyRenderEmitter.modelOrigin(data, xAxis));
        int index = 0;
        for (var entry : window.to().payload().bogeys().entrySet()) {
            int slot = index++;
            // Match the displaced mount, including half-block offsets at cell boundaries.
            if (entry.getValue().bodyMount().translation().subtract(expected).lengthSquared() > 1e-6) continue;
            var sample = sampleBogey(window, entry.getKey(), entry.getValue());
            var support = CarriageDynamicVisualEmitter.applyHuntingToBogeyPose(
                    sample.support(), sampleHunting(window), slot);
            var cached = car.bogeyEvalCache.get(entry.getKey());
            double speed = cached == null ? 0 : cached.signedSpeedBpt;
            var parts = BogeyRenderEmitter.emitParts(sample.modelId(), sample.wheelDegrees(), sample.reversed(),
                    relativeMount(support, sample.bodyMount()), true, speed,
                    QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
            var pick = new MovingPartRay(ray, reach, partial, triangles);
            pick.testBogey(mount, data, xAxis, top, support, parts);
            return pick.nearest();
        }
        return null;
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
        return Optional.of(car.subtick.at(car.playback.window(pt)).hunting());
    }

    // GroupPose.localAt interpolates two final poses. Evaluate the very same
    // endpoints (including suspension) for cameras, picking and support frames.
    private static RenderPose framePose(Car car, float partialTick, boolean hunting) {
        if (partialTick <= 0) return car.start.at(car.playback.window(0)).body(hunting);
        if (partialTick >= 1) return car.end.at(car.playback.window(1)).body(hunting);
        RenderPose start = car.start.at(car.playback.window(0)).body(hunting);
        RenderPose end = car.end.at(car.playback.window(1)).body(hunting);
        // An animation can replace either endpoint within a tick, even at an identical fraction.
        if (start != car.lerpStart || end != car.lerpEnd || partialTick != car.lerpFraction) {
            car.interpolatedBody = rigidLerp(start, end, partialTick);
            car.lerpStart = start;
            car.lerpEnd = end;
            car.lerpFraction = partialTick;
        }
        return car.interpolatedBody;
    }

    // The two tick endpoints can straddle a packet boundary. Resolve each
    // support, mount and wheel angle using that endpoint's own pair of samples.
    static BogeySample sampleBogey(CarriagePoseInterpolation.Window<Motion> w, UUID id, BogeySample fallback) {
        BogeySample to = w.to().payload().bogeys().getOrDefault(id, fallback);
        if (w.from() == w.to() || w.fraction() >= 1) return to;
        BogeySample from = w.from().payload().bogeys().getOrDefault(id, to);
        if (from == to || w.fraction() <= 0) return from;
        double t = w.fraction();
        return new BogeySample(to.modelId(), to.reversed(),
                from.support().equals(to.support()) ? to.support() : rigidLerp(from.support(), to.support(), t),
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

    /** Pure scan of a published layout. No client model access or animation state mutation. */
    public static final class PreparedCarriage {
        private final UUID id;
        private final CarriageBody.Layout layout;
        private final CarriageDynamicVisualEmitter.DynamicCellIndex index;
        private final CarriageLightingEmitter.LocalLayout lamps;
        private final long lampGeneration;

        public boolean matches(CarriageBody.Layout current) {
            return layout == current;
        }

        public PreparedCarriage(UUID id, CarriageBody.Layout layout) {
            this(id, layout, CarriageDynamicVisualEmitter.buildIndex(id, layout.cells()), null, -1);
        }

        private PreparedCarriage(UUID id, CarriageBody.Layout layout, CarriageDynamicVisualEmitter.DynamicCellIndex index,
                                 CarriageLightingEmitter.LocalLayout lamps, long lampGeneration) {
            this.lamps = lamps;
            this.lampGeneration = lampGeneration;
            this.id = id;
            this.layout = layout;
            this.index = index;
        }
    }

    /** Preserve the index and local light layout, never playback state, meshes or world positions. */
    public PreparedCarriage preparedCarriage(UUID id, CarriageBody.Layout layout) {
        var index = dynamics.existingIndex(id);
        return index != null && index.sourceCells() == layout.cells()
                ? new PreparedCarriage(id, layout, index, lighting.localCopy(id), lampGeneration) : null;
    }

    /** Read model-dependent lamp offsets on the client thread, without installing a live carriage. */
    public PreparedCarriage prepareLamps(PreparedCarriage ready) {
        if (inspector == null) return ready;
        var lamps = lighting.preview(ready.id, ready.layout.revision(), ready.layout.cells(), inspector);
        return new PreparedCarriage(ready.id, ready.layout, ready.index, lamps, lampGeneration);
    }

    /** Commit on the client thread only if both layout and coupler definitions are still current. */
    public boolean acceptPreparedCarriage(PreparedCarriage ready) {
        CarriageBody<?> body = cache.body(ready.id).orElse(null);
        if (body == null || !ready.matches(body.layout()) || !dynamics.acceptPreparedIndex(ready.id, ready.index)) {
            return false;
        }
        if (ready.lampGeneration == lampGeneration) lighting.resume(ready.id, ready.lamps);
        return true;
    }

    public List<CouplingEndpoint> huntingCouplers(UUID id, CouplerRegistry registry) {
        Car car = cars.get(id);
        if (car == null) return List.of();
        var body = cache.body(id).orElse(null);
        if (body == null) return List.of();
        if (car.indexedCouplerCells != body.layout().cells()) {
            car.couplers = dynamics.huntingCouplers(id, body.layout().cells(), registry);
            car.indexedCouplerCells = body.layout().cells();
        }
        return car.couplers;
    }

    public void setAttachments(UUID carriage, List<AttachmentEntry> attachments) {
        Car car = ensureCar(carriage);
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
        for (var timeline : timelines.values()) timeline.tick(clientTick);
        boolean displayTickDue = (worldGameTime & 3L) == 0L;
        for (var entry : cars.entrySet()) {
            Car car = entry.getValue();
            if (!car.playback.initialized() || car.lastTick == clientTick) continue;
            car.lastTick = clientTick;
            UUID id = entry.getKey();
            var body = cache.body(id).orElse(null);
            if (body == null) continue;
            RenderPose bp = pose(car.playback.window(1f));
            dynamics.tickCarriageAnimations(car.train, id, bp, body, worldGameTime, rain, handles);
            if (car.train == null) continue;
            if (dynamics.hasActiveAnimationTick(id)) {
                dirtyTrains.add(car.train);
            } else if (displayTickDue && dynamics.hasLiveDisplayCandidate(id, body.layout().cells())
                    && (camera == null || bp.translation().subtract(camera).lengthSquared() <= CarriageDynamicVisualEmitter.PIS_SCROLL_CULL_SQ)) {
                dirtyTrains.add(car.train);
            }
        }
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

    /** Prepare immutable block references on a detached preview before handing it to the render thread. */
    public void prepareBodyParts() {
        if (skipBodyPartList) return;
        for (var entry : cars.entrySet()) {
            var body = cache.body(entry.getKey()).orElse(null);
            if (body != null) bodyParts(entry.getValue(), body.layout().cells());
        }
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
     * separate sub-tick samples for non-linear bogey motion.
     */
    public RenderSubmission emitTickSnapshot(long frameId, Vec camera, boolean emitLights) {
        subtickBogeys.clear();
        if (fastWheelBatchActive) {
            SceneTxnQueue.clearSource(RenderSubmission.SOURCE_CONSIST);
            fastWheelBatchActive = false;
        }
        streamingBuilder.reset(frameId, 1.0f);
        dynamics.setTickInterpolationMode(true);
        try {
            populateConsistBuilderTick(streamingBuilder, camera, emitLights);
        } finally {
            dynamics.setTickInterpolationMode(false);
        }
        hasFastSpinBogeys = !subtickBogeys.isEmpty();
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
        long sig = anyInterp ? 0L : computeTickSubmissionSig(streamingBuilder);
        if (!anyInterp && !lastTickHadInterp && lastTickSub != null && sig == lastTickSig
                && streamingBuilder.vectorTextSurfaces().equals(lastTickSub.vectorTextSurfaces())) {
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
        // Compare drawing instructions exactly only when reusing a submission.
        h = h * 31L + b.vectorTextSurfaces().size();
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
        boolean anyLightInputsChanged = lightModelsChanged;
        lightModelsChanged = false;
        if (!pendingRemovedTrains.isEmpty()) {
            var rit = pendingRemovedTrains.iterator();
            while (rit.hasNext()) {
                UUID removedId = rit.next();
                rit.remove();
                dirtyTrains.remove(removedId);
                TrainEmitState old = trainStates.remove(removedId);
                if (old != null) {
                    if (old.fastWheelBatchActive) {
                        SceneTxnQueue.clearSource(old.sourceId);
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
                                SceneTxnQueue.clearSource(old.sourceId);
                                old.fastWheelBatchActive = false;
                            }
                            if (!old.cachedLights.isEmpty()) anyLightInputsChanged = true;
                            sink.accept(RenderSubmission.builder(old.sourceId, frameId, 1.0f).build());
                        }
                        continue;
                    }
                    TrainEmitState ts = trainStates.computeIfAbsent(trainId, TrainEmitState::new);
                    ts.subtickBogeys.clear();
                    if (ts.fastWheelBatchActive) {
                        SceneTxnQueue.clearSource(ts.sourceId);
                        ts.fastWheelBatchActive = false;
                    }
                    ts.builder.reset(frameId, 1.0f);
                    scratchLamps.clear();
                    scratchTextures.clear();
                    // Route subtickBogeys into this train's list
                    subtickBogeys.clear();
                    emitConsistTick(train, camera, ts.builder, scratchLamps, scratchTextures);
                    if (!subtickBogeys.isEmpty()) {
                        ts.subtickBogeys.addAll(subtickBogeys);
                        subtickBogeys.clear();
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
                    boolean anyInterp = !ts.subtickBogeys.isEmpty();
                    if (!anyInterp) {
                        for (int i = 0, n = groups.size(); i < n; i++) {
                            if (groups.get(i).previousMotionPose().isPresent()) {
                                anyInterp = true;
                                break;
                            }
                        }
                    }
                    // Both the current interpolated frame and its successor must
                    // be published regardless of the static submission signature.
                    long sig = anyInterp ? 0L : computeTickSubmissionSig(ts.builder);
                    if (!anyInterp && !ts.lastHadInterp && ts.lastSub != null && sig == ts.lastSig
                            && ts.builder.vectorTextSurfaces().equals(ts.lastSub.vectorTextSurfaces())) {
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
            if (!ts.subtickBogeys.isEmpty()) {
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
     * Reuses the tick geometry and only overrides non-linear bogey motion.
     */
    public void emitFastWheelOverrides(long frameId, float partialTick) {
        float pt = Float.isFinite(partialTick) ? Math.max(0.0f, Math.min(1.0f, partialTick)) : 0.0f;
        if (!trainStates.isEmpty()) {
            for (TrainEmitState ts : trainStates.values()) {
                int n = ts.subtickBogeys.size();
                if (n == 0) {
                    if (ts.fastWheelBatchActive) {
                        SceneTxnQueue.clearSource(ts.sourceId);
                        ts.fastWheelBatchActive = false;
                    }
                    continue;
                }
                // A new tick snapshot deactivates the batch, even if world time is paused.
                // Never round the fractional tick or skip a distinct animation sample.
                if (ts.fastWheelBatchActive && ts.sampledPartial == pt && ts.wheelBatch.sampleTick() == gameTick
                        && ts.wheelBatch.count() > 0) {
                    ts.wheelBatch.advanceFrame(frameId);
                } else {
                    ts.wheelBatch.reset(frameId, gameTick);
                    ts.sampledPartial = populateWheelBatch(ts.subtickBogeys, pt, ts.wheelBatch) ? pt : Float.NaN;
                }
                if (ts.wheelBatch.count() > 0) {
                    SceneTxnQueue.submitPoseBatch(ts.wheelBatch);
                    ts.fastWheelBatchActive = true;
                }
            }
            return;
        }
        int n = subtickBogeys.size();
        if (n == 0) {
            if (fastWheelBatchActive) {
                SceneTxnQueue.clearSource(RenderSubmission.SOURCE_CONSIST);
                fastWheelBatchActive = false;
            }
            return;
        }
        consistPoseBatch.reset(frameId, gameTick);
        populateWheelBatch(subtickBogeys, pt, consistPoseBatch);
        if (consistPoseBatch.count() > 0) {
            SceneTxnQueue.submitPoseBatch(consistPoseBatch);
            fastWheelBatchActive = true;
        }
    }

    private static boolean hasWave(CarriagePoseInterpolation.Window<Motion> w, int index) {
        if (w.from() == w.to()) return false;
        return oscillates(w.from().payload().hunting().bogey(index))
                || oscillates(w.to().payload().hunting().bogey(index));
    }

    private static boolean oscillates(HuntingFrame.Bogey b) {
        return (b.radiansPerSecond() != 0 && (b.lateralAmplitude() != 0 || b.yawAmplitude() != 0))
                || (b.baseRadiansPerSecond() != 0 && (b.baseLateralAmplitude() != 0 || b.baseYawAmplitude() != 0));
    }

    private static double speedAt(CarriagePoseInterpolation.Window<Motion> w) {
        double a = w.from().payload().speedMps();
        return a + (w.to().payload().speedMps() - a) * w.fraction();
    }

    private static boolean populateWheelBatch(List<SubtickBogey> list, float pt, PoseBatch batch) {
        boolean reusable = true;
        Car lastCar = null;
        CarriagePoseInterpolation.Window<Motion> window = null;
        HuntingFrame hunting = null;
        for (int i = 0, n = list.size(); i < n; i++) {
            SubtickBogey bogey = list.get(i);
            CachedBogeyEval eval = bogey.eval();
            if (lastCar != bogey.car()) {
                lastCar = bogey.car();
                window = lastCar.playback.window(pt);
                hunting = null;
            }
            BogeySample sample = sampleBogey(window, bogey.id(), bogey.current());
            if (bogey.wheelsOnly() && BogeyRenderEmitter.writeMovingPoses(eval.modelId, sample.wheelDegrees(),
                    eval.reversed, null, eval.frameGroupId, eval.partGroupIds, batch)) {
                continue;
            }
            // QJ's rods and custom animators have no separate trailing wheel list.
            // Continuous waves also affect suspension links, even at equal tick endpoints.
            if (hunting == null) hunting = lastCar.subtick.at(window).hunting();
            RenderPose support = CarriageDynamicVisualEmitter.applyHuntingToBogeyPose(
                    sample.support(), hunting, bogey.index());
            Mat4 mount = relativeMount(support, sample.bodyMount());
            if (eval.mergedFrame) {
                batch.addPose(eval.frameGroupId, lastCar.bodyGroupId, support);
                if (BogeyRenderEmitter.writeMovingPoses(eval.modelId, sample.wheelDegrees(),
                        eval.reversed, mount, eval.frameGroupId, eval.partGroupIds, batch)) {
                    continue;
                }
            }
            reusable = false;
            double speed = BogeyRenderEmitter.signedSpeedBpt(speedAt(window), bogey.carReversed());
            List<ModelPartRef> parts = BogeyRenderEmitter.emitParts(eval.modelId, sample.wheelDegrees(),
                    eval.reversed, mount, true, speed, QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
            int start = eval.mergedFrame ? 1 : 0;
            long parent = eval.mergedFrame ? eval.frameGroupId : lastCar.bodyGroupId;
            for (int pi = start, end = Math.min(parts.size(), eval.parts.size()); pi < end; pi++) {
                ModelPartRef part = parts.get(pi);
                // A custom animator can change its part layout only on the next structure submission.
                if (!eval.parts.get(pi).geometryId().equals(part.geometryId())) continue;
                RenderPose local = part.localPose();
                batch.addPose(eval.partGroupIds[pi - start], parent,
                        eval.mergedFrame ? local : support.compose(local));
            }
        }
        return reusable;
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
        TrainAssets state = trainAssets.get(train.trainId());
        if (state == null) {
            state = new TrainAssets();
            trainAssets.put(train.trainId(), state);
        }
        AssetAvailability assets = state.view;
        Map<UUID, RenderPose> interpolatedAllPoses = scratchInterpPoses;
        Map<UUID, RenderPose> prevBodyPoses = scratchPrevBodyPoses;
        Map<UUID, CarriagePoseInterpolation.Window<Motion>> windows = scratchWindows;
        Map<UUID, CarriagePoseInterpolation.Window<Motion>> prevWindows = scratchPrevWindows;
        Map<UUID, HuntingFrame> huntingByCar = scratchHunting;
        Map<UUID, HuntingFrame> prevHuntingByCar = scratchPrevHunting;
        Map<UUID, CarriageBody<?>> bodies = scratchBodies;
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
            prevHuntingByCar.put(id, car.start.at(wPrev).hunting());
            huntingByCar.put(id, car.end.at(wCurr).hunting());
            prevBodyPoses.put(id, car.start.body(true));
            interpolatedAllPoses.put(id, car.end.body(true));
            var body = cache.body(id).orElse(null);
            if (body != null) bodies.put(id, body);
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

            var layout = body.layout();
            // Merge ALL static carriage attachments (FreePaint, workbench static roots, static door frames,
            // SS7D side plates, coupler static bases, bogey bolsters, FreePlace) directly into ONE bodyGid group!
            CarriageRigidMerge rigidMerge = dynamics.resolveCarriageRigidParts(
                    id, gid, layout.cells(), car.attachments, assets, out);
            List<ModelPartRef> carBodyParts = mergeBodyAndRigidParts(car, bodyParts(car, layout.cells()), rigidMerge.parts());
            long bodyRev = rigidMerge.signature() == 0L
                    ? layout.revision()
                    : (layout.revision() * 31L ^ rigidMerge.signature());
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

            Motion mb = wCurr.to().payload();
            double speedMps = speedAt(wCurr);
            double signedSpeedBpt = BogeyRenderEmitter.signedSpeedBpt(speedMps, train.reversed().get(i));
            var selected = mb.bogeys();
            int bogeyIndex = 0;
            for (var entry : selected.entrySet()) {
                UUID bogeyId = entry.getKey();
                BogeySample currSample = sampleBogey(wCurr, bogeyId, entry.getValue());
                BogeySample prevSample = sampleBogey(wPrev, bogeyId, currSample);
                int index = bogeyIndex++;
                RenderPose prevSupport = CarriageDynamicVisualEmitter.applyHuntingToBogeyPose(prevSample.support(), huntingPrev, index);
                RenderPose currSupport = CarriageDynamicVisualEmitter.applyHuntingToBogeyPose(currSample.support(), huntingCurr, index);

                RenderPose currMount = currSample.bodyMount();
                double prevAngleRaw = prevSample.wheelDegrees();
                double angle = currSample.wheelDegrees();

                CachedBogeyEval eval = car.bogeyEvalCache.computeIfAbsent(bogeyId, ignored -> new CachedBogeyEval());
                // The suspension spans the presented frame and the body. Rail samples alone
                // are identical throughout a straight-track sway cycle.
                boolean sameMount = currSupport.equals(eval.lastSupport) && currMount.equals(eval.lastMount);
                Mat4 bodyInBogey = sameMount ? eval.bodyInBogey : relativeMount(currSupport, currMount);
                boolean sameModel = !eval.parts.isEmpty() && Objects.equals(eval.modelId, currSample.modelId())
                        && eval.reversed == currSample.reversed();
                boolean sameStructural = sameModel && bodyInBogey.equals(eval.bodyInBogey);
                int trailingWheels = BogeyRenderEmitter.trailingWheelPartCount(currSample.modelId());
                boolean articulated = trailingWheels == 0;
                boolean angleChanged = Double.compare(eval.angle, angle) != 0;
                boolean speedChanged = articulated && Double.compare(eval.signedSpeedBpt, signedSpeedBpt) != 0;
                boolean speedVaries = articulated && speedAt(wPrev) != speedMps;
                boolean canReusePrevious = sameModel && prevSupport.equals(eval.lastSupport)
                        && prevSample.bodyMount().equals(eval.lastMount) && prevAngleRaw == eval.angle;
                ActionGroupFrame[] prevFrames = eval.cachedFrames;

                eval.lastSupport = currSupport;
                eval.lastMount = currMount;
                boolean refresh = !sameStructural || speedChanged;
                if (!refresh && angleChanged) {
                    refresh = BogeyRenderEmitter.updateWheelPartsInPlace(
                            currSample.modelId(), eval.parts, angle, currSample.reversed(), true, false) <= 0;
                }
                eval.angle = angle;
                if (refresh) {
                    List<ModelPartRef> parts = BogeyRenderEmitter.emitParts(currSample.modelId(), angle, currSample.reversed(),
                            bodyInBogey, true, signedSpeedBpt, QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
                    eval.modelId = currSample.modelId();
                    eval.reversed = currSample.reversed();
                    eval.bodyInBogey = bodyInBogey;
                    eval.signedSpeedBpt = signedSpeedBpt;
                    eval.parts = parts;
                    updateBogeyLayout(eval, id, bogeyId, trailingWheels);
                }

                int pn = eval.parts.size();
                Optional<RenderPose> prevSupOpt = !prevSupport.equals(currSupport)
                        ? Optional.of(prevSupport) : Optional.empty();
                boolean wave = (hasWave(wPrev, index) || hasWave(wCurr, index)) && !wPrev.equals(wCurr);
                boolean fastSpin = Math.abs(angle - prevAngleRaw) > 45.0;
                boolean fullSample = wave || (articulated && (angle != prevAngleRaw || speedVaries
                        || prevSupOpt.isPresent() || !prevSample.bodyMount().equals(currMount)));
                if (fullSample || fastSpin) {
                    // Never mutate the tick's cached wheel poses when sampling a display frame.
                    subtickBogeys.add(new SubtickBogey(eval, car, bogeyId, index, currSample, train.reversed().get(i),
                            !fullSample && eval.mergedFrame));
                }

                // On first visibility or skipped ticks the previous submitted frame need not
                // be the start of this playback window. Reconstruct the actual endpoint.
                List<ModelPartRef> startParts = null;
                if (eval.mergedFrame && !canReusePrevious && !fullSample && (prevSupOpt.isPresent() || angle != prevAngleRaw
                        || !prevSample.bodyMount().equals(currMount))
                        && Objects.equals(prevSample.modelId(), currSample.modelId())
                        && prevSample.reversed() == currSample.reversed()) {
                    startParts = BogeyRenderEmitter.emitParts(currSample.modelId(), prevAngleRaw,
                            currSample.reversed(), relativeMount(prevSupport, prevSample.bodyMount()),
                            true, signedSpeedBpt, QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
                }

                boolean stationary = !refresh && !angleChanged && prevSupOpt.isEmpty()
                        && canReusePrevious && prevFrames.length == pn && !eval.cachedFramesHasInterp;
                if (!stationary) {
                    var frames = new ActionGroupFrame[pn];
                    int first = eval.mergedFrame ? 1 : 0;
                    long parent = eval.mergedFrame ? eval.frameGroupId : gid;
                    boolean anyInterp = false;
                    if (eval.mergedFrame) {
                        // Support is carriage-local. Links and wheels are relative to this frame.
                        frames[0] = new ActionGroupFrame(eval.frameGroupId, gid, ActionGroupFrame.GroupKind.BOGEY,
                                eval.frameRev, currSupport, prevSupOpt, eval.frameParts, InstanceParams.DEFAULT);
                        anyInterp = prevSupOpt.isPresent();
                    }
                    for (int pi = first; pi < pn; pi++) {
                        int slot = pi - first;
                        RenderPose local = eval.parts.get(pi).localPose();
                        RenderPose pose = eval.mergedFrame ? local : currSupport.compose(local);
                        RenderPose from = null;
                        // A wheel-only override leaves the suspension's own interpolation active.
                        if (!fullSample && (!fastSpin || pi < pn - trailingWheels)) {
                            if (canReusePrevious && pi < prevFrames.length && !speedChanged
                                    && prevFrames[pi].groupId() == eval.partGroupIds[slot]
                                    && prevFrames[pi].structureRevision() == eval.partRevs[slot]) {
                                from = prevFrames[pi].currentPose();
                            } else if (startParts != null && startParts.size() == pn) {
                                from = startParts.get(pi).localPose();
                            }
                        }
                        var previous = pose.equals(from) ? Optional.<RenderPose>empty() : Optional.ofNullable(from);
                        anyInterp |= previous.isPresent();
                        frames[pi] = new ActionGroupFrame(eval.partGroupIds[slot], parent, ActionGroupFrame.GroupKind.BOGEY,
                                eval.partRevs[slot], pose, previous, eval.identityParts.get(slot), InstanceParams.DEFAULT);
                    }
                    eval.cachedFrames = frames;
                    eval.cachedFramesHasInterp = anyInterp;
                }
                for (var frame : eval.cachedFrames) out.addGroup(frame);
            }

            var velocity = vec(wCurr.to().velocity());
            dynamics.emitCarriageDynamics(new CarriageEmitContext(train.trainId(), id, gid, currBodyPose, velocity,
                    body.cells(), car.attachments, speedMps, train, interpolatedAllPoses,
                    partnerCells,
                    gameTick, 1.0f, camera, triangles, handles, assets, layouts,
                    willow.train.hexie.traincontrol.cab.CabDmiClientState::forTrain, huntingCurr), out, textures, layout.cells());
            if (lamps != null) {
                lamps.add(new CarriageLightingEmitter.CarriageLightInput(id, gid, layout.revision(),
                        currBodyPose, layout.cells()));
            }
        }
    }

    private static List<ModelPartRef> mergeBodyAndRigidParts(
            Car car, List<ModelPartRef> bodyParts, List<ModelPartRef> rigidParts) {
        if (car.mergedBodySource == bodyParts && car.mergedRigidSource == rigidParts) return car.mergedParts;
        car.mergedBodySource = bodyParts;
        car.mergedRigidSource = rigidParts;
        if (rigidParts.isEmpty()) {
            car.mergedParts = bodyParts;
        } else if (bodyParts.isEmpty()) {
            car.mergedParts = rigidParts;
        } else {
            List<ModelPartRef> combined = new ArrayList<>(bodyParts.size() + rigidParts.size());
            combined.addAll(bodyParts);
            combined.addAll(rigidParts);
            car.mergedParts = List.copyOf(combined);
        }
        return car.mergedParts;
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

    /** Reuse the part definitions and group IDs while only their joint poses change. */
    private static void updateBogeyLayout(CachedBogeyEval eval, UUID car, UUID bogey, int trailingWheels) {
        boolean merged = trailingWheels > 0 && eval.parts.size() > trailingWheels;
        int first = merged ? 1 : 0;
        int count = eval.parts.size() - first;
        boolean resize = merged != eval.mergedFrame || eval.partGroupIds.length != count;
        eval.mergedFrame = merged;
        if (merged) {
            ModelPartRef frame = eval.parts.get(0);
            if (eval.frameParts.isEmpty() || !frame.equals(eval.frameParts.get(0))) {
                eval.frameGroupId = ActionGroupId.forMovingPart(car, "bogey:" + bogey + ":frame");
                eval.frameParts = List.of(frame);
                eval.frameRev = stableBogeyFrameRev(eval.frameParts);
            }
        } else {
            eval.frameParts = List.of();
        }
        if (resize) {
            eval.partGroupIds = new long[count];
            eval.partRevs = new long[count];
            eval.identityParts = new ArrayList<>(count);
        }
        for (int i = 0; i < count; i++) {
            ModelPartRef part = eval.parts.get(first + i);
            long rev = stableBogeyPartRev(part);
            if (resize) {
                eval.partGroupIds[i] = ActionGroupId.forMovingPart(car, "bogey:" + bogey + (merged ? ":m" : ":p") + i);
            } else if (eval.partRevs[i] == rev) {
                continue;
            }
            eval.partRevs[i] = rev;
            var identity = List.of(new ModelPartRef(part.geometryId(), part.materialId(), RenderPose.IDENTITY, part.params()));
            if (resize) eval.identityParts.add(identity);
            else eval.identityParts.set(i, identity);
        }
    }

    private static Mat4 relativeMount(RenderPose support, RenderPose mount) {
        if (support.isRigidUnitScale() && mount.isRigidUnitScale()) {
            Quat inv = support.rotation().conjugate();
            return Mat4.fromRigid(inv.rotate(mount.translation().subtract(support.translation())),
                    inv.mul(mount.rotation()));
        }
        return support.toMat4().invertAffine().mul(mount.toMat4());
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
        trainAssets.remove(train);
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
        trainAssets.remove(train);
        dirtyTrains.remove(train);
        pendingRemovedTrains.add(train);
    }

    public void clear() {
        for (TrainEmitState ts : trainStates.values()) {
            if (ts.fastWheelBatchActive) {
                SceneTxnQueue.clearSource(ts.sourceId);
            }
        }
        trainStates.clear();
        trainAssets.clear();
        dirtyTrains.clear();
        pendingRemovedTrains.clear();
        cars.clear();
        compositions.clear();
        timelines.clear();
        dynamics.clear();
        lighting.clear();
        lampGeneration++;
        subtickBogeys.clear();
        hasFastSpinBogeys = false;
        fastWheelBatchActive = false;
        lastTickSub = null;
        lastTickSig = 0L;
        lastTickHadInterp = false;
        lightsSubmitted = false;
        lightModelsChanged = false;
        lastLightsSig = Long.MIN_VALUE;
        SceneTxnQueue.clearSource(RenderSubmission.SOURCE_CONSIST);
    }
}
