package willow.train.hexie.animation.emitter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    private static final class Car {
        final CarriagePoseInterpolation<Motion> playback = new CarriagePoseInterpolation<>();
        UUID train;
        List<AttachmentEntry> attachments = List.of();
        Map<Cell, BlockStateData> compiledCells;
        List<ModelPartRef> bodyParts = List.of();
        long lastTick = Long.MIN_VALUE;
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
        Car car = cars.computeIfAbsent(id, ignored -> new Car());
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
        cars.computeIfAbsent(carriage, ignored -> new Car()).attachments = List.copyOf(attachments);
    }

    public void tick(long clientTick) {
        gameTick = clientTick;
        timelines.values().forEach(t -> t.tick(clientTick));
        cars.forEach((id, car) -> {
            if (!car.playback.initialized() || car.lastTick == clientTick) return;
            car.lastTick = clientTick;
            cache.body(id).ifPresent(body -> dynamics.tickCarriageAnimations(car.train, id,
                    pose(car.playback.window(1f)), body, clientTick, rain, handles));
        });
    }

    private static Vec vec(Point3 p) {
        return new Vec(p.x(), p.y(), p.z());
    }

    private static RenderPose pose(CarriagePoseInterpolation.Window<?> w) {
        return RenderPose.rigid(vec(CarriagePoseInterpolation.position(w)), CarriagePoseInterpolation.rotation(w));
    }

    private static List<ModelPartRef> bodyParts(Car car, Map<Cell, BlockStateData> cells) {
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

    /** A complete replacement of the single consist stream, including when the last train disappears. */
    public RenderSubmission emitFrame(long frameId, float partialTick, Vec camera) {
        var out = RenderSubmission.builder(RenderSubmission.SOURCE_CONSIST, frameId, partialTick);
        var lamps = new ArrayList<CarriageLightingEmitter.CarriageLightInput>();
        var textures = new LinkedHashMap<String, DynamicTextureSpec>();
        for (TrainComposition train : compositions.values()) {
            emitConsist(train, partialTick, camera, out, lamps, textures);
        }
        lighting.collectLights(camera, lamps, inspector).forEach(out::addLight);
        textures.values().forEach(out::addDynamicTexture);
        return out.build();
    }

    private void emitConsist(TrainComposition train, float partial, Vec camera,
                             RenderSubmission.Builder out, List<CarriageLightingEmitter.CarriageLightInput> lamps,
                             Map<String, DynamicTextureSpec> textures) {
        Map<UUID, RenderPose> interpolatedAllPoses = new LinkedHashMap<>();
        var windows = new HashMap<UUID, CarriagePoseInterpolation.Window<Motion>>();
        var huntingByCar = new HashMap<UUID, HuntingFrame>();
        Map<UUID, CarriageBody<?>> bodies = new HashMap<>();
        for (UUID id : train.orderedCarriages()) {
            var car = cars.get(id);
            if (car == null || !train.trainId().equals(car.train) || !car.playback.initialized()) continue;
            var w = car.playback.window(partial);
            windows.put(id, w);
            HuntingFrame hf = sampleHunting(w);
            huntingByCar.put(id, hf);
            interpolatedAllPoses.put(id, CarriageDynamicVisualEmitter.applyHuntingToBodyPose(pose(w), hf));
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
            var gid = ActionGroupId.forMovingPart(id, "body");
            out.addGroup(new ActionGroupFrame(gid, ActionGroupFrame.ROOT_PARENT,
                    ActionGroupFrame.GroupKind.CARRIAGE_BODY, body.contentRevision(), bodyPose,
                    Optional.empty(), bodyParts(car, body.cells()), InstanceParams.DEFAULT));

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
                var support = rigidLerp(first.support(), last.support(), t);
                var presentedSupport = CarriageDynamicVisualEmitter.applyHuntingToBogeyPose(support, hunting, bogeyIndex++);
                var mount = rigidLerp(first.bodyMount(), last.bodyMount(), t);
                Mat4 bodyInBogey = presentedSupport.toMat4().invertAffine().mul(mount.toMat4());
                double angle = first.wheelDegrees() + (last.wheelDegrees() - first.wheelDegrees()) * t;
                var parts = BogeyRenderEmitter.emitParts(sample.modelId(), angle, sample.reversed(),
                        bodyInBogey, true, signedSpeedBpt, QjRunningGearKinematics.MAX_SPEED_BPT, null, false);
                out.addGroup(new ActionGroupFrame(ActionGroupId.forMovingPart(id, "bogey:" + bogeyId), gid,
                        ActionGroupFrame.GroupKind.BOGEY, Integer.toUnsignedLong(parts.hashCode()),
                        presentedSupport, Optional.empty(), parts, InstanceParams.DEFAULT));
            }

            var velocity = lerp(vec(w.from().velocity()), vec(w.to().velocity()), t);
            dynamics.emitCarriageDynamics(new CarriageEmitContext(train.trainId(), id, gid, bodyPose, velocity,
                    body.cells(), car.attachments, speedMps, train, interpolatedAllPoses,
                    partner -> bodies.containsKey(partner) ? bodies.get(partner).cells() : Map.of(),
                    gameTick, partial, camera, triangles, handles, assets, layouts,
                    willow.train.hexie.traincontrol.cab.CabDmiClientState::forTrain, hunting), out, textures);
            lamps.add(new CarriageLightingEmitter.CarriageLightInput(id, gid, body.contentRevision(),
                    bodyPose, body.cells()));
        }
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
    }
}
