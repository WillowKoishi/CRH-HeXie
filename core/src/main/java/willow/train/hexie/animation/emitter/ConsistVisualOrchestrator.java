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
    }

    private static final class Car {
        final long bodyGroupId;
        final CarriagePoseInterpolation<Motion> playback = new CarriagePoseInterpolation<>();
        UUID train;
        List<AttachmentEntry> attachments = List.of();
        Map<Cell, BlockStateData> compiledCells;
        List<ModelPartRef> bodyParts = List.of();
        long cachedBodyFrameRev = Long.MIN_VALUE;
        RenderPose cachedBodyFramePose;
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
    private final Map<UUID, CarriagePoseInterpolation.Window<Motion>> scratchWindows = new HashMap<>(16);
    private final Map<UUID, HuntingFrame> scratchHunting = new HashMap<>(16);
    private final Map<UUID, CarriageBody<?>> scratchBodies = new HashMap<>(16);

    // Steady-state PoseBatch streaming state (zero RenderSubmission rebuilds on 350 km/h cruise frames)
    private final RenderSubmission.Builder streamingBuilder =
            RenderSubmission.builder(RenderSubmission.SOURCE_CONSIST, 0L, 0.0f);
    private final willow.train.hexie.render.scene.PoseBatch consistPoseBatch =
            new willow.train.hexie.render.scene.PoseBatch(0L, RenderSubmission.SOURCE_CONSIST, 0L, 64);
    private boolean lastStructureValid;
    private boolean lastEmitLights;
    private long lastStructuralSig;
    private int lastGroupCount;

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
     * Streams steady-structure motion frames directly into {@link willow.train.hexie.render.scene.SceneTxnQueue}
     * via double-precision {@link willow.train.hexie.render.scene.PoseBatch} (returning {@code Optional.empty()}
     * with ZERO {@link RenderSubmission} allocation), and emits a full structural {@link RenderSubmission}
     * ONLY when group topology, structure revisions, lights, textures, or CPU deformed meshes change.
     */
    public Optional<RenderSubmission> emitStreamingFrame(long frameId, float partialTick, Vec camera, boolean emitLights) {
        streamingBuilder.reset(frameId, partialTick);
        populateConsistBuilder(streamingBuilder, partialTick, camera, emitLights);

        List<ActionGroupFrame> groups = streamingBuilder.groups();
        int gCount = groups.size();
        boolean canPoseStream = lastStructureValid
                && lastEmitLights == emitLights
                && gCount > 0
                && gCount == lastGroupCount;
        long sig = computeStructuralSignature(streamingBuilder);
        if (canPoseStream && sig == lastStructuralSig) {
            consistPoseBatch.reset(frameId, gameTick);
            for (int i = 0; i < gCount; i++) {
                ActionGroupFrame g = groups.get(i);
                consistPoseBatch.addPose(g.groupId(), g.parentGroupId(), g.currentPose());
            }
            willow.train.hexie.render.scene.SceneTxnQueue.submitPoseBatch(consistPoseBatch);
            return Optional.empty();
        }

        willow.train.hexie.render.scene.SceneTxnQueue.clearSource(RenderSubmission.SOURCE_CONSIST);
        lastStructureValid = true;
        lastEmitLights = emitLights;
        lastStructuralSig = sig;
        lastGroupCount = gCount;
        return Optional.of(streamingBuilder.build());
    }

    /** A complete replacement of the single consist stream, including when the last train disappears. */
    public RenderSubmission emitFrame(long frameId, float partialTick, Vec camera) {
        return emitFrame(frameId, partialTick, camera, true);
    }

    /** Emits a frame with optional point-light collection (pass {@code false} on IRIS tier). */
    public RenderSubmission emitFrame(long frameId, float partialTick, Vec camera, boolean emitLights) {
        var out = RenderSubmission.builder(RenderSubmission.SOURCE_CONSIST, frameId, partialTick);
        populateConsistBuilder(out, partialTick, camera, emitLights);
        return out.build();
    }

    private void populateConsistBuilder(RenderSubmission.Builder out, float partialTick, Vec camera, boolean emitLights) {
        List<CarriageLightingEmitter.CarriageLightInput> lamps = null;
        if (emitLights) {
            scratchLamps.clear();
            lamps = scratchLamps;
        }
        scratchTextures.clear();
        for (TrainComposition train : compositions.values()) {
            emitConsist(train, partialTick, camera, out, lamps, scratchTextures);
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

    private static long computeStructuralSignature(RenderSubmission.Builder b) {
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
        List<LightSubmission> lights = b.lights();
        h = h * 31L + lights.size();
        for (int i = 0, n = lights.size(); i < n; i++) {
            h = h * 31L + lights.get(i).hashCode();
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
        List<OpeningCutoutSubmission> openings = b.openings();
        h = h * 31L + openings.size();
        for (int i = 0, n = openings.size(); i < n; i++) {
            h = h * 31L + openings.get(i).hashCode();
        }
        List<ProceduralMeshSpec> proc = b.proceduralMeshes();
        h = h * 31L + proc.size();
        for (int i = 0, n = proc.size(); i < n; i++) {
            ProceduralMeshSpec p = proc.get(i);
            h = h * 31L + p.geometryId().hashCode();
            h = h * 31L + p.revision();
        }
        List<GizmoOverlaySubmission> gizmos = b.gizmoOverlays();
        h = h * 31L + gizmos.size();
        for (int i = 0, n = gizmos.size(); i < n; i++) {
            h = h * 31L + gizmos.get(i).hashCode();
        }
        List<Viewport3DRequest> vps = b.viewport3DRequests();
        h = h * 31L + vps.size();
        for (int i = 0, n = vps.size(); i < n; i++) {
            h = h * 31L + vps.get(i).hashCode();
        }
        var deforms = b.deformedMeshes();
        h = h * 31L + deforms.size();
        for (int i = 0, n = deforms.size(); i < n; i++) {
            var dm = deforms.get(i);
            h = h * 31L + dm.groupId();
            h = h * 31L + dm.poseRevision();
            h = h * 31L + dm.vertices().size();
        }
        h = h * 31L + b.removedGroupIds().size();
        return h;
    }

    private void emitConsist(TrainComposition train, float partial, Vec camera,
                             RenderSubmission.Builder out, List<CarriageLightingEmitter.CarriageLightInput> lamps,
                             Map<String, DynamicTextureSpec> textures) {
        Map<UUID, RenderPose> baseAllPoses = scratchBasePoses;
        Map<UUID, RenderPose> interpolatedAllPoses = scratchInterpPoses;
        Map<UUID, CarriagePoseInterpolation.Window<Motion>> windows = scratchWindows;
        Map<UUID, HuntingFrame> huntingByCar = scratchHunting;
        Map<UUID, CarriageBody<?>> bodies = scratchBodies;
        baseAllPoses.clear();
        interpolatedAllPoses.clear();
        windows.clear();
        huntingByCar.clear();
        bodies.clear();
        for (UUID id : train.orderedCarriages()) {
            var car = cars.get(id);
            if (car == null || !train.trainId().equals(car.train) || !car.playback.initialized()) continue;
            var w = car.playback.window(partial);
            windows.put(id, w);
            HuntingFrame hf = sampleHunting(w);
            huntingByCar.put(id, hf);
            RenderPose basePose = pose(w);
            baseAllPoses.put(id, basePose);
            interpolatedAllPoses.put(id, CarriageDynamicVisualEmitter.applyHuntingToBodyPose(basePose, hf));
            cache.body(id).ifPresent(body -> bodies.put(id, body));
        }
        for (int i = 0; i < train.orderedCarriages().size(); i++) {
            UUID id = train.orderedCarriages().get(i);
            var body = bodies.get(id);
            if (body == null) continue;
            var car = cars.get(id);
            var w = windows.get(id);
            var hunting = huntingByCar.getOrDefault(id, HuntingFrame.ZERO);
            var bodyPose = interpolatedAllPoses.get(id);
            long gid = car.bodyGroupId;
            List<ModelPartRef> carBodyParts = bodyParts(car, body.cells());
            long bodyRev = body.contentRevision();
            ActionGroupFrame bodyFrame = car.cachedBodyFrame;
            if (bodyFrame == null
                    || car.cachedBodyFrameRev != bodyRev
                    || car.cachedBodyFrameParts != carBodyParts
                    || !bodyPose.equals(car.cachedBodyFramePose)) {
                bodyFrame = new ActionGroupFrame(gid, ActionGroupFrame.ROOT_PARENT,
                        ActionGroupFrame.GroupKind.CARRIAGE_BODY, bodyRev, bodyPose,
                        Optional.empty(), carBodyParts, InstanceParams.DEFAULT);
                car.cachedBodyFrame = bodyFrame;
                car.cachedBodyFrameRev = bodyRev;
                car.cachedBodyFrameParts = carBodyParts;
                car.cachedBodyFramePose = bodyPose;
            }
            out.addGroup(bodyFrame);

            boolean farLod = false;
            if (camera != null) {
                Vec bp = bodyPose.translation();
                double dx = bp.x() - camera.x();
                double dy = bp.y() - camera.y();
                double dz = bp.z() - camera.z();
                farLod = (dx * dx + dy * dy + dz * dz) > BOGEY_DETAIL_LOD_DIST_SQ;
            }

            Motion a = w.from().payload(), b = w.to().payload();
            double t = w.fraction();
            double speedMps = a.speedMps() + (b.speedMps() - a.speedMps()) * t;
            double signedSpeedBpt = BogeyRenderEmitter.signedSpeedBpt(speedMps, train.reversed().get(i));
            var selected = t < 1.0 ? a.bogeys() : b.bogeys();
            int bogeyIndex = 0;
            for (var entry : selected.entrySet()) {
                UUID bogeyId = entry.getKey();
                BogeySample sample = entry.getValue();
                var first = a.bogeys().getOrDefault(bogeyId, sample);
                var last = b.bogeys().getOrDefault(bogeyId, sample);
                var support = (t <= 0.0 || first.support().equals(last.support()))
                        ? first.support() : rigidLerp(first.support(), last.support(), t);
                var presentedSupport = CarriageDynamicVisualEmitter.applyHuntingToBogeyPose(support, hunting, bogeyIndex++);
                var mount = (t <= 0.0 || first.bodyMount().equals(last.bodyMount()))
                        ? first.bodyMount() : rigidLerp(first.bodyMount(), last.bodyMount(), t);
                double rawAngle = first.wheelDegrees() + (last.wheelDegrees() - first.wheelDegrees()) * t;
                double angle = farLod ? Math.rint(rawAngle / 3.0) * 3.0 : rawAngle;

                CachedBogeyEval eval = car.bogeyEvalCache.computeIfAbsent(bogeyId, ignored -> new CachedBogeyEval());
                // Compute track-geometry bodyInBogey from un-hunted support pose so sub-millimeter hunting sway
                // on straight track NEVER triggers suspension rebuilds / sectionsVersion++ storms!
                boolean sameSupportAndMount = eval.lastSupport != null
                        && eval.lastSupport.equals(support)
                        && eval.lastMount != null
                        && eval.lastMount.equals(mount);

                Mat4 bodyInBogey;
                if (farLod) {
                    bodyInBogey = Mat4.IDENTITY;
                } else if (sameSupportAndMount && eval.bodyInBogey != null) {
                    bodyInBogey = eval.bodyInBogey;
                } else if (support.isRigidUnitScale() && mount.isRigidUnitScale()) {
                    Quat invQ = support.rotation().conjugate();
                    Quat relQ = invQ.mul(mount.rotation()).normalize();
                    Vec relT = invQ.rotate(mount.translation().subtract(support.translation()));
                    bodyInBogey = Mat4.fromTRS(relT, relQ, new Vec(1.0, 1.0, 1.0));
                } else {
                    bodyInBogey = support.toMat4().invertAffine().mul(mount.toMat4());
                }

                boolean sameStructural = !eval.parts.isEmpty()
                        && Objects.equals(eval.modelId, sample.modelId())
                        && eval.reversed == sample.reversed()
                        && bodyInBogeyClose(eval.bodyInBogey, bodyInBogey);
                boolean speedMatters = "qj".equals(BogeyRenderEmitter.normalizeKey(sample.modelId()))
                        || "qj_backward".equals(BogeyRenderEmitter.normalizeKey(sample.modelId()));
                boolean angleChanged = Double.compare(eval.angle, angle) != 0;
                boolean speedChanged = speedMatters && Double.compare(eval.signedSpeedBpt, signedSpeedBpt) != 0;

                int wheelOnlyUpdated = -1;
                if (sameStructural && !speedChanged && !angleChanged) {
                    eval.lastSupport = support;
                    eval.lastMount = mount;
                } else if (sameStructural && !speedChanged && angleChanged) {
                    wheelOnlyUpdated = BogeyRenderEmitter.updateWheelPartsInPlace(
                            sample.modelId(), eval.parts, angle, sample.reversed(), !farLod, false);
                    if (wheelOnlyUpdated > 0) {
                        eval.angle = angle;
                        eval.lastSupport = support;
                        eval.lastMount = mount;
                    }
                }
                if (!(sameStructural && !speedChanged && (!angleChanged || wheelOnlyUpdated > 0))) {
                    List<ModelPartRef> parts = BogeyRenderEmitter.emitParts(sample.modelId(), angle, sample.reversed(),
                            bodyInBogey, !farLod, signedSpeedBpt, QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
                    eval.modelId = sample.modelId();
                    eval.angle = angle;
                    eval.reversed = sample.reversed();
                    eval.bodyInBogey = bodyInBogey;
                    eval.signedSpeedBpt = signedSpeedBpt;
                    eval.lastSupport = support;
                    eval.lastMount = mount;
                    eval.parts = parts;
                    eval.cachedFramesSupport = null;
                    int pn = parts.size();
                    int trailingWheels = BogeyRenderEmitter.trailingWheelPartCount(sample.modelId());
                    // Keep ONLY static bogey frame (part 0) in bogey:frame when suspension parts articulate on curves,
                    // emitting suspension links + wheels as pose-only groups -> ZERO engine.structure() / sectionsVersion++ on curves!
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
                // Reuse cached ActionGroupFrame[] when pose & parts unchanged; for standard bogeys,
                // emit 1 immutable bogey:frame group + pose-only moving suspension/wheel groups (ZERO structure rebuilds!).
                int pn = eval.parts.size();
                if (eval.mergedFrame) {
                    int mc = eval.wheelCount; // pn - 1 moving parts (suspension links + trailing wheels)
                    int frameCount = 1 + mc;
                    boolean supportSame = eval.cachedFramesSupport != null
                            && eval.cachedFramesSupport.equals(presentedSupport)
                            && eval.cachedFrames.length == frameCount;
                    if (supportSame && wheelOnlyUpdated > 0) {
                        int startMi = Math.max(0, mc - wheelOnlyUpdated);
                        for (int mi = startMi; mi < mc; mi++) {
                            ModelPartRef pr = eval.parts.get(1 + mi);
                            RenderPose partPose = presentedSupport.compose(pr.localPose());
                            eval.cachedFrames[1 + mi] = new ActionGroupFrame(
                                    eval.partGroupIds[mi], gid, ActionGroupFrame.GroupKind.BOGEY, eval.partRevs[mi],
                                    partPose, Optional.empty(), eval.identityParts.get(mi), InstanceParams.DEFAULT);
                        }
                    } else if (!supportSame) {
                        ActionGroupFrame[] frames = eval.cachedFrames.length == frameCount
                                ? eval.cachedFrames : new ActionGroupFrame[frameCount];
                        frames[0] = new ActionGroupFrame(
                                eval.frameGroupId, gid, ActionGroupFrame.GroupKind.BOGEY, eval.frameRev,
                                presentedSupport, Optional.empty(), eval.frameParts, InstanceParams.DEFAULT);
                        for (int mi = 0; mi < mc; mi++) {
                            ModelPartRef pr = eval.parts.get(1 + mi);
                            RenderPose partPose = presentedSupport.compose(pr.localPose());
                            frames[1 + mi] = new ActionGroupFrame(
                                    eval.partGroupIds[mi], gid, ActionGroupFrame.GroupKind.BOGEY, eval.partRevs[mi],
                                    partPose, Optional.empty(), eval.identityParts.get(mi), InstanceParams.DEFAULT);
                        }
                        eval.cachedFrames = frames;
                        eval.cachedFramesSupport = presentedSupport;
                    }
                    for (int fi = 0; fi < frameCount; fi++) {
                        out.addGroup(eval.cachedFrames[fi]);
                    }
                } else {
                    boolean supportSame = eval.cachedFramesSupport != null
                            && eval.cachedFramesSupport.equals(presentedSupport)
                            && eval.cachedFrames.length == pn;
                    if (supportSame && wheelOnlyUpdated > 0) {
                        int startWheel = pn - wheelOnlyUpdated;
                        for (int pi = startWheel; pi < pn; pi++) {
                            ModelPartRef pr = eval.parts.get(pi);
                            RenderPose partPose = presentedSupport.compose(pr.localPose());
                            eval.cachedFrames[pi] = new ActionGroupFrame(
                                    eval.partGroupIds[pi], gid, ActionGroupFrame.GroupKind.BOGEY, eval.partRevs[pi],
                                    partPose, Optional.empty(), eval.identityParts.get(pi), InstanceParams.DEFAULT);
                        }
                    } else if (!supportSame) {
                        ActionGroupFrame[] frames = eval.cachedFrames.length == pn
                                ? eval.cachedFrames : new ActionGroupFrame[pn];
                        for (int pi = 0; pi < pn; pi++) {
                            ModelPartRef pr = eval.parts.get(pi);
                            RenderPose partPose = pr.localPose().equals(RenderPose.IDENTITY)
                                    ? presentedSupport
                                    : presentedSupport.compose(pr.localPose());
                            frames[pi] = new ActionGroupFrame(
                                    eval.partGroupIds[pi], gid, ActionGroupFrame.GroupKind.BOGEY, eval.partRevs[pi],
                                    partPose, Optional.empty(), eval.identityParts.get(pi), InstanceParams.DEFAULT);
                        }
                        eval.cachedFrames = frames;
                        eval.cachedFramesSupport = presentedSupport;
                    }
                    for (int pi = 0; pi < pn; pi++) {
                        out.addGroup(eval.cachedFrames[pi]);
                    }
                }
            }

            var velocity = lerp(vec(w.from().velocity()), vec(w.to().velocity()), t);
            dynamics.emitCarriageDynamics(new CarriageEmitContext(train.trainId(), id, gid, bodyPose, velocity,
                    body.cells(), car.attachments, speedMps, train, interpolatedAllPoses, baseAllPoses,
                    partner -> bodies.containsKey(partner) ? bodies.get(partner).cells() : Map.of(),
                    gameTick, partial, camera, triangles, handles, assets, layouts,
                    willow.train.hexie.traincontrol.cab.CabDmiClientState::forTrain, hunting), out, textures);
            if (lamps != null) {
                lamps.add(new CarriageLightingEmitter.CarriageLightInput(id, gid, body.contentRevision(),
                        bodyPose, body.cells()));
            }
        }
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
        lastStructureValid = false;
    }

    public void removeConsist(UUID train) {
        compositions.remove(train);
        for (UUID id : List.copyOf(cars.keySet())) {
            if (train.equals(cars.get(id).train)) removeCarriage(id);
        }
        lastStructureValid = false;
    }

    public void clear() {
        cars.clear();
        compositions.clear();
        timelines.clear();
        dynamics.clear();
        lighting.clear();
        lastStructureValid = false;
        lastGroupCount = 0;
        willow.train.hexie.render.scene.SceneTxnQueue.clearSource(RenderSubmission.SOURCE_CONSIST);
    }
}
