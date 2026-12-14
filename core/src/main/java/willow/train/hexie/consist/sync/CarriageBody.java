package willow.train.hexie.consist.sync;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * Immutable carriage body snapshot at a specific content revision.
 *
 * <p>Live cells always track network content. Layout retains the most recent structural snapshot
 * across motion-only patches. The previous collision volume stays usable until its replacement arrives.
 */
public record CarriageBody<B>(
        long contentRevision,
        Map<Cell, BlockStateData> cells,
        Optional<B> baked,
        Layout layout,
        long collisionRevision
) implements VehicleSyncTypes.CarriageContent {
    public record Layout(long revision, Map<Cell, BlockStateData> cells) {
        public Layout {
            cells = Map.copyOf(cells);
        }
    }

    public CarriageBody(long contentRevision, Map<Cell, BlockStateData> cells, Optional<B> baked) {
        this(contentRevision, cells, baked, null, contentRevision);
    }

    public CarriageBody {
        if (!(cells instanceof LiveCells)) cells = Map.copyOf(cells);
        Objects.requireNonNull(baked, "baked");
        if (layout == null) layout = new Layout(contentRevision, cells);
    }

    /** Motion only replaces existing cells. Keep a single immutable set of differences from the layout. */
    Map<Cell, BlockStateData> withMotion(List<SyncMessage.CellChange> changes) {
        var overrides = cells instanceof LiveCells live ? new HashMap<>(live.overrides) : new HashMap<Cell, BlockStateData>();
        for (var change : changes) {
            Cell key = change.cell();
            var base = layout.cells().get(key);
            var next = change.block().orElseThrow();
            if (base == null) throw new IllegalArgumentException("Motion cannot add a cell");
            if (base.equals(next)) overrides.remove(key);
            else overrides.put(key, next);
        }
        return overrides.isEmpty() ? layout.cells() : new LiveCells(layout.cells(), Map.copyOf(overrides));
    }

    private static final class LiveCells extends AbstractMap<Cell, BlockStateData> {
        private final Map<Cell, BlockStateData> base, overrides;

        LiveCells(Map<Cell, BlockStateData> base, Map<Cell, BlockStateData> overrides) {
            this.base = base;
            this.overrides = overrides;
        }

        @Override public int size() { return base.size(); }
        @Override public boolean containsKey(Object key) { return base.containsKey(key); }
        @Override public Set<Cell> keySet() { return base.keySet(); }
        @Override public BlockStateData get(Object key) {
            var value = overrides.get(key);
            return value != null ? value : base.get(key);
        }

        @Override public Set<Entry<Cell, BlockStateData>> entrySet() {
            return new AbstractSet<>() {
                @Override public int size() { return base.size(); }
                @Override public Iterator<Entry<Cell, BlockStateData>> iterator() {
                    var entries = base.entrySet().iterator();
                    return new Iterator<>() {
                        @Override public boolean hasNext() { return entries.hasNext(); }
                        @Override public Entry<Cell, BlockStateData> next() {
                            var entry = entries.next();
                            var value = overrides.get(entry.getKey());
                            return value == null ? entry : Map.entry(entry.getKey(), value);
                        }
                    };
                }
            };
        }
    }

    /** Returns a copy of this body carrying {@code nextBaked} at the same revision and cell map. */
    public CarriageBody<B> withBaked(B nextBaked) {
        return new CarriageBody<>(contentRevision, cells, Optional.ofNullable(nextBaked), layout, collisionRevision);
    }
}
