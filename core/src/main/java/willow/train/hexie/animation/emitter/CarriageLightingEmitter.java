package willow.train.hexie.animation.emitter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import willow.train.hexie.animation.emitter.BlockLightInspector.CellLightInfo;
import willow.train.hexie.animation.emitter.BlockLightInspector.LightColorKind;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.LightSubmission;
import willow.train.hexie.render.RenderPose;

/**
 * Pure-Java running-carriage interior lighting emitter producing API-6 {@link LightSubmission}s.
 *
 * <p>Direct 1:1 parity port of original {@code H:\hexie}
 * {@code CreateContraptionCasters.java:41, 89-132, 187-201, 291-319, 456-500, 548-607}:
 * <ul>
 *   <li>Actual blockstate inspection via {@link BlockLightInspector} (never {@code defaultBlockState()});</li>
 *   <li>Exact 5-tier linear RGB color table ({@code SOUL / COOL_SEA_END / REDSTONE / CEILING_ROOF / WARM_DEFAULT});</li>
 *   <li>Exact wall-torch {@code (-0.27*dx, +0.92, -0.27*dz)}, standing-torch {@code +0.7}, and
 *       lantern {@code 0.4375 / 0.3125} point-lamp offsets;</li>
 *   <li>Deterministic {@code (Y, Z, X)} wall-safe {@code 2x1x2} same-blockstate strip clustering with
 *       line-of-sight blocking ({@code isLineBlocked}) and solid-centroid member snap-back;</li>
 *   <li>Exact cluster boost {@code min(1.28, 1.0 + 0.09 * (count - 1))},
 *       intensity {@code 2.8 * boost * emission / 15.0}, radius {@code emission}, and
 *       {@code ceilingDown} flag propagation;</li>
 *   <li>ZERO artificial per-carriage lamp cap (no 32-lamp cap), keeping only the authentic
 *       {@code 160m} range cull and {@code 256} global {@code ForwardLight} grid cap sorted nearest-first;</li>
 *   <li>Per-carriage {@code (carriageId, contentRevision, cellCount, inspector)} local lamp cache so
 *       stationary/unchanged carriages perform zero cell re-scanning per frame.</li>
 * </ul>
 */
public final class CarriageLightingEmitter {
    public static final double MAX_RANGE_METERS = 160.0;
    public static final double MAX_RANGE_SQ = MAX_RANGE_METERS * MAX_RANGE_METERS;
    /** Maximum horizontal span of a same-blockstate strip cluster (2x1x2 anti-wall-bleed merge). */
    public static final int STRIP_CLUSTER_SPAN = 2;
    /** Global ForwardLight grid point-lamp budget across all carriages within {@link #MAX_RANGE_METERS}. */
    public static final int MAX_GLOBAL_LAMPS = 256;

    public static final double BASE_INTENSITY_AT_MAX_EMISSION = 2.8;
    public static final double CLUSTER_BOOST_STEP = 0.09;
    public static final double CLUSTER_BOOST_MAX = 1.28;

    public static final double WALL_TORCH_INSET = 0.27;
    public static final double WALL_TORCH_Y = 0.92;
    public static final double STANDING_TORCH_Y = 0.7;
    public static final double HANGING_LANTERN_Y = 0.4375;
    public static final double STANDING_LANTERN_Y = 0.3125;

    public static final long CARRIAGE_LIGHT_ID_PREFIX = 0x4000_0000_0000_0000L;

    /** Input snapshot describing one live running carriage for interior lighting extraction. */
    public record CarriageLightInput(
            UUID carriageId,
            long bodyGroupId,
            long contentRevision,
            RenderPose interpolatedBodyPose,
            Map<Cell, BlockStateData> cells
    ) {
        public CarriageLightInput {
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(interpolatedBodyPose, "interpolatedBodyPose");
            Objects.requireNonNull(cells, "cells");
        }

        /** Adapts any typed {@link BlockSpace} (e.g. {@link CarriageBlockSpace}) without raw SNBT. */
        public static CarriageLightInput fromBlockSpace(
                long bodyGroupId, RenderPose interpolatedBodyPose, BlockSpace space) {
            Objects.requireNonNull(space, "space");
            return fromBlockSpace(space.spaceId(), bodyGroupId, interpolatedBodyPose, space);
        }

        /** Adapts any typed {@link BlockSpace} with an explicit carriage UUID. */
        public static CarriageLightInput fromBlockSpace(
                UUID carriageId, long bodyGroupId, RenderPose interpolatedBodyPose, BlockSpace space) {
            Objects.requireNonNull(space, "space");
            return new CarriageLightInput(
                    carriageId,
                    bodyGroupId,
                    space.revision(),
                    interpolatedBodyPose,
                    extractCells(space));
        }

        private static Map<Cell, BlockStateData> extractCells(BlockSpace space) {
            if (space instanceof CarriageBlockSpace carriageSpace) {
                return carriageSpace.cells();
            }
            var enumerated = space.enumeratedCells();
            if (enumerated.isEmpty()) {
                return Map.of();
            }
            Map<Cell, BlockStateData> out = new LinkedHashMap<>(enumerated.size());
            for (Cell cell : enumerated) {
                if (cell == null) continue;
                BlockStateData state = space.getBlock(cell);
                if (state != null && !state.isAir()) {
                    out.put(cell, state);
                }
            }
            return out;
        }
    }

    private record StateKey(BlockId blockId, Map<String, String> properties) {}

    private record StripEmitter(
            StateKey stateKey,
            Cell cell,
            int emission,
            boolean ceilingDown,
            double ceilingOffsetY,
            LightColorKind colorKind
    ) {}

    private static final class LampAccum {
        final StateKey stateKey;
        final int y;
        final boolean ceilingDown;
        final LightColorKind colorKind;
        Cell minPos;
        int minX, maxX, minZ, maxZ;
        final int repX, repZ;
        int maxEmission;
        double sumX, sumY, sumZ;
        int count;
        final List<StripEmitter> members = new ArrayList<>(4);

        LampAccum(StripEmitter first) {
            this.stateKey = first.stateKey;
            this.y = first.cell.y();
            this.ceilingDown = first.ceilingDown;
            this.colorKind = first.colorKind;
            this.minPos = first.cell;
            this.minX = this.maxX = this.repX = first.cell.x();
            this.minZ = this.maxZ = this.repZ = first.cell.z();
            this.maxEmission = first.emission;
            add(first);
        }

        void add(StripEmitter e) {
            Cell p = e.cell;
            if (compareCellYzx(p, minPos) < 0) {
                minPos = p;
            }
            if (p.x() < minX) minX = p.x();
            if (p.x() > maxX) maxX = p.x();
            if (p.z() < minZ) minZ = p.z();
            if (p.z() > maxZ) maxZ = p.z();
            if (e.emission > maxEmission) maxEmission = e.emission;
            sumX += p.x() + 0.5;
            sumY += p.y() + (e.ceilingDown ? e.ceilingOffsetY : 0.5);
            sumZ += p.z() + 0.5;
            count++;
            members.add(e);
        }
    }

    private record LocalLamp(
            long lightId,
            Vec localPosition,
            Vec linearRgb,
            double intensity,
            double radius,
            boolean ceilingDown
    ) {}

    private record PointLampEntry(Cell cell, LocalLamp lamp) {}

    private static final class CachedCarriageLamps {
        final long contentRevision;
        final int cellCount;
        final BlockLightInspector inspectorRef;
        final List<LocalLamp> localLamps;
        final Vec localBoundsCenter;
        final double localBoundsRadius;
        // Per-pose world cache (matching H:\hexie CreateContraptionCasters)
        RenderPose lastPose;
        Vec cachedWorldCenter;
        Vec[] cachedWorldPositions;
        long cachedAttachedBodyGid = Long.MIN_VALUE;
        LightSubmission[] cachedAttachedSubs;

        CachedCarriageLamps(long contentRevision, int cellCount, BlockLightInspector inspectorRef,
                            List<LocalLamp> localLamps, Vec localBoundsCenter, double localBoundsRadius) {
            this.contentRevision = contentRevision;
            this.cellCount = cellCount;
            this.inspectorRef = inspectorRef;
            this.localLamps = localLamps;
            this.localBoundsCenter = localBoundsCenter;
            this.localBoundsRadius = localBoundsRadius;
        }

        static CachedCarriageLamps empty(long contentRevision, int cellCount, BlockLightInspector inspectorRef) {
            return new CachedCarriageLamps(contentRevision, cellCount, inspectorRef, List.of(), Vec.ZERO, 0.0);
        }
    }

    private record LampCandidate(LightSubmission submission, double distSq) {}

    private static final Comparator<LampCandidate> CANDIDATE_ORDER = (a, b) -> {
        int c = Double.compare(a.distSq, b.distSq);
        if (c != 0) return c;
        return Long.compare(a.submission.lightId(), b.submission.lightId());
    };

    private final Map<UUID, CachedCarriageLamps> cache = new ConcurrentHashMap<>();

    /**
     * Collects interior point lights across all supplied running carriages within {@link #MAX_RANGE_METERS}
     * of {@code cameraFocus}, sorted nearest-first and capped globally at {@link #MAX_GLOBAL_LAMPS} (256)
     * with NO artificial per-carriage cap.
     *
     * <p>When {@code input.bodyGroupId() != ActionGroupFrame.ROOT_PARENT}, each emitted {@link LightSubmission}
     * is attached directly to {@code input.bodyGroupId()} in carriage-local coordinates (so the renderer
     * transforms it cleanly with the live body group pose). When {@code bodyGroupId == ActionGroupFrame.ROOT_PARENT},
     * world-space coordinates are emitted instead.
     */
    public List<LightSubmission> collectLights(
            Vec cameraFocus,
            List<CarriageLightInput> carriages,
            BlockLightInspector inspector) {
        if (carriages == null || carriages.isEmpty() || inspector == null) {
            return List.of();
        }
        List<LampCandidate> candidates = new ArrayList<>();
        // The same inspector and block palette often serve every carriage in a consist.
        // Only state analysis is shared, never light IDs, positions or lamp clusters.
        Map<BlockStateData, CellLightInfo> palette = null;
        for (int ci = 0, cn = carriages.size(); ci < cn; ci++) {
            CarriageLightInput input = carriages.get(ci);
            if (input == null || input.cells().isEmpty()) {
                continue;
            }
            UUID id = input.carriageId();
            CachedCarriageLamps cached = cache.get(id);
            if (cached == null || cached.contentRevision != input.contentRevision()
                    || cached.cellCount != input.cells().size() || cached.inspectorRef != inspector) {
                if (palette == null) palette = new HashMap<>();
                cached = buildLocalLamps(id, input.contentRevision(), input.cells().size(), input.cells(), inspector, palette);
                cache.put(id, cached);
            }
            List<LocalLamp> localLamps = cached.localLamps;
            if (localLamps.isEmpty()) {
                continue;
            }

            RenderPose pose = input.interpolatedBodyPose();
            boolean poseMatched = cached.lastPose != null
                    && (cached.lastPose == pose || cached.lastPose.equals(pose));
            Vec worldCenter;
            boolean positionsStale = false;
            if (poseMatched && cached.cachedWorldCenter != null) {
                worldCenter = cached.cachedWorldCenter;
            } else {
                worldCenter = pose.transformPoint(cached.localBoundsCenter);
                cached.cachedWorldCenter = worldCenter;
                cached.lastPose = pose;
                positionsStale = true;
            }
            if (cameraFocus != null && pose.isRigidUnitScale()) {
                double reach = MAX_RANGE_METERS + cached.localBoundsRadius;
                if (distSq(worldCenter, cameraFocus) > reach * reach) {
                    if (positionsStale) {
                        cached.lastPose = null;
                    }
                    continue;
                }
            }

            int ln = localLamps.size();
            Vec[] worldPositions = cached.cachedWorldPositions;
            if (worldPositions == null || worldPositions.length != ln) {
                worldPositions = new Vec[ln];
                cached.cachedWorldPositions = worldPositions;
                positionsStale = true;
            }
            if (positionsStale) {
                for (int li = 0; li < ln; li++) {
                    worldPositions[li] = pose.transformPoint(localLamps.get(li).localPosition);
                }
            }

            long bodyGroupId = input.bodyGroupId();
            boolean worldAttached = bodyGroupId == ActionGroupFrame.ROOT_PARENT;
            LightSubmission[] attachedSubs = null;
            if (!worldAttached) {
                if (cached.cachedAttachedBodyGid != bodyGroupId || cached.cachedAttachedSubs == null
                        || cached.cachedAttachedSubs.length != ln) {
                    attachedSubs = new LightSubmission[ln];
                    for (int li = 0; li < ln; li++) {
                        LocalLamp ll = localLamps.get(li);
                        attachedSubs[li] = LightSubmission.point(
                                ll.lightId, bodyGroupId, bodyGroupId,
                                ll.localPosition, ll.linearRgb, ll.intensity, ll.radius, true, ll.ceilingDown);
                    }
                    cached.cachedAttachedBodyGid = bodyGroupId;
                    cached.cachedAttachedSubs = attachedSubs;
                } else {
                    attachedSubs = cached.cachedAttachedSubs;
                }
            }

            for (int li = 0; li < ln; li++) {
                Vec worldPos = worldPositions[li];
                double d2 = 0.0;
                if (cameraFocus != null) {
                    d2 = distSq(worldPos, cameraFocus);
                    if (d2 > MAX_RANGE_SQ) {
                        continue;
                    }
                }
                LightSubmission sub;
                if (!worldAttached) {
                    sub = attachedSubs[li];
                } else {
                    LocalLamp ll = localLamps.get(li);
                    sub = LightSubmission.point(
                            ll.lightId, bodyGroupId, bodyGroupId,
                            worldPos, ll.linearRgb, ll.intensity, ll.radius, true, ll.ceilingDown);
                }
                candidates.add(new LampCandidate(sub, d2));
            }
        }

        if (candidates.isEmpty()) {
            return List.of();
        }
        if (cameraFocus != null && candidates.size() > 1) {
            candidates.sort(CANDIDATE_ORDER);
        }
        int limit = Math.min(candidates.size(), MAX_GLOBAL_LAMPS);
        List<LightSubmission> out = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            out.add(candidates.get(i).submission);
        }
        return Collections.unmodifiableList(out);
    }

    // The local clusters have no world positions or attachments. A resumed carriage will
    // still run the normal revision, cell count and inspector checks before using them.
    record LocalLayout(long revision, int count, BlockLightInspector inspector,
                       List<LocalLamp> lamps, Vec center, double radius) {}

    LocalLayout preview(UUID id, long revision, Map<Cell, BlockStateData> cells, BlockLightInspector inspector) {
        return localCopy(buildLocalLamps(id, revision, cells.size(), cells, inspector, new HashMap<>()));
    }

    LocalLayout localCopy(UUID id) {
        return localCopy(cache.get(id));
    }

    private static LocalLayout localCopy(CachedCarriageLamps old) {
        return old == null ? null : new LocalLayout(old.contentRevision, old.cellCount,
                old.inspectorRef, old.localLamps, old.localBoundsCenter, old.localBoundsRadius);
    }

    void resume(UUID id, LocalLayout local) {
        if (local != null) {
            cache.putIfAbsent(id, new CachedCarriageLamps(local.revision, local.count,
                    local.inspector, local.lamps, local.center, local.radius));
        }
    }

    /** Invalidates cached local lamps for a single carriage (e.g. carriage removed or cells replaced). */
    public void invalidateCarriage(UUID carriageId) {
        if (carriageId != null) {
            cache.remove(carriageId);
        }
    }

    /** Clears all cached carriage lamp clusters (e.g. disconnect or resource reload). */
    public void clear() {
        cache.clear();
    }

    /** Exact strip-cluster boost formula from {@code CreateContraptionCasters.java:496}. */
    public static double clusterBoost(int clusterCount) {
        int extra = Math.max(0, clusterCount - 1);
        return Math.min(CLUSTER_BOOST_MAX, 1.0 + CLUSTER_BOOST_STEP * extra);
    }

    /** Exact moving-carriage point-lamp intensity formula from {@code CreateContraptionCasters.java:604}. */
    public static double computeIntensity(int emission, double boost) {
        return BASE_INTENSITY_AT_MAX_EMISSION * boost * emission / 15.0;
    }

    /**
     * Resolves exact 5-tier linear RGB color matching {@code CreateContraptionCasters.java:596-602} priority:
     * {@code SOUL -> COOL_SEA_END -> REDSTONE -> CEILING_ROOF (or ceilingDown) -> WARM_DEFAULT}.
     */
    public static Vec resolveLinearRgb(LightColorKind colorKind, boolean ceilingDown) {
        if (colorKind == null) {
            return ceilingDown ? LightColorKind.CEILING_ROOF.linearRgb() : LightColorKind.WARM_DEFAULT.linearRgb();
        }
        if (colorKind == LightColorKind.WARM_DEFAULT && ceilingDown) {
            return LightColorKind.CEILING_ROOF.linearRgb();
        }
        return colorKind.linearRgb();
    }

    /**
     * Computes exact local emitter position for a cell and its {@link CellLightInfo}, matching
     * {@code CreateContraptionCasters.java:126-128, 575-588}.
     */
    public static Vec localLampOffset(Cell cell, CellLightInfo info) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(info, "info");
        double x = cell.x() + 0.5;
        double y = cell.y() + 0.5;
        double z = cell.z() + 0.5;
        switch (info.mountKind()) {
            case WALL_TORCH: {
                Face face = info.wallFacing();
                x -= WALL_TORCH_INSET * face.dx();
                z -= WALL_TORCH_INSET * face.dz();
                y = cell.y() + WALL_TORCH_Y;
                break;
            }
            case STANDING_TORCH:
                y = cell.y() + STANDING_TORCH_Y;
                break;
            case HANGING_LANTERN:
                y = cell.y() + HANGING_LANTERN_Y;
                break;
            case STANDING_LANTERN:
                y = cell.y() + STANDING_LANTERN_Y;
                break;
            case FULL_OR_STRIP:
            default:
                if (info.isCeilingRoof()) {
                    y = cell.y() + info.ceilingOffsetY();
                }
                break;
        }
        return new Vec(x, y, z);
    }

    private static CachedCarriageLamps buildLocalLamps(
            UUID carriageId,
            long contentRevision,
            int cellCount,
            Map<Cell, BlockStateData> cells,
            BlockLightInspector inspector,
            Map<BlockStateData, CellLightInfo> infoCache) {
        if (cells.isEmpty()) {
            return CachedCarriageLamps.empty(contentRevision, cellCount, inspector);
        }

        long carriageSalt = computeCarriageSalt(carriageId);
        List<StripEmitter> stripEmitters = new ArrayList<>();
        List<PointLampEntry> pointEntries = new ArrayList<>();

        for (Map.Entry<Cell, BlockStateData> entry : cells.entrySet()) {
            Cell cell = entry.getKey();
            BlockStateData state = entry.getValue();
            if (cell == null || state == null || state.isAir()) {
                continue;
            }
            CellLightInfo info = inspectCached(state, infoCache, inspector);
            int emission = info.emission();
            if (emission <= 0) {
                continue;
            }
            boolean isCeilingRoof = info.isCeilingRoof();
            if (info.mountKind().isPointLamp()) {
                Vec pos = localLampOffset(cell, info);
                LocalLamp lamp = buildLocalLamp(
                        cell, carriageSalt, pos, emission, info.colorKind(), isCeilingRoof, 1.0);
                pointEntries.add(new PointLampEntry(cell, lamp));
            } else {
                StateKey stateKey = new StateKey(state.blockId(), state.properties());
                stripEmitters.add(new StripEmitter(
                        stateKey, cell, emission, isCeilingRoof, info.ceilingOffsetY(), info.colorKind()));
            }
        }

        if (pointEntries.isEmpty() && stripEmitters.isEmpty()) {
            return CachedCarriageLamps.empty(contentRevision, cellCount, inspector);
        }

        List<LocalLamp> localLamps = new ArrayList<>(pointEntries.size() + stripEmitters.size());
        if (!pointEntries.isEmpty()) {
            pointEntries.sort((a, b) -> compareCellYzx(a.cell, b.cell));
            for (int i = 0, n = pointEntries.size(); i < n; i++) {
                localLamps.add(pointEntries.get(i).lamp);
            }
        }

        if (!stripEmitters.isEmpty()) {
            // Deterministic (Y, Z, X) order + wall-safe 2x1x2 same-BlockState strip clustering
            // (verbatim CreateContraptionCasters.java:456-500).
            stripEmitters.sort((a, b) -> compareCellYzx(a.cell, b.cell));
            List<LampAccum> clusters = new ArrayList<>();
            for (int si = 0, sn = stripEmitters.size(); si < sn; si++) {
                StripEmitter e = stripEmitters.get(si);
                LampAccum target = null;
                BlockId eb = e.stateKey.blockId;
                int ex = e.cell.x(), ey = e.cell.y(), ez = e.cell.z();
                for (int ci = 0, cn = clusters.size(); ci < cn; ci++) {
                    LampAccum cl = clusters.get(ci);
                    if (cl.y != ey
                            || !cl.stateKey.equals(e.stateKey)
                            || cl.ceilingDown != e.ceilingDown
                            || cl.colorKind != e.colorKind) {
                        continue;
                    }
                    if (Math.max(cl.maxX, ex) - Math.min(cl.minX, ex) >= STRIP_CLUSTER_SPAN) continue;
                    if (Math.max(cl.maxZ, ez) - Math.min(cl.minZ, ez) >= STRIP_CLUSTER_SPAN) continue;
                    if (isLineBlocked(cells, infoCache, inspector, eb, ey, cl.repX, cl.repZ, ex, ez)) continue;
                    target = cl;
                    break;
                }
                if (target != null) {
                    target.add(e);
                } else {
                    clusters.add(new LampAccum(e));
                }
            }

            for (int ci = 0, cn = clusters.size(); ci < cn; ci++) {
                LampAccum acc = clusters.get(ci);
                double inv = 1.0 / acc.count;
                double cx = acc.sumX * inv;
                double cy = acc.sumY * inv;
                double cz = acc.sumZ * inv;
                int bx = (int) Math.floor(cx);
                int bz = (int) Math.floor(cz);
                if (isCellSolidBlocker(cells, infoCache, inspector, new Cell(bx, acc.y, bz), acc.stateKey)) {
                    StripEmitter best = acc.members.get(0);
                    double bestD2 = Double.POSITIVE_INFINITY;
                    for (int mi = 0, mn = acc.members.size(); mi < mn; mi++) {
                        StripEmitter m = acc.members.get(mi);
                        double dx = (m.cell.x() + 0.5) - cx;
                        double dz = (m.cell.z() + 0.5) - cz;
                        double d2 = dx * dx + dz * dz;
                        if (d2 < bestD2) {
                            bestD2 = d2;
                            best = m;
                        }
                    }
                    cx = best.cell.x() + 0.5;
                    cy = best.cell.y() + (best.ceilingDown ? best.ceilingOffsetY : 0.5);
                    cz = best.cell.z() + 0.5;
                }
                double boost = clusterBoost(acc.count);
                localLamps.add(buildLocalLamp(
                        acc.minPos, carriageSalt, new Vec(cx, cy, cz),
                        acc.maxEmission, acc.colorKind, acc.ceilingDown, boost));
            }
        }

        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (int i = 0, n = localLamps.size(); i < n; i++) {
            Vec p = localLamps.get(i).localPosition;
            if (p.x() < minX) minX = p.x();
            if (p.y() < minY) minY = p.y();
            if (p.z() < minZ) minZ = p.z();
            if (p.x() > maxX) maxX = p.x();
            if (p.y() > maxY) maxY = p.y();
            if (p.z() > maxZ) maxZ = p.z();
        }
        Vec boundsCenter = new Vec((minX + maxX) * 0.5, (minY + maxY) * 0.5, (minZ + maxZ) * 0.5);
        double maxRadSq = 0.0;
        for (int i = 0, n = localLamps.size(); i < n; i++) {
            double r2 = distSq(localLamps.get(i).localPosition, boundsCenter);
            if (r2 > maxRadSq) maxRadSq = r2;
        }
        double boundsRadius = Math.sqrt(maxRadSq) + 1e-6;

        return new CachedCarriageLamps(
                contentRevision, cellCount, inspector, List.copyOf(localLamps), boundsCenter, boundsRadius);
    }

    private static LocalLamp buildLocalLamp(
            Cell idCell,
            long carriageSalt,
            Vec localPos,
            int emission,
            LightColorKind colorKind,
            boolean ceilingDown,
            double intensityBoost) {
        Vec color = resolveLinearRgb(colorKind, ceilingDown);
        long lightId = computeLightId(carriageSalt, idCell);
        double intensity = computeIntensity(emission, intensityBoost);
        return new LocalLamp(lightId, localPos, color, intensity, emission, ceilingDown);
    }

    private static boolean isCellSolidBlocker(
            Map<Cell, BlockStateData> cells,
            Map<BlockStateData, CellLightInfo> infoCache,
            BlockLightInspector inspector,
            Cell cell,
            StateKey emitterStateKey) {
        BlockStateData state = cells.get(cell);
        if (state == null || state.isAir()
                || (state.blockId().equals(emitterStateKey.blockId())
                        && Objects.equals(state.properties(), emitterStateKey.properties()))) {
            return false;
        }
        return inspectCached(state, infoCache, inspector).solidBlocker();
    }

    static boolean isCellSolidBlocker(
            Map<Cell, BlockStateData> cells,
            Map<BlockStateData, CellLightInfo> infoCache,
            BlockLightInspector inspector,
            Cell cell,
            BlockId emitterBlockId) {
        BlockStateData state = cells.get(cell);
        if (state == null || state.isAir() || state.blockId().equals(emitterBlockId)) {
            return false;
        }
        return inspectCached(state, infoCache, inspector).solidBlocker();
    }

    static boolean isLineBlocked(
            Map<Cell, BlockStateData> cells,
            Map<BlockStateData, CellLightInfo> infoCache,
            BlockLightInspector inspector,
            BlockId emitterBlockId,
            int y, int x0, int z0, int x1, int z1) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(z1 - z0));
        if (steps <= 1) {
            return false;
        }
        for (int i = 1; i < steps; i++) {
            int ix = (int) Math.round(x0 + (x1 - x0) * (i / (double) steps));
            int iz = (int) Math.round(z0 + (z1 - z0) * (i / (double) steps));
            if (isCellSolidBlocker(cells, infoCache, inspector, new Cell(ix, y, iz), emitterBlockId)) {
                return true;
            }
        }
        return false;
    }

    private static CellLightInfo inspectCached(
            BlockStateData state,
            Map<BlockStateData, CellLightInfo> infoCache,
            BlockLightInspector inspector) {
        CellLightInfo cached = infoCache.get(state);
        if (cached != null) {
            return cached;
        }
        CellLightInfo inspected = inspector.inspect(state);
        CellLightInfo safe = inspected != null ? inspected : CellLightInfo.NONE;
        infoCache.put(state, safe);
        return safe;
    }

    static long computeLightId(long carriageSalt, Cell idCell) {
        long packedCell44 = ((idCell.x() & 0xFFFFL) << 28)
                | ((idCell.z() & 0xFFFFL) << 12)
                | (idCell.y() & 0xFFFL);
        return CARRIAGE_LIGHT_ID_PREFIX | ((carriageSalt ^ packedCell44) & 0x0FFF_FFFF_FFFF_FFFFL);
    }

    private static long computeCarriageSalt(UUID carriageId) {
        long h = carriageId.getMostSignificantBits() * 0x9E3779B97F4A7C15L
                ^ carriageId.getLeastSignificantBits();
        h ^= (h >>> 33);
        h *= 0xFF51AFD7ED558CCDL;
        h ^= (h >>> 33);
        return h & 0x0FFF_FFFF_FFFF_FFFFL;
    }

    private static int compareCellYzx(Cell a, Cell b) {
        int c = Integer.compare(a.y(), b.y());
        if (c != 0) return c;
        c = Integer.compare(a.z(), b.z());
        if (c != 0) return c;
        return Integer.compare(a.x(), b.x());
    }

    private static double distSq(Vec a, Vec b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }
}
