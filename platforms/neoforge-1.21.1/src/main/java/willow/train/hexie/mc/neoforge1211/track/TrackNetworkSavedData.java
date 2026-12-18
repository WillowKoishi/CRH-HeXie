package willow.train.hexie.mc.neoforge1211.track;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.track.engine.EdgeGeometry;
import willow.train.hexie.track.engine.RailwayGraph;
import willow.train.hexie.track.graph.TrackNetwork;

/**
 * Per-dimension MC 1.21.1 {@link SavedData} persisting canonical Z1 {@link RailwayGraph.TrackEdge}
 * geometries ingested through API-2 {@code ExternalTrackSink} so internal track graphs survive
 * world save/reload cleanly without owning any physical Minecraft track blocks.
 */
public final class TrackNetworkSavedData extends SavedData {
    public static final String DATA_NAME = "hexie_tracks_v3";
    private static final String KEY_EDGES = "Edges";
    private static final String KEY_EDGE_ID = "EdgeId";
    private static final String KEY_FROM = "FromNode";
    private static final String KEY_TO = "ToNode";
    private static final String KEY_REV = "Revision";
    private static final String KEY_SAMPLES = "Samples";
    private static final String KEY_ROLL = "RollRad";
    private static final String KEY_CHUNKS = "Chunks";

    private final Map<Long, RailwayGraph.TrackEdge> edges = new LinkedHashMap<>();

    public static final SavedData.Factory<TrackNetworkSavedData> FACTORY =
            new SavedData.Factory<>(TrackNetworkSavedData::new, TrackNetworkSavedData::load);

    public TrackNetworkSavedData() {}

    private static TrackNetworkSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        TrackNetworkSavedData data = new TrackNetworkSavedData();
        ListTag list = tag.getList(KEY_EDGES, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag item = list.getCompound(i);
            if (!item.contains(KEY_EDGE_ID, Tag.TAG_ANY_NUMERIC)
                    || !item.contains(KEY_FROM, Tag.TAG_ANY_NUMERIC)
                    || !item.contains(KEY_TO, Tag.TAG_ANY_NUMERIC)) {
                continue;
            }
            long edgeId = item.getLong(KEY_EDGE_ID);
            long from = item.getLong(KEY_FROM);
            long to = item.getLong(KEY_TO);
            long rev = Math.max(1L, item.getLong(KEY_REV));
            long[] sampleBits = item.getLongArray(KEY_SAMPLES);
            if (sampleBits.length < 6 || sampleBits.length % 3 != 0) continue;
            List<Point3> samples = new ArrayList<>(sampleBits.length / 3);
            boolean finiteSamples = true;
            for (int j = 0; j + 2 < sampleBits.length; j += 3) {
                double x = Double.longBitsToDouble(sampleBits[j]);
                double y = Double.longBitsToDouble(sampleBits[j + 1]);
                double z = Double.longBitsToDouble(sampleBits[j + 2]);
                if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                    finiteSamples = false;
                    break;
                }
                samples.add(new Point3(x, y, z));
            }
            if (!finiteSamples || samples.size() < 2) continue;
            long[] chunkArr = item.getLongArray(KEY_CHUNKS);
            Set<Long> chunks = new LinkedHashSet<>();
            for (long c : chunkArr) chunks.add(c);
            try {
                // Old saves and level track have no roll array. A damaged optional array must not
                // discard an otherwise navigable edge or shift angles onto the wrong samples.
                List<Float> roll = readRoll(item, samples.size());
                EdgeGeometry geom = new EdgeGeometry(edgeId, from, to, rev, samples, roll);
                // Both bridges adopt unchanged geometry on startup, including its saved footprint.
                // Fill gaps left by the old 4-block sampling before the graph or trains are restored.
                if (usesSampledFootprint(geom) && chunks.addAll(TrackNetwork.collectEdgeChunks(geom))) {
                    data.setDirty();
                }
                if (chunks.isEmpty()) chunks.add(0L);
                data.edges.put(edgeId, new RailwayGraph.TrackEdge(geom, chunks));
            } catch (IllegalArgumentException ignored) {
                // Skip malformed edge entry instead of aborting SavedData.load().
            }
        }
        return data;
    }

    private static List<Float> readRoll(CompoundTag item, int sampleCount) {
        int[] bits = item.getIntArray(KEY_ROLL);
        if (bits.length != sampleCount) return List.of();
        List<Float> roll = new ArrayList<>(sampleCount);
        for (int raw : bits) {
            float value = Float.intBitsToFloat(raw);
            if (!Float.isFinite(value)) return List.of();
            roll.add(value);
        }
        return roll;
    }

    private static boolean usesSampledFootprint(EdgeGeometry edge) {
        // Match both edge and node namespaces without loading optional mods. Other backends
        // can own a single chunk even when their last sample lies on the next chunk boundary.
        long edgeTag = edge.edgeId() >>> 56;
        long fromTag = edge.fromNode() >>> 56;
        long toTag = edge.toNode() >>> 56;
        return (edgeTag == 0x7D && fromTag == 0x7C && toTag == 0x7C)  // Create (including RailX)
                || (edgeTag == 0x7A && fromTag == 0x79 && toTag == 0x79); // MTR
    }

    public static TrackNetworkSavedData getOrCreate(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    public void putEdge(RailwayGraph.TrackEdge edge) {
        if (edge == null) return;
        edges.put(edge.geometry().edgeId(), edge);
        setDirty();
    }

    public void removeEdge(long edgeId) {
        if (edges.remove(edgeId) != null) setDirty();
    }

    public List<RailwayGraph.TrackEdge> snapshotEdges() {
        return List.copyOf(edges.values());
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (RailwayGraph.TrackEdge edge : edges.values()) {
            CompoundTag item = new CompoundTag();
            EdgeGeometry g = edge.geometry();
            item.putLong(KEY_EDGE_ID, g.edgeId());
            item.putLong(KEY_FROM, g.fromNode());
            item.putLong(KEY_TO, g.toNode());
            item.putLong(KEY_REV, g.geometryRevision());
            List<Point3> pts = g.samples();
            long[] sampleBits = new long[pts.size() * 3];
            for (int i = 0; i < pts.size(); i++) {
                Point3 p = pts.get(i);
                sampleBits[i * 3] = Double.doubleToRawLongBits(p.x());
                sampleBits[i * 3 + 1] = Double.doubleToRawLongBits(p.y());
                sampleBits[i * 3 + 2] = Double.doubleToRawLongBits(p.z());
            }
            item.putLongArray(KEY_SAMPLES, sampleBits);
            if (g.hasCant()) {
                int[] roll = new int[pts.size()];
                for (int i = 0; i < roll.length; i++) roll[i] = Float.floatToRawIntBits(g.rollRad().get(i));
                item.putIntArray(KEY_ROLL, roll);
            }
            long[] chunks = edge.chunks().stream().mapToLong(Long::longValue).toArray();
            item.putLongArray(KEY_CHUNKS, chunks);
            list.add(item);
        }
        tag.put(KEY_EDGES, list);
        return tag;
    }
}
