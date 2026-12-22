package willow.train.hexie.compat.mtr.track;

import org.mtr.core.data.Rail;
import org.mtr.core.simulation.Simulator;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArraySet;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectIterator;

/** MTR add-ons can edit Data's public sets without calling Data.sync(). */
public final class MtrTrackSet<T> extends ObjectArraySet<T> {
    private final Simulator owner;

    public MtrTrackSet(Simulator owner) {
        this.owner = owner;
    }

    @Override
    public ObjectArraySet<T> clone() {
        return new ObjectArraySet<>(this);
    }

    private void changed(Object item, boolean present) {
        if (this == (Object) owner.rails) MtrSimulatorFeed.railEdited(owner, (Rail) item, present);
        else MtrSimulatorFeed.dataChanged(owner);
    }

    @Override
    public boolean add(T value) {
        if (!super.add(value)) return false;
        changed(value, true);
        return true;
    }

    @Override
    public boolean remove(Object value) {
        if (!super.remove(value)) return false;
        changed(value, false);
        return true;
    }

    @Override
    public void clear() {
        if (isEmpty()) return;
        super.clear();
        changed(null, false);
    }

    @Override
    public ObjectIterator<T> iterator() {
        ObjectIterator<T> source = super.iterator();
        return new ObjectIterator<>() {
            private T last;
            @Override public boolean hasNext() { return source.hasNext(); }
            @Override public T next() { return last = source.next(); }
            @Override public void remove() {
                source.remove();
                changed(last, false);
            }
        };
    }
}
