package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.InstanceStyle;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Render-thread dependency index for one instanced pass. Updates can arrive without a section change. */
final class MaterialChanges {
    private Map<Long, InstanceStyle> previous = Map.of();
    final List<Long> translucent = new ArrayList<>();
    final LongOpenHashSet changed = new LongOpenHashSet();

    void clear() {
        previous = Map.of();
        translucent.clear();
        changed.clear();
    }

    void update(Map<Long, InstanceStyle> styles, boolean includeTintedOpaque) {
        changed.clear();
        // A new immutable snapshot may carry different parameter values. Only a change
        // of batch or render layer needs reclassification, including the return to default.
        if (styles != previous) {
            translucent.clear();
            for (var entry : styles.entrySet()) {
                Long id = entry.getKey();
                InstanceStyle before = previous.getOrDefault(id, InstanceStyle.DEFAULT);
                InstanceStyle after = entry.getValue();
                if (after.isTranslucentTint()) translucent.add(id);
                if (before.isDefault() != after.isDefault()
                        || (includeTintedOpaque && before.isTranslucentTint() != after.isTranslucentTint())) {
                    changed.add(id.longValue());
                }
            }
            for (var entry : previous.entrySet()) {
                if (!entry.getValue().isDefault() && !styles.containsKey(entry.getKey())) {
                    changed.add(entry.getKey().longValue());
                }
            }
            previous = styles;
        }
    }
}
