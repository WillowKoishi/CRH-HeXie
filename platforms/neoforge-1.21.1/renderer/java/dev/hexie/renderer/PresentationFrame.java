package dev.hexie.renderer;

import java.util.*;

public record PresentationFrame(long frameId, float partialTick, List<GroupPose> poses,
                                List<ProceduralDeform> deforms, List<LightState> lights) {
    public PresentationFrame {
        if (!(partialTick >= 0 && partialTick <= 1)) throw new IllegalArgumentException("partialTick");
        poses = List.copyOf(poses); deforms = List.copyOf(deforms); lights = List.copyOf(lights);
    }
    public Map<Long,Pose> worldPoses() {
        int n = poses.size();
        if (n == 0) return Map.of();
        int cap = Math.max(16, (int) (n / 0.75f) + 1);
        Map<Long,Pose> world = new HashMap<>(cap);
        List<GroupPose> attached = null;
        for (int i = 0; i < n; i++) {
            var p = poses.get(i);
            long gid = p.groupId();
            if (gid == GroupPose.ROOT) throw new IllegalArgumentException("invalid group");
            if (p.attachParentId() == GroupPose.ROOT) {
                if (world.put(gid, p.localAt(partialTick)) != null)
                    throw new IllegalArgumentException("invalid group");
            } else {
                if (attached == null) attached = new ArrayList<>();
                attached.add(p);
            }
        }
        if (attached == null) {
            return Collections.unmodifiableMap(world);
        }
        // Fast depth-1 pass (100% of carriage doors & bogeys): zero byId HashMap, zero active HashSet, zero recursion!
        List<GroupPose> deep = null;
        for (int i = 0, sz = attached.size(); i < sz; i++) {
            var p = attached.get(i);
            Pose parentPose = world.get(p.attachParentId());
            if (parentPose != null) {
                Pose local = p.localAt(partialTick);
                Pose composed = (local == Pose.IDENTITY) ? parentPose : parentPose.compose(local);
                if (world.put(p.groupId(), composed) != null)
                    throw new IllegalArgumentException("invalid group");
            } else {
                if (deep == null) deep = new ArrayList<>();
                deep.add(p);
            }
        }
        if (deep != null) {
            Map<Long,GroupPose> byId = new HashMap<>(cap);
            for (int i = 0; i < n; i++) {
                var p = poses.get(i);
                if (byId.put(p.groupId(), p) != null)
                    throw new IllegalArgumentException("invalid group");
            }
            Set<Long> active = new HashSet<>();
            for (int i = 0, sz = deep.size(); i < sz; i++) {
                active.clear();
                resolve(deep.get(i), byId, world, active);
            }
        }
        return Collections.unmodifiableMap(world);
    }
    private Pose resolve(GroupPose p, Map<Long,GroupPose> byId, Map<Long,Pose> world, Set<Long> active) {
        if (world.containsKey(p.groupId())) return world.get(p.groupId());
        if (!active.add(p.groupId())) throw new IllegalArgumentException("attachment cycle");
        Pose pose = p.localAt(partialTick);
        if (p.attachParentId() != GroupPose.ROOT) {
            var parent = byId.get(p.attachParentId());
            if (parent == null) throw new IllegalArgumentException("missing parent");
            pose = resolve(parent,byId,world,active).compose(pose);
        }
        active.remove(p.groupId());
        world.put(p.groupId(),pose);
        return pose;
    }
}
