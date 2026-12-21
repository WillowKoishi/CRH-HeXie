package dev.hexie.renderer;

import java.util.*;

public record PresentationFrame(long frameId, float partialTick, List<GroupPose> poses,
                                List<ProceduralDeform> deforms, List<LightState> lights) {
    public PresentationFrame {
        if (!(partialTick >= 0 && partialTick <= 1)) throw new IllegalArgumentException("partialTick");
        poses = List.copyOf(poses);
        deforms = List.copyOf(deforms);
        lights = List.copyOf(lights);
    }

    /** Resolve an offline frame strictly. Incomplete attachment chains invalidate this scene. */
    public Map<Long, Pose> worldPoses() {
        if (poses.isEmpty()) return Map.of();
        Map<Long, Pose> world = HashMap.newHashMap(poses.size());
        Map<Long, GroupPose> pending = null;
        for (var group : poses) {
            long id = group.groupId();
            if (id == GroupPose.ROOT || world.containsKey(id)) throw new IllegalArgumentException("invalid group");
            if (group.attachParentId() == GroupPose.ROOT) {
                world.put(id, group.localAt(partialTick));
                continue;
            }
            Pose parent = world.get(group.attachParentId());
            if (parent != null) {
                world.put(id, parent.compose(group.localAt(partialTick)));
            } else {
                // Reserve this id even when the parent appears later in the submission.
                world.put(id, null);
                if (pending == null) pending = new HashMap<>();
                pending.put(id, group);
            }
        }
        if (pending != null) resolvePending(world, pending);
        return Collections.unmodifiableMap(world);
    }

    private void resolvePending(Map<Long, Pose> world, Map<Long, GroupPose> pending) {
        Deque<GroupPose> chain = new ArrayDeque<>();
        for (var group : poses) {
            long id = group.groupId();
            Pose base;
            while ((base = world.get(id)) == null) {
                GroupPose next = pending.remove(id);
                if (next == null) {
                    throw new IllegalArgumentException(world.containsKey(id) ? "attachment cycle" : "missing parent");
                }
                chain.push(next);
                id = next.attachParentId();
            }
            while (!chain.isEmpty()) {
                GroupPose child = chain.pop();
                base = base.compose(child.localAt(partialTick));
                world.put(child.groupId(), base);
            }
            if (pending.isEmpty()) return;
        }
    }
}
