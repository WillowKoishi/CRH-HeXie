package willow.train.hexie.base.space.payload;

import java.util.ArrayList;
import java.util.List;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;

/** Door and collision queries shared by the editor scene and the saved workbench payload. */
public interface WorkbenchScene<B extends WorkbenchBox<B>> {
    int MAX_DEPTH = 12;
    int DEFAULT_DOOR_TICKS = 20;

    List<? extends Part<B>> roots();

    interface Part<B extends WorkbenchBox<B>> {
        boolean isDoor();
        int doorDurationTicks();
        List<? extends Part<B>> children();
        List<B> collisionBoxes();
        Mat4 doorAnimationMatrix(float progress);

        default void collectEnabledCollisionBoxes(List<B> out, int depth) {
            collect(out, depth, Mat4.IDENTITY);
        }

        private void collect(List<B> out, int depth, Mat4 pose) {
            if (depth > MAX_DEPTH) return;
            for (B box : collisionBoxes()) {
                if (box.enabled()) out.add(pose == Mat4.IDENTITY ? box : box.transformedByRootAnim(pose));
            }
            for (Part<B> child : children()) child.collect(out, depth + 1, pose);
        }

        default boolean hasAnyEnabledCollisionBox(int depth) {
            if (depth > MAX_DEPTH) return false;
            for (B box : collisionBoxes()) if (box.enabled()) return true;
            for (Part<B> child : children()) if (child.hasAnyEnabledCollisionBox(depth + 1)) return true;
            return false;
        }

        /** Only the root animation moves its collision shapes, including those on child parts. */
        default List<B> transformedCollisionBoxes(float doorProgress) {
            List<B> out = new ArrayList<>();
            collect(out, 0, doorAnimationMatrix(doorProgress));
            return out.isEmpty() ? List.of() : out;
        }
    }

    static int normalizeDoorTicks(int ticks) {
        return MathClamp.clamp(ticks <= 0 ? DEFAULT_DOOR_TICKS : ticks, 2, 200);
    }

    default boolean hasDoorRoots() {
        for (Part<B> root : roots()) if (root.isDoor()) return true;
        return false;
    }

    /** Block animation uses root doors only. */
    default int doorDurationTicks() {
        int max = 0;
        for (Part<B> root : roots()) if (root.isDoor()) max = Math.max(max, root.doorDurationTicks());
        return max == 0 ? DEFAULT_DOOR_TICKS : max;
    }

    /** Moving carriages also animate doors nested inside groups. Zero means no door at that level. */
    record DoorTiming(int rootTicks, int nestedTicks) {
        public static final DoorTiming NONE = new DoorTiming(0, 0);

        public boolean hasDoors() { return rootTicks > 0 || nestedTicks > 0; }
        public boolean hasNestedDoors() { return nestedTicks > 0; }
        public int durationTicks() { return hasDoors() ? Math.max(rootTicks, nestedTicks) : DEFAULT_DOOR_TICKS; }
    }

    default DoorTiming doorTiming() {
        int rootTicks = 0;
        int nestedTicks = 0;
        for (Part<B> root : roots()) {
            if (root.isDoor()) rootTicks = Math.max(rootTicks, root.doorDurationTicks());
            nestedTicks = Math.max(nestedTicks, maxDoorTicks(root.children(), 1));
        }
        return rootTicks == 0 && nestedTicks == 0 ? DoorTiming.NONE : new DoorTiming(rootTicks, nestedTicks);
    }

    private static int maxDoorTicks(List<? extends Part<?>> parts, int depth) {
        if (depth > MAX_DEPTH) return 0;
        int max = 0;
        for (Part<?> part : parts) {
            if (part.isDoor()) max = Math.max(max, part.doorDurationTicks());
            max = Math.max(max, maxDoorTicks(part.children(), depth + 1));
        }
        return max;
    }

    default List<B> staticCollisionBoxes() {
        List<B> out = new ArrayList<>();
        for (Part<B> root : roots()) if (!root.isDoor()) root.collectEnabledCollisionBoxes(out, 0);
        return out;
    }

    default List<B> doorCollisionBoxes() {
        List<B> out = new ArrayList<>();
        for (Part<B> root : roots()) if (root.isDoor()) root.collectEnabledCollisionBoxes(out, 0);
        return out;
    }

    default List<B> doorCollisionBoxes(float doorProgress) {
        List<B> out = new ArrayList<>();
        for (Part<B> root : roots()) if (root.isDoor()) root.collect(out, 0, root.doorAnimationMatrix(doorProgress));
        return out;
    }

    default List<B> activeCollisionBoxes(float doorProgress) {
        List<B> out = new ArrayList<>();
        for (Part<B> root : roots()) root.collect(out, 0, root.doorAnimationMatrix(doorProgress));
        return out;
    }

    default List<B> activeCollisionBoxes(boolean doorOpen) {
        return activeCollisionBoxes(doorOpen ? 1f : 0f);
    }

    default List<B> allCollisionBoxesIncludingDoors() {
        List<B> out = new ArrayList<>();
        for (Part<B> root : roots()) root.collectEnabledCollisionBoxes(out, 0);
        return out;
    }

    default List<B> doorInteractBoxes() { return doorCollisionBoxes(); }
    default List<B> doorInteractBoxes(float doorProgress) { return doorCollisionBoxes(doorProgress); }

    default boolean hasManualDoorInteractBoxes() {
        for (Part<B> root : roots()) {
            if (root.isDoor() && root.hasAnyEnabledCollisionBox(0)) return true;
        }
        return false;
    }
}
