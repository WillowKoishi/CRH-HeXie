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
import willow.train.hexie.animation.coupler.EndFaceDeformEmitter;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter.*;
import willow.train.hexie.animation.graph.ActionGroupId;
import willow.train.hexie.animation.graph.CarriageRenderEmitter;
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

    /** Shift the mechanical center to the exported model origin along the local Y axis. */
    private static RenderPose bogeyModelPose(ClientCarriagePose.BogeySample b) {
        RenderPose mech = BogeyRenderEmitter.mechanicalPose(vec(b.position()), vec(b.tangent()), vec(b.up()),
                BogeyTuning.RAIL_SURFACE_HEIGHT);
        Vec up = mech.rotation().rotate(new Vec(0.0, 1.0, 0.0));
        return RenderPose.rigid(mech.translation().add(up.scale(BogeyRenderEmitter.WORLD_BOGEY_MODEL_Y)), mech.rotation());
    }

    /** Only mechanisms with non-linear motion need a render-frame evaluation. */
    private record SubtickBogey(
            BogeyFrames eval, Car car, UUID id, int index, BogeySample current,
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
        ActionGroupFrame cachedBodyFrame;
        final Map<UUID, BogeyFrames> bogeyEvalCache = new HashMap<>();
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

    /** Skip the per-block part list when the platform compiles carriage bodies directly. */
    public void setSkipBodyPartList(boolean skip) {
        if (skipBodyPartList == skip) return;
        skipBodyPartList = skip;
        markAllTrainsDirty();
    }

    public static final String SOURCE_CONSIST_PREFIX = "consist:";
    public static final String SOURCE_CONSIST_LIGHTS = "consist_lights";

    /** The combined preview and individual trains use the same publication and wheel lifecycle. */
    private static final class TrainEmitState {
        final UUID trainId;
        final String sourceId;
        final RenderSubmission.Builder builder;
        final PoseBatch wheelBatch;
        final List<SubtickBogey> subtickBogeys = new ArrayList<>(8);
        List<CarriageLightingEmitter.CarriageLightInput> cachedLights = List.of();
        float sampledPartial = Float.NaN;
        boolean fastWheelBatchActive;
        RenderSubmission lastSub;
        boolean lastHadInterp;

        TrainEmitState(UUID trainId) {
            this.trainId = trainId;
            sourceId = trainId == null ? RenderSubmission.SOURCE_CONSIST : SOURCE_CONSIST_PREFIX + trainId;
            builder = RenderSubmission.builder(sourceId, 0L, 1.0f);
            wheelBatch = new PoseBatch(0L, sourceId, 0L, 32);
        }

        void begin(long frameId) {
            releaseWheels();
            builder.reset(frameId, 1.0f);
            subtickBogeys.clear();
        }

        void releaseWheels() {
            if (fastWheelBatchActive) SceneTxnQueue.clearSource(sourceId);
            fastWheelBatchActive = false;
        }

        void sampleWheels(long frameId, long gameTick, float pt) {
            if (subtickBogeys.isEmpty()) {
                releaseWheels();
                return;
            }
            if (fastWheelBatchActive && sampledPartial == pt && wheelBatch.sampleTick() == gameTick) {
                wheelBatch.advanceFrame(frameId);
            } else {
                wheelBatch.reset(frameId, gameTick);
                sampledPartial = populateWheelBatch(subtickBogeys, pt, wheelBatch) ? pt : Float.NaN;
            }
            if (wheelBatch.count() == 0) {
                releaseWheels();
                return;
            }
            SceneTxnQueue.submitPoseBatch(wheelBatch);
            fastWheelBatchActive = true;
        }

        boolean interpolating() {
            if (!subtickBogeys.isEmpty()) return true;
            var groups = builder.groups();
            for (int i = 0; i < groups.size(); i++) {
                if (groups.get(i).previousMotionPose().isPresent()) return true;
            }
            return false;
        }

        RenderSubmission finish() {
            boolean moving = interpolating();
            if (!moving && !lastHadInterp && lastSub != null && unchanged()) return lastSub;
            lastHadInterp = moving;
            return lastSub = builder.build();
        }

        private boolean unchanged() {
            // Most parked groups are the same immutable instances. Exact checks also cover
            // changed models and cutouts that retain their counts or have colliding hashes.
            if (!builder.groups().equals(lastSub.groups()) || !builder.lights().equals(lastSub.lights())
                    || !builder.vectorTextSurfaces().equals(lastSub.vectorTextSurfaces())
                    || !builder.openings().equals(lastSub.openings())
                    || !builder.gizmoOverlays().equals(lastSub.gizmoOverlays())
                    || !builder.viewport3DRequests().equals(lastSub.viewport3DRequests())
                    || !builder.removedGroupIds().equals(lastSub.removedGroupIds())
                    || !builder.deformedMeshes().equals(lastSub.deformedMeshes())
                    || !builder.proceduralMeshes().equals(lastSub.proceduralMeshes())) return false;
            var textures = builder.dynamicTextures();
            if (textures.size() != lastSub.dynamicTextures().size()) return false;
            for (int i = 0; i < textures.size(); i++) {
                var a = textures.get(i);
                var b = lastSub.dynamicTextures().get(i);
                if (a != b && (!a.textureId().equals(b.textureId()) || a.revision() != b.revision())) return false;
            }
            return true;
        }
    }

    // Shared only during the synchronous collection of a train or preview.
    private final List<CarriageLightingEmitter.CarriageLightInput> scratchLamps = new ArrayList<>(16);
    private final Map<String, DynamicTextureSpec> scratchTextures = new LinkedHashMap<>(16);
    private final Map<UUID, RenderPose> scratchInterpPoses = new LinkedHashMap<>(16);
    private final Map<UUID, CarriageBody<?>> scratchBodies = new HashMap<>(16);
    private final Function<UUID, Map<Cell, BlockStateData>> partnerCells = partner -> {
        var body = scratchBodies.get(partner);
        return body == null ? Map.of() : body.layout().cells();
    };
    private final Map<UUID, TrainEmitState> trainStates = new LinkedHashMap<>();
    private final java.util.Set<UUID> dirtyTrains = new java.util.LinkedHashSet<>();
    private final java.util.Set<UUID> pendingRemovedTrains = new java.util.LinkedHashSet<>();
    private final TrainEmitState combined = new TrainEmitState(null);
    private volatile boolean hasFastSpinBogeys;
    private List<LightSubmission> submittedLights = List.of();
    private boolean lightModelsChanged;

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
        lightModelsChanged = !submittedLights.isEmpty() || hasAnyCachedLights();
        combined.lastSub = null;
        for (TrainEmitState ts : trainStates.values()) ts.lastSub = null;
        markAllTrainsDirty();
    }

    public ConsistVisualOrchestrator(SyncClientCache<?> cache, BlockLightInspector inspector,
                                     RainProbe rain, HandleLookup handles, AssetAvailability assets,
                                     MountedDisplayLayoutLookup layouts, PartTriangleSource triangles) {
        this.cache = cache;
        this.inspector = inspector;
        this.rain = rain;
        this.handles = handles != null ? handles : HandleLookup.NEUTRAL;
        this.assets = assets != null ? assets : AssetAvailability.EMPTY;
        this.layouts = layouts;
        this.triangles = triangles;
    }

    public void setComposition(TrainComposition composition) {
        UUID train = composition.trainId();
        TrainComposition previous = compositions.put(train, composition);
        if (previous != null) {
            var members = new java.util.HashSet<>(composition.orderedCarriages());
            for (UUID id : previous.orderedCarriages()) {
                Car car = cars.get(id);
                if (car != null && train.equals(car.train) && !members.contains(id)) {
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
            // A split can announce the new train first. Retire the old owner's wheels
            // and lights in the same collection that publishes the new owner.
            if (car.train != null && trainStates.containsKey(car.train)) dirtyTrains.add(car.train);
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

    public void visitMovingParts(UUID car, Cell cell, BlockStateData state, CarriageDynamicVisualEmitter.PartVisitor sink) {
        dynamics.visitMovingParts(car, cell, state, true, sink);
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
            double speed = cached == null ? 0 : cached.speed();
            var parts = BogeyFrames.sampleParts(sample, BogeyFrames.relativeMount(support, sample.bodyMount()), speed);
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
            car.interpolatedBody = RenderPose.interpolateRigid(start, end, partialTick);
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
                from.support().equals(to.support()) ? to.support() : RenderPose.interpolateRigid(from.support(), to.support(), t),
                from.bodyMount().equals(to.bodyMount()) ? to.bodyMount() : RenderPose.interpolateRigid(from.bodyMount(), to.bodyMount(), t),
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
        private final DynamicCellIndex index;
        private final CarriageLightingEmitter.LocalLayout lamps;
        private final long lampGeneration;

        public boolean matches(CarriageBody.Layout current) {
            return layout == current;
        }

        public PreparedCarriage(UUID id, CarriageBody.Layout layout) {
            this(id, layout, CarriageDynamicVisualEmitter.buildIndex(id, layout.cells()), null, -1);
        }

        private PreparedCarriage(UUID id, CarriageBody.Layout layout, DynamicCellIndex index,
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
            RenderPose bp = car.end.at(car.playback.window(1f)).body(false);
            dynamics.tickCarriageAnimations(car.train, id, bp, body, worldGameTime, rain, handles);
            if (car.train == null) continue;
            if (dynamics.hasActiveAnimationTick(id) || dynamics.cabDisplayChanged(car.train, id, worldGameTime, handles)) {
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

    /**
     * 20Hz Tick Snapshot: emits the full consist parent-child tree ONCE per game tick with
     * {@code (prevPose, currPose)} on every moving parent &amp; child subgroup so the renderer's
     * {@code GroupPose.localAt(partialTick)} performs all 120-240 FPS display interpolation with
     * separate sub-tick samples for non-linear bogey motion.
     */
    public RenderSubmission emitTickSnapshot(long frameId, Vec camera, boolean emitLights) {
        combined.begin(frameId);
        dynamics.setTickInterpolationMode(true);
        try {
            scratchLamps.clear();
            scratchTextures.clear();
            for (TrainComposition train : compositions.values()) {
                emitConsistTick(train, camera, combined, emitLights ? scratchLamps : null);
            }
            if (emitLights && !scratchLamps.isEmpty()) {
                lighting.collectLights(camera, scratchLamps, inspector).forEach(combined.builder::addLight);
            }
            scratchTextures.values().forEach(combined.builder::addDynamicTexture);
            hasFastSpinBogeys = !combined.subtickBogeys.isEmpty();
            return combined.finish();
        } finally {
            scratchLamps.clear();
            scratchTextures.clear();
            dynamics.setTickInterpolationMode(false);
        }
    }

    /**
     * Per-train incremental 20Hz Tick Snapshot: emits ONLY trains that actually changed (assembled,
     * disassembled, edited, moved, or animated) under independent {@code sourceId = "consist:<trainId>"},
     * leaving all untouched parked trains 100% cached on CPU and render thread.
     * Returns {@code true} if any train's cached light inputs changed.
     */
    public boolean emitDirtyTrainSnapshots(long frameId, Vec camera,
                                           java.util.function.Consumer<RenderSubmission> sink) {
        boolean lightsChanged = lightModelsChanged;
        lightModelsChanged = false;
        var retired = pendingRemovedTrains.iterator();
        while (retired.hasNext()) {
            UUID id = retired.next();
            retired.remove();
            dirtyTrains.remove(id);
            lightsChanged |= retire(id, frameId, sink, true);
        }

        if (!dirtyTrains.isEmpty()) {
            List<UUID> toEmit = new ArrayList<>(dirtyTrains);
            dirtyTrains.clear();
            dynamics.setTickInterpolationMode(true);
            try {
                for (UUID id : toEmit) {
                    var train = compositions.get(id);
                    if (train == null) {
                        lightsChanged |= retire(id, frameId, sink, false);
                        continue;
                    }
                    var state = trainStates.computeIfAbsent(id, TrainEmitState::new);
                    state.begin(frameId);
                    emitConsistTick(train, camera, state, scratchLamps);
                    for (var texture : scratchTextures.values()) state.builder.addDynamicTexture(texture);
                    scratchTextures.clear();
                    if (lightInputsSignificantlyChanged(state.cachedLights, scratchLamps)) {
                        state.cachedLights = List.copyOf(scratchLamps);
                        lightsChanged = true;
                    }
                    scratchLamps.clear();
                    var previous = state.lastSub;
                    var next = state.finish();
                    if (next != previous) sink.accept(next);
                }
            } finally {
                scratchLamps.clear();
                scratchTextures.clear();
                dynamics.setTickInterpolationMode(false);
            }
        }

        hasFastSpinBogeys = hasWheelOverrides();
        return lightsChanged;
    }

    private boolean hasWheelOverrides() {
        for (var state : trainStates.values()) {
            if (!state.subtickBogeys.isEmpty()) return true;
        }
        return false;
    }

    private boolean retire(UUID train, long frameId, java.util.function.Consumer<RenderSubmission> sink, boolean force) {
        var old = trainStates.remove(train);
        if (old != null) old.releaseWheels();
        if (old != null || force) {
            sink.accept(RenderSubmission.builder(SOURCE_CONSIST_PREFIX + train, frameId, 1.0f).build());
        }
        return old != null && !old.cachedLights.isEmpty();
    }

    /**
     * Lightweight standalone light snapshot ({@code "consist_lights"}): updates ONLY dynamic train lights
     * from cached per-train {@link CarriageLightingEmitter.CarriageLightInput}s without rebuilding any train geometry.
     */
    public Optional<RenderSubmission> emitConsistLightsSnapshot(long frameId, Vec camera, boolean emitLights) {
        List<LightSubmission> next = List.of();
        if (emitLights) {
            try {
                for (var state : trainStates.values()) {
                    if (!state.cachedLights.isEmpty()) scratchLamps.addAll(state.cachedLights);
                }
                if (!scratchLamps.isEmpty()) next = lighting.collectLights(camera, scratchLamps, inspector);
            } finally {
                scratchLamps.clear();
            }
        }
        if (next.equals(submittedLights)) return Optional.empty();
        var builder = RenderSubmission.builder(SOURCE_CONSIST_LIGHTS, frameId, 1.0f);
        builder.lights().addAll(next);
        var result = builder.build();
        submittedLights = result.lights();
        return Optional.of(result);
    }

    /**
     * Reuses the tick geometry and only overrides non-linear bogey motion.
     */
    public void emitFastWheelOverrides(long frameId, float partialTick) {
        float pt = Float.isFinite(partialTick) ? Math.max(0.0f, Math.min(1.0f, partialTick)) : 0.0f;
        if (trainStates.isEmpty()) {
            combined.sampleWheels(frameId, gameTick, pt);
        } else {
            for (var state : trainStates.values()) state.sampleWheels(frameId, gameTick, pt);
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
            BogeyFrames eval = bogey.eval();
            if (lastCar != bogey.car()) {
                lastCar = bogey.car();
                window = lastCar.playback.window(pt);
                hunting = null;
            }
            BogeySample sample = sampleBogey(window, bogey.id(), bogey.current());
            if (bogey.wheelsOnly() && eval.writeWheels(sample.wheelDegrees(), null, batch)) continue;
            // QJ's rods and custom animators have no separate trailing wheel list.
            // Continuous waves also affect suspension links, even at equal tick endpoints.
            if (hunting == null) hunting = lastCar.subtick.at(window).hunting();
            RenderPose support = CarriageDynamicVisualEmitter.applyHuntingToBogeyPose(
                    sample.support(), hunting, bogey.index());
            double speed = BogeyRenderEmitter.signedSpeedBpt(speedAt(window), bogey.carReversed());
            reusable &= eval.writeMotion(batch, sample, support, speed);
        }
        return reusable;
    }

    private void emitConsistTick(TrainComposition train, Vec camera, TrainEmitState output,
                                 List<CarriageLightingEmitter.CarriageLightInput> lamps) {
        var assets = trainAssets.computeIfAbsent(train.trainId(), ignored -> new TrainAssets()).view;
        try {
            // Coupler and gangway animation needs the adjacent body's pose even if its blocks are still loading.
            for (UUID id : train.orderedCarriages()) {
                var car = cars.get(id);
                if (car == null || !train.trainId().equals(car.train) || !car.playback.initialized()) continue;
                car.start.at(car.playback.window(0.0f));
                car.end.at(car.playback.window(1.0f));
                scratchInterpPoses.put(id, car.end.body(true));
                var body = cache.body(id).orElse(null);
                if (body != null) scratchBodies.put(id, body);
            }
            for (int i = 0; i < train.size(); i++) {
                UUID id = train.orderedCarriages().get(i);
                var body = scratchBodies.get(id);
                if (body == null) continue;
                var car = cars.get(id);
                var layout = body.layout();
                long gid = car.bodyGroupId;
                var current = car.end.body(true);
                var window = car.end.window;
                double speed = speedAt(window);

                output.builder.addGroup(bodyFrame(car, id, layout, assets, output.builder));
                emitBogeys(output, car, id, train.reversed().get(i), speed);
                dynamics.emitCarriageDynamics(new CarriageEmitContext(train.trainId(), id, gid, current,
                        vec(window.to().velocity()), body.cells(), car.attachments, speed, train, scratchInterpPoses,
                        partnerCells, gameTick, 1.0f, camera, triangles, handles, assets, layouts,
                        willow.train.hexie.traincontrol.cab.CabDmiClientState::forTrain, car.end.hunting()),
                        output.builder, scratchTextures, layout.cells());
                if (lamps != null) {
                    lamps.add(new CarriageLightingEmitter.CarriageLightInput(id, gid, layout.revision(),
                            current, layout.cells()));
                }
            }
        } finally {
            scratchInterpPoses.clear();
            scratchBodies.clear();
        }
    }

    private ActionGroupFrame bodyFrame(Car car, UUID id, CarriageBody.Layout layout, AssetAvailability assets,
                                       RenderSubmission.Builder out) {
        var rigid = dynamics.resolveCarriageRigidParts(id, car.bodyGroupId, layout.cells(), car.attachments, assets, out);
        var parts = mergeBodyAndRigidParts(car, bodyParts(car, layout.cells()), rigid.parts());
        long rev = rigid.signature() == 0L ? layout.revision() : layout.revision() * 31L ^ rigid.signature();
        RenderPose current = car.end.body(true);
        RenderPose start = car.start.body(true);
        RenderPose previous = start.equals(current) ? null : start;
        var frame = car.cachedBodyFrame;
        if (frame == null || frame.structureRevision() != rev || frame.parts() != parts
                || !current.equals(frame.currentPose()) || !Objects.equals(previous, frame.previousMotionPose().orElse(null))) {
            car.cachedBodyFrame = new ActionGroupFrame(car.bodyGroupId, ActionGroupFrame.ROOT_PARENT,
                    ActionGroupFrame.GroupKind.CARRIAGE_BODY, rev, current, Optional.ofNullable(previous),
                    parts, InstanceParams.DEFAULT);
        }
        return car.cachedBodyFrame;
    }

    private static void emitBogeys(TrainEmitState output, Car car, UUID id, boolean reversed, double speed) {
        var start = car.start.window;
        var end = car.end.window;
        var selected = end.to().payload().bogeys();
        double signedSpeed = BogeyRenderEmitter.signedSpeedBpt(speed, reversed);
        boolean speedVaries = speedAt(start) != speed;
        int index = 0;
        for (var entry : selected.entrySet()) {
            UUID bogey = entry.getKey();
            var frames = car.bogeyEvalCache.get(bogey);
            if (frames == null) {
                frames = new BogeyFrames(id, bogey, car.bodyGroupId);
                car.bogeyEvalCache.put(bogey, frames);
            }
            var curr = sampleBogey(end, bogey, entry.getValue());
            var prev = sampleBogey(start, bogey, curr);
            var from = CarriageDynamicVisualEmitter.applyHuntingToBogeyPose(prev.support(), car.start.hunting(), index);
            var to = CarriageDynamicVisualEmitter.applyHuntingToBogeyPose(curr.support(), car.end.hunting(), index);
            boolean wave = (hasWave(start, index) || hasWave(end, index)) && !start.equals(end);
            var step = new BogeyFrames.Step(prev, from, curr, to, signedSpeed, speedVaries, wave);
            var mode = frames.submit(step, output.builder);
            if (mode != BogeyFrames.Sampling.TICK) {
                output.subtickBogeys.add(new SubtickBogey(frames, car, bogey, index, curr, reversed,
                        mode == BogeyFrames.Sampling.WHEELS));
            }
            index++;
        }
        if (car.bogeyEvalCache.size() != selected.size()) car.bogeyEvalCache.keySet().retainAll(selected.keySet());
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
        for (var state : trainStates.values()) state.releaseWheels();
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
        combined.begin(0);
        combined.lastSub = null;
        scratchLamps.clear();
        scratchTextures.clear();
        scratchBodies.clear();
        scratchInterpPoses.clear();
        hasFastSpinBogeys = false;
        submittedLights = List.of();
        lightModelsChanged = false;
        SceneTxnQueue.clearSource(RenderSubmission.SOURCE_CONSIST);
    }
}
