package willow.train.hexie.base.space.payload;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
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
        if (hasAnyV5Features(roots, 0)) {
            version = Math.max(version, 5);
        } else if (hasAnyRenderLayers(roots, 0)) {
            version = Math.max(version, 4);
        } else if (hasAnyDoorPresets(roots, 0)) {
            version = Math.max(version, 3);
        } else if (hasAnyDoorInteractBoxes(roots, 0)) {
            version = Math.max(version, 2);
        }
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

    public boolean hasCouplerRoots() {
        for (WorkbenchNode r : roots) {
            if (r.nodeType() == NodeType.COUPLER) return true;
        }
        return false;
    }

    public List<WorkbenchNode> couplerRoots() {
        List<WorkbenchNode> out = new ArrayList<>();
        for (WorkbenchNode r : roots) {
            if (r.nodeType() == NodeType.COUPLER) out.add(r);
        }
        return out;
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
                r.collectEnabledCollisionBoxes(out, 0);
            }
        }
        return out;
    }

    /** Enabled collision boxes recursively collected strictly from visible {@link NodeType#STATIC} roots. */
    public List<CollisionBox> pureStaticCollisionBoxes() {
        List<CollisionBox> out = new ArrayList<>();
        for (WorkbenchNode r : roots) {
            if (r.visible() && r.nodeType() == NodeType.STATIC) {
                r.collectEnabledCollisionBoxes(out, 0);
            }
        }
        return out;
    }

    /** Unified collision + interaction boxes recursively collected from visible {@link NodeType#COUPLER} roots. */
    public List<CollisionBox> couplerCollisionBoxes() {
        List<CollisionBox> out = new ArrayList<>();
        for (WorkbenchNode r : roots) {
            if (r.visible() && r.nodeType() == NodeType.COUPLER) {
                r.collectEnabledCollisionBoxes(out, 0);
            }
        }
        return out;
    }

    public List<CollisionBox> doorCollisionBoxes() {
        List<CollisionBox> out = new ArrayList<>();
        for (WorkbenchNode r : roots) {
            if (r.nodeType() == NodeType.DOOR) {
                r.collectEnabledCollisionBoxes(out, 0);
            }
        }
        return out;
    }

    /** Returns enabled door collision boxes transformed by each {@link NodeType#DOOR} root's animation at {@code doorProgress}. */
    public List<CollisionBox> doorCollisionBoxes(float doorProgress) {
        List<CollisionBox> out = new ArrayList<>();
        for (WorkbenchNode r : roots) {
            if (r.nodeType() == NodeType.DOOR) {
                out.addAll(r.transformedCollisionBoxes(doorProgress));
            }
        }
        return out;
    }

    /** Active collision boxes at continuous door animation progress {@code 0..1}: static boxes + moved door boxes. */
    public List<CollisionBox> activeCollisionBoxes(float doorProgress) {
        List<CollisionBox> out = new ArrayList<>();
        for (WorkbenchNode r : roots) {
            if (r.nodeType() == NodeType.DOOR) {
                out.addAll(r.transformedCollisionBoxes(doorProgress));
            } else {
                r.collectEnabledCollisionBoxes(out, 0);
            }
        }
        return out;
    }

    /** Active collision boxes ({@code isDoorOpen ? 1.0f : 0.0f} so open doors move to their open pose). */
    public List<CollisionBox> activeCollisionBoxes(boolean isDoorOpen) {
        return activeCollisionBoxes(isDoorOpen ? 1.0f : 0.0f);
    }

    public List<CollisionBox> allCollisionBoxesIncludingDoors() {
        List<CollisionBox> out = new ArrayList<>();
        for (WorkbenchNode r : roots) {
            r.collectEnabledCollisionBoxes(out, 0);
        }
        return out;
    }

    /**
     * Unified door interaction boxes: returns all enabled {@link CollisionBox}es configured on
     * {@link NodeType#DOOR} root groups (serving both physical collision and ray-pick door interaction).
     */
    public List<CollisionBox> doorInteractBoxes() {
        return doorCollisionBoxes();
    }

    /** Unified door interaction boxes at continuous door animation progress {@code 0..1}. */
    public List<CollisionBox> doorInteractBoxes(float doorProgress) {
        return doorCollisionBoxes(doorProgress);
    }

    /** Returns {@code true} if any {@link NodeType#DOOR} root group (or its sub-groups) has at least one enabled collision/interact box. */
    public boolean hasManualDoorInteractBoxes() {
        for (WorkbenchNode r : roots) {
            if (r.nodeType() == NodeType.DOOR && r.hasAnyEnabledCollisionBox(0)) {
                return true;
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

    private static boolean hasAnyDoorInteractBoxes(List<WorkbenchNode> nodes, int depth) {
        if (nodes == null || nodes.isEmpty() || depth > WorkbenchNode.MAX_DEPTH) return false;
        for (WorkbenchNode n : nodes) {
            if (!n.doorInteractBoxes().isEmpty()) return true;
            if (hasAnyDoorInteractBoxes(n.children(), depth + 1)) return true;
        }
        return false;
    }

    private static boolean hasAnyDoorPresets(List<WorkbenchNode> nodes, int depth) {
        if (nodes == null || nodes.isEmpty() || depth > WorkbenchNode.MAX_DEPTH) return false;
        for (WorkbenchNode n : nodes) {
            if (n.doorPreset() != null) return true;
            if (hasAnyDoorPresets(n.children(), depth + 1)) return true;
        }
        return false;
    }

    private static boolean hasAnyRenderLayers(List<WorkbenchNode> nodes, int depth) {
        if (nodes == null || nodes.isEmpty() || depth > WorkbenchNode.MAX_DEPTH) return false;
        for (WorkbenchNode n : nodes) {
            if (n.renderLayer() != RenderLayer.AUTO) return true;
            if (hasAnyRenderLayers(n.children(), depth + 1)) return true;
        }
        return false;
    }

    private static boolean hasAnyV5Features(List<WorkbenchNode> nodes, int depth) {
        if (nodes == null || nodes.isEmpty() || depth > WorkbenchNode.MAX_DEPTH) return false;
        for (WorkbenchNode n : nodes) {
            if (n.nodeType() == NodeType.COUPLER) return true;
            if (n.lampSpec() != null && n.lampSpec().isEnabled()) return true;
            if (Math.abs(n.glassOpacity() - WorkbenchNode.DEFAULT_GLASS_OPACITY) > 1e-4f) return true;
            if (hasAnyV5Features(n.children(), depth + 1)) return true;
        }
        return false;
    }

    /** Face rendering pass tag for workbench nodes/groups (propagates to descendants unless overridden). */
    public enum RenderLayer {
        AUTO("auto"),
        OPAQUE("opaque"),
        CUTOUT("cutout"),
        GLASS("glass");

        private final String id;

        RenderLayer(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public static RenderLayer fromId(String id) {
            if (id != null) {
                for (RenderLayer l : values()) {
                    if (l.id.equalsIgnoreCase(id)) return l;
                }
            }
            return AUTO;
        }
    }

    /** Preset door kinematics mode verbatim to {@code WorkbenchModels.DoorMotionType}. */
    public enum DoorMotionType {
        PLUG("plug"),
        SLIDING("sliding"),
        FOLDING("folding");

        private final String id;

        DoorMotionType(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public static DoorMotionType fromId(String id) {
            if (id != null) {
                for (DoorMotionType t : values()) {
                    if (t.id.equalsIgnoreCase(id)) return t;
                }
            }
            return SLIDING;
        }
    }

    /** Signed cardinal axis verbatim to {@code WorkbenchModels.DoorDirection}. */
    public enum DoorDirection {
        POS_X("+x", 0),
        NEG_X("-x", 0),
        POS_Y("+y", 1),
        NEG_Y("-y", 1),
        POS_Z("+z", 2),
        NEG_Z("-z", 2);

        private final String id;
        private final int axisIndex;

        DoorDirection(String id, int axisIndex) {
            this.id = id;
            this.axisIndex = axisIndex;
        }

        public String id() {
            return id;
        }

        public int axisIndex() {
            return axisIndex;
        }

        public boolean isParallelTo(DoorDirection other) {
            return other != null && this.axisIndex == other.axisIndex;
        }

        public DoorDirection opposite() {
            return switch (this) {
                case POS_X -> NEG_X;
                case NEG_X -> POS_X;
                case POS_Y -> NEG_Y;
                case NEG_Y -> POS_Y;
                case POS_Z -> NEG_Z;
                case NEG_Z -> POS_Z;
            };
        }

        public DoorDirection defaultOutwardForSlide() {
            return switch (this.axisIndex) {
                case 0 -> NEG_Z;
                case 2 -> POS_X;
                default -> NEG_Z;
            };
        }

        /** Rotates this signed cardinal axis CW around Y by {@code steps * 90°}: {@code (x, y, z) -> (-z, y, x)}. */
        public DoorDirection rotateCW(int steps) {
            int s = CellPayload.normalizeQuarterTurns(steps);
            if (s == 0 || axisIndex == 1) return this;
            DoorDirection cur = this;
            for (int i = 0; i < s; i++) {
                cur = switch (cur) {
                    case POS_X -> POS_Z;
                    case POS_Z -> NEG_X;
                    case NEG_X -> NEG_Z;
                    case NEG_Z -> POS_X;
                    default -> cur;
                };
            }
            return cur;
        }

        /** Mirrors a polar (translation) direction across YZ plane (flips X: FRONT_BACK). */
        public DoorDirection mirrorX() {
            return axisIndex == 0 ? opposite() : this;
        }

        /** Mirrors a polar (translation) direction across XY plane (flips Z: LEFT_RIGHT). */
        public DoorDirection mirrorZ() {
            return axisIndex == 2 ? opposite() : this;
        }

        /** Mirrors an axial (rotation-axis) direction across YZ plane (flips Y &amp; Z: FRONT_BACK). */
        public DoorDirection mirrorAxialX() {
            return axisIndex == 0 ? this : opposite();
        }

        /** Mirrors an axial (rotation-axis) direction across XY plane (flips X &amp; Y: LEFT_RIGHT). */
        public DoorDirection mirrorAxialZ() {
            return axisIndex == 2 ? this : opposite();
        }

        public static DoorDirection fromId(String id, DoorDirection fallback) {
            if (id != null) {
                for (DoorDirection d : values()) {
                    if (d.id.equalsIgnoreCase(id)) return d;
                }
            }
            return fallback != null ? fallback : POS_X;
        }
    }

    /** Explicit door preset configuration persisted on {@link NodeType#DOOR} workbench nodes. */
    public record DoorPreset(
            DoorMotionType motionType,
            DoorDirection moveDirection,
            DoorDirection outwardDirection
    ) {
        public DoorPreset {
            motionType = motionType != null ? motionType : DoorMotionType.SLIDING;
            moveDirection = moveDirection != null
                    ? moveDirection
                    : (motionType == DoorMotionType.FOLDING ? DoorDirection.POS_Y : DoorDirection.POS_X);
            if (outwardDirection == null || outwardDirection.isParallelTo(moveDirection)) {
                outwardDirection = moveDirection.defaultOutwardForSlide();
            }
        }

        public DoorPreset rotateCW(int steps) {
            int s = CellPayload.normalizeQuarterTurns(steps);
            if (s == 0) return this;
            return new DoorPreset(motionType, moveDirection.rotateCW(s), outwardDirection.rotateCW(s));
        }

        /** Mirrors this preset across YZ plane (flips X: Minecraft {@code Mirror.FRONT_BACK}). */
        public DoorPreset mirrorX() {
            DoorDirection nextMove = motionType == DoorMotionType.FOLDING
                    ? moveDirection.mirrorAxialX()
                    : moveDirection.mirrorX();
            DoorDirection nextOut = outwardDirection.mirrorX();
            return new DoorPreset(motionType, nextMove, nextOut);
        }

        /** Mirrors this preset across XY plane (flips Z: Minecraft {@code Mirror.LEFT_RIGHT}). */
        public DoorPreset mirrorZ() {
            DoorDirection nextMove = motionType == DoorMotionType.FOLDING
                    ? moveDirection.mirrorAxialZ()
                    : moveDirection.mirrorZ();
            DoorDirection nextOut = outwardDirection.mirrorZ();
            return new DoorPreset(motionType, nextMove, nextOut);
        }
    }

    /** Top-level workbench node role verbatim to {@code WorkbenchNodeType}. */
    public enum NodeType {
        STATIC("static"),
        DOOR("door"),
        COUPLER("coupler");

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

    /** Emissive lamp role tag for workbench nodes/groups (propagates to descendants unless overridden). */
    public enum LampMode {
        OFF("off"),
        ALWAYS("always"),
        HEADLIGHT("headlight"),
        TAILLIGHT("taillight");

        private final String id;

        LampMode(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public static LampMode fromId(String id) {
            if (id != null) {
                for (LampMode m : values()) {
                    if (m.id.equalsIgnoreCase(id)) return m;
                }
            }
            return OFF;
        }
    }

    /** Emissive lamp specification (Hexie Renderer HDR bloom intensity {@code 1.0..2.5}). */
    public record LampSpec(LampMode mode, float intensity) {
        public static final float MIN_INTENSITY = 1.0f;
        public static final float MAX_INTENSITY = 2.5f;
        public static final float DEFAULT_INTENSITY = 1.6f;
        public static final LampSpec NONE = new LampSpec(LampMode.OFF, DEFAULT_INTENSITY);

        public LampSpec {
            mode = mode != null ? mode : LampMode.OFF;
            intensity = PayloadUtil.clampFinite(intensity, MIN_INTENSITY, MAX_INTENSITY, DEFAULT_INTENSITY);
        }

        public boolean isEnabled() {
            return mode != LampMode.OFF;
        }

        public LampSpec withMode(LampMode nextMode) {
            return new LampSpec(nextMode, intensity);
        }

        public LampSpec withIntensity(float nextIntensity) {
            return new LampSpec(mode, nextIntensity);
        }
    }

    /**
     * Coupler specification persisted on top-level {@link NodeType#COUPLER} workbench roots.
     * Coordinates {@code pivot} (车钩轴) and {@code contact} (接触面) are in anchor-center local space.
     */
    public record CouplerSpec(
            String couplerModelId,
            Face facing,
            float pivotX, float pivotY, float pivotZ,
            float contactX, float contactY, float contactZ,
            float maxExtension
    ) {
        public static final String DEFAULT_MODEL_ID = "hexie:knuckle";
        public static final String LEGACY_KNUCKLE_MODEL = "railways:knuckle";
        public static final float DEFAULT_MAX_EXTENSION = 0.5f;
        public static final float MAX_COORD = 16.0f;
        public static final float MAX_EXTENSION_LIMIT = 4.0f;
        public static final float GEOMETRY_FACING_EPSILON = 0.05f;
        public static final CouplerSpec DEFAULT = new CouplerSpec(
                DEFAULT_MODEL_ID, Face.NORTH, 0f, 0.5f, 0f, 0f, 0.5f, -0.75f, DEFAULT_MAX_EXTENSION);

        public CouplerSpec {
            couplerModelId = canonicalizeModelId(couplerModelId);
            facing = normalizeHorizontal(facing);
            pivotX = PayloadUtil.clampFinite(pivotX, -MAX_COORD, MAX_COORD, 0f);
            pivotY = PayloadUtil.clampFinite(pivotY, -MAX_COORD, MAX_COORD, 0.5f);
            pivotZ = PayloadUtil.clampFinite(pivotZ, -MAX_COORD, MAX_COORD, 0f);
            contactX = PayloadUtil.clampFinite(contactX, -MAX_COORD, MAX_COORD, 0f);
            contactY = PayloadUtil.clampFinite(contactY, -MAX_COORD, MAX_COORD, 0.5f);
            contactZ = PayloadUtil.clampFinite(contactZ, -MAX_COORD, MAX_COORD, -0.75f);
            maxExtension = PayloadUtil.clampFinite(maxExtension, 0f, MAX_EXTENSION_LIMIT, DEFAULT_MAX_EXTENSION);
        }

        public static String canonicalizeModelId(String raw) {
            if (raw == null) return DEFAULT_MODEL_ID;
            String cleaned = PayloadUtil.cleanControlAndFormat(raw, 128).trim().toLowerCase(Locale.ROOT);
            if (cleaned.isEmpty()) return DEFAULT_MODEL_ID;
            return LEGACY_KNUCKLE_MODEL.equals(cleaned) ? DEFAULT_MODEL_ID : cleaned;
        }

        public static Face normalizeHorizontal(Face f) {
            if (f == Face.EAST || f == Face.SOUTH || f == Face.WEST) return f;
            return Face.NORTH;
        }

        /**
         * Derives the canonical outward horizontal facing from {@code contact - pivot} whenever the
         * horizontal lever arm exceeds {@value #GEOMETRY_FACING_EPSILON} blocks, falling back to
         * {@link #facing()} when {@code pivot} and {@code contact} coincide horizontally.
         */
        public Face effectiveFacing() {
            return inferFacingFromGeometry(pivotX, pivotZ, contactX, contactZ, facing);
        }

        public static Face inferFacingFromGeometry(
                float pivotX, float pivotZ, float contactX, float contactZ, Face fallback) {
            float dx = contactX - pivotX;
            float dz = contactZ - pivotZ;
            float lenSq = dx * dx + dz * dz;
            if (!Float.isFinite(lenSq) || lenSq <= GEOMETRY_FACING_EPSILON * GEOMETRY_FACING_EPSILON) {
                return normalizeHorizontal(fallback);
            }
            if (Math.abs(dz) >= Math.abs(dx)) {
                return dz <= 0f ? Face.NORTH : Face.SOUTH;
            }
            return dx >= 0f ? Face.EAST : Face.WEST;
        }

        public CouplerSpec rotateCW(int steps) {
            int s = CellPayload.normalizeQuarterTurns(steps);
            if (s == 0) return this;
            Vec rp = PayloadUtil.rotateVecHorizontalCW(new Vec(pivotX, pivotY, pivotZ), s);
            Vec rc = PayloadUtil.rotateVecHorizontalCW(new Vec(contactX, contactY, contactZ), s);
            return new CouplerSpec(
                    couplerModelId, PayloadUtil.rotateFaceCW(facing, s),
                    (float) rp.x(), (float) rp.y(), (float) rp.z(),
                    (float) rc.x(), (float) rc.y(), (float) rc.z(),
                    maxExtension);
        }

        public CouplerSpec mirrorX() {
            Face nextFace = switch (facing) {
                case EAST -> Face.WEST;
                case WEST -> Face.EAST;
                default -> facing;
            };
            return new CouplerSpec(
                    couplerModelId, nextFace,
                    cleanZero(-pivotX), pivotY, pivotZ,
                    cleanZero(-contactX), contactY, contactZ,
                    maxExtension);
        }

        public CouplerSpec mirrorZ() {
            Face nextFace = switch (facing) {
                case NORTH -> Face.SOUTH;
                case SOUTH -> Face.NORTH;
                default -> facing;
            };
            return new CouplerSpec(
                    couplerModelId, nextFace,
                    pivotX, pivotY, cleanZero(-pivotZ),
                    contactX, contactY, cleanZero(-contactZ),
                    maxExtension);
        }

        public CouplerSpec flipVertical() {
            return new CouplerSpec(
                    couplerModelId, facing,
                    pivotX, cleanZero(1.0f - pivotY), pivotZ,
                    contactX, cleanZero(1.0f - contactY), contactZ,
                    maxExtension);
        }

        public CouplerSpec translated(float dx, float dy, float dz) {
            return new CouplerSpec(
                    couplerModelId, facing,
                    pivotX + dx, pivotY + dy, pivotZ + dz,
                    contactX + dx, contactY + dy, contactZ + dz,
                    maxExtension);
        }

        private static float cleanZero(float v) {
            return Math.abs(v) < 1e-6f ? 0f : v;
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

        /**
         * Transforms all 8 corners of this anchor-space box by a root door animation matrix {@code animMat}
         * (which operates in anchor-center space {@code (x - 0.5, y, z - 0.5)}) and returns the tight
         * axis-aligned {@link CollisionBox} back in anchor-corner space.
         */
        public CollisionBox transformedByRootAnim(Mat4 animMat) {
            if (animMat == null || animMat == Mat4.IDENTITY) return this;
            float nx0 = Float.POSITIVE_INFINITY, ny0 = Float.POSITIVE_INFINITY, nz0 = Float.POSITIVE_INFINITY;
            float nx1 = Float.NEGATIVE_INFINITY, ny1 = Float.NEGATIVE_INFINITY, nz1 = Float.NEGATIVE_INFINITY;
            for (int ix = 0; ix < 2; ix++) {
                double cx = (ix == 0 ? minX : maxX) - 0.5;
                for (int iy = 0; iy < 2; iy++) {
                    double cy = (iy == 0 ? minY : maxY);
                    for (int iz = 0; iz < 2; iz++) {
                        double cz = (iz == 0 ? minZ : maxZ) - 0.5;
                        Vec tv = animMat.transformPosition(new Vec(cx, cy, cz));
                        float wx = (float) (tv.x() + 0.5);
                        float wy = (float) tv.y();
                        float wz = (float) (tv.z() + 0.5);
                        if (wx < nx0) nx0 = wx; if (wx > nx1) nx1 = wx;
                        if (wy < ny0) ny0 = wy; if (wy > ny1) ny1 = wy;
                        if (wz < nz0) nz0 = wz; if (wz > nz1) nz1 = wz;
                    }
                }
            }
            if (!Float.isFinite(nx0)) return this;
            return new CollisionBox(id, name, nx0, ny0, nz0, nx1, ny1, nz1, enabled);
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

        /** Smoothstep keyframe sampler matching {@code WorkbenchModels.Keyframe.sample} verbatim. */
        public static DoorKeyframe sample(List<DoorKeyframe> keyframes, float progress) {
            if (keyframes == null || keyframes.isEmpty()) return new DoorKeyframe(0f, 0f, 0f, 0f, 0f, 0f, 0f);
            float t = Float.isFinite(progress) ? Math.max(0f, Math.min(1f, progress)) : 0f;
            if (keyframes.size() == 1) return keyframes.get(0);
            DoorKeyframe prev = keyframes.get(0);
            if (t <= prev.time) return prev;
            DoorKeyframe last = keyframes.get(keyframes.size() - 1);
            if (t >= last.time) return last;
            for (int i = 1; i < keyframes.size(); i++) {
                DoorKeyframe next = keyframes.get(i);
                if (t <= next.time) {
                    float span = next.time - prev.time;
                    float u = span <= 1e-6f ? 1f : Math.max(0f, Math.min(1f, (t - prev.time) / span));
                    float s = u * u * (3f - 2f * u);
                    return new DoorKeyframe(t,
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
            List<CollisionBox> doorInteractBoxes,
            DoorPreset doorPreset,
            RenderLayer renderLayer,
            CouplerSpec couplerSpec,
            LampSpec lampSpec,
            float glassOpacity
    ) {
        public static final String BUILTIN_CUBE_HASH = "builtin:cube";
        public static final float MAX_POS = 32.0f;
        public static final float MAX_SCALE = 32.0f;
        public static final int MAX_DEPTH = 12;
        public static final int MAX_CHILDREN = 256;
        public static final int MAX_KEYFRAMES = 64;
        public static final int MAX_COLLISION_BOXES = 64;
        public static final float MIN_GLASS_OPACITY = 0.05f;
        public static final float MAX_GLASS_OPACITY = 1.0f;
        public static final float DEFAULT_GLASS_OPACITY = 0.60f;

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
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, List.of(), null,
                    RenderLayer.AUTO, null, LampSpec.NONE, DEFAULT_GLASS_OPACITY);
        }

        public WorkbenchNode(
                String id, String name, boolean group, boolean visible, boolean locked,
                float posX, float posY, float posZ,
                float rotX, float rotY, float rotZ,
                float scaleX, float scaleY, float scaleZ,
                float pivotX, float pivotY, float pivotZ,
                String meshHash, String textureHash, String sourceFormat,
                List<WorkbenchNode> children, NodeType nodeType, int doorDurationTicks,
                List<DoorKeyframe> doorKeyframes, List<CollisionBox> collisionBoxes,
                List<CollisionBox> doorInteractBoxes) {
            this(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, null,
                    RenderLayer.AUTO, null, LampSpec.NONE, DEFAULT_GLASS_OPACITY);
        }

        public WorkbenchNode(
                String id, String name, boolean group, boolean visible, boolean locked,
                float posX, float posY, float posZ,
                float rotX, float rotY, float rotZ,
                float scaleX, float scaleY, float scaleZ,
                float pivotX, float pivotY, float pivotZ,
                String meshHash, String textureHash, String sourceFormat,
                List<WorkbenchNode> children, NodeType nodeType, int doorDurationTicks,
                List<DoorKeyframe> doorKeyframes, List<CollisionBox> collisionBoxes,
                List<CollisionBox> doorInteractBoxes, DoorPreset doorPreset) {
            this(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, doorPreset,
                    RenderLayer.AUTO, null, LampSpec.NONE, DEFAULT_GLASS_OPACITY);
        }

        public WorkbenchNode(
                String id, String name, boolean group, boolean visible, boolean locked,
                float posX, float posY, float posZ,
                float rotX, float rotY, float rotZ,
                float scaleX, float scaleY, float scaleZ,
                float pivotX, float pivotY, float pivotZ,
                String meshHash, String textureHash, String sourceFormat,
                List<WorkbenchNode> children, NodeType nodeType, int doorDurationTicks,
                List<DoorKeyframe> doorKeyframes, List<CollisionBox> collisionBoxes,
                List<CollisionBox> doorInteractBoxes, DoorPreset doorPreset, RenderLayer renderLayer) {
            this(id, name, group, visible, locked, posX, posY, posZ, rotX, rotY, rotZ,
                    scaleX, scaleY, scaleZ, pivotX, pivotY, pivotZ, meshHash, textureHash, sourceFormat,
                    children, nodeType, doorDurationTicks, doorKeyframes, collisionBoxes, doorInteractBoxes, doorPreset,
                    renderLayer, null, LampSpec.NONE, DEFAULT_GLASS_OPACITY);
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
            collisionBoxes = mergeLegacyDoorBoxes(nodeType, collisionBoxes, doorInteractBoxes);
            doorInteractBoxes = List.of();
            doorPreset = nodeType == NodeType.DOOR ? doorPreset : null;
            renderLayer = renderLayer != null ? renderLayer : RenderLayer.AUTO;
            couplerSpec = nodeType == NodeType.COUPLER
                    ? (couplerSpec != null ? couplerSpec : CouplerSpec.DEFAULT)
                    : null;
            lampSpec = lampSpec != null ? lampSpec : LampSpec.NONE;
            glassOpacity = PayloadUtil.clampFinite(glassOpacity, MIN_GLASS_OPACITY, MAX_GLASS_OPACITY, DEFAULT_GLASS_OPACITY);
        }

        private static List<CollisionBox> mergeLegacyDoorBoxes(
                NodeType type, List<CollisionBox> baseBoxes, List<CollisionBox> legacyInteractBoxes) {
            List<CollisionBox> merged = new ArrayList<>();
            if (baseBoxes != null) {
                for (CollisionBox cb : baseBoxes) {
                    if (cb != null && merged.size() < MAX_COLLISION_BOXES) {
                        merged.add(cb);
                    }
                }
            }
            if (type == NodeType.DOOR && legacyInteractBoxes != null && !legacyInteractBoxes.isEmpty()) {
                for (CollisionBox legacy : legacyInteractBoxes) {
                    if (legacy == null || merged.size() >= MAX_COLLISION_BOXES) continue;
                    boolean duplicate = false;
                    for (CollisionBox existing : merged) {
                        if (existing.id().equals(legacy.id()) || sameBounds(existing, legacy)) {
                            duplicate = true;
                            break;
                        }
                    }
                    if (!duplicate) {
                        merged.add(legacy);
                    }
                }
            }
            return merged.isEmpty() ? List.of() : List.copyOf(merged);
        }

        private static boolean sameBounds(CollisionBox a, CollisionBox b) {
            return Math.abs(a.minX() - b.minX()) <= 1e-4f
                    && Math.abs(a.minY() - b.minY()) <= 1e-4f
                    && Math.abs(a.minZ() - b.minZ()) <= 1e-4f
                    && Math.abs(a.maxX() - b.maxX()) <= 1e-4f
                    && Math.abs(a.maxY() - b.maxY()) <= 1e-4f
                    && Math.abs(a.maxZ() - b.maxZ()) <= 1e-4f;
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

            DoorPreset nextPreset = doorPreset != null ? doorPreset.rotateCW(s) : null;
            CouplerSpec nextCoupler = couplerSpec != null ? couplerSpec.rotateCW(s) : null;
            List<WorkbenchNode> nextChildren = rotateSubtreeCollisionBoxesCW(children, s, 1);

            return new WorkbenchNode(
                    id, name, group, visible, locked,
                    nextPosX, nextPosY, nextPosZ,
                    nextRot[0], nextRot[1], nextRot[2],
                    scaleX, scaleY, scaleZ,
                    pivotX, pivotY, pivotZ,
                    meshHash, textureHash, sourceFormat,
                    nextChildren, nodeType, doorDurationTicks,
                    nextKeyframes, nextBoxes, nextInteractBoxes, nextPreset, renderLayer,
                    nextCoupler, lampSpec, glassOpacity);
        }

        private static List<WorkbenchNode> rotateSubtreeCollisionBoxesCW(List<WorkbenchNode> nodes, int s, int depth) {
            if (nodes == null || nodes.isEmpty() || depth > MAX_DEPTH) return nodes;
            boolean anyChanged = false;
            List<WorkbenchNode> out = new ArrayList<>(nodes.size());
            for (WorkbenchNode n : nodes) {
                List<CollisionBox> rotBoxes = n.collisionBoxes();
                if (!rotBoxes.isEmpty()) {
                    List<CollisionBox> nb = new ArrayList<>(rotBoxes.size());
                    for (CollisionBox cb : rotBoxes) nb.add(cb.rotateCW(s));
                    rotBoxes = nb;
                    anyChanged = true;
                }
                List<WorkbenchNode> rotChildren = rotateSubtreeCollisionBoxesCW(n.children(), s, depth + 1);
                if (rotChildren != n.children()) anyChanged = true;
                if (rotBoxes != n.collisionBoxes() || rotChildren != n.children()) {
                    out.add(new WorkbenchNode(
                            n.id(), n.name(), n.group(), n.visible(), n.locked(),
                            n.posX(), n.posY(), n.posZ(),
                            n.rotX(), n.rotY(), n.rotZ(),
                            n.scaleX(), n.scaleY(), n.scaleZ(),
                            n.pivotX(), n.pivotY(), n.pivotZ(),
                            n.meshHash(), n.textureHash(), n.sourceFormat(),
                            rotChildren, n.nodeType(), n.doorDurationTicks(),
                            n.doorKeyframes(), rotBoxes, n.doorInteractBoxes(), n.doorPreset(), n.renderLayer(),
                            n.couplerSpec(), n.lampSpec(), n.glassOpacity()));
                } else {
                    out.add(n);
                }
            }
            return anyChanged ? out : nodes;
        }

        public void collectEnabledCollisionBoxes(List<CollisionBox> out, int depth) {
            if (depth > MAX_DEPTH) return;
            for (CollisionBox cb : collisionBoxes) {
                if (cb.enabled()) out.add(cb);
            }
            for (WorkbenchNode child : children) {
                child.collectEnabledCollisionBoxes(out, depth + 1);
            }
        }

        public boolean hasAnyEnabledCollisionBox(int depth) {
            if (depth > MAX_DEPTH) return false;
            for (CollisionBox cb : collisionBoxes) {
                if (cb.enabled()) return true;
            }
            for (WorkbenchNode child : children) {
                if (child.hasAnyEnabledCollisionBox(depth + 1)) return true;
            }
            return false;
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

        /** Root door animation transform matching {@code WorkbenchModels.Node.doorAnimationMatrix} verbatim. */
        public Mat4 doorAnimationMatrix(float progress) {
            if (nodeType != NodeType.DOOR || doorKeyframes.isEmpty()) return Mat4.IDENTITY;
            DoorKeyframe kf = DoorKeyframe.sample(doorKeyframes, progress);
            float pivX = pivotX + posX;
            float pivY = pivotY + posY;
            float pivZ = pivotZ + posZ;
            Mat4 m = Mat4.translation(kf.posX() + pivX, kf.posY() + pivY, kf.posZ() + pivZ);
            if (kf.rotZ() != 0f) m = m.mul(Mat4.rotationZ(Math.toRadians(kf.rotZ())));
            if (kf.rotY() != 0f) m = m.mul(Mat4.rotationY(Math.toRadians(kf.rotY())));
            if (kf.rotX() != 0f) m = m.mul(Mat4.rotationX(Math.toRadians(kf.rotX())));
            if (pivX != 0f || pivY != 0f || pivZ != 0f) m = m.mul(Mat4.translation(-pivX, -pivY, -pivZ));
            return m;
        }

        /**
         * Returns enabled collision boxes for this node and all descendant sub-groups, transformed by
         * {@link #doorAnimationMatrix(float)} when {@code nodeType == NodeType.DOOR}.
         */
        public List<CollisionBox> transformedCollisionBoxes(float doorProgress) {
            List<CollisionBox> raw = new ArrayList<>();
            collectEnabledCollisionBoxes(raw, 0);
            if (raw.isEmpty()) return List.of();
            Mat4 anim = nodeType == NodeType.DOOR ? doorAnimationMatrix(doorProgress) : Mat4.IDENTITY;
            if (anim == Mat4.IDENTITY) return raw;
            List<CollisionBox> out = new ArrayList<>(raw.size());
            for (CollisionBox cb : raw) {
                out.add(cb.transformedByRootAnim(anim));
            }
            return out;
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
