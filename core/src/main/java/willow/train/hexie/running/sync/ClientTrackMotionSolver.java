package willow.train.hexie.running.sync;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.sync.CarriagePoseInterpolation;
import willow.train.hexie.consist.sync.ConsistSyncProtocol;
import willow.train.hexie.consist.sync.RegionSync;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.runtime.TrainSimulationWorld;
import willow.train.hexie.running.runtime.TrainSimulationWorld.ClientCarriagePose;
import willow.train.hexie.running.sync.TrainMotionProtocol.BogeyMeta;
import willow.train.hexie.running.sync.TrainMotionProtocol.CarriageMeta;
import willow.train.hexie.running.sync.TrainMotionProtocol.FallbackBogeyPose;
import willow.train.hexie.running.sync.TrainMotionProtocol.FallbackCarriagePose;
import willow.train.hexie.running.sync.TrainMotionProtocol.RouteEdgeRef;
import willow.train.hexie.running.sync.TrainMotionProtocol.TrainMetaMsg;
import willow.train.hexie.running.sync.TrainMotionProtocol.TrainMotionBatchMsg;
import willow.train.hexie.running.sync.TrainMotionProtocol.TrainMotionEntry;
import willow.train.hexie.track.engine.ArcLengthTable;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.RegionKey;
import willow.train.hexie.track.engine.RegionSnapshot;
import willow.train.hexie.track.graph.GraphTrackGeometry;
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
        long metaRevision;
        DerailState.Status derailStatus = DerailState.Status.ON_TRACK;
        boolean onTrack;
        boolean stopped = true;
        double speedMps;
        double accelMps2;
        long anchorEdgeId;
        boolean anchorForward = true;
        double anchorEdgeDistM;
        int routeRevision;
        List<RouteEdgeRef> routeEdges = List.of();
        List<Float> bogeyOffsetsFromAnchorM = List.of();
        double[] smoothedBogeyOffsetsM;
        List<FallbackCarriagePose> fallbackPoses = List.of();

        TrackRoute cachedRoute;
        int cachedRouteRevision = Integer.MIN_VALUE;
        long[] cachedEdgeRevs;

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
        int waitingMetaTicks;

        void publish(Map<UUID, ClientCarriagePose> solved) {
            previousSolvedPoses = lastSolvedPoses;
            lastSolvedPoses = solved;
        }

        ActiveTrainMotion(UUID trainId) {
            this.trainId = trainId;
        }
    }

    private RegionSync.Cache regionCache = new RegionSync.Cache();
    private final Map<RegionKey, Set<Long>> regionEdges = new HashMap<>();
    private final Map<Long, EdgeGeometry> edgeCache = new HashMap<>();
    private final ArcLengthTable.Cache arcCache;
    private final Map<UUID, TrainMetaMsg> metas = new LinkedHashMap<>();
    private final Map<UUID, ActiveTrainMotion> activeTrains = new LinkedHashMap<>();
    private long lastBatchTick = Long.MIN_VALUE;
    private boolean hasClockSync;
    private double estimatedServerTick;
    private double ticksSinceLastBatch;

    public ClientTrackMotionSolver() {
        this(DEFAULT_ARC_CACHE_CAPACITY);
    }

    public ClientTrackMotionSolver(int arcCacheCapacity) {
        this.arcCache = new ArcLengthTable.Cache(arcCacheCapacity);
    }

    /**
     * Applies an incoming Channel 1 {@link ConsistSyncProtocol.RegionMsg} to the client L0 region
     * cache and O(1) edge index. Returns a {@link RegionKey} requesting {@code GET_REGION} recovery
     * if a {@link ConsistSyncProtocol.RegionMsg.Delta} encounters a missing page or revision gap.
     */
    public Optional<RegionKey> onRegionMsg(ConsistSyncProtocol.RegionMsg msg) {
        Objects.requireNonNull(msg, "msg");
        var complete = regionCache.assemble(msg);
        if (complete.isEmpty()) return Optional.empty();
        var resolved = regionCache.resolveReferences(complete.get());
        if (resolved.isEmpty()) return Optional.of(msg.key());
        msg = resolved.get();
        if (msg instanceof ConsistSyncProtocol.RegionMsg.Snapshot s) {
            RegionKey key = s.page().page().key();
            if (s.subscribe()) {
                regionCache.subscribe(key);
            }
            regionCache.receive(s.page());
            RegionSnapshot activeSnap = regionCache.page(key).orElse(null);
            if (activeSnap != null) {
                replaceRegionEdges(key, activeSnap.edges());
            }
            return Optional.empty();
        }
        if (msg instanceof ConsistSyncProtocol.RegionMsg.Delta d) {
            RegionKey key = d.key();
            RegionSnapshot before = regionCache.page(key).orElse(null);
            Optional<RegionKey> missing = regionCache.receive(d.patch());
            if (missing.isPresent()) {
                return missing;
            }
            RegionSnapshot activeSnap = regionCache.page(key).orElse(null);
            if (activeSnap != null && activeSnap != before) {
                Set<Long> owned = regionEdges.computeIfAbsent(key, ignored -> new HashSet<>());
                for (long removedId : d.patch().removed()) {
                    owned.remove(removedId);
                    if (!isEdgeInAnyRegion(removedId)) {
                        edgeCache.remove(removedId);
                        invalidateRemovedEdge(removedId);
                    }
                }
                for (Map.Entry<Long, EdgeGeometry> e : d.patch().changed().entrySet()) {
                    owned.add(e.getKey());
                    EdgeGeometry current = edgeCache.get(e.getKey());
                    if (current == null || current.geometryRevision() <= e.getValue().geometryRevision()) {
                        edgeCache.put(e.getKey(), e.getValue());
                    }
                }
            }
            return Optional.empty();
        }
        if (msg instanceof ConsistSyncProtocol.RegionMsg.Leave l) {
            RegionKey key = l.key();
            regionCache.unsubscribe(key);
            Set<Long> owned = regionEdges.remove(key);
            if (owned != null) {
                for (long edgeId : owned) {
                    if (!isEdgeInAnyRegion(edgeId)) {
                        edgeCache.remove(edgeId);
                    }
                }
            }
            return Optional.empty();
        }
        return Optional.empty();
    }

    /** Installs or updates static metadata for one train consist. */
    public void onTrainMeta(TrainMetaMsg msg) {
        Objects.requireNonNull(msg, "msg");
        TrainMetaMsg prev = metas.get(msg.trainId());
        if (prev == null || msg.metaRevision() > prev.metaRevision()) {
            metas.put(msg.trainId(), msg);
            ActiveTrainMotion active = activeTrains.get(msg.trainId());
            if (active != null) {
                // Metadata and motion are separate packets. Keep the last published
                // frame until the matching motion and track data can replace it.
                active.poseDirty = true;
                if (active.metaRevision == msg.metaRevision() && !active.fallbackPoses.isEmpty()) {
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
        lastBatchTick = batchTick;
        if (!hasClockSync || ticksSinceLastBatch >= CLOCK_RESYNC_TICKS) {
            estimatedServerTick = batchTick;
            hasClockSync = true;
        } else {
            double clockErr = batchTick - estimatedServerTick;
            if (Math.abs(clockErr) > CLOCK_RESYNC_TICKS) {
                estimatedServerTick = batchTick;
            } else if (clockErr > 0.5) {
                // Causality: the server has provably reached at least batchTick; never lag >0.5 ticks
                // behind batchTick (which previously produced negative sample ages and high-speed pull-backs).
                estimatedServerTick = batchTick;
            } else if (clockErr < -CLOCK_AHEAD_DEADBAND_TICKS) {
                estimatedServerTick += clockErr * CLOCK_AHEAD_TRIM_GAIN;
            } else {
                estimatedServerTick += clockErr * CLOCK_DRIFT_GAIN;
            }
        }
        ticksSinceLastBatch = 0.0;
        for (UUID removed : batch.removedTrainIds()) {
            activeTrains.remove(removed);
            metas.remove(removed);
        }
        for (TrainMotionEntry entry : batch.updatedTrains()) {
            ActiveTrainMotion m = activeTrains.computeIfAbsent(entry.trainId(), ActiveTrainMotion::new);

            // Preserve old local anchor as edge-relative coordinate if route edges are changing
            boolean hadRouteBefore = m.hasLocalAnchor && m.cachedRoute != null && !m.routeEdges.isEmpty();
            double prevLocalDeltaFromServer = m.hasLocalAnchor
                    ? (m.localAnchorRouteDistM - m.serverAnchorRouteDistM)
                    : 0.0;
            double prevLocalRouteDist = m.localAnchorRouteDistM;
            long prevLocalEdgeId = 0L;
            boolean prevLocalForward = true;
            double prevLocalEdgeDist = 0.0;
            if (hadRouteBefore) {
                double clampedPrev = MathClamp.clamp(
                        m.localAnchorRouteDistM, m.cachedRoute.minimumDistance(), m.cachedRoute.maximumDistance());
                TrackRoute.Location loc = m.cachedRoute.locate(clampedPrev);
                int segIdx = loc.segmentIndex();
                if (segIdx >= 0 && segIdx < m.routeEdges.size()) {
                    RouteEdgeRef ref = m.routeEdges.get(segIdx);
                    prevLocalEdgeId = ref.edgeId();
                    prevLocalForward = ref.forward();
                    prevLocalEdgeDist = MathClamp.clamp(
                            clampedPrev - m.cachedRoute.segmentStart(segIdx),
                            0.0,
                            m.cachedRoute.segmentLength(segIdx));
                } else {
                    hadRouteBefore = false;
                }
            }

            boolean routeEdgesReplaced = !entry.routeEdges().isEmpty() && !entry.routeEdges().equals(m.routeEdges);
            if (routeEdgesReplaced) {
                m.routeEdges = entry.routeEdges();
                m.cachedRoute = null;
                m.cachedEdgeRevs = null;
            }

            boolean metaRevisionChanged = m.hasLocalAnchor && entry.metaRevision() != m.metaRevision;
            m.metaRevision = entry.metaRevision();
            m.derailStatus = entry.derailStatus();
            m.onTrack = entry.onTrack();
            m.stopped = entry.stopped();
            m.speedMps = entry.speedMps();
            m.accelMps2 = entry.accelMps2();
            m.anchorEdgeId = entry.anchorEdgeId();
            m.anchorForward = entry.anchorForward();
            m.anchorEdgeDistM = entry.anchorEdgeDistM();
            m.routeRevision = entry.routeRevision();
            m.bogeyOffsetsFromAnchorM = entry.bogeyOffsetsFromAnchorM();
            if (metaRevisionChanged || m.smoothedBogeyOffsetsM == null
                    || m.smoothedBogeyOffsetsM.length != m.bogeyOffsetsFromAnchorM.size()) {
                m.smoothedBogeyOffsetsM = new double[m.bogeyOffsetsFromAnchorM.size()];
                for (int i = 0; i < m.bogeyOffsetsFromAnchorM.size(); i++) {
                    m.smoothedBogeyOffsetsM[i] = m.bogeyOffsetsFromAnchorM.get(i);
                }
            }
            m.fallbackPoses = entry.fallbackPoses();
            m.serverSampleTick = batchTick;
            double initialAgeSec = MathClamp.clamp((estimatedServerTick - batchTick) * 0.05, MIN_SAMPLE_AGE_S, 0.50);
            m.serverSampleAgeSeconds = initialAgeSec;
            m.poseDirty = true;

            if (!m.fallbackPoses.isEmpty()) {
                TrainMetaMsg meta = metas.get(m.trainId);
                if (meta != null && meta.metaRevision() == m.metaRevision) queueFallback(meta, m);
                continue;
            }
            if (!m.onTrack) continue;
            if (m.fallback != null) {
                m.alignToLastPose = true;
                m.hasLocalAnchor = false;
            }

            TrackRoute route = ensureRoute(m);
            if (route != null) {
                Double serverS = locateAnchorOnRoute(route, m.routeEdges,
                        m.anchorEdgeId, m.anchorForward, m.anchorEdgeDistM,
                        m.bogeyOffsetsFromAnchorM,
                        (!routeEdgesReplaced && m.hasLocalAnchor) ? prevLocalRouteDist : Double.NaN);
                if (serverS != null) {
                    m.serverAnchorRouteDistM = serverS;
                    double extrapArrival = m.stopped
                            ? MathClamp.clamp(serverS, 0.0, route.length())
                            : extrapolateServerAnchor(serverS, m.speedMps, m.accelMps2, initialAgeSec, route.length());
                    if (!m.hasLocalAnchor) {
                        m.localAnchorRouteDistM = extrapArrival;
                        m.hasLocalAnchor = true;
                    } else {
                        double localS = m.localAnchorRouteDistM;
                        if (routeEdgesReplaced && hadRouteBefore) {
                            Double remapped = locateAnchorOnRoute(route, m.routeEdges,
                                    prevLocalEdgeId, prevLocalForward, prevLocalEdgeDist,
                                    List.of(), serverS);
                            if (remapped != null) {
                                localS = remapped;
                            } else {
                                // Edge was just trimmed behind the consist: preserve continuous offset relative to serverS
                                double shifted = serverS + prevLocalDeltaFromServer;
                                localS = (shifted >= 0.0 && shifted <= route.length()) ? shifted : extrapArrival;
                            }
                        }
                        double snapThreshold = snapDiscrepancyThreshold(m.speedMps);
                        if (Math.abs(extrapArrival - localS) >= snapThreshold) {
                            m.localAnchorRouteDistM = extrapArrival;
                        } else {
                            m.localAnchorRouteDistM = localS;
                        }
                    }
                }
            }
        }
        return true;
    }

    private static void queueFallback(TrainMetaMsg meta, ActiveTrainMotion m) {
        if (m.fallback == null) m.fallback = new FallbackPoseBuffer();
        boolean onTrack = m.onTrack && m.derailStatus == DerailState.Status.ON_TRACK;
        m.fallback.offer(m.serverSampleTick, m.stopped, onTrack, reconstructFallbackPoses(meta, m),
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
        if (meta.metaRevision() != m.metaRevision) {
            if (m.solvedMeta == null || m.solvedMeta.metaRevision() != m.metaRevision
                    || ++m.waitingMetaTicks > CarriagePoseInterpolation.BUFFER_TICKS) return false;
            meta = m.solvedMeta;
        } else {
            m.waitingMetaTicks = 0;
        }
        if (!m.fallbackPoses.isEmpty()) {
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

        if (m.onTrack && m.stopped && !m.poseDirty && !m.lastSolvedPoses.isEmpty()) return true;
        if (!m.onTrack || countBogeys(meta) != m.bogeyOffsetsFromAnchorM.size()) {
            m.alignToLastPose = true;
            return false;
        }
        TrackRoute route = ensureRoute(m);
        if (route == null) {
            // Only an unchanged route can bridge a temporary subscription gap.
            if (m.cachedRoute == null || m.cachedRouteRevision != m.routeRevision
                    || m.missingRouteTicks >= CarriagePoseInterpolation.BUFFER_TICKS || !safeCachedRoute(m)) {
                m.alignToLastPose = true;
                return false;
            }
            route = m.cachedRoute;
            m.missingRouteTicks++;
        } else {
            m.missingRouteTicks = 0;
        }
        Double serverS = locateAnchorOnRoute(route, m.routeEdges, m.anchorEdgeId,
                m.anchorForward, m.anchorEdgeDistM, m.bogeyOffsetsFromAnchorM,
                m.hasLocalAnchor ? m.localAnchorRouteDistM : Double.NaN);
        if (serverS == null) {
            m.alignToLastPose = true;
            return false;
        }
        m.serverAnchorRouteDistM = serverS;
        if (!m.hasLocalAnchor) {
            m.localAnchorRouteDistM = serverS;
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
        m.poseDirty = !m.stopped || Math.abs(MathClamp.clamp(serverS, 0.0, route.length())
                - m.localAnchorRouteDistM) >= 1e-4;
        if (!m.poseDirty && m.smoothedBogeyOffsetsM != null) {
            for (int i = 0; i < m.smoothedBogeyOffsetsM.length; i++) {
                if (Math.abs(m.bogeyOffsetsFromAnchorM.get(i) - m.smoothedBogeyOffsetsM[i]) >= 1e-5) {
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
        metas.clear();
        edgeCache.clear();
        regionEdges.clear();
        regionCache = new RegionSync.Cache();
        lastBatchTick = Long.MIN_VALUE;
        hasClockSync = false;
        estimatedServerTick = 0.0;
        ticksSinceLastBatch = 0.0;
    }

    public boolean isTrainUsingFallback(UUID trainId) {
        if (trainId == null) return false;
        ActiveTrainMotion m = activeTrains.get(trainId);
        return m != null && !m.fallbackPoses.isEmpty();
    }

    public long trainServerSampleTick(UUID trainId) {
        if (trainId == null) return Long.MIN_VALUE;
        ActiveTrainMotion m = activeTrains.get(trainId);
        return m != null ? m.serverSampleTick : Long.MIN_VALUE;
    }

    public Optional<EdgeGeometry> cachedEdge(long edgeId) {
        return Optional.ofNullable(edgeCache.get(edgeId));
    }

    public int cachedEdgeCount() {
        return edgeCache.size();
    }

    public Optional<TrainMetaMsg> trainMeta(UUID trainId) {
        return trainId == null ? Optional.empty() : Optional.ofNullable(metas.get(trainId));
    }

    public Set<UUID> activeTrainIds() {
        return Set.copyOf(activeTrains.keySet());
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
        if (m.stopped) {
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
        double v0 = m.speedMps + m.accelMps2 * accelT0;
        double v1 = m.speedMps + m.accelMps2 * accelT1;

        double serverExtrap = extrapolateServerAnchor(m.serverAnchorRouteDistM, m.speedMps, m.accelMps2, t1, maxLen);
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

    private static Map<UUID, ClientCarriagePose> solveOnTrackTrain(
            TrainMetaMsg meta, ActiveTrainMotion m, TrackRoute route, double currentSpeedMps) {
        Map<UUID, ClientCarriagePose> out = new LinkedHashMap<>(meta.carriages().size() * 2);
        double maxLen = route.length();
        int flatOffsetIdx = 0;

        for (CarriageMeta car : meta.carriages()) {
            List<BogeyMeta> bogeys = car.bogeys();
            List<TrackGeometry.Sample> samples = new ArrayList<>(bogeys.size());
            Map<UUID, ClientCarriagePose.BogeySample> bogeyMap = new LinkedHashMap<>(Math.max(4, bogeys.size() * 2));
            double tanSign = car.reversed() ? -1.0 : 1.0;

            for (BogeyMeta bm : bogeys) {
                int idx = flatOffsetIdx++;
                double targetOffsetM = m.bogeyOffsetsFromAnchorM.get(idx);
                double offsetM = targetOffsetM;
                if (m.smoothedBogeyOffsetsM != null && idx < m.smoothedBogeyOffsetsM.length) {
                    double prevOff = m.smoothedBogeyOffsetsM[idx];
                    double diff = targetOffsetM - prevOff;
                    if (Math.abs(diff) >= BOGEY_OFFSET_SNAP_M || Math.abs(diff) < 1e-5) {
                        offsetM = targetOffsetM;
                    } else {
                        offsetM = prevOff + BOGEY_OFFSET_SMOOTH_ALPHA * diff;
                    }
                    m.smoothedBogeyOffsetsM[idx] = offsetM;
                }
                double s = MathClamp.clamp(m.localAnchorRouteDistM + offsetM, 0.0, maxLen);
                TrackGeometry.Sample sample = route.sample(s);
                samples.add(sample);

                Point3 pos = new Point3(sample.position().x(), sample.position().y(), sample.position().z());
                Point3 tan = new Point3(
                        sample.tangent().x() * tanSign,
                        sample.tangent().y() * tanSign,
                        sample.tangent().z() * tanSign);
                Point3 up = new Point3(sample.normal().x(), sample.normal().y(), sample.normal().z());
                double wheelRpm = (currentSpeedMps * tanSign) * 60.0 / (2.0 * Math.PI * bm.wheelRadiusM());
                Point3 bodyMount = new Point3(bm.mountX(), bm.mountY(), bm.mountZ());
                bogeyMap.put(bm.bogeyId(), new ClientCarriagePose.BogeySample(
                        bm.bogeyId(), bm.modelId(), pos, tan, up, wheelRpm, bm.reversed(), bodyMount, s));
            }

            BodyPose bodyPose = solveBodyPose(car, samples);
            out.put(car.carriageId(), new ClientCarriagePose(
                    meta.trainId(), car.carriageId(), bodyPose, bogeyMap, currentSpeedMps, m.derailStatus));
        }
        return out;
    }

    /**
     * Exact rigid-body pose reconstruction matching {@code RigidCarriageSolver.shape} and
     * {@code TrainSimulationWorld.resolveEffectiveBodyPose} for both forward and 180-degree
     * reversed carriages, including superelevation/cant normals.
     */
    private static BodyPose solveBodyPose(CarriageMeta car, List<TrackGeometry.Sample> samples) {
        List<BogeyMeta> bogeys = car.bogeys();
        if (bogeys.isEmpty() || samples.isEmpty()) {
            return new BodyPose(new Vector(0.0, 0.0, 0.0), 0.0, 0.0, 0.0);
        }
        if (bogeys.size() == 1) {
            return singleBogeyBodyPose(bogeys.get(0), samples.get(0), car.reversed());
        }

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
            return singleBogeyBodyPose(bogeys.get(0), samples.get(0), car.reversed());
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
            return singleBogeyBodyPose(rear, sRear, car.reversed());
        }

        Vector localForward = localChord.normalized();
        Vector localUp = perpendicular(new Vector(0.0, 1.0, 0.0), localForward);
        Vector localRight = cross(localForward, localUp);

        Vector forward = worldChord.normalized();
        Vector avgNormal = add(sRear.normal(), sFront.normal());
        Vector up = perpendicular(avgNormal, forward);
        Vector right = cross(forward, up);

        Vector y = add(add(right.scale(localRight.y()), up.scale(localUp.y())), forward.scale(localForward.y()));
        Vector z = add(add(right.scale(localRight.z()), up.scale(localUp.z())), forward.scale(localForward.z()));
        Vector x = add(add(right.scale(localRight.x()), up.scale(localUp.x())), forward.scale(localForward.x()));

        BodyPose rotation = new BodyPose(
                new Vector(0.0, 0.0, 0.0),
                Math.atan2(z.x(), z.z()),
                Math.asin(MathClamp.clamp(-z.y(), -1.0, 1.0)),
                Math.atan2(x.y(), y.y()));
        Vector midAttachment = add(pivotRear, pivotFront).scale(0.5);
        Point3 midBodyPoint = new Point3(
                (pRear.x() + pFront.x()) * 0.5,
                (pRear.y() + pFront.y()) * 0.5,
                (pRear.z() + pFront.z()) * 0.5);
        return new BodyPose(
                midAttachment.subtract(rotation.rotate(midBodyPoint)),
                rotation.yaw(), rotation.pitch(), rotation.roll());
    }

    private static BodyPose singleBogeyBodyPose(BogeyMeta bm, TrackGeometry.Sample sample, boolean carReversed) {
        BodyPose trackFrame = VehicleConstraintSolver.trackFrame(sample);
        Vector pivot = resolveTrackPivot(bm, sample, carReversed);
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
        BodyPose trackFrame = VehicleConstraintSolver.trackFrame(sample);
        Point3 pivot = carReversed
                ? new Point3(-bm.trackPivotX(), bm.trackPivotY(), -bm.trackPivotZ())
                : new Point3(bm.trackPivotX(), bm.trackPivotY(), bm.trackPivotZ());
        return trackFrame.transform(pivot);
    }

    private static Map<UUID, ClientCarriagePose> reconstructFallbackPoses(TrainMetaMsg meta, ActiveTrainMotion m) {
        Map<UUID, CarriageMeta> carMetaById = new HashMap<>(meta.carriages().size() * 2);
        for (CarriageMeta cm : meta.carriages()) {
            carMetaById.put(cm.carriageId(), cm);
        }
        Map<UUID, ClientCarriagePose> out = new LinkedHashMap<>(m.fallbackPoses.size() * 2);
        for (FallbackCarriagePose fbCar : m.fallbackPoses) {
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
                    meta.trainId(), fbCar.carriageId(), bp, bogeyMap, m.speedMps, m.derailStatus));
        }
        return out;
    }

    // -------------------------------------------------------------------------
    // Cached TrackRoute management & L0 edge index maintenance
    // -------------------------------------------------------------------------

    private void invalidateRemovedEdge(long edgeId) {
        // An authoritative deletion differs from a subscription leaving our view.
        for (var train : activeTrains.values()) {
            if (train.cachedRoute == null) continue;
            for (var edge : train.routeEdges) {
                if (edge.edgeId() == edgeId) {
                    train.cachedRoute = null;
                    train.cachedEdgeRevs = null;
                    train.poseDirty = true;
                    train.alignToLastPose = true;
                    break;
                }
            }
        }
    }

    private boolean safeCachedRoute(ActiveTrainMotion m) {
        if (m.cachedEdgeRevs == null || m.cachedEdgeRevs.length != m.routeEdges.size()) return false;
        for (int i = 0; i < m.cachedEdgeRevs.length; i++) {
            EdgeGeometry edge = edgeCache.get(m.routeEdges.get(i).edgeId());
            if (edge != null && edge.geometryRevision() != m.cachedEdgeRevs[i]) return false;
        }
        return true;
    }

    // Project the last displayed bogey back onto the confirmed track. Keep only
    // a small along-track correction; a different line or a relocation must snap.
    private static void alignToPlayedBogey(ActiveTrainMotion m, TrainMetaMsg meta, TrackRoute route) {
        int index = 0;
        for (var car : meta.carriages()) {
            var previous = m.lastSolvedPoses.get(car.carriageId());
            for (var bogey : car.bogeys()) {
                double offset = m.bogeyOffsetsFromAnchorM.get(index++);
                if (previous == null) continue;
                var sample = previous.bogeys().get(bogey.bogeyId());
                if (sample == null) continue;
                double anchor = m.localAnchorRouteDistM;
                double s = MathClamp.clamp(anchor + offset, 0, route.length());
                var reference = route.sample(s);
                var p = sample.position();
                var u = reference.position();
                var v = reference.tangent();
                double along = (p.x()-u.x())*v.x() + (p.y()-u.y())*v.y() + (p.z()-u.z())*v.z();
                if (Math.abs(along) > snapDiscrepancyThreshold(m.speedMps)) return;
                var projected = route.sample(MathClamp.clamp(s + along, 0, route.length())).position();
                double dx = projected.x()-p.x(), dy = projected.y()-p.y(), dz = projected.z()-p.z();
                if (dx*dx + dy*dy + dz*dz <= 1.0) {
                    m.localAnchorRouteDistM = MathClamp.clamp(anchor + along, 0, route.length());
                }
                return;
            }
        }
    }

    private TrackRoute ensureRoute(ActiveTrainMotion m) {
        if (m.routeEdges.isEmpty()) return null;
        int n = m.routeEdges.size();
        if (m.cachedRoute != null
                && m.cachedRouteRevision == m.routeRevision
                && m.cachedEdgeRevs != null
                && m.cachedEdgeRevs.length == n) {
            boolean allMatch = true;
            for (int i = 0; i < n; i++) {
                EdgeGeometry g = edgeCache.get(m.routeEdges.get(i).edgeId());
                if (g == null || g.geometryRevision() != m.cachedEdgeRevs[i]) {
                    allMatch = false;
                    break;
                }
            }
            if (allMatch) {
                return m.cachedRoute;
            }
        }

        List<TrackRoute.DirectedSegment> segs = new ArrayList<>(n);
        long[] revs = new long[n];
        for (int i = 0; i < n; i++) {
            RouteEdgeRef ref = m.routeEdges.get(i);
            EdgeGeometry g = edgeCache.get(ref.edgeId());
            if (g == null) {
                return null;
            }
            revs[i] = g.geometryRevision();
            GraphTrackGeometry geom = new GraphTrackGeometry(arcCache.get(g));
            segs.add(new TrackRoute.DirectedSegment(geom, !ref.forward()));
        }
        try {
            TrackRoute route = TrackRoute.directed(segs);
            m.cachedRoute = route;
            m.cachedRouteRevision = m.routeRevision;
            m.cachedEdgeRevs = revs;
            return route;
        } catch (RuntimeException ex) {
            m.cachedRoute = null;
            m.cachedEdgeRevs = null;
            return null;
        }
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

    private void replaceRegionEdges(RegionKey key, Map<Long, EdgeGeometry> nextEdges) {
        Set<Long> prev = regionEdges.put(key, new HashSet<>(nextEdges.keySet()));
        if (prev != null) {
            for (long oldId : prev) {
                if (!nextEdges.containsKey(oldId) && !isEdgeInAnyRegion(oldId)) {
                    edgeCache.remove(oldId);
                    invalidateRemovedEdge(oldId);
                }
            }
        }
        for (Map.Entry<Long, EdgeGeometry> entry : nextEdges.entrySet()) {
            long id = entry.getKey();
            EdgeGeometry incoming = entry.getValue();
            EdgeGeometry existing = edgeCache.get(id);
            if (existing == null || incoming.geometryRevision() >= existing.geometryRevision()) {
                edgeCache.put(id, incoming);
            }
        }
    }

    private boolean isEdgeInAnyRegion(long edgeId) {
        for (Set<Long> ids : regionEdges.values()) {
            if (ids.contains(edgeId)) return true;
        }
        return false;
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
