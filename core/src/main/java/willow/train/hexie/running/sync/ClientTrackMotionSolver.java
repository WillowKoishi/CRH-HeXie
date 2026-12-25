package willow.train.hexie.running.sync;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.BogeyGeometry;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.sync.CarriagePoseInterpolation;
import willow.train.hexie.consist.sync.ConsistSyncProtocol;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose;
import willow.train.hexie.running.sync.TrainMotionProtocol.BogeyMeta;
import willow.train.hexie.running.sync.TrainMotionProtocol.CarriageMeta;
import willow.train.hexie.running.sync.TrainMotionProtocol.FallbackBogeyPose;
import willow.train.hexie.running.sync.TrainMotionProtocol.FallbackCarriagePose;
import willow.train.hexie.running.sync.TrainMotionProtocol.PlateLink;
import willow.train.hexie.running.sync.TrainMotionProtocol.RouteEdgeRef;
import willow.train.hexie.running.sync.TrainMotionProtocol.TrainMetaMsg;
import willow.train.hexie.running.sync.TrainMotionProtocol.TrainMotionBatchMsg;
import willow.train.hexie.running.sync.TrainMotionProtocol.TrainMotionEntry;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.graph.TrackGeometry.Vector;
import willow.train.hexie.track.graph.TrackRoute;

/**
 * Pure-Java client-side L0 region geometry cache and on-track scalar motion solver.
 *
 * <p>Reconstructs exact 3D carriage {@link BodyPose}s and per-bogey {@link ClientCarriagePose.BogeySample}s
 * (including superelevation/cant normals and 180-degree reversed carriages) directly from compact 5 Hz
 * scalar motion heartbeats and cached L0 {@link EdgeGeometry} polylines, with smooth exponential
 * convergence and seamless fallback when derailed or missing track regions.
 */
public final class ClientTrackMotionSolver {
    public static final int DEFAULT_ARC_CACHE_CAPACITY = 4_096;
    private static final double SNAP_DISCREPANCY_MIN_M = 6.0;
    private static final double SNAP_DISCREPANCY_TIME_S = 0.75;
    private static final double MOVING_CONVERGENCE_ALPHA = 0.06;
    private static final double STOPPED_CONVERGENCE_ALPHA = 0.20;
    private static final double MAX_STEP_CORRECTION_RATIO = 0.15;
    private static final double CLOCK_RESYNC_TICKS = 40.0;
    private static final double CLOCK_AHEAD_DEADBAND_TICKS = 1.5;
    private static final double CLOCK_AHEAD_TRIM_GAIN = 0.10;
    private static final double CLOCK_DRIFT_GAIN = 0.01;
    private static final double BOGEY_OFFSET_SMOOTH_ALPHA = 0.35;
    private static final double BOGEY_OFFSET_SNAP_M = 0.5;
    private static final double MAX_ACCEL_EXTRAPOLATION_S = 0.25;
    private static final double MIN_SAMPLE_AGE_S = -0.025;
    private static final double MAX_SAMPLE_AGE_S = 1.0;

    private static final class ActiveTrainMotion {
        final UUID trainId;
        TrainMotionEntry sample;
        List<RouteEdgeRef> routeEdges = List.of();
        long windowMetaRevision = -1;
        double[] smoothedBogeyOffsetsM;
        ClientTrackRegions.Route cachedRoute;
        TrackRoute anchorRoute;

        boolean hasLocalAnchor;
        double localAnchorRouteDistM;
        double serverAnchorRouteDistM;
        long serverSampleTick = Long.MIN_VALUE;
        long lastTrackTick = Long.MIN_VALUE;
        double serverSampleAgeSeconds;
        boolean poseDirty = true;

        Map<UUID, ClientCarriagePose> lastSolvedPoses = Map.of();
        Map<UUID, ClientCarriagePose> previousSolvedPoses = Map.of();
        FallbackPoseBuffer fallback;
        boolean alignToLastPose;
        int missingRouteTicks;
        TrainMetaMsg solvedMeta;
        TrainMetaMsg layoutMeta;
        List<SolveStep> solveOrder;
        int waitingMetaTicks;

        void changeDimension(long metaRevision) {
            // A window for the new dimension can precede its metadata packet.
            if (windowMetaRevision != metaRevision) routeEdges = List.of();
            cachedRoute = null;
            anchorRoute = null;
            hasLocalAnchor = false;
            alignToLastPose = false;
            missingRouteTicks = 0;
            solvedMeta = null;
            lastSolvedPoses = previousSolvedPoses = Map.of();
            fallback = null;
            lastTrackTick = Long.MIN_VALUE;
        }

        void publish(Map<UUID, ClientCarriagePose> solved) {
            previousSolvedPoses = lastSolvedPoses;
            lastSolvedPoses = solved;
        }

        ActiveTrainMotion(UUID trainId) {
            this.trainId = trainId;
        }
    }

    private final int arcCacheCapacity;
    private ClientTrackRegions regions;
    private final Map<UUID, TrainMetaMsg> metas = new LinkedHashMap<>();
    private final Map<UUID, ActiveTrainMotion> activeTrains = new LinkedHashMap<>();
    // Rebuild lazily when a retained pose or passenger needs an owner during a transfer.
    private Map<UUID, UUID> activeOwners;
    private long lastBatchTick = Long.MIN_VALUE;
    private boolean hasClockSync;
    private double estimatedServerTick;
    private double ticksSinceLastBatch;

    public ClientTrackMotionSolver() {
        this(DEFAULT_ARC_CACHE_CAPACITY);
    }

    public ClientTrackMotionSolver(int arcCacheCapacity) {
        this.arcCacheCapacity = arcCacheCapacity;
        regions = new ClientTrackRegions(arcCacheCapacity, this::invalidateRemovedEdge);
    }

    /**
     * Applies an incoming Channel 1 {@link ConsistSyncProtocol.RegionMsg} to the client L0 region
     * cache and O(1) edge index. Returns a {@link RegionKey} requesting {@code GET_REGION} recovery
     * if a {@link ConsistSyncProtocol.RegionMsg.Delta} encounters a missing page or revision gap.
     */
    public Optional<RegionKey> onRegionMsg(ConsistSyncProtocol.RegionMsg msg) {
        return regions.receive(Objects.requireNonNull(msg, "msg"));
    }

    /** Installs or updates static metadata for one train consist. */
    public void onTrainMeta(TrainMetaMsg msg) {
        Objects.requireNonNull(msg, "msg");
        TrainMetaMsg prev = metas.get(msg.trainId());
        if (prev == null || msg.metaRevision() > prev.metaRevision()) {
            metas.put(msg.trainId(), msg);
            activeOwners = null;
            ActiveTrainMotion active = activeTrains.get(msg.trainId());
            if (active != null) {
                // Metadata and motion are separate packets. Keep the last published
                // frame until the matching motion and track data can replace it.
                active.poseDirty = true;
                if (prev != null && !msg.dimensionId().equals(prev.dimensionId())) active.changeDimension(msg.metaRevision());
                if (active.sample.metaRevision() == msg.metaRevision() && !active.sample.fallbackPoses().isEmpty()) {
                    queueFallback(msg, active);
                }
            }
        }
    }

    /** Applies an incoming Channel 2 {@link TrainMotionBatchMsg}, updating scalar samples and removals. */
    public void onTrainMotionBatch(TrainMotionBatchMsg batch) {
        tryApplyTrainMotionBatch(batch);
    }

    /** Returns false if this packet predates the current stream, including its removal list. */
    public boolean tryApplyTrainMotionBatch(TrainMotionBatchMsg batch) {
        Objects.requireNonNull(batch, "batch");
        long batchTick = batch.serverTick();
        if (batchTick < lastBatchTick) return false;
        synchronizeClock(batchTick);
        if (!batch.removedTrainIds().isEmpty()) activeOwners = null;
        for (UUID removed : batch.removedTrainIds()) {
            activeTrains.remove(removed);
            metas.remove(removed);
        }
        double age = MathClamp.clamp((estimatedServerTick - batchTick) * 0.05, MIN_SAMPLE_AGE_S, 0.50);
        for (TrainMotionEntry entry : batch.updatedTrains()) apply(entry, batchTick, age);
        return true;
    }

    private void synchronizeClock(long tick) {
        double error = tick - estimatedServerTick;
        // Receipt proves the server has already reached this tick. Avoid pulling a fast train back.
        if (!hasClockSync || ticksSinceLastBatch >= CLOCK_RESYNC_TICKS
                || error > 0.5 || error < -CLOCK_RESYNC_TICKS) {
            estimatedServerTick = tick;
        } else {
            estimatedServerTick += error * (error < -CLOCK_AHEAD_DEADBAND_TICKS ? CLOCK_AHEAD_TRIM_GAIN : CLOCK_DRIFT_GAIN);
        }
        hasClockSync = true;
        lastBatchTick = tick;
        ticksSinceLastBatch = 0;
    }

    private void apply(TrainMotionEntry entry, long tick, double age) {
        var m = activeTrains.computeIfAbsent(entry.trainId(), id -> {
            activeOwners = null;
            return new ActiveTrainMotion(id);
        });
        boolean hasWindow = !entry.routeEdges().isEmpty();
        if (hasWindow) m.windowMetaRevision = entry.metaRevision();
        boolean changed = hasWindow ? !entry.routeEdges().equals(m.routeEdges)
                : m.sample != null && m.sample.routeRevision() != entry.routeRevision();
        LocalAnchor previous = changed ? LocalAnchor.capture(m) : null;
        if (changed) {
            m.routeEdges = entry.routeEdges();
            m.cachedRoute = null;
            m.missingRouteTicks = 0;
        }
        var offsets = entry.bogeyOffsetsFromAnchorM();
        if (m.sample == null || entry.metaRevision() != m.sample.metaRevision()
                || m.smoothedBogeyOffsetsM.length != offsets.size()) {
            m.smoothedBogeyOffsetsM = new double[offsets.size()];
            for (int i = 0; i < offsets.size(); i++) m.smoothedBogeyOffsetsM[i] = offsets.get(i);
        }
        m.sample = entry;
        m.anchorRoute = null;
        m.serverSampleTick = tick;
        m.serverSampleAgeSeconds = age;
        m.poseDirty = true;

        TrainMetaMsg meta = metas.get(m.trainId);
        if (!entry.fallbackPoses().isEmpty()) {
            if (meta != null && meta.metaRevision() == entry.metaRevision()) queueFallback(meta, m);
            return;
        }
        if (changed) m.hasLocalAnchor = false;
        if (!entry.onTrack() || meta == null || meta.metaRevision() != entry.metaRevision()) return;
        if (m.fallback != null) {
            m.alignToLastPose = true;
            m.hasLocalAnchor = false;
        }
        var route = ensureRoute(m, meta);
        if (route == null || !resolveAnchor(m, route, !changed)) return;
        double server = m.serverAnchorRouteDistM;
        double arrival = entry.stopped() ? MathClamp.clamp(server, 0, route.length())
                : extrapolateServerAnchor(server, entry.speedMps(), entry.accelMps2(), age, route.length());
        double local = m.localAnchorRouteDistM;
        if (previous != null && m.fallback == null) {
            local = previous.remap(route, m.routeEdges, server, arrival);
            m.hasLocalAnchor = true;
        }
        m.localAnchorRouteDistM = !m.hasLocalAnchor || Math.abs(arrival - local) >= snapDiscrepancyThreshold(entry.speedMps())
                ? arrival : local;
        m.hasLocalAnchor = true;
    }

    /** Only a changed route window needs the previous anchor in edge coordinates. */
    private record LocalAnchor(RouteEdgeRef edge, double distance, double serverOffset) {
        static LocalAnchor capture(ActiveTrainMotion m) {
            if (!m.hasLocalAnchor || m.cachedRoute == null) return null;
            var route = m.cachedRoute.track;
            double local = MathClamp.clamp(m.localAnchorRouteDistM, 0, route.length());
            int index = route.segmentIndex(local);
            return new LocalAnchor(m.routeEdges.get(index), local - route.segmentStart(index),
                    m.localAnchorRouteDistM - m.serverAnchorRouteDistM);
        }

        double remap(TrackRoute route, List<RouteEdgeRef> edges, double server, double arrival) {
            var mapped = locateAnchorOnRoute(route, edges, edge.edgeId(), edge.forward(), distance, List.of(), server);
            if (mapped != null) return mapped;
            // If the old edge was trimmed, retain the small local lead or lag instead.
            double shifted = server + serverOffset;
            return shifted >= 0 && shifted <= route.length() ? shifted : arrival;
        }
    }

    private static void queueFallback(TrainMetaMsg meta, ActiveTrainMotion m) {
        if (m.fallback == null) m.fallback = new FallbackPoseBuffer();
        boolean onTrack = m.sample.onTrack() && m.sample.derailStatus() == DerailState.Status.ON_TRACK;
        m.fallback.offer(m.serverSampleTick, m.sample.stopped(), onTrack, reconstructFallbackPoses(meta, m),
                m.previousSolvedPoses, m.lastSolvedPoses, m.lastTrackTick);
    }

    /**
     * Advances client dead-reckoning by {@code dtSeconds} and solves world-space {@link ClientCarriagePose}s
     * for every tracked carriage across all active trains.
     */
    public Map<UUID, ClientCarriagePose> advanceAndSolve(double dtSeconds) {
        double dt = (Double.isFinite(dtSeconds) && dtSeconds > 0.0) ? dtSeconds : 0.0;
        if (hasClockSync && dt > 0.0) {
            double dtTicks = dt * 20.0;
            estimatedServerTick += dtTicks;
            ticksSinceLastBatch += dtTicks;
        }
        Map<UUID, ClientCarriagePose> result = new LinkedHashMap<>();

        for (ActiveTrainMotion m : activeTrains.values()) {
            TrainMetaMsg membership = metas.get(m.trainId);
            if (membership == null) continue;
            boolean current = advanceTrain(m, membership, dt);
            // An older solve can bridge a revision gap only for cars still in
            // this train. A live pose from the new owner always wins a transfer.
            if (current && m.solvedMeta == membership && m.fallback == null) {
                result.putAll(m.lastSolvedPoses);
                continue;
            }
            for (var car : membership.carriages()) {
                var pose = m.lastSolvedPoses.get(car.carriageId());
                if (pose == null) continue;
                if (current && m.solvedMeta == membership) result.put(car.carriageId(), pose);
                else result.putIfAbsent(car.carriageId(), pose);
            }
        }
        return result.isEmpty() ? Map.of() : Collections.unmodifiableMap(result);
    }

    private boolean advanceTrain(ActiveTrainMotion m, TrainMetaMsg meta, double dt) {
        if (meta.metaRevision() != m.sample.metaRevision()) {
            if (m.solvedMeta == null || m.solvedMeta.metaRevision() != m.sample.metaRevision()
                    || ++m.waitingMetaTicks > CarriagePoseInterpolation.BUFFER_TICKS) return false;
            meta = m.solvedMeta;
        } else {
            m.waitingMetaTicks = 0;
        }
        if (!m.sample.fallbackPoses().isEmpty()) {
            if (m.fallback == null) queueFallback(meta, m);
            var solved = m.fallback.advance(dt);
            if (solved.isEmpty()) return false;
            if (solved.size() < meta.carriages().size()) {
                var complete = new LinkedHashMap<>(solved);
                for (var car : meta.carriages()) {
                    var last = m.lastSolvedPoses.get(car.carriageId());
                    if (last != null) complete.putIfAbsent(car.carriageId(), last);
                }
                solved = complete;
            }
            m.solvedMeta = meta;
            m.publish(solved);
            return true;
        }

        if (m.sample.onTrack() && m.sample.stopped() && !m.poseDirty && !m.lastSolvedPoses.isEmpty()
                && regions.current(m.cachedRoute)) return true;
        if (!m.sample.onTrack() || countBogeys(meta) != m.sample.bogeyOffsetsFromAnchorM().size()) {
            m.alignToLastPose = true;
            return false;
        }
        if (m.layoutMeta != meta) {
            m.solveOrder = solveOrder(meta);
            m.layoutMeta = meta;
        }
        if (m.solveOrder.size() != meta.carriages().size()) return false;
        TrackRoute route = ensureRoute(m, meta);
        if (route == null) {
            // Only an unchanged route can bridge a temporary subscription gap.
            if (m.cachedRoute == null || !m.cachedRoute.matches(meta.dimensionId(), m.sample.routeRevision())
                    || m.missingRouteTicks >= CarriagePoseInterpolation.BUFFER_TICKS
                    || !regions.safeWhileMissing(m.cachedRoute)) {
                m.alignToLastPose = true;
                return false;
            }
            route = m.cachedRoute.track;
            m.missingRouteTicks++;
        } else {
            m.missingRouteTicks = 0;
        }
        if (!resolveAnchor(m, route, true)) {
            m.alignToLastPose = true;
            return false;
        }
        if (!m.hasLocalAnchor) {
            m.localAnchorRouteDistM = m.serverAnchorRouteDistM;
            m.hasLocalAnchor = true;
        }
        if (m.alignToLastPose) {
            alignToPlayedBogey(m, meta, route);
            m.alignToLastPose = false;
        }
        m.fallback = null;
        m.lastTrackTick = Math.round(estimatedServerTick);
        double speed = advanceAnchor(m, route, dt);
        m.solvedMeta = meta;
        m.publish(solveOnTrackTrain(meta, m, route, speed));
        m.poseDirty = !m.sample.stopped() || Math.abs(MathClamp.clamp(m.serverAnchorRouteDistM, 0.0, route.length())
                - m.localAnchorRouteDistM) >= 1e-4;
        if (!m.poseDirty) {
            for (int i = 0; i < m.smoothedBogeyOffsetsM.length; i++) {
                if (Math.abs(m.sample.bogeyOffsetsFromAnchorM().get(i) - m.smoothedBogeyOffsetsM[i]) >= 1e-5) {
                    m.poseDirty = true;
                    break;
                }
            }
        }
        return true;
    }

    /** Clears all session state (active trains, metadata, L0 region cache, edge index) on disconnect/logout. */
    public void clearSession() {
        activeTrains.clear();
        activeOwners = null;
        metas.clear();
        regions = new ClientTrackRegions(arcCacheCapacity, this::invalidateRemovedEdge);
        lastBatchTick = Long.MIN_VALUE;
        hasClockSync = false;
        estimatedServerTick = 0.0;
        ticksSinceLastBatch = 0.0;
    }

    public boolean isTrainUsingFallback(UUID trainId) {
        if (trainId == null) return false;
        ActiveTrainMotion m = activeTrains.get(trainId);
        return m != null && !m.sample.fallbackPoses().isEmpty();
    }

    public long trainServerSampleTick(UUID trainId) {
        if (trainId == null) return Long.MIN_VALUE;
        ActiveTrainMotion m = activeTrains.get(trainId);
        return m != null ? m.serverSampleTick : Long.MIN_VALUE;
    }

    public Optional<EdgeGeometry> cachedEdge(long edgeId) {
        return regions.cachedEdge(edgeId);
    }

    public int cachedEdgeCount() {
        return regions.count();
    }

    public Optional<TrainMetaMsg> trainMeta(UUID trainId) {
        return trainId == null ? Optional.empty() : Optional.ofNullable(metas.get(trainId));
    }

    public Set<UUID> activeTrainIds() {
        return Set.copyOf(activeTrains.keySet());
    }

    public boolean isTrainActive(UUID trainId) {
        return activeTrains.containsKey(trainId);
    }

    /** Resolve an active owner while pose data are missing. Composition can arrive before motion metadata. */
    public UUID activeCarriageOwner(UUID carriageId, UUID compositionTrain) {
        if (carriageId == null) return null;
        if (activeOwners == null) {
            activeOwners = new HashMap<>();
            for (UUID id : activeTrains.keySet()) {
                var meta = metas.get(id);
                if (meta == null) continue;
                for (var car : meta.carriages()) activeOwners.put(car.carriageId(), id);
            }
        }
        UUID owner = activeOwners.get(carriageId);
        if (compositionTrain != null && !compositionTrain.equals(owner) && activeTrains.containsKey(compositionTrain)) {
            // Two active metadata packets can briefly claim the same carriage during a split.
            var meta = metas.get(compositionTrain);
            if (meta == null) return compositionTrain;
            for (var car : meta.carriages()) {
                if (carriageId.equals(car.carriageId())) return compositionTrain;
            }
        }
        return owner;
    }

    // -------------------------------------------------------------------------
    // Internal motion advancement & rigid carriage pose reconstruction
    // -------------------------------------------------------------------------

    private static double snapDiscrepancyThreshold(double speedMps) {
        return Math.max(SNAP_DISCREPANCY_MIN_M, Math.abs(speedMps) * SNAP_DISCREPANCY_TIME_S);
    }

    private static double extrapolateServerAnchor(
            double serverAnchorDist, double speedMps, double accelMps2, double ageSec, double maxLen) {
        double accelT = MathClamp.clamp(ageSec, -MAX_ACCEL_EXTRAPOLATION_S, MAX_ACCEL_EXTRAPOLATION_S);
        return MathClamp.clamp(
                serverAnchorDist + speedMps * ageSec + 0.5 * accelMps2 * accelT * accelT,
                0.0,
                maxLen);
    }

    private double advanceAnchor(ActiveTrainMotion m, TrackRoute route, double dt) {
        double maxLen = route.length();
        if (m.sample.stopped()) {
            double target = MathClamp.clamp(m.serverAnchorRouteDistM, 0.0, maxLen);
            double diff = target - m.localAnchorRouteDistM;
            if (Math.abs(diff) < 1e-4 || Math.abs(diff) >= SNAP_DISCREPANCY_MIN_M) {
                m.localAnchorRouteDistM = target;
            } else {
                m.localAnchorRouteDistM = MathClamp.clamp(
                        m.localAnchorRouteDistM + STOPPED_CONVERGENCE_ALPHA * diff, 0.0, maxLen);
            }
            return 0.0;
        }

        double t1 = (hasClockSync && m.serverSampleTick != Long.MIN_VALUE)
                ? MathClamp.clamp((estimatedServerTick - m.serverSampleTick) * 0.05, MIN_SAMPLE_AGE_S, MAX_SAMPLE_AGE_S)
                : (m.serverSampleAgeSeconds + dt);
        double t0 = t1 - dt;
        m.serverSampleAgeSeconds = t1;

        double accelT0 = MathClamp.clamp(t0, -MAX_ACCEL_EXTRAPOLATION_S, MAX_ACCEL_EXTRAPOLATION_S);
        double accelT1 = MathClamp.clamp(t1, -MAX_ACCEL_EXTRAPOLATION_S, MAX_ACCEL_EXTRAPOLATION_S);
        double v0 = m.sample.speedMps() + m.sample.accelMps2() * accelT0;
        double v1 = m.sample.speedMps() + m.sample.accelMps2() * accelT1;

        double serverExtrap = extrapolateServerAnchor(m.serverAnchorRouteDistM, m.sample.speedMps(), m.sample.accelMps2(), t1, maxLen);
        double localStep = dt > 0.0 ? 0.5 * (v0 + v1) * dt : 0.0;
        double predicted = MathClamp.clamp(m.localAnchorRouteDistM + localStep, 0.0, maxLen);
        double err = serverExtrap - predicted;
        double snapThreshold = snapDiscrepancyThreshold(v1);
        if (Math.abs(err) >= snapThreshold) {
            m.localAnchorRouteDistM = serverExtrap;
        } else {
            double corr = MOVING_CONVERGENCE_ALPHA * err;
            double absStep = Math.abs(localStep);
            if (absStep > 1e-4) {
                double maxCorr = absStep * MAX_STEP_CORRECTION_RATIO;
                corr = MathClamp.clamp(corr, -maxCorr, maxCorr);
            }
            m.localAnchorRouteDistM = MathClamp.clamp(predicted + corr, 0.0, maxLen);
        }
        return v1;
    }

    // The wire order stays fixed even when a supporting seat follows its plate in the consist.
    private record SolveStep(CarriageMeta car, int offset) {}

    private static List<SolveStep> solveOrder(TrainMetaMsg meta) {
        int count = meta.carriages().size();
        SolveStep[] steps = new SolveStep[count];
        int offset = 0;
        for (int i = 0; i < count; i++) {
            CarriageMeta car = meta.carriages().get(i);
            steps[i] = new SolveStep(car, offset);
            offset += car.bogeys().size();
        }
        List<SolveStep> order = new ArrayList<>(count);
        byte[] state = new byte[count];
        for (int i = 0; i < count; i++) {
            if (!appendSupports(i, steps, state, order)) return List.of();
        }
        return order;
    }

    private static boolean appendSupports(int index, SolveStep[] steps, byte[] state, List<SolveStep> order) {
        if (state[index] == 2) return true;
        if (state[index] == 1) return false; // Invalid cycle, keep the last complete pose.
        state[index] = 1;
        for (var link : steps[index].car().plateLinks()) {
            if (!appendSupports(link.seatCarIndex(), steps, state, order)) return false;
        }
        state[index] = 2;
        order.add(steps[index]);
        return true;
    }

    private static PlateLink plateLink(CarriageMeta car, int mountIndex) {
        for (int i = 0; i < car.plateLinks().size(); i++) {
            PlateLink link = car.plateLinks().get(i);
            if (link.mountIndex() == mountIndex) return link;
        }
        return null;
    }

    private static TrackGeometry.Sample seatSample(PlateLink link, TrainMetaMsg meta, Map<UUID, ClientCarriagePose> poses) {
        CarriageMeta seat = meta.carriages().get(link.seatCarIndex());
        BodyPose owner = poses.get(seat.carriageId()).bodyPose();
        Vector pin = owner.transform(new Point3(link.seatX(), link.seatY(), link.seatZ()));
        Vector forward = owner.rotate(new Point3(0, 0, seat.reversed() ? 1 : -1));
        return new TrackGeometry.Sample(pin, forward, owner.rotate(new Point3(0, 1, 0)), 0);
    }

    private static Map<UUID, ClientCarriagePose> solveOnTrackTrain(
            TrainMetaMsg meta, ActiveTrainMotion m, TrackRoute route, double currentSpeedMps) {
        Map<UUID, ClientCarriagePose> out = new LinkedHashMap<>(meta.carriages().size() * 2);
        double maxLen = route.length();
        for (SolveStep step : m.solveOrder) {
            CarriageMeta car = step.car();
            List<BogeyMeta> bogeys = car.bogeys();
            List<TrackGeometry.Sample> samples = new ArrayList<>(bogeys.size());
            Map<UUID, ClientCarriagePose.BogeySample> bogeyMap = new LinkedHashMap<>(Math.max(4, bogeys.size() * 2));
            double tanSign = car.reversed() ? -1.0 : 1.0;

            double firstDistance = 0;
            for (int i = 0; i < bogeys.size(); i++) {
                BogeyMeta bm = bogeys.get(i);
                int idx = step.offset() + i;
                double target = m.sample.bogeyOffsetsFromAnchorM().get(idx);
                double previous = m.smoothedBogeyOffsetsM[idx];
                double diff = target - previous;
                double offsetM = Math.abs(diff) >= BOGEY_OFFSET_SNAP_M || Math.abs(diff) < 1e-5
                        ? target : previous + BOGEY_OFFSET_SMOOTH_ALPHA * diff;
                m.smoothedBogeyOffsetsM[idx] = offsetM;
                double s = MathClamp.clamp(m.localAnchorRouteDistM + offsetM, 0.0, maxLen);
                if (i == 0) firstDistance = s;
                PlateLink link = plateLink(car, i);
                TrackGeometry.Sample sample = link == null ? route.sample(s) : seatSample(link, meta, out);
                samples.add(sample);

                Point3 pos = new Point3(sample.position().x(), sample.position().y(), sample.position().z());
                Point3 tan = new Point3(
                        sample.tangent().x() * tanSign,
                        sample.tangent().y() * tanSign,
                        sample.tangent().z() * tanSign);
                Point3 up = new Point3(sample.normal().x(), sample.normal().y(), sample.normal().z());
                double wheelRpm = BogeyGeometry.wheelRpm(currentSpeedMps * tanSign, bm.wheelRadiusM());
                Point3 bodyMount = new Point3(bm.mountX(), bm.mountY(), bm.mountZ());
                bogeyMap.put(bm.bogeyId(), new ClientCarriagePose.BogeySample(
                        bm.bogeyId(), bm.modelId(), pos, tan, up, wheelRpm, bm.reversed(), bodyMount, s));
            }

            BodyPose bodyPose = solveBodyPose(car, samples, route, firstDistance);
            out.put(car.carriageId(), new ClientCarriagePose(
                    meta.trainId(), car.carriageId(), bodyPose, bogeyMap, currentSpeedMps, m.sample.derailStatus()));
        }
        return out;
    }

    /**
     * Exact rigid-body pose reconstruction matching {@code RigidCarriageSolver.shape} and
     * {@code TrainSimulationWorld.resolveEffectiveBodyPose} for both forward and 180-degree
     * reversed carriages, including superelevation/cant normals.
     */
    private static BodyPose solveBodyPose(CarriageMeta car, List<TrackGeometry.Sample> samples,
                                          TrackRoute route, double firstDistance) {
        List<BogeyMeta> bogeys = car.bogeys();
        if (bogeys.isEmpty() || samples.isEmpty()) {
            return new BodyPose(new Vector(0.0, 0.0, 0.0), 0.0, 0.0, 0.0);
        }
        if (bogeys.size() == 1) {
            var mount = bogeys.get(0);
            var sample = samples.get(0);
            Vector pivot = car.plateLinks().isEmpty() ? resolveTrackPivot(mount, sample, car.reversed()) : sample.position();
            if (Math.abs(car.seatSpan()) > VehicleConstraintSolver.POSITION_TOLERANCE) {
                Vector heading = VehicleConstraintSolver.seatTangent(route, car.seatSpan(),
                        runtimeTrackPivot(mount, car.reversed()), firstDistance, pivot, sample.tangent());
                sample = new TrackGeometry.Sample(sample.position(), heading, sample.normal(), 0);
            }
            return singleBogeyBodyPose(mount, sample, car.reversed(), pivot);
        }
        if (!car.plateLinks().isEmpty()) return attachedBodyPose(car, samples);

        // Canonical rear bogey has maximum mountZ (minimum offset = -mountZ); front has minimum mountZ.
        int rearIdx = 0;
        int frontIdx = 0;
        for (int i = 1; i < bogeys.size(); i++) {
            if (bogeys.get(i).mountZ() > bogeys.get(rearIdx).mountZ()) {
                rearIdx = i;
            }
            if (bogeys.get(i).mountZ() < bogeys.get(frontIdx).mountZ()) {
                frontIdx = i;
            }
        }
        if (rearIdx == frontIdx) {
            return singleBogeyBodyPose(bogeys.get(0), samples.get(0), car.reversed(),
                    resolveTrackPivot(bogeys.get(0), samples.get(0), car.reversed()));
        }

        BogeyMeta rear = bogeys.get(rearIdx);
        BogeyMeta front = bogeys.get(frontIdx);
        TrackGeometry.Sample sRear = samples.get(rearIdx);
        TrackGeometry.Sample sFront = samples.get(frontIdx);

        Vector pivotRear = resolveTrackPivot(rear, sRear, car.reversed());
        Vector pivotFront = resolveTrackPivot(front, sFront, car.reversed());

        Point3 pRear = new Point3(rear.mountX(), rear.mountY(), rear.mountZ());
        Point3 pFront = new Point3(front.mountX(), front.mountY(), front.mountZ());
        Vector localChord = new Vector(
                pFront.x() - pRear.x(),
                pFront.y() - pRear.y(),
                pFront.z() - pRear.z());
        Vector worldChord = pivotFront.subtract(pivotRear);
        if (length(localChord) < 1e-9 || length(worldChord) < 1e-9) {
            return singleBogeyBodyPose(rear, sRear, car.reversed(), pivotRear);
        }

        BodyPose rotation = chordRotation(localChord, worldChord, add(sRear.normal(), sFront.normal()));
        Vector midAttachment = add(pivotRear, pivotFront).scale(0.5);
        Point3 midBodyPoint = new Point3(
                (pRear.x() + pFront.x()) * 0.5,
                (pRear.y() + pFront.y()) * 0.5,
                (pRear.z() + pFront.z()) * 0.5);
        return new BodyPose(
                midAttachment.subtract(rotation.rotate(midBodyPoint)),
                rotation.yaw(), rotation.pitch(), rotation.roll());
    }

    private static BodyPose attachedBodyPose(CarriageMeta car, List<TrackGeometry.Sample> samples) {
        int first = car.plateLinks().get(0).mountIndex();
        BogeyMeta plate = car.bogeys().get(first);
        var seat = samples.get(first);
        int other;
        Vector target;
        if (car.plateLinks().size() == 2) {
            other = car.plateLinks().get(1).mountIndex();
            target = samples.get(other).position();
        } else {
            // Match the server's farthest independent support.
            other = first == 0 ? 1 : 0;
            for (int i = 0; i < car.bogeys().size(); i++) {
                if (Math.abs(car.bogeys().get(i).mountZ() - plate.mountZ())
                        > Math.abs(car.bogeys().get(other).mountZ() - plate.mountZ())) other = i;
            }
            target = resolveTrackPivot(car.bogeys().get(other), samples.get(other), car.reversed());
        }
        BogeyMeta end = car.bogeys().get(other);
        Vector local = new Vector(end.mountX() - plate.mountX(), end.mountY() - plate.mountY(), end.mountZ() - plate.mountZ());
        Vector chord = target.subtract(seat.position());
        if (length(local) < 1e-9 || length(chord) < 1e-9) {
            return singleBogeyBodyPose(plate, seat, car.reversed(), seat.position());
        }
        BodyPose rotation = chordRotation(local, chord, add(seat.normal(), samples.get(other).normal()));
        Point3 mount = new Point3(plate.mountX(), plate.mountY(), plate.mountZ());
        return new BodyPose(seat.position().subtract(rotation.rotate(mount)),
                rotation.yaw(), rotation.pitch(), rotation.roll());
    }

    private static BodyPose chordRotation(Vector localChord, Vector worldChord, Vector avgNormal) {
        Vector localForward = localChord.normalized();
        Vector localUp = perpendicular(new Vector(0.0, 1.0, 0.0), localForward);
        Vector localRight = cross(localForward, localUp);
        Vector forward = worldChord.normalized();
        Vector up = perpendicular(avgNormal, forward);
        Vector right = cross(forward, up);
        Vector y = add(add(right.scale(localRight.y()), up.scale(localUp.y())), forward.scale(localForward.y()));
        Vector z = add(add(right.scale(localRight.z()), up.scale(localUp.z())), forward.scale(localForward.z()));
        Vector x = add(add(right.scale(localRight.x()), up.scale(localUp.x())), forward.scale(localForward.x()));
        return new BodyPose(new Vector(0.0, 0.0, 0.0), Math.atan2(z.x(), z.z()),
                Math.asin(MathClamp.clamp(-z.y(), -1.0, 1.0)), Math.atan2(x.y(), y.y()));
    }

    private static BodyPose singleBogeyBodyPose(BogeyMeta bm, TrackGeometry.Sample sample, boolean carReversed,
                                                Vector pivot) {
        BodyPose trackFrame = VehicleConstraintSolver.trackFrame(sample);
        BodyPose frame = carReversed
                ? new BodyPose(trackFrame.position(), trackFrame.yaw() + Math.PI, -trackFrame.pitch(), -trackFrame.roll())
                : trackFrame;
        Point3 mount = new Point3(bm.mountX(), bm.mountY(), bm.mountZ());
        Vector bodyPos = pivot.subtract(frame.rotate(mount));
        return new BodyPose(bodyPos, frame.yaw(), frame.pitch(), frame.roll());
    }

    /**
     * Evaluates the world-space rail attachment pivot {@code trackFrame.transform(runtimeTrackPivot)},
     * matching {@code RigidCarriageSolver.rail} and {@code TrainSimulationWorld.reversedForRuntime}.
     */
    private static Vector resolveTrackPivot(BogeyMeta bm, TrackGeometry.Sample sample, boolean carReversed) {
        return VehicleConstraintSolver.trackFrame(sample).transform(runtimeTrackPivot(bm, carReversed));
    }

    private static Point3 runtimeTrackPivot(BogeyMeta bm, boolean carReversed) {
        return carReversed
                ? new Point3(-bm.trackPivotX(), bm.trackPivotY(), -bm.trackPivotZ())
                : new Point3(bm.trackPivotX(), bm.trackPivotY(), bm.trackPivotZ());
    }

    private static Map<UUID, ClientCarriagePose> reconstructFallbackPoses(TrainMetaMsg meta, ActiveTrainMotion m) {
        Map<UUID, CarriageMeta> carMetaById = new HashMap<>(meta.carriages().size() * 2);
        for (CarriageMeta cm : meta.carriages()) {
            carMetaById.put(cm.carriageId(), cm);
        }
        Map<UUID, ClientCarriagePose> out = new LinkedHashMap<>(m.sample.fallbackPoses().size() * 2);
        for (FallbackCarriagePose fbCar : m.sample.fallbackPoses()) {
            CarriageMeta cm = carMetaById.get(fbCar.carriageId());
            Map<UUID, BogeyMeta> bogeyMetaById = new HashMap<>();
            if (cm != null) {
                for (BogeyMeta bm : cm.bogeys()) {
                    bogeyMetaById.put(bm.bogeyId(), bm);
                }
            }
            Map<UUID, ClientCarriagePose.BogeySample> bogeyMap = new LinkedHashMap<>(Math.max(4, fbCar.bogeys().size() * 2));
            for (FallbackBogeyPose fbBogey : fbCar.bogeys()) {
                BogeyMeta bm = bogeyMetaById.get(fbBogey.bogeyId());
                String modelId = bm != null ? bm.modelId() : "hexie:dt206";
                boolean reversed = bm != null && bm.reversed();
                Point3 mount = bm != null
                        ? new Point3(bm.mountX(), bm.mountY(), bm.mountZ())
                        : new Point3(0.0, 0.0, 0.0);
                bogeyMap.put(fbBogey.bogeyId(), new ClientCarriagePose.BogeySample(
                        fbBogey.bogeyId(),
                        modelId,
                        new Point3(fbBogey.posX(), fbBogey.posY(), fbBogey.posZ()),
                        new Point3(fbBogey.tanX(), fbBogey.tanY(), fbBogey.tanZ()),
                        new Point3(fbBogey.upX(), fbBogey.upY(), fbBogey.upZ()),
                        fbBogey.wheelRpm(),
                        reversed,
                        mount));
            }
            BodyPose bp = new BodyPose(
                    new Vector(fbCar.posX(), fbCar.posY(), fbCar.posZ()),
                    fbCar.yaw(), fbCar.pitch(), fbCar.roll());
            out.put(fbCar.carriageId(), new ClientCarriagePose(
                    meta.trainId(), fbCar.carriageId(), bp, bogeyMap, m.sample.speedMps(), m.sample.derailStatus()));
        }
        return out;
    }

    private void invalidateRemovedEdge(String dimension, long edgeId) {
        for (var train : activeTrains.values()) {
            if (train.cachedRoute == null || !train.cachedRoute.dimension.equals(dimension)) continue;
            for (var edge : train.routeEdges) {
                if (edge.edgeId() != edgeId) continue;
                train.cachedRoute = null;
                train.anchorRoute = null;
                train.poseDirty = true;
                train.alignToLastPose = true;
                break;
            }
        }
    }

    // Project the last displayed bogey back onto the confirmed track. Keep only
    // a small along-track correction; a different line or a relocation must snap.
    private static void alignToPlayedBogey(ActiveTrainMotion m, TrainMetaMsg meta, TrackRoute route) {
        int index = 0;
        for (var car : meta.carriages()) {
            var previous = m.lastSolvedPoses.get(car.carriageId());
            for (int i = 0; i < car.bogeys().size(); i++) {
                double offset = m.sample.bogeyOffsetsFromAnchorM().get(index++);
                if (previous == null || plateLink(car, i) != null) continue;
                var bogey = car.bogeys().get(i);
                var sample = previous.bogeys().get(bogey.bogeyId());
                if (sample == null) continue;
                double anchor = m.localAnchorRouteDistM;
                double s = MathClamp.clamp(anchor + offset, 0, route.length());
                var reference = route.sample(s);
                var p = sample.position();
                var u = reference.position();
                var v = reference.tangent();
                double along = (p.x()-u.x())*v.x() + (p.y()-u.y())*v.y() + (p.z()-u.z())*v.z();
                if (Math.abs(along) >= snapDiscrepancyThreshold(m.sample.speedMps())) return;
                var projected = route.sample(MathClamp.clamp(s + along, 0, route.length())).position();
                double dx = projected.x()-p.x(), dy = projected.y()-p.y(), dz = projected.z()-p.z();
                if (dx*dx + dy*dy + dz*dz <= 1.0) {
                    m.localAnchorRouteDistM = MathClamp.clamp(anchor + along, 0, route.length());
                }
                return;
            }
        }
    }

    private TrackRoute ensureRoute(ActiveTrainMotion m, TrainMetaMsg meta) {
        var resolved = regions.resolve(meta.dimensionId(), m.sample.routeRevision(), m.routeEdges, m.cachedRoute);
        if (resolved == null) return null;
        m.cachedRoute = resolved;
        return resolved.track;
    }

    private static boolean resolveAnchor(ActiveTrainMotion m, TrackRoute route, boolean sameWindow) {
        if (m.anchorRoute == route) return true;
        var entry = m.sample;
        var server = locateAnchorOnRoute(route, m.routeEdges, entry.anchorEdgeId(), entry.anchorForward(),
                entry.anchorEdgeDistM(), entry.bogeyOffsetsFromAnchorM(),
                sameWindow && m.hasLocalAnchor ? m.localAnchorRouteDistM : Double.NaN);
        if (server == null) return false;
        m.serverAnchorRouteDistM = server;
        m.anchorRoute = route;
        return true;
    }

    private static Double locateAnchorOnRoute(
            TrackRoute route,
            List<RouteEdgeRef> edges,
            long anchorEdgeId,
            boolean anchorForward,
            double anchorEdgeDistM,
            List<Float> bogeyOffsets,
            double preferredDistM) {
        double minOff = 0.0;
        double maxOff = 0.0;
        if (bogeyOffsets != null && !bogeyOffsets.isEmpty()) {
            for (int i = 0, n = bogeyOffsets.size(); i < n; i++) {
                double o = bogeyOffsets.get(i);
                if (o < minOff) minOff = o;
                if (o > maxOff) maxOff = o;
            }
        }
        double routeLen = route.length();
        double targetRef = Double.isFinite(preferredDistM) ? preferredDistM : (routeLen * 0.5);
        int bestIdx = -1;
        double bestDist = 0.0;
        boolean bestExactDir = false;
        boolean bestFitsBogeys = false;
        double bestScore = Double.POSITIVE_INFINITY;

        int segCount = Math.min(edges.size(), route.segmentCount());
        for (int i = 0; i < segCount; i++) {
            RouteEdgeRef ref = edges.get(i);
            if (ref.edgeId() != anchorEdgeId) continue;
            boolean exactDir = (ref.forward() == anchorForward);
            double segLen = route.segmentLength(i);
            double clampedLocal = MathClamp.clamp(anchorEdgeDistM, 0.0, segLen);
            if (!exactDir) clampedLocal = segLen - clampedLocal;
            double candDist = MathClamp.clamp(route.segmentStart(i) + clampedLocal, 0.0, routeLen);
            boolean fitsBogeys = (candDist + minOff >= -0.25) && (candDist + maxOff <= routeLen + 0.25);
            double score = Math.abs(candDist - targetRef);

            boolean better = false;
            if (bestIdx < 0) {
                better = true;
            } else if (exactDir != bestExactDir) {
                better = exactDir;
            } else if (fitsBogeys != bestFitsBogeys) {
                better = fitsBogeys;
            } else if (score < bestScore) {
                better = true;
            }
            if (better) {
                bestIdx = i;
                bestDist = candDist;
                bestExactDir = exactDir;
                bestFitsBogeys = fitsBogeys;
                bestScore = score;
            }
        }
        return bestIdx >= 0 ? bestDist : null;
    }

    private static int countBogeys(TrainMetaMsg meta) {
        int total = 0;
        for (CarriageMeta cm : meta.carriages()) {
            total += cm.bogeys().size();
        }
        return total;
    }

    private static Vector add(Vector a, Vector b) {
        return new Vector(a.x() + b.x(), a.y() + b.y(), a.z() + b.z());
    }

    private static double length(Vector v) {
        return Math.sqrt(v.dot(v));
    }

    private static Vector cross(Vector a, Vector b) {
        return new Vector(
                a.y() * b.z() - a.z() * b.y(),
                a.z() * b.x() - a.x() * b.z(),
                a.x() * b.y() - a.y() * b.x());
    }

    private static Vector perpendicular(Vector up, Vector forward) {
        Vector perp = up.subtract(forward.scale(up.dot(forward)));
        if (length(perp) < 1e-12) {
            Vector fallback = Math.abs(forward.y()) < 0.9
                    ? new Vector(0.0, 1.0, 0.0)
                    : new Vector(1.0, 0.0, 0.0);
            perp = fallback.subtract(forward.scale(fallback.dot(forward)));
        }
        return perp.normalized();
    }
}
