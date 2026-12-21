package willow.train.hexie.compat.create.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.simibubi.create.content.trains.track.BezierConnection;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import dev.engine_room.flywheel.api.event.ReloadLevelRendererEvent;
import dev.engine_room.flywheel.api.visualization.VisualizationManager;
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
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.common.NeoForge;
import willow.train.hexie.compat.create.blocks.BallastData;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries;
import willow.train.hexie.compat.create.blocks.CreateTrackRegistries.TrackBed;
import willow.train.hexie.compat.create.client.BallastMesh.Quad;
import willow.train.hexie.compat.create.client.BallastRegionRendering.MaterialKey;
import willow.train.hexie.compat.create.client.BallastRegionRendering.Region;

import static willow.train.hexie.compat.create.client.BallastRegionRendering.lastCamera;
import static willow.train.hexie.compat.create.client.BallastRegionRendering.lightBit;
import static willow.train.hexie.compat.create.client.BallastRegionRendering.nextViewCheck;
import static willow.train.hexie.compat.create.client.BallastRegionRendering.regionKey;

/** Tracks loaded curved ballast/slab beds and dispatches builds to Flywheel or region buffers. */
public final class BallastCurveBuffers {
    public static final Map<BezierConnection, Entry> CURVES = new IdentityHashMap<>();
    private static final Map<TrackBlockEntity, Set<BezierConnection>> TRACKS = new IdentityHashMap<>();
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
            for (var target : track.getConnections().keySet()) {
                if (cachedLevel.isLoaded(target)
                        && cachedLevel.getBlockEntity(target) instanceof TrackBlockEntity other) {
                    changed.putIfAbsent(other, false);
                }
            }
        }
        changed.forEach(BallastCurveBuffers::synchronize);
    }

    private static void synchronize(TrackBlockEntity be, boolean removed) {
        var previous = TRACKS.remove(be);
        Set<BezierConnection> current = identitySet();
        if (!removed && cachedLevel != null && be.getLevel() == cachedLevel
                && !be.isRemoved() && be instanceof BallastData data) {
            for (var curve : be.getConnections().values()) {
                current.add(curve);
                OWNERS.put(curve, be);
                TrackBed bed = CreateTrackRegistries.bed(curve.getMaterial());
                boolean slab = bed == TrackBed.SLAB;
                if (!curve.isPrimary() || (!slab && bed != TrackBed.BALLAST)) {
                    var entry = CURVES.remove(curve);
                    if (entry != null) {
                        remove(entry);
                    }
                    continue;
                }
                var texture = slab ? Blocks.SMOOTH_STONE.defaultBlockState() : data.hexie$getBallast(curve.getKey());
                var entry = CURVES.get(curve);
                var ends = BallastCurveGeometry.curveEnds(curve, cachedLevel, entry == null ? null : entry.ends);
                if (entry == null || entry.changed(be, texture, slab, ends)) {
                    if (entry != null) {
                        remove(entry);
                    }
                    entry = new Entry(curve, be, texture, slab, ends);
                    CURVES.put(curve, entry);
                    pending.add(entry);
                    refreshQueue = true;
                }
            }
        }
        if (previous != null) {
            for (var curve : previous) {
                if (current.contains(curve) || OWNERS.get(curve) != be) {
                    continue;
                }
                OWNERS.remove(curve);
                var entry = CURVES.remove(curve);
                if (entry != null) {
                    remove(entry);
                }
            }
        }
        if (!current.isEmpty()) {
            TRACKS.put(be, current);
        }
        if (pending.isEmpty()) {
            ready.clear();
        }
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
        final BezierConnection curve;
        final TrackBlockEntity owner;
        final MaterialKey material;
        final BallastCurveGeometry.CurveEnds ends;
        final AABB bounds;
        final Vec3 start;
        final Vec3 end;
        final Vec3 axis1;
        final Vec3 axis2;
        final Vec3 normal1;
        final Vec3 normal2;
        final List<CurveBedBatch.Piece> pieces = new ArrayList<>();
        CurveBedEffect effect;
        ResourceLocation tile;

        Entry(BezierConnection curve, TrackBlockEntity owner, BlockState texture,
              boolean slab, BallastCurveGeometry.CurveEnds ends) {
            this.curve = curve.clone();
            this.owner = owner;
            this.material = new MaterialKey(texture, slab);
            this.ends = ends;
            this.bounds = this.curve.getBounds().inflate(2);
            this.start = curve.starts.getFirst();
            this.end = curve.starts.getSecond();
            this.axis1 = curve.axes.getFirst();
            this.axis2 = curve.axes.getSecond();
            this.normal1 = curve.normals.getFirst();
            this.normal2 = curve.normals.getSecond();
        }

        boolean changed(TrackBlockEntity be, BlockState texture, boolean slab, BallastCurveGeometry.CurveEnds ends) {
            var current = be.getConnections().get(curve.getKey());
            return owner != be || material.texture() != texture || material.slab() != slab || !this.ends.equals(ends)
                    || current == null
                    || !start.equals(current.starts.getFirst()) || !end.equals(current.starts.getSecond())
                    || !axis1.equals(current.axes.getFirst()) || !axis2.equals(current.axes.getSecond())
                    || !normal1.equals(current.normals.getFirst()) || !normal2.equals(current.normals.getSecond());
        }

        private void releaseEffect() {
            if (visuals != null && effect != null) visuals.effects().queueRemove(effect);
            effect = null;
        }

        void build(ClientLevel level) {
            var mesh = material.slab()
                    ? SlabTrackModels.curve(curve, ends)
                    : BallastCurveGeometry.curve(curve, ends);
            var pos = owner.getBlockPos();
            if (mesh.isEmpty()) {
                return;
            }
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
