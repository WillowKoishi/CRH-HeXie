package willow.train.hexie.running.feedback;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import willow.train.hexie.consist.model.ConsistTopology;

/**
 * API-2 Outbound SPI: passive projection feed from HeXie core to optional external railway layers.
 *
 * <p>Hard architectural invariant: sinks MUST NOT create, destroy, relocate, auto-reattach, or
 * overwrite poses of any HeXie consist. They only observe lifecycle events and per-tick {@code deltaS}.
 */
public interface TrainMotionFeedbackSink {
    default void onConsistCreated(ConsistTopology topology) {}

    default void onConsistChanged(ConsistTopology topology) {}

    default void onConsistRemoved(UUID trainId) {}

    default void onMotionStep(ConsistMotionStep step) {}

    /** Thread-safe fan-out registry dispatching to all registered passive sinks. */
    final class Registry implements TrainMotionFeedbackSink {
        private final List<TrainMotionFeedbackSink> sinks = new CopyOnWriteArrayList<>();

        public void register(TrainMotionFeedbackSink sink) {
            sinks.add(Objects.requireNonNull(sink, "sink"));
        }

        public void unregister(TrainMotionFeedbackSink sink) {
            sinks.remove(sink);
        }

        public int size() { return sinks.size(); }

        @Override
        public void onConsistCreated(ConsistTopology topology) {
            for (TrainMotionFeedbackSink sink : sinks) sink.onConsistCreated(topology);
        }

        @Override
        public void onConsistChanged(ConsistTopology topology) {
            for (TrainMotionFeedbackSink sink : sinks) sink.onConsistChanged(topology);
        }

        @Override
        public void onConsistRemoved(UUID trainId) {
            for (TrainMotionFeedbackSink sink : sinks) sink.onConsistRemoved(trainId);
        }

        @Override
        public void onMotionStep(ConsistMotionStep step) {
            for (TrainMotionFeedbackSink sink : sinks) sink.onMotionStep(step);
        }
    }
}
