package willow.train.hexie.mc.neoforge1211.builder;

import java.util.ArrayDeque;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.bench.CarriageAssemblyBench.SlotState;
import willow.train.hexie.mc.neoforge1211.builder.BuilderMessages.Offset;
import willow.train.hexie.mc.neoforge1211.builder.BuilderMessages.Settings;

/** Edits live for the menu, even when a resize rebuilds all its controls. */
final class BenchDraft {
    String title, trainName;
    int floor, width, height, length;
    boolean xAxis;
    Offset offset;

    private Settings synced;
    private SlotState syncedSlot;
    private final ArrayDeque<Settings> pending = new ArrayDeque<>();
    private boolean observedAxis;
    private Offset observedOffset;

    BenchDraft(AssemblyBenchMenu menu) {
        title = menu.initialTitle();
        trainName = menu.initialTrainName();
        floor = menu.initialFloorHeight();
        width = menu.initialWidthX();
        height = menu.initialHeightY();
        length = menu.initialLengthZ();
        xAxis = observedAxis = menu.initialXAxis();
        offset = observedOffset = new Offset(menu.initialOffsetX(), menu.initialOffsetY(), menu.initialOffsetZ());
        synced = settings();
        syncedSlot = menu.initialSlotState();
    }

    private Settings settings() {
        return Settings.edit(title, floor, width, height, length, xAxis, trainName, offset);
    }

    boolean dirty() {
        return !settings().equals(synced);
    }

    Settings submit() {
        Settings next = settings();
        // Bound the history even if an older server stops replying.
        if (pending.size() == 64) pending.removeFirst();
        pending.addLast(next);
        synced = next;
        return next;
    }

    void replacedMedia() {
        pending.clear();
        syncedSlot = null;
    }

    void receive(SlotState slot, Settings next) {
        boolean sameMedia = syncedSlot == slot;
        // Clicks and scroll events can produce several ordered replies before a tick.
        // Only skip a known echo when a more recent edit is already in flight.
        if (sameMedia && next.equals(pending.pollFirst()) && !pending.isEmpty()) return;
        pending.clear();
        if (sameMedia && next.equals(synced)) return;
        if (!sameMedia || title.trim().equals(synced.title())) title = next.title();
        if (!sameMedia || trainName.strip().equals(synced.trainName())) trainName = next.trainName();
        if (!sameMedia || floor == synced.floor()) floor = next.floor();
        if (!sameMedia || width == synced.width()) width = next.width();
        if (!sameMedia || height == synced.height()) height = next.height();
        if (!sameMedia || length == synced.length()) length = next.length();
        // Axis and offset controls send immediately. A rejection restores the server geometry.
        xAxis = next.xAxis();
        offset = next.offset();
        synced = next;
        syncedSlot = slot;
    }

    /** Follow geometry edits by other players without rolling back our unacknowledged changes. */
    void observeGeometry(CarriageAssemblyBench bench) {
        boolean axis = AssemblyBenchMenu.isXAxis(bench.benchFacing());
        boolean axisChanged = observedAxis != axis;
        boolean moved = observedOffset.x() != bench.offsetX() || observedOffset.y() != bench.offsetY()
                || observedOffset.z() != bench.offsetZ();
        if (!axisChanged && !moved) return;
        observedAxis = axis;
        if (moved) observedOffset = Offset.of(bench);
        if (!pending.isEmpty()) return;
        if (axisChanged) xAxis = axis;
        if (moved) offset = observedOffset;
        synced = new Settings(synced.title(), synced.floor(), synced.width(), synced.height(),
                synced.length(), xAxis, synced.trainName(), offset);
    }
}
