package dev.hexie.renderer.neoforge;

import dev.hexie.renderer.InstanceStyle;
import dev.hexie.renderer.Pose;
import dev.hexie.renderer.Vec;
import dev.hexie.renderer.mc.RendererBackend;
import dev.hexie.renderer.mc.WorldPoseTable;
import java.util.Arrays;
import java.util.List;

/** Render-thread state for reusing visibility across materials and across frames. */
final class InstanceVisibility {
    private InstanceVisibility() {}

    // Reuse only the previous visibility result, never the shaded frame. The compute
    // shader reads the eye, planes, geometry, group poses, styles and winding sign.
    // Compare the actual inputs, including camera changes smaller than one block.
    static final class CullView {
        private final float[] planes = new float[24];
        private Vec eye;
        private boolean clipped;
        private long revision;

        long update(Vec next, boolean hasFrustum, float[] nextPlanes) {
            if (!next.equals(eye) || clipped != hasFrustum
                    || hasFrustum && !Arrays.equals(planes, 0, 24, nextPlanes, 0, 24)) {
                eye = next;
                clipped = hasFrustum;
                if (clipped) System.arraycopy(nextPlanes, 0, planes, 0, 24);
                revision++;
            }
            return revision;
        }
    }

    /** Every material of a single section refers to this same transform. */
    static final class GroupTransform {
        final Long id;
        final InstanceCulling.PackedPose transform = new InstanceCulling.PackedPose();
        private int row = -1;
        private long checked = -1;
        private long changed;
        Pose submittedPose;
        InstanceStyle submittedStyle;

        GroupTransform(Long id) {
            this.id = id;
        }

        long resolve(long version, RendererBackend.Snapshot scene) {
            if (checked == version) return changed;
            Pose pose;
            InstanceStyle style;
            if (scene.world() instanceof WorldPoseTable table) {
                row = table.row(id, row);
                pose = table.poseAt(row);
                style = table.styleAt(row);
            } else {
                pose = scene.world().get(id);
                style = scene.groupStyles().get(id);
            }
            if (submittedPose != pose || submittedStyle != style) {
                submittedPose = pose;
                submittedStyle = style;
                changed = version;
            }
            checked = version;
            return changed;
        }
    }

    static abstract class Group {
        final GroupTransform source;
        final Long boxedGroupId;
        int bucketSlot = -1;

        Group(GroupTransform source) {
            this.source = source;
            boxedGroupId = source.id;
        }

        static <T extends Group> void compact(List<T> groups) {
            int write = 0;
            for (int read = 0; read < groups.size(); read++) {
                T group = groups.get(read);
                if (group == null) continue;
                group.bucketSlot = write;
                if (write != read) groups.set(write, group);
                write++;
            }
            groups.subList(write, groups.size()).clear();
        }
    }

    /**
     * The engine increments poseVersion whenever poses or inherited styles may change.
     * Use the newest change in this bucket so a different train can move independently.
     * A layout change also invalidates the bucket's GPU slots, even at the same version.
     */
    static final class BucketPoses {
        private long checked = -1;
        private long changed;

        void invalidate() {
            checked = -1;
        }

        long update(long version, RendererBackend.Snapshot scene, List<? extends Group> groups) {
            if (checked != version) {
                for (int i = 0; i < groups.size(); i++) {
                    Group group = groups.get(i);
                    if (group != null) changed = Math.max(changed, group.source.resolve(version, scene));
                }
                checked = version;
            }
            return changed;
        }
    }

    /** Only indirect commands are retained. The material and lighting still run on every draw. */
    static final class VisibleSlot {
        static final int HIDDEN = -2;
        private long view, poses, generation;
        int ring = -1;
        int reverseRing = -1;
        boolean mirrored;

        boolean matches(long view, long poses, long generation) {
            return ring != -1 && poses >= 0 && this.view == view && this.poses == poses && this.generation == generation;
        }

        void set(long view, long poses, long generation, int ring, int reverseRing, boolean mirrored) {
            this.view = view;
            this.poses = poses;
            this.generation = generation;
            this.ring = ring;
            this.reverseRing = reverseRing;
            this.mirrored = mirrored;
        }

        void hidden(long view, long poses, long generation) {
            set(view, poses, generation, HIDDEN, -1, false);
        }
    }
}
