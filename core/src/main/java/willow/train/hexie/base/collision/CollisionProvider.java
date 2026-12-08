package willow.train.hexie.base.collision;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import willow.train.hexie.base.spatial.model.AABB;

/**
 * API-3: Unified collision contribution contract against player entities (static, dynamic, cross-block,
 * and moving carriage shells). Carbody, consist, workbench, and content packs supply collision geometry
 * exclusively through this interface while Z0 owns player collision solving.
 */
@FunctionalInterface
public interface CollisionProvider {
    /** Return all collision boxes intersecting or near {@code queryBox} in the provider's target coordinate space. */
    List<AABB> collectCollisionBoxes(AABB queryBox);

    final class Registry {
        private final List<CollisionProvider> providers = new CopyOnWriteArrayList<>();

        public void register(CollisionProvider provider) {
            providers.add(Objects.requireNonNull(provider, "provider"));
        }

        public void unregister(CollisionProvider provider) {
            providers.remove(provider);
        }

        public List<AABB> collectAll(AABB queryBox) {
            Objects.requireNonNull(queryBox, "queryBox");
            var result = new ArrayList<AABB>();
            for (var provider : providers) {
                var boxes = provider.collectCollisionBoxes(queryBox);
                if (boxes != null && !boxes.isEmpty()) {
                    result.addAll(boxes);
                }
            }
            return result;
        }
    }
}
