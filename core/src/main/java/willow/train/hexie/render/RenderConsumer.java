package willow.train.hexie.render;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import willow.train.hexie.base.spatial.model.Cell;

/**
 * API-6 unidirectional render SPI ({@code Core -> Renderer}).
 * Platform client adapters (1.21.1 NeoForge standalone renderer, 1.20.1 Forge renderer adapter, or headless tests)
 * register an implementation on {@link willow.train.hexie.HexieCore#renderer()}.
 */
public interface RenderConsumer {
    void accept(RenderSubmission submission);

    default void onGroupRemoved(long groupId) {}

    default void clear() {}

    /** Channel D — Renders an immediate GUI 3D viewport via the active standalone renderer. */
    default void renderGuiViewport(Viewport3DRequest request, int screenX, int screenY, int width, int height) {}

    /** Channel D — Renders a 3D viewport using caller column-major 4x4 modelView and projection matrices (e.g. held items). */
    default void renderViewportWithMatrices(Viewport3DRequest request, float[] modelView16, float[] projection16) {}

    /** Channel F — Atomically replaces active world-anchored parametric window cutouts. */
    default void replaceWorldOpenings(List<OpeningCutoutSubmission> openings) {}

    /**
     * Channel F — Atomically replaces active world-anchored parametric window cutouts and the set of
     * world block cells rendered externally as unified cut clusters (omitted from chunk terrain meshes).
     */
    default void replaceWorldOpenings(List<OpeningCutoutSubmission> openings, Set<Cell> externallyRenderedCuts) {
        replaceWorldOpenings(openings);
    }

    /** Channel F — Queries whether a world block cell is currently externally rendered as a cutout. */
    default boolean isWorldCellCutout(int x, int y, int z) {
        return false;
    }

    final class Registry {
        private final CopyOnWriteArrayList<RenderConsumer> consumers = new CopyOnWriteArrayList<>();

        public void register(RenderConsumer consumer) {
            Objects.requireNonNull(consumer, "consumer");
            if (!consumers.contains(consumer)) {
                consumers.add(consumer);
            }
        }

        public void unregister(RenderConsumer consumer) {
            if (consumer != null) {
                consumers.remove(consumer);
            }
        }

        public List<RenderConsumer> consumers() {
            return List.copyOf(consumers);
        }

        public void submit(RenderSubmission submission) {
            Objects.requireNonNull(submission, "submission");
            for (RenderConsumer consumer : consumers) {
                consumer.accept(submission);
            }
        }

        public void notifyGroupRemoved(long groupId) {
            for (RenderConsumer consumer : consumers) {
                consumer.onGroupRemoved(groupId);
            }
        }

        public void clearAll() {
            for (RenderConsumer consumer : consumers) {
                consumer.clear();
            }
        }

        public void renderGuiViewport(Viewport3DRequest request, int screenX, int screenY, int width, int height) {
            if (request == null) return;
            for (RenderConsumer consumer : consumers) {
                consumer.renderGuiViewport(request, screenX, screenY, width, height);
            }
        }

        public void renderViewportWithMatrices(Viewport3DRequest request, float[] modelView16, float[] projection16) {
            if (request == null || modelView16 == null || projection16 == null) return;
            for (RenderConsumer consumer : consumers) {
                consumer.renderViewportWithMatrices(request, modelView16, projection16);
            }
        }

        public void replaceWorldOpenings(List<OpeningCutoutSubmission> openings) {
            List<OpeningCutoutSubmission> list = openings == null ? List.of() : List.copyOf(openings);
            for (RenderConsumer consumer : consumers) {
                consumer.replaceWorldOpenings(list);
            }
        }

        public void replaceWorldOpenings(List<OpeningCutoutSubmission> openings, Set<Cell> externallyRenderedCuts) {
            List<OpeningCutoutSubmission> list = openings == null ? List.of() : List.copyOf(openings);
            Set<Cell> cuts = externallyRenderedCuts == null ? Set.of() : Set.copyOf(externallyRenderedCuts);
            for (RenderConsumer consumer : consumers) {
                consumer.replaceWorldOpenings(list, cuts);
            }
        }

        public boolean isWorldCellCutout(int x, int y, int z) {
            for (RenderConsumer consumer : consumers) {
                if (consumer.isWorldCellCutout(x, y, z)) return true;
            }
            return false;
        }
    }
}
