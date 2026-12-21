package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.mc.HexieRenderEngine;
import dev.hexie.renderer.mc.RendererBackend;
import dev.hexie.renderer.mc.WorldPoseTable;
import dev.hexie.renderer.neoforge.StandardGeometry.GroupBucketCache;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Tracks which sections contribute to a single instanced render layer. Render thread only. */
abstract class InstanceLayer<C extends InstanceLayer.Contribution> {
    abstract static class Contribution {
        final RendererBackend.Section section;
        final boolean hasDecal;

        final int entryCount;

        Contribution(RendererBackend.Section section, int entryCount, boolean hasDecal) {
            this.section = section;
            this.entryCount = entryCount;
            this.hasDecal = hasDecal;
        }
    }

    final MaterialChanges materials = new MaterialChanges();
    final Map<Long, C> liveGroups = new HashMap<>();
    private final LongOpenHashSet changes = new LongOpenHashSet(64);
    private long sectionsVersion = Long.MIN_VALUE;
    private long clearGen = Long.MIN_VALUE;
    private long changeSeq = -1L;

    private Object attachedLayout;
    private int attachedEntries;

    /** Parts handed to another renderer must not be reported twice, including tinted layers. */
    final int submissions(RendererBackend.Snapshot scene, boolean skipTint, Set<Long> elsewhere) {
        int count = attachedSubmissions(scene, skipTint);
        for (Long id : elsewhere) {
            if (!skipTint || !scene.groupStyle(id).isTranslucentTint()) count -= attachedCount(scene.world(), id);
        }
        return count;
    }

    /** Meshes can outlive their poses. Count only attached parts, including those outside the frustum. */
    final int attachedSubmissions(RendererBackend.Snapshot scene, boolean skipTint) {
        var world = scene.world();
        Object layout = world instanceof WorldPoseTable table ? table.layoutKey() : world;
        if (layout != attachedLayout) {
            int count = 0;
            for (var group : liveGroups.entrySet()) {
                if (world.containsKey(group.getKey())) count += group.getValue().entryCount;
            }
            attachedEntries = count;
            attachedLayout = layout;
        }
        int count = attachedEntries;
        if (skipTint) {
            var tinted = materials.translucent;
            for (int i = 0; i < tinted.size(); i++) {
                Long id = tinted.get(i);
                count -= attachedCount(world, id);
            }
        }
        return count;
    }

    private int attachedCount(Map<Long, ?> world, Long id) {
        C group = liveGroups.get(id);
        return group != null && world.containsKey(id) ? group.entryCount : 0;
    }

    final void resetLayer() {
        attachedLayout = null;
        liveGroups.clear();
        materials.clear();
        changes.clear();
        sectionsVersion = clearGen = Long.MIN_VALUE;
        changeSeq = -1L;
    }

    final boolean current(HexieRenderEngine engine) {
        return sectionsVersion == engine.sectionsVersion() && clearGen == engine.clearGeneration()
                && materials.changed.isEmpty();
    }

    abstract void detach(Long id, C contribution);

    /** Returns whether the layer's list of dynamic decals needs rebuilding. */
    final boolean sync(HexieRenderEngine engine, Map<Long, GroupBucketCache> groups,
                       boolean refreshDecals, Function<GroupBucketCache, C> attach) {
        attachedLayout = null;
        long version = engine.sectionsVersion();
        long generation = engine.clearGeneration();
        changes.clear();
        long next = refreshDecals ? -1 : engine.copyChangedGroupsSince(changeSeq, clearGen, changes);
        boolean decalsChanged = refreshDecals;
        if (next >= 0) {
            changes.addAll(materials.changed);
            var ids = changes.iterator();
            while (ids.hasNext()) {
                Long id = ids.nextLong();
                var group = groups.get(id);
                C previous = liveGroups.get(id);
                if (previous != null) {
                    if (unchanged(id, previous, group, false)) continue;
                    detach(id, previous);
                    liveGroups.remove(id);
                    decalsChanged |= previous.hasDecal;
                }
                if (group != null) decalsChanged |= add(group, attach);
            }
        } else {
            // The change log can roll over, or an atlas refresh can invalidate every decal.
            // Drop stale contributions first, then append missing groups in scene order.
            next = engine.currentChangeLogSeq();
            var entries = liveGroups.entrySet().iterator();
            while (entries.hasNext()) {
                var entry = entries.next();
                Long id = entry.getKey();
                C previous = entry.getValue();
                if (unchanged(id, previous, groups.get(id), refreshDecals)) continue;
                detach(id, previous);
                entries.remove();
                decalsChanged |= previous.hasDecal;
            }
            for (var group : groups.values()) {
                if (!liveGroups.containsKey(group.boxedGroupId)) decalsChanged |= add(group, attach);
            }
        }
        sectionsVersion = version;
        clearGen = generation;
        changeSeq = next;
        return decalsChanged;
    }

    private boolean unchanged(Long id, C previous, GroupBucketCache current, boolean refreshDecals) {
        return current != null && current.section == previous.section
                && !(refreshDecals && previous.hasDecal) && !materials.changed.contains(id.longValue());
    }

    private boolean add(GroupBucketCache group, Function<GroupBucketCache, C> attach) {
        C contribution = attach.apply(group);
        if (contribution == null) return false;
        liveGroups.put(group.boxedGroupId, contribution);
        return contribution.hasDecal;
    }
}
