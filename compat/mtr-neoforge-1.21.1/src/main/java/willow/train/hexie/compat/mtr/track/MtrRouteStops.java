package willow.train.hexie.compat.mtr.track;

import java.util.Collection;
import java.util.Comparator;
import java.util.function.Predicate;
import org.mtr.core.simulation.Simulator;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectList;

/** Route.getRoutePlatforms() exposes this list for direct edits, including reordering existing stops. */
public final class MtrRouteStops<T> extends ObjectArrayList<T> {
    private final Simulator owner;

    public MtrRouteStops(Simulator owner) {
        this.owner = owner;
    }

    @Override public ObjectArrayList<T> clone() { return new ObjectArrayList<>(this); }

    private void changed() {
        MtrSimulatorFeed.dataChanged(owner);
    }

    private boolean changed(boolean modified) {
        if (modified) changed();
        return modified;
    }

    @Override public boolean add(T item) { return changed(super.add(item)); }
    @Override public void add(int index, T item) { super.add(index, item); changed(); }
    @Override public T remove(int index) { T old = super.remove(index); changed(); return old; }
    @Override public T set(int index, T item) {
        T old = super.set(index, item);
        if (old != item) changed();
        return old;
    }
    @Override public void clear() { if (!isEmpty()) { super.clear(); changed(); } }
    @Override public void size(int count) { if (count != size()) { super.size(count); changed(); } }
    @Override public boolean addAll(int i, Collection<? extends T> c) { return changed(super.addAll(i, c)); }
    @Override public boolean addAll(int i, ObjectList<? extends T> c) { return changed(super.addAll(i, c)); }
    @Override public boolean removeAll(Collection<?> c) { return changed(super.removeAll(c)); }
    @Override public boolean removeIf(Predicate<? super T> filter) { return changed(super.removeIf(filter)); }
    @Override public void removeElements(int from, int to) { super.removeElements(from, to); if (from != to) changed(); }
    @Override public void addElements(int i, T[] items, int off, int len) { super.addElements(i, items, off, len); if (len > 0) changed(); }
    @Override public void setElements(int i, T[] items, int off, int len) { super.setElements(i, items, off, len); if (len > 0) changed(); }
    @Override public void sort(Comparator<? super T> order) { super.sort(order); if (size() > 1) changed(); }
    @Override public void unstableSort(Comparator<? super T> order) { super.unstableSort(order); if (size() > 1) changed(); }
}
