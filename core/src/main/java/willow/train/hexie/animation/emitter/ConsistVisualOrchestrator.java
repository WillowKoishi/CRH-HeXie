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
    private final List<FastSpinBogey> fastSpinBogeys = new ArrayList<>(16);
    private volatile boolean hasFastSpinBogeys;
    private boolean fastWheelBatchActive;

    private final RenderSubmission.Builder streamingBuilder =
            RenderSubmission.builder(RenderSubmission.SOURCE_CONSIST, 0L, 0.0f);
    private final willow.train.hexie.render.scene.PoseBatch consistPoseBatch =
            new willow.train.hexie.render.scene.PoseBatch(0L, RenderSubmission.SOURCE_CONSIST, 0L, 64);

    public boolean hasFastSpinBogeys() {
        return hasFastSpinBogeys;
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
                    if (cache.body(id).isPresent()) {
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
        return Optional.of(pose(car.playback.window(pt)));
    }

    /**
     * Returns the exact hunting-presented {@link RenderPose} rendered for {@code carriageId} at
     * {@code partialTick}, identical to {@link #emitFrame(long, float, Vec)} so rendering,
     * camera/seat offset, player render tilt, and client picking stay 100% phase-locked.
     */
    public Optional<RenderPose> renderedPose(UUID carriageId, float partialTick) {
        if (carriageId == null) return Optional.empty();
        Car car = cars.get(carriageId);
        if (car == null || !car.playback.initialized()) return Optional.empty();
        float pt = Float.isFinite(partialTick) ? partialTick : 0.0f;
        var w = car.playback.window(pt);
        return Optional.of(CarriageDynamicVisualEmitter.applyHuntingToBodyPose(pose(w), sampleHunting(w)));
    }

    /** Returns the smoothly interpolated {@link HuntingFrame} for {@code carriageId} at {@code partialTick}. */
    public Optional<HuntingFrame> huntingFrame(UUID carriageId, float partialTick) {
        if (carriageId == null) return Optional.empty();
        Car car = cars.get(carriageId);
        if (car == null || !car.playback.initialized()) return Optional.empty();
        float pt = Float.isFinite(partialTick) ? partialTick : 0.0f;
        return Optional.of(sampleHunting(car.playback.window(pt)));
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
        cars.computeIfAbsent(carriage, Car::new).attachments = List.copyOf(attachments);
    }

    public void tick(long clientTick) {
        tick(clientTick, clientTick);
    }

    /**
     * Advances interpolation timelines on monotonic {@code clientTick} while passing authoritative
     * {@code worldGameTime} ({@code level.getGameTime()}) to timestamped carriage animations
     * (e.g., {@code crh1a_head} nose covers and {@code RescueKnuckleState} coupler adapters).
     */
    public void tick(long clientTick, long worldGameTime) {
        gameTick = worldGameTime;
        timelines.values().forEach(t -> t.tick(clientTick));
        cars.forEach((id, car) -> {
            if (!car.playback.initialized() || car.lastTick == clientTick) return;
            car.lastTick = clientTick;
            cache.body(id).ifPresent(body -> dynamics.tickCarriageAnimations(car.train, id,
                    pose(car.playback.window(1f)), body, worldGameTime, rain, handles));
        });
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
        return streamingBuilder.build();
    }

    /**
     * Ultra-lightweight render-frame fast path for wheels spinning faster than ~45 deg/tick
     * (where shortest-arc quaternion slerp would wrap): updates ONLY those trailing wheel
     * bogey-local poses via {@link willow.train.hexie.render.scene.PoseBatch}. When trains are
     * parked or moving slowly, this method returns immediately in O(1) with ZERO allocations.
     */
    public void emitFastWheelOverrides(long frameId, float partialTick) {
        int n = fastSpinBogeys.size();
        if (n == 0) {
            if (fastWheelBatchActive) {
                willow.train.hexie.render.scene.SceneTxnQueue.clearSource(RenderSubmission.SOURCE_CONSIST);
                fastWheelBatchActive = false;
            }
            return;
        }
        float pt = Float.isFinite(partialTick) ? Math.max(0.0f, Math.min(1.0f, partialTick)) : 0.0f;
        consistPoseBatch.reset(frameId, gameTick);
        for (int i = 0; i < n; i++) {
            FastSpinBogey fsb = fastSpinBogeys.get(i);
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
                    consistPoseBatch.addPose(eval.partGroupIds[mi], eval.frameGroupId, pr.localPose());
                }
            } else if (updated < 0 && eval.mergedFrame) {
                // QJ steam running gear or custom animator
                List<ModelPartRef> parts = BogeyRenderEmitter.emitParts(
                        fsb.modelId(), angle, fsb.reversed(),
                        eval.bodyInBogey != null ? eval.bodyInBogey : Mat4.IDENTITY,
                        !fsb.farLod(), fsb.signedSpeedBpt(), QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
                int mc = Math.min(eval.wheelCount, parts.size() - 1);
                for (int mi = 0; mi < mc; mi++) {
                    consistPoseBatch.addPose(eval.partGroupIds[mi], eval.frameGroupId, parts.get(1 + mi).localPose());
                }
            } else if (!eval.mergedFrame && updated > 0) {
                int pn = eval.parts.size();
                int startWheel = Math.max(0, pn - updated);
                RenderPose sup = eval.cachedFramesSupport != null ? eval.cachedFramesSupport : RenderPose.IDENTITY;
                for (int pi = startWheel; pi < pn; pi++) {
                    ModelPartRef pr = eval.parts.get(pi);
                    RenderPose pPose = pr.localPose().equals(RenderPose.IDENTITY) ? sup : sup.compose(pr.localPose());
                    consistPoseBatch.addPose(eval.partGroupIds[pi], fsb.bodyGid(), pPose);
                }
            }
        }
        if (consistPoseBatch.count() > 0) {
            willow.train.hexie.render.scene.SceneTxnQueue.submitPoseBatch(consistPoseBatch);
            fastWheelBatchActive = true;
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

            Motion ma = wPrev.from().payload(), mb = wCurr.to().payload();
            double speedMps = mb.speedMps();
            double signedSpeedBpt = BogeyRenderEmitter.signedSpeedBpt(speedMps, train.reversed().get(i));
            var selected = mb.bogeys();
            int bogeyIndex = 0;
            for (var entry : selected.entrySet()) {
                UUID bogeyId = entry.getKey();
                BogeySample currSample = entry.getValue();
                BogeySample prevSample = ma.bogeys().getOrDefault(bogeyId, currSample);

                RenderPose prevSupportRaw = (wPrev.fraction() <= 0.0f || wPrev.from() == wPrev.to())
                        ? prevSample.support()
                        : rigidLerp(prevSample.support(), currSample.support(), wPrev.fraction());
                RenderPose currSupportRaw = (wCurr.fraction() >= 1.0f || wCurr.from() == wCurr.to())
                        ? currSample.support()
                        : rigidLerp(prevSample.support(), currSample.support(), wCurr.fraction());
                RenderPose prevSupport = CarriageDynamicVisualEmitter.applyHuntingToBogeyPose(prevSupportRaw, huntingPrev, bogeyIndex);
                RenderPose currSupport = CarriageDynamicVisualEmitter.applyHuntingToBogeyPose(currSupportRaw, huntingCurr, bogeyIndex);
                bogeyIndex++;

                RenderPose currMount = (wCurr.fraction() >= 1.0f || prevSample.bodyMount().equals(currSample.bodyMount()))
                        ? currSample.bodyMount()
                        : rigidLerp(prevSample.bodyMount(), currSample.bodyMount(), wCurr.fraction());
                double prevAngleRaw = prevSample.wheelDegrees() + (currSample.wheelDegrees() - prevSample.wheelDegrees()) * wPrev.fraction();
                double currAngleRaw = prevSample.wheelDegrees() + (currSample.wheelDegrees() - prevSample.wheelDegrees()) * wCurr.fraction();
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
            car.playback.detach();
            discardEmptyTimeline(car.train);
        }
        lighting.invalidateCarriage(id);
        dynamics.removeCarriage(id, null);
    }

    public void removeConsist(UUID train) {
        compositions.remove(train);
        for (UUID id : List.copyOf(cars.keySet())) {
            if (train.equals(cars.get(id).train)) removeCarriage(id);
        }
    }

    public void clear() {
        cars.clear();
        compositions.clear();
        timelines.clear();
        dynamics.clear();
        lighting.clear();
        fastSpinBogeys.clear();
        hasFastSpinBogeys = false;
        fastWheelBatchActive = false;
        willow.train.hexie.render.scene.SceneTxnQueue.clearSource(RenderSubmission.SOURCE_CONSIST);
    }
}
