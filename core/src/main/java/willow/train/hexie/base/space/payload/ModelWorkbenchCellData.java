package willow.train.hexie.base.space.payload;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;

/**
 * Pure-Java SSOT payload for {@code model_workbench} ({@code ModelWorkbenchBlockEntity} / {@code ModelWorkbenchConfig}).
 *
 * <p>{@link #rotateCW(int)} rotates every root node's transform, door keyframes, anchor-space collision boxes,
 * and relative spawned collider offsets directly in place around block center {@code (0.5, y, 0.5)}
 * without ever synthesizing a {@code STATIC} wrapper group (preserving {@code DOOR} root types verbatim).
 */
public record ModelWorkbenchCellData(
        List<WorkbenchNode> roots,
        int version,
        boolean doorOpen,
        List<Cell> spawnedColliderOffsets
) implements CellPayload {

    public static final int CURRENT_VERSION = 1;
    public static final int MAX_ROOTS = 128;
    public static final int MAX_SPAWNED_COLLIDERS = 4_096;

    public static final ModelWorkbenchCellData EMPTY =
            new ModelWorkbenchCellData(List.of(), CURRENT_VERSION, false, List.of());

    public ModelWorkbenchCellData {
        if (roots == null || roots.isEmpty()) {
            roots = List.of();
        } else {
            int limit = Math.min(roots.size(), MAX_ROOTS);
            roots = List.copyOf(roots.subList(0, limit));
        }
        version = version <= 0 ? CURRENT_VERSION : version;
        if (spawnedColliderOffsets == null || spawnedColliderOffsets.isEmpty()) {
            spawnedColliderOffsets = List.of();
        } else {
            int limit = Math.min(spawnedColliderOffsets.size(), MAX_SPAWNED_COLLIDERS);
            spawnedColliderOffsets = List.copyOf(spawnedColliderOffsets.subList(0, limit));
        }
    }

    public ModelWorkbenchCellData(List<WorkbenchNode> roots, int version) {
        this(roots, version, false, List.of());
    }

    public ModelWorkbenchCellData(List<WorkbenchNode> roots, boolean doorOpen) {
        this(roots, CURRENT_VERSION, doorOpen, List.of());
    }

    public boolean isEmpty() {
        return roots.isEmpty();
    }

    public ModelWorkbenchCellData withRoots(List<WorkbenchNode> nextRoots) {
        return new ModelWorkbenchCellData(nextRoots, CURRENT_VERSION, doorOpen, spawnedColliderOffsets);
    }

    public ModelWorkbenchCellData withDoorOpen(boolean nextDoorOpen) {
        return new ModelWorkbenchCellData(roots, version, nextDoorOpen, spawnedColliderOffsets);
    }

    public ModelWorkbenchCellData withSpawnedColliderOffsets(List<Cell> nextOffsets) {
        return new ModelWorkbenchCellData(roots, version, doorOpen, nextOffsets);
    }

    public boolean hasDoorRoots() {
        for (WorkbenchNode r : roots) {
            if (r.nodeType() == NodeType.DOOR) return true;
        }
        return false;
    }

    public int doorDurationTicks() {
        int max = 20;
        boolean found = false;
        for (WorkbenchNode r : roots) {
            if (r.nodeType() == NodeType.DOOR) {
                if (!found) {
                    max = r.doorDurationTicks();
                    found = true;
                } else {
                    max = Math.max(max, r.doorDurationTicks());
                }
            }
        }
        return max;
    }

    public List<CollisionBox> staticCollisionBoxes() {
        List<CollisionBox> out = new ArrayList<>();
        for (WorkbenchNode r : roots) {
            if (r.nodeType() != NodeType.DOOR) {
                for (CollisionBox cb : r.collisionBoxes()) {
                    if (cb.enabled()) out.add(cb);
                }
            }
        }
        return out;
    }

    public List<CollisionBox> doorCollisionBoxes() {
        List<CollisionBox> out = new ArrayList<>();
        for (WorkbenchNode r : roots) {
            if (r.nodeType() == NodeType.DOOR) {
                for (CollisionBox cb : r.collisionBoxes()) {
                    if (cb.enabled()) out.add(cb);
                }
            }
        }
        return out;
    }

    public List<CollisionBox> activeCollisionBoxes(boolean isDoorOpen) {
        List<CollisionBox> out = new ArrayList<>();
        for (WorkbenchNode r : roots) {
            if (isDoorOpen && r.nodeType() == NodeType.DOOR) continue;
            for (CollisionBox cb : r.collisionBoxes()) {
                if (cb.enabled()) out.add(cb);
            }
        }
        return out;
    }

    public List<CollisionBox> allCollisionBoxesIncludingDoors() {
        List<CollisionBox> out = new ArrayList<>();
        for (WorkbenchNode r : roots) {
            for (CollisionBox cb : r.collisionBoxes()) {
                if (cb.enabled()) out.add(cb);
            }
        }
        return out;
    }

    /** Enabled manual door interaction boxes configured on {@link NodeType#DOOR} root groups. */
    public List<CollisionBox> doorInteractBoxes() {
        List<CollisionBox> out = new ArrayList<>();
        for (WorkbenchNode r : roots) {
            if (r.nodeType() == NodeType.DOOR) {
                for (CollisionBox cb : r.doorInteractBoxes()) {
                    if (cb.enabled()) out.add(cb);
                }
            }
        }
        return out;
    }

    public boolean hasManualDoorInteractBoxes() {
        for (WorkbenchNode r : roots) {
            if (r.nodeType() == NodeType.DOOR) {
                for (CollisionBox cb : r.doorInteractBoxes()) {
                    if (cb.enabled()) return true;
                }
            }
        }
        return false;
    }

    @Override
    public Set<AssetHash> referencedAssets() {
        if (roots.isEmpty()) return Set.of();
        Set<AssetHash> out = new LinkedHashSet<>();
        for (WorkbenchNode r : roots) {
            r.collectAssetHashes(out);
        }
        return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
    }

    /**
     * Rotates all root node transforms, door keyframes, anchor-space collision boxes, and relative
     * spawned collider offsets in place around block center {@code (0.5, y, 0.5)} without wrapping
     * in a synthetic {@code STATIC} group.
     */
    @Override
    public ModelWorkbenchCellData rotateCW(int steps) {
        int s = CellPayload.normalizeQuarterTurns(steps);
        if (s == 0) return this;
        List<WorkbenchNode> rotatedRoots = new ArrayList<>(roots.size());
        for (WorkbenchNode root : roots) {
            rotatedRoots.add(root.rotateRootCW(s));
        }
        List<Cell> rotatedOffsets;
        if (spawnedColliderOffsets.isEmpty()) {
            rotatedOffsets = List.of();
        } else {
            rotatedOffsets = new ArrayList<>(spawnedColliderOffsets.size());
            for (Cell off : spawnedColliderOffsets) {
                rotatedOffsets.add(PayloadUtil.rotateCellHorizontalCW(off, s));
            }
        }
        return new ModelWorkbenchCellData(rotatedRoots, version, doorOpen, rotatedOffsets);
    }

    @Override
    public int typeTag() {
        return TAG_MODEL_WORKBENCH;
    }

    /** Top-level workbench node role verbatim to {@code WorkbenchNodeType}. */
    public enum NodeType {
        STATIC("static"),
        DOOR("door");

        private final String id;

        NodeType(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public static NodeType fromId(String id) {
            if (id != null) {
                for (NodeType t : values()) {
                    if (t.id.equalsIgnoreCase(id)) return t;
                }
            }
            return STATIC;
        }
    }

    /**
     * Anchor-space collision box in block coordinates relative to anchor origin {@code (0, 0, 0)},
     * clamped to {@code [-12, +13]} with min size {@code 1/32} block, verbatim to {@code CollisionBoxEntry}.
     */
    public record CollisionBox(
            String id,
            String name,
            float minX, float minY, float minZ,
            float maxX, float maxY, float maxZ,
            boolean enabled
    ) {
        public static final float MIN_COORD = -12.0f;
        public static final float MAX_COORD = 13.0f;
        public static final float MIN_SIZE = 0.03125f;

        public CollisionBox {
            id = (id == null || id.isBlank()) ? shortId() : id;
            name = (name == null || name.isBlank()) ? "碰撞箱" : name;
            float x0 = clampCoord(Math.min(minX, maxX));
            float y0 = clampCoord(Math.min(minY, maxY));
            float z0 = clampCoord(Math.min(minZ, maxZ));
            float x1 = clampCoord(Math.max(minX, maxX));
            float y1 = clampCoord(Math.max(minY, maxY));
            float z1 = clampCoord(Math.max(minZ, maxZ));
            if (x1 - x0 < MIN_SIZE) x1 = Math.min(MAX_COORD, x0 + MIN_SIZE);
            if (y1 - y0 < MIN_SIZE) y1 = Math.min(MAX_COORD, y0 + MIN_SIZE);
            if (z1 - z0 < MIN_SIZE) z1 = Math.min(MAX_COORD, z0 + MIN_SIZE);
            minX = x0; minY = y0; minZ = z0;
            maxX = x1; maxY = y1; maxZ = z1;
        }

        public AABB toAabb() {
            return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
        }

        /**
         * Rotates this anchor-space box CW around block center {@code (0.5, y, 0.5)}:
         * {@code x' = 1 - z, z' = x} per CW 90-degree step, preserving normalized {@code min <= max}.
         */
        public CollisionBox rotateCW(int steps) {
            int s = CellPayload.normalizeQuarterTurns(steps);
            if (s == 0) return this;
            float nx0, nz0, nx1, nz1;
            switch (s) {
                case 1 -> {
                    nx0 = 1.0f - maxZ;
                    nx1 = 1.0f - minZ;
                    nz0 = minX;
                    nz1 = maxX;
                }
                case 2 -> {
                    nx0 = 1.0f - maxX;
                    nx1 = 1.0f - minX;
                    nz0 = 1.0f - maxZ;
                    nz1 = 1.0f - minZ;
                }
                case 3 -> {
                    nx0 = minZ;
                    nx1 = maxZ;
                    nz0 = 1.0f - maxX;
                    nz1 = 1.0f - minX;
                }
                default -> {
                    return this;
                }
            }
            return new CollisionBox(id, name, nx0, minY, nz0, nx1, maxY, nz1, enabled);
        }

        private static float clampCoord(float v) {
            return PayloadUtil.clampFinite(v, MIN_COORD, MAX_COORD, 0f);
        }

        private static String shortId() {
            return "cb_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        }
    }

    /** Moving door keyframe verbatim to {@code DoorKeyframe}. */
    public record DoorKeyframe(
            float time,
            float posX, float posY, float posZ,
            float rotX, float rotY, float rotZ
    ) {
        public static final float MAX_OFFSET = 16.0f;

        public DoorKeyframe {
            time = PayloadUtil.clampFinite(time, 0f, 1f, 0f);
            posX = PayloadUtil.clampFinite(posX, -MAX_OFFSET, MAX_OFFSET, 0f);
            posY = PayloadUtil.clampFinite(posY, -MAX_OFFSET, MAX_OFFSET, 0f);
            posZ = PayloadUtil.clampFinite(posZ, -MAX_OFFSET, MAX_OFFSET, 0f);
            rotX = PayloadUtil.clampFinite(rotX, -720f, 720f, 0f);
            rotY = PayloadUtil.clampFinite(rotY, -720f, 720f, 0f);
            rotZ = PayloadUtil.clampFinite(rotZ, -720f, 720f, 0f);
        }

        public static List<DoorKeyframe> defaultDoorKeyframes() {
            return List.of(
                    new DoorKeyframe(0f, 0f, 0f, 0f, 0f, 0f, 0f),
                    new DoorKeyframe(1f, 0.85f, 0f, 0f, 0f, 0f, 0f));
        }

        public static List<DoorKeyframe> sorted(List<DoorKeyframe> frames) {
            if (frames == null || frames.isEmpty()) return defaultDoorKeyframes();
            List<DoorKeyframe> copy = new ArrayList<>(frames);
            copy.sort(Comparator.comparingDouble(DoorKeyframe::time));
            return List.copyOf(copy);
        }

        /** Rotates keyframe displacement and conjugates keyframe Euler rotation CW around Y. */
        public DoorKeyframe rotateCW(int steps) {
            int s = CellPayload.normalizeQuarterTurns(steps);
            if (s == 0) return this;
            Vec rp = PayloadUtil.rotateVecHorizontalCW(new Vec(posX, posY, posZ), s);
            float[] rr = PayloadUtil.conjugateZyxEulerCW(rotX, rotY, rotZ, s);
            return new DoorKeyframe(time, (float) rp.x(), (float) rp.y(), (float) rp.z(), rr[0], rr[1], rr[2]);
        }
    }

    /** Hierarchical workbench node verbatim to {@code WorkbenchNode}. */
    public record WorkbenchNode(
            String id,
            String name,
            boolean group,
            boolean visible,
            boolean locked,
            float posX, float posY, float posZ,
            float rotX, float rotY, float rotZ,
            float scaleX, float scaleY, float scaleZ,
            float pivotX, float pivotY, float pivotZ,
            String meshHash,
            String textureHash,
            String sourceFormat,
            List<WorkbenchNode> children,
            NodeType nodeType,
            int doorDurationTicks,
            List<DoorKeyframe> doorKeyframes,
            List<CollisionBox> collisionBoxes,
            List<CollisionBox> doorInteractBoxes
    ) {
        public static final String BUILTIN_CUBE_HASH = "builtin:cube";
        public static final float MAX_POS = 32.0f;
        public static final float MAX_SCALE = 32.0f;
        public static final int MAX_DEPTH = 12;
        public static final int MAX_CHILDREN = 256;
        public static final int MAX_KEYFRAMES = 64;
        public static final int MAX_COLLISION_BOXES = 64;

        public WorkbenchNode(
                String id, String name, boolean group, boolean visible, boolean locked,
                float posX, float posY, float posZ,
                float rotX, float rotY, float rotZ,
                float scaleX, float scaleY, float scaleZ,
                float pivotX, float pivotY, float pivotZ,
                String meshHash, String textureHash, String sourceFormat,
                List<WorkbenchNode> children, NodeType nodeType, int doorDurationTicks,
                List<DoorKeyframe> doorKeyframes, List<CollisionBox> collisionBoxes) {
            this(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, List.of());
        }

        public WorkbenchNode {
            id = (id == null || id.isBlank()) ? newId(group ? "grp_" : "mdl_") : id;
            name = (name == null || name.isBlank()) ? (group ? "新建组" : "模型") : name;
            posX = PayloadUtil.clampFinite(posX, -MAX_POS, MAX_POS, 0f);
            posY = PayloadUtil.clampFinite(posY, -MAX_POS, MAX_POS, 0f);
            posZ = PayloadUtil.clampFinite(posZ, -MAX_POS, MAX_POS, 0f);
            rotX = PayloadUtil.clampFinite(rotX, -720f, 720f, 0f);
            rotY = PayloadUtil.clampFinite(rotY, -720f, 720f, 0f);
            rotZ = PayloadUtil.clampFinite(rotZ, -720f, 720f, 0f);
            scaleX = clampScale(scaleX);
            scaleY = clampScale(scaleY);
            scaleZ = clampScale(scaleZ);
            pivotX = PayloadUtil.clampFinite(pivotX, -MAX_POS, MAX_POS, 0f);
            pivotY = PayloadUtil.clampFinite(pivotY, -MAX_POS, MAX_POS, 0f);
            pivotZ = PayloadUtil.clampFinite(pivotZ, -MAX_POS, MAX_POS, 0f);
            meshHash = meshHash == null ? "" : meshHash;
            textureHash = textureHash == null ? "" : textureHash;
            sourceFormat = sourceFormat == null ? "" : sourceFormat;
            children = children == null ? List.of() : List.copyOf(children);
            nodeType = nodeType == null ? NodeType.STATIC : nodeType;
            doorDurationTicks = MathClamp.clamp(doorDurationTicks <= 0 ? 20 : doorDurationTicks, 2, 200);
            doorKeyframes = doorKeyframes == null ? List.of() : List.copyOf(doorKeyframes);
            collisionBoxes = collisionBoxes == null ? List.of() : List.copyOf(collisionBoxes);
            doorInteractBoxes = doorInteractBoxes == null ? List.of() : List.copyOf(doorInteractBoxes);
        }

        /**
         * Exact in-place CW 90-degree root rotation around block center {@code (0.5, y, 0.5)}:
         * keeps {@code pivot}, {@code scale}, {@code children}, and {@code nodeType} intact while
         * transforming {@code pos' = R_y(pos + pivot) - pivot}, {@code R_ZYX' = R_y * R_ZYX},
         * all door keyframes via Y-conjugation, and all anchor-space collision boxes around {@code (0.5, 0.5)}.
         */
        public WorkbenchNode rotateRootCW(int steps) {
            int s = CellPayload.normalizeQuarterTurns(steps);
            if (s == 0) return this;
            Vec rotOrigin = PayloadUtil.rotateVecHorizontalCW(
                    new Vec(posX + pivotX, posY + pivotY, posZ + pivotZ), s);
            float nextPosX = (float) rotOrigin.x() - pivotX;
            float nextPosY = (float) rotOrigin.y() - pivotY;
            float nextPosZ = (float) rotOrigin.z() - pivotZ;
            float[] nextRot = PayloadUtil.leftRotateZyxEulerCW(rotX, rotY, rotZ, s);

            List<DoorKeyframe> nextKeyframes;
            if (doorKeyframes.isEmpty()) {
                nextKeyframes = List.of();
            } else {
                nextKeyframes = new ArrayList<>(doorKeyframes.size());
                for (DoorKeyframe kf : doorKeyframes) {
                    nextKeyframes.add(kf.rotateCW(s));
                }
            }

            List<CollisionBox> nextBoxes;
            if (collisionBoxes.isEmpty()) {
                nextBoxes = List.of();
            } else {
                nextBoxes = new ArrayList<>(collisionBoxes.size());
                for (CollisionBox cb : collisionBoxes) {
                    nextBoxes.add(cb.rotateCW(s));
                }
            }

            List<CollisionBox> nextInteractBoxes;
            if (doorInteractBoxes.isEmpty()) {
                nextInteractBoxes = List.of();
            } else {
                nextInteractBoxes = new ArrayList<>(doorInteractBoxes.size());
                for (CollisionBox cb : doorInteractBoxes) {
                    nextInteractBoxes.add(cb.rotateCW(s));
                }
            }

            return new WorkbenchNode(
                    id, name, group, visible, locked,
                    nextPosX, nextPosY, nextPosZ,
                    nextRot[0], nextRot[1], nextRot[2],
                    scaleX, scaleY, scaleZ,
                    pivotX, pivotY, pivotZ,
                    meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks,
                    nextKeyframes, nextBoxes, nextInteractBoxes);
        }

        public void collectAssetHashes(Set<AssetHash> out) {
            if (!meshHash.isEmpty() && !meshHash.startsWith("builtin:") && AssetHash.isValidHex(meshHash)) {
                out.add(new AssetHash(meshHash));
            }
            if (!textureHash.isEmpty() && AssetHash.isValidHex(textureHash)) {
                out.add(new AssetHash(textureHash));
            }
            for (WorkbenchNode child : children) {
                child.collectAssetHashes(out);
            }
        }

        private static float clampScale(float v) {
            if (!Float.isFinite(v)) return 1f;
            if (Math.abs(v) < 0.001f) return v < 0 ? -0.001f : 0.001f;
            return MathClamp.clamp(v, -MAX_SCALE, MAX_SCALE);
        }

        private static String newId(String prefix) {
            return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        }
    }
}
