package willow.train.hexie.custom.workbench;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.asset.ContentAssetStore;
import willow.train.hexie.base.collision.CollisionProvider;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;

/**
 * Z9 Model Workbench ("忘了") pure-Java hierarchical scene graph, cross-block collision boxes
 * (fed directly into Z0 {@link CollisionProvider}), smoothstep door keyframes (consumed by Z4),
 * and 4-format model import pipeline ({@code .bbmodel}, {@code .obj}, {@code .json}, {@code .glb/.gltf}).
 */
public final class WorkbenchModels {
    private WorkbenchModels() {}

    public enum NodeType {
        STATIC("static"),
        DOOR("door");

        private final String id;
        NodeType(String id) { this.id = id; }
        public String id() { return id; }

        public static NodeType fromId(String id) {
            return "door".equalsIgnoreCase(id) ? DOOR : STATIC;
        }

        public NodeType next() {
            NodeType[] all = values();
            return all[(ordinal() + 1) % all.length];
        }
    }

    public enum SupportedFormat {
        BBMODEL(".bbmodel"),
        OBJ(".obj"),
        MINECRAFT_JSON(".json"),
        GLTF(".gltf"),
        GLB(".glb");

        private final String extension;
        SupportedFormat(String extension) { this.extension = extension; }
        public String extension() { return extension; }

        public static SupportedFormat detect(String fileName) throws IOException {
            if (fileName == null || fileName.isBlank()) throw new IOException("Empty model file name");
            String lower = fileName.toLowerCase(Locale.ROOT);
            for (SupportedFormat f : values()) {
                if (lower.endsWith(f.extension)) return f;
            }
            throw new IOException("Unsupported model format: " + fileName + " (supported: .bbmodel/.obj/.json/.gltf/.glb)");
        }
    }

    /** Verbatim port of legacy {@code CollisionBoxEntry} (clamped to [-12, +13], min size 1/32 block). */
    public record CollisionBox(
            String id, String name,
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
            minX = x0; minY = y0; minZ = z0; maxX = x1; maxY = y1; maxZ = z1;
        }

        public static CollisionBox createDefault(String name) {
            return new CollisionBox(shortId(), name, 0f, 0f, 0f, 1f, 1f, 1f, true);
        }

        public static CollisionBox fromCenterSize(String id, String name,
                                                  float cx, float cy, float cz,
                                                  float sx, float sy, float sz,
                                                  boolean enabled) {
            float hx = Math.max(MIN_SIZE * 0.5f, Math.abs(sx) * 0.5f);
            float hy = Math.max(MIN_SIZE * 0.5f, Math.abs(sy) * 0.5f);
            float hz = Math.max(MIN_SIZE * 0.5f, Math.abs(sz) * 0.5f);
            return new CollisionBox(id, name, cx - hx, cy - hy, cz - hz, cx + hx, cy + hy, cz + hz, enabled);
        }

        public float centerX() { return (minX + maxX) * 0.5f; }
        public float centerY() { return (minY + maxY) * 0.5f; }
        public float centerZ() { return (minZ + maxZ) * 0.5f; }
        public float sizeX() { return maxX - minX; }
        public float sizeY() { return maxY - minY; }
        public float sizeZ() { return maxZ - minZ; }

        public CollisionBox withName(String next) {
            return new CollisionBox(id, next, minX, minY, minZ, maxX, maxY, maxZ, enabled);
        }

        public CollisionBox withEnabled(boolean next) {
            return new CollisionBox(id, name, minX, minY, minZ, maxX, maxY, maxZ, next);
        }

        public CollisionBox translated(float dx, float dy, float dz) {
            return new CollisionBox(id, name, minX + dx, minY + dy, minZ + dz, maxX + dx, maxY + dy, maxZ + dz, enabled);
        }

        public CollisionBox withCenter(float cx, float cy, float cz) {
            return fromCenterSize(id, name, cx, cy, cz, sizeX(), sizeY(), sizeZ(), enabled);
        }

        public CollisionBox withSize(float sx, float sy, float sz) {
            return fromCenterSize(id, name, centerX(), centerY(), centerZ(), sx, sy, sz, enabled);
        }

        public CollisionBox duplicate() {
            return new CollisionBox(shortId(), name + "_copy", minX, minY, minZ, maxX, maxY, maxZ, enabled);
        }

        public AABB toLocalAabb() {
            return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
        }

        public AABB toAabbAt(Cell anchor) {
            return new AABB(
                    anchor.x() + minX, anchor.y() + minY, anchor.z() + minZ,
                    anchor.x() + maxX, anchor.y() + maxY, anchor.z() + maxZ);
        }

        public long signature() {
            long h = 17L;
            h = h * 31L + Float.floatToIntBits(minX);
            h = h * 31L + Float.floatToIntBits(minY);
            h = h * 31L + Float.floatToIntBits(minZ);
            h = h * 31L + Float.floatToIntBits(maxX);
            h = h * 31L + Float.floatToIntBits(maxY);
            h = h * 31L + Float.floatToIntBits(maxZ);
            h = h * 31L + (enabled ? 1 : 0);
            return h;
        }

        private static float clampCoord(float v) {
            return Float.isFinite(v) ? Math.max(MIN_COORD, Math.min(MAX_COORD, v)) : 0f;
        }

        private static String shortId() {
            return "cb_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        }
    }

    /** Pure-Java keyframe matching Z4 {@code DoorKeyframe} smoothstep semantics (zero DAG cycle!). */
    public record Keyframe(float time, float posX, float posY, float posZ, float rotX, float rotY, float rotZ) {
        public static final float MAX_OFFSET = 16.0f;

        public Keyframe {
            time = Float.isFinite(time) ? Math.max(0f, Math.min(1f, time)) : 0f;
            posX = clampOff(posX); posY = clampOff(posY); posZ = clampOff(posZ);
            rotX = clampAng(rotX); rotY = clampAng(rotY); rotZ = clampAng(rotZ);
        }

        public static List<Keyframe> defaultDoor() {
            return List.of(new Keyframe(0f, 0f, 0f, 0f, 0f, 0f, 0f), new Keyframe(1f, 0.85f, 0f, 0f, 0f, 0f, 0f));
        }

        public Keyframe withTime(float t) { return new Keyframe(t, posX, posY, posZ, rotX, rotY, rotZ); }
        public Keyframe withPos(float x, float y, float z) { return new Keyframe(time, x, y, z, rotX, rotY, rotZ); }
        public Keyframe withRot(float rx, float ry, float rz) { return new Keyframe(time, posX, posY, posZ, rx, ry, rz); }

        public static List<Keyframe> sorted(List<Keyframe> frames) {
            if (frames == null || frames.isEmpty()) return defaultDoor();
            List<Keyframe> copy = new ArrayList<>(frames);
            copy.sort(Comparator.comparingDouble(Keyframe::time));
            return List.copyOf(copy);
        }

        public static Keyframe sample(List<Keyframe> keyframes, float progress) {
            if (keyframes == null || keyframes.isEmpty()) return new Keyframe(0f, 0f, 0f, 0f, 0f, 0f, 0f);
            float t = Float.isFinite(progress) ? Math.max(0f, Math.min(1f, progress)) : 0f;
            if (keyframes.size() == 1) return keyframes.get(0);
            Keyframe prev = keyframes.get(0);
            if (t <= prev.time) return prev;
            Keyframe last = keyframes.get(keyframes.size() - 1);
            if (t >= last.time) return last;
            for (int i = 1; i < keyframes.size(); i++) {
                Keyframe next = keyframes.get(i);
                if (t <= next.time) {
                    float span = next.time - prev.time;
                    float u = span <= 1e-6f ? 1f : Math.max(0f, Math.min(1f, (t - prev.time) / span));
                    float s = u * u * (3f - 2f * u);
                    return new Keyframe(t,
                            prev.posX + (next.posX - prev.posX) * s,
                            prev.posY + (next.posY - prev.posY) * s,
                            prev.posZ + (next.posZ - prev.posZ) * s,
                            prev.rotX + (next.rotX - prev.rotX) * s,
                            prev.rotY + (next.rotY - prev.rotY) * s,
                            prev.rotZ + (next.rotZ - prev.rotZ) * s);
                }
                prev = next;
            }
            return last;
        }

        public long signature() {
            long h = 17L;
            h = h * 31L + Float.floatToIntBits(time);
            h = h * 31L + Float.floatToIntBits(posX);
            h = h * 31L + Float.floatToIntBits(posY);
            h = h * 31L + Float.floatToIntBits(posZ);
            h = h * 31L + Float.floatToIntBits(rotX);
            h = h * 31L + Float.floatToIntBits(rotY);
            h = h * 31L + Float.floatToIntBits(rotZ);
            return h;
        }

        private static float clampOff(float v) { return Float.isFinite(v) ? Math.max(-MAX_OFFSET, Math.min(MAX_OFFSET, v)) : 0f; }
        private static float clampAng(float v) { return Float.isFinite(v) ? Math.max(-720f, Math.min(720f, v)) : 0f; }
    }

    /**
     * Root-group anchor block tag ("基准块标签"): specifies an integer world-block offset,
     * horizontal facing (NORTH/EAST/SOUTH/WEST), and vertical half (BOTTOM/TOP).
     * On save, any root group with {@code enabled == true} spawns a new {@code model_workbench}
     * ("忘了") block at {@code originPos + (offsetX, offsetY, offsetZ)} with that facing &amp; half.
     */
    public record AnchorTag(
            boolean enabled,
            int offsetX,
            int offsetY,
            int offsetZ,
            Face facing,
            boolean topHalf
    ) {
        public static final int MAX_OFFSET = 16;
        public static final AnchorTag NONE = new AnchorTag(false, 0, 0, 0, Face.NORTH, false);

        public AnchorTag {
            offsetX = Math.max(-MAX_OFFSET, Math.min(MAX_OFFSET, offsetX));
            offsetY = Math.max(-MAX_OFFSET, Math.min(MAX_OFFSET, offsetY));
            offsetZ = Math.max(-MAX_OFFSET, Math.min(MAX_OFFSET, offsetZ));
            facing = normalizeHorizontal(facing);
        }

        public static Face normalizeHorizontal(Face f) {
            if (f == Face.EAST || f == Face.SOUTH || f == Face.WEST) return f;
            return Face.NORTH;
        }

        public static AnchorTag enabledDefault() {
            return new AnchorTag(true, 0, 0, 0, Face.NORTH, false);
        }

        public AnchorTag withEnabled(boolean next) {
            return new AnchorTag(next, offsetX, offsetY, offsetZ, facing, topHalf);
        }

        public AnchorTag withOffset(int x, int y, int z) {
            return new AnchorTag(enabled, x, y, z, facing, topHalf);
        }

        public AnchorTag withFacing(Face next) {
            return new AnchorTag(enabled, offsetX, offsetY, offsetZ, next, topHalf);
        }

        public AnchorTag nextFacing() {
            Face next = switch (facing) {
                case NORTH -> Face.EAST;
                case EAST -> Face.SOUTH;
                case SOUTH -> Face.WEST;
                default -> Face.NORTH;
            };
            return withFacing(next);
        }

        public AnchorTag withTopHalf(boolean next) {
            return new AnchorTag(enabled, offsetX, offsetY, offsetZ, facing, next);
        }
    }

    /** Verbatim pure-Java port of {@code WorkbenchNode} using {@link Mat4} (zero JOML/MC). */
    public record Node(
            String id, String name, boolean group, boolean visible, boolean locked,
            float posX, float posY, float posZ,
            float rotX, float rotY, float rotZ,
            float scaleX, float scaleY, float scaleZ,
            float pivotX, float pivotY, float pivotZ,
            String meshHash, String textureHash, String sourceFormat,
            List<Node> children, NodeType nodeType, int doorDurationTicks,
            List<Keyframe> doorKeyframes, List<CollisionBox> collisionBoxes,
            List<CollisionBox> doorInteractBoxes, AnchorTag anchorTag
    ) {
        public static final String BUILTIN_CUBE_HASH = "builtin:cube";
        public static final float MAX_POS = 32.0f;
        public static final float MAX_SCALE = 32.0f;
        public static final int MAX_DEPTH = 12;
        public static final int MAX_CHILDREN = 256;
        public static final int MAX_KEYFRAMES = 64;
        public static final int MAX_COLLISION_BOXES = 64;

        public Node(
                String id, String name, boolean group, boolean visible, boolean locked,
                float posX, float posY, float posZ,
                float rotX, float rotY, float rotZ,
                float scaleX, float scaleY, float scaleZ,
                float pivotX, float pivotY, float pivotZ,
                String meshHash, String textureHash, String sourceFormat,
                List<Node> children, NodeType nodeType, int doorDurationTicks,
                List<Keyframe> doorKeyframes, List<CollisionBox> collisionBoxes) {
            this(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, List.of(), AnchorTag.NONE);
        }

        public Node {
            id = (id == null || id.isBlank()) ? newId(group ? "grp_" : "mdl_") : id;
            name = (name == null || name.isBlank()) ? (group ? "新建组" : "模型") : name;
            posX = clamp(posX, -MAX_POS, MAX_POS); posY = clamp(posY, -MAX_POS, MAX_POS); posZ = clamp(posZ, -MAX_POS, MAX_POS);
            rotX = clamp(rotX, -720f, 720f); rotY = clamp(rotY, -720f, 720f); rotZ = clamp(rotZ, -720f, 720f);
            scaleX = clampScale(scaleX); scaleY = clampScale(scaleY); scaleZ = clampScale(scaleZ);
            pivotX = clamp(pivotX, -MAX_POS, MAX_POS); pivotY = clamp(pivotY, -MAX_POS, MAX_POS); pivotZ = clamp(pivotZ, -MAX_POS, MAX_POS);
            meshHash = meshHash == null ? "" : meshHash;
            textureHash = textureHash == null ? "" : textureHash;
            sourceFormat = sourceFormat == null ? "" : sourceFormat;
            children = children == null ? List.of() : List.copyOf(children);
            nodeType = nodeType == null ? NodeType.STATIC : nodeType;
            doorDurationTicks = Math.max(2, Math.min(200, doorDurationTicks <= 0 ? 20 : doorDurationTicks));
            doorKeyframes = doorKeyframes == null ? List.of() : List.copyOf(doorKeyframes);
            collisionBoxes = collisionBoxes == null ? List.of() : List.copyOf(collisionBoxes);
            doorInteractBoxes = doorInteractBoxes == null ? List.of() : List.copyOf(doorInteractBoxes);
            anchorTag = anchorTag == null ? AnchorTag.NONE : anchorTag;
        }

        public static Node createGroup(String name) {
            return new Node(newId("grp_"), name, true, true, false,
                    0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f, 1f, 0f, 0f, 0f,
                    "", "", "", List.of(), NodeType.STATIC, 20, List.of(), List.of());
        }

        public static Node createCube(String name) {
            return new Node(newId("cub_"), name, false, true, false,
                    0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f, 1f, 0f, 0f, 0f,
                    BUILTIN_CUBE_HASH, "", "cube", List.of(), NodeType.STATIC, 20, List.of(), List.of());
        }

        public static Node createImportedModel(String name, String meshHash, String textureHash, String sourceFormat) {
            return new Node(newId("mdl_"), name, false, true, false,
                    0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f, 1f, 0f, 0f, 0f,
                    meshHash, textureHash == null ? "" : textureHash, sourceFormat == null ? "" : sourceFormat,
                    List.of(), NodeType.STATIC, 20, List.of(), List.of());
        }

        public Node withName(String next) {
            return new Node(id, next, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag);
        }

        public Node withVisible(boolean next) {
            return new Node(id, name, group, next, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag);
        }

        public Node withLocked(boolean next) {
            return new Node(id, name, group, visible, next, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag);
        }

        public Node withPos(float x, float y, float z) {
            return new Node(id, name, group, visible, locked, x, y, z, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag);
        }

        public Node withRot(float rx, float ry, float rz) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rx, ry, rz,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag);
        }

        public Node withScale(float sx, float sy, float sz) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    sx, sy, sz, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag);
        }

        public Node withPivot(float x, float y, float z) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, x, y, z, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag);
        }

        public Node withTextureHash(String nextTexHash) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, nextTexHash == null ? "" : nextTexHash,
                    sourceFormat, children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes,
                    doorInteractBoxes, anchorTag);
        }

        public Node withChildren(List<Node> nextChildren) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    nextChildren, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag);
        }

        public Node withNodeType(NodeType nextType) {
            List<Keyframe> kfs = nextType == NodeType.DOOR && doorKeyframes.isEmpty()
                    ? Keyframe.defaultDoor() : doorKeyframes;
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nextType, doorDurationTicks, kfs, collisionBoxes, doorInteractBoxes, anchorTag);
        }

        public Node withDoorDurationTicks(int ticks) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, ticks, doorKeyframes, collisionBoxes, doorInteractBoxes, anchorTag);
        }

        public Node withDoorKeyframes(List<Keyframe> nextKeyframes) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, Keyframe.sorted(nextKeyframes), collisionBoxes,
                    doorInteractBoxes, anchorTag);
        }

        public Node withCollisionBoxes(List<CollisionBox> nextBoxes) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, nextBoxes, doorInteractBoxes, anchorTag);
        }

        public Node withDoorInteractBoxes(List<CollisionBox> nextBoxes) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, nextBoxes, anchorTag);
        }

        public Node withAnchorTag(AnchorTag nextTag) {
            return new Node(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, nextTag);
        }

        public Node duplicateWithNewIds() {
            List<Node> dupChildren = new ArrayList<>(children.size());
            for (Node c : children) dupChildren.add(c.duplicateWithNewIds());
            List<CollisionBox> dupBoxes = new ArrayList<>(collisionBoxes.size());
            for (CollisionBox b : collisionBoxes) dupBoxes.add(b.duplicate());
            List<CollisionBox> dupInteract = new ArrayList<>(doorInteractBoxes.size());
            for (CollisionBox b : doorInteractBoxes) dupInteract.add(b.duplicate());
            return new Node(newId(group ? "grp_" : "mdl_"), name + "_copy", group, visible, false,
                    posX, posY, posZ, rotX, rotY, rotZ, scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ,
                    meshHash, textureHash, sourceFormat, dupChildren, nodeType, doorDurationTicks, doorKeyframes,
                    dupBoxes, dupInteract, AnchorTag.NONE);
        }

        public Mat4 localMatrix() {
            return composeTransform(posX, posY, posZ, rotX, rotY, rotZ, scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ);
        }

        public Mat4 doorAnimationMatrix(float progress) {
            if (nodeType != NodeType.DOOR || doorKeyframes.isEmpty()) return Mat4.IDENTITY;
            Keyframe kf = Keyframe.sample(doorKeyframes, progress);
            return composeTransform(kf.posX(), kf.posY(), kf.posZ(),
                    kf.rotX(), kf.rotY(), kf.rotZ(), 1f, 1f, 1f,
                    pivotX + posX, pivotY + posY, pivotZ + posZ);
        }

        /** Exact Blockbench-aligned TRS transform: {@code T(pos+pivot) * Rz * Ry * Rx * S * T(-pivot)}. */
        public static Mat4 composeTransform(float px, float py, float pz, float rxDeg, float ryDeg, float rzDeg,
                                            float sx, float sy, float sz, float pivX, float pivY, float pivZ) {
            Mat4 m = Mat4.translation(px + pivX, py + pivY, pz + pivZ);
            if (rzDeg != 0f) m = m.mul(Mat4.rotationZ(Math.toRadians(rzDeg)));
            if (ryDeg != 0f) m = m.mul(Mat4.rotationY(Math.toRadians(ryDeg)));
            if (rxDeg != 0f) m = m.mul(Mat4.rotationX(Math.toRadians(rxDeg)));
            if (sx != 1f || sy != 1f || sz != 1f) m = m.mul(Mat4.scale(sx, sy, sz));
            if (pivX != 0f || pivY != 0f || pivZ != 0f) m = m.mul(Mat4.translation(-pivX, -pivY, -pivZ));
            return m;
        }

        public void collectAssetHashes(Set<String> out) {
            collectAssetHashes(out, 0);
        }

        private void collectAssetHashes(Set<String> out, int depth) {
            if (!meshHash.isEmpty() && !meshHash.startsWith("builtin:")) out.add(meshHash);
            if (!textureHash.isEmpty()) out.add(textureHash);
            if (depth >= MAX_DEPTH) return;
            for (Node c : children) c.collectAssetHashes(out, depth + 1);
        }

        public int subtreeDepth() {
            return subtreeDepth(0);
        }

        private int subtreeDepth(int currentDepth) {
            if (children.isEmpty() || currentDepth > MAX_DEPTH) return currentDepth;
            int max = currentDepth;
            for (Node c : children) {
                int d = c.subtreeDepth(currentDepth + 1);
                if (d > max) max = d;
            }
            return max;
        }

        public void validateDepth(int currentDepth) {
            if (currentDepth > MAX_DEPTH || (currentDepth == MAX_DEPTH && !children.isEmpty())) {
                throw new IllegalArgumentException("Workbench tree exceeds max depth " + MAX_DEPTH);
            }
            for (Node c : children) {
                c.validateDepth(currentDepth + 1);
            }
        }

        public long renderSignature() {
            return renderSignature(0);
        }

        private long renderSignature(int depth) {
            long h = 17L;
            h = h * 31L + (group ? 1 : 0);
            h = h * 31L + (visible ? 1 : 0);
            h = h * 31L + Float.floatToIntBits(posX);
            h = h * 31L + Float.floatToIntBits(posY);
            h = h * 31L + Float.floatToIntBits(posZ);
            h = h * 31L + Float.floatToIntBits(rotX);
            h = h * 31L + Float.floatToIntBits(rotY);
            h = h * 31L + Float.floatToIntBits(rotZ);
            h = h * 31L + Float.floatToIntBits(scaleX);
            h = h * 31L + Float.floatToIntBits(scaleY);
            h = h * 31L + Float.floatToIntBits(scaleZ);
            h = h * 31L + Float.floatToIntBits(pivotX);
            h = h * 31L + Float.floatToIntBits(pivotY);
            h = h * 31L + Float.floatToIntBits(pivotZ);
            h = h * 31L + meshHash.hashCode();
            h = h * 31L + textureHash.hashCode();
            h = h * 31L + nodeType.ordinal();
            h = h * 31L + doorDurationTicks;
            for (Keyframe kf : doorKeyframes) h = h * 31L + kf.signature();
            if (depth < MAX_DEPTH) {
                for (Node c : children) h = h * 31L + c.renderSignature(depth + 1);
            }
            return h;
        }

        private static float clamp(float v, float lo, float hi) { return Float.isFinite(v) ? Math.max(lo, Math.min(hi, v)) : 0f; }
        private static float clampScale(float v) {
            if (!Float.isFinite(v)) return 1f;
            if (Math.abs(v) < 0.001f) return v < 0 ? -0.001f : 0.001f;
            return Math.max(-MAX_SCALE, Math.min(MAX_SCALE, v));
        }

        private static String newId(String prefix) {
            return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        }
    }

    public record SceneConfig(List<Node> roots, int version) {
        public static final int CURRENT_VERSION = 1;
        public static final int MAX_ROOTS = 128;
        public static final SceneConfig EMPTY = new SceneConfig(List.of(), CURRENT_VERSION);

        public SceneConfig {
            if (roots == null || roots.isEmpty()) {
                roots = List.of();
            } else {
                int limit = Math.min(roots.size(), MAX_ROOTS);
                roots = List.copyOf(roots.subList(0, limit));
            }
            version = version <= 0 ? CURRENT_VERSION : version;
        }

        public boolean isEmpty() {
            return roots.isEmpty();
        }

        public SceneConfig withRoots(List<Node> nextRoots) {
            return new SceneConfig(nextRoots, CURRENT_VERSION);
        }

        public int maxDepth() {
            int max = 0;
            for (Node r : roots) {
                int d = r.subtreeDepth();
                if (d > max) max = d;
            }
            return max;
        }

        public void validateDepth() {
            for (Node r : roots) {
                r.validateDepth(0);
            }
        }

        public boolean hasDoorRoots() {
            for (Node r : roots) {
                if (r.nodeType() == NodeType.DOOR) return true;
            }
            return false;
        }

        public int doorDurationTicks() {
            int max = 20;
            boolean found = false;
            for (Node r : roots) {
                if (r.nodeType() == NodeType.DOOR) {
                    if (!found) { max = r.doorDurationTicks(); found = true; }
                    else max = Math.max(max, r.doorDurationTicks());
                }
            }
            return max;
        }

        public List<CollisionBox> staticCollisionBoxes() {
            List<CollisionBox> out = new ArrayList<>();
            for (Node r : roots) {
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
            for (Node r : roots) {
                if (r.nodeType() == NodeType.DOOR) {
                    for (CollisionBox cb : r.collisionBoxes()) {
                        if (cb.enabled()) out.add(cb);
                    }
                }
            }
            return out;
        }

        /** Active collision boxes (DOOR roots release collision when {@code doorOpen == true}). */
        public List<CollisionBox> activeCollisionBoxes(boolean doorOpen) {
            List<CollisionBox> out = new ArrayList<>();
            for (Node r : roots) {
                if (doorOpen && r.nodeType() == NodeType.DOOR) continue;
                for (CollisionBox cb : r.collisionBoxes()) {
                    if (cb.enabled()) out.add(cb);
                }
            }
            return out;
        }

        public List<CollisionBox> allCollisionBoxesIncludingDoors() {
            List<CollisionBox> out = new ArrayList<>();
            for (Node r : roots) {
                for (CollisionBox cb : r.collisionBoxes()) {
                    if (cb.enabled()) out.add(cb);
                }
            }
            return out;
        }

        public List<CollisionBox> doorInteractBoxes() {
            List<CollisionBox> out = new ArrayList<>();
            for (Node r : roots) {
                if (r.nodeType() == NodeType.DOOR) {
                    for (CollisionBox cb : r.doorInteractBoxes()) {
                        if (cb.enabled()) out.add(cb);
                    }
                }
            }
            return out;
        }

        public boolean hasManualDoorInteractBoxes() {
            for (Node r : roots) {
                if (r.nodeType() == NodeType.DOOR) {
                    for (CollisionBox cb : r.doorInteractBoxes()) {
                        if (cb.enabled()) return true;
                    }
                }
            }
            return false;
        }

        public boolean hasAnchorTaggedRoots() {
            for (Node r : roots) {
                if (r.group() && r.anchorTag().enabled()) return true;
            }
            return false;
        }

        public Set<String> referencedAssetHashes() {
            Set<String> out = new LinkedHashSet<>();
            for (Node r : roots) r.collectAssetHashes(out);
            return out;
        }

        public long renderSignature() {
            long h = 31L + version;
            for (Node r : roots) h = h * 31L + r.renderSignature();
            return h;
        }

        public long collisionSignature() {
            long h = 17L;
            for (Node r : roots) {
                h = h * 31L + r.nodeType().ordinal();
                for (CollisionBox cb : r.collisionBoxes()) h = h * 31L + cb.signature();
            }
            return h;
        }

        /** Clips a list of anchor-relative boxes into a specific integer cell offset {@code (dx, dy, dz)} in local [0..1]³ coords. */
        public static List<AABB> clipBoxesToCell(List<CollisionBox> boxes, int dx, int dy, int dz) {
            List<AABB> clipped = new ArrayList<>();
            if (boxes == null || boxes.isEmpty()) return clipped;
            for (CollisionBox cb : boxes) {
                if (!cb.enabled()) continue;
                double x0 = Math.max(0.0, Math.min(1.0, (double) cb.minX() - dx));
                double y0 = Math.max(0.0, Math.min(1.0, (double) cb.minY() - dy));
                double z0 = Math.max(0.0, Math.min(1.0, (double) cb.minZ() - dz));
                double x1 = Math.max(0.0, Math.min(1.0, (double) cb.maxX() - dx));
                double y1 = Math.max(0.0, Math.min(1.0, (double) cb.maxY() - dy));
                double z1 = Math.max(0.0, Math.min(1.0, (double) cb.maxZ() - dz));
                if (x1 - x0 > 1e-4 && y1 - y0 > 1e-4 && z1 - z0 > 1e-4) {
                    clipped.add(new AABB(x0, y0, z0, x1, y1, z1));
                }
            }
            return clipped;
        }

        /** Returns every non-anchor integer cell offset {@code (dx, dy, dz)} in {@code [-12..12]} overlapped by enabled collision boxes. */
        public Set<Cell> spannedExternalCells() {
            Set<Cell> out = new LinkedHashSet<>();
            for (CollisionBox cb : allCollisionBoxesIncludingDoors()) {
                if (!cb.enabled()) continue;
                int x0 = Math.max(-12, (int) Math.floor(cb.minX()));
                int y0 = Math.max(-12, (int) Math.floor(cb.minY()));
                int z0 = Math.max(-12, (int) Math.floor(cb.minZ()));
                int x1 = Math.min(12, (int) Math.ceil(cb.maxX()) - 1);
                int y1 = Math.min(12, (int) Math.ceil(cb.maxY()) - 1);
                int z1 = Math.min(12, (int) Math.ceil(cb.maxZ()) - 1);
                for (int dx = x0; dx <= x1; dx++) {
                    for (int dy = y0; dy <= y1; dy++) {
                        for (int dz = z0; dz <= z1; dz++) {
                            if (dx == 0 && dy == 0 && dz == 0) continue;
                            double bx0 = Math.max(0.0, (double) cb.minX() - dx);
                            double by0 = Math.max(0.0, (double) cb.minY() - dy);
                            double bz0 = Math.max(0.0, (double) cb.minZ() - dz);
                            double bx1 = Math.min(1.0, (double) cb.maxX() - dx);
                            double by1 = Math.min(1.0, (double) cb.maxY() - dy);
                            double bz1 = Math.min(1.0, (double) cb.maxZ() - dz);
                            if (bx1 - bx0 > 1e-4 && by1 - by0 > 1e-4 && bz1 - bz0 > 1e-4) {
                                out.add(new Cell(dx, dy, dz));
                            }
                        }
                    }
                }
            }
            return out;
        }

        /** Bridges this workbench scene into Z0 {@link CollisionProvider} at {@code anchorCell}. */
        public CollisionProvider asCollisionProvider(Cell anchorCell, boolean doorOpen) {
            Objects.requireNonNull(anchorCell, "anchorCell");
            List<AABB> boxes = new ArrayList<>();
            for (CollisionBox cb : activeCollisionBoxes(doorOpen)) {
                boxes.add(cb.toAabbAt(anchorCell));
            }
            return queryBox -> {
                List<AABB> hits = new ArrayList<>();
                for (AABB b : boxes) {
                    if (b.intersects(queryBox)) hits.add(b);
                }
                return hits;
            };
        }

        /** Converts this scene to Z0 {@link ModelWorkbenchCellData} with empty spawned collider offset list. */
        public ModelWorkbenchCellData toCellData(boolean doorOpen) {
            return WorkbenchModels.toCellData(this, doorOpen, List.of());
        }

        /** Converts this scene to Z0 {@link ModelWorkbenchCellData} with explicit relative spawned collider offsets. */
        public ModelWorkbenchCellData toCellData(boolean doorOpen, List<Cell> spawnedColliderOffsets) {
            return WorkbenchModels.toCellData(this, doorOpen, spawnedColliderOffsets);
        }

        /** Converts this scene to Z0 {@link ModelWorkbenchCellData}, populating relative collider offsets via {@link WorkbenchColliderPlanner}. */
        public ModelWorkbenchCellData toCellDataWithPlannedColliders(boolean doorOpen) {
            return WorkbenchModels.toCellDataWithPlannedColliders(this, doorOpen);
        }

        /** Converts a Z0 {@link ModelWorkbenchCellData} payload back into a {@link SceneConfig}. */
        public static SceneConfig fromCellData(ModelWorkbenchCellData cellData) {
            return WorkbenchModels.fromCellData(cellData);
        }
    }

    // ==================== Seamless Pure-Java Conversion <-> Z0 ModelWorkbenchCellData ====================

    /** Converts a {@link SceneConfig} into Z0 {@link ModelWorkbenchCellData} with empty collider offsets. */
    public static ModelWorkbenchCellData toCellData(SceneConfig scene, boolean doorOpen) {
        return toCellData(scene, doorOpen, List.of());
    }

    /** Converts a {@link SceneConfig} into Z0 {@link ModelWorkbenchCellData} with explicit relative collider offsets. */
    public static ModelWorkbenchCellData toCellData(SceneConfig scene, boolean doorOpen, List<Cell> spawnedColliderOffsets) {
        if (scene == null) {
            return new ModelWorkbenchCellData(List.of(), SceneConfig.CURRENT_VERSION, doorOpen,
                    spawnedColliderOffsets == null ? List.of() : spawnedColliderOffsets);
        }
        int limit = Math.min(scene.roots().size(), ModelWorkbenchCellData.MAX_ROOTS);
        List<ModelWorkbenchCellData.WorkbenchNode> outRoots = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            outRoots.add(toCellNode(scene.roots().get(i), 0));
        }
        return new ModelWorkbenchCellData(outRoots, scene.version(), doorOpen,
                spawnedColliderOffsets == null ? List.of() : spawnedColliderOffsets);
    }

    /** Converts a {@link SceneConfig} into Z0 {@link ModelWorkbenchCellData} with planned relative collider offsets. */
    public static ModelWorkbenchCellData toCellDataWithPlannedColliders(SceneConfig scene, boolean doorOpen) {
        SceneConfig safe = scene == null ? SceneConfig.EMPTY : scene;
        List<Cell> offsets = WorkbenchColliderPlanner.plan(safe).spawnedColliderOffsets();
        return toCellData(safe, doorOpen, offsets);
    }

    /** Converts a Z0 {@link ModelWorkbenchCellData} payload back into a pure {@link SceneConfig}. */
    public static SceneConfig fromCellData(ModelWorkbenchCellData cellData) {
        if (cellData == null || cellData.roots().isEmpty()) {
            return cellData == null ? SceneConfig.EMPTY : new SceneConfig(List.of(), cellData.version());
        }
        int limit = Math.min(cellData.roots().size(), SceneConfig.MAX_ROOTS);
        List<Node> outRoots = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            outRoots.add(fromCellNode(cellData.roots().get(i), 0));
        }
        return new SceneConfig(outRoots, cellData.version());
    }

    public static ModelWorkbenchCellData.WorkbenchNode toCellNode(Node node) {
        Objects.requireNonNull(node, "node");
        return toCellNode(node, 0);
    }

    private static ModelWorkbenchCellData.WorkbenchNode toCellNode(Node n, int depth) {
        List<ModelWorkbenchCellData.WorkbenchNode> ch;
        if (depth < Node.MAX_DEPTH && !n.children().isEmpty()) {
            int limit = Math.min(n.children().size(), Node.MAX_CHILDREN);
            ch = new ArrayList<>(limit);
            for (int i = 0; i < limit; i++) {
                ch.add(toCellNode(n.children().get(i), depth + 1));
            }
        } else {
            ch = List.of();
        }
        List<ModelWorkbenchCellData.DoorKeyframe> kfs;
        if (n.doorKeyframes().isEmpty()) {
            kfs = List.of();
        } else {
            int limit = Math.min(n.doorKeyframes().size(), Node.MAX_KEYFRAMES);
            kfs = new ArrayList<>(limit);
            for (int i = 0; i < limit; i++) {
                kfs.add(toCellKeyframe(n.doorKeyframes().get(i)));
            }
        }
        List<ModelWorkbenchCellData.CollisionBox> cbs;
        if (n.collisionBoxes().isEmpty()) {
            cbs = List.of();
        } else {
            int limit = Math.min(n.collisionBoxes().size(), Node.MAX_COLLISION_BOXES);
            cbs = new ArrayList<>(limit);
            for (int i = 0; i < limit; i++) {
                cbs.add(toCellCollisionBox(n.collisionBoxes().get(i)));
            }
        }
        List<ModelWorkbenchCellData.CollisionBox> dibs;
        if (n.doorInteractBoxes().isEmpty()) {
            dibs = List.of();
        } else {
            int limit = Math.min(n.doorInteractBoxes().size(), Node.MAX_COLLISION_BOXES);
            dibs = new ArrayList<>(limit);
            for (int i = 0; i < limit; i++) {
                dibs.add(toCellCollisionBox(n.doorInteractBoxes().get(i)));
            }
        }
        return new ModelWorkbenchCellData.WorkbenchNode(
                n.id(), n.name(), n.group(), n.visible(), n.locked(),
                n.posX(), n.posY(), n.posZ(),
                n.rotX(), n.rotY(), n.rotZ(),
                n.scaleX(), n.scaleY(), n.scaleZ(),
                n.pivotX(), n.pivotY(), n.pivotZ(),
                n.meshHash(), n.textureHash(), n.sourceFormat(),
                ch, toCellNodeType(n.nodeType()), n.doorDurationTicks(), kfs, cbs, dibs);
    }

    public static Node fromCellNode(ModelWorkbenchCellData.WorkbenchNode node) {
        Objects.requireNonNull(node, "node");
        return fromCellNode(node, 0);
    }

    private static Node fromCellNode(ModelWorkbenchCellData.WorkbenchNode n, int depth) {
        List<Node> ch;
        if (depth < Node.MAX_DEPTH && !n.children().isEmpty()) {
            int limit = Math.min(n.children().size(), Node.MAX_CHILDREN);
            ch = new ArrayList<>(limit);
            for (int i = 0; i < limit; i++) {
                ch.add(fromCellNode(n.children().get(i), depth + 1));
            }
        } else {
            ch = List.of();
        }
        List<Keyframe> kfs;
        if (n.doorKeyframes().isEmpty()) {
            kfs = List.of();
        } else {
            int limit = Math.min(n.doorKeyframes().size(), Node.MAX_KEYFRAMES);
            kfs = new ArrayList<>(limit);
            for (int i = 0; i < limit; i++) {
                kfs.add(fromCellKeyframe(n.doorKeyframes().get(i)));
            }
        }
        List<CollisionBox> cbs;
        if (n.collisionBoxes().isEmpty()) {
            cbs = List.of();
        } else {
            int limit = Math.min(n.collisionBoxes().size(), Node.MAX_COLLISION_BOXES);
            cbs = new ArrayList<>(limit);
            for (int i = 0; i < limit; i++) {
                cbs.add(fromCellCollisionBox(n.collisionBoxes().get(i)));
            }
        }
        List<CollisionBox> dibs;
        if (n.doorInteractBoxes().isEmpty()) {
            dibs = List.of();
        } else {
            int limit = Math.min(n.doorInteractBoxes().size(), Node.MAX_COLLISION_BOXES);
            dibs = new ArrayList<>(limit);
            for (int i = 0; i < limit; i++) {
                dibs.add(fromCellCollisionBox(n.doorInteractBoxes().get(i)));
            }
        }
        return new Node(
                n.id(), n.name(), n.group(), n.visible(), n.locked(),
                n.posX(), n.posY(), n.posZ(),
                n.rotX(), n.rotY(), n.rotZ(),
                n.scaleX(), n.scaleY(), n.scaleZ(),
                n.pivotX(), n.pivotY(), n.pivotZ(),
                n.meshHash(), n.textureHash(), n.sourceFormat(),
                ch, fromCellNodeType(n.nodeType()), n.doorDurationTicks(), kfs, cbs, dibs, AnchorTag.NONE);
    }

    public static ModelWorkbenchCellData.DoorKeyframe toCellKeyframe(Keyframe kf) {
        Objects.requireNonNull(kf, "kf");
        return new ModelWorkbenchCellData.DoorKeyframe(
                kf.time(), kf.posX(), kf.posY(), kf.posZ(), kf.rotX(), kf.rotY(), kf.rotZ());
    }

    public static Keyframe fromCellKeyframe(ModelWorkbenchCellData.DoorKeyframe kf) {
        Objects.requireNonNull(kf, "kf");
        return new Keyframe(
                kf.time(), kf.posX(), kf.posY(), kf.posZ(), kf.rotX(), kf.rotY(), kf.rotZ());
    }

    public static ModelWorkbenchCellData.CollisionBox toCellCollisionBox(CollisionBox cb) {
        Objects.requireNonNull(cb, "cb");
        return new ModelWorkbenchCellData.CollisionBox(
                cb.id(), cb.name(), cb.minX(), cb.minY(), cb.minZ(), cb.maxX(), cb.maxY(), cb.maxZ(), cb.enabled());
    }

    public static CollisionBox fromCellCollisionBox(ModelWorkbenchCellData.CollisionBox cb) {
        Objects.requireNonNull(cb, "cb");
        return new CollisionBox(
                cb.id(), cb.name(), cb.minX(), cb.minY(), cb.minZ(), cb.maxX(), cb.maxY(), cb.maxZ(), cb.enabled());
    }

    public static ModelWorkbenchCellData.NodeType toCellNodeType(NodeType type) {
        return type == NodeType.DOOR ? ModelWorkbenchCellData.NodeType.DOOR : ModelWorkbenchCellData.NodeType.STATIC;
    }

    public static NodeType fromCellNodeType(ModelWorkbenchCellData.NodeType type) {
        return type == ModelWorkbenchCellData.NodeType.DOOR ? NodeType.DOOR : NodeType.STATIC;
    }

    /**
     * Imports a local 3D model file ({@code .bbmodel}, {@code .obj}, {@code .json}, {@code .gltf}, {@code .glb})
     * via {@link ExternalModelImporter}, stores all generated HXMB mesh blobs and PNG textures inside
     * Z0 {@link ContentAssetStore}, and returns the ready-to-edit root {@link Node}.
     */
    public static Node importModelToStore(Path modelFile, ContentAssetStore store) throws IOException {
        Objects.requireNonNull(modelFile, "modelFile");
        Objects.requireNonNull(store, "store");
        ExternalModelImporter.ImportResult res = ExternalModelImporter.importFile(modelFile);
        for (Map.Entry<String, byte[]> entry : res.assetBlobs().entrySet()) {
            byte[] bytes = entry.getValue();
            AssetKind kind = isPngBytes(bytes) ? AssetKind.WORKBENCH_PNG : AssetKind.WORKBENCH_MESH;
            AssetHash hash = store.put(kind, bytes);
            store.retain(hash);
        }
        return res.rootNode();
    }

    private static boolean isPngBytes(byte[] bytes) {
        return bytes != null && bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89
                && bytes[1] == 'P'
                && bytes[2] == 'N'
                && bytes[3] == 'G';
    }
}
