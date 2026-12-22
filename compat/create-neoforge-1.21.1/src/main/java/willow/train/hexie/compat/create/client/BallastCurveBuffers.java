package willow.train.hexie.compat.create.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import dev.engine_room.flywheel.api.event.ReloadLevelRendererEvent;
import dev.engine_room.flywheel.api.visualization.VisualizationManager;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import org.slf4j.Logger;
import willow.train.hexie.compat.create.blocks.BallastData;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries.TrackBed;
import willow.train.hexie.compat.create.client.BallastCurveGeometry.CurveEnds;
import willow.train.hexie.compat.create.client.BallastMesh.Quad;
import willow.train.hexie.compat.create.client.BallastRegionRendering.MaterialKey;
import willow.train.hexie.compat.create.client.BallastRegionRendering.Region;

import static willow.train.hexie.compat.create.client.BallastRegionRendering.lastCamera;
import static willow.train.hexie.compat.create.client.BallastRegionRendering.lightBit;
import static willow.train.hexie.compat.create.client.BallastRegionRendering.nextViewCheck;
import static willow.train.hexie.compat.create.client.BallastRegionRendering.regionKey;

/** Tracks loaded curved ballast/slab beds and dispatches builds to Flywheel or region buffers. */
public final class BallastCurveBuffers {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final Map<BezierConnection, Entry> CURVES = new IdentityHashMap<>();
    private static final Map<TrackBlockEntity, Map<BlockPos, BezierConnection>> TRACKS = new IdentityHashMap<>();
    // The secondary may already have an empty connection map by the time its update arrives.
    private static final Long2ObjectOpenHashMap<Map<BlockPos, Set<TrackBlockEntity>>> INBOUND = new Long2ObjectOpenHashMap<>();
    private enum Failure { INVALID_ENDPOINT, MISSING_REVERSE, INVALID_SAMPLES, INVALID_SUBDIVISION }
    private static final Map<TrackBlockEntity, Map<BlockPos, Failure>> rejected = new IdentityHashMap<>();
    private static final Map<BezierConnection, TrackBlockEntity> OWNERS = new IdentityHashMap<>();
    private static final Map<TrackBlockEntity, Boolean> dirtyTracks = new IdentityHashMap<>();
    private static final Set<BezierConnection> dirtyCurves = identitySet();
    public static final Set<Entry> pending = new LinkedHashSet<>();
    public static final ArrayDeque<Entry> ready = new ArrayDeque<>();
    public static boolean refreshQueue;
    public static final Map<Long, Region> REGIONS = new ConcurrentHashMap<>();
    public static volatile ClientLevel cachedLevel;
    public static VisualizationManager visuals;
    private static volatile boolean reloadRequested;

    private BallastCurveBuffers() {}

    private static <T> Set<T> identitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    public static void changed(TrackBlockEntity track) {
        if (!(track.getLevel() instanceof ClientLevel)) {
            return;
        }
        synchronized (dirtyTracks) {
            dirtyTracks.put(track, false);
        }
    }

    public static void removed(TrackBlockEntity track) {
        if (!(track.getLevel() instanceof ClientLevel)) {
            return;
        }
        synchronized (dirtyTracks) {
            dirtyTracks.put(track, true);
        }
    }

    public static void changed(BezierConnection curve) {
        if (curve == null) {
            return;
        }
        synchronized (dirtyCurves) {
            dirtyCurves.add(curve);
        }
    }

    public static void register(IEventBus modBus) {
        NeoForge.EVENT_BUS.addListener(BallastRegionRendering::renderWorld);
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Load event) -> {
            if (event.getLevel() != cachedLevel) return;
            // A chunk can return with air where a secondary used to be, with no BE event at all.
            var targets = INBOUND.get(event.getChunk().getPos().toLong());
            if (targets != null) targets.values().forEach(owners -> owners.forEach(BallastCurveBuffers::changed));
        });
        NeoForge.EVENT_BUS.addListener((ReloadLevelRendererEvent event) -> {
            if (event.level() == cachedLevel) {
                clear();
            }
        });
        modBus.addListener((ModelEvent.BakingCompleted event) -> {
            BallastModels.clear();
            RenderSystem.recordRenderCall(BallastCurveBuffers::clear);
        });
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
            prepare();
            CurveBedTexture.refreshAnimations();
        });
    }

    public static void clear() {
        reloadRequested = true;
    }

    private static void releaseRendering(boolean rebuild) {
        for (var entry : CURVES.values()) {
            entry.releaseEffect();
            entry.tile = null;
            entry.pieces.clear();
        }
        REGIONS.values().forEach(region -> region.batches.values().forEach(CurveBedBatch::close));
        REGIONS.clear();
        pending.clear();
        ready.clear();
        CurveBedTexture.clear();
        if (rebuild) {
            pending.addAll(CURVES.values());
        }
        refreshQueue = rebuild && !pending.isEmpty();
        lastCamera = null;
        nextViewCheck = 0;
    }

    public static void prepare() {
        ClientLevel level = Minecraft.getInstance().level;
        var manager = level == null ? null : VisualizationManager.get(level);
        if (level != cachedLevel) {
            releaseRendering(false);
            CURVES.clear();
            TRACKS.clear();
            INBOUND.clear();
            rejected.clear();
            OWNERS.clear();
            cachedLevel = level;
            visuals = manager;
            reloadRequested = false;
        } else if (reloadRequested || visuals != manager) {
            releaseRendering(true);
            visuals = manager;
            reloadRequested = false;
        }
        synchronized (dirtyCurves) {
            synchronized (dirtyTracks) {
                for (var curve : dirtyCurves) {
                    var owner = OWNERS.get(curve);
                    if (owner != null) {
                        dirtyTracks.putIfAbsent(owner, false);
                    }
                }
            }
            dirtyCurves.clear();
        }
        Map<TrackBlockEntity, Boolean> changed;
        synchronized (dirtyTracks) {
            if (dirtyTracks.isEmpty()) {
                return;
            }
            changed = new IdentityHashMap<>(dirtyTracks);
            dirtyTracks.clear();
        }
        for (var track : List.copyOf(changed.keySet())) {
            if (cachedLevel == null || track.getLevel() != cachedLevel) {
                continue;
            }
            BlockPos pos = track.getBlockPos();
            var targets = INBOUND.get(ChunkPos.asLong(pos));
            if (targets == null) continue;
            var owners = targets.get(pos);
            if (owners != null) owners.forEach(owner -> changed.putIfAbsent(owner, false));
        }
        changed.forEach(BallastCurveBuffers::synchronize);
    }

    private static TrackBlockEntity liveTrack(ClientLevel level, BlockPos pos) {
        if (!level.isLoaded(pos) || !(level.getBlockState(pos).getBlock() instanceof ITrackBlock)) {
            return null;
        }
        return level.getBlockEntity(pos) instanceof TrackBlockEntity track
                && !track.isRemoved() && track.getLevel() == level ? track : null;
    }

    private static CurveEnds resolveEnds(ClientLevel level, TrackBlockEntity owner, BezierConnection curve, Entry previous) {
        BlockPos start = owner.getBlockPos();
        BlockPos end = curve.getKey();
        var first = BallastCurveGeometry.placedEnd(owner.getBlockState());
        boolean disconnected = rejected.getOrDefault(owner, Map.of()).get(end) == Failure.MISSING_REVERSE;
        if (!level.isLoaded(end)) {
            // An unloaded chunk is not evidence of a broken connection. Keep long curves visible,
            // but never resurrect a known broken link just because the opposite end unloaded.
            if (disconnected) return null;
            return new CurveEnds(first, previous == null
                    ? BallastCurveGeometry.inferredEnd(curve, false) : previous.ends.second());
        }
        var other = liveTrack(level, end);
        var reverse = other == null ? null : other.getConnections().get(start);
        if (reverse == null || reverse.isPrimary() || !end.equals(reverse.bePositions.getFirst())
                || !start.equals(reverse.getKey())) {
            return null;
        }
        // This end can unload again while the mesh is still waiting to enter the view.
        if (disconnected) clearRejection(owner, end);
        return new CurveEnds(first, BallastCurveGeometry.placedEnd(other.getBlockState()));
    }

    private static void synchronize(TrackBlockEntity be, boolean removed) {
        var previous = TRACKS.getOrDefault(be, Map.of());
        Map<BlockPos, BezierConnection> current = Map.of();
        if (!removed && cachedLevel != null && be.getLevel() == cachedLevel && !be.isRemoved()
                && be instanceof BallastData && liveTrack(cachedLevel, be.getBlockPos()) == be) {
            current = be.getConnections();
        }
        for (var old : previous.entrySet()) {
            var curve = old.getValue();
            BlockPos target = old.getKey();
            var replacement = current.get(target);
            if (replacement == curve) continue;
            if (curve.isPrimary() && (replacement == null || !replacement.isPrimary())) {
                unwatch(be, target);
            }
            if (OWNERS.remove(curve, be)) discard(curve);
        }
        for (var link : current.entrySet()) {
            BlockPos target = link.getKey();
            var curve = link.getValue();
            OWNERS.put(curve, be);
            if (curve.isPrimary()) synchronizeBed(be, target, curve);
        }
        if (current.isEmpty()) TRACKS.remove(be);
        else if (!current.equals(previous)) TRACKS.put(be, new HashMap<>(current));
        if (pending.isEmpty()) ready.clear();
    }

    private static void unwatch(TrackBlockEntity owner, BlockPos target) {
        long chunk = ChunkPos.asLong(target);
        var targets = INBOUND.get(chunk);
        if (targets == null) return;
        var owners = targets.get(target);
        if (owners == null || !owners.remove(owner)) return;
        if (owners.isEmpty()) targets.remove(target);
        if (targets.isEmpty()) INBOUND.remove(chunk);
        clearRejection(owner, target);
    }

    private static void synchronizeBed(TrackBlockEntity be, BlockPos target, BezierConnection curve) {
        TrackBed bed = CreateTrackRegistries.bed(curve.getMaterial());
        boolean slab = bed == TrackBed.SLAB;
        if (!slab && bed != TrackBed.BALLAST) {
            discard(curve);
            unwatch(be, target);
            return;
        }
        INBOUND.computeIfAbsent(ChunkPos.asLong(target), ignored -> new HashMap<>())
                .computeIfAbsent(target, ignored -> Collections.newSetFromMap(new IdentityHashMap<>(1))).add(be);
        if (!target.equals(curve.getKey()) || !be.getBlockPos().equals(curve.bePositions.getFirst())
                || target.equals(be.getBlockPos()) || cachedLevel.isOutsideBuildHeight(target)
                || !BallastCurveGeometry.validAnchor(curve, true) || !BallastCurveGeometry.validAnchor(curve, false)) {
            discard(curve);
            reject(be, target, curve, Failure.INVALID_ENDPOINT, null);
            return;
        }
        var entry = CURVES.get(curve);
        var ends = resolveEnds(cachedLevel, be, curve, entry);
        if (ends == null) {
            discard(curve);
            reject(be, target, curve, Failure.MISSING_REVERSE, null);
            return;
        }
        var texture = slab ? Blocks.SMOOTH_STONE.defaultBlockState() : ((BallastData) be).hexie$getBallast(target);
        if (entry != null && !entry.changed(be, texture, slab, ends)) return;
        if (entry != null) remove(entry);
        entry = new Entry(curve, be, texture, slab, ends);
        CURVES.put(curve, entry);
        pending.add(entry);
        refreshQueue = true;
    }

    private static void reject(TrackBlockEntity owner, BlockPos target, BezierConnection curve, Failure failure,
                               TrackBedSampling.Sample sample) {
        if (rejected.computeIfAbsent(owner, ignored -> new HashMap<>()).put(target, failure) == failure) return;
        var dimension = owner.getLevel().dimension().location();
        var bed = CreateTrackRegistries.bed(curve.getMaterial());
        if (sample == null) {
            LOGGER.warn("Skipping {} track bed {} -> {} in {}: {}", bed, owner.getBlockPos(), target, dimension, failure);
            return;
        }
        int last = sample.maxStepEnd();
        int first = Math.max(0, last - 1);
        LOGGER.warn("Skipping {} track bed {} -> {} in {}: {} (samples={}, maxStep={}, length={}, interval={}..{}, t={}..{})",
                bed, owner.getBlockPos(), target, dimension, failure, sample.stations().length, sample.maxStep(),
                sample.length(), first, last, curve.getSegmentT(first), curve.getSegmentT(last));
    }

    private static void clearRejection(TrackBlockEntity owner, BlockPos target) {
        var targets = rejected.get(owner);
        if (targets != null && targets.remove(target) != null && targets.isEmpty()) rejected.remove(owner);
    }

    private static void discard(BezierConnection curve) {
        var entry = CURVES.remove(curve);
        if (entry != null) remove(entry);
    }

    public static void remove(Entry entry) {
        if (pending.remove(entry)) ready.remove(entry);
        entry.releaseEffect();
        for (var piece : entry.pieces) {
            var region = REGIONS.get(piece.region);
            if (region == null) {
                continue;
            }
            var batch = region.batches.get(entry.material);
            if (batch != null && batch.remove(piece)) {
                batch.close();
                region.batches.remove(entry.material);
                if (region.batches.isEmpty()) {
                    REGIONS.remove(piece.region);
                }
            }
        }
        entry.pieces.clear();
        if (entry.tile != null) {
            CurveBedTexture.release(entry.tile);
            entry.tile = null;
        }
    }

    public static final class Entry {
        final BezierConnection source;
        final BezierConnection curve;
        final TrackBlockEntity owner;
        final MaterialKey material;
        final CurveEnds ends;
        final AABB bounds;
        final List<CurveBedBatch.Piece> pieces = new ArrayList<>();
        CurveBedEffect effect;
        ResourceLocation tile;

        Entry(BezierConnection curve, TrackBlockEntity owner, BlockState texture,
              boolean slab, CurveEnds ends) {
            this.source = curve;
            this.curve = curve.clone();
            this.owner = owner;
            this.material = new MaterialKey(texture, slab);
            this.ends = ends;
            this.bounds = this.curve.getBounds().inflate(2);
        }

        boolean changed(TrackBlockEntity be, BlockState texture, boolean slab, CurveEnds ends) {
            return owner != be || material.texture() != texture || material.slab() != slab || !this.ends.equals(ends)
                    || !curve.starts.getFirst().equals(source.starts.getFirst())
                    || !curve.starts.getSecond().equals(source.starts.getSecond())
                    || !curve.axes.getFirst().equals(source.axes.getFirst())
                    || !curve.axes.getSecond().equals(source.axes.getSecond())
                    || !curve.normals.getFirst().equals(source.normals.getFirst())
                    || !curve.normals.getSecond().equals(source.normals.getSecond());
        }

        private void releaseEffect() {
            if (visuals != null && effect != null) visuals.effects().queueRemove(effect);
            effect = null;
        }

        void build(ClientLevel level) {
            var pos = owner.getBlockPos();
            var target = curve.getKey();
            if (liveTrack(level, pos) != owner || owner.getConnections().get(target) != source
                    || !ends.equals(resolveEnds(level, owner, source, this))) {
                discard(source);
                BallastCurveBuffers.changed(owner);
                return;
            }
            var frames = BallastCurveGeometry.curveFrames(curve, ends);
            var sample = TrackBedSampling.sample(frames);
            if (sample.indices().length < 2) {
                reject(owner, target, curve, Failure.INVALID_SAMPLES, sample);
                return;
            }
            var mesh = material.slab()
                    ? SlabTrackModels.curve(curve, ends, frames, sample)
                    : BallastMesh.sweepCurve(sample.retained(frames));
            if (mesh.isEmpty()) {
                reject(owner, target, curve, Failure.INVALID_SUBDIVISION, sample);
                return;
            }
            clearRejection(owner, target);
            var texture = BallastModels.material(material.texture());
            tile = texture.curveTexture(!material.slab());
            if (visuals != null) {
                effect = new CurveBedEffect(level, pos, CurveBedModel.of(mesh, tile), texture.color(),
                        CurveBedModel.lightSections(pos, mesh));
                visuals.effects().queueAdd(effect);
                return;
            }
            var bySection = new HashMap<Long, List<Quad>>();
            for (var q : mesh) {
                long section = SectionPos.asLong(CurveBedBatch.lightProbe(pos, q));
                bySection.computeIfAbsent(section, unused -> new ArrayList<>()).add(q);
            }
            for (var part : bySection.entrySet()) {
                long section = part.getKey();
                int sx = SectionPos.x(section);
                int sy = SectionPos.y(section);
                int sz = SectionPos.z(section);
                long key = regionKey(sx, sy, sz);
                var region = REGIONS.computeIfAbsent(key, Region::new);
                var batch = region.batches.computeIfAbsent(material, unused -> new CurveBedBatch(texture.color(), tile));
                var piece = batch.add(level, key, lightBit(sx, sy, sz), pos, region.origin, part.getValue());
                pieces.add(piece);
            }
        }
    }
}
