package willow.train.hexie.animation.emitter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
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
 * Clusters carriage lights in local coordinates once per layout and attaches them to the live pose.
 * Point lamps retain their mounting offsets. Strip lights combine within a 2x1x2 cell area.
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
    ) {
        double height() { return cell.y() + (ceilingDown ? ceilingOffsetY : 0.5); }
    }

    private static final class StripCluster {
        final StripEmitter first;
        final StripEmitter[] members = new StripEmitter[STRIP_CLUSTER_SPAN * STRIP_CLUSTER_SPAN];
        int minX, maxX, minZ, maxZ, maxEmission, count;
        double sumX, sumY, sumZ;

        StripCluster(StripEmitter first) {
            this.first = first;
            minX = maxX = first.cell.x();
            minZ = maxZ = first.cell.z();
            add(first);
        }

        boolean accepts(StripEmitter e) {
            int x = e.cell.x(), z = e.cell.z();
            return (long) Math.max(maxX, x) - Math.min(minX, x) < STRIP_CLUSTER_SPAN
                    && (long) Math.max(maxZ, z) - Math.min(minZ, z) < STRIP_CLUSTER_SPAN
                    && first.ceilingDown == e.ceilingDown && first.colorKind == e.colorKind
                    && first.stateKey.equals(e.stateKey);
        }

        void add(StripEmitter e) {
            var cell = e.cell;
            minX = Math.min(minX, cell.x());
            maxX = Math.max(maxX, cell.x());
            minZ = Math.min(minZ, cell.z());
            maxZ = Math.max(maxZ, cell.z());
            maxEmission = Math.max(maxEmission, e.emission);
            sumX += cell.x() + 0.5;
            sumY += e.height();
            sumZ += cell.z() + 0.5;
            members[count++] = e;
        }

        LocalLamp finish(long salt, Map<Cell, BlockStateData> cells,
                         Map<BlockStateData, CellLightInfo> palette, BlockLightInspector inspector) {
            double inv = 1.0 / count;
            Vec center = new Vec(sumX * inv, sumY * inv, sumZ * inv);
            if (count > 1) {
                Cell cell = new Cell((int) Math.floor(center.x()), first.cell.y(), (int) Math.floor(center.z()));
                if (isCellSolidBlocker(cells, palette, inspector, cell, first.stateKey)) center = nearest(center);
            }
            return buildLocalLamp(first.cell, salt, center, maxEmission, first.colorKind, first.ceilingDown, clusterBoost(count));
        }

        private Vec nearest(Vec center) {
            StripEmitter best = first;
            double distance = Double.POSITIVE_INFINITY;
            for (int i = 0; i < count; i++) {
                StripEmitter e = members[i];
                double dx = e.cell.x() + 0.5 - center.x();
                double dz = e.cell.z() + 0.5 - center.z();
                double d2 = dx * dx + dz * dz;
                if (d2 < distance) {
                    distance = d2;
                    best = e;
                }
            }
            return new Vec(best.cell.x() + 0.5, best.height(), best.cell.z() + 0.5);
        }
    }

    private static Map<Cell, StripCluster> clusterStrips(List<StripEmitter> strips) {
        strips.sort((a, b) -> compareCellYzx(a.cell, b.cell));
        Map<Cell, StripCluster> roots = new LinkedHashMap<>();
        for (var e : strips) {
            StripCluster target = findCluster(roots, e);
            if (target == null) roots.put(e.cell, new StripCluster(e));
            else target.add(e);
        }
        return roots;
    }

    private static StripCluster findCluster(Map<Cell, StripCluster> roots, StripEmitter e) {
        // Visit earlier roots in the same Y/Z/X order as the input. A 2x1x2 cluster has
        // at most four such neighbours and no intermediate cells on a member-to-member ray.
        int radius = STRIP_CLUSTER_SPAN - 1;
        Cell c = e.cell;
        for (int dz = -radius; dz <= 0; dz++) {
            int last = dz == 0 ? -1 : radius;
            for (int dx = -radius; dx <= last; dx++) {
                var cluster = roots.get(new Cell(c.x() + dx, c.y(), c.z() + dz));
                if (cluster != null && cluster.accepts(e)) return cluster;
            }
        }
        return null;
    }

    private record LocalLamp(
            long lightId,
            Vec localPosition,
            Vec linearRgb,
            double intensity,
            double radius,
            boolean ceilingDown
    ) {
        LightSubmission submit(long group, Vec position) {
            return LightSubmission.point(lightId, group, group, position, linearRgb, intensity, radius, true, ceilingDown);
        }
    }

    private record PointLampEntry(Cell cell, LocalLamp lamp) {}

    /** Only carriage-local geometry crosses the prefetch boundary. */
    record LocalLayout(long revision, Map<Cell, BlockStateData> source, int count, BlockLightInspector inspector,
                       List<LocalLamp> lamps, Vec center, double radius) {
        boolean matches(long version, Map<Cell, BlockStateData> cells, BlockLightInspector reader) {
            return revision == version && source == cells && count == cells.size() && inspector == reader;
        }
    }

    private static final class CachedCarriageLamps {
        final LocalLayout layout;
        private RenderPose centerPose;
        private Vec center;
        private RenderPose positionPose;
        private Vec[] positions;
        private long owner;
        private LightSubmission[] attached;

        CachedCarriageLamps(LocalLayout layout) {
            this.layout = layout;
        }

        private boolean visible(RenderPose pose, Vec camera) {
            if (camera == null || !pose.isRigidUnitScale()) return true;
            if (pose != centerPose && !pose.equals(centerPose)) {
                center = pose.transformPoint(layout.center);
                centerPose = pose;
            }
            double reach = MAX_RANGE_METERS + layout.radius;
            return distSq(center, camera) <= reach * reach;
        }

        void collect(CarriageLightInput input, Vec camera, NearestLights out) {
            RenderPose pose = input.interpolatedBodyPose();
            if (layout.lamps.isEmpty() || !visible(pose, camera)) return;
            long group = input.bodyGroupId();
            boolean world = group == ActionGroupFrame.ROOT_PARENT;
            int count = layout.lamps.size();
            boolean transform = (world || camera != null) && pose != positionPose && !pose.equals(positionPose);
            if (transform && positions == null) positions = new Vec[count];
            boolean attach = !world && (attached == null || group != owner);
            if (attach && attached == null) attached = new LightSubmission[count];

            for (int i = 0; i < count; i++) {
                LocalLamp lamp = layout.lamps.get(i);
                if (transform) positions[i] = pose.transformPoint(lamp.localPosition);
                if (attach) attached[i] = lamp.submit(group, lamp.localPosition);
                double distance = camera == null ? 0.0 : distSq(positions[i], camera);
                if (distance > MAX_RANGE_SQ) continue;
                out.add(world ? lamp.submit(group, positions[i]) : attached[i], distance);
            }
            if (transform) positionPose = pose;
            if (attach) owner = group;
        }
    }

    /** Only allocate a heap if the visible lamps exceed the global budget. */
    private static final class NearestLights {
        private static final Comparator<Candidate> ORDER = (a, b) -> {
            int cmp = a.compare(b.light, b.distance);
            return cmp != 0 ? cmp : Integer.compare(a.order, b.order);
        };

        private static final class Candidate {
            LightSubmission light;
            double distance;
            int order;

            void set(LightSubmission light, double distance, int order) {
                this.light = light;
                this.distance = distance;
                this.order = order;
            }

            int compare(LightSubmission other, double d) {
                int c = Double.compare(distance, d);
                return c != 0 ? c : Long.compare(light.lightId(), other.lightId());
            }
        }

        private final Candidate[] chosen = new Candidate[MAX_GLOBAL_LAMPS];
        private PriorityQueue<Candidate> farthest;
        private int size, nextOrder;
        private boolean sort;

        void add(LightSubmission light, double distance) {
            if (size < chosen.length) {
                if (chosen[size] == null) chosen[size] = new Candidate();
                chosen[size++].set(light, distance, nextOrder++);
                return;
            }
            if (!sort) return;
            if (farthest == null) farthest = new PriorityQueue<>(chosen.length, ORDER.reversed());
            if (farthest.isEmpty()) Collections.addAll(farthest, chosen);
            if (farthest.element().compare(light, distance) <= 0) return;
            // Change the slot only outside the heap. The final sort also restores insertion order for ties.
            var slot = farthest.remove();
            slot.set(light, distance, nextOrder++);
            farthest.add(slot);
        }

        List<LightSubmission> result() {
            if (size == 0) return List.of();
            if (sort) Arrays.sort(chosen, 0, size, ORDER);
            List<LightSubmission> out = new ArrayList<>(size);
            for (int i = 0; i < size; i++) out.add(chosen[i].light);
            return Collections.unmodifiableList(out);
        }

        void reset() {
            if (farthest != null) farthest.clear();
            for (int i = 0; i < size; i++) chosen[i].light = null;
            size = nextOrder = 0;
        }
    }

    // Reuse bounded scratch storage without sharing it with a nested or concurrent collection.
    private final AtomicReference<NearestLights> spare = new AtomicReference<>();
    private final Map<UUID, CachedCarriageLamps> cache = new ConcurrentHashMap<>();

    /**
     * Selects up to {@link #MAX_GLOBAL_LAMPS} lights across all carriages. With a camera, nearer lamps
     * win and ties use the light ID. Without one, retain encounter order. Attached lamps stay local
     * to the carriage group. The root group uses world coordinates.
     */
    public List<LightSubmission> collectLights(
            Vec cameraFocus,
            List<CarriageLightInput> carriages,
            BlockLightInspector inspector) {
        if (carriages == null || carriages.isEmpty() || inspector == null) {
            return List.of();
        }
        NearestLights nearest = spare.getAndSet(null);
        if (nearest == null) nearest = new NearestLights();
        nearest.sort = cameraFocus != null;
        try {
            collect(cameraFocus, carriages, inspector, nearest);
            return nearest.result();
        } finally {
            nearest.reset();
            spare.set(nearest);
        }
    }

    private void collect(Vec cameraFocus, List<CarriageLightInput> carriages,
                         BlockLightInspector inspector, NearestLights nearest) {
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
            if (cached == null || !cached.layout.matches(input.contentRevision(), input.cells(), inspector)) {
                if (palette == null) palette = new HashMap<>();
                cached = new CachedCarriageLamps(buildLocalLamps(id, input.contentRevision(), input.cells(), inspector, palette));
                cache.put(id, cached);
            }
            cached.collect(input, cameraFocus, nearest);
        }
    }

    LocalLayout preview(UUID id, long revision, Map<Cell, BlockStateData> cells, BlockLightInspector inspector) {
        return buildLocalLamps(id, revision, cells, inspector, new HashMap<>());
    }

    LocalLayout localCopy(UUID id) {
        var current = cache.get(id);
        return current == null ? null : current.layout;
    }

    void resume(UUID id, LocalLayout layout) {
        if (layout == null) return;
        var cached = cache.get(id);
        if (cached == null || !cached.layout.matches(layout.revision, layout.source, layout.inspector)) {
            cache.put(id, new CachedCarriageLamps(layout));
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

    public static double clusterBoost(int clusterCount) {
        int extra = Math.max(0, clusterCount - 1);
        return Math.min(CLUSTER_BOOST_MAX, 1.0 + CLUSTER_BOOST_STEP * extra);
    }

    public static double computeIntensity(int emission, double boost) {
        return BASE_INTENSITY_AT_MAX_EMISSION * boost * emission / 15.0;
    }

    public static Vec resolveLinearRgb(LightColorKind colorKind, boolean ceilingDown) {
        if (colorKind == null) {
            return ceilingDown ? LightColorKind.CEILING_ROOF.linearRgb() : LightColorKind.WARM_DEFAULT.linearRgb();
        }
        if (colorKind == LightColorKind.WARM_DEFAULT && ceilingDown) {
            return LightColorKind.CEILING_ROOF.linearRgb();
        }
        return colorKind.linearRgb();
    }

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

    private static LocalLayout buildLocalLamps(
            UUID carriageId, long revision, Map<Cell, BlockStateData> cells,
            BlockLightInspector inspector, Map<BlockStateData, CellLightInfo> infoCache) {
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
            return new LocalLayout(revision, cells, cells.size(), inspector, List.of(), Vec.ZERO, 0.0);
        }

        List<LocalLamp> localLamps = new ArrayList<>(pointEntries.size() + stripEmitters.size());
        pointEntries.sort((a, b) -> compareCellYzx(a.cell, b.cell));
        for (var entry : pointEntries) localLamps.add(entry.lamp);
        if (!stripEmitters.isEmpty()) {
            for (var cluster : clusterStrips(stripEmitters).values()) {
                localLamps.add(cluster.finish(carriageSalt, cells, infoCache, inspector));
            }
        }
        return layout(revision, cells, inspector, localLamps);
    }

    private static LocalLayout layout(long revision, Map<Cell, BlockStateData> cells,
                                      BlockLightInspector inspector, List<LocalLamp> localLamps) {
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
        return new LocalLayout(revision, cells, cells.size(), inspector, List.copyOf(localLamps), boundsCenter, boundsRadius);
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
