package willow.train.hexie.mc.neoforge1211.render;

import dev.hexie.renderer.GroupPose;
import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Vec;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Optional;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.scene.PoseBatch;

/** Retains the submitted poses and applies transient motion only to the current frame. */
final class SourcePoseCache {
    private final ArrayList<GroupPose> poses = new ArrayList<>(32);
    private final ArrayList<InstanceStyle> unlitStyles = new ArrayList<>(0);
    private final BitSet fixed = new BitSet();
    private BatchPoses lastBatch;

    void clear() {
        poses.clear();
        unlitStyles.clear();
        fixed.clear();
        if (lastBatch != null) Arrays.fill(lastBatch.groups, null);
    }

    void add(GroupPose pose, boolean fixedPose, boolean interiorLighting) {
        int index = poses.size();
        if (fixedPose) fixed.set(index);
        if (interiorLighting && !pose.style().isEmissive() && !pose.style().hasLightOverride()) {
            while (unlitStyles.size() < index) unlitStyles.add(null);
            unlitStyles.add(pose.style());
        }
        poses.add(pose);
    }

    int size() {
        return poses.size();
    }

    long groupId(int index) {
        return poses.get(index).groupId();
    }

    /**
     * Update only the local transforms of a previously accepted train. Cut children are
     * identity attachments that follow their parent. Check the entire layout before
     * changing any slot so a structural change can take the usual upload path.
     */
    boolean advance(List<ActionGroupFrame> before, List<ActionGroupFrame> after) {
        int count = after.size();
        if (before.size() != count) return false;
        int slot = 0;
        for (int i = 0; i < count; i++) {
            ActionGroupFrame a = before.get(i), b = after.get(i);
            if (b.kind() == ActionGroupFrame.GroupKind.STATIC_WORLD
                    || slot >= poses.size() || groupId(slot) != b.groupId()) return false;
            if (a != b && (a.groupId() != b.groupId() || a.parentGroupId() != b.parentGroupId()
                    || a.kind() != b.kind() || a.structureRevision() != b.structureRevision()
                    || !a.groupParams().equals(b.groupParams())
                    || (a.parts() != b.parts() && !a.parts().equals(b.parts())))) return false;
            slot++;
            if (fixed.get(slot)) slot++;
        }
        if (slot != poses.size()) return false;
        slot = 0;
        for (int i = 0; i < count; i++) {
            ActionGroupFrame a = before.get(i), b = after.get(i);
            if (a != b) advancePose(slot, a, b);
            slot++;
            if (fixed.get(slot)) slot++;
        }
        return true;
    }

    private void advancePose(int slot, ActionGroupFrame before, ActionGroupFrame after) {
        boolean same = before.currentPose().equals(after.currentPose());
        if (same && before.previousMotionPose().equals(after.previousMotionPose())) return;

        GroupPose base = poses.get(slot);
        Pose current = same ? base.evaluatedOrCurr() : HexieV3NeoForgeRenderConsumer.toPose(after.currentPose());
        RenderPose previous = after.previousMotionPose().orElse(null);
        Optional<Pose> start;
        if (previous == null) start = Optional.empty();
        else if (previous.equals(before.currentPose())) start = Optional.of(base.evaluatedOrCurr());
        else if (previous.equals(before.previousMotionPose().orElse(null))) start = base.prevForInterp();
        else start = Optional.of(HexieV3NeoForgeRenderConsumer.toPose(previous));
        poses.set(slot, new GroupPose(base.groupId(), base.attachParentId(), current, start, base.style()));
    }

    /** A cache hit must own every group. Roll back only the IDs added by this attempt. */
    boolean tryClaim(LongSet claimed, LongSet uploaded) {
        for (int i = 0; i < poses.size(); i++) {
            long id = groupId(i);
            if (!uploaded.contains(id) || !claimed.add(id)) {
                release(claimed, i);
                return false;
            }
        }
        return true;
    }

    void release(LongSet claimed) {
        release(claimed, poses.size());
    }

    private void release(LongSet claimed, int count) {
        for (int i = 0; i < count; i++) claimed.remove(groupId(i));
    }

    boolean intersects(LongSet ids) {
        if (ids.isEmpty()) return false;
        for (int i = 0; i < poses.size(); i++) {
            if (ids.contains(groupId(i))) return true;
        }
        return false;
    }

    void appendTo(List<GroupPose> output, PoseBatch batch, LongSet litOwners, Long2IntMap index) {
        if (poses.isEmpty()) return;
        int count = batch == null ? 0 : batch.count();
        if (count == 0 && unlitStyles.isEmpty()) {
            for (int i = 0, n = poses.size(); i < n; i++) output.add(poses.get(i));
            return;
        }
        if (count > 0 && (lastBatch == null || lastBatch.groups.length < count)) {
            lastBatch = new BatchPoses(count);
        }
        // Usually the two streams are aligned. Build a reusable index only for reordered or sparse batches.
        int cursor = 0;
        boolean indexed = false;
        for (int i = 0; i < poses.size(); i++) {
            GroupPose base = poses.get(i);
            long id = base.groupId();
            int match = -1;
            if (cursor < count && !fixed.get(i)) {
                if (batch.nodeIds()[cursor] == id) {
                    match = cursor++;
                } else {
                    if (!indexed) {
                        index.clear();
                        for (int k = 0; k < count; k++) index.put(batch.nodeIds()[k], k);
                        indexed = true;
                    }
                    match = index.getOrDefault(id, -1);
                }
            }

            // Lighting may be retained across frames. Always keep the original pose and interpolation pair.
            if (i < unlitStyles.size() && unlitStyles.get(i) != null) {
                boolean lit = litOwners.contains(id)
                        || (base.attachParentId() != GroupPose.ROOT && litOwners.contains(base.attachParentId()));
                if (lit != (base.style().blockLightOverride() == 14)) {
                    InstanceStyle style = unlitStyles.get(i);
                    if (lit) style = style.withLightOverrides(14, -1);
                    base = new GroupPose(id, base.attachParentId(), base.evaluatedOrCurr(), base.prevForInterp(), style);
                    poses.set(i, base);
                }
            }
            output.add(match < 0 ? base : lastBatch.resolve(base, batch, match));
        }
    }

    // PoseBatch is mutable, even when its object or tick repeats. Compare the actual
    // samples before quaternion normalization and never retain the producer's arrays.
    private static final class BatchPoses {
        private final GroupPose[] groups;
        private final float[] linear;

        BatchPoses(int count) {
            groups = new GroupPose[count];
            linear = new float[count * PoseBatch.SHEAR_FLOATS];
        }

        GroupPose resolve(GroupPose base, PoseBatch batch, int idx) {
            GroupPose previous = groups[idx];
            Pose last = previous == null ? null : previous.evaluatedOrCurr();
            byte flags = batch.flags()[idx];
            Pose pose;
            if ((flags & PoseBatch.FLAG_IDENTITY) != 0) {
                pose = Pose.IDENTITY;
            } else {
                Vec t = translation(batch, idx, last == null ? null : last.translation());
                boolean shear = (flags & PoseBatch.FLAG_HAS_SHEAR) != 0;
                float[] input = shear ? batch.shearLinear() : batch.currRotScale();
                int size = shear ? PoseBatch.SHEAR_FLOATS : PoseBatch.ROT_SCALE_FLOATS;
                int src = idx * size;
                int dst = idx * PoseBatch.SHEAR_FLOATS;
                if (last != null && last != Pose.IDENTITY && last.translation() == t
                        && last.hasCustomLinear() == shear
                        && Arrays.equals(input, src, src + size, linear, dst, dst + size)) {
                    pose = last;
                } else {
                    pose = decode(batch, idx, t);
                    System.arraycopy(input, src, linear, dst, size);
                }
            }
            if (last == pose && previous.groupId() == base.groupId()
                    && previous.attachParentId() == base.attachParentId() && previous.style() == base.style()) {
                return previous;
            }
            return groups[idx] = new GroupPose(base.groupId(), base.attachParentId(), pose, Optional.empty(), base.style());
        }
    }

    private static Vec translation(PoseBatch batch, int idx, Vec previous) {
        double[] tr = batch.currTrans();
        int to = idx * PoseBatch.TRANS_DOUBLES;
        if (previous != null && Double.compare(tr[to], previous.x()) == 0
                && Double.compare(tr[to + 1], previous.y()) == 0 && Double.compare(tr[to + 2], previous.z()) == 0) {
            return previous;
        }
        return new Vec(tr[to], tr[to + 1], tr[to + 2]);
    }

    static Pose poseFromBatch(PoseBatch batch, int idx) {
        if ((batch.flags()[idx] & PoseBatch.FLAG_IDENTITY) != 0) return Pose.IDENTITY;
        return decode(batch, idx, translation(batch, idx, null));
    }

    private static Pose decode(PoseBatch batch, int idx, Vec translation) {
        if ((batch.flags()[idx] & PoseBatch.FLAG_HAS_SHEAR) != 0) {
            float[] sh = batch.shearLinear();
            int so = idx * PoseBatch.SHEAR_FLOATS;
            Pose.Matrix3 lin = new Pose.Matrix3(
                    sh[so],     sh[so + 1], sh[so + 2],
                    sh[so + 3], sh[so + 4], sh[so + 5],
                    sh[so + 6], sh[so + 7], sh[so + 8]);
            return new Pose(translation, 0, 0, 0, 1, 1, 1, 1, lin);
        }
        float[] rs = batch.currRotScale();
        int ro = idx * PoseBatch.ROT_SCALE_FLOATS;
        return new Pose(translation, rs[ro], rs[ro + 1], rs[ro + 2], rs[ro + 3], rs[ro + 4], rs[ro + 5], rs[ro + 6]);
    }
}
